package com.ticket.booker3d.server.auth

import com.auth0.jwk.Jwk
import com.auth0.jwk.JwkProvider
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.ticket.booker3d.api.ClaimDeviceRequest
import com.ticket.booker3d.api.ClaimDeviceResponse
import com.ticket.booker3d.api.ErrorResponse
import com.ticket.booker3d.api.HoldRequest
import com.ticket.booker3d.api.HoldResponse
import com.ticket.booker3d.api.MeResponse
import com.ticket.booker3d.api.PayRequest
import com.ticket.booker3d.api.PaymentResponse
import com.ticket.booker3d.api.ScanRequest
import com.ticket.booker3d.api.SeatFeedHello
import com.ticket.booker3d.api.SeatFeedMessage
import com.ticket.booker3d.api.TransferRequest
import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.data.DemoData
import com.ticket.booker3d.data.FakeBookingApi
import com.ticket.booker3d.data.ScanResult
import com.ticket.booker3d.data.Ticket
import com.ticket.booker3d.data.payWithTestCard
import com.ticket.booker3d.data.HoldResult
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.server.module
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.receiveDeserialized
import io.ktor.client.plugins.websocket.sendSerialized
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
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
import io.ktor.server.testing.testApplication
import io.ktor.websocket.CloseReason
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class FirebaseAuthTest {
    private val project = "ticketbooker-test"
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val otherKeys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    /** Stands in for Google's published key list. */
    private val jwks = object : JwkProvider {
        override fun get(keyId: String?): Jwk {
            if (keyId != "k1") throw com.auth0.jwk.SigningKeyNotFoundException("no key $keyId", null)
            val pub = keys.public as RSAPublicKey
            fun b64(b: java.math.BigInteger) = Base64.getUrlEncoder().withoutPadding().encodeToString(b.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
            return Jwk.fromValues(mapOf("kid" to "k1", "kty" to "RSA", "alg" to "RS256", "use" to "sig", "n" to b64(pub.modulus), "e" to b64(pub.publicExponent)))
        }
    }

    private val auth = FirebaseAuthenticator(project, staffEmails = setOf("staff@example.com"), keys = jwks)

    private fun token(
        uid: String, email: String? = null, verified: Boolean = true,
        project: String = this.project, expiresInSec: Long = 3600, signWith: java.security.KeyPair = keys,
        provider: String = "google.com",
    ): String = JWT.create()
        .withClaim("firebase", mapOf("sign_in_provider" to provider))
        .withKeyId("k1")
        .withIssuer("https://securetoken.google.com/$project")
        .withAudience(project)
        .withSubject(uid)
        .withIssuedAt(Date(System.currentTimeMillis() - 1000))
        .withExpiresAt(Date(System.currentTimeMillis() + expiresInSec * 1000))
        .apply { if (email != null) { withClaim("email", email); withClaim("email_verified", verified) } }
        .sign(Algorithm.RSA256(signWith.public as RSAPublicKey, signWith.private as RSAPrivateKey))

    private fun headers(token: String?) = io.ktor.http.headers { if (token != null) append(HttpHeaders.Authorization, "Bearer $token") }

    @Test
    fun genuineTokensPass_andEverythingElseIsRefused() {
        assertEquals(AuthUser("u1", "a@example.com"), auth.authenticate(headers(token("u1", "A@example.com"))))
        assertNull(auth.authenticate(headers(token("u1", signWith = otherKeys))), "forged signature")
        assertNull(auth.authenticate(headers(token("u1", project = "someone-else"))), "other project")
        assertNull(auth.authenticate(headers(token("u1", expiresInSec = -600))), "expired")
        assertNull(auth.authenticate(headers("not-a-token")))
        assertNull(auth.authenticate(headers(null)))
        assertNull(auth.authenticate(io.ktor.http.headers { append(Wire.USER_HEADER, "u1") }), "the old header means nothing now")
        // An unverified email isn't trusted.
        assertNull(auth.authenticate(headers(token("u2", "x@example.com", verified = false)))!!.email)
        // Email/password accounts can't be used until the email is confirmed.
        assertNull(auth.authenticate(headers(token("u3", "y@example.com", verified = false, provider = "password"))))
        assertEquals("u3", auth.authenticate(headers(token("u3", "y@example.com", provider = "password")))!!.uid)
        // Guests of the website (Firebase anonymous sign-in) are people without an email.
        assertEquals(AuthUser("g1"), auth.authenticate(headers(token("g1", provider = "anonymous"))))
    }

    /** The web app's way in: the token arrives as the live feed's first message and is checked just as strictly. */
    @Test
    fun liveFeed_acceptsOnlyGenuineTokensInFirstMessage() = testApplication {
        val event = DemoData.events.first()
        application {
            module(FakeBookingApi(scope = this, latencyMillis = 0, simulateCrowd = false, initialClaims = { emptyMap() }), auth)
        }
        val client = createClient { install(WebSockets) { contentConverter = KotlinxWebsocketSerializationConverter(Wire.json) } }

        client.webSocket("/events/${event.id}/seats/live") {
            sendSerialized(SeatFeedHello(token = token("uid-alice", "alice@example.com")))
            assertIs<SeatFeedMessage.Snapshot>(receiveDeserialized<SeatFeedMessage>())
        }
        val refused = mapOf(
            "forged" to SeatFeedHello(token = token("uid-alice", signWith = otherKeys)),
            "expired" to SeatFeedHello(token = token("uid-alice", expiresInSec = -600)),
            "a bare user ID" to SeatFeedHello(userId = "uid-alice"),
        )
        for ((name, hello) in refused) client.webSocket("/events/${event.id}/seats/live") {
            sendSerialized(hello)
            assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, closeReason.await()!!.code, name)
        }
    }

    @Test
    fun routes_requireSignIn_staffOnlyGate_transferByEmail_claimDevice() = testApplication {
        val event = DemoData.events.first()
        val seats = event.venue.stands.first().seats.drop(30).take(2).map { it.id }
        lateinit var engine: FakeBookingApi
        application {
            engine = FakeBookingApi(scope = this, latencyMillis = 0, simulateCrowd = false, initialClaims = { emptyMap() })
            module(engine, auth, InMemoryUserDirectory())
        }
        val client = createClient { install(ContentNegotiation) { json(Wire.json) } }
        val alice = token("uid-alice", "alice@example.com")
        val bob = token("uid-bob", "bob@example.com")
        val staff = token("uid-staff", "staff@example.com")
        fun HttpRequestBuilder.as_(t: String) = header(HttpHeaders.Authorization, "Bearer $t")

        assertEquals(HttpStatusCode.Unauthorized, client.get("/me/tickets").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/me/tickets") { header(Wire.USER_HEADER, "uid-alice") }.status)
        assertEquals(MeResponse("uid-alice", "alice@example.com", null, staff = false, signedIn = true), client.get("/me") { as_(alice) }.body())

        // Alice buys a seat.
        val hold = client.post("/events/${event.id}/holds") {
            as_(alice); contentType(ContentType.Application.Json); setBody(HoldRequest(listOf(seats[0])))
        }.body<HoldResponse>().hold
        val payment = client.post("/holds/${hold.id}/payments") { as_(alice) }.body<PaymentIntent>()
        val ticket = client.post("/payments/${payment.id}/confirm") {
            as_(alice); contentType(ContentType.Application.Json); setBody(PayRequest("tok_test_approve_visa_4242"))
        }.body<PaymentResponse>().ticket!!

        // Transfer by email: unknown until that person has signed in once.
        suspend fun transfer(to: String) = client.post("/me/tickets/${ticket.bookingRef}/transfer") {
            as_(alice); contentType(ContentType.Application.Json); setBody(TransferRequest(to))
        }
        // Not an email, so nobody's: taken for a user ID, the ticket would be lost.
        for (typo in listOf("bob", "uid-bob", " ")) assertEquals(HttpStatusCode.UnprocessableEntity, transfer(typo).status, "'$typo'")
        assertEquals(ticket.bookingRef, client.get("/me/tickets") { as_(alice) }.body<List<Ticket>>().single().bookingRef)
        assertEquals("BAD_RECIPIENT", transfer("bob@example.com").body<ErrorResponse>().code)
        client.get("/me") { as_(bob) }
        val moved = transfer("Bob@Example.com").body<Ticket>()
        assertEquals("alice@example.com", moved.transferredFrom)
        val received = client.get("/me/tickets") { as_(bob) }.body<List<Ticket>>().single()
        assertEquals(ticket.bookingRef, received.bookingRef)

        // The gate: staff only.
        suspend fun scan(t: String) = client.post("/gate/scan") { as_(t); contentType(ContentType.Application.Json); setBody(ScanRequest(received.qr!!)) }
        assertEquals(HttpStatusCode.Forbidden, scan(bob).status)
        assertEquals(ScanResult.Verdict.ADMIT, scan(staff).body<ScanResult>().verdict)

        // Tickets bought before login, under a device ID, move to the account once.
        val old = (engine.holdSeats(event.id, listOf(seats[1]), "device-0123abcd") as HoldResult.Success).hold
        engine.payWithTestCard(old.id)
        suspend fun claim(id: String) = client.post("/me/claim-device") { as_(alice); contentType(ContentType.Application.Json); setBody(ClaimDeviceRequest(id)) }
        assertEquals(HttpStatusCode.UnprocessableEntity, claim("uid-bob").status) // only device IDs can be claimed
        assertEquals(1, claim("device-0123abcd").body<ClaimDeviceResponse>().moved)
        assertEquals(0, claim("device-0123abcd").body<ClaimDeviceResponse>().moved)
        assertEquals(1, client.get("/me/tickets") { as_(alice) }.body<List<Ticket>>().size)
    }
}
