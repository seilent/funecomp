package net.seilent.funecomp.ui

import kotlin.math.max

object CoverBlur {
    fun boxPass(p: IntArray, off: Int, n: Int, step: Int, r: Int, tmp: IntArray) {
        for (i in 0 until n) tmp[i] = p[off + i * step]
        val w = 2 * r + 1
        var s0 = 0
        var s1 = 0
        var s2 = 0
        for (i in -r..r) {
            val v = tmp[i.coerceIn(0, n - 1)]
            s0 += v shr 16 and 0xFF
            s1 += v shr 8 and 0xFF
            s2 += v and 0xFF
        }
        for (i in 0 until n) {
            p[off + i * step] = (s0 + w / 2) / w shl 16 or ((s1 + w / 2) / w shl 8) or ((s2 + w / 2) / w)
            val a = tmp[(i + r + 1).coerceIn(0, n - 1)]
            val b = tmp[(i - r).coerceIn(0, n - 1)]
            s0 += (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
            s1 += (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
            s2 += (a and 0xFF) - (b and 0xFF)
        }
    }

    fun blur(px: IntArray, w: Int, h: Int, r: Int) = blur(px, w, h, intArrayOf(r, r, r))

    fun blur(px: IntArray, w: Int, h: Int, radii: IntArray) {
        val tmp = IntArray(max(w, h))
        for (r in radii) {
            if (r <= 0) continue
            for (y in 0 until h) boxPass(px, y * w, w, 1, r, tmp)
            for (x in 0 until w) boxPass(px, x, h, w, r, tmp)
        }
    }
}
