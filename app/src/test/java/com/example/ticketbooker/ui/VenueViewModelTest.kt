package com.example.ticketbooker.ui

import com.example.ticketbooker.data.BookingApi
import com.example.ticketbooker.data.BookingException
import com.example.ticketbooker.data.DemoData
import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.data.HoldResult
import com.example.ticketbooker.data.SeatClaim
import com.example.ticketbooker.payments.TestCards
import com.example.ticketbooker.model.SeatStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VenueViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val ttl = 120_000L
    private val event = DemoData.events.first()
    private val seatId = event.venue.stands.first().seats.first().id
    private val otherSeatId = event.venue.stands.first().seats[1].id

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.api() = FakeBookingApi(
        scope = backgroundScope,
        clock = { testScheduler.currentTime },
        holdTtlMillis = ttl,
        latencyMillis = 100,
        simulateCrowd = false,
        initialClaims = { emptyMap() },
    )

    private fun TestScope.vm(api: BookingApi) =
        VenueViewModel(event, api, userId = "me", clock = { testScheduler.currentTime })

    @Test
    fun holdStartsCountdown_thenExpires() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceTimeBy(150)
        runCurrent()
        assertEquals(120L, vm.ui.value.basket?.remainingSeconds)
        assertEquals(SeatStatus.MY_HOLD, vm.seatStatuses.value[seatId])

        advanceTimeBy(45_000)
        runCurrent()
        assertEquals(75L, vm.ui.value.basket?.remainingSeconds)

        advanceTimeBy(ttl)
        runCurrent()
        assertNull(vm.ui.value.basket)
        assertTrue(vm.ui.value.message!!.contains("expired"))
        assertNull(vm.seatStatuses.value[seatId]) // available again
    }

    @Test
    fun payBeforeExpiry_seatBecomesYours() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        pay(vm)
        advanceUntilIdleOr(2_000)
        assertNull(vm.ui.value.basket)
        assertEquals(SeatStatus.YOURS, vm.seatStatuses.value[seatId])
        assertEquals(listOf(seatId), vm.ui.value.lastTicket?.seats?.map { it.seatId })
    }

    @Test
    fun seatTakenByOtherUser_showsMessage_noHold() = runTest(dispatcher) {
        val api = api()
        val vm = vm(api)
        assertTrue(api.holdSeats(event.id, listOf(seatId), "someone-else") is HoldResult.Success)
        runCurrent()
        assertEquals(SeatStatus.HELD, vm.seatStatuses.value[seatId])
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        assertNull(vm.ui.value.basket)
        assertTrue(vm.ui.value.message!!.contains("someone else"))
    }

    @Test
    fun holdingAnotherSeat_addsItToTheBasket_andPayingBooksBoth() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        val firstDeadline = vm.ui.value.basket?.remainingSeconds
        vm.holdSeat(otherSeatId)
        advanceUntilIdleOr(1_000)
        assertEquals(listOf(seatId, otherSeatId), vm.ui.value.basket?.seats?.map { it.seatId })
        assertEquals("one shared timer", firstDeadline!! - 1, vm.ui.value.basket?.remainingSeconds)
        assertEquals(SeatStatus.MY_HOLD, vm.seatStatuses.value[seatId])
        assertEquals(SeatStatus.MY_HOLD, vm.seatStatuses.value[otherSeatId])

        pay(vm)
        advanceUntilIdleOr(2_000)
        assertEquals(SeatStatus.YOURS, vm.seatStatuses.value[seatId])
        assertEquals(SeatStatus.YOURS, vm.seatStatuses.value[otherSeatId])
        assertEquals(2, vm.ui.value.lastTicket?.seats?.size)
        assertEquals(event.venue.stands.first().price * 2, vm.ui.value.lastTicket?.totalPrice)
    }

    @Test
    fun removingOneSeat_keepsTheRest_andDoesNotLookLikeExpiry() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        vm.holdSeat(otherSeatId)
        advanceUntilIdleOr(1_000)
        vm.removeSeat(seatId)
        advanceUntilIdleOr(1_000)
        assertEquals(listOf(otherSeatId), vm.ui.value.basket?.seats?.map { it.seatId })
        assertNull(vm.seatStatuses.value[seatId])
        assertNull(vm.ui.value.message)

        vm.removeSeat(otherSeatId)
        advanceUntilIdleOr(1_000)
        assertNull(vm.ui.value.basket)
    }

    @Test
    fun findTogether_holdsAdjacentSeats_andOpensTheirView() = runTest(dispatcher) {
        val vm = vm(api())
        val stand = event.venue.stands.first()
        vm.setPartySize(3)
        vm.holdBestTogether(stand.id)
        advanceUntilIdleOr(1_000)
        val seats = vm.ui.value.basket!!.seats
        assertEquals(3, seats.size)
        assertEquals(1, seats.map { it.row }.distinct().size)
        assertEquals(listOf(0, 1, 2), seats.map { it.number - seats.first().number })
        val mode = vm.ui.value.mode as ViewMode.SeatView
        assertEquals(seats[1].seatId, mode.seatId)
    }

    @Test
    fun basketIsCappedAtSix() = runTest(dispatcher) {
        val vm = vm(api())
        vm.setPartySize(6)
        vm.holdBestTogether(event.venue.stands.first().id)
        advanceUntilIdleOr(1_000)
        assertTrue(vm.ui.value.basket!!.isFull)
        val spare = event.venue.stands.first().seats.first { s -> vm.ui.value.basket!!.seats.none { it.seatId == s.id } }
        vm.holdSeat(spare.id)
        advanceUntilIdleOr(1_000)
        assertEquals(6, vm.ui.value.basket?.seats?.size)
        assertTrue(vm.ui.value.message!!.contains("up to 6"))
    }

    @Test
    fun holdSurvivesNewViewModel() = runTest(dispatcher) {
        val api = api()
        vm(api).holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        val reopened = vm(api)
        runCurrent()
        assertNotNull(reopened.ui.value.basket)
        assertEquals(listOf(seatId), reopened.ui.value.basket?.seats?.map { it.seatId })
    }

    @Test
    fun backStepsOutThroughTheFlow() = runTest(dispatcher) {
        val vm = vm(api())
        vm.openSeat(seatId)
        assertTrue(vm.ui.value.mode is ViewMode.SeatView)
        assertTrue(vm.back()); assertTrue(vm.ui.value.mode is ViewMode.StandFocus)
        assertTrue(vm.back()); assertEquals(ViewMode.Overview, vm.ui.value.mode)
        assertEquals(false, vm.back())
    }

    @Test
    fun serverDown_showsMessage_andKeepsHoldForRetry() = runTest(dispatcher) {
        val real = api()
        val flaky = FlakyApi(real)
        val vm = vm(flaky)

        flaky.down = true
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        assertNull(vm.ui.value.basket)
        assertTrue(vm.ui.value.message!!.contains("Couldn't reach"))
        assertEquals(false, vm.ui.value.busy)

        flaky.down = false
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        flaky.down = true
        pay(vm)
        advanceUntilIdleOr(1_000)
        assertNotNull("hold survives a failed payment call", vm.ui.value.basket)

        flaky.down = false
        pay(vm)
        advanceUntilIdleOr(2_000)
        assertEquals(SeatStatus.YOURS, vm.seatStatuses.value[seatId])
    }

    @Test
    fun holdResponseBeforeFeedUpdate_isNotTreatedAsExpired() = runTest(dispatcher) {
        // Simulates the network race: the hold call returns, but the live feed hasn't shown it yet.
        val real = api()
        val laggingFeed = MutableStateFlow<Map<String, SeatClaim>>(emptyMap())
        val vm = vm(object : BookingApi by real {
            override fun seatClaims(eventId: String) = laggingFeed
        })
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        laggingFeed.value = mapOf("unrelated" to SeatClaim(SeatClaim.State.BOOKED, "other")) // some other seat changes
        runCurrent()
        assertNotNull(vm.ui.value.basket)

        // Once the feed has shown the hold, its disappearance means it expired on the server.
        laggingFeed.value = real.seatClaims(event.id).value
        runCurrent()
        laggingFeed.value = emptyMap()
        runCurrent()
        assertNull(vm.ui.value.basket)
    }

    /** Opens checkout and pays with [card] ("12/30", CVC 123). */
    private fun TestScope.pay(vm: VenueViewModel, card: String = "4242424242424242") {
        vm.openCheckout()
        advanceUntilIdleOr(1_000)
        if (vm.ui.value.checkout?.step == CheckoutUi.Step.ENTER_CARD) {
            vm.payWithCard(card, "1230", "123")
            advanceUntilIdleOr(2_000)
        }
    }

    @Test
    fun checkout_serverPrices_declineKeepsHold_thenAnotherCardPays() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        pay(vm, "4000000000000002")
        val checkout = vm.ui.value.checkout!!
        assertEquals(CheckoutUi.Step.ENTER_CARD, checkout.step)
        assertEquals(event.venue.stands.first().price, checkout.amount)
        assertTrue(checkout.error!!.contains("declined"))
        assertNotNull(vm.ui.value.basket)
        assertEquals(SeatStatus.MY_HOLD, vm.seatStatuses.value[seatId])

        vm.payWithCard("4242 4242 4242 4242", "12/30", "123")
        advanceUntilIdleOr(2_000)
        assertNull(vm.ui.value.checkout)
        assertEquals("Visa •••• 4242", vm.ui.value.lastTicket?.paidWith)
        assertEquals(SeatStatus.YOURS, vm.seatStatuses.value[seatId])
    }

    @Test
    fun checkout_badCardDetails_stayOnThePhone() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        vm.openCheckout()
        advanceUntilIdleOr(1_000)
        vm.payWithCard("4111111111111111", "12/30", "123") // valid number, not a test card
        assertEquals(TestCards.Field.NUMBER, vm.ui.value.checkout?.fieldError)
        vm.payWithCard("4242424242424242", "01/20", "123")
        assertEquals(TestCards.Field.EXPIRY, vm.ui.value.checkout?.fieldError)
        assertEquals(CheckoutUi.Step.ENTER_CARD, vm.ui.value.checkout?.step)
    }

    @Test
    fun checkout_verificationStep() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        pay(vm, "4000000000003220")
        assertEquals(CheckoutUi.Step.VERIFY, vm.ui.value.checkout?.step)
        vm.verifyPayment(approve = false)
        advanceUntilIdleOr(2_000)
        assertTrue(vm.ui.value.checkout!!.error!!.contains("verification failed"))
        vm.payWithCard("4000000000003220", "12/30", "123")
        advanceUntilIdleOr(2_000)
        vm.verifyPayment(approve = true)
        advanceUntilIdleOr(2_000)
        assertEquals("Visa •••• 3220", vm.ui.value.lastTicket?.paidWith)
    }

    @Test
    fun holdExpiringDuringCheckout_closesIt() = runTest(dispatcher) {
        val vm = vm(api())
        vm.holdSeat(seatId)
        advanceUntilIdleOr(1_000)
        vm.openCheckout()
        advanceUntilIdleOr(1_000)
        advanceTimeBy(ttl)
        runCurrent()
        assertNull(vm.ui.value.checkout)
        assertNull(vm.ui.value.basket)
    }

    private class FlakyApi(private val real: BookingApi) : BookingApi by real {
        var down = false
        private fun check() { if (down) throw BookingException("down") }
        override suspend fun holdSeats(eventId: String, seatIds: List<String>, userId: String) = check().let { real.holdSeats(eventId, seatIds, userId) }
        override suspend fun startPayment(holdId: String) = check().let { real.startPayment(holdId) }
        override suspend fun pay(paymentId: String, cardToken: String) = check().let { real.pay(paymentId, cardToken) }
        override suspend fun releaseHold(holdId: String) = check().let { real.releaseHold(holdId) }
    }

    /** The hold timer keeps scheduling work, so step a bounded amount of virtual time instead of "until idle". */
    private fun TestScope.advanceUntilIdleOr(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }
}
