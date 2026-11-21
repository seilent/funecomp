package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.gen.Tok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class KeepSheetTest {
    @get:Rule
    val rule = createComposeRule()

    private val shell = Shell(Nav(listOf(Page.Home, Page.Online())))

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    private val owner = Owner()

    private fun start() {
        val c = SimControl("ap80")
        c.usage = mapOf(null to ArtCache.Usage(5, 12_300_000))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.requiredSize(411.dp, 640.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
            }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    private fun scrolledTo(tag: String): Float {
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("rows").performScrollToNode(hasTestTag(tag))
        rule.mainClock.autoAdvance = false
        settle(300)
        return top(tag)
    }

    private fun gutter(): Float {
        val d = rule.density.density
        return Ui.of((411 * d).roundToInt().toFloat(), (640 * d).roundToInt().toFloat()).px(Tok.gutter)
    }

    private fun clearsThePanel(tag: String) {
        val row = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val panel = rule.onNodeWithTag("sheet.panel").fetchSemanticsNode().boundsInRoot
        assertTrue("${row.bottom} ${panel.top} ${gutter()}", row.bottom <= panel.top - gutter())
    }

    private fun pastTheEnd(): Float {
        start()
        val before = scrolledTo("art.clear")
        rule.onNodeWithTag("art.clear").performClick()
        settle(600)
        assertTrue(shell.sheet.shown)
        assertTrue(shell.sheet.pastList != null)
        return before
    }

    private fun atItsEnd(before: Float) {
        assertEquals(0f, shell.sheet.past)
        assertNull(shell.sheet.pastList)
        assertEquals(before, top("art.clear"), 1.5f)
    }

    @Test
    fun aBackDuringThePreScrollPutsTheListAtItsEndAtOnce() {
        start()
        val before = scrolledTo("art.clear")
        rule.onNodeWithTag("art.clear").performClick()
        val end = rule.mainClock.currentTime + Tok.motion_scroll.toLong()
        while (top("art.clear") >= before && rule.mainClock.currentTime < end) rule.mainClock.advanceTimeByFrame()
        assertTrue(shell.sheet.pastList != null)
        assertTrue(top("art.clear") < before)
        rule.runOnIdle { shell.sheet.close() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        atItsEnd(before)
    }

    @Test
    fun aSyntheticKeeplessSwapPutsTheListAtItsEndAtOnce() {
        val before = pastTheEnd()
        rule.runOnIdle { shell.sheet.openEntry("minutes") {} }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        atItsEnd(before)
    }

    @Test
    fun aSheetReplacedByAnotherWithAKeepKeepsItsRowAbovePanel() {
        val before = pastTheEnd()
        val keep = shell.sheet.keep
        rule.runOnIdle { shell.sheet.open("again", listOf("a", "b"), keep = keep) {} }
        settle(600)
        assertTrue(shell.sheet.shown)
        assertTrue(top("art.clear") < before)
        clearsThePanel("art.clear")
    }

    @Test
    fun aSheetReplacedByAShorterOneOnTheSameListLandsTheRowJustAboveIt() {
        val before = pastTheEnd()
        val keep = shell.sheet.keep
        val first = rule.onNodeWithTag("sheet.panel").fetchSemanticsNode().boundsInRoot.top
        rule.runOnIdle { shell.sheet.open("again", listOf("a"), keep = keep) {} }
        settle(600)
        val panel = rule.onNodeWithTag("sheet.panel").fetchSemanticsNode().boundsInRoot
        assertTrue("${panel.top} $first", panel.top > first)
        val row = rule.onNodeWithTag("art.clear").fetchSemanticsNode().boundsInRoot
        assertTrue("${row.top} $before", row.top < before)
        assertEquals(panel.top - gutter(), row.bottom, 1.5f)
    }

    @Test
    fun aCloseAfterAPageChangePutsTheListAtItsEndAtOnce() {
        pastTheEnd()
        rule.runOnIdle {
            shell.nav.reset(listOf(Page.Home, Page.NowPlaying))
            shell.sheet.close()
        }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertEquals(0f, shell.sheet.past)
        assertNull(shell.sheet.pastList)
    }

    @Test
    fun aCloseWhileStoppedPutsTheListAtItsEndAtOnce() {
        val before = pastTheEnd()
        rule.runOnIdle {
            owner.registry.currentState = Lifecycle.State.CREATED
            shell.sheet.close()
            owner.registry.currentState = Lifecycle.State.RESUMED
        }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        atItsEnd(before)
    }

    @Test
    fun aCloseOnItsPageReturnsWithTheClose() {
        val before = pastTheEnd()
        rule.runOnIdle { shell.sheet.close() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertTrue(shell.sheet.pastList != null)
        settle(1000)
        atItsEnd(before)
    }

    @Test
    fun aCloseAtRestOnItsPageAsksTheCutWithNoPageChange() {
        val before = pastTheEnd()
        assertTrue(shell.sheet.past > 0f)
        assertFalse(shell.nav.pages.moving)
        rule.runOnIdle {
            shell.sheet.close()
            assertTrue(shell.nav.pages.moving)
            assertNull(shell.nav.pages.turn)
            assertFalse(shell.sheet.pageChanged)
        }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertFalse(shell.sheet.pageChanged)
        assertTrue(shell.sheet.past > 0f)
        settle(1000)
        atItsEnd(before)
    }
}
