package net.seilent.funecomp.linkapi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import net.seilent.funecomp.link.LyrGet
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.LyrOffsetReply
import net.seilent.funecomp.proto.LyrWord
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.lyricsCrcFull
import net.seilent.funecomp.state.LyricsFetch
import net.seilent.funecomp.state.OffsetSend
import net.seilent.funekit.api.Card
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.LyricCopy
import net.seilent.funekit.api.LyricSearch
import net.seilent.funekit.api.Lyrics
import net.seilent.funekit.core.Lrc
import net.seilent.funekit.core.write
import kotlin.coroutines.CoroutineContext

class LinkLyrics(private val core: LinkCore, override val fetch: StateFlow<Boolean>, private val shown: StateFlow<Boolean>, private val work: CoroutineContext = Dispatchers.IO, private val picks: (Long) -> LyricSearch? = { null }, private val fetching: suspend (Boolean) -> Unit) : Lyrics {
    private class Edit(val send: OffsetSend) {
        val settled = MutableStateFlow(true)
        @Volatile var failed: Int? = null
        @Volatile var lost = false
    }

    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()
    private val edits = HashMap<Long, Edit>()
    private var crc: Pair<Long, Pair<Long?, Long?>>? = null
    private var snap: Long? = null
    private var present = true
    private val last = MutableStateFlow<State?>(null)
    private val ready = MutableStateFlow(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @Volatile private var failedOn: Long? = null
    @Volatile private var again: Job? = null
    @Volatile private var landed: Pair<Long, LyricCopy?>? = null
    private var holding: Long? = null
    private var held = false
    private var landing: Job? = null

    init {
        core.watch(object : LinkCore.Watch {
            override fun hello(stepped: Boolean) = onHello()

            override fun state(s: State) = onState(s)

            override fun closed() = onClosed()
        })
    }

    private fun onHello() {
        again?.cancel()
        unland()
        failedOn = null
        crc = null
        snap = null
        last.value = null
        _revision.value++
    }

    private fun onState(s: State) {
        last.value = s
        val up = core.cardState.value.card == Card.Present
        if (up && !present) ready.value++
        present = up
        val was = snap
        snap = s.snapRev ?: was
        if (was != null && snap != was) _revision.value++
        val track = s.library ?: return
        if (landed?.first != track) landed = null
        val seen = track to (s.lyricsCrc to s.lyricsCrcFull)
        if (crc?.first == track && crc != seen) moved(track)
        crc = seen
        if (s.lyrics != true) return
        val e = synchronized(edits) { edits[track] } ?: return
        if (e.send.observed(s.lyricsOffsetMs ?: 0, e.send.mark())) synchronized(edits) { edits.remove(track) }
    }

    private fun onClosed() {
        synchronized(edits) { edits.clear() }
        last.value = null
        again?.cancel()
        unland()
        failedOn = null
    }

    override suspend fun lyrics(track: Long): String? = read(track)?.text

    override suspend fun copy(track: Long): LyricCopy? = read(track)

    private suspend fun read(track: Long): LyricCopy? {
        var tries = 0
        landed?.takeIf { it.first == track }?.let {
            landed = null
            return it.second
        }
        while (true) {
            shown.first { it }
            val serial = core.awaitLive()
            if (!core.has(Feature.lyricsGet)) return null
            val s = last.filterNotNull().first { it.library != track || none(it) || flagged(it) }
            if (s.library == track && none(s)) return null
            if (!shown.value || core.live.value != serial) {
                tries = 0
                continue
            }
            val at = ready.value
            val got = runInterruptible(work) {
                LyrGet({ t, p, d -> if (core.live.value == serial) core.port.request(t, p, d) else d(Session.Result.Closed) }, { !shown.value || core.live.value != serial }).run(track)
            }
            val code = when (got) {
                is LyrGet.Outcome.Lines -> {
                    if (s.library == track && (s.lyricsCrc != null && got.crc != s.lyricsCrc || s.lyricsCrcFull != null && lyricsCrcFull(got.kind, got.lines) != s.lyricsCrcFull)) {
                        askAgain(serial)
                        return null
                    }
                    failedOn = null
                    return LyricCopy(written(got.lines), got.offsetMs ?: 0)
                }
                LyrGet.Outcome.Cancelled -> {
                    tries = 0
                    continue
                }
                is LyrGet.Outcome.Failed -> got.code
                else -> return null
            }
            if (code in LyricsFetch.CARD_CODES && ready.value > at) {
                tries = 0
                continue
            }
            if (code == Err.noCard || (code in LyricsFetch.CARD_CODES && core.cardState.value.card != Card.Present)) {
                core.post { present = false }
                ready.first { it > at }
                tries = 0
                continue
            }
            if (code == Err.busy && tries < Proto.backoffMs.size) {
                core.pause(Proto.backoffMs[tries++])
                continue
            }
            if (code == Err.notFound) return null
            askAgain(serial)
            return null
        }
    }

    private fun none(s: State) = s.book == true || (s.lyrics == false && s.lyricsPlain == false)

    private fun flagged(s: State) = (s.lyrics == true || s.lyricsPlain == true) && s.lyricsCrc != null

    private fun askAgain(serial: Long) {
        failedOn = serial
        if (again?.isActive == true) return
        again = scope.launch {
            if (shown.value) shown.first { !it }
            shown.first { it }
            core.post {
                if (failedOn != core.live.value) return@post
                failedOn = null
                _revision.value++
            }
        }
    }

    private fun moved(track: Long) {
        landed = null
        if (holding == track) held = true else _revision.value++
    }

    private fun unland() {
        landing?.cancel()
        landed = null
        held = false
    }

    fun hold(track: Long?) = core.post {
        val was = holding
        holding = track
        if (was == null || was == track || !held) return@post
        held = false
        landing?.cancel()
        landed = null
        landing = scope.launch {
            val c = read(was) ?: return@launch
            core.post {
                landed = was to c
                _revision.value++
            }
        }
    }

    private fun edit(track: Long): Edit = synchronized(edits) { edits.getOrPut(track) { Edit(OffsetSend(track, 0)) } }

    private suspend fun settle(e: Edit) {
        e.settled.first { it }
        if (e.lost) throw Disconnected()
        e.failed?.let { throw LinkCore.outcome(it, null) }
    }

    override suspend fun offsetMs(track: Long): Int {
        val e = edit(track)
        if (e.send.stored == null && e.settled.value) run(track, e, e.send.replaced(track))
        settle(e)
        return e.send.stored ?: 0
    }

    override suspend fun setOffset(track: Long, ms: Int) {
        require(ms == OffsetSend.clamp(ms)) { OffsetSend.RANGE }
        val e = edit(track)
        run(track, e, e.send.typed(ms))
        settle(e)
    }

    private fun run(track: Long, e: Edit, o: OffsetSend.Out) {
        val s = o.send ?: return
        e.settled.value = false
        e.failed = null
        e.lost = false
        if (core.live.value == 0L) return replied(track, e, OffsetSend.Reply.Lost)
        core.port.request(Msg.LYR_OFFSET, Req.lyrOffset(track, s.ms)) { r ->
            core.post {
                replied(
                    track,
                    e,
                    when (r) {
                        is Session.Result.Ok -> OffsetSend.Reply.Ok(LyrOffsetReply.from(r.body).ms)
                        is Session.Result.Failed -> OffsetSend.Reply.Failed(r.error.code)
                        else -> OffsetSend.Reply.Lost
                    },
                )
            }
        }
    }

    private fun replied(track: Long, e: Edit, r: OffsetSend.Reply) {
        val o = e.send.replied(r)
        if (o.send != null) return run(track, e, o)
        e.failed = (r as? OffsetSend.Reply.Failed)?.code?.takeIf { it != Err.staleRev }
        e.lost = r is OffsetSend.Reply.Lost
        if (e.lost) synchronized(edits) { edits.remove(track) }
        e.settled.value = true
    }

    override suspend fun setFetch(on: Boolean) = fetching(on)

    override fun search(track: Long): LyricSearch? = picks(track)

    companion object {
        private const val SECOND = 1000L
        private const val MINUTE = 60_000L

        fun text(lines: List<LyrLine>): String = lines.joinToString("\n") { l -> l.ms?.let { "[%02d:%02d.%02d]%s".format(it / MINUTE, it / SECOND % 60, it % SECOND / 10, l.text) } ?: l.text }

        fun written(lines: List<LyrLine>): String {
            if (lines.none { it.words.isNotEmpty() || it.roles.isNotEmpty() }) return text(lines)
            return Lrc.write(lines.map { l -> Lrc.Line(l.ms ?: 0, l.text, words(l.words), l.endMs ?: -1, l.roles.mapNotNull { r -> kind(r.kind)?.let { Lrc.Role(it, r.text, words(r.words)) } }) }) ?: text(lines)
        }

        private fun words(w: List<LyrWord>) = w.map { Lrc.Word(it.byte, it.ms, it.end, it.joins) }

        private fun kind(k: Int?): Lrc.RoleKind? = when (k) {
            Enums.LyrRole.translit -> Lrc.RoleKind.Translit
            Enums.LyrRole.translation -> Lrc.RoleKind.Translation
            Enums.LyrRole.background -> Lrc.RoleKind.Background
            else -> null
        }
    }
}
