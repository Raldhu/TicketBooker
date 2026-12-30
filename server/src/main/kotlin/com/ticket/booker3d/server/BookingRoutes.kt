package com.ticket.booker3d.server

import com.ticket.booker3d.api.AuthenticateRequest
import com.ticket.booker3d.api.ClaimDeviceRequest
import com.ticket.booker3d.api.ClaimDeviceResponse
import com.ticket.booker3d.api.MeResponse
import com.ticket.booker3d.server.auth.AuthUser
import com.ticket.booker3d.server.auth.Authenticator
import com.ticket.booker3d.server.auth.DevAuthenticator
import com.ticket.booker3d.server.auth.UserDirectory
import com.ticket.booker3d.api.ScanRequest
import com.ticket.booker3d.api.TransferRequest
import com.ticket.booker3d.data.TicketActionResult
import com.ticket.booker3d.api.PayRequest
import com.ticket.booker3d.api.PaymentResponse
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.payments.PaymentResult
import com.ticket.booker3d.api.ErrorResponse
import com.ticket.booker3d.api.HoldRequest
import com.ticket.booker3d.api.HoldResponse
import com.ticket.booker3d.api.SeatFeedHello
import com.ticket.booker3d.api.SeatFeedMessage
import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.data.DemoData
import com.ticket.booker3d.discovery.ServerInfo
import com.ticket.booker3d.data.FakeBookingApi
import com.ticket.booker3d.data.Hold
import com.ticket.booker3d.data.HoldResult
import com.ticket.booker3d.data.SeatClaim
import com.ticket.booker3d.data.VenueBuilder
import com.ticket.booker3d.model.Event
import com.ticket.booker3d.model3d.StadiumModelBuilder
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headers
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.sendSerialized
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException

class MissingUserException : RuntimeException()

internal val AuthKey = io.ktor.util.AttributeKey<Authenticator>("authenticator")
internal val UsersKey = io.ktor.util.AttributeKey<UserDirectory>("users")

/** The signed-in caller (verified Firebase token, or X-User-Id in development mode); 401 if none. */
private fun ApplicationCall.user(): AuthUser = userFrom(request.headers) ?: throw MissingUserException()

/** Checks the sign-in in [headers] and records the user; null if there's none, or it isn't valid. */
private fun ApplicationCall.userFrom(headers: Headers): AuthUser? =
    application.attributes[AuthKey].authenticate(headers)?.also { application.attributes[UsersKey].remember(it) }

private fun ApplicationCall.userId(): String = user().uid

/** How long a browser has to say who it is after opening the live feed. */
private const val HELLO_TIMEOUT_MILLIS = 10_000L

/**
 * The caller of a WebSocket. The Android app signs in with a header, like any other request. Browsers
 * can't set headers on a WebSocket, so they send a [SeatFeedHello] first; it's checked the same way.
 * (Not in the URL: addresses end up in logs.) Null if they don't, or it isn't valid.
 */
private suspend fun DefaultWebSocketServerSession.socketUser(): AuthUser? {
    call.userFrom(call.request.headers)?.let { return it }
    val frame = withTimeoutOrNull(HELLO_TIMEOUT_MILLIS) { incoming.receiveCatching().getOrNull() } as? Frame.Text ?: return null
    val hello = try {
        Wire.json.decodeFromString<SeatFeedHello>(frame.readText())
    } catch (e: SerializationException) {
        return null
    }
    return call.userFrom(
        headers {
            hello.token?.let { append(HttpHeaders.Authorization, "Bearer $it") }
            hello.userId?.let { append(Wire.USER_HEADER, it) }
        },
    )
}

private val seatIdsByVenue: Map<String, Set<String>> = DemoData.venues.associate { v ->
    v.id to v.stands.flatMapTo(HashSet()) { s -> s.seats.map { it.id } }
}

/** Hides other users' identities and hold IDs. */
private fun SeatClaim.visibleTo(userId: String): SeatClaim =
    if (this.userId == userId) this else copy(userId = Wire.OTHER_USER, holdId = null)

private fun Map<String, SeatClaim>.visibleTo(userId: String) = mapValues { it.value.visibleTo(userId) }

