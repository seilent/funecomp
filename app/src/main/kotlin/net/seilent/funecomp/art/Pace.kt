package net.seilent.funecomp.art

import net.seilent.funecomp.proto.gen.Proto

class Pace(private val gapMs: Long = Proto.imgRefetchGapMs.toLong()) {
    private var lastAt: Long? = null
    private var lastLen = 0L
    private var step = 0

    fun ended(at: Long, len: Long) {
        lastAt = at
        lastLen = len
    }

    fun next(stretch: Boolean): Long? {
        val last = lastAt ?: return null
        return last + if (stretch) maxOf(gapMs, lastLen) else gapMs
    }

    fun backoff(): Long = Proto.backoffMs[minOf(step++, Proto.backoffMs.size - 1)]

    fun reset() {
        step = 0
    }
}
