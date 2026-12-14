package net.seilent.funecomp

import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import net.seilent.funecomp.sources.LyricSet
import net.seilent.funecomp.sources.NetEase
import net.seilent.funecomp.state.LyricsPlan
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funecomp.ui.Phase
import net.seilent.funekit.api.LyricFind
import net.seilent.funekit.api.LyricHit
import net.seilent.funekit.api.LyricPicked
import net.seilent.funekit.api.LyricRound
import net.seilent.funekit.api.LyricSearch
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.core.Lrc
import java.io.IOException
import java.util.concurrent.Executors
import java.util.zip.CRC32

object LyricPicks {
    private const val SOURCE_HITS = 10
    private const val SHARED_HITS = 8
    private const val LRCRED_HITS = 2
    private const val OFF = "off"
    private const val PAUSED = "paused"
    private const val FAILED = "failed"
    private val CODE = Regex("\\bhttp ([0-9]+)\\b")
    private val KIND = Regex("^(?:${LyricSet.LRCRED}|${LyricSet.LYRICSPLUS}|${LyricSet.UNISON}) (busy|denied)$")
    private val rounds = executor("lyricpick")
    private val stores = executor("lyricstore")
    @Volatile private var table: Map<String, String> = emptyMap()

    fun dap(track: Long): LyricSearch? {
        val d = Remote.device
        val s = d.playback.state
        if (!Lyrics.on || Remote.phase != Phase.LIVE || !d.has("lyrics") || s.library != track) return null
        val held = LyricsPlan.held(d) { false }.firstOrNull { it.playing }
        val caps = if (d.lyricsSyl) LrcForms.Caps.Doc else LrcForms.Caps.Put
        return Handle(java.lang.Long.toUnsignedString(track), s.title, s.artist ?: s.artists.joinToString(", ").ifEmpty { null }, s.durationMs?.takeIf { it > 0 }, { LrcForms.first(it, caps)?.level }) { source, text ->
            Lyrics.pick(track, held, source, text)
        }
    }

    fun phone(key: PhoneKey): LyricSearch? {
        if (!Lyrics.on || Remote.phase != Phase.LIVE) return null
        val crc = CRC32().apply { update("${key.title}\n${key.artist}".toByteArray(Charsets.UTF_8)) }.value
        val id = "phone:${java.lang.Long.toHexString(crc)}"
        val whole = { text: String -> text.toByteArray(Charsets.UTF_8).takeIf { it.size <= Lrc.CAP }?.let { Lrc.level(Lrc.parse(it).lines) } }
        return Handle(id, key.title, key.artist, Remote.device.playback.state.durationMs?.takeIf { it > 0 }, whole) { source, text ->
            Remote.phoneLyrics.pick(key, text)
            Log.i(Remote.TAG, "phone lyrics $id -> hand $source")
            LyricPicked.Done
        }
    }

    private class Handle(
        private val id: String,
        override val title: String?,
        override val artist: String?,
        private val durationMs: Long?,
        private val fit: (String) -> Int?,
        private val put: (String, String) -> LyricPicked,
    ) : LyricSearch {
        override fun search(title: String, artist: String): Flow<LyricFind> = callbackFlow {
            val run = HttpRun()
            rounds.execute { close(runCatching { round(id, title, artist, durationMs, fit, run) { trySend(it) } }.exceptionOrNull()) }
            awaitClose { run.cancel() }
        }

        override suspend fun store(hit: LyricHit): LyricPicked {
            val text = table[hit.key] ?: ""
            return suspendCancellableCoroutine { c -> stores.execute { c.resumeWith(runCatching { stored(id, hit.key.substringBefore(':'), text, fit, c.isCancelled, put) }) } }
        }
    }

