package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Page
import net.seilent.funekit.api.Stale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StepMoveTest {
    private val road = "/Playlists/road.m3u8"

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    private suspend fun TestScope.read(r: Rig, listing: Listing): Page {
        val p = async { r.library.view().page(listing, 0, 3) }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(11), Rig.track(12)))
        runCurrent()
        return p.await()
    }

    private fun step(r: Rig, row: Long, step: Int, libRev: Long, source: String?): FakePort.Ask {
        val a = r.port.one(Msg.PL_EDIT)
        assertEquals(Enums.PlOp.move, a.body.int(Tags.PlEdit.op))
        assertEquals(row, a.body.long(Tags.PlEdit.row))
        assertEquals(step, a.body.int(Tags.PlEdit.step))
        assertEquals(libRev, a.body.long(Tags.PlEdit.libRev))
        assertEquals(listOf(10L), a.body.longs(Tags.PlEdit.track))
        assertEquals(source, a.body.str(Tags.PlEdit.source))
        return a
    }

    @Test
    fun aTwoStepMoveSendsEachStepWithTheLastRepliesLibRevAndEndsAtTheLast() = runTest {
        val r = started()
        val page = read(r, Listing.Favorites)
        val m = async { r.favorites.move(0, 2, page.revision) }
        runCurrent()
        step(r, 0, 1, 7, null).ok(PlEditReply(row = 1, libRev = 8).encode())
        runCurrent()
        step(r, 1, 1, 8, null).ok(PlEditReply(row = 2, libRev = 9).encode())
        runCurrent()
        m.await()
        assertEquals(r.core.withEpoch(9), r.favorites.revision.value)
        assertEquals(2, r.port.asks.count { it.type == Msg.PL_EDIT })
    }

    @Test
    fun aFailureMidWayIsStaleAtTheLastGoodStep() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val page = read(r, Listing.PlaylistTracks(id))
        val m = async { runCatching { r.playlists.move(id, 2, 0, page.revision) } }
        runCurrent()
        val first = r.port.one(Msg.PL_EDIT)
        assertEquals(-1, first.body.int(Tags.PlEdit.step))
        assertEquals(2L, first.body.long(Tags.PlEdit.row))
        assertEquals(listOf(12L), first.body.longs(Tags.PlEdit.track))
        first.ok(PlEditReply(row = 1, libRev = 8).encode())
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        assertEquals(r.core.withEpoch(8), (m.await().exceptionOrNull() as Stale).revision)
    }

    @Test
    fun aRevisionFromAnotherEpochOrUnreadIsStaleWithNoSend() = runTest {
        val r = started()
        val page = read(r, Listing.Favorites)
        for (rev in listOf(page.revision + (1L shl 32), page.revision + 1)) {
            val e = runCatching { r.favorites.move(0, 1, rev) }.exceptionOrNull()
            assertTrue("$e", e is Stale)
        }
        r.favorites.move(1, 1, page.revision)
        assertTrue(r.port.open(Msg.PL_EDIT).isEmpty())
    }
}
