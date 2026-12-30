package com.ticket.booker3d.server

import com.ticket.booker3d.data.FakeBookingApi
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class WebRoutesTest {

    @Test
    fun servesTheSite_nextToTheApi() {
        val dir = createTempDirectory("web").toFile()
        try {
            File(dir, "index.html").writeText("the page")
            File(dir, "assets").mkdir()
            File(dir, "assets/app-1a2b.js").writeText("the code")
            GZIPOutputStream(File(dir, "assets/app-1a2b.js.gz").outputStream()).use { it.write("the code".toByteArray()) }
            testApplication {
                application {
                    module(FakeBookingApi(scope = this, latencyMillis = 0, simulateCrowd = false, initialClaims = { emptyMap() }), webDir = dir)
                }
                // Its pages all start from the same file, which is checked for a new version every time.
                for (page in listOf("/", "/tickets", "/book/ev-clasico-20261219")) {
                    val response = client.get(page)
                    assertEquals("the page", response.bodyAsText(), page)
                    assertEquals("no-cache", response.headers[HttpHeaders.CacheControl], page)
                }
                val asset = client.get("/assets/app-1a2b.js")
                assertEquals("the code", asset.bodyAsText())
                assertContains(asset.headers.getAll(HttpHeaders.CacheControl)!!.joinToString(), "immutable")
                assertEquals("gzip", client.get("/assets/app-1a2b.js") { header(HttpHeaders.AcceptEncoding, "gzip") }.headers[HttpHeaders.ContentEncoding])
                assertEquals(HttpStatusCode.NotFound, client.get("/assets/old-9f8e.js").status)
                assertEquals(HttpStatusCode.NotFound, client.get("/assets/..%2f..%2fetc/passwd").status)

                // The API still answers for itself.
                assertContains(client.get("/events").bodyAsText(), "startsAtMillis")
                assertEquals(HttpStatusCode.NotFound, client.get("/events/nope").status)
                assertEquals(HttpStatusCode.Unauthorized, client.get("/me/tickets").status)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
