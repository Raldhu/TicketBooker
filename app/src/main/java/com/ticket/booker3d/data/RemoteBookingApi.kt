package com.ticket.booker3d.data

import com.ticket.booker3d.api.ClaimDeviceRequest
import com.ticket.booker3d.api.ClaimDeviceResponse
import com.ticket.booker3d.api.MeResponse
import com.ticket.booker3d.api.ScanRequest
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.HttpHeaders
import com.ticket.booker3d.api.TransferRequest

import android.util.Log
import com.ticket.booker3d.api.AuthenticateRequest
import com.ticket.booker3d.api.PayRequest
import com.ticket.booker3d.api.PaymentResponse
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.payments.PaymentResult
import com.ticket.booker3d.payments.PaymentStatus
import com.ticket.booker3d.api.ErrorResponse
import com.ticket.booker3d.api.HoldRequest
import com.ticket.booker3d.api.HoldResponse
import com.ticket.booker3d.api.SeatFeedMessage
import com.ticket.booker3d.api.Wire
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.receiveDeserialized
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.KotlinxWebsocketSerializationConverter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * [BookingApi] backed by the Ktor server in `:server`: REST for holds and payment, and a
 * WebSocket per event for live seat changes (reconnects with backoff).
 */
class RemoteBookingApi(
    /** The server's address now; it changes when the app finds another server. */
    private val baseUrl: StateFlow<String>,
    /** The current user's ID (the Firebase uid when signed in). Read on every call, since it can change. */
    private val userId: () -> String,
    private val scope: CoroutineScope,
    private val client: HttpClient = defaultClient({ baseUrl.value }),
) : BookingApi {

    private val feeds = ConcurrentHashMap<String, MutableStateFlow<Map<String, SeatClaim>>>()
    private val connections = AtomicInteger(0)
    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    override fun seatClaims(eventId: String): StateFlow<Map<String, SeatClaim>> =
        feeds.computeIfAbsent(eventId) { id ->
            MutableStateFlow(emptyMap<String, SeatClaim>()).also { startFeed(id, it) }
        }.asStateFlow()

    private fun startFeed(eventId: String, feed: MutableStateFlow<Map<String, SeatClaim>>) = scope.launch {
        // Starts over whenever the app switches to another server.
        baseUrl.collectLatest { url ->
            feed.value = emptyMap()
            followSeats(eventId, liveUrl(url), feed)
        }
    }

    private suspend fun followSeats(eventId: String, liveUrl: String, feed: MutableStateFlow<Map<String, SeatClaim>>) {
        var backoffMillis = 1_000L
        while (true) {
            try {
                client.webSocket("$liveUrl/events/$eventId/seats/live", request = { asUser() }) {
                    connections.incrementAndGet()
                    _isConnected.value = true
                    backoffMillis = 1_000L
                    try {
                        while (true) {
                            when (val msg = receiveDeserialized<SeatFeedMessage>()) {
                                is SeatFeedMessage.Snapshot -> feed.value = msg.claims
                                is SeatFeedMessage.Delta -> feed.update { current ->
                                    current.toMutableMap().apply {
                                        msg.changes.forEach { (seat, claim) -> if (claim == null) remove(seat) else put(seat, claim) }
                                    }
                                }
                            }
                        }
                    } finally {
                        if (connections.decrementAndGet() == 0) _isConnected.value = false
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Seat feed for $eventId dropped: ${e.message}; retrying in ${backoffMillis}ms")
            }
            delay(backoffMillis)
            backoffMillis = (backoffMillis * 2).coerceAtMost(15_000L)
        }
    }

    override suspend fun holdSeats(eventId: String, seatIds: List<String>, userId: String): HoldResult {
        val response = call {
            client.post("/events/$eventId/holds") {
                header(Wire.USER_HEADER, userId())
                contentType(ContentType.Application.Json)
                setBody(HoldRequest(seatIds))
            }
        }
        return when (response.status) {
            HttpStatusCode.Created, HttpStatusCode.OK -> HoldResult.Success(response.body<HoldResponse>().toLocalHold())
            HttpStatusCode.Conflict -> HoldResult.SeatUnavailable(response.body<ErrorResponse>().seatIds)
            HttpStatusCode.UnprocessableEntity ->
                HoldResult.TooManySeats(response.body<ErrorResponse>().max ?: BookingApi.MAX_SEATS_PER_HOLD)
            else -> throw unexpected(response)
        }
    }

    override suspend fun releaseSeat(holdId: String, seatId: String): Hold? {
        val response = call { client.delete("/holds/$holdId/seats/$seatId") { asUser() } }
        return when (response.status) {
            HttpStatusCode.OK -> response.body<HoldResponse>().toLocalHold()
            HttpStatusCode.NoContent -> null
            else -> throw unexpected(response)
        }
    }

    override suspend fun tickets(userId: String): List<Ticket> {
        val response = call { client.get("/me/tickets") { header(Wire.USER_HEADER, userId()) } }
        if (response.status != HttpStatusCode.OK) throw unexpected(response)
        return response.body()
    }

    override suspend fun releaseHold(holdId: String) {
        val response = call { client.delete("/holds/$holdId") { asUser() } }
        if (response.status != HttpStatusCode.NoContent) throw unexpected(response)
    }

    override suspend fun startPayment(holdId: String): PaymentIntent? {
        val response = call { client.post("/holds/$holdId/payments") { asUser() } }
        return when (response.status) {
            HttpStatusCode.Created -> response.body<PaymentIntent>()
            HttpStatusCode.Gone -> null
            else -> throw unexpected(response)
        }
    }

    override suspend fun pay(paymentId: String, cardToken: String): PaymentResult = paymentCall {
        client.post("/payments/$paymentId/confirm") {
            asUser()
            contentType(ContentType.Application.Json)
            setBody(PayRequest(cardToken))
        }
    }

    override suspend fun authenticate(paymentId: String, approve: Boolean): PaymentResult = paymentCall {
        client.post("/payments/$paymentId/authenticate") {
            asUser()
            contentType(ContentType.Application.Json)
            setBody(AuthenticateRequest(approve))
        }
    }

    private suspend fun paymentCall(block: suspend () -> HttpResponse): PaymentResult {
        val response = call(block)
        return when (response.status) {
            HttpStatusCode.OK -> {
                val body = response.body<PaymentResponse>()
                when (body.payment.status) {
                    PaymentStatus.SUCCEEDED -> PaymentResult.Succeeded(body.payment, body.ticket ?: throw unexpected(response))
                    PaymentStatus.REQUIRES_ACTION -> PaymentResult.RequiresAction(body.payment)
                    PaymentStatus.FAILED, PaymentStatus.REQUIRES_PAYMENT, PaymentStatus.REFUNDED -> PaymentResult.Declined(body.payment)
                }
            }
            HttpStatusCode.Gone -> PaymentResult.HoldExpired
            HttpStatusCode.Conflict -> PaymentResult.BasketChanged
            else -> throw unexpected(response)
        }
    }

    override suspend fun activeHold(eventId: String, userId: String): Hold? {
        val response = call { client.get("/events/$eventId/holds/active") { header(Wire.USER_HEADER, userId()) } }
        return when (response.status) {
            HttpStatusCode.OK -> response.body<HoldResponse>().toLocalHold()
            HttpStatusCode.NoContent -> null
            else -> throw unexpected(response)
        }
    }

    override suspend fun cancelBooking(bookingRef: String, userId: String): TicketActionResult = ticketAction {
        client.post("/me/tickets/$bookingRef/cancel") { header(Wire.USER_HEADER, userId()) }
    }

    override suspend fun transferTicket(bookingRef: String, fromUserId: String, toUserId: String): TicketActionResult = ticketAction {
        client.post("/me/tickets/$bookingRef/transfer") {
            header(Wire.USER_HEADER, fromUserId)
            contentType(ContentType.Application.Json)
            setBody(TransferRequest(toUserId))
        }
    }

    private suspend fun ticketAction(block: suspend () -> HttpResponse): TicketActionResult {
        val response = call(block)
        return when (response.status) {
            HttpStatusCode.OK -> TicketActionResult.Done(response.body())
            HttpStatusCode.NotFound, HttpStatusCode.Forbidden, HttpStatusCode.Conflict, HttpStatusCode.UnprocessableEntity -> {
                val error = response.body<ErrorResponse>()
                TicketActionResult.Refused(error.code, error.message)
            }
            else -> throw unexpected(response)
        }
    }

    override suspend fun scanTicket(code: String): ScanResult {
        val response = call {
            client.post("/gate/scan") {
                asUser()
                contentType(ContentType.Application.Json)
                setBody(ScanRequest(code))
            }
        }
        if (response.status != HttpStatusCode.OK) throw unexpected(response)
        return response.body()
    }

    private fun HttpRequestBuilder.asUser() = header(Wire.USER_HEADER, userId())

    /** Who the server says we are, and whether we're gate staff. */
    suspend fun me(): MeResponse {
        val response = call { client.get("/me") { asUser() } }
        if (response.status != HttpStatusCode.OK) throw unexpected(response)
        return response.body()
    }

    /** Moves tickets bought under this install's old random ID into the signed-in account. */
    suspend fun claimDevice(deviceId: String): Int {
        val response = call {
            client.post("/me/claim-device") {
                asUser()
                contentType(ContentType.Application.Json)
                setBody(ClaimDeviceRequest(deviceId))
            }
        }
        if (response.status != HttpStatusCode.OK) throw unexpected(response)
        return response.body<ClaimDeviceResponse>().moved
    }

    /** Expiry on this device's clock, so a phone with a wrong clock still counts down correctly. */
    private fun HoldResponse.toLocalHold() = hold.copy(expiresAtMillis = System.currentTimeMillis() + expiresInMillis)

    private suspend fun call(block: suspend () -> HttpResponse): HttpResponse = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw BookingException("Can't reach the booking server", e)
    }

    private fun unexpected(response: HttpResponse) =
        BookingException("Booking server answered ${response.status.value} ${response.status.description}")

    companion object {
        private const val TAG = "RemoteBookingApi"

        /** http→ws, https→wss. Spelled out because Ktor turns a relative WebSocket path into plain ws:// even for an https:// server. */
        private fun liveUrl(baseUrl: String) = baseUrl.replaceFirst("http", "ws")

        /**
         * The app's HTTP client. With a [token] provider, every request (WebSocket handshakes
         * included) gets `Authorization: Bearer <Firebase ID token>`, fetched just before sending.
         */
        fun defaultClient(baseUrl: () -> String, token: (suspend () -> String?)? = null) = HttpClient(OkHttp) {
            expectSuccess = false
            defaultRequest { url(baseUrl()) } // runs for every request
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                requestTimeoutMillis = 15_000
            }
            install(ContentNegotiation) { json(Wire.json) }
            install(WebSockets) {
                pingIntervalMillis = 15_000
                contentConverter = KotlinxWebsocketSerializationConverter(Wire.json)
            }
        }.also { client ->
            if (token != null) client.plugin(HttpSend).intercept { request ->
                token()?.let { request.headers[HttpHeaders.Authorization] = "Bearer $it" }
                execute(request)
            }
        }
    }
}
