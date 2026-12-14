package net.seilent.funecomp.sources

import net.seilent.funekit.core.Lrc
import java.text.Normalizer

internal class Miss(val why: String) : Exception(why)

internal class SylText {
    class Syl(val byte: Int, val begin: Long, val end: Long, var joins: Boolean = false)

    private val out = StringBuilder()
    private var size = 0
    private var gap = false
    val syls = ArrayList<Syl>()

    val text: String get() = out.toString()

    val has: Boolean get() = out.isNotEmpty()

    fun gap() {
        gap = true
    }

    fun add(s: String, begin: Long?, end: Long) {
        val t = fold(s)
        val body = t.trim { it <= ' ' }
        if (body.isEmpty()) {
            if (t.isNotEmpty()) gap = true
            return
        }
        val broke = (gap || t.first() <= ' ') && size > 0
        if (broke) {
            out.append(' ')
            size++
        }
        if (begin != null) {
            syls.lastOrNull()?.joins = !broke
            syls += Syl(size, begin, end)
        }
        out.append(body)
        size += body.toByteArray(Charsets.UTF_8).size
        gap = t.last() <= ' '
    }

    fun words(ms: Long): List<Lrc.Word> = syls.map { Lrc.Word(it.byte, (it.begin - ms).toInt(), if (it.end < 0) -1 else (it.end - ms).toInt(), it.joins) }

    private fun fold(s: String): String {
        if (s.none { it in KANGXI }) return s
        return buildString(s.length) { for (c in s) if (c in KANGXI) append(Normalizer.normalize(c.toString(), Normalizer.Form.NFKC)) else append(c) }
    }

    companion object {
        private val KANGXI = '\u2F00'..'\u2FD5'

        fun line(begin: Long, end: Long?, main: SylText, roles: List<Pair<Lrc.RoleKind, SylText>>): Lrc.Line {
            val kept = roles.filter { it.second.has }
            val first = (main.syls + kept.flatMap { it.second.syls }).minOfOrNull { it.begin }
            val ms = if (first != null && first < begin) first else begin
            val last = main.syls.lastOrNull()?.end?.takeIf { it >= 0 }
            val endMs = end ?: last
            return Lrc.Line(ms, main.text, main.words(ms), endMs?.let { (it - ms).toInt() } ?: -1, kept.map { (k, t) -> Lrc.Role(k, t.text, t.words(ms)) })
        }
    }
}
