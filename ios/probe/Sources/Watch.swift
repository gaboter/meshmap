import CoreLocation
import UIKit

/// GPS не даёт iOS усыпить приложение. Заодно следит, не усыпила ли она его всё-таки.
final class Watch: NSObject, ObservableObject, CLLocationManagerDelegate {
    private static let tick: TimeInterval = 10
    private static let gap: TimeInterval = 30
    private static let summary: TimeInterval = 5 * 60

    @Published private(set) var gps = "ждём"

    private let journal: Journal
    private let radio: Radio
    private let location = CLLocationManager()
    private var timer: Timer?
    private var lastTick = Date()
    private var lastFix: Date?
    private var lastSummary = Date.distantPast

    init(journal: Journal, radio: Radio) {
        self.journal = journal
        self.radio = radio
        super.init()

        let device = UIDevice.current
        device.isBatteryMonitoringEnabled = true
        journal.add("запуск, \(radio.me), iOS \(device.systemVersion)")

        location.delegate = self
        location.desiredAccuracy = kCLLocationAccuracyBest
        location.pausesLocationUpdatesAutomatically = false
        location.showsBackgroundLocationIndicator = true

        let timer = Timer(timeInterval: Self.tick, repeats: true) { [weak self] _ in self?.check() }
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    private func check() {
        let now = Date()
        let slept = now.timeIntervalSince(lastTick) - Self.tick
        if slept > Self.tick { journal.add("приложение спало \(Int(slept)) с") }
        lastTick = now

        radio.beat()

        if now.timeIntervalSince(lastSummary) >= Self.summary {
            lastSummary = now
            let battery = Int(UIDevice.current.batteryLevel * 100)
            journal.add("сводка: батарея \(battery)%, GPS \(gps), на связи \(radio.connectedCount)")
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse:
            manager.allowsBackgroundLocationUpdates = true
            manager.startUpdatingLocation()
            journal.add("GPS включён")
        default:
            gps = "запрещён"
            journal.add("GPS запрещён")
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let fix = locations.last else { return }
        let now = Date()
        if let lastFix {
            let silence = now.timeIntervalSince(lastFix)
            if silence > Self.gap { journal.add("GPS молчал \(Int(silence)) с") }
        }
        lastFix = now
        // Сами координаты в журнал не пишем: его будут пересылать.
        gps = "±\(Int(fix.horizontalAccuracy)) м"
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        journal.add("GPS: \(error.localizedDescription)")
    }
}
