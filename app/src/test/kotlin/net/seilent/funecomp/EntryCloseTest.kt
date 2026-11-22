package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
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
class EntryCloseTest {
    @get:Rule
    val rule = createComposeRule()

    private val shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
    private var closes = 0

    private fun settle(ms: Long = SETTLE) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun entry(owner: Any? = null) {
        val c = SimControl("v1")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(W.dp, H.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
        }
        settle(START)
        assertTrue("premise: the entry opens", rule.runOnIdle { shell.sheet.openEntry(TITLE, owner, closed = { closes++ }) {} })
        settle()
        assertTrue("premise: the entry shows", shell.sheet.shown)
    }

    @Test
    fun aBackClosesTheEntryAndRunsItsHookOnce() {
        entry()
        rule.runOnIdle { shell.sheet.close() }
        settle()
        rule.runOnIdle { shell.sheet.close() }
        settle()
        assertEquals(1, closes)
    }

    @Test
    fun aScrimTapClosesTheEntryAndRunsItsHookOnce() {
        entry()
        rule.runOnIdle { shell.sheet.scrim() }
        settle()
        assertEquals(1, closes)
    }

    @Test
    fun aCloseIfOfItsOwnerRunsItsHookOnce() {
        val owner = Any()
        entry(owner)
        rule.runOnIdle { shell.sheet.closeIf(owner) }
        settle()
        assertEquals(1, closes)
    }

    @Test
    fun theStacksClearRunsItsHookOnce() {
        entry()
        rule.runOnIdle { shell.nav.reset(listOf(Page.Home, Page.NowPlaying)) }
        settle()
        assertEquals(1, closes)
    }

    @Test
    fun aSheetOpenedOverTheEntryTakesNoHook() {
        entry()
        rule.runOnIdle { shell.sheet.open(TITLE, listOf(TITLE)) {} }
        settle()
        rule.runOnIdle { shell.sheet.close() }
        settle()
        assertEquals(0, closes)
    }

    private companion object {
        const val W = 411
        const val H = 960
        const val START = 1000L
        const val SETTLE = 500L
        const val TITLE = "gain"
    }
}
