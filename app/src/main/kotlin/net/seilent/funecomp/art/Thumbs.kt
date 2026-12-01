package net.seilent.funecomp.art

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32

class Thumbs(private val dir: File, private val log: (String) -> Unit = {}) {
    private var dap: String? = null
    private var rev: Long? = null
    private val index = ConcurrentHashMap<String, Long>()
    private val misses = HashSet<String>()

    val known: Boolean get() = rev != null

    fun rev(key: String, libRev: Long) {
        if (key == dap && libRev == rev) return
        dap = key
        rev = libRev
        clear()
        val own = indexName(key, libRev)
        dir.listFiles { f -> f.name != own && (LEGACY.matches(f.name) || f.name.startsWith(prefix(key))) }?.forEach { it.delete() }
        val f = File(dir, own)
        val lines = try {
            if (f.isFile) f.readLines() else emptyList()
        } catch (e: IOException) {
            log("thumb index not read: ${e.message}")
            emptyList()
        }
        for (l in lines) {
            val p = l.split('\t')
            if (p.size == 2) p[1].toLongOrNull()?.let { index[p[0]] = it }
        }
    }

    fun boot(key: String) {
        dap = null
        rev = null
        clear()
        dir.listFiles { f -> f.name.startsWith(prefix(key)) }?.forEach { it.delete() }
    }

    private fun clear() {
        index.clear()
        misses.clear()
    }

    fun session() = misses.clear()

    fun cardReady() = misses.clear()

    fun missed(key: String): Boolean = key in misses

    fun miss(key: String) {
        misses += key
    }

    fun read(key: String): ByteArray? = index[key]?.let { read(file(it)) }

    fun read(f: File): ByteArray? {
        if (!f.isFile) return null
        return try {
            f.readBytes().also { f.setLastModified(System.currentTimeMillis()) }
        } catch (e: IOException) {
            null
        }
    }

    fun have(album: String, px: Int): Long? = index[album(album, px)]

    fun crc(track: Long, px: Int): Long? = index[key(track, px)]

    fun albumCrc(name: String, px: Int): Long? = index[album(name, px)]

    fun put(key: String, album: String?, px: Int, crc: Long) {
        index[key] = crc
        album?.let { index[album(it, px)] = crc }
        save()
    }

    fun gone(album: String?, px: Int, crc: Long) {
        if (album != null && index.remove(album(album, px), crc)) save()
    }

    private fun save() {
        val r = rev ?: return
        val k = dap ?: return
        val f = File(dir, indexName(k, r))
        val tmp = File(f.path + ".tmp")
        try {
            tmp.writeBytes(index.entries.joinToString("") { "${it.key}\t${it.value}\n" }.toByteArray())
        } catch (e: IOException) {
            log("thumb index not written: ${e.message}")
            return
        }
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    fun store(crc: Long, jpeg: ByteArray): File {
        val f = file(crc)
        if (f.isFile && f.length() == jpeg.size.toLong()) return f
        dir.mkdirs()
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { o ->
            o.write(jpeg)
            o.fd.sync()
        }
        if (!tmp.renameTo(f)) {
            f.delete()
            if (!tmp.renameTo(f)) throw IOException("rename ${tmp.name}")
        }
        return f
    }

    fun file(crc: Long) = File(dir, "%08x.jpg".format(crc))

    companion object {
        const val NOW_PLAYING = 0
        const val MEDIA = 2
        private const val INDEX = "index-"
        private val LEGACY = Regex("index-\\d+\\.tsv")

        fun bucket(px: Int) = if (px <= SMALL) SMALL else LARGE

        const val SMALL = 256
        const val LARGE = 512

        fun key(track: Long, px: Int) = "track:${java.lang.Long.toUnsignedString(track)}:$px"

        private fun album(name: String, px: Int) = "album:${name.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')}:$px"

        private fun prefix(key: String) = "$INDEX%08x-".format(CRC32().apply { update(key.toByteArray(Charsets.UTF_8)) }.value)

        internal fun indexName(key: String, rev: Long) = "${prefix(key)}$rev.tsv"
    }
}
