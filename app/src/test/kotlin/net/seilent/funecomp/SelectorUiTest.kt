package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.px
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class SelectorUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val shell = Shell(Nav(listOf(Page.Home, Page.Settings)))

    private val kit = KitSettings(rule, { rule.onNodeWithTag("frame").fetchSemanticsNode().positionInRoot }, { rule.mainClock.currentTime }) { shell }

    private var role = Enums.BtRole.receiver

    private var link by mutableStateOf(LinkView(Phase.LIVE))

    private fun start(board: String = "ap80", to: String? = null): SimControl = startAt(411, 960, board, to)

    private fun startAt(w: Int, h: Int, board: String = "ap80", to: String? = null): SimControl = startAt(w.dp, h.dp, board, to)

    private fun startAt(w: Dp, h: Dp, board: String = "ap80", to: String? = null): SimControl {
        val c = SimControl(board, btRole = role)
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(w, h).testTag("frame")) { App(c.device, link, c, shell) }
        }
        settle(1000)
        to?.let {
            kit.pivot(it)
            settle(1000)
        }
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

    private fun pick(word: String) {
        kit.pick(word)
        settle(600)
    }

    private fun close() {
        rule.runOnIdle { shell.nav.pages.close() }
        settle(600)
    }

    private fun shows(key: String, text: String) {
        assertEquals(text, kit.value(key).uppercase())
    }

    private fun writes(c: SimControl) = c.sent.filter { it == "SET" || it == "DRAFT" }

    private fun sets(c: SimControl) = c.sent.count { it == "SET" }

    private fun drafts(c: SimControl) = c.sent.count { it == "DRAFT" }

    private fun contentTop() = px(kit.scale.board.page_contentTop, kit.scale.ppu)

    private fun gutter() = px(Tok.gutter, kit.scale.ppu)

    private fun index(key: String) = kit.model.let { m -> m.rows(m.pivot).indexOfFirst { it.key == key } }

    private fun height(key: String) = kit.model.let { m -> m.heights(m.pivot)[index(key)] }

    private fun top(key: String): Float = kit.model.let { m -> (contentTop() + m.tops(m.pivot)[index(key)] - m.pane(m.pivot).px).toFloat() }

    private fun scrolledTo(key: String): Float {
        rule.mainClock.autoAdvance = true
        kit.show(key)
        rule.mainClock.autoAdvance = false
        settle(300)
        return top(key)
    }

    private fun clearsThePanel(key: String) {
        val bottom = top(key) + height(key)
        val panel = kit.menu.panelTop
        assertTrue("$bottom $panel ${gutter()}", bottom <= panel - gutter())
    }

    @Test
    fun volumeStepPickAp80() = volumeStepPick("ap80")

    @Test
    fun volumeStepPickV1() = volumeStepPick("v1")

    private fun volumeStepPick(board: String) {
        val c = start(board)
        tap("volumeStep")
        assertTrue(kit.sheet)
        assertEquals("volume step", kit.menu.title)
        assertEquals(listOf("10%", "5%", "2%"), kit.menu.items)
        assertEquals(1, kit.menu.focus.row)
        assertEquals(emptyList<String>(), writes(c))
        pick("10%")
        assertFalse(kit.sheet)
        assertEquals(listOf("SET"), writes(c))
        assertEquals("10", c.device.settings.values["volumeStep"])
        shows("volumeStep", "10%")
    }

    @Test
    fun theLastValueRowScrollsPastTheEndAndBack() {
        val c = startAt(411, 640, "ap80", "screens")
        assertEquals("premise: the last row of the screens pivot", "lyricsStyle", kit.model.let { m -> m.rows(m.pivot).last().key })
        val before = scrolledTo("lyricsStyle")
        kit.tap("lyricsStyle")
        settle(600)
        assertTrue(kit.sheet)
        val sheet = checkNotNull(shell.nav.pages.overlay)
        assertTrue("premise: the sheet opened on the stack clock, ${sheet.start} against ${shell.nav.pages.clock}", sheet.start <= shell.nav.pages.clock)
        assertTrue(top("lyricsStyle") < before)
        clearsThePanel("lyricsStyle")
        val open = top("lyricsStyle")
        rule.runOnIdle { shell.nav.pages.close() }
        settle(Tok.motion_scroll.toLong() / 2)
        val half = top("lyricsStyle")
        assertTrue("$open $half $before", half - open > (before - open) / 2)
        settle(Tok.motion_scroll.toLong())
        assertEquals(before, top("lyricsStyle"), 1.5f)
        assertNotNull(shell.nav.pages.overlay)
        settle(1000)
        assertEquals(before, top("lyricsStyle"), 1.5f)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aRowTapAndARowsDragPassTheFrameTouch() {
        startAt(411, 480, "ap80", "screens")
        scrolledTo("navBar")
        assertFalse(shell.nav.pages.moving)
        assertNull(shell.nav.pages.overlay)
        assertFalse(kit.sheet)
        assertEquals(Page.Settings, shell.nav.top)
        kit.tap("navBar")
        settle(600)
        assertTrue(kit.sheet)
        close()
        settle(400)
        val m = kit.model
        val end = m.pane(m.pivot).px
        assertTrue(end > 0)
        val x = (kit.scale.left + kit.scale.widthPx / 2).toFloat()
        val y = (contentTop() + height("navBar")).toFloat()
        rule.mainClock.autoAdvance = true
        rule.onRoot().performTouchInput { swipe(Offset(x, y), Offset(x, y + 4 * height("navBar"))) }
        rule.mainClock.autoAdvance = false
        settle(1000)
        assertTrue("${m.pane(m.pivot).px} $end", m.pane(m.pivot).px < end)
    }

    private fun rowClearsTheGutterAt(w: Dp, h: Dp) {
        startAt(w, h, "ap80", "library")
        scrolledTo("resume")
        kit.tap("resume")
        settle(600)
        assertTrue(kit.sheet)
        clearsThePanel("resume")
    }

    private fun rowStaysInPlaceAt(w: Dp, h: Dp) {
        startAt(w, h, "ap80", "library")
        val before = scrolledTo("resume")
        kit.tap("resume")
        settle(600)
        assertTrue(kit.sheet)
        val room = kit.menu.panelTop - gutter() - contentTop()
        assertTrue("$room", room < height("resume"))
        assertEquals(before, top("resume"), 1.5f)
    }

    @Test
    @Config(qualifiers = "w362dp-h602dp-420dpi")
    fun aNarrowBoxRowClearsTheGutterInWholePixels() = rowClearsTheGutterAt((948 / 2.625f).dp, (1580 / 2.625f).dp)

    @Test
    @Config(qualifiers = "w362dp-h400dp-420dpi")
    fun aShortNarrowBoxSheetTallerThanTheRoomLeavesTheRowInPlace() = rowStaysInPlaceAt((948 / 2.625f).dp, (1048 / 2.625f).dp)

    @Test
    @Config(qualifiers = "w474dp-h420dp-420dpi")
    fun theCoverScreenSheetTallerThanTheRoomLeavesTheRowInPlace() = rowStaysInPlaceAt(COVER_W.dp, COVER_H.dp)

    @Test
    @Config(qualifiers = "w362dp-h400dp-420dpi")
    fun aShortWideSheetTallerThanTheRoomLeavesTheRowInPlace() = rowStaysInPlaceAt(361.dp, 343.dp)

    @Test
    fun aLandscapeSheetTallerThanTheRoomLeavesTheLastRowInPlace() {
        startAt(960, 411, "ap80", "library")
        val before = scrolledTo("resume")
        kit.tap("resume")
        settle(600)
        assertTrue(kit.sheet)
        assertEquals(before, top("resume"), 1.5f)
    }

    @Test
    fun aValueSheetScrollsItsRowAboveThePanel() {
        val c = startAt(411, 640, "ap80", "screens")
        val before = top("artistPhoto")
        tap("artistPhoto")
        assertTrue(kit.sheet)
        assertTrue(top("artistPhoto") < before)
        clearsThePanel("artistPhoto")
        assertTrue(top("artistPhoto") >= contentTop())
        close()
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun pickOfTheLiveValueSendsNothing() {
        val c = start()
        tap("volumeStep")
        pick("5%")
        assertEquals(emptyList<String>(), writes(c))
        shows("volumeStep", "5%")
    }

    @Test
    fun scrimAndBackSendNothing() {
        val c = start()
        tap("volumeStep")
        rule.onRoot().performTouchInput { click(topCenter.copy(y = top + 10f)) }
        settle(600)
        assertFalse(kit.sheet)
        tap("volumeStep")
        assertTrue(kit.sheet)
        Espresso.pressBack()
        settle(600)
        assertFalse(kit.sheet)
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack.toList())
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun backClosesTheOpenSheetFirstAndTheNextBackPopsThePage() {
        start()
        tap("volumeStep")
        assertTrue(kit.sheet)
        assertNotNull(shell.nav.pages.overlay)
        Espresso.pressBack()
        settle(600)
        assertFalse(kit.sheet)
        assertNull(shell.nav.pages.overlay)
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack.toList())
        Espresso.pressBack()
        settle(1000)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
    }

    @Test
    fun aLocalChangeWhileOpenIsReadAtPick() {
        val c = start()
        tap("volumeStep")
        assertEquals(1, kit.menu.focus.row)
        c.set("volumeStep", "10")
        settle(300)
        assertTrue(kit.sheet)
        pick("5%")
        assertEquals(2, sets(c))
        assertEquals("5", c.device.settings.values["volumeStep"])
        tap("volumeStep")
        c.set("volumeStep", "2")
        settle(300)
        pick("2%")
        assertEquals(3, sets(c))
    }

    @Test
    fun usbModePickSendsOneDraft() {
        val c = start("ap80", "connect")
        tap("usbMode")
        assertEquals(listOf("PROMPT", "STORAGE", "DOCK", "AUDIO"), kit.menu.items)
        assertEquals(0, kit.menu.focus.row)
        pick("DOCK")
        assertEquals(listOf("DRAFT"), writes(c))
        assertEquals("dock", c.device.settings.values["usbMode"])
        tap("usbMode")
        assertEquals(2, kit.menu.focus.row)
        pick("DOCK")
        assertEquals(1, drafts(c))
        shows("usbMode", "DOCK")
    }

    @Test
    fun codecPickIsADraftOnTheBluetoothPivotAp80() = codecPick("ap80")

    @Test
    fun codecPickIsADraftOnTheBluetoothPivotV1() = codecPick("v1")

    private fun codecPick(board: String) {
        val c = start(board, "bluetooth")
        tap("btCodec")
        assertEquals("codec", kit.menu.title)
        assertEquals(listOf("AUTO", "APTX", "AAC", "SBC"), kit.menu.items)
        pick("AAC")
        assertEquals(listOf("DRAFT"), writes(c))
        assertEquals(Enums.BtRole.receiver, c.draftBodies.single().int(Tags.Draft.role))
        assertEquals("aac", c.device.settings.values["btCodec"])
    }

    @Test
    fun theHeadphonesCodecPickIsADraftWithItsRole() {
        role = Enums.BtRole.headphones
        val c = start("v1", "bluetooth")
        tap("btCodecHeadphones")
        assertEquals("codec", kit.menu.title)
        assertEquals(listOf("AUTO", "LDAC", "APTX", "AAC", "SBC"), kit.menu.items)
        pick("LDAC")
        assertEquals(listOf("DRAFT"), writes(c))
        assertEquals(Enums.BtRole.headphones, c.draftBodies.single().int(Tags.Draft.role))
        assertEquals("ldac", c.device.settings.values["btCodecHeadphones"])
        shows("btCodecHeadphones", "LDAC")
    }

    @Test
    fun aToggleTapOpensTheOffOnSheet() {
        val c = start("ap80", "screens")
        assertEquals("on", c.device.settings.values["quickplay"])
        tap("quickplay")
        assertTrue(kit.sheet)
        assertEquals("quickplay", kit.menu.title)
        assertEquals(listOf("OFF", "ON"), kit.menu.items)
        assertEquals(1, kit.menu.focus.row)
        assertEquals(emptyList<String>(), writes(c))
        assertEquals("on", c.device.settings.values["quickplay"])
        close()
        assertEquals(emptyList<String>(), writes(c))
        tap("quickplay")
        pick("ON")
        assertEquals(emptyList<String>(), writes(c))
        tap("quickplay")
        pick("OFF")
        assertEquals(listOf("SET"), writes(c))
        assertEquals("off", c.device.settings.values["quickplay"])
        shows("quickplay", "OFF")
    }

    @Test
    fun aReadOnlyToggleDoesNothing() {
        val c = start("ap80", "system")
        tap("companion")
        assertFalse(kit.sheet)
        assertFalse(shell.sheet.shown)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun balanceStepsAndBackReverts() {
        val c = start()
        tap("balance")
        assertFalse(kit.sheet)
        assertTrue(kit.adjust)
        kit.step(0, false)
        settle(300)
        assertEquals("1", c.device.settings.values["balance"])
        Espresso.pressBack()
        settle(600)
        assertFalse(kit.adjust)
        assertEquals("0", c.device.settings.values["balance"])
        assertEquals(2, sets(c))
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack.toList())
    }

    @Test
    fun theAdjustExitKeepsTheBalanceStep() {
        val c = start()
        tap("balance")
        kit.step(0, false)
        settle(300)
        kit.exitAdjust()
        settle(600)
        assertFalse(kit.adjust)
        assertEquals(1, sets(c))
        assertEquals("1", c.device.settings.values["balance"])
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack.toList())
    }

    @Test
    fun aSchemaWithoutTheRowClosesItsSelector() {
        val c = start()
        tap("volumeStep")
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.filter { it.key != "volumeStep" }))
        settle(600)
        assertFalse(kit.sheet)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aSchemaTurningAToggleReadOnlyClosesItsSheet() {
        val c = start("ap80", "screens")
        tap("quickplay")
        assertTrue(kit.sheet)
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "quickplay") it.copy(flags = listOf(Enums.RowFlag.readOnly)) else it }))
        settle(600)
        assertFalse(kit.sheet)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aSchemaWithOtherValuesKeepsItsSelector() {
        val c = start()
        tap("volumeStep")
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "volumeStep") it.copy(values = listOf("1", "5", "10"), words = listOf("1%", "5%", "10%")) else it }))
        settle(600)
        assertTrue(kit.sheet)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aSchemaWithOtherWordsKeepsItsSelector() {
        val c = start()
        tap("volumeStep")
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "volumeStep") it.copy(words = listOf("2 %", "5 %", "10 %")) else it }))
        settle(600)
        assertTrue(kit.sheet)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aSchemaWithOtherFlagsClosesItsSelector() {
        val c = start()
        tap("volumeStep")
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "volumeStep") it.copy(flags = listOf(Enums.RowFlag.readOnly)) else it }))
        settle(600)
        assertFalse(kit.sheet)
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    @Config(qualifiers = "w474dp-h420dp-420dpi")
    fun aFocusedItemBelowManyInfoLinesShowsOnOpen() {
        val c = SimControl("ap80")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(COVER_W.dp, COVER_H.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
        }
        settle(1000)
        shell.sheet.open("confirm", listOf("apply", "cancel"), info = (1..12).map { "line $it" }) {}
        settle(600)
        rule.onNodeWithTag("sheet.item.0").assertIsDisplayed()
    }

    @Test
    fun aPromptDueUnderTheSelectorWaitsAndOpensOnceItCloses() {
        val c = start()
        tap("volumeStep")
        assertTrue(kit.sheet)
        link = LinkView(Phase.LIVE, askBattery = true)
        settle(600)
        assertTrue(kit.sheet)
        assertFalse(shell.sheet.shown)
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.filter { it.key != "volumeStep" }))
        settle(600)
        assertFalse(kit.sheet)
        assertTrue(shell.sheet.shown)
        assertSame(shell.sheet.kit, shell.nav.pages.overlay)
        assertEquals("background", shell.sheet.title)
        assertEquals(0, c.laters)
    }

    @Test
    fun anUnchangedSchemaKeepsTheSelector() {
        val c = start()
        tap("volumeStep")
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "volumeStep") it.copy(label = "STEP") else it }, rev = (s.rev ?: 0) + 1))
        settle(600)
        assertTrue(kit.sheet)
        pick("10%")
        assertEquals(listOf("SET"), writes(c))
    }
}
