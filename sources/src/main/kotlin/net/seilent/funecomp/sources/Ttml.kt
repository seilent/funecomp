package net.seilent.funecomp.sources

import net.seilent.funekit.core.Lrc
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import javax.xml.parsers.SAXParserFactory

internal object Ttml {
    private const val TTM = "http://www.w3.org/ns/ttml#metadata"
    private const val TTP = "http://www.w3.org/ns/ttml#parameter"
    private const val XML = "http://www.w3.org/XML/1998/namespace"
    private val KEYS = listOf("http://lrc.red/lyric-ttml-internal", "http://music.apple.com/lyric-ttml-internal")
    private const val MEDIA = "media"
    private const val BG = "x-bg"
    private val SECONDS = Regex("^[0-9]{1,9}(?:\\.[0-9]+)?$")
    private val WHOLE = Regex("^[0-9]{1,9}$")

    private class Bad(why: String) : SAXException(why)

    fun lines(xml: String, lang: String): List<Lrc.Line> {
        if ("<!DOCTYPE" in xml || "<!ENTITY" in xml) throw Miss("doctype")
        val h = Handler(lang)
        try {
            SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().parse(InputSource(StringReader(xml)), h)
        } catch (e: Bad) {
            throw Miss(e.message ?: "ttml")
        } catch (_: SAXException) {
            throw Miss("xml")
        }
        h.base?.takeIf { it != MEDIA }?.let { throw Miss("time base") }
        if (h.lines.isEmpty()) throw Miss("no lines")
        return h.lines.map { p -> SylText.line(p.begin, p.end, p.main, listOf(Lrc.RoleKind.Background to p.bg) + listOfNotNull(h.ro[p.key]?.let { Lrc.RoleKind.Translit to it }, h.tr[p.key]?.let { Lrc.RoleKind.Translation to it })) }
    }

    fun time(s: String): Long? {
        val parts = s.trim().split(':')
        if (parts.size > 3 || !SECONDS.matches(parts.last()) || parts.dropLast(1).any { !WHOLE.matches(it) }) return null
        val whole = parts.dropLast(1).fold(0L) { a, x -> a * 60 + x.toLong() }
        return whole * 60_000 + BigDecimal(parts.last()).movePointRight(3).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    private class P(val begin: Long, val end: Long?, val key: String?) {
        val main = SylText()
        val bg = SylText()
    }

    private class Span(val at: Int, val begin: Long, val end: Long) {
        val text = StringBuilder()
    }

    private class Handler(private val lang: String) : DefaultHandler() {
        val lines = ArrayList<P>()
        val ro = HashMap<String, SylText>()
        val tr = HashMap<String, SylText>()
        var base: String? = null
        private val stack = ArrayList<String>()
        private val run = StringBuilder()
        private var p: P? = null
        private var target: SylText? = null
        private var span: Span? = null
        private var bgAt = -1
        private var roOn = false
        private var trOn = false
        private var roPicked = false
        private var trPicked = false
        private var textKey: String? = null
        private var textInto: HashMap<String, SylText>? = null

        override fun startElement(uri: String, local: String, qName: String, a: Attributes) {
            val parent = stack.lastOrNull()
            when {
                local == "tt" && stack.isEmpty() -> base = a.getValue(TTP, "timeBase")
                local == "p" && stack.size >= 2 && parent == "div" && stack[stack.size - 2] == "body" && p == null -> {
                    val at = P(time(a, "begin") ?: throw Bad("p time"), time(a, "end"), KEYS.firstNotNullOfOrNull { a.getValue(it, "key") })
                    p = at
                    target = at.main
                }
                local == "transliteration" && parent == "transliterations" -> {
                    roOn = !roPicked && a.getValue(XML, "lang")?.split('-')?.drop(1)?.any { it.equals("Latn", true) } == true
                    if (roOn) roPicked = true
                }
                local == "translation" && parent == "translations" -> {
                    trOn = !trPicked && a.getValue(XML, "lang")?.substringBefore('-')?.equals(lang, true) == true
                    if (trOn) trPicked = true
                }
                local == "text" && target == null && (roOn && parent == "transliteration" || trOn && parent == "translation") -> a.getValue("", "for")?.let { k ->
                    textKey = k
                    textInto = if (parent == "transliteration") ro else tr
                    target = SylText()
                }
                local == "span" && target != null && span == null -> {
                    flush()
                    val at = p
                    if (a.getValue(TTM, "role") == BG && at != null && target === at.main) {
                        bgAt = stack.size
                        target = at.bg
                        at.bg.gap()
                    } else {
                        time(a, "begin")?.let { span = Span(stack.size, it, time(a, "end") ?: -1) }
                    }
                }
            }
            stack += local
        }

        override fun endElement(uri: String, local: String, qName: String) {
            stack.removeAt(stack.size - 1)
            val s = span
            val t = target
            when {
                s != null && stack.size == s.at -> {
                    t?.add(s.text.toString(), s.begin, s.end)
                    span = null
                }
                s != null -> {}
                bgAt == stack.size -> {
                    flush()
                    bgAt = -1
                    target = p?.main
                }
                local == "p" && p != null && stack.size >= 2 && stack.last() == "div" -> {
                    flush()
                    p?.let { lines += it }
                    p = null
                    target = null
                }
                local == "text" && textKey != null && p == null -> {
                    flush()
                    val k = textKey
                    if (k != null && t != null) textInto?.put(k, t)
                    textKey = null
                    textInto = null
                    target = null
                }
                local == "transliteration" -> roOn = false
                local == "translation" -> trOn = false
                else -> flush()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            val s = span
            if (s != null) s.text.appendRange(ch, start, start + length) else if (target != null) run.appendRange(ch, start, start + length)
        }

        private fun flush() {
            if (run.isEmpty()) return
            target?.add(run.toString(), null, -1)
            run.setLength(0)
        }

        private fun time(a: Attributes, name: String): Long? = a.getValue("", name)?.let { Ttml.time(it) ?: throw Bad("$name time") }
    }
}
