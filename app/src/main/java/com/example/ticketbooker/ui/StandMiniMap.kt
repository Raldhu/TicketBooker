package com.example.ticketbooker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.ticketbooker.geometry.StadiumGeometry
import com.example.ticketbooker.model.SeatStatus
import com.example.ticketbooker.model.Stand
import com.example.ticketbooker.render.SceneColors
import com.example.ticketbooker.ui.theme.Glass
import com.example.ticketbooker.ui.theme.TextMid

/**
 * Bird's-eye map of the stand being browsed: every seat as a dot in its booking colour, the pitch
 * edge at the bottom, and a frame around the part of the stand on screen. Tap or drag to jump.
 *
 * @param viewCenter along-stand position (metres) at the middle of the screen
 * @param viewHalfWidth half the width of the stand that's on screen (metres)
 * @param mirrored true when the stand's along axis runs right-to-left on screen
 * @param onJump called with the along-stand position (metres) to centre on
 */
@Composable
fun StandMiniMap(
    stand: Stand,
    statuses: Map<String, SeatStatus>,
    viewCenter: Float,
    viewHalfWidth: Float,
    mirrored: Boolean,
    onJump: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Seat positions: along the stand (metres) and row, computed once per stand.
    val layout = remember(stand) {
        val along = FloatArray(stand.seats.size)
        stand.seats.forEachIndexed { i, s -> along[i] = StadiumGeometry.seatAlong(stand, s) }
        val minA = (0 until stand.rows).minOf { StadiumGeometry.rowMin(stand, it.toFloat()) }
        val maxA = (0 until stand.rows).maxOf { StadiumGeometry.rowMax(stand, it.toFloat()) }
        Triple(along, minA, maxA)
    }
    val (seatAlong, minA, maxA) = layout
    val span = (maxA - minA).coerceAtLeast(1f)
    val jump by rememberUpdatedState(onJump)
    val flip by rememberUpdatedState(mirrored)

    fun toAlong(x: Float, width: Float): Float {
        val f = (x / width).coerceIn(0f, 1f)
        return minA + (if (flip) 1f - f else f) * span
    }

    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Glass)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text("YOU ARE HERE", style = MaterialTheme.typography.labelSmall, color = TextMid)
        Canvas(
            Modifier.width(170.dp).height(64.dp).padding(top = 4.dp)
                .pointerInput(stand.id) { detectTapGestures { jump(toAlong(it.x, size.width.toFloat())) } }
                .pointerInput(stand.id) {
                    detectDragGestures { change, _ -> jump(toAlong(change.position.x, size.width.toFloat())) }
                },
        ) {
            val pitchH = 5.dp.toPx()
            val seatsH = size.height - pitchH - 3.dp.toPx()
            fun x(along: Float): Float {
                val f = (along - minA) / span
                return (if (mirrored) 1f - f else f) * size.width
            }
            // Front row at the bottom, next to the pitch, like looking down from behind the stand.
            fun y(row: Int): Float = seatsH * (1f - (row + 0.5f) / stand.rows)

            // Pitch edge.
            drawRoundRect(
                Color(0xFF2F8F3E), topLeft = Offset(0f, size.height - pitchH), size = Size(size.width, pitchH),
                cornerRadius = CornerRadius(pitchH / 2f),
            )

            // Seats, grouped by colour so each colour is one draw call.
            val dot = (minOf(size.width / (span / StadiumGeometry.SEAT_SPACING), seatsH / stand.rows) * 0.9f).coerceIn(1f, 6f)
            val byColor = HashMap<Color, ArrayList<Offset>>()
            stand.seats.forEachIndexed { i, s ->
                val c = when (statuses[s.id] ?: SeatStatus.AVAILABLE) {
                    SeatStatus.AVAILABLE -> SceneColors.Available
                    SeatStatus.HELD -> SceneColors.Held
                    SeatStatus.BOOKED -> SceneColors.Booked
                    SeatStatus.MY_HOLD -> SceneColors.MyHold
                    SeatStatus.YOURS -> SceneColors.Yours
                }
                byColor.getOrPut(c) { ArrayList() } += Offset(x(seatAlong[i]), y(s.row))
            }
            // Others' seats dimmed so the free ones and your own stand out.
            for ((c, pts) in byColor) {
                val alpha = if (c == SceneColors.Booked || c == SceneColors.Held) 0.55f else 1f
                drawPoints(pts, PointMode.Points, c.copy(alpha = alpha), strokeWidth = dot, cap = StrokeCap.Square)
            }

            // The part of the stand on screen.
            val l = x(viewCenter - viewHalfWidth)
            val r = x(viewCenter + viewHalfWidth)
            val left = minOf(l, r).coerceIn(0f, size.width)
            val right = maxOf(l, r).coerceIn(0f, size.width)
            drawRoundRect(
                Color.White.copy(alpha = 0.12f), topLeft = Offset(left, 0f), size = Size(right - left, seatsH),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )
            drawRoundRect(
                Color.White, topLeft = Offset(left, 0f), size = Size(right - left, seatsH),
                cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}
