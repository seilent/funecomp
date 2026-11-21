package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.ONLINE_SCROBBLING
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
class SettingsRefusalTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }
    private var held: (() -> Unit)? = null

    private fun start(page: Page, vararg faults: String, through: String? = null, hold: Boolean = false): SimControl {
        shell = Shell(Nav(listOf(Page.Home, page)))
        val c = SimControl("v1", faults = faults.toList(), through = through)
        val control = if (!hold) c else object : Control by c {
            override fun draft(kind: Int, value: String?, role: Int?, minutes: Long?, unixS: Long?, zoneS: Int?, pending: () -> Unit, done: (Int?, String?) -> Unit) {
                held = { c.draft(kind, value, role, minutes, unixS, zoneS, pending, done) }
            }
        }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), control, shell) }
        }
        settle(1000)
        return c
    }

    private fun settings(to: String, faults: List<String> = emptyList(), through: String? = null, hold: Boolean = false): SimControl {
        val c = start(Page.Settings, *faults.toTypedArray(), through = through, hold = hold)
        kit.pivot(to)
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
        kit.pick(i)
        settle(600)
    }

    private fun sheetPick(i: Int) {
        rule.onNodeWithTag("sheet.item.$i").performClick()
        settle(600)
    }

    private fun shows(key: String, text: String) {
        assertEquals(text, kit.value(key).uppercase())
    }

    private fun toast() = shell.toast.artist to shell.toast.title

    @Test
    fun aBootLogoPictureIsListedAndItsPickIsRefusedWithTheRowLabel() {
        val c = settings("display")
        tap("bootLogo")
        assertEquals("boot logo", kit.menu.title)
        assertEquals(listOf("FUNE", "STOCK", "PICTURE"), kit.menu.items)
        pick(2)
        assertFalse(kit.sheet)
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals(1, shell.toast.shows)
        assertEquals("boot logo" to "refused on the dap", toast())
        assertEquals("fune", c.device.settings.values["bootLogo"])
        shows("bootLogo", "FUNE")
    }

    @Test
    fun aPlayThroughPlaylistWithoutTheCardsPickIsRefusedWithTheRowLabel() {
        val c = settings("library")
        tap("playThrough")
        assertEquals("play through", kit.menu.title)
        assertEquals(listOf("OFF", "FOLDERS", "ALBUMS", "PLAYLIST", "LIBRARY"), kit.menu.items)
        pick(3)
        assertFalse(kit.sheet)
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals(1, shell.toast.shows)
        assertEquals("play through" to "refused on the dap", toast())
        assertEquals("off", c.device.settings.values["playThrough"])
        shows("playThrough", "OFF")
        tap("playThrough")
        pick(4)
        assertEquals("library", c.device.settings.values["playThrough"])
        shows("playThrough", "LIBRARY")
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals(1, shell.toast.shows)
    }

    @Test
    fun aPlayThroughPlaylistWithTheCardsPickShowsNoToast() {
        val c = settings("library", through = "favorites")
        tap("playThrough")
        pick(3)
        assertEquals("playlist", c.device.settings.values["playThrough"])
        shows("playThrough", "PLAYLIST")
        assertTrue(c.failed.isEmpty())
        assertEquals(0, shell.toast.shows)
    }

    @Test
    fun aBootLogoPickTheDapTakesShowsNoToast() {
        val c = settings("display")
        tap("bootLogo")
        pick(1)
        assertEquals("stock", c.device.settings.values["bootLogo"])
        tap("bootLogo")
        pick(0)
        assertEquals("fune", c.device.settings.values["bootLogo"])
        assertEquals(2, c.sent.count { it == "SET" })
        assertTrue(c.failed.isEmpty())
        assertEquals(0, shell.toast.shows)
    }

    @Test
    fun aBadValueSetShowsNoToast() {
        val c = settings("display", faults = listOf("fail=SET:${Err.badValue}:1"))
        tap("bootLogo")
        pick(1)
        assertEquals(listOf(Err.badValue), c.failed)
        assertEquals("fune", c.device.settings.values["bootLogo"])
        assertEquals(0, shell.toast.shows)
    }

    @Test
    fun aCodecPickForARoleTheDapLeftIsRefusedWithTheRowLabel() {
        val c = settings("bluetooth")
        tap("btCodec")
        assertEquals("codec", kit.menu.title)
        c.sim.btRole = Enums.BtRole.headphones
        pick(2)
        assertEquals(listOf("DRAFT"), c.sent.filter { it == "SET" || it == "DRAFT" })
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals("codec" to "refused on the dap", toast())
        assertEquals("auto", c.device.settings.values["btCodec"])
    }

    @Test
    fun aUsbModePickTheDapRefusesIsToastedWithTheRowLabel() {
        val c = settings("connect", faults = listOf("fail=DRAFT:${Err.refused}:1"))
        tap("usbMode")
        assertEquals("usb mode", kit.menu.title)
        pick(2)
        assertEquals(listOf("DRAFT"), c.sent.filter { it == "SET" || it == "DRAFT" })
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals("usb mode" to "refused on the dap", toast())
        assertEquals("prompt", c.device.settings.values["usbMode"])
    }

    @Test
    fun aUsbModePickTheDapHoldsForItsConfirmToastsTheRowOverTheConfirmLine() {
        val c = settings("connect", faults = listOf("draftpending"))
        tap("usbMode")
        pick(2)
        assertEquals(listOf("DRAFT"), c.sent.filter { it == "SET" || it == "DRAFT" })
        assertEquals(emptyList<Int>(), c.failed)
        assertEquals(1, shell.toast.shows)
        assertEquals("usb mode" to "confirm on the dap", toast())
        assertEquals("prompt", c.device.settings.values["usbMode"])
    }

    @Test
    fun aUsbModePickTheDapTakesShowsNoToast() {
        val c = settings("connect")
        tap("usbMode")
        pick(2)
        assertEquals(0, shell.toast.shows)
        assertEquals("dock", c.device.settings.values["usbMode"])
    }

    @Test
    fun aPendingReplyAfterSettingsWasLeftToastsOnThePageShown() {
        settings("connect", faults = listOf("draftpending"), hold = true)
        tap("usbMode")
        pick(2)
        rule.runOnIdle { shell.nav.pop() }
        settle(1000)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
        assertEquals(0, shell.toast.shows)
        rule.runOnIdle { held!!() }
        settle(600)
        assertEquals(1, shell.toast.shows)
        assertEquals("usb mode" to "confirm on the dap", toast())
    }

    @Test
    fun aRefusedScrobbleSetIsToastedWithTheRowLabel() {
        val c = start(Page.Online(ONLINE_SCROBBLING), "fail=SET:${Err.refused}:1")
        rule.onNodeWithTag("scrobble.dap").performClick()
        settle(600)
        assertEquals("scrobble", shell.sheet.title)
        sheetPick(0)
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals("scrobble" to "refused on the dap", toast())
        assertEquals("card", c.device.settings.values["scrobble"])
        rule.onNodeWithTag("scrobble.dap").performClick()
        settle(600)
        sheetPick(0)
        assertEquals("phone", c.device.settings.values["scrobble"])
        assertEquals(1, shell.toast.shows)
    }
}
