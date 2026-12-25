package net.seilent.funecomp

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.link.LyrGet
import net.seilent.funecomp.linkapi.LinkLyrics
import net.seilent.funecomp.proto.LrcReply
import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.SkipRec
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.lyricsCrc
import net.seilent.funecomp.sources.LrcRed
import net.seilent.funecomp.sources.LyricSet
import net.seilent.funecomp.sources.LyricsPlus
import net.seilent.funecomp.sources.NeMix
import net.seilent.funecomp.sources.NetEase
import net.seilent.funecomp.sources.Unison
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LyricsFetch
import net.seilent.funecomp.state.LyricsPlan
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.ui.Phase
import net.seilent.funekit.api.LyricPicked
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.artist.LyricChain
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.artist.LyricStore
import net.seilent.funekit.artist.LyricsFileException
import net.seilent.funekit.artist.MemoryStore
import net.seilent.funekit.artist.Sweep
import net.seilent.funekit.artist.UrlHttp
import net.seilent.funekit.core.Lrc
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32

object Lyrics {
    private const val PREFS = "lyrics"
    private const val ORDER = "order"
    private const val NEMIX = "nemix"
    private const val TAGS = "lyrictags.tsv"
    private const val PICKS = "phonepicks.tsv"
    private const val TRIES = 2
    private const val PUT_WAIT_S = 30L
    private const val DRAIN_S = 2L
    private const val REV_POLL_MS = 250L
    private const val NO_REPLY = -1
    private const val UNREAD = -1
    private const val KEPT = -2
    private const val OK = 0
    private const val BREAKER_TRIP = 3
    private const val BREAKER_PAUSE_MS = 15L * 60 * 1000
    private const val READ_ONLY = "card read only"
    private const val NOT_CHANGED = "lyrics not changed"
    private const val OWN = "song lyrics kept"
    const val HAND = "hand"
    internal val breakers = LyricSet.ORDER.associateWith { Sweep.Breaker({ SystemClock.elapsedRealtime() }, BREAKER_TRIP, BREAKER_PAUSE_MS) }
    @Volatile private var exec = executor()
    private var context: Context? = null
    private var fetches: FetchSkips? = null
    internal var lrclib: Lrclib? = null
        private set
    internal var netease: NetEase? = null
        private set
    internal var lrcred: LrcRed? = null
        private set
    internal var lyricsplus: LyricsPlus? = null
        private set
    internal var unison: Unison? = null
        private set
    private var tags: LyricTags? = null
    @Volatile internal var picks: PhonePicks? = null
        private set
    private val picking = ConcurrentHashMap.newKeySet<Long>()
    private val done = HashSet<Pair<Long, String>>()
    private val lists = HashMap<Pair<Int, Long>, Listed>()
    private val unlisted = HashMap<Pair<Pair<Int, Long>, Long?>, Int>()
    private val said = HashSet<String>()
    private val attempts = HashMap<Pair<Pair<Long, String>, Long?>, Int>()
    private val refused = HashSet<Triple<String, String, Pair<Long, String>>>()
    private val srcs = mapOf(LyricSources.LRCLIB to Enums.FetchSrc.lrclib, LyricSources.NETEASE to Enums.FetchSrc.netease, LyricSet.LRCRED to Enums.FetchSrc.lrcred, HAND to Enums.FetchSrc.hand)
    private val repeats = setOf(Err.refused, Err.badValue, Err.tooBig, Err.crc, Err.unknown)
    private var doneGen = -1
    private var stopped: Pair<Int, Int>? = null
    private val queued = AtomicBoolean(false)
    @Volatile private var generation = 0

    val DEFAULT = LyricSources(lrclib = true, netease = true, order = LyricSet.ORDER, plugins = LyricSet.SYLLABLE.associateWith { true })

    var sources by mutableStateOf(DEFAULT)
        private set

    val on: Boolean get() = sources.ordered.isNotEmpty()

    fun init(c: Context, http: Http? = null) {
        if (context != null && http == null) return
        val app = c.applicationContext
        context = app
        val p = prefs(app)
        sources = LyricSources(p.getBoolean(LyricSources.LRCLIB, true), p.getBoolean(LyricSources.NETEASE, true), LyricSources.order(p.getString(ORDER, null), LyricSet.ORDER), LyricSet.SYLLABLE.associateWith { p.getBoolean(it, true) })
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
        val dir = File(app.filesDir, "lyrics")
        val net = FetchSkips(http ?: UrlHttp())
        fetches = net
        lrclib = Lrclib(dir, net, Agents.of(version), { sources.lrclib })
        val n = NetEase(dir, net, version, { sources.netease }, log = { Log.i(Remote.TAG, it) })
        netease = n
        val line = { ls: List<Lrc.Line> -> LinkLyrics.text(ls.map { LyrLine(it.ms, it.text) }) }
        val fit = { t: String -> LrcForms.first(t, LrcForms.Caps.Cap)?.text }
        val log: (String) -> Unit = { Log.i(Remote.TAG, it) }
        lrcred = LrcRed(dir, net, version, { sources.on(LyricSet.LRCRED) }, line, fit, log = log)
        lyricsplus = LyricsPlus(dir, net, version, { sources.on(LyricSet.LYRICSPLUS) }, line, fit, log = log)
        unison = Unison(dir, net, version, { sources.on(LyricSet.UNISON) }, line, fit, log = log)
        picks = PhonePicks(File(app.filesDir, PICKS), Scrobbles::syncDir) { Log.w(Remote.TAG, it) }
        if (p.getInt(NEMIX, 0) < NeMix.VERSION) {
            try {
                exec.execute {
                    try {
                        if (n.sweep().errors == 0) p.edit().putInt(NEMIX, NeMix.VERSION).apply()
                    } catch (t: Throwable) {
                        Log.w(Remote.TAG, "nemix sweep: $t", t)
                    }
                }
            } catch (_: RejectedExecutionException) {
            }
        }
    }

