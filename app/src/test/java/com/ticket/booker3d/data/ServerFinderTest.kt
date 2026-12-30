package com.ticket.booker3d.data

import com.ticket.booker3d.discovery.FoundServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerFinderTest {
    @get:Rule val folder = TemporaryFolder()

    private val laptop = FoundServer("laptop", "Laptop", "http://192.168.0.10:8080")
    private val desktop = FoundServer("desktop", "Desktop", "http://192.168.0.20:8080")

    /** A finder on a network where [online] servers run. Every finder in a test shares the saved file, like app restarts. */
    private fun finder(vararg online: FoundServer, broadcastWorks: Boolean = true, fallbacks: List<String> = emptyList(), internet: FoundServer? = null) = ServerFinder(
        savedFile = java.io.File(folder.root, "server.json"),
        fallbacks = fallbacks,
        discover = { if (broadcastWorks) online.toList() else emptyList() },
        online = internetUrl,
        ask = { url -> online.firstOrNull { it.url == url } }, // the online server is asleep: no answer in time
        wake = { url -> internet?.takeIf { it.url == url } },
    )

    private val internetUrl = "https://tickets.example.com:443"
    private val internet = FoundServer("id-1", "Online server", internetUrl)
    /** How it's offered in a list. */
    private val onlineChoice = FoundServer("online", "Online server", internetUrl)

    private fun ServerFinder.connected() = (state.value as? ServerState.Connected)?.server

    @Test
    fun `the only server is used without asking`() = runBlocking {
        val finder = finder(laptop)
        finder.connect()
        assertEquals(laptop, finder.connected())
        assertEquals(laptop.url, finder.baseUrl.value)
    }

    @Test
    fun `with several servers the user picks, and the choice is remembered`() = runBlocking {
        val first = finder(laptop, desktop)
        first.connect()
        assertEquals(ServerState.Choose(listOf(laptop, desktop, onlineChoice)), first.state.value)
        first.use(desktop)
        val restarted = finder(laptop, desktop)
        restarted.connect()
        assertEquals(desktop, restarted.connected())
    }

    @Test
    fun `the remembered server is found again at a new address`() = runBlocking {
        finder(laptop).connect()
        val moved = laptop.copy(url = "http://10.0.11.121:8080")
        val restarted = finder(desktop, moved)
        restarted.connect()
        assertEquals(moved, restarted.connected())
    }

    @Test
    fun `another computer takes over when the remembered one is gone`() = runBlocking {
        finder(laptop).connect()
        val restarted = finder(desktop)
        restarted.connect()
        assertEquals(desktop, restarted.connected())
    }

    @Test
    fun `a different computer at the remembered address isn't mistaken for it`() = runBlocking {
        finder(laptop).connect()
        val restarted = finder(desktop.copy(url = laptop.url), laptop.copy(url = "http://192.168.0.30:8080"))
        restarted.connect()
        assertEquals("laptop", restarted.connected()?.id)
    }

    @Test
    fun `without an answer on the Wi-Fi, USB is tried, then the user is asked`() = runBlocking {
        val usb = laptop.copy(url = "http://127.0.0.1:8080")
        val overUsb = finder(usb, broadcastWorks = false, fallbacks = listOf(usb.url))
        overUsb.connect()
        assertEquals(usb, overUsb.connected())
        val nobody = finder(fallbacks = listOf(usb.url))
        nobody.connect()
        assertEquals(ServerState.Choose(listOf(onlineChoice)), nobody.state.value)
    }

    @Test
    fun `a typed address works when broadcasts are blocked`() = runBlocking {
        val finder = finder(laptop, broadcastWorks = false)
        assertFalse(finder.connectTo("192.168.0.99"))
        assertTrue(finder.connectTo(" 192.168.0.10 "))
        assertEquals(laptop, finder.connected())
    }

    @Test
    fun `with no computer around, the online server is used, even after its ID changed`() = runBlocking {
        val first = finder(internet = internet)
        first.connect()
        assertEquals(internet, first.connected())
        val restarted = finder(laptop, internet = internet.copy(id = "id-2"))
        restarted.connect()
        assertEquals("id-2", restarted.connected()?.id)
    }

    @Test
    fun `a computer on the Wi-Fi comes before the online server`() = runBlocking {
        val finder = finder(laptop, internet = internet)
        finder.connect()
        assertEquals(laptop, finder.connected())
        finder.choose(onlineChoice)
        assertEquals(internet, finder.connected())
    }

    @Test
    fun `when the online server doesn't answer, the user can pick again`() = runBlocking {
        val finder = finder()
        finder.connect()
        finder.choose(onlineChoice)
        assertEquals(ServerState.Choose(listOf(onlineChoice)), finder.state.value)
        assertFalse(finder.connectTo(internetUrl))
    }

    @Test
    fun `typed addresses`() {
        assertEquals("http://192.168.0.10:8080", ServerFinder.toUrl("192.168.0.10"))
        assertEquals("http://192.168.0.10:9090", ServerFinder.toUrl("http://192.168.0.10:9090/"))
        assertEquals("http://my-laptop.local:8080", ServerFinder.toUrl("my-laptop.local"))
        assertNull(ServerFinder.toUrl("not an address"))
        assertNull(ServerFinder.toUrl(""))
    }
}
