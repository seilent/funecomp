package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.PlayLogReply
import net.seilent.funecomp.proto.ScrobDone
import net.seilent.funecomp.proto.TlvWriter
import net.seilent.funecomp.proto.gen.Tags

class CardLog(private val store: Long, var key: String, seed: List<PlayEntry> = emptyList(), private val lost: Set<Long> = emptySet(), scrobLost: Boolean = false) {
    private class Item(val entry: PlayEntry, val card: String, val queued: Boolean, var old: Boolean, val epoch: Int)

    private val items = ArrayList<Item>()
    private var next = 1L
    private var epoch = 1
    private val verified = HashMap<String, Int>()
    private val done = HashMap<String, ArrayList<ScrobDone>>()
    private val doneLost = HashSet<String>().also { if (scrobLost) it += key }
    private var window: Pair<String, Long>? = null

    init {
        seed.forEach { add(it, queued = false, old = true) }
    }

    val held: List<PlayEntry> get() = items.map { it.entry }

    fun append(e: PlayEntry, queued: Boolean): PlayEntry = add(e, queued, old = false)

    private fun add(e: PlayEntry, queued: Boolean, old: Boolean): PlayEntry {
        val s = e.copy(seq = next++)
        items += Item(s, key, queued, old, epoch)
        return s
    }

    fun sub(card: String): Long = card.toByteArray().fold(store xor FNV_OFFSET) { h, b -> (h xor (b.toLong() and 0xFF)) * FNV_PRIME }

    fun keyOf(id: Long): String? = (items.map { it.card } + key + done.keys + doneLost).firstOrNull { sub(it) == id }

    fun expose() {
        epoch++
    }

    fun restart() {
        items.forEach { if (!it.queued) it.old = true }
    }

    fun verify() {
        verified[key] = epoch
    }

    private fun lost(i: Item) = !i.queued && i.entry.seq in lost

    private fun exposed(i: Item) = !i.queued && (lost(i) || i.old || i.epoch != epoch)

    private fun blocked(i: Item) = !i.queued && !lost(i) && (verified[i.card] ?: 1) != epoch

    private fun servable(card: String): List<Item> {
        val mine = items.filter { it.card == card }
        val stop = mine.indexOfFirst { blocked(it) || window?.let { w -> w.first == card && it.entry.seq >= w.second } == true }
        return if (stop < 0) mine else mine.subList(0, stop)
    }

    fun stops(card: String = key): Boolean = items.any { it.card == card && blocked(it) }

    fun newest(card: String = key): Long = servable(card).lastOrNull()?.entry?.seq ?: 0

    fun front(): List<PlayEntry> = servable(key).map { it.entry }

    fun hold(card: String?, from: Long) {
        window = card?.let { it to from }
    }

    fun page(after: Long, count: Long?, wifi: Boolean = false, sentTo: (Long) -> Int = { 0 }): PlayLogReply {
        val all = servable(key)
        val above = all.filter { it.entry.seq > after }.let { l -> count?.takeIf { it > 0 }?.let { l.take(it.toInt().coerceAtMost(l.size)) } ?: l }
        val entries = above.map { i ->
            val e = if (exposed(i)) i.entry.copy(exposed = true) else i.entry
            sentTo(e.seq).takeIf { wifi && it != 0 }?.let { e.copy(sentTo = it) } ?: e
        }
        val newest = all.lastOrNull()?.entry?.seq ?: 0
        val low = items.firstOrNull { it.card == key }?.entry?.seq
        val lostNow = (wifi && key in doneLost).takeIf { it }
        val fixed = PlayLogReply(sub(key), newest, true, emptyList(), null, low, doneLost = lostNow).encode().size + 8
        val sent = entries.take(PageInfo.fill(entries.map { it.size }, 0, fixed))
        var more = all.any { it.entry.seq > (sent.lastOrNull()?.seq ?: after) }
        val given = ArrayList<ScrobDone>()
        if (wifi && !more) {
            var used = fixed + sent.sumOf { it.size }
            for (d in done[key].orEmpty()) {
                val n = TlvWriter().rec(Tags.PlaylogGetReply.done) { d.write(this) }.size
                if ((sent.isNotEmpty() || given.isNotEmpty()) && used + n > PageInfo.budget) {
                    more = true
                    break
                }
                used += n
                given += d
            }
        }
        return PlayLogReply(sub(key), newest, more, sent, null, low, given, lostNow)
    }

    fun doneAdd(card: String, add: List<ScrobDone>) {
        if (add.isNotEmpty()) done.getOrPut(card) { ArrayList() } += add
    }

    fun doneAck(card: String, upTo: Long, lostSent: Boolean) {
        done[card]?.removeAll { (it.seq ?: 0) <= upTo }
        if (lostSent) doneLost -= card
        if (done[card]?.isEmpty() == true) done.remove(card)
    }

    fun doneWipe() {
        doneLost += done.filterValues { it.isNotEmpty() }.keys
        done.clear()
    }

    fun ack(card: String, upTo: Long) {
        items.removeAll { it.card == card && it.entry.seq <= upTo }
    }

    companion object {
        const val KEY = "a"
        private const val FNV_OFFSET = -0x340d631b7bdddcdbL
        private const val FNV_PRIME = 0x100000001b3L
    }
}
