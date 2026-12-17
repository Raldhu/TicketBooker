package com.example.ticketbooker.data

import com.example.ticketbooker.payments.PaymentIntent

/**
 * Where the booking engine keeps what must survive a restart: paid bookings, open holds and the
 * booking-reference counter. Calls are made while the engine holds its lock, in the order the
 * changes happen; if one throws, the engine leaves its in-memory state unchanged.
 *
 * Crowd-simulation traffic is not stored: it's demo noise, regenerated on every start.
 */
interface BookingStore {
    /** Everything stored, read once at startup. */
    fun load(): StoredState

    /** Creates or replaces a hold and its seat list. */
    fun saveHold(hold: Hold)

    fun deleteHold(holdId: String)

    /** Records a paid booking and its payment, and deletes the hold it came from, all or nothing. */
    fun book(ticket: Ticket, userId: String, fromHoldId: String, payment: PaymentIntent)

    /** Creates or updates a payment (declines and verification steps are kept too). */
    fun savePayment(payment: PaymentIntent)

    /** The next number to use for hold IDs and booking references, so they never repeat. */
    fun saveNextId(nextId: Long)

    /** Rewrites a booking's ticket and owner, and its seats' owner (scanned in, or transferred). */
    fun updateTicket(ticket: Ticket, userId: String)

    /** Cancels a booking in one go: saves the cancelled [ticket], frees its seats, saves the refunded [payment]. */
    fun cancel(ticket: Ticket, payment: PaymentIntent?)
}

data class StoredState(
    /** Event ID to (seat ID to the user who bought it). */
    val bookedSeats: Map<String, Map<String, String>> = emptyMap(),
    val holds: List<Hold> = emptyList(),
    /** Every ticket with its owner's user ID. */
    val tickets: List<Pair<String, Ticket>> = emptyList(),
    val payments: List<PaymentIntent> = emptyList(),
    val nextId: Long = 1,
)

/** Keeps nothing: the engine starts empty every time. Used by the app's offline fake and by tests. */
object NoBookingStore : BookingStore {
    override fun load() = StoredState()
    override fun saveHold(hold: Hold) = Unit
    override fun deleteHold(holdId: String) = Unit
    override fun book(ticket: Ticket, userId: String, fromHoldId: String, payment: PaymentIntent) = Unit
    override fun savePayment(payment: PaymentIntent) = Unit
    override fun saveNextId(nextId: Long) = Unit
    override fun updateTicket(ticket: Ticket, userId: String) = Unit
    override fun cancel(ticket: Ticket, payment: PaymentIntent?) = Unit
}
