package com.example.ticketbooker.tickets

import com.example.ticketbooker.data.Ticket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Signs ticket codes so the gate can tell real ones from made-up or edited ones.
 *
 * A code looks like `TB1|TB-1217-18|ev-clasico-20261217|2|9f1c...` : version, booking reference,
 * event, issue number, then an HMAC-SHA256 signature of everything before it, made with a key
 * only the server knows. Changing any character breaks the signature, and nobody can make a new
 * signature without the key. The issue number goes up on every transfer, so a screenshot kept by
 * a previous owner is recognised as an old copy.
 *
 * A signature proves a code is genuine, not that it's unused: the gate still asks the server,
 * which records the first scan.
 */
class TicketSigner(key: ByteArray) {
    init { require(key.size >= 16) { "Signing key too short" } }

    private val keySpec = SecretKeySpec(key.copyOf(), "HmacSHA256")

    /** The parts of a genuine code. */
    data class Code(val bookingRef: String, val eventId: String, val issue: Int)

    fun sign(ticket: Ticket): String = sign(ticket.bookingRef, ticket.eventId, ticket.issue)

    fun sign(bookingRef: String, eventId: String, issue: Int): String {
        val body = listOf(VERSION, bookingRef, eventId, issue.toString()).joinToString(SEP)
        return body + SEP + mac(body)
    }

    /** The code's contents if it's genuine; null if it's malformed, altered or signed with another key. */
    fun verify(code: String): Code? {
        val parts = code.trim().split(SEP)
        if (parts.size != 5 || parts[0] != VERSION) return null
        val body = parts.take(4).joinToString(SEP)
        // Constant-time comparison, so timing doesn't reveal how much of a guess was right.
        if (!MessageDigest.isEqual(mac(body).toByteArray(), parts[4].lowercase().toByteArray())) return null
        val issue = parts[3].toIntOrNull() ?: return null
        return Code(parts[1], parts[2], issue)
    }

    private fun mac(body: String): String {
        val m = Mac.getInstance("HmacSHA256").apply { init(keySpec) }
        // 16 of the 32 bytes: plenty against guessing, and keeps the QR code small.
        return m.doFinal(body.toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val VERSION = "TB1"
        private const val SEP = "|"

        fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

        /** A signer with a fresh key: codes stop verifying when the process ends. For the app's offline mode and tests. */
        fun random() = TicketSigner(newKey())

        fun keyToHex(key: ByteArray) = key.joinToString("") { "%02x".format(it) }
        fun keyFromHex(hex: String): ByteArray = hex.trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