    private fun round(id: String, title: String, artist: String, durationMs: Long?, fit: (String) -> Int?, run: HttpRun, send: (LyricFind) -> Unit) {
        table = emptyMap()
        val hits = ArrayList<LyricHit>()
        val texts = HashMap<String, String>()
        val show = { r: LyricRound ->
            table = HashMap(texts)
            send(LyricFind(hits.toList(), r))
        }
        val listed: (LyricHit, String, Int) -> Unit = { hit, text, level ->
            texts[hit.key] = text
            hits += hit
            Log.i(Remote.TAG, "lyrics search $id ${hit.key} level $level")
        }
        val l = Lyrics.lrclib
        val n = Lyrics.netease
        val rr = Lyrics.lrcred
        val lp = Lyrics.lyricsplus
        val un = Lyrics.unison
        if (l == null || n == null || rr == null || lp == null || un == null || Remote.phase != Phase.LIVE) {
            Log.i(Remote.TAG, "lyrics search $id ${if (l == null || n == null || rr == null || lp == null || un == null) "not ready" else "link down"} -> offline")
            return show(LyricRound.Offline)
        }
        var lr = skip(LyricSources.LRCLIB)
        var ne = skip(LyricSources.NETEASE)
        var red = skip(LyricSet.LRCRED)
        var plus = skip(LyricSet.LYRICSPLUS)
        var uni = skip(LyricSet.UNISON)
        if (lr != null && ne != null && red != null && plus != null && uni != null) {
            Log.i(Remote.TAG, "lyrics search $id lrclib $lr netease $ne lrcred $red lyricsplus $plus unison $uni -> offline")
            return show(LyricRound.Offline)
        }
        val keep = if (red == null || plus == null || uni == null) SHARED_HITS else SOURCE_HITS
        show(LyricRound.Loading)
        var failed = false
        if (lr == null) {
            lr = try {
                val got = l.search(title, artist, run)
                if (got == null) OFF else {
                    Lyrics.breakers.getValue(LyricSources.LRCLIB).result(false)
                    for ((h, level) in got.mapNotNull { h -> fit(h.text)?.let { h to it } }.take(keep)) listed(LyricHit(h.title, h.artist, h.durationMs, "${LyricSources.LRCLIB}:${hits.size}"), h.text, level)
                    hits.size.toString()
                }
            } catch (e: IOException) {
                if (run.cancelled) return gone(id)
                Log.w(Remote.TAG, "lyrics search $id ${LyricSources.LRCLIB}: ${what(e)}")
                Lyrics.breakers.getValue(LyricSources.LRCLIB).result(true)
                failed = true
                FAILED
            }
        }
        if (run.cancelled) return gone(id)
        ne = skip(LyricSources.NETEASE)
        if (ne == null) {
            show(LyricRound.Loading)
            val songs = try {
                n.hits(title, artist, run).take(keep)
            } catch (e: IOException) {
                if (run.cancelled) return gone(id)
                Log.w(Remote.TAG, "lyrics search $id ${LyricSources.NETEASE}: ${what(e)}")
                null
            }
            var bad = songs == null
            var off = false
            var checked = 0
            var count = 0
            val list = songs.orEmpty()
            for ((i, s) in list.withIndex()) {
                if (run.cancelled) return gone(id)
                if (!Lyrics.sources.netease) {
                    off = true
                    break
                }
                checked++
                val c = try {
                    n.lyricOf(s.id, run)
                } catch (e: IOException) {
                    if (run.cancelled) return gone(id)
                    Log.w(Remote.TAG, "lyrics search $id ${LyricSources.NETEASE} ${s.id}: ${what(e)}")
                    bad = true
                    continue
                }
                if (run.cancelled) return gone(id)
                when (c) {
                    is NetEase.Checked.Left -> Log.i(Remote.TAG, "lyrics search $id ${LyricSources.NETEASE} ${s.id} ${c.word}")
                    is NetEase.Checked.Synced -> {
                        val level = fit(c.text)
                        if (level == null) {
                            Log.i(Remote.TAG, "lyrics search $id ${LyricSources.NETEASE} ${s.id} ${NetEase.Checked.Left.OverCap.word}")
                        } else {
                            listed(LyricHit(s.title, s.artist, s.durationMs, "${LyricSources.NETEASE}:${s.id}"), c.text, level)
                            count++
                            if (i < list.lastIndex) show(LyricRound.Loading)
                        }
                    }
                }
            }
            ne = if (off) OFF else if (songs == null) FAILED else "$count of $checked"
            if (!off) {
                Lyrics.breakers.getValue(LyricSources.NETEASE).result(bad)
                failed = failed || bad
            }
        }
        if (run.cancelled) return gone(id)
        red = skip(LyricSet.LRCRED)
        if (red == null) {
            show(LyricRound.Loading)
            red = if (durationMs == null) "0 of 0" else try {
                val matches = rr.matches(title, artist, durationMs, run)
                if (run.cancelled) return gone(id)
                var bad = false
                var off = false
                var checked = 0
                var count = 0
                for (m in matches.take(LRCRED_HITS)) {
                    if (!Lyrics.sources.on(LyricSet.LRCRED)) {
                        off = true
                        break
                    }
                    checked++
                    val text = try {
                        rr.lyricOf(m.isrc, run)
                    } catch (e: IOException) {
                        if (run.cancelled) return gone(id)
                        Log.w(Remote.TAG, "lyrics search $id ${LyricSet.LRCRED} ${m.isrc}: ${what(e)}")
                        bad = true
                        continue
                    }
                    if (run.cancelled) return gone(id)
                    val timed = text != null && synced(text)
                    val level = text?.takeIf { timed }?.let(fit)
                    if (text == null || level == null) {
                        Log.i(Remote.TAG, "lyrics search $id ${LyricSet.LRCRED} ${m.isrc} ${if (text == null) "empty" else if (!timed) "plain" else NetEase.Checked.Left.OverCap.word}")
                        continue
                    }
                    listed(LyricHit(m.title, m.artist, m.durationMs, "${LyricSet.LRCRED}:${m.isrc}"), text, level)
                    count++
                }
                if (off) OFF else {
                    Lyrics.breakers.getValue(LyricSet.LRCRED).result(bad)
                    failed = failed || bad
                    "$count of $checked"
                }
            } catch (e: IOException) {
                if (run.cancelled) return gone(id)
                Log.w(Remote.TAG, "lyrics search $id ${LyricSet.LRCRED}: ${what(e)}")
                Lyrics.breakers.getValue(LyricSet.LRCRED).result(true)
                failed = true
                FAILED
            }
        }
        if (run.cancelled) return gone(id)
        plus = skip(LyricSet.LYRICSPLUS)
        if (plus == null) {
            show(LyricRound.Loading)
            plus = if (durationMs == null) "0" else try {
                val h = lp.hit(title, artist, durationMs, run)
                if (run.cancelled) return gone(id)
                Lyrics.breakers.getValue(LyricSet.LYRICSPLUS).result(false)
                one(h, "${LyricSet.LYRICSPLUS}:0", fit, listed)
            } catch (e: IOException) {
                if (run.cancelled) return gone(id)
                Log.w(Remote.TAG, "lyrics search $id ${LyricSet.LYRICSPLUS}: ${what(e)}")
                Lyrics.breakers.getValue(LyricSet.LYRICSPLUS).result(true)
                failed = true
                FAILED
            }
        }
        if (run.cancelled) return gone(id)
        uni = skip(LyricSet.UNISON)
        if (uni == null) {
            show(LyricRound.Loading)
            uni = if (durationMs == null) "0" else try {
                val h = un.hit(title, artist, durationMs, run)
                if (run.cancelled) return gone(id)
                Lyrics.breakers.getValue(LyricSet.UNISON).result(false)
                one(h, "${LyricSet.UNISON}:0", fit, listed)
            } catch (e: IOException) {
                if (run.cancelled) return gone(id)
                Log.w(Remote.TAG, "lyrics search $id ${LyricSet.UNISON}: ${what(e)}")
                Lyrics.breakers.getValue(LyricSet.UNISON).result(true)
                failed = true
                FAILED
            }
        }
        val end = if (hits.isEmpty() && (failed || listOf(lr, ne, red, plus, uni).any { it == PAUSED })) LyricRound.Offline else LyricRound.Done
        Log.i(Remote.TAG, "lyrics search $id lrclib $lr netease $ne lrcred $red lyricsplus $plus unison $uni -> ${if (hits.isNotEmpty()) hits.size else if (end == LyricRound.Offline) "offline" else "none"}")
        show(end)
    }

