import Foundation

enum Gzip {
    /// iOS сжимает без обёртки gzip, поэтому заголовок и контрольную сумму добавляем сами.
    static func pack(_ data: Data) throws -> Data {
        var packed = Data([0x1F, 0x8B, 8, 0, 0, 0, 0, 0, 0, 0xFF])
        packed.append(try (data as NSData).compressed(using: .zlib) as Data)
        for value in [checksum(data), UInt32(truncatingIfNeeded: data.count)] {
            withUnsafeBytes(of: value.littleEndian) { packed.append(contentsOf: $0) }
        }
        return packed
    }

    private static func checksum(_ data: Data) -> UInt32 {
        var sum = UInt32.max
        for byte in data {
            sum ^= UInt32(byte)
            for _ in 0..<8 {
                let odd = sum & 1 == 1
                sum >>= 1
                if odd { sum ^= 0xEDB8_8320 }
            }
        }
        return ~sum
    }
}
