package com.ticket.booker3d.data

import com.ticket.booker3d.data.BookingApi.Companion.MAX_SEATS_PER_HOLD
import com.ticket.booker3d.payments.FakePaymentGateway
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.payments.PaymentResult
import com.ticket.booker3d.payments.PaymentStatus
import com.ticket.booker3d.tickets.TicketSigner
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
    /** Signs ticket codes. The server passes one with a key kept on disk, so codes survive restarts. */
    private val signer: TicketSigner = TicketSigner.random(),
    /** Whether these seats have a price. Tests that sell made-up seats replace it. */
    private val canSell: (eventId: String, seatIds: List<String>) -> Boolean = Tickets::canSell,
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
            // Without its venue (say, its file broke since the last start) the seats have no price.
            if (!canSell(hold.eventId, hold.seatIds)) return@withLock null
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
                PaymentStatus.SUCCEEDED, PaymentStatus.REFUNDED -> return@withLock succeededLocked(payment)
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
                PaymentStatus.SUCCEEDED, PaymentStatus.REFUNDED -> succeededLocked(payment)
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
        if (hold == null || clock() >= hold.expiresAtMillis || !canSell(hold.eventId, hold.seatIds)) {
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
        return PaymentResult.Succeeded(paid, signed(ticket))
    }

    private fun succeededLocked(payment: PaymentIntent): PaymentResult =
        PaymentResult.Succeeded(payment, signed(tickets.first { it.bookingRef == payment.bookingRef }))

    private fun signed(t: Ticket) = t.copy(qr = signer.sign(t))

    private fun saveLocked(payment: PaymentIntent) {
        store.savePayment(payment)
        payments[payment.id] = payment
    }

    override suspend fun activeHold(eventId: String, userId: String): Hold? = mutex.withLock { activeHoldLocked(eventId, userId) }

    override suspend fun tickets(userId: String): List<Ticket> = mutex.withLock {
        tickets.filter { ticketOwners[it.bookingRef] == userId }.sortedByDescending { it.bookedAtMillis }.map(::signed)
    }

    override suspend fun cancelBooking(bookingRef: String, userId: String): TicketActionResult {
        delay(latencyMillis)
        return mutex.withLock {
            val ticket = changeableLocked(bookingRef, userId) { return@withLock it }
            val payment = payments.values.firstOrNull { it.bookingRef == bookingRef && it.status == PaymentStatus.SUCCEEDED }
            // A real processor refunds asynchronously; the sandbox refunds at once and in full.
            val refunded = payment?.copy(status = PaymentStatus.REFUNDED)
            val cancelled = ticket.copy(status = TicketStatus.CANCELLED, cancelledAtMillis = clock(), refundedAmount = ticket.totalPrice)
            store.cancel(cancelled, refunded)
            replaceLocked(cancelled)
            if (refunded != null) payments[refunded.id] = refunded
            feed(ticket.eventId).update { m ->
                m - ticket.seats.map { it.seatId }.filter { m[it]?.state == SeatClaim.State.BOOKED }.toSet()
            }
            TicketActionResult.Done(signed(cancelled))
        }
    }

    override suspend fun transferTicket(bookingRef: String, fromUserId: String, toUserId: String): TicketActionResult =
        transferTicketAs(bookingRef, fromUserId, toUserId, fromLabel = fromUserId)

    /** [transferTicket], recording [fromLabel] (e.g. the sender's email) as who sent it. */
    suspend fun transferTicketAs(bookingRef: String, fromUserId: String, toUserId: String, fromLabel: String): TicketActionResult {
        delay(latencyMillis)
        val to = toUserId.trim()
        return mutex.withLock {
            val ticket = changeableLocked(bookingRef, fromUserId) { return@withLock it }
            when {
                to.isEmpty() || to.length > 64 || to.any { it.isWhitespace() } ->
                    return@withLock TicketActionResult.Refused("BAD_RECIPIENT", "That doesn't look like a user ID.")
                to == fromUserId ->
                    return@withLock TicketActionResult.Refused("BAD_RECIPIENT", "That's your own ID.")
            }
            val moved = ticket.copy(issue = ticket.issue + 1, transferredFrom = fromLabel)
            store.updateTicket(moved, to)
            replaceLocked(moved)
            ticketOwners[bookingRef] = to
            feed(ticket.eventId).update { m ->
                m + ticket.seats.map { it.seatId }.filter { m[it]?.state == SeatClaim.State.BOOKED }
                    .associateWith { SeatClaim(SeatClaim.State.BOOKED, to) }
            }
            TicketActionResult.Done(signed(moved))
        }
    }

    override suspend fun scanTicket(code: String): ScanResult {
        val parsed = signer.verify(code)
            ?: return ScanResult(ScanResult.Verdict.FORGED, "Not a genuine ticket code. Don't admit.")
        return mutex.withLock {
            val ticket = tickets.firstOrNull { it.bookingRef == parsed.bookingRef && it.eventId == parsed.eventId }
                ?: return@withLock ScanResult(ScanResult.Verdict.FORGED, "No such booking. Don't admit.")
            val owner = ticketOwners.getValue(ticket.bookingRef)
            val seats = "${ticket.seats.size} " + if (ticket.seats.size == 1) "seat" else "seats"
            when {
                ticket.status == TicketStatus.CANCELLED ->
                    ScanResult(ScanResult.Verdict.CANCELLED, "This booking was cancelled and refunded. Don't admit.", signed(ticket))
                parsed.issue != ticket.issue ->
                    ScanResult(ScanResult.Verdict.OLD_COPY, "This ticket was transferred to someone else; this is an old copy. Don't admit.")
                EventSchedule.isOver(ticket.startsAtMillis, clock()) ->
                    ScanResult(ScanResult.Verdict.EXPIRED, "This event has ended.", signed(ticket))
                ticket.usedAtMillis != null ->
                    ScanResult(ScanResult.Verdict.ALREADY_USED, "Already scanned in. Don't admit again.", signed(ticket))
                else -> {
                    val used = ticket.copy(usedAtMillis = clock())
                    store.updateTicket(used, owner)
                    replaceLocked(used)
                    ScanResult(ScanResult.Verdict.ADMIT, "Valid. Admit $seats.", signed(used))
                }
            }
        }
    }

    /**
     * Moves every ticket of [fromUserId] to [toUserId], keeping their codes. Used once when someone
     * signs in for the first time, to bring along the tickets bought before login existed.
     */
    suspend fun moveTickets(fromUserId: String, toUserId: String): Int = mutex.withLock {
        if (fromUserId == toUserId) return@withLock 0
        val mine = tickets.filter { ticketOwners[it.bookingRef] == fromUserId }
        for (t in mine) {
            store.updateTicket(t, toUserId)
            ticketOwners[t.bookingRef] = toUserId
            if (t.isActive) feed(t.eventId).update { m ->
                m + t.seats.map { it.seatId }.filter { m[it]?.userId == fromUserId && m[it]?.state == SeatClaim.State.BOOKED }
                    .associateWith { SeatClaim(SeatClaim.State.BOOKED, toUserId) }
            }
        }
        mine.size
    }

    /**
     * Must be called with [mutex] held. The ticket if [userId] owns it and can still cancel or
     * transfer it; otherwise hands the refusal to [refuse] (which returns from the caller).
     */
    private inline fun changeableLocked(ref: String, userId: String, refuse: (TicketActionResult.Refused) -> Nothing): Ticket {
        val ticket = tickets.firstOrNull { it.bookingRef == ref }
        val problem = when {
            ticket == null -> "NOT_FOUND" to "No such booking."
            ticketOwners[ref] != userId -> "NOT_YOURS" to "This ticket belongs to someone else."
            ticket.status == TicketStatus.CANCELLED -> "CANCELLED" to "This booking is already cancelled."
            ticket.usedAtMillis != null -> "USED" to "This ticket has already been scanned at the gate."
            ticket.startsAtMillis in 1..clock() -> "EVENT_STARTED" to "The event has started; tickets can't be changed now."
            else -> null
        }
        if (problem != null) refuse(TicketActionResult.Refused(problem.first, problem.second))
        return ticket!!
    }

    private fun replaceLocked(t: Ticket) {
        val i = tickets.indexOfFirst { it.bookingRef == t.bookingRef }
        tickets[i] = t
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
    /** Whether the catalogue still has this event and all these seats, and so knows their prices. */
    fun canSell(eventId: String, seatIds: List<String>): Boolean {
        val known = DemoData.event(eventId)?.venue?.stands?.flatMapTo(HashSet()) { s -> s.seats.map { it.id } } ?: return false
        return known.containsAll(seatIds)
    }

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