    internal fun reset() {
        generation++
        exec.shutdownNow()
        exec.awaitTermination(DRAIN_S, TimeUnit.SECONDS)
        exec = executor()
        queued.set(false)
        refused.clear()
        context = null
        fetches = null
        lrclib = null
        netease = null
        lrcred = null
        lyricsplus = null
        unison = null
        tags = null
        picks = null
        sources = DEFAULT
        Remote.phoneLyrics.clear()
        network()
    }

    fun set(id: String, on: Boolean) {
        val c = context ?: return
        if (id !in LyricSet.ORDER) return
        prefs(c).edit().putBoolean(id, on).apply()
        sources = when (id) {
            LyricSources.LRCLIB -> sources.copy(lrclib = on)
            LyricSources.NETEASE -> sources.copy(netease = on)
            else -> sources.copy(plugins = sources.plugins + (id to on))
        }
        Remote.phoneLyrics.sources(if (on) null else id)
        if (!on) return
        try {
            exec.execute {
                doneGen = -1
                refused.clear()
                tags(c).dropNone()
            }
        } catch (_: RejectedExecutionException) {
            return
        }
        poke()
    }

    fun move(id: String, by: Int) {
        val c = context ?: return
        val moved = sources.moved(id, by)
        if (moved == sources) return
        sources = moved
        prefs(c).edit().putString(ORDER, moved.order.joinToString(",")).apply()
        Remote.phoneLyrics.sources(null)
    }

    fun session() {
        generation++
    }

    fun poke() {
        if (!on || !queued.compareAndSet(false, true)) return
        try {
            exec.execute {
                queued.set(false)
                try {
                    run()
                } catch (t: Throwable) {
                    Log.w(Remote.TAG, "lyrics run: $t", t)
                }
            }
        } catch (_: RejectedExecutionException) {
            queued.set(false)
        }
    }

    private fun run() {
        val gen = generation
        if (doneGen != gen) {
            done.clear()
            lists.clear()
            unlisted.clear()
            attempts.clear()
            said.clear()
            doneGen = gen
        }
        val l = lrclib ?: return
        val n = netease ?: return
        val c = context ?: return
        val d = Remote.device
        if (!d.has("lyrics") || Remote.phase != Phase.LIVE) return
        val at = rev(d)
        val card = d.card.epoch
        if (stopped == gen to card) return
        val spec = Remote.linkSpec ?: ""
        val version = d.hello?.version ?: ""
        refused.removeAll { it.first == spec && it.second != version }
        val skip = done + refused.filter { it.first == spec }.map { it.third }
        val rows = tags(c)
        val unit = Remote.store
        val held = LyricsPlan.held(d) { tried(it) in skip }
        val marked = try {
            held.mapNotNull { h -> h.keys.firstNotNullOfOrNull { n.marked(key(h.title, it, h.album, h.durationMs)) }?.let { h to it } }.filter { (h, _) ->
                (h.from == null || h.from == Enums.FetchSrc.netease).also { if (!it) unmark(h, n) }
            }
        } catch (e: LyricsFileException) {
            Log.w(Remote.TAG, "nemix marker: $e")
            emptyList()
        }
        val markedIds = marked.mapTo(HashSet()) { it.first.track }
        val checks = if (unit == null) emptyList() else held.filter { h ->
            val from = h.from
            if (h.track in markedIds || from == Enums.FetchSrc.hand) return@filter false
            if (from != null) {
                val r = rows.raw(unit, h.track)
                val tag = tag(h)
                if (r == null || r.crc == null && r.tag == tag) rows.seen(unit, h.track, tag)
                if (r != null && (r.hand || r.tag != tag || r.sent != null && r.old)) return@filter true
                once("lyrics ${java.lang.Long.toUnsignedString(h.track)} kept, dap copy from ${Enums.FetchSrc.names[from]}")
                return@filter false
            }
            val r = recorded(unit, h.track)
            if (r == null || r.seen || r.tag != tag(h) || r.old) return@filter true
            once("lyrics ${java.lang.Long.toUnsignedString(h.track)} checked before, ${r.crc ?: "none"}")
            false
        }
        val checkIds = checks.mapTo(HashSet()) { it.track }
        val wants = LyricsPlan.wants(d) { it.from == Enums.FetchSrc.hand || it.track in markedIds || it.track in checkIds || tried(it) in skip }
        val upgrades = if (d.lyricsSyl) LyricsPlan.upgrades(d) { it.from == Enums.FetchSrc.hand || it.track in markedIds || it.track in checkIds || tried(it) in skip } else emptyList()
        for ((h, reason) in marked.filter { it.first.playing }) if (!replace(h, reason, gen, card, l, n, spec, version, unit, at)) return
        for (h in checks.filter { it.playing }) if (!check(h, gen, card, l, n, spec, version, unit, at)) return
        val ask = if (d.fetchShare && at.known()) wants.map { it.track }.filter { card to it !in lists } else emptyList()
        if (ask.isNotEmpty()) {
            if (blocked(gen)) return
            val sent = SystemClock.elapsedRealtime()
            val skips = Remote.fetchSkip(ask, at.rev.takeIf { at.snap == null }, at.snap)
            if (gen != generation || Remote.linkCut()) return
            for (k in ask.map { card to it }) {
                if (skips == null) {
                    failed(k, at)
                } else {
                    lists[k] = Listed(skips.filter { it.track == k.second }, sent)
                    unlisted -= k to at.field
                }
            }
        }
        for (w in wants) if (!want(w, gen, card, l, n, spec, version, unit, at)) return
        for (h in upgrades) if (!upgrade(h, gen, card, l, n, spec, version, unit, at)) return
        for ((h, reason) in marked.filterNot { it.first.playing }) if (!replace(h, reason, gen, card, l, n, spec, version, unit, at)) return
        for (h in checks.filterNot { it.playing }) if (!check(h, gen, card, l, n, spec, version, unit, at)) return
    }

