import SwiftUI

/// Части создаются после запуска приложения: журналу уже нужно его состояние.
final class ProbeDelegate: NSObject, UIApplicationDelegate {
    let journal = Journal()
    lazy var radio = Radio(journal: journal)
    lazy var watch = Watch(journal: journal, radio: radio)

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?
    ) -> Bool {
        _ = watch
        return true
    }
}

@main
struct ProbeApp: App {
    @UIApplicationDelegateAdaptor private var probe: ProbeDelegate

    var body: some Scene {
        WindowGroup {
            ProbeScreen(journal: probe.journal, radio: probe.radio, watch: probe.watch)
        }
    }
}

struct ProbeScreen: View {
    @ObservedObject var journal: Journal
    @ObservedObject var radio: Radio
    @ObservedObject var watch: Watch

    var body: some View {
        NavigationStack {
            List {
                Section("Этот телефон") {
                    LabeledContent("Имя", value: radio.me)
                    LabeledContent("Bluetooth", value: radio.state)
                    LabeledContent("GPS", value: watch.gps)
                }
                Section("Рядом") {
                    if radio.peers.isEmpty {
                        Text("Пока никого").foregroundStyle(.secondary)
                    }
                    ForEach(radio.peers) { peer in
                        LabeledContent(peer.name) {
                            Text(peer.connected ? "на связи, \(peer.rssi) дБм" : "нет связи")
                                .foregroundStyle(peer.connected ? .green : .red)
                        }
                    }
                    Button(radio.searchingAndroid ? "Ищу…" : "Найти meshmap на Android") {
                        radio.searchAndroid()
                    }
                    .disabled(radio.searchingAndroid)
                }
                Section("Журнал") {
                    ShareLink("Отправить журнал", item: journal.file)
                    ForEach(journal.recent) { line in
                        Text(line.text).font(.caption.monospaced())
                    }
                }
            }
            .navigationTitle("meshmap проба")
        }
    }
}
