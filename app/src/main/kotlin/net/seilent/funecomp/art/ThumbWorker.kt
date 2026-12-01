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
    private val log: (String) -> Unit = {},
) {
    private class Waiter(val done: (LinkPort.Cover) -> Unit)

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
    }

    private enum class Hold { CARD, REV }

    private class Flight(val want: Want, val gen: Int, val epoch: Int, val session: Session) {
        @Volatile var cut = false
    }

    private val thumbs = Thumbs(dir, log)
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "thumbs").apply { isDaemon = true } }
    private val gets = Executors.newSingleThreadExecutor { Thread(it, "thumbs-get").apply { isDaemon = true } }
    private val order = ArrayList<String>()
    private val wants = LinkedHashMap<String, Want>()
    private var nowWant: Want? = null
    private var mediaWant: Want? = null
    private var flight: Flight? = null
    private var gen = 0
    private val pace = Pace()
    private var wake: ScheduledFuture<*>? = null
    private var trimming = false

    private val media = object : LinkedHashMap<String, Bitmap>(MEDIA_KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > MEDIA_KEEP
    }

    val images = mutableStateMapOf<String, ImageBitmap>()

    @Volatile var onMedia: (() -> Unit)? = null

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
        exec.execute {
            when {
                named != null -> screen(track, named, key, waiter)
                live() -> take(Thumbs.NOW_PLAYING, track, b, null, waiter)
                else -> done(LinkPort.Cover.Again)
            }
        }
        return {
            if (!exec.isShutdown) exec.execute { cancel(key, waiter) }
        }
    }

    private fun live() = art() && link() != null

    private fun screen(track: Long, stamp: Long, key: String, waiter: Waiter) {
        val bytes = thumbs.readNamed(key)
        val w = wants[key]
        when {
            bytes != null -> waiter.done(LinkPort.Cover.Bytes(bytes))
            !live() || w?.due != null -> waiter.done(LinkPort.Cover.Again)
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
            val bytes = thumbs.read(key)
            if (bytes != null) {
                waiter?.done?.invoke(LinkPort.Cover.Bytes(bytes))
                show(key, bytes, slot == Thumbs.NOW_PLAYING, slot == Thumbs.MEDIA)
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
        if (w.waiters.isEmpty() && !w.np && !w.media && w.due == null && flight?.want !== w) remove(w)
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
        nowWant = null
        mediaWant = null
        for (w in all) if (keep && keeps(w)) kept(w) else answer(w, LinkPort.Cover.Again)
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
        val f = Flight(w, gen, card().epoch, s)
        flight = f
        val have = if (w.fresh || w.named != null) null else w.album?.let { thumbs.have(it, w.px) }
        w.fresh = false
        gets.execute { get(f, have) }
    }

    private fun pick(now: Long): Want? {
        nowWant?.takeIf { queued(it) }?.let { return it }
        mediaWant?.takeIf { queued(it) }?.let { return it }
        wants.values.lastOrNull { queued(it) }?.let { return it }
        var soon: Long? = null
        for (w in wants.values) {
            val at = askAt(w) ?: continue
            if (at <= now) return w
            soon = minOf(soon ?: at, at)
        }
        soon?.let { at ->
            wake?.cancel(false)
            wake = exec.schedule({ pump() }, (at - now).coerceAtLeast(1), TimeUnit.MILLISECONDS)
        }
        return null
    }

    private fun queued(w: Want) = w.due == null && w.hold == null

    private fun askAt(w: Want): Long? {
        val due = w.due ?: return null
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
        if (r is ArtGet.Outcome.Image && file != null && w.named != null) thumbs.putNamed(w.key, r.crc, r.jpeg.size.toLong())
        log("thumb ${w.key} -> ${r?.javaClass?.simpleName?.lowercase() ?: "error"}${(r as? ArtGet.Outcome.Failed)?.let { " ${it.code}" } ?: ""} ${end - sent} ms")
        try {
            if (f.gen == gen && wants[w.key] === w) outcome(f, w, r, file, sent, end) else if (wants[w.key] === w) drop(w)
        } catch (e: RuntimeException) {
            log("thumb ${w.key} ending: $e")
            answer(w, LinkPort.Cover.Again)
        }
        if (file != null) trim()
        pump()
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
        when {
            r is ArtGet.Outcome.Image -> {
                pace.reset()
                unlate()
                if (file != null && w.named == null) thumbs.put(w.key, w.album, w.px, r.crc)
                served(w, r.jpeg)
            }
            r is ArtGet.Outcome.Have -> {
                pace.reset()
                val bytes = if (w.named != null) thumbs.readNamed(w.key) else thumbs.read(thumbs.file(r.crc))
                if (bytes != null) {
                    if (w.named == null) thumbs.put(w.key, w.album, w.px, r.crc)
                    served(w, bytes)
                } else {
                    if (w.named == null) thumbs.gone(w.album, w.px, r.crc)
                    w.fresh = true
                }
            }
            moved && (code == Err.noCard || code == Err.notFound) -> {}
            code == Err.noCard || code == Err.notFound && c.down -> w.hold = Hold.CARD
            code == Err.notFound -> {
                unlate()
                thumbs.miss(w.key)
                answer(w, LinkPort.Cover.None)
            }
            code == Err.noLibrary && w.named != null -> answer(w, LinkPort.Cover.Again)
            code == Err.noLibrary -> w.hold = Hold.REV
            r == ArtGet.Outcome.Cancelled && (w.np || w.media) -> {}
            r == ArtGet.Outcome.Closed && keeps(w) -> if (link().let { it == null || it === f.session }) w.hold = Hold.REV
            else -> answer(w, LinkPort.Cover.Again)
        }
    }

    private fun park(w: Want, late: Boolean, sent: Long, end: Long) {
        val step = pace.backoff()
        pace.ended(end, if (late) Proto.requestTimeoutMs + step else end - sent)
        if (!late) unlate()
        if (w.named != null) reply(w, LinkPort.Cover.Again)
        w.tries++
        if (w.waiters.isEmpty() && w.tries > BUSY_TRIES) {
            log("thumb ${w.key} dropped after ${w.tries} busy")
            remove(w)
            return
        }
        w.due = end + step
        w.late = if (late) end + Proto.requestTimeoutMs + step else null
        log("thumb ${w.key} ${if (late) "late" else "held"}, parked ${(w.late ?: w.due!!) - end} ms")
    }

    private fun unlate() {
        for (w in wants.values) w.late = null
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
        private const val BUSY_TRIES = 3
    }
}
