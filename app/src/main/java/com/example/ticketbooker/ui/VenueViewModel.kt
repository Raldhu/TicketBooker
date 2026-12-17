package com.example.ticketbooker.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ticketbooker.AppGraph
import com.example.ticketbooker.data.BookingApi
import com.example.ticketbooker.data.Hold
import com.example.ticketbooker.data.HoldResult
import com.example.ticketbooker.data.SeatClaim
import com.example.ticketbooker.data.SeatFinder
import com.example.ticketbooker.payments.PaymentResult
import com.example.ticketbooker.payments.TestCards
import com.example.ticketbooker.data.Ticket
import com.example.ticketbooker.model.Event
import com.example.ticketbooker.model.SeatStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The three steps of the booking flow. */
sealed interface ViewMode {
    data object Overview : ViewMode
    data class StandFocus(val standId: String) : ViewMode
    data class SeatView(val standId: String, val seatId: String) : ViewMode
}

data class BasketSeat(
    val seatId: String,
    val standId: String,
    val standName: String,
    val row: Int,
    val number: Int,
    val price: Int,
) {
    val label get() = "Row $row, Seat $number"
}

/** The seats this user is holding for the event: one timer, paid for together. */
data class BasketUi(val holdId: String, val seats: List<BasketSeat>, val remainingSeconds: Long) {
    val total get() = seats.sumOf { it.price }
    val isFull get() = seats.size >= BookingApi.MAX_SEATS_PER_HOLD
    fun contains(seatId: String) = seats.any { it.seatId == seatId }
}

/** The checkout sheet: card form, processing, and the card's verification step. */
data class CheckoutUi(
    val step: Step,
    val paymentId: String? = null,
    /** Set by the server once checkout starts. */
    val amount: Int? = null,
    val seatCount: Int = 0,
    /** The card being verified, e.g. "Visa •••• 3220". */
    val cardLabel: String? = null,
    /** Why the last attempt didn't go through (declined, network). */
    val error: String? = null,
    /** A problem with what was typed, shown under that field. */
    val fieldError: TestCards.Field? = null,
    val fieldMessage: String? = null,
) {
    enum class Step { STARTING, ENTER_CARD, PROCESSING, VERIFY }
}

data class VenueUiState(
    val mode: ViewMode = ViewMode.Overview,
    val inspectedStandId: String? = null,
    val basket: BasketUi? = null,
    /** The basket card is expanded over the 3D view. */
    val basketOpen: Boolean = false,
    /** How many seats "find seats together" looks for. */
    val partySize: Int = 2,
    /** A hold, release or payment call is in flight. */
    val busy: Boolean = false,
    /** One-off message for a snackbar; clear it with [VenueViewModel.messageShown]. */
    val message: String? = null,
    /** Set after a successful payment, for the confirmation card. */
    val lastTicket: Ticket? = null,
    val checkout: CheckoutUi? = null,
)

