package com.example.ticketbooker.geometry

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Minimal 3D vector. World space: X = pitch length, Y = up, Z = pitch width. Units are metres. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(dot(this))
    fun normalized(): Vec3 {
        val l = length()
        return if (l < 1e-6f) this else this * (1f / l)
    }
    fun lerp(o: Vec3, t: Float) = this + (o - this) * t

    /** Rotates around the world Y axis by [a] radians. */
    fun rotateY(a: Float): Vec3 {
        val c = cos(a)
        val s = sin(a)
        return Vec3(x * c + z * s, y, -x * s + z * c)
    }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
    }
}
