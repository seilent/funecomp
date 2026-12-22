package net.seilent.funecomp.push

import net.seilent.funecomp.proto.PkgWent
import net.seilent.funecomp.proto.PlStatement
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

class Player(
    dir: File,
    http: Http,
    version: String,
    private val keys: FwKeys,
    private val feedKeys: FwKeys,
    private val base: String,
    private val log: (String) -> Unit = {},
) {
    sealed interface Pick {
        class Found(val offer: Offer, val sendOnly: Boolean = false) : Pick
        class Under(val offer: Offer) : Pick
        class Armed(val version: String) : Pick
        class Line(val text: String) : Pick
    }

    class Target internal constructor(val board: String, val imageBuild: String, val version: String?, val minSeq: Long, val armed: String?, val goMin: Long, val go: Boolean, val prompt: String?, val went: Went?, val prompts: Boolean) {
        fun arm(armed: String?) = Target(board, imageBuild, version, minSeq, armed, goMin, go, prompt, went, prompts)
    }

    class Went(val version: String, val seq: Long, val why: Int)

    class Offer internal constructor(val entry: PlEntry, val board: String, val file: PlFile, val rel: Release, val page: String)

    class Listed(val index: PlIndex, val keyId: String)

    class Held internal constructor(val rel: Release, val sig: ByteArray, val size: Long, private val channel: FileChannel, private val done: () -> Unit) {
        private val closed = AtomicBoolean()

        fun open(off: Long): InputStream = At(channel, off)

        fun close() {
            if (closed.compareAndSet(false, true)) done()
        }
    }

    private class At(private val channel: FileChannel, private var pos: Long) : InputStream() {
        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val n = channel.read(ByteBuffer.wrap(b, off, len), pos)
            if (n > 0) pos += n
            return n
        }
    }

    private val fw = Firmware(dir, http, version, "$base/player/index.json")
    private val lock = Any()
    private val sends = HashMap<File, Int>()
    private val downloads = HashSet<File>()
    private val clears = HashMap<File, Release>()
    private val sweeps = HashSet<File>()
    private var listed: Set<String>? = null

    fun stored(): Listed? {
        var id = ""
        val index = fw.stored(PlIndex::parse) { list, sig -> feed(list, sig).also { if (it == null) id = hex(sig.copyOf(ID)) } } ?: return null
        return Listed(index, id)
    }

    fun check(taken: (String) -> Long, now: Long = System.currentTimeMillis() / 1000, run: HttpRun?): Listed = try {
        list(taken, now, run)
    } catch (e: FirmwareRefused) {
        if (e.step != FEED_SIG) throw e
        log("player list ${e.step}, read again")
        list(taken, now, run)
    }

    private fun list(taken: (String) -> Long, now: Long, run: HttpRun?): Listed {
        var id = ""
        val index = fw.list({ b ->
            PlIndex.parse(b).also { x ->
                if (x.builtAt - now > AHEAD_S) throw FirmwareRefused(CLOCK_BEHIND, "ahead")
                if (x.builtAt < taken(id)) throw FirmwareRefused(Firmware.LATER, "built")
            }
        }, run) { list, sig -> feed(list, sig).also { if (it == null) id = hex(sig.copyOf(ID)) } }
        return Listed(index, id)
    }

    private fun feed(list: ByteArray, sig: ByteArray): FirmwareRefused? {
        if (sig.size != FEED_SIG_SIZE) return FirmwareRefused(Firmware.CHECK_FAILED, FEED_SIG)
        val point = feedKeys.point(hex(sig.copyOf(ID))) ?: return FirmwareRefused(UNKNOWN_KEY, "feed key")
        if (!FwKeys.verify(point, list, sig.copyOfRange(ID, FEED_SIG_SIZE), FwKeys.FEED_TAG)) return FirmwareRefused(Firmware.CHECK_FAILED, FEED_SIG)
        return null
    }

    fun take(index: PlIndex) = synchronized(lock) {
        listed = index.versions
        fw.sweep(index.versions) { d -> held(d).also { if (it) sweeps += d } }
    }

    fun pick(index: PlIndex, t: Target, early: Boolean): Pick {
        val all = (index.release + index.early).filter { it.player }
        val has = all.filter { t.board in it.boards }
        if (has.isEmpty()) return Pick.Line(EMPTY)
        if (!early && has.all { it.early }) return Pick.Line(ONLY_EARLY)
        val d = FwSeq.device(t.version)
        val armed = t.armed?.let { FwSeq.seq(it) }
        val asked = t.prompt?.takeIf { FwSeq.seq(it) > d.seq }
        val prompt = asked?.let { FwSeq.seq(it) }
        val pinned = has.filter { (early || !it.early) && it.boards.getValue(t.board).pin == t.imageBuild && it.seq > d.seq }
        val best = pinned.filter { it.seq >= t.minSeq && (armed == null || it.seq > armed) && (prompt == null || it.seq > prompt) }.maxByOrNull { it.seq }
        val band = pinned.filter { it.seq >= t.goMin && it.seq < t.minSeq }.maxByOrNull { it.seq }
        val under = pinned.filter { it.seq < t.goMin }.maxByOrNull { it.seq }
        return when {
            best != null -> Pick.Found(offer(best, t.board))
            t.armed != null -> Pick.Armed(t.armed)
            asked != null -> Pick.Armed(asked)
            band != null -> Pick.Found(offer(band, t.board), sendOnly = true)
            under != null -> Pick.Under(offer(under, t.board))
            d.seq == 0L || d.suffixed -> Pick.Line(DEV_BUILD)
            else -> Pick.Line(UP_TO_DATE)
        }
    }

    fun entry(index: PlIndex, version: String): PlEntry? = (index.release + index.early).firstOrNull { it.player && it.version == version }

    private fun offer(e: PlEntry, board: String): Offer {
        val f = e.boards.getValue(board)
        val name = "$board-player.fnpl"
        val page = "$base/player/${e.version}/"
        val url = page + name
        return Offer(e, board, f, Release(e.version, e.early, "", Asset(name, f.size, url, f.sha256, null, url + Firmware.SIG, f.sigSize, f.sigSha256, listed = true)), page)
    }

    fun refusal(o: Offer, sig: ByteArray): FirmwareRefused? {
        val st = PlStatement.parse(sig) ?: return FirmwareRefused(Firmware.DAMAGED, "parse")
        val point = keys.point(st.keyId) ?: return FirmwareRefused(UNKNOWN_KEY, "key")
        if (!FwKeys.verify(point, sig, FwKeys.PLAYER_TAG)) return FirmwareRefused(Firmware.DAMAGED, "ecdsa")
        val e = o.entry
        if (st.board != o.board || st.version != e.version || st.seq != e.seq || st.pin != o.file.pin || st.pinVersion != o.file.image) return FirmwareRefused(Firmware.DAMAGED, "fields")
        if (!st.formFor(o.board)) return FirmwareRefused(Firmware.DAMAGED, "form")
        if (o.file.size != st.size + st.notesSize + st.helperSize + o.file.sigSize + PlStatement.TAIL) return FirmwareRefused(Firmware.DAMAGED, "size")
        return null
    }

    fun accept(o: Offer, sig: ByteArray): (File) -> FirmwareRefused? = { part ->
        val st = PlStatement.parse(sig)
        val n = sig.size + PlStatement.TAIL
        if (st == null) {
            FirmwareRefused(Firmware.DAMAGED, "parse")
        } else {
            RandomAccessFile(part, "r").use { f ->
                val last = ByteArray(n)
                val whole = f.length() == st.size + st.notesSize + st.helperSize + n
                if (whole) {
                    f.seek(f.length() - n)
                    f.readFully(last)
                }
                val step = when {
                    !whole || !last.copyOf(sig.size).contentEquals(sig) || PlStatement.tail(last.copyOfRange(sig.size, n)) != sig.size.toLong() -> "tail"
                    hash(f, 0, st.size) != st.sha256 -> "prefix"
                    else -> {
                        val notes = ByteArray(st.notesSize)
                        f.seek(st.size)
                        f.readFully(notes)
                        when {
                            Firmware.sha256(notes) != st.notesSha256 -> "notes"
                            st.gl && hash(f, st.size + st.notesSize, st.helperSize) != st.helperSha256 -> "helper"
                            !form(notes, st) -> "notes form"
                            own(notes, st.version) != o.entry.notes -> "notes lines"
                            else -> null
                        }
                    }
                }
                step?.let { FirmwareRefused(Firmware.DAMAGED, it) }
            }
        }
    }

    private fun hash(f: RandomAccessFile, from: Long, size: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        f.seek(from)
        var left = size
        while (left > 0) {
            val k = f.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (k < 0) throw IOException("short read ${size - left} of $size")
            md.update(buf, 0, k)
            left -= k
        }
        return hex(md.digest())
    }

    private fun lines(n: ByteArray): List<Pair<String, String>>? {
        if (n.isEmpty() || n.last() != NL) return null
        return String(n, Charsets.ISO_8859_1).dropLast(1).split('\n').map { line ->
            val sp = line.indexOf(' ')
            if (sp <= 0) return null
            line.substring(0, sp) to line.substring(sp + 1)
        }
    }

    private fun form(n: ByteArray, st: PlStatement): Boolean {
        val all = lines(n) ?: return false
        if (all.first().first != st.version) return false
        val pin = FwSeq.seq(st.pinVersion)
        val seen = HashSet<String>()
        var last = st.seq + 1
        var cur: String? = null
        var run = 0
        for ((v, t) in all) {
            if (!PlIndex.text(t)) return false
            if (v == cur) {
                if (++run > CHANGE_LINES) return false
                continue
            }
            if (!seen.add(v) || seen.size > CHANGE_VERSIONS) return false
            val q = FwSeq.seq(v)
            if (q <= pin || q > st.seq || q >= last) return false
            last = q
            cur = v
            run = 1
        }
        return true
    }

    private fun own(n: ByteArray, version: String): List<String> = lines(n).orEmpty().takeWhile { it.first == version }.map { it.second }

    private fun sigFile(o: Offer) = fw.sigFile(o.rel)

    private fun kept(o: Offer): ByteArray? {
        val f = sigFile(o)
        if (!f.isFile) return null
        return f.readBytes().takeIf { it.size.toLong() == o.file.sigSize && Firmware.sha256(it) == o.file.sigSha256 }
    }

    private fun refused(o: Offer, e: FirmwareRefused) = log("player refused ${o.entry.version} ${o.board} ${e.step}")

    fun ready(o: Offer): Boolean {
        if (fw.sums(o.rel)?.sha256 != o.file.sha256) return false
        val sig = kept(o) ?: return false
        val why = refusal(o, sig) ?: return true
        refused(o, why)
        return false
    }

    fun readyRefusal(o: Offer): FirmwareRefused? {
        if (fw.sums(o.rel)?.sha256 != o.file.sha256) return null
        return kept(o)?.let { refusal(o, it) }?.also { refused(o, it) }
    }

    fun downloaded(o: Offer): Long = fw.downloaded(o.rel)

    fun download(o: Offer, run: HttpRun?, progress: (Long, Long) -> Unit): File {
        val path = fw.file(o.rel)
        synchronized(lock) {
            if (path in sends) throw IOException("${path.name} in use")
            downloads += path
        }
        try {
            val sig = kept(o)?.also { s -> refusal(o, s)?.let { throw it } } ?: run {
                fw.clear(o.rel)
                fw.fetchSig(o.rel, run) { refusal(o, it) }
                kept(o) ?: throw IOException("no ${sigFile(o).name}")
            }
            return fw.download(o.rel, accept(o, sig), run, progress)
        } catch (e: FirmwareRefused) {
            refused(o, e)
            throw e
        } finally {
            release(path) { downloads -= it }
        }
    }

    fun clear(rel: Release) {
        synchronized(lock) {
            val path = fw.file(rel)
            if (path in sends || path in downloads) {
                clears[path] = rel
                return
            }
            fw.clear(rel)
        }
    }

    fun hold(o: Offer): Held? {
        val path = fw.file(o.rel)
        synchronized(lock) {
            if (path in downloads) return null
            sends[path] = (sends[path] ?: 0) + 1
        }
        val held = try {
            val sig = kept(o)
            if (sig != null && path.isFile && ready(o)) open(o.rel, sig, path) else null
        } catch (e: IOException) {
            log("player hold: $e")
            null
        }
        if (held == null) release(path) { unsend(it) }
        return held
    }

    private fun open(rel: Release, sig: ByteArray, path: File): Held {
        val channel = FileChannel.open(path.toPath(), StandardOpenOption.READ)
        val size = try {
            channel.size()
        } catch (e: IOException) {
            channel.close()
            throw e
        }
        return Held(rel, sig, size, channel) {
            try {
                channel.close()
            } finally {
                release(path) { unsend(it) }
            }
        }
    }

    private fun unsend(path: File) {
        val n = (sends[path] ?: 1) - 1
        if (n <= 0) sends.remove(path) else sends[path] = n
    }

    private fun held(dir: File) = (sends.keys + downloads).any { it.parentFile == dir }

    private fun release(path: File, drop: (File) -> Unit) = synchronized(lock) {
        drop(path)
        if (path in sends || path in downloads) return@synchronized
        clears.remove(path)?.let { fw.clear(it) }
        val dir = path.parentFile ?: return@synchronized
        if (dir in sweeps && !held(dir)) {
            sweeps -= dir
            listed?.let { keep -> fw.sweep(keep) { it != dir } }
        }
    }

    fun bound(sig: ByteArray, board: String, imageBuild: String?): Boolean {
        val st = PlStatement.parse(sig)
        if (st != null && st.board == board && st.formFor(board) && st.pin == imageBuild) return true
        log("player refused ${st?.version ?: "-"} $board bound")
        return false
    }

    fun sendable(sig: ByteArray, size: Long, sha256: String, entrySha256: String): Boolean {
        val st = PlStatement.parse(sig)
        if (st != null && size == st.size + st.notesSize + st.helperSize + sig.size + PlStatement.TAIL && size <= 0xFFFFFFFFL && sha256 == entrySha256) return true
        log("player refused ${st?.version ?: "-"} ${st?.board ?: "-"} sha")
        return false
    }

    companion object {
        const val EMPTY = "no updates"
        const val ONLY_EARLY = "only early releases"
        const val DEV_BUILD = "test firmware"
        const val UP_TO_DATE = "up to date"
        const val UNKNOWN_KEY = "signed with an unknown key"
        const val CLOCK_BEHIND = "phone clock behind"
        const val FEED_SIG = "feed sig"
        const val STATE_MINOR = 39
        private const val FEED_SIG_SIZE = 72
        private const val ID = 8
        private const val AHEAD_S = 86400L
        private const val CHANGE_LINES = 3
        private const val CHANGE_VERSIONS = 16
        private const val NL = '\n'.code.toByte()
        private val BOARD = Regex("[a-z0-9]{1,16}")
        private val BUILD = Regex("[0-9a-f]{32}")

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

        fun target(playerPkg: Boolean, board: String?, imageBuild: String?, version: String?, minSeq: Long?, armed: String?, goMin: Long?, go: Boolean, prompt: String?, went: PkgWent?, minor: Int): Target? =
            if (playerPkg && board != null && BOARD.matches(board) && imageBuild != null && BUILD.matches(imageBuild) && minSeq != null) Target(board, imageBuild, version, minSeq, armed, if (go) goMin ?: minSeq else minSeq, go, prompt, wentOf(went), minor >= STATE_MINOR) else null

        private fun wentOf(w: PkgWent?): Went? {
            val version = w?.version ?: return null
            val seq = w.seq ?: return null
            val why = w.why ?: return null
            return Went(version, seq, why)
        }
    }
}
