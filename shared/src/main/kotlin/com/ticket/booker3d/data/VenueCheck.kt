package com.ticket.booker3d.data

import com.ticket.booker3d.api.RingStandDto
import com.ticket.booker3d.api.StandDto
import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.api.VenueFile
import com.ticket.booker3d.api.Wire
import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_DEPTH
import com.ticket.booker3d.model.Field
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Sport
import com.ticket.booker3d.model.Venue
import com.ticket.booker3d.model3d.StadiumModelBuilder
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.hypot

/** What checking one venue file found. It is safe to serve only if [ok]. */
class VenueReport(
    val id: String,
    val file: VenueFile?,
    /** The finished venue, corner stands included. Null if there are [errors]. */
    val venue: Venue?,
    /** Mistakes that would break the server or sell the wrong seats. The venue is skipped. */
    val errors: List<String>,
    /** Things that look odd but work. */
    val warnings: List<String>,
) {
    val ok get() = errors.isEmpty() && file != null && venue != null
}

/**
 * Checks a venue file (venues/<id>.json) and explains every mistake in plain words.
 *
 * The server and scripts/check-venues.sh use the same rules, so a file that passes the check is a
 * file the server will load.
 */
object VenueCheck {
    private const val MAX_ROWS = 100
    private const val MAX_SEATS_PER_ROW = 500
    /** Every seat is an object in the phone's memory and a shape in the 3D view. */
    private const val MAX_SEATS = 100_000
    private const val MANY_SEATS = 30_000
    private const val MAX_DISTANCE = 250f

    private val VENUE_ID = Regex("[a-z0-9]+(-[a-z0-9]+)*")
    /** Stand and event IDs become part of seat IDs and web addresses. */
    private val SAFE_ID = Regex("[A-Za-z0-9_-]+")

    /**
     * Checks [text], the contents of `<id>.json`. With [buildModel] it also builds the 3D model,
     * which takes a moment longer.
     */
    fun check(id: String, text: String, buildModel: Boolean = false): VenueReport {
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        fun report(file: VenueFile? = null, venue: Venue? = null) =
            VenueReport(id, file, venue.takeIf { errors.isEmpty() }, errors, warnings)

        val json = try {
            Wire.json.parseToJsonElement(text)
        } catch (e: Exception) {
            errors += notJson(text, e)
            return report()
        }
        ShapeCheck(errors, warnings).check(json, VenueFile.serializer().descriptor, "File")
        if (errors.isNotEmpty()) return report()

        val file = try {
            Wire.json.decodeFromJsonElement(VenueFile.serializer(), json)
        } catch (e: Exception) {
            errors += "Can't be read: ${e.message?.lineSequence()?.first()}"
            return report()
        }
        checkVenue(id, file, errors, warnings)
        checkEvents(file, errors, warnings)
        if (errors.isNotEmpty()) return report(file)

        // Last, do for real what the server does, in case the rules above missed something.
        val venue = try {
            VenueBuilder.buildComplete(file.venue).also { v ->
                val seats = v.stands.flatMap { it.seats }
                if (seats.distinctBy { it.id }.size != seats.size) errors += "Two seats have the same ID; give the stands clearly different ids"
                if (seats.size > MAX_SEATS) errors += "${seats.size} seats is too many for a phone (the limit is $MAX_SEATS); use fewer rows"
                else if (seats.size > MANY_SEATS) warnings += "${seats.size} seats may be slow on a phone; try it on a real one"
                if (buildModel && errors.isEmpty()) StadiumModelBuilder.build(v)
            }
        } catch (e: Exception) {
            errors += "The stadium can't be built: ${e.message ?: e::class.simpleName}"
            null
        }
        return report(file, venue)
    }

    private fun notJson(text: String, e: Exception): String {
        val message = e.message.orEmpty().lineSequence().first()
        val offset = Regex("offset (\\d+)").find(message)?.groupValues?.get(1)?.toIntOrNull()
        val where = offset?.let { " near line ${text.take(it).count { c -> c == '\n' } + 1}" }.orEmpty()
        return "Not valid JSON$where (often a missing comma, quote or bracket): ${message.substringAfter(": ")}"
    }

