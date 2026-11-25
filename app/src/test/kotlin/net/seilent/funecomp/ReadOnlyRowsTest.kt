package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class ReadOnlyRowsTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var c: SimControl
    private lateinit var shell: Shell
    private val kit = KitSettings(rule, now = { rule.mainClock.currentTime }) { shell }

    private fun start() {
        c = SimControl("v1")
        shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        var left = ms
        while (left > 0) {
            val step = minOf(16L, left)
            val target = SystemClock.elapsedRealtime() + step
            rule.mainClock.advanceTimeBy(step)
            val now = SystemClock.elapsedRealtime()
            if (now < target) ShadowSystemClock.advanceBy(Duration.ofMillis(target - now))
            left -= step
        }
        rule.waitForIdle()
    }

    private fun walk(to: String) {
        kit.pivot(to)
        settle(1000)
    }

    private fun tap(key: String) {
        rule.mainClock.autoAdvance = true
        kit.show(key)
        rule.mainClock.autoAdvance = false
        kit.tap(key)
        settle(600)
    }

    private fun writes() = c.sent.filter { it == "SET" || it == "DRAFT" || it == "ACTION" }

    @Test
    fun phoneAppTakesTheInfoLookAndNoStep() {
        start()
        walk("system")
        rule.mainClock.autoAdvance = true
        kit.show("companion")
        rule.mainClock.autoAdvance = false
        kit.press("companion")
        settle(16)
        val m = kit.model
        val i = m.rows(m.pivot).indexOfFirst { it.key == "companion" }
        assertEquals(i, m.focusRow(m.pivot))
        assertFalse(m.lit.on(i, rule.mainClock.currentTime))
        assertNull(kit.look("companion").glow)
        rule.onRoot().performTouchInput { up() }
        settle(600)
        assertFalse(m.lit.on(i, rule.mainClock.currentTime))
        assertEquals(emptyList<String>(), writes())
        assertFalse(kit.sheet)
        assertFalse(kit.adjust)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun aTapOnAReadOnlyRowSendsNothingAndOpensNoSheet() {
        start()
        walk("connect")
        tap("usbDebug")
        walk("system")
        tap("companion")
        assertEquals(emptyList<String>(), writes())
        assertFalse(kit.sheet)
        assertFalse(kit.adjust)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun eqCorrectionEqAndAboutKeepTheirPageAndSheet() {
        start()
        walk("effects")
        tap("eq")
        assertTrue(shell.nav.top is Page.Eq)
        rule.runOnIdle { shell.nav.pop() }
        settle(1000)
        tap("eqEar")
        assertTrue(shell.nav.top is Page.Eq)
        rule.runOnIdle { shell.nav.pop() }
        settle(1000)
        walk("system")
        tap("about")
        assertTrue(shell.sheet.shown)
    }
}
