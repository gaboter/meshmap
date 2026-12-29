import CoreBluetooth
import Foundation

/// Одновременно показывает себя, ищет соседей и держит с ними связь, как meshmap на Android.
final class Radio: NSObject, ObservableObject {
    struct Peer: Identifiable {
        let id: UUID
        var name: String
        var connected = false
        var rssi = 0
        var seenAt = Date()
        var heardAt: Date?
        var lostAt: Date?
    }

    private enum Air {
        static let service = CBUUID(string: "6D657368-6D61-4070-8001-0000000000FF")
        /// Тот же канал, что в приложении: app/bluetooth, Protocol.kt.
        static let channel = CBUUID(string: "6D657368-6D61-4070-8001-000000000001")
        /// Начало рекламных данных meshmap на Android, дальше четыре байта с номером бойца.
        static let manufacturer = Data([0xFF, 0xFF])
        static let manufacturerSize = 6
    }

    private static let squadKey = "android-service"
    private static let androidSearch: TimeInterval = 20
    private static let silence: TimeInterval = 30

    @Published private(set) var state = "ждём"
    @Published private(set) var peers: [Peer] = []
    @Published private(set) var searchingAndroid = false

    let me: String
    var connectedCount: Int { peers.filter(\.connected).count }

    private let journal: Journal
    private var central: CBCentralManager!
    private var server: CBPeripheralManager!
    private var devices: [UUID: CBPeripheral] = [:]
    private var channels: [UUID: CBCharacteristic] = [:]
    private var channel: CBMutableCharacteristic?
    private var beats = 0

    /// Идентификатор отряда с Android. Без него iPhone не найдёт отряд в фоне.
    private var squad: CBUUID? {
        get { UserDefaults.standard.string(forKey: Self.squadKey).map(CBUUID.init(string:)) }
        set { UserDefaults.standard.set(newValue?.uuidString, forKey: Self.squadKey) }
    }

    init(journal: Journal) {
        self.journal = journal
        if let saved = UserDefaults.standard.string(forKey: "name") {
            me = saved
        } else {
            me = "iPhone-\(Int.random(in: 100...999))"
            UserDefaults.standard.set(me, forKey: "name")
        }
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
        server = CBPeripheralManager(delegate: self, queue: .main)
    }

    /// Раз в 10 секунд: пишет соседям и замечает, кто замолчал.
    func beat() {
        beats += 1
        let packet = Data("\(me) \(beats)".utf8)
        for (id, device) in devices where device.state == .connected {
            device.readRSSI()
            if let channel = channels[id] { device.writeValue(packet, for: channel, type: .withResponse) }
        }
    }

    /// Работает только при включённом экране: в фоне iOS не ищет без идентификатора.
    func searchAndroid() {
        guard central.state == .poweredOn else { return }
        searchingAndroid = true
        journal.add("ищу meshmap на Android")
        central.scanForPeripherals(withServices: nil)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.androidSearch) { [weak self] in
            guard let self, searchingAndroid else { return }
            journal.add("meshmap на Android не найден")
            search()
        }
    }

    private func search() {
        searchingAndroid = false
        guard central.state == .poweredOn else { return }
        central.stopScan()
        central.scanForPeripherals(withServices: [Air.service] + [squad].compactMap { $0 })
    }

    private func change(_ id: UUID, _ edit: (inout Peer) -> Void) {
        guard let index = peers.firstIndex(where: { $0.id == id }) else { return }
        edit(&peers[index])
    }

    private func name(_ id: UUID) -> String {
        peers.first { $0.id == id }?.name ?? "сосед"
    }

    private func heard(_ id: UUID, _ data: Data) {
        guard let sender = String(decoding: data, as: UTF8.self).split(separator: " ").first else { return }
        let now = Date()
        change(id) { peer in
            peer.name = String(sender)
            if let last = peer.heardAt, now.timeIntervalSince(last) > Self.silence {
                journal.add("\(peer.name) молчал \(Int(now.timeIntervalSince(last))) с")
            }
            peer.heardAt = now
        }
        forget(named: String(sender), except: id)
    }

    /// Адрес телефона меняется, поэтому тот же боец может прийти как новое устройство.
    private func forget(named name: String, except id: UUID) {
        for old in peers where old.name == name && old.id != id {
            if let device = devices.removeValue(forKey: old.id) { central.cancelPeripheralConnection(device) }
            channels[old.id] = nil
        }
        peers.removeAll { $0.name == name && $0.id != id }
    }
}

