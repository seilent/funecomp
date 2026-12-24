package net.seilent.funecomp.art

import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.ImgEntry
import net.seilent.funecomp.proto.ImgListReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funecomp.push.FullPush
import net.seilent.funecomp.push.Origins
import net.seilent.funecomp.push.SeenTimes
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibKey
import net.seilent.funekit.artist.Art
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.PushLedger
import net.seilent.funekit.artist.StoreException
import net.seilent.funekit.artist.Sweep
import net.seilent.funekit.core.ArtKey
import java.io.IOException
import java.util.zip.CRC32

class Forward(
    private val device: () -> DeviceState,
    private val art: (String, String?, Int, Int, Boolean, HttpRun) -> Art?,
    private val gate: () -> Boolean,
    private val sweeping: () -> Boolean,
    private val retagging: () -> Boolean,
    private val libGet: (Session, Long, Long?) -> Session.Result,
    private val breaker: Sweep.Breaker,
    private val online: () -> Boolean = { true },
    private val progress: () -> Unit = {},
    private val marks: Marks? = null,
    private val blocks: Blocks? = null,
    private val cached: (String, String?) -> Boolean = { _, _ -> true },
    private val holding: () -> Boolean = { true },
    private val cardDown: () -> Boolean = { false },
    private val pending: Pending? = null,
    private val phoneGate: () -> Boolean = { false },
    private val upgrades: Upgrades? = null,
    private val looking: () -> Boolean = { true },
    private val full: FullPush? = null,
    private val refetch: Refetch? = null,
    private val sent: (ArtPusher.Took) -> Unit = {},
    private val mine: (String, String?, Set<Long>) -> Boolean,
    private val pushed: (String, Long, Long) -> Boolean,
    private val times: () -> SeenTimes,
    private val picked: () -> (String, String?) -> Long? = { { _, _ -> null } },
    private val chosen: (String, String?) -> Boolean = { _, _ -> false },
    private val log: (String) -> Unit = {},
) {
    interface Upgrades {
        fun due(): List<Pair<String, String?>>
        fun run(name: String, mbid: String?, w: Int, h: Int, http: HttpRun): Upgraded?
        fun open(): Boolean
        fun at(key: String): Long?
    }

    class Upgraded(val replaced: Boolean, val bytes: Long, val key: String = "", val at: Long = 0)

    class Refetch(
        val data: () -> Boolean,
        val rearm: () -> Boolean,
        val unmetered: () -> Boolean,
        val epoch: () -> Int,
        val playing: () -> Boolean,
        val gapMs: Long = Proto.imgRefetchGapMs.toLong(),
        val clock: () -> Long = { System.nanoTime() / 1_000_000 },
        val sleep: (Long) -> Unit = { Thread.sleep(it) },
    )

    private class Item(val name: String, val mbid: String?, val entry: ImgEntry)

    private class Queue(val session: Session, val epoch: Int, val items: MutableList<Item>, val room: Long?, val pace: Pace) {
        val total = items.size
        var done = 0
        var bytes = 0L
        val tries = HashMap<String, Int>()
    }

    class Blocks(
        val records: ArtBlocks,
        val device: () -> String?,
        val keyOf: (String, String?) -> String,
        val hit: (String) -> Boolean = { false },
        val drops: ArtBlocks = ArtBlocks(),
        val lift: (ArtBlocks.Record) -> Set<Long> = { emptySet() },
        val holds: (String) -> Set<Long> = { emptySet() },
        val open: () -> Boolean = { true },
    ) {
        val ledger: PushLedger = requireNotNull(records.ledger) { "art blocks with no push ledger" }

        fun pending(device: String): List<Pair<ArtBlocks, ArtBlocks.Record>> = records.pending(device).map { records to it } + drops.pending(device).map { drops to it }
    }

    interface Marks {
        fun begin()
        fun mark(): Any
        fun holds(mark: Any): Boolean
    }

    private class Known(val session: Session, val rev: Long?, val names: MutableSet<String>, val budget: Sweep.Budget, val untagged: MutableSet<String>, val orphans: MutableSet<String>, val libOnly: MutableSet<String>) {
        var swept: Any? = null
        var tagged = false
    }

    private class Listed(val session: Session, val listing: ArtPusher.Listing, val records: Set<Pair<String, Long>>)

    private class Ask(val done: (List<ImgEntry>?) -> Unit, val again: Boolean = false)

    private class Seen(
        val session: Session,
        val epoch: Int,
        val entries: List<ImgEntry>,
        val kept: List<ImgEntry>,
        val crcs: Boolean,
        val run: Int,
        val ids: Set<Pair<String, Long>>,
        val held: Set<String>,
        val targets: List<ImgEntry>,
        val drawn: Map<String, Set<Long>>,
        val steps: Steps,
    )

    private class Steps(val rev: Long?) {
        var own = 0L
        var again = false
    }

    private class Before(val at: Long, val rev: Long?, val picked: (String, String?) -> Long?, val recorded: (ImgEntry) -> Long?)

    private class Split(val theirs: List<ImgEntry>, val held: Set<String>, val targets: List<ImgEntry>)

    @Volatile private var seen: Seen? = null
    private var runs = 0
    private val asks = ArrayList<Ask>()

    private var known: Known? = null
    private var queue: Queue? = null
    private var listed: Listed? = null
    private var libSet: Triple<Session, Long?, Set<String>?>? = null
    private var absent: Pair<Session, MutableSet<String>>? = null
    private var filled: Triple<Session, Int, Long?>? = null
    private var ladder: Pair<Session, Pace>? = null
    private var busyLogged: Session? = null
    private var movedAt: Pair<Session, Long>? = null
    private val sizes = HashMap<String, Int>()

    fun listed(s: Session?): List<ImgEntry>? = current(s)?.entries

    fun relist(done: (List<ImgEntry>?) -> Unit) {
        synchronized(asks) { asks.add(Ask(done)) }
    }

    fun run(s: Session, live: () -> Boolean, http: HttpRun): ArtPusher.Report {
        val r = stages(s, live, http)
        if (r.stop == ArtPusher.Stop.BUSY) return busy(s, r)
        if (cardDown() || !moved(s)) return r
        log("art list moved")
        return ArtPusher.Report(ArtPusher.Stop.PREEMPTED, r.pushed, r.stored, r.missing, r.failed, retry = gap(s))
    }

    private fun stages(s: Session, live: () -> Boolean, http: HttpRun): ArtPusher.Report {
        libSet = null
        runs++
        val asked = synchronized(asks) { asks.toList().also { asks.clear() } }
        if (cardDown()) {
            asked.forEach { it.done(null) }
            return ArtPusher.Report(ArtPusher.Stop.GATE)
        }
        val atCap = capped(s)
        if (atCap == ArtPusher.Stop.BUSY) {
            asked.forEach { it.done(null) }
            return ArtPusher.Report(ArtPusher.Stop.BUSY)
        }
        val looked = look(s, live, asked.isNotEmpty())
        val cut = looked?.stop == ArtPusher.Stop.PREEMPTED
        val (back, answer) = asked.partition { cut && !it.again }
        synchronized(asks) { asks.addAll(0, back.map { Ask(it.done, true) }) }
        answer.forEach { it.done(if (looked == null) current(s)?.entries else null) }
        looked?.let { return it }
        val keep = { live() && (seen?.session !== s || current(s) != null) && !moved(s) }
        val ph = if (atCap != null) null else pending?.let { p -> phone(s, keep, p, http) }
        if (ph != null && !ArtPusher.noRoom(ph)) return ph
        val hold = atCap != null || ph != null
        val pusher = ArtPusher(s, { n, m, w, h -> lookup(n, m, w, h, false, http) }, full, keep, { gate() && !moved(s) }, fits(s), cropOnly = crops(s), stepped = stepped, took = took)
        val library = ArtPusher(s, { n, m, w, h -> lookup(n, m, w, h, true, http) }, full, keep, { gate() && !moved(s) }, fits(s), cropOnly = crops(s), stepped = stepped, took = took)
        blocks?.let { b -> b.device()?.let { dev -> unblocked(s, library, keep, b, dev, hold)?.let { return if (ArtPusher.noRoom(it)) retagged(s, library, keep) ?: it else it } } }
        if (hold) return retagged(s, library, keep) ?: ph ?: ArtPusher.Report(atCap ?: ArtPusher.Stop.HELD)
        val st = device().playback.state
        val listed = cachedLib(s)
        val front = { n: String -> listed?.let { if (ArtKey.fold(n) in it) Enums.ImgOrigin.library else Enums.ImgOrigin.phone } }
        val curOrigin = { n: String -> if (st.source == Enums.Source.local) front(n) else ArtPusher.origin(st.source) }
        var now: ArtPusher.Report? = null
        val stop = run {
            val cur = pusher.run(playingArtists(st).filter { real(it.first) }, foreign(s), originOf = curOrigin)
            claim(s, cur, curOrigin)
            note(s, "current", cur)
            now = cur
            if (ArtPusher.noRoom(cur)) return@run retagged(s, library, keep) ?: cur
            if (cur.stop != ArtPusher.Stop.DONE) return@run cur
            val up = upcoming(s, st, keep).filter { real(it.first) }
            if (up.isNotEmpty()) {
                val q = pusher.run(up, foreign(s), originOf = front)
                claim(s, q, front)
                note(s, "queue", q)
                if (ArtPusher.noRoom(q)) return@run retagged(s, library, keep) ?: q
                if (q.stop != ArtPusher.Stop.DONE) return@run q
            }
            val playing = playingArtists(st).filter { real(it.first) }
            upgrade(s, pusher, keep, playing.map { Triple(it.first, it.second, curOrigin(it.first)) } + up.map { Triple(it.first, it.second, front(it.first)) }, null, http)?.let { return@run if (ArtPusher.noRoom(it)) retagged(s, library, keep) ?: it else it }
            retagged(s, library, keep)?.let { return@run it }
            if (holding()) held(s, library, keep)?.let { return@run it }
            if (!looking()) return now!!
            upgrades?.takeIf { it.open() }?.let { u ->
                val seen = (playing + up).mapTo(HashSet()) { it.first }
                pending(s, library, keep, u, seen)?.let { return@run it }
                upgrade(s, library, keep, u.due().filter { real(it.first) && it.first !in seen }.map { Triple(it.first, it.second, libOrigin(s, keep, it.first)) }, u::open, http)?.let { return@run it }
            }
            null
        }
        if (stop != null && stop.stop != ArtPusher.Stop.GATE) return stop
        repush(s, library, keep, http)?.let { return if (ArtPusher.noRoom(it)) retagged(s, library, keep) ?: it else it }
        if (stop != null) return stop
        if (!sweeping()) return now!!
        capped(s)?.let { return ArtPusher.Report(it) }
        return sweep(s, library, keep)
    }

    private fun busy(s: Session, r: ArtPusher.Report): ArtPusher.Report {
        seen = null
        known = null
        listed = null
        queue = null
        filled = null
        synchronized(asks) { asks.toList().also { asks.clear() } }.forEach { it.done(null) }
        if (cardDown()) return ArtPusher.Report(ArtPusher.Stop.GATE, r.pushed, r.stored, r.missing, r.failed)
        val pace = ladder?.takeIf { it.first === s }?.second ?: Pace().also { ladder = s to it }
        if (busyLogged !== s) {
            busyLogged = s
            log("art list busy")
        }
        return ArtPusher.Report(ArtPusher.Stop.BUSY, r.pushed, r.stored, r.missing, r.failed, retry = pace.backoff())
    }

    private fun read(pusher: ArtPusher): ArtPusher.Listing? = pusher.listing()?.also { ladder = null }

    private fun busyList(pusher: ArtPusher): ArtPusher.Report? = if (pusher.listFailed == Err.busy) ArtPusher.Report(ArtPusher.Stop.BUSY) else null

    private val took: (ArtPusher.Took) -> Unit = { t ->
        if (t.done) filled = filled?.let { Triple(it.first, it.second, it.third?.plus(t.size)) }
        sent(t)
    }

    private val stepped: (Boolean) -> Unit = { sure ->
        seen?.steps?.takeIf { it.rev != null }?.let {
            it.own++
            if (!sure) it.again = true
        }
    }

    private fun fits(s: Session): (Long) -> ArtPusher.Stop? = { size -> capped(s, size) }

    private fun look(s: Session, keep: () -> Boolean, again: Boolean): ArtPusher.Report? {
        if (s.hello?.has("imgSource") != true) return null
        val epoch = device().card.epoch
        val stale = moved(s)
        if (!again) {
            if (stale) {
                if (gap(s) > 0) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
                movedAt = s to System.nanoTime() / 1_000_000
            } else if (current(s)?.steps?.again == false) {
                return null
            }
        }
        val pusher = ArtPusher(s, { _, _, _, _ -> null }, keep, gate)
        val t0 = System.nanoTime()
        val before = before(s)
        val l = read(pusher) ?: run {
            if (stale) seen = null
            return busyList(pusher) ?: if (s.closedReason != null || !keep()) stopped(s) else ArtPusher.Report(ArtPusher.Stop.GATE).also { if (!carded(pusher)) log("art pushes held, the listing failed") }
        }
        val v = seen(s, epoch, l, blocks?.let { b -> b.device()?.let { idsOf(b.pending(it)) } }.orEmpty(), before)
        seen = v
        val timed = v.entries.filter { it.srcMadeS != null }
        log("art list ${v.entries.size} kept ${v.kept.size} in ${(System.nanoTime() - t0) / 1_000_000} ms timed ${timed.size} ahead ${timed.count { e -> madeAt(e) != e.srcMadeS?.times(1000) }}")
        return null
    }

    private fun moved(s: Session): Boolean {
        val steps = current(s)?.steps ?: return false
        val rev = device().playback.state.artRev ?: return false
        return steps.rev.let { it == null || ((rev - it) and 0xFFFFFFFFL) > steps.own }
    }

    private fun gap(s: Session): Long = movedAt?.takeIf { it.first === s }?.let { (it.second + RELIST_GAP_MS - System.nanoTime() / 1_000_000).coerceAtLeast(0) } ?: 0L

    private fun before(s: Session): Before {
        val b = Before(System.currentTimeMillis(), device().playback.state.artRev, picked(), recorded())
        if (moved(s) || seen?.takeIf { it.session === s }?.steps?.again == true) {
            known = null
            queue = null
            listed = null
        }
        return b
    }

    private fun seen(s: Session, epoch: Int, l: ArtPusher.Listing, ids: Set<Pair<String, Long>>, b: Before): Seen {
        first(l.entries, b)
        val v = split(l)
        return Seen(s, epoch, l.entries.toList(), v.theirs, l.srcRoom != null, runs, ids, v.held, v.targets, drawn(v.theirs), Steps(b.rev))
    }

    private fun recorded(): (ImgEntry) -> Long? {
        val b = blocks ?: return { null }
        val named = HashMap<String, Long>()
        val keyed = HashMap<String, Long>()
        for (r in b.records.records()) {
            if (r is ArtBlocks.Block && r.source.isEmpty()) continue
            named.putIfAbsent(ArtKey.fold(r.name), r.at)
            if (r is ArtBlocks.Block) listOfNotNull(r.key, r.mbid).forEach { keyed.putIfAbsent(it, r.at) }
        }
        return { e -> listOfNotNull(named[ArtKey.fold(e.name)], keyed[b.keyOf(e.name, e.mbid)], e.mbid?.let { keyed[it.trim().lowercase()] }).maxOrNull() }
    }

    private fun first(entries: List<ImgEntry>, b: Before) {
        val ahead = entries.mapNotNull { e ->
            val made = e.srcMadeS?.takeIf { it * 1000 > b.at } ?: return@mapNotNull null
            val at = maxOf(b.at, b.picked(e.name, e.mbid)?.plus(1) ?: 0L, b.recorded(e)?.plus(1) ?: 0L)
            if (made * 1000 > at) SeenTimes.Row(e.name, sourceCrc(e), made, at) else null
        }
        if (ahead.isNotEmpty()) times().add(ahead)
    }

    private fun sourceCrc(e: ImgEntry): Long = e.srcCrc ?: e.crc ?: 0L

    private fun madeAt(e: ImgEntry): Long? {
        val made = e.srcMadeS ?: return null
        return minOf(made * 1000, times().at(e.name, sourceCrc(e), made) ?: Long.MAX_VALUE)
    }

    private fun ours(e: ImgEntry, crcs: Set<Long>): Boolean = e.srcMadeS.let { if (it == null) mine(e.name, e.mbid, crcs) else pushed(e.name, sourceCrc(e), it) }

    private fun cropped(e: ImgEntry): Boolean {
        if ((e.srcCrc ?: 0L) == 0L) return false
        val at = madeAt(e) ?: return false
        return e.crc?.let { pushed(e.name, it, at / 1000) } == true
    }

    private fun spared(r: ArtBlocks.Record, e: ImgEntry): Boolean {
        if (r is ArtBlocks.Drop || (r is ArtBlocks.Block && r.source.isEmpty())) return false
        val at = madeAt(e) ?: return false
        return at > r.at && !ours(e, crcs(e))
    }

    private fun split(l: ArtPusher.Listing): Split {
        val withCrcs = l.srcRoom != null
        val theirs = ArrayList<ImgEntry>()
        val held = HashSet<String>()
        val targets = ArrayList<ImgEntry>()
        for (e in l.entries) {
            if (!withCrcs) {
                targets += e
                continue
            }
            val c = crcs(e)
            val foreign = c.isEmpty() || !ours(e, c)
            if (foreign && !cropped(e)) theirs += e
            val src = e.srcCrc
            if (src != null && src != 0L && (foreign || !ours(e, setOf(src)))) {
                held += ArtKey.fold(e.name)
                targets += e.copy(crc = null)
            } else {
                targets += e
            }
        }
        return Split(theirs, held, targets)
    }

    private fun drawn(theirs: List<ImgEntry>): Map<String, Set<Long>> =
        theirs.filter { (it.crc ?: 0L) != 0L }.groupBy { ArtKey.fold(it.name) }.mapValues { (_, es) -> es.mapTo(HashSet()) { it.crc!! } }

    fun foreignDrawn(s: Session?): Map<String, Set<Long>> = current(s)?.drawn.orEmpty()

    private fun heldTheirs(entries: List<ImgEntry>): Set<String> =
        entries.filter { e -> e.srcCrc.let { it != null && it != 0L && !ours(e, setOf(it)) } }.mapTo(HashSet()) { ArtKey.fold(it.name) }

    private fun crops(s: Session): (String) -> Boolean = { n -> ArtKey.fold(n) in current(s)?.held.orEmpty() }

    private fun idsOf(todo: List<Pair<ArtBlocks, ArtBlocks.Record>>): Set<Pair<String, Long>> = todo.mapTo(HashSet()) { it.second.key to it.second.at }

    private fun current(s: Session?): Seen? = seen?.takeIf { it.session === s && it.epoch == device().card.epoch }

    private fun foreign(s: Session): Set<String> {
        val p = picked()
        return current(s)?.kept.orEmpty().filter { e -> p(e.name, e.mbid).let { at -> at == null || (madeAt(e) ?: at) > at } }.mapTo(HashSet()) { ArtKey.fold(it.name) }
    }

    private fun gone(s: Session, name: String) {
        val v = seen?.takeIf { it.session === s } ?: return
        seen = Seen(s, v.epoch, v.entries.filter { it.name != name }, v.kept.filter { it.name != name }, v.crcs, v.run, v.ids, v.held, v.targets.filter { it.name != name }, v.drawn - ArtKey.fold(name), v.steps)
    }

    private fun crcs(e: ImgEntry): Set<Long> = setOfNotNull(e.crc, e.srcCrc) - 0L

    private fun retagged(s: Session, library: ArtPusher, keep: () -> Boolean): ArtPusher.Report? =
        if (retagging() && s.hello?.has("imgOrigin") == true) retag(s, library, keep) else null

    private fun capped(s: Session, size: Long = 0): ArtPusher.Stop? {
        if ((s.hello?.minor ?: -1) >= CAP_DROPPED_MINOR) return null
        val epoch = device().card.epoch
        val kept = filled?.takeIf { it.first === s && it.second == epoch }
        val bytes = (if (kept != null) kept.third else when (val r = s.call(Msg.IMG_LIST, Req.imgList(0, 1))) {
            is Session.Result.Ok -> ImgListReply.from(r.body).bytes.also {
                filled = Triple(s, epoch, it)
                ladder = null
            }
            else -> {
                if (r is Session.Result.Failed && r.error.code == Err.busy) return ArtPusher.Stop.BUSY
                log("art pushes held, IMG_LIST ${if (r is Session.Result.Failed) "error ${r.error.code}" else r.javaClass.simpleName.lowercase()}")
                return ArtPusher.Stop.GATE
            }
        }) ?: return null
        if (bytes + size < CAP_BYTES) return null
        log("art pushes held, the unit lists $bytes bytes${if (size > 0) " and $size more" else ""} at its cap")
        return ArtPusher.Stop.HELD
    }

    private fun phone(s: Session, keep: () -> Boolean, p: Pending, http: HttpRun): ArtPusher.Report? {
        val now = phoneArtists(device().playback.state)
        p.take(now)
        val b = blocks
        val dev = b?.device()
        val v = seen?.takeIf { it.session === s }
        val held = if (b == null || dev == null) emptySet() else b.pending(dev).map { it.second }.filter { r -> v == null || v.targets.any { matches(r, it, b, v.crcs) && !spared(r, it) } }.mapTo(HashSet()) { it.key }
        val first = now.mapTo(HashSet()) { it.first }
        val list = p.list().filter { b == null || b.keyOf(it.name, it.mbid) !in held }.sortedBy { it.name !in first }
        if (list.isEmpty()) return null
        val r = ArtPusher(s, { n, m, w, h -> lookup(n, m, w, h, false, http) }, full, keep, { (gate() || phoneGate()) && !moved(s) }, fits(s), cropOnly = crops(s), stepped = stepped, took = took).run(list.map { it.name to it.mbid }, foreign(s), origin = Enums.ImgOrigin.phone)
        note(s, "phone", r)
        p.remove(r.pushed.keys + r.stored + r.missing)
        return r.takeIf { it.stop == ArtPusher.Stop.CLOSED || it.stop == ArtPusher.Stop.PREEMPTED || it.stop == ArtPusher.Stop.UNSUPPORTED || it.stop == ArtPusher.Stop.BUSY || ArtPusher.noRoom(it) }
    }

    private fun unblocked(s: Session, pusher: ArtPusher, keep: () -> Boolean, b: Blocks, dev: String, hold: Boolean): ArtPusher.Report? {
        val todo = b.pending(dev)
        val ids = idsOf(todo)
        val v = seen?.takeIf { it.session === s && it.crcs }
        val withCrcs = v != null
        val l = when {
            todo.isEmpty() -> null
            v != null -> relisted(s, pusher, v, todo.map { it.second }, ids, b)
            else -> {
                listed?.takeIf { it.session === s && it.records.containsAll(ids) }?.listing ?: read(pusher)?.also { l ->
                    listed = Listed(s, l, ids)
                    know(s, pusher, l)
                }
            }
        }
        if (todo.isNotEmpty() && l == null) {
            if (s.closedReason != null) return ArtPusher.Report(ArtPusher.Stop.CLOSED)
            busyList(pusher)?.let { return it }
            if (carded(pusher)) return ArtPusher.Report(ArtPusher.Stop.GATE)
            if (keep()) log("art del list failed")
        }
        if (l != null) {
            val k = known?.takeIf { it.session === s }
            val targets = if (withCrcs) seen?.takeIf { it.session === s }?.targets ?: split(l).targets else l.entries
            for ((owner, r) in todo) {
                if ((!withCrcs && r is ArtBlocks.Drop && (b.hit(r.key) || (r.cleared && picked()(r.name, r.mbid) != null))) || (withCrcs && r !is ArtBlocks.Drop && sums(r).isEmpty())) {
                    owner.applied(r, dev)
                    owner.save()
                    continue
                }
                val names = targets.filter { e -> matches(r, e, b, withCrcs) && !spared(r, e) }.map { it.name }.filter { it in l.names }
                if (names.isEmpty() && withCrcs && r !is ArtBlocks.Drop) continue
                var ok = true
                for (n in names) {
                    if (!keep()) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
                    if (!b.open()) return ArtPusher.Report(ArtPusher.Stop.GATE)
                    val res = s.call(Msg.IMG_DEL, Req.imgDel(n))
                    log("art del $n -> ${if (res is Session.Result.Failed) "error ${res.error.code}" else res.javaClass.simpleName.lowercase()}")
                    val absent = res is Session.Result.Failed && res.error.code == Err.notFound
                    if (res is Session.Result.Ok || absent) gone(s, n)
                    if (res is Session.Result.Ok) {
                        stepped(false)
                        filled = null
                        k?.names?.remove(n)
                        k?.orphans?.remove(n)
                        k?.untagged?.remove(n)
                        k?.libOnly?.remove(n)
                        l.names.remove(n)
                    } else if (!(withCrcs && absent)) {
                        ok = false
                    }
                }
                if (ok) {
                    owner.applied(r, dev)
                    owner.save()
                }
            }
        }
        val pushes = if (hold) emptyList() else b.ledger.pushes(dev)
        val origins = s.hello?.has("imgOrigin") == true
        var lib: Set<String>? = null
        var skip = false
        val theirs = foreign(s)
        for (p in pushes) {
            if (origins && p.origin == null && lib == null) {
                if (skip) continue
                val got = rows(s, device().lib.dataRev, keep)
                if (got !is Rows.Got) {
                    if (s.closedReason != null) return ArtPusher.Report(ArtPusher.Stop.CLOSED)
                    if (!keep()) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
                    log("art unblock rows failed")
                    skip = true
                    continue
                }
                lib = got.names()
            }
            val origin = Origins.wire(p.origin) ?: lib?.let { if (ArtKey.fold(p.name) in it) Enums.ImgOrigin.library else Enums.ImgOrigin.phone }
            val r = pusher.run(listOf(p.name to p.mbid), theirs, origin = origin)
            note(s, "unblock", r)
            if (p.name in r.pushed || p.name in r.stored || p.name in r.missing) b.ledger.pushed(p, dev)
            if (r.stop != ArtPusher.Stop.DONE) {
                b.records.save()
                return r
            }
        }
        if (pushes.isNotEmpty()) b.records.save()
        return null
    }

    private fun relisted(s: Session, pusher: ArtPusher, v: Seen, todo: List<ArtBlocks.Record>, ids: Set<Pair<String, Long>>, b: Blocks): ArtPusher.Listing? {
        val stale = v.run != runs && (!v.ids.containsAll(ids) || todo.any { r -> v.targets.any { matches(r, it, b, true) && !spared(r, it) } })
        if (!stale) return ArtPusher.Listing(v.entries.mapTo(HashSet()) { it.name }, null, null, v.entries)
        val before = before(s)
        return read(pusher)?.also { l ->
            seen = seen(s, device().card.epoch, l, ids, before)
            know(s, pusher, l)
        }
    }

    private fun know(s: Session, pusher: ArtPusher, l: ArtPusher.Listing) {
        val cap = l.cap
        if (cap != null && known?.session !== s) known = Known(s, device().lib.dataRev, HashSet(l.names), budget(pusher, l, cap), untagged(l), orphans(l), libOnly(l))
    }

    private fun sums(r: ArtBlocks.Record): Set<Long> = when (r) {
        is ArtBlocks.Block -> r.crcs + setOfNotNull(r.crc)
        is ArtBlocks.Reject -> r.crcs + setOfNotNull(r.crc)
        is ArtBlocks.Drop -> r.crcs
    }

    private fun upgrade(s: Session, pusher: ArtPusher, keep: () -> Boolean, names: List<Triple<String, String?, Int?>>, gate: (() -> Boolean)?, http: HttpRun): ArtPusher.Report? {
        val u = upgrades ?: return null
        val w = s.hello?.backdropW ?: return null
        val h = s.hello?.backdropH ?: return null
        val todo = names.distinctBy { it.first }
        if (todo.isEmpty() || !online()) return null
        var n = 0
        var bytes = 0L
        var have: Set<String>? = null
        val theirs = foreign(s)
        try {
            for ((name, mbid, origin) in todo) {
                if (!keep()) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
                if (gate?.invoke() == false || breaker.open) break
                if (chosen(name, mbid) && ArtKey.fold(name) in foreignDrawn(s)) continue
                val r = try {
                    u.run(name, mbid, w, h, http).also { if (it != null) breaker.result(false) }
                } catch (e: StoreException) {
                    log("art upgrade $name not saved: ${e.message}")
                    null
                } catch (e: IOException) {
                    if (online()) breaker.result(true)
                    log("art upgrade $name: $e")
                    null
                } ?: continue
                n++
                bytes += r.bytes
                if (!r.replaced) continue
                val dev = blocks?.device()
                blocks?.let { b ->
                    b.ledger.upgraded(r.key, name, mbid, r.at, null, Origins.of(kept(origin)))
                    b.records.save()
                }
                if (gate != null) {
                    val names = have ?: known?.takeIf { it.session === s }?.names ?: read(pusher)?.names ?: return busyList(pusher) ?: stopped(s)
                    have = names
                    if (name !in names) continue
                }
                val p = pusher.run(listOf(name to mbid), theirs, origin = origin)
                claim(s, p) { origin }
                note(s, "upgrade", p)
                if (p.stop != ArtPusher.Stop.DONE) return p
                if (dev != null && (name in p.pushed || name in p.stored)) blocks?.let { b ->
                    b.ledger.upgrades(dev).firstOrNull { it.key == r.key }?.let { b.ledger.upgradeDone(it, dev) }
                    b.records.save()
                }
            }
        } finally {
            if (n > 0) log("art upgrade $n of ${todo.size} $bytes")
        }
        return null
    }

    private fun pending(s: Session, pusher: ArtPusher, keep: () -> Boolean, u: Upgrades, seen: Set<String>): ArtPusher.Report? {
        val b = blocks ?: return null
        val dev = b.device() ?: return null
        val list = b.ledger.upgrades(dev)
        if (list.isEmpty()) return null
        val rev = device().lib.dataRev
        val k = known?.takeIf { it.session === s && it.rev == rev } ?: run {
            val l = read(pusher) ?: return busyList(pusher) ?: stopped(s)
            val cap = l.cap ?: return null
            Known(s, rev, l.names, budget(pusher, l, cap), untagged(l), orphans(l), libOnly(l)).also { known = it }
        }
        var dirty = false
        val theirs = foreign(s)
        try {
            for (r in list) {
                if (!keep()) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
                if (!u.open()) break
                if (u.at(r.key) != r.at) {
                    b.ledger.dropUpgrade(r)
                    dirty = true
                    continue
                }
                if (r.name in seen || r.name !in k.names) {
                    b.ledger.upgradeDone(r, dev)
                    dirty = true
                    continue
                }
                if (!k.budget.room) break
                val origin = kept(Origins.wire(r.origin)) ?: libOrigin(s, keep, r.name)
                val p = pusher.run(listOf(r.name to r.mbid), theirs, origin = origin)
                claim(s, p) { origin }
                note(s, "upgrade", p)
                if (r.name in p.pushed || r.name in p.stored) {
                    b.ledger.upgradeDone(r, dev)
                    dirty = true
                }
                if (p.stop != ArtPusher.Stop.DONE) return p
            }
        } finally {
            if (dirty) b.records.save()
        }
        return null
    }

    private fun orphans(l: ArtPusher.Listing): MutableSet<String> =
        l.entries.filter { it.name in l.names && !cached(it.name, it.mbid) }.mapTo(HashSet()) { it.name }

    private fun held(s: Session, pusher: ArtPusher, keep: () -> Boolean): ArtPusher.Report? {
        val b = blocks ?: return null
        val dev = b.device() ?: return null
        val list = b.ledger.held(dev)
        if (list.isEmpty()) return null
        val rev = device().lib.dataRev
        val k = known?.takeIf { it.session === s && it.rev == rev } ?: run {
            val l = read(pusher) ?: return busyList(pusher) ?: if (s.closedReason != null || !keep()) stopped(s) else if (carded(pusher)) ArtPusher.Report(ArtPusher.Stop.GATE) else null
            log("art list names=${l.names.size} bytes=${l.bytes} cap=${l.cap}")
            val cap = l.cap ?: return null
            Known(s, rev, l.names, budget(pusher, l, cap), untagged(l), orphans(l), libOnly(l)).also { known = it }
        }
        val pushed = LinkedHashMap<String, Long>()
        val stored = ArrayList<String>()
        val missing = ArrayList<String>()
        val failed = ArrayList<String>()
        var dirty = false
        var count = 0
        val theirs = foreign(s)
        fun report(stop: ArtPusher.Stop) = ArtPusher.Report(stop, pushed, stored, missing, failed).also {
            if (dirty) b.records.save()
            say("held", it)
        }
        for (h in list) {
            if (!keep()) return report(ArtPusher.Stop.PREEMPTED)
            if (!holding()) break
            if (device().lib.dataRev != rev) {
                if (dirty) b.records.save()
                return null
            }
            if (!k.budget.room) break
            if (h.name !in k.names) {
                b.ledger.released(h)
                dirty = true
                continue
            }
            val origin = libOrigin(s, keep, h.name)
            val r = pusher.run(listOf(h.name to h.mbid), theirs, origin = origin)
            claim(s, r) { origin }
            pushed += r.pushed
            stored += r.stored
            missing += r.missing
            failed += r.failed
            k.names += r.stored + r.pushed.keys
            if (h.name in r.pushed || h.name in r.stored || h.name in r.missing) {
                b.ledger.released(h)
                dirty = true
            }
            if (++count % CREDITS_EVERY == 0) progress()
            if (r.stop == ArtPusher.Stop.GATE) break
            if (r.stop != ArtPusher.Stop.DONE) return report(r.stop)
        }
        report(ArtPusher.Stop.DONE)
        return null
    }

    private fun repush(s: Session, pusher: ArtPusher, keep: () -> Boolean, http: HttpRun): ArtPusher.Report? {
        if (!looking()) return null
        val rf = refetch ?: return null
        val fp = full ?: return null
        if (!pusher.sources) return null
        val epoch = rf.epoch()
        val q = queue?.takeIf { it.session === s && it.epoch == epoch } ?: run {
            val l = read(pusher) ?: return busyList(pusher) ?: if (s.closedReason != null || !keep()) stopped(s) else if (carded(pusher)) ArtPusher.Report(ArtPusher.Stop.GATE) else null
            val blocked = blocks?.let { blockCrcs(it) }.orEmpty()
            failed(fp, l)
            Queue(s, epoch, order(s, l, blocked, keep), l.srcRoom, Pace(rf.gapMs)).also {
                queue = it
                log("art repush list ${it.total} of ${l.entries.size} room=${l.srcRoom}")
            }
        }
        var i = 0
        while (i < q.items.size) {
            if (!keep()) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
            if (s.closedReason != null) return ArtPusher.Report(ArtPusher.Stop.CLOSED)
            if (cardDown()) return ArtPusher.Report(ArtPusher.Stop.GATE)
            val it = q.items[i]
            val noData = (q.room ?: 0) <= 0 || fp.low(s)
            if (!cached(it.name, it.mbid) && (!rf.unmetered() || breaker.open || !online() || noData || !rf.data())) {
                i++
                continue
            }
            val a = try {
                lookup(it.name, it.mbid, ArtPusher.FIT_W, ArtPusher.FIT_H, true, http)
            } catch (e: StoreException) {
                log("art repush ${it.name} not saved: ${e.message}")
                val n = (q.tries[it.name] ?: 0) + 1
                q.tries[it.name] = n
                if (n >= Proto.imgRefetchTries) q.items.removeAt(i) else i++
                continue
            } catch (e: IOException) {
                null
            }
            val f = a?.key?.let { k -> fp.of(k) }
            if (f == null) {
                q.items.removeAt(i)
                continue
            }
            val rearm = it.entry.srcCrc != null && it.entry.srcCrc == f.crc
            if (rearm && !rf.rearm()) return ArtPusher.Report(ArtPusher.Stop.GATE)
            if (!rearm && noData) {
                i++
                continue
            }
            if (!paced(q, rf, keep)) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
            val t0 = rf.clock()
            val one = ArtPusher(s, { n, m, w, h -> lookup(n, m, w, h, true, http) }, fp, keep, { (if (rearm) rf.rearm() else rf.data()) && !moved(s) }, fits(s), cropOnly = crops(s), stepped = stepped, took = took)
            val origin = it.entry.origins.firstOrNull() ?: if (holding()) libOrigin(s, keep, it.name) else cachedLib(s)?.let { lib -> if (ArtKey.fold(it.name) in lib) Enums.ImgOrigin.library else Enums.ImgOrigin.phone }
            val r = one.run(listOf(it.name to it.mbid), origin = origin, rearm = rearm)
            claim(s, r) { origin }
            val end = rf.clock()
            q.pace.ended(end, end - t0)
            when {
                it.name in r.pushed || it.name in r.stored || it.name in r.missing -> {
                    q.items.removeAt(i)
                    q.done++
                    q.pace.reset()
                    if (it.name in r.pushed) q.bytes += f.bytes.size
                    log("art repush ${q.done} of ${q.total} ${q.bytes}")
                }
                r.stop == ArtPusher.Stop.ABORTED && r.code == Err.busy && !r.aborted -> {
                    val wait = q.pace.backoff()
                    if (!pause(wait, rf, keep)) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
                }
                r.stop != ArtPusher.Stop.DONE -> return r
                else -> {
                    val n = (q.tries[it.name] ?: 0) + 1
                    q.tries[it.name] = n
                    if (n >= Proto.imgRefetchTries) q.items.removeAt(i)
                }
            }
        }
        return null
    }

    private fun paced(q: Queue, rf: Refetch, keep: () -> Boolean): Boolean {
        val next = q.pace.next(rf.playing()) ?: return true
        return pause(next - rf.clock(), rf, keep)
    }

    private fun pause(ms: Long, rf: Refetch, keep: () -> Boolean): Boolean {
        val end = rf.clock() + ms
        while (rf.clock() < end) {
            if (!keep()) return false
            rf.sleep(minOf(PAUSE_STEP_MS, end - rf.clock()).coerceAtLeast(1))
        }
        return true
    }

    private fun failed(fp: FullPush, l: ArtPusher.Listing) {
        for (e in l.entries) {
            if (e.full == true) continue
            val key = e.srcCrc?.let { fp.sentAs(e.name, it) } ?: continue
            fp.refused(key)
            log("art repush render failed or set aside ${e.name}")
        }
    }

    private fun order(s: Session, l: ArtPusher.Listing, blocked: Set<Long>, keep: () -> Boolean): MutableList<Item> {
        val recorded = { e: ImgEntry -> blocks?.let { b -> b.records.records().any { r -> matches(r, e, b, l.srcRoom != null) } } == true }
        val theirs = foreign(s)
        val held = if (l.srcRoom != null) heldTheirs(l.entries) else emptySet()
        val open = l.entries.filter { it.full != true && it.name in l.names && it.name.isNotBlank() && real(it.name) && !recorded(it) && it.srcCrc !in blocked && ArtKey.fold(it.name) !in theirs && ArtKey.fold(it.name) !in held }
        val st = device().playback.state
        val first = playingArtists(st).map { it.first } + upcoming(s, st, keep).map { it.first }
        val rank = HashMap<String, Int>()
        first.forEachIndexed { i, n -> rank.putIfAbsent(Names.fold(n), i) }
        return open.sortedWith(compareBy<ImgEntry> { rank[Names.fold(it.name)] ?: Int.MAX_VALUE }.thenByDescending { it.shownS ?: 0 })
            .mapTo(ArrayList()) { Item(it.name, it.mbid, it) }
    }

    private fun blockCrcs(b: Blocks): Set<Long> = b.records.records().flatMapTo(HashSet()) { sums(it) }

    private fun untagged(l: ArtPusher.Listing): MutableSet<String> =
        l.entries.filter { it.origins.isEmpty() && it.name.isNotBlank() }.mapTo(LinkedHashSet()) { it.name }

    private fun libOnly(l: ArtPusher.Listing): MutableSet<String> =
        l.entries.filter { it.origins == listOf(Enums.ImgOrigin.library) && it.name.isNotBlank() }.mapTo(LinkedHashSet()) { it.name }

    private fun budget(pusher: ArtPusher, l: ArtPusher.Listing, cap: Long) = if (pusher.sources) Sweep.Budget(0, Long.MAX_VALUE / 10) else Sweep.Budget(l.bytes ?: 0, cap)

    private fun carded(pusher: ArtPusher) = pusher.listFailed == Err.noCard || cardDown()

    private fun stopped(s: Session) = ArtPusher.Report(if (s.closedReason != null) ArtPusher.Stop.CLOSED else ArtPusher.Stop.PREEMPTED)

    private fun retag(s: Session, pusher: ArtPusher, keep: () -> Boolean): ArtPusher.Report? {
        val d = device()
        val album = d.albumArtists ?: return null
        val rev = d.lib.dataRev
        val k = known?.takeIf { it.session === s && it.rev == rev } ?: run {
            val l = read(pusher) ?: return busyList(pusher) ?: if (s.closedReason != null || !keep()) stopped(s) else if (carded(pusher)) ArtPusher.Report(ArtPusher.Stop.GATE) else null
            log("art list names=${l.names.size} bytes=${l.bytes} cap=${l.cap}")
            val cap = l.cap ?: return null
            Known(s, rev, l.names, budget(pusher, l, cap), untagged(l), orphans(l), libOnly(l)).also { known = it }
        }
        if (k.tagged) return null
        val lib = when (val got = rows(s, rev, keep)) {
            is Rows.Got -> got.names()
            is Rows.Stop -> return if (s.closedReason != null || !keep()) stopped(s) else null
            is Rows.Restart -> return null
        }
        val ours = absent?.takeIf { it.first === s }?.second.orEmpty()
        val theirs = foreign(s)
        val todo = (k.untagged.mapNotNull { n ->
            when {
                ArtKey.fold(n) in lib -> n to Enums.ImgOrigin.library
                n in ours && !album -> n to Enums.ImgOrigin.phone
                else -> null
            }
        } + (if (album) emptyList() else k.libOnly.filter { ArtKey.fold(it) !in lib }.map { it to Enums.ImgOrigin.phone })).filter { ArtKey.fold(it.first) !in theirs }
        val total = todo.size
        var tagged = 0
        var gone = 0
        for ((name, origin) in todo) {
            if (!keep()) return ArtPusher.Report(ArtPusher.Stop.PREEMPTED)
            if (!retagging() || known !== k || device().lib.dataRev != rev) return null
            val r = s.call(Msg.IMG_TAG, Req.imgTag(name, origin))
            when {
                r is Session.Result.Ok -> {
                    stepped(false)
                    tagged++
                }
                r is Session.Result.Closed -> return ArtPusher.Report(ArtPusher.Stop.CLOSED)
                r is Session.Result.Failed && r.error.code == Err.notFound -> {
                    k.names.remove(name)
                    gone++
                }
                r is Session.Result.Failed && (r.error.code == Err.busy || r.error.code == Err.noCard) -> {
                    log("art tag $name -> error ${r.error.code}")
                    return null
                }
                else -> log("art tag $name -> ${if (r is Session.Result.Failed) "error ${r.error.code}" else r.javaClass.simpleName.lowercase()}")
            }
            k.untagged.remove(name)
            k.libOnly.remove(name)
        }
        k.untagged.clear()
        k.libOnly.clear()
        k.tagged = true
        log("art tag tagged=$tagged gone=$gone of $total")
        return null
    }

    private fun matches(r: ArtBlocks.Record, e: ImgEntry, b: Blocks, withCrcs: Boolean): Boolean {
        val tagged = r.mbid != null && e.mbid?.trim()?.lowercase() == r.mbid
        val keyed = b.keyOf(e.name, e.mbid) == r.key
        if (!withCrcs) return (tagged || keyed || (Names.mbid(e.mbid) == null && "name:" + Names.fold(e.name) == r.key)) && (r !is ArtBlocks.Reject || Names.fold(e.name) == Names.fold(r.name))
        val named = ArtKey.fold(e.name) == ArtKey.fold(r.name)
        val set = when (r) {
            is ArtBlocks.Block -> if (named || keyed || tagged) sums(r) - b.lift(r) else return false
            is ArtBlocks.Reject -> if (named) sums(r) - b.lift(r) else return false
            is ArtBlocks.Drop -> if (named) r.crcs - b.holds(r.key) else return false
        }
        return crcs(e).any { it in set }
    }

    private fun lookup(name: String, mbid: String?, w: Int, h: Int, library: Boolean, http: HttpRun): Art? {
        val counted = online()
        try {
            val a = art(name, mbid, w, h, library, http)
            if (counted) breaker.result(false)
            if (a != null) synchronized(sizes) { sizes[name] = a.jpeg.size }
            return a?.takeIf { !barred(name, it) }
        } catch (e: StoreException) {
            throw e
        } catch (e: IOException) {
            if (counted) breaker.result(true)
            throw e
        }
    }

    private fun barred(name: String, a: Art): Boolean {
        val b = blocks ?: return false
        val f = ArtKey.fold(name)
        val records = b.records.records().filter { ArtKey.fold(it.name) == f }
        if (records.isEmpty()) return false
        val made = a.key?.let(b.holds).orEmpty() + CRC32().apply { update(a.jpeg) }.value
        return records.any { r -> (sums(r) - b.lift(r)).any { it in made } }
    }

    private sealed class Rows {
        class Got(val rows: List<Sweep.Row>) : Rows() {
            fun names(): Set<String> = rows.mapTo(HashSet()) { ArtKey.fold(it.name) }
        }
        object Restart : Rows()
        object Stop : Rows()
    }

    private fun say(stage: String, r: ArtPusher.Report) =
        log("art $stage ${r.stop} ${r.counts()}")

    private fun note(s: Session, stage: String, r: ArtPusher.Report) {
        say(stage, r)
        known?.takeIf { it.session === s }?.let { account(it, r) }
    }

    private fun account(k: Known, r: ArtPusher.Report) {
        k.orphans -= r.stored.toSet()
        k.orphans -= r.pushed.keys
        k.names += r.stored
        for (name in r.pushed.keys) {
            k.names += name
            val size = synchronized(sizes) { sizes[name] } ?: continue
            if (k.budget.add(size.toLong()) && known === k) known = null
        }
    }

    private fun upcoming(s: Session, st: State, keep: () -> Boolean): List<Pair<String, String?>> {
        val slot = st.slot ?: return emptyList()
        val slots = st.slots ?: return emptyList()
        val out = ArrayList<Pair<String, String?>>()
        var retries = 0
        fun page(offset: Long, count: Long): Boolean {
            if (count <= 0) return true
            var tries = 0
            while (true) {
                val r = s.call(Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = offset, count = count))
                tries++
                val retry = r is Session.Result.Timeout || (r is Session.Result.Failed && r.error.code == Err.busy)
                log("art queue page $offset $count try $tries -> ${pageResult(r)}")
                if (r is Session.Result.Ok) break
                if (!retry || retries >= ArtWorker.GATE_WAITS || !keep() || s.closedReason != null) return false
                retries++
                Thread.sleep(Proto.pushGateMs.toLong())
                if (!keep() || s.closedReason != null) return false
            }
            val items = device().queue.items
            for (i in offset until offset + count) {
                val item = items[i]?.takeIf { it.book != true } ?: continue
                item.artists.forEachIndexed { j, a -> out += a to item.mbids.getOrNull(j)?.takeIf { it.isNotBlank() } }
            }
            return true
        }
        val from = slot + 1
        val n = minOf(QUEUE_AHEAD, slots - from).coerceAtLeast(0)
        if (!page(from, n)) return out
        if (st.repeat == Enums.Repeat.all && n < QUEUE_AHEAD) page(0, minOf(QUEUE_AHEAD - n, slot))
        return out
    }

    private fun pageResult(r: Session.Result) = when (r) {
        is Session.Result.Ok -> "ok"
        is Session.Result.Timeout -> "timeout"
        is Session.Result.Failed -> if (r.error.code == Err.busy) "busy" else "error ${r.error.code}"
        else -> r.javaClass.simpleName.lowercase()
    }

    private fun sweep(s: Session, pusher: ArtPusher, keep: () -> Boolean): ArtPusher.Report {
        var restarts = 0
        while (true) {
            val rev = device().lib.dataRev
            val k = known?.takeIf { it.session === s && it.rev == rev } ?: run {
                val l = read(pusher) ?: return busyList(pusher) ?: if (s.closedReason == null && keep() && carded(pusher)) ArtPusher.Report(ArtPusher.Stop.GATE) else ArtPusher.Report(if (s.closedReason != null) ArtPusher.Stop.CLOSED else ArtPusher.Stop.PREEMPTED)
                log("art list names=${l.names.size} bytes=${l.bytes} cap=${l.cap}")
                val cap = l.cap ?: return ArtPusher.Report(ArtPusher.Stop.DONE)
                Known(s, rev, l.names, budget(pusher, l, cap), untagged(l), orphans(l), libOnly(l)).also { known = it }
            }
            if (k.swept?.let { marks?.holds(it) } == true) {
                log("art sweep kept")
                return ArtPusher.Report(ArtPusher.Stop.DONE)
            }
            marks?.begin()
            val got = rows(s, rev, keep)
            if (got is Rows.Stop) return ArtPusher.Report(if (s.closedReason != null) ArtPusher.Stop.CLOSED else ArtPusher.Stop.PREEMPTED)
            if (got is Rows.Got) sweepRows(s, pusher, keep, k, rev, got.rows)?.let { return it }
            known = null
            if (++restarts > MAX_RESTARTS) return ArtPusher.Report(ArtPusher.Stop.ABORTED)
        }
    }

    private fun sweepRows(s: Session, pusher: ArtPusher, keep: () -> Boolean, k: Known, rev: Long?, rows: List<Sweep.Row>): ArtPusher.Report? {
        val pushed = LinkedHashMap<String, Long>()
        val stored = ArrayList<String>()
        val missing = ArrayList<String>()
        val failed = ArrayList<String>()
        var gated = false
        var cut = false
        var count = 0
        val dev = blocks?.device()
        var dirty = false
        val theirs = foreign(s)
        fun saved() {
            if (dirty) blocks?.records?.save()
            dirty = false
        }
        fun report(stop: ArtPusher.Stop, complete: Boolean = false) = ArtPusher.Report(stop, pushed, stored, missing, failed, complete).also {
            saved()
            say("sweep", it)
        }
        for (row in Sweep.order(rows.filter { real(it.name) })) {
            if (!keep()) return report(ArtPusher.Stop.PREEMPTED)
            if (device().lib.dataRev != rev) {
                saved()
                return null
            }
            if (!sweeping() || known !== k) {
                cut = true
                break
            }
            if (!k.budget.room) {
                log("art sweep budget ${k.budget.used} of ${k.budget.cap}")
                break
            }
            if (row.name in k.orphans && cached(row.name, row.mbid)) k.orphans -= row.name
            val orphan = row.name in k.orphans
            if (row.name in k.names && !orphan) continue
            val r = pusher.run(listOf(row.name to row.mbid), theirs, Enums.ImgOrigin.library)
            pushed += r.pushed
            stored += r.stored
            missing += r.missing
            failed += r.failed
            if (orphan) {
                k.names += r.stored + r.pushed.keys
                val done = row.name in r.pushed || row.name in r.stored || row.name in r.missing
                val held = if (done || dev == null) null else blocks?.ledger?.takeIf { cached(row.name, row.mbid) }
                if (held != null && dev != null) {
                    held.hold(row.name, row.mbid, dev)
                    dirty = true
                }
                if (done || held != null) k.orphans -= row.name
            } else {
                account(k, r)
            }
            when (r.stop) {
                ArtPusher.Stop.GATE -> gated = true
                ArtPusher.Stop.DONE -> {}
                else -> return report(r.stop)
            }
            if (++count % CREDITS_EVERY == 0) progress()
        }
        val complete = !cut && !gated && failed.isEmpty() && known === k
        if (complete && (k.tagged || s.hello?.has("imgOrigin") != true)) k.swept = marks?.mark()
        return report(if (gated) ArtPusher.Stop.GATE else ArtPusher.Stop.DONE, complete)
    }

    private fun cachedLib(s: Session): Set<String>? {
        if (s.hello?.has("imgOrigin") != true) return null
        val list = device().lib.pages[LibKey(Enums.View.artists, "")] ?: return null
        if ((0L until list.total).any { it !in list.rows }) return null
        return list.rows.values.mapTo(HashSet()) { ArtKey.fold(it.name ?: "") }
    }

    private fun claim(s: Session, r: ArtPusher.Report, origin: (String) -> Int?) {
        if (s.hello?.has("imgOrigin") != true) return
        val names = r.pushed.keys.filter { origin(it) == null }
        if (names.isEmpty()) return
        val own = absent?.takeIf { it.first === s } ?: (s to HashSet<String>()).also { absent = it }
        own.second += names
        val k = known?.takeIf { it.session === s } ?: return
        k.untagged += names
        k.tagged = false
    }

    private fun kept(origin: Int?) = origin.takeIf { it == Enums.ImgOrigin.phone }

    private fun libOrigin(s: Session, keep: () -> Boolean, name: String): Int? {
        if (s.hello?.has("imgOrigin") != true) return null
        val rev = device().lib.dataRev
        val m = libSet?.takeIf { it.first === s && it.second == rev } ?: Triple(s, rev, (rows(s, rev, keep) as? Rows.Got)?.names()).also { libSet = it }
        val names = m.third ?: return null
        return if (ArtKey.fold(name) in names) Enums.ImgOrigin.library else Enums.ImgOrigin.phone
    }

    private fun rows(s: Session, rev: Long?, keep: () -> Boolean): Rows {
        val key = LibKey(Enums.View.artists, "")
        var asked: Long? = null
        while (true) {
            if (!keep() || s.closedReason != null) return Rows.Stop
            val lib = device().lib
            if (lib.dataRev != rev) return Rows.Restart
            val list = lib.pages[key]
            val missing = if (list == null) 0L else (0L until list.total).firstOrNull { it !in list.rows }
            if (list != null && missing == null) return Rows.Got(list.rows.values.map { Sweep.Row(it.name ?: "", it.mbid, it.count ?: 0) })
            if (missing == asked) return Rows.Stop
            asked = missing ?: 0L
            when (val r = libGet(s, missing ?: 0L, rev)) {
                is Session.Result.Ok -> {}
                is Session.Result.Failed -> return if (r.error.code == Err.staleRev) Rows.Restart else Rows.Stop
                else -> return Rows.Stop
            }
        }
    }

    companion object {
        const val QUEUE_AHEAD = 5L
        const val CAP_BYTES = 128L shl 20
        const val CAP_DROPPED_MINOR = 23
        val PLACEHOLDERS = setOf("unknown artist", "null")
        const val CREDITS_EVERY = 20
        private const val MAX_RESTARTS = 3
        private const val PAUSE_STEP_MS = 100L
        private const val RELIST_GAP_MS = 30_000L

        private fun real(name: String) = name.trim().lowercase() !in PLACEHOLDERS

        fun playingArtists(st: State): List<Pair<String, String?>> = if (st.book == true) emptyList() else ArtPusher.order(st)

        fun phoneArtists(st: State): List<Pair<String, String?>> =
            if (st.source != Enums.Source.phone) emptyList() else ArtPusher.order(st).filter { real(it.first) }
    }
}
