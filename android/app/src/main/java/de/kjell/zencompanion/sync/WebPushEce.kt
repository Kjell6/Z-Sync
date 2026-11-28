package de.kjell.zencompanion.sync

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Web Push message encryption (RFC 8291) in the `aes128gcm` content coding
 * (RFC 8188) — what Firefox's Send Tab uses for the tab it delivers.
 *
 * The app only ever writes a single record (a sent tab is a few hundred
 * bytes); the reader accepts any number of records, so a Firefox package that
 * spans more than one record still decrypts.
 *
 * Everything is JCA (`javax.crypto` / `java.security`): P-256 ECDH and
 * AES-128-GCM. The only hand-written math is the P-256 point multiplication
 * used to derive a public key from a raw private scalar, which the RFC 8291
 * Appendix A vector needs (the sender key is given, not generated).
 */
object WebPushEce {
    /** A malformed or unauthentic message; never carries plaintext. */
    class Failure(message: String) : Exception(message)

    private const val TAG_SIZE = 16
    private const val HEADER_FIXED_SIZE = 21
    private const val DELIMITER_LAST = 0x02
    private const val DELIMITER_MORE = 0x01
    private const val DEFAULT_RECORD_SIZE = 4096
    private const val MAX_RECORD_SIZE = 1 shl 24

    private val random = SecureRandom()

    /**
     * Encrypts [plaintext] for the receiver's uncompressed P-256 public key
     * (65 bytes) and 16-byte [authSecret]. [senderKeyPair] and [salt] exist so
     * the RFC 8291 vector can drive them; production uses fresh values.
     */
    fun encrypt(
        plaintext: ByteArray,
        receiverPublicKey: ByteArray,
        authSecret: ByteArray,
        senderKeyPair: Pair<ByteArray, ByteArray>? = null,
        salt: ByteArray? = null,
        rs: Int = DEFAULT_RECORD_SIZE,
    ): ByteArray {
        if (authSecret.size != 16) throw Failure("bad auth secret")
        val receiver = P256.decode(receiverPublicKey)
        if (!P256.isOnCurve(receiver)) throw Failure("receiver key is not on the curve")
        val (senderPrivate, senderPublic) = senderKeyPair ?: P256.generateKeyPair()
        if (senderPrivate.size != 32) throw Failure("bad sender key")
        if (senderPublic.size != 65) throw Failure("bad sender public key")
        val shared = P256.ecdh(senderPrivate, receiverPublicKey)
        val recordSalt = salt ?: ByteArray(16).also { random.nextBytes(it) }
        if (recordSalt.size != 16) throw Failure("bad salt")
        val (key, nonce) = contentKeys(
            ikm = ikm(shared, authSecret, receiverPublicKey, senderPublic),
            salt = recordSalt,
        )
        // The one (last) record ends with the 0x02 delimiter and no padding.
        val padded = plaintext + byteArrayOf(DELIMITER_LAST.toByte())
        val recordSize = maxOf(rs, padded.size + TAG_SIZE)
        val sealed = gcm(key, nonce, padded, encrypt = true)
        val out = ByteArray(HEADER_FIXED_SIZE + senderPublic.size + sealed.size)
        System.arraycopy(recordSalt, 0, out, 0, 16)
        out[16] = (recordSize ushr 24).toByte()
        out[17] = (recordSize ushr 16).toByte()
        out[18] = (recordSize ushr 8).toByte()
        out[19] = recordSize.toByte()
        out[20] = senderPublic.size.toByte()
        System.arraycopy(senderPublic, 0, out, HEADER_FIXED_SIZE, senderPublic.size)
        System.arraycopy(sealed, 0, out, HEADER_FIXED_SIZE + senderPublic.size, sealed.size)
        return out
    }

