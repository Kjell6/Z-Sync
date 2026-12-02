import CryptoKit
import XCTest

@testable import ZenCompanion

/// Web Push encryption, pinned to the RFCs: RFC 8291 Appendix A for the
/// aes128gcm message Firefox sends, RFC 8188 section 3 for the content-coding
/// layer on its own. Vectors are copied from the RFC text.
final class WebPushECETests: XCTestCase {
    /// RFC 8291 section 5, the complete message as base64url.
    private let rfc8291Message =
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
        + "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT"
        + "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN"

    /// RFC 8291 section 5 keys and plaintext.
    private let rfc8291ReceiverPrivate = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94"
    private let rfc8291SenderPrivate = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"
    private let rfc8291Salt = "DGv6ra1nlYgDCS1FRnbzlw"
    private let rfc8291AuthSecret = "BTBZMqHH6r4Tts7J_aSIgg"
    private let rfc8291Plaintext = "When I grow up, I want to be a watermelon"

    private func data(_ base64url: String) throws -> Data {
        try XCTUnwrap(Data(base64URL: base64url), "not base64url: \(base64url)")
    }

    private func key(_ base64url: String) throws -> P256.KeyAgreement.PrivateKey {
        try P256.KeyAgreement.PrivateKey(rawRepresentation: try data(base64url))
    }

    // MARK: - RFC 8291

    /// Encrypting with the Appendix A sender key and salt must produce the
    /// exact message from section 5, and that message must decrypt back.
    func testRFC8291AppendixAEncryptsExactMessage() throws {
        let receiver = try key(rfc8291ReceiverPrivate)
        let sender = try key(rfc8291SenderPrivate)
        let authSecret = try data(rfc8291AuthSecret)

        let encrypted = try WebPushECE.encrypt(
            Data(rfc8291Plaintext.utf8),
            receiverPublicKey: receiver.publicKey.x963Representation,
            authSecret: authSecret,
            senderPrivateKey: sender,
            salt: try data(rfc8291Salt)
        )

        XCTAssertEqual(encrypted, try data(rfc8291Message))
        XCTAssertEqual(
            try WebPushECE.decrypt(encrypted, privateKey: receiver, authSecret: authSecret),
            Data(rfc8291Plaintext.utf8)
        )
    }

    // MARK: - RFC 8188

    /// Section 3.1: one record, record size 4096, empty key id.
    func testRFC8188Section31DecryptsContentCoding() throws {
        let body = try data(
            "I1BsxtFttlv3u_Oo94xnmwAAEAAA-NAVub2qFgBEuQKRapoZu-IxkIva3MEB1PD-"
            + "ly8Thjg"
        )
        let ikm = try data("yqdlZ-tYemfogSmv7Ws5PQ")
        XCTAssertEqual(try WebPushECE.decryptRecords(body, ikm: ikm), Data("I am the walrus".utf8))
    }

    /// Section 3.2: two records of 25 octets and a two-byte key id.
    func testRFC8188Section32DecryptsMultipleRecords() throws {
        let body = try data(
            "uNCkWiNYzKTnBN9ji3-qWAAAABkCYTHOG8chz_gnvgOqdGYovxyjuqRyJFjEDyoF"
            + "1Fvkj6hQPdPHI51OEUKEpgz3SsLWIqS_uA"
        )
        let ikm = try data("BO3ZVPxUlnLORbVGMpbT1Q")
        XCTAssertEqual(try WebPushECE.decryptRecords(body, ikm: ikm), Data("I am the walrus".utf8))
    }

    // MARK: - Round trips

    func testRoundTripWithRandomKeys() throws {
        let receiver = P256.KeyAgreement.PrivateKey()
        let authSecret = try SyncCrypto.secureRandomBytes(16)
        let plaintext = Data(#"{"entries":[{"title":"Example","url":"https://example.com"}],"flowID":"abc123def456","streamID":"abc123def456"}"#.utf8)

        let encrypted = try WebPushECE.encrypt(
            plaintext,
            receiverPublicKey: receiver.publicKey.x963Representation,
            authSecret: authSecret
        )
        XCTAssertEqual(
            try WebPushECE.decrypt(encrypted, privateKey: receiver, authSecret: authSecret),
            plaintext
        )
    }

    func testRoundTripAcrossRecords() throws {
        let receiver = P256.KeyAgreement.PrivateKey()
        let authSecret = try SyncCrypto.secureRandomBytes(16)
        let plaintext = Data((0..<100).map { UInt8($0 % 251) })

        let encrypted = try WebPushECE.encrypt(
            plaintext,
            receiverPublicKey: receiver.publicKey.x963Representation,
            authSecret: authSecret,
            recordSize: 32
        )
        XCTAssertEqual(
            try WebPushECE.decrypt(encrypted, privateKey: receiver, authSecret: authSecret),
            plaintext
        )
    }

    func testEmptyPlaintextRoundTrips() throws {
        let receiver = P256.KeyAgreement.PrivateKey()
        let authSecret = try SyncCrypto.secureRandomBytes(16)

        let encrypted = try WebPushECE.encrypt(
            Data(),
            receiverPublicKey: receiver.publicKey.x963Representation,
            authSecret: authSecret
        )
        XCTAssertEqual(try WebPushECE.decrypt(encrypted, privateKey: receiver, authSecret: authSecret), Data())
    }

    // MARK: - Failures

    func testTamperedMessageThrows() throws {
        let receiver = P256.KeyAgreement.PrivateKey()
        let authSecret = try SyncCrypto.secureRandomBytes(16)
        var encrypted = try WebPushECE.encrypt(
            Data("payload".utf8),
            receiverPublicKey: receiver.publicKey.x963Representation,
            authSecret: authSecret
        )
        // Flip a bit in the ciphertext body, after the 86-byte header.
        encrypted[encrypted.count - 20] ^= 0x01
        XCTAssertThrowsError(
            try WebPushECE.decrypt(encrypted, privateKey: receiver, authSecret: authSecret)
        )
    }

    func testWrongAuthSecretThrows() throws {
        let receiver = P256.KeyAgreement.PrivateKey()
        let encrypted = try WebPushECE.encrypt(
            Data("payload".utf8),
            receiverPublicKey: receiver.publicKey.x963Representation,
            authSecret: try SyncCrypto.secureRandomBytes(16)
        )
        XCTAssertThrowsError(
            try WebPushECE.decrypt(encrypted, privateKey: receiver, authSecret: try SyncCrypto.secureRandomBytes(16))
        )
    }

    func testMalformedKeyAndMessageThrow() throws {
        XCTAssertThrowsError(
            try WebPushECE.encrypt(Data(), receiverPublicKey: Data(repeating: 0x01, count: 65), authSecret: Data(repeating: 0x02, count: 16))
        )
        XCTAssertThrowsError(
            try WebPushECE.decrypt(Data([0x00]), privateKey: P256.KeyAgreement.PrivateKey(), authSecret: Data(repeating: 0x02, count: 16))
        )
    }
}
