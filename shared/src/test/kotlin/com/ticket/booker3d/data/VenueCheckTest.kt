package com.ticket.booker3d.data

import com.ticket.booker3d.payments.PaymentResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VenueCheckTest {

    private fun stand(id: String = "east", name: String = "East Stand", side: String = "EAST", extra: String = "", rows: String = "\"rows\": 10,") =
        """{"id": "$id", "name": "$name", "side": "$side", "tier": 0, "alongMin": -20, "alongMax": 20, $rows
            "seatsPerRow": 50, "startDepth": 6, "startHeight": 0.8, "price": 40 $extra}"""

    private fun event(id: String = "ev-test", extra: String = "") = """{"id": "$id", "title": "Test Match", "subtitle": "Friendly" $extra}"""

    private fun venue(id: String = "test", stands: String = stand(), events: String = event()) =
        """{"venue": {"id": "$id", "name": "Test Ground", "stands": [$stands]},
            "events": [$events],
            "source": {"url": "u", "license": "l", "fetchedAt": "f", "modelledSeats": 500}}"""

    private fun errors(text: String) = VenueCheck.check("test", text, buildModel = true).also { assertEquals(it.errors.isEmpty(), it.ok) }.errors

    private fun assertError(expected: String, text: String) {
        val errors = errors(text)
        assertTrue("wanted \"$expected\" in $errors", errors.any { expected in it })
    }

    private fun load(vararg files: Pair<String, String?>, index: String = files.joinToString(prefix = "[", postfix = "]") { "\"${it.first}\"" }) =
        VenueCatalogue.load(setOf("demo-stadium"), setOf("ev-clasico")) { name ->
            if (name == VenueCatalogue.INDEX) index else files.toMap()[name.removeSuffix(".json")]
        }

    @Test
    fun goodVenue_passes() {
        val report = VenueCheck.check("test", venue(), buildModel = true)
        assertEquals(emptyList<String>(), report.errors)
        assertEquals(emptyList<String>(), report.warnings)
        assertEquals(500, report.venue!!.stands.sumOf { it.seats.size })
    }

    @Test
    fun bundledVenues_allPass() = assertEquals(emptyList<String>(), DemoData.skippedVenues.flatMap { it.errors })

    @Test
    fun mistakesInTheFile_areExplained() {
        assertError("Not valid JSON near line", venue().dropLast(15))
        assertError("Stand \"East Stand\": rows is missing", venue(stands = stand(rows = "")))
        assertError("rows must be a whole number, but is \"ten\"", venue(stands = stand(rows = "\"rows\": \"ten\",")))
        assertError("side must be one of NORTH, SOUTH, EAST, WEST, CORNER, but is \"LEFT\"", venue(stands = stand(side = "LEFT")))
        assertError("rows must be between 1 and 100, but is 0", venue(stands = stand(rows = "\"rows\": 0,")))
        assertError("rows must be between 1 and 100, but is 2000000", venue(stands = stand(rows = "\"rows\": 2000000,")))
        assertError("has no stands", venue(stands = ""))
        assertError("needs a frame", venue(stands = stand(side = "CORNER")))
        assertError("share the id \"east\"", venue(stands = stand() + "," + stand(name = "West Stand", side = "WEST")))
        assertError("they must match", venue(id = "other"))
        assertError("time must be 24-hour like \"20:00\", but is \"8pm\"", venue(events = event(extra = ", \"time\": \"8pm\"")))
        assertError("everyDays must be between 1 and 365, but is 0", venue(events = event(extra = ", \"everyDays\": 0")))
        assertError("File: venue is missing", "{}")
        assertError("must be { ... }", "[]")
    }

    @Test
    fun allMistakesAreReportedAtOnce() {
        val bad = venue(stands = stand(rows = "") + "," + stand(id = "w", name = "West Stand", side = "LEFT"))
        assertEquals(2, errors(bad).size)
    }

    @Test
    fun misspelledSettingsAndStackedStands_areWarnings() {
        val text = venue(
            stands = stand() + "," + stand(id = "copy", name = "Copied Stand"),
            events = event(extra = ", \"evryDays\": 7"),
        )
        val report = VenueCheck.check("test", text)
        assertTrue(report.ok)
        assertTrue(report.warnings.any { "evryDays" in it })
        assertTrue(report.warnings.any { "same place" in it })
    }

    @Test
    fun oneBadVenue_doesNotStopTheOthers() {
        val reports = load(
            "broken" to "{ oops",
            "missing" to null,
            "bad-time" to venue("bad-time", events = event("ev-b", ", \"time\": \"8pm\"")),
            "good" to venue("good", events = event("ev-g")),
        )
        assertEquals(listOf("broken", "missing", "bad-time", "good"), reports.map { it.id })
        assertEquals(listOf("good"), reports.filter { it.ok }.map { it.id })
    }

    @Test
    fun clashesWithOtherVenues_areRefused_andTheFirstWins() {
        val reports = load(
            "a" to venue("a", events = event("ev-a")),
            "b" to venue("b", events = event("ev-a")),
            "c" to venue("c", events = event("ev-clasico")),
            "demo-stadium" to venue("demo-stadium", events = event("ev-d")),
        )
        assertEquals(listOf("a"), reports.filter { it.ok }.map { it.id })
    }

    @Test
    fun brokenIndex_isReportedInsteadOfThrown() {
        val report = load(index = "[\"a\"").single()
        assertEquals(VenueCatalogue.INDEX, report.id)
        assertTrue(!report.ok)
    }

    /** A venue can be left out after a restart while someone still has its seats on hold. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun seatsOfAnUnavailableVenue_cannotBeBoughtForNothing() = runTest {
        val hold = Hold("H-1", "ev-gone-20261224", listOf("east-R1-S1"), "alice", 60_000)
        val payment = com.ticket.booker3d.payments.PaymentIntent(
            id = "pay-1", holdId = "H-1", eventId = hold.eventId, userId = "alice", amount = 0, seatIds = hold.seatIds, createdAtMillis = 0,
        )
        val store = object : BookingStore by NoBookingStore {
            override fun load() = NoBookingStore.load().copy(holds = listOf(hold), payments = listOf(payment))
        }
        val api = FakeBookingApi(backgroundScope, clock = { 0 }, latencyMillis = 0, simulateCrowd = false, store = store)
        assertEquals(hold, api.activeHold(hold.eventId, "alice"))
        assertNull(api.startPayment("H-1"))
        assertEquals(PaymentResult.HoldExpired, api.pay("pay-1", "tok_test_approve_visa_4242"))
        assertTrue(api.tickets("alice").isEmpty())
    }
}
