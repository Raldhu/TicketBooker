package com.example.ticketbooker.tickets

import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.data.HoldResult
import com.example.ticketbooker.data.ScanResult.Verdict
import com.example.ticketbooker.data.SeatClaim
import com.example.ticketbooker.data.Ticket
import com.example.ticketbooker.data.TicketActionResult
import com.example.ticketbooker.data.TicketStatus
import com.example.ticketbooker.data.payWithTestCard
import com.example.ticketbooker.payments.PaymentResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TicketSignerTest {
    private val signer = TicketSigner.random()

    @Test
    fun genuineCodesVerify_andAnyChangeBreaksThem() {
        val code = signer.sign("TB-1217-18", "ev-clasico-20261217", 1)
        assertEquals(TicketSigner.Code("TB-1217-18", "ev-clasico-20261217", 1), signer.verify(code))
        // Edit the reference, the issue, or one character of the signature: all rejected.
        assertNull(signer.verify(code.replace("TB-1217-18", "TB-1217-19")))
        assertNull(signer.verify(code.replace("|1|", "|2|")))
        assertNull(signer.verify(code.dropLast(1) + if (code.last() == '0') '1' else '0'))
        // Signed with another key, made up, or the old unsigned format.
        assertNull(signer.verify(TicketSigner.random().sign("TB-1217-18", "ev-clasico-20261217", 1)))
        assertNull(signer.verify("TB1|TB-1|ev|1|00000000000000000000000000000000"))
        assertNull(signer.verify("TICKETBOOKER|TB-1217-18|ev-clasico-20261217|a,b"))
    }

    @Test
    fun keyRoundTripsThroughHex() {
        val key = TicketSigner.newKey()
        val again = TicketSigner(TicketSigner.keyFromHex(TicketSigner.keyToHex(key)))
        assertNotNull(again.verify(TicketSigner(key).sign("TB-1", "ev", 3)))
    }
}

class TicketLifecycleTest {
    private val event = "ev-test"
    private val seats = listOf("S1", "S2")

    private fun TestScope.api() = FakeBookingApi(
        scope = backgroundScope, clock = { testScheduler.currentTime }, latencyMillis = 0,
        simulateCrowd = false, initialClaims = { emptyMap() },
    )

    private suspend fun FakeBookingApi.buy(user: String = "alice"): Ticket {
        val hold = (holdSeats(event, seats, user) as HoldResult.Success).hold
        return (payWithTestCard(hold.id) as PaymentResult.Succeeded).ticket
    }

    @Test
    fun ticketsCarryASignedCode_thatAdmitsOnce() = runTest {
        val api = api()
        val ticket = api.buy()
        val code = assertNotNull(ticket.qr).let { ticket.qr!! }
        assertEquals(code, api.tickets("alice").single().qr)

        val first = api.scanTicket(code)
        assertEquals(Verdict.ADMIT, first.verdict)
        assertNotNull(first.ticket?.usedAtMillis)
        assertEquals(Verdict.ALREADY_USED, api.scanTicket(code).verdict)
        assertEquals(Verdict.FORGED, api.scanTicket(code.replace("|1|", "|9|")).verdict)
        assertEquals(Verdict.FORGED, api.scanTicket("TICKETBOOKER|${ticket.bookingRef}|$event|S1,S2").verdict)

        // Once scanned in, it can't be cancelled or passed on.
        assertEquals("USED", (api.cancelBooking(ticket.bookingRef, "alice") as TicketActionResult.Refused).code)
        assertEquals("USED", (api.transferTicket(ticket.bookingRef, "alice", "bob") as TicketActionResult.Refused).code)
    }

    @Test
    fun cancel_refundsAndFreesTheSeats_andTheCodeStopsWorking() = runTest {
        val api = api()
        val ticket = api.buy()
        assertEquals("NOT_YOURS", (api.cancelBooking(ticket.bookingRef, "bob") as TicketActionResult.Refused).code)

        val done = api.cancelBooking(ticket.bookingRef, "alice") as TicketActionResult.Done
        assertEquals(TicketStatus.CANCELLED, done.ticket.status)
        assertEquals(ticket.totalPrice, done.ticket.refundedAmount)
        seats.forEach { assertNull("seat back on sale", api.seatClaims(event).value[it]) }
        assertTrue(api.holdSeats(event, seats, "bob") is HoldResult.Success)
        // Still listed for the owner, as cancelled; can't be cancelled twice; the gate refuses it.
        assertEquals(TicketStatus.CANCELLED, api.tickets("alice").single().status)
        assertEquals("CANCELLED", (api.cancelBooking(ticket.bookingRef, "alice") as TicketActionResult.Refused).code)
        assertEquals(Verdict.CANCELLED, api.scanTicket(ticket.qr!!).verdict)
    }

    @Test
    fun transfer_movesTheTicket_andTheOldCodeIsAnOldCopy() = runTest {
        val api = api()
        val ticket = api.buy()
        assertEquals("BAD_RECIPIENT", (api.transferTicket(ticket.bookingRef, "alice", "alice") as TicketActionResult.Refused).code)
        assertEquals("BAD_RECIPIENT", (api.transferTicket(ticket.bookingRef, "alice", " ") as TicketActionResult.Refused).code)

        val moved = (api.transferTicket(ticket.bookingRef, "alice", "bob") as TicketActionResult.Done).ticket
        assertEquals(2, moved.issue)
        assertEquals("alice", moved.transferredFrom)
        assertNotEquals(ticket.qr, moved.qr)
        assertTrue(api.tickets("alice").isEmpty())
        assertEquals(ticket.bookingRef, api.tickets("bob").single().bookingRef)
        seats.forEach { assertEquals(SeatClaim(SeatClaim.State.BOOKED, "bob"), api.seatClaims(event).value[it]) }

        assertEquals(Verdict.OLD_COPY, api.scanTicket(ticket.qr!!).verdict)
        assertEquals(Verdict.ADMIT, api.scanTicket(moved.qr!!).verdict)
        // The old owner can't change it any more; the new one could have.
        assertEquals("NOT_YOURS", (api.cancelBooking(ticket.bookingRef, "alice") as TicketActionResult.Refused).code)
    }
}
