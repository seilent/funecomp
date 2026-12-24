package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.QpPinReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.LibDelete
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Expired
import net.seilent.funekit.api.Favorites
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Playlists
import net.seilent.funekit.api.Quickplay
import net.seilent.funekit.api.Refused
import net.seilent.funekit.api.Stale
import net.seilent.funekit.api.TrackSet

internal class Unknown : Exception("unknown track")

private val UNREADABLE = setOf("playlist not readable", "favorites not readable")

internal fun listFail(code: Int, text: String?, blank: Boolean): Exception = when {
    code == Err.busy && text in UNREADABLE -> IllegalStateException(text)
    blank && code == Err.busy && LinkCore.line(code, text) == null -> Refused()
    blank && code == Err.noLibrary -> Refused()
    else -> LinkCore.outcome(code, text)
}

internal class Edits(private val core: LinkCore) {
    private class Batch(val tracks: List<Long>, val at: Src.At?, val lib: Long?, val snap: Long?, val generation: Long?)

    private val V = Enums.View

    private suspend fun set(t: TrackSet): Batch = when (t) {
        is TrackSet.Ids -> Batch(t.ids, null, null, null, null)
        is TrackSet.Listed -> when (val s = Rows.src(core, t.listing, plays = true)) {
            is Src.At -> listed(t, s)
            is Src.Joined -> listed(t, s.parts.last())
            is Src.Quick, Src.Queued -> Batch(LinkView(core, t.generation).page(t.listing, 0, Proto.playMaxTracks).rows.filter { it.kind == Kind.Song }.map { it.id }, null, null, null, null)
            Src.None -> Batch(emptyList(), null, null, null, null)
            Src.Shut -> throw Refused(LinkCore.LISTS_OFF)
            Src.Off -> throw UnsupportedOperationException(t.listing.toString())
        }
        else -> throw UnsupportedOperationException(t.toString())
    }

    private suspend fun listed(t: TrackSet.Listed, at: Src.At): Batch {
        if (at.live) return Batch(emptyList(), at, (core.servedRev(t.listing) ?: core.withEpoch(core.revs.value.lib)) and LinkCore.LOW, null, null)
        LinkView(core, t.generation).fixed()
        return Batch(emptyList(), at, null, t.generation and LinkCore.LOW, t.generation)
    }

    suspend fun add(op: Int, tracks: TrackSet, source: String? = null, favorites: Boolean? = null): PlEditReply? {
        val serial = core.liveNow()
        val s = set(tracks)
        if (s.at == null && s.tracks.isEmpty()) return null
        var generation = core.generation.value
        repeat(EDIT_TRIES) { i ->
            try {
                val r = core.ask(Msg.PL_EDIT, Req.plEdit(op, source, favorites, s.tracks, s.at?.view, s.at?.parent, s.lib, s.snap), serial, edit = true, failBusy = true)
                return PlEditReply.from(r.body)
            } catch (e: Fail) {
                if (e.code == Err.badValue) {
                    core.log("pl edit ${Enums.PlOp.names[op]}: bad value")
                    throw Refused()
                }
                if (e.code != Err.staleRev) throw listFail(e.code, e.text, true)
            }
            try {
                LinkView(core, generation).probe(V.songs, serial)
            } catch (e: Expired) {
                if (s.generation != null) throw Expired(s.generation)
                generation = core.generation.value
                if (i < EDIT_TRIES - 1) return@repeat
            }
            if (source != null && !shown(source)) throw Stale(core.withEpoch(core.revs.value.lib))
            throw Unknown()
        }
        throw Unknown()
    }

    private suspend fun shown(source: String): Boolean {
        val id = Ids.id(Kind.Playlist, source)
        return LinkView(core, core.generation.value).page(Listing.Playlists, 0, Int.MAX_VALUE).rows.any { it.id == id }
    }

