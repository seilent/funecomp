package net.seilent.funecomp.push

import net.seilent.funekit.core.ArtKey
import java.io.File
import java.io.IOException

class SentLog(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dirSync: (File) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    data class Photo(val name: String, val key: String, val source: String, val id: String, val sha: String)

    class Row(val photo: Photo, val crc: Long, val size: Long, val at: Long)

    private val rows = LinkedHashMap<Pair<Photo, Long>, Row>()
    private val photos = HashMap<Photo, LinkedHashSet<Long>>()
    private var lines = 0

    init {
        load()
    }

    @Synchronized
    fun add(name: String, key: String, source: String, id: String, sha: String, crc: Long, size: Long) {
        val r = Row(Photo(clean(ArtKey.fold(name)), clean(key), clean(source), clean(id), clean(sha)), crc, size, clock())
        put(r)
        if (lines >= COMPACT) save() else append(r)
    }

    @Synchronized
    fun crcs(source: String, id: String, sha: String): Set<Long> {
        val s = clean(source)
        val i = clean(id)
        return rows.values.filter { (it.photo.source == s && it.photo.id == i && i.isNotEmpty()) || (sha.isNotEmpty() && it.photo.sha == sha) }.mapTo(LinkedHashSet()) { it.crc }
    }

    @Synchronized
    fun sent(name: String, crc: Long): Boolean {
        val f = clean(ArtKey.fold(name))
        return rows.values.any { it.photo.name == f && it.crc == crc }
    }

    @Synchronized
    fun sent(name: String, crc: Long, madeS: Long): Boolean {
        val f = clean(ArtKey.fold(name))
        return rows.values.any { it.photo.name == f && it.crc == crc && it.at + SLACK_MS >= madeS * 1000 }
    }

    @Synchronized
    fun names(): Set<String> = rows.values.mapTo(LinkedHashSet()) { it.photo.name }

    @Synchronized
    fun rows(): List<Row> = rows.values.toList()

    private fun put(r: Row) {
        val k = r.photo to r.crc
        rows.remove(k)
        rows[k] = r
        val mine = photos.getOrPut(r.photo) { LinkedHashSet() }
        mine.remove(r.crc)
        mine += r.crc
        while (mine.size > PER_PHOTO) {
            val old = mine.first()
            mine.remove(old)
            rows.remove(r.photo to old)
        }
        while (rows.size > MAX_ROWS) {
            val (p, c) = rows.keys.first()
            rows.remove(p to c)
            photos[p]?.let { s ->
                s.remove(c)
                if (s.isEmpty()) photos.remove(p)
            }
        }
    }

    private fun load() {
        if (!file.isFile) return
        val read = try {
            file.readLines()
        } catch (e: IOException) {
            log("art sent log: $e")
            return
        }
        lines = read.size
        read.mapNotNull { row(it) }.sortedBy { it.at }.forEach { put(it) }
    }

    private fun row(line: String): Row? {
        val p = line.split('\t')
        if (p.size != FIELDS) return null
        val crc = p[5].toLongOrNull() ?: return null
        val size = p[6].toLongOrNull() ?: return null
        val at = p[7].toLongOrNull() ?: return null
        return Row(Photo(p[0], p[1], p[2], p[3], p[4]), crc, size, at)
    }

    private fun line(r: Row) = listOf(r.photo.name, r.photo.key, r.photo.source, r.photo.id, r.photo.sha, r.crc, r.size, r.at).joinToString("\t", postfix = "\n")

    private fun append(r: Row) {
        try {
            file.parentFile?.mkdirs()
            file.appendText(line(r))
            lines++
        } catch (e: IOException) {
            log("art sent log: $e")
        }
    }

    private fun save() {
        val dir = file.absoluteFile.parentFile
        try {
            dir.mkdirs()
            syncedWrite(file, rows.values.joinToString("") { line(it) }, dir, dirSync)
            lines = rows.size
        } catch (e: IOException) {
            File(file.path + ".tmp").delete()
            log("art sent log: $e")
        }
    }

    companion object {
        const val PER_PHOTO = 16
        const val MAX_ROWS = 8192
        const val SLACK_MS = 10_000L
        private const val COMPACT = 2 * MAX_ROWS
        private const val FIELDS = 8

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
    }
}
