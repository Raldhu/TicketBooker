package com.example.ticketbooker.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Rolling dates for the demo catalogue.
 *
 * Each event series repeats every [Series.everyDays] days at [Series.time]. The listed date is the
 * next one that hasn't started yet, so events are always 0 to 2-3 days ahead; once a date passes,
 * the next one takes its place. Every date is its own event, with its own ID
 * (`<series>-<yyyyMMdd>`) and therefore its own empty seat map, so seats sold for a past date
 * don't stay sold. Computed from the clock, so nothing needs storing and restarts agree.
 */
object EventSchedule {

    data class Series(val id: String, val everyDays: Int, val time: LocalTime)

    data class Occurrence(val id: String, val seriesId: String, val startsAtMillis: Long, val label: String)

    /** All dates count from here, so every server and phone picks the same ones. */
    private val ANCHOR: LocalDate = LocalDate.of(2026, 1, 1)
    private val ID_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val LABEL = DateTimeFormatter.ofPattern("EEE, d MMM · HH:mm", Locale.ENGLISH)

    /** How long after kick-off a ticket counts as used up. */
    const val EVENT_LENGTH_MILLIS = 3 * 60 * 60 * 1000L

    var zone: ZoneId = ZoneId.systemDefault()

    /** The next date of [series] that starts after [nowMillis]. */
    fun next(series: Series, nowMillis: Long): Occurrence {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val sinceAnchor = ChronoUnit.DAYS.between(ANCHOR, today)
        var date = ANCHOR.plusDays(Math.floorDiv(sinceAnchor, series.everyDays.toLong()) * series.everyDays)
        while (startOf(series, date) <= nowMillis) date = date.plusDays(series.everyDays.toLong())
        return occurrence(series, date)
    }

    /** The date of an occurrence ID such as `ev-clasico-20261219`, or null if it isn't one. */
    fun parse(id: String, series: (String) -> Series?): Occurrence? {
        val cut = id.lastIndexOf('-')
        if (cut < 0) return null
        val s = series(id.substring(0, cut)) ?: return null
        val date = runCatching { LocalDate.parse(id.substring(cut + 1), ID_DATE) }.getOrNull() ?: return null
        return occurrence(s, date)
    }

    fun isOver(startsAtMillis: Long, nowMillis: Long): Boolean =
        startsAtMillis > 0 && nowMillis >= startsAtMillis + EVENT_LENGTH_MILLIS

    private fun startOf(series: Series, date: LocalDate): Long =
        date.atTime(series.time).atZone(zone).toInstant().toEpochMilli()

    private fun occurrence(series: Series, date: LocalDate): Occurrence {
        val start = startOf(series, date)
        return Occurrence(
            id = "${series.id}-${date.format(ID_DATE)}",
            seriesId = series.id,
            startsAtMillis = start,
            label = Instant.ofEpochMilli(start).atZone(zone).format(LABEL),
        )
    }
}
