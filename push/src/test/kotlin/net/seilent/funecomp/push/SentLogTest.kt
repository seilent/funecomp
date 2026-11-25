package net.seilent.funecomp.push

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SentLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 0L

    private fun file() = File(tmp.root, "artsent.tsv")

    private fun log(f: File = file()) = SentLog(f, { now })

    @Test
    fun onePhotoAndCrcIsOneRowAndASecondTakeUpdatesItInPlace() {
        val l = log()
        now = 1
        l.add("Ado", "k:ado", "deezer", "123", "", 7, 100)
        now = 2
        l.add("Ado", "k:ado", "deezer", "123", "", 7, 120)
        val r = l.rows().single()
        assertEquals(listOf(7L, 120L, 2L), listOf(r.crc, r.size, r.at))
        now = 3
        l.add("Ado", "k:ado", "deezer", "123", "", 8, 90)
        assertEquals(listOf(7L, 8L), l.rows().map { it.crc })
    }

    @Test
    fun aPhotoKeepsItsNewestSixteenCrcs() {
        val l = log()
        for (c in 1L..17L) {
            now = c
            l.add("Ado", "k:ado", "deezer", "123", "", c, 100)
        }
        assertEquals((2L..17L).toSet(), l.crcs("deezer", "123", ""))
        assertEquals(SentLog.PER_PHOTO, l.rows().size)
    }

    @Test
    fun theLogKeepsItsNewestRowsAcrossAReload() {
        val l = log()
        for (i in 0..SentLog.MAX_ROWS) {
            now = i.toLong()
            l.add("Artist $i", "k:$i", "deezer", "$i", "", 1, 100)
        }
        assertEquals(SentLog.MAX_ROWS, l.rows().size)
        assertFalse("artist 0" in l.names())
        assertTrue("artist 1" in l.names())
        assertEquals(l.rows().map { it.photo to it.crc }, log().rows().map { it.photo to it.crc })
    }

    @Test
    fun aReloadKeepsEachRowWithItsLastTake() {
        val l = log()
        now = 1
        l.add("Ado", "k:a", "deezer", "1", "", 7, 100)
        now = 2
        l.add("Eve", "k:e", "deezer", "2", "s2", 8, 200)
        now = 3
        l.add("Ado", "k:a", "deezer", "1", "", 7, 110)
        val back = log()
        assertEquals(listOf("eve" to 8L, "ado" to 7L), back.rows().map { it.photo.name to it.crc })
        assertEquals(listOf(200L to 2L, 110L to 3L), back.rows().map { it.size to it.at })
    }

    @Test
    fun aPhotoMatchesBySourceAndIdOrBySha() {
        val l = log()
        l.add("Ado", "k:ado", "deezer", "123", "", 7, 100)
        l.add("Ado", "k:ado2", "wikimedia", "", "abc", 9, 100)
        assertEquals(setOf(7L), l.crcs("deezer", "123", ""))
        assertEquals(setOf(9L), l.crcs("wikimedia", "", "abc"))
        assertEquals(setOf(9L), l.crcs("deezer", "999", "abc"))
        assertTrue(l.crcs("deezer", "", "").isEmpty())
        assertTrue(l.crcs("wikimedia", "", "").isEmpty())
    }

    private fun fill(l: SentLog) {
        for (i in 0 until 2 * SentLog.MAX_ROWS) {
            now = i.toLong()
            l.add("Artist ${i % 3}", "k:${i % 3}", "deezer", "${i % 3}", "", (i / 3 % 20).toLong(), 100)
        }
    }

    @Test
    fun pastTwiceTheRowCapTheFileIsRewrittenToItsRowsAndAppendsAgain() {
        val f = file()
        val l = log(f)
        fill(l)
        assertEquals(2 * SentLog.MAX_ROWS, f.readLines().size)
        now++
        l.add("Artist 0", "k:0", "deezer", "0", "", 99, 100)
        val rows = l.rows()
        assertEquals(3 * SentLog.PER_PHOTO, rows.size)
        assertEquals(rows.size, f.readLines().size)
        assertEquals(rows.map { it.photo to it.crc }, log(f).rows().map { it.photo to it.crc })
        now++
        l.add("Artist 1", "k:1", "deezer", "1", "", 98, 100)
        assertEquals(rows.size + 1, f.readLines().size)
    }

    @Test
    fun aRewriteThatFailsLogsAndLeavesTheFileWhole() {
        val dir = tmp.newFolder("sent")
        val f = File(dir, "artsent.tsv")
        val logs = ArrayList<String>()
        val l = SentLog(f, { now }) { logs += it }
        fill(l)
        val before = f.readBytes()
        dir.setWritable(false)
        try {
            now++
            l.add("Artist 0", "k:0", "deezer", "0", "", 99, 100)
        } finally {
            dir.setWritable(true)
        }
        assertArrayEquals(before, f.readBytes())
        assertTrue(logs.toString(), logs.any { it.startsWith("art sent log: ") })
        assertTrue(l.sent("Artist 0", 99))
    }

    @Test
    fun namesAreFoldedAsTheUnitFoldsThem() {
        val l = log()
        l.add(" SIGUR RÓS ", "k:s", "deezer", "1", "", 5, 100)
        assertTrue(l.sent("sigur rós", 5))
        assertTrue(l.sent("Sigur Rós", 5))
        assertFalse(l.sent("sigur rós", 6))
        assertFalse(l.sent("ｓｉｇｕｒ ｒóｓ", 5))
        assertEquals(setOf("sigur rós"), l.names())
    }
}
