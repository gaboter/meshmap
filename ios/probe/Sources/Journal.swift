import UIKit

/// Журнал в том же виде, что у приложения и сервера: docs/SERVER_PROTOCOL.md, раздел «Журнал».
/// Пишет в файл сразу: iOS может закрыть приложение без предупреждения.
final class Journal: ObservableObject {
    enum Part: String { case app, gps, bluetooth, server }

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
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    init() {
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        file = folder.appendingPathComponent("meshmap-probe.jsonl")
        if !FileManager.default.fileExists(atPath: file.path) {
            // Файл должен открываться и на заблокированном телефоне.
            FileManager.default.createFile(
                atPath: file.path,
                contents: nil,
                attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
            )
        }
    }

    func add(_ part: Part, _ event: String, _ text: String, warn: Bool = false, _ data: [String: String] = [:]) {
        let now = Date()
        let hidden = UIApplication.shared.applicationState == .background
        count += 1
        recent.insert(Line(id: count, text: "\(clock.string(from: now)) \(hidden ? "фон  " : "экран") \(text)"), at: 0)
        if recent.count > 100 { recent.removeLast() }

        let line: [String: Any] = [
            "at": Int64(now.timeIntervalSince1970 * 1000),
            "level": warn ? "warn" : "info",
            "part": part.rawValue,
            "event": event,
            "text": text,
            "data": data.merging(["place": hidden ? "background" : "screen"]) { own, _ in own },
        ]
        guard let json = try? JSONSerialization.data(withJSONObject: line, options: .sortedKeys),
              let handle = try? FileHandle(forWritingTo: file) else { return }
        defer { try? handle.close() }
        _ = try? handle.seekToEnd()
        try? handle.write(contentsOf: json + Data("\n".utf8))
    }

    /// Только целые строки.
    func read(from start: Int, upTo limit: Int) -> Data {
        guard let handle = try? FileHandle(forReadingFrom: file) else { return Data() }
        defer { try? handle.close() }
        guard (try? handle.seek(toOffset: UInt64(start))) != nil,
              let data = try? handle.read(upToCount: limit),
              let end = data.lastIndex(of: UInt8(ascii: "\n")) else { return Data() }
        return data[...end]
    }
}
