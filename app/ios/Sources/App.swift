import Meshmap
import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    private var meshmap: IosApp?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        let meshmap = IosApp(core: RustCore(), seal: CryptoKitSeal(), boards: MapLibreBoards())
        self.meshmap = meshmap

        let window = UIWindow(frame: UIScreen.main.bounds)
        window.backgroundColor = UIColor(named: "LaunchBackground")
        window.rootViewController = meshmap.screen()
        window.makeKeyAndVisible()
        self.window = window
        return true
    }

    func application(_ app: UIApplication, open url: URL, options: [UIApplication.OpenURLOptionsKey: Any] = [:]) -> Bool {
        meshmap?.open(link: url.absoluteString)
        return true
    }
}
