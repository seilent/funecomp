package net.seilent.funecomp.linkapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import net.seilent.funecomp.link.LyrGet
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.LyrOffsetReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.state.OffsetSend
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Lyrics

class LinkLyrics(private val core: LinkCore, override val fetch: StateFlow<Boolean>, private val shown: StateFlow<Boolean>, private val fetching: suspend (Boolean) -> Unit) : Lyrics {
    private class Edit(val send: OffsetSend) {
        val settled = MutableStateFlow(true)
        @Volatile var failed: Int? = null
        @Volatile var lost = false
    }

    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()
    private val edits = HashMap<Long, Edit>()
    private var crc: Pair<Long, Long?>? = null

    init {
        core.watch(object : LinkCore.Watch {
            override fun state(s: State) = onState(s)

            override fun closed() = onClosed()
        })
    }

    private fun onState(s: State) {
        val track = s.library ?: return
        val seen = track to s.lyricsCrc
        if (crc?.first == track && crc != seen) _revision.value++
        crc = seen
        if (s.lyrics != true) return
        val e = synchronized(edits) { edits[track] } ?: return
        if (e.send.observed(s.lyricsOffsetMs ?: 0, e.send.mark())) synchronized(edits) { edits.remove(track) }
    }

    private fun onClosed() {
        synchronized(edits) { edits.clear() }
    }

    override suspend fun lyrics(track: Long): String? {
        shown.first { it }
        val serial = core.awaitLive()
        val got = runInterruptible(Dispatchers.IO) {
            LyrGet({ t, p, d -> if (core.live.value == serial) core.port.request(t, p, d) else d(Session.Result.Closed) }).run(track)
        }
        return when (got) {
            is LyrGet.Outcome.Lines -> got.lines.joinToString("\n") { l -> l.ms?.let { "[%02d:%02d.%02d]%s".format(it / MINUTE, it / SECOND % 60, it % SECOND / 10, l.text) } ?: l.text }
            is LyrGet.Outcome.Failed -> when (val code = got.code) {
                null, Err.staleRev, Err.noLibrary, Err.notFound -> null
                else -> throw LinkCore.outcome(code, null)
            }
            else -> null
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

    companion object {
        private const val SECOND = 1000L
        private const val MINUTE = 60_000L
    }
}
