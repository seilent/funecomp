package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.state.LyricsFetch
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.overlay.VolumeHud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h1000dp-420dpi")
class VolumeOverlayTouchTest {
    @get:Rule
    val rule = createComposeRule()

    private var size by mutableStateOf(SIZES.first { it.name == "411x960" })
    private lateinit var c: SimControl
    private lateinit var shell: Shell
    private val seeks = ArrayList<Long?>()

    private fun start() {
        c = SimControl("ap80")
        lyricsOn()(c)
        val track = c.device.playback.state.track!!
        val lines = (0 until 12).map { LyrLine(it * 4_000L, "line $it") }
        val control = object : Control by c {
            override fun transport(cmd: Int, seekMs: Long?, on: Boolean?, repeat: Int?) {
                if (cmd == Enums.TransportCmd.seek) seeks += seekMs
                c.transport(cmd, seekMs, on, repeat)
            }
        }
        shell = Shell(Nav(listOf(Page.Home, Page.NowPlaying)))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            val s = size
            Box(Modifier.requiredSize(s.w.dp, s.h.dp)) {
                App(c.device, LinkView(Phase.LIVE, "AP80", everLive = true), control, shell, lyrics = LyricsFetch.Show.Lines(track, LyricsFetch.Copy(1, Enums.LyricsKind.synced, lines)), insets = s.bars)
            }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun open() {
        checkNotNull(shell.volumeKey)(1)
        settle(400)
        assertTrue(shell.plate())
    }

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun tap(at: Offset) {
        rule.onRoot().performTouchInput { click(at) }
        rule.waitForIdle()
    }

    private fun red(at: Offset) = rule.onRoot().pixels().also { System.gc() }.getRGB(at.x.toInt(), at.y.toInt()) shr 16 and 0xff

    private fun frame(): Offset {
        val np = bounds("np")
        return Offset(np.left - checkNotNull(shell.sides?.fits).np.scale.left, np.top)
    }

    private fun artTap(): Offset {
        val art = bounds("np.art")
        val at = Offset(art.left + art.width / 8, art.top + art.height / 8)
        assertEquals("$at is under a plate control", VolumeHud.Hit.None, shell.plateAt(at, frame()))
        return at
    }

    @Test
    fun anArtTapUnderTheOverlayClosesItAndLeavesLyricsAsTheyWere() {
        start()
        assertFalse(exists("np.lyrics"))
        open()
        tap(artTap())
        settle(1000)
        assertFalse(shell.plate())
        assertFalse(exists("np.lyrics"))
    }

    @Test
    fun anArtLongPressUnderItClosesAtTheUpAndOpensNoSheet() {
        start()
        open()
        rule.onRoot().performTouchInput { longClick(artTap()) }
        settle(1000)
        assertFalse(shell.plate())
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun aDragUnderItMovesNothing() {
        start()
        open()
        val art = bounds("np.art")
        val from = Offset(art.left + 4f, art.bottom + 8f)
        val ppu = checkNotNull(shell.sides?.fits).np.scale.ppu
        assertTrue("premise: the drag is off the plate's ring row", abs((from.y - frame().y) / ppu - shell.hud.board.vol_ringY) >= Tok.vol_hit / 2)
        val sent = c.sent.count { it == "TRANSPORT" }
        rule.onRoot().performTouchInput { swipe(from, Offset(art.right - 4f, art.bottom + 8f), 300) }
        settle(400)
        assertEquals(emptyList<Long?>(), seeks)
        assertEquals(sent, c.sent.count { it == "TRANSPORT" })
        assertTrue(shell.plate())
    }

    @Test
    fun duringTheRestHidesOutLegTheArtGetsTheTap() {
        start()
        open()
        settle(OVERLAY_OUT - 400 + 50)
        assertTrue(shell.plate())
        val at = artTap()
        tap(at)
        settle(100)
        assertFalse("the tap cuts the plate", shell.plate())
        assertFalse(CUT_ONLY, exists("np.lyrics"))
        tap(at)
        settle(1000)
        assertTrue(exists("np.lyrics"))
    }

    @Test
    fun rightAfterHideTheArtGetsTheTap() {
        start()
        open()
        rule.runOnIdle { shell.nav.pages.close() }
        var frames = 0
        while (!shell.hud.hiding && frames++ < MAX_FRAMES) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
        }
        assertTrue("premise: the plate is hiding", shell.plate() && shell.hud.hiding)
        val at = artTap()
        tap(at)
        settle(100)
        assertFalse("the tap cuts the plate", shell.plate())
        assertFalse(CUT_ONLY, exists("np.lyrics"))
        tap(at)
        settle(1000)
        assertTrue(exists("np.lyrics"))
    }

    @Test
    fun theIdleRestartsAtAClosingTap() {
        start()
        val shuffle = bounds("np.shuffle.ring").center
        val lit = red(shuffle)
        open()
        settle(1000)
        tap(artTap())
        settle(Tok.motion_idle.toLong() - 600)
        assertEquals(lit.toFloat(), red(shuffle).toFloat(), 4f)
        settle(600 + Tok.motion_idleFade.toLong() + 100)
        assertTrue(red(shuffle) < lit - 20)
    }

    private companion object {
        const val CUT_ONLY = "premise: a tap in the plate's hide window only cuts the plate over the own now playing"
        const val MAX_FRAMES = 8
    }
}
