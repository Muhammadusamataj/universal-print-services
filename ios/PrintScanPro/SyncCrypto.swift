import CommonCrypto
import CryptoKit
import Foundation

/// Decrypts the Android app's E2EE sync folder on iOS.
/// Format: PBKDF2-HMAC-SHA256 (310,000) -> AES-GCM key unwrap -> AES-GCM payload
/// "PSV1" + 12-byte IV + ciphertext (4-byte big-endian name length + name + bytes).
enum SyncCrypto {
    static let iterations: UInt32 = 310_000

    static func deriveKek(secret: String, salt: Data) -> SymmetricKey {
        var derived = Data(count: 32)
        let password = Data(secret.utf8)
        derived.withUnsafeMutableBytes { out in
            salt.withUnsafeBytes { saltBytes in
                password.withUnsafeBytes { passwordBytes in
                    _ = CCKeyDerivationPBKDF(
                        CCPBKDFAlgorithm(kCCPBKDF2),
                        passwordBytes.baseAddress?.assumingMemoryBound(to: Int8.self),
                        passwordBytes.count,
                        saltBytes.baseAddress?.assumingMemoryBound(to: UInt8.self),
                        saltBytes.count,
                        CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                        iterations,
                        out.baseAddress?.assumingMemoryBound(to: UInt8.self),
                        32
                    )
                }
            }
        }
        return SymmetricKey(data: derived)
    }

    static func unwrapMasterKey(wrapped: Data, secret: String, salt: Data) throws -> SymmetricKey {
        let box = try AES.GCM.SealedBox(combined: wrapped)
        let raw = try AES.GCM.open(box, using: deriveKek(secret: secret, salt: salt))
        return SymmetricKey(data: raw)
    }

    static func decryptFile(_ data: Data, using key: SymmetricKey) throws -> (name: String, content: Data) {
        guard data.count > 4 + 12 + 16, data.prefix(4) == Data("PSV1".utf8) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let box = try AES.GCM.SealedBox(combined: data.dropFirst(4))
        let plain = try AES.GCM.open(box, using: key)
        guard plain.count >= 4 else { throw CocoaError(.fileReadCorruptFile) }
        let length = plain.prefix(4).reduce(0) { ($0 << 8) | Int($1) }
        guard length > 0, 4 + length <= plain.count else { throw CocoaError(.fileReadCorruptFile) }
        let name = String(decoding: plain.dropFirst(4).prefix(length), as: UTF8.self)
        return (name, Data(plain.dropFirst(4 + length)))
    }
}
