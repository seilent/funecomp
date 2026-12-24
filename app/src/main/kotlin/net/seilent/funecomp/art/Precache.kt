package net.seilent.funecomp.art

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import net.seilent.funecomp.linkapi.LinkCore
import net.seilent.funecomp.linkapi.LinkView
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funekit.api.ArtRef
import net.seilent.funekit.api.LibraryView
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Row
import net.seilent.funekit.api.history
import net.seilent.funekit.api.newAlbums
import net.seilent.funekit.api.pins
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.screens.music.MusicSource
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

class Precache(
    private val thumbs: ThumbWorker,
    private val music: () -> MusicSource,
    private val shown: () -> Boolean,
    private val linked: () -> Boolean,
    private val quick: () -> Boolean,
    private val bulk: () -> Boolean,
    private val battery: () -> String?,
    private val pushing: () -> Boolean,
    private val unit: () -> String?,
    private val log: (String) -> Unit = {},
) {
    private class Walk {
        val capped = HashSet<String>()
        val skipped = HashSet<String>()
        val tries = HashMap<String, Int>()
        var qp: Long? = null
        var at = 0
        var gen: Long? = null
        var moved = false
        var whole = true
        var unsaved = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val edges = AtomicInteger()
    private var job: Job? = null
    @Volatile private var pending = false
    private var paused: String? = null

    @Synchronized
    fun start() {
        val old = job
        old?.cancel()
        job = scope.launch {
            old?.join()
            run(Walk())
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
    }

    fun poke(edge: Boolean = false) {
        if (edge) edges.incrementAndGet()
        wake.trySend(Unit)
    }

    fun idle() {
        if (pending) wake.trySend(Unit)
    }

    private suspend fun run(w: Walk): Unit = coroutineScope {
        val m = music()
        launch(start = CoroutineStart.UNDISPATCHED) { merge(m.library.generation.drop(1), m.quickplay.revision.drop(1)).collect { poke(true) } }
        paused = null
        while (true) {
            val e = edges.get()
            val why = try {
                pass(w)
            } catch (c: CancellationException) {
                currentCoroutineContext().ensureActive()
                "page ${c.javaClass.simpleName}"
            } catch (x: Exception) {
                "page ${x.javaClass.simpleName}"
            }
            if (why != null) log("fill pass ended $why") else if (!w.unsaved) log("fill walk complete")
            recheck()
            while (edges.get() == e) {
                wake.receive()
                recheck()
            }
        }
    }

    private suspend fun pass(w: Walk): String? {
        if (w.unsaved) return null
        val m = music()
        val qp = m.quickplay.revision.value
        if (quick() && w.qp != qp) {
            quickplay(w)?.let { return it }
            w.qp = qp
        }
        val unit = unit() ?: return "no unit"
        while (true) {
            val g = w.gen ?: m.library.generation.value
            val line = "$unit ${g and LinkCore.LOW}"
            if (w.gen == null) {
                if (on<Boolean> { thumbs.walked(line, it) }) {
                    log("fill albums walked at $line")
                    return null
                }
                w.whole = true
            }
            w.gen = g
            while (true) {
                val p = read { it.page(Listing.Albums, w.at, LinkView.WALK) }
                if (p.generation != g) w.moved = true
                log("fill albums ${w.at} of ${p.total}")
                var reread = false
                for (r in p.rows) {
                    if (!on(thumbs::room)) {
                        w.whole = false
                        return "cache full"
                    }
                    val why = ask(w, r, p.generation)
                    if (why == MOVED) {
                        w.moved = true
                        reread = true
                        break
                    }
                    why?.let { return it }
                    w.at++
                }
                if (reread) continue
                if (p.rows.isEmpty() || w.at >= p.total) break
            }
            val again = w.moved
            if (!again && w.whole) thumbs.walk(line)
            w.at = 0
            w.gen = null
            w.moved = false
            w.whole = true
            if (!again) return null
        }
    }

    private suspend fun quickplay(w: Walk): String? {
        val tiles = Tok.quickplay_tiles.toInt()
        while (true) {
            val g = music().library.generation.value
            val pages = listOf(read { it.pins(0, Int.MAX_VALUE) }, read { it.history(0, tiles) }, read { it.newAlbums(0, tiles) })
            if (pages.any { it.generation != g }) continue
            val rows = pages.flatMap { it.rows }
            log("fill quickplay ${rows.size} items")
            var moved = false
            for (r in rows) {
                val why = ask(w, r, g)
                if (why == MOVED) {
                    moved = true
                    break
                }
                why?.let { return it }
            }
            if (!moved) return null
        }
    }

    private suspend fun ask(w: Walk, r: Row, gen: Long): String? {
        val ref = r.art as? ArtRef.Track ?: return null
        if (ref.stamp >= 0) return null
        val artId = artId(ref)
        val key = Thumbs.art(ref.track, ref.stamp, artId)
        if (key in w.capped) return null
        if (key in w.skipped) {
            w.whole = false
            return null
        }
        if (on<ThumbWorker.Fill?> { thumbs.had(ref.track, ref.stamp, artId, it) } != null) return null
        try {
            while (true) {
                checks()
                ready()
                if (on(thumbs::checking)) continue
                if (music().library.generation.value != gen) return MOVED
                when (val x = fill(ref, artId)) {
                    is ThumbWorker.Fill.Parked -> if (x.late) {
                        val n = (w.tries[key] ?: 0) + 1
                        w.tries[key] = n
                        if (n >= Proto.imgRefetchTries) {
                            log("fill ${Thumbs.label(key)} skipped after $n late")
                            w.capped += key
                            return null
                        }
                    }
                    ThumbWorker.Fill.Skipped -> {
                        log("fill ${Thumbs.label(key)} skipped for the session")
                        w.skipped += key
                        w.whole = false
                        return null
                    }
                    ThumbWorker.Fill.Unsaved -> {
                        w.unsaved = true
                        return "write failure, fill ended for the session"
                    }
                    is ThumbWorker.Fill.Ended -> return x.why
                    ThumbWorker.Fill.Wait -> {}
                    else -> return null
                }
            }
        } finally {
            thumbs.release(ref.track, ref.stamp, artId)
        }
    }

    private fun artId(ref: ArtRef.Track): Long = 0L

    private suspend fun recheck() {
        try {
            checks()
        } catch (c: CancellationException) {
            currentCoroutineContext().ensureActive()
            log("checks ended ${c.javaClass.simpleName}")
        } catch (x: Exception) {
            log("checks ended ${x.javaClass.simpleName}")
        }
    }

    private suspend fun checks() {
        while (on(thumbs::checking)) {
            ready()
            suspendCancellableCoroutine<ThumbWorker.Fill?> { c ->
                thumbs.check { c.resume(it) }
                c.invokeOnCancellation { thumbs.uncheck() }
            }
        }
    }

    private suspend fun ready() {
        try {
            while (true) {
                open()
                pending = true
                val ms = on(thumbs::calm)
                if (ms == 0L) return
                if (ms == null) wake.receive() else withTimeoutOrNull(ms) { wake.receive() }
            }
        } finally {
            pending = false
        }
    }

    private suspend fun open() {
        while (true) {
            val why = closed()
            if (why == null) {
                if (paused != null) log("fill resumed")
                paused = null
                return
            }
            if (why != paused) log("fill paused $why")
            paused = why
            if (why == OFF) wake.receive() else withTimeoutOrNull(Proto.imgRefetchIdleMs.toLong()) { wake.receive() }
        }
    }

    private fun closed(): String? = when {
        !shown() -> OFF
        !linked() -> "no link"
        music().library.scan.value.running -> "scan"
        pushing() -> "push"
        else -> battery() ?: if (bulk()) null else "bulk gate"
    }

    private suspend fun <T> read(block: suspend (LibraryView) -> T): T {
        open()
        return music().viewed(block)
    }

    private suspend fun fill(ref: ArtRef.Track, artId: Long): ThumbWorker.Fill = suspendCancellableCoroutine { c ->
        thumbs.fill(ref.track, ref.stamp, artId) { c.resume(it) }
        c.invokeOnCancellation { thumbs.release(ref.track, ref.stamp, artId) }
    }

    private suspend fun <T> on(ask: ((Result<T>) -> Unit) -> Unit): T = suspendCancellableCoroutine { c -> ask { c.resumeWith(it) } }

    private companion object {
        const val OFF = "off screen"
        const val MOVED = "moved"
    }
}
