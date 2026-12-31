import CryptoKit
import Foundation

// В links.txt выдуманные отряды: ссылка, идентификатор для Bluetooth и ключ журнала из core/crypto.
// Второй отряд со сменённым кодом.
let lines = try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8).split(separator: "\n")
for (number, line) in lines.enumerated() {
    let parts = line.split(separator: " ").map(String.init)
    let link = try SquadLink(parts[0])
    let service = link.service.uuidString.replacingOccurrences(of: "-", with: "")
    let files = link.filesKey.withUnsafeBytes { $0.map { String(format: "%02X", $0) }.joined() }
    let right = service == parts[1] && files == parts[2]
    print("отряд \(number + 1): \(right ? "совпало" : "НЕ совпало, \(service) \(files)")")
    if !right { exit(1) }
}
