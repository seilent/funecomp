package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.QueueOpReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funekit.api.Anchor
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.EngineEvent
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Player
import net.seilent.funekit.api.PlayerState
import net.seilent.funekit.api.Refused
import net.seilent.funekit.api.Repeat
import net.seilent.funekit.api.ScanProgress
import net.seilent.funekit.api.Stale
import kotlin.math.abs
import kotlin.random.Random

class LinkPlayer(private val core: LinkCore) : Player {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = EVENTS)
    override val events: SharedFlow<EngineEvent> = _events.asSharedFlow()
    private var last: State? = null
    private var ended = false
    private var mine: Listing? = null
    private var due = false
    private var heard: PlayerState? = null

    init {
        core.watch(object : LinkCore.Watch {
            override fun hello(stepped: Boolean) = onHello(stepped)

            override fun state(s: State) = onState(s)

            override fun stopped() = onStopped()

            override fun scan(p: ScanProgress) = onScan(p)

            override fun lists(ids: Set<Long>) = onLists(ids)

            override fun gone(playlist: Long) = onGone(playlist)
        })
    }

    private fun onHello(stepped: Boolean) {
        if (!stepped) return
        mine = null
        due = false
        heard = null
        _state.update { it.copy(origin = null) }
    }

    private fun onState(s: State) {
        val was = last
        val now = core.port.clock()
        val old = _state.value
        val fresh = playerState(old, s, now)
        val at = now * NANOS
        val queued = LinkCore.queueBase(fresh.queueRevision) != LinkCore.queueBase(old.queueRevision)
        val moved = fresh.track != old.track || (fresh.index != old.index && !queued)
        val still = !moved && !fresh.playing && fresh.anchor.frame == 0L && !queued
        val end = was != null && still && old.playing && fresh.track != null && old.durationMs > 0 && old.anchor.ms(at) >= old.durationMs - END_MS
        ended = end || (ended && still)
        val p = when {
            end -> fresh
            ended -> fresh.copy(anchor = old.anchor)
            !fresh.anchor.running && fresh.anchor.copy(elapsedNanos = old.anchor.elapsedNanos) == old.anchor -> fresh.copy(anchor = old.anchor)
            else -> fresh
        }
        last = s
        if (was != null) {
            if (queued) _events.tryEmit(EngineEvent.QueueChanged)
            if ((moved || end) && old.track != null && old.durationMs > 0 && old.anchor.ms(at) >= old.durationMs - END_MS) _events.tryEmit(EngineEvent.Ended(old.track!!))
            val drop = old.anchor.ms(at) > p.anchor.ms(at) + END_MS
            val again = !moved && p.repeat == Repeat.One && p.track != null && drop
            val replayed = !moved && p.playing && queued && (!old.playing || drop)
            if ((moved || again || replayed) && p.track != null) _events.tryEmit(EngineEvent.Started(p.track!!))
        }
        val told = told(s)
        if (told) {
            val from = heard ?: old
            val replaced = !due && LinkCore.queueBase(fresh.queueRevision) != LinkCore.queueBase(from.queueRevision)
            if (fresh.queueSize == 0 || (replaced && fresh.track != from.track && fresh.queueSize != from.queueSize - 1)) mine = null
            due = false
            heard = fresh
        }
        val key = s.listKey?.takeIf { told }?.let { named(it) }
        if (key == Listing.Favorites) mine = null
        _state.update { cur ->
            p.copy(
                origin = when {
                    !told -> cur.origin
                    key != null -> key
                    !queued && !moved && cur.origin is Listing.PlaylistTracks -> cur.origin
                    else -> mine
                },
            )
        }
    }

    private fun told(s: State) = core.has(Feature.nowState) && s.source != Enums.Source.phone

    private fun named(key: String): Listing = if (key == FAVORITES) Listing.Favorites else Listing.PlaylistTracks(core.ids.of(Kind.Playlist, key))

    private fun onStopped() {
        last = null
        ended = false
        mine = null
        due = false
        heard = null
        _state.value = PlayerState()
    }

    private fun onScan(p: ScanProgress) {
        _events.tryEmit(EngineEvent.Scan(p))
    }

    private fun onLists(ids: Set<Long>) {
        if (core.has(Feature.nowState)) return
        _state.update { st -> st.origin.let { o -> if (o is Listing.PlaylistTracks && o.playlist !in ids) st.copy(origin = null) else st } }
    }

    private fun onGone(playlist: Long) {
        _state.update { st -> if ((st.origin as? Listing.PlaylistTracks)?.playlist == playlist) st.copy(origin = null) else st }
    }

    private fun playerState(old: PlayerState, s: State, now: Long): PlayerState {
        val slots = (s.slots ?: 0L).toInt()
        val playing = s.playing == true
        val running = playing && s.positionHeld != true
        val lag = if (running && s.sentMs != null && s.sampleMs != null) s.sentMs!! - s.sampleMs!! else 0L
        val anchor = Anchor((s.positionMs ?: 0L) + lag, MS, now * NANOS, running, s.durationMs ?: 0L)
        val repeat = when (s.repeat) {
            Enums.Repeat.all -> Repeat.All
            Enums.Repeat.one -> Repeat.One
            else -> Repeat.Off
        }
        return old.copy(
            queueSize = slots,
            queueRevision = core.queueRevision(core.revs.value.queue),
            index = if (slots > 0) (s.slot ?: 0L).toInt() else -1,
            track = s.library,
            playing = playing,
            anchor = anchor,
            shuffle = s.shuffle == true,
            repeat = repeat,
        )
    }

    private fun origin(o: Listing?) {
        mine = o.takeIf { it !is Listing.PlaylistTracks }
        due = mine != null
        _state.update { it.copy(origin = o) }
    }

    private suspend fun edit(type: Int, payload: ByteArray, serial: Long? = null, ok: (() -> Unit)? = null) = core.ask(type, payload, serial ?: core.liveNow(), edit = true, ok = ok)

    private suspend fun transport(cmd: Int) {
        core.edit(Msg.TRANSPORT, Req.transport(cmd))
    }

    private suspend fun turn(what: String, payload: ByteArray, held: (PlayerState) -> Boolean) {
        val serial = core.liveNow()
        core.edit(Msg.TRANSPORT, payload)
        withTimeoutOrNull(Proto.pushGateMs.toLong()) { combine(_state, core.live) { s, at -> at != serial || held(s) }.first { it } }
            ?: core.log("$what: not held in ${Proto.pushGateMs} ms")
        if (core.live.value != serial) throw Disconnected()
    }

    override suspend fun play(ids: List<Long>, index: Int, posMs: Long) = play(ids, index, posMs, null)

    private suspend fun play(ids: List<Long>, index: Int, posMs: Long, listing: Listing?) {
        if (ids.isEmpty()) return clear()
        require(ids.size <= Proto.playMaxTracks) { "over ${Proto.playMaxTracks} tracks" }
        try {
            edit(Msg.PLAY, Req.play(start = index.toLong(), tracks = ids)) { origin(listing) }
        } catch (e: Fail) {
            throw if (e.code == Err.staleRev) Stale(core.withEpoch(core.revs.value.lib)) else refused(PLAY, e)
        }
        if (posMs > 0) start(posMs)
    }

    private suspend fun start(posMs: Long) {
        core.edit(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.seek, seekMs = posMs)) { core.log("seek $posMs after a play: no state in ${Proto.pushGateMs} ms") }
    }

    override suspend fun play(listing: Listing, generation: Long, index: Int, posMs: Long, shuffle: Boolean) {
        when (val s = Rows.src(core, listing, plays = true)) {
            is Src.At -> listed(listing, s, generation, index, shuffle) { at, lib, snap, start -> Req.play(at.view, at.parent, lib, start, shuffle.takeIf { it }, snapRev = snap) }
            is Src.Joined -> listed(listing, s.parts.last(), generation, index, shuffle) { at, lib, snap, start -> Req.play(at.view, at.parent, lib, start, shuffle.takeIf { it }, snapRev = snap) }
            Src.Queued -> return playAt(index, _state.value.queueRevision)
            is Src.Quick -> {
                val ids = LinkView(core, generation).page(listing, 0, Proto.playMaxTracks).rows.filter { it.kind == Kind.Song }.map { it.id }
                play(ids, index.coerceAtLeast(0), 0, listing)
            }
            Src.None -> throw Refused()
            Src.Shut -> throw Refused(LinkCore.LISTS_OFF)
            Src.Off -> throw off(listing)
        }
        if (posMs > 0) start(posMs)
    }

    private suspend fun listed(listing: Listing, at: Src.At, generation: Long, index: Int, shuffle: Boolean, payload: (Src.At, Long?, Long?, Long?) -> ByteArray) {
        val view = LinkView(core, generation)
        val serial = core.liveNow()
        if (!at.live) view.fixed()
        val lib = if (at.live) (core.servedRev(listing) ?: core.withEpoch(core.revs.value.lib)) and LinkCore.LOW else null
        val snap = if (at.live) null else generation and LinkCore.LOW
        val draws = listing !is Listing.FolderTracks && (shuffle || _state.value.shuffle && (core.hello?.minor ?: 0) < ORDER_MINOR)
        val start = if (index >= 0) index.toLong() else if (draws) random(view, listing) else null
        try {
            edit(Msg.PLAY, payload(at, lib, snap, start), serial) { origin(listing) }
        } catch (e: Fail) {
            if (e.code != Err.staleRev) throw refused(PLAY, e)
            if (!at.live) {
                view.probe(at.view, serial)
                throw Stale(generation)
            }
            again(PLAY, view, listing, lib!!, index, serial) { l, i -> edit(Msg.PLAY, payload(at, l, null, i ?: if (draws) random(view, listing) else null), serial) { origin(listing) } }
        }
    }

    private fun outcome(e: Fail): Exception = if (e.code == Err.noLibrary) Busy(e.text.orEmpty()) else LinkCore.outcome(e.code, e.text)

    private fun refused(what: String, e: Fail): Exception {
        if (e.code != Err.badValue) return outcome(e)
        core.log("$what: bad value")
        return Refused(LinkCore.line(e.code, e.text).orEmpty())
    }

    private fun off(listing: Listing): Exception = if (listing is Listing.ArtistTracks) Refused() else UnsupportedOperationException(listing.toString())

    private suspend fun random(view: LinkView, listing: Listing): Long? {
        val total = view.page(listing, 0, 0).total
        return if (total > 0) Random.nextInt(total).toLong() else null
    }

    private suspend fun <T> again(what: String, view: LinkView, listing: Listing, lib: Long, index: Int?, serial: Long, send: suspend (Long, Long?) -> T): T {
        val stale = Stale(core.withEpoch(lib))
        val moved = try {
            view.moved(lib, serial)
        } catch (_: Dropped) {
            throw Disconnected()
        }
        if (!moved) throw stale
        val now = core.revs.value.lib
        val at = if (index == null || index < 0) {
            null
        } else {
            val tapped = core.servedRow(listing, core.withEpoch(lib), index) ?: throw stale
            found(view, listing, tapped, index) ?: throw stale
        }
        return try {
            send(now, at?.toLong() ?: index?.takeIf { it >= 0 }?.toLong())
        } catch (e: Fail) {
            throw if (e.code == Err.staleRev) Stale(core.withEpoch(now)) else refused(what, e)
        }
    }

    private suspend fun found(view: LinkView, listing: Listing, track: Long, index: Int): Int? {
        val total = view.page(listing, 0, 0).total
        val b = minOf(index, maxOf(total - 1, 0)) / BLOCK * BLOCK
        val lo = maxOf(0, b - BLOCK)
        val hi = minOf(total, b + 2 * BLOCK)
        val p = view.page(listing, lo, hi - lo)
        return p.rows.withIndex().filter { it.value.id == track }.minByOrNull { abs(lo + it.index - index) }?.let { lo + it.index }
    }

    override suspend fun toggle() = transport(Enums.TransportCmd.toggle)

    override suspend fun pause() = transport(Enums.TransportCmd.pause)

    override suspend fun resume() = transport(Enums.TransportCmd.play)

    override suspend fun next() = transport(Enums.TransportCmd.next)

    override suspend fun prev() = transport(Enums.TransportCmd.prev)

    override suspend fun seek(ms: Long) {
        core.edit(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.seek, seekMs = ms)) { core.log("seek $ms: no state in ${Proto.pushGateMs} ms") }
    }

    override suspend fun stop() {
        pause()
        seek(0)
    }

    override suspend fun enqueue(ids: List<Long>) = add(Enums.QueueCmd.add, ids)

    override suspend fun playNext(ids: List<Long>) = add(Enums.QueueCmd.playNext, ids)

    private suspend fun add(cmd: Int, ids: List<Long>): Int {
        require(ids.size <= Proto.playMaxTracks) { "over ${Proto.playMaxTracks} tracks" }
        if (ids.isEmpty()) return 0
        try {
            return adding(ids.size) { queued(cmd == Enums.QueueCmd.playNext) { rev -> Req.queueOp(cmd, rev = rev, tracks = ids) } }
        } catch (e: Fail) {
            throw if (e.code == Err.staleRev) Stale(core.withEpoch(core.revs.value.lib)) else refused(queue(cmd), e)
        }
    }

    override suspend fun enqueue(listing: Listing, generation: Long) = add(Enums.QueueCmd.add, listing, generation)

    override suspend fun playNext(listing: Listing, generation: Long) = add(Enums.QueueCmd.playNext, listing, generation)

    private suspend fun add(cmd: Int, listing: Listing, generation: Long): Int = when (val s = Rows.src(core, listing, plays = true)) {
        is Src.At -> addListed(cmd, listing, s, generation)
        is Src.Joined -> addListed(cmd, listing, s.parts.last(), generation)
        is Src.Quick, Src.Queued -> add(cmd, LinkView(core, generation).page(listing, 0, Proto.playMaxTracks).rows.filter { it.kind == Kind.Song }.map { it.id })
        Src.None -> 0
        Src.Shut -> throw Refused(LinkCore.LISTS_OFF)
        Src.Off -> throw off(listing)
    }

    private suspend fun addListed(cmd: Int, listing: Listing, at: Src.At, generation: Long): Int {
        val view = LinkView(core, generation)
        val serial = core.liveNow()
        if (!at.live) view.fixed()
        val lib = if (at.live) (core.servedRev(listing) ?: core.withEpoch(core.revs.value.lib)) and LinkCore.LOW else null
        val snap = if (at.live) null else generation and LinkCore.LOW
        val next = cmd == Enums.QueueCmd.playNext
        fun payload(l: Long?, rev: Long?) = Req.queueOp(cmd, rev = rev, view = at.view, parent = at.parent, libRev = l, snapRev = snap)
        suspend fun send(l: Long?) = adding(null) { queued(next, serial) { rev -> payload(l, rev) } }
        return try {
            send(lib)
        } catch (e: Fail) {
            if (e.code != Err.staleRev) throw refused(queue(cmd), e)
            if (!at.live) {
                view.probe(at.view, serial)
                throw Stale(generation)
            }
            again(queue(cmd), view, listing, lib!!, null, serial) { l, _ -> send(l) }
        }
    }

    private suspend fun adding(sent: Int?, send: suspend () -> Node): Int = QueueOpReply.from(send()).added?.toInt() ?: sent ?: 0

    private fun queue(cmd: Int) = "queue ${Enums.QueueCmd.names[cmd]}"

    private suspend fun queued(revised: Boolean, at: Long? = null, ok: (() -> Unit)? = null, payload: (Long?) -> ByteArray): Node {
        val serial = at ?: core.liveNow()
        var sent = core.revs.value.queue
        var tries = 0
        while (true) {
            try {
                return edit(Msg.QUEUE_OP, payload(if (revised) sent else null), serial, ok).body
            } catch (e: Fail) {
                if (e.code != Err.staleRev || !revised || ++tries == QUEUE_TRIES) throw e
                sent = core.revs.first { it.serial != serial || it.queue != sent }.queue
                if (core.live.value != serial) throw Disconnected()
            }
        }
    }

    private fun rev(revision: Long): Long {
        if (!core.queueCurrent(revision)) throw Stale(revision)
        return revision and LinkCore.LOW
    }

    private suspend fun indexed(cmd: Int, revision: Long, slot: Int, to: Int? = null, quiet: Boolean = false) {
        val rev = rev(revision)
        try {
            edit(Msg.QUEUE_OP, Req.queueOp(cmd, rev = rev, slot = slot.toLong(), to = to?.toLong()))
        } catch (e: Fail) {
            when {
                e.code == Err.staleRev -> throw Stale(revision)
                e.code == Err.badValue && quiet -> return
                else -> throw outcome(e)
            }
        }
    }

    override suspend fun move(from: Int, to: Int, revision: Long) = indexed(Enums.QueueCmd.move, revision, from, to)

    override suspend fun remove(index: Int, revision: Long) = indexed(Enums.QueueCmd.remove, revision, index)

    override suspend fun playAt(index: Int, revision: Long) = indexed(Enums.QueueCmd.playAt, revision, index, quiet = true)

    override suspend fun playNextAt(slot: Int, revision: Long) = indexed(Enums.QueueCmd.playNext, revision, slot, quiet = true)

    override suspend fun clear() {
        try {
            queued(true, ok = { origin(null) }) { rev -> Req.queueOp(Enums.QueueCmd.clear, rev = rev) }
        } catch (e: Fail) {
            throw if (e.code == Err.staleRev) Stale(_state.value.queueRevision) else outcome(e)
        }
    }

    override suspend fun shuffle(on: Boolean) = turn("shuffle $on", Req.transport(Enums.TransportCmd.shuffle, on = on)) { it.shuffle == on }

    override suspend fun repeat(mode: Repeat) {
        val to = when (mode) {
            Repeat.Off -> Enums.Repeat.off
            Repeat.All -> Enums.Repeat.all
            Repeat.One -> Enums.Repeat.one
        }
        turn("repeat $mode", Req.transport(Enums.TransportCmd.repeat, repeat = to)) { it.repeat == mode }
    }

    companion object {
        private const val MS = 1000
        private const val NANOS = 1_000_000L
        private const val END_MS = 1000L
        private const val EVENTS = 64
        private const val QUEUE_TRIES = 2
        private const val BLOCK = 100
        private const val ORDER_MINOR = 51
        private const val PLAY = "play"
        private const val FAVORITES = "Playlists/favorites.m3u8"
    }
}
