import Meshmap
import SwiftUI

@main
struct MeshmapApp: App {
    var body: some Scene {
        WindowGroup {
            Screens().ignoresSafeArea()
        }
    }
}

private struct Screens: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return IosAppKt.probeViewController(core: RustCore(), database: folder.appendingPathComponent("probe.db").path)
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
