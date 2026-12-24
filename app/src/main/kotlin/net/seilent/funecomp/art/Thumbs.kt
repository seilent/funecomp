package net.seilent.funecomp.art

import net.seilent.funecomp.push.syncedWrite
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

    private inner class Index(private val file: String, private val title: String, private vararg val kinds: String) {
        val lines = HashMap<String, Line>()

        fun load() {
            val f = File(dir, file)
            val text = try {
                if (f.isFile) f.readText() else return
            } catch (e: IOException) {
                log("thumb $title index not read: ${e.message}")
                return
            }
            val read = text.split('\n').dropLast(1)
            for (l in read) {
                val p = l.split('\t')
                if (p.size != FIELDS || kinds.none { p[0].startsWith(it) }) continue
                val crc = p[1].toLongOrNull() ?: continue
                val len = p[2].toLongOrNull() ?: continue
                lines[p[0]] = Line(crc, len, p[3])
            }
            val gone = lines.values.count { !held(it) }
            if (read.size > 2 * lines.size || text.isNotEmpty() && !text.endsWith('\n') || gone > lines.size - gone) compact()
        }

        fun put(key: String, l: Line) {
            val old = lines[key]
            append(key, l)
            old?.let { unref(it) }
        }

        fun append(key: String, l: Line) {
            lines[key] = l
            try {
                dir.mkdirs()
                FileOutputStream(File(dir, file), true).use { it.write(line(key, l).toByteArray()) }
            } catch (e: IOException) {
                log("thumb $title line not written: ${e.message}")
            }
        }

        fun compact() {
            lines.entries.removeIf { !held(it.value) }
            try {
                dir.mkdirs()
                val tmp = File(dir, "$file$TMP")
                tmp.writeText(lines.entries.joinToString("") { line(it.key, it.value) })
                Files.move(tmp.toPath(), File(dir, file).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                log("thumb $title index not written: ${e.message}")
            }
        }

        fun names(l: Line) = lines.values.any { it.crc == l.crc && it.len == l.len }

        private fun line(key: String, l: Line) = "$key\t${l.crc}\t${l.len}\t${l.scopes}\n"
    }

    private var dap: String? = null
    private var rev: Long? = null
    private val index = ConcurrentHashMap<String, Long>()
    private val named = Index(NAMED_INDEX, "named", NAMED)
    private val pics = Index(PICS_INDEX, "picture", PIC, ALIAS)
    private val indexes = listOf(named, pics)
    private val misses = HashSet<String>()
    private val files = LinkedHashMap<String, Long>(16, 0.75f, true)
    private val walks = HashMap<String, String>()
    private var bytes = 0L

    val known: Boolean get() = rev != null

    val room: Boolean get() = Sweep.Budget(bytes, CAP).room

    fun rev(key: String, libRev: Long): Boolean {
        if (key == dap && libRev == rev) return false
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
        return true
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
            log("thumb ${label(key)} file gone")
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
        for (i in indexes) i.load()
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

    fun holds(key: String): Boolean = lineOf(key)?.let(::held) == true

    private fun held(l: Line) = namedFile(l.crc, l.len).name in files

    private fun indexOf(key: String) = if (key.startsWith(ALIAS)) pics else named

    private fun lineOf(key: String): Line? {
        if (!key.startsWith(ALIAS)) return named.lines[key]
        val own = pics.lines[pic(key.substringAfterLast(':'))]
        return own?.takeIf(::held) ?: pics.lines[key] ?: own
    }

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
        val l = lineOf(key) ?: return null
        val f = namedFile(l.crc, l.len)
        val got = hit(key, f) ?: return null
        if (got.size.toLong() == l.len && CRC32().apply { update(got) }.value == l.crc) return got
        log("thumb ${label(key)} failed its check, fetched again")
        files.remove(f.name)?.let { bytes -= it }
        f.delete()
        for (i in indexes) if (i.names(l)) i.compact()
        return null
    }

    fun putNamed(key: String, crc: Long, len: Long, scope: String?) = indexOf(key).put(key, Line(crc, len, scope.orEmpty()))

    fun putPic(artId: Long, crc: Long, len: Long) = pics.put(pic(java.lang.Long.toHexString(artId)), Line(crc, len, ""))

    fun scoped(key: String, scope: String): Boolean {
        val s = lineOf(key)?.scopes ?: return false
        return s.isEmpty() && key.startsWith(ALIAS) || scope in s.split(SCOPES)
    }

    fun rescope(key: String, scope: String) {
        val i = indexOf(key)
        val l = i.lines[key] ?: return
        val store = scope.substringBefore(STORE)
        i.append(key, Line(l.crc, l.len, (l.scopes.split(SCOPES).filter { it.isNotEmpty() && it.substringBefore(STORE) != store } + scope).joinToString(SCOPES)))
    }

    fun namedCrc(key: String): Long? = lineOf(key)?.crc

    fun dropNamed(key: String) {
        val i = indexOf(key)
        val old = i.lines.remove(key) ?: return
        i.compact()
        unref(old)
    }

    private fun unref(l: Line) {
        if (indexes.any { it.names(l) }) return
        val f = namedFile(l.crc, l.len)
        files.remove(f.name)?.let { bytes -= it }
        if (f.delete()) log("thumb ${f.name} deleted, no line names it")
    }

    fun have(album: String, px: Int): Long? = index[album(album, px)]?.takeIf { file(it).name in files }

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
        try {
            syncedWrite(f, index.entries.joinToString("") { "${it.key}\t${it.value}\n" }.toByteArray(), dir)
        } catch (e: IOException) {
            log("thumb index not written: ${e.message}")
        }
    }

    fun store(f: File, jpeg: ByteArray): File {
        if (f.isFile && f.length() == jpeg.size.toLong()) return f.also { it.setLastModified(System.currentTimeMillis()) }
        dir.mkdirs()
        syncedWrite(f, jpeg, dir)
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
        private const val PIC = "pic:"
        private const val ALIAS = "alb:"
        private const val NAMED_INDEX = "named.tsv"
        private const val PICS_INDEX = "pics.tsv"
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

        fun art(track: Long, stamp: Long, artId: Long) = if (artId == 0L) named(track, stamp) else "${alias(track)}${java.lang.Long.toHexString(artId)}"

        fun label(key: String) = if (key.startsWith(ALIAS)) "$PIC${key.substring(ALIAS.length).substringBefore(':')}" else key

        private fun pic(id: String) = "$PIC$id"

        private fun alias(track: Long) = "$ALIAS${java.lang.Long.toUnsignedString(track)}:"

        private fun album(name: String, px: Int) = "album:${name.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')}:$px"

        private fun prefix(key: String) = "$INDEX%08x-".format(CRC32().apply { update(key.toByteArray(Charsets.UTF_8)) }.value)

        internal fun indexName(key: String, rev: Long) = "${prefix(key)}$rev.tsv"
    }
}
