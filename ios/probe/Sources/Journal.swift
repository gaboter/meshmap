import UIKit

/// Пишет события в файл сразу: iOS может закрыть приложение без предупреждения.
final class Journal: ObservableObject {
    struct Line: Identifiable {
        let id: Int
        let text: String
    }

    @Published private(set) var recent: [Line] = []

    let file: URL
    private var count = 0
    private let clock: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "dd.MM HH:mm:ss"
        return formatter
    }()

    init() {
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        file = folder.appendingPathComponent("meshmap-probe.txt")
        if !FileManager.default.fileExists(atPath: file.path) {
            // Файл должен открываться и на заблокированном телефоне.
            FileManager.default.createFile(
                atPath: file.path,
                contents: nil,
                attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
            )
        }
    }

    func add(_ text: String) {
        let place = UIApplication.shared.applicationState == .background ? "фон  " : "экран"
        let line = "\(clock.string(from: Date())) \(place) \(text)"
        count += 1
        recent.insert(Line(id: count, text: line), at: 0)
        if recent.count > 100 { recent.removeLast() }

        guard let handle = try? FileHandle(forWritingTo: file) else { return }
        defer { try? handle.close() }
        _ = try? handle.seekToEnd()
        try? handle.write(contentsOf: Data((line + "\n").utf8))
    }
}
