package com.example.ticketbooker.data

import com.example.ticketbooker.payments.PaymentIntent
import com.example.ticketbooker.payments.PaymentResult
import com.example.ticketbooker.payments.TestCards
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** Server-side view of a seat that is not available. Seats with no claim are available. */
@Serializable
data class SeatClaim(val state: State, val userId: String, val holdId: String? = null) {
    enum class State { HELD, BOOKED }
}

/**
 * A user's basket for one event: up to [MAX_SEATS_PER_HOLD] seats kept for them until
 * [expiresAtMillis]. Adding seats joins the existing hold and keeps its deadline.
 */
@Serializable
data class Hold(
    val id: String,
    val eventId: String,
    val seatIds: List<String>,
    val userId: String,
    val expiresAtMillis: Long,
)

sealed interface HoldResult {
    data class Success(val hold: Hold) : HoldResult
    /** Someone else holds or bought these seats; nothing was held (all or nothing). */
    data class SeatUnavailable(val seatIds: List<String>) : HoldResult
    /** The basket would go over [max] seats. */
    data class TooManySeats(val max: Int) : HoldResult
}

/** A paid booking, described fully so it can be shown (and cached) without the venue data. */
@Serializable
data class Ticket(
    val bookingRef: String,
    val eventId: String,
    val eventTitle: String,
    val eventSubtitle: String,
    val dateLabel: String,
    val venueName: String,
    val seats: List<TicketSeat>,
    val totalPrice: Int,
    val bookedAtMillis: Long,
    /** e.g. "Visa •••• 4242". */
    val paidWith: String? = null,
    /** Kick-off, epoch millis; 0 for tickets from before dates were tracked. */
    val startsAtMillis: Long = 0,
)

@Serializable
data class TicketSeat(val seatId: String, val standName: String, val row: Int, val number: Int, val price: Int)

/**
 * The contract the app needs from the booking backend. The real version uses REST for the
 * calls and a WebSocket for [seatClaims]; [FakeBookingApi] simulates both in memory.
 */
interface BookingApi {
    /** False while the live seat feed is (re)connecting. Fake backends are always connected. */
    val isConnected: StateFlow<Boolean> get() = ALWAYS_CONNECTED

    /** Live claims for an event, pushed whenever anyone holds, buys or releases a seat. */
    fun seatClaims(eventId: String): StateFlow<Map<String, SeatClaim>>

    /**
     * Atomically holds [seatIds] for [userId]: all of them or none. If the user already has a
     * hold for this event the seats are added to it, keeping its deadline.
     */
    suspend fun holdSeats(eventId: String, seatIds: List<String>, userId: String): HoldResult

    /** Takes one seat out of the basket. Returns the remaining hold, or null if it is now empty (or gone). */
    suspend fun releaseSeat(holdId: String, seatId: String): Hold?

    suspend fun releaseHold(holdId: String)

    /** Starts checkout for the hold: the server prices it. Null if the hold has expired or is gone. */
    suspend fun startPayment(holdId: String): PaymentIntent?

    /** Charges [cardToken] (from [com.example.ticketbooker.payments.TestCards.tokenize]); success books the seats. */
    suspend fun pay(paymentId: String, cardToken: String): PaymentResult

    /** Answers the card's verification step ([PaymentResult.RequiresAction]). */
    suspend fun authenticate(paymentId: String, approve: Boolean): PaymentResult

    /** The user's unexpired hold for this event, so a basket survives leaving and reopening the screen. */
    suspend fun activeHold(eventId: String, userId: String): Hold?

    /** Everything [userId] has bought, newest first. */
    suspend fun tickets(userId: String): List<Ticket>

    companion object {
        const val MAX_SEATS_PER_HOLD = 6
    }
}

private val ALWAYS_CONNECTED: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()

/** Thrown by a remote [BookingApi] when the server can't be reached or answers unexpectedly. */
class BookingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Checkout with the always-successful test card. For demos and tests. */
suspend fun BookingApi.payWithTestCard(holdId: String, number: String = TestCards.all.first().number): PaymentResult {
    val payment = startPayment(holdId) ?: return PaymentResult.HoldExpired
    val check = TestCards.tokenize(number, "12/99", "123", nowYear = 2000, nowMonth = 1)
    val token = (check as? TestCards.Check.Ok)?.token ?: error("Not a test card: $number")
    return pay(payment.id, token)
}
