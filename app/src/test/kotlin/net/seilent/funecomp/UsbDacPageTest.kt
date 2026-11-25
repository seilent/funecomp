package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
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
class UsbDacPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(board: String = "v1", faults: List<String> = emptyList(), minor: Int = Proto.minor): SimControl {
        shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
        val c = SimControl(board, faults = faults, minor = minor)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
        }
        settle(1000)
        kit.pivot("connect")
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

    private fun pick(i: Int) {
        assertTrue("premise: a kit sheet is open", kit.sheet)
        kit.tapItem(i)
        settle(1000)
        assertFalse("the item tap closes the sheet", kit.sheet)
    }

    private fun audio() {
        tap("usbMode")
        assertEquals("usb mode", kit.menu.title)
        pick(AUDIO)
    }

    private fun back() {
        Espresso.pressBack()
        settle(1000)
    }

    private fun drafts(c: SimControl) = c.draftBodies.count { it.int(Tags.Draft.kind) == Enums.DraftKind.usbMode }

    private fun mode(c: SimControl, v: String) {
        rule.runOnIdle { c.draft(Enums.DraftKind.usbMode, value = v) }
        settle(1000)
    }

    private fun confirm(c: SimControl, accept: Boolean) {
        rule.runOnIdle { c.usbConfirm(accept) }
        settle(1000)
    }

    private fun enter(c: SimControl, v: String) {
        rule.runOnIdle { c.usbEnter(v) }
        settle(1000)
    }

    private fun toast() = shell.toast.artist to shell.toast.title

    @Test
    fun theTwoUsbDacRowsLeaveConnect() {
        start()
        val keys = kit.shown().map { it.key }
        assertTrue(keys.toString(), "usbMode" in keys)
        assertTrue(keys.toString(), keys.none { it == "usbFeedback" || it == "usbOutput" })
    }

    @Test
    fun anAudioPickOpensThePageOnceTheUnitReadsAudio() {
        val c = start()
        audio()
        assertEquals(1, drafts(c))
        assertEquals("audio", c.device.settings.values["usbMode"])
        assertEquals(Page.UsbDac, shell.nav.top)
        assertEquals(listOf("outputGain", "usbFeedback", "usbOutput"), kit.shown().map { it.key })
        assertEquals(listOf("gain", "usb dac feedback", "output"), kit.shown().map { it.title })
    }

    @Test
    fun feedbackOffIsASet() {
        val c = start()
        audio()
        tap("usbFeedback")
        pick(0)
        assertEquals(1, c.sent.count { it == "SET" })
        assertEquals("off", c.device.settings.values["usbFeedback"])
    }

    @Test
    fun outputWithNoHeadsetListsJackOnly() {
        start()
        audio()
        tap("usbOutput")
        assertEquals("output", kit.menu.title)
        assertEquals(listOf("JACK"), kit.menu.items)
    }

    @Test
    fun backSendsTheModeTheUnitReadBeforeThePick() {
        val c = start()
        audio()
        back()
        assertEquals(2, drafts(c))
        assertEquals("prompt", c.device.settings.values["usbMode"])
        assertEquals(Page.Settings, shell.nav.top)
    }

    @Test
    fun anAudioPickOnAUnitAlreadyInAudioOpensThePageAndBackSendsNothing() {
        val c = start()
        mode(c, "audio")
        assertEquals(1, drafts(c))
        audio()
        assertEquals(1, drafts(c))
        assertEquals(Page.UsbDac, shell.nav.top)
        back()
        assertEquals(1, drafts(c))
        assertEquals(Page.Settings, shell.nav.top)
        assertEquals("audio", c.device.settings.values["usbMode"])
    }

    @Test
    fun theUnitLeavingAudioPopsThePage() {
        val c = start()
        audio()
        mode(c, "storage")
        assertEquals(Page.Settings, shell.nav.top)
        settle(1000)
        assertEquals(2, drafts(c))
        assertEquals("storage", c.device.settings.values["usbMode"])
    }

    @Test
    fun aPendingDraftThatTheUnitNeverTakesOpensNothing() {
        val c = start(faults = listOf("draftpending"))
        audio()
        settle(2000)
        assertEquals(1, drafts(c))
        assertEquals("prompt", c.device.settings.values["usbMode"])
        assertEquals(Page.Settings, shell.nav.top)
    }

    @Test
    fun aPendingPickTheUnitConfirmsOpensThePageAndBackSendsTheModeBefore() {
        val c = start(faults = listOf("draftpending"))
        audio()
        assertEquals(Page.Settings, shell.nav.top)
        confirm(c, true)
        assertEquals("audio", c.device.settings.values["usbMode"])
        assertEquals(Page.UsbDac, shell.nav.top)
        back()
        assertEquals(2, drafts(c))
        assertEquals("prompt", c.draftBodies.last().str(Tags.Draft.`value`))
    }

    @Test
    fun aPendingPickTheUnitDeclinesOpensNothingWhenTheUnitEntersAudioByItself() {
        val c = start(faults = listOf("draftpending"))
        audio()
        confirm(c, false)
        assertEquals("prompt", c.device.settings.values["usbMode"])
        enter(c, "audio")
        assertEquals("audio", c.device.settings.values["usbMode"])
        assertEquals(Page.Settings, shell.nav.top)
        back()
        assertEquals(Page.Home, shell.nav.top)
        assertEquals(1, drafts(c))
    }

    @Test
    fun aPendingPickLeftWithSettingsOpensNothingWhenTheUnitConfirms() {
        val c = start(faults = listOf("draftpending"))
        audio()
        back()
        assertEquals(Page.Home, shell.nav.top)
        confirm(c, true)
        assertEquals("audio", c.device.settings.values["usbMode"])
        assertEquals(Page.Home, shell.nav.top)
        assertEquals(1, drafts(c))
    }

    @Test
    fun theUnitLeavingAudioTakesThePageOffUnderAnotherPageWithNoDraft() {
        val c = start()
        audio()
        rule.runOnIdle { shell.nav.push(Page.Update) }
        settle(1000)
        enter(c, "storage")
        assertEquals(listOf(Page.Home, Page.Settings, Page.Update), shell.nav.stack)
        back()
        assertEquals(Page.Settings, shell.nav.top)
        assertEquals(1, drafts(c))
    }

    @Test
    fun aPendingPickEndsAtAnUnlink() {
        val c = start(faults = listOf("draftpending"))
        audio()
        rule.runOnIdle { c.unlink() }
        settle(1000)
        confirm(c, true)
        rule.runOnIdle { c.rehello() }
        settle(1000)
        assertEquals("audio", c.device.settings.values["usbMode"])
        assertEquals(Page.Settings, shell.nav.top)
        assertEquals(1, drafts(c))
    }

    @Test
    fun anUnlinkTakesThePageOffWithNoDraft() {
        val c = start()
        audio()
        rule.runOnIdle { c.unlink() }
        settle(1000)
        assertEquals(Page.Settings, shell.nav.top)
        assertEquals(1, drafts(c))
    }

    @Test
    fun aRefusedAudioToastsTheLabelAndOpensNothing() {
        val c = start(faults = listOf("fail=DRAFT:${Err.refused}:1"))
        audio()
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals("usb mode" to "refused on the dap", toast())
        assertEquals(Page.Settings, shell.nav.top)
    }

    @Test
    fun withoutFeedbackOutputKeepsItsOwnTitleAndSheet() {
        start(faults = listOf("rows-off=usbFeedback"))
        audio()
        assertEquals(listOf("outputGain", "usbOutput"), kit.shown().map { it.key })
        assertEquals(listOf("gain", "output"), kit.shown().map { it.title })
        tap("usbOutput")
        assertEquals("output", kit.menu.title)
    }

    @Test
    fun gainOnThePageShowsNoSub() {
        start()
        audio()
        assertNull(kit.row("outputGain").sub)
    }

    @Test
    fun theR1OpensTheSamePage() {
        start("r1")
        audio()
        assertEquals(Page.UsbDac, shell.nav.top)
        assertEquals(listOf("gain", "usb dac feedback", "output"), kit.shown().map { it.title })
    }

    @Test
    fun theAp80HasNoUsbDacRowsAndNoPage() {
        val c = start("ap80")
        audio()
        assertEquals("audio", c.device.settings.values["usbMode"])
        assertEquals(Page.Settings, shell.nav.top)
    }

    @Test
    fun aMinor21UnitOpensTheSamePage() {
        start(minor = 21)
        audio()
        assertEquals(Page.UsbDac, shell.nav.top)
    }

    private companion object {
        const val AUDIO = 3
    }
}
