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
    data class Row(val tag: String, val crc: Long?, val at: Long = 0, val old: Boolean = false)

    private val rows = LinkedHashMap<Pair<String, Long>, Row>()
    private var lines = 0

    init {
        load()
    }

    @Synchronized
    fun get(unit: String, track: Long): Row? = rows[unit to track]?.takeUnless { it.crc == null && (it.old || !fresh(it.at)) }

    @Synchronized
    fun raw(unit: String, track: Long): Row? = rows[unit to track]

    @Synchronized
    fun dropNone() {
        if (rows.values.removeAll { it.crc == null }) save()
    }

    @Synchronized
    fun put(unit: String, track: Long, tag: String, crc: Long?) {
        val k = unit to track
        val r = Row(tag, crc, if (crc == null) System.currentTimeMillis() else 0)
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
            if (p.size != FIELDS || p[2].isEmpty()) continue
            val track = p[1].toULongOrNull()?.toLong() ?: continue
            val k = Tsv.unescape(p[0]) to track
            val r = if (p[3].startsWith(NONE)) none(p[2], p[3]) else ours(p[2], p[3])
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

    private fun fresh(at: Long) = System.currentTimeMillis() - at in 0 until Lrclib.MISS_MS

    private fun line(k: Pair<String, Long>, r: Row): String {
        val s = if (r.old) "" else " $stamp"
        return listOf(Tsv.escape(k.first), java.lang.Long.toUnsignedString(k.second), r.tag, r.crc?.let { "$it$s" } ?: "$NONE${r.at}$s").joinToString("\t", postfix = "\n")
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
    }
}
