package net.seilent.funecomp.art

import net.seilent.funecomp.proto.gen.Err
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32

class Thumbs(private val dir: File) {
    data class Want(val slot: Int, val track: Long, val px: Int, val album: String?) {
        val key: String get() = key(track, px)
    }

    sealed interface Got {
        class Image(val crc: Long, val jpeg: ByteArray) : Got
        class Have(val crc: Long) : Got
        class Failed(val code: Int?) : Got
    }

    sealed interface Done {
        class Ready(val file: File) : Done
        class Retry(val afterMs: Long) : Done
        data object Miss : Done
        data object Dropped : Done
        data object Wait : Done
    }

    private var dap: String? = null
    private var rev: Long? = null
    private val index = ConcurrentHashMap<String, Long>()
    private val misses = HashSet<String>()
    private val retries = HashMap<String, Int>()
    private val waiting = LinkedHashMap<String, Want>()
    private val queued = arrayOfNulls<Want>(SLOTS)

    @Synchronized
    fun rev(key: String, libRev: Long) {
        if (key == dap && libRev == rev) return
        dap = key
        rev = libRev
        clear()
        val own = indexName(key, libRev)
        dir.listFiles { f -> f.name != own && (LEGACY.matches(f.name) || f.name.startsWith(prefix(key))) }?.forEach { it.delete() }
        val f = File(dir, own)
        if (f.isFile) f.readLines().forEach { l ->
            val p = l.split('\t')
            if (p.size == 2) p[1].toLongOrNull()?.let { index[p[0]] = it }
        }
    }

    @Synchronized
    fun boot(key: String) {
        dap = null
        rev = null
        clear()
        dir.listFiles { f -> f.name.startsWith(prefix(key)) }?.forEach { it.delete() }
    }

    private fun clear() {
        index.clear()
        misses.clear()
        waiting.clear()
        retries.clear()
    }

    @Synchronized
    fun session() {
        misses.clear()
        retries.clear()
    }

    @Synchronized
    fun cardReady() {
        misses.clear()
        for (w in waiting.values) if (queued[w.slot] == null) queued[w.slot] = w
        waiting.clear()
    }

    @Synchronized
    fun cached(track: Long, px: Int): File? = index[key(track, px)]?.let { file(it) }?.takeIf { it.isFile }

    @Synchronized
    fun want(w: Want): File? {
        cached(w.track, w.px)?.let { return it }
        if (w.key in misses || rev == null) return null
        queued[w.slot] = w
        return null
    }

    @Synchronized
    fun missed(w: Want): Boolean = w.key in misses

    @Synchronized
    fun ready(): List<Pair<Want, File>> {
        val out = ArrayList<Pair<Want, File>>()
        for (i in queued.indices) {
            val w = queued[i] ?: continue
            val f = cached(w.track, w.px) ?: continue
            queued[i] = null
            out += w to f
        }
        return out
    }

    @Synchronized
    fun next(): Want? {
        for (i in queued.indices) {
            val w = queued[i] ?: continue
            queued[i] = null
            if (cached(w.track, w.px) != null || w.key in misses) continue
            return w
        }
        return null
    }

    @Synchronized
    fun superseded(w: Want): Boolean = queued[w.slot].let { it != null && it != w }

    @Synchronized
    fun have(w: Want): Long? = w.album?.let { index[album(it, w.px)] }

    fun crc(track: Long, px: Int): Long? = index[key(track, px)]

    fun albumCrc(name: String, px: Int): Long? = index[album(name, px)]

    @Synchronized
    fun done(w: Want, got: Got, cardDown: Boolean = false, stale: Boolean = false, waited: Boolean = false): Done = when (got) {
        is Got.Image -> {
            dir.mkdirs()
            val f = file(got.crc)
            if (!f.isFile || f.length() != got.jpeg.size.toLong()) write(f, got.jpeg)
            put(w, got.crc)
            Done.Ready(f)
        }
        is Got.Have -> {
            val f = file(got.crc)
            if (f.isFile) {
                put(w, got.crc)
                Done.Ready(f)
            } else if (w.album != null && index.remove(album(w.album, w.px), got.crc)) {
                save()
                Done.Retry(0)
            } else {
                Done.Dropped
            }
        }
        is Got.Failed -> when {
            stale && (got.code == Err.noCard || got.code == Err.notFound) -> Done.Retry(0)
            got.code == Err.noCard || got.code == Err.notFound && cardDown -> {
                waiting[w.key] = w
                Done.Wait
            }
            got.code == Err.notFound -> {
                misses += w.key
                Done.Miss
            }
            got.code == Err.busy -> {
                val n = (retries[w.key] ?: 0) + 1
                retries[w.key] = n
                if (n > BUSY_TRIES && (!waited || w.slot != NOW_PLAYING)) Done.Dropped else Done.Retry(BUSY_RETRY_MS)
            }
            else -> Done.Dropped
        }
    }

    private fun put(w: Want, crc: Long) {
        index[w.key] = crc
        w.album?.let { index[album(it, w.px)] = crc }
        save()
    }

    private fun save() {
        val r = rev ?: return
        val k = dap ?: return
        write(File(dir, indexName(k, r)), index.entries.joinToString("") { "${it.key}\t${it.value}\n" }.toByteArray())
    }

    private fun write(f: File, bytes: ByteArray) {
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    private fun file(crc: Long) = File(dir, "%08x.jpg".format(crc))

    companion object {
        const val NOW_PLAYING = 0
        const val TILE = 1
        const val MEDIA = 2
        private const val SLOTS = 3
        private const val INDEX = "index-"
        private val LEGACY = Regex("index-\\d+\\.tsv")
        private const val BUSY_TRIES = 3
        const val BUSY_RETRY_MS = 5_000L

        fun bucket(px: Int) = if (px <= SMALL) SMALL else LARGE

        const val SMALL = 256
        const val LARGE = 512

        fun key(track: Long, px: Int) = "track:${java.lang.Long.toUnsignedString(track)}:$px"

        private fun album(name: String, px: Int) = "album:${name.replace('\t', ' ').replace('\n', ' ')}:$px"

        private fun prefix(key: String) = "$INDEX%08x-".format(CRC32().apply { update(key.toByteArray(Charsets.UTF_8)) }.value)

        internal fun indexName(key: String, rev: Long) = "${prefix(key)}$rev.tsv"
    }
}
