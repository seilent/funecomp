package net.seilent.funecomp.art

import net.seilent.funekit.artist.Sweep
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32

class Thumbs(private val dir: File, private val log: (String) -> Unit = {}) {
    private class Line(val crc: Long, val len: Long, val scopes: String)

    private var dap: String? = null
    private var rev: Long? = null
    private val index = ConcurrentHashMap<String, Long>()
    private val named = HashMap<String, Line>()
    private val misses = HashSet<String>()
    private val files = LinkedHashMap<String, Long>(16, 0.75f, true)
    private val walks = HashMap<String, String>()
    private var bytes = 0L

    val known: Boolean get() = rev != null

    val room: Boolean get() = Sweep.Budget(bytes, CAP).room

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

    fun read(key: String): ByteArray? = index[key]?.let { hit(key, file(it)) }

    fun read(f: File): ByteArray? = hit(f.name, f)

    private fun hit(key: String, f: File): ByteArray? {
        if (!f.isFile) {
            files.remove(f.name)?.let { bytes -= it }
            log("thumb $key file gone")
            return null
        }
        return try {
            f.readBytes().also {
                f.setLastModified(System.currentTimeMillis())
                if (files[f.name] == null) add(f.name, f.length())
            }
        } catch (e: IOException) {
            null
        }
    }

    fun load() {
        val listed = dir.listFiles().orEmpty()
        for (t in listed) if (t.name.endsWith(TMP)) t.delete()
        listed.filter { it.name.endsWith(JPG) }.map { Triple(it.name, it.lastModified(), it.length()) }.sortedBy { it.second }.forEach { add(it.first, it.third) }
        loadWalks()
        val f = File(dir, NAMED_INDEX)
        val text = try {
            if (f.isFile) f.readText() else return
        } catch (e: IOException) {
            log("thumb named index not read: ${e.message}")
            return
        }
        val lines = text.split('\n').dropLast(1)
        for (l in lines) {
            val p = l.split('\t')
            if (p.size != FIELDS || !p[0].startsWith(NAMED)) continue
            val crc = p[1].toLongOrNull() ?: continue
            val len = p[2].toLongOrNull() ?: continue
            named[p[0]] = Line(crc, len, p[3])
        }
        val gone = named.values.count { namedFile(it.crc, it.len).name !in files }
        if (lines.size > 2 * named.size || text.isNotEmpty() && !text.endsWith('\n') || gone > named.size - gone) compact()
    }

    private fun loadWalks() {
        val f = File(dir, WALKED)
        val lines = try {
            if (f.isFile) f.readLines() else return
        } catch (e: IOException) {
            log("thumb walk marker not read: ${e.message}")
            return
        }
        for (l in lines) if (l.split(' ').size == WALK_FIELDS) walks[l.substringBefore(' ')] = l
    }

    fun walked(line: String): Boolean = walks[line.substringBefore(' ')] == line

