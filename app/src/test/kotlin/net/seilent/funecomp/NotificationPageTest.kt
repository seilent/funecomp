package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.BELOW_LEVEL
import net.seilent.funecomp.ui.LEVEL_KEY
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.NOTIFICATION
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class NotificationPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(pages: List<Page>): SimControl {
        val c = SimControl("v1")
        shell = Shell(Nav(pages))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle(1000)
        return c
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

    private fun tap(key: String) {
        rule.mainClock.autoAdvance = true
        kit.show(key)
        rule.mainClock.autoAdvance = false
        kit.tap(key)
        settle(600)
    }

    @Test
    fun theConnectionRowOpensTheNotificationPageAndAChoiceReListsItsRows() {
        val c = start(listOf(Page.Home, Page.Connection))
        rule.onNodeWithTag("conn.notification").performClick()
        settle(1000)
        assertEquals(Page.Notification, shell.nav.top)
        assertEquals(NOTIFICATION, kit.model.id.header)
        assertEquals(listOf(LinkNotice.BATTERY, LEVEL_KEY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
        tap(LinkNotice.BATTERY)
        assertTrue(kit.sheet)
        assertEquals("dap battery", kit.menu.title)
        assertEquals(listOf(LinkNotice.ALWAYS, "below level", LinkNotice.OFF), kit.menu.items.map { it.lowercase() })
        kit.pick(0)
        settle(600)
        assertEquals(LinkNotice.ALWAYS, c.notifyBatteryValue)
        assertEquals(listOf(LinkNotice.BATTERY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
    }

    @Test
    fun theLevelSheetListsFiveToFiftyAndAPickedLevelStaysAcrossAlways() {
        val c = start(listOf(Page.Home, Page.Connection, Page.Notification))
        assertEquals(Page.Notification, shell.nav.top)
        tap(LEVEL_KEY)
        assertTrue(kit.sheet)
        assertEquals("level", kit.menu.title)
        assertEquals((5..50 step 5).map { "$it%" }, kit.menu.items)
        assertEquals(listOf(2, 2), listOf(kit.menu.mark, kit.menu.focus.row))
        kit.pick("40%")
        settle(600)
        assertFalse(kit.sheet)
        assertEquals(40, c.notifyLevelValue)
        assertEquals("40%", kit.value(LEVEL_KEY))
        tap(LinkNotice.BATTERY)
        assertEquals("dap battery", kit.menu.title)
        kit.pick(LinkNotice.ALWAYS)
        settle(600)
        assertEquals(listOf(LinkNotice.BATTERY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
        tap(LinkNotice.BATTERY)
        assertEquals("dap battery", kit.menu.title)
        kit.pick(BELOW_LEVEL)
        settle(600)
        assertEquals(LinkNotice.BELOW, c.notifyBatteryValue)
        assertEquals(40, c.notifyLevelValue)
        assertEquals("40%", kit.value(LEVEL_KEY))
    }
}
