package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class JumpTest {
    private val runs = listOf(LibSection("a", 2), LibSection("c", 3))

    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun aJumpPagesFromTheNearestPresentLetter() = runTest {
        val r = started()
        val j = async { r.library.view().jump(Listing.Songs, 2, 10) }
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 5, sections = runs)
        runCurrent()
        val page = r.lib()
        assertEquals(2L, page.body.long(Tags.LibGet.offset))
        assertEquals(10L, page.body.long(Tags.LibGet.count))
        r.answer(page, listOf(Rig.track(3), Rig.track(4), Rig.track(5)), total = 5)
        runCurrent()
        assertEquals(2, j.await()?.offset)
    }

    @Test
    fun aSupersededJumpAnswersNullAndTheNewestGetsItsPage() = runTest {
        val r = started()
        val old = async { r.library.view().jump(Listing.Songs, 1, 10) }
        val new = async { r.library.view().jump(Listing.Songs, 3, 10) }
        runCurrent()
        r.answer(r.lib(), emptyList(), total = 5, sections = runs)
        runCurrent()
        val page = r.lib()
        assertEquals(2L, page.body.long(Tags.LibGet.offset))
        r.answer(page, listOf(Rig.track(3), Rig.track(4), Rig.track(5)), total = 5)
        runCurrent()
        assertNull(old.await())
        assertEquals(listOf(3L, 4L, 5L), new.await()?.rows?.map { it.id })
        assertEquals(2, r.port.asks.size)
    }

    @Test
    fun anIdMissJumpsToAnEmptyPage() = runTest {
        val r = started()
        val j = async { r.library.view().jump(Listing.ArtistAlbums(Ids.id(Kind.Artist, "Nobody")), 1, 10) }
        runCurrent()
        assertEquals(0, j.await()?.total)
        assertTrue(r.port.asks.isEmpty())
    }
}
