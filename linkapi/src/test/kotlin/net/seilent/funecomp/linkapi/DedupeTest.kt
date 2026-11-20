package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Listing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DedupeTest {
    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun callersOfTheSameReadJoinOneRequest() = runTest {
        val r = started()
        val view = r.library.view()
        val a = async { view.page(Listing.Albums, 0, 5) }
        val b = async { r.library.view().page(Listing.Albums, 0, 5) }
        runCurrent()
        val ask = r.lib()
        r.answer(ask, listOf(Rig.album(1), Rig.album(2)))
        runCurrent()
        assertEquals(a.await(), b.await())
        assertEquals(listOf(1L, 2L), a.await().rows.map { it.id })
        assertEquals(1, r.port.asks.size)
    }

    @Test
    fun aSessionChangeEndsTheFlightAndANewCallerAsksAgain() = runTest {
        val r = started()
        val a = async { r.library.view().page(Listing.Albums, 0, 5) }
        runCurrent()
        r.port.close()
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        val b = async { r.library.view().page(Listing.Albums, 0, 5) }
        runCurrent()
        assertEquals(2, r.port.asks.size)
        r.answer(r.lib(), listOf(Rig.album(1)))
        runCurrent()
        assertEquals(a.await(), b.await())
    }

    @Test
    fun aPageIsWholeWhenItsReplyLandsBehindItsPushes() = runTest {
        val r = started()
        val p = async { r.library.view().page(Listing.Songs, 0, 4) }
        runCurrent()
        val ask = r.lib()
        r.port.lib(Enums.View.songs, "", listOf(Rig.track(1), Rig.track(2)), 0, 9, snap = 3)
        r.port.lib(Enums.View.songs, "", listOf(Rig.track(3), Rig.track(4)), 2, 9, snap = 3)
        ask.ok()
        runCurrent()
        assertEquals(listOf(1L, 2L, 3L, 4L), p.await().rows.map { it.id })
        assertEquals(9, p.await().total)
        assertEquals(1, r.port.asks.size)
    }

    @Test
    fun aCutAnswerAsksAgainFromItsFirstMissingRow() = runTest {
        val r = started()
        val p = async { r.library.view().page(Listing.Songs, 0, 4) }
        runCurrent()
        val ask = r.lib()
        r.port.lib(Enums.View.songs, "", listOf(Rig.track(1)), 0, 9, snap = 3)
        ask.ok()
        runCurrent()
        val again = r.lib()
        assertEquals(1L, again.body.long(Tags.LibGet.offset))
        assertEquals(3L, again.body.long(Tags.LibGet.count))
        r.answer(again, listOf(Rig.track(2), Rig.track(3), Rig.track(4)), total = 9)
        runCurrent()
        assertEquals(listOf(1L, 2L, 3L, 4L), p.await().rows.map { it.id })
    }

    @Test
    fun editsAreNeverJoined() = runTest {
        val r = started()
        val a = async { r.player.next() }
        val b = async { r.player.next() }
        runCurrent()
        val asks = r.port.open(Msg.TRANSPORT)
        assertEquals(2, asks.size)
        asks.forEach { it.ok() }
        runCurrent()
        a.await()
        b.await()
        assertTrue(r.port.open.isEmpty())
    }
}
