package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay
import net.seilent.funekit.screens.host.VolumeLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import java.awt.image.BufferedImage
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class VolumeKeyTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var c: SimControl
    private lateinit var shell: Shell
    private var stepped = -1L
    private var skew = 0L
    private val frameDelay = ShadowChoreographer.getFrameDelay()

    @After
    fun tearDown() {
        ShadowChoreographer.setFrameDelay(frameDelay)
    }

    private fun start(pages: List<Page> = listOf(Page.Home, Page.NowPlaying)) {
        c = SimControl("ap80")
        shell = Shell(Nav(pages))
        val level = object : VolumeLevel by c.level {
            override suspend fun step(detents: Int) {
                c.level.step(detents)
                stepped = rule.mainClock.currentTime
            }
        }
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(VSYNC))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "AP80", everLive = true), c, shell, volume = level) }
        }
        skew = SystemClock.uptimeMillis() - rule.mainClock.currentTime
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        var left = ms
        while (left > 0) {
            val step = minOf(FRAME, left)
            rule.mainClock.advanceTimeBy(step)
            val behind = rule.mainClock.currentTime + skew - SystemClock.uptimeMillis()
            if (behind > 0) ShadowSystemClock.advanceBy(Duration.ofMillis(behind))
            rule.waitForIdle()
            left -= step
        }
    }

    private fun key() = checkNotNull(shell.volumeKey)(1)

    private fun frames(until: () -> Boolean) {
        var left = MAX_FRAMES
        while (!until() && left-- > 0) settle(FRAME)
    }

    private fun volumes() = c.volumes.size

    private fun steps() = c.volumes.mapNotNull { it.int(Tags.Volume.step) }

    private fun capture(): BufferedImage = rule.onRoot().pixels().also { System.gc() }

    private fun luma(img: BufferedImage, x: Int, y: Int) = img.getRGB(x, y).let { maxOf(it shr 16 and 0xff, it shr 8 and 0xff, it and 0xff) }

    private fun plusRise(before: BufferedImage, after: BufferedImage): Int {
        val s = checkNotNull(shell.sides?.fits).np.scale
        val at = shell.platePx(Tok.canvasW / 2, shell.hud.board.vol_plusY)
        val half = (Tok.vol_plus / 2 * s.ppu).toInt()
        var n = 0
        for (y in at.y.toInt() - half until at.y.toInt() + half) for (x in at.x.toInt() - half until at.x.toInt() + half) {
            if (luma(after, x, y) - luma(before, x, y) > RISE) n++
        }
        return n
    }

    @Test
    fun theFirstKeyOpensThePlateAndSendsNoVolume() {
        start()
        assertEquals("premise: the own now playing is on top", Page.NowPlaying, shell.nav.top)
        val before = capture()
        key()
        settle(PLATE_LIT)
        assertTrue("the plate is on the stack", shell.plate())
        assertTrue("the plate draws its plus over the own now playing", plusRise(before, capture()) > 0)
        assertEquals(0, volumes())
    }

    @Test
    fun aKeyWhileThePlateShowsSendsOneStep() {
        start()
        key()
        settle(PLATE_LIT)
        assertTrue(shell.plate())
        assertEquals(0, volumes())
        key()
        settle(FRAME * 2)
        assertEquals(listOf(1), steps())
        assertTrue("the plate stays", shell.plate())
    }

    @Test
    fun aHeldKeyStepsOncePerRepeatAfterThePlateShows() {
        start()
        key()
        key()
        frames { shell.plate() }
        assertTrue(shell.plate())
        assertEquals("a repeat before the plate shows sends nothing", 0, volumes())
        repeat(REPEATS) {
            key()
            settle(Tok.input_volumeRepeatMs.toLong())
        }
        assertEquals(List(REPEATS) { 1 }, steps())
        assertTrue(shell.plate())
    }

    @Test
    fun aKeyDuringATurnOpensThePlateOnceAtItsEndWithNoStep() {
        start(listOf(Page.Home))
        shell.nav.push(Page.Settings)
        frames { shell.nav.turning }
        assertTrue("premise: the turn runs", shell.nav.turning)
        key()
        settle(FRAME)
        key()
        var opens = 0
        var up = false
        var rested = false
        repeat(TURN_FRAMES) {
            settle(FRAME)
            if (shell.nav.turning) assertFalse("no plate during the turn", shell.plate()) else rested = true
            if (shell.plate() && !up) opens++
            up = shell.plate()
        }
        assertTrue("premise: the turn ends", rested)
        assertTrue("the plate shows at the turn's end", up)
        assertEquals(1, opens)
        assertEquals(0, volumes())
    }

    @Test
    fun aKeyOverASheetOrTheJumpGridSendsNothingAndOpensNothing() {
        start()
        shell.sheet.open("volume step", listOf("2%", "5%")) {}
        settle(PLATE_LIT)
        assertEquals(OverKind.Sheet, shell.nav.pages.overlay?.kind)
        key()
        settle(FRAME)
        key()
        settle(PLATE_LIT)
        assertEquals(OverKind.Sheet, shell.nav.pages.overlay?.kind)
        assertFalse("the plate is not shown under the sheet", shell.hud.visible(rule.mainClock.currentTime))
        shell.sheet.close()
        settle(1000)
        assertNull(shell.nav.pages.overlay)
        val jump = Overlay(OverKind.Jump)
        rule.runOnIdle { shell.nav.pages.open(jump) }
        settle(600)
        assertSame(jump, shell.nav.pages.overlay)
        key()
        settle(FRAME)
        key()
        settle(PLATE_LIT)
        assertSame(jump, shell.nav.pages.overlay)
        assertFalse("the plate is not shown under the jump grid", shell.hud.visible(rule.mainClock.currentTime))
        assertEquals(0, volumes())
    }

    @Test
    fun aSheetAskedWhileThePlateShowsIsRefused() {
        start()
        key()
        settle(PLATE_LIT)
        assertTrue("premise: the plate shows", shell.plate() && shell.hud.visible(rule.mainClock.currentTime))
        val opened = shell.sheet.open("volume step", listOf("2%", "5%")) {}
        settle(FRAME)
        assertFalse("the sheet is refused", opened)
        assertFalse(shell.sheet.shown)
        assertTrue("the plate stays", shell.plate())
    }

    @Test
    fun aSheetAndAKeyInTheSameFrameOpenOnlyTheSheet() {
        start()
        assertTrue("premise: the sheet opens", shell.sheet.open("volume step", listOf("2%", "5%")) {})
        key()
        settle(PLATE_LIT)
        assertTrue(shell.sheet.shown)
        assertSame("the sheet is on the stack", shell.sheet.kit, shell.nav.pages.overlay)
        assertFalse(shell.plate())
        assertFalse("the plate is not shown", shell.hud.shown)
        assertEquals(0, volumes())
        shell.sheet.close()
        settle(1000)
        assertNull(shell.nav.pages.overlay)
        key()
        frames { shell.plate() }
        assertTrue("a key after the sheet closes opens the plate", shell.plate())
        assertEquals(0, volumes())
    }

    @Test
    fun aPressNearTheRestEndWithTheStateOnePollLateRevivesThePlate() {
        start()
        key()
        settle(OVERLAY_REST - LATE_LEAD)
        assertTrue(shell.plate())
        c.stateLate = Proto.stateIntervalMs.toLong()
        val shown = shell.hud.percent
        val pressed = rule.mainClock.currentTime
        key()
        settle(FRAME)
        assertTrue("the press revives the plate in its frame", shell.plate() && !shell.hud.closing(rule.mainClock.currentTime))
        assertEquals("the plate keeps its level while the step waits", shown, shell.hud.percent)
        var hid = false
        while (stepped < 0) {
            check(rule.mainClock.currentTime - pressed < Proto.pushGateMs + OVERLAY_SPAN) { "no step" }
            settle(FRAME)
            if (!shell.plate() || shell.hud.closing(rule.mainClock.currentTime)) hid = true
        }
        settle(FRAME * 2)
        assertFalse("the plate starts no hide while the step waits", hid)
        assertTrue(shell.plate())
        assertEquals(listOf(1), steps())
    }

    @Test
    fun aKeyAndASheetInTheSameFrameOpenOnlyThePlate() {
        start()
        key()
        val opened = shell.sheet.open("volume step", listOf("2%", "5%")) {}
        frames { shell.plate() }
        assertTrue("the plate is on the stack", shell.plate())
        assertTrue("the plate shows when its open lands", shell.hud.visible(rule.mainClock.currentTime))
        assertFalse("the sheet is refused", opened)
        assertFalse(shell.sheet.shown)
    }

    private companion object {
        const val FRAME = 16L
        const val PLATE_LIT = 400L
        const val RISE = 100
        const val REPEATS = 3
        const val TURN_FRAMES = 120
        const val LATE_LEAD = 200L
        const val MAX_FRAMES = 8
        const val VSYNC = 1L
    }
}
