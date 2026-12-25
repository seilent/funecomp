package net.seilent.funecomp.linkapi

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.Live
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.QpGetReply
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.keyLines
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Card
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Expired
import net.seilent.funekit.api.FailFast
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.LibraryState
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.NoCard
import net.seilent.funekit.api.NoSpace
import net.seilent.funekit.api.Page
import net.seilent.funekit.api.Refused
import net.seilent.funekit.api.ScanProgress
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume

internal class Fail(val code: Int, val text: String?) : Exception(text ?: "error $code")

internal class Dropped : Exception("session changed")

internal class LibWant(val view: Int, val parent: String, val offset: Long, val count: Long) {
    val rows = HashMap<Long, LibRow>()
    var total = -1L
    var libRev: Long? = null
    var snapRev: Long? = null
    var sections: List<LibSection> = emptyList()

    fun take(l: Lib) {
        total = l.page.total
        libRev = l.libRev
        snapRev = l.snapRev
        if (l.page.offset == offset && l.sections.isNotEmpty()) sections = l.sections
        l.rows.forEachIndexed { i, r ->
            val at = l.page.offset + i
            if (at >= offset && at < offset + count) rows[at] = r
        }
    }
}

internal class QueueWant(val offset: Long, val count: Long) {
    val items = HashMap<Long, QueueItem>()
    var total = -1L
    var rev = -1L

    fun take(q: Queue) {
        if (rev != q.rev) items.clear()
        total = q.page.total
        rev = q.rev
        q.items.forEachIndexed { i, it ->
            val at = q.page.offset + i
            if (at >= offset && at < offset + count) items[at] = it
        }
    }
}

internal class Walk {
    val lock = Mutex()
    val rows = ArrayList<Pair<Kind, Long>>()
    var revision = 0L
    var read = false
    var done = false

    fun reset() {
        rows.clear()
        read = false
        done = false
    }
}

internal class Reply(val body: Node, val lib: LibWant?, val queue: QueueWant?)

internal class Got(val result: Session.Result, val lib: LibWant?, val queue: QueueWant?)

internal data class Playing(val track: Long, val title: String, val artist: String)

internal data class Revs(val serial: Long = 0, val snap: Long = 0, val lib: Long = 0, val qp: Long = 0, val queue: Long = 0)

internal class QpKept(val serial: Long, val generation: Long, val reply: QpGetReply)

