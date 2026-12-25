package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.QpGetReply
import net.seilent.funecomp.proto.QpItem
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.TrackInfoReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funekit.api.ArtRef
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.LibraryView
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.NoCard
import net.seilent.funekit.api.Page
import net.seilent.funekit.api.Refused
import net.seilent.funekit.api.Row
import net.seilent.funekit.api.Stale
import net.seilent.funekit.api.TrackIds
import net.seilent.funekit.api.TrackInfo
import net.seilent.funekit.core.ArtKey
import net.seilent.funekit.core.Section
import kotlin.coroutines.resume

class LinkView internal constructor(private val core: LinkCore, override val generation: Long) : LibraryView {
    internal enum class Probe { Gone, Again }

    private class Fetched(val total: Long, val rows: List<LibRow>, val sections: List<LibSection>)

    private val V = Enums.View
    private val low: Long get() = generation and LinkCore.LOW

    internal suspend fun fixed() {
        if (generation != core.generation.value || generation <= core.dead) core.expire(generation)
    }

    private suspend fun empty(listing: Listing): Page {
        if (!core.isLive(listing)) fixed()
        return Page(if (core.isLive(listing)) core.generation.value else generation, 0, 0, emptyList(), core.revision(listing))
    }

    override suspend fun page(listing: Listing, offset: Int, count: Int): Page = core.read { serial ->
        when (val s = Rows.src(core, listing)) {
            is Src.At -> if (s.view in EXITS) held { at(listing, s, offset, count, serial) } else at(listing, s, offset, count, serial)
            is Src.Joined -> joined(s, offset, count, serial)
            is Src.Quick -> quick(s.section, offset, count, serial)
            Src.Queued -> queue(offset, count, serial)
            Src.None, Src.Shut -> empty(listing)
            Src.Off -> throw UnsupportedOperationException(listing.toString())
        }
    }

    private suspend fun held(read: suspend () -> Page): Page = try {
        read()
    } catch (e: NoCard) {
        throw Busy(e.message.orEmpty())
    } catch (e: Refused) {
        throw Busy(e.text)
    } catch (e: IllegalArgumentException) {
        throw Busy(e.message.orEmpty())
    } catch (e: UnsupportedOperationException) {
        throw Busy(e.message.orEmpty())
    }

    private suspend fun at(listing: Listing?, s: Src.At, offset: Int, count: Int, serial: Long): Page {
        if (!s.live) fixed()
        val g = if (s.live) core.generation.value else generation
        var lib = if (s.live) core.revs.value.lib else null
        val snap = if (s.live) null else low
        var waited = 0L
        var tries = 0
        var rereads = 0
        while (true) {
            val rev = lib?.let { core.withEpoch(it) } ?: 0L
            try {
                val f = fetch(s, offset.toLong(), count.toLong(), lib, snap, serial)
                val page = Page(g, offset, f.total.toInt(), f.rows.mapNotNull { Rows.lib(core, s, it, g) }, rev)
                if (listing != null && s.live) core.serve(listing, page)
                if (listing == Listing.Playlists && offset == 0 && page.rows.size >= page.total) core.watches.forEach { w -> w.lists(page.rows.map { it.id }.toSet()) }
                return page
            } catch (e: Fail) {
                when (e.code) {
                    Err.noLibrary -> if (s.view in EXITS) throw Busy(e.text.orEmpty()) else return Page(g, 0, 0, emptyList(), rev)
                    Err.badValue -> if (offset > 0) return past(s, offset, lib, snap, serial, g, rev) else throw LinkCore.outcome(e.code, e.text)
                    Err.off -> if (s.view == V.playlists) return Page(g, 0, 0, emptyList(), rev) else throw LinkCore.outcome(e.code, e.text)
                    Err.staleRev -> when {
                        s.live -> {
                            if (rereads++ >= REREADS || !moved(lib, serial)) return Page(g, 0, 0, emptyList(), rev)
                            lib = core.revs.value.lib
                        }
                        probe(s.view, serial) == Probe.Gone -> return Page(g, 0, 0, emptyList())
                        else -> {
                            val next = Proto.backoffMs[minOf(tries++, Proto.backoffMs.lastIndex)]
                            if (waited + next > LinkCore.BUSY_MS) return Page(g, 0, 0, emptyList())
                            core.pause(next)
                            waited += next
                            fixed()
                        }
                    }
                    else -> throw LinkCore.outcome(e.code, e.text)
                }
            }
        }
    }