extension Radio: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn: state = "включён"
        case .poweredOff: state = "выключен"
        case .unauthorized: state = "запрещён"
        case .unsupported: state = "не поддерживается"
        default: state = "ждём"
        }
        journal.add("Bluetooth \(state)")
        if central.state == .poweredOn {
            search()
        } else {
            // После выключения старые соединения недействительны.
            searchingAndroid = false
            devices.removeAll()
            channels.removeAll()
            peers.removeAll()
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover device: CBPeripheral,
        advertisementData: [String: Any],
        rssi: NSNumber
    ) {
        let services = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let hidden = advertisementData[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? []
        let android = androidName(advertisementData)

        if searchingAndroid {
            guard let android, let service = services.first, service != Air.service else { return }
            squad = service
            journal.add("нашёлся meshmap на Android: \(android)")
            search()
        }

        guard devices[device.identifier] == nil else { return }
        let name = android ?? advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? "iPhone"
        if android != nil { forget(named: name, except: device.identifier) }
        devices[device.identifier] = device
        device.delegate = self
        peers.append(Peer(id: device.identifier, name: name, rssi: rssi.intValue))
        journal.add("вижу \(name), \(rssi) дБм\(hidden.isEmpty ? "" : ", у соседа приложение в фоне")")
        central.connect(device)
    }

    private func androidName(_ advertisement: [String: Any]) -> String? {
        guard let data = advertisement[CBAdvertisementDataManufacturerDataKey] as? Data,
              data.count == Air.manufacturerSize, data.starts(with: Air.manufacturer) else { return nil }
        return "Android-" + data.suffix(2).map { String(format: "%02X", $0) }.joined()
    }

    func centralManager(_ central: CBCentralManager, didConnect device: CBPeripheral) {
        let id = device.identifier
        let now = Date()
        change(id) { peer in
            let waited = now.timeIntervalSince(peer.lostAt ?? peer.seenAt)
            let what = peer.lostAt == nil ? "связь есть" : "связь вернулась"
            journal.add("\(peer.name): \(what) через \(Int(waited)) с")
            peer.connected = true
            peer.lostAt = nil
        }
        device.discoverServices([Air.service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect device: CBPeripheral, error: Error?) {
        lost(device, error)
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral device: CBPeripheral, error: Error?) {
        lost(device, error)
    }

    private func lost(_ device: CBPeripheral, _ error: Error?) {
        let id = device.identifier
        guard devices[id] != nil else { return }
        channels[id] = nil
        change(id) { peer in
            peer.connected = false
            peer.lostAt = peer.lostAt ?? Date()
            peer.heardAt = nil
        }
        journal.add("\(name(id)): обрыв, \(error?.localizedDescription ?? "без причины")")
        guard central.state == .poweredOn else { return }
        // Этот запрос не устаревает: iOS соединит, когда сосед вернётся, даже в фоне.
        central.connect(device)
        // Перезапуск нужен, чтобы iOS снова сообщила о том же соседе с новым адресом.
        if !searchingAndroid { search() }
    }
}

extension Radio: CBPeripheralDelegate {
    func peripheral(_ device: CBPeripheral, didDiscoverServices error: Error?) {
        // У настоящего meshmap нашего сервиса нет: только держим соединение и не мешаем отряду.
        for service in device.services ?? [] where service.uuid == Air.service {
            device.discoverCharacteristics([Air.channel], for: service)
        }
    }

    func peripheral(_ device: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let channel = service.characteristics?.first(where: { $0.uuid == Air.channel }) else { return }
        channels[device.identifier] = channel
        device.setNotifyValue(true, for: channel)
    }

    func peripheral(_ device: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        if let data = characteristic.value { heard(device.identifier, data) }
    }

    func peripheral(_ device: CBPeripheral, didReadRSSI rssi: NSNumber, error: Error?) {
        guard error == nil else { return }
        change(device.identifier) { $0.rssi = rssi.intValue }
    }

    func peripheral(_ device: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        channels[device.identifier] = nil
        device.discoverServices([Air.service])
    }
}

extension Radio: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ server: CBPeripheralManager) {
        guard server.state == .poweredOn else { return }
        server.removeAllServices()
        let channel = CBMutableCharacteristic(
            type: Air.channel,
            properties: [.write, .notify],
            value: nil,
            permissions: [.writeable]
        )
        let service = CBMutableService(type: Air.service, primary: true)
        service.characteristics = [channel]
        self.channel = channel
        server.add(service)
    }

    func peripheralManager(_ server: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error {
            journal.add("не могу принимать соединения: \(error.localizedDescription)")
            return
        }
        server.startAdvertising([
            CBAdvertisementDataServiceUUIDsKey: [Air.service],
            CBAdvertisementDataLocalNameKey: me,
        ])
    }

    func peripheralManagerDidStartAdvertising(_ server: CBPeripheralManager, error: Error?) {
        journal.add(error.map { "соседи меня не видят: \($0.localizedDescription)" } ?? "показываю себя соседям")
    }

    func peripheralManager(_ server: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        guard let first = requests.first else { return }
        server.respond(to: first, withResult: .success)
        // Отвечаем тому, кто написал: так он видит, что мы не спим.
        if let channel {
            server.updateValue(Data("\(me) ok".utf8), for: channel, onSubscribedCentrals: [first.central])
        }
    }

    func peripheralManager(
        _ server: CBPeripheralManager,
        central: CBCentral,
        didSubscribeTo characteristic: CBCharacteristic
    ) {
        journal.add("ко мне подключились")
    }

    func peripheralManager(
        _ server: CBPeripheralManager,
        central: CBCentral,
        didUnsubscribeFrom characteristic: CBCharacteristic
    ) {
        journal.add("от меня отключились")
    }
}
