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
    fun get(q: Lrclib.Query, store: LyricStore = files, run: HttpRun?): Lrclib.Found? {
        if (!enabled()) return null
        val d = q.durationMs ?: return null
        return fetch.get(store, "${q.key}${q.isrc?.let { ".$it" } ?: ""}.lp") { lookup(q, d, run) }
    }

    private fun lookup(q: Lrclib.Query, durationMs: Long, run: HttpRun?): List<Lrc.Line> {
        val url = "$BASE/v2/lyrics/get?title=${Api.enc(q.track)}&artist=${Api.enc(q.artist)}&duration=${LyricMatch.seconds(durationMs)}${q.isrc?.let { "&isrc=$it" } ?: ""}"
        val j = fetch.json("get", url, run) ?: throw Miss("none")
        val meta = j["processingTime"]["selectedSongMetadata"]
        val seconds = meta["duration"].double
        if (seconds == null || !LyricMatch.title(meta["title"].str, q.track) || !LyricMatch.duration(seconds, durationMs) || !LyricMatch.artistIn(meta["artist"].str, q.artist)) throw Miss("no match")
        return LyricsPlusJson.lines(j)
    }

    companion object {
        const val LOOKUP = "lyricsplus=1"
        private const val BASE = "https://lyricsplus.binimum.org"
    }
}
