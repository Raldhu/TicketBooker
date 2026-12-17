package com.example.ticketbooker.osm

import com.example.ticketbooker.api.EventSeed
import com.example.ticketbooker.api.VenueDto
import com.example.ticketbooker.api.VenueFile
import com.example.ticketbooker.api.VenueSource
import com.example.ticketbooker.api.Wire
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
                                  [--out shared/src/main/resources/venues]
                                  [--save-raw file.json] [--from-raw file.json] [--debug true]
        --save-raw keeps the downloaded map data; --from-raw re-runs from it without the network.
        """.trimIndent(),
    )
    kotlin.system.exitProcess(2)
}

fun main(args: Array<String>) {
    val opts = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val key = args[i].removePrefix("--")
        if (!args[i].startsWith("--") || i + 1 >= args.size || key == "help") usage()
        opts[key] = args[i + 1]
        i += 2
    }
    if (opts.keys.none { it in setOf("name", "osm", "at") }) usage()
    val known = setOf("name", "osm", "at", "id", "display-name", "max-rows", "out", "save-raw", "from-raw", "debug")
    (opts.keys - known).firstOrNull()?.let { System.err.println("Unknown option --$it"); usage() }

    val found = findStadium(opts)
    println("Stadium: ${found.name ?: "(unnamed)"}  ${found.url}")
    val elements = opts["from-raw"]?.let { f -> Wire.json.parseToJsonElement(File(f).readText()).jsonArray.map { it.jsonObject } }
        ?: surroundings(found.lat, found.lon)
    opts["save-raw"]?.let { File(it).writeText(JsonArray(elements).toString()) }
    val map = toStadiumMap(elements, found.lat, found.lon)
    if (opts["debug"] == "true") {
        map.pitches.forEach { println("pitch ${it.ring.size} pts, area %.0f".format(StadiumAnalysis.area(it.ring))) }
        map.outlines.forEach { println("outline ${it.ring.size} pts, area %.0f, ${it.holes.size} hole(s)".format(StadiumAnalysis.area(it.ring))) }
        map.grandstands.forEach { println("grandstand ${it.name} area %.0f".format(StadiumAnalysis.area(it.ring))) }
    }
    val plan = StadiumAnalysis.plan(map, opts["max-rows"]?.toInt() ?: 20)

    val name = opts["display-name"] ?: found.name ?: "Imported Stadium"
    val id = opts["id"] ?: name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    val seats = plan.stands.sumOf { it.rows * it.seatsPerRow }
    val file = VenueFile(
        venue = VenueDto(id, name, plan.stands, ATTRIBUTION),
        events = listOf(
            EventSeed(
                id = "ev-$id", title = "$name Showcase", subtitle = "Exhibition match", dateLabel = "Sat, 12 Jun · 20:00",
                homeTeam = "Home XI", awayTeam = "Away XI",
            ),
        ),
        source = VenueSource(
            url = found.url, license = "ODbL 1.0 (https://www.openstreetmap.org/copyright)",
            fetchedAt = Instant.now().toString(), realCapacity = found.capacity, modelledSeats = seats, notes = plan.notes,
        ),
    )

    val outDir = File(opts["out"] ?: "shared/src/main/resources/venues").apply { mkdirs() }
    val pretty = kotlinx.serialization.json.Json(Wire.json) { prettyPrint = true }
    File(outDir, "$id.json").writeText(pretty.encodeToString(VenueFile.serializer(), file) + "\n")
    val indexFile = File(outDir, "index.json")
    val index = if (indexFile.exists()) Wire.json.decodeFromString<List<String>>(indexFile.readText()) else emptyList()
    indexFile.writeText(pretty.encodeToString((index - id + id).sorted()) + "\n")

    println()
    println("%-28s %-5s %6s %5s %9s %7s".format("Stand", "Side", "Rows", "/row", "Depth m", "Price"))
    plan.stands.forEach {
        println("%-28s %-5s %6d %5d %9.1f %7s".format(it.name.take(28), it.side.name.take(5), it.rows, it.seatsPerRow, it.startDepth, "€${it.price}"))
    }
    plan.notes.forEach { println("• $it") }
    println("• Modelled seats: $seats" + (found.capacity?.let { " (real capacity $it)" } ?: ""))
    println()
    println("Wrote ${File(outDir, "$id.json").path} (event id ev-$id). Edit it to change the event.")
}

// ---------- finding the stadium ----------

private class Found(val name: String?, val lat: Double, val lon: Double, val url: String, val capacity: Int?)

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
        val stadium = surroundings(lat, lon)
            .filter { it.tags()["leisure"] == "stadium" || it.tags()["building"] == "stadium" }
            .sortedByDescending { it.tags()["name"] != null }
            .firstOrNull()
        return stadium?.let { lookup(it.str("type")!!, it["id"]!!.jsonPrimitive.long) }
            ?: Found(null, lat, lon, "https://www.openstreetmap.org/#map=17/$lat/$lon", null)
    }
    val name = opts.getValue("name")
    val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&q=" + URLEncoder.encode(name, Charsets.UTF_8)
    val results = Wire.json.parseToJsonElement(get(url)).jsonArray.map { it.jsonObject }
    val best = results.firstOrNull { it.str("type") == "stadium" } ?: results.firstOrNull()
        ?: error("Nothing called \"$name\" on OpenStreetMap")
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

/** Projects the elements to metres around (lat0, lon0) and sorts them into pitches, stands and outlines. */
internal fun toStadiumMap(elements: List<JsonObject>, lat0: Double, lon0: Double): StadiumMap {
    val kx = 111_320.0 * cos(Math.toRadians(lat0))
    val ky = 110_540.0
    fun proj(o: JsonObject) = P((o["lon"]!!.jsonPrimitive.double - lon0) * kx, (o["lat"]!!.jsonPrimitive.double - lat0) * ky)

    val pitches = ArrayList<Shape>()
    val stands = ArrayList<Shape>()
    val outlines = ArrayList<Shape>()
    for (el in elements) {
        val tags = el.tags()
        val kind = when {
            tags["leisure"] == "pitch" -> "pitch"
            tags["building"] == "grandstand" || tags["building:part"] == "grandstand" -> "grandstand"
            tags["building"] == "stadium" || tags["leisure"] == "stadium" -> "outline"
            else -> continue // roads, flats, shops... the main API returns everything in the box
        }
        fun closed(r: List<P>) = if (r.size > 1 && (r.first() - r.last()).length() < 0.5) r.dropLast(1) else r
        val shapes: List<Shape> = when (el.str("type")) {
            "way" -> listOfNotNull(el["geometry"]?.jsonArray?.map { proj(it.jsonObject) })
                .map { Shape(closed(it), tags["name"]) }
            "relation" -> {
                val members = (el["members"]?.jsonArray ?: emptyList()).map { it.jsonObject }.filter { it["geometry"] != null }
                fun rings(role: String) = stitch(members.filter { it.str("role") == role }.map { m -> m["geometry"]!!.jsonArray.map { proj(it.jsonObject) } })
                    .map(::closed)
                val inners = rings("inner")
                rings("outer").map { outer -> Shape(outer, tags["name"], inners.filter { StadiumAnalysis.contains(outer, it.first()) }) }
            }
            else -> emptyList()
        }
        for (shape in shapes.filter { it.ring.size >= 3 }) {
            when (kind) {
                "pitch" -> pitches += shape
                "grandstand" -> stands += shape
                else -> outlines += shape
            }
        }
    }
    if (pitches.isEmpty()) error("No pitch mapped near the stadium, so it can't be lined up")

    // Keep only what belongs to the bowl around the chosen pitch.
    val pitch = StadiumAnalysis.choosePitch(StadiumMap(pitches, stands, outlines))
    val pc = StadiumAnalysis.centroid(pitch.ring)
    val pitchArea = StadiumAnalysis.area(pitch.ring)
    val outline = outlines
        .filter { StadiumAnalysis.contains(it.ring, pc) && StadiumAnalysis.area(it.ring) > pitchArea * 1.5 }
        // Prefer the stadium building (it may know where the seating starts) over the site boundary.
        .sortedWith(compareByDescending<Shape> { it.holes.isNotEmpty() }.thenBy { StadiumAnalysis.area(it.ring) })
        .firstOrNull()
    val nearStands = stands.filter { (StadiumAnalysis.centroid(it.ring) - pc).length() < 200 }
    return StadiumMap(listOf(pitch), nearStands, listOfNotNull(outline))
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
