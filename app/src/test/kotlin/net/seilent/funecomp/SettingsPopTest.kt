package net.seilent.funecomp

import android.os.SystemClock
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
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.screens.settings.SettingsModel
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
class SettingsPopTest {
    @get:Rule
    val rule = createComposeRule()

    private val shell = Shell(Nav(listOf(Page.Home, Page.Settings)))

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    @Test
    fun aBackOnSettingsTurnsToItsHomeRow() {
        val c = SimControl("ap80")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "AP80", everLive = true), c, shell) }
        }
        settle(1000)
        val sc = shell.nav.pages.pages.single() as Screen.Settings
        assertTrue(shell.models[sc.entry] is SettingsModel)
        rule.runOnIdle { shell.nav.pop() }
        var kind: MoveKind? = null
        repeat(FRAMES) {
            if (kind == null) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                kind = shell.nav.pages.turn?.kind
            }
        }
        assertEquals(MoveKind.T4h, kind)
        settle(1000)
        assertEquals(Page.Home, shell.nav.top)
    }

    @Test
    fun aRootChangeKeepsTheSettingsScreenAndItsModel() {
        val nav = Nav(listOf(Page.Connection, Page.Settings))
        val s = nav.pages.pages.last()
        assertTrue(s is Screen.Settings)
        nav.replaceRoot(Page.Home)
        nav.pages.frame(SystemClock.uptimeMillis())
        assertEquals(listOf(Page.Home, Page.Settings), nav.stack)
        assertEquals(listOf(s), nav.pages.pages.toList())
    }

    private companion object {
        const val FRAMES = 10
    }
}