private fun diff(old: Map<String, SeatClaim>, new: Map<String, SeatClaim>, userId: String): Map<String, SeatClaim?> {
    val changes = HashMap<String, SeatClaim?>()
    for ((seat, claim) in new) if (old[seat] != claim) changes[seat] = claim.visibleTo(userId)
    for (seat in old.keys) if (seat !in new) changes[seat] = null
    return changes
}

/** A venue's model and its version tag (a hash of the bytes), so phones only download it when it changed. */
private class VenueModel(val bytes: ByteArray) {
    val etag = "\"" + java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        .take(12).joinToString("") { "%02x".format(it) } + "\""
}

private val venueModels = java.util.concurrent.ConcurrentHashMap<String, VenueModel>()

private fun Hold.toResponse() = HoldResponse(this, (expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0))

fun Application.bookingRoutes(engine: FakeBookingApi, info: ServerInfo) = routing {

    get("/health") { call.respond(mapOf("status" to "ok")) }

    // Which server this is: the app checks it before connecting.
    get("/server-info") { call.respond(info) }

    // Static 3D model of the venue (seats excluded), generated from the same layout as the seat map.
    get("/venues/{venueId}/model.glb") {
        val venue = DemoData.venue(call.parameters["venueId"].orEmpty())
        if (venue == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("NO_VENUE", "Unknown venue"))
        } else {
            val model = venueModels.getOrPut(venue.id) { VenueModel(StadiumModelBuilder.build(venue)) }
            call.response.header(HttpHeaders.ETag, model.etag)
            // "no-cache" = keep it, but ask before using it; the ETag answer is tiny.
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            if (call.request.headers[HttpHeaders.IfNoneMatch] == model.etag) {
                call.respond(HttpStatusCode.NotModified)
            } else {
                call.respondBytes(model.bytes, ContentType("model", "gltf-binary"))
            }
        }
    }

    get("/venues/{venueId}") {
        val venue = DemoData.venue(call.parameters["venueId"].orEmpty())
        if (venue == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("NO_VENUE", "Unknown venue"))
        } else {
            // Layouts change rarely; let clients cache them for a day.
            call.response.header(HttpHeaders.CacheControl, "public, max-age=86400")
            call.respond(VenueBuilder.toDto(venue))
        }
    }

    route("/events") {
        get { call.respond(DemoData.events.map(VenueBuilder::toDto)) }

        route("/{eventId}") {
            suspend fun ApplicationCall.event(): Event? {
                val event = DemoData.event(parameters["eventId"].orEmpty())
                if (event == null) respond(HttpStatusCode.NotFound, ErrorResponse("NO_EVENT", "Unknown event"))
                return event
            }

            get {
                val event = call.event() ?: return@get
                call.respond(VenueBuilder.toDto(event))
            }

            get("/seats") {
                val user = call.userId()
                val event = call.event() ?: return@get
                call.respond(SeatFeedMessage.Snapshot(engine.seatClaims(event.id).value.visibleTo(user)))
            }

            // Live feed: a snapshot, then a delta whenever any seat changes.
            webSocket("/seats/live") {
                val user = socketUser()?.uid
                    ?: return@webSocket close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "NOT_SIGNED_IN"))
                val event = DemoData.event(call.parameters["eventId"].orEmpty()) ?: return@webSocket
                var previous: Map<String, SeatClaim>? = null
                engine.seatClaims(event.id).collect { current ->
                    val last = previous
                    previous = current
                    val message: SeatFeedMessage = if (last == null) {
                        SeatFeedMessage.Snapshot(current.visibleTo(user))
                    } else {
                        val changes = diff(last, current, user)
                        if (changes.isEmpty()) return@collect
                        SeatFeedMessage.Delta(changes)
                    }
                    sendSerialized(message)
                }
            }

            route("/holds") {
                post {
                    val user = call.userId()
                    val event = call.event() ?: return@post
                    if (event.startsAtMillis in 1..System.currentTimeMillis()) {
                        call.respond(HttpStatusCode.Gone, ErrorResponse("EVENT_STARTED", "This event has already started"))
                        return@post
                    }
                    val seatIds = call.receive<HoldRequest>().seatIds
                    val unknown = seatIds.filter { it !in seatIdsByVenue.getValue(event.venue.id) }
                    if (seatIds.isEmpty() || unknown.isNotEmpty()) {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("NO_SEAT", "Unknown seat(s)", unknown))
                        return@post
                    }
                    when (val result = engine.holdSeats(event.id, seatIds, user)) {
                        is HoldResult.Success -> call.respond(HttpStatusCode.Created, result.hold.toResponse())
                        is HoldResult.SeatUnavailable -> call.respond(
                            HttpStatusCode.Conflict,
                            ErrorResponse("SEAT_UNAVAILABLE", "Seat(s) held or booked by someone else", result.seatIds),
                        )
                        is HoldResult.TooManySeats -> call.respond(
                            HttpStatusCode.UnprocessableEntity,
                            ErrorResponse("TOO_MANY_SEATS", "At most ${result.max} seats per booking", max = result.max),
                        )
                    }
                }

                get("/active") {
                    val user = call.userId()
                    val event = call.event() ?: return@get
                    val hold = engine.activeHold(event.id, user)
                    if (hold == null) call.respond(HttpStatusCode.NoContent) else call.respond(hold.toResponse())
                }
            }
        }
    }

    route("/holds/{holdId}") {
        /** Responds and returns null unless the hold exists and belongs to the caller. */
        suspend fun ApplicationCall.ownHold(missing: HttpStatusCode, missingCode: String?): Hold? {
            val user = userId()
            val hold = engine.findHold(parameters["holdId"].orEmpty())
            when {
                hold == null ->
                    if (missingCode == null) respond(missing)
                    else respond(missing, ErrorResponse(missingCode, "Hold not found or expired"))
                hold.userId != user -> respond(HttpStatusCode.Forbidden, ErrorResponse("NOT_YOURS", "Hold belongs to another user"))
                else -> return hold
            }
            return null
        }

        delete {
            // Releasing a hold that's already gone is fine: the end state is the same.
            val hold = call.ownHold(HttpStatusCode.NoContent, null) ?: return@delete
            engine.releaseHold(hold.id)
            call.respond(HttpStatusCode.NoContent)
        }

        // Take one seat out of the basket.
        delete("/seats/{seatId}") {
            val hold = call.ownHold(HttpStatusCode.NoContent, null) ?: return@delete
            when (val left = engine.releaseSeat(hold.id, call.parameters["seatId"].orEmpty())) {
                null -> call.respond(HttpStatusCode.NoContent)
                else -> call.respond(left.toResponse())
            }
        }

        // Checkout: the server prices the basket. Paying happens on /payments/{id}.
        post("/payments") {
            val hold = call.ownHold(HttpStatusCode.Gone, "HOLD_EXPIRED") ?: return@post
            val payment = engine.startPayment(hold.id)
            if (payment == null) call.respond(HttpStatusCode.Gone, ErrorResponse("HOLD_EXPIRED", "Hold expired"))
            else call.respond(HttpStatusCode.Created, payment)
        }
    }

    route("/payments/{paymentId}") {
        /** Responds and returns null unless the payment exists and belongs to the caller. */
        suspend fun ApplicationCall.ownPayment(): PaymentIntent? {
            val user = userId()
            val payment = engine.findPayment(parameters["paymentId"].orEmpty())
            when {
                payment == null -> respond(HttpStatusCode.NotFound, ErrorResponse("NO_PAYMENT", "Unknown payment"))
                payment.userId != user -> respond(HttpStatusCode.Forbidden, ErrorResponse("NOT_YOURS", "Payment belongs to another user"))
                else -> return payment
            }
            return null
        }

        suspend fun ApplicationCall.respondPayment(result: PaymentResult) = when (result) {
            is PaymentResult.Succeeded -> respond(PaymentResponse(result.payment, result.ticket))
            is PaymentResult.RequiresAction -> respond(PaymentResponse(result.payment))
            is PaymentResult.Declined -> respond(PaymentResponse(result.payment))
            PaymentResult.HoldExpired ->
                respond(HttpStatusCode.Gone, ErrorResponse("HOLD_EXPIRED", "Your hold expired before payment. You weren't charged."))
            PaymentResult.BasketChanged ->
                respond(HttpStatusCode.Conflict, ErrorResponse("BASKET_CHANGED", "Your seats changed during checkout. You weren't charged."))
        }

        post("/confirm") {
            val payment = call.ownPayment() ?: return@post
            val token = call.receive<PayRequest>().cardToken
            call.respondPayment(engine.pay(payment.id, token))
        }

        post("/authenticate") {
            val payment = call.ownPayment() ?: return@post
            call.respondPayment(engine.authenticate(payment.id, call.receive<AuthenticateRequest>().approve))
        }
    }

    // Who am I? Lets the app show your email and whether you're staff.
    get("/me") {
        val user = call.user()
        val auth = call.application.attributes[AuthKey]
        call.respond(MeResponse(user.uid, user.email, user.name, auth.isStaff(user), signedIn = auth !is DevAuthenticator))
    }

    // First sign-in: bring along tickets bought under this install's random ID (from before login).
    post("/me/claim-device") {
        val user = call.user()
        val deviceId = call.receive<ClaimDeviceRequest>().deviceId
        if (call.application.attributes[AuthKey] is DevAuthenticator || !Regex("device-[0-9a-f]{8}").matches(deviceId)) {
            call.respond(HttpStatusCode.UnprocessableEntity, ErrorResponse("BAD_DEVICE", "Not a device ID"))
            return@post
        }
        call.respond(ClaimDeviceResponse(engine.moveTickets(deviceId, user.uid)))
    }

    route("/me/tickets") {
        get { call.respond(engine.tickets(call.userId())) }

        suspend fun ApplicationCall.respondAction(result: TicketActionResult) = when (result) {
            is TicketActionResult.Done -> respond(result.ticket)
            is TicketActionResult.Refused -> respond(
                when (result.code) {
                    "NOT_FOUND" -> HttpStatusCode.NotFound
                    "NOT_YOURS" -> HttpStatusCode.Forbidden
                    "BAD_RECIPIENT" -> HttpStatusCode.UnprocessableEntity
                    else -> HttpStatusCode.Conflict // CANCELLED, USED, EVENT_STARTED
                },
                ErrorResponse(result.code, result.message),
            )
        }

        // Cancel before kick-off: seats go back on sale and the card is refunded.
        post("/{ref}/cancel") {
            call.respondAction(engine.cancelBooking(call.parameters["ref"].orEmpty(), call.userId()))
        }

        post("/{ref}/transfer") {
            val user = call.user()
            val to = call.receive<TransferRequest>().toUserId.trim()
            // Accounts are found by email. User IDs only count in development mode, where there are no
            // emails: with sign-in, anything else is a typo, and the ticket would go to nobody.
            val toUid = when {
                '@' in to -> call.application.attributes[UsersKey].uidForEmail(to)
                call.application.attributes[AuthKey] is DevAuthenticator -> to
                else -> null
            }
            if (toUid == null) {
                val message = if ('@' in to) "No TicketBooker account uses $to. Ask them to sign in once, then try again."
                else "Enter the email address they sign in to TicketBooker with."
                call.respond(HttpStatusCode.UnprocessableEntity, ErrorResponse("BAD_RECIPIENT", message))
                return@post
            }
            val result = engine.transferTicketAs(call.parameters["ref"].orEmpty(), user.uid, toUid, fromLabel = user.email ?: user.uid)
            // The new code is for the new owner only: with it, the sender could still get in first.
            call.respondAction(if (result is TicketActionResult.Done) result.copy(ticket = result.ticket.copy(qr = null)) else result)
        }
    }

    // The gate: staff only (STAFF_EMAILS on the server).
    post("/gate/scan") {
        val user = call.user()
        if (!call.application.attributes[AuthKey].isStaff(user)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("NOT_STAFF", "Only staff accounts can scan tickets."))
            return@post
        }
        call.respond(engine.scanTicket(call.receive<ScanRequest>().code))
    }
}
