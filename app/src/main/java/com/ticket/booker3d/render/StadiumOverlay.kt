package com.ticket.booker3d.render

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ticket.booker3d.geometry.BowlGeometry
import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.geometry.Vec3
import com.ticket.booker3d.model.Seat
import com.ticket.booker3d.model.Stand
import com.ticket.booker3d.model.Venue
import kotlin.math.hypot
import kotlin.math.max

/** Booking colors: the 3D seat map, legend and overlays all use these. */
object SceneColors {
    val Available = Color(0xFF22C55E)
    val Held = Color(0xFFF59E0B)
    val Booked = Color(0xFFEF4444)
    val MyHold = Color(0xFFA855F7)
    val Yours = Color(0xFF3B82F6)
    val Selected = Color(0xFFFACC15)
    val SkyTop = Color(0xFF02040A)
    val SkyHorizon = Color(0xFF1A2846)
}

/** 2D layer drawn over the SceneView: stand highlight, price labels and a lens vignette. */
data class OverlayOptions(
    val highlightStandId: String? = null,
    val showPriceLabels: Boolean = false,
    val selectedSeatId: String? = null,
)

/** Sky gradient drawn behind the transparent 3D surface. */
fun DrawScope.drawSky() {
    drawRect(Brush.verticalGradient(listOf(SceneColors.SkyTop, SceneColors.SkyHorizon, Color(0xFF2A3350))))
}

fun DrawScope.drawOverlay(cam: Camera, venue: Venue, options: OverlayOptions, textMeasurer: TextMeasurer) {
    options.highlightStandId?.let { id ->
        venue.stands.firstOrNull { it.id == id }?.let { stand ->
            projectedPolygon(cam, standOutline(stand))?.let { pts ->
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                    close()
                }
                drawPath(path, Color.White.copy(alpha = 0.18f))
                drawPath(path, Color.White, style = Stroke(width = 5f))
            }
        }
    }
    options.selectedSeatId?.let { id ->
        venue.stands.firstNotNullOfOrNull { s -> s.seats.firstOrNull { it.id == id } }?.let { seat ->
            val c = cam.toCamera(seat.position + Vec3(0f, 0.3f, 0f))
            if (c.z > 3f) { // not when the camera sits in that seat
                val o = cam.projectCam(c)
                val r = (0.5f * cam.focal / c.z).coerceAtLeast(10f)
                drawCircle(SceneColors.Selected, r, o, style = Stroke(4f))
            }
        }
    }
    if (options.showPriceLabels) drawPriceLabels(cam, venue, options.highlightStandId, textMeasurer)

    drawRect(
        Brush.radialGradient(
            listOf(Color.Transparent, Color.Black.copy(alpha = 0.4f)),
            center = Offset(size.width / 2, size.height / 2),
            radius = max(size.width, size.height) * 0.75f,
        ),
    )
}

private fun DrawScope.drawPriceLabels(cam: Camera, venue: Venue, highlightId: String?, tm: TextMeasurer) {
    // A ring of blocks has more labels than fit. Where two would overlap and say the same price, one
    // is enough. The highlighted stand goes first, so its own label always shows.
    val drawn = ArrayList<Pair<Rect, Int>>()
    for (stand in venue.stands.sortedByDescending { it.id == highlightId }) {
        val o = cam.project(StadiumGeometry.center(stand) + Vec3(0f, 1.5f, 0f)) ?: continue
        val hl = stand.id == highlightId
        val layout = tm.measure(
            "€${stand.price}",
            TextStyle(color = if (hl) Color(0xFF070B14) else Color(0xFFFFC94D), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold),
        )
        val pad = Offset(16f, 7f)
        val topLeft = o - Offset(layout.size.width / 2f, layout.size.height / 2f)
        val box = Rect(topLeft - pad, Size(layout.size.width + pad.x * 2, layout.size.height + pad.y * 2))
        if (drawn.any { (other, price) -> price == stand.price && other.overlaps(box) }) continue
        drawn += box to stand.price
        drawRoundRect(
            color = if (hl) Color(0xFFFFC94D) else Color(0xE6070B14),
            topLeft = topLeft - pad,
            size = Size(layout.size.width + pad.x * 2, layout.size.height + pad.y * 2),
            cornerRadius = CornerRadius(40f),
        )
        drawText(layout, topLeft = topLeft)
    }
}

// ---------- Geometry helpers ----------

/** The seating area of a stand, at seat-back height, for highlighting and tapping. */
private fun standOutline(s: Stand): List<Vec3> {
    val p = BowlGeometry.local(s)
    val f = BowlGeometry.rowFront(s, 0)
    val b = BowlGeometry.backDepth(s)
    val tf = BowlGeometry.tread(s, 0) + 0.8f
    val tb = BowlGeometry.topTread(s) + 0.8f
    val last = s.rows - 1f
    return listOf(
        p(StadiumGeometry.rowMin(s, 0f), tf, f), p(StadiumGeometry.rowMax(s, 0f), tf, f),
        p(StadiumGeometry.rowMax(s, last), tb, b), p(StadiumGeometry.rowMin(s, last), tb, b),
    )
}

/** Clips a camera-space polygon to the near plane (Sutherland–Hodgman, one plane). */
fun clipNear(poly: List<Vec3>): List<Vec3> {
    val out = ArrayList<Vec3>(poly.size + 2)
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        val aIn = a.z >= NEAR
        val bIn = b.z >= NEAR
        if (aIn) out += a
        if (aIn != bIn) out += a.lerp(b, (NEAR - a.z) / (b.z - a.z))
    }
    return out
}

private fun projectedPolygon(cam: Camera, world: List<Vec3>): List<Offset>? {
    val clipped = clipNear(world.map(cam::toCamera))
    return if (clipped.size < 3) null else clipped.map(cam::projectCam)
}

// ---------- Picking ----------
// The SceneView camera is driven by the same pose and field of view as [Camera], so projecting
// the layout here lines up exactly with what Filament draws.

private fun contains(poly: List<Offset>, p: Offset): Boolean {
    var inside = false
    var j = poly.lastIndex
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[j]
        if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
        j = i
    }
    return inside
}

/** Frontmost stand whose seating area is under [p]. */
fun pickStand(cam: Camera, venue: Venue, p: Offset): Stand? =
    venue.stands
        .filter { s -> projectedPolygon(cam, standOutline(s))?.let { contains(it, p) } == true }
        .minByOrNull { cam.toCamera(StadiumGeometry.center(it)).z }

/** Nearest seat on screen to [p], within a finger-sized radius. */
fun pickSeat(cam: Camera, stand: Stand, p: Offset, minRadiusPx: Float = 36f): Seat? {
    var best: Seat? = null
    var bestDist = Float.MAX_VALUE
    for (seat in stand.seats) {
        val c = cam.toCamera(seat.position + Vec3(0f, 0.2f, 0f))
        if (c.z < NEAR) continue
        val o = cam.projectCam(c)
        val d = hypot(o.x - p.x, o.y - p.y)
        val limit = maxOf(minRadiusPx, 0.5f * cam.focal / c.z)
        if (d < limit && d < bestDist) {
            best = seat
            bestDist = d
        }
    }
    return best
}
