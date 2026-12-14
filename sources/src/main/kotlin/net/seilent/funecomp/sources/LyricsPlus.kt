package net.seilent.funecomp.sources

import net.seilent.funekit.artist.Api
import net.seilent.funekit.artist.FileStore
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.artist.LyricMatch
import net.seilent.funekit.artist.LyricStore
import net.seilent.funekit.core.Lrc
import java.io.File
import java.util.Locale
import kotlin.math.roundToLong
import kotlin.random.Random

class LyricsPlus(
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

    private val fetch = SylFetch(LyricSet.LYRICSPLUS, LOOKUP, http, version, line, fit, lang, clock, sleep, mono, random, false, log)

    @Synchronized
    fun get(q: Lrclib.Query, store: LyricStore = files, run: HttpRun?, once: Boolean = false): Lrclib.Found? {
        if (!enabled()) return null
        val d = q.durationMs ?: return null
        return fetch.get(store, "${q.key}${q.isrc?.let { ".$it" } ?: ""}.lp") { lookup(q, d, run, once) }
    }

    private fun lookup(q: Lrclib.Query, durationMs: Long, run: HttpRun?, once: Boolean): List<Lrc.Line> {
        val j = fetch.json("get", url(q.track, q.artist, durationMs, q.isrc), run, once) ?: throw Miss("none")
        val meta = j["processingTime"]["selectedSongMetadata"]
        val seconds = meta["duration"].double
        if (seconds == null || !LyricMatch.title(meta["title"].str, q.track) || !LyricMatch.duration(seconds, durationMs) || !LyricMatch.artistIn(meta["artist"].str, q.artist)) throw Miss("no match")
        return LyricsPlusJson.lines(j)
    }

    fun hit(title: String, artist: String, durationMs: Long, run: HttpRun?): LyricSet.Hit? = try {
        val j = fetch.json("hand get", url(title, artist, durationMs, null), run, true) ?: throw Miss("none")
        val meta = j["processingTime"]["selectedSongMetadata"]
        LyricSet.Hit(meta["title"].str ?: "", meta["artist"].str ?: "", meta["duration"].double?.let { (it * 1000).roundToLong() }, fetch.convert("hand", LyricsPlusJson.lines(j)))
    } catch (_: Miss) {
        null
    }

    private fun url(title: String, artist: String, durationMs: Long, isrc: String?) = "$BASE/v2/lyrics/get?title=${Api.enc(title)}&artist=${Api.enc(artist)}&duration=${LyricMatch.seconds(durationMs)}${isrc?.let { "&isrc=$it" } ?: ""}"

    companion object {
        const val LOOKUP = "lyricsplus=1"
        private const val BASE = "https://lyricsplus.binimum.org"
    }
}
