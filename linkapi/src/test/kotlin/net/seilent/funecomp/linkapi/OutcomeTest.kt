package net.seilent.funecomp.linkapi

import kotlinx.coroutines.Deferred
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
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.CardView
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Card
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
import org.junit.Assert.assertFalse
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
    fun aTextThatIsTheErrorsNameIsBlankAndTheUnitsOwnLineStays() {
        fun o(code: Int, text: String?) = LinkCore.outcome(code, text)
        assertEquals("", (o(Err.tooBig, "tooBig") as Refused).text)
        assertEquals("", (o(Err.refused, "refused") as Refused).text)
        assertEquals("", (o(Err.busy, "busy") as Busy).text)
        assertEquals("bad value", (o(Err.badValue, "badValue") as IllegalArgumentException).message)
        assertEquals("card read only", (o(Err.readOnly, "card read only") as Refused).text)
        assertEquals("name taken", (o(Err.exists, "name taken") as Refused).text)
    }

    private suspend fun TestScope.read(r: Rig, listing: Listing): Long {
        val p = async { r.library.view().page(listing, 0, 3) }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(11), Rig.track(12)))
        runCurrent()
        return p.await().revision
    }

    private suspend fun TestScope.edits(r: Rig): List<Pair<String, suspend () -> Unit>> {
        val id = r.core.ids.of(Kind.Playlist, road)
        val rows = read(r, Listing.PlaylistTracks(id))
        val favs = read(r, Listing.Favorites)
        val create: suspend () -> Unit = { r.playlists.create(TrackSet.Ids(listOf(1))) }
        val add: suspend () -> Unit = { r.playlists.add(id, TrackSet.Ids(listOf(1))) }
        val favorites: suspend () -> Unit = { r.favorites.add(TrackSet.Ids(listOf(1))) }
        val delete: suspend () -> Unit = { r.playlists.delete(id) }
        val remove: suspend () -> Unit = { r.playlists.remove(id, 0, rows) }
        val move: suspend () -> Unit = { r.favorites.move(0, 1, favs) }
        return listOf("create" to create, "add" to add, "favorites" to favorites, "delete" to delete, "remove" to remove, "move" to move)
    }

    private fun TestScope.resent(r: Rig, run: Deferred<*>, type: Int, code: Int, text: String?, then: Pair<Int, String?>) {
        if (code != Err.busy || text == CardView.REFUSED) return
        assertFalse("premise: the first busy is asked again after the backoff", run.isCompleted)
        r.port.advance(Proto.backoffMs[0])
        runCurrent()
        r.port.one(type).fail(then.first, then.second)
        runCurrent()
    }

    private fun TestScope.failed(r: Rig, edit: suspend () -> Unit, code: Int, text: String?, then: Pair<Int, String?> = code to text, resend: Boolean = true): Throwable? {
        val run = async { runCatching { edit() } }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(code, text)
        runCurrent()
        if (resend) resent(r, run, Msg.PL_EDIT, code, text, then)
        return run.getCompleted().exceptionOrNull()
    }

    @Test
    fun aListEditsBlankBusyIsABlankRefusedAndItsUnreadableListIsIllegalState() = runTest {
        val r = started()
        for ((name, edit) in edits(r)) {
            for (text in listOf(null, "", "busy")) assertEquals("$name $text", "", (failed(r, edit, Err.busy, text) as Refused).text)
            assertTrue(name, failed(r, edit, Err.busy, "playlist not readable") is IllegalStateException)
            assertTrue(name, failed(r, edit, Err.busy, "favorites not readable") is IllegalStateException)
            assertTrue(name, failed(r, edit, Err.busy, CardView.REFUSED) is NoCard)
            assertEquals(name, "", (failed(r, edit, Err.tooBig, "tooBig") as Refused).text)
            assertEquals(name, "card read only", (failed(r, edit, Err.readOnly, "card read only") as Refused).text)
        }
    }

    @Test
    fun aListEditsNoLibraryIsABlankRefused() = runTest {
        val r = started()
        for ((name, edit) in edits(r)) assertEquals(name, "", (failed(r, edit, Err.noLibrary, null) as Refused).text)
    }

    @Test
    fun aCreateOrAnAddWithNoSongsIsABlankRefusedAndEachIsLogged() = runTest {
        val r = started()
        val all = edits(r)
        for ((name, edit) in all.take(3)) assertEquals(name, "", (failed(r, edit, Err.badValue, null) as Refused).text)
        assertEquals(listOf("pl edit create: bad value", "pl edit add: bad value", "pl edit add: bad value"), r.logs.filter { it.startsWith("pl edit ") })
        assertTrue(failed(r, all.single { it.first == "remove" }.second, Err.badValue, null) is IllegalArgumentException)
    }

    @Test
    fun aListEditsResendAnswerIsTheOneMapped() = runTest {
        val r = started()
        for ((name, edit) in edits(r)) {
            assertTrue(name, failed(r, edit, Err.busy, "busy", Err.busy to CardView.REFUSED) is NoCard)
            assertTrue(name, failed(r, edit, Err.busy, null, Err.busy to "playlist not readable") is IllegalStateException)
            assertEquals(name, "card read only", (failed(r, edit, Err.busy, "busy", Err.readOnly to "card read only") as Refused).text)
        }
    }

    @Test
    fun aBusyWhileTheCardIsNotPresentIsReadAtOnce() = runTest {
        val r = started()
        val all = edits(r)
        for (card in listOf(Enums.Card.out, Enums.Card.busy)) {
            r.port.state(State(card = card))
            runCurrent()
            assertTrue("premise: the card is not present at $card", r.core.cardState.value.card != Card.Present)
            for ((name, edit) in all) {
                val sent = r.port.asks.count { it.type == Msg.PL_EDIT }
                assertEquals("$name $card", "", (failed(r, edit, Err.busy, null, resend = false) as Refused).text)
                assertTrue("$name $card", failed(r, edit, Err.busy, "playlist not readable", resend = false) is IllegalStateException)
                assertEquals("$name $card sends each once", sent + 2, r.port.asks.count { it.type == Msg.PL_EDIT })
            }
            assertEquals("$card", "", (hearted(r, Err.busy, "busy", resend = false) as Busy).text)
        }
    }

    private fun TestScope.hearted(r: Rig, code: Int, text: String?, resend: Boolean = true): Throwable? {
        val run = async { runCatching { r.favorites.toggle(10) } }
        runCurrent()
        r.port.open(Msg.LIB_GET).firstOrNull()?.let { r.answer(it, emptyList()) }
        runCurrent()
        r.port.one(Msg.ACTION).fail(code, text)
        runCurrent()
        if (resend) resent(r, run, Msg.ACTION, code, text, code to text)
        return run.getCompleted().exceptionOrNull()
    }

    @Test
    fun aHeartsNoLibraryIsABlankRefusedAndItsStaleRevIsStale() = runTest {
        val r = started()
        assertEquals("", (hearted(r, Err.noLibrary, "noLibrary") as Refused).text)
        assertTrue(hearted(r, Err.staleRev, "staleRev") is Stale)
        assertTrue(hearted(r, Err.busy, "favorites not readable") is IllegalStateException)
        assertTrue(hearted(r, Err.busy, CardView.REFUSED) is NoCard)
        assertEquals("", (hearted(r, Err.busy, "busy") as Busy).text)
    }

    private fun TestScope.pinned(r: Rig, kind: Kind, id: Long, code: Int): Throwable? {
        val run = async { runCatching { r.quickplay.pin(kind, id) } }
        runCurrent()
        r.port.one(Msg.QP_PIN).fail(code)
        runCurrent()
        return run.getCompleted().exceptionOrNull()
    }

    @Test
    fun aQuickplayReadOrALiveRereadAtNoLibraryIsBusy() = runTest {
        val r = started()
        val pins = async { runCatching { r.library.view().page(Listing.Pins, 0, 5) } }
        runCurrent()
        r.port.one(Msg.QP_GET).fail(Err.noLibrary)
        runCurrent()
        assertTrue(pins.await().exceptionOrNull() is Busy)
        val lists = async { runCatching { r.library.view().page(Listing.Playlists, 0, 5) } }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.noLibrary)
        runCurrent()
        assertTrue(lists.await().exceptionOrNull() is Busy)
        val listing = Listing.PlaylistTracks(r.core.ids.of(Kind.Playlist, road))
        read(r, listing)
        val play = async { runCatching { r.player.play(listing, r.library.generation.value, 1, 0L, false) } }
        runCurrent()
        r.port.one(Msg.PLAY).fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.noLibrary)
        runCurrent()
        assertTrue(play.await().exceptionOrNull() is Busy)
    }

    @Test
    fun aPinsNoLibraryIsBusyAndAGoneTargetReturnsUnchanged() = runTest {
        val r = started()
        val qp = r.quickplay.revision.value
        assertTrue(pinned(r, Kind.Song, 10, Err.noLibrary) is Busy)
        assertNull(pinned(r, Kind.Song, 10, Err.staleRev))
        assertNull(pinned(r, Kind.Album, 5, Err.staleRev))
        val sent = r.port.asks.size
        r.quickplay.pin(Kind.Artist, MISSING)
        r.quickplay.unpin(Kind.Artist, MISSING)
        assertEquals("no ask for an artist with no key", sent, r.port.asks.size)
        assertTrue(runCatching { r.quickplay.pin(Kind.Playlist, 1) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(qp, r.quickplay.revision.value)
    }

    @Test
    fun aLiveRereadThatMeetsADropReadsAgainOnTheNextSession() = runTest {
        val r = started()
        val read = async { r.library.view().page(Listing.Playlists, 0, 5) }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.port.close()
        r.port.hello(snap = 3, lib = 8)
        runCurrent()
        r.answer(r.lib(), listOf(Rig.list("road", road)))
        runCurrent()
        assertEquals(listOf(r.core.ids.of(Kind.Playlist, road)), read.await().rows.map { it.id })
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

    private fun exitReads(r: Rig) = listOf(Listing.Albums, Listing.ArtistAlbums(r.core.ids.of(Kind.Artist, "A")), Listing.AlbumTracks(5))

    @Test
    fun anExitReadFailsBusyOnEveryAnswerOfTheUnit() = runTest {
        val r = started()
        val fails = listOf(Err.noCard to "card not available", Err.busy to CardView.REFUSED, Err.refused to "refused", Err.notFound to null, Err.readOnly to null, Err.badValue to null, Err.unknown to null, Err.noLibrary to null)
        for (l in exitReads(r)) {
            for ((code, text) in fails) {
                val read = async { runCatching { withContext(FailFast) { r.library.view().page(l, 0, 5) } } }
                runCurrent()
                r.lib().fail(code, text)
                runCurrent()
                val e = read.await().exceptionOrNull()
                assertTrue("$l $code $e", e is Busy)
            }
            val off = async { runCatching { withContext(FailFast) { r.library.view().page(l, 0, 5) } } }
            runCurrent()
            r.lib().answer(Session.Result.Unsupported)
            runCurrent()
            assertTrue("$l unsupported", off.await().exceptionOrNull() is Busy)
            val busy = async { runCatching { withContext(FailFast) { r.library.view().page(l, 0, 5) } } }
            runCurrent()
            r.lib().fail(Err.busy, "index busy")
            runCurrent()
            r.port.advance(Proto.backoffMs[0])
            runCurrent()
            r.lib().fail(Err.busy, "index busy")
            runCurrent()
            assertEquals("$l busy", "index busy", (busy.await().exceptionOrNull() as Busy).text)
        }
    }

    @Test
    fun anExitReadWithNoSessionATimeoutOrADropIsDisconnected() = runTest {
        val r = started()
        for (l in exitReads(r)) {
            val timeout = async { runCatching { withContext(FailFast) { r.library.view().page(l, 0, 5) } } }
            runCurrent()
            r.lib().answer(Session.Result.Timeout)
            runCurrent()
            assertTrue("$l timeout", timeout.await().exceptionOrNull() is Disconnected)
            val closed = async { runCatching { withContext(FailFast) { r.library.view().page(l, 0, 5) } } }
            runCurrent()
            r.lib().answer(Session.Result.Closed)
            runCurrent()
            assertTrue("$l closed", closed.await().exceptionOrNull() is Disconnected)
        }
        r.port.close()
        runCurrent()
        for (l in exitReads(r)) {
            val none = async { runCatching { withContext(FailFast) { r.library.view().page(l, 0, 5) } } }
            runCurrent()
            assertTrue("$l no session", none.await().exceptionOrNull() is Disconnected)
        }
    }

    @Test
    fun anExitReadAtAMovedSnapExpiresAndTheNextViewReadsTheNewGeneration() = runTest {
        val r = started()
        val old = r.library.view()
        val read = async { runCatching { withContext(FailFast) { old.page(Listing.Albums, 0, 5) } } }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.album(5)), snap = 4)
        runCurrent()
        r.port.state(State(snapRev = 4))
        runCurrent()
        assertEquals(old.generation, (read.await().exceptionOrNull() as Expired).generation)
        val again = async { withContext(FailFast) { r.library.view().page(Listing.Albums, 0, 5) } }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.album(6)), snap = 4)
        runCurrent()
        assertEquals(listOf(6L), again.await().rows.map { it.id })
        assertEquals(Rig.gen(1, 4), again.await().generation)
    }

    @Test
    fun anIndexWalkPastABadValueFailsBusyOrDisconnectedOnItsTotalRead() = runTest {
        for (closed in listOf(false, true)) {
            val r = started()
            val find = async { runCatching { withContext(FailFast) { r.library.view().indexOf(Listing.Albums, Kind.Album, MISSING) } } }
            runCurrent()
            r.answer(r.lib(), (1L..LinkView.WALK).map { Rig.album(it) }, total = 2L * LinkView.WALK)
            runCurrent()
            r.lib().fail(Err.badValue)
            runCurrent()
            val total = r.lib()
            assertEquals("premise: the total read", 0L, total.body.long(Tags.LibGet.count) ?: 0L)
            if (closed) r.core.onClosed(r.port.serial)
            total.fail(Err.staleRev)
            runCurrent()
            val e = find.await().exceptionOrNull()
            assertTrue("closed $closed $e", if (closed) e is Disconnected else e is Busy)
        }
    }

    @Test
    fun anExpiredFailFastReadEndsDisconnectedAtTheCloseAndAPlainOneWaitsForTheSwap() = runTest {
        val r = started()
        val fast = async { runCatching { withContext(FailFast) { r.library.view().page(Listing.Albums, 0, 5) } } }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.album(5)), snap = 4)
        runCurrent()
        assertFalse("premise: the read waits for the swap", fast.isCompleted)
        r.port.close()
        runCurrent()
        assertTrue("the read ends at the close", fast.isCompleted)
        assertTrue(fast.await().exceptionOrNull() is Disconnected)
        r.port.hello(snap = 4, lib = 7)
        runCurrent()
        val view = r.library.view()
        val plain = async { runCatching { view.page(Listing.Albums, 0, 5) } }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.album(5)), snap = 5)
        runCurrent()
        r.port.close()
        runCurrent()
        assertFalse("a plain read waits through the close", plain.isCompleted)
        r.port.hello(snap = 5, lib = 7)
        runCurrent()
        assertEquals(view.generation, (plain.await().exceptionOrNull() as Expired).generation)
    }

    @Test
    fun aLowerSnapAtANewBootReadsAgain() = runTest {
        val r = started()
        val fast = async { runCatching { withContext(FailFast) { r.library.view().page(Listing.Albums, 0, 5) } } }
        runCurrent()
        r.answer(r.lib(), listOf(Rig.album(5)), snap = 4)
        runCurrent()
        r.port.close()
        runCurrent()
        assertTrue(fast.await().exceptionOrNull() is Disconnected)
        r.port.hello(snap = 2, lib = 7, boot = 2)
        runCurrent()
        val read = async { r.library.view().page(Listing.Albums, 0, 5) }
        runCurrent()
        assertEquals("the new boot reads again", 1, r.port.open(Msg.LIB_GET).size)
        r.answer(r.lib(), listOf(Rig.album(5)), snap = 2)
        runCurrent()
        assertEquals(Rig.gen(2, 2), read.await().generation)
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
    fun aSevenAtAnUnchangedGenerationForAShownListOrTheFavoritesIsABlankRefused() = runTest {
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
        assertEquals("", (add.await().exceptionOrNull() as Refused).text)
        val fav = async { runCatching { r.favorites.add(TrackSet.Ids(listOf(-1))) } }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 3)
        runCurrent()
        assertEquals("", (fav.await().exceptionOrNull() as Refused).text)
        val create = async { r.playlists.create(TrackSet.Ids(listOf(-1))) }
        runCurrent()
        r.port.one(Msg.PL_EDIT).fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 3)
        runCurrent()
        assertNull(create.await())
    }

    private companion object {
        const val MISSING = 999L
    }
}
