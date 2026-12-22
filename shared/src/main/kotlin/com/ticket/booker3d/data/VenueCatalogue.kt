package com.ticket.booker3d.data

import com.ticket.booker3d.api.Wire

/**
 * Loads the venue files listed in venues/index.json. A file with mistakes is reported and left
 * out; it never stops the others from loading.
 */
object VenueCatalogue {

    const val INDEX = "index.json"

    /**
     * One report per listed venue, in index order. [read] returns a file's text by name, or null
     * if there is no such file. [takenVenueIds] and [takenEventIds] are used by built-in venues.
     */
    fun load(
        takenVenueIds: Set<String>,
        takenEventIds: Set<String>,
        buildModel: Boolean = false,
        read: (fileName: String) -> String?,
    ): List<VenueReport> {
        val ids = try {
            read(INDEX)?.let { Wire.json.decodeFromString<List<String>>(it) }.orEmpty()
        } catch (e: Exception) {
            return listOf(failed(INDEX, "Must be a list of venue ids like [\"wembley\", \"salt-lake\"]. No imported venue can load until it's fixed"))
        }
        val venueIds = takenVenueIds.toMutableSet()
        val eventIds = takenEventIds.toMutableSet()
        return ids.map { id ->
            val report = try {
                read("$id.json")?.let { VenueCheck.check(id, it, buildModel) }
                    ?: failed(id, "Listed in $INDEX, but there is no $id.json")
            } catch (e: Exception) {
                failed(id, "Can't be read: ${e.message ?: e::class.simpleName}")
            }
            if (!report.ok) return@map report
            val events = report.file!!.events.map { it.id }
            val clashes = buildList {
                if (id in venueIds) add("Another venue already uses the id \"$id\"")
                events.filter { it in eventIds }.forEach { add("Another venue already has an event with the id \"$it\"") }
            }
            if (clashes.isNotEmpty()) return@map VenueReport(id, report.file, null, clashes, report.warnings)
            venueIds += id
            eventIds += events
            report
        }
    }

    private fun failed(id: String, error: String) = VenueReport(id, null, null, listOf(error), emptyList())
}
