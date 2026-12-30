package com.ticket.booker3d.server

import com.ticket.booker3d.api.AuthenticateRequest
import com.ticket.booker3d.api.PayRequest
import com.ticket.booker3d.api.PaymentResponse
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.payments.PaymentStatus
import com.ticket.booker3d.payments.TestCards
import io.ktor.client.statement.HttpResponse
import com.ticket.booker3d.api.EventDto
import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.data.VenueBuilder
import com.ticket.booker3d.model.Sport
import com.ticket.booker3d.api.ErrorResponse
import com.ticket.booker3d.api.HoldRequest
import com.ticket.booker3d.data.Ticket
import com.ticket.booker3d.api.HoldResponse
import com.ticket.booker3d.api.SeatFeedHello
import com.ticket.booker3d.api.SeatFeedMessage
import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.data.DemoData
import com.ticket.booker3d.data.FakeBookingApi
import com.ticket.booker3d.data.SeatClaim
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.receiveDeserialized
import io.ktor.client.plugins.websocket.sendSerialized
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.KotlinxWebsocketSerializationConverter
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BookingRoutesTest {

    private val event = DemoData.events.first()
    private val seatId = event.venue.stands.first().seats.first().id

    private fun test(ttlMillis: Long = 60_000, block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) =
        testApplication {
            application {
                module(
                    FakeBookingApi(
                        scope = this, holdTtlMillis = ttlMillis, latencyMillis = 0,
                        simulateCrowd = false, initialClaims = { emptyMap() },
                    ),
                )
            }
            val client = createClient {
                install(ContentNegotiation) { json(Wire.json) }
                install(WebSockets) { contentConverter = KotlinxWebsocketSerializationConverter(Wire.json) }
            }
            block(client)
        }

    private suspend fun HttpClient.hold(user: String, seat: String = seatId) =
        post("/events/${event.id}/holds") {
            header(Wire.USER_HEADER, user)
            contentType(ContentType.Application.Json)
            setBody(HoldRequest(listOf(seat)))
        }

    private fun card(number: String = "4242424242424242") =
        (TestCards.tokenize(number, "12/30", "123", 2026, 1) as TestCards.Check.Ok).token

    /** Starts checkout for [holdId] and pays with [number]; returns the raw response. */
    private suspend fun HttpClient.payHold(holdId: String, user: String, number: String = "4242424242424242"): HttpResponse {
        val start = post("/holds/$holdId/payments") { header(Wire.USER_HEADER, user) }
        if (start.status != HttpStatusCode.Created) return start
        val payment = start.body<PaymentIntent>()
        return post("/payments/${payment.id}/confirm") {
            header(Wire.USER_HEADER, user)
            contentType(ContentType.Application.Json)
            setBody(PayRequest(card(number)))
        }
    }

    @Test
    fun holdThenSecondUserGetsConflict() = test { client ->
        val first = client.hold("alice")
        assertEquals(HttpStatusCode.Created, first.status)
        val body = first.body<HoldResponse>()
        assertEquals(listOf(seatId), body.hold.seatIds)
        assertTrue(body.expiresInMillis in 59_000..60_000)
        assertEquals(HttpStatusCode.Conflict, client.hold("bob").status)
    }

    @Test
    fun catalogue_eventsAndVenueRebuildSameSeats() = test { client ->
        val events = client.get("/events").body<List<EventDto>>()
        assertEquals(DemoData.events.map { it.id }, events.map { it.id })
        assertEquals(45, events.first { it.venueId == "demo-stadium" }.fromPrice)

        val one = client.get("/events/${event.id}").body<EventDto>()
        val venueResponse = client.get("/venues/${one.venueId}")
        assertEquals("public, max-age=86400", venueResponse.headers[HttpHeaders.CacheControl])
        val venue = VenueBuilder.build(venueResponse.body<VenueDto>())
        // The client-built venue must have exactly the seats the server validates holds against.
        assertEquals(
            event.venue.stands.flatMap { s -> s.seats.map { it.id to it.position } },
            venue.stands.flatMap { s -> s.seats.map { it.id to it.position } },
        )
        assertEquals(HttpStatusCode.NotFound, client.get("/venues/nope").status)

        // Imported real-world venues are served like the demo one, with their credit line.
        val wembley = client.get("/venues/wembley").body<VenueDto>()
        assertEquals(16, wembley.stands.size) // 8 from OpenStreetMap + 8 generated corners
        assertTrue(wembley.attribution!!.contains("OpenStreetMap"))
        assertTrue(events.any { it.venueId == "wembley" })

        // Cricket grounds arrive already split into blocks, with the field the app should draw.
        val eden = client.get("/venues/eden-gardens").body<VenueDto>()
        assertEquals(Sport.CRICKET, eden.field.sport)
        assertTrue(eden.ring.isEmpty() && eden.stands.size > 20)
        assertEquals(DemoData.venue("eden-gardens")!!.stands.flatMap { it.seats }, VenueBuilder.build(eden).stands.flatMap { it.seats })

        val model = client.get("/venues/${one.venueId}/model.glb")
        assertEquals(HttpStatusCode.OK, model.status)
        assertEquals("model/gltf-binary", model.headers[HttpHeaders.ContentType])
        val glb = model.body<ByteArray>()
        assertEquals("glTF", String(glb, 0, 4))
    }

    @Test
    fun missingUserIsUnauthorized() = test { client ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/events/${event.id}/seats").status)
    }

    @Test
    fun unknownSeatIsNotFound() = test { client ->
        assertEquals(HttpStatusCode.NotFound, client.hold("alice", seat = "nope").status)
    }

    @Test
    fun confirmBooksSeat_andOthersOnlySeeAnonymousClaim() = test { client ->
        val hold = client.hold("alice").body<HoldResponse>().hold

        // Someone else can't pay for or release Alice's hold.
        assertEquals(HttpStatusCode.Forbidden, client.payHold(hold.id, "bob").status)

        val confirm = client.payHold(hold.id, "alice")
        assertEquals(HttpStatusCode.OK, confirm.status)
        assertTrue(confirm.body<PaymentResponse>().ticket!!.bookingRef.startsWith("TB-"))

        val asBob = client.get("/events/${event.id}/seats") { header(Wire.USER_HEADER, "bob") }.body<SeatFeedMessage.Snapshot>()
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, Wire.OTHER_USER), asBob.claims[seatId])
        val asAlice = client.get("/events/${event.id}/seats") { header(Wire.USER_HEADER, "alice") }.body<SeatFeedMessage.Snapshot>()
        assertEquals(SeatClaim(SeatClaim.State.BOOKED, "alice"), asAlice.claims[seatId])
    }

    @Test
    fun basket_growShrinkLimitPay_thenTicketsListed() = test { client ->
        val seats = event.venue.stands.first().seats.take(8).map { it.id }
        suspend fun holdAs(user: String, ids: List<String>) = client.post("/events/${event.id}/holds") {
            header(Wire.USER_HEADER, user)
            contentType(ContentType.Application.Json)
            setBody(HoldRequest(ids))
        }

        val first = holdAs("alice", seats.take(3)).body<HoldResponse>().hold
        val grown = holdAs("alice", seats.subList(3, 5)).body<HoldResponse>().hold
        assertEquals(first.id, grown.id)
        assertEquals(seats.take(5), grown.seatIds)

        // Over the limit, and someone else's seat: both rejected, nothing changes.
        val tooMany = holdAs("alice", seats.subList(5, 7))
        assertEquals(HttpStatusCode.UnprocessableEntity, tooMany.status)
        assertEquals(6, tooMany.body<ErrorResponse>().max)
        val conflict = holdAs("bob", listOf(seats[0], seats[7]))
        assertEquals(HttpStatusCode.Conflict, conflict.status)
        assertEquals(listOf(seats[0]), conflict.body<ErrorResponse>().seatIds)

        // Drop one seat, then pay for the remaining four.
        val shrunk = client.delete("/holds/${first.id}/seats/${seats[4]}") { header(Wire.USER_HEADER, "alice") }
        assertEquals(seats.take(4), shrunk.body<HoldResponse>().hold.seatIds)
        val ticket = client.payHold(first.id, "alice").body<PaymentResponse>().ticket!!
        assertEquals(4, ticket.seats.size)
        assertEquals(event.title, ticket.eventTitle)
        assertEquals(event.venue.stands.first().price * 4, ticket.totalPrice)

        assertEquals(listOf(ticket), client.get("/me/tickets") { header(Wire.USER_HEADER, "alice") }.body<List<Ticket>>())
        assertTrue(client.get("/me/tickets") { header(Wire.USER_HEADER, "bob") }.body<List<Ticket>>().isEmpty())
    }

    @Test
    fun payments_declineThenVerify_andOnlyTheOwnerCanPay() = test { client ->
        val hold = client.hold("alice").body<HoldResponse>().hold
        val payment = client.post("/holds/${hold.id}/payments") { header(Wire.USER_HEADER, "alice") }.body<PaymentIntent>()
        assertEquals(event.venue.stands.first().price, payment.amount)

        suspend fun confirm(user: String, number: String) = client.post("/payments/${payment.id}/confirm") {
            header(Wire.USER_HEADER, user)
            contentType(ContentType.Application.Json)
            setBody(PayRequest(card(number)))
        }
        assertEquals(HttpStatusCode.Forbidden, confirm("bob", "4242424242424242").status)

        val declined = confirm("alice", "4000000000000002").body<PaymentResponse>()
        assertEquals(PaymentStatus.FAILED, declined.payment.status)
        assertNull(declined.ticket)

        val waiting = confirm("alice", "4000000000003220").body<PaymentResponse>()
        assertEquals(PaymentStatus.REQUIRES_ACTION, waiting.payment.status)
        val done = client.post("/payments/${payment.id}/authenticate") {
            header(Wire.USER_HEADER, "alice")
            contentType(ContentType.Application.Json)
            setBody(AuthenticateRequest(approve = true))
        }.body<PaymentResponse>()
        assertEquals(PaymentStatus.SUCCEEDED, done.payment.status)
        assertEquals("Visa •••• 3220", done.ticket?.paidWith)

        // The old "confirm without paying" route is gone.
        assertEquals(HttpStatusCode.NotFound, client.post("/holds/${hold.id}/confirm") { header(Wire.USER_HEADER, "alice") }.status)
    }

    @Test
    fun expiredHoldCannotBeConfirmed() = test(ttlMillis = 200) { client ->
        val hold = client.hold("alice").body<HoldResponse>().hold
        delay(400)
        assertEquals(HttpStatusCode.Gone, client.payHold(hold.id, "alice").status)
        assertEquals(HttpStatusCode.NoContent, client.get("/events/${event.id}/holds/active") { header(Wire.USER_HEADER, "alice") }.status)
    }

    @Test
    fun releaseIsIdempotent() = test { client ->
        val hold = client.hold("alice").body<HoldResponse>().hold
        repeat(2) {
            assertEquals(HttpStatusCode.NoContent, client.delete("/holds/${hold.id}") { header(Wire.USER_HEADER, "alice") }.status)
        }
        assertEquals(HttpStatusCode.Created, client.hold("bob").status)
    }

    @Test
    fun liveFeedSendsSnapshotThenDeltas() = test { client ->
        client.webSocket("/events/${event.id}/seats/live", request = { header(Wire.USER_HEADER, "bob") }) {
            assertIs<SeatFeedMessage.Snapshot>(receiveDeserialized<SeatFeedMessage>())

            client.hold("alice")
            val delta = assertIs<SeatFeedMessage.Delta>(receiveDeserialized<SeatFeedMessage>())
            assertEquals(SeatClaim(SeatClaim.State.HELD, Wire.OTHER_USER), delta.changes[seatId])
        }
    }

    /** Browsers can't set headers on a WebSocket, so the web app says who it is in its first message. */
    @Test
    fun liveFeed_browserSignsInWithFirstMessage() = test { client ->
        client.hold("alice")
        client.webSocket("/events/${event.id}/seats/live") {
            sendSerialized(SeatFeedHello(userId = "alice"))
            val snapshot = assertIs<SeatFeedMessage.Snapshot>(receiveDeserialized<SeatFeedMessage>())
            assertEquals("alice", snapshot.claims[seatId]!!.userId) // her own seat, so it was her who signed in
        }
    }

    @Test
    fun liveFeed_withoutSignInIsClosed() = test { client ->
        for (hello in listOf("{}", "not json")) {
            client.webSocket("/events/${event.id}/seats/live") {
                send(Frame.Text(hello))
                assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, closeReason.await()!!.code, hello)
            }
        }
    }

    @Test
    fun ticketRoutes_transferCancelScan_andModelVersionCheck() = test { client ->
        suspend fun buy(user: String, seat: String): Ticket {
            val hold = client.hold(user, seat).body<HoldResponse>().hold
            return client.payHold(hold.id, user).body<PaymentResponse>().ticket!!
        }
        suspend fun scan(code: String) = client.post("/gate/scan") {
            header(Wire.USER_HEADER, "gate-1")
            contentType(ContentType.Application.Json)
            setBody(com.ticket.booker3d.api.ScanRequest(code))
        }.body<com.ticket.booker3d.data.ScanResult>()
        val seats = event.venue.stands.first().seats.drop(10).take(2).map { it.id }
        val a = buy("alice", seats[0])
        val b = buy("alice", seats[1])

        // Transfer: only the owner; the recipient gets it with a new code.
        val stolen = client.post("/me/tickets/${a.bookingRef}/transfer") {
            header(Wire.USER_HEADER, "mallory"); contentType(ContentType.Application.Json)
            setBody(com.ticket.booker3d.api.TransferRequest("mallory"))
        }
        assertEquals(HttpStatusCode.Forbidden, stolen.status)
        val moved = client.post("/me/tickets/${a.bookingRef}/transfer") {
            header(Wire.USER_HEADER, "alice"); contentType(ContentType.Application.Json)
            setBody(com.ticket.booker3d.api.TransferRequest("bob"))
        }.body<Ticket>()
        assertNull(moved.qr) // the sender doesn't get to see the new code
        val received = client.get("/me/tickets") { header(Wire.USER_HEADER, "bob") }.body<List<Ticket>>().single()
        assertEquals("alice", received.transferredFrom)
        assertEquals(com.ticket.booker3d.data.ScanResult.Verdict.OLD_COPY, scan(a.qr!!).verdict)
        assertEquals(com.ticket.booker3d.data.ScanResult.Verdict.ADMIT, scan(received.qr!!).verdict)
        assertEquals(com.ticket.booker3d.data.ScanResult.Verdict.ALREADY_USED, scan(received.qr!!).verdict)

        // Cancel: refunded, seat free again; twice is a conflict.
        val cancelled = client.post("/me/tickets/${b.bookingRef}/cancel") { header(Wire.USER_HEADER, "alice") }
        assertEquals(HttpStatusCode.OK, cancelled.status)
        assertEquals(b.totalPrice, cancelled.body<Ticket>().refundedAmount)
        assertEquals(HttpStatusCode.Created, client.hold("carol", seats[1]).status)
        val again = client.post("/me/tickets/${b.bookingRef}/cancel") { header(Wire.USER_HEADER, "alice") }
        assertEquals(HttpStatusCode.Conflict, again.status)
        assertEquals("CANCELLED", again.body<ErrorResponse>().code)
        assertEquals(com.ticket.booker3d.data.ScanResult.Verdict.FORGED, scan("hello").verdict)

        // Stadium model: the version tag lets phones skip the download.
        val model = client.get("/venues/${event.venue.id}/model.glb")
        val tag = model.headers[HttpHeaders.ETag]!!
        val unchanged = client.get("/venues/${event.venue.id}/model.glb") { header(HttpHeaders.IfNoneMatch, tag) }
        assertEquals(HttpStatusCode.NotModified, unchanged.status)
        assertEquals(0, unchanged.body<ByteArray>().size)
        assertEquals(HttpStatusCode.OK, client.get("/venues/${event.venue.id}/model.glb") { header(HttpHeaders.IfNoneMatch, "\"old\"") }.status)
        println("stadium model: ${model.body<ByteArray>().size / 1024} KB")
    }
}
