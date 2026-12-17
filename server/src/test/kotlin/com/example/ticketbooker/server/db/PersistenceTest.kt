package com.example.ticketbooker.server.db

import com.example.ticketbooker.data.payWithTestCard
import com.example.ticketbooker.payments.PaymentIntent
import com.example.ticketbooker.payments.PaymentResult
import com.example.ticketbooker.payments.PaymentStatus
import com.example.ticketbooker.data.DemoData
import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.data.HoldResult
import com.example.ticketbooker.data.SeatClaim
import com.example.ticketbooker.data.Tickets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Restart" = close the store, then build a new store and engine on the same file. */
class PersistenceTest {

    private val dir: File = Files.createTempDirectory("tb-db").toFile()
    private val dbPath = File(dir, "bookings.db").path
    private val event = DemoData.events.first()
    private val seats = event.venue.stands.first().seats.take(4).map { it.id }
    private val scopes = ArrayList<CoroutineScope>()
    private val stores = ArrayList<SqliteBookingStore>()
    private var now = 1_000_000L
    private val signer = com.example.ticketbooker.tickets.TicketSigner.random() // same key across "restarts", like the server's key file

    private fun start(): FakeBookingApi {
        stores.forEach { it.close() }
        val scope = CoroutineScope(Job()).also { scopes += it }
        val store = SqliteBookingStore(dbPath).also { stores += it }
        return FakeBookingApi(
            scope = scope, clock = { now }, holdTtlMillis = 60_000, latencyMillis = 0,
            simulateCrowd = false, initialClaims = { emptyMap() }, store = store, signer = signer,
        )
    }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    @Test
    fun paidBookingSurvivesRestart_andTheSeatsStaySold() = runBlocking<Unit> {
        val first = start()
        val hold = assertIs<HoldResult.Success>(first.holdSeats(event.id, seats.take(2), "alice")).hold
        val ticket = assertIs<PaymentResult.Succeeded>(first.payWithTestCard(hold.id)).ticket

        val second = start()
        assertEquals(listOf(ticket), second.tickets("alice"))
        val claims = second.seatClaims(event.id).value
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, "alice"), claims[seats[0]])
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, "alice"), claims[seats[1]])
        assertEquals(HoldResult.SeatUnavailable(listOf(seats[0])), second.holdSeats(event.id, listOf(seats[0]), "bob"))
    }

    @Test
    fun openHoldSurvivesRestart_withItsDeadline_andCanStillBePaid() = runBlocking<Unit> {
        val first = start()
        val hold = assertIs<HoldResult.Success>(first.holdSeats(event.id, seats.take(3), "alice")).hold
        now += 20_000

        val second = start()
        assertEquals(hold, second.activeHold(event.id, "alice"))
        assertEquals(hold.id, second.seatClaims(event.id).value[seats[2]]?.holdId)
        assertIs<PaymentResult.Succeeded>(second.payWithTestCard(hold.id))
    }

    @Test
    fun holdThatExpiredWhileDown_isDropped() = runBlocking<Unit> {
        val first = start()
        first.holdSeats(event.id, listOf(seats[0]), "alice")
        now += 61_000

        val second = start()
        assertNull(second.activeHold(event.id, "alice"))
        assertNull(second.seatClaims(event.id).value[seats[0]])
        assertIs<HoldResult.Success>(second.holdSeats(event.id, listOf(seats[0]), "bob"))
    }

    @Test
    fun basketChangesArePersisted() = runBlocking<Unit> {
        val first = start()
        val hold = assertIs<HoldResult.Success>(first.holdSeats(event.id, seats.take(3), "alice")).hold
        first.releaseSeat(hold.id, seats[1])

        val second = start()
        assertEquals(listOf(seats[0], seats[2]), second.activeHold(event.id, "alice")?.seatIds)
        second.releaseHold(hold.id)

        val third = start()
        assertNull(third.activeHold(event.id, "alice"))
        assertTrue(third.seatClaims(event.id).value.isEmpty())
    }

    @Test
    fun bookingReferencesNeverRepeatAcrossRestarts() = runBlocking<Unit> {
        val refs = (0 until 3).map { i ->
            val engine = start()
            val hold = assertIs<HoldResult.Success>(engine.holdSeats(event.id, listOf(seats[i]), "alice")).hold
            assertIs<PaymentResult.Succeeded>(engine.payWithTestCard(hold.id)).ticket.bookingRef
        }
        assertEquals(3, refs.toSet().size)
        assertEquals(3, start().tickets("alice").size)
    }

    @Test
    fun databaseRefusesToSellASeatTwice() {
        val store = SqliteBookingStore(dbPath).also { stores += it }
        store.book(Tickets.describe("TB-A", event.id, listOf(seats[0]), now), "alice", "none", payment("pay-a", "TB-A"))
        assertFailsWith<java.sql.SQLException> {
            store.book(Tickets.describe("TB-B", event.id, listOf(seats[0]), now), "bob", "none", payment("pay-b", "TB-B"))
        }
        // The failed booking left nothing half-written.
        val state = store.load()
        assertEquals(listOf("TB-A"), state.tickets.map { it.second.bookingRef })
        assertNotEquals("bob", state.bookedSeats[event.id]?.get(seats[0]))
        assertEquals(listOf("pay-a"), state.payments.map { it.id }) // pay-b rolled back with its booking
    }

    private fun payment(id: String, ref: String) = PaymentIntent(
        id = id, holdId = "none", eventId = event.id, userId = "x", amount = 1, seatIds = listOf(seats[0]),
        status = PaymentStatus.SUCCEEDED, bookingRef = ref, createdAtMillis = now,
    )

    @Test
    fun declinedAndPaidPaymentsSurviveRestart_andPayingAgainDoesNotDoubleBook() = runBlocking<Unit> {
        val first = start()
        val hold = assertIs<HoldResult.Success>(first.holdSeats(event.id, seats.take(1), "alice")).hold
        val payment = first.startPayment(hold.id)!!
        val ok = (com.example.ticketbooker.payments.TestCards.tokenize("4242424242424242", "12/30", "123", 2026, 1)
            as com.example.ticketbooker.payments.TestCards.Check.Ok).token
        val paid = assertIs<PaymentResult.Succeeded>(first.pay(payment.id, ok))

        val second = start()
        // A retried request after the restart returns the same booking instead of charging again.
        assertEquals(paid, second.pay(payment.id, ok))
        assertEquals(1, second.tickets("alice").size)
        assertEquals(PaymentStatus.SUCCEEDED, second.findPayment(payment.id)?.status)
    }

    @Test
    fun cancelTransferAndScan_surviveRestart() = runBlocking<Unit> {
        val first = start()
        fun buy(api: FakeBookingApi, seatIds: List<String>) = runBlocking {
            val hold = assertIs<HoldResult.Success>(api.holdSeats(event.id, seatIds, "alice")).hold
            assertIs<PaymentResult.Succeeded>(api.payWithTestCard(hold.id)).ticket
        }
        val cancelled = buy(first, seats.take(1))
        val given = buy(first, seats.drop(1).take(1))
        val scanned = buy(first, seats.drop(2).take(1))
        assertIs<com.example.ticketbooker.data.TicketActionResult.Done>(first.cancelBooking(cancelled.bookingRef, "alice"))
        val moved = assertIs<com.example.ticketbooker.data.TicketActionResult.Done>(first.transferTicket(given.bookingRef, "alice", "bob")).ticket
        assertEquals(com.example.ticketbooker.data.ScanResult.Verdict.ADMIT, first.scanTicket(scanned.qr!!).verdict)

        val second = start()
        val claims = second.seatClaims(event.id).value
        assertNull(claims[seats[0]], "cancelled seat is free")
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, "bob"), claims[seats[1]])
        assertEquals(
            mapOf(cancelled.bookingRef to com.example.ticketbooker.data.TicketStatus.CANCELLED, scanned.bookingRef to com.example.ticketbooker.data.TicketStatus.ACTIVE),
            second.tickets("alice").associate { it.bookingRef to it.status },
        )
        assertEquals(moved.qr, second.tickets("bob").single().qr)
        assertEquals(com.example.ticketbooker.data.ScanResult.Verdict.OLD_COPY, second.scanTicket(given.qr!!).verdict)
        assertEquals(com.example.ticketbooker.data.ScanResult.Verdict.ALREADY_USED, second.scanTicket(scanned.qr!!).verdict)
        // The refund is recorded with the payment.
        val refunds = java.sql.DriverManager.getConnection("jdbc:sqlite:$dbPath").use { c ->
            c.createStatement().executeQuery("SELECT count(*) FROM payments WHERE status = 'REFUNDED'").use { it.getInt(1) }
        }
        assertEquals(1, refunds)
    }
}
