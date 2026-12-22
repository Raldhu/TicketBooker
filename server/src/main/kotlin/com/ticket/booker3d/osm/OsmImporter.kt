package com.ticket.booker3d.osm

import com.ticket.booker3d.api.EventSeed
import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.api.VenueFile
import com.ticket.booker3d.api.VenueSource
import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.data.RingStands
import com.ticket.booker3d.data.VenueBuilder
import com.ticket.booker3d.data.VenueCheck
import com.ticket.booker3d.model.Sport
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import kotlin.math.cos

private const val USER_AGENT = "TicketBooker-dev-importer/0.1"
private const val ATTRIBUTION = "Venue shape © OpenStreetMap contributors (ODbL)"

private val OVERPASS_MIRRORS = listOf(
    "https://overpass-api.de/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
)

private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()

private fun usage(): Nothing {
    System.err.println(
        """
        Imports a real stadium's shape from OpenStreetMap as a venue.

        Usage: import-osm-stadium (--name "Wembley Stadium" | --osm relation/12942436 | --at 51.556,-0.2796)
                                  [--id wembley] [--display-name "Wembley Stadium"] [--max-rows 20]
                                  [--pitch way/123] [--force true]
                                  [--out shared/src/main/resources/venues]
                                  [--save-raw file.json] [--from-raw file.json] [--debug true]
        --pitch says which mapped field is the stadium's, when the importer can't tell.
        --force true imports a ground for another sport anyway, drawn with a football pitch.
        --save-raw keeps the downloaded map data; --from-raw re-runs from it without the network.
        """.trimIndent(),
    )
    kotlin.system.exitProcess(2)
}

fun main(args: Array<String>) {
    try {
        import(args)
    } catch (e: IllegalStateException) { // error(...): something to tell the user, not a bug
        stop(e.message.orEmpty(), e, args)
    } catch (e: java.io.IOException) {
        stop("Couldn't reach OpenStreetMap: ${e.message ?: e::class.simpleName}", e, args)
    }
}

private fun stop(message: String, e: Exception, args: Array<String>): Nothing {
    println("\nStopped, nothing was imported.\n$message")
    if ("--debug" in args) e.printStackTrace()
    kotlin.system.exitProcess(1)
}

