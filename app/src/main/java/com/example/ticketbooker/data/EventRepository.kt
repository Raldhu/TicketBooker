package com.example.ticketbooker.data

import java.io.File
import io.ktor.http.HttpHeaders
import io.ktor.client.request.header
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

/**
 * Reads from the Ktor server. Venues are cached in memory: layouts rarely change and building seats isn't free.
 *
 * Stadium models are also saved in [modelDir] with their version tag (ETag). Next time the phone
 * asks "has it changed?" (If-None-Match) and the server answers 304 Not Modified with no body, so
 * the model is downloaded once per version. With no connection, the saved copy is used.
 */
class RemoteEventRepository(private val client: HttpClient, private val modelDir: File? = null) : EventRepository {

    private val venueCache = HashMap<String, Venue>()
    private val venueLock = Mutex()

    override suspend fun events(): List<EventDto> = fetch { client.get("/events") }.body()

    override suspend fun event(eventId: String): Event {
        val dto = fetch { client.get("/events/$eventId") }.body<EventDto>()
        return VenueBuilder.toEvent(dto, venue(dto.venueId))
    }

    private val modelCache = HashMap<String, ByteArray>()

    override suspend fun venueModel(venueId: String): ByteArray = venueLock.withLock {
        modelCache[venueId] ?: loadModel(venueId).also { modelCache[venueId] = it }
    }

    private suspend fun loadModel(venueId: String): ByteArray {
        val safe = venueId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = modelDir?.let { File(it, "$safe.glb") }
        val tagFile = modelDir?.let { File(it, "$safe.etag") }
        val saved = withContext(Dispatchers.IO) {
            if (file != null && tagFile != null && file.exists() && tagFile.exists()) file.readBytes() to tagFile.readText() else null
        }
        val response = try {
            client.get("/venues/$venueId/model.glb") { saved?.let { header(HttpHeaders.IfNoneMatch, it.second) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return saved?.first ?: throw BookingException("Can't reach the server", e)
        }
        return when (response.status) {
            HttpStatusCode.NotModified -> saved?.first ?: throw BookingException("Server sent no model")
            HttpStatusCode.OK -> {
                val bytes = response.body<ByteArray>()
                val tag = response.headers[HttpHeaders.ETag]
                if (file != null && tagFile != null && tag != null) withContext(Dispatchers.IO) {
                    runCatching {
                        file.parentFile?.mkdirs()
                        // Model first, tag last: a crash in between leaves no tag, so no stale pair.
                        tagFile.delete()
                        File(file.parentFile, file.name + ".tmp").apply { writeBytes(bytes); renameTo(file) }
                        tagFile.writeText(tag)
                    }
                }
                bytes
            }
            else -> saved?.first ?: throw BookingException("Server answered ${response.status.value} ${response.status.description}")
        }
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
