package net.seilent.funecomp

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.seilent.funekit.screens.music.overlay.infoLines
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrackInfoPathTest {
    @Test
    fun theInfoSheetShowsATracksPathOnceAndLast() {
        val c = SimControl("v1")
        val t = c.sim.lib.tracks.first { it.service == null }
        val info = checkNotNull(runBlocking { withTimeout(10_000) { c.music.viewed { it.trackInfo(t.id) } } })
        val shown = infoLines(info, Int.MAX_VALUE) { it.length }
        assertEquals(1, shown.lines.count { t.file in it })
        assertEquals(shown.lines.lastIndex, shown.pathRow)
        assertEquals((t.folder.split('/') + t.file).joinToString(" / "), shown.lines.last())
    }
}