class LinkCore(
    val port: LinkPort,
    private val inbox: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } },
    internal val log: (String) -> Unit = {},
) : LinkPort.Listener {
    internal interface Watch {
        fun hello(stepped: Boolean) {}
        fun state(s: State) {}
        fun closed() {}
        fun stopped() {}
        fun scan(p: ScanProgress) {}
        fun lists(ids: Set<Long>) {}
        fun gone(playlist: Long) {}
    }

    private class Flight(val key: String?, val lib: LibWant?, val queue: QueueWant?) {
        val waiters = ArrayList<(Got) -> Unit>()
    }

    internal val ids = Ids(port.ids(), { ms, block -> after(ms, block) })
    internal val epoch = Epoch(port.ids()?.let { File(it, Epoch.FILE) })
    internal val watches = CopyOnWriteArrayList<Watch>()

    private val _generation = MutableStateFlow(0L)
    val generation: StateFlow<Long> = _generation.asStateFlow()
    internal val revs = MutableStateFlow(Revs())
    internal val libRevision = MutableStateFlow(0L)
    internal val listsRevision = MutableStateFlow(0L)
    internal val listsOn = MutableStateFlow(true)
    internal val qpRevision = MutableStateFlow(0L)
    internal val artRevision = MutableStateFlow(0L)
    @Volatile internal var qpKept: QpKept? = null
    internal val live = MutableStateFlow(0L)
    internal val cardState = MutableStateFlow(LibraryState())
    internal val scan = MutableStateFlow(ScanProgress(false, 0, false))

    @Volatile internal var hello: HelloReply? = null
        private set
    @Volatile internal var dead = 0L
        private set
    @Volatile internal var playing: Playing? = null
        private set

    private class Known(val album: Long?, val artists: String?, val albumArtist: String?)

    private class Served(val revision: Long, val rows: HashMap<Int, Long>)

    private val known = object : LinkedHashMap<Long, Known>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>?): Boolean = size > Ids.CAP
    }
    private val listed = object : LinkedHashMap<Triple<Long, Kind, Long>, LibRow>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<Long, Kind, Long>, LibRow>?): Boolean = size > Ids.CAP
    }
    private val pictures = object : LinkedHashMap<Long, LibRow>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, LibRow>?): Boolean = size > Ids.CAP
    }
    private val served = HashMap<Listing, Served>()
    private val walks = HashMap<Pair<Listing, Long>, Walk>()
    private val jumps = HashMap<Pair<Listing, Long>, Long>()
    private val flights = HashMap<String, Flight>()
    private val libWants = ArrayList<LibWant>()
    private val queueWants = ArrayList<QueueWant>()
    private val stated = ArrayList<(Boolean) -> Unit>()
    private var scanning = false
    private var found: Long? = null
    private var last: State? = null

    init {
        port.listen(this)
    }

    internal fun post(block: () -> Unit) = inbox.execute(block)

    internal fun watch(w: Watch) = post {
        watches += w
        last?.let(w::state)
    }

    internal fun after(ms: Long, block: () -> Unit) = port.after(ms) { post(block) }

    internal suspend fun pause(ms: Long) = suspendCancellableCoroutine<Unit> { c -> after(ms) { c.resume(Unit) } }

    internal fun withEpoch(rev: Long): Long = (epoch.value shl 32) or (rev and LOW)

    internal fun has(bit: Int): Boolean = hello?.let { (it.features ushr bit) and 1L == 1L } == true

    internal fun epochOf(v: Long): Long = v ushr 32

    internal fun queueRevision(rev: Long): Long = ((epoch.value and EPOCH_LOW) shl 32) or (rev and LOW) or ((revs.value.snap and SNAP_LOW) shl SNAP_SHIFT)

    internal fun queueCurrent(v: Long): Boolean = (v ushr 32) and EPOCH_LOW == epoch.value and EPOCH_LOW

    internal suspend fun awaitLive(): Long {
        live.value.takeIf { it != 0L }?.let { return it }
        if (currentCoroutineContext()[FailFast] != null) return liveNow()
        return live.first { it != 0L }
    }

    internal suspend fun liveNow(): Long {
        val now = live.value.takeIf { it != 0L } ?: suspendCancellableCoroutine { c -> post { c.resume(live.value) } }
        return now.takeIf { it != 0L } ?: throw Disconnected()
    }

    internal suspend fun <T> read(block: suspend (Long) -> T): T {
        while (true) {
            val serial = awaitLive()
            try {
                return block(serial)
            } catch (_: Dropped) {
                live.first { it != serial }
            }
        }
    }

    internal suspend fun expire(g: Long): Nothing {
        if (g > _generation.value && epochOf(g) != epoch.value) throw Expired(g)
        post { if (g > dead) dead = g }
        if (currentCoroutineContext()[FailFast] == null) {
            _generation.first { it > g }
            throw Expired(g)
        }
        val serial = live.value
        combine(_generation, live) { now, at -> now > g || serial == 0L || at != serial }.first { it }
        if (_generation.value <= g) throw Disconnected()
        throw Expired(g)
    }

    internal suspend fun ask(
        type: Int,
        payload: ByteArray,
        serial: Long,
        edit: Boolean = false,
        search: Boolean = false,
        failBusy: Boolean = false,
        lib: (() -> LibWant)? = null,
        queue: (() -> QueueWant)? = null,
        ok: (() -> Unit)? = null,
        bound: (() -> Unit)? = null,
    ): Reply {
        var waited = 0L
        var tries = 0
        while (true) {
            try {
                return once(type, payload, serial, edit, lib?.invoke(), queue?.invoke(), bound, ok)
            } catch (e: Fail) {
                if (e.code != Err.busy || e.text == CardView.REFUSED) throw e
                val next = Proto.backoffMs[minOf(tries, Proto.backoffMs.lastIndex)]
                if ((!search && tries >= 1) || cardState.value.card != Card.Present || waited + next > BUSY_MS) throw if (failBusy) e else Busy(e.text.orEmpty())
                pause(next)
                waited += next
                tries++
            }
        }
    }

    private suspend fun once(type: Int, payload: ByteArray, serial: Long, edit: Boolean, lib: LibWant?, queue: QueueWant?, bound: (() -> Unit)?, ok: (() -> Unit)?): Reply {
        val fast = currentCoroutineContext()[FailFast] != null
        val got = suspendCancellableCoroutine<Got> { c ->
            var armed: ((Boolean) -> Unit)? = null
            if (bound != null) c.invokeOnCancellation { post { armed?.let { stated.remove(it) } } }
            post {
                if (live.value != serial) {
                    c.resume(Got(Session.Result.Closed, null, null))
                } else {
                    send(type, payload, edit, lib, queue) { g ->
                        if (g.result is Session.Result.Ok) ok?.invoke()
                        if (bound == null || g.result !is Session.Result.Ok) return@send c.resume(g)
                        val w: (Boolean) -> Unit = { up -> c.resume(if (up) g else Got(Session.Result.Closed, null, null)) }
                        armed = w
                        stated += w
                        after(Proto.pushGateMs.toLong()) {
                            if (stated.remove(w)) {
                                bound()
                                w(true)
                            }
                        }
                    }
                }
            }
        }
        return when (val r = got.result) {
            is Session.Result.Ok -> Reply(r.body, got.lib, got.queue)
            is Session.Result.Failed -> throw Fail(r.error.code, r.error.text)
            Session.Result.Timeout -> throw Disconnected()
            Session.Result.Unsupported -> throw UnsupportedOperationException(Msg.info[type]?.name ?: "message $type")
            else -> if (edit || fast) throw Disconnected() else throw Dropped()
        }
    }

    private fun send(type: Int, payload: ByteArray, edit: Boolean, lib: LibWant?, queue: QueueWant?, done: (Got) -> Unit) {
        val key = if (edit) null else "$type ${payload.joinToString("") { "%02x".format(it) }}"
        key?.let { k ->
            flights[k]?.let {
                it.waiters += done
                return
            }
        }
        val f = Flight(key, lib, queue)
        f.waiters += done
        key?.let { flights[it] = f }
        lib?.let { libWants += it }
        queue?.let { queueWants += it }
        port.request(type, payload) { r ->
            post {
                landed(type, r)
                finish(f, r)
            }
        }
    }

    private fun landed(type: Int, r: Session.Result) {
        if (type != Msg.PL_EDIT || r !is Session.Result.Ok) return
        val rev = PlEditReply.from(r.body).libRev ?: return
        if (rev == revs.value.lib) return
        revs.value = revs.value.copy(lib = rev)
        revised()
    }

    private fun finish(f: Flight, r: Session.Result) {
        if (f.key != null && flights[f.key] === f) flights.remove(f.key)
        f.lib?.let { libWants.remove(it) }
        f.queue?.let { queueWants.remove(it) }
        val got = Got(r, f.lib, f.queue)
        f.waiters.forEach { it(got) }
    }

    internal fun know(track: Long, album: Long?, artists: String?, albumArtist: String?) = synchronized(known) {
        val old = known[track]
        known[track] = Known(album ?: old?.album, artists ?: old?.artists, albumArtist ?: old?.albumArtist)
    }

    internal fun albumOf(track: Long): Long? = synchronized(known) { known[track]?.album }

    internal fun artistsOf(track: Long): String? = synchronized(known) { known[track]?.artists }

    internal fun albumArtistOf(track: Long): String? = synchronized(known) { known[track]?.albumArtist }

    internal fun listed(generation: Long, kind: Kind, id: Long, r: LibRow) = synchronized(listed) { listed[Triple(generation, kind, id)] = r }

    internal fun listedRow(generation: Long, kind: Kind, id: Long): LibRow? = synchronized(listed) { listed[Triple(generation, kind, id)] }

    internal fun serve(listing: Listing, page: Page) = synchronized(served) {
        val s = served[listing]?.takeIf { it.revision == page.revision } ?: Served(page.revision, HashMap()).also { served[listing] = it }
        page.rows.forEachIndexed { i, r -> s.rows[page.offset + i] = r.id }
    }

    internal fun isLive(listing: Listing): Boolean = when (listing) {
        Listing.Playlists, is Listing.PlaylistTracks, Listing.Favorites, Listing.Pins, Listing.History, Listing.NewAlbums, Listing.Queue -> true
        else -> false
    }

    internal fun revision(listing: Listing): Long {
        val r = revs.value
        return when (listing) {
            Listing.Playlists, is Listing.PlaylistTracks -> withEpoch(r.lib) or (if (listsOn.value) 0L else OFF_MARK)
            Listing.Favorites -> withEpoch(r.lib)
            Listing.Pins, Listing.History, Listing.NewAlbums -> withEpoch(r.qp)
            Listing.Queue -> queueRevision(r.queue)
            else -> 0L
        }
    }

    internal fun walk(listing: Listing, generation: Long): Walk = synchronized(walks) {
        val g = if (isLive(listing)) _generation.value else generation
        walks.keys.removeAll { it.second < _generation.value }
        walks.getOrPut(listing to g) { Walk() }
    }

    internal fun jumped(listing: Listing, generation: Long): Long = synchronized(jumps) {
        jumps.keys.removeAll { it.second < _generation.value }
        ((jumps[listing to generation] ?: 0L) + 1).also { jumps[listing to generation] = it }
    }

    internal fun newest(listing: Listing, generation: Long, jump: Long): Boolean = synchronized(jumps) { jumps[listing to generation] == jump }

    internal fun servedRev(listing: Listing): Long? = synchronized(served) { served[listing]?.revision }

    internal fun servedRow(listing: Listing, revision: Long, index: Int): Long? = synchronized(served) {
        served[listing]?.takeIf { it.revision == revision }?.rows?.get(index)
    }

    internal suspend fun edit(type: Int, payload: ByteArray, bound: (() -> Unit)? = null): Node {
        val serial = liveNow()
        try {
            return ask(type, payload, serial, edit = true, bound = bound).body
        } catch (e: Fail) {
            throw outcome(e.code, e.text)
        }
    }

    override fun onHello(serial: Long, hello: HelloReply) = post {
        val stepped = epoch.hello(port.store, hello.bootId)
        if (stepped) dead = 0
        ids.use(port.store)
        this.hello = hello
        pictures.clear()
        listsOn.value = hello.playlistsOff != true
        last = null
        cardState.update { it.copy(cardQueue = null) }
        val old = revs.value
        revs.value = Revs(serial, hello.snapRev ?: 0, hello.libRev ?: 0, if (stepped) 0 else old.qp, if (stepped) 0 else old.queue)
        revised()
        live.value = serial
        watches.forEach { it.hello(stepped) }
        artRevision.update { it + 1 }
    }

    override fun onPush(serial: Long, type: Int, body: Node) = post {
        if (serial != live.value) return@post
        when (type) {
            Msg.STATE -> state(State.from(body))
            Msg.LIB -> pictured(Lib.from(body)).let { l -> libWants.filter { it.view == l.view && it.parent == (l.parent ?: "") }.forEach { it.take(l) } }
            Msg.QUEUE -> Queue.from(body).let { q -> queueWants.forEach { it.take(q) } }
            Msg.LIVE -> liveRows(Live.from(body))
        }
    }

    private fun pictured(l: Lib): Lib {
        if (!has(Feature.artId) || l.view !in Rows.ALBUMS) return l
        return l.copy(rows = l.rows.map { r -> r.first?.let { pictured(it, r) } ?: r })
    }

    private fun pictured(album: Long, r: LibRow): LibRow {
        when {
            r.art != null -> pictures[album] = r
            found == null -> pictures.remove(album)
            else -> pictures[album]?.takeIf { it.name == r.name && it.artist == r.artist }?.let { return r.copy(art = it.art) }
        }
        return r
    }

    override fun onClosed(serial: Long) = post {
        if (serial != live.value) return@post
        live.value = 0
        last = null
        watches.forEach { it.closed() }
        settle(false)
    }

    override fun onStop() = post {
        listsOn.value = true
        revised()
        watches.forEach { it.stopped() }
    }

    override fun onArt() = post {
        artRevision.update { it + 1 }
    }

    private fun state(s: State) {
        val old = revs.value
        val r = old.copy(snap = s.snapRev ?: old.snap, lib = s.libRev ?: old.lib, qp = s.qpRev ?: old.qp, queue = s.queueRev ?: old.queue)
        revs.value = r
        revised()
        card(s.card, s.cardQueue)
        found = s.scanFound
        scanned()
        s.track?.takeIf { it != playing?.track }?.let { playing = Playing(it, s.title.orEmpty(), s.artist.orEmpty()) }
        last = s
        watches.forEach { it.state(s) }
        settle(true)
    }

    private fun settle(up: Boolean) {
        if (stated.isEmpty()) return
        val ws = stated.toList()
        stated.clear()
        ws.forEach { it(up) }
    }

    private fun revised() {
        val r = revs.value
        _generation.value = withEpoch(r.snap)
        libRevision.value = withEpoch(r.lib)
        listsRevision.value = revision(Listing.Playlists)
        qpRevision.value = withEpoch(r.qp)
    }

    internal fun pinned(rev: Long) = post {
        if (revs.value.qp == rev) return@post
        revs.value = revs.value.copy(qp = rev)
        revised()
    }

    private fun card(c: Int?, queue: Boolean?) {
        val was = cardState.value
        val card = when (c) {
            null -> was.card
            Enums.Card.out -> Card.Out
            Enums.Card.error -> Card.Error
            Enums.Card.busy -> Card.Held
            Enums.Card.unfinished -> Card.Unfinished
            else -> Card.Present
        }
        cardState.value = was.copy(card = card, cardQueue = queue ?: was.cardQueue)
    }

    private fun liveRows(l: Live) {
        scanning = keyLines(l.text)[RESCAN] == SCANNING
        if (!scanning) found = null
        scanned()
    }

    private fun scanned() {
        val p = ScanProgress(scanning, (found ?: 0L).toInt(), false)
        if (p != scan.value) {
            scan.value = p
            watches.forEach { it.scan(p) }
        }
        cardState.value = cardState.value.copy(first = scanning && found != null && !has(Feature.nowState))
    }

    companion object {
        const val LOW = 0xFFFFFFFFL
        private const val SNAP_SHIFT = 48
        private const val SNAP_LOW = 0x7FFFL
        private const val EPOCH_LOW = 0xFFFFL
        private const val OFF_MARK = 1L shl 62
        const val LISTS_OFF = "playlists off"

        fun queueBase(revision: Long): Long = revision and ((1L shl SNAP_SHIFT) - 1)
        const val BUSY_MS = 30_000L
        private const val RESCAN = "rescan"
        private const val SCANNING = "SCANNING"

        fun line(code: Int, text: String?): String? = text?.takeIf { it.isNotEmpty() && it != Err.names[code] }

        fun outcome(code: Int, text: String?): Exception {
            val t = line(code, text)
            return when (code) {
                Err.busy -> if (t == CardView.REFUSED) NoCard() else Busy(t.orEmpty())
                Err.noCard -> NoCard()
                Err.noSpace -> NoSpace()
                Err.badValue -> IllegalArgumentException(t ?: "bad value")
                Err.unknown -> UnsupportedOperationException(t ?: "unknown")
                Err.staleRev, Err.noLibrary -> IllegalStateException("code $code is the caller's")
                else -> Refused(t.orEmpty())
            }
        }
    }
}
