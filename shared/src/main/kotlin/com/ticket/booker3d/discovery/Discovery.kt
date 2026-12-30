package com.ticket.booker3d.discovery

import com.ticket.booker3d.api.Wire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/**
 * How phones find the server on the same Wi-Fi without knowing the computer's address:
 * the phone broadcasts [QUESTION] over UDP, and each running server answers with its [ServerInfo].
 * The address to use is the one the answer came from, so it's right on any computer and network.
 */
object Discovery {
    /** The UDP port servers listen on for the question. Fixed, even when the server's own (TCP) port is changed. */
    const val PORT = 8080
    const val QUESTION = "TICKETBOOKER-FIND-1"
}

/**
 * What a server says about itself. [id] stays the same when the computer's address changes.
 * [firebaseProject]: whose sign-ins it accepts; null in development mode. Not a secret, and a wrong
 * one is otherwise hard to spot.
 */
@Serializable
data class ServerInfo(val id: String, val name: String, val port: Int, val firebaseProject: String? = null)

/** A server and the address it can be reached at, e.g. `http://192.168.0.113:8080`. */
@Serializable
data class FoundServer(val id: String, val name: String, val url: String)

/** Server side: answers phones looking for a server, until closed. */
class DiscoveryResponder(private val info: ServerInfo, port: Int = Discovery.PORT) : Closeable {
    private val socket = DatagramSocket(port)
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true, name = "discovery") {
            val answer = Wire.json.encodeToString(ServerInfo.serializer(), info).toByteArray()
            val buffer = ByteArray(256)
            while (!socket.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    if (String(packet.data, 0, packet.length) != Discovery.QUESTION) continue
                    socket.send(DatagramPacket(answer, answer.size, packet.socketAddress))
                } catch (e: Exception) {
                    if (!socket.isClosed) Thread.sleep(200) // e.g. the network just changed: keep listening
                }
            }
        }
    }

    override fun close() = socket.close()
}

/**
 * Phone side: asks the local network who is running a server. Asks again every 400 ms, since Wi-Fi
 * can lose broadcasts. Returns shortly after the first answer, or an empty list after [timeoutMillis].
 */
suspend fun findServers(
    timeoutMillis: Long = 2_500,
    port: Int = Discovery.PORT,
    targets: List<InetAddress> = broadcastAddresses(),
): List<FoundServer> = withContext(Dispatchers.IO) {
    val found = LinkedHashMap<String, FoundServer>()
    runCatching {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 100
            val question = Discovery.QUESTION.toByteArray()
            var deadline = now() + timeoutMillis
            var nextAsk = 0L
            val buffer = ByteArray(1024)
            while (now() < deadline) {
                if (now() >= nextAsk) {
                    // A network that refuses broadcasts mustn't stop the others from being asked.
                    for (t in targets) runCatching { socket.send(DatagramPacket(question, question.size, InetSocketAddress(t, port))) }
                    nextAsk = now() + 400
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    continue
                }
                val info = runCatching {
                    Wire.json.decodeFromString(ServerInfo.serializer(), String(packet.data, 0, packet.length))
                }.getOrNull()?.takeIf { it.port in 1..65535 } ?: continue
                if (found.isEmpty()) deadline = minOf(deadline, now() + 500) // a moment for other servers to answer
                found.getOrPut(info.id) { FoundServer(info.id, info.name, "http://${packet.address.hostAddress}:${info.port}") }
            }
        }
    }
    found.values.toList()
}

/** Everyone on each network this device is on, plus the general broadcast address. */
fun broadcastAddresses(): List<InetAddress> = buildSet {
    runCatching {
        for (network in NetworkInterface.getNetworkInterfaces()) {
            if (!network.isUp || network.isLoopback) continue
            network.interfaceAddresses.mapNotNullTo(this) { it.broadcast }
        }
    }
    add(InetAddress.getByName("255.255.255.255"))
}.toList()

private fun now() = System.nanoTime() / 1_000_000