    private fun one(h: LyricSet.Hit?, key: String, fit: (String) -> Int?, listed: (LyricHit, String, Int) -> Unit): String {
        if (h == null) return "0"
        val level = h.text.takeIf { synced(it) }?.let(fit) ?: return "0"
        listed(LyricHit(h.title, h.artist, h.durationMs, key), h.text, level)
        return "1"
    }

    private fun synced(text: String) = Lrc.parse(text.toByteArray(Charsets.UTF_8)).have == Lrc.Have.Synced

    private fun skip(source: String): String? = when {
        !Lyrics.sources.on(source) -> OFF
        Lyrics.breakers.getValue(source).open -> PAUSED
        else -> null
    }

    private fun gone(id: String) {
        Log.i(Remote.TAG, "lyrics search $id cancelled")
    }

    internal fun what(e: IOException) = e.javaClass.simpleName + (e.message?.let { CODE.find(it) ?: KIND.find(it) }?.let { " ${it.groupValues[1]}" } ?: "")

    private fun stored(id: String, source: String, text: String, fit: (String) -> Int?, cancelled: Boolean, put: (String, String) -> LyricPicked): LyricPicked {
        if (cancelled) {
            Log.i(Remote.TAG, "lyrics pick $id $source -> cancelled")
            return LyricPicked.Done
        }
        val fits = fit(text) != null
        if (fits && synced(text)) return put(source, text)
        Log.i(Remote.TAG, if (!fits) "lyrics pick $id ${text.toByteArray(Charsets.UTF_8).size} bytes, no form fits" else "lyrics pick $id not synced")
        Log.i(Remote.TAG, "lyrics pick $id $source -> empty")
        return LyricPicked.Empty
    }

    private fun executor(name: String) = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }
}
