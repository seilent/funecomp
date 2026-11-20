package net.seilent.funecomp.linkapi

import net.seilent.funekit.api.Kind
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

class Ids(private val dir: File?, private val later: (Long, () -> Unit) -> Unit, private val cap: Int = CAP) {
    private data class Key(val kind: Kind, val id: Long)

    private inner class Table(val file: File?) {
        val map = object : LinkedHashMap<Key, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, String>?): Boolean = size > cap
        }
        var due = false
    }

    private val tables = HashMap<String, Table>()
    private var table: Table? = null

    @Synchronized
    fun use(store: String?) {
        table = tables.getOrPut(store ?: "") { if (store == null) Table(null) else load(store) }
    }

    @Synchronized
    fun put(kind: Kind, id: Long, key: String) {
        if (kind == Kind.Song || kind == Kind.Album) return
        val t = table ?: return
        if (t.map.put(Key(kind, id), key) == key) return
        if (t.file == null || t.due) return
        t.due = true
        later(WRITE_MS) { write(t) }
    }

    @Synchronized
    fun of(kind: Kind, key: String): Long = id(kind, key).also { put(kind, it, key) }

    @Synchronized
    fun key(kind: Kind, id: Long): String? = when (kind) {
        Kind.Song, Kind.Album -> java.lang.Long.toUnsignedString(id)
        Kind.Folder -> if (id == 0L) "" else table?.map?.get(Key(kind, id))
        else -> table?.map?.get(Key(kind, id))
    }

    val size: Int
        @Synchronized get() = table?.map?.size ?: 0

    private fun load(store: String): Table {
        val file = dir?.let { File(it, "${crc(store)}.tsv") }
        val t = Table(file)
        if (file == null || !file.isFile) return t
        file.forEachLine { line ->
            val p = line.split('\t', limit = 3)
            if (p.size < 3) return@forEachLine
            val kind = KINDS[p[0]] ?: return@forEachLine
            val id = p[1].toULongOrNull()?.toLong() ?: return@forEachLine
            t.map[Key(kind, id)] = unescape(p[2])
        }
        return t
    }

    @Synchronized
    private fun write(t: Table) {
        t.due = false
        val file = t.file ?: return
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.bufferedWriter().use { w ->
            for ((k, v) in t.map.entries.toList()) {
                w.write(LETTERS.getValue(k.kind))
                w.write("\t")
                w.write(java.lang.Long.toUnsignedString(k.id))
                w.write("\t")
                w.write(escape(v))
                w.write("\n")
            }
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        const val CAP = 20000
        const val WRITE_MS = 1000L
        private const val OFFSET = -0x340d631b7bdddcdbL
        private const val PRIME = 0x100000001b3L
        private val LETTERS = mapOf(Kind.Artist to "a", Kind.Genre to "g", Kind.Playlist to "p", Kind.Folder to "f")
        private val KINDS = LETTERS.entries.associate { it.value to it.key }

        fun id(kind: Kind, key: String): Long = if (kind == Kind.Folder && key.isEmpty()) 0L else fnv("${LETTERS.getValue(kind)}:$key")

        fun fnv(s: String): Long {
            var h = OFFSET
            for (b in s.toByteArray(Charsets.UTF_8)) {
                h = h xor (b.toLong() and 0xFF)
                h *= PRIME
            }
            return h
        }

        fun crc(store: String): String = CRC32().apply { update(store.toByteArray(Charsets.UTF_8)) }.value.toString(16)

        private fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

        private fun unescape(s: String): String {
            if ('\\' !in s) return s
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    out.append(
                        when (s[i + 1]) {
                            't' -> '\t'
                            'n' -> '\n'
                            'r' -> '\r'
                            else -> s[i + 1]
                        },
                    )
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }
    }
}
