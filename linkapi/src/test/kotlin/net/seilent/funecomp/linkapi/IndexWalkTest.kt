package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IndexWalkTest {
    private val albums = (1L..150L).map { Rig.album(it) }

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    private fun TestScope.blocks(r: Rig, vararg offsets: Long) {
        for (o in offsets) {
            val ask = r.lib()
            assertEquals(o, ask.body.long(Tags.LibGet.offset))
            assertEquals(LinkView.WALK.toLong(), ask.body.long(Tags.LibGet.count))
            r.answer(ask, albums.drop(o.toInt()).take(LinkView.WALK), total = albums.size.toLong())
            runCurrent()
        }
    }

    @Test
    fun aWalkFindsTheAnchorInALaterBlock() = runTest {
        val r = started()
        val i = async { r.library.view().indexOf(Listing.Albums, Kind.Album, 120) }
        runCurrent()
        blocks(r, 0, 100)
        assertEquals(119, i.await())
    }

    @Test
    fun nullComesOnlyAfterTheWholeListingAndForTheWrongKind() = runTest {
        val r = started()
        val i = async { r.library.view().indexOf(Listing.Albums, Kind.Album, 999) }
        runCurrent()
        blocks(r, 0, 100)
        assertNull(i.await())
        assertNull(r.library.view().indexOf(Listing.Albums, Kind.Song, 5))
    }

    @Test
    fun theWalkIsSharedWithinAGenerationAndRedoneAfterIt() = runTest {
        val r = started()
        val first = async { r.library.view().indexOf(Listing.Albums, Kind.Album, 40) }
        runCurrent()
        blocks(r, 0)
        assertEquals(39, first.await())
        val asked = r.port.asks.size
        assertEquals(9, r.library.view().indexOf(Listing.Albums, Kind.Album, 10))
        assertEquals(asked, r.port.asks.size)
        r.port.state(State(snapRev = 4))
        runCurrent()
        val again = async { r.library.view().indexOf(Listing.Albums, Kind.Album, 10) }
        runCurrent()
        assertEquals(4L, r.lib().body.long(Tags.LibGet.snapRev))
        blocks(r, 0)
        assertEquals(9, again.await())
    }

    @Test
    fun songsAndSearchAreUnindexed() = runTest {
        val r = started()
        for (l in listOf(Listing.Songs, Listing.Search("a"))) {
            val e = runCatching { r.library.view().indexOf(l, Kind.Song, 1) }.exceptionOrNull()
            assertTrue("$l $e", e is UnsupportedOperationException)
        }
        assertTrue(r.port.asks.isEmpty())
    }
}
