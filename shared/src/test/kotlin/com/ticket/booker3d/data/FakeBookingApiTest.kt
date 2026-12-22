package com.ticket.booker3d.data

import com.ticket.booker3d.payments.PaymentResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FakeBookingApiTest {

    private val ttl = 60_000L
    private val event = "ev-test"
    private val seat = "S1"

    private fun TestScope.api() = FakeBookingApi(
        scope = backgroundScope,
        clock = { testScheduler.currentTime },
        holdTtlMillis = ttl,
        latencyMillis = 100,
        simulateCrowd = false,
        initialClaims = { mapOf("TAKEN" to SeatClaim(SeatClaim.State.BOOKED, "other")) },
        canSell = { _, _ -> true },
    )

    private suspend fun FakeBookingApi.hold(vararg seats: String, user: String = "alice") =
        (holdSeats(event, seats.toList(), user) as HoldResult.Success).hold

    @Test
    fun firstHoldWins_secondIsRejected() = runTest {
        val api = api()
        val first = api.holdSeats(event, listOf(seat), "alice")
        val second = api.holdSeats(event, listOf(seat), "bob")
        assertTrue(first is HoldResult.Success)
        assertEquals(HoldResult.SeatUnavailable(listOf(seat)), second)
        assertEquals(SeatClaim.State.HELD, api.seatClaims(event).value[seat]?.state)
    }

    @Test
    fun holdIsAllOrNothing() = runTest {
        val api = api()
        assertEquals(HoldResult.SeatUnavailable(listOf("TAKEN")), api.holdSeats(event, listOf("S1", "TAKEN", "S2"), "alice"))
        assertNull(api.seatClaims(event).value["S1"])
        assertNull(api.activeHold(event, "alice"))
    }

    @Test
    fun addingSeatsJoinsTheBasket_andKeepsItsDeadline() = runTest {
        val api = api()
        val first = api.hold("S1")
        advanceTimeBy(10_000)
        val grown = api.hold("S2", "S3")
        assertEquals(first.id, grown.id)
        assertEquals(listOf("S1", "S2", "S3"), grown.seatIds)
        assertEquals(first.expiresAtMillis, grown.expiresAtMillis)
        advanceTimeBy(ttl)
        runCurrent()
        assertEquals(setOf("TAKEN"), api.seatClaims(event).value.keys)
    }

    @Test
    fun basketIsCappedAtSixSeats() = runTest {
        val api = api()
        api.hold("S1", "S2", "S3", "S4")
        assertEquals(HoldResult.TooManySeats(6), api.holdSeats(event, listOf("S5", "S6", "S7"), "alice"))
        assertTrue(api.holdSeats(event, listOf("S5", "S6"), "alice") is HoldResult.Success)
    }

    @Test
    fun releasingOneSeatFreesOnlyThatSeat_lastOneEndsTheHold() = runTest {
        val api = api()
        val hold = api.hold("S1", "S2")
        assertEquals(listOf("S2"), api.releaseSeat(hold.id, "S1")?.seatIds)
        assertNull(api.seatClaims(event).value["S1"])
        assertEquals(hold.id, api.seatClaims(event).value["S2"]?.holdId)
        assertNull(api.releaseSeat(hold.id, "S2"))
        assertNull(api.activeHold(event, "alice"))
        assertTrue(api.seatClaims(event).value.keys == setOf("TAKEN"))
    }

    @Test
    fun bookedSeatCannotBeHeld() = runTest {
        assertEquals(HoldResult.SeatUnavailable(listOf("TAKEN")), api().holdSeats(event, listOf("TAKEN"), "alice"))
    }

    @Test
    fun holdExpiresOnServer_andConfirmFails() = runTest {
        val api = api()
        val hold = api.hold(seat)
        advanceTimeBy(ttl + 1)
        runCurrent()
        assertNull(api.seatClaims(event).value[seat])
        assertNull(api.activeHold(event, "alice"))
        assertEquals(PaymentResult.HoldExpired, api.payWithTestCard(hold.id))
    }

    @Test
    fun confirmBooksEverySeat_andTheTicketIsListedForItsOwnerOnly() = runTest {
        val api = api()
        val hold = api.hold("S1", "S2")
        val ticket = (api.payWithTestCard(hold.id) as PaymentResult.Succeeded).ticket
        assertEquals(setOf("S1", "S2"), ticket.seats.map { it.seatId }.toSet())
        advanceTimeBy(ttl + 1)
        runCurrent()
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, "alice"), api.seatClaims(event).value["S1"])
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, "alice"), api.seatClaims(event).value["S2"])
        assertEquals(listOf(ticket), api.tickets("alice"))
        assertTrue(api.tickets("bob").isEmpty())
    }

    @Test
    fun ticketsDescribeSeatsFromTheCatalogue() {
        val ev = DemoData.events.first { it.venue.id == DemoData.demoVenue.id }
        val stand = ev.venue.stands.first()
        val ids = stand.seats.take(2).map { it.id }
        val ticket = Tickets.describe("TB-1", ev.id, ids, 0)
        assertEquals(ev.title, ticket.eventTitle)
        assertEquals(stand.price * 2, ticket.totalPrice)
        assertEquals(listOf(1, 2), ticket.seats.map { it.number })
        assertTrue(ticket.seats.all { it.row == 1 && it.standName == stand.name })
    }

    @Test
    fun releaseFreesSeatForOthers() = runTest {
        val api = api()
        val hold = api.hold(seat)
        api.releaseHold(hold.id)
        assertNull(api.seatClaims(event).value[seat])
        assertTrue(api.holdSeats(event, listOf(seat), "bob") is HoldResult.Success)
    }
}