    private suspend fun past(s: Src.At, offset: Int, lib: Long?, snap: Long?, serial: Long, g: Long, rev: Long): Page {
        val total = try {
            fetch(s, 0, 0, lib, snap, serial).total.toInt()
        } catch (e: Fail) {
            throw if (core.live.value == serial) Busy(e.text.orEmpty()) else Disconnected()
        }
        if (offset < total) throw IllegalArgumentException("offset $offset")
        return Page(g, total, total, emptyList(), rev)
    }

    private suspend fun fetch(s: Src.At, offset: Long, count: Long, lib: Long?, snap: Long?, serial: Long): Fetched {
        val rows = ArrayList<LibRow>()
        var at = offset
        var sections = emptyList<LibSection>()
        while (true) {
            val n = offset + count - at
            val w = core.ask(Msg.LIB_GET, Req.libGet(s.view, s.parent, at, n, lib, snap), serial, search = s.view in Rows.SEARCH, lib = { LibWant(s.view, s.key, at, n) }).lib!!
            if (snap != null && w.snapRev != null && w.snapRev != snap) core.expire(generation)
            if (at == offset) sections = w.sections
            val total = w.total.coerceAtLeast(0)
            var i = at
            while (true) {
                val r = w.rows[i] ?: break
                rows += r
                i++
            }
            if (i >= minOf(offset + count, total) || i == at) return Fetched(total, rows, sections)
            at = i
        }
    }

    internal suspend fun moved(lib: Long?, serial: Long, view: Int = if (core.listsOn.value) V.playlists else V.favorites): Boolean {
        try {
            core.ask(Msg.LIB_GET, Req.libGet(view, "".takeIf { view == V.playlists }, 0, 0, lib, null), serial, lib = { LibWant(view, "", 0, 0) })
            return false
        } catch (e: Fail) {
            if (e.code == Err.noLibrary) throw Busy(e.text.orEmpty())
            if (e.code == Err.off && view == V.playlists) return moved(lib, serial, V.favorites)
            if (e.code != Err.staleRev) throw LinkCore.outcome(e.code, e.text)
        }
        core.revs.first { it.serial != serial || it.lib != lib }
        if (core.live.value != serial) throw Dropped()
        return true
    }

    internal suspend fun probe(view: Int, serial: Long): Probe {
        try {
            core.ask(Msg.LIB_GET, Req.libGet(V.genres, null, 0, 0, null, low), serial, lib = { LibWant(V.genres, "", 0, 0) })
            if (view != V.folders) return Probe.Gone
            if (fetch(Src.At(V.folders, ""), 0, 0, null, low, serial).total > 0) return Probe.Gone
            return if (fetch(Src.At(V.songs, null), 0, 0, null, low, serial).total > 0) Probe.Again else Probe.Gone
        } catch (e: Fail) {
            if (e.code == Err.staleRev || e.code == Err.noLibrary) core.expire(generation)
            throw LinkCore.outcome(e.code, e.text)
        }
    }

    private suspend fun joined(s: Src.Joined, offset: Int, count: Int, serial: Long): Page {
        fixed()
        val totals = s.parts.map { at(null, it, 0, 0, serial).total }
        val total = totals.sum()
        val start = offset.coerceAtMost(total)
        var skip = start
        var want = count
        val rows = ArrayList<Row>()
        for ((i, p) in s.parts.withIndex()) {
            if (want <= 0) break
            if (skip >= totals[i]) {
                skip -= totals[i]
                continue
            }
            val n = minOf(want, totals[i] - skip)
            rows += at(null, p, skip, n, serial).rows
            want -= n
            skip = 0
        }
        return Page(generation, start, total, rows)
    }

    private suspend fun quickAll(serial: Long): QpGetReply {
        while (true) {
            val first = QpGetReply.from(core.ask(Msg.QP_GET, Req.qpGet(0, QP_COUNT), serial).body)
            val items = ArrayList<QpItem>(first.items)
            var rev = first.rev
            try {
                while (items.size < first.page.total) {
                    val next = QpGetReply.from(core.ask(Msg.QP_GET, Req.qpGet(items.size.toLong(), QP_COUNT, rev), serial).body)
                    if (next.items.isEmpty()) break
                    items += next.items
                    rev = next.rev
                }
            } catch (e: Fail) {
                if (e.code == Err.staleRev || e.code == Err.badValue) continue
                throw e
            }
            return first.copy(rev = rev, items = items)
        }
    }

