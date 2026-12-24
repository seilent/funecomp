package net.seilent.funecomp.art

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

    private class Check(val track: Long, val stamp: Long, val artId: Long, val scope: String, val round: Int) {
        var lates = 0
        var busy = 0
    }

    private class Want(val track: Long, val px: Int, var album: String?, val named: Long? = null, val artId: Long = 0L, val scope: String? = null) {
        val key = if (named != null) Thumbs.art(track, named, artId) else Thumbs.key(track, px)
        val name = Thumbs.label(key)
        val waiters = ArrayList<Waiter>()
        var np = false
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

    private class Flight(val want: Want, val gen: Int, val turn: Int, val epoch: Int, val session: Session, val scope: String?, val from: String?)

    private sealed class Landed(val gen: Int, val epoch: Int, val scope: String?) {
        class Image(val crc: Long, val bytes: ByteArray, val artId: Long, gen: Int, epoch: Int, scope: String?) : Landed(gen, epoch, scope)
        class None(gen: Int, epoch: Int, scope: String?) : Landed(gen, epoch, scope)
    }

    private val thumbs = Thumbs(dir, log)
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "thumbs").apply { isDaemon = true } }
    private val gets = Executors.newSingleThreadExecutor { Thread(it, "thumbs-get").apply { isDaemon = true } }
    private val wants = LinkedHashMap<String, Want>()
    private val checks = LinkedHashMap<String, Check>()
    private val unchecked = HashSet<String>()
    private var round = 0
    private var nowWant: Want? = null
    private var mediaWant: Want? = null
    private var flight: Flight? = null
    private var gen = 0
    private var turn = 0
    private val pace = Pace()
    private var wake: ScheduledFuture<*>? = null
    private var trimming = false
    private var foreAt = 0L
    private var stepAt = 0L
    private var bgAt = 0L
    private val lates = HashMap<String, Long>()
    private val refused = HashSet<String>()

    private val media = object : LinkedHashMap<String, Bitmap>(MEDIA_KEEP, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > MEDIA_KEEP
    }

    private val oldMedia = HashSet<String>()

    private val recent = object : LinkedHashMap<String, Landed>(RECENT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Landed>?) = size > RECENT
    }

    @Volatile var onMedia: (() -> Unit)? = null

    @Volatile var onIdle: (() -> Unit)? = null

    @Volatile var onCheck: (() -> Unit)? = null

    @Volatile var onArt: (() -> Unit)? = null

    init {
        exec.execute {
            thumbs.load()
            trim()
        }
    }

    fun media(track: Long, px: Int): Bitmap? = synchronized(media) { media[Thumbs.key(track, Thumbs.bucket(px))] }

    fun rev(key: String, libRev: Long, hello: Boolean = false) {
        exec.execute {
            val moved = thumbs.rev(key, libRev)
            if (moved) {
                turn++
                synchronized(media) { oldMedia += media.keys }
            }
            recent.clear()
            val held = wants.values.filter { it.hold == Hold.REV }
            for (w in held) w.hold = null
            if (!hello && (moved || held.isNotEmpty())) cleared()
            pump()
        }
    }

    fun boot(key: String) {
        exec.execute {
            thumbs.boot(key)
            synchronized(media) { media.clear() }
            oldMedia.clear()
            end(false)
            refused.clear()
        }
    }

    fun session() {
        exec.execute {
            thumbs.session()
            refused.clear()
        }
    }

    fun closed() {
        exec.execute { end(true) }
    }

    fun cardReady() {
        exec.execute {
            thumbs.cardReady()
            for (w in wants.values) if (w.hold == Hold.CARD) w.hold = null
            mediaWant?.let { soon(it) }
            nowWant?.let { soon(it) }
            cleared()
            pump()
        }
    }

    fun want(track: Long, px: Int, album: String?) {
        val b = Thumbs.bucket(px)
        exec.execute {
            val k = Thumbs.key(track, b)
            if (k !in oldMedia && synchronized(media) { media.containsKey(k) }) unmedia(null) else take(Thumbs.MEDIA, track, b, album, null)
        }
    }

    fun unwant() {
        if (!exec.isShutdown) exec.execute { unmedia(null) }
    }

    private fun unmedia(key: String?) {
        val w = mediaWant?.takeIf { it.key != key } ?: return
        w.media = false
        mediaWant = null
        drop(w)
    }

    fun cover(track: Long, px: Int, named: Long?, artId: Long, done: (LinkPort.Cover) -> Unit): () -> Unit {
        val b = Thumbs.bucket(px)
        val key = if (named != null) Thumbs.art(track, named, artId) else Thumbs.key(track, b)
        val waiter = Waiter(done)
        val asked = now()
        exec.execute {
            when {
                named != null -> screen(track, named, artId, key, waiter, asked)
                live() -> take(Thumbs.NOW_PLAYING, track, b, null, waiter)
                else -> {
                    refused += key
                    done(LinkPort.Cover.Again)
                }
            }
        }
        return {
            if (!exec.isShutdown) exec.execute { cancel(key, waiter) }
        }
    }

    private fun live() = art() && link() != null

    fun fill(track: Long, stamp: Long, artId: Long, done: (Fill) -> Unit) {
        val key = Thumbs.art(track, stamp, artId)
        var answered = false
        val once: (Fill) -> Unit = {
            if (!answered) {
                answered = true
                done(it)
            }
        }
        exec.execute {
            try {
                filled(track, stamp, artId, key, once)
            } catch (e: RuntimeException) {
                log("fill ${Thumbs.label(key)}: $e")
                failed(key, once)
            }
        }
    }

    fun had(track: Long, stamp: Long, artId: Long, done: (Result<Fill?>) -> Unit) = serve(done) { hadIn(Thumbs.art(track, stamp, artId)) }

    fun release(track: Long, stamp: Long, artId: Long) {
        if (!exec.isShutdown) exec.execute { released(Thumbs.art(track, stamp, artId)) }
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
                log("check ${key?.let { Thumbs.label(it) }}: $e")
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

    private fun recheck(track: Long, stamp: Long, artId: Long, key: String) {
        val s = scope() ?: return
        if (!live() || thumbs.scoped(key, s) || wants.containsKey(key) || "$key $s" in unchecked) return
        val c = checks.remove(key)?.takeIf { it.scope == s }
        checks[key] = c ?: Check(track, stamp, artId, s, round)
        if (c != null) return
        log("check ${Thumbs.label(key)} queued")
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
        wants[key] = Want(c.track, Proto.artMaxPx, null, c.stamp, c.artId, s).also {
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
        onArt?.invoke()
    }

    private fun replied(r: ArtGet.Outcome): Long = 0L

    private fun bind(w: Want, artId: Long, crc: Long, len: Long, at: String?) {
        if (w.artId == 0L) {
            thumbs.putNamed(w.key, crc, len, at)
            return
        }
        if (artId != 0L) thumbs.putPic(artId, crc, len)
        if (artId == w.artId) {
            thumbs.dropNamed(w.key)
            return
        }
        if (at == null || artId != 0L && (at != w.scope || at != scope())) return
        thumbs.putNamed(w.key, crc, len, at.takeIf { artId == 0L })
        log("art album fallback ${java.lang.Long.toUnsignedString(w.track)}${if (artId == 0L) " no id" else ""}")
    }

    private fun hadIn(key: String): Fill? = when {
        thumbs.holds(key) -> Fill.Cached
        thumbs.missed(key) -> Fill.Missed
        else -> null
    }

    private fun filled(track: Long, stamp: Long, artId: Long, key: String, done: (Fill) -> Unit) {
        val w = wants[key]
        val had = hadIn(key)
        when {
            had != null -> done(had)
            !live() -> done(Fill.Ended("no link"))
            w?.hold != null -> done(Fill.Ended("card"))
            w == null -> {
                wants[key] = Want(track, Proto.artMaxPx, null, stamp, artId, scope()).also {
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

    private fun screen(track: Long, stamp: Long, artId: Long, key: String, waiter: Waiter, asked: Long) {
        val bytes = thumbs.readNamed(key)
        val w = wants[key]
        foreAt = now()
        val l = if (bytes == null && w == null) twinOf(track, Proto.artMaxPx) else null
        when {
            bytes != null -> {
                log("thumb ${Thumbs.label(key)} hit ${foreAt - asked} ms")
                waiter.done(LinkPort.Cover.Bytes(bytes))
                recheck(track, stamp, artId, key)
            }
            !live() || w?.due != null -> {
                if (w != null && w.owned && w.bg == null && live()) {
                    w.owned = false
                    pump()
                }
                refused += key
                waiter.done(LinkPort.Cover.Again)
            }
            l is Landed.Image -> {
                log("thumb ${Thumbs.label(key)} from its twin ${foreAt - asked} ms")
                waiter.done(LinkPort.Cover.Bytes(l.bytes))
                stash(Want(track, Proto.artMaxPx, null, stamp, artId, scope()), l)
            }
            l is Landed.None -> {
                log("thumb ${Thumbs.label(key)} none from its twin ${foreAt - asked} ms")
                thumbs.miss(key)
                landed(key)
                waiter.done(LinkPort.Cover.None)
            }
            thumbs.missed(key) -> waiter.done(LinkPort.Cover.None)
            w == null -> {
                wants[key] = Want(track, Proto.artMaxPx, null, stamp, artId, scope()).also { it.waiters += waiter }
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
        if (slot == Thumbs.MEDIA) unmedia(key)
        if (thumbs.missed(key)) {
            waiter?.done?.invoke(LinkPort.Cover.None)
            return
        }
        val w = wants[key] ?: run {
            val hit = thumbs.read(key)
            val l = if (hit == null) twinOf(track, px) else null
            if (l is Landed.None) {
                log("thumb $key none from its twin")
                none(key)
                landed(key)
                waiter?.done?.invoke(LinkPort.Cover.None)
                return
            }
            val twin = l as? Landed.Image
            val bytes = hit ?: twin?.bytes
            if (bytes != null) {
                waiter?.done?.invoke(LinkPort.Cover.Bytes(bytes))
                show(key, bytes, slot == Thumbs.MEDIA)
                twin?.let { stash(Want(track, px, album), it) }
                return
            }
            if (!thumbs.known) {
                if (waiter != null) refused += key
                waiter?.done?.invoke(LinkPort.Cover.Again)
                return
            }
            Want(track, px, album).also { wants[key] = it }
        }
        album?.let { w.album = it }
        waiter?.let {
            w.waiters += it
            soon(w)
        }
        when (slot) {
            Thumbs.NOW_PLAYING -> {
                if (nowWant !== w) {
                    nowWant?.let { lose(it) }
                    nowWant = w
                    w.np = true
                }
            }
            Thumbs.MEDIA -> {
                mediaWant = w
                w.media = true
            }
        }
        pump()
    }

    private fun soon(w: Want) {
        if (w.late == null && !w.owned) w.due = null
    }

    private fun lose(w: Want) {
        w.np = false
        nowWant = null
        drop(w)
    }

    private fun cancel(key: String, waiter: Waiter) {
        val w = wants[key] ?: return
        if (!w.waiters.remove(waiter)) return
        if (w.waiters.isEmpty() && w.np) {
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
        w.media = false
    }

    private fun answer(w: Want, c: LinkPort.Cover) {
        remove(w)
        if (c == LinkPort.Cover.Again && w.waiters.isNotEmpty()) refused += w.key
        reply(w, c)
    }

    private fun reply(w: Want, c: LinkPort.Cover) {
        val l = w.waiters.toList()
        w.waiters.clear()
        for (x in l) x.done(c)
    }

    private fun landed(key: String) {
        if (refused.remove(key)) onArt?.invoke()
    }

    private fun cleared() {
        if (refused.isEmpty()) return
        refused.clear()
        onArt?.invoke()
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
        w.due = null
        w.late = null
        w.tries = 0
        w.hold = Hold.REV
        wants[w.key] = w
        nowWant = w
        log("thumb ${w.name} kept for the next session")
    }

    private fun pump() {
        if (flight != null) return
        val s = link() ?: return
        val w = pick(now()) ?: return
        w.due = null
        w.late = null
        val from = w.named?.takeIf { w.artId != 0L && w.check == null && !w.fresh }?.let { Thumbs.named(w.track, it) }?.takeIf(thumbs::holds)
        val f = Flight(w, gen, turn, card().epoch, s, scope(), from)
        flight = f
        val have = when {
            w.fresh -> null
            w.check != null -> thumbs.namedCrc(w.key)
            w.named != null -> from?.let(thumbs::namedCrc)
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
        val g = ArtGet(f.session)
        var r: ArtGet.Outcome? = null
        var file: File? = null
        try {
            r = g.run(w.track, w.px, have)
            val got = r
            if (got is ArtGet.Outcome.Image) {
                file = try {
                    thumbs.store(if (w.named != null) thumbs.namedFile(got.crc, got.jpeg.size.toLong()) else thumbs.file(got.crc), got.jpeg)
                } catch (e: IOException) {
                    log("thumb ${w.name} not saved: ${e.message}")
                    null
                }
            }
        } catch (e: RuntimeException) {
            log("thumb ${w.name}: $e")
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
        log("thumb ${w.name} -> ${r?.javaClass?.simpleName?.lowercase() ?: "error"}${(r as? ArtGet.Outcome.Failed)?.let { " ${it.code}" } ?: ""} ${end - sent} ms")
        try {
            if (r is ArtGet.Outcome.Image && file != null && w.named != null) {
                bind(w, replied(r), r.crc, r.jpeg.size.toLong(), f.scope)
                landed(w.key)
                if (w.check != null) stale(w)
            }
            if (f.gen == gen && wants[w.key] === w) outcome(f, w, r, file, sent, end) else if (wants[w.key] === w) drop(w)
        } catch (e: RuntimeException) {
            log("thumb ${w.name} ending: $e")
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
            w.named == null && f.turn != turn && (r is ArtGet.Outcome.Image || r is ArtGet.Outcome.Have || code == Err.notFound || code == Err.staleRev || code == Err.noLibrary) -> {
                if (code == null) pace.reset()
                unlate(w.key)
                w.fresh = true
                log("thumb ${w.name} asked again, the library moved")
                drop(w)
            }
            r is ArtGet.Outcome.Image -> {
                pace.reset()
                unlate(w.key)
                if (file != null && w.named == null) {
                    thumbs.put(w.key, w.album, w.px, r.crc)
                    landed(w.key)
                }
                if (w.owned) log("${if (w.check != null) "check" else "fill"} ${w.name} ${r.jpeg.size} bytes ${end - sent} ms")
                served(w, r.jpeg)
                settle(w, if (file != null) Fill.Got else Fill.Unsaved)
                land(f, w, r.crc, r.jpeg, replied(r))
            }
            r is ArtGet.Outcome.Have -> {
                pace.reset()
                val bytes = if (w.named != null) thumbs.readNamed(f.from ?: w.key) else thumbs.read(thumbs.file(r.crc))
                if (bytes != null) {
                    when {
                        w.named == null -> thumbs.put(w.key, w.album, w.px, r.crc)
                        w.artId == 0L || w.check != null && replied(r) == 0L -> f.scope?.let { thumbs.rescope(w.key, it) }
                        else -> bind(w, replied(r), r.crc, bytes.size.toLong(), f.scope)
                    }
                    landed(w.key)
                    if (w.check != null) log("check ${w.name} have")
                    served(w, bytes)
                    settle(w, Fill.Got)
                    land(f, w, r.crc, bytes, replied(r))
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
                none(w.key)
                landed(w.key)
                if (w.check != null) {
                    thumbs.dropNamed(w.key)
                    stale(w)
                }
                answer(w, LinkPort.Cover.None)
                settle(w, Fill.Missed)
                lack(f, w)
            }
            code == Err.noLibrary && w.named != null -> {
                if (w.check != null) checks.clear()
                answer(w, LinkPort.Cover.Again)
                settle(w, Fill.Ended("noLibrary"))
            }
            code == Err.noLibrary -> w.hold = Hold.REV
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
        if (w.named != null) {
            if (w.waiters.isNotEmpty()) refused += w.key
            reply(w, LinkPort.Cover.Again)
        }
        w.tries++
        val c = w.check
        if (w.owned && c != null) {
            bgAt = end + maxOf(Proto.imgRefetchGapMs.toLong(), len)
            if (late) c.lates++ else c.busy++
            when {
                c.lates >= 2 || c.busy > BUSY_TRIES -> {
                    unchecked += "${w.key} ${c.scope}"
                    log("check ${w.name} dropped after ${c.lates} late ${c.busy} busy")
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
            log("fill ${w.name} ${if (late) "late" else "held"}, parked ${(w.late ?: w.due!!) - end} ms")
            val waiting = w.bg != null
            settle(w, Fill.Parked(late))
            if (!waiting) expire(w)
            return
        }
        if (w.waiters.isEmpty() && (late || !w.media) && w.tries > BUSY_TRIES) {
            log("thumb ${w.name} dropped after ${w.tries} busy")
            remove(w)
            return
        }
        w.due = end + step
        w.late = if (late) end + Proto.requestTimeoutMs + step else null
        log("thumb ${w.name} ${if (late) "late" else "held"}, parked ${(w.late ?: w.due!!) - end} ms")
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

    private fun land(f: Flight, w: Want, crc: Long, bytes: ByteArray, artId: Long) {
        val l = Landed.Image(crc, bytes, artId, f.gen, f.epoch, f.scope)
        recent[Thumbs.key(w.track, w.px)] = l
        for (t in twins(f, w, artId)) {
            log("thumb ${t.name} from its twin")
            unlate(t.key)
            served(t, bytes)
            settle(t, if (stash(t, l)) Fill.Got else Fill.Unsaved)
        }
    }

    private fun lack(f: Flight, w: Want) {
        recent[Thumbs.key(w.track, w.px)] = Landed.None(f.gen, f.epoch, f.scope)
        for (t in twins(f, w, 0L)) {
            log("thumb ${t.name} none from its twin")
            unlate(t.key)
            none(t.key)
            landed(t.key)
            answer(t, LinkPort.Cover.None)
            settle(t, Fill.Missed)
        }
    }

    private fun twins(f: Flight, w: Want, artId: Long) = wants.values.filter {
        it !== w && it.px == w.px && it.check == null && (it.named != null || f.turn == turn) && when {
            it.artId == 0L -> it.track == w.track
            else -> it.artId == artId || it.track == w.track && it.scope == f.scope && f.scope == scope()
        }
    }

    private fun twinOf(track: Long, px: Int): Landed? = recent[Thumbs.key(track, px)]?.takeIf { it.gen == gen && it.epoch == card().epoch && it.scope == scope() }

    private fun stash(w: Want, l: Landed.Image): Boolean {
        val len = l.bytes.size.toLong()
        return try {
            thumbs.stored(thumbs.store(if (w.named != null) thumbs.namedFile(l.crc, len) else thumbs.file(l.crc), l.bytes))
            if (w.named != null) bind(w, l.artId, l.crc, len, l.scope) else thumbs.put(w.key, w.album, w.px, l.crc)
            landed(w.key)
            trim()
            true
        } catch (e: IOException) {
            log("thumb ${w.name} not saved: ${e.message}")
            false
        }
    }

    private fun none(key: String) {
        thumbs.miss(key)
        if (!oldMedia.remove(key)) return
        synchronized(media) { media.remove(key) }
        onMedia?.invoke()
    }

    private fun served(w: Want, bytes: ByteArray) {
        val media = w.media
        answer(w, LinkPort.Cover.Bytes(bytes))
        show(w.key, bytes, media)
    }

    private fun show(k: String, bytes: ByteArray, media: Boolean) {
        if (!media) return
        try {
            decoded(k, bytes)
        } catch (e: RuntimeException) {
            log("thumb $k not shown: $e")
        }
    }

    private fun decoded(k: String, bytes: ByteArray) {
        oldMedia -= k
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (b == null) {
            if (synchronized(media) { media.remove(k) } != null) onMedia?.invoke()
            return
        }
        val px = MediaLink.ART_PX
        val m = if (b.width <= px) b else Bitmap.createScaledBitmap(b, px, (px * b.height / b.width).coerceAtLeast(1), true)
        synchronized(media) { media[k] = m }
        onMedia?.invoke()
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        private const val MEDIA_KEEP = 4
        private const val RECENT = 4
        private const val BUSY_TRIES = 3
    }
}
