package com.ticket.booker3d.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ticket.booker3d.AppGraph
import com.ticket.booker3d.data.BookingApi
import com.ticket.booker3d.data.ScanResult
import com.ticket.booker3d.data.Ticket
import com.ticket.booker3d.data.TicketActionResult
import com.ticket.booker3d.data.TicketStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TicketsUiState(
    val tickets: List<Ticket> = emptyList(),
    val loading: Boolean = true,
    /** Showing the copy saved on the phone because the server couldn't be reached. */
    val offline: Boolean = false,
    /** The booking a cancel or transfer is running for. */
    val busyRef: String? = null,
    /** A one-off message for a snackbar. */
    val message: String? = null,
    /** Signed-in email, when login is on. */
    val email: String? = null,
    /** Whether to offer the gate scanner (staff only when login is on). */
    val canScan: Boolean = !AppGraph.signInRequired,
    /** An email/password account whose address isn't confirmed yet. */
    val needsVerification: Boolean = false,
)

class TicketsViewModel(
    private val api: BookingApi,
    private val store: TicketStore,
    val userId: String = AppGraph.currentUserId,
) : ViewModel() {

    private val _ui = MutableStateFlow(TicketsUiState())
    val ui: StateFlow<TicketsUiState> = _ui.asStateFlow()

    /** "I've clicked the link": checks again; or sends the email again. */
    fun checkVerification(resend: Boolean = false) = viewModelScope.launch {
        if (resend) {
            val sent = AppGraph.account.resendVerification()
            _ui.update { it.copy(message = if (sent) "Verification email sent to ${it.email}." else "Couldn't send it. Try again in a minute.") }
            return@launch
        }
        val ok = AppGraph.account.refreshVerification()
        runCatching { AppGraph.remoteApi.me() }.onSuccess { me -> _ui.update { it.copy(canScan = me.staff) } }
        _ui.update { it.copy(needsVerification = !ok, message = if (ok) "Email confirmed." else "Not confirmed yet. Open the link in the email first.") }
    }

    init {
        refresh()
        if (AppGraph.signInRequired) viewModelScope.launch {
            AppGraph.account.refreshVerification() // picks up a link clicked since last time
            _ui.update { it.copy(email = AppGraph.account.user.value?.email, needsVerification = AppGraph.account.needsVerification) }
            runCatching { AppGraph.remoteApi.me() }.onSuccess { me -> _ui.update { it.copy(email = me.email ?: it.email, canScan = me.staff) } }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            // Show the saved copy straight away, then replace it with the server's list.
            val cached = store.load()
            _ui.update { it.copy(tickets = cached, loading = true) }
            try {
                val fresh = api.tickets(userId).sortedByDescending { it.bookedAtMillis }
                store.save(fresh)
                _ui.update { it.copy(tickets = fresh, loading = false, offline = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, offline = true) }
            }
        }
    }

    /** Cancels a booking and refunds it. */
    fun cancel(ref: String) = act(ref) {
        when (val r = api.cancelBooking(ref, userId)) {
            is TicketActionResult.Done -> "Booking cancelled. €${r.ticket.refundedAmount ?: r.ticket.totalPrice} refunded" +
                (r.ticket.paidWith?.let { " to $it" } ?: "") + "."
            is TicketActionResult.Refused -> r.message
        }
    }

    /** Sends a ticket to another user. It leaves this phone's list. */
    fun transfer(ref: String, toUserId: String) = act(ref) {
        when (val r = api.transferTicket(ref, userId, toUserId.trim())) {
            is TicketActionResult.Done -> "Ticket $ref sent to ${toUserId.trim()}. It's in their My tickets now."
            is TicketActionResult.Refused -> r.message
        }
    }

    fun messageShown() = _ui.update { it.copy(message = null) }

    private fun act(ref: String, action: suspend () -> String) {
        if (_ui.value.busyRef != null) return
        _ui.update { it.copy(busyRef = ref) }
        viewModelScope.launch {
            val message = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't reach the server. Nothing was changed; try again."
            }
            _ui.update { it.copy(busyRef = null, message = message) }
            refresh()
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { TicketsViewModel(AppGraph.bookingApi, AppGraph.ticketStore) }
        }
    }
}

/** The gate scanner: sends each scanned code to the server and shows the verdict. */
class ScannerViewModel(private val api: BookingApi) : ViewModel() {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class Result(val result: ScanResult) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    fun check(code: String) {
        if (code.isBlank() || _state.value == State.Checking) return
        _state.value = State.Checking
        viewModelScope.launch {
            _state.value = try {
                State.Result(api.scanTicket(code.trim()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                State.Failed("Couldn't reach the server, so the ticket wasn't checked. Try again.")
            }
        }
    }

    fun reset() { _state.value = State.Idle }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { ScannerViewModel(AppGraph.bookingApi) }
        }
    }
}
