package com.ticket.booker3d.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class DiscoveryTest {
    private val here = listOf(InetAddress.getByName("127.0.0.1"))

    @Test
    fun `a phone finds a running server and the address it answered from`() = runBlocking {
        DiscoveryResponder(ServerInfo("id-1", "Laptop", 9090), port = 0).use { server ->
            assertEquals(listOf(FoundServer("id-1", "Laptop", "http://127.0.0.1:9090")), findServers(port = server.port, targets = here))
        }
    }

    @Test
    fun `no server gives an empty list`() = runBlocking {
        val unused = DatagramSocket(0).use { it.localPort }
        assertEquals(emptyList<FoundServer>(), findServers(timeoutMillis = 300, port = unused, targets = here))
    }

    @Test
    fun `other messages are ignored and don't stop the server answering`() = runBlocking {
        DiscoveryResponder(ServerInfo("id-1", "Laptop", 8080), port = 0).use { server ->
            DatagramSocket().use { s -> "hello".toByteArray().let { s.send(DatagramPacket(it, it.size, here[0], server.port)) } }
            assertEquals(1, findServers(port = server.port, targets = here).size)
        }
    }
}