    private fun label(s: StandDto) = "Stand \"${s.name.ifBlank { s.id }}\""

    private fun checkVenue(id: String, file: VenueFile, errors: MutableList<String>, warnings: MutableList<String>) {
        val v = file.venue
        if (!VENUE_ID.matches(v.id)) errors += "Venue: id must use only a-z, 0-9 and hyphens (like \"salt-lake\"), but is \"${v.id}\""
        else if (v.id != id) errors += "Venue: id is \"${v.id}\" but the file is called $id.json; they must match"
        if (v.name.isBlank()) errors += "Venue: name is empty"
        if (v.stands.isEmpty() && v.ring.isEmpty()) errors += "Venue: has no stands"
        checkField(v, errors)

        for ((standId, same) in (v.stands.map { it.id to it.name } + v.ring.map { it.id to it.name }).groupBy { it.first }) {
            if (same.size > 1) errors += "Stands ${same.joinToString(" and ") { "\"${it.second}\"" }} share the id \"$standId\"; each needs its own, or their seats get mixed up"
        }
        val before = errors.size
        v.stands.forEach { checkStand(it, errors, warnings) }
        v.ring.forEach { checkRingStand(it, errors) }
        if (errors.size == before) {
            checkOverlaps(v.stands, warnings)
            checkRingOverlaps(v.ring, warnings)
        }
    }

    private fun checkField(v: VenueDto, errors: MutableList<String>) {
        val f = v.field
        when (f.sport) {
            Sport.FOOTBALL -> {
                if (f.copy(pitchDegrees = 0f) != Field()) errors += "Venue, field: a football pitch is always 105 x 68 m; leave eastWest and northSouth out"
                if (v.ring.isNotEmpty()) errors += "Venue: ring is for cricket grounds; set the field's sport to CRICKET, or use stands"
            }
            Sport.CRICKET -> {
                for ((name, size) in listOf("eastWest" to f.eastWest, "northSouth" to f.northSouth)) {
                    if (size !in 90f..200f) errors += "Venue, field: $name must be between 90 and 200 metres for cricket, but is $size"
                }
                v.stands.filter { it.side != Side.CORNER }.forEach {
                    errors += "${label(it)}: ${it.side} stands follow a football pitch; on a cricket ground describe it under ring, with fromDegrees and toDegrees"
                }
            }
        }
    }

    private fun checkRingStand(s: RingStandDto, errors: MutableList<String>) {
        val who = "Ring \"${s.name.ifBlank { s.id }}\""
        fun range(name: String, value: Number, min: Number, max: Number) {
            if (value.toDouble() < min.toDouble() || value.toDouble() > max.toDouble()) errors += "$who: $name must be between $min and $max, but is $value"
        }
        if (!SAFE_ID.matches(s.id)) errors += "$who: id must use only letters, digits, - and _, but is \"${s.id}\""
        if (s.name.isBlank()) errors += "$who: name is empty"
        range("tier", s.tier, 0, 1)
        range("fromDegrees", s.fromDegrees, 0, 360)
        range("toDegrees", s.toDegrees, 0, 360)
        range("rows", s.rows, 1, MAX_ROWS)
        range("startDepth", s.startDepth, 3, MAX_DISTANCE) // the boards and sight screens need the first 3 m
        range("startHeight", s.startHeight, 0, 100)
        range("price", s.price, 1, 1_000_000)
        range("blocks", s.blocks, 0, 40)
        val span = RingStands.span(s)
        if (span < 5f) errors += "$who: is only %.1f degrees wide; it needs at least 5".format(span)
        else if (s.blocks > 0 && span / s.blocks < 5f) errors += "$who: ${s.blocks} blocks is too many for %.0f degrees".format(span)
        else if (s.blocks > 0 && span / s.blocks > 45f) errors += "$who: needs more blocks to follow the curve (or 0 to let the app choose)"
    }

    private fun checkRingOverlaps(ring: List<RingStandDto>, warnings: MutableList<String>) {
        for ((i, a) in ring.withIndex()) for (b in ring.drop(i + 1)) {
            if (a.tier != b.tier) continue
            fun starts(x: RingStandDto, y: RingStandDto) = ((x.fromDegrees - y.fromDegrees) % 360f + 360f) % 360f < RingStands.span(y) - 0.5f
            val depth = minOf(a.startDepth + a.rows * ROW_DEPTH, b.startDepth + b.rows * ROW_DEPTH) - maxOf(a.startDepth, b.startDepth)
            if (depth > 0.1f && (starts(a, b) || starts(b, a))) warnings += "Ring \"${a.name}\" and \"${b.name}\" overlap: check their fromDegrees and toDegrees"
        }
    }

    private fun checkStand(s: StandDto, errors: MutableList<String>, warnings: MutableList<String>) {
        val who = label(s)
        fun range(name: String, value: Number, min: Number, max: Number) {
            if (value.toDouble() < min.toDouble() || value.toDouble() > max.toDouble()) errors += "$who: $name must be between $min and $max, but is $value"
        }
        if (!SAFE_ID.matches(s.id)) errors += "$who: id must use only letters, digits, - and _, but is \"${s.id}\""
        if (s.name.isBlank()) errors += "$who: name is empty"
        range("tier", s.tier, 0, 1)
        range("rows", s.rows, 1, MAX_ROWS)
        range("seatsPerRow", s.seatsPerRow, 1, MAX_SEATS_PER_ROW)
        range("startDepth", s.startDepth, 0, MAX_DISTANCE)
        range("startHeight", s.startHeight, 0, 100)
        range("price", s.price, 1, 1_000_000)
        range("alongMin", s.alongMin, -MAX_DISTANCE, MAX_DISTANCE)
        range("alongMax", s.alongMax, -MAX_DISTANCE, MAX_DISTANCE)

        val width = s.alongMax - s.alongMin
        if (width <= 0f) {
            errors += "$who: alongMax (${s.alongMax}) must be greater than alongMin (${s.alongMin})"
        } else if (s.rows in 1..MAX_ROWS && s.seatsPerRow in 1..MAX_SEATS_PER_ROW) {
            val lastRow = StadiumGeometry.seatsInRow(s.alongMin, s.alongMax, s.spreadMin, s.spreadMax, s.seatsPerRow, s.rows - 1)
            if (lastRow < 1) errors += "$who: spreadMin and spreadMax squeeze the back row down to no seats"
            if (lastRow > MAX_SEATS_PER_ROW * 2) errors += "$who: spreadMin and spreadMax make the back row $lastRow seats long"
            val spacing = width / s.seatsPerRow
            if (spacing < 0.4f) warnings += "$who: seats are only %.2f m apart, so they will overlap".format(spacing)
        }
        val f = s.frame
        if (s.side == Side.CORNER && f == null) errors += "$who: a CORNER stand needs a frame (its position). Or leave corners out: they are added automatically"
        if (f != null && abs(hypot(f.ux, f.uz) - 1f) > 0.01f) errors += "$who, frame: ux and uz must be a direction of length 1, but their length is %.2f".format(hypot(f.ux, f.uz))
    }

    /** Two stands of one tier in the same place: usually a copied stand whose side wasn't changed. */
    private fun checkOverlaps(stands: List<StandDto>, warnings: MutableList<String>) {
        val placed = stands.filter { it.side != Side.CORNER && it.frame == null }
        for ((i, a) in placed.withIndex()) for (b in placed.drop(i + 1)) {
            if (a.side != b.side || a.tier != b.tier) continue
            val along = minOf(a.alongMax, b.alongMax) - maxOf(a.alongMin, b.alongMin)
            val depth = minOf(a.startDepth + a.rows * ROW_DEPTH, b.startDepth + b.rows * ROW_DEPTH) - maxOf(a.startDepth, b.startDepth)
            if (along > 0.1f && depth > 0.1f) warnings += "${label(a)} and ${label(b)} are in the same place on the ${a.side} side"
        }
    }

    private fun checkEvents(file: VenueFile, errors: MutableList<String>, warnings: MutableList<String>) {
        if (file.events.isEmpty()) warnings += "No events, so the app has nothing to show for this venue"
        for ((eventId, same) in file.events.groupBy { it.id }) {
            if (same.size > 1) errors += "${same.size} events share the id \"$eventId\"; each needs its own"
        }
        for (e in file.events) {
            val who = "Event \"${e.title.ifBlank { e.id }}\""
            if (!SAFE_ID.matches(e.id)) errors += "$who: id must use only letters, digits, - and _, but is \"${e.id}\""
            if (e.title.isBlank()) errors += "$who: title is empty"
            if (e.everyDays !in 1..365) errors += "$who: everyDays must be between 1 and 365, but is ${e.everyDays}"
            if (runCatching { LocalTime.parse(e.time) }.isFailure) errors += "$who: time must be 24-hour like \"20:00\", but is \"${e.time}\""
        }
    }
}

