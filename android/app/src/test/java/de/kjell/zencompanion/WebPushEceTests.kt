package de.kjell.zencompanion

import de.kjell.zencompanion.sync.WebPushEce
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

/**
 * Web Push `aes128gcm` (RFC 8291 + RFC 8188), pinned to the RFCs' own vectors
 * so a future refactor cannot quietly change the key schedule.
 *
 * Vectors are copied from the RFC text: RFC 8291 §5 and Appendix A
 * (https://www.rfc-editor.org/rfc/rfc8291.txt) and RFC 8188 §3.1/§3.2
 * (https://www.rfc-editor.org/rfc/rfc8188.txt).
 */
class WebPushEceTests {
    /** RFC 8291 §5 message, base64url with the RFC's line wrapping removed. */
    private val rfc8291Message = b64(
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml" +
            "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT" +
            "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
    )

    private val plaintext = "When I grow up, I want to be a watermelon".toByteArray(Charsets.UTF_8)

    private val authSecret = b64("BTBZMqHH6r4Tts7J_aSIgg")

    private val receiverPrivate = b64("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94")
    private val receiverPublic = b64(
        "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4",
    )

    private val senderPrivate = b64("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")
    private val senderPublic = b64(
        "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8",
    )

    private val salt = b64("DGv6ra1nlYgDCS1FRnbzlw")

    /** RFC 8188 §3.1: one record, record size 4096, empty key id. */
    private val rfc8188Single = b64(
        "I1BsxtFttlv3u_Oo94xnmwAAEAAA-NAVub2qFgBEuQKRapoZu-IxkIva3MEB1PD-ly8Thjg",
    )

    /** RFC 8188 §3.2: two 25-byte records, key id "a1". */
    private val rfc8188Multi = b64(
        "uNCkWiNYzKTnBN9ji3-qWAAAABkCYTHOG8chz_gnvgOqdGYovxyjuqRyJFjEDyoF" +
            "1Fvkj6hQPdPHI51OEUKEpgz3SsLWIqS_uA",
    )

    /** RFC 8291 Appendix A: the exact message, given the sender key and salt. */
    @Test
    fun encryptsTheRfc8291AppendixAMessageExactly() {
        val produced = WebPushEce.encrypt(
            plaintext = plaintext,
            receiverPublicKey = receiverPublic,
            authSecret = authSecret,
            senderKeyPair = senderPrivate to senderPublic,
            salt = salt,
        )
        assertArrayEquals(rfc8291Message, produced)
    }

    /** The receiver side of the same vector returns the plaintext. */
    @Test
    fun decryptsTheRfc8291Message() {
        val opened = WebPushEce.decrypt(rfc8291Message, receiverPrivate, receiverPublic, authSecret)
        assertArrayEquals(plaintext, opened)
    }

    /** RFC 8188 §3.1 through the bare record layer (IKM given directly). */
    @Test
    fun decryptsTheRfc8188SingleRecordVector() {
        val ikm = b64("yqdlZ-tYemfogSmv7Ws5PQ")
        val opened = WebPushEce.decryptRecords(rfc8188Single, ikm)
        assertEquals("I am the walrus", String(opened, Charsets.UTF_8))
    }

    /** RFC 8188 §3.2: two records, the first with a 0x00 pad and 0x01 delimiter. */
    @Test
    fun decryptsTheRfc8188MultiRecordVector() {
        val ikm = b64("BO3ZVPxUlnLORbVGMpbT1Q")
        val opened = WebPushEce.decryptRecords(rfc8188Multi, ikm)
        assertEquals("I am the walrus", String(opened, Charsets.UTF_8))
    }

    @Test
    fun roundTripsWithFreshKeys() {
        val (receiverScalar, receiverKey) = WebPushEce.generateKeyPair()
        val secret = ByteArray(16) { 0x5A }
        val message = "https://example.com/a?b=c".toByteArray(Charsets.UTF_8)

        val sealed = WebPushEce.encrypt(message, receiverKey, secret)

        assertArrayEquals(message, WebPushEce.decrypt(sealed, receiverScalar, receiverKey, secret))
    }

    @Test
    fun rejectsATamperedMessage() {
        val (receiverScalar, receiverKey) = WebPushEce.generateKeyPair()
        val secret = ByteArray(16) { 0x33 }
        val sealed = WebPushEce.encrypt("hello".toByteArray(Charsets.UTF_8), receiverKey, secret)

        val tampered = sealed.copyOf()
        tampered[tampered.size - 1] = (tampered.last().toInt() xor 0x01).toByte()

        assertThrows(WebPushEce.Failure::class.java) {
            WebPushEce.decrypt(tampered, receiverScalar, receiverKey, secret)
        }
    }

    @Test
    fun rejectsAWrongAuthSecret() {
        val (receiverScalar, receiverKey) = WebPushEce.generateKeyPair()
        val sealed = WebPushEce.encrypt(
            "hello".toByteArray(Charsets.UTF_8),
            receiverKey,
            ByteArray(16) { 0x01 },
        )

        assertThrows(WebPushEce.Failure::class.java) {
            WebPushEce.decrypt(sealed, receiverScalar, receiverKey, ByteArray(16) { 0x02 })
        }
    }

    @Test
    fun rejectsTruncatedAndMalformedHeaders() {
        val (receiverScalar, receiverKey) = WebPushEce.generateKeyPair()
        val secret = ByteArray(16) { 0x44 }
        val sealed = WebPushEce.encrypt("hello".toByteArray(Charsets.UTF_8), receiverKey, secret)

        assertThrows(WebPushEce.Failure::class.java) {
            WebPushEce.decrypt(sealed.copyOf(sealed.size - 20), receiverScalar, receiverKey, secret)
        }
        assertThrows(WebPushEce.Failure::class.java) {
            WebPushEce.encrypt("hello".toByteArray(Charsets.UTF_8), ByteArray(65) { 0x04 }, secret)
        }
    }

    private fun b64(text: String): ByteArray {
        val compact = text.replace(Regex("\\s"), "")
        return Base64.getUrlDecoder().decode(compact)
    }
}
