package net.seilent.funecomp.art

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import net.seilent.funecomp.MediaLink
import net.seilent.funecomp.link.ArtGet
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.linkapi.LinkPort
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.CardView
import net.seilent.funekit.api.ArtRef
import net.seilent.funekit.kit.art.Art
import net.seilent.funekit.kit.art.ArtKey
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class ThumbWorker(
    dir: File,
    private val link: () -> Session?,
    private val card: () -> CardView = { CardView() },
    private val art: () -> Boolean = { true },
    private val scope: () -> String? = { null },
    private val covers: () -> Art? = { null },
    private val log: (String) -> Unit = {},
) {
    sealed interface Fill {
        data object Cached : Fill
        data object Got : Fill
        data object Missed : Fill
        data class Parked(val late: Boolean) : Fill
        data object Wait : Fill
        data object Skipped : Fill
        data object Unsaved : Fill
        data class Ended(val why: String) : Fill
    }

    private class Waiter(val done: (LinkPort.Cover) -> Unit)

    private class Check(val track: Long, val stamp: Long, val scope: String, val round: Int) {
        var lates = 0
        var busy = 0
    }

    private class Want(val track: Long, val px: Int, var album: String?, val named: Long? = null) {
        val key = if (named != null) Thumbs.named(track, named) else Thumbs.key(track, px)
        val waiters = ArrayList<Waiter>()
        var np = false
        var pinned = false
        var media = false
        var hold: Hold? = null
        var due: Long? = null
        var late: Long? = null
        var tries = 0
        var fresh = false
        var bg: ((Fill) -> Unit)? = null
        var owned = false
        var check: Check? = null
    }

    private enum class Hold { CARD, REV }

    private class Flight(val want: Want, val gen: Int, val epoch: Int, val session: Session, val scope: String?) {
        @Volatile var cut = false
    }

    private class Landed(val crc: Long, val bytes: ByteArray, val gen: Int, val epoch: Int, val scope: String?)

    private val thumbs = Thumbs(dir, log)
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "thumbs").apply { isDaemon = true } }
    private val gets = Executors.newSingleThreadExecutor { Thread(it, "thumbs-get").apply { isDaemon = true } }
    private val order = ArrayList<String>()
    private val wants = LinkedHashMap<String, Want>()
    private val checks = LinkedHashMap<String, Check>()
    private val unchecked = HashSet<String>()
    private var round = 0
    private var nowWant: Want? = null
    private var mediaWant: Want? = null
    private var flight: Flight? = null
    private var gen = 0
    private val pace = Pace()
    private var wake: ScheduledFuture<*>? = null
    private var trimming = false
    private var foreAt = 0L
    private var stepAt = 0L
    private var bgAt = 0L
    private val lates = HashMap<String, Long>()

    private val media = object : LinkedHashMap<String, Bitmap>(MEDIA_KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > MEDIA_KEEP
    }

    private val recent = object : LinkedHashMap<String, Landed>(RECENT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Landed>?) = size > RECENT
    }

    val images = mutableStateMapOf<String, ImageBitmap>()

    @Volatile var onMedia: (() -> Unit)? = null

    @Volatile var onIdle: (() -> Unit)? = null

    @Volatile var onCheck: (() -> Unit)? = null

    init {
        exec.execute {
            thumbs.load()
            trim()
        }
    }

    fun media(track: Long, px: Int): Bitmap? = synchronized(media) { media[Thumbs.key(track, Thumbs.bucket(px))] }

    fun image(track: Long, px: Int): ImageBitmap? = images[Thumbs.key(track, Thumbs.bucket(px))]

    fun crc(track: Long, px: Int): Long? = thumbs.crc(track, Thumbs.bucket(px))

    fun albumCrc(album: String, px: Int): Long? = thumbs.albumCrc(album, Thumbs.bucket(px))

    fun rev(key: String, libRev: Long) {
        exec.execute {
            thumbs.rev(key, libRev)
            recent.clear()
            for (w in wants.values) if (w.hold == Hold.REV) w.hold = null
            pump()
        }
    }

    fun boot(key: String) {
        exec.execute {
            thumbs.boot(key)
            images.clear()
            synchronized(media) { media.clear() }
            order.clear()
            end(false)
        }
    }

    fun session() {
        exec.execute { thumbs.session() }
    }

    fun closed() {
        exec.execute { end(true) }
    }

    fun cardReady() {
        exec.execute {
            thumbs.cardReady()
            for (w in wants.values) if (w.hold == Hold.CARD) w.hold = null
            pump()
        }
    }

    fun want(slot: Int, track: Long, px: Int, album: String?) {
        val b = Thumbs.bucket(px)
        val k = Thumbs.key(track, b)
        if (if (slot == Thumbs.MEDIA) synchronized(media) { media.containsKey(k) } else images.containsKey(k)) return
        exec.execute { take(slot, track, b, album, null) }
    }

    fun cover(track: Long, px: Int, named: Long?, done: (LinkPort.Cover) -> Unit): () -> Unit {
        val b = Thumbs.bucket(px)
        val key = if (named != null) Thumbs.named(track, named) else Thumbs.key(track, b)
        val waiter = Waiter(done)
        val asked = now()
        exec.execute {
            when {
                named != null -> screen(track, named, key, waiter, asked)
                live() -> take(Thumbs.NOW_PLAYING, track, b, null, waiter)
                else -> done(LinkPort.Cover.Again)
            }
        }
        return {
            if (!exec.isShutdown) exec.execute { cancel(key, waiter) }
        }
    }

    private fun live() = art() && link() != null

    fun fill(track: Long, stamp: Long, done: (Fill) -> Unit) {
        val key = Thumbs.named(track, stamp)
        var answered = false
        val once: (Fill) -> Unit = {
            if (!answered) {
                answered = true
                done(it)
            }
        }
        exec.execute {
            try {
                filled(track, stamp, key, once)
            } catch (e: RuntimeException) {
                log("fill $key: $e")
                failed(key, once)
            }
        }
    }

    fun had(track: Long, stamp: Long, done: (Result<Fill?>) -> Unit) = serve(done) { hadIn(Thumbs.named(track, stamp)) }

    fun release(track: Long, stamp: Long) {
        if (!exec.isShutdown) exec.execute { released(Thumbs.named(track, stamp)) }
    }

    fun calm(done: (Result<Long?>) -> Unit) = serve(done) { calmIn(now()) }

    fun room(done: (Result<Boolean>) -> Unit) = serve(done) { thumbs.room }

    fun walked(line: String, done: (Result<Boolean>) -> Unit) = serve(done) { thumbs.walked(line) }

    private fun <T> serve(done: (Result<T>) -> Unit, read: () -> T) {
        exec.execute { done(runCatching(read).onFailure { log("thumbs: $it") }) }
    }

    private fun failed(key: String, done: (Fill) -> Unit) {
        val w = wants[key]
        if (w != null && w.bg === done) {
            settle(w, Fill.Skipped)
            if (flight?.want !== w && !fore(w)) remove(w)
        }
        done(Fill.Skipped)
    }

    fun walk(line: String) {
        exec.execute { thumbs.walk(line) }
    }

    fun checking(done: (Result<Boolean>) -> Unit) = serve(done) { checks.isNotEmpty() }

    fun check(done: (Fill?) -> Unit) {
        var answered = false
        val once: (Fill?) -> Unit = {
            if (!answered) {
                answered = true
                done(it)
            }
        }
        exec.execute {
            val key = checks.keys.lastOrNull()
            try {
                checked(key, once)
            } catch (e: RuntimeException) {
                log("check $key: $e")
                if (key == null) once(null) else failed(key, once)
            }
        }
    }

    fun uncheck() {
        if (!exec.isShutdown) exec.execute { for (w in wants.values.toList()) if (w.check != null) released(w.key) }
    }

    fun unshown() {
        exec.execute { drain() }
    }

    private fun drain() {
        round++
        checks.clear()
        for (w in wants.values.toList()) if (w.check != null && w.owned && flight?.want !== w) unready(w)
    }

    private fun recheck(track: Long, stamp: Long, key: String) {
        val s = scope() ?: return
        if (!live() || thumbs.scoped(key, s) || wants.containsKey(key) || "$key $s" in unchecked) return
        val c = checks.remove(key)?.takeIf { it.scope == s }
        checks[key] = c ?: Check(track, stamp, s, round)
        if (c != null) return
        log("check $key queued")
        onCheck?.invoke()
    }

    private fun checked(key: String?, done: (Fill?) -> Unit) {
        if (key == null) {
            done(null)
            return
        }
        val c = checks.remove(key)!!
        val s = scope()
        if (s != c.scope || !live() || wants.containsKey(key) || !thumbs.holds(key) || thumbs.scoped(key, s)) {
            done(Fill.Skipped)
            return
        }
        wants[key] = Want(c.track, Proto.artMaxPx, null, c.stamp).also {
            it.bg = done
            it.owned = true
            it.check = c
        }
        pump()
    }

    private fun stale(w: Want) {
        val ref = ArtRef.Track(w.track, w.named ?: return)
        val a = covers() ?: return
        a.keys().filter { it is ArtKey.Cover && it.ref == ref }.forEach(a::remove)
    }

    private fun hadIn(key: String): Fill? = when {
        thumbs.holds(key) -> Fill.Cached
        thumbs.missed(key) -> Fill.Missed
        else -> null
    }

    private fun filled(track: Long, stamp: Long, key: String, done: (Fill) -> Unit) {
        val w = wants[key]
        val had = hadIn(key)
        when {
            had != null -> done(had)
            !live() -> done(Fill.Ended("no link"))
            w?.hold != null -> done(Fill.Ended("card"))
            w == null -> {
                wants[key] = Want(track, Proto.artMaxPx, null, stamp).also {
                    it.bg = done
                    it.owned = true
                }
                pump()
            }
            else -> {
                w.bg = done
                w.owned = true
                w.due = null
                w.late = null
                pump()
            }
        }
    }

    private fun released(key: String) {
        val w = wants[key] ?: return
        if (!w.owned) return
        w.bg = null
        when {
            flight?.want === w -> {}
            w.due != null -> expire(w)
            else -> {
                w.owned = false
                if (!fore(w)) remove(w)
            }
        }
    }

    private fun expire(w: Want) {
        val due = w.due ?: return
        val at = maxOf(due, w.late ?: due)
        exec.schedule({ if (wants[w.key] === w && w.owned && w.bg == null && w.due == due) remove(w) }, (at - now()).coerceAtLeast(1), TimeUnit.MILLISECONDS)
    }

    private fun settle(w: Want, x: Fill) {
        val b = w.bg ?: return
        w.bg = null
        if (x !is Fill.Parked) w.owned = false
        b(x)
    }

    private fun fore(w: Want) = w.waiters.isNotEmpty() || w.np || w.media

    private fun calmIn(now: Long): Long? {
        if (flight != null || wants.values.any { fore(it) && queued(it) }) return null
        lates.values.removeIf { it <= now }
        val at = maxOf(foreAt + Proto.imgRefetchGapMs, stepAt, bgAt, lates.values.maxOrNull() ?: 0L, pace.next(true) ?: 0L)
        return (at - now).coerceAtLeast(0L)
    }

    private fun screen(track: Long, stamp: Long, key: String, waiter: Waiter, asked: Long) {
        val bytes = thumbs.readNamed(key)
        val w = wants[key]
        foreAt = now()
        val l = if (bytes == null && w == null) twinOf(track, Proto.artMaxPx) else null
        when {
            bytes != null -> {
                log("thumb $key hit ${foreAt - asked} ms")
                waiter.done(LinkPort.Cover.Bytes(bytes))
                recheck(track, stamp, key)
            }
            !live() || w?.due != null -> {
                if (w != null && w.owned && w.bg == null && live()) {
                    w.owned = false
                    pump()
                }
                waiter.done(LinkPort.Cover.Again)
            }
            l != null -> {
                log("thumb $key from its twin ${foreAt - asked} ms")
                waiter.done(LinkPort.Cover.Bytes(l.bytes))
                stash(key, true, null, Proto.artMaxPx, l)
            }
            thumbs.missed(key) -> waiter.done(LinkPort.Cover.None)
            w == null -> {
                wants[key] = Want(track, Proto.artMaxPx, null, stamp).also { it.waiters += waiter }
                pump()
            }
            else -> {
                w.waiters += waiter
                if (queued(w)) {
                    wants.remove(key)
                    wants[key] = w
                }
                pump()
            }
        }
    }

    private fun take(slot: Int, track: Long, px: Int, album: String?, waiter: Waiter?) {
        val key = Thumbs.key(track, px)
        if (thumbs.missed(key)) {
            waiter?.done?.invoke(LinkPort.Cover.None)
            return
        }
        val w = wants[key] ?: run {
            val hit = thumbs.read(key)
            val l = if (hit == null) twinOf(track, px) else null
            val bytes = hit ?: l?.bytes
            if (bytes != null) {
                waiter?.done?.invoke(LinkPort.Cover.Bytes(bytes))
                show(key, bytes, slot == Thumbs.NOW_PLAYING, slot == Thumbs.MEDIA)
                l?.let { stash(key, false, album, px, it) }
                return
            }
            if (!thumbs.known) {
                waiter?.done?.invoke(LinkPort.Cover.Again)
                return
            }
            Want(track, px, album).also { wants[key] = it }
        }
        album?.let { w.album = it }
        waiter?.let { w.waiters += it }
        when (slot) {
            Thumbs.NOW_PLAYING -> {
                if (waiter == null) w.pinned = true
                if (nowWant !== w) {
                    nowWant?.let { lose(it) }
                    nowWant = w
                    w.np = true
                    flight?.takeIf { it.want === w }?.cut = false
                }
            }
            Thumbs.MEDIA -> if (mediaWant !== w) {
                mediaWant?.let {
                    it.media = false
                    mediaWant = null
                    drop(it)
                }
                mediaWant = w
                w.media = true
            }
        }
        pump()
    }

    private fun lose(w: Want) {
        w.np = false
        w.pinned = false
        nowWant = null
        val f = flight
        if (f != null && f.want === w) {
            if (!w.media) f.cut = true
        } else if (queued(w)) {
            reply(w, LinkPort.Cover.Again)
        }
        drop(w)
    }

    private fun cancel(key: String, waiter: Waiter) {
        val w = wants[key] ?: return
        if (!w.waiters.remove(waiter)) return
        if (w.waiters.isEmpty() && w.np && !w.pinned) {
            w.np = false
            if (nowWant === w) nowWant = null
        }
        drop(w)
    }

    private fun drop(w: Want) {
        if (w.waiters.isEmpty() && !w.np && !w.media && w.due == null && !w.owned && flight?.want !== w) remove(w)
    }

    private fun remove(w: Want) {
        if (wants[w.key] === w) wants.remove(w.key)
        if (nowWant === w) nowWant = null
        if (mediaWant === w) mediaWant = null
        w.np = false
        w.pinned = false
        w.media = false
    }

    private fun answer(w: Want, c: LinkPort.Cover) {
        remove(w)
        reply(w, c)
    }

    private fun reply(w: Want, c: LinkPort.Cover) {
        val l = w.waiters.toList()
        w.waiters.clear()
        for (x in l) x.done(c)
    }

    private fun end(keep: Boolean) {
        gen++
        val all = wants.values.toList()
        wants.clear()
        recent.clear()
        nowWant = null
        mediaWant = null
        lates.clear()
        round++
        checks.clear()
        unchecked.clear()
        for (w in all) {
            settle(w, Fill.Ended(if (keep) "closed" else "boot"))
            w.owned = false
            if (keep && keeps(w)) kept(w) else answer(w, LinkPort.Cover.Again)
        }
    }

    private fun keeps(w: Want) = w.np && w.waiters.isNotEmpty()

    private fun kept(w: Want) {
        w.media = false
        w.pinned = false
        w.due = null
        w.late = null
        w.tries = 0
        w.hold = Hold.REV
        wants[w.key] = w
        nowWant = w
        log("thumb ${w.key} kept for the next session")
    }

    private fun pump() {
        if (flight != null) return
        val s = link() ?: return
        val w = pick(now()) ?: return
        w.due = null
        w.late = null
        val f = Flight(w, gen, card().epoch, s, scope())
        flight = f
        val have = when {
            w.fresh -> null
            w.check != null -> thumbs.namedCrc(w.key)
            w.named != null -> null
            else -> w.album?.let { thumbs.have(it, w.px) }
        }
        w.fresh = false
        gets.execute { get(f, have) }
    }

    private fun pick(now: Long): Want? {
        nowWant?.takeIf { queued(it) }?.let { return it }
        mediaWant?.takeIf { queued(it) }?.let { return it }
        wants.values.lastOrNull { queued(it) && (it.waiters.isNotEmpty() || it.bg == null && !it.owned) }?.let { return it }
        var soon: Long? = null
        for (w in wants.values) {
            val at = askAt(w) ?: continue
            if (at <= now) return w
            soon = minOf(soon ?: at, at)
        }
        wants.values.firstOrNull { queued(it) && it.bg != null }?.let { if (calmIn(now) == 0L) return it else unready(it) }
        soon?.let { at ->
            wake?.cancel(false)
            wake = exec.schedule({ pump() }, (at - now).coerceAtLeast(1), TimeUnit.MILLISECONDS)
        }
        return null
    }

    private fun queued(w: Want) = w.due == null && w.hold == null

    private fun unready(w: Want) {
        w.check?.takeIf { it.round == round }?.let { checks[w.key] = it }
        settle(w, Fill.Wait)
        if (!fore(w)) remove(w)
    }

    private fun askAt(w: Want): Long? {
        val due = w.due ?: return null
        if (w.owned) return null
        var at = maxOf(due, w.late ?: due)
        if (w.waiters.isEmpty() && !w.np && !w.media) pace.next(true)?.let { at = maxOf(at, it) }
        return at
    }

    private fun get(f: Flight, have: Long?) {
        val w = f.want
        val g = ArtGet(f.session, { f.cut })
        var r: ArtGet.Outcome? = null
        var file: File? = null
        try {
            r = g.run(w.track, w.px, have)
            val got = r
            if (got is ArtGet.Outcome.Image) {
                file = try {
                    thumbs.store(if (w.named != null) thumbs.namedFile(got.crc, got.jpeg.size.toLong()) else thumbs.file(got.crc), got.jpeg)
                } catch (e: IOException) {
                    log("thumb ${w.key} not saved: ${e.message}")
                    null
                }
            }
        } catch (e: RuntimeException) {
            log("thumb ${w.key}: $e")
        } finally {
            val end = now()
            val sent = g.sentAt ?: end
            exec.execute { ended(f, r, file, sent, end) }
        }
    }

    private fun ended(f: Flight, r: ArtGet.Outcome?, saved: File?, sent: Long, end: Long) {
        flight = null
        val file = saved?.takeIf { it.isFile }
        file?.let { thumbs.stored(it) }
        val w = f.want
        if (fore(w)) foreAt = end
        log("thumb ${w.key} -> ${r?.javaClass?.simpleName?.lowercase() ?: "error"}${(r as? ArtGet.Outcome.Failed)?.let { " ${it.code}" } ?: ""} ${end - sent} ms")
        try {
            if (r is ArtGet.Outcome.Image && file != null && w.named != null) thumbs.putNamed(w.key, r.crc, r.jpeg.size.toLong(), f.scope)
            if (f.gen == gen && wants[w.key] === w) outcome(f, w, r, file, sent, end) else if (wants[w.key] === w) drop(w)
        } catch (e: RuntimeException) {
            log("thumb ${w.key} ending: $e")
            answer(w, LinkPort.Cover.Again)
            settle(w, Fill.Skipped)
        }
        if (w.owned && w.bg == null && w.due == null && wants[w.key] === w && !fore(w)) {
            w.owned = false
            remove(w)
        }
        if (file != null) trim()
        pump()
        if (flight == null) onIdle?.invoke()
    }

    private fun trim() {
        if (trimming || !thumbs.trim(Thumbs.STEP)) return
        trimming = true
        exec.execute {
            trimming = false
            trim()
        }
    }

    private fun outcome(f: Flight, w: Want, r: ArtGet.Outcome?, file: File?, sent: Long, end: Long) {
        val c = card()
        val moved = f.epoch < c.epoch
        val code = (r as? ArtGet.Outcome.Failed)?.code
        if (r is ArtGet.Outcome.Timeout || code == Err.busy) {
            park(w, r is ArtGet.Outcome.Timeout || end - sent >= Proto.requestTimeoutMs / 2, sent, end)
            return
        }
        pace.ended(end, end - sent)
        if (w.owned) bgAt = end + maxOf(Proto.imgRefetchGapMs.toLong(), end - sent)
        when {
            r is ArtGet.Outcome.Image -> {
                pace.reset()
                unlate(w.key)
                if (file != null && w.named == null) thumbs.put(w.key, w.album, w.px, r.crc)
                if (w.owned) log("${if (w.check != null) "check" else "fill"} ${w.key} ${r.jpeg.size} bytes ${end - sent} ms")
                if (w.check != null && file != null) stale(w)
                served(w, r.jpeg)
                settle(w, if (file != null) Fill.Got else Fill.Unsaved)
                land(f, w, r.crc, r.jpeg)
            }
            r is ArtGet.Outcome.Have -> {
                pace.reset()
                val bytes = if (w.named != null) thumbs.readNamed(w.key) else thumbs.read(thumbs.file(r.crc))
                if (bytes != null) {
                    if (w.named == null) thumbs.put(w.key, w.album, w.px, r.crc) else f.scope?.let { thumbs.rescope(w.key, it) }
                    if (w.check != null) log("check ${w.key} have")
                    served(w, bytes)
                    settle(w, Fill.Got)
                    land(f, w, r.crc, bytes)
                } else {
                    if (w.named == null) thumbs.gone(w.album, w.px, r.crc)
                    w.fresh = true
                }
            }
            moved && (code == Err.noCard || code == Err.notFound) -> {}
            code == Err.noCard || code == Err.notFound && c.down -> {
                if (w.check != null) checks.clear()
                val owned = w.owned
                settle(w, Fill.Ended("card"))
                if (owned && !fore(w)) remove(w) else w.hold = Hold.CARD
            }
            code == Err.notFound -> {
                unlate(w.key)
                thumbs.miss(w.key)
                if (w.check != null) {
                    thumbs.dropNamed(w.key)
                    stale(w)
                }
                answer(w, LinkPort.Cover.None)
                settle(w, Fill.Missed)
            }
            code == Err.noLibrary && w.named != null -> {
                if (w.check != null) checks.clear()
                answer(w, LinkPort.Cover.Again)
                settle(w, Fill.Ended("noLibrary"))
            }
            code == Err.noLibrary -> w.hold = Hold.REV
            r == ArtGet.Outcome.Cancelled && (w.np || w.media) -> {}
            r == ArtGet.Outcome.Closed && keeps(w) -> if (link().let { it == null || it === f.session }) w.hold = Hold.REV
            else -> {
                answer(w, LinkPort.Cover.Again)
                settle(w, when {
                    code == Err.staleRev -> Fill.Ended("staleRev")
                    r == ArtGet.Outcome.Closed -> Fill.Ended("closed")
                    else -> Fill.Skipped
                })
            }
        }
    }

    private fun park(w: Want, late: Boolean, sent: Long, end: Long) {
        val step = pace.backoff()
        val len = if (late) Proto.requestTimeoutMs + step else end - sent
        pace.ended(end, len)
        stepAt = maxOf(stepAt, end + step)
        if (late) lates[w.key] = end + Proto.requestTimeoutMs + step else unlate(null)
        if (w.named != null) reply(w, LinkPort.Cover.Again)
        w.tries++
        val c = w.check
        if (w.owned && c != null) {
            bgAt = end + maxOf(Proto.imgRefetchGapMs.toLong(), len)
            if (late) c.lates++ else c.busy++
            when {
                c.lates >= 2 || c.busy > BUSY_TRIES -> {
                    unchecked += "${w.key} ${c.scope}"
                    log("check ${w.key} dropped after ${c.lates} late ${c.busy} busy")
                }
                c.round == round -> checks[w.key] = c
            }
            settle(w, Fill.Parked(late))
            w.owned = false
            remove(w)
            return
        }
        if (w.owned) {
            bgAt = end + maxOf(Proto.imgRefetchGapMs.toLong(), len)
            w.due = end + step
            w.late = if (late) end + Proto.requestTimeoutMs + step else null
            log("fill ${w.key} ${if (late) "late" else "held"}, parked ${(w.late ?: w.due!!) - end} ms")
            val waiting = w.bg != null
            settle(w, Fill.Parked(late))
            if (!waiting) expire(w)
            return
        }
        if (w.waiters.isEmpty() && w.tries > BUSY_TRIES) {
            log("thumb ${w.key} dropped after ${w.tries} busy")
            remove(w)
            return
        }
        w.due = end + step
        w.late = if (late) end + Proto.requestTimeoutMs + step else null
        log("thumb ${w.key} ${if (late) "late" else "held"}, parked ${(w.late ?: w.due!!) - end} ms")
    }

    private fun unlate(key: String?) {
        if (key == null) {
            lates.clear()
            for (w in wants.values) w.late = null
        } else {
            lates.remove(key)
            wants[key]?.late = null
        }
    }

    private fun land(f: Flight, w: Want, crc: Long, bytes: ByteArray) {
        val l = Landed(crc, bytes, f.gen, f.epoch, f.scope)
        recent[Thumbs.key(w.track, w.px)] = l
        for (t in wants.values.filter { it !== w && it.track == w.track && it.px == w.px && it.check == null }) {
            log("thumb ${t.key} from its twin")
            unlate(t.key)
            served(t, bytes)
            settle(t, if (stash(t.key, t.named != null, t.album, t.px, l)) Fill.Got else Fill.Unsaved)
        }
    }

    private fun twinOf(track: Long, px: Int): Landed? = recent[Thumbs.key(track, px)]?.takeIf { it.gen == gen && it.epoch == card().epoch && it.scope == scope() }

    private fun stash(key: String, named: Boolean, album: String?, px: Int, l: Landed): Boolean {
        val len = l.bytes.size.toLong()
        return try {
            thumbs.stored(thumbs.store(if (named) thumbs.namedFile(l.crc, len) else thumbs.file(l.crc), l.bytes))
            if (named) thumbs.putNamed(key, l.crc, len, l.scope) else thumbs.put(key, album, px, l.crc)
            trim()
            true
        } catch (e: IOException) {
            log("thumb $key not saved: ${e.message}")
            false
        }
    }

    private fun served(w: Want, bytes: ByteArray) {
        val np = w.np
        val media = w.media
        answer(w, LinkPort.Cover.Bytes(bytes))
        show(w.key, bytes, np, media)
    }

    private fun show(k: String, bytes: ByteArray, np: Boolean, media: Boolean) {
        if (!np && !media) return
        try {
            decoded(k, bytes, np, media)
        } catch (e: RuntimeException) {
            log("thumb $k not shown: $e")
        }
    }

    private fun decoded(k: String, bytes: ByteArray, np: Boolean, media: Boolean) {
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
        if (media) {
            val px = MediaLink.ART_PX
            val m = if (b.width <= px) b else Bitmap.createScaledBitmap(b, px, (px * b.height / b.width).coerceAtLeast(1), true)
            synchronized(this.media) { this.media[k] = m }
            onMedia?.invoke()
        }
        if (np) {
            order.remove(k)
            order += k
            while (order.size > KEEP) images.remove(order.removeAt(0))
            images[k] = b.asImageBitmap()
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        private const val KEEP = 24
        private const val MEDIA_KEEP = 4
        private const val RECENT = 4
        private const val BUSY_TRIES = 3
    }
}
