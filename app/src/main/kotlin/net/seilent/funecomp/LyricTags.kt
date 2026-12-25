package net.seilent.funecomp

import net.seilent.funecomp.push.syncedWrite
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.core.Tsv
import java.io.File
import java.io.IOException

class LyricTags(
    private val file: File,
    private val stamp: String,
    private val dirSync: (File) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    data class Row(val tag: String, val crc: Long?, val at: Long = 0, val old: Boolean = false, val hand: Boolean = false, val sent: Long? = null, val landed: Int? = null, val seen: Boolean = false)

    private val rows = LinkedHashMap<Pair<String, Long>, Row>()
    private var lines = 0

    init {
        load()
    }

    @Synchronized
    fun get(unit: String, track: Long): Row? = rows[unit to track]?.takeUnless { it.crc == null && !it.seen && (it.old || !fresh(it.at)) }

    @Synchronized
    fun raw(unit: String, track: Long): Row? = rows[unit to track]

    @Synchronized
    fun dropNone() {
        if (rows.values.removeAll { it.crc == null && !it.seen }) save()
    }

    @Synchronized
    fun put(unit: String, track: Long, tag: String, crc: Long?, sent: Long? = null, landed: Int? = null) {
        val was = rows[unit to track]
        if (was?.hand == true) return
        val keep = sent == null && crc != null && was?.crc == crc
        write(unit to track, Row(tag, crc, if (crc == null) System.currentTimeMillis() else 0, sent = if (keep) was?.sent else sent, landed = if (keep) was?.landed else landed))
    }

    @Synchronized
    fun hand(unit: String, track: Long, tag: String, crc: Long?, on: Boolean, was: Row? = null) {
        if (was == null || rows[unit to track] == was) write(unit to track, Row(tag, crc, hand = on))
    }

    @Synchronized
    fun seen(unit: String, track: Long, tag: String) {
        if (rows[unit to track]?.hand != true) write(unit to track, Row(tag, null, seen = true))
    }

    private fun write(k: Pair<String, Long>, r: Row) {
        if (rows[k] == r) return
        put(k, r)
        if (lines >= COMPACT) save() else append(k, r)
    }

    private fun put(k: Pair<String, Long>, r: Row) {
        rows.remove(k)
        rows[k] = r
        while (rows.size > MAX_ROWS) rows.remove(rows.keys.first())
    }

    private fun load() {
        if (!file.isFile) return
        val read = try {
            file.readLines()
        } catch (e: IOException) {
            log("lyric tags: $e")
            return
        }
        lines = read.size
        for (line in read) {
            val p = line.split('\t')
            val last = p.getOrNull(FIELDS)?.takeIf { p.size == FIELDS + 1 }
            val hand = last == HAND
            val seen = last == DAP
            val up = last?.let { landed(it) }
            if (p.size != FIELDS && !hand && !seen && up == null || p[2].isEmpty()) continue
            val track = p[1].toULongOrNull()?.toLong() ?: continue
            val k = Tsv.unescape(p[0]) to track
            val r = if (seen) Row(p[2], null, seen = true) else if (p[3].startsWith(NONE)) none(p[2], p[3]) else ours(p[2], p[3])?.copy(hand = hand, sent = up?.second, landed = up?.first)
            if (r == null) rows.remove(k) else put(k, r)
        }
    }

    private fun none(tag: String, field: String): Row? {
        val p = field.substring(NONE.length).split(' ', limit = 2)
        val at = p[0].toLongOrNull() ?: return null
        return if (fresh(at)) Row(tag, null, at, p.getOrNull(1) != stamp) else null
    }

    private fun ours(tag: String, field: String): Row? {
        val p = field.split(' ', limit = 2)
        val crc = p[0].toLongOrNull() ?: return null
        return Row(tag, crc, old = p.getOrNull(1) != stamp)
    }

    private fun landed(field: String): Pair<Int, Long>? {
        if (!field.startsWith(UP)) return null
        val p = field.substring(UP.length).split(' ')
        val level = p.getOrNull(0)?.toIntOrNull() ?: return null
        val sent = p.getOrNull(1)?.toLongOrNull()?.takeIf { p.size == 2 } ?: return null
        return level to sent
    }

    private fun fresh(at: Long) = System.currentTimeMillis() - at in 0 until Lrclib.MISS_MS

    private fun line(k: Pair<String, Long>, r: Row): String {
        val s = if (r.old || r.seen) "" else " $stamp"
        return (listOf(Tsv.escape(k.first), java.lang.Long.toUnsignedString(k.second), r.tag, r.crc?.let { "$it$s" } ?: "$NONE${r.at}$s") + listOfNotNull(if (r.hand) HAND else if (r.seen) DAP else r.crc?.let { r.landed?.let { l -> r.sent?.let { "$UP$l $it" } } })).joinToString("\t", postfix = "\n")
    }

    private fun append(k: Pair<String, Long>, r: Row) {
        try {
            file.parentFile?.mkdirs()
            file.appendText(line(k, r))
            lines++
        } catch (e: IOException) {
            log("lyric tags: $e")
        }
    }

    private fun save() {
        val dir = file.absoluteFile.parentFile
        try {
            dir.mkdirs()
            syncedWrite(file, rows.entries.joinToString("") { line(it.key, it.value) }, dir, dirSync)
            lines = rows.size
        } catch (e: IOException) {
            File(file.path + ".tmp").delete()
            log("lyric tags: $e")
        }
    }

    companion object {
        private const val MAX_ROWS = 8192
        private const val COMPACT = 2 * MAX_ROWS
        private const val FIELDS = 4
        private const val NONE = "-"
        private const val HAND = "hand"
        private const val DAP = "dap"
        private const val UP = "up "
    }
}
