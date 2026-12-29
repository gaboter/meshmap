import SwiftUI

/// Части создаются после запуска приложения: журналу уже нужно его состояние.
@MainActor
final class ProbeDelegate: NSObject, UIApplicationDelegate {
    let journal = Journal()
    lazy var radio = Radio(journal: journal)
    lazy var courier = Courier(journal: journal, radio: radio)
    lazy var watch = Watch(journal: journal, radio: radio, courier: courier)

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
            ProbeScreen(journal: probe.journal, radio: probe.radio, watch: probe.watch, courier: probe.courier)
                .onOpenURL { probe.courier.open($0.absoluteString) }
        }
    }
}

struct ProbeScreen: View {
    @ObservedObject var journal: Journal
    @ObservedObject var radio: Radio
    @ObservedObject var watch: Watch
    @ObservedObject var courier: Courier
    @Environment(\.scenePhase) private var phase
    @State private var scanning = false

    var body: some View {
        NavigationStack {
            List {
                Section("Этот телефон") {
                    LabeledContent("Имя", value: radio.me)
                    LabeledContent("Bluetooth", value: radio.state)
                    LabeledContent("GPS", value: watch.gps)
                }
                Section {
                    LabeledContent("Журнал", value: courier.state)
                    if courier.link != nil {
                        Button("Отправить сейчас") { courier.send() }
                    }
                    Button("Сканировать QR-код") { scanning = true }
                    PasteButton(payloadType: String.self) { texts in
                        guard let text = texts.first else { return }
                        Task { @MainActor in courier.open(text) }
                    }
                } header: {
                    Text(courier.link.map { "Сервер «\($0.serverName)»" } ?? "Сервер")
                } footer: {
                    if courier.link == nil {
                        Text("Отсканируйте QR-код отряда или скопируйте ссылку и нажмите «Вставить».")
                    }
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
                }
                Section("Журнал") {
                    ShareLink("Отправить файлом", item: journal.file)
                    ForEach(journal.recent) { line in
                        Text(line.text).font(.caption.monospaced())
                    }
                }
            }
            .navigationTitle("meshmap проба")
            .sheet(isPresented: $scanning) {
                QrScreen { text in
                    scanning = false
                    courier.open(text)
                }
            }
            .onChange(of: phase) { if $0 == .active { courier.send() } }
        }
    }
}
