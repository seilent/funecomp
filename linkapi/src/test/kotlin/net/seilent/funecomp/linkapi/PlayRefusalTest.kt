package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Refused
import net.seilent.funekit.api.Stale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayRefusalTest {
    private val road = "/Playlists/road.m3u8"

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    private fun TestScope.answer(r: Rig, type: Int, code: Int, play: suspend () -> Unit): Throwable? {
        val done = async { runCatching { play() } }
        runCurrent()
        r.port.one(type).fail(code, "line")
        runCurrent()
        check(done.isCompleted) { "no answer" }
        return done.getCompleted().exceptionOrNull()
    }

    @Test
    fun aStaleRevToAPlayOfTracksIsStale() = runTest {
        val r = started()
        val e = answer(r, Msg.PLAY, Err.staleRev) { r.player.play(listOf(10L), 0, 0) }
        assertTrue("$e", e is Stale)
    }

    private fun TestScope.snapshotGone(r: Rig, type: Int, act: suspend () -> Unit): Throwable? {
        val done = async { runCatching { act() } }
        runCurrent()
        r.port.one(type).fail(Err.staleRev)
        runCurrent()
        val probe = r.lib()
        assertEquals(r.library.generation.value and LinkCore.LOW, probe.body.long(Tags.LibGet.snapRev))
        r.answer(probe, emptyList())
        runCurrent()
        check(done.isCompleted) { "no answer" }
        return done.getCompleted().exceptionOrNull()
    }

    @Test
    fun aStaleRevToAnEnqueueOfTracksIsStale() = runTest {
        val r = started()
        val e = answer(r, Msg.QUEUE_OP, Err.staleRev) { r.player.enqueue(listOf(10L)) }
        assertTrue("$e", e is Stale)
    }

    @Test
    fun aStaleRevToAPlayOfASnapshotListingIsStaleAfterTheProbe() = runTest {
        val r = started()
        val e = snapshotGone(r, Msg.PLAY) { r.player.play(Listing.Songs, r.library.generation.value, 0, 0L, false) }
        assertTrue("$e", e is Stale)
    }

    @Test
    fun aStaleRevToAnEnqueueOfASnapshotListingIsStaleAfterTheProbe() = runTest {
        val r = started()
        val e = snapshotGone(r, Msg.QUEUE_OP) { r.player.enqueue(Listing.Songs, r.library.generation.value) }
        assertTrue("$e", e is Stale)
    }

    @Test
    fun aNewSessionWhileALivePlayWaitsForTheListIsDisconnected() = runTest {
        val r = started()
        val listing = Listing.PlaylistTracks(r.core.ids.of(Kind.Playlist, road))
        val read = async { r.library.view().page(listing, 0, 3) }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(11), Rig.track(12)))
        runCurrent()
        read.await()
        val done = async { runCatching { r.player.play(listing, r.library.generation.value, 1, 0L, false) } }
        runCurrent()
        r.port.one(Msg.PLAY).fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        assertTrue("the play waits for the list", !done.isCompleted)
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        val e = done.await().exceptionOrNull()
        assertTrue("$e", e is Disconnected)
    }

    @Test
    fun noLibraryToAPlayOfAListingIsBusy() = runTest {
        val r = started()
        val e = answer(r, Msg.PLAY, Err.noLibrary) { r.player.play(Listing.Songs, r.library.generation.value, 0, 0L, false) }
        assertTrue("$e", e is Busy)
    }

    @Test
    fun anAddOfAnUnknownListingAddsNothingAndItsPlayIsABlankRefused() = runTest {
        val r = started()
        val gone = Listing.PlaylistTracks(MISSING)
        val g = r.library.generation.value
        r.player.enqueue(gone, g)
        r.player.playNext(gone, g)
        assertEquals("", (runCatching { r.player.play(gone, g, 0, 0L, false) }.exceptionOrNull() as Refused).text)
        assertTrue("nothing asked", r.port.asks.none { it.type == Msg.PLAY || it.type == Msg.QUEUE_OP })
    }

    @Test
    fun aQueueAddAnsweredBadValueAddsNothingAndIsLogged() = runTest {
        val r = started()
        val g = r.library.generation.value
        for (add in listOf<suspend () -> Unit>({ r.player.enqueue(Listing.Songs, g) }, { r.player.playNext(Listing.Songs, g) }, { r.player.enqueue(listOf(10L)) })) {
            assertNull(answer(r, Msg.QUEUE_OP, Err.badValue, add))
        }
        assertEquals(listOf("queue add: bad value", "queue playNext: bad value", "queue add: bad value"), r.logs.filter { it.startsWith("queue ") })
    }

    @Test
    fun anArtistsSongsOnAUnitWithoutTheBitIsABlankRefusedAndAnotherOffListingStaysUnsupported() = runTest {
        val r = Rig()
        r.port.hello(snap = 3, lib = 7, features = Groups.all and (1L shl Feature.artistSongs).inv())
        runCurrent()
        val songs = Listing.ArtistTracks(r.core.ids.of(Kind.Artist, "A"))
        val g = r.library.generation.value
        for (act in listOf<suspend () -> Unit>({ r.player.play(songs, g, 0, 0L, false) }, { r.player.enqueue(songs, g) }, { r.player.playNext(songs, g) })) {
            assertEquals("", (runCatching { act() }.exceptionOrNull() as Refused).text)
        }
        assertTrue(runCatching { r.player.play(Listing.GenreAlbums(1), g, 0, 0L, false) }.exceptionOrNull() is UnsupportedOperationException)
        assertTrue("nothing asked", r.port.asks.none { it.type == Msg.PLAY || it.type == Msg.QUEUE_OP })
    }

    @Test
    fun noLibraryToAPlayAtIsBusy() = runTest {
        val r = started()
        val e = answer(r, Msg.QUEUE_OP, Err.noLibrary) { r.player.playAt(1, r.core.withEpoch(1)) }
        assertTrue("$e", e is Busy)
    }

    private companion object {
        const val MISSING = 999L
    }
}
