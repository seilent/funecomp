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
import org.junit.Assert.assertFalse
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
class SaverRowsTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private lateinit var c: SimControl

    private fun start() {
        shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
        c = SimControl("v1")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private val kit = KitSettings(rule) { shell }

    private fun tap(key: String) {
        kit.tap(key)
        settle(600)
    }

    private fun pick(word: String) {
        kit.pick(word)
        settle(600)
    }

    private fun shows(key: String, text: String) = assertEquals(key, text, kit.value(key).uppercase())

    private fun screens() = c.device.schema.rows.filter { it.pivot == "screens" }.map { it.key }

    @Test
    fun saverOffKeepsLockscreenAndSaverBlur() {
        start()
        kit.pivot("screens")
        settle(1000)
        shows("saverMode", "ON")
        shows("screenLock", "OFF")
        shows("saverBlur", "OFF")
        assertTrue(kit.shown().none { it.key == "saverLyricsScene" })
        val before = screens()
        tap("saverMode")
        assertEquals("saver", kit.menu.title)
        assertEquals(listOf("OFF", "ON", "CHARGE"), kit.menu.items)
        assertEquals(1, kit.menu.focus.row)
        pick("OFF")
        assertFalse(kit.sheet)
        c.tick()
        settle(1000)
        assertEquals("off", c.device.settings.values["saverMode"])
        assertEquals("0", c.device.settings.values["saverSeconds"])
        shows("saverMode", "OFF")
        assertEquals(before, screens())
        assertTrue(kit.shown().none { it.key == "saverDelay" })
        assertTrue(kit.shown().none { it.key == "saverLyrics" })
        assertTrue(kit.shown().none { it.key == "saverDrift" })
        tap("saverMode")
        assertEquals(0, kit.menu.focus.row)
        pick("ON")
        c.tick()
        settle(1000)
        assertEquals("on", c.device.settings.values["saverMode"])
        assertEquals("10", c.device.settings.values["saverSeconds"])
        assertTrue(c.failed.isEmpty())
    }

    @Test
    fun lockscreenAndSaverBlurSheets() {
        start()
        kit.pivot("screens")
        settle(1000)
        tap("screenLock")
        assertEquals("lockscreen", kit.menu.title)
        assertEquals(listOf("OFF", "ON"), kit.menu.items)
        assertEquals(0, kit.menu.focus.row)
        pick("ON")
        c.tick()
        settle(1000)
        assertEquals("on", c.device.settings.values["screenLock"])
        shows("screenLock", "ON")
        tap("saverBlur")
        assertEquals("saver blur", kit.menu.title)
        assertEquals(listOf("OFF", "ON"), kit.menu.items)
        assertEquals(0, kit.menu.focus.row)
        pick("ON")
        c.tick()
        settle(1000)
        assertEquals("on", c.device.settings.values["saverBlur"])
        shows("saverBlur", "ON")
        assertTrue(c.failed.isEmpty())
    }

    @Test
    fun screenOffAfterListsTenAndThirtySeconds() {
        start()
        kit.pivot("power")
        settle(1000)
        shows("screenOffSeconds", "5 MIN")
        tap("screenOffSeconds")
        assertEquals("screen off after", kit.menu.title)
        assertEquals(listOf("30 MIN", "10 MIN", "5 MIN", "2 MIN", "1 MIN", "30 S", "10 S", "OFF"), kit.menu.items)
        assertEquals(2, kit.menu.focus.row)
        pick("10 S")
        assertEquals("10", c.device.settings.values["screenOffSeconds"])
        shows("screenOffSeconds", "10 S")
        tap("screenOffSeconds")
        pick("30 S")
        assertEquals("30", c.device.settings.values["screenOffSeconds"])
        shows("screenOffSeconds", "30 S")
        assertTrue(c.failed.isEmpty())
    }
}
