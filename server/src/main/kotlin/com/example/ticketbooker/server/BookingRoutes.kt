package com.example.ticketbooker.server

import com.example.ticketbooker.api.AuthenticateRequest
import com.example.ticketbooker.api.ScanRequest
import com.example.ticketbooker.api.TransferRequest
import com.example.ticketbooker.data.TicketActionResult
import com.example.ticketbooker.api.PayRequest
import com.example.ticketbooker.api.PaymentResponse
import com.example.ticketbooker.payments.PaymentIntent
import com.example.ticketbooker.payments.PaymentResult
import com.example.ticketbooker.api.ErrorResponse
import com.example.ticketbooker.api.HoldRequest
import com.example.ticketbooker.api.HoldResponse
import com.example.ticketbooker.api.SeatFeedMessage
import com.example.ticketbooker.api.Wire
import com.example.ticketbooker.data.DemoData
import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.data.Hold
import com.example.ticketbooker.data.HoldResult
import com.example.ticketbooker.data.SeatClaim
import com.example.ticketbooker.data.VenueBuilder
import com.example.ticketbooker.model.Event
import com.example.ticketbooker.model3d.StadiumModelBuilder
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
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
import io.ktor.server.websocket.sendSerialized
import io.ktor.server.websocket.webSocket

class MissingUserException : RuntimeException()

/** Fake auth: the caller says who they are. A real server reads the user from a verified JWT. */
private fun ApplicationCall.userId(): String =
    request.headers[Wire.USER_HEADER]?.takeIf { it.isNotBlank() } ?: throw MissingUserException()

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

fun Application.bookingRoutes(engine: FakeBookingApi) = routing {

    get("/health") { call.respond(mapOf("status" to "ok")) }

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
                val user = call.userId()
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
            val to = call.receive<TransferRequest>().toUserId
            call.respondAction(engine.transferTicket(call.parameters["ref"].orEmpty(), call.userId(), to))
        }
    }

    // The gate. Fake auth like the rest: a real system would only accept scans from staff devices.
    post("/gate/scan") {
        call.userId()
        call.respond(engine.scanTicket(call.receive<ScanRequest>().code))
    }
}
