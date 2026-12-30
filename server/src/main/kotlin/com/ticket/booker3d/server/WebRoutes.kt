package com.ticket.booker3d.server

import io.ktor.http.CacheControl
import io.ktor.server.application.Application
import io.ktor.server.http.content.CompressedFileType
import io.ktor.server.http.content.staticFiles
import io.ktor.server.response.header
import io.ktor.server.routing.routing
import java.io.File

/**
 * Serves the built website ([dir], from `npm run build` in web/) at the same address as the API, so
 * browsers need no cross-origin setup. Files with a .gz next to them are sent compressed.
 */
fun Application.webRoutes(dir: File) = routing {
    // Their names change with their contents, so browsers can keep them. A missing one is a 404, not the page below.
    staticFiles("/assets", File(dir, "assets"), index = null) {
        preCompressed(CompressedFileType.GZIP)
        cacheControl { listOf(CacheControl.MaxAge(maxAgeSeconds = 365 * 24 * 60 * 60, visibility = CacheControl.Visibility.Public), Immutable) }
    }
    staticFiles("/", dir) {
        default("index.html") // the site's own pages, such as /tickets
        preCompressed(CompressedFileType.GZIP)
        cacheControl { listOf(CacheControl.NoCache(null)) }
        modify { _, call ->
            call.response.header("X-Content-Type-Options", "nosniff")
            call.response.header("Referrer-Policy", "strict-origin-when-cross-origin")
            call.response.header("Content-Security-Policy", "frame-ancestors 'none'") // no other site can wrap this one
        }
    }
}

private object Immutable : CacheControl(null) {
    override fun toString() = "immutable"
}
