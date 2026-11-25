package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LED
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class LedPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(board: String = "v1", faults: List<String> = emptyList(), minor: Int = Proto.minor, pages: List<Page> = listOf(Page.Home, Page.Settings)): SimControl {
        shell = Shell(Nav(pages))
        val c = SimControl(board, faults = faults, minor = minor)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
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

    private fun page() {
        kit.pivot("display")
        settle(1000)
        tap("led")
        settle(1000)
        assertEquals("premise: the LED row opens the page", Page.Led, shell.nav.top)
    }

    private fun finger(tag: String) {
        rule.onNodeWithTag(tag).performTouchInput {
            down(center)
            up()
        }
        settle(600)
    }

    private fun pick(word: String) {
        val i = rule.runOnIdle { shell.sheet.items.indexOf(word) }
        assertTrue("$word on ${shell.sheet.items}", i >= 0)
        finger("sheet.item.$i")
        settle(600)
    }

    private fun back() {
        Espresso.pressBack()
        settle(1000)
    }

    private fun sets(c: SimControl) = c.sent.count { it == "SET" }

    private fun value(c: SimControl, key: String) = c.device.settings.values[key]

    private fun rowSheet(title: String, items: List<String>, values: List<String>, focus: Int) {
        assertTrue("the $title row sheet is up", shell.sheet.shown)
        assertEquals(title, shell.sheet.title)
        assertEquals(items, shell.sheet.items)
        assertEquals(values, shell.sheet.itemValues)
        assertEquals(focus, shell.sheet.focus)
    }

    @Test
    fun settingsListsNoLedPivotAndKeepsTheLedRow() {
        start()
        assertFalse(kit.model.names.toString(), LED in kit.model.names)
        kit.pivot("display")
        assertTrue(kit.shown().any { it.key == "led" })
    }

    @Test
    fun theLedRowOpensThePageWithLevelFocusedAndTwelveRowsOnTheV1() {
        start()
        page()
        assertEquals(LED, kit.model.id.header)
        assertEquals(0, kit.model.pane(kit.model.pivot).focus.row)
        assertEquals(ROWS, kit.shown().map { it.key })
        assertEquals(listOf("level") + TITLES, kit.shown().map { it.title })
        assertEquals(V1_WORDS, kit.row("ledIdle").words)
        assertEquals(listOf("BY RATE") + V1_WORDS, kit.row("ledPhone").words)
        assertEquals("BLUE", kit.value("ledIdle"))
    }

    @Test
    fun theR1PageListsTheR1Words() {
        start("r1")
        page()
        assertEquals(ROWS, kit.shown().map { it.key })
        assertEquals(R1_WORDS, kit.row("ledIdle").words)
        assertEquals(listOf("BY RATE") + R1_WORDS, kit.row("ledUsbAudio").words)
    }

    @Test
    fun aBackReturnsToSettingsAndTheStackKeepsThePage() {
        start()
        page()
        back()
        assertEquals(Page.Settings, shell.nav.top)
        tap("led")
        settle(1000)
        assertEquals(Page.Led, shell.nav.top)
        rule.runOnIdle { shell.nav.reset(shell.nav.stack) }
        settle(1000)
        assertEquals(listOf(Page.Home, Page.Settings, Page.Led), shell.nav.stack)
        assertEquals(LED, kit.model.id.header)
    }

    @Test
    fun aStackSavedOnThePageOpensOnIt() {
        start(pages = listOf(Page.Home, Page.Settings, Page.Led))
        assertEquals(Page.Led, shell.nav.top)
        assertEquals(LED, kit.model.id.header)
        assertEquals(ROWS, kit.shown().map { it.key })
    }

    @Test
    fun levelMidIsASet() {
        val c = start()
        page()
        tap("led")
        assertTrue("premise: the level sheet is up", kit.sheet)
        assertEquals("level", kit.menu.title)
        val i = kit.menu.items.indexOfFirst { it.equals("mid", ignoreCase = true) }
        assertTrue(kit.menu.items.toString(), i >= 0)
        kit.tapItem(i)
        settle(1000)
        assertEquals(1, sets(c))
        assertEquals("mid", value(c, "led"))
    }

    @Test
    fun idlePicksAColorAndABrightnessAndBackKeepsTheItem() {
        val c = start()
        page()
        tap("ledIdle")
        rowSheet("idle", listOf("color", "brightness"), listOf("BLUE", "HIGH"), 0)
        pick("color")
        assertEquals("color", shell.sheet.title)
        assertEquals(V1_WORDS, shell.sheet.items)
        pick("DEEP BLUE")
        assertEquals("deepBlue", value(c, "ledIdle"))
        rowSheet("idle", listOf("color", "brightness"), listOf("DEEP BLUE", "HIGH"), 0)
        pick("color")
        back()
        rowSheet("idle", listOf("color", "brightness"), listOf("DEEP BLUE", "HIGH"), 0)
        assertEquals(1, sets(c))
        pick("brightness")
        assertEquals("brightness", shell.sheet.title)
        assertEquals(listOf("LOW", "MID", "HIGH"), shell.sheet.items)
        pick("LOW")
        assertEquals("low", value(c, "ledIdleLevel"))
        rowSheet("idle", listOf("color", "brightness"), listOf("DEEP BLUE", "LOW"), 1)
        assertEquals(2, sets(c))
    }

    @Test
    fun theLedPageDrawsNoSubWhenTheUnitSendsOne() {
        val c = start()
        rule.runOnIdle {
            val s = c.device.schema
            c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "led" || it.key == "ledIdle") it.copy(sub = SUB) else it }))
        }
        settle(600)
        kit.pivot("display")
        assertEquals("premise: Settings shows the LED row's sub", SUB, kit.row("led").sub)
        page()
        assertEquals(ROWS, kit.shown().map { it.key })
        assertTrue(kit.shown().toString(), kit.shown().all { it.sub == null })
    }

    @Test
    fun theStateRowDrawsAsEditedWhileItsSheetsAreOpen() {
        start()
        page()
        assertFalse("premise: the row reads plain", kit.look("ledIdle").edit)
        tap("ledIdle")
        assertTrue("under the row sheet", kit.look("ledIdle").edit)
        pick("color")
        assertTrue("under the color sheet", kit.look("ledIdle").edit)
        pick("DEEP BLUE")
        assertTrue("under the row sheet again", kit.look("ledIdle").edit)
        pick("brightness")
        back()
        assertTrue("back on the row sheet", kit.look("ledIdle").edit)
        back()
        assertFalse(shell.sheet.shown)
        assertFalse("plain once the row sheet closes", kit.look("ledIdle").edit)
        assertFalse(kit.look("ledUpTo48k").edit)
    }

    @Test
    fun aStateWithoutItsBrightnessRowListsColorAloneAndTheNextStatePairsByKey() {
        val c = start(faults = listOf("rows-off=ledIdleLevel"))
        page()
        tap("ledIdle")
        rowSheet("idle", listOf("color"), listOf("BLUE"), 0)
        back()
        assertFalse(shell.sheet.shown)
        tap("ledUpTo48k")
        rowSheet("up to 48k", listOf("color", "brightness"), listOf("YELLOW", "HIGH"), 0)
        pick("brightness")
        pick("MID")
        assertEquals("mid", value(c, "ledUpTo48kLevel"))
        assertEquals("high", value(c, "ledUpTo192kLevel"))
    }

    @Test
    fun aRefusedSetToastsTheStateLabel() {
        val c = start(faults = listOf("fail=SET:${Err.refused}:1"))
        page()
        tap("ledIdle")
        pick("color")
        pick("DEEP BLUE")
        assertEquals("idle" to "refused on the dap", shell.toast.artist to shell.toast.title)
        assertEquals("blue", value(c, "ledIdle"))
    }

    @Test
    fun aMinor21UnitOpensThePlainLedSheetAndNoPage() {
        start(minor = 21)
        kit.pivot("display")
        settle(1000)
        tap("led")
        assertEquals(Page.Settings, shell.nav.top)
        assertTrue("the plain sheet is up", kit.sheet)
        assertEquals("led", kit.menu.title)
    }

    @Test
    fun theLedRowWithNoLedRowsListedOpensThePlainSheet() {
        start(faults = listOf("rows-off=" + ROWS.drop(1).flatMap { listOf(it, it + "Level") }.joinToString("+")))
        kit.pivot("display")
        settle(1000)
        tap("led")
        assertEquals(Page.Settings, shell.nav.top)
        assertTrue("the plain sheet is up", kit.sheet)
    }

    @Test
    fun aRowWhosePageNamesAPivotWithNoPhonePageOpensItsPlainSheet() {
        start(faults = listOf("row-page=led:screens"))
        assertTrue(kit.model.names.toString(), "screens" in kit.model.names)
        assertFalse(kit.model.names.toString(), LED in kit.model.names)
        kit.pivot("display")
        settle(1000)
        tap("led")
        assertEquals(Page.Settings, shell.nav.top)
        assertTrue("the plain sheet is up", kit.sheet)
        assertEquals("led", kit.menu.title)
    }

    @Test
    fun anUnlinkTakesThePageOff() {
        val c = start()
        page()
        rule.runOnIdle { c.unlink() }
        settle(1000)
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack)
    }

    @Test
    fun anUnlinkWithAStateSheetOpenTakesThePageAndTheSheetOff() {
        val c = start()
        page()
        tap("ledIdle")
        pick("color")
        assertTrue("premise: the color sheet is up", shell.sheet.shown)
        rule.runOnIdle { c.unlink() }
        settle(1000)
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack)
        assertFalse(shell.sheet.shown)
        assertEquals(0, sets(c))
    }

    private companion object {
        val ROWS = listOf("led", "ledIdle", "ledUpTo48k", "ledUpTo192k", "ledHigher", "ledDsd", "ledSbc", "ledAacAptx", "ledLdac", "ledPhone", "ledUsbAudio", "ledCharging")
        val TITLES = listOf("IDLE", "UP TO 48K", "UP TO 192K", "HIGHER", "DSD", "SBC", "AAC AND APTX", "LDAC", "PHONE STREAM", "USB AUDIO", "CHARGING")
        val V1_WORDS = listOf("BLUE", "DEEP BLUE", "YELLOW", "SEA BLUE", "ORANGE", "GREEN", "MAGENTA", "RED PULSE", "WHITE", "OFF")
        val R1_WORDS = listOf("BLUE", "RED", "MAGENTA", "RED PULSE", "OFF")
        const val SUB = "the unit's led sub"
    }
}
