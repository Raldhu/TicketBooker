package com.example.ticketbooker.data

import com.example.ticketbooker.api.StandDto
import com.example.ticketbooker.model.Side

/**
 * Where the team dugouts go, and the raised main stand that keeps them out of the front rows' view.
 *
 * The dugouts sit on the main side (the long side whose lower tier costs most) between the
 * touchline and the advertising boards. That side's stands are lifted so a front-row spectator's
 * eyes are [CLEARANCE] metres above the dugout roofs, like the raised first row of a real main stand.
 */
object Dugouts {
    /** Metres behind the touchline. */
    const val FRONT = 1.6f
    const val BACK = 3.0f
    /** Roof height at the back. */
    const val HEIGHT = 2.2f
    /** How far above the dugout roofs a front-row spectator's eyes should be. */
    const val CLEARANCE = 2.3f
    /** Eye height above a seat's position (as in the seat view camera). */
    private const val EYE = 1.2f

    fun mainSide(stands: List<StandDto>): Side? =
        stands.filter { (it.side == Side.NORTH || it.side == Side.SOUTH) && it.tier == 0 }.maxByOrNull { it.price }?.side

    /** Raises every tier on the main side by the same amount, if its first row is too low. */
    fun liftMainSide(stands: List<StandDto>): List<StandDto> {
        val side = mainSide(stands) ?: return stands
        val lower = stands.first { it.side == side && it.tier == 0 }
        val lift = (HEIGHT + CLEARANCE - EYE - lower.startHeight).coerceAtLeast(0f)
        if (lift == 0f) return stands
        return stands.map { if (it.side == side) it.copy(startHeight = it.startHeight + lift) else it }
    }
}
