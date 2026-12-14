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
    class Match(val isrc: String, val title: String, val artist: String, val durationMs: Long?)

    private val files = FileStore(dir)

    private val fetch = SylFetch(LyricSet.LRCRED, LOOKUP, http, version, line, fit, lang, clock, sleep, mono, random, false, log)

    @Synchronized
    fun get(q: Lrclib.Query, store: LyricStore = files, run: HttpRun?, once: Boolean = false): Lrclib.Found? {
        if (!enabled()) return null
        val d = q.durationMs ?: return null
        return fetch.get(store, "${q.key}${q.isrc?.let { ".$it" } ?: ""}.lr") { lookup(q, d, run, once) }
    }

    private fun lookup(q: Lrclib.Query, durationMs: Long, run: HttpRun?, once: Boolean): List<Lrc.Line> {
        val isrc = q.isrc
        val song = isrc?.let { fetch.json("song", "$BASE/s/$it.song.json", run, once) }
        val ttml = song?.get("source")?.str
        if (ttml != null && song["duration"].double?.let { LyricMatch.duration(it, durationMs) } == true) return Ttml.lines(ttml, fetch.language())
        val m = fetch.json("match", match(q.track, q.artist, durationMs), run, once) ?: throw Miss("match none")
        val hit = m["hits"].list.firstNotNullOfOrNull { h ->
            LyricSet.isrc(h["isrc"].str)?.takeIf {
                LyricMatch.title(h["title"].str, q.track) && h["duration"].double?.let { s -> LyricMatch.duration(s, durationMs) } == true && LyricMatch.artistIn(h["artist"].str, q.artist)
            }
        } ?: throw Miss("no hit")
        if (hit == isrc && ttml != null) return Ttml.lines(ttml, fetch.language())
        return Ttml.lines(fetch.body("ttml", "$BASE/s/$hit.ttml", run, once) ?: throw Miss("ttml none"), fetch.language())
    }

    fun matches(title: String, artist: String, durationMs: Long, run: HttpRun?): List<Match> {
        val j = try {
            fetch.json("hand match", match(title, artist, durationMs), run, true) ?: throw Miss("match none")
        } catch (_: Miss) {
            return emptyList()
        }
        return j["hits"].list.mapNotNull { h -> LyricSet.isrc(h["isrc"].str)?.let { Match(it, h["title"].str ?: "", h["artist"].str ?: "", h["duration"].double?.let { s -> (s * 1000).roundToLong() }) } }
    }

    fun lyricOf(isrc: String, run: HttpRun?): String? = try {
        fetch.convert("hand $isrc", Ttml.lines(fetch.body("hand ttml", "$BASE/s/$isrc.ttml", run, true) ?: throw Miss("ttml none"), fetch.language()))
    } catch (_: Miss) {
        null
    }

    private fun match(title: String, artist: String, durationMs: Long) = "$BASE/match.json?track=${Api.enc(title)}&artist=${Api.enc(artist)}&duration=${LyricMatch.seconds(durationMs)}"

    companion object {
        const val LOOKUP = "lrcred=1"
        private const val BASE = "https://lrc.red"
    }
}
