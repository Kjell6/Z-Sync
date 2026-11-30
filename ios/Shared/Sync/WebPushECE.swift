import CryptoKit
import Foundation

/// Web Push message encryption: RFC 8291 key agreement on top of the RFC 8188
/// "aes128gcm" content coding. Firefox's Send Tab delivers its payload this
/// way, so the only reader of an encrypted tab is the target device.
///
/// The message is a header (`salt(16)`, `rs(4, big-endian)`, `idlen(1)`,
/// `keyid(idlen)` — the sender's P-256 public key) followed by one or more
/// AES-128-GCM records. Each record ends with a padding delimiter: `0x01` for
/// every record but the last, `0x02` for the last one.
enum WebPushECE {
    enum Failure: LocalizedError {
        case badKey
        case badMessage

        var errorDescription: String? {
            switch self {
            case .badKey: "The other device's key is malformed."
            case .badMessage: "The encrypted message is malformed."
            }
        }
    }

    /// Firefox writes this; readers accept any record size of at least 18.
    static let defaultRecordSize = 4096

    /// Encrypts `plaintext` for the receiver's P-256 public key (65 bytes,
    /// uncompressed) and 16-byte auth secret.
    ///
    /// `senderPrivateKey` and `salt` exist so the RFC 8291 Appendix A vector
    /// can drive a fixed encryption; production callers leave both out.
    static func encrypt(
        _ plaintext: Data,
        receiverPublicKey: Data,
        authSecret: Data,
        senderPrivateKey: P256.KeyAgreement.PrivateKey = P256.KeyAgreement.PrivateKey(),
        salt: Data? = nil,
        recordSize: Int = defaultRecordSize
    ) throws -> Data {
        guard authSecret.count == 16 else { throw Failure.badKey }
        guard receiverPublicKey.count == 65,
              let receiver = try? P256.KeyAgreement.PublicKey(x963Representation: receiverPublicKey)
        else { throw Failure.badKey }
        let recordSalt = try salt ?? SyncCrypto.secureRandomBytes(16)
        guard recordSalt.count == 16 else { throw Failure.badMessage }

        let senderKey = senderPrivateKey.publicKey.x963Representation
        let shared = try senderPrivateKey.sharedSecretFromKeyAgreement(with: receiver)
        let ikm = inputKeyingMaterial(
            shared: shared,
            authSecret: authSecret,
            receiverKey: receiverPublicKey,
            senderKey: senderKey
        )
        return try sealRecords(
            plaintext,
            ikm: ikm,
            salt: recordSalt,
            recordSize: recordSize,
            keyID: senderKey
        )
    }

    /// Decrypts an RFC 8291 message addressed to `privateKey`.
    static func decrypt(
        _ message: Data,
        privateKey: P256.KeyAgreement.PrivateKey,
        authSecret: Data
    ) throws -> Data {
        let header = try parseHeader(message)
        guard header.keyID.count == 65,
              let sender = try? P256.KeyAgreement.PublicKey(x963Representation: header.keyID)
        else { throw Failure.badKey }
        let shared = try privateKey.sharedSecretFromKeyAgreement(with: sender)
        let ikm = inputKeyingMaterial(
            shared: shared,
            authSecret: authSecret,
            receiverKey: privateKey.publicKey.x963Representation,
            senderKey: header.keyID
        )
        return try openRecords(header, ikm: ikm)
    }

    /// The RFC 8188 content-coding layer alone: the input-keying material is
    /// supplied directly instead of being derived from RFC 8291.
    static func decryptRecords(_ body: Data, ikm: Data) throws -> Data {
        try openRecords(try parseHeader(body), ikm: ikm)
    }

    // MARK: - RFC 8291 key schedule

