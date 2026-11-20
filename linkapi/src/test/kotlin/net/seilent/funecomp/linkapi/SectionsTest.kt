package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Listing
import net.seilent.funekit.core.Section
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SectionsTest {
    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun runsExpandIntoOneLetterPerRow() = runTest {
        val r = started()
        val s = async { r.library.view().sections(Listing.Artists) }
        runCurrent()
        val ask = r.lib()
        assertEquals(0L, ask.body.long(Tags.LibGet.offset))
        assertEquals(0L, ask.body.long(Tags.LibGet.count))
        r.answer(ask, emptyList(), total = 6, sections = listOf(LibSection("#", 1), LibSection("a", 2), LibSection("c", 3)))
        runCurrent()
        assertArrayEquals(byteArrayOf(0, 1, 1, 3, 3, 3), s.await())
        assertEquals("c", Section.letter(3))
    }

    @Test
    fun noRunsAnswerNoBytes() = runTest {
        val r = started()
        val s = async { r.library.view().sections(Listing.Songs) }
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 900)
        runCurrent()
        assertEquals(0, s.await().size)
    }

    @Test
    fun aGoneParentHasNoSections() = runTest {
        val r = started()
        val s = async { r.library.view().sections(Listing.AlbumTracks(5)) }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 2)
        runCurrent()
        assertEquals(0, s.await().size)
    }

    @Test
    fun liveListingsHaveNoSectionsAndAskNothing() = runTest {
        val r = started()
        for (l in listOf(Listing.Favorites, Listing.Queue, Listing.Pins, Listing.Playlists)) {
            val s = async { r.library.view().sections(l) }
            runCurrent()
            assertEquals("$l", 0, s.await().size)
        }
        assertTrue(r.port.asks.isEmpty())
    }
}
