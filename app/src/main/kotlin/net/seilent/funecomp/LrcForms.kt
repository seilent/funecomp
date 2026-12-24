package net.seilent.funecomp

import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.core.Lrc
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

internal object LrcForms {
    enum class Caps(val bytes: Int, val z: Int?, val store: Boolean) {
        Doc(Proto.lrcDocMaxBytes - SRC_LINE, Proto.lrcDocMaxZ, true),
        Put(Proto.lrcMaxBytes, null, true),
        Cap(Lrc.CAP, null, false),
    }

    class Form(val step: String, val text: String, val bytes: ByteArray, val z: ByteArray?, val level: Int, val cut: Boolean, val fits: Boolean)

    private const val SRC_LINE = "[funeos:netease]\n".length
    private const val LEVEL = 6
    private const val CHUNK = 8192
    private val STEPS = listOf("whole", "tr", "ro", "bg", "words")
    private val DROPS = listOf(emptyList(), listOf("[tr:]"), listOf("[tr:]", "[ro:]"), listOf("[tr:]", "[ro:]", "[bg:]"), listOf("[tr:]", "[ro:]", "[bg:]"))
    private const val STAMP = "[0-9]{1,4}:[0-5]?[0-9](?:[.:][0-9]{1,3})?"
    private val LEAD = Regex("^[ \\t]*(?:\\[$STAMP\\][ \\t]*)+")
    private val WORD = Regex("(?<![\\x00-\\x20])[\\x00-\\x20]*+(?:(?:<$STAMP>|\\[$STAMP\\])[\\x00-\\x20]*+)+")

    fun forms(text: String, caps: Caps): Sequence<Form> = sequence {
        var last: String? = null
        for (i in STEPS.indices) {
            val t = step(text, i)
            if (t == last) continue
            last = t
            yield(form(STEPS[i], t, caps))
        }
    }

    fun first(text: String, caps: Caps): Form? = forms(text, caps).firstOrNull { it.fits }

    fun level(caps: Caps): (Lrclib.Found) -> Int = { f -> first(f.text, caps)?.level ?: -1 }

    private fun form(step: String, text: String, caps: Caps): Form {
        val b = text.toByteArray(Charsets.UTF_8)
        val p = Lrc.parse(b)
        val cut = caps.store && p.cut
        val sized = b.size <= caps.bytes && !cut
        val z = if (sized && caps.z != null) deflate(b) else null
        return Form(step, text, b, z, Lrc.level(p.lines), p.cut, sized && (caps.z == null || z != null && z.size <= caps.z))
    }

    private fun step(text: String, i: Int): String {
        val drop = DROPS[i]
        val kept = if (drop.isEmpty()) text else text.split('\n').filterNot { l -> l.trimStart(' ', '\t').let { t -> drop.any { t.startsWith(it) } } }.joinToString("\n")
        return if (STEPS[i] == "words") kept.split('\n').joinToString("\n") { bare(it) } else kept
    }

    private fun bare(line: String): String {
        val lead = LEAD.find(line) ?: return line
        val head = line.substring(0, lead.range.last + 1)
        val body = line.substring(lead.range.last + 1)
        val out = WORD.replace(body) { m -> if (m.range.first == 0 || m.range.last == body.length - 1 || m.value.none { it <= ' ' }) "" else " " }
        return if (out.startsWith('[') && !head.last().isWhitespace()) "$head $out" else head + out
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(LEVEL)
        try {
            d.setInput(b)
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(CHUNK)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally {
            d.end()
        }
    }
}
