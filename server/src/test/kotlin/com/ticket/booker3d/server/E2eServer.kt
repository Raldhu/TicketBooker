package com.ticket.booker3d.server

import com.auth0.jwt.JWT
import com.auth0.jwt.exceptions.JWTDecodeException
import com.ticket.booker3d.data.FakeBookingApi
import com.ticket.booker3d.server.auth.AuthUser
import com.ticket.booker3d.server.auth.Authenticator
import com.ticket.booker3d.server.auth.DevAuthenticator
import com.ticket.booker3d.server.auth.FirebaseAuthenticator
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.io.File

/**
 * The server the browser tests (e2e/) run against: `./gradlew :server:e2eServer`. Bookings are kept in
 * memory, so every run starts the same. It's among the tests so that it can't end up in a release:
 * it believes the Firebase Auth emulator's tokens, which nobody signs.
 */
fun main() {
    val webDir = File(System.getProperty("webDir"))
    // The second one is for the test that lets a hold run out.
    for ((port, holdSeconds) in listOf(18080 to 120L, 18081 to 6L)) {
        embeddedServer(Netty, port = port, host = "127.0.0.1") {
            module(FakeBookingApi(scope = this, holdTtlMillis = holdSeconds * 1000, latencyMillis = 0, simulateCrowd = false), EmulatorAuthenticator, webDir = webDir)
        }.start(wait = port == 18081)
    }
}

/** The same rules as [FirebaseAuthenticator], without the signature. The tests' own calls (another buyer, the gate) use X-User-Id. */
private object EmulatorAuthenticator : Authenticator {
    override fun authenticate(headers: Headers): AuthUser? {
        val token = headers[HttpHeaders.Authorization]?.removePrefix("Bearer ") ?: return DevAuthenticator.authenticate(headers)
        return try {
            FirebaseAuthenticator.userFrom(JWT.decode(token))
        } catch (e: JWTDecodeException) {
            null
        }
    }

    override fun isStaff(user: AuthUser) = user.uid == "gate"
}
