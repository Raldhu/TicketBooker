package com.example.ticketbooker.data

import com.example.ticketbooker.data.BookingApi.Companion.MAX_SEATS_PER_HOLD
import com.example.ticketbooker.payments.FakePaymentGateway
import com.example.ticketbooker.payments.PaymentIntent
import com.example.ticketbooker.payments.PaymentResult
import com.example.ticketbooker.payments.PaymentStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * The booking engine. The server runs it with a database-backed [store]; the app's offline
 * fake and the tests run it purely in memory.
 *
 * - Holds are atomic and all-or-nothing: the first caller wins, everyone else gets
 *   [HoldResult.SeatUnavailable] listing the seats they lost.
 * - One basket per user per event, up to [MAX_SEATS_PER_HOLD] seats, sharing one deadline.
 * - Holds expire on the "server" after [holdTtlMillis], whether or not the app is still open.
 * - With [simulateCrowd], other buyers hold and buy random seats, as a WebSocket feed would show.
 *
 * - Bookings, open holds and the reference counter go through [store] before the in-memory state
 *   changes, so they survive a restart; holds that expired while the server was down are dropped.
 *
 * [clock] and [scope] are injectable, so tests can run on virtual time.
 */
class FakeBookingApi(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    val holdTtlMillis: Long = DEFAULT_HOLD_TTL_MILLIS,
    private val latencyMillis: Long = 350,
    private val simulateCrowd: Boolean = true,
    private val initialClaims: (eventId: String) -> Map<String, SeatClaim> = ::demoClaims,
    private val store: BookingStore = NoBookingStore,
) : BookingApi {

    private val mutex = Mutex()
    private val feeds = ConcurrentHashMap<String, MutableStateFlow<Map<String, SeatClaim>>>()
    private val holds = HashMap<String, Hold>() // guarded by mutex
    private val expiryJobs = HashMap<String, Job>() // guarded by mutex
    private val tickets = ArrayList<Ticket>() // guarded by mutex
    private val ticketOwners = HashMap<String, String>() // booking ref to user, guarded by mutex
    private val payments = HashMap<String, PaymentIntent>() // guarded by mutex
    private var nextId = 1L // guarded by mutex
    /** Seats bought before this start, per event; folded into each event's feed when it's created. */
    private val storedBooked: Map<String, Map<String, String>>

    init {
        val saved = store.load()
        nextId = saved.nextId
        storedBooked = saved.bookedSeats
        saved.payments.forEach { payments[it.id] = it }
        saved.tickets.forEach { (owner, ticket) ->
            tickets += ticket
            ticketOwners[ticket.bookingRef] = owner
        }
        for (hold in saved.holds) {
            if (hold.expiresAtMillis <= clock()) {
                store.deleteHold(hold.id) // expired while the server was down
            } else {
                holds[hold.id] = hold
                scheduleExpiry(hold)
            }
        }
    }

    private fun feed(eventId: String): MutableStateFlow<Map<String, SeatClaim>> =
        feeds.computeIfAbsent(eventId) { id ->
            val claims = HashMap(initialClaims(id))
            storedBooked[id]?.forEach { (seat, user) -> claims[seat] = SeatClaim(SeatClaim.State.BOOKED, user) }
            holds.values.filter { it.eventId == id }.forEach { h ->
                h.seatIds.forEach { claims[it] = SeatClaim(SeatClaim.State.HELD, h.userId, h.id) }
            }
            MutableStateFlow<Map<String, SeatClaim>>(claims).also { if (simulateCrowd) startCrowd(id, it) }
        }

    private fun scheduleExpiry(hold: Hold) {
        expiryJobs[hold.id] = scope.launch {
            delay((hold.expiresAtMillis - clock()).coerceAtLeast(0))
            mutex.withLock { removeHoldLocked(hold.id) }
        }
    }

    override fun seatClaims(eventId: String): StateFlow<Map<String, SeatClaim>> = feed(eventId).asStateFlow()

    override suspend fun holdSeats(eventId: String, seatIds: List<String>, userId: String): HoldResult {
        delay(latencyMillis)
        return mutex.withLock {
            val feed = feed(eventId)
            val existing = activeHoldLocked(eventId, userId)
            val wanted = seatIds.distinct().filter { existing == null || it !in existing.seatIds }
            val taken = wanted.filter { feed.value.containsKey(it) }
            if (taken.isNotEmpty()) return@withLock HoldResult.SeatUnavailable(taken)
            if ((existing?.seatIds?.size ?: 0) + wanted.size > MAX_SEATS_PER_HOLD) {
                return@withLock HoldResult.TooManySeats(MAX_SEATS_PER_HOLD)
            }
            val hold = existing?.copy(seatIds = existing.seatIds + wanted)
                ?: Hold("H-$nextId", eventId, wanted, userId, clock() + holdTtlMillis)
            // Store first: if the database write fails, nothing below happens.
            if (existing == null) store.saveNextId(nextId + 1)
            store.saveHold(hold)
            if (existing == null) nextId++
            holds[hold.id] = hold
            feed.update { m -> m + wanted.associateWith { SeatClaim(SeatClaim.State.HELD, userId, hold.id) } }
            if (existing == null) scheduleExpiry(hold)
            HoldResult.Success(hold)
        }
    }

    override suspend fun releaseSeat(holdId: String, seatId: String): Hold? {
        delay(latencyMillis)
        return mutex.withLock {
            val hold = holds[holdId] ?: return@withLock null
            if (seatId !in hold.seatIds) return@withLock hold
            val left = hold.copy(seatIds = hold.seatIds - seatId)
            if (left.seatIds.isNotEmpty()) store.saveHold(left)
            freeLocked(hold.eventId, holdId, listOf(seatId))
            if (left.seatIds.isEmpty()) {
                removeHoldLocked(holdId)
                null
            } else {
                holds[holdId] = left
                left
            }
        }
    }

    override suspend fun releaseHold(holdId: String) {
        delay(latencyMillis)
        mutex.withLock { removeHoldLocked(holdId) }
    }

    override suspend fun startPayment(holdId: String): PaymentIntent? {
        delay(latencyMillis)
        return mutex.withLock {
            val hold = holds[holdId]?.takeIf { clock() < it.expiresAtMillis } ?: return@withLock null
            // The server prices the basket; whatever the app shows is just a display.
            val amount = Tickets.describe("", hold.eventId, hold.seatIds, 0).totalPrice
            val payment = PaymentIntent(
                id = "pay-$nextId", holdId = hold.id, eventId = hold.eventId, userId = hold.userId,
                amount = amount, seatIds = hold.seatIds, createdAtMillis = clock(),
            )
            store.saveNextId(nextId + 1)
            store.savePayment(payment)
            nextId++
            payments[payment.id] = payment
            payment
        }
    }

    override suspend fun pay(paymentId: String, cardToken: String): PaymentResult {
        delay(latencyMillis * 3) // the card network
        return mutex.withLock {
            val payment = payments[paymentId] ?: return@withLock PaymentResult.HoldExpired
            when (payment.status) {
                // Paying twice (a retried request, a double tap) returns the first result.
                PaymentStatus.SUCCEEDED -> return@withLock succeededLocked(payment)
                PaymentStatus.REQUIRES_ACTION -> return@withLock PaymentResult.RequiresAction(payment)
                PaymentStatus.REQUIRES_PAYMENT, PaymentStatus.FAILED -> Unit
            }
            // Never charge for seats we can't deliver.
            problemWithHoldLocked(payment)?.let { return@withLock it }
            when (val charge = FakePaymentGateway.charge(cardToken)) {
                is FakePaymentGateway.Charge.Approved -> settleLocked(payment, charge.cardLabel)
                is FakePaymentGateway.Charge.NeedsAuthentication -> {
                    val waiting = payment.copy(status = PaymentStatus.REQUIRES_ACTION, cardLabel = charge.cardLabel, failureMessage = null)
                    saveLocked(waiting)
                    PaymentResult.RequiresAction(waiting)
                }
                is FakePaymentGateway.Charge.Declined -> {
                    val failed = payment.copy(status = PaymentStatus.FAILED, cardLabel = charge.cardLabel, failureMessage = charge.message)
                    saveLocked(failed)
                    PaymentResult.Declined(failed)
                }
            }
        }
    }

    override suspend fun authenticate(paymentId: String, approve: Boolean): PaymentResult {
        delay(latencyMillis * 2)
        return mutex.withLock {
            val payment = payments[paymentId] ?: return@withLock PaymentResult.HoldExpired
            when (payment.status) {
                PaymentStatus.SUCCEEDED -> succeededLocked(payment)
                PaymentStatus.REQUIRES_PAYMENT, PaymentStatus.FAILED -> PaymentResult.Declined(payment)
                PaymentStatus.REQUIRES_ACTION -> when {
                    !approve -> {
                        val failed = payment.copy(
                            status = PaymentStatus.FAILED,
                            failureMessage = "Card verification failed. You weren't charged; try again or use another card.",
                        )
                        saveLocked(failed)
                        PaymentResult.Declined(failed)
                    }
                    else -> problemWithHoldLocked(payment) ?: settleLocked(payment, payment.cardLabel ?: "Card")
                }
            }
        }
    }

    /** The payment if it exists. Used by the server to check ownership. */
    suspend fun findPayment(paymentId: String): PaymentIntent? = mutex.withLock { payments[paymentId] }

    /** Must be called with [mutex] held. Null if the hold is still there, unexpired and unchanged. */
    private fun problemWithHoldLocked(payment: PaymentIntent): PaymentResult? {
        val hold = holds[payment.holdId]
        if (hold == null || clock() >= hold.expiresAtMillis) {
            removeHoldLocked(payment.holdId)
            saveLocked(payment.copy(status = PaymentStatus.FAILED, failureMessage = "Your hold expired before payment. You weren't charged."))
            return PaymentResult.HoldExpired
        }
        if (hold.seatIds.toSet() != payment.seatIds.toSet()) {
            saveLocked(payment.copy(status = PaymentStatus.FAILED, failureMessage = "Your seats changed during checkout. You weren't charged."))
            return PaymentResult.BasketChanged
        }
        return null
    }

    /** Must be called with [mutex] held, after [problemWithHoldLocked]. The charge went through: book the seats. */
    private fun settleLocked(payment: PaymentIntent, cardLabel: String): PaymentResult {
        val hold = holds.getValue(payment.holdId)
        val ref = "TB-${hold.eventId.takeLast(4).uppercase()}-$nextId"
        val ticket = Tickets.describe(ref, hold.eventId, hold.seatIds, clock()).copy(paidWith = cardLabel)
        val paid = payment.copy(status = PaymentStatus.SUCCEEDED, cardLabel = cardLabel, failureMessage = null, bookingRef = ref)
        // The booking is only real once it's stored; a failure here leaves the hold in place.
        store.saveNextId(nextId + 1)
        store.book(ticket, hold.userId, hold.id, paid)
        nextId++
        payments[paid.id] = paid
        holds.remove(hold.id)
        expiryJobs.remove(hold.id)?.cancel()
        feed(hold.eventId).update { m ->
            m + hold.seatIds.associateWith { SeatClaim(SeatClaim.State.BOOKED, hold.userId) }
        }
        tickets += ticket
        ticketOwners[ref] = hold.userId
        return PaymentResult.Succeeded(paid, ticket)
    }

    private fun succeededLocked(payment: PaymentIntent): PaymentResult =
        PaymentResult.Succeeded(payment, tickets.first { it.bookingRef == payment.bookingRef })

    private fun saveLocked(payment: PaymentIntent) {
        store.savePayment(payment)
        payments[payment.id] = payment
    }

    override suspend fun activeHold(eventId: String, userId: String): Hold? = mutex.withLock { activeHoldLocked(eventId, userId) }

    override suspend fun tickets(userId: String): List<Ticket> = mutex.withLock {
        tickets.filter { ticketOwners[it.bookingRef] == userId }.sortedByDescending { it.bookedAtMillis }
    }

    /** The hold if it still exists (not expired, released or paid). Used by the server to check ownership. */
    suspend fun findHold(holdId: String): Hold? = mutex.withLock { holds[holdId] }

    private fun activeHoldLocked(eventId: String, userId: String): Hold? =
        holds.values.firstOrNull { it.eventId == eventId && it.userId == userId && clock() < it.expiresAtMillis }

    /** Must be called with [mutex] held. Frees seats only where this hold still owns them. */
    private fun freeLocked(eventId: String, holdId: String, seatIds: List<String>) {
        feed(eventId).update { m -> m - seatIds.filter { m[it]?.holdId == holdId }.toSet() }
    }

    /** Must be called with [mutex] held. */
    private fun removeHoldLocked(holdId: String) {
        val hold = holds.remove(holdId) ?: return
        // A failed delete only leaves a stale row; it's expired, so the next start drops it.
        runCatching { store.deleteHold(holdId) }
        expiryJobs.remove(holdId)?.cancel()
        freeLocked(hold.eventId, holdId, hold.seatIds)
    }

    /** Other buyers: every second or so, someone holds a random seat and usually buys it. */
    private fun startCrowd(eventId: String, feed: MutableStateFlow<Map<String, SeatClaim>>) {
        val seatIds = DemoData.event(eventId)?.venue?.stands?.flatMap { s -> s.seats.map { it.id } } ?: return
        scope.launch {
            val rnd = Random(eventId.hashCode() xor 0x5eed)
            val startsAt = DemoData.event(eventId)?.startsAtMillis ?: 0
            // Nobody buys once the event has started; that date's seat map stops changing.
            while (startsAt == 0L || clock() < startsAt) {
                delay(600L + rnd.nextLong(900))
                val seatId = seatIds[rnd.nextInt(seatIds.size)]
                val holdId = "crowd-${rnd.nextLong()}"
                val claimed = mutex.withLock {
                    if (feed.value.containsKey(seatId)) false
                    else {
                        feed.update { it + (seatId to SeatClaim(SeatClaim.State.HELD, CROWD_USER, holdId)) }
                        true
                    }
                }
                if (!claimed) continue
                val buys = rnd.nextFloat() < 0.65f
                launch {
                    delay(8_000L + rnd.nextLong(15_000))
                    mutex.withLock {
                        feed.update { m ->
                            when {
                                m[seatId]?.holdId != holdId -> m
                                buys -> m + (seatId to SeatClaim(SeatClaim.State.BOOKED, CROWD_USER))
                                else -> m - seatId
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_HOLD_TTL_MILLIS = 10 * 60_000L
        const val CROWD_USER = "crowd"

        fun demoClaims(eventId: String): Map<String, SeatClaim> =
            DemoData.initiallyBookedSeatIds(eventId).associateWith { SeatClaim(SeatClaim.State.BOOKED, CROWD_USER) }
    }
}

/** Builds the self-contained [Ticket] for a booking from the catalogue. */
object Tickets {
    fun describe(ref: String, eventId: String, seatIds: List<String>, bookedAtMillis: Long): Ticket {
        val event = DemoData.event(eventId)
        val seats = event?.venue?.stands?.flatMap { s -> s.seats.map { it to s } }?.associateBy { it.first.id }.orEmpty()
        val lines = seatIds.map { id ->
            val (seat, stand) = seats[id] ?: return@map TicketSeat(id, "Seat", 0, 0, 0)
            TicketSeat(id, stand.name, seat.row + 1, seat.number + 1, stand.price)
        }.sortedWith(compareBy({ it.standName }, { it.row }, { it.number }))
        return Ticket(
            bookingRef = ref, eventId = eventId,
            eventTitle = event?.title ?: eventId, eventSubtitle = event?.subtitle.orEmpty(),
            dateLabel = event?.dateLabel.orEmpty(), venueName = event?.venue?.name.orEmpty(),
            seats = lines, totalPrice = lines.sumOf { it.price }, bookedAtMillis = bookedAtMillis,
            startsAtMillis = event?.startsAtMillis ?: 0,
        )
    }
}
