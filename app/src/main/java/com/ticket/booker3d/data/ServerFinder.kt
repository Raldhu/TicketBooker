package com.ticket.booker3d.data

import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.discovery.Discovery
import com.ticket.booker3d.discovery.FoundServer
import com.ticket.booker3d.discovery.ServerInfo
import com.ticket.booker3d.discovery.findServers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

/** Whether the app has a server to talk to. */
sealed interface ServerState {
    data object Searching : ServerState
    data class Connected(val server: FoundServer) : ServerState
    /** Pick one of [servers] (possibly none were found) or type an address. [current] is the one in use until now. */
    data class Choose(val servers: List<FoundServer>, val current: FoundServer? = null) : ServerState
    /** The user went on without a server, to see the tickets saved on the phone. */
    data object Offline : ServerState
}

/**
 * Finds the booking server, so the app works with whichever computer runs it: nothing about the
 * address is built into the app. The last server is remembered in [savedFile].
 */
class ServerFinder(
    private val savedFile: File,
    /** Addresses to try when nobody answers on the Wi-Fi, e.g. this computer over USB. */
    private val fallbacks: List<String> = emptyList(),
    private val discover: suspend () -> List<FoundServer> = { findServers() },
    private val ask: suspend (url: String) -> FoundServer? = ::askServer,
) {
    private var saved: FoundServer? =
        runCatching { Wire.json.decodeFromString(FoundServer.serializer(), savedFile.readText()) }.getOrNull()

    private val _state = MutableStateFlow<ServerState>(ServerState.Searching)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _baseUrl = MutableStateFlow(saved?.url ?: "http://127.0.0.1:${Discovery.PORT}")
    /** Where requests go now. */
    val baseUrl: StateFlow<String> = _baseUrl.asStateFlow()

    /**
     * Connects by itself when the choice is clear: the last server if it still answers (at its old
     * address or a new one), or else the only one found. Otherwise asks the user.
     */
    suspend fun connect() {
        _state.value = ServerState.Searching
        val last = saved
        if (last != null) ask(last.url)?.takeIf { it.id == last.id }?.let { return use(it) }
        val found = findAll()
        val pick = found.firstOrNull { it.id == last?.id } ?: found.singleOrNull()
        if (pick != null) use(pick) else _state.value = ServerState.Choose(found)
    }

    /** Lists every server on the network, for the user to pick from. */
    suspend fun search() {
        val current = (_state.value as? ServerState.Connected)?.server ?: (_state.value as? ServerState.Choose)?.current
        _state.value = ServerState.Searching
        _state.value = ServerState.Choose(findAll(), current)
    }

    /** Connects to a typed address such as `192.168.0.113`. False when no TicketBooker server answers there. */
    suspend fun connectTo(address: String): Boolean {
        val server = toUrl(address)?.let { ask(it) } ?: return false
        use(server)
        return true
    }

    fun use(server: FoundServer) {
        saved = server
        runCatching { savedFile.writeText(Wire.json.encodeToString(FoundServer.serializer(), server)) }
        _baseUrl.value = server.url
        _state.value = ServerState.Connected(server)
    }

    fun goOffline() { _state.value = ServerState.Offline }

    private suspend fun findAll(): List<FoundServer> = discover().ifEmpty { fallbacks.mapNotNull { ask(it) }.distinctBy { it.id } }

    companion object {
        /** `192.168.0.113`, `192.168.0.113:9090` or a full URL, as a base URL; null when it isn't an address. */
        fun toUrl(address: String): String? {
            val text = address.trim().trimEnd('/').ifEmpty { return null }
            val uri = runCatching { URI(if ("://" in text) text else "http://$text") }.getOrNull() ?: return null
            if (uri.scheme !in setOf("http", "https") || uri.host == null) return null
            val port = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else Discovery.PORT
            return "${uri.scheme}://${uri.host}:$port"
        }
    }
}

/** Asks the server at [url] who it is; null when there's no TicketBooker server there. Sends nothing about the user. */
suspend fun askServer(url: String): FoundServer? = withContext(Dispatchers.IO) {
    runCatching {
        val connection = URI("$url/server-info").toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 1_500
        connection.readTimeout = 1_500
        try {
            val info = Wire.json.decodeFromString(ServerInfo.serializer(), connection.inputStream.use { it.readBytes().decodeToString() })
            FoundServer(info.id, info.name, url)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
