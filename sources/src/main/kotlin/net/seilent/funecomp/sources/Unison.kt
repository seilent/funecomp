package net.seilent.funecomp.sources

import net.seilent.funekit.artist.Api
import net.seilent.funekit.artist.FileStore
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.HttpUnread
import net.seilent.funekit.artist.J
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.artist.LyricMatch
import net.seilent.funekit.artist.LyricStore
import net.seilent.funekit.core.Lrc
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.random.Random

class Unison(
    dir: File,
    http: Http,
    version: String,
    private val enabled: () -> Boolean,
    line: (List<Lrc.Line>) -> String,
    fit: (String) -> String?,
    lang: () -> String = { Locale.getDefault().toLanguageTag().substringBefore('-') },
    clock: () -> Long = { System.currentTimeMillis() },
    sleep: (Long) -> Unit = { Thread.sleep(it) },
    mono: () -> Long = { System.nanoTime() / 1_000_000 },
    random: Random = Random.Default,
    log: (String) -> Unit = {},
) {
    private val files = FileStore(dir)

    private val fetch = SylFetch(LyricSet.UNISON, LOOKUP, http, version, line, fit, lang, clock, sleep, mono, random, true, log)

    @Synchronized
    fun get(q: Lrclib.Query, store: LyricStore = files, run: HttpRun?, once: Boolean = false): Lrclib.Found? {
        if (!enabled()) return null
        val d = q.durationMs ?: return null
        return fetch.get(store, "${q.key}.un") { lookup(q, d, run, once) }
    }

    private fun lookup(q: Lrclib.Query, durationMs: Long, run: HttpRun?, once: Boolean): List<Lrc.Line> {
        val data = answer(q.track, q.artist, durationMs, run, false, once) ?: throw Miss("404")
        if (data["confidence"].str == LOW) throw Miss("confidence low")
        if (!LyricMatch.title(data["song"].str, q.track) || !LyricMatch.artistIn(data["artist"].str, q.artist)) throw Miss("no match")
        return Ttml.lines(data["lyrics"].str ?: throw Miss("no lyrics"), fetch.language())
    }

    fun hit(title: String, artist: String, durationMs: Long, run: HttpRun?): LyricSet.Hit? = try {
        answer(title, artist, durationMs, run, true, true)?.let { data -> LyricSet.Hit(data["song"].str ?: "", data["artist"].str ?: "", null, fetch.convert("hand", Ttml.lines(data["lyrics"].str ?: throw Miss("no lyrics"), fetch.language()))) }
    } catch (_: Miss) {
        null
    }

    private fun answer(title: String, artist: String, durationMs: Long, run: HttpRun?, hand: Boolean, once: Boolean): J? {
        val j = try {
            fetch.json(if (hand) "hand lyrics" else "lyrics", "$BASE/lyrics?song=${Api.enc(title)}&artist=${Api.enc(artist)}&duration=${LyricMatch.seconds(durationMs)}", run, once) ?: if (hand) throw IOException("unison lyrics none") else throw Miss("none")
        } catch (e: HttpUnread) {
            if (e.code == NOT_FOUND) return null
            throw IOException("unison http ${e.code}")
        }
        if (j["success"].bool != true) throw Miss("no success")
        val data = j["data"]
        if (data["format"].str != TTML) throw Miss("format")
        return data
    }

    companion object {
        const val LOOKUP = "unison=1"
        private const val BASE = "https://unison.boidu.dev"
        private const val NOT_FOUND = 404
        private const val LOW = "low"
        private const val TTML = "ttml"
    }
}
