package com.ticket.booker3d

import com.ticket.booker3d.data.Account
import com.ticket.booker3d.data.BookingApi
import com.ticket.booker3d.data.EventRepository
import com.ticket.booker3d.data.FakeBookingApi
import com.ticket.booker3d.data.LocalEventRepository
import com.ticket.booker3d.data.RemoteBookingApi
import com.ticket.booker3d.data.RemoteEventRepository
import com.ticket.booker3d.data.ServerFinder
import com.ticket.booker3d.data.TicketStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency wiring. Swap in Hilt when the app grows. */
object AppGraph {
    /**
     * The current user: the Firebase uid when signed in. Without sign-in (no google-services.json,
     * or the offline fake backend) it's [deviceId].
     */
    val currentUserId: String get() = if (signInRequired) account.user.value?.uid ?: deviceId else deviceId

    /** Sign-in with Google through Firebase. */
    val account: Account by lazy { Account(appContext) }

    /** Whether the app asks people to sign in (a Firebase build talking to the real server). */
    val signInRequired: Boolean get() = !useFake && account.enabled

    /**
     * This install's random ID (`device-xxxxxxxx`), kept in a file. It was the user ID before login;
     * on first sign-in, tickets bought under it move to the account.
     */
    val deviceId: String by lazy {
        val file = java.io.File(filesDir, "user-id")
        file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: ("device-" + java.util.UUID.randomUUID().toString().take(8)).also { file.writeText(it) }
    }

    /** Short TTL so the timer is easy to watch with the in-process fake. The server sets its own. */
    private const val DEMO_HOLD_TTL_MILLIS = 2 * 60_000L

    /** False with the in-process fake backend, which needs no server. */
    val usesServer: Boolean get() = !useFake

    private val useFake = BuildConfig.BOOKING_BACKEND == "fake"
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Finds the computer running the server on this Wi-Fi, or else uses the online server. */
    val servers: ServerFinder by lazy {
        val usb = "http://127.0.0.1:8080" // with `adb reverse tcp:8080 tcp:8080`
        val emulatorHost = "http://10.0.2.2:8080"
        val isEmulator = android.os.Build.HARDWARE == "ranchu"
        ServerFinder(java.io.File(filesDir, "server.json"), if (isEmulator) listOf(emulatorHost, usb) else listOf(usb),
            online = BuildConfig.ONLINE_SERVER.ifEmpty { null })
    }

    private var connecting = false

    /** Looks for the server when the app starts; later calls (screen rotation) do nothing. */
    fun connectOnce() {
        if (useFake || connecting) return
        connecting = true
        appScope.launch { servers.connect() }
    }

    /** Lets the user pick a server; the app shows the server page meanwhile. */
    fun changeServer() { appScope.launch { servers.search() } }

    /** Outlives the server page, which goes away while the online server wakes up. */
    fun chooseServer(server: com.ticket.booker3d.discovery.FoundServer) { appScope.launch { servers.choose(server) } }

    /** One HTTP client (connection pool, WebSockets) for the whole app. */
    private val httpClient by lazy {
        RemoteBookingApi.defaultClient({ servers.baseUrl.value }, token = { if (signInRequired) account.token() else null })
    }

    /** Chosen at build time: -PbookingBackend=remote (default) or fake. */
    val bookingApi: BookingApi by lazy {
        if (useFake) FakeBookingApi(scope = appScope, holdTtlMillis = DEMO_HOLD_TTL_MILLIS)
        else remoteApi
    }

    /** The server connection, also used for account calls that aren't part of [BookingApi]. */
    val remoteApi: RemoteBookingApi by lazy {
        RemoteBookingApi(servers.baseUrl, { currentUserId }, appScope, httpClient)
    }

    private lateinit var appContext: android.content.Context
    private lateinit var filesDir: java.io.File
    private lateinit var cacheDir: java.io.File

    /** Call once from the activity before using anything that touches storage. */
    fun init(context: android.content.Context) {
        if (!::appContext.isInitialized) appContext = context.applicationContext
        if (!::filesDir.isInitialized) filesDir = context.applicationContext.filesDir
        if (!::cacheDir.isInitialized) cacheDir = context.applicationContext.cacheDir
    }

    /** Tickets saved on the phone for offline use. */
    val ticketStore: TicketStore by lazy { TicketStore(java.io.File(filesDir, "tickets.json")) }

    val eventRepository: EventRepository by lazy {
        if (useFake) LocalEventRepository() else RemoteEventRepository(httpClient, java.io.File(cacheDir, "venue-models"))
    }
}
