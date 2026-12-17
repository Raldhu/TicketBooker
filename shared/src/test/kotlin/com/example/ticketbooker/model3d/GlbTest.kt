package com.example.ticketbooker.model3d

import com.example.ticketbooker.data.DemoData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Structural checks on generated .glb files: header, chunks, accessors, index ranges. */
class GlbTest {

    private class Parsed(val json: JsonObject, val bin: ByteBuffer)

    private fun parse(bytes: ByteArray): Parsed {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("magic", 0x46546C67, b.int)
        assertEquals("version", 2, b.int)
        assertEquals("length", bytes.size, b.int)
        val jsonLen = b.int
        assertEquals("JSON chunk", 0x4E4F534A, b.int)
        assertEquals(0, jsonLen % 4)
        val json = Json.parseToJsonElement(String(bytes, b.position(), jsonLen, Charsets.UTF_8).trimEnd()).jsonObject
        b.position(b.position() + jsonLen)
        val binLen = b.int
        assertEquals("BIN chunk", 0x004E4942, b.int)
        val bin = ByteBuffer.wrap(bytes, b.position(), binLen).slice().order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(bytes.size, b.position() + binLen)
        return Parsed(json, bin)
    }

    private fun validate(p: Parsed) {
        val accessors = p.json["accessors"]!!.jsonArray
        val views = p.json["bufferViews"]!!.jsonArray
        val binLen = p.json["buffers"]!!.jsonArray[0].jsonObject["byteLength"]!!.jsonPrimitive.int
        assertEquals(p.bin.capacity(), binLen)
        for (view in views) {
            val o = view.jsonObject
            val end = o["byteOffset"]!!.jsonPrimitive.int + o["byteLength"]!!.jsonPrimitive.int
            assertTrue("view inside buffer", end <= binLen)
        }
        val materials = p.json["materials"]!!.jsonArray.size
        for (mesh in p.json["meshes"]!!.jsonArray) for (prim in mesh.jsonObject["primitives"]!!.jsonArray) {
            val po = prim.jsonObject
            val posCount = accessors[po["attributes"]!!.jsonObject["POSITION"]!!.jsonPrimitive.int].jsonObject["count"]!!.jsonPrimitive.int
            val idx = accessors[po["indices"]!!.jsonPrimitive.int].jsonObject
            val idxCount = idx["count"]!!.jsonPrimitive.int
            assertEquals("triangles", 0, idxCount % 3)
            assertTrue(po["material"]!!.jsonPrimitive.int < materials)
            val view = views[idx["bufferView"]!!.jsonPrimitive.int].jsonObject
            val off = view["byteOffset"]!!.jsonPrimitive.int
            for (i in 0 until idxCount) {
                val v = p.bin.getInt(off + i * 4)
                assertTrue("index $v < $posCount", v in 0 until posCount)
            }
        }
    }

    @Test
    fun stadiumModelIsValid_andHasANodePerStand() {
        val venue = DemoData.demoVenue
        val bytes = StadiumModelBuilder.build(venue)
        val p = parse(bytes)
        validate(p)
        val names = p.json["nodes"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        venue.stands.forEach { assertTrue("node for ${it.id}", "stand:${it.id}" in names) }
        assertTrue(listOf("pitch", "roof:corners", "corners", "masts", "goals").all { it in names })
        venue.stands.filter { it.tier == 1 }.forEach { assertTrue("roof:${it.id}" in names) }
        // Handy for inspecting in a glTF viewer.
        File("build/stadium-preview.glb").apply { parentFile.mkdirs(); writeBytes(bytes) }
        println("stadium.glb: ${bytes.size / 1024} KB")
    }

    @Test
    fun seatModelIsValid_withOneShellPerSeat() {
        val stand = DemoData.demoVenue.stands.first()
        val bytes = SeatModelBuilder.build(stand) { SeatLook.Status(if (it.number % 2 == 0) 0x22C55E else 0xEF4444) }
        val p = parse(bytes)
        validate(p)
        val accessors = p.json["accessors"]!!.jsonArray
        val vertices = p.json["meshes"]!!.jsonArray.flatMap { it.jsonObject["primitives"]!!.jsonArray }.sumOf {
            accessors[it.jsonObject["attributes"]!!.jsonObject["POSITION"]!!.jsonPrimitive.int].jsonObject["count"]!!.jsonPrimitive.int
        }
        assertEquals("5 faces x 4 vertices per seat", stand.seats.size * 20, vertices)
        assertEquals("one shared material: colours are per vertex", 1, p.json["materials"]!!.jsonArray.size)
        println("seats.glb (${stand.id}): ${bytes.size / 1024} KB")
    }

    @Test
    fun importedVenuesLoad_andBuildValidModels() {
        val imported = DemoData.venues.filter { it.id != DemoData.demoVenue.id }
        assertTrue("bundled imported venues", imported.isNotEmpty())
        for (venue in imported) {
            assertTrue(venue.attribution!!.contains("OpenStreetMap"))
            assertTrue(DemoData.events.any { it.venue.id == venue.id })
            validate(parse(StadiumModelBuilder.build(venue)))
            println("${venue.id}: ${venue.stands.size} stands, ${venue.stands.sumOf { it.seats.size }} seats")
        }
    }
}

class SeatModelDetailTest {
    private val stand = com.example.ticketbooker.data.DemoData.demoVenue.stands.first()

    private fun json(glb: ByteArray): String {
        val len = java.nio.ByteBuffer.wrap(glb, 12, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        return String(glb, 20, len)
    }

    @Test
    fun oneDrawCallPerBlock_whateverTheColours_andDetailCostsMore() {
        val seats = stand.seats.take(40)
        var i = 0
        val people = { _: com.example.ticketbooker.model.Seat -> SeatLook.Person(0x100000L * (i++ % 9), 0xC68642, i) }
        val simple = SeatModelBuilder.build(stand, seats, detailed = false, look = people)
        val detailed = SeatModelBuilder.build(stand, seats, detailed = true, look = people)
        for (glb in listOf(simple, detailed)) {
            val j = json(glb)
            assertTrue("vertex colours", j.contains("COLOR_0"))
            assertEquals("one primitive", 1, Regex("\"mode\"").findAll(j).count())
        }
        assertTrue("detailed is richer", detailed.size > simple.size * 4)
    }
}
