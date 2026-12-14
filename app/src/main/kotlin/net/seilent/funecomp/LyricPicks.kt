package net.seilent.funecomp

import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import net.seilent.funecomp.proto.gen.Proto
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
    private const val OFF = "off"
    private const val PAUSED = "paused"
    private const val FAILED = "failed"
    private val CODE = Regex("^http ([0-9]+):")
    private val rounds = executor("lyricpick")
    private val stores = executor("lyricstore")
    @Volatile private var table: Map<String, String> = emptyMap()

    fun dap(track: Long): LyricSearch? {
        val d = Remote.device
        val s = d.playback.state
        if (!Lyrics.on || Remote.phase != Phase.LIVE || !d.has("lyrics") || s.library != track) return null
        val held = LyricsPlan.held(d) { false }.firstOrNull { it.playing }
        return Handle(java.lang.Long.toUnsignedString(track), s.title, s.artist ?: s.artists.joinToString(", ").ifEmpty { null }, Proto.lrcMaxBytes) { source, text ->
            Lyrics.pick(track, held, source, text)
        }
    }

    fun phone(key: PhoneKey): LyricSearch? {
        if (!Lyrics.on || Remote.phase != Phase.LIVE) return null
        val crc = CRC32().apply { update("${key.title}\n${key.artist}".toByteArray(Charsets.UTF_8)) }.value
        val id = "phone:${java.lang.Long.toHexString(crc)}"
        return Handle(id, key.title, key.artist, Lrc.CAP) { source, text ->
            Remote.phoneLyrics.pick(key, text)
            Log.i(Remote.TAG, "phone lyrics $id -> hand $source")
            LyricPicked.Done
        }
    }

    private class Handle(
        private val id: String,
        override val title: String?,
        override val artist: String?,
        private val cap: Int,
        private val put: (String, String) -> LyricPicked,
    ) : LyricSearch {
        override fun search(title: String, artist: String): Flow<LyricFind> = callbackFlow {
            val run = HttpRun()
            rounds.execute { close(runCatching { round(id, title, artist, cap, run) { trySend(it) } }.exceptionOrNull()) }
            awaitClose { run.cancel() }
        }

        override suspend fun store(hit: LyricHit): LyricPicked {
            val text = table[hit.key] ?: ""
            return suspendCancellableCoroutine { c -> stores.execute { c.resumeWith(runCatching { stored(id, hit.key.substringBefore(':'), text, cap, c.isCancelled, put) }) } }
        }
    }

    private fun round(id: String, title: String, artist: String, cap: Int, run: HttpRun, send: (LyricFind) -> Unit) {
        table = emptyMap()
        val hits = ArrayList<LyricHit>()
        val texts = HashMap<String, String>()
        val show = { r: LyricRound ->
            table = HashMap(texts)
            send(LyricFind(hits.toList(), r))
        }
        val l = Lyrics.lrclib
        val n = Lyrics.netease
        if (l == null || n == null || Remote.phase != Phase.LIVE) {
            Log.i(Remote.TAG, "lyrics search $id ${if (l == null || n == null) "not ready" else "link down"} -> offline")
            return show(LyricRound.Offline)
        }
        var lr = skip(LyricSources.LRCLIB)
        var ne = skip(LyricSources.NETEASE)
        if (lr != null && ne != null) {
            Log.i(Remote.TAG, "lyrics search $id lrclib $lr netease $ne -> offline")
            return show(LyricRound.Offline)
        }
        show(LyricRound.Loading)
        var failed = false
        if (lr == null) {
            lr = try {
                val got = l.search(title, artist, run)
                if (got == null) OFF else {
                    Lyrics.breakers.getValue(LyricSources.LRCLIB).result(false)
                    for (h in got.filter { it.text.toByteArray(Charsets.UTF_8).size <= cap }.take(SOURCE_HITS)) {
                        val key = "${LyricSources.LRCLIB}:${hits.size}"
                        texts[key] = h.text
                        hits += LyricHit(h.title, h.artist, h.durationMs, key)
                    }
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
                n.hits(title, artist, run).take(SOURCE_HITS)
            } catch (e: IOException) {
                if (run.cancelled) return gone(id)
                Log.w(Remote.TAG, "lyrics search $id ${LyricSources.NETEASE}: ${what(e)}")
                null
            }
            var bad = songs == null
            var off = false
            var checked = 0
            var listed = 0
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
                    is NetEase.Checked.Synced -> if (c.text.toByteArray(Charsets.UTF_8).size > cap) {
                        Log.i(Remote.TAG, "lyrics search $id ${LyricSources.NETEASE} ${s.id} ${NetEase.Checked.Left.OverCap.word}")
                    } else {
                        val key = "${LyricSources.NETEASE}:${s.id}"
                        texts[key] = c.text
                        hits += LyricHit(s.title, s.artist, s.durationMs, key)
                        listed++
                        if (i < list.lastIndex) show(LyricRound.Loading)
                    }
                }
            }
            ne = if (off) OFF else if (songs == null) FAILED else "$listed of $checked"
            if (!off) {
                Lyrics.breakers.getValue(LyricSources.NETEASE).result(bad)
                failed = failed || bad
            }
        }
        val end = if (hits.isEmpty() && (failed || lr == PAUSED || ne == PAUSED)) LyricRound.Offline else LyricRound.Done
        Log.i(Remote.TAG, "lyrics search $id lrclib $lr netease $ne -> ${if (hits.isNotEmpty()) hits.size else if (end == LyricRound.Offline) "offline" else "none"}")
        show(end)
    }

    private fun skip(source: String): String? = when {
        !Lyrics.sources.on(source) -> OFF
        Lyrics.breakers.getValue(source).open -> PAUSED
        else -> null
    }

    private fun gone(id: String) {
        Log.i(Remote.TAG, "lyrics search $id cancelled")
    }

    private fun what(e: IOException) = e.javaClass.simpleName + (e.message?.let { CODE.find(it) }?.let { " ${it.groupValues[1]}" } ?: "")

    private fun stored(id: String, source: String, text: String, cap: Int, cancelled: Boolean, put: (String, String) -> LyricPicked): LyricPicked {
        if (cancelled) {
            Log.i(Remote.TAG, "lyrics pick $id $source -> cancelled")
            return LyricPicked.Done
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= cap && Lrc.parse(bytes).have == Lrc.Have.Synced) return put(source, text)
        Log.i(Remote.TAG, if (bytes.size > cap) "lyrics pick $id ${bytes.size} bytes over $cap" else "lyrics pick $id not synced")
        Log.i(Remote.TAG, "lyrics pick $id $source -> empty")
        return LyricPicked.Empty
    }

    private fun executor(name: String) = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }
}
