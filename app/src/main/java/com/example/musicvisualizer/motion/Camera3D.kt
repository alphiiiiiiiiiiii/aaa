package com.example.musicvisualizer.motion

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.cos
import kotlin.math.sin

/**
 * 3D level 1: flat layers placed in depth + a moving camera (parallax, dolly, orbit), and simple wireframe
 * meshes. Coordinates: x right, y down, z into the screen; z = 0 is the screen plane at distance [focal].
 */
class Camera3D(var focal: Float = 1200f) {
    var camX = 0f; var camY = 0f; var camZ = 0f
    /** Camera turn left/right and up/down, degrees. */
    var yaw = 0f; var pitch = 0f
    var cx = 0f; var cy = 0f // screen centre


    /** Projects a world point into screen space: out = (x, y, scale). Returns false when behind the camera. */
    fun project(x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        var px = x - camX; var py = y - camY; var pz = z - camZ + focal
        val ya = Math.toRadians(yaw.toDouble()); val pa = Math.toRadians(pitch.toDouble())
        val x1 = (px * cos(ya) - pz * sin(ya)).toFloat(); val z1 = (px * sin(ya) + pz * cos(ya)).toFloat()
        val y2 = (py * cos(pa) - z1 * sin(pa)).toFloat(); val z2 = (py * sin(pa) + z1 * cos(pa)).toFloat()
        px = x1; py = y2; pz = z2
        if (pz < 10f) return false
        val s = focal / pz
        out[0] = cx + px * s; out[1] = cy + py * s; out[2] = s
        return true
    }

    /** Draws a flat layer at depth [z]: inside [draw], use normal 2D coordinates centred on (0, 0). */
    inline fun layer(c: Canvas, x: Float, y: Float, z: Float, draw: () -> Unit) {
        val o = FloatArray(3)
        if (!project(x, y, z, o)) return
        c.save(); c.translate(o[0], o[1]); c.scale(o[2], o[2]); draw(); c.restore()
    }

    /** A wireframe mesh: vertices (x,y,z triples, model space) and edges (index pairs). */
    class Mesh(val verts: FloatArray, val edges: IntArray)

    private val a = FloatArray(3); private val b = FloatArray(3)
    private val w = FloatArray(6)

    /** Draws [m] at (x, y, z) with rotation (rx, ry, rz degrees) and [scale]. */
    fun drawMesh(c: Canvas, m: Mesh, x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float, scale: Float, p: Paint) {
        var e = 0
        while (e < m.edges.size) {
            transform(m, m.edges[e], rx, ry, rz, scale, w, 0)
            transform(m, m.edges[e + 1], rx, ry, rz, scale, w, 3)
            if (project(x + w[0], y + w[1], z + w[2], a) && project(x + w[3], y + w[4], z + w[5], b)) c.drawLine(a[0], a[1], b[0], b[1], p)
            e += 2
        }
    }

    private fun transform(m: Mesh, i: Int, rx: Float, ry: Float, rz: Float, s: Float, o: FloatArray, at: Int) {
        var x = m.verts[i * 3] * s; var y = m.verts[i * 3 + 1] * s; var z = m.verts[i * 3 + 2] * s
        val ax = Math.toRadians(rx.toDouble()); val ay = Math.toRadians(ry.toDouble()); val az = Math.toRadians(rz.toDouble())
        var t = (y * cos(ax) - z * sin(ax)).toFloat(); z = (y * sin(ax) + z * cos(ax)).toFloat(); y = t
        t = (x * cos(ay) + z * sin(ay)).toFloat(); z = (-x * sin(ay) + z * cos(ay)).toFloat(); x = t
        t = (x * cos(az) - y * sin(az)).toFloat(); y = (x * sin(az) + y * cos(az)).toFloat(); x = t
        o[at] = x; o[at + 1] = y; o[at + 2] = z
    }

    companion object {
        /** A simple "needle": long double cone (like a compass needle) with rings, unit size. */
        fun needle(): Mesh {
            val v = ArrayList<Float>(); val e = ArrayList<Int>()
            fun vert(x: Float, y: Float, z: Float): Int { v.add(x); v.add(y); v.add(z); return v.size / 3 - 1 }
            val top = vert(0f, -1f, 0f); val bot = vert(0f, 1f, 0f)
            val n = 8
            val ring = IntArray(n) { val a = it * 2 * Math.PI / n; vert((0.12 * cos(a)).toFloat(), 0f, (0.12 * sin(a)).toFloat()) }
            for (i in 0 until n) { e += listOf(ring[i], ring[(i + 1) % n], ring[i], top, ring[i], bot) }
            return Mesh(v.toFloatArray(), e.toIntArray())
        }

        /** A cube of size 2 centred on the origin. */
        fun cube(): Mesh {
            val v = floatArrayOf(-1f,-1f,-1f, 1f,-1f,-1f, 1f,1f,-1f, -1f,1f,-1f, -1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,1f,1f)
            val e = intArrayOf(0,1, 1,2, 2,3, 3,0, 4,5, 5,6, 6,7, 7,4, 0,4, 1,5, 2,6, 3,7)
            return Mesh(v, e)
        }
    }
}