    fun walk(line: String) {
        walks[line.substringBefore(' ')] = line
        try {
            dir.mkdirs()
            val tmp = File(dir, "$WALKED$TMP")
            tmp.writeText(walks.values.joinToString("") { "$it\n" })
            Files.move(tmp.toPath(), File(dir, WALKED).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            log("thumb walk marker not written: ${e.message}")
        }
    }

    fun holds(key: String): Boolean = named[key]?.let { namedFile(it.crc, it.len).name in files } == true

    fun stored(f: File) = add(f.name, f.length())

    private fun add(name: String, len: Long) {
        files.put(name, len)?.let { bytes -= it }
        bytes += len
    }

    fun trim(max: Int): Boolean {
        val i = files.entries.iterator()
        var n = 0
        while (bytes > CAP && files.size > 1 && n < max && i.hasNext()) {
            val e = i.next()
            i.remove()
            bytes -= e.value
            File(dir, e.key).delete()
            log("thumb evicted ${e.key}")
            n++
        }
        return bytes > CAP && files.size > 1
    }

    fun readNamed(key: String): ByteArray? {
        val l = named[key] ?: return null
        val f = namedFile(l.crc, l.len)
        val got = hit(key, f) ?: return null
        if (got.size.toLong() == l.len && CRC32().apply { update(got) }.value == l.crc) return got
        log("thumb $key failed its check, fetched again")
        files.remove(f.name)?.let { bytes -= it }
        f.delete()
        named.remove(key)
        compact()
        return null
    }

    fun putNamed(key: String, crc: Long, len: Long, scope: String?) {
        val old = named[key]
        append(key, Line(crc, len, scope.orEmpty()))
        old?.let { unref(it) }
    }

    fun scoped(key: String, scope: String): Boolean = named[key]?.scopes?.split(SCOPES)?.contains(scope) == true

    fun rescope(key: String, scope: String) {
        val l = named[key] ?: return
        val store = scope.substringBefore(STORE)
        append(key, Line(l.crc, l.len, (l.scopes.split(SCOPES).filter { it.isNotEmpty() && it.substringBefore(STORE) != store } + scope).joinToString(SCOPES)))
    }

    fun namedCrc(key: String): Long? = named[key]?.crc

    fun dropNamed(key: String) {
        val old = named.remove(key) ?: return
        compact()
        unref(old)
    }

    private fun unref(l: Line) {
        if (named.values.any { it.crc == l.crc && it.len == l.len }) return
        val f = namedFile(l.crc, l.len)
        files.remove(f.name)?.let { bytes -= it }
        if (f.delete()) log("thumb ${f.name} deleted, no line names it")
    }

    private fun append(key: String, l: Line) {
        named[key] = l
        try {
            dir.mkdirs()
            FileOutputStream(File(dir, NAMED_INDEX), true).use { it.write(line(key, l).toByteArray()) }
        } catch (e: IOException) {
            log("thumb named line not written: ${e.message}")
        }
    }

    private fun compact() {
        named.entries.removeIf { namedFile(it.value.crc, it.value.len).name !in files }
        try {
            dir.mkdirs()
            val tmp = File(dir, "$NAMED_INDEX.tmp")
            tmp.writeText(named.entries.joinToString("") { line(it.key, it.value) })
            Files.move(tmp.toPath(), File(dir, NAMED_INDEX).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            log("thumb named index not written: ${e.message}")
        }
    }

    private fun line(key: String, l: Line) = "$key\t${l.crc}\t${l.len}\t${l.scopes}\n"

    fun have(album: String, px: Int): Long? = index[album(album, px)]?.takeIf { file(it).name in files }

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

    fun store(f: File, jpeg: ByteArray): File {
        if (f.isFile && f.length() == jpeg.size.toLong()) return f.also { it.setLastModified(System.currentTimeMillis()) }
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

    fun namedFile(crc: Long, len: Long) = File(dir, "%08x-%x.jpg".format(crc, len))

    companion object {
        const val NOW_PLAYING = 0
        const val MEDIA = 2
        private const val INDEX = "index-"
        private val LEGACY = Regex("index-\\d+\\.tsv")
        private const val NAMED = "art:"
        private const val NAMED_INDEX = "named.tsv"
        private const val WALKED = "walked"
        private const val WALK_FIELDS = 3
        private const val FIELDS = 4
        private const val SCOPES = ","
        private const val STORE = "="
        private const val JPG = ".jpg"
        private const val TMP = ".tmp"
        const val CAP = 128L shl 20
        const val STEP = 64

        fun bucket(px: Int) = if (px <= SMALL) SMALL else LARGE

        const val SMALL = 256
        const val LARGE = 512

        fun key(track: Long, px: Int) = "track:${java.lang.Long.toUnsignedString(track)}:$px"

        fun named(track: Long, stamp: Long) = "$NAMED${java.lang.Long.toUnsignedString(track)}:${java.lang.Long.toHexString(stamp)}"

        private fun album(name: String, px: Int) = "album:${name.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')}:$px"

        private fun prefix(key: String) = "$INDEX%08x-".format(CRC32().apply { update(key.toByteArray(Charsets.UTF_8)) }.value)

        internal fun indexName(key: String, rev: Long) = "${prefix(key)}$rev.tsv"
    }
}
