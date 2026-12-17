package com.example.ticketbooker.server

import com.example.ticketbooker.api.Wire
import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.server.db.SqliteBookingStore
import org.slf4j.LoggerFactory
import java.io.File
import com.example.ticketbooker.tickets.TicketSigner
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.KotlinxWebsocketSerializationConverter
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlin.time.Duration.Companion.seconds
import com.example.ticketbooker.api.ErrorResponse

/**
 * Fake booking backend.
 *
 * Environment variables:
 *   PORT              default 8080
 *   HOLD_TTL_SECONDS  default 120 (a real deployment would use 600)
 *   SIMULATE_CROWD    default true; other buyers hold and buy random seats
 *   DB_PATH           default data/bookings.db; SQLite file with bookings and open holds
 */
fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val dbPath = System.getenv("DB_PATH") ?: "data/bookings.db"
    val store = SqliteBookingStore(dbPath)
    LoggerFactory.getLogger("TicketBooker").info("Bookings database: ${File(dbPath).absolutePath}")
    Runtime.getRuntime().addShutdownHook(Thread { store.close() })
    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        val engine = FakeBookingApi(
            store = store,
            scope = this,
            holdTtlMillis = (System.getenv("HOLD_TTL_SECONDS")?.toLongOrNull() ?: 120L) * 1000,
            latencyMillis = 0,
            simulateCrowd = System.getenv("SIMULATE_CROWD")?.toBooleanStrictOrNull() ?: true,
            signer = TicketSigner(signingKey(File(File(dbPath).absoluteFile.parentFile, "ticket-signing.key"))),
        )
        module(engine)
    }.start(wait = true)
}

/**
 * The key that signs ticket codes. Made once and kept next to the database, so codes keep working
 * after a restart. Anyone with this file can make valid tickets: never commit or share it.
 */
private fun signingKey(file: File): ByteArray {
    System.getenv("TICKET_SIGNING_KEY")?.let { return TicketSigner.keyFromHex(it) }
    if (file.exists()) return TicketSigner.keyFromHex(file.readText())
    val key = TicketSigner.newKey()
    file.parentFile?.mkdirs()
    file.writeText(TicketSigner.keyToHex(key))
    file.setReadable(false, false); file.setReadable(true, true) // owner only
    file.setWritable(false, false); file.setWritable(true, true)
    return key
}

fun Application.module(engine: FakeBookingApi) {
    install(CallLogging)
    install(ContentNegotiation) { json(Wire.json) }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 30.seconds
        contentConverter = KotlinxWebsocketSerializationConverter(Wire.json)
    }
    install(StatusPages) {
        exception<MissingUserException> { call, _ ->
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("NO_USER", "Send the ${Wire.USER_HEADER} header"))
        }
        exception<BadRequestException> { call, e ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("BAD_REQUEST", e.message ?: "Bad request"))
        }
    }
    bookingRoutes(engine)
}
