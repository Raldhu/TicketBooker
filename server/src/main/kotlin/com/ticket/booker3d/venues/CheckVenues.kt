package com.ticket.booker3d.venues

import com.ticket.booker3d.data.DemoData
import com.ticket.booker3d.data.VenueCatalogue
import com.ticket.booker3d.data.VenueCheck
import com.ticket.booker3d.data.VenueReport
import java.io.File
import kotlin.system.exitProcess

/**
 * Checks every venue file, or only the venues named in [args], and explains any mistakes.
 * Exit code 0 if all are fine, 1 if any would be skipped by the server.
 */
fun main(args: Array<String>) {
    var dir = File("shared/src/main/resources/venues")
    val wanted = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        if (args[i] == "--dir" && i + 1 < args.size) dir = File(args[++i])
        else if (args[i].startsWith("-")) { println("Usage: check-venues.sh [--dir <folder>] [venue id ...]"); exitProcess(2) }
        else wanted += args[i].removeSuffix(".json")
        i++
    }
    if (!dir.isDirectory) { println("No such folder: $dir"); exitProcess(1) }
    val reports = checkFolder(dir).filter { wanted.isEmpty() || it.id in wanted || it.id == VenueCatalogue.INDEX }
    reports.forEach(::show)
    val unknown = wanted - reports.map { it.id }.toSet()
    unknown.forEach { println("✗ $it\n    There is no $it.json in $dir") }

    val bad = reports.count { !it.ok } + unknown.size
    println()
    if (bad == 0) println("All good: ${reports.size} venue(s) checked.")
    else println("$bad of ${reports.size + unknown.size} have mistakes. The server leaves those out until they're fixed; the others keep working.")
    exitProcess(if (bad == 0) 0 else 1)
}

/** The listed venues, checked as the server loads them, then any files that aren't listed. */
internal fun checkFolder(dir: File): List<VenueReport> {
    val listed = VenueCatalogue.load(DemoData.builtInVenueIds, DemoData.builtInEventIds, buildModel = true) { name ->
        File(dir, name).takeIf { it.isFile }?.readText()
    }
    val known = listed.map { it.id }.toSet()
    val extra = dir.listFiles { f -> f.extension == "json" && f.name != VenueCatalogue.INDEX && f.nameWithoutExtension !in known }.orEmpty().sorted()
    return listed + extra.map { f ->
        val r = VenueCheck.check(f.nameWithoutExtension, f.readText(), buildModel = true)
        VenueReport(r.id, r.file, r.venue, r.errors, r.warnings + "Not listed in ${VenueCatalogue.INDEX}, so the app won't show it")
    }
}

private fun show(r: VenueReport) {
    val venue = r.venue
    println(
        if (r.ok && venue != null) "✓ ${r.id}: ${venue.name}, ${venue.stands.size} stands, ${venue.stands.sumOf { it.seats.size }} seats, ${r.file!!.events.size} event(s)"
        else "✗ ${r.id}",
    )
    r.errors.forEach { println("    $it") }
    r.warnings.forEach { println("    (warning) $it") }
}
