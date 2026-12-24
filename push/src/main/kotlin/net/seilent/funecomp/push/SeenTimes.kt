package net.seilent.funecomp.push

import net.seilent.funekit.core.ArtKey
import net.seilent.funekit.core.Tsv
import java.io.File
import java.io.IOException

class SeenTimes(
    private val file: File,
    private val dirSync: (File) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    class Row(val name: String, val crc: Long, val madeS: Long, val at: Long)

    private val rows = LinkedHashMap<Triple<String, Long, Long>, Long>()

    init {
        load()
    }

    @Synchronized
    fun add(found: List<Row>) {
        var fresh = false
        for (r in found) if (rows.putIfAbsent(key(r.name, r.crc, r.madeS), r.at) == null) fresh = true
        if (!fresh) return
        trim()
        save()
    }

    @Synchronized
    fun at(name: String, crc: Long, madeS: Long): Long? = rows[key(name, crc, madeS)]

    private fun key(name: String, crc: Long, madeS: Long) = Triple(ArtKey.fold(name), crc, madeS)

    private fun trim() {
        while (rows.size > MAX_ROWS) rows.remove(rows.keys.first())
    }

    private fun load() {
        if (!file.isFile) return
        val read = try {
            file.readLines()
        } catch (e: IOException) {
            log("art seen times: $e")
            return
        }
        read.forEachIndexed { i, line ->
            if (line.isEmpty()) return@forEachIndexed
            val p = line.split('\t').map { Tsv.unescape(it) }
            val n = p.drop(1).mapNotNull { it.toLongOrNull() }
            if (p.size != FIELDS || n.size != FIELDS - 1) log("art seen times: line ${i + 1} skipped") else rows.putIfAbsent(key(p[0], n[0], n[1]), n[2])
        }
        trim()
    }

    private fun save() {
        val dir = file.absoluteFile.parentFile
        try {
            dir.mkdirs()
            syncedWrite(file, rows.entries.joinToString("") { (k, at) -> listOf(k.first, k.second.toString(), k.third.toString(), at.toString()).joinToString("\t", postfix = "\n") { Tsv.escape(it) } }, dir, dirSync)
        } catch (e: IOException) {
            File(file.path + ".tmp").delete()
            log("art seen times: $e")
        }
    }

    companion object {
        const val MAX_ROWS = 4096
        private const val FIELDS = 4
    }
}
