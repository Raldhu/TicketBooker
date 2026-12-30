package com.ticket.booker3d.server

import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.data.DemoData
import com.ticket.booker3d.data.FakeBookingApi
import com.ticket.booker3d.server.db.SqliteBookingStore
import org.slf4j.LoggerFactory
import java.io.File
import com.ticket.booker3d.server.auth.Authenticator
import com.ticket.booker3d.server.auth.DevAuthenticator
import com.ticket.booker3d.server.auth.FirebaseAuthenticator
import com.ticket.booker3d.server.auth.InMemoryUserDirectory
import com.ticket.booker3d.server.auth.UserDirectory
import com.ticket.booker3d.discovery.Discovery
import com.ticket.booker3d.discovery.DiscoveryResponder
import com.ticket.booker3d.discovery.ServerInfo
import com.ticket.booker3d.tickets.TicketSigner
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
import com.ticket.booker3d.api.ErrorResponse

/**
 * Fake booking backend.
 *
 * Environment variables:
 *   PORT              default 8080
 *   HOLD_TTL_SECONDS  default 120 (a real deployment would use 600)
 *   SIMULATE_CROWD    default true; other buyers hold and buy random seats
 *   DB_PATH           default data/bookings.db; SQLite file with bookings and open holds
 *   WEB_DIR           the built website (web/dist) to serve next to the API; off by default
 *   REQUIRE_SIGN_IN   true: don't start in development mode, where anyone can say they're anyone.
 *                     The Docker image sets it, because that's what gets put on the internet
 */
fun main() {
    val auth = authenticator()
    check(auth !is DevAuthenticator || System.getenv("REQUIRE_SIGN_IN") != "true") { "REQUIRE_SIGN_IN is on, so FIREBASE_PROJECT_ID must be set." }
    val webDir = System.getenv("WEB_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    check(webDir == null || File(webDir, "index.html").isFile) { "WEB_DIR has no index.html: $webDir" }
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val dbPath = System.getenv("DB_PATH") ?: "data/bookings.db"
    val store = SqliteBookingStore(dbPath)
    LoggerFactory.getLogger("TicketBooker").info("Bookings database: ${File(dbPath).absolutePath}")
    logSkippedVenues()
    val info = ServerInfo(id = serverId(File(File(dbPath).absoluteFile.parentFile, "server-id")), name = computerName(), port = port, firebaseProject = (auth as? FirebaseAuthenticator)?.projectId)
    answerPhones(info)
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
        module(engine, auth, users = store, info = info, webDir = webDir)
    }.start(wait = true)
}

/** Lets phones on the same Wi-Fi find this server by themselves. Without it they can still type the address. */
private fun answerPhones(info: ServerInfo) {
    val log = LoggerFactory.getLogger("TicketBooker")
    try {
        DiscoveryResponder(info)
        log.info("Phones on the same Wi-Fi can find this server as \"${info.name}\"")
    } catch (e: java.net.SocketException) {
        log.warn("UDP port ${Discovery.PORT} is taken (another server running?): phones must type this computer's address. ${e.message}")
    }
}

/** This server's ID, made once and kept next to the database, so phones recognise it when its address changes. */
private fun serverId(file: File): String {
    // A host without a disk loses the file, and phones (app 1.0) would take the server for another one.
    System.getenv("SERVER_ID")?.takeIf { it.isNotBlank() }?.let { return it }
    if (file.exists()) file.readText().trim().takeIf { it.isNotEmpty() }?.let { return it }
    return java.util.UUID.randomUUID().toString().also { file.parentFile?.mkdirs(); file.writeText(it) }
}

private fun computerName(): String =
    runCatching { java.net.InetAddress.getLocalHost().hostName.removeSuffix(".local") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Computer"

/** Venue files with mistakes are left out of the catalogue; say which, and why. */
private fun logSkippedVenues() {
    val log = LoggerFactory.getLogger("TicketBooker")
    for (v in DemoData.skippedVenues) {
        log.error("Venue \"${v.id}\" is NOT available, its file has mistakes (scripts/check-venues.sh):\n  ${v.errors.joinToString("\n  ")}")
    }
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

/**
 * Firebase sign-in when FIREBASE_PROJECT_ID is set (the start script reads it from
 * app/google-services.json); otherwise development mode, which trusts the X-User-Id header.
 */
private fun authenticator(): Authenticator {
    val log = LoggerFactory.getLogger("TicketBooker")
    val project = System.getenv("FIREBASE_PROJECT_ID")?.takeIf { it.isNotBlank() }
    if (project == null) {
        log.warn("No FIREBASE_PROJECT_ID: development mode, the X-User-Id header is trusted. Never expose this server.")
        return DevAuthenticator
    }
    val staff = System.getenv("STAFF_EMAILS").orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    log.info("Sign-in: Firebase project $project; gate staff: ${staff.ifEmpty { setOf("(none)") }.joinToString()}")
    return FirebaseAuthenticator(project, staff)
}

fun Application.module(
    engine: FakeBookingApi,
    auth: Authenticator = DevAuthenticator,
    users: UserDirectory = InMemoryUserDirectory(),
    info: ServerInfo = ServerInfo(id = "test", name = "Test", port = 8080),
    webDir: File? = null,
) {
    attributes.put(AuthKey, auth)
    attributes.put(UsersKey, users)
    install(CallLogging)
    install(ContentNegotiation) { json(Wire.json) }
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 30.seconds
        // Clients only ever send a short hello (a sign-in token is about 1 KB); refuse anything big.
        maxFrameSize = 16 * 1024
        contentConverter = KotlinxWebsocketSerializationConverter(Wire.json)
    }
    install(StatusPages) {
        exception<MissingUserException> { call, _ ->
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("NOT_SIGNED_IN", "Sign in first (missing or expired login)"))
        }
        exception<BadRequestException> { call, e ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("BAD_REQUEST", e.message ?: "Bad request"))
        }
    }
    bookingRoutes(engine, info)
    if (webDir != null) webRoutes(webDir)
}
