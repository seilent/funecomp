package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.api.TrackSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditRevisionTest {
    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun aToggleResumesWithTheRevisionItsStateCarries() = runTest {
        val r = started()
        val toggle = async { r.favorites.toggle(10) }
        runCurrent()
        r.answer(r.lib(), emptyList())
        runCurrent()
        r.port.one(Msg.ACTION).ok()
        runCurrent()
        assertFalse(toggle.isCompleted)
        r.port.state(State(libRev = 8))
        runCurrent()
        assertTrue(toggle.await())
        assertEquals(r.core.withEpoch(8), r.favorites.revision.value)
    }

    @Test
    fun aListEditResumesWithTheRevisionOfItsReply() = runTest {
        val r = started()
        val add = async { r.favorites.add(TrackSet.Ids(listOf(10, 11))) }
        runCurrent()
        r.port.one(Msg.PL_EDIT).ok(PlEditReply(added = 2, libRev = 8).encode())
        runCurrent()
        assertEquals(2, add.await())
        assertEquals(r.core.withEpoch(8), r.favorites.revision.value)
        assertEquals(r.core.withEpoch(8), r.playlists.revision.value)
    }
}
