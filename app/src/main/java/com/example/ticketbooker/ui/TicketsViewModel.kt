package com.example.ticketbooker.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ticketbooker.AppGraph
import com.example.ticketbooker.data.BookingApi
import com.example.ticketbooker.data.Ticket
import com.example.ticketbooker.data.TicketStore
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
)

class TicketsViewModel(
    private val api: BookingApi,
    private val store: TicketStore,
    private val userId: String = AppGraph.currentUserId,
) : ViewModel() {

    private val _ui = MutableStateFlow(TicketsUiState())
    val ui: StateFlow<TicketsUiState> = _ui.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            // Show the saved copy straight away, then update from the server.
            val cached = store.load()
            _ui.update { it.copy(tickets = cached, loading = true) }
            try {
                val merged = store.merge(api.tickets(userId), cached)
                store.save(merged)
                _ui.update { TicketsUiState(merged, loading = false, offline = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, offline = true) }
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { TicketsViewModel(AppGraph.bookingApi, AppGraph.ticketStore) }
        }
    }
}