    suspend fun row(op: Int, listing: Listing, source: String?, index: Int, revision: Long, step: Int? = null): PlEditReply {
        if (core.epochOf(revision) != core.epoch.value) throw Stale(revision)
        val track = core.servedRow(listing, revision, index) ?: throw Stale(revision)
        try {
            val r = core.ask(Msg.PL_EDIT, Req.plEdit(op, source, if (source == null) true else null, listOf(track), libRev = revision and LinkCore.LOW, row = index.toLong(), step = step), core.liveNow(), edit = true, failBusy = true)
            return PlEditReply.from(r.body)
        } catch (e: Fail) {
            throw if (e.code == Err.staleRev) Stale(revision) else listFail(e.code, e.text, true)
        }
    }

    suspend fun move(listing: Listing, source: String?, from: Int, to: Int, revision: Long) {
        if (from == to) return
        if (core.epochOf(revision) != core.epoch.value) throw Stale(revision)
        val track = core.servedRow(listing, revision, from) ?: throw Stale(revision)
        val step = if (to > from) 1 else -1
        var rev = revision
        var at = from
        while (at != to) {
            try {
                val r = core.ask(Msg.PL_EDIT, Req.plEdit(Enums.PlOp.move, source, if (source == null) true else null, listOf(track), libRev = rev and LinkCore.LOW, row = at.toLong(), step = step), core.liveNow(), edit = true, failBusy = true)
                val reply = PlEditReply.from(r.body)
                rev = core.withEpoch(reply.libRev ?: throw Stale(rev))
                at += step
            } catch (e: Fail) {
                throw if (e.code == Err.staleRev) Stale(rev) else listFail(e.code, e.text, true)
            }
        }
    }

    companion object {
        private const val EDIT_TRIES = 2
    }
}

class LinkFavorites(private val core: LinkCore, private val shown: StateFlow<Boolean>) : Favorites {
    private val edits = Edits(core)
    private var read: Pair<Long, Set<Long>>? = null
    override val revision: StateFlow<Long> = core.libRevision.asStateFlow()

    override suspend fun has(track: Long): Boolean {
        val rev = core.revision(Listing.Favorites)
        synchronized(this) { read?.takeIf { it.first == rev }?.let { return track in it.second } }
        shown.first { it }
        val ids = LinkView(core, core.generation.value).page(Listing.Favorites, 0, Int.MAX_VALUE).let { p -> p.revision to p.rows.map { it.id }.toSet() }
        synchronized(this) { read = ids }
        return track in ids.second
    }

    override suspend fun toggle(track: Long): Boolean {
        val was = has(track)
        try {
            core.ask(Msg.ACTION, Req.action(Enums.ActionCmd.favorite, track), core.liveNow(), edit = true, failBusy = true) { core.log("favorite $track: no state in ${Proto.pushGateMs} ms") }
        } catch (e: Fail) {
            throw when (e.code) {
                Err.staleRev -> Stale(core.withEpoch(core.revs.value.lib))
                Err.noLibrary -> Refused()
                else -> listFail(e.code, e.text, false)
            }
        }
        return !was
    }

    override suspend fun add(tracks: TrackSet): Int = try {
        edits.add(Enums.PlOp.add, tracks, favorites = true)?.added?.toInt() ?: 0
    } catch (_: Unknown) {
        throw Refused()
    }

    override suspend fun remove(index: Int, revision: Long) {
        edits.row(Enums.PlOp.remove, Listing.Favorites, null, index, revision)
    }

    override suspend fun move(from: Int, to: Int, revision: Long) = edits.move(Listing.Favorites, null, from, to, revision)
}

class LinkPlaylists(private val core: LinkCore) : Playlists {
    private val edits = Edits(core)
    override val revision: StateFlow<Long> = core.listsRevision.asStateFlow()
    override val available: StateFlow<Boolean> = core.listsOn.asStateFlow()

    private fun on() {
        if (!core.listsOn.value) throw Refused(LinkCore.LISTS_OFF)
    }

