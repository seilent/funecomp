package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.api.ArtRef
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Page
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoverRefTest {
    private val noArt = Groups.all and Groups.mask("art").inv()

    private fun TestScope.started(features: Long = Groups.all): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7, features = features)
        runCurrent()
    }

    private suspend fun TestScope.queue(r: Rig): Page {
        val page = async { r.library.view().page(Listing.Queue, 0, 2) }
        runCurrent()
        val ask = r.port.one(Msg.QUEUE_OP)
        r.port.push(Msg.QUEUE, Queue(5, PageInfo(0, 2, false), listOf(QueueItem(11, "a"), QueueItem(null, "b"))).encode())
        ask.ok()
        runCurrent()
        return page.await()
    }

    @Test
    fun aQueueRowCarriesATrackRefStampedWithTheSnapshotWhileTheUnitHasArt() = runTest {
        val r = started()
        val p = queue(r)
        assertEquals(listOf(ArtRef.Track(11, p.generation), null), p.rows.map { it.art })
        assertEquals(r.library.view().generation, p.generation)
    }

    @Test
    fun aUnitWithoutArtGivesNoRefAndReadsNoCover() = runTest {
        val r = started(noArt)
        assertTrue(queue(r).rows.all { it.art == null })
        assertNull(r.library.view().art(ArtRef.Track(11), SIDE))
        assertTrue(r.port.covers.isEmpty())
    }

    @Test
    fun artRefStaysNullSinceOnlyQueueRowsCarryTheCover() = runTest {
        val r = started()
        assertNull(r.library.view().artRef(11))
    }

    @Test
    fun theCoverIsThePortsBytesAtTheAskedSideAndAMissIsNull() = runTest {
        val r = started()
        val view = r.library.view()
        val got = async { view.art(ArtRef.Track(11, view.generation), SIDE) }
        runCurrent()
        val c = r.port.covers.single()
        assertEquals(11L to SIDE, c.track to c.px)
        c.answer(JPEG)
        runCurrent()
        assertArrayEquals(JPEG, got.await())
        val miss = async { view.art(ArtRef.Track(12, view.generation), SIDE) }
        runCurrent()
        r.port.covers.single().answer(null)
        runCurrent()
        assertNull(miss.await())
        assertTrue(r.port.covers.isEmpty())
    }

    @Test
    fun aCancelledCoverReadLeavesNoWaiter() = runTest {
        val r = started()
        val view = r.library.view()
        val got = async { view.art(ArtRef.Track(11, view.generation), SIDE) }
        runCurrent()
        assertEquals(1, r.port.covers.size)
        got.cancel()
        runCurrent()
        assertTrue(r.port.covers.isEmpty())
    }

    @Test
    fun aRefOfAnotherKindReadsNoCover() = runTest {
        val r = started()
        assertNull(r.library.view().art(ArtRef.Cover(11, "cover.jpg"), SIDE))
        assertTrue(r.port.covers.isEmpty())
    }

    companion object {
        private const val SIDE = 512
        private val JPEG = byteArrayOf(-1, -40, -1, -32, 1, 2)
    }
}
