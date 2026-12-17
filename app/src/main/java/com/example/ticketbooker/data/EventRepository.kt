package com.example.ticketbooker.data

import com.example.ticketbooker.api.EventDto
import com.example.ticketbooker.api.VenueDto
import com.example.ticketbooker.model.Event
import com.example.ticketbooker.model3d.StadiumModelBuilder
import com.example.ticketbooker.model.Venue
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Event catalogue and venue layouts. */
interface EventRepository {
    suspend fun events(): List<EventDto>

    /** The event with its venue, seats generated. */
    suspend fun event(eventId: String): Event

    /** The venue's static 3D model (.glb). Seats are generated on the device from the layout. */
    suspend fun venueModel(venueId: String): ByteArray
}

/** Reads from the Ktor server. Venues are cached in memory: layouts rarely change and building seats isn't free. */
class RemoteEventRepository(private val client: HttpClient) : EventRepository {

    private val venueCache = HashMap<String, Venue>()
    private val venueLock = Mutex()

    override suspend fun events(): List<EventDto> = fetch { client.get("/events") }.body()

    override suspend fun event(eventId: String): Event {
        val dto = fetch { client.get("/events/$eventId") }.body<EventDto>()
        return VenueBuilder.toEvent(dto, venue(dto.venueId))
    }

    private val modelCache = HashMap<String, ByteArray>()

    override suspend fun venueModel(venueId: String): ByteArray = venueLock.withLock {
        modelCache.getOrPut(venueId) { fetch { client.get("/venues/$venueId/model.glb") }.body<ByteArray>() }
    }

    private suspend fun venue(venueId: String): Venue = venueLock.withLock {
        venueCache[venueId] ?: run {
            val dto = fetch { client.get("/venues/$venueId") }.body<VenueDto>()
            withContext(Dispatchers.Default) { VenueBuilder.build(dto) }.also { venueCache[venueId] = it }
        }
    }

    private suspend fun fetch(block: suspend () -> HttpResponse): HttpResponse {
        val response = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BookingException("Can't reach the server", e)
        }
        if (response.status != HttpStatusCode.OK) {
            throw BookingException("Server answered ${response.status.value} ${response.status.description}")
        }
        return response
    }
}

/** Built-in demo catalogue, for -PbookingBackend=fake. */
class LocalEventRepository : EventRepository {
    override suspend fun events() = DemoData.events.map(VenueBuilder::toDto)
    override suspend fun event(eventId: String) =
        DemoData.event(eventId) ?: throw BookingException("Unknown event $eventId")

    override suspend fun venueModel(venueId: String): ByteArray = withContext(Dispatchers.Default) {
        StadiumModelBuilder.build(DemoData.venue(venueId) ?: throw BookingException("Unknown venue $venueId"))
    }
}