    /**
     * Decrypts a message addressed to [privateKey] (32-byte scalar) whose
     * public key is [publicKey] (65 bytes), with the matching 16-byte
     * [authSecret]. Throws [Failure] on anything malformed or unauthentic.
     */
    fun decrypt(
        message: ByteArray,
        privateKey: ByteArray,
        publicKey: ByteArray,
        authSecret: ByteArray,
    ): ByteArray {
        if (authSecret.size != 16) throw Failure("bad auth secret")
        if (privateKey.size != 32) throw Failure("bad private key")
        val receiver = P256.decode(publicKey)
        if (!P256.isOnCurve(receiver)) throw Failure("receiver key is not on the curve")
        val header = parseHeader(message)
        if (header.keyId.size != 65) throw Failure("bad key id")
        val shared = P256.ecdh(privateKey, header.keyId)
        return decryptRecords(message, ikm(shared, authSecret, publicKey, header.keyId))
    }

    /**
     * The RFC 8188 record layer alone: parses the content-coding header of
     * [body] and decrypts every record with input-keying material [ikm]. This
     * is the entry point the RFC 8188 §3.1/§3.2 vectors exercise.
     */
    internal fun decryptRecords(body: ByteArray, ikm: ByteArray): ByteArray {
        val header = parseHeader(body)
        val (key, baseNonce) = contentKeys(ikm, header.salt)
        val data = body.copyOfRange(header.headerLength, body.size)
        if (data.size < TAG_SIZE + 1) throw Failure("message too short")
        val out = ByteArrayOutputStream(data.size)
        var offset = 0
        var sequence = 0L
        while (offset < data.size) {
            val length = minOf(header.recordSize, data.size - offset)
            if (length <= TAG_SIZE) throw Failure("record too short")
            val isLast = offset + length == data.size
            val nonce = nonceFor(baseNonce, sequence)
            val plain = gcm(key, nonce, data.copyOfRange(offset, offset + length), encrypt = false)
            // Padding is zeros after the delimiter: 0x02 ends the message,
            // 0x01 says another record follows.
            var end = plain.size
            while (end > 0 && plain[end - 1] == 0.toByte()) end--
            if (end == 0) throw Failure("missing padding delimiter")
            val expected = if (isLast) DELIMITER_LAST else DELIMITER_MORE
            if ((plain[end - 1].toInt() and 0xff) != expected) throw Failure("bad padding delimiter")
            out.write(plain, 0, end - 1)
            offset += length
            sequence++
        }
        return out.toByteArray()
    }

    /** A fresh P-256 key pair: 32-byte private scalar to 65-byte public point. */
    internal fun generateKeyPair(): Pair<ByteArray, ByteArray> = P256.generateKeyPair()

    private class Header(val salt: ByteArray, val recordSize: Int, val keyId: ByteArray, val headerLength: Int)

    private fun parseHeader(body: ByteArray): Header {
        if (body.size <= HEADER_FIXED_SIZE) throw Failure("message too short")
        val salt = body.copyOfRange(0, 16)
        val rs = (((body[16].toLong() and 0xffL) shl 24) or
            ((body[17].toLong() and 0xffL) shl 16) or
            ((body[18].toLong() and 0xffL) shl 8) or
            (body[19].toLong() and 0xffL)).toInt()
        if (rs < TAG_SIZE + 2 || rs > MAX_RECORD_SIZE) throw Failure("bad record size")
        val keyIdLength = body[20].toInt() and 0xff
        val headerLength = HEADER_FIXED_SIZE + keyIdLength
        if (body.size <= headerLength) throw Failure("message too short")
        return Header(salt, rs, body.copyOfRange(HEADER_FIXED_SIZE, headerLength), headerLength)
    }

