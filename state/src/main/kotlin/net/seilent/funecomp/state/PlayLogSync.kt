package net.seilent.funecomp.state

import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.PlayLogReply
import net.seilent.funecomp.proto.ScrobDone
import net.seilent.funecomp.proto.gen.Err

class PlayLogSync(private val cursor: (Long) -> Long?, val card: Boolean = false, private val log: (String) -> Unit = {}) {
    sealed class Do {
        abstract val gen: Int
    }

    data class Get(override val gen: Int, val after: Long, val count: Long = PAGE) : Do()

    data class Store(
        override val gen: Int,
        val log: Long,
        val entries: List<PlayEntry>,
        val more: Boolean,
        val done: List<ScrobDone> = emptyList(),
        val lost: Boolean = false,
        val held: Long? = null,
    ) : Do()

    data class Ack(override val gen: Int, val log: Long, val upTo: Long?, val more: Boolean, val doneUpTo: Long? = null) : Do()

    var gen = 0
        private set
    private var bit = false
    private var helloBit = false
    private var services = false
    private var sessionLog: Long? = null
    private var afterLog: Long? = null
    private var busy = false
    private var seq: Long? = null
    private var answered: Long? = null
    private val gaps = HashSet<Pair<Long, Long>>()
    private var retryAfter: Int? = null
    private var retryNext = false
    private var refused: Long? = null
    private var asked: Long? = null
    private var epoch = 0
    private var lastEpoch: Int? = null
    private val doneTop = HashMap<Long, Long>()
    private val doneFailed = HashSet<Long>()

    val logged: Boolean @Synchronized get() = helloBit

    private val active get() = bit && services

    @Synchronized
    fun hello(bit: Boolean, services: Boolean): Do? {
        gen++
        this.bit = bit
        helloBit = bit
        this.services = services
        sessionLog = null
        busy = false
        seq = null
        answered = null
        retryAfter = null
        retryNext = false
        refused = null
        asked = null
        lastEpoch = null
        doneTop.clear()
        doneFailed.clear()
        return next()
    }

    @Synchronized
    fun closed() {
        gen++
        bit = false
        busy = false
        sessionLog = null
        retryAfter = null
        retryNext = false
        doneTop.clear()
        doneFailed.clear()
    }

    @Synchronized
    fun services(on: Boolean, turnedOn: Boolean): Do? {
        services = on
        return if (turnedOn) next() else null
    }

    @Synchronized
    fun state(playLogSeq: Long?, card: CardView = CardView()): Do? {
        seq = if (this.card) playLogSeq ?: 0 else playLogSeq
        epoch = card.epoch
        if (card.down) return null
        if (this.card) {
            refused?.let { if (it == seq) return null }
            if (refused != null || retryNext) return next()
            return if (changed()) next() else null
        }
        retryAfter?.let { after ->
            if (card.epoch <= after) return null
            return next()
        }
        if (retryNext) return next()
        return if (above()) next() else null
    }

    @Synchronized
    fun reply(gen: Int, r: PlayLogReply): Do? {
        if (gen != this.gen) return null
        busy = false
        val l = r.log ?: return null.also { log("playlog: reply with no log") }
        val from = afterLog
        if (from != null && from != l) {
            log("playlog: reply names log ${hex(l)}, asked after a cursor of ${hex(from)}")
            sessionLog = null
            return get()
        }
        sessionLog = l
        val c = cursor(l)
        val first = r.first
        if (card) answered = asked ?: (r.newest ?: 0)
        if (!card && c != null && first != null && first > c + 1 && gaps.add(l to first)) log("playlog: ${first - c - 1} plays dropped on the DAP")
        r.done.mapNotNull { it.seq }.maxOrNull()?.let { top -> doneTop[l] = maxOf(doneTop[l] ?: 0, top) }
        val lost = r.doneLost == true
        if (r.entries.isEmpty()) {
            if (r.done.isNotEmpty() || lost) {
                busy = true
                return Store(gen, l, emptyList(), r.more == true, r.done, lost, heldUp(r, c))
            }
            if (r.more == true) return get()
            if (!card) {
                answered = seq
                return null
            }
            val up = heldUp(r, c) ?: return settle()
            busy = true
            return Ack(gen, l, up, false)
        }
        busy = true
        return Store(gen, l, r.entries.map { it.copy(zoneS = it.zoneS ?: r.zoneS) }, r.more == true, r.done, lost)
    }

    private fun heldUp(r: PlayLogReply, c: Long?): Long? {
        if (!card || r.more == true) return null
        val held = r.held ?: return null
        val up = minOf(c ?: 0, r.newest ?: 0)
        return up.takeIf { held <= (c ?: 0) && up > 0 && up >= held }
    }

    @Synchronized
    fun getFailed(gen: Int, code: Int?, epoch: Int = 0): Do? {
        if (gen != this.gen) return null
        busy = false
        log("playlog: get ${code?.let { "error $it" } ?: "no answer"}")
        if (card) {
            if (code == Err.noCard || code == Err.refused) {
                refused = seq ?: 0
                return null
            }
            if (seq != asked && changed()) return get()
        }
        if (code == Err.noCard) retryAfter = epoch else retryNext = true
        return null
    }

    @Synchronized
    fun stored(gen: Int, log: Long, upTo: Long?, more: Boolean, done: Boolean? = null): Do? {
        if (gen != this.gen) return null
        if (done == false) doneFailed += log
        val doneUpTo = if (done == true && log !in doneFailed) doneTop[log] ?: 0 else null
        if (upTo == null && doneUpTo == null) {
            busy = false
            return if (card) settle() else null
        }
        return Ack(gen, log, upTo, more, doneUpTo)
    }

    @Synchronized
    fun acked(gen: Int, ack: Ack, code: Int?, answered: Boolean): Do? {
        if (gen != this.gen) return null
        busy = false
        if (!answered) return null
        if (code == Err.staleRev) {
            log("playlog: ack error 7, read again from the start")
            sessionLog = null
            return get()
        }
        if (code != null) {
            log("playlog: ack error $code")
            return if (card) settle() else null
        }
        return if (ack.more) get() else settle()
    }

    private fun settle(): Do? = if (if (card) changed() else above()) get() else null

    private fun changed(): Boolean {
        val s = seq ?: 0
        return s != 0L && s != answered
    }

    private fun above(): Boolean {
        val l = sessionLog ?: return false
        val s = seq ?: return false
        val a = answered
        return s > (cursor(l) ?: 0) && (a == null || s > a)
    }

    private fun next(): Do? = if (active && !busy) get() else null

    private fun get(): Do? {
        if (!active) return null
        val moved = card && lastEpoch != null && lastEpoch != epoch
        val l = sessionLog.takeIf { !moved }
        val after = l?.let { cursor(it) } ?: 0
        afterLog = if (l != null && after > 0) l else null
        busy = true
        retryAfter = null
        retryNext = false
        refused = null
        asked = seq
        lastEpoch = epoch
        return Get(gen, after)
    }

    private fun hex(l: Long) = java.lang.Long.toHexString(l)

    companion object {
        const val PAGE = 50L
    }
}
