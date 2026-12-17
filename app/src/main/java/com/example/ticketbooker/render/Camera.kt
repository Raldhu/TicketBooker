package com.example.ticketbooker.render

import androidx.compose.ui.geometry.Offset
import com.example.ticketbooker.geometry.StadiumGeometry
import com.example.ticketbooker.geometry.Vec3
import com.example.ticketbooker.model.Seat
import com.example.ticketbooker.geometry.BowlGeometry
import com.example.ticketbooker.model.Stand
import com.example.ticketbooker.model.Venue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

const val NEAR = 0.3f
const val FOV_DEG = 55f
private val TAN_HALF_V = tan(Math.toRadians(FOV_DEG / 2.0)).toFloat()

data class CameraPose(val eye: Vec3, val target: Vec3) {
    companion object {
        /** Interpolates between poses, lifting the eye in an arc so fly-ins feel cinematic. */
        /**
         * Moves like a camera on a crane: the point looked at glides from one target to the other while
         * the distance, compass direction and tilt around it change steadily. No hop and no swinging
         * view direction, so the picture never bobs up and down on the way.
         */
        fun blend(a: CameraPose, b: CameraPose, t: Float): CameraPose {
            val target = a.target.lerp(b.target, t)
            val oa = a.eye - a.target
            val ob = b.eye - b.target
            val da = oa.length().coerceAtLeast(1e-3f)
            val db = ob.length().coerceAtLeast(1e-3f)
            // Distance in log space, so a big zoom (overview to a seat) feels even all the way.
            val dist = kotlin.math.exp(kotlin.math.ln(da) + (kotlin.math.ln(db) - kotlin.math.ln(da)) * t)
            val pitchA = kotlin.math.asin((oa.y / da).coerceIn(-1f, 1f))
            val pitchB = kotlin.math.asin((ob.y / db).coerceIn(-1f, 1f))
            val yawA = kotlin.math.atan2(oa.x, oa.z)
            var dYaw = kotlin.math.atan2(ob.x, ob.z) - yawA
            while (dYaw > PI) dYaw -= (2 * PI).toFloat()
            while (dYaw < -PI) dYaw += (2 * PI).toFloat()
            val pitch = pitchA + (pitchB - pitchA) * t
            val yaw = yawA + dYaw * t
            val offset = Vec3(cos(pitch) * sin(yaw), sin(pitch), cos(pitch) * cos(yaw)) * dist
            return CameraPose(target + offset, target)
        }
    }
}

/** Pinhole perspective camera that projects world points onto a canvas of [width] by [height]. */
class Camera(val pose: CameraPose, val width: Float, val height: Float) {
    private val eye = pose.eye
    private val f = (pose.target - pose.eye).normalized()
    private val r: Vec3
    private val u: Vec3
    val focal = (height / 2f) / TAN_HALF_V

    init {
        val upHint = if (abs(f dot Vec3.UP) > 0.999f) Vec3(0f, 0f, -1f) else Vec3.UP
        r = (f cross upHint).normalized()
        u = r cross f
    }

    /** World to camera space: x right, y up, z forward (depth). */
    fun toCamera(p: Vec3): Vec3 {
        val d = p - eye
        return Vec3(d dot r, d dot u, d dot f)
    }

    fun projectCam(c: Vec3) = Offset(width / 2f + c.x / c.z * focal, height / 2f - c.y / c.z * focal)

    fun project(p: Vec3): Offset? {
        val c = toCamera(p)
        return if (c.z < NEAR) null else projectCam(c)
    }
}

/** Camera poses for each step of the flow. */
object CameraRig {
    private fun fitDistance(halfExtent: Float, aspect: Float): Float =
        halfExtent / min(TAN_HALF_V, TAN_HALF_V * aspect)

    /** How far the bowl reaches from the centre: pitch half-size plus the deepest stand behind it. */
    fun venueExtent(venue: Venue): Float = venue.stands.maxOfOrNull { s ->
        when {
            BowlGeometry.isLong(s.side) -> StadiumGeometry.HALF_WIDTH + BowlGeometry.backDepth(s)
            BowlGeometry.isEnd(s.side) -> StadiumGeometry.HALF_LENGTH + BowlGeometry.backDepth(s)
            else -> 0f // corners sit inside the bowl the sides already span
        }
    } ?: StadiumGeometry.HALF_LENGTH

    /** Fit tuned on the demo stadium (extent 79.5 m -> 74), scaled for bigger or smaller bowls. */
    fun overview(aspect: Float, yaw: Float, zoom: Float, extent: Float = 79.5f): CameraPose {
        val dist = fitDistance(74f * extent / 79.5f, aspect) / zoom
        val elev = Math.toRadians(64.0).toFloat()
        // In portrait, turn the pitch so its long axis runs up the screen.
        val y = (if (aspect < 1f) PI.toFloat() / 2f else 0f) + yaw
        val eye = Vec3(cos(elev) * sin(y) * dist, sin(elev) * dist, cos(elev) * cos(y) * dist)
        return CameraPose(eye, Vec3.ZERO)
    }

    /** How far the stand view can slide from the stand's middle, each way (metres along the stand). */
    fun standSlideLimit(stand: Stand): Float {
        val mid = (stand.rows - 1) / 2f
        return ((StadiumGeometry.rowMax(stand, mid) - StadiumGeometry.rowMin(stand, mid)) / 2f - 6f).coerceAtLeast(0f)
    }

    /** Unit vector along the stand (the direction [slide] moves the camera). */
    fun standAlong(stand: Stand): Vec3 = StadiumGeometry.frame(stand).let { Vec3(it.uz, 0f, -it.ux) }

    fun stand(stand: Stand, aspect: Float, yaw: Float, zoom: Float, slide: Float = 0f): CameraPose {
        val c = StadiumGeometry.center(stand) + standAlong(stand) * slide
        val halfWidth = (stand.alongMax - stand.alongMin) / 2f * 1.08f
        val dist = fitDistance(halfWidth, aspect).coerceIn(30f, 62f) / zoom
        val elev = Math.toRadians(32.0).toFloat()
        val back = StadiumGeometry.outward(stand) * -1f
        val offset = (back * (cos(elev) * dist) + Vec3.UP * (sin(elev) * dist)).rotateY(yaw)
        return CameraPose(c + offset, c)
    }

    fun seat(seat: Seat, lookYaw: Float, lookPitch: Float): CameraPose {
        val eye = seat.position + Vec3(0f, 1.2f, 0f)
        val toPitch = Vec3(0f, 0f, 0f) - eye
        val dir = toPitch.rotateY(lookYaw) + Vec3.UP * (lookPitch * toPitch.length())
        return CameraPose(eye, eye + dir)
    }
}