    private suspend fun quick(section: Int, offset: Int, count: Int, serial: Long): Page {
        val g = core.generation.value
        val kept = core.qpKept?.takeIf { it.serial == serial && serial == core.live.value && it.generation == g && core.withEpoch(it.reply.rev) == core.qpRevision.value }
        val all = kept?.reply ?: (try {
            quickAll(serial)
        } catch (e: Fail) {
            throw if (e.code == Err.noLibrary) Busy(e.text.orEmpty()) else LinkCore.outcome(e.code, e.text)
        }).also { core.qpKept = QpKept(serial, g, it) }
        val start = all.counts.take(section).sum().toInt()
        val size = all.counts.getOrNull(section)?.toInt() ?: 0
        val rows = all.items.drop(start).take(size).mapNotNull { Rows.quick(core, it) }
        val from = offset.coerceAtMost(rows.size)
        return Page(core.generation.value, from, rows.size, rows.drop(from).take(count), core.withEpoch(all.rev))
    }

    private suspend fun queue(offset: Int, count: Int, serial: Long): Page {
        val g = core.generation.value
        val items = ArrayList<QueueItem>()
        var at = offset.toLong()
        var rev = -1L
        var total = 0L
        var rereads = 0
        while (true) {
            val n = offset + count - at
            val w = try {
                core.ask(Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = at, count = n), serial, queue = { QueueWant(at, n) }).queue!!
            } catch (e: Fail) {
                if (e.code == Err.noLibrary) throw Busy(e.text.orEmpty())
                if (e.code != Err.badValue || offset == 0) throw LinkCore.outcome(e.code, e.text)
                val p = queue(0, 0, serial)
                if (offset >= p.total) return p.copy(offset = p.total)
                if (rereads++ >= REREADS) throw Stale(p.revision)
                items.clear()
                at = offset.toLong()
                rev = -1
                continue
            }
            if (rev >= 0 && w.rev != rev) {
                items.clear()
                at = offset.toLong()
                rev = -1
                continue
            }
            rev = w.rev
            total = w.total.coerceAtLeast(0)
            var i = at
            while (true) {
                val item = w.items[i] ?: break
                items += item
                i++
            }
            if (i >= minOf(offset + count.toLong(), total) || i == at) break
            at = i
        }
        return Page(g, offset, total.toInt(), items.map { Rows.queue(core, it, g) }, core.queueRevision(rev.coerceAtLeast(0)))
    }

    override suspend fun sections(listing: Listing): ByteArray = core.read { serial -> runs(listing, serial) }

    private suspend fun runs(listing: Listing, serial: Long): ByteArray {
        val s = Rows.src(core, listing)
        if (!core.isLive(listing)) fixed()
        if (s !is Src.At || s.live) return ByteArray(0)
        while (true) {
            try {
                return Rows.sections(fetch(s, 0, 0, null, low, serial).sections)
            } catch (e: Fail) {
                when (e.code) {
                    Err.noLibrary -> return ByteArray(0)
                    Err.staleRev -> if (probe(s.view, serial) == Probe.Gone) return ByteArray(0) else core.pause(Proto.backoffMs[0])
                    else -> throw LinkCore.outcome(e.code, e.text)
                }
            }
        }
    }

    override suspend fun jump(listing: Listing, letter: Int, count: Int): Page? {
        val mine = core.jumped(listing, generation)
        val bytes = sections(listing)
        if (!core.newest(listing, generation, mine)) return null
        return page(listing, if (bytes.isEmpty()) 0 else Section.first(bytes, letter), count)
    }

    override suspend fun indexOf(listing: Listing, kind: Kind, id: Long): Int? {
        if (!LinkLibrary.CAPS.indexOf(listing)) throw UnsupportedOperationException(listing.toString())
        val w = core.walk(listing, generation)
        return w.lock.withLock { find(w, listing, kind, id) }
    }

    private suspend fun find(w: Walk, listing: Listing, kind: Kind, id: Long): Int? {
        if (w.read && w.revision != core.revision(listing)) w.reset()
        while (true) {
            val at = w.rows.indexOfFirst { it.first == kind && it.second == id }
            if (at >= 0) return at
            if (w.done) return null
            val p = page(listing, w.rows.size, WALK)
            if (w.read && p.revision != w.revision) {
                w.reset()
                continue
            }
            w.read = true
            w.revision = p.revision
            w.rows += p.rows.map { it.kind to it.id }
            w.done = p.rows.isEmpty() || w.rows.size >= p.total
        }
    }

    override suspend fun trackInfo(track: Long): TrackInfo? = core.read { serial -> info(track, serial) }

    private suspend fun info(track: Long, serial: Long): TrackInfo? {
        fixed()
        return try {
            val r = TrackInfoReply.from(core.ask(Msg.TRACK_INFO, Req.trackInfo(track, low), serial).body)
            val at = r.pathRow?.toInt()?.takeIf { it in r.lines.indices }
            TrackInfo(at?.let { r.lines[it].split(PATH).joinToString("/") }.orEmpty(), r.lines.filterIndexed { i, _ -> i != at })
        } catch (e: Fail) {
            when (e.code) {
                Err.noLibrary -> null
                Err.staleRev -> {
                    probe(V.songs, serial)
                    null
                }
                else -> throw LinkCore.outcome(e.code, e.text)
            }
        }
    }

    override suspend fun trackIds(track: Long): TrackIds? {
        val info = trackInfo(track) ?: return null
        val parts = info.path.split("/").dropLast(1)
        val folders = parts.indices.map { core.ids.of(Kind.Folder, parts.take(it + 1).joinToString("/")) }
        val own = core.artistsOf(track)?.split(", ", " / ").orEmpty().filter { it.isNotEmpty() }.map { artistId(it) }.distinct()
        val head = core.albumArtistOf(track)?.takeIf { it.isNotEmpty() }
        val headId = head?.let { artistId(it) }
        val artists = (own + listOfNotNull(headId?.takeIf { core.port.albumArtists })).distinct()
        return TrackIds(artists, core.albumOf(track), null, folders, lit(track, own, head, headId))
    }

    private fun artistId(name: String): Long = Ids.id(Kind.Artist, name).also { if (core.ids.key(Kind.Artist, it) == null) core.ids.put(Kind.Artist, it, name) }

    private suspend fun lit(track: Long, own: List<Long>, head: String?, id: Long?): List<Long> {
        if (core.port.albumArtists) {
            val heads = id?.takeIf { listed(it) }?.let { listOf(it) } ?: own
            return heads + own.filter { it !in heads && !listed(it) }
        }
        if (head == null || id == null || id in own || ArtKey.fold(head) in NO_HOLD || !core.has(Feature.artistSongs)) return own
        return if (indexOf(Listing.ArtistTracks(id), Kind.Song, track) != null) own + id else own
    }

    private suspend fun listed(id: Long): Boolean = indexOf(Listing.Artists, Kind.Artist, id) != null

    override suspend fun artist(id: Long): Row? {
        fixed()
        core.listedRow(generation, Kind.Artist, id)?.let { return Rows.lib(core, Src.At(V.artists, null), it, generation) }
        val name = core.ids.key(Kind.Artist, id) ?: return null
        val albums = page(Listing.ArtistAlbums(id), 0, 0).total
        if (albums == 0) return null
        val songs = if (core.has(Feature.artistSongs)) page(Listing.ArtistTracks(id), 0, 0).total else null
        return Row(id, Kind.Artist, name, "", null, count = albums, count2 = songs)
    }

    override suspend fun pinned(kind: Kind, id: Long): Boolean = page(Listing.Pins, 0, Int.MAX_VALUE).rows.any { it.kind == kind && it.id == id }

    override suspend fun artRef(track: Long): ArtRef? {
        fixed()
        return Rows.playing(core, track)
    }

    override suspend fun art(ref: ArtRef, maxSide: Int): ByteArray? {
        fixed()
        if (ref !is ArtRef.Track || !core.has(Feature.art)) return null
        val got = suspendCancellableCoroutine { c ->
            val cancel = core.port.cover(ref.track, maxSide, ref.stamp.takeIf { it < 0 }, ref.artId) { c.resume(it) }
            c.invokeOnCancellation { cancel() }
        }
        return when (got) {
            is LinkPort.Cover.Bytes -> got.jpeg
            LinkPort.Cover.None -> null
            LinkPort.Cover.Again -> throw Busy("busy")
        }
    }

    companion object {
        const val WALK = 100
        private val EXITS = setOf(Enums.View.albums, Enums.View.artistAlbums, Enums.View.albumTracks)
        private const val REREADS = 2
        private const val QP_COUNT = 5000L
        private const val PATH = " / "
        private val NO_HOLD = setOf("various artists", "unknown artist")
    }
}
