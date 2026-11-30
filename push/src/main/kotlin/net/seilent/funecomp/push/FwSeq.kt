package net.seilent.funecomp.push

class DeviceSeq(val seq: Long, val suffixed: Boolean)

object FwSeq {
    private const val MAX = 4294967295L
    private const val OLD = 4005L
    private const val NUMBER = "(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})(?:\\.([1-9][0-9]{0,2}))?"
    private val VERSION = Regex("v$NUMBER")
    private val NONE = DeviceSeq(0, false)

    private fun number(m: MatchResult): Long {
        val b = m.groupValues[1].toLong() * 1_000_000 + m.groupValues[2].toLong() * 1000 + m.groupValues[3].toLong()
        val hotfix = m.groupValues[4]
        val seq = when {
            hotfix.isNotEmpty() -> if (b > OLD || (b == OLD && hotfix == "1")) b * 1000 + hotfix.toLong() else 0
            b > OLD -> b * 1000
            else -> b
        }
        return if (seq > MAX) 0 else seq
    }

    fun seq(version: String): Long = VERSION.matchEntire(version)?.let { number(it) } ?: 0

    fun device(version: String?): DeviceSeq {
        val v = version ?: return NONE
        val head = v.substringBefore('-')
        val seq = seq(head)
        return if (seq == 0L) NONE else DeviceSeq(seq, head.length != v.length)
    }
}