    private fun key(title: String, artist: String, album: String?, durationMs: Long?) = Lrclib.Query(title, artist, album, durationMs).key

    private fun tried(w: LyricsPlan.Want) = w.track to key(w.title, w.artist, w.album, w.durationMs)

    private fun tried(h: LyricsPlan.Held) = h.track to key(h.title, h.artist, h.album, h.durationMs)

    private fun tag(w: LyricsPlan.Want) = key(w.title, w.artists.joinToString(", ").ifEmpty { w.artist }, w.album, null)

    private fun tag(h: LyricsPlan.Held) = key(h.title, h.artists.joinToString(", ").ifEmpty { h.artist }, h.album, null)

    @Synchronized
    private fun tags(c: Context) = tags ?: LyricTags(File(c.filesDir, TAGS), "${Lrclib.LOOKUP} ${NetEase.LOOKUP} ${LyricSet.LOOKUP}", Scrobbles::syncDir) { Log.w(Remote.TAG, it) }.also { tags = it }

    private fun recorded(unit: String?, track: Long) = unit?.let { tags?.get(it, track) }

    private fun record(unit: String?, track: Long, tag: String, crc: Long?) {
        if (unit != null) tags?.put(unit, track, tag, crc)
    }

    private fun lines(text: String, shift: Int): Pair<Int, List<LyrLine>>? {
        val p = Lrc.parse(text.toByteArray(Charsets.UTF_8))
        return when (p.have) {
            Lrc.Have.Synced -> Enums.LyricsKind.synced to Lrc.shift(p.lines, shift.toLong()).map { LyrLine(it.ms, Lrc.cut(it.text)) }
            Lrc.Have.Plain -> Enums.LyricsKind.plain to p.plain.map { LyrLine(null, Lrc.cut(it)) }
            Lrc.Have.None -> null
        }
    }

    private fun textCrc(kind: Int, lines: List<LyrLine>) = lyricsCrc(kind, lines.map { LyrLine(null, it.text) })

    private fun crc(f: Lrclib.Found): Long? = lines(f.text, 0)?.let { (kind, l) -> textCrc(kind, l) }

    private fun main(lines: List<LyrLine>) = lines.map { LyrLine(it.ms, it.text) }

    private fun query(w: LyricsPlan.Want) = Lrclib.Query(w.title, w.artist, w.album, w.durationMs, w.artists, LyricSet.isrc(w.isrc))

    private fun query(h: LyricsPlan.Held) = Lrclib.Query(h.title, h.artist, h.album, h.durationMs, h.artists, LyricSet.isrc(h.isrc))

    private fun caps() = if (Remote.device.lyricsSyl) LrcForms.Caps.Doc else LrcForms.Caps.Put

    private fun word(code: Int) = when (code) {
        OK -> "ok"
        NO_REPLY -> "no reply"
        else -> "code $code"
    }

    private fun plugins(store: LyricStore?, once: Boolean = false): Map<String, (Lrclib.Query) -> Lrclib.Found?> = buildMap<String, (Lrclib.Query) -> Lrclib.Found?> {
        lrcred?.let { s -> put(LyricSet.LRCRED) { q -> if (store == null) s.get(q, run = null, once = once) else s.get(q, store, null) } }
        lyricsplus?.let { s -> put(LyricSet.LYRICSPLUS) { q -> if (store == null) s.get(q, run = null, once = once) else s.get(q, store, null) } }
        unison?.let { s -> put(LyricSet.UNISON) { q -> if (store == null) s.get(q, run = null, once = once) else s.get(q, store, null) } }
    }

    private fun blocked(gen: Int): Boolean {
        if (gen != generation || !on || Remote.phase != Phase.LIVE) return true
        val bulk = Remote.bulkSending()
        if (bulk || !PushGate.open(Remote.device, SystemClock.elapsedRealtime()) || PushGate.card(Remote.device)) {
            exec.schedule({ poke() }, Proto.pushGateMs.toLong(), TimeUnit.MILLISECONDS)
            return true
        }
        return sources.ordered.all { breakers.getValue(it).open }
    }

