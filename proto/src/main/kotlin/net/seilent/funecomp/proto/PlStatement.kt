package net.seilent.funecomp.proto

class PlStatement(
    val keyId: String,
    val board: String,
    val version: String,
    val seq: Long,
    val pin: String,
    val pinVersion: String,
    val size: Long,
    val sha256: String,
    val notesSize: Int,
    val notesSha256: String,
    val helperSize: Long,
    val helperSha256: String,
) {
    val gl: Boolean get() = helperSize > 0

    fun formFor(board: String) = gl == (board in GL_BOARDS)

    companion object {
        const val MAGIC = "FNPLSIG1"
        const val GL_MAGIC = "FNPLSIG2"
        const val END = "FNPLEND1"
        const val TAIL = 12
        private const val HELPER_MAX = 4194304L
        private val GL_BOARDS = setOf("a105", "a30", "a40", "a50")
        private const val ID = 8
        private const val PIN = 16
        private const val SHA = 32
        private const val SIG = 64
        private const val BOARD_MAX = 16
        private const val TEXT_MAX = 64
        private const val NOTES_MAX = 8192

        private fun text(s: String, max: Int) = s.length in 1..max && FwStatement.printable(s)

        fun parse(bytes: ByteArray): PlStatement? {
            if (bytes.size > FwStatement.MAX) return null
            val r = FwStatement.Reader(bytes)
            val magic = r.take(MAGIC.length) ?: return null
            val gl = magic.contentEquals(GL_MAGIC.toByteArray(Charsets.ISO_8859_1))
            if (!gl && !magic.contentEquals(MAGIC.toByteArray(Charsets.ISO_8859_1))) return null
            val id = r.take(ID) ?: return null
            val board = r.text() ?: return null
            val version = r.text() ?: return null
            val seq = r.le(4) ?: return null
            val pin = r.take(PIN) ?: return null
            val pinVersion = r.text() ?: return null
            val size = r.le(8) ?: return null
            val sha = r.take(SHA) ?: return null
            val notesSize = r.le(2) ?: return null
            val notesSha = r.take(SHA) ?: return null
            val helperSize = if (gl) r.le(8) ?: return null else 0UL
            val helperSha = if (gl) r.take(SHA) ?: return null else ByteArray(0)
            r.take(SIG) ?: return null
            if (r.at != bytes.size) return null
            if (!text(board, BOARD_MAX) || !text(version, TEXT_MAX) || !text(pinVersion, TEXT_MAX) || size > 0xFFFFFFFFUL || notesSize !in 1UL..NOTES_MAX.toULong()) return null
            if (gl && helperSize !in 1UL..HELPER_MAX.toULong()) return null
            return PlStatement(FwStatement.hex(id), board, version, seq.toLong(), FwStatement.hex(pin), pinVersion, size.toLong(), FwStatement.hex(sha), notesSize.toInt(), FwStatement.hex(notesSha), helperSize.toLong(), FwStatement.hex(helperSha))
        }

        fun tail(last12: ByteArray): Long? {
            if (last12.size != TAIL || !last12.copyOfRange(4, TAIL).contentEquals(END.toByteArray(Charsets.ISO_8859_1))) return null
            var n = 0L
            for (i in 3 downTo 0) n = (n shl 8) or (last12[i].toLong() and 0xff)
            return n
        }
    }
}