private fun import(args: Array<String>) {
    val opts = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val key = args[i].removePrefix("--")
        if (!args[i].startsWith("--") || i + 1 >= args.size || key == "help") usage()
        opts[key] = args[i + 1]
        i += 2
    }
    if (opts.keys.none { it in setOf("name", "osm", "at") }) usage()
    val known = setOf("name", "osm", "at", "id", "display-name", "max-rows", "out", "save-raw", "from-raw", "debug", "pitch", "force")
    (opts.keys - known).firstOrNull()?.let { System.err.println("Unknown option --$it"); usage() }

    val found = findStadium(opts)
    println("Stadium: ${found.name ?: "(unnamed)"}  ${found.url}")
    val elements = opts["from-raw"]?.let { f -> Wire.json.parseToJsonElement(File(f).readText()).jsonArray.map { it.jsonObject } }
        ?: surroundings(found.lat, found.lon)
    opts["save-raw"]?.let { File(it).writeText(JsonArray(elements).toString()) }
    val map = toStadiumMap(elements, found.lat, found.lon, found.ref, opts["pitch"])
    println("Field:   ${map.pitch.name ?: "(unnamed)"}  https://www.openstreetmap.org/${map.pitch.ref}")
    val sport = StadiumAnalysis.sportOf(map.pitch)
    if (sport == null && opts["force"] != "true") {
        error(
            "This can't be shown correctly: its field is ${StadiumAnalysis.describe(map.pitch)}. The 3D view draws football and cricket grounds.\n" +
                "To import it anyway, drawn with a football pitch, add --force true",
        )
    }
    if (opts["debug"] == "true") {
        println("pitch ${map.pitch.ring.size} pts, area %.0f".format(StadiumAnalysis.area(map.pitch.ring)))
        map.outlines.forEach { println("outline ${it.ring.size} pts, area %.0f, ${it.holes.size} hole(s)".format(StadiumAnalysis.area(it.ring))) }
        map.grandstands.forEach { println("grandstand ${it.name} area %.0f".format(StadiumAnalysis.area(it.ring))) }
    }
    val maxRows = opts["max-rows"]?.toInt() ?: 20
    val name = opts["display-name"] ?: found.name ?: "Imported Stadium"
    val id = opts["id"] ?: name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    val notes: List<String>
    val venue: VenueDto
    if (sport == Sport.CRICKET) {
        val plan = StadiumAnalysis.planRing(map, maxRows)
        notes = plan.notes
        venue = VenueDto(id, name, emptyList(), ATTRIBUTION, plan.field, plan.ring)
    } else {
        val plan = StadiumAnalysis.plan(map, maxRows)
        notes = plan.notes + listOfNotNull("Not a football stadium: ${StadiumAnalysis.describe(map.pitch)}.".takeIf { sport == null })
        venue = VenueDto(id, name, plan.stands, ATTRIBUTION)
    }
    val seats = VenueBuilder.build(venue).stands.sumOf { it.seats.size } + RingStands.expand(venue.field, venue.ring).sumOf { VenueBuilder.buildStand(it).seats.size }
    val file = VenueFile(
        venue = venue,
        events = listOf(
            EventSeed(
                id = "ev-$id", title = "$name Showcase", subtitle = "Exhibition match", dateLabel = "Sat, 12 Jun · 20:00",
                category = if (sport == Sport.CRICKET) "Cricket" else "Football",
                homeTeam = "Home XI", awayTeam = "Away XI",
            ),
        ),
        source = VenueSource(
            url = found.url, license = "ODbL 1.0 (https://www.openstreetmap.org/copyright)",
            fetchedAt = Instant.now().toString(), realCapacity = found.capacity, modelledSeats = seats,
            notes = notes,
        ),
    )

    val pretty = kotlinx.serialization.json.Json(Wire.json) { prettyPrint = true }
    val text = pretty.encodeToString(VenueFile.serializer(), file) + "\n"
    val report = VenueCheck.check(id, text, buildModel = true)
    if (!report.ok) error("The result isn't a usable venue:" + report.errors.joinToString("") { "\n  $it" })

    val outDir = File(opts["out"] ?: "shared/src/main/resources/venues").apply { mkdirs() }
    File(outDir, "$id.json").writeText(text)
    val indexFile = File(outDir, "index.json")
    val index = if (indexFile.exists()) Wire.json.decodeFromString<List<String>>(indexFile.readText()) else emptyList()
    indexFile.writeText(pretty.encodeToString((index - id + id).sorted()) + "\n")

    println()
    println("%-28s %-9s %6s %5s %9s %7s".format("Stand", "Where", "Rows", "/row", "Depth m", "Price"))
    venue.stands.forEach {
        println("%-28s %-9s %6d %5d %9.1f %7s".format(it.name.take(28), it.side.name, it.rows, it.seatsPerRow, it.startDepth, "€${it.price}"))
    }
    venue.ring.forEach {
        println("%-28s %-9s %6d %5s %9.1f %7s".format(it.name.take(28), "%.0f-%.0f°".format(it.fromDegrees, it.toDegrees), it.rows, "", it.startDepth, "€${it.price}"))
    }
    notes.forEach { println("• $it") }
    println("• Modelled seats: $seats" + (found.capacity?.let { " (real capacity $it)" } ?: ""))
    println()
    println("Wrote ${File(outDir, "$id.json").path} (event id ev-$id). Edit it to change the event.")
}

// ---------- finding the stadium ----------

private class Found(
    val name: String?, val lat: Double, val lon: Double, val url: String, val capacity: Int?,
    /** The stadium on the map, e.g. "way/123"; null if only a position is known. */
    val ref: String?,
)

private const val OSM_API = "https://api.openstreetmap.org/api/0.6"

