package net.seilent.funecomp.push

import net.seilent.funecomp.proto.FwStatement
import net.seilent.funekit.artist.J
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

class PlFile(val image: String, val pin: String, val size: Long, val sha256: String, val sigSize: Long, val sigSha256: String)

class PlEntry(val version: String, val seq: Long, val player: Boolean, val early: Boolean, val notes: List<String>, val boards: Map<String, PlFile>)

class PlIndex(val built: String, val builtAt: Long, val release: List<PlEntry>, val early: List<PlEntry>) {
    val versions: Set<String> get() = (release + early).map { it.version }.toSet()

    companion object {
        private const val FORMAT = "player-1"
        private const val RELEASE_MAX = 32
        private const val EARLY_MAX = 1
        private const val NOTES_MAX = 3
        private const val TEXT_MAX = 40
        private const val BOARD_MAX = 16
        private const val LINE = 1_000_000L
        private const val PLAYER = "player"
        private const val IMAGE = "image"
        private val PIN = Regex("[0-9a-f]{32}")
        private val HEX64 = Regex("[0-9a-f]{64}")
        private val STAMP = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")
        private val STAMP_FORM = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withResolverStyle(ResolverStyle.STRICT)
        private val FORM = Regex("v[0-9]+\\.[0-9]+\\.([0-9]+)(\\.[0-9]+)?")

        private fun bad(step: String): Nothing = throw FirmwareRefused(Firmware.CHECK_FAILED, step)

        fun parse(bytes: ByteArray): PlIndex {
            val text = String(bytes, Charsets.UTF_8)
            if (twice(text)) bad("key twice")
            val j = try {
                J.parse(text)
            } catch (e: IllegalArgumentException) {
                bad("json")
            }
            if (j.v !is Map<*, *> || j["format"].str != FORMAT) bad("format")
            val built = j["built"].str ?: bad("stamp")
            val at = stamp(built) ?: bad("stamp")
            val kept = (j["release"].list + j["early"].list).filter { it["kind"].str == PLAYER }.mapNotNull { it["seq"].v as? Long }.map { it / LINE }.toSet().size
            val release = channel(j["release"], false, RELEASE_MAX + kept, "release")
            val early = channel(j["early"], true, EARLY_MAX + kept, "early")
            val all = release + early
            if (all.distinctBy { it.version }.size != all.size) bad("version twice")
            val images = all.filter { !it.player }.map { it.seq / LINE }.toSet()
            if (all.any { it.player && it.seq / LINE !in images }) bad("no image")
            return PlIndex(built, at, release, early)
        }

        private fun stamp(s: String): Long? {
            if (!STAMP.matches(s)) return null
            val t = try {
                LocalDateTime.parse(s, STAMP_FORM)
            } catch (e: DateTimeParseException) {
                return null
            }
            return if (t.year < 1) null else t.toEpochSecond(ZoneOffset.UTC)
        }

        fun text(s: String) = s.length in 1..TEXT_MAX && s.all { it.code in 0x20..0x7e } && s.first() != ' ' && s.last() != ' '

        private fun channel(c: J, early: Boolean, max: Int, step: String): List<PlEntry> {
            if (c.v !is List<*>) bad(step)
            val entries = c.list
            if (entries.size > max) bad(step)
            return entries.map { entry(it, early) }
        }

        private fun entry(e: J, early: Boolean): PlEntry {
            if (e.v !is Map<*, *>) bad("entry")
            val version = e["version"].str ?: bad("version")
            val want = FwSeq.seq(version).takeIf { it > 0 } ?: bad("version")
            val seq = e["seq"].v as? Long ?: bad("seq")
            if (seq != want) bad("seq")
            val player = when (e["kind"].str) {
                PLAYER -> true
                IMAGE -> false
                else -> bad("kind")
            }
            val form = FORM.matchEntire(version) ?: bad("kind")
            val three = form.groupValues[2].isEmpty()
            val z = form.groupValues[1] != "0"
            if (three && z != player) bad("kind")
            val notes = e["notes"]
            if (notes.v !is List<*> || notes.list.size !in 1..NOTES_MAX) bad("notes")
            val lines = notes.list.map { n -> n.str?.takeIf { text(it) } ?: bad("notes") }
            val boards = e["boards"]
            if (boards.v !is Map<*, *>) bad("boards")
            val files = boards.entries.associate { (board, f) ->
                if (board.length !in 1..BOARD_MAX || !board.all { it.code in 0x21..0x7e }) bad("board key")
                board to file(f, seq, player)
            }
            return PlEntry(version, seq, player, early, lines, files)
        }

        private fun file(f: J, seq: Long, player: Boolean): PlFile {
            if (f.v !is Map<*, *>) bad("board")
            val size = f["size"].v as? Long ?: bad("size")
            if (size !in 1L..0xFFFFFFFFL) bad("size")
            val sigSize = f["sigSize"].v as? Long ?: bad("sigSize")
            if (sigSize !in 1L..FwStatement.MAX) bad("sigSize")
            val sha = f["sha256"].str?.takeIf { HEX64.matches(it) } ?: bad("sha256")
            val sigSha = f["sigSha256"].str?.takeIf { HEX64.matches(it) } ?: bad("sigSha256")
            if (!player) return PlFile("", "", size, sha, sigSize, sigSha)
            val image = f["image"].str ?: bad("image")
            val imageSeq = FwSeq.seq(image)
            if (imageSeq == 0L || imageSeq >= seq || imageSeq / LINE != seq / LINE) bad("image")
            val pin = f["pin"].str?.takeIf { PIN.matches(it) } ?: bad("pin")
            return PlFile(image, pin, size, sha, sigSize, sigSha)
        }

        private fun twice(s: String): Boolean {
            val stack = ArrayList<HashSet<String>?>()
            var key = false
            var i = 0
            while (i < s.length) {
                when (s[i]) {
                    '{' -> {
                        stack.add(HashSet())
                        key = true
                    }
                    '[' -> {
                        stack.add(null)
                        key = false
                    }
                    '}', ']' -> {
                        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                        key = false
                    }
                    ',' -> key = stack.isNotEmpty() && stack.last() != null
                    '"' -> {
                        val b = StringBuilder()
                        i = string(s, i + 1, b)
                        if (key) {
                            if (stack.last()?.add(b.toString()) == false) return true
                            key = false
                        }
                        continue
                    }
                }
                i++
            }
            return false
        }

        private fun string(s: String, from: Int, b: StringBuilder): Int {
            var i = from
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return i
                    '\\' -> {
                        if (i >= s.length) return i
                        when (val e = s[i++]) {
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                val u = s.substring(i, minOf(i + 4, s.length)).takeIf { it.length == 4 }?.toIntOrNull(16) ?: return s.length
                                b.append(u.toChar())
                                i += 4
                            }
                            else -> b.append(e)
                        }
                    }
                    else -> b.append(c)
                }
            }
            return i
        }
    }
}
