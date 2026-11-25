package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Stale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QueuePageTest {
    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    private fun TestScope.refused(r: Rig, at: Long) {
        val ask = r.port.one(Msg.QUEUE_OP)
        assertEquals(at, ask.body.long(Tags.QueueOp.offset))
        ask.fail(Err.badValue)
        runCurrent()
    }

    private fun TestScope.answered(r: Rig, at: Long, total: Long, titles: List<String> = emptyList()) {
        val ask = r.port.one(Msg.QUEUE_OP)
        assertEquals(at, ask.body.long(Tags.QueueOp.offset) ?: 0L)
        r.port.push(Msg.QUEUE, Queue(5, PageInfo(at, total, at + titles.size < total), titles.map { QueueItem(null, it) }).encode())
        ask.ok()
        runCurrent()
    }

    @Test
    fun aBadValueAtAnOffsetTheQueueNowHoldsIsReadAgain() = runTest {
        val r = started()
        val page = async { r.library.view().page(Listing.Queue, 2, 2) }
        runCurrent()
        refused(r, 2)
        answered(r, 0, 4)
        answered(r, 2, 4, listOf("c", "d"))
        val p = page.await()
        assertEquals(listOf("c", "d"), p.rows.map { it.title })
        assertEquals(2, p.offset)
        assertEquals(4, p.total)
    }

    @Test
    fun aBadValueAtAnOffsetPastTheQueueIsItsEnd() = runTest {
        val r = started()
        val page = async { r.library.view().page(Listing.Queue, 6, 2) }
        runCurrent()
        refused(r, 6)
        answered(r, 0, 4)
        val p = page.await()
        assertTrue(p.rows.isEmpty())
        assertEquals(4, p.offset)
        assertEquals(4, p.total)
    }

    @Test
    fun noLibraryOnAQueuePageIsBusy() = runTest {
        val r = started()
        val page = async { runCatching { r.library.view().page(Listing.Queue, 0, 2) } }
        runCurrent()
        r.port.one(Msg.QUEUE_OP).fail(Err.noLibrary, "no library")
        runCurrent()
        val e = page.await().exceptionOrNull()
        assertTrue("$e", e is Busy)
    }

    @Test
    fun threeBadValuesInARowAtAnOffsetInRangeAreStale() = runTest {
        val r = started()
        val page = async { runCatching { r.library.view().page(Listing.Queue, 2, 2) } }
        runCurrent()
        repeat(3) {
            refused(r, 2)
            answered(r, 0, 4)
        }
        assertTrue("no fourth read", r.port.open(Msg.QUEUE_OP).isEmpty())
        val e = page.await().exceptionOrNull()
        assertTrue("$e", e is Stale)
    }
}
