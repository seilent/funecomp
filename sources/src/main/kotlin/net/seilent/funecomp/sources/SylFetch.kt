package net.seilent.funecomp.sources

import net.seilent.funekit.artist.Api
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpDenied
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.HttpTooBig
import net.seilent.funekit.artist.HttpUnread
import net.seilent.funekit.artist.J
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.artist.LyricStore
import net.seilent.funekit.artist.RateLimiter
import net.seilent.funekit.core.Digest
import net.seilent.funekit.core.Host
import net.seilent.funekit.core.Lrc
import net.seilent.funekit.core.hex2
import net.seilent.funekit.core.write
import java.io.IOException
import kotlin.random.Random

internal class SylFetch(
    private val id: String,
    private val part: String,
    http: Http,
    version: String,
    private val line: (List<Lrc.Line>) -> String,
    private val fit: (String) -> String?,
    private val lang: () -> String,
    private val clock: () -> Long,
    sleep: (Long) -> Unit,
    mono: () -> Long,
    random: Random,
    unread: Boolean,
    private val log: (String) -> Unit,
) {
    private val agent = "funecomp/$version (https://github.com/seilent/funecomp)"

    private val limiter = RateLimiter(INTERVAL_MS, mono)

    private val api = Api(http, agent, limiter, sleep, tries = TRIES, jitter = { random.nextDouble() * JITTER }, unread = unread)

    private val hand = Api(http, agent, limiter, sleep, tries = HAND_TRIES, jitter = { random.nextDouble() * JITTER }, unread = unread)

    fun language(): String = lang()

    fun get(store: LyricStore, name: String, lookup: () -> List<Lrc.Line>): Lrclib.Found? {
        val head = "$RULE $part tr=${lang()}"
        val hit = "$name.lrc"
        val miss = "$name.miss"
        store.read(hit)?.takeIf { it.startsWith("$head\n") }?.let {
            log("$id $name cached")
            return Lrclib.Found(it.substring(head.length + 1), true)
        }
        store.read(miss)?.let { m ->
            val lines = m.lines()
            if (lines.getOrNull(1) == "$RULE $part" && clock() - (lines[0].trim().toLongOrNull() ?: 0) in 0 until Lrclib.MISS_MS) return null
        }
        val text = try {
            convert(name, lookup())
        } catch (e: Miss) {
            log("$id $name miss ${e.why}")
            null
        }
        if (text == null) {
            store.delete(hit)
            store.save(miss, "${clock()}\n$RULE $part")
        } else {
            store.save(hit, "$head\n$text")
            store.delete(miss)
        }
        return text?.let { Lrclib.Found(it, true) }
    }

    fun convert(name: String, lines: List<Lrc.Line>): String {
        val w = Lrc.write(lines) ?: line(lines).also { log("$id $name line form") }
        val t = if (w.toByteArray(Charsets.UTF_8).size <= Lrc.CAP) w else fit(w) ?: throw Miss("over cap")
        val b = t.toByteArray(Charsets.UTF_8)
        val p = Lrc.parse(b)
        if (p.have != Lrc.Have.Synced) throw Miss("not synced")
        log("$id $name level ${Lrc.level(p.lines)} ${b.size}")
        return t
    }

    fun body(step: String, url: String, run: HttpRun?, once: Boolean = false): String? {
        val r = try {
            (if (once) hand else api).download(url, MAX_BODY, run) { _, _ -> false }
        } catch (e: HttpTooBig) {
            throw Miss("$step over ${e.maxBytes} bytes")
        } catch (e: HttpUnread) {
            throw e
        } catch (_: HttpDenied) {
            throw IOException("$id denied")
        } catch (e: IOException) {
            val m = e.message?.takeIf { url in it } ?: throw e
            throw IOException(CODE.find(m)?.let { "$id http ${it.groupValues[1]}" } ?: if (m.startsWith("busy") || m.startsWith("retry")) "$id busy" else "$id ${m.substringBefore(':')}")
        }
        log("$id $step ${r?.code ?: "none"}${r?.let { " md5 ${Host.sys.digest(Digest.MD5, it.body).joinToString("") { b -> b.hex2() }}" } ?: ""}")
        return r?.body?.decodeToString()?.removePrefix("\uFEFF")
    }

    fun json(step: String, url: String, run: HttpRun?, once: Boolean = false): J? = body(step, url, run, once)?.let {
        try {
            J.parse(it)
        } catch (_: IllegalArgumentException) {
            throw IOException("$id $step bad json")
        }
    }

    companion object {
        private const val RULE = "rule=1"
        private const val INTERVAL_MS = 1500L
        private const val JITTER = 0.3
        private const val TRIES = 4
        private const val HAND_TRIES = 1
        private const val MAX_BODY = 1 shl 20
        private val CODE = Regex("^http ([0-9]+):")
    }
}