class VenueViewModel(
    val event: Event,
    private val api: BookingApi,
    private val userId: String = AppGraph.currentUserId,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val standsById = event.venue.stands.associateBy { it.id }
    private val seatsById = event.venue.stands.flatMap { it.seats }.associateBy { it.id }

    private val _ui = MutableStateFlow(VenueUiState())
    val ui: StateFlow<VenueUiState> = _ui.asStateFlow()

    private val claims = api.seatClaims(event.id)

    /** Seat ID to status as this user sees it. Available seats are absent. */
    val seatStatuses: StateFlow<Map<String, SeatStatus>> = claims
        .map(::toStatuses)
        .stateIn(viewModelScope, SharingStarted.Eagerly, toStatuses(claims.value))

    /** Stand ID to number of seats that aren't available. */
    val takenPerStand: StateFlow<Map<String, Int>> = seatStatuses
        .map(::countTaken)
        .stateIn(viewModelScope, SharingStarted.Eagerly, countTaken(seatStatuses.value))

    private var timerJob: Job? = null
    private var timerHoldId: String? = null

    /** False while the live seat feed is reconnecting; the UI shows a banner. */
    val isConnected: StateFlow<Boolean> = api.isConnected

    /**
     * Seats of our basket that the live feed has shown as ours. Over a real network the hold
     * response can arrive before the feed shows it, so a seat that isn't in the feed only means
     * "expired" once the feed has confirmed it.
     */
    private val seenInFeed = HashSet<String>()

    init {
        // A basket made earlier survives leaving the screen; pick it back up.
        viewModelScope.launch { guarded { api.activeHold(event.id, userId) }?.let(::applyHold) }
        // Follow the server if our hold disappears (expired there first) or a seat goes to someone else.
        viewModelScope.launch {
            claims.collect { current ->
                val state = _ui.value
                val basket = state.basket ?: return@collect
                if (state.busy) return@collect
                for (seat in basket.seats) {
                    val claim = current[seat.seatId]
                    when {
                        claim?.holdId == basket.holdId -> seenInFeed += seat.seatId
                        // Sold to us: a payment that finished; its response may still be on the way.
                        claim?.state == SeatClaim.State.BOOKED && claim.userId == userId -> return@collect
                        seat.seatId in seenInFeed || (claim != null && claim.userId != userId) -> {
                            endHold("Your hold on ${basket.describe()} expired.")
                            return@collect
                        }
                    }
                }
            }
        }
    }

    // ---- Navigation ----

    fun inspectStand(standId: String?) = _ui.update { it.copy(inspectedStandId = standId) }

    /** Tap on a stand in the overview: the first tap shows its info, the second opens it. */
    fun onOverviewStandTapped(standId: String?) = _ui.update {
        when {
            standId == null -> it.copy(inspectedStandId = null)
            standId == it.inspectedStandId -> it.copy(mode = ViewMode.StandFocus(standId))
            else -> it.copy(inspectedStandId = standId)
        }
    }

    fun openStand(standId: String) = _ui.update { it.copy(mode = ViewMode.StandFocus(standId), inspectedStandId = standId) }

    fun openSeat(seatId: String) {
        val seat = seatsById[seatId] ?: return
        _ui.update { it.copy(mode = ViewMode.SeatView(seat.standId, seat.id)) }
    }

    /** Returns false when already at the overview, meaning the screen should close. */
    fun back(): Boolean {
        when (val m = _ui.value.mode) {
            is ViewMode.SeatView -> _ui.update { it.copy(mode = ViewMode.StandFocus(m.standId)) }
            is ViewMode.StandFocus -> _ui.update { it.copy(mode = ViewMode.Overview, inspectedStandId = m.standId) }
            ViewMode.Overview -> return false
        }
        return true
    }

    // ---- Booking ----

    /** Adds one seat to the basket (starting a hold if there isn't one). */
    fun holdSeat(seatId: String) = addSeats(listOf(seatId))

    fun setPartySize(size: Int) = _ui.update { it.copy(partySize = size.coerceIn(1, BookingApi.MAX_SEATS_PER_HOLD)) }

    /** Finds [VenueUiState.partySize] seats side by side in [standId], holds them and shows their view. */
    fun holdBestTogether(standId: String) {
        val stand = standsById[standId] ?: return
        val count = _ui.value.partySize
        val seats = SeatFinder.bestTogether(stand, seatStatuses.value.keys, count)
        if (seats == null) {
            _ui.update { it.copy(message = "No $count seats together left in ${stand.name}. Try fewer, or another stand.") }
            return
        }
        addSeats(seats.map { it.id }, thenOpen = seats[(seats.size - 1) / 2].id)
    }

    private fun addSeats(seatIds: List<String>, thenOpen: String? = null) {
        val state = _ui.value
        if (state.busy) return
        val basket = state.basket
        val fresh = seatIds.filterNot { basket?.contains(it) == true }
        if (fresh.isEmpty()) return
        if ((basket?.seats?.size ?: 0) + fresh.size > BookingApi.MAX_SEATS_PER_HOLD) {
            _ui.update { it.copy(message = "You can book up to ${BookingApi.MAX_SEATS_PER_HOLD} seats at once.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            when (val result = guarded { api.holdSeats(event.id, fresh, userId) }) {
                is HoldResult.Success -> {
                    applyHold(result.hold)
                    thenOpen?.let(::openSeat)
                }
                is HoldResult.SeatUnavailable -> _ui.update {
                    it.copy(
                        message = if (result.seatIds.size == 1 && fresh.size == 1) "Sorry, someone else just took this seat."
                        else "Someone else just took ${result.seatIds.size} of those seats. Try again.",
                    )
                }
                is HoldResult.TooManySeats -> _ui.update { it.copy(message = "You can book up to ${result.max} seats at once.") }
                null -> Unit // error already reported
            }
            _ui.update { it.copy(busy = false) }
        }
    }

    /** Takes one seat out of the basket; the last one ends the hold. */
    fun removeSeat(seatId: String) {
        val basket = _ui.value.basket ?: return
        if (_ui.value.busy || !basket.contains(seatId)) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            seenInFeed -= seatId // its disappearance from the feed is expected now
            val result = guarded { Result.success(api.releaseSeat(basket.holdId, seatId)) }
            if (result != null) {
                val left = result.getOrNull()
                if (left == null) {
                    timerJob?.cancel()
                    _ui.update { it.copy(basket = null, basketOpen = false) }
                } else {
                    applyHold(left)
                }
            }
            _ui.update { it.copy(busy = false) }
        }
    }

    fun releaseHold() {
        val basket = _ui.value.basket ?: return
        if (_ui.value.busy) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            if (guarded { api.releaseHold(basket.holdId) } != null) {
                timerJob?.cancel()
                seenInFeed.clear()
                _ui.update { it.copy(basket = null, basketOpen = false, message = "Released ${basket.describe()}.") }
            }
            _ui.update { it.copy(busy = false) }
        }
    }

    // ---- Checkout (sandbox payments) ----

    /** Opens checkout for the basket: the server prices it first. */
    fun openCheckout() {
        val basket = _ui.value.basket ?: return
        if (_ui.value.busy) return
        _ui.update { it.copy(basketOpen = false, checkout = CheckoutUi(CheckoutUi.Step.STARTING, seatCount = basket.seats.size)) }
        viewModelScope.launch {
            val started = guarded { Result.success(api.startPayment(basket.holdId)) }
            val payment = started?.getOrNull()
            when {
                started == null -> _ui.update { it.copy(checkout = null) } // network message already shown
                payment == null -> {
                    _ui.update { it.copy(checkout = null) }
                    endHold("Your hold expired before checkout. You weren't charged.")
                }
                else -> _ui.update {
                    it.copy(checkout = it.checkout?.copy(step = CheckoutUi.Step.ENTER_CARD, paymentId = payment.id, amount = payment.amount))
                }
            }
        }
    }

    /** Checks the card on the phone, then charges its token. Card numbers never leave the phone. */
    fun payWithCard(number: String, expiry: String, cvc: String) {
        val checkout = _ui.value.checkout ?: return
        val paymentId = checkout.paymentId ?: return
        if (checkout.step != CheckoutUi.Step.ENTER_CARD) return
        val now = java.util.Calendar.getInstance()
        when (val check = TestCards.tokenize(number, expiry, cvc, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH) + 1)) {
            is TestCards.Check.Invalid -> _ui.update {
                it.copy(checkout = checkout.copy(fieldError = check.field, fieldMessage = check.message, error = null))
            }
            is TestCards.Check.Ok -> runPayment(checkout.copy(cardLabel = check.cardLabel)) { api.pay(paymentId, check.token) }
        }
    }

    /** The card's verification step: the holder approves or refuses the payment. */
    fun verifyPayment(approve: Boolean) {
        val checkout = _ui.value.checkout ?: return
        val paymentId = checkout.paymentId ?: return
        if (checkout.step != CheckoutUi.Step.VERIFY) return
        runPayment(checkout) { api.authenticate(paymentId, approve) }
    }

    fun closeCheckout() = _ui.update { if (it.checkout?.step == CheckoutUi.Step.PROCESSING) it else it.copy(checkout = null) }

    private fun runPayment(checkout: CheckoutUi, call: suspend () -> PaymentResult) {
        _ui.update {
            it.copy(busy = true, checkout = checkout.copy(step = CheckoutUi.Step.PROCESSING, error = null, fieldError = null, fieldMessage = null))
        }
        viewModelScope.launch {
            val result = guarded(reportErrors = false) { call() }
            _ui.update { state ->
                val current = state.checkout ?: checkout
                when (result) {
                    null -> state.copy(
                        checkout = current.copy(
                            step = if (current.cardLabel != null && checkout.step == CheckoutUi.Step.VERIFY) CheckoutUi.Step.VERIFY else CheckoutUi.Step.ENTER_CARD,
                            error = "Couldn't reach the payment server. Try again; you won't be charged twice.",
                        ),
                    )
                    is PaymentResult.Succeeded -> {
                        timerJob?.cancel()
                        seenInFeed.clear()
                        state.copy(basket = null, basketOpen = false, checkout = null, lastTicket = result.ticket)
                    }
                    is PaymentResult.RequiresAction ->
                        state.copy(checkout = current.copy(step = CheckoutUi.Step.VERIFY, cardLabel = result.payment.cardLabel))
                    is PaymentResult.Declined ->
                        state.copy(checkout = current.copy(step = CheckoutUi.Step.ENTER_CARD, error = result.payment.failureMessage))
                    PaymentResult.HoldExpired -> {
                        timerJob?.cancel()
                        seenInFeed.clear()
                        state.copy(
                            basket = null, basketOpen = false, checkout = null,
                            message = "Your hold expired before payment went through. You weren't charged.",
                        )
                    }
                    PaymentResult.BasketChanged -> state.copy(
                        checkout = null, basketOpen = true,
                        message = "Your seats changed during checkout. You weren't charged; check your basket and pay again.",
                    )
                }
            }
            _ui.update { it.copy(busy = false) }
        }
    }

    fun setBasketOpen(open: Boolean) = _ui.update { it.copy(basketOpen = open && it.basket != null) }

    fun ticketShown() = _ui.update { it.copy(lastTicket = null) }

    fun messageShown() = _ui.update { it.copy(message = null) }

    // ---- Internals ----

    /** Shows [hold] as the basket, and (re)starts the countdown if it's a new hold. */
    private fun applyHold(hold: Hold) {
        val seats = hold.seatIds.mapNotNull { id ->
            val seat = seatsById[id] ?: return@mapNotNull null
            val stand = standsById.getValue(seat.standId)
            BasketSeat(seat.id, stand.id, stand.name, seat.row + 1, seat.number + 1, stand.price)
        }
        seats.forEach { if (claims.value[it.seatId]?.holdId == hold.id) seenInFeed += it.seatId }
        _ui.update { it.copy(basket = BasketUi(hold.id, seats, secondsLeft(hold.expiresAtMillis))) }
        if (timerHoldId == hold.id && timerJob?.isActive == true) return
        timerHoldId = hold.id
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                val remaining = hold.expiresAtMillis - clock()
                if (remaining <= 0) {
                    endHold("Your hold on ${_ui.value.basket?.describe() ?: "your seats"} expired.")
                    break
                }
                _ui.update { s -> s.copy(basket = s.basket?.copy(remainingSeconds = secondsLeft(hold.expiresAtMillis))) }
                // Wake on the next whole-second boundary so the display never skips.
                delay((remaining - 1) % 1000 + 1)
            }
        }
    }

    /** Runs a server call; on failure shows a message and returns null. Cancellation still propagates. */
    private suspend fun <T> guarded(reportErrors: Boolean = true, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (reportErrors) {
            _ui.update { it.copy(message = "Couldn't reach the booking server. Check your connection and try again.") }
        }
        null
    }

    private fun endHold(message: String) {
        timerJob?.cancel()
        seenInFeed.clear()
        _ui.update {
            // A payment in flight gets the final word from the server; otherwise close checkout too.
            val checkout = it.checkout?.takeIf { c -> c.step == CheckoutUi.Step.PROCESSING }
            it.copy(basket = null, basketOpen = false, checkout = checkout, message = message)
        }
    }

    private fun secondsLeft(expiresAt: Long) = ((expiresAt - clock()).coerceAtLeast(0) + 999) / 1000

    private fun toStatuses(claims: Map<String, SeatClaim>): Map<String, SeatStatus> = claims.mapValues { (_, c) ->
        val mine = c.userId == userId
        when (c.state) {
            SeatClaim.State.HELD -> if (mine) SeatStatus.MY_HOLD else SeatStatus.HELD
            SeatClaim.State.BOOKED -> if (mine) SeatStatus.YOURS else SeatStatus.BOOKED
        }
    }

    private fun countTaken(statuses: Map<String, SeatStatus>): Map<String, Int> =
        event.venue.stands.associate { s -> s.id to s.seats.count { statuses.containsKey(it.id) } }

    private fun BasketUi.describe() = seats.singleOrNull()?.label ?: "${seats.size} seats"

    companion object {
        fun factory(event: Event, api: BookingApi = AppGraph.bookingApi): ViewModelProvider.Factory =
            viewModelFactory { initializer { VenueViewModel(event, api) } }
    }
}

fun formatCountdown(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)
