package com.example.ticketbooker.payments

import com.example.ticketbooker.data.Ticket
import kotlinx.serialization.Serializable

/**
 * Sandbox payments, shaped like a real card processor so it can be swapped for one later:
 *
 * 1. The server creates a [PaymentIntent] for a hold. It sets the amount itself; the app never does.
 * 2. The app checks the card on the phone and turns it into a token ([TestCards.tokenize]),
 *    as a provider's SDK would. Card numbers never reach our server.
 * 3. The server charges the token ([FakePaymentGateway]). Some cards need the holder to
 *    verify the payment first (like 3-D Secure); then the app calls authenticate.
 * 4. Only a successful charge turns the hold into a booking.
 *
 * Test mode only: real card numbers are refused, and nothing is ever charged.
 */
@Serializable
enum class PaymentStatus { REQUIRES_PAYMENT, REQUIRES_ACTION, SUCCEEDED, FAILED, REFUNDED }

@Serializable
data class PaymentIntent(
    val id: String,
    val holdId: String,
    val eventId: String,
    val userId: String,
    /** Euros, computed by the server from the held seats. */
    val amount: Int,
    val currency: String = "EUR",
    /** The basket being paid for; if it changes, this payment can't be used. */
    val seatIds: List<String>,
    val status: PaymentStatus = PaymentStatus.REQUIRES_PAYMENT,
    /** e.g. "Visa •••• 4242", once a card was tried. */
    val cardLabel: String? = null,
    /** Why the last attempt failed, in words for the user. */
    val failureMessage: String? = null,
    val bookingRef: String? = null,
    val createdAtMillis: Long,
)

sealed interface PaymentResult {
    data class Succeeded(val payment: PaymentIntent, val ticket: Ticket) : PaymentResult
    /** The card asks its holder to verify this payment; call authenticate. */
    data class RequiresAction(val payment: PaymentIntent) : PaymentResult
    /** The card was declined; [PaymentIntent.failureMessage] says why. Another card can be tried. */
    data class Declined(val payment: PaymentIntent) : PaymentResult
    /** The hold ran out first. Nothing was charged. */
    data object HoldExpired : PaymentResult
    /** Seats were added or removed after checkout started. Nothing was charged. */
    data object BasketChanged : PaymentResult
}

/** The sandbox's cards. Each card number always gives the same result, so every path can be tried. */
object TestCards {

    enum class Outcome { APPROVE, AUTHENTICATE, DECLINE, INSUFFICIENT_FUNDS }

    data class TestCard(val number: String, val description: String, val outcome: Outcome)

    val all = listOf(
        TestCard("4242424242424242", "Succeeds", Outcome.APPROVE),
        TestCard("5555555555554444", "Succeeds (Mastercard)", Outcome.APPROVE),
        TestCard("4000000000003220", "Asks you to verify", Outcome.AUTHENTICATE),
        TestCard("4000000000000002", "Declined", Outcome.DECLINE),
        TestCard("4000000000009995", "Insufficient funds", Outcome.INSUFFICIENT_FUNDS),
    )

    enum class Field { NUMBER, EXPIRY, CVC }

    sealed interface Check {
        data class Ok(val token: String, val cardLabel: String) : Check
        data class Invalid(val field: Field, val message: String) : Check
    }

    fun digits(s: String) = s.filter(Char::isDigit)

    fun brand(number: String): String {
        val d = digits(number)
        val two = d.take(2).toIntOrNull() ?: 0
        val four = d.take(4).toIntOrNull() ?: 0
        return when {
            d.startsWith("4") -> "Visa"
            two in 51..55 || four in 2221..2720 -> "Mastercard"
            two == 34 || two == 37 -> "Amex"
            else -> "Card"
        }
    }

    fun luhnValid(number: String): Boolean {
        val d = digits(number)
        if (d.length !in 12..19) return false
        var sum = 0
        d.reversed().forEachIndexed { i, c ->
            var n = c - '0'
            if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9 }
            sum += n
        }
        return sum % 10 == 0
    }

    /**
     * Checks the card on the phone and, if it's a test card, returns a token for the server.
     * [nowYear] (e.g. 2026) and [nowMonth] (1-12) decide whether the expiry date has passed.
     */
    fun tokenize(number: String, expiry: String, cvc: String, nowYear: Int, nowMonth: Int): Check {
        val d = digits(number)
        if (d.length < 12) return Check.Invalid(Field.NUMBER, "Enter the full card number")
        if (!luhnValid(d)) return Check.Invalid(Field.NUMBER, "That card number isn't valid")
        val card = all.firstOrNull { it.number == d }
            ?: return Check.Invalid(Field.NUMBER, "Test mode: use one of the test cards below. Real cards are never charged.")

        val exp = digits(expiry)
        val month = exp.take(2).toIntOrNull()
        val year = exp.drop(2).take(2).toIntOrNull()?.plus(2000)
        if (exp.length != 4 || month == null || year == null || month !in 1..12) {
            return Check.Invalid(Field.EXPIRY, "Enter the expiry as MM/YY")
        }
        if (year < nowYear || (year == nowYear && month < nowMonth)) return Check.Invalid(Field.EXPIRY, "This card has expired")

        val cvcLen = if (brand(d) == "Amex") 4 else 3
        if (digits(cvc).length != cvcLen) return Check.Invalid(Field.CVC, "Enter the $cvcLen-digit security code")

        val label = "${brand(d)} •••• ${d.takeLast(4)}"
        return Check.Ok("tok_test_${card.outcome.name.lowercase()}_${brand(d).lowercase()}_${d.takeLast(4)}", label)
    }
}

/** The sandbox processor: decides a charge from the token's test card. */
object FakePaymentGateway {

    sealed interface Charge {
        data class Approved(val cardLabel: String) : Charge
        data class NeedsAuthentication(val cardLabel: String) : Charge
        data class Declined(val cardLabel: String?, val message: String) : Charge
    }

    private val TOKEN = Regex("tok_test_([a-z_]+)_([a-z]+)_(\\d{4})")

    fun charge(token: String): Charge {
        val m = TOKEN.matchEntire(token) ?: return Charge.Declined(null, "This card can't be used in test mode.")
        val (outcomeName, brand, last4) = m.destructured
        val outcome = TestCards.Outcome.entries.firstOrNull { it.name.lowercase() == outcomeName }
            ?: return Charge.Declined(null, "This card can't be used in test mode.")
        val label = "${brand.replaceFirstChar(Char::uppercase)} •••• $last4"
        return when (outcome) {
            TestCards.Outcome.APPROVE -> Charge.Approved(label)
            TestCards.Outcome.AUTHENTICATE -> Charge.NeedsAuthentication(label)
            TestCards.Outcome.DECLINE -> Charge.Declined(label, "Your card was declined. Try another card.")
            TestCards.Outcome.INSUFFICIENT_FUNDS -> Charge.Declined(label, "Your card has insufficient funds. Try another card.")
        }
    }
}
