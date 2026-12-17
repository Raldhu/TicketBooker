package com.example.ticketbooker.payments

import com.example.ticketbooker.data.DemoData
import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.data.HoldResult
import com.example.ticketbooker.data.SeatClaim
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
class PaymentsTest {

    private val event = DemoData.events.first()
    private val stand = event.venue.stands.first()
    private val seats = stand.seats.take(3).map { it.id }

    private fun token(number: String) =
        (TestCards.tokenize(number, "12/30", "123", 2026, 12) as TestCards.Check.Ok).token
    private val ok = token("4242424242424242")
    private val verify = token("4000000000003220")
    private val declined = token("4000000000000002")
    private val noFunds = token("4000000000009995")

    private fun TestScope.api() = FakeBookingApi(
        scope = backgroundScope, clock = { testScheduler.currentTime }, holdTtlMillis = 60_000,
        latencyMillis = 10, simulateCrowd = false, initialClaims = { emptyMap() },
    )

    private suspend fun FakeBookingApi.checkout(n: Int = 2): PaymentIntent {
        val hold = (holdSeats(event.id, seats.take(n), "alice") as HoldResult.Success).hold
        return startPayment(hold.id)!!
    }

    // ---- cards on the phone ----

    @Test
    fun tokenize_acceptsTestCards_andRefusesEverythingElse() {
        val okCheck = TestCards.tokenize("4242 4242 4242 4242", "12/30", "123", 2026, 12)
        assertEquals("Visa •••• 4242", (okCheck as TestCards.Check.Ok).cardLabel)
        // A valid-looking card that isn't a test card never leaves the phone.
        val real = TestCards.tokenize("4111 1111 1111 1111", "12/30", "123", 2026, 12)
        assertEquals(TestCards.Field.NUMBER, (real as TestCards.Check.Invalid).field)
        assertTrue(real.message.contains("Test mode"))
        assertEquals(TestCards.Field.NUMBER, (TestCards.tokenize("4242 4242 4242 4241", "12/30", "123", 2026, 12) as TestCards.Check.Invalid).field)
        assertEquals(TestCards.Field.EXPIRY, (TestCards.tokenize("4242424242424242", "11/26", "123", 2026, 12) as TestCards.Check.Invalid).field)
        assertEquals(TestCards.Field.EXPIRY, (TestCards.tokenize("4242424242424242", "13/30", "123", 2026, 12) as TestCards.Check.Invalid).field)
        assertEquals(TestCards.Field.CVC, (TestCards.tokenize("4242424242424242", "12/30", "12", 2026, 12) as TestCards.Check.Invalid).field)
        assertTrue(TestCards.all.all { TestCards.luhnValid(it.number) })
    }

    @Test
    fun gatewayRefusesTokensItDidNotIssue() {
        assertTrue(FakePaymentGateway.charge("tok_live_whatever") is FakePaymentGateway.Charge.Declined)
    }

    // ---- the engine ----

    @Test
    fun serverPricesTheBasket() = runTest {
        val payment = api().checkout(2)
        assertEquals(stand.price * 2, payment.amount)
        assertEquals(PaymentStatus.REQUIRES_PAYMENT, payment.status)
    }

    @Test
    fun success_booksSeats_andTheTicketSaysHowItWasPaid() = runTest {
        val api = api()
        val payment = api.checkout()
        val result = api.pay(payment.id, ok) as PaymentResult.Succeeded
        assertEquals(PaymentStatus.SUCCEEDED, result.payment.status)
        assertEquals("Visa •••• 4242", result.ticket.paidWith)
        assertEquals(result.ticket.bookingRef, result.payment.bookingRef)
        assertEquals(SeatClaim.State.BOOKED, api.seatClaims(event.id).value[seats[0]]?.state)
        // Paying again is harmless: same booking, no second one.
        assertEquals(result, api.pay(payment.id, ok))
        assertEquals(1, api.tickets("alice").size)
    }

    @Test
    fun decline_keepsTheHold_andAnotherCardCanBeTried() = runTest {
        val api = api()
        val payment = api.checkout()
        val first = api.pay(payment.id, declined) as PaymentResult.Declined
        assertTrue(first.payment.failureMessage!!.contains("declined"))
        assertEquals(SeatClaim.State.HELD, api.seatClaims(event.id).value[seats[0]]?.state)
        val second = api.pay(payment.id, noFunds) as PaymentResult.Declined
        assertTrue(second.payment.failureMessage!!.contains("insufficient funds"))
        assertTrue(api.pay(payment.id, ok) is PaymentResult.Succeeded)
    }

    @Test
    fun verificationCard_needsApproval_beforeBooking() = runTest {
        val api = api()
        val payment = api.checkout()
        val waiting = api.pay(payment.id, verify) as PaymentResult.RequiresAction
        assertEquals("Visa •••• 3220", waiting.payment.cardLabel)
        assertEquals(SeatClaim.State.HELD, api.seatClaims(event.id).value[seats[0]]?.state)

        assertTrue(api.authenticate(payment.id, approve = false) is PaymentResult.Declined)
        assertTrue(api.pay(payment.id, verify) is PaymentResult.RequiresAction)
        val done = api.authenticate(payment.id, approve = true) as PaymentResult.Succeeded
        assertEquals("Visa •••• 3220", done.ticket.paidWith)
    }

    @Test
    fun expiredHold_isNeverCharged() = runTest {
        val api = api()
        val payment = api.checkout()
        advanceTimeBy(61_000)
        runCurrent()
        assertEquals(PaymentResult.HoldExpired, api.pay(payment.id, ok))
        assertTrue(api.tickets("alice").isEmpty())
        assertNull(api.seatClaims(event.id).value[seats[0]])
    }

    @Test
    fun basketChangedDuringCheckout_isNotCharged() = runTest {
        val api = api()
        val payment = api.checkout(2)
        api.holdSeats(event.id, listOf(seats[2]), "alice") // a seat added in another tab
        assertEquals(PaymentResult.BasketChanged, api.pay(payment.id, ok))
        assertTrue(api.tickets("alice").isEmpty())
        // A fresh checkout prices all three.
        val again = api.startPayment(payment.holdId)!!
        assertEquals(stand.price * 3, again.amount)
        assertTrue(api.pay(again.id, ok) is PaymentResult.Succeeded)
    }
}
