import CoreBluetooth
import CryptoKit
import Foundation

/// Ссылка отряда. Формат описан в docs/SERVER_PROTOCOL.md, ключи выводятся как в core/crypto/src/squad.rs.
struct SquadLink {
    enum Problem: String, Error {
        case foreign = "Это не ссылка отряда"
        case newer = "Ссылка из более новой версии"
        case noSquad = "В ссылке нет отряда"
        case noServer = "В ссылке нет сервера"
    }

    /// По нему отряд виден в Bluetooth.
    let service: CBUUID
    /// Им закрыт журнал в пути.
    let filesKey: SymmetricKey
    let serverKey: Data
    let serverName: String
    let addresses: [String]

    init(_ text: String) throws {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let code = trimmed.split(separator: "#", maxSplits: 1).last.map(String.init) ?? ""
        let parts = code.split(separator: "~", maxSplits: 1, omittingEmptySubsequences: false)
        guard let squad = parts.first else { throw Problem.foreign }

        if squad.isEmpty { throw parts.count == 2 ? Problem.noSquad : Problem.foreign }
        let secret = SymmetricKey(data: try Self.secret(String(squad)))
        guard parts.count == 2 else { throw Problem.noServer }
        guard let card = Data(base64Link: String(parts[1])) else { throw Problem.foreign }

        var reader = Reader(card)
        serverKey = try reader.take(32)
        serverName = try reader.text()
        let count = try reader.take(1)[0]
        addresses = try (0..<count).map { _ in try reader.text() }
        guard !addresses.isEmpty else { throw Problem.noServer }

        filesKey = Self.derive(secret, "files", 32)
        var id = Self.derive(secret, "service", 16).withUnsafeBytes { [UInt8]($0) }
        id[6] = id[6] & 0x0F | 0x40
        id[8] = id[8] & 0x3F | 0x80
        service = CBUUID(data: Data(id))
    }

    private static func secret(_ squad: String) throws -> Data {
        let parts = squad.split(separator: ":", maxSplits: 1)
        guard parts.count == 2, parts[0].hasPrefix("MESHMAP"), let version = Int(parts[0].dropFirst(7)) else {
            throw Problem.foreign
        }
        guard version <= 2 else { throw Problem.newer }
        guard let bytes = Data(base64Link: String(parts[1])) else { throw Problem.foreign }
        var reader = Reader(bytes)
        return try reader.take(32)
    }

    private static func derive(_ secret: SymmetricKey, _ label: String, _ size: Int) -> SymmetricKey {
        HKDF<SHA256>.deriveKey(
            inputKeyMaterial: secret,
            salt: Data("meshmap/1".utf8),
            info: Data(label.utf8),
            outputByteCount: size
        )
    }
}

private struct Reader {
    private var rest: Data

    init(_ data: Data) { rest = data }

    mutating func take(_ count: Int) throws -> Data {
        guard rest.count >= count else { throw SquadLink.Problem.foreign }
        defer { rest = rest.dropFirst(count) }
        // Копия, чтобы индексы снова шли с нуля.
        return Data(rest.prefix(count))
    }

    mutating func text() throws -> String {
        let size = try take(2)
        guard let text = String(data: try take(Int(size[0]) << 8 | Int(size[1])), encoding: .utf8) else {
            throw SquadLink.Problem.foreign
        }
        return text
    }
}

private extension Data {
    /// Base64 для ссылок, без знаков «=» в конце.
    init?(base64Link text: String) {
        let plain = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        self.init(base64Encoded: plain + String(repeating: "=", count: (4 - plain.count % 4) % 4))
    }
}