/** Looks up one element (and, for ways and relations, its nodes) on the main OSM API. */
private fun lookup(type: String, id: Long): Found {
    val path = if (type == "node") "$OSM_API/node/$id.json" else "$OSM_API/$type/$id/full.json"
    val elements = Wire.json.parseToJsonElement(get(path)).jsonObject["elements"]!!.jsonArray.map { it.jsonObject }
    val el = elements.first { it.str("type") == type && it["id"]!!.jsonPrimitive.long == id }
    val nodes = elements.filter { it.str("type") == "node" }
    val lat = nodes.map { it["lat"]!!.jsonPrimitive.double }.average()
    val lon = nodes.map { it["lon"]!!.jsonPrimitive.double }.average()
    return Found(
        name = el.tags()["name"], lat = lat, lon = lon,
        url = "https://www.openstreetmap.org/$type/$id",
        capacity = el.tags()["capacity"]?.filter(Char::isDigit)?.toIntOrNull(),
        ref = "$type/$id",
    )
}

private fun findStadium(opts: Map<String, String>): Found {
    opts["osm"]?.let { ref ->
        val parts = ref.split("/")
        if (parts.size != 2 || parts[0] !in setOf("node", "way", "relation")) usage()
        return lookup(parts[0], parts[1].toLong())
    }
    opts["at"]?.let { at ->
        val (lat, lon) = at.split(",").map { it.trim().toDouble() }
        // The stadium standing on that spot, not just one nearby.
        val stadium = surroundings(lat, lon)
            .filter { it.tags()["leisure"] == "stadium" || it.tags()["building"] == "stadium" }
            .filter { el -> shapes(el, lat, lon).any { StadiumAnalysis.contains(it.ring, P(0.0, 0.0)) } }
            .sortedByDescending { it.tags()["name"] != null }
            .firstOrNull()
        return stadium?.let { lookup(it.str("type")!!, it["id"]!!.jsonPrimitive.long) }
            ?: Found(null, lat, lon, "https://www.openstreetmap.org/#map=17/$lat/$lon", null, null)
    }
    val name = opts.getValue("name")
    val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&q=" + URLEncoder.encode(name, Charsets.UTF_8)
    val results = Wire.json.parseToJsonElement(get(url)).jsonArray.map { it.jsonObject }
    if (results.isEmpty()) error("Nothing called \"$name\" on OpenStreetMap. Try a shorter name, or --osm or --at.")
    val best = results.firstOrNull { it.str("type") == "stadium" } ?: error(
        "Nothing called \"$name\" is mapped as a stadium. If one of these is it, run again with:" +
            results.take(5).joinToString("") { "\n  --osm ${it.str("osm_type")}/${it["osm_id"]!!.jsonPrimitive.content}  ${it.str("display_name")} (${it.str("type")})" },
    )
    return lookup(best.str("osm_type")!!, best["osm_id"]!!.jsonPrimitive.long)
}

// ---------- the surroundings ----------

private fun surroundingsQuery(lat: Double, lon: Double): String {
    val a = "(around:450,$lat,$lon)"
    return """
        [out:json][timeout:90];
        (
          way["leisure"="pitch"]$a;
          way["building"~"^(grandstand|stadium)$"]$a;
          relation["building"~"^(grandstand|stadium)$"]$a;
          way["building:part"="grandstand"]$a;
          way["leisure"="stadium"]$a;
          relation["leisure"="stadium"]$a;
        );
        out geom;
    """.trimIndent()
}

/** Everything within ~450 m: Overpass if it answers, else the main API's map data for that box. */
private fun surroundings(lat: Double, lon: Double): List<JsonObject> =
    try {
        overpass(surroundingsQuery(lat, lon), rounds = 1)
    } catch (e: Exception) {
        System.err.println("Overpass unavailable; reading the area from the main OpenStreetMap API instead.")
        mapArea(lat, lon, 450.0)
    }

/**
 * The main API's /map call for a small box, reshaped like Overpass "out geom" output:
 * ways get a geometry list and relation members get their ways' geometry.
 */
