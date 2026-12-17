package com.example.ticketbooker

import com.example.ticketbooker.data.BookingApi
import com.example.ticketbooker.data.EventRepository
import com.example.ticketbooker.data.FakeBookingApi
import com.example.ticketbooker.data.LocalEventRepository
import com.example.ticketbooker.data.RemoteBookingApi
import com.example.ticketbooker.data.RemoteEventRepository
import com.example.ticketbooker.data.TicketStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency wiring. Swap in Hilt when the app grows. */
object AppGraph {
    /**
     * Stand-in for the signed-in user until real login exists. Fake auth: sent to the server in the
     * X-User-Id header. Random per install and kept in a file, so two phones are two people (one
     * sees the other's hold as "held"), while one phone stays the same person across restarts.
     */
    val currentUserId: String by lazy {
        val file = java.io.File(filesDir, "user-id")
        file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: ("device-" + java.util.UUID.randomUUID().toString().take(8)).also { file.writeText(it) }
    }

    /** Short TTL so the timer is easy to watch with the in-process fake. The server sets its own. */
    private const val DEMO_HOLD_TTL_MILLIS = 2 * 60_000L

    private val useFake = BuildConfig.BOOKING_BACKEND == "fake"
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** One HTTP client (connection pool, WebSockets) for the whole app. */
    private val httpClient by lazy { RemoteBookingApi.defaultClient(BuildConfig.BOOKING_BASE_URL) }

    /** Chosen at build time: -PbookingBackend=remote (default) or fake. */
    val bookingApi: BookingApi by lazy {
        if (useFake) FakeBookingApi(scope = appScope, holdTtlMillis = DEMO_HOLD_TTL_MILLIS)
        else RemoteBookingApi(BuildConfig.BOOKING_BASE_URL, currentUserId, appScope, httpClient)
    }

    private lateinit var filesDir: java.io.File
    private lateinit var cacheDir: java.io.File

    /** Call once from the activity before using anything that touches storage. */
    fun init(context: android.content.Context) {
        if (!::filesDir.isInitialized) filesDir = context.applicationContext.filesDir
        if (!::cacheDir.isInitialized) cacheDir = context.applicationContext.cacheDir
    }

    /** Tickets saved on the phone for offline use. */
    val ticketStore: TicketStore by lazy { TicketStore(java.io.File(filesDir, "tickets.json")) }

    val eventRepository: EventRepository by lazy {
        if (useFake) LocalEventRepository() else RemoteEventRepository(httpClient, java.io.File(cacheDir, "venue-models"))
    }
}
