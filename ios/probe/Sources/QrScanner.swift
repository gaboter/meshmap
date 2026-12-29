import AVFoundation
import SwiftUI

/// Окно камеры: ищет QR-код отряда и отдаёт ссылку из него.
struct QrScreen: View {
    let onFound: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var allowed: Bool?

    var body: some View {
        NavigationStack {
            Group {
                switch allowed {
                case true?: QrCamera(onFound: onFound).ignoresSafeArea(edges: .bottom)
                case false?: Text("Нет доступа к камере. Разрешите его в настройках iPhone.").padding()
                case nil: ProgressView()
                }
            }
            .navigationTitle("QR-код отряда")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Закрыть") { dismiss() } }
        }
        .task { allowed = await AVCaptureDevice.requestAccess(for: .video) }
    }
}

private struct QrCamera: UIViewControllerRepresentable {
    let onFound: (String) -> Void

    func makeUIViewController(context: Context) -> QrCameraController { QrCameraController(onFound: onFound) }
    func updateUIViewController(_ controller: QrCameraController, context: Context) {}
}

private final class QrCameraController: UIViewController, @preconcurrency AVCaptureMetadataOutputObjectsDelegate {
    private let onFound: (String) -> Void
    private let session = AVCaptureSession()
    /// Камера запускается долго, поэтому не в главном потоке.
    private let queue = DispatchQueue(label: "meshmap-camera")
    private lazy var picture = AVCaptureVideoPreviewLayer(session: session)
    private var found = false

    init(onFound: @escaping (String) -> Void) {
        self.onFound = onFound
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("не используется") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        guard let camera = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: camera), session.canAddInput(input) else { return }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        picture.videoGravity = .resizeAspectFill
        view.layer.addSublayer(picture)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        picture.frame = view.bounds
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        queue.async { [session] in session.startRunning() }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        queue.async { [session] in session.stopRunning() }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput objects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !found, let text = objects.lazy.compactMap({ ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }).first else { return }
        found = true
        onFound(text)
    }
}