    private fun source(id: Long): String? {
        on()
        return core.ids.key(Kind.Playlist, id)
    }

    override suspend fun create(tracks: TrackSet): Long? = try {
        on()
        edits.add(Enums.PlOp.create, tracks)?.source?.let { core.ids.of(Kind.Playlist, it) }
    } catch (_: Unknown) {
        null
    }

    override suspend fun add(id: Long, tracks: TrackSet) {
        val source = source(id) ?: return
        try {
            edits.add(Enums.PlOp.add, tracks, source)
        } catch (_: Unknown) {
            throw Refused()
        }
    }

    override suspend fun remove(id: Long, index: Int, revision: Long) {
        val source = source(id) ?: return
        edits.row(Enums.PlOp.remove, Listing.PlaylistTracks(id), source, index, revision)
    }

    override suspend fun move(id: Long, from: Int, to: Int, revision: Long) {
        val source = source(id) ?: return
        edits.move(Listing.PlaylistTracks(id), source, from, to, revision)
    }

    override suspend fun delete(id: Long) {
        val source = source(id) ?: return
        val r = core.revs.value
        val serial = core.liveNow()
        core.port.bound { token ->
            val payload = Req.plEdit(Enums.PlOp.drop, source, libRev = r.lib, bindToken = token, bootId = core.hello?.bootId)
            try {
                core.ask(Msg.PL_EDIT, payload, serial, edit = true, failBusy = true)
                true
            } catch (e: Fail) {
                when {
                    LibDelete.notAllowed(e.code, e.text) -> false
                    e.code == Err.staleRev -> throw Stale(core.withEpoch(r.lib))
                    else -> throw listFail(e.code, e.text, true)
                }
            } finally {
                payload.fill(0)
            }
        }?.let { throw Refused(it) }
        core.watches.forEach { it.gone(id) }
    }
}

class LinkQuickplay(private val core: LinkCore, override val historyOn: StateFlow<Boolean>) : Quickplay {
    override val revision: StateFlow<Long> = core.qpRevision.asStateFlow()

    private val offered = MutableStateFlow(false)

    override val available: StateFlow<Boolean> = offered.asStateFlow()

    init {
        core.watch(object : LinkCore.Watch {
            override fun hello(stepped: Boolean) = offer()
        })
        core.post(::offer)
    }

    private fun offer() {
        offered.value = core.has(Feature.quickplay)
    }

    private fun key(kind: Kind, id: Long): Pair<Int, String>? = when (kind) {
        Kind.Song -> Enums.QpKind.song to Rows.unsigned(id)
        Kind.Album -> Enums.QpKind.album to Rows.unsigned(id)
        Kind.Artist -> core.ids.key(Kind.Artist, id)?.let { Enums.QpKind.artist to it }
        else -> throw IllegalArgumentException("$kind pins")
    }

    private suspend fun pin(kind: Kind, id: Long, on: Boolean) {
        val (k, key) = key(kind, id) ?: return
        val serial = core.liveNow()
        repeat(PIN_TRIES) { i ->
            val snap = core.revs.value.snap
            try {
                val r = core.ask(Msg.QP_PIN, Req.qpPin(k, key, on, snap.takeIf { k == Enums.QpKind.album }), serial, edit = true)
                QpPinReply.from(r.body).rev?.let { core.pinned(it) }
                return
            } catch (e: Fail) {
                if (e.code == Err.noLibrary) throw Busy(e.text.orEmpty())
                if (e.code != Err.staleRev) throw LinkCore.outcome(e.code, e.text)
                if (k != Enums.QpKind.album || core.revs.value.snap == snap || i == PIN_TRIES - 1) return
            }
        }
    }

    override suspend fun pin(kind: Kind, id: Long) = pin(kind, id, true)

    override suspend fun unpin(kind: Kind, id: Long) = pin(kind, id, false)

    companion object {
        private const val PIN_TRIES = 2
    }
}
