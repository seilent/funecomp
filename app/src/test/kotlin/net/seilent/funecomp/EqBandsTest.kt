package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.Band
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import net.seilent.funekit.screens.eq.EqKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class EqBandsTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var c: SimControl
    private lateinit var shell: Shell
    private val kit = KitEq(rule) { shell }

    private fun band(i: Int) = Band(Enums.BandType.lowShelf, -1, 100_000 + 1000 * i, -10 * i, 70)

    private fun start(n: Int, pages: List<Page> = listOf(Page.Home, Page.Settings, Page.Eq(HEADPHONES_PIVOT)), prep: (SimControl) -> Unit = { it.eqSet(HP, ints = Profile(-20, (0 until n).map { i -> band(i) })) }): SimControl {
        c = SimControl("v1")
        prep(c)
        rule.mainClock.autoAdvance = false
        shell = Shell(Nav(pages))
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
        }
        settle(1000)
        c.eqSets.clear()
        return c
    }

    private fun settle(ms: Long = 500) = kit.settle(ms)

    private fun enter(text: String) {
        rule.onNodeWithTag("entry").performTextClearance()
        rule.onNodeWithTag("entry").performTextInput(text)
        rule.onNodeWithTag("entry").performImeAction()
        settle()
    }

    private fun sent(c: SimControl) = Profile.from(c.eqSets.last().node(Tags.EqSet.ints)!!).bands

    private fun key(kind: EqKind, band: Int = -1, slot: String = HP) = eqKey(slot, kind, band)

    private fun numberEntry(slot: String = HP) {
        kit.tap(key(EqKind.Band, 0, slot))
        settle()
        assertEquals("premise: the band sheet is up", "1", kit.fields?.title)
        kit.pick(GAIN)
        settle()
        assertNotNull("premise: the gain hud is up", kit.hud)
        kit.holdNumber()
        settle()
        assertTrue("premise: the number hold opens the entry", shell.sheet.shown)
        assertEquals("premise: the entry is the gain's", "gain", shell.sheet.title)
    }

    private fun backAtTheField() {
        assertFalse("the entry is gone", shell.sheet.shown)
        assertEquals("the band sheet is back", "1", kit.fields?.title)
        assertTrue("the band sheet shows", kit.sheet)
        assertEquals("at the field", GAIN, kit.menu.focus.row)
        assertEquals("the field is live", GAIN, kit.fields?.field())
        assertEquals("with the hud", "band 1", kit.hud?.line1)
    }

    @Test
    fun aOneBandEditSendsOneBand() {
        val c = start(1)
        assertEquals("1", kit.title(key(EqKind.Band, 0)))
        assertFalse(kit.has(key(EqKind.Band, 1)))
        kit.tap(key(EqKind.Band, 0))
        settle()
        assertEquals("the band row opens its sheet", "1", kit.fields?.title)
        kit.holdItem(GAIN)
        settle()
        enter("2")
        assertEquals(listOf(band(0).copy(gain10 = 20)), sent(c))
        assertEquals("the sheet returns", "1", kit.fields?.title)
        assertTrue(kit.sheet)
        assertEquals("at gain", GAIN, kit.menu.focus.row)
    }

    @Test
    fun addBandSendsOneMoreAndOpensTheNewBand() {
        val c = start(1)
        assertFalse(kit.has(key(EqKind.RemoveBand)))
        kit.tap(key(EqKind.AddBand))
        settle()
        assertEquals(listOf(band(0), Band(Enums.BandType.peak, 34, 1_000_000, 0, 140)), sent(c))
        assertEquals("the new band's sheet opens", "2", kit.fields?.title)
        assertTrue(kit.has(key(EqKind.RemoveBand)))
    }

    @Test
    fun removeBandDropsTheLastAndLeavesAtOneBand() {
        val c = start(2)
        assertTrue(kit.has(key(EqKind.RemoveBand)))
        assertEquals("2", kit.value(key(EqKind.RemoveBand)))
        kit.tap(key(EqKind.RemoveBand))
        settle()
        assertEquals(listOf(band(0)), sent(c))
        assertFalse(kit.has(key(EqKind.RemoveBand)))
        assertTrue(kit.has(key(EqKind.AddBand)))
    }

    @Test
    fun addBandLeavesAtTenBands() {
        start(9)
        assertTrue(kit.has(key(EqKind.AddBand)))
        kit.tap(key(EqKind.AddBand))
        settle()
        assertFalse(kit.has(key(EqKind.AddBand)))
        assertTrue(kit.has(key(EqKind.Band, 9)))
        assertEquals("the tenth band's sheet opens", "10", kit.fields?.title)
    }

    @Test
    fun aTypedNumberEntryBringsTheBandSheetBackAtTheFieldWithTheHud() {
        val c = start(1)
        numberEntry()
        enter("2")
        assertEquals(listOf(band(0).copy(gain10 = 20)), sent(c))
        backAtTheField()
    }

    @Test
    fun aBackFromTheNumberEntryBringsTheBandSheetBackAtTheFieldWithTheHud() {
        val c = start(1)
        numberEntry()
        Espresso.pressBack()
        settle()
        assertTrue("a back sends nothing", c.eqSets.isEmpty())
        backAtTheField()
    }

    @Test
    fun aScrimTapOnTheNumberEntryBringsTheBandSheetBackAtTheFieldWithTheHud() {
        val c = start(1)
        numberEntry()
        rule.runOnIdle { shell.sheet.scrim() }
        settle()
        assertTrue("a scrim tap sends nothing", c.eqSets.isEmpty())
        backAtTheField()
    }

    @Test
    fun theStacksClearOfTheNumberEntryBringsTheBandSheetBackAtTheFieldWithTheHud() {
        val c = start(1)
        numberEntry()
        rule.runOnIdle { shell.nav.reset(shell.nav.stack) }
        settle()
        assertTrue("the clear sends nothing", c.eqSets.isEmpty())
        backAtTheField()
    }

    @Test
    fun aNewTargetClosesTheNumberEntryAndEndsTheRunWithNoSheet() {
        val c = start(1, listOf(Page.Home, Page.Settings, Page.Eq(BLUETOOTH_PIVOT, EqStage.CORRECTION))) {
            it.eqSet(EqSlots.EAR_BLUETOOTH, ints = Profile(-20, listOf(band(0))))
            it.eqHeadset(HEADSET)
        }
        numberEntry(EqSlots.EAR_BLUETOOTH)
        c.eqHeadset(OTHER)
        settle()
        assertFalse("the new target closes the entry", shell.sheet.shown)
        assertNull("the run ends", kit.fields)
        assertNull("no sheet comes back", shell.nav.pages.overlay)
        assertTrue("nothing is sent", c.eqSets.isEmpty())
    }

    @Test
    fun aRefusedGainKeepsTheDraftAndToastsTheTitle() {
        val c = start(1)
        numberEntry()
        enter("99")
        assertEquals("gain" to "-24 to +12 db", shell.toast.artist to shell.toast.title)
        assertTrue("the entry stays", shell.sheet.shown)
        rule.onNodeWithTag("entry").assert(hasText("99"))
        assertTrue("nothing is sent", c.eqSets.isEmpty())
    }

    @Test
    fun aRefusedKeyKeepsTheTextAndTheCursor() {
        val c = start(1)
        kit.tap(key(EqKind.Band, 0))
        settle()
        kit.holdItem(GAIN)
        settle()
        val entry = rule.onNodeWithTag("entry")
        val before = entry.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertEquals("premise: the gain entry starts at 0.0", "0.0", before)
        entry.performTextInputSelection(TextRange(1))
        settle()
        entry.performTextInput("a")
        settle()
        val after = entry.fetchSemanticsNode().config
        assertEquals("the text stays", before, after[SemanticsProperties.EditableText].text)
        assertEquals("the cursor stays", TextRange(1), after[SemanticsProperties.TextSelectionRange])
        assertTrue("nothing is sent", c.eqSets.isEmpty())
    }

    @Test
    fun aStopLeavesAnEqFieldRunOpen() {
        val app = RuntimeEnvironment.getApplication()
        val built = Built()
        val sim = Sim(Options(Board.of("v1"), Faults(emptyList())), Library.synthetic())
        scrobblesOff(app)
        try {
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
            shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
            MediaLink.controls(app, false)
            Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
            Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
            app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
            val spec = "tcp:127.0.0.1:${sim.listen(0)}"
            app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, spec).commit()
            built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, spec)).create().startCommand(0, 1))
            waitFor { Remote.phase == Phase.LIVE }
            val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create().start().resume().visible()
            val main = a.get()
            waitFor { !main.shell.gated }
            main.control.eqSet(HP, key = CUSTOM)
            waitFor { Remote.device.eq[HP]?.key == CUSTOM }
            rule.runOnIdle { main.shell.nav.reset(listOf(Page.Home, Page.Settings, Page.Eq(HEADPHONES_PIVOT))) }
            val eq = KitEq(rule) { main.shell }
            waitFor { main.shell.nav.top is Page.Eq && !main.shell.nav.pages.moving }
            waitFor { eq.has(key(EqKind.Band, 0)) }
            eq.tap(key(EqKind.Band, 0))
            waitFor { eq.fields != null && !main.shell.nav.pages.moving }
            assertEquals("premise: the band field run is open", "1", eq.fields?.title)
            a.pause().stop()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull("the stop leaves the band field run open", main.shell.host?.fieldSheet)
        } finally {
            built.destroy()
            Remote.stop()
            sim.stop()
            scrobblesReset()
        }
    }

    private fun waitFor(ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MS))
            rule.waitForIdle()
            Thread.sleep(STEP_MS)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private companion object {
        const val HP = EqSlots.HEADPHONES
        const val GAIN = 2
        const val CUSTOM = "custom"
        const val HEADSET = "WH-1000XM4"
        const val OTHER = "Other"
        const val STEP_MS = 20L
    }
}