    /// RFC 8291 section 3.4: the "ua" public key is the receiver's, the "as"
    /// public key the sender's.
    private static func inputKeyingMaterial(
        shared: SharedSecret,
        authSecret: Data,
        receiverKey: Data,
        senderKey: Data
    ) -> Data {
        var info = Data("WebPush: info".utf8)
        info.append(0)
        info.append(receiverKey)
        info.append(senderKey)
        return shared.hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: authSecret,
            sharedInfo: info,
            outputByteCount: 32
        ).withUnsafeBytes { Data($0) }
    }

    // MARK: - RFC 8188 content coding

    private struct Header {
        let salt: Data
        let recordSize: Int
        let keyID: Data
        /// The record bytes that follow the header.
        let body: Data
    }

    private static func parseHeader(_ message: Data) throws -> Header {
        let bytes = [UInt8](message)
        guard bytes.count >= 21 else { throw Failure.badMessage }
        let salt = Data(bytes[0..<16])
        let recordSize = bytes[16..<20].reduce(0) { ($0 << 8) | Int($1) }
        guard recordSize >= 18 else { throw Failure.badMessage }
        let idLength = Int(bytes[20])
        let headerLength = 21 + idLength
        // A record always holds at least a delimiter and the 16-byte tag.
        guard bytes.count >= headerLength + 17 else { throw Failure.badMessage }
        return Header(
            salt: salt,
            recordSize: recordSize,
            keyID: Data(bytes[21..<headerLength]),
            body: Data(bytes[headerLength...])
        )
    }

    private static func contentKeys(ikm: Data, salt: Data) -> (cek: SymmetricKey, nonce: Data) {
        let prk = HKDF<SHA256>.extract(inputKeyMaterial: SymmetricKey(data: ikm), salt: salt)
        let cek = HKDF<SHA256>.expand(
            pseudoRandomKey: prk,
            info: Data("Content-Encoding: aes128gcm\0".utf8),
            outputByteCount: 16
        )
        let nonce = HKDF<SHA256>.expand(
            pseudoRandomKey: prk,
            info: Data("Content-Encoding: nonce\0".utf8),
            outputByteCount: 12
        )
        return (cek, nonce.withUnsafeBytes { Data($0) })
    }

    private static func sealRecords(
        _ plaintext: Data,
        ikm: Data,
        salt: Data,
        recordSize: Int,
        keyID: Data
    ) throws -> Data {
        // A record carries at most rs-17 bytes of content: the delimiter and
        // the 16-byte tag take the rest.
        guard recordSize >= 18 else { throw Failure.badMessage }
        let (cek, nonceBase) = contentKeys(ikm: ikm, salt: salt)
        let maxChunk = recordSize - 17

        var out = Data()
        out.append(salt)
        var bigEndianSize = UInt32(recordSize).bigEndian
        withUnsafeBytes(of: &bigEndianSize) { out.append(contentsOf: $0) }
        guard keyID.count <= 255 else { throw Failure.badMessage }
        out.append(UInt8(keyID.count))
        out.append(keyID)

        var remaining = plaintext[...]
        var sequence: UInt64 = 0
        repeat {
            let take = min(remaining.count, maxChunk)
            var padded = Data(remaining.prefix(take))
            remaining = remaining.dropFirst(take)
            let isLast = remaining.isEmpty
            padded.append(isLast ? 0x02 : 0x01)
            if !isLast {
                padded.append(Data(repeating: 0, count: recordSize - 16 - padded.count))
            }
            let sealed = try AES.GCM.seal(
                padded,
                using: cek,
                nonce: AES.GCM.Nonce(data: recordNonce(base: nonceBase, sequence: sequence))
            )
            out.append(sealed.ciphertext)
            out.append(sealed.tag)
            sequence += 1
        } while !remaining.isEmpty

        return out
    }

    private static func openRecords(_ header: Header, ikm: Data) throws -> Data {
        let (cek, nonceBase) = contentKeys(ikm: ikm, salt: header.salt)
        let bytes = [UInt8](header.body)
        var offset = 0
        var sequence: UInt64 = 0
        var output = Data()

        while offset < bytes.count {
            let remaining = bytes.count - offset
            let length = min(header.recordSize, remaining)
            // The last record can be as short as a delimiter plus the tag.
            guard length >= 17 else { throw Failure.badMessage }
            let isLast = remaining == length
            let chunk = Data(bytes[offset..<(offset + length)])
            offset += length

            let box = try AES.GCM.SealedBox(
                nonce: AES.GCM.Nonce(data: recordNonce(base: nonceBase, sequence: sequence)),
                ciphertext: chunk.dropLast(16),
                tag: chunk.suffix(16)
            )
            let padded = [UInt8](try AES.GCM.open(box, using: cek))
            output.append(try stripPadding(padded, isLast: isLast))
            sequence += 1
        }

        return output
    }

    /// Removes the zero padding and the delimiter. RFC 8188 section 2: the
    /// delimiter is the last non-zero octet and must be `0x02` on the last
    /// record and `0x01` on every other one.
    private static func stripPadding(_ record: [UInt8], isLast: Bool) throws -> Data {
        var end = record.count
        while end > 0 && record[end - 1] == 0 {
            end -= 1
        }
        guard end > 0 else { throw Failure.badMessage }
        guard record[end - 1] == (isLast ? 0x02 : 0x01) else { throw Failure.badMessage }
        return Data(record[0..<(end - 1)])
    }

    /// Nonce = base XOR record sequence number (96-bit big-endian).
    private static func recordNonce(base: Data, sequence: UInt64) throws -> Data {
        guard base.count == 12 else { throw Failure.badMessage }
        var block = [UInt8](repeating: 0, count: 12)
        withUnsafeBytes(of: sequence.bigEndian) { raw in
            for (offset, byte) in raw.enumerated() {
                block[4 + offset] = byte
            }
        }
        return Data(zip(base, block).map { $0 ^ $1 })
    }
}

extension Data {
    /// Base64url without padding, as Firefox Accounts writes it.
    var base64URLNoPad: String {
        base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    /// Reads base64url with or without padding.
    init?(base64URL string: String) {
        var text = string
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        while text.count % 4 != 0 {
            text += "="
        }
        self.init(base64Encoded: text)
    }
}
