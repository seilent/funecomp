package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Battery
import net.seilent.funecomp.ui.Detected
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickFor
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class NewBoardPromptTest {
    @get:Rule
    val rule = createComposeRule()

    private val r1 = Detected("fune r1", "00:00:00:00:00:04")
    private var detected by mutableStateOf<Detected?>(null)
    private var link by mutableStateOf(LinkView(Phase.LIVE, "AP80", everLive = true))
    private lateinit var c: SimControl
    private lateinit var shell: Shell

    private fun start(pages: List<Page> = listOf(Page.Home)) {
        c = SimControl("ap80")
        shell = Shell(Nav(pages))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, link, c, shell, detected = detected) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun prompted() = shell.sheet.shown && shell.sheet.title == "fune r1"

    @Test
    fun theBoardShowsWithItsNameDetectedPairAndCancel() {
        start()
        detected = r1
        settle(600)
        assertTrue(prompted())
        assertEquals(listOf("pair", "cancel"), shell.sheet.items)
        assertEquals(listOf("detected"), shell.sheet.info)
        assertEquals(0, shell.sheet.focus)
        shell.sheet.accept(0)
        assertEquals(listOf(r1.address), c.paired)
    }

    @Test
    fun cancelIsACancelAndADismissIsALater() {
        start()
        detected = r1
        settle(600)
        shell.sheet.accept(1)
        assertEquals(listOf(r1.address), c.boardCancels)
        detected = null
        settle(100)
        detected = r1.copy()
        settle(600)
        shell.sheet.close()
        assertEquals(listOf(r1.address), c.boardCancels)
        assertEquals(listOf(r1.address), c.boardLaters)
    }

    @Test
    fun itWaitsForAnOpenSheet() {
        start()
        shell.sheet.open("volume step", listOf("2%", "5%")) {}
        detected = r1
        settle(600)
        assertFalse(prompted())
        shell.sheet.close(dismissed = false)
        settle(600)
        assertTrue(prompted())
    }

    @Test
    fun aPromptRaisedWithANowPlayingOpenShowsFirstAndTheOpenFollowsIt() {
        start()
        rule.onNodeWithTag("home.now playing").performClick()
        detected = r1
        settle(1000)
        assertTrue("no turn runs yet, so the board shows first", prompted())
        assertEquals("the open waits under it", listOf(Page.Home), shell.nav.stack.toList())
        shell.sheet.accept(1)
        settle(2000)
        assertEquals("now playing opens once the prompt is gone", KIT_NP, shell.nav.stack.toList())
    }

    @Test
    fun theBackgroundAskGoesFirst() {
        start()
        link = link.copy(battery = Battery.OPTIMIZED, askBattery = true)
        detected = r1
        settle(600)
        assertEquals("background", shell.sheet.title)
        link = link.copy(askBattery = false)
        shell.sheet.accept(1)
        settle(600)
        assertTrue(prompted())
    }

    @Test
    fun itWaitsForTheVolumeOverlay() {
        start()
        checkNotNull(shell.volumeKey)(1)
        settle(100)
        assertTrue("premise: the plate is up before the board shows", shell.plate())
        detected = r1
        settle(300)
        assertTrue(shell.plate())
        assertFalse(prompted())
        settle(OVERLAY_SPAN)
        assertFalse(shell.plate())
        assertTrue(prompted())
    }

    @Test
    fun itWaitsForAPageTurnToRest() {
        start()
        shell.nav.push(Page.Settings)
        settle(16)
        detected = r1
        settle(16)
        assertTrue(shell.nav.turning)
        assertFalse(prompted())
        settle(1_000)
        assertFalse(shell.nav.turning)
        assertTrue(prompted())
    }

    @Test
    fun theBackgroundAskRaisedDuringAPageTurnShowsOnceItRests() {
        start()
        rule.runOnIdle { shell.nav.push(Page.Settings) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertTrue(shell.nav.turning)
        link = link.copy(battery = Battery.OPTIMIZED, askBattery = true)
        settle(16)
        assertTrue(shell.nav.turning)
        assertFalse(shell.sheet.shown)
        settle(1_000)
        assertFalse(shell.nav.turning)
        assertTrue(shell.sheet.shown)
        assertEquals("background", shell.sheet.title)
        assertEquals(listOf("allow", "not now"), shell.sheet.items)
    }

    @Test
    fun aPickAskedDuringAPageTurnIsKeptAndItsSheetShowsOnceItRests() {
        start()
        rule.runOnIdle { shell.nav.push(Page.Settings) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertTrue(shell.nav.turning)
        val target = PickFor("TSUKI")
        shell.pick = target
        settle(16)
        assertTrue(shell.nav.turning)
        assertSame(target, shell.pick)
        assertFalse(shell.sheet.shown)
        settle(1_000)
        assertFalse(shell.nav.turning)
        assertNull(shell.pick)
        assertTrue(shell.sheet.shown)
        assertEquals("TSUKI", shell.sheet.title)
        assertEquals(listOf("paste link", "browse", "from gallery"), shell.sheet.items)
    }

    @Test
    fun itShowsOverNowPlayingInLyricsMode() {
        start(listOf(Page.Home, Page.NowPlaying))
        c.mode = true
        rule.onNodeWithTag("np.art").performClick()
        settle(1000)
        detected = r1
        settle(600)
        assertTrue(prompted())
    }

    @Test
    fun itClosesWhenTheBoardGoes() {
        start()
        detected = r1
        settle(600)
        assertTrue(prompted())
        detected = null
        settle(100)
        assertFalse(shell.sheet.shown)
        assertEquals(emptyList<String>(), c.boardCancels)
    }

    @Test
    fun itsOwnerCloseCutsTheOverlayAndStoresNothing() {
        start()
        detected = r1
        settle(600)
        assertTrue(prompted())
        assertNotNull(shell.nav.pages.overlay)
        detected = null
        settle(600)
        assertFalse(shell.sheet.shown)
        assertNull(shell.nav.pages.overlay)
        assertEquals(emptyList<String>(), c.boardLaters)
        assertEquals(emptyList<String>(), c.boardCancels)
    }

    @Test
    fun aCloseWithNoDismissStoresNothingAndItAsksAgainOnItsOwnOverlay() {
        start()
        detected = r1
        settle(600)
        assertTrue(prompted())
        assertNotNull(shell.nav.pages.overlay)
        val opened = shell.sheet.opened
        rule.runOnIdle { shell.sheet.close(dismissed = false) }
        settle(600)
        assertEquals(emptyList<String>(), c.boardLaters)
        assertEquals(opened + 1, shell.sheet.opened)
        assertTrue(prompted())
        assertEquals(OverKind.Sheet, shell.nav.pages.overlay?.kind)
    }

    @Test
    fun aKitCutWhileItIsOpenStoresNothingAndItAsksAgain() {
        start()
        detected = r1
        settle(600)
        assertTrue(prompted())
        assertNotNull(shell.nav.pages.overlay)
        val opened = shell.sheet.opened
        rule.runOnIdle { shell.nav.reset(listOf(Page.Home, Page.Settings)) }
        settle(600)
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack)
        assertEquals(emptyList<String>(), c.boardLaters)
        assertEquals(opened + 1, shell.sheet.opened)
        assertTrue(prompted())
    }

    @Test
    fun itWaitsForAnotherOverlayOnTheStack() {
        start()
        val jump = Overlay(OverKind.Jump)
        rule.runOnIdle { shell.nav.pages.open(jump) }
        settle(600)
        assertSame(jump, shell.nav.pages.overlay)
        detected = r1
        settle(600)
        assertFalse(shell.sheet.shown)
        rule.runOnIdle { shell.nav.pages.cut() }
        settle(600)
        assertTrue(prompted())
        assertEquals(OverKind.Sheet, shell.nav.pages.overlay?.kind)
    }

    @Test
    fun itShowsOnTheConnectionPageBeforeTheFirstLink() {
        link = LinkView(Phase.CONNECTING, "AP80")
        start(listOf(Page.Connection))
        detected = r1
        settle(600)
        assertTrue(prompted())
    }
}
