package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Stale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListPlayTest {
    private val road = "/Playlists/road.m3u8"

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    private suspend fun TestScope.served(r: Rig): Listing {
        val listing = Listing.PlaylistTracks(r.core.ids.of(Kind.Playlist, road))
        val p = async { r.library.view().page(listing, 0, 3) }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(11), Rig.track(12)))
        runCurrent()
        p.await()
        return listing
    }

    private fun TestScope.moved(r: Rig) {
        r.port.one(Msg.PLAY).fail(Err.staleRev)
        runCurrent()
        val probe = r.lib()
        assertEquals("", probe.body.str(Tags.LibGet.parent))
        assertEquals(7L, probe.body.long(Tags.LibGet.libRev))
        probe.fail(Err.staleRev)
        runCurrent()
        r.port.state(State(libRev = 8))
        runCurrent()
    }

    @Test
    fun aMovedListPlaysTheTappedTrackAtItsNewIndex() = runTest {
        val r = started()
        val listing = served(r)
        val play = async { r.player.play(listing, r.library.generation.value, 1, 0) }
        runCurrent()
        val sent = r.port.one(Msg.PLAY)
        assertEquals(7L, sent.body.long(Tags.Play.libRev))
        assertEquals(1L, sent.body.long(Tags.Play.start))
        moved(r)
        r.answer(r.lib(), emptyList(), total = 4)
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(99), Rig.track(11), Rig.track(12)), total = 4)
        runCurrent()
        val again = r.port.one(Msg.PLAY)
        assertEquals(8L, again.body.long(Tags.Play.libRev))
        assertEquals(2L, again.body.long(Tags.Play.start))
        assertEquals(Enums.View.playlists, again.body.int(Tags.Play.view))
        again.ok()
        runCurrent()
        play.await()
        assertEquals(listing, r.player.state.value.origin)
    }

    @Test
    fun aGoneListIsStale() = runTest {
        val r = started()
        val listing = served(r)
        val play = async { runCatching { r.player.play(listing, r.library.generation.value, 1, 0) } }
        runCurrent()
        r.port.one(Msg.PLAY).fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 1)
        runCurrent()
        assertTrue(play.await().exceptionOrNull() is Stale)
        assertTrue(r.port.open(Msg.PLAY).isEmpty())
    }

    @Test
    fun aTappedTrackGoneFromTheListIsStale() = runTest {
        val r = started()
        val listing = served(r)
        val play = async { runCatching { r.player.play(listing, r.library.generation.value, 1, 0) } }
        runCurrent()
        moved(r)
        r.answer(r.lib(), emptyList(), total = 2)
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(12)), total = 2)
        runCurrent()
        assertTrue(play.await().exceptionOrNull() is Stale)
    }

    @Test
    fun aSevenOnTheResendIsStaleAndAnAddTakesTheSameRule() = runTest {
        val r = started()
        val listing = served(r)
        val add = async { runCatching { r.player.enqueue(listing, r.library.generation.value) } }
        runCurrent()
        val sent = r.port.one(Msg.QUEUE_OP)
        assertEquals(Enums.QueueCmd.add, sent.body.int(Tags.QueueOp.cmd))
        assertEquals(7L, sent.body.long(Tags.QueueOp.libRev))
        sent.fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.port.state(State(libRev = 8))
        runCurrent()
        val again = r.port.one(Msg.QUEUE_OP)
        assertEquals(8L, again.body.long(Tags.QueueOp.libRev))
        again.fail(Err.staleRev)
        runCurrent()
        assertTrue(add.await().exceptionOrNull() is Stale)
    }
}
