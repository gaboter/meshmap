import CryptoKit
import Foundation
import Meshmap

/// Шифр писем, журналов и карт сервера. CryptoKit из Kotlin не вызвать, поэтому между ними стоит этот класс.
final class CryptoKitSeal: SealCalls {
    func encrypt(key: Data, plain: Data) -> Data? {
        // Случайные байты CryptoKit берёт сам, а combined складывает всё в том же порядке, что и сервер.
        try? AES.GCM.seal(plain, using: SymmetricKey(data: key)).combined
    }

    func decrypt(key: Data, sealed: Data, context: Data) -> Data? {
        guard let box = try? AES.GCM.SealedBox(combined: sealed) else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: context)
    }
}