/**
 * Compares JSON with what a class expects and reports every missing or mistyped field at once
 * (the JSON library itself stops at the first one, with a message meant for programmers).
 */
@OptIn(ExperimentalSerializationApi::class)
private class ShapeCheck(private val errors: MutableList<String>, private val warnings: MutableList<String>) {

    fun check(el: JsonElement, type: SerialDescriptor, where: String) {
        val obj = el as? JsonObject ?: run { errors += "$where: must be { ... }, but is ${show(el)}"; return }
        for (i in 0 until type.elementsCount) {
            val name = type.getElementName(i)
            val value = obj[name]
            if (value == null) {
                if (!type.isElementOptional(i)) errors += "$where: $name is missing"
            } else {
                field(value, type.getElementDescriptor(i), where, name)
            }
        }
        val known = type.elementNames.toSet()
        (obj.keys - known).forEach { warnings += "$where: \"$it\" isn't a known setting and is ignored (misspelled?)" }
    }

    private fun field(el: JsonElement, type: SerialDescriptor, where: String, name: String) {
        fun wrong(expected: String) { errors += "$where: $name must be $expected, but is ${show(el)}" }
        if (el is JsonNull) { if (!type.isNullable) wrong("filled in"); return }
        val value = el as? JsonPrimitive
        when (type.kind) {
            StructureKind.CLASS -> check(el, type, if (where == "File") name.replaceFirstChar(Char::uppercase) else "$where, $name")
            StructureKind.LIST -> {
                val items = el as? JsonArray ?: return wrong("a list [ ... ]")
                val itemType = type.getElementDescriptor(0)
                items.forEachIndexed { i, item ->
                    if (itemType.kind == StructureKind.CLASS) check(item, itemType, itemLabel(name, i, item))
                    else field(item, itemType, where, "$name, item ${i + 1}")
                }
            }
            SerialKind.ENUM -> if (value == null || value.content !in type.elementNames) wrong("one of ${type.elementNames.joinToString()}")
            PrimitiveKind.INT -> if (value?.content?.toIntOrNull() == null) wrong("a whole number")
            PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> if (value?.content?.toFloatOrNull()?.isFinite() != true) wrong("a number")
            PrimitiveKind.STRING -> if (value?.isString != true) wrong("text in quotes")
            else -> Unit // anything else is left to the decoder
        }
    }

    /** `Stand "East Stand"` if it has a name, else `Stand 3`. */
    private fun itemLabel(list: String, index: Int, item: JsonElement): String {
        val kind = list.removeSuffix("s").replaceFirstChar(Char::uppercase)
        val name = (item as? JsonObject)?.let { o -> listOf("name", "title", "id").firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content } }
        return if (name.isNullOrBlank()) "$kind ${index + 1}" else "$kind \"$name\""
    }

    private fun show(el: JsonElement) = when (el) {
        is JsonNull -> "null"
        is JsonPrimitive -> if (el.isString) "\"${el.content}\"" else el.content
        is JsonArray -> "a list"
        is JsonObject -> "{ ... }"
    }
}