    /** RFC 8291 §3.4: combine ECDH with the auth secret into RFC 8188 IKM. */
    private fun ikm(shared: ByteArray, authSecret: ByteArray, receiverPublic: ByteArray, senderPublic: ByteArray): ByteArray {
        val info = "WebPush: info".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0) +
            receiverPublic +
            senderPublic
        return FxACrypto.hkdf(shared, info, 32, authSecret)
    }

    /** RFC 8188 §2.2/§2.3, from IKM and the record salt. */
    private fun contentKeys(ikm: ByteArray, salt: ByteArray): Pair<ByteArray, ByteArray> {
        val key = FxACrypto.hkdf(ikm, "Content-Encoding: aes128gcm\u0000".toByteArray(Charsets.UTF_8), 16, salt)
        val nonce = FxACrypto.hkdf(ikm, "Content-Encoding: nonce\u0000".toByteArray(Charsets.UTF_8), 12, salt)
        return key to nonce
    }

    /** The per-record nonce: base nonce XOR the big-endian sequence number. */
    private fun nonceFor(base: ByteArray, sequence: Long): ByteArray {
        val nonce = base.copyOf()
        for (i in 0 until 8) {
            // i = 0 is the least significant byte, at the end of the nonce.
            val at = nonce.size - 1 - i
            nonce[at] = (nonce[at].toInt() xor ((sequence ushr (i * 8)) and 0xff).toInt()).toByte()
        }
        return nonce
    }

    private fun gcm(key: ByteArray, nonce: ByteArray, data: ByteArray, encrypt: Boolean): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, nonce),
        )
        return try {
            cipher.doFinal(data)
        } catch (_: GeneralSecurityException) {
            throw Failure("message authentication failed")
        }
    }
}

/**
 * The P-256 helpers JCA does not expose: validating a peer point before it is
 * agreed with, and turning a generated key pair into wire bytes. Key
 * generation and ECDH themselves stay in JCA, so no secret-dependent
 * arithmetic is hand-written here.
 */
internal object P256 {
    class Point(val x: BigInteger, val y: BigInteger)

    private val P = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val A = P.subtract(BigInteger.valueOf(3))
    private val B = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)

    val parameters: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    /**
     * A JCA-generated secp256r1 pair as (32-byte private scalar, 65-byte
     * uncompressed public point). The public point is read from the generated
     * key, never derived here.
     */
    fun generateKeyPair(): Pair<ByteArray, ByteArray> {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val pair = generator.generateKeyPair()
        val scalar = toFixed((pair.private as ECPrivateKey).s, 32)
        val point = (pair.public as ECPublicKey).w
        val publicKey = ByteArray(65)
        publicKey[0] = 0x04
        System.arraycopy(toFixed(point.affineX, 32), 0, publicKey, 1, 32)
        System.arraycopy(toFixed(point.affineY, 32), 0, publicKey, 33, 32)
        return scalar to publicKey
    }

    fun decode(bytes: ByteArray): Point {
        if (bytes.size != 65 || bytes[0] != 0x04.toByte()) throw WebPushEce.Failure("bad public key")
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        if (x >= P || y >= P) throw WebPushEce.Failure("bad public key")
        return Point(x, y)
    }

    fun isOnCurve(point: Point): Boolean {
        if (point.x.signum() < 0 || point.y.signum() < 0) return false
        val left = point.y.multiply(point.y).mod(P)
        val right = point.x.pow(3).add(A.multiply(point.x)).add(B).mod(P)
        return left == right
    }

    fun ecdh(scalar: ByteArray, peerPoint: ByteArray): ByteArray {
        val peer = decode(peerPoint)
        if (!isOnCurve(peer)) throw WebPushEce.Failure("public key is not on the curve")
        val factory = KeyFactory.getInstance("EC")
        val private = factory.generatePrivate(ECPrivateKeySpec(BigInteger(1, scalar), parameters))
        val public = factory.generatePublic(ECPublicKeySpec(ECPoint(peer.x, peer.y), parameters))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(private)
        agreement.doPhase(public, true)
        return agreement.generateSecret()
    }

    private fun toFixed(value: BigInteger, length: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(length)
        val copy = minOf(raw.size, length)
        System.arraycopy(raw, raw.size - copy, out, length - copy, copy)
        return out
    }
}
