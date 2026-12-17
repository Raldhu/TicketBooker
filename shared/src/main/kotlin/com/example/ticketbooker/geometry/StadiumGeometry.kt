package com.example.ticketbooker.geometry

import com.example.ticketbooker.model.Side
import com.example.ticketbooker.model.Stand
import com.example.ticketbooker.model.StandFrame

/** Layout of the placeholder stadium. Pitch is centred on the origin. */
object StadiumGeometry {
    const val HALF_LENGTH = 52.5f
    const val HALF_WIDTH = 34f
    const val ROW_DEPTH = 0.85f
    const val ROW_RISE = 0.45f
    const val SEAT_SPACING = 0.8f

    /** The frame of a side stand: origin on that side's pitch line. */
    fun frame(side: Side): StandFrame = when (side) {
        Side.SOUTH -> StandFrame(0f, HALF_WIDTH, 0f, 1f)
        Side.NORTH -> StandFrame(0f, -HALF_WIDTH, 0f, -1f)
        Side.EAST -> StandFrame(HALF_LENGTH, 0f, 1f, 0f)
        Side.WEST -> StandFrame(-HALF_LENGTH, 0f, -1f, 0f)
        Side.CORNER -> error("Corner stands carry their own frame")
    }

    fun frame(stand: Stand): StandFrame = stand.frame ?: frame(stand.side)

    /** Maps (distance along the stand, depth behind its front line, height) to world space. */
    fun point(f: StandFrame, along: Float, depth: Float, height: Float): Vec3 =
        Vec3(f.ox + f.uz * along + f.ux * depth, height, f.oz - f.ux * along + f.uz * depth)

    fun point(side: Side, along: Float, depth: Float, height: Float): Vec3 = point(frame(side), along, depth, height)

    /** Unit vector pointing from the pitch towards the stand. */
    fun outward(stand: Stand): Vec3 = frame(stand).let { Vec3(it.ux, 0f, it.uz) }

    fun rowPoint(
        f: StandFrame, startDepth: Float, startHeight: Float, row: Float, along: Float, heightOffset: Float = 0f,
    ): Vec3 = point(f, along, startDepth + row * ROW_DEPTH, startHeight + row * ROW_RISE + heightOffset)

    /** Left end of [row]'s seating (rows may widen, see [Stand.spreadMin]). */
    fun rowMin(s: Stand, row: Float) = s.alongMin + s.spreadMin * row
    fun rowMax(s: Stand, row: Float) = s.alongMax + s.spreadMax * row

    /** Seats in [row]: constant for side stands, more per row for widening corner stands. */
    fun seatsInRow(alongMin: Float, alongMax: Float, spreadMin: Float, spreadMax: Float, seatsPerRow: Int, row: Int): Int =
        if (spreadMin == 0f && spreadMax == 0f) seatsPerRow
        else (((alongMax + spreadMax * row) - (alongMin + spreadMin * row)) / SEAT_SPACING).toInt()

    fun seatsInRow(s: Stand, row: Int) = seatsInRow(s.alongMin, s.alongMax, s.spreadMin, s.spreadMax, s.seatsPerRow, row)

    /** Where [seat] sits along its stand. */
    fun seatAlong(s: Stand, seat: com.example.ticketbooker.model.Seat): Float =
        alongFor(rowMin(s, seat.row.toFloat()), rowMax(s, seat.row.toFloat()), seatsInRow(s, seat.row), seat.number)

    fun alongFor(alongMin: Float, alongMax: Float, seatsPerRow: Int, number: Int): Float =
        alongMin + (number + 0.5f) * (alongMax - alongMin) / seatsPerRow

    fun center(stand: Stand): Vec3 = rowPoint(
        frame(stand), stand.startDepth, stand.startHeight, (stand.rows - 1) / 2f,
        (rowMin(stand, (stand.rows - 1) / 2f) + rowMax(stand, (stand.rows - 1) / 2f)) / 2f,
    )

    /** Sloped seating surface, as a quad. */
    fun surface(s: Stand): List<Vec3> {
        val front = -0.5f
        val back = s.rows - 0.5f
        val h = -0.35f
        return listOf(
            rowPoint(frame(s), s.startDepth, s.startHeight, front, rowMin(s, 0f), h),
            rowPoint(frame(s), s.startDepth, s.startHeight, front, rowMax(s, 0f), h),
            rowPoint(frame(s), s.startDepth, s.startHeight, back, rowMax(s, s.rows - 1f), h),
            rowPoint(frame(s), s.startDepth, s.startHeight, back, rowMin(s, s.rows - 1f), h),
        )
    }

    /** Vertical wall behind the top row, down to the ground. */
    fun backWall(s: Stand): List<Vec3> {
        val top = surface(s)
        val a = top[3]
        val b = top[2]
        return listOf(a, b, Vec3(b.x, 0f, b.z), Vec3(a.x, 0f, a.z))
    }

    /** Fascia below the front row. */
    fun frontWall(s: Stand): List<Vec3> {
        val top = surface(s)
        val a = top[0]
        val b = top[1]
        val drop = if (a.y > 3f) 1.6f else a.y
        return listOf(a, b, Vec3(b.x, b.y - drop, b.z), Vec3(a.x, a.y - drop, a.z))
    }
}
