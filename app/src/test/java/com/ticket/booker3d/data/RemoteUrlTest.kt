package com.ticket.booker3d.data

import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the live seat connection goes for each kind of server address. Nothing is sent. */
class RemoteUrlTest {

    private fun liveUrlFor(baseUrl: String): String = runBlocking {
        val url = CompletableDeferred<String>()
        val client = RemoteBookingApi.defaultClient({ baseUrl })
        client.plugin(HttpSend).intercept { request: HttpRequestBuilder ->
            url.complete(request.url.buildString())
            awaitCancellation()
        }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val api = RemoteBookingApi(MutableStateFlow(baseUrl), { "alice" }, scope, client)
            api.seatClaims("ev-1")
            withTimeout(5_000) { url.await() }
        } finally {
            scope.cancel()
            client.close()
        }
    }

    @Test
    fun `an HTTPS server gets a secure WebSocket`() =
        assertEquals("wss://tickets.example.com/events/ev-1/seats/live", liveUrlFor("https://tickets.example.com"))

    @Test
    fun `a local server gets a plain WebSocket on its own port`() =
        assertEquals("ws://127.0.0.1:8080/events/ev-1/seats/live", liveUrlFor("http://127.0.0.1:8080"))
}