private fun mapArea(lat: Double, lon: Double, radius: Double): List<JsonObject> {
    val dLat = radius / 110_540.0
    val dLon = radius / (111_320.0 * cos(Math.toRadians(lat)))
    val bbox = "%.6f,%.6f,%.6f,%.6f".format(java.util.Locale.ROOT, lon - dLon, lat - dLat, lon + dLon, lat + dLat)
    val elements = Wire.json.parseToJsonElement(get("$OSM_API/map.json?bbox=$bbox")).jsonObject["elements"]!!.jsonArray.map { it.jsonObject }
    val nodes = elements.filter { it.str("type") == "node" }.associateBy { it["id"]!!.jsonPrimitive.long }
    fun geometry(way: JsonObject): JsonArray? {
        val pts = way["nodes"]!!.jsonArray.map { nodes[it.jsonPrimitive.long] ?: return null }
        return JsonArray(pts.map { n -> JsonObject(mapOf("lat" to n["lat"]!!, "lon" to n["lon"]!!)) })
    }
    val ways = elements.filter { it.str("type") == "way" }.associateBy { it["id"]!!.jsonPrimitive.long }
    return elements.mapNotNull { el ->
        when (el.str("type")) {
            "way" -> geometry(el)?.let { JsonObject(el + ("geometry" to it)) }
            "relation" -> JsonObject(
                el + ("members" to JsonArray(
                    el["members"]!!.jsonArray.map { m ->
                        val mo = m.jsonObject
                        val way = if (mo.str("type") == "way") ways[mo["ref"]!!.jsonPrimitive.long] else null
                        val g = way?.let(::geometry)
                        if (g != null) JsonObject(mo + ("geometry" to g)) else mo
                    },
                )),
            )
            else -> null
        }
    }
}

/** An element's outlines, in metres around (lat0, lon0). */
private fun shapes(el: JsonObject, lat0: Double, lon0: Double): List<Shape> {
    val kx = 111_320.0 * cos(Math.toRadians(lat0))
    val ky = 110_540.0
    fun proj(o: JsonObject) = P((o["lon"]!!.jsonPrimitive.double - lon0) * kx, (o["lat"]!!.jsonPrimitive.double - lat0) * ky)
    fun closed(r: List<P>) = if (r.size > 1 && (r.first() - r.last()).length() < 0.5) r.dropLast(1) else r
    val tags = el.tags()
    val ref = "${el.str("type")}/${el.str("id")}"
    return when (el.str("type")) {
        "way" -> listOfNotNull(el["geometry"]?.jsonArray?.map { proj(it.jsonObject) })
            .map { Shape(closed(it), tags["name"], ref = ref, sport = tags["sport"]) }
        "relation" -> {
            val members = (el["members"]?.jsonArray ?: emptyList()).map { it.jsonObject }.filter { it["geometry"] != null }
            fun rings(role: String) = stitch(members.filter { it.str("role") == role }.map { m -> m["geometry"]!!.jsonArray.map { proj(it.jsonObject) } })
                .map(::closed)
            val inners = rings("inner")
            rings("outer").map { outer ->
                Shape(outer, tags["name"], inners.filter { StadiumAnalysis.contains(outer, it.first()) }, ref, tags["sport"])
            }
        }
        else -> emptyList()
    }.filter { it.ring.size >= 3 }
}

/**
 * Projects the elements to metres around (lat0, lon0) and sorts them into the stadium's field, its
 * stands and its outline. [stadiumRef] is the stadium that was asked for; [pitchRef] forces a field.
 */