    private fun chain(q: Lrclib.Query, t: Pair<Long, String>, l: Lrclib, n: NetEase, s: LyricSources = sources, once: Boolean = false, reqs: Set<Long> = emptySet()): LyricChain.Chain? {
        val f = if (reqs.isEmpty()) null else FetchSkips.Want(reqs)
        fetches?.want = f
        val chain = try {
            LyricChain(s, { l.get(it, run = f?.run) }, { n.get(it, run = f?.run) }, plugins(null, once), LyricSet.SYLLABLE, LrcForms.level(caps())) { breakers.getValue(it).open }.get(q)
        } catch (e: LyricsFileException) {
            Log.w(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(t.first)}: ${LyricPicks.what(e)}")
            done += t
            return null
        }
        val held = f?.held.orEmpty()
        if (held.isNotEmpty()) Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(t.first)} held ${held.values.sum()}")
        for ((id, o) in chain.outcome) {
            when (o) {
                LyricChain.Outcome.Answered -> if (id !in held || f != null && id in f.sent) breakers.getValue(id).result(false)
                is LyricChain.Outcome.Failed -> {
                    Log.w(Remote.TAG, "lyrics $id ${java.lang.Long.toUnsignedString(t.first)}: ${LyricPicks.what(o.e)}")
                    breakers.getValue(id).result(true)
                }
                else -> {}
            }
        }
        return chain
    }

    private fun want(w: LyricsPlan.Want, gen: Int, card: Int, l: Lrclib, n: NetEase, spec: String, version: String, unit: String?, at: Rev): Boolean {
        if (blocked(gen)) return false
        if (w.track in picking) return true
        recorded(unit, w.track)?.takeIf { it.hand }?.let { unhand(unit, w.track, it, "copy gone") }
        val t = tried(w)
        val list = lists[card to w.track]
        var recs = list?.live().orEmpty()
        if (list != null && recs.isNotEmpty() && !list.read) {
            val r = Remote.lyrGet(w.track)
            if (gen != generation || Remote.linkCut()) return false
            if (r is LyrGet.Outcome.Lines && (w.plain || r.kind == Enums.LyricsKind.synced)) {
                Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(w.track)} kept, dap fetched ${Enums.LyricsKind.names[r.kind]}")
                done += t
                return true
            }
            if (r is LyrGet.Outcome.Lines || r is LyrGet.Outcome.None || r is LyrGet.Outcome.Failed && r.code == Err.notFound) {
                list.read = true
            } else {
                Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(w.track)} asked whole, dap read error ${(r as? LyrGet.Outcome.Failed)?.code ?: "none"}")
                failed(card to w.track, at)
                recs = emptyList()
            }
        }
        val chain = chain(query(w), t, l, n, left(w, recs), reqs = held(w, recs)) ?: return false
        if (!on) return false
        val found = chain.found
        if (found == null || !found.synced && !w.plain) {
            if (chain.outcome.values.all { it == LyricChain.Outcome.Answered }) done += t
            return true
        }
        if (LrcForms.first(found.text, caps()) == null) {
            Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(w.track)}: ${found.text.toByteArray(Charsets.UTF_8).size} bytes, no form fits, skipped")
            done += t
            return true
        }
        val (code, text) = send(w.track, found, gen, unit, tag(w), at) ?: return false
        if (code == Err.readOnly) return stop(gen, card, text)
        if (code == Err.busy || code == Err.noCard || code == NO_REPLY) return true
        if (code == Err.staleRev && again(t, at)) return true
        done += t
        if (code in repeats) refused += Triple(spec, version, t)
        if (code == OK) n.unmark(listOf(w.artist, w.artists.joinToString(", ")).distinct().map { key(w.title, it, w.album, w.durationMs) })
        return true
    }

    private class Listed(private val recs: List<SkipRec>, private val at: Long) {
        var read = false

        fun live() = recs.filter { r -> r.ageS?.let { it * 1000 + SystemClock.elapsedRealtime() - at < Proto.fetchSkipS * 1000L } == true }
    }

    private fun failed(k: Pair<Int, Long>, at: Rev) {
        val a = (unlisted[k to at.field] ?: 0) + 1
        unlisted[k to at.field] = a
        if (a >= TRIES) lists[k] = Listed(emptyList(), 0)
    }

    private fun held(w: LyricsPlan.Want, recs: List<SkipRec>): Set<Long> {
        val (lrclib, netease) = listOf(Enums.FetchSrc.lrclib, Enums.FetchSrc.netease).map { src -> recs.filter { it.src == src }.mapNotNull { it.req } }
        val search = FetchSkips.lrclibSearch(w.title, w.artist)
        return (if (search in lrclib) lrclib.filter { it != search } + netease else netease).toSet()
    }

    private fun left(w: LyricsPlan.Want, recs: List<SkipRec>) = when (w.from?.takeIf { from -> !w.plain && recs.any { it.src == from } }) {
        Enums.FetchSrc.lrclib -> sources.copy(lrclib = false)
        Enums.FetchSrc.netease -> sources.copy(netease = false)
        else -> sources
    }

    private fun replace(h: LyricsPlan.Held, reason: String, gen: Int, card: Int, l: Lrclib, n: NetEase, spec: String, version: String, unit: String?, at: Rev): Boolean {
        if (blocked(gen)) return false
        hand(h, gen, n, spec, version, unit, at)?.let { return it }
        val t = tried(h)
        val id = java.lang.Long.toUnsignedString(h.track)
        val stored = h.level
        if (stored != null && stored > 0) {
            Log.i(Remote.TAG, "lrc del $id skipped, dap copy level $stored")
            done += t
            unmark(h, n)
            return true
        }
        val chain = chain(query(h), t, l, n) ?: return false
        if (!on) return false
        var found = chain.found
        if (found?.synced != true && chain.outcome.values.any { it != LyricChain.Outcome.Answered }) return true
        if (found != null && LrcForms.first(found.text, caps()) == null) {
            Log.i(Remote.TAG, "lyrics $id: ${found.text.toByteArray(Charsets.UTF_8).size} bytes, no form fits, skipped")
            found = null
        }
        val (code, text) = if (found != null && (found.synced || !h.synced)) {
            send(h.track, found, gen, unit, tag(h), at) ?: return false
        } else if (!LyricsFetch.lyrflags(Remote.device)) {
            Log.i(Remote.TAG, "lrc del $id kept, link below 1.15")
            done += t
            return true
        } else {
            if (found != null && !at.known()) return false
            val shown = shown(h.track)
            if (gen != generation) return false
            when (shown) {
                Shown.Clean -> {
                    Log.i(Remote.TAG, "lrc del $id skipped, dap copy clean")
                    done += t
                    unmark(h, n)
                    return true
                }
                Shown.Glyphs -> {
                    Log.i(Remote.TAG, "lrc del $id kept, dap copy glyphs only")
                    done += t
                    return true
                }
                Shown.Bad -> {}
                is Shown.Failed -> return answered(h, shown.code, n, spec, version, at)
            }
            if (now().field != at.field) return false
            val (del, flags, line) = del(h.track, reason, unit)
            if (gen != generation) return false
            if (del != OK) {
                del to line
            } else if (found != null) {
                send(h.track, found, gen, unit, tag(h), at) ?: return false
            } else {
                Log.i(Remote.TAG, "lrc del $id verdict ${if (flags != null) "gone" else "kept"}")
                done += t
                if (flags != null) unmark(h, n)
                return true
            }
        }
        if (code == Err.readOnly) return stop(gen, card, text)
        return answered(h, code, n, spec, version, at)
    }

    private fun check(h: LyricsPlan.Held, gen: Int, card: Int, l: Lrclib, n: NetEase, spec: String, version: String, unit: String?, at: Rev): Boolean {
        if (blocked(gen)) return false
        hand(h, gen, n, spec, version, unit, at)?.let { return it }
        val t = tried(h)
        val tag = tag(h)
        if (h.from != null && recorded(unit, h.track)?.let { it.crc != null && it.sent == null && it.tag == tag } == true) return true
        val id = java.lang.Long.toUnsignedString(h.track)
        val chain = chain(query(h), t, l, n, once = true) ?: return false
        if (!on) return false
        val got = chain.found
        if (got?.synced != true && chain.outcome.values.any { it != LyricChain.Outcome.Answered }) {
            once("lyrics $id check later, ${if (got == null) "none found" else "plain found"}, ${chain.outcome.entries.joinToString(", ") { "${it.key} ${it.value.javaClass.simpleName.lowercase()}" }}")
            return true
        }
        val form = got?.let { LrcForms.first(it.text, caps()) }
        if (got != null && form == null) {
            Log.i(Remote.TAG, "lyrics $id: ${got.text.toByteArray(Charsets.UTF_8).size} bytes, no form fits, kept")
            done += t
            return true
        }
        if (now().field != at.field) {
            once("lyrics $id check later, rev moved")
            return false
        }
        val stored = h.level
        if (got != null && form != null && got.synced && stored != null && form.level > stored && landed(unit, h.track, got) != stored) {
            val (code, text) = send(h.track, got, gen, unit, tag, at) ?: return false
            Log.i(Remote.TAG, "lyrics upgrade $id $stored -> ${form.level} ${got.source} -> ${word(code)}")
            if (code == Err.readOnly) return stop(gen, card, text)
            return answered(h, code, n, spec, version, at)
        }
        val r = Remote.lyrGet(h.track)
        if (gen != generation) return false
        val shown = when (r) {
            is LyrGet.Outcome.Lines -> r
            is LyrGet.Outcome.None -> {
                Log.i(Remote.TAG, "lyrics $id kept, dap copy empty")
                record(unit, h.track, tag, null)
                done += t
                return true
            }
            is LyrGet.Outcome.Failed -> if (r.code == Err.notFound) null else {
                Log.i(Remote.TAG, "lyrics $id check, dap read error ${r.code ?: "none"}")
                return answered(h, r.code ?: NO_REPLY, n, spec, version, at)
            }
            else -> {
                Log.i(Remote.TAG, "lyrics $id check, dap read unanswered")
                return answered(h, NO_REPLY, n, spec, version, at)
            }
        }
        val off = shown?.offsetMs ?: 0
        val base = shown?.let { textCrc(it.kind, it.lines) }
        val was = recorded(unit, h.track)
        val ours = base != null && was?.crc == base
        val relook = ours && was != null && was.old && was.tag == tag
        if (got != null && form != null) {
            val same = shown != null && lines(got.text, off) == (shown.kind to main(shown.lines))
            if (same || !ours && (off != 0 || !got.synced && shown?.kind == Enums.LyricsKind.synced)) {
                Log.i(Remote.TAG, "lyrics $id kept, ${if (same) "same" else if (off != 0) "offset set" else "dap copy synced, fetch plain"}")
                record(unit, h.track, tag, if (same) crc(got) else null)
                done += t
                return true
            }
            val above = stored != null && stored > form.level
            if (!ours && above) {
                Log.i(Remote.TAG, "lyrics $id kept, dap copy level $stored")
                record(unit, h.track, tag, null)
                done += t
                return true
            }
            val prior = was ?: unit?.let { tags?.raw(it, h.track) }
            val why = if (prior == null) "no record, copy differs" else if (was == null && !prior.old) "record expired" else if (prior.tag != tag) "tags changed" else "lookup changed"
            if (!got.synced && shown?.kind == Enums.LyricsKind.synced) {
                Log.i(Remote.TAG, "lyrics $id kept, $why, dap copy synced, fetch plain")
                record(unit, h.track, tag, base)
                done += t
                return true
            }
            if (above) {
                Log.i(Remote.TAG, "lyrics $id kept, $why, dap copy level $stored")
                record(unit, h.track, tag, base)
                done += t
                return true
            }
            Log.i(Remote.TAG, "lyrics $id replaced, $why")
            val (code, text) = send(h.track, got, gen, unit, tag, at) ?: return false
            if (code == Err.readOnly) return stop(gen, card, text)
            return answered(h, code, n, spec, version, at)
        }
        if (ours && LyricsFetch.lyrflags(Remote.device)) {
            val unasked = LyricSet.ORDER.filter { chain.outcome[it] != LyricChain.Outcome.Answered }
            if (relook && unasked.isNotEmpty()) {
                Log.i(Remote.TAG, "lyrics $id kept, lookup changed, ${unasked.joinToString(", ")} off")
                record(unit, h.track, tag, base)
                done += t
                return true
            }
            if (now().field != at.field) {
                once("lyrics $id check later, rev moved")
                return false
            }
            Log.i(Remote.TAG, "lyrics $id none found, copy ours")
            val (code, _, text) = del(h.track, if (was?.tag != tag) "tags changed" else "lookup changed", unit)
            if (gen != generation) return false
            if (code == Err.readOnly) return stop(gen, card, text)
            if (code == OK) record(unit, h.track, tag, null)
            return answered(h, code, n, spec, version, at)
        }
        Log.i(Remote.TAG, "lyrics $id none found, ${if (shown == null) "dap holds none" else if (ours) "kept, link below 1.15" else "kept, copy not ours"}")
        record(unit, h.track, tag, null)
        done += t
        return true
    }

    private fun upgrade(h: LyricsPlan.Held, gen: Int, card: Int, l: Lrclib, n: NetEase, spec: String, version: String, unit: String?, at: Rev): Boolean {
        if (blocked(gen)) return false
        val t = tried(h)
        if (kept(unit, h.track)) {
            done += t
            return true
        }
        val stored = h.level ?: return true
        val chain = chain(query(h), t, l, n, sources.copy(lrclib = false, netease = false), true) ?: return false
        if (!on) return false
        val found = chain.found
        val form = found?.takeIf { it.synced }?.let { LrcForms.first(it.text, LrcForms.Caps.Doc) }
        if (found == null || form == null || form.level <= stored) {
            if (chain.outcome.values.all { it == LyricChain.Outcome.Answered || it == LyricChain.Outcome.NotAsked }) done += t
            return true
        }
        val id = java.lang.Long.toUnsignedString(h.track)
        if (landed(unit, h.track, found) == stored) {
            Log.i(Remote.TAG, "lyrics upgrade $id $stored -> ${form.level} ${found.source} -> landed $stored before")
            done += t
            return true
        }
        val (code, text) = send(h.track, found, gen, unit, tag(h), at) ?: return false
        Log.i(Remote.TAG, "lyrics upgrade $id $stored -> ${form.level} ${found.source} -> ${word(code)}")
        if (code == Err.readOnly) return stop(gen, card, text)
        return answered(h, code, n, spec, version, at)
    }

    private fun hand(h: LyricsPlan.Held, gen: Int, n: NetEase, spec: String, version: String, unit: String?, at: Rev): Boolean? {
        val r = recorded(unit, h.track)?.takeIf { it.hand } ?: return null
        if (h.track in picking) return true
        val shown = Remote.lyrGet(h.track)
        if (gen != generation) return false
        when (shown) {
            is LyrGet.Outcome.Lines -> if (textCrc(shown.kind, shown.lines) == r.crc) {
                Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(h.track)} kept, hand pick")
                if (unit != null) tags?.hand(unit, h.track, tag(h), r.crc, true, r)
                unmark(h, n)
                done += tried(h)
                return true
            }
            is LyrGet.Outcome.None -> {}
            is LyrGet.Outcome.Failed -> if (shown.code != Err.notFound) return answered(h, shown.code ?: NO_REPLY, n, spec, version, at)
            else -> return answered(h, NO_REPLY, n, spec, version, at)
        }
        unhand(unit, h.track, r, "copy differs")
        return null
    }

    private fun unhand(unit: String?, track: Long, r: LyricTags.Row, why: String) {
        Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(track)} hand off, $why")
        if (unit != null) tags?.hand(unit, track, r.tag, r.crc, false, r)
    }

    private fun kept(unit: String?, track: Long): Boolean {
        if (track !in picking && recorded(unit, track)?.hand != true) return false
        Log.i(Remote.TAG, "lyrics ${java.lang.Long.toUnsignedString(track)} kept, hand pick")
        return true
    }

    private fun once(line: String) {
        if (said.add(line)) Log.i(Remote.TAG, line)
    }

    private fun answered(h: LyricsPlan.Held, code: Int, n: NetEase, spec: String, version: String, at: Rev): Boolean {
        val t = tried(h)
        when {
            code == OK -> {
                done += t
                unmark(h, n)
            }
            code == Err.noCard -> {}
            code == Err.busy || code == Err.staleRev || code == NO_REPLY -> if (!again(t, at)) done += t
            else -> {
                done += t
                if (code in repeats) refused += Triple(spec, version, t)
            }
        }
        return true
    }

    private fun again(t: Pair<Long, String>, at: Rev): Boolean {
        val k = t to at.field
        val a = (attempts[k] ?: 0) + 1
        attempts[k] = a
        return a < TRIES
    }

    private sealed interface Shown {
        data object Clean : Shown

        data object Glyphs : Shown

        data object Bad : Shown

        data class Failed(val code: Int) : Shown
    }

    private fun shown(track: Long): Shown = when (val r = Remote.lyrGet(track)) {
        is LyrGet.Outcome.Lines -> when (val v = NeMix.check(r.lines.joinToString("\n") { it.text })) {
            NeMix.Verdict.Ok -> Shown.Clean
            is NeMix.Verdict.Reject -> if (v.reason == NeMix.HAN) Shown.Glyphs else Shown.Bad
        }
        is LyrGet.Outcome.None -> Shown.Clean
        is LyrGet.Outcome.Failed -> if (r.code == Err.notFound) Shown.Clean else Shown.Failed(r.code ?: NO_REPLY)
        else -> Shown.Failed(NO_REPLY)
    }

    private fun stop(gen: Int, card: Int, text: String?): Boolean {
        stopped = gen to card
        Log.i(Remote.TAG, "lyrics stopped, error ${Err.readOnly}${text?.let { " $it" }.orEmpty()}")
        return false
    }

    private data class Rev(val snap: Long?, val rev: Long?) {
        val field get() = snap ?: rev

        fun known() = field != null
    }

    private fun rev(d: DeviceState) = Rev(d.playback.state.snapRev ?: d.lib.snap, d.playback.state.libRev ?: d.hello?.libRev)

    private fun now() = rev(Remote.device)

    private fun unmark(h: LyricsPlan.Held, n: NetEase) = n.unmark(h.keys.map { key(h.title, it, h.album, h.durationMs) })

    private fun send(track: Long, found: Lrclib.Found, gen: Int, unit: String?, tag: String, at: Rev): Pair<Int, String?>? {
        if (kept(unit, track)) return KEPT to null
        val snap = at.snap
        val rev = if (snap != null) null else at.rev ?: return null
        if (gen != generation) return null
        val (code, text) = put(track, rev, snap, found, found.source)
        if (gen != generation) return null
        if (code == Err.staleRev && now().field != at.field) return null
        if (code == null && unit != null) tags?.put(unit, track, tag, crc(found), sum(found), LyricsPlan.held(Remote.device) { false }.firstOrNull { it.track == track }?.level ?: UNREAD)
        return (code ?: OK) to text
    }

    private fun sum(f: Lrclib.Found) = CRC32().apply { update(f.text.toByteArray(Charsets.UTF_8)) }.value

    private fun landed(unit: String?, track: Long, f: Lrclib.Found) = recorded(unit, track)?.takeIf { it.sent == sum(f) }?.landed

    private fun del(track: Long, reason: String, unit: String?): Triple<Int, LrcReply?, String?> = if (kept(unit, track)) Triple(KEPT, null, null) else drop(track, reason)

    private fun drop(track: Long, reason: String): Triple<Int, LrcReply?, String?> {
        val latch = CountDownLatch(1)
        val code = AtomicReference<Triple<Int, LrcReply?, String?>>(Triple(NO_REPLY, null, null))
        Remote.lrcDel(track, reason) { c, flags, text ->
            code.set(Triple(c ?: OK, flags, text))
            latch.countDown()
        }
        latch.await(PUT_WAIT_S, TimeUnit.SECONDS)
        return code.get()
    }

    fun pick(track: Long, h: LyricsPlan.Held?, source: String, text: String): LyricPicked {
        val id = java.lang.Long.toUnsignedString(track)
        val mine = lines(text, 0) ?: return LyricPicked.Empty
        val form = LrcForms.first(text, caps())
        if (form == null) {
            Log.i(Remote.TAG, "lyrics pick $id ${text.toByteArray(Charsets.UTF_8).size} bytes, no form fits")
            return LyricPicked.Empty
        }
        val found = Lrclib.Found(text, true, HAND)
        val sent = { a: Rev, ms: Long -> put(track, if (a.snap != null) null else a.rev, a.snap, found, HAND, ms) }
        val at = now()
        if (!at.known()) {
            Log.i(Remote.TAG, "lyrics pick $id $source -> no rev")
            return LyricPicked.Toast(NOT_CHANGED)
        }
        picking += track
        var deleted = false
        var refill = false
        try {
            val wait = TimeUnit.SECONDS.toMillis(PUT_WAIT_S)
            var cur = at
            val go = {
                val first = sent(cur, wait)
                if (first.first != Err.staleRev) first else {
                    val end = SystemClock.elapsedRealtime() + wait
                    moved(cur, end)?.let {
                        cur = it
                        sent(it, end - SystemClock.elapsedRealtime())
                    } ?: first
                }
            }
            val wipe = {
                val (del, _, line) = drop(track, "hand pick")
                deleted = del == OK
                if (del != OK) del to line else go()
            }
            val stored = LyricsPlan.held(Remote.device) { false }.firstOrNull { it.track == track }?.level
            var got = if (stored != null && stored > form.level) {
                Log.i(Remote.TAG, "lyrics pick $id dap copy level $stored")
                wipe()
            } else {
                go()
            }
            if (!deleted && got.first == Err.refused && got.second?.let { Remote.REFUSALS[it] } == null) {
                Log.i(Remote.TAG, "lyrics pick $id refused, dap copy level hidden")
                got = wipe()
            }
            val failed = got.first
            if (deleted && failed != null) {
                Log.i(Remote.TAG, "lyrics pick $id copy deleted, put ${word(failed)}, once more")
                got = sent(cur, wait)
            }
            val (code, line) = got
            if (code != null) {
                Log.i(Remote.TAG, "lyrics pick $id $source -> ${if (code == NO_REPLY) "no reply" else "code $code"}")
                if (deleted) {
                    Log.i(Remote.TAG, "lyrics pick $id copy deleted, put ${word(code)}")
                    refill = true
                }
                return LyricPicked.Toast(
                    when (code) {
                        Err.noCard -> CardView.REFUSED
                        Err.readOnly -> READ_ONLY
                        else -> line?.takeIf { code == Err.refused }?.let { Remote.REFUSALS[it] } ?: NOT_CHANGED
                    },
                )
            }
            val c = context
            val unit = Remote.store
            if (h != null && c != null && unit != null) tags(c).hand(unit, track, tag(h), textCrc(mine.first, mine.second), true)
            val n = netease
            if (h != null && n != null) {
                try {
                    exec.execute {
                        try {
                            unmark(h, n)
                        } catch (t: Throwable) {
                            Log.w(Remote.TAG, "lyrics pick $id unmark: $t", t)
                        }
                    }
                } catch (_: RejectedExecutionException) {
                }
            }
            val own = when (val r = Remote.lyrGet(track)) {
                is LyrGet.Outcome.Lines -> lines(text, r.offsetMs ?: 0) != (r.kind to main(r.lines))
                is LyrGet.Outcome.None -> true
                else -> {
                    Log.i(Remote.TAG, "lyrics pick $id shown copy unread, ${(r as? LyrGet.Outcome.Failed)?.code?.let { "code $it" } ?: "no reply"}")
                    false
                }
            }
            Log.i(Remote.TAG, "lyrics pick $id $source -> ${if (own) "own" else "done"}")
            return if (own) LyricPicked.Toast(OWN) else LyricPicked.Done
        } finally {
            picking -= track
            if (refill) {
                try {
                    exec.execute {
                        done.removeAll { it.first == track }
                        lists.keys.removeAll { it.second == track }
                        poke()
                    }
                } catch (_: RejectedExecutionException) {
                }
            }
        }
    }

    private fun moved(at: Rev, end: Long): Rev? {
        while (Remote.phase == Phase.LIVE) {
            val n = now()
            if (n.known() && n.field != at.field) return n
            if (SystemClock.elapsedRealtime() >= end) return null
            Thread.sleep(REV_POLL_MS)
        }
        return null
    }

    fun network() {
        breakers.values.forEach { it.network() }
        Remote.phoneLyrics.retry()
    }

    fun phone(task: () -> Unit): Boolean = try {
        exec.execute {
            try {
                task()
            } catch (t: Throwable) {
                Log.w(Remote.TAG, "phone lyrics: $t", t)
            }
        }
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    fun phoneChain(a: PhoneLyrics.Ask): PhoneLyrics.Found {
        val l = lrclib ?: return PhoneLyrics.Found.Unavailable
        val n = netease ?: return PhoneLyrics.Found.Unavailable
        if (Remote.phase != Phase.LIVE) return PhoneLyrics.Found.Unavailable
        val store = MemoryStore()
        return PhoneLyrics.ask(a, sources, { l.get(it, store, null) }, { n.get(it, store, null) }, plugins(store), { breakers.getValue(it).open }, { id, failed -> breakers.getValue(id).result(failed) }) { Log.w(Remote.TAG, it) }
    }

    private fun put(track: Long, libRev: Long?, snapRev: Long?, found: Lrclib.Found, source: String, waitMs: Long = TimeUnit.SECONDS.toMillis(PUT_WAIT_S)): Pair<Int?, String?> {
        val id = java.lang.Long.toUnsignedString(track)
        var last: Pair<Int?, String?> = Err.tooBig to null
        for (f in LrcForms.forms(found.text, caps())) {
            if (!f.fits) {
                Log.i(Remote.TAG, "lyrics trim $id ${f.step} ${f.bytes.size}/${f.z?.size ?: "-"}${if (f.cut) " cut" else ""}")
                continue
            }
            val latch = CountDownLatch(1)
            val code = AtomicReference<Pair<Int?, String?>>(NO_REPLY to null)
            val reply = { c: Int?, text: String? ->
                code.set(c to text)
                latch.countDown()
            }
            val z = f.z
            if (z != null) Remote.lrcDoc(track, libRev, snapRev, f.bytes, z, f.level, source, srcs[source], reply) else Remote.lrcPut(track, libRev, snapRev, f.bytes, CRC32().apply { update(f.bytes) }.value, found.synced, source, srcs[source], reply)
            latch.await(waitMs, TimeUnit.MILLISECONDS)
            val got = code.get()
            if (got.first != Err.tooBig || Remote.device.hello?.minor == Proto.minor) return got
            if (source != HAND && track in picking) {
                Log.i(Remote.TAG, "lyrics $id kept, hand pick")
                return KEPT to null
            }
            last = got
        }
        return last
    }

    private fun executor() = Executors.newSingleThreadScheduledExecutor { Thread(it, "lyrics").apply { isDaemon = true } }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
