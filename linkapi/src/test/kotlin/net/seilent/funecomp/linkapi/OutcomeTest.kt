package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.CardView
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Expired
import net.seilent.funekit.api.FailFast
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.NoCard
import net.seilent.funekit.api.NoSpace
import net.seilent.funekit.api.Refused
import net.seilent.funekit.api.Stale
import net.seilent.funekit.api.TrackSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OutcomeTest {
    private val road = "/Playlists/road.m3u8"

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun eachCodeMapsToItsOutcome() {
        fun o(code: Int, text: String? = "line") = LinkCore.outcome(code, text)
        assertTrue((o(Err.busy) as Busy).text == "line")
        assertTrue(o(Err.busy, CardView.REFUSED) is NoCard)
        assertTrue(o(Err.noCard) is NoCard)
        assertTrue(o(Err.noSpace) is NoSpace)
        for (code in listOf(Err.refused, Err.tooBig, Err.notFound, Err.readOnly)) assertEquals("$code", "line", (o(code) as Refused).text)
        assertTrue(o(Err.badValue) is IllegalArgumentException)
        assertTrue(o(Err.unknown) is UnsupportedOperationException)
    }

    @Test
    fun aTimeoutAndAnEditAtADropAreDisconnected() = runTest {
        val r = started()
        val read = async { runCatching { r.library.view().page(Listing.Albums, 0, 5) } }
        runCurrent()
        r.lib().answer(Session.Result.Timeout)
        runCurrent()
        assertTrue(read.await().exceptionOrNull() is Disconnected)
        val edit = async { runCatching { r.player.next() } }
        runCurrent()
        r.port.one(Msg.TRANSPORT).answer(Session.Result.Closed)
        runCurrent()
        assertTrue(edit.await().exceptionOrNull() is Disconnected)
        val off = async { runCatching { r.player.pause() } }
        runCurrent()
        r.port.one(Msg.TRANSPORT).answer(Session.Result.Unsupported)
        runCurrent()
        assertTrue(off.await().exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun aReadAtADropAsksAgainOnTheNextSessionAndFailFastDoesNot() = runTest {
        val r = started()
        val read = async { r.library.view().page(Listing.Albums, 0, 5) }
        runCurrent()
        r.port.close()
        runCurrent()
        assertTrue(r.port.open.isEmpty())
        val fast = async { runCatching { withContext(FailFast) { r.library.view().page(Listing.Albums, 0, 5) } } }
        runCurrent()
        assertTrue(fast.await().exceptionOrNull() is Disconnected)
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        r.answer(r.lib(), listOf(Rig.album(5)))
        runCurrent()
        assertEquals(listOf(5L), read.await().rows.map { it.id })
    }

    @Test
    fun aReadAtADropToAnotherBootExpires() = runTest {
        val r = started()
        val view = r.library.view()
        val read = async { runCatching { view.page(Listing.Albums, 0, 5) } }
        runCurrent()
        r.port.close()
        r.port.hello(snap = 3, lib = 7, boot = 2)
        runCurrent()
        assertTrue(read.await().exceptionOrNull() is Expired)
        assertTrue(r.port.open.isEmpty())
    }

    @Test
    fun aSevenAfterASwapSendsAnIdsEditOnceMore() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val add = async { r.playlists.add(id, TrackSet.Ids(listOf(1, 2))) }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.port.state(State(snapRev = 4))
        runCurrent()
        val again = r.port.one(Msg.PL_EDIT)
        assertEquals(listOf(1L, 2L), again.body.longs(Tags.PlEdit.track))
        again.ok(PlEditReply(added = 2).encode())
        runCurrent()
        add.await()
        assertEquals(2, r.port.asks.count { it.type == Msg.PL_EDIT })
    }

    @Test
    fun aListedEditAtAMovedGenerationExpires() = runTest {
        val r = started()
        val g = r.library.generation.value
        val create = async { runCatching { r.playlists.create(TrackSet.Listed(Listing.AlbumTracks(5), g)) } }
        runCurrent()
        assertEquals(Enums.View.albumTracks, r.port.one(Msg.PL_EDIT).body.int(Tags.PlEdit.view))
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.port.state(State(snapRev = 4))
        runCurrent()
        assertEquals(g, (create.await().exceptionOrNull() as Expired).generation)
    }

    @Test
    fun aSevenForAListGoneFromThePlaylistsIsStale() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val add = async { runCatching { r.playlists.add(id, TrackSet.Ids(listOf(1))) } }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 3)
        runCurrent()
        r.answer(r.lib(), listOf(Rig.list("other", "/Playlists/other.m3u8")))
        runCurrent()
        assertTrue(add.await().exceptionOrNull() is Stale)
    }

    @Test
    fun aSevenAtAnUnchangedGenerationForAShownListIsAnUnknownId() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val add = async { runCatching { r.playlists.add(id, TrackSet.Ids(listOf(-1))) } }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 3)
        runCurrent()
        r.answer(r.lib(), listOf(Rig.list("road", road)))
        runCurrent()
        assertTrue(add.await().exceptionOrNull() is IllegalArgumentException)
        val create = async { r.playlists.create(TrackSet.Ids(listOf(-1))) }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 3)
        runCurrent()
        assertNull(create.await())
    }
}