internal fun toStadiumMap(elements: List<JsonObject>, lat0: Double, lon0: Double, stadiumRef: String?, pitchRef: String? = null): StadiumMap {
    val pitches = ArrayList<Shape>()
    val stands = ArrayList<Shape>()
    val outlines = ArrayList<Shape>()
    for (el in elements) {
        val tags = el.tags()
        val kind = when {
            tags["leisure"] == "pitch" -> pitches
            tags["building"] == "grandstand" || tags["building:part"] == "grandstand" -> stands
            tags["building"] == "stadium" || tags["leisure"] == "stadium" -> outlines
            else -> continue // roads, flats, shops... the main API returns everything in the box
        }
        kind += shapes(el, lat0, lon0)
    }

    val stadium = outlines.filter { it.ref == stadiumRef }.maxByOrNull { StadiumAnalysis.area(it.ring) }?.ring
    val stadiumSport = outlines.firstOrNull { it.ref == stadiumRef }?.sport
    val pitch = StadiumAnalysis.chooseField(pitches, stadium, P(0.0, 0.0), pitchRef, stadiumSport)
        .let { it.copy(sport = it.sport ?: stadiumSport) }
    // Keep only what belongs to the bowl around that field.
    val pc = StadiumAnalysis.areaCentroid(pitch.ring)
    val pitchArea = StadiumAnalysis.area(pitch.ring)
    val outline = outlines
        .filter { StadiumAnalysis.contains(it.ring, pc) && StadiumAnalysis.area(it.ring) > pitchArea * 1.5 }
        // Prefer the stadium building (it may know where the seating starts) over the site boundary.
        .sortedWith(compareByDescending<Shape> { it.holes.isNotEmpty() }.thenBy { StadiumAnalysis.area(it.ring) })
        .firstOrNull()
    val nearStands = stands.filter { s ->
        val c = StadiumAnalysis.centroid(s.ring)
        (c - pc).length() < 200 && outlines.none { o -> // not a neighbouring stadium's
            StadiumAnalysis.contains(o.ring, c) && !StadiumAnalysis.contains(o.ring, pc) && StadiumAnalysis.area(o.ring) > StadiumAnalysis.area(s.ring) * 1.5
        }
    }
    return StadiumMap(pitch, nearStands, listOfNotNull(outline))
}

/** Joins a multipolygon's outer ways end to end into closed rings. */
private fun stitch(parts: List<List<P>>): List<Ring> {
    val left = parts.toMutableList()
    val rings = ArrayList<Ring>()
    fun close(a: P, b: P) = (a - b).length() < 0.5
    while (left.isNotEmpty()) {
        val ring = left.removeAt(0).toMutableList()
        var grew = true
        while (!close(ring.first(), ring.last()) && grew) {
            grew = false
            for (k in left.indices) {
                val w = left[k]
                when {
                    close(ring.last(), w.first()) -> ring += w.drop(1)
                    close(ring.last(), w.last()) -> ring += w.reversed().drop(1)
                    else -> continue
                }
                left.removeAt(k)
                grew = true
                break
            }
        }
        rings += ring
    }
    return rings
}

// ---------- HTTP ----------

private fun get(url: String): String {
    val req = HttpRequest.newBuilder(URI(url)).header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(60)).GET().build()
    val res = http.send(req, HttpResponse.BodyHandlers.ofString())
    if (res.statusCode() != 200) error("HTTP ${res.statusCode()} from $url")
    return res.body()
}

/** Runs an Overpass query, trying each public mirror with backoff (they are often busy). */
private fun overpass(query: String, rounds: Int = 3): List<JsonObject> {
    var wait = 2_000L
    val errors = ArrayList<String>()
    repeat(rounds) { round ->
        for (mirror in OVERPASS_MIRRORS) {
            try {
                val req = HttpRequest.newBuilder(URI(mirror))
                    .header("User-Agent", USER_AGENT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .timeout(Duration.ofSeconds(120))
                    .POST(HttpRequest.BodyPublishers.ofString("data=" + URLEncoder.encode(query, Charsets.UTF_8)))
                    .build()
                val res = http.send(req, HttpResponse.BodyHandlers.ofString())
                val body = res.body()
                if (res.statusCode() == 200 && body.trimStart().startsWith("{")) {
                    return Wire.json.parseToJsonElement(body).jsonObject["elements"]!!.jsonArray.map { it.jsonObject }
                }
                errors += "$mirror: HTTP ${res.statusCode()}" + if (res.statusCode() == 200) " (error page)" else ""
            } catch (e: Exception) {
                errors += "$mirror: ${e.message}"
            }
        }
        if (round < rounds - 1) {
            System.err.println("Overpass busy; retrying in ${wait / 1000}s...")
            Thread.sleep(wait)
            wait *= 2
        }
    }
    error("All Overpass servers failed:\n  " + errors.takeLast(OVERPASS_MIRRORS.size).joinToString("\n  "))
}

private fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
private fun JsonObject.tags(): Map<String, String> =
    (this["tags"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
