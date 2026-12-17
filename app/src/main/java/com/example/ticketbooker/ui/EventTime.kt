package com.example.ticketbooker.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.delay

/** How event times read in the app: in the phone's own time zone, with the zone named. */
object EventTime {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val ZONE = DateTimeFormatter.ofPattern("z", Locale.ENGLISH)

    /** Android has no short English name for some zones and prints "GMT+05:30"; name the common ones. */
    private fun zoneName(t: java.time.ZonedDateTime): String = when (t.zone.id) {
        "Asia/Kolkata", "Asia/Calcutta" -> "IST"
        "Europe/London" -> if (t.offset.totalSeconds == 0) "GMT" else "BST"
        else -> t.format(ZONE)
    }
    private val DAY = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
    private const val HOUR = 60 * 60 * 1000L

    /** "Today · 21:00 IST", "Tomorrow · 18:30 IST" or "Sat, 19 Dec · 20:00 IST". */
    fun label(startsAtMillis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val start = Instant.ofEpochMilli(startsAtMillis).atZone(zone)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate(), start.toLocalDate())
        val day = when (days) {
            0L -> "Today"
            1L -> "Tomorrow"
            else -> start.format(DAY)
        }
        return "$day · ${start.format(TIME)} ${zoneName(start)}"
    }

    /** "Starts in 8h 42m", "Starts in 42m", "Live now", or null when it's more than a day away or over. */
    fun countdown(startsAtMillis: Long, nowMillis: Long): String? {
        val left = startsAtMillis - nowMillis
        return when {
            left <= 0 && -left < 3 * HOUR -> "Live now"
            left <= 0 -> null
            left < HOUR -> "Starts in ${(left + 59_999) / 60_000}m"
            left < 24 * HOUR -> "Starts in ${left / HOUR}h ${(left % HOUR) / 60_000}m"
            else -> null
        }
    }
}

/** The current time, updated every [periodMillis] so countdowns move. */
@Composable
fun rememberNow(periodMillis: Long = 30_000): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(periodMillis); value = System.currentTimeMillis() }
    }
    return now
}
