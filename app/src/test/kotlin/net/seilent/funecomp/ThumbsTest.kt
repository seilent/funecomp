package net.seilent.funecomp

import net.seilent.funecomp.art.Thumbs
import net.seilent.funecomp.art.Thumbs.Done
import net.seilent.funecomp.art.Thumbs.Got
import net.seilent.funecomp.art.Thumbs.Want
import net.seilent.funecomp.proto.gen.Err
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ThumbsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val jpeg = byteArrayOf(1, 2, 3, 4)

    private fun thumbs(rev: Long = 3, key: String = DAP) = Thumbs(tmp.root).also { it.rev(key, rev) }

    @Test
    fun buckets() {
        assertEquals(256, Thumbs.bucket(174))
        assertEquals(256, Thumbs.bucket(256))
        assertEquals(512, Thumbs.bucket(257))
        assertEquals(512, Thumbs.bucket(1200))
    }

    @Test
    fun theCrcReadsDoNotWaitForTheLock() {
        val t = thumbs()
        val w = Want(Thumbs.NOW_PLAYING, 101, 512, "Bad Mode")
        t.want(w)
        t.done(w, Got.Image(0xabcdefL, jpeg))
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            synchronized(t) {
                held.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }.apply { start() }
        held.await(10, TimeUnit.SECONDS)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val read = pool.submit<Pair<Long?, Long?>> { t.crc(101, 512) to t.albumCrc("Bad Mode", 512) }
            assertEquals(0xabcdefL to 0xabcdefL, read.get(2, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            holder.join()
            pool.shutdownNow()
        }
    }

    @Test
    fun imageIsIndexedAndSurvivesARestart() {
        val t = thumbs()
        val w = Want(Thumbs.NOW_PLAYING, 101, 512, "Bad Mode")
        assertNull(t.want(w))
        assertEquals(w, t.next())
        val d = t.done(w, Got.Image(0xabcdefL, jpeg)) as Done.Ready
        assertArrayEquals(jpeg, d.file.readBytes())
        assertEquals("00abcdef.jpg", d.file.name)
        val again = thumbs()
        assertEquals(d.file, again.want(w))
        assertNull(again.next())
    }

    @Test
    fun albumCrcIsSentAsHaveForANewTrack() {
        val t = thumbs()
        t.want(Want(0, 101, 512, "Bad Mode"))
        t.done(t.next()!!, Got.Image(77, jpeg))
        val other = Want(0, 102, 512, "Bad Mode")
        t.want(other)
        assertEquals(77L, t.have(t.next()!!))
        assertTrue(t.done(other, Got.Have(77)) is Done.Ready)
        assertTrue(t.cached(102, 512) != null)
        assertNull(t.have(Want(0, 103, 512, "Other")))
        assertNull(t.have(Want(0, 103, 256, "Bad Mode")))
    }

    @Test
    fun aHaveWhoseFileIsGoneDropsTheAlbumCrcAndItsIndexLine() {
        val t = thumbs()
        t.want(Want(0, 101, 512, "Bad Mode"))
        val f = (t.done(t.next()!!, Got.Image(77, jpeg)) as Done.Ready).file
        assertTrue(f.delete())
        val other = Want(0, 102, 512, "Bad Mode")
        t.want(other)
        assertEquals("premise: the album crc is sent as have", 77L, t.have(t.next()!!))
        assertEquals("the same want is asked again at once", 0L, (t.done(other, Got.Have(77)) as Done.Retry).afterMs)
        assertNull("the next fetch asks without have", t.have(other))
        assertNull("the index file drops it too", thumbs().have(other))
        assertEquals("a second have with no line left asks nothing", Done.Dropped, t.done(other, Got.Have(77)))
    }

    @Test
    fun busyIsRetriedPastThreeTimesWhileACoverWaitsForTheKey() {
        val t = thumbs()
        val w = Want(Thumbs.NOW_PLAYING, 101, 512, null)
        repeat(6) { assertEquals("try ${it + 1}", Thumbs.BUSY_RETRY_MS, (t.done(w, Got.Failed(Err.busy), waited = true) as Done.Retry).afterMs) }
        assertEquals("with no waiter the cap holds", Done.Dropped, t.done(w, Got.Failed(Err.busy)))
    }

    @Test
    fun onlyTheCoverSlotRetriesAWaitedKeyPastThreeTimes() {
        val t = thumbs()
        val cover = Want(Thumbs.NOW_PLAYING, 101, 512, null)
        val media = Want(Thumbs.MEDIA, 101, 512, null)
        repeat(4) { assertEquals("cover try ${it + 1}", Thumbs.BUSY_RETRY_MS, (t.done(cover, Got.Failed(Err.busy), waited = true) as Done.Retry).afterMs) }
        assertEquals("the media controls' chain of the key stops at the cap", Done.Dropped, t.done(media, Got.Failed(Err.busy), waited = true))
        assertEquals("the cover's chain goes on", Thumbs.BUSY_RETRY_MS, (t.done(cover, Got.Failed(Err.busy), waited = true) as Done.Retry).afterMs)
    }

    @Test
    fun notFoundIsCachedForTheSession() {
        val t = thumbs()
        val w = Want(1, 101, 256, null)
        t.want(w)
        assertEquals(Done.Miss, t.done(t.next()!!, Got.Failed(Err.notFound)))
        assertNull(t.want(w))
        assertNull(t.next())
        t.session()
        t.want(w)
        assertEquals(w, t.next())
    }

    @Test
    fun busyRetriesThreeTimes() {
        val t = thumbs()
        val w = Want(1, 101, 256, null)
        repeat(3) { assertEquals(Thumbs.BUSY_RETRY_MS, (t.done(w, Got.Failed(Err.busy)) as Done.Retry).afterMs) }
        assertEquals(Done.Dropped, t.done(w, Got.Failed(Err.busy)))
        assertEquals(Done.Dropped, t.done(w, Got.Failed(null)))
    }

    @Test
    fun aNewerWantForTheSameSlotSupersedes() {
        val t = thumbs()
        val a = Want(Thumbs.TILE, 101, 256, null)
        val b = Want(Thumbs.TILE, 102, 256, null)
        val np = Want(Thumbs.NOW_PLAYING, 103, 512, null)
        t.want(a)
        t.want(b)
        t.want(np)
        assertEquals(np, t.next())
        assertEquals(b, t.next())
        assertNull(t.next())
        t.want(a)
        val inFlight = t.next()!!
        assertFalse(t.superseded(inFlight))
        t.want(b)
        assertTrue(t.superseded(inFlight))
    }

    @Test
    fun libRevChangeStartsANewIndex() {
        val t = thumbs(3)
        val w = Want(0, 101, 512, null)
        t.want(w)
        t.done(t.next()!!, Got.Image(5, jpeg))
        t.rev(DAP, 4)
        assertNull(t.cached(101, 512))
        assertFalse(tmp.root.resolve(Thumbs.indexName(DAP, 3)).exists())
        assertTrue(tmp.root.resolve("00000005.jpg").exists())
        assertNull(Thumbs(tmp.root).want(w))
    }

    @Test
    fun anEqualRevUnderAnotherDapStartsEmpty() {
        val t = thumbs(3)
        val w = Want(0, 101, 512, null)
        t.want(w)
        t.done(t.next()!!, Got.Image(5, jpeg))
        t.rev(OTHER, 3)
        assertNull(t.cached(101, 512))
        assertTrue(tmp.root.resolve(Thumbs.indexName(DAP, 3)).exists())
        t.rev(DAP, 3)
        assertEquals(5L, t.crc(101, 512))
    }

    @Test
    fun aBootDropsThatDapsIndexOnlyAndTheNextRevStartsEmpty() {
        val t = thumbs(3)
        val w = Want(0, 101, 512, null)
        t.want(w)
        t.done(t.next()!!, Got.Image(5, jpeg))
        t.rev(OTHER, 7)
        t.want(w)
        t.done(t.next()!!, Got.Image(6, jpeg))
        t.boot(DAP)
        assertNull(t.want(w))
        assertNull(t.next())
        assertFalse(tmp.root.resolve(Thumbs.indexName(DAP, 3)).exists())
        assertTrue(tmp.root.resolve(Thumbs.indexName(OTHER, 7)).exists())
        t.rev(DAP, 3)
        assertNull(t.cached(101, 512))
        assertTrue(tmp.root.resolve("00000005.jpg").exists())
    }

    @Test
    fun legacyIndexFilesGoAtTheFirstRevChange() {
        tmp.root.resolve("index-3.tsv").writeText("track:101:512\t5\n")
        tmp.root.resolve("index-9.tsv").writeText("track:101:512\t5\n")
        val t = thumbs(3)
        assertNull(t.cached(101, 512))
        assertFalse(tmp.root.resolve("index-3.tsv").exists())
        assertFalse(tmp.root.resolve("index-9.tsv").exists())
    }

    @Test
    fun theSameDapAndRevAcrossARestartKeepsTheIndex() {
        val t = thumbs(3)
        val w = Want(0, 101, 512, null)
        t.want(w)
        t.done(t.next()!!, Got.Image(5, jpeg))
        assertEquals(5L, thumbs(3).crc(101, 512))
        assertNull(thumbs(3, OTHER).crc(101, 512))
    }

    @Test
    fun aCardRefusalWaitsWithNoRetryCountedAndTheReadyEdgeAsksAgain() {
        val t = thumbs()
        val w = Want(Thumbs.TILE, 101, 256, "Bad Mode")
        t.want(w)
        repeat(5) {
            assertEquals(Done.Wait, t.done(t.next() ?: w, Got.Failed(Err.noCard)))
            assertNull(t.next())
        }
        t.cardReady()
        assertEquals(w, t.next())
        assertTrue(t.done(w, Got.Failed(Err.busy)) is Done.Retry)
    }

    @Test
    fun aNotFoundWhileTheCardIsDownIsNoMissAndTheReadyEdgeClearsMisses() {
        val t = thumbs()
        val w = Want(Thumbs.TILE, 101, 256, "Bad Mode")
        t.want(w)
        assertEquals(Done.Wait, t.done(t.next()!!, Got.Failed(Err.notFound), cardDown = true))
        assertNull(t.want(w))
        t.cardReady()
        assertEquals(w, t.next())
        assertEquals(Done.Miss, t.done(w, Got.Failed(Err.notFound)))
        t.want(w)
        assertNull(t.next())
        t.cardReady()
        t.want(w)
        assertEquals(w, t.next())
    }

    @Test
    fun aCardRefusalOrNotFoundHandledAfterTheEdgeRetriesAtOnceWithNoMark() {
        for (code in listOf(Err.noCard, Err.notFound)) {
            val t = thumbs()
            val w = Want(Thumbs.TILE, 101, 256, "Bad Mode")
            t.want(w)
            val d = t.done(t.next()!!, Got.Failed(code), cardDown = false, stale = true)
            assertEquals("$code", 0L, (d as Done.Retry).afterMs)
            t.want(w)
            assertEquals("$code", w, t.next())
        }
    }

    private companion object {
        const val DAP = "rfcomm:AA:BB:CC:00:00:01"
        const val OTHER = "rfcomm:AA:BB:CC:00:00:02"
    }
}
