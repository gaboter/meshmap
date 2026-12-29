import CoreLocation
import UIKit

/// GPS не даёт iOS усыпить приложение. Заодно следит, не усыпила ли она его всё-таки.
@MainActor
final class Watch: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    private static let tick: TimeInterval = 10
    private static let gap: TimeInterval = 30
    private static let summary: TimeInterval = 5 * 60

    @Published private(set) var gps = "ждём"

    private let journal: Journal
    private let radio: Radio
    private let courier: Courier
    private let location = CLLocationManager()
    private var timer: Timer?
    private var lastTick = Date()
    private var lastFix: Date?
    private var lastSummary = Date.distantPast

    init(journal: Journal, radio: Radio, courier: Courier) {
        self.journal = journal
        self.radio = radio
        self.courier = courier
        super.init()

        let device = UIDevice.current
        device.isBatteryMonitoringEnabled = true
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"
        journal.add(.app, "start", "запуск, \(radio.me), iOS \(device.systemVersion)", [
            "device": Self.model, "system": "iOS \(device.systemVersion)", "app": "probe \(version)", "name": radio.me,
        ])

        location.delegate = self
        location.desiredAccuracy = kCLLocationAccuracyBest
        location.pausesLocationUpdatesAutomatically = false
        location.showsBackgroundLocationIndicator = true

        let timer = Timer(timeInterval: Self.tick, repeats: true) { [weak self] _ in
            // Таймер живёт в главном потоке, но компилятор об этом не знает.
            MainActor.assumeIsolated { self?.check() }
        }
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    private func check() {
        let now = Date()
        let slept = now.timeIntervalSince(lastTick) - Self.tick
        if slept > Self.tick { journal.add(.app, "slept", "приложение спало \(Int(slept)) с", warn: true, ["seconds": "\(Int(slept))"]) }
        lastTick = now

        radio.beat()

        if now.timeIntervalSince(lastSummary) >= Self.summary {
            lastSummary = now
            // Меньше нуля, когда iOS не знает заряд.
            let level = UIDevice.current.batteryLevel
            let battery = level < 0 ? "?" : "\(Int(level * 100))"
            journal.add(.app, "summary", "батарея \(battery)%, GPS \(gps), на связи \(radio.connectedCount)", [
                "battery": battery, "gps": gps, "connected": "\(radio.connectedCount)", "peers": radio.summary,
            ])
            courier.send()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse:
            manager.allowsBackgroundLocationUpdates = true
            manager.startUpdatingLocation()
            journal.add(.gps, "on", "GPS включён")
        default:
            gps = "запрещён"
            journal.add(.gps, "denied", "GPS запрещён", warn: true)
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let fix = locations.last else { return }
        let now = Date()
        if let lastFix {
            let silence = now.timeIntervalSince(lastFix)
            if silence > Self.gap { journal.add(.gps, "silent", "GPS молчал \(Int(silence)) с", warn: true, ["seconds": "\(Int(silence))"]) }
        }
        lastFix = now
        // Сами координаты в журнал не пишем: его будут пересылать.
        gps = "±\(Int(fix.horizontalAccuracy)) м"
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        journal.add(.gps, "failed", "GPS: \(error.localizedDescription)", warn: true)
    }

    /// Например, iPhone15,2: по нему видно поколение Bluetooth.
    private static var model: String {
        var info = utsname()
        uname(&info)
        return withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
    }
}
