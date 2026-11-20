package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Busy
import net.seilent.funekit.api.Expired
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProbeTest {
    private val V = Enums.View
    private val road = "/Playlists/road.m3u8"

    private fun probe(r: Rig, view: Int, parent: String?, count: Long = 0): FakePort.Ask {
        val a = r.lib()
        assertEquals(view, a.body.int(Tags.LibGet.view))
        assertEquals(parent, a.body.str(Tags.LibGet.parent))
        assertEquals(count, a.body.long(Tags.LibGet.count))
        return a
    }

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun aFixedSevenWhoseProbeIsSevenExpiresOnceTheSwapLands() = runTest {
        val r = started()
        val view = r.library.view()
        val p = async { runCatching { view.page(Listing.Albums, 0, 5) } }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        val a = probe(r, V.genres, null)
        assertEquals(3L, a.body.long(Tags.LibGet.snapRev))
        a.fail(Err.staleRev)
        runCurrent()
        assertTrue(!p.isCompleted)
        r.port.state(State(snapRev = 4))
        runCurrent()
        assertEquals(view.generation, (p.await().exceptionOrNull() as Expired).generation)
        assertTrue(r.library.view().generation > view.generation)
    }

    @Test
    fun noLibraryOnTheProbeIsASwapToo() = runTest {
        val r = started()
        val view = r.library.view()
        val p = async { runCatching { view.page(Listing.Songs, 0, 5) } }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        probe(r, V.genres, null).fail(Err.noLibrary)
        runCurrent()
        r.port.state(State(snapRev = 4))
        runCurrent()
        assertTrue(p.await().exceptionOrNull() is Expired)
    }

    @Test
    fun anOkProbeMeansTheParentIsGone() = runTest {
        val r = started()
        val view = r.library.view()
        val p = async { view.page(Listing.AlbumTracks(5), 0, 5) }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.answer(probe(r, V.genres, null), emptyList(), total = 4)
        runCurrent()
        val page = p.await()
        assertEquals(view.generation, page.generation)
        assertEquals(0, page.total)
    }

    @Test
    fun aListSevenWhoseProbeIsSevenRereadsAtTheMovedRev() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val p = async { r.library.view().page(Listing.PlaylistTracks(id), 0, 5) }
        runCurrent()
        val first = r.lib()
        assertEquals(7L, first.body.long(Tags.LibGet.libRev))
        first.fail(Err.staleRev)
        runCurrent()
        val a = probe(r, V.playlists, "")
        assertEquals(7L, a.body.long(Tags.LibGet.libRev))
        a.fail(Err.staleRev)
        runCurrent()
        r.port.state(State(libRev = 8))
        runCurrent()
        val again = r.lib()
        assertEquals(road, again.body.str(Tags.LibGet.parent))
        assertEquals(8L, again.body.long(Tags.LibGet.libRev))
        r.answer(again, listOf(Rig.track(10), Rig.track(11)))
        runCurrent()
        val page = p.await()
        assertEquals(listOf(10L, 11L), page.rows.map { it.id })
        assertEquals(r.core.withEpoch(8), page.revision)
    }

    @Test
    fun anOkListProbeMeansTheListIsGone() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val p = async { r.library.view().page(Listing.PlaylistTracks(id), 0, 5) }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.answer(probe(r, V.playlists, ""), emptyList(), total = 2)
        runCurrent()
        assertEquals(0, p.await().total)
    }

    @Test
    fun aStaleRootsBusyIsRetriedAsBusy() = runTest {
        val r = started()
        val id = r.core.ids.of(Kind.Playlist, road)
        val p = async { runCatching { r.library.view().page(Listing.PlaylistTracks(id), 0, 5) } }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        probe(r, V.playlists, "").fail(Err.busy, "lists")
        runCurrent()
        assertTrue(r.port.open.isEmpty())
        r.port.advance(1000)
        runCurrent()
        probe(r, V.playlists, "").fail(Err.busy, "lists")
        runCurrent()
        val e = p.await().exceptionOrNull()
        assertTrue("$e", e is Busy && e.text == "lists")
    }

    @Test
    fun aFolderSevenWithAnEmptyRootIsRetriedUntilTheRootFills() = runTest {
        val r = started()
        val folder = r.core.ids.of(Kind.Folder, "Music/Old")
        val p = async { r.library.view().page(Listing.Folder(folder), 0, 5) }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.answer(probe(r, V.genres, null), emptyList(), total = 2)
        runCurrent()
        r.answer(probe(r, V.folders, ""), emptyList(), total = 0)
        runCurrent()
        r.answer(probe(r, V.songs, null), emptyList(), total = 9)
        runCurrent()
        assertTrue(r.port.open.isEmpty())
        r.port.advance(1000)
        runCurrent()
        assertEquals("Music/Old", r.lib().body.str(Tags.LibGet.parent))
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.answer(probe(r, V.genres, null), emptyList(), total = 2)
        runCurrent()
        r.answer(probe(r, V.folders, ""), emptyList(), total = 3)
        runCurrent()
        assertEquals(0, p.await().total)
    }
}
