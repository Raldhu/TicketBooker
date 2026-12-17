package com.example.ticketbooker.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ticketbooker.AppGraph
import com.example.ticketbooker.api.EventDto
import com.example.ticketbooker.data.EventRepository
import com.example.ticketbooker.model.Event
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Loading → content or error, with retry. */
sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
    data class Failed(val message: String) : Loadable<Nothing>
}

/** Runs [load] into [state], turning failures into [Loadable.Failed]. */
private fun <T> ViewModel.loadInto(state: MutableStateFlow<Loadable<T>>, load: suspend () -> T) {
    state.value = Loadable.Loading
    viewModelScope.launch {
        state.value = try {
            Loadable.Ready(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Loadable.Failed(e.message ?: "Something went wrong")
        }
    }
}

class EventListViewModel(private val repo: EventRepository) : ViewModel() {
    private val _events = MutableStateFlow<Loadable<List<EventDto>>>(Loadable.Loading)
    val events: StateFlow<Loadable<List<EventDto>>> = _events.asStateFlow()

    init { refresh() }

    fun refresh() = loadInto(_events) { repo.events() }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { EventListViewModel(AppGraph.eventRepository) }
        }
    }
}

/** An event, its venue layout and the venue's 3D model: everything the 3D screen needs. */
class LoadedEvent(val event: Event, val venueModel: ByteArray)

/** Fetches one event, its venue layout and the 3D model before the 3D screen opens. */
class EventLoaderViewModel(private val eventId: String, private val repo: EventRepository) : ViewModel() {
    private val _event = MutableStateFlow<Loadable<LoadedEvent>>(Loadable.Loading)
    val event: StateFlow<Loadable<LoadedEvent>> = _event.asStateFlow()

    init { retry() }

    fun retry() = loadInto(_event) {
        val event = repo.event(eventId)
        LoadedEvent(event, repo.venueModel(event.venue.id))
    }

    companion object {
        fun factory(eventId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer { EventLoaderViewModel(eventId, AppGraph.eventRepository) }
        }
    }
}
