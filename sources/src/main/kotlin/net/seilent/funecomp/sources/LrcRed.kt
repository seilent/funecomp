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

class LrcRed(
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

    private val fetch = SylFetch(LyricSet.LRCRED, LOOKUP, http, version, line, fit, lang, clock, sleep, mono, random, false, log)

    @Synchronized
    fun get(q: Lrclib.Query, store: LyricStore = files, run: HttpRun?): Lrclib.Found? {
        if (!enabled()) return null
        val d = q.durationMs ?: return null
        return fetch.get(store, "${q.key}${q.isrc?.let { ".$it" } ?: ""}.lr") { lookup(q, d, run) }
    }

    private fun lookup(q: Lrclib.Query, durationMs: Long, run: HttpRun?): List<Lrc.Line> {
        val isrc = q.isrc
        val song = isrc?.let { fetch.json("song", "$BASE/s/$it.song.json", run) }
        val ttml = song?.get("source")?.str
        if (ttml != null && song["duration"].double?.let { LyricMatch.duration(it, durationMs) } == true) return Ttml.lines(ttml, fetch.language())
        val m = fetch.json("match", "$BASE/match.json?track=${Api.enc(q.track)}&artist=${Api.enc(q.artist)}&duration=${LyricMatch.seconds(durationMs)}", run) ?: throw Miss("match none")
        val hit = m["hits"].list.firstNotNullOfOrNull { h ->
            LyricSet.isrc(h["isrc"].str)?.takeIf {
                LyricMatch.title(h["title"].str, q.track) && h["duration"].double?.let { s -> LyricMatch.duration(s, durationMs) } == true && LyricMatch.artistIn(h["artist"].str, q.artist)
            }
        } ?: throw Miss("no hit")
        if (hit == isrc && ttml != null) return Ttml.lines(ttml, fetch.language())
        return Ttml.lines(fetch.body("ttml", "$BASE/s/$hit.ttml", run) ?: throw Miss("ttml none"), fetch.language())
    }

    companion object {
        const val LOOKUP = "lrcred=1"
        private const val BASE = "https://lrc.red"
    }
}
