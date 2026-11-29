package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.AppsView
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.homeItems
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
class NoInstallerTest {
    @get:Rule
    val rule = createComposeRule()

    private val homePages = listOf(Page.Home)
    private val settingsPages = homePages + Page.Settings
    private val appsPages = homePages + Page.Apps
    private var apps by mutableStateOf(AppsView())
    private var link by mutableStateOf(LinkView(Phase.LIVE, "V1", everLive = true))
    private lateinit var c: SimControl
    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(pages: List<Page>, faults: List<String> = emptyList(), board: String = "v1", minor: Int = Proto.minor) {
        c = SimControl(board, minor = minor, faults = faults)
        shell = Shell(Nav(pages))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, link, c, shell, apps = apps) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun noInstaller(): HelloReply = SimControl("v1", faults = NO_INSTALLER_FAULTS).device.hello!!

    private fun hello(h: HelloReply) {
        val d = c.device
        c.device = d.withHello(h, LINK_FEATURES).copy(schema = d.schema, settings = d.settings, playback = d.playback)
    }

    private fun relinked(h: HelloReply) {
        c.device = c.device.unlinked()
        settle(600)
        hello(h)
        settle(1000)
    }

    private fun system() {
        kit.pivot("system")
        settle(1000)
    }

    private fun tapAbout() {
        rule.mainClock.autoAdvance = true
        kit.tap("about")
        rule.mainClock.autoAdvance = false
        settle(600)
    }

    private fun sending() {
        apps = AppsView(send = "app 42%")
        settle(300)
        rule.onNodeWithTag("apps.send").performClick()
        settle(1000)
        assertEquals("app", shell.sheet.title)
    }

    private fun homeApps() = "apps" in homeItems(c.device, link).map { it.name }

    @Test
    fun aV1WithoutTheInstallerListsNoAppsOnHome() {
        start(settingsPages, NO_INSTALLER_FAULTS)
        assertFalse(homeApps())
        system()
        tapAbout()
        assertEquals(listOf("update firmware"), shell.sheet.items)
    }

    @Test
    fun anAp80WithoutTheInstallerListsNoAppsOnHome() {
        start(settingsPages, NO_INSTALLER_FAULTS, board = "ap80")
        assertFalse(homeApps())
    }

    @Test
    fun aFullV1ListsAppsOnHomeAndItOpensTheAppsPage() {
        start(homePages)
        assertTrue(homeApps())
        rule.onNodeWithTag("home.apps").performClick()
        settle(1500)
        assertEquals(listOf(Page.Home, Page.Apps), shell.nav.stack.toList())
    }

    @Test
    fun aHelloWithoutTheInstallerPopsTheAppsPageAndClosesItsSheet() {
        start(appsPages)
        sending()
        relinked(noInstaller())
        assertEquals(homePages, shell.nav.stack.toList())
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun theBackgroundAskStaysOpenWhenTheAppsPageGoes() {
        link = LinkView(Phase.LIVE, "V1", everLive = true, askBattery = true)
        start(appsPages)
        assertEquals("background", shell.sheet.title)
        val opened = shell.sheet.opened
        relinked(noInstaller())
        assertEquals(homePages, shell.nav.stack.toList())
        assertTrue(shell.sheet.shown)
        assertEquals("background", shell.sheet.title)
        assertEquals(opened, shell.sheet.opened)
        assertEquals(0, c.laters)
    }

    @Test
    fun aDropKeepsAppsOffHomeOnADeviceWithoutTheInstaller() {
        start(settingsPages, NO_INSTALLER_FAULTS)
        c.device = c.device.unlinked()
        settle(600)
        assertFalse(homeApps())
    }

    @Test
    fun aFullRelinkKeepsTheAppsPageAndItsSheet() {
        start(appsPages)
        sending()
        relinked(c.device.hello!!)
        assertEquals(appsPages, shell.nav.stack.toList())
        assertTrue(shell.sheet.shown)
        assertEquals("app", shell.sheet.title)
    }

    @Test
    fun aBackDuringAHelloWithoutTheInstallerEndsAtHome() {
        val h = noInstaller()
        start(appsPages)
        c.device = c.device.unlinked()
        settle(600)
        rule.runOnIdle { shell.nav.pop() }
        rule.mainClock.advanceTimeBy(16)
        hello(h)
        settle(1000)
        assertEquals(homePages, shell.nav.stack.toList())
    }

    @Test
    fun theAppsPagePushedWithoutTheInstallerGoesBack() {
        start(homePages, NO_INSTALLER_FAULTS)
        rule.runOnIdle { shell.nav.push(Page.Apps) }
        settle(1000)
        assertEquals(homePages, shell.nav.stack.toList())
    }

    @Test
    fun aHelloWithoutTheInstallerDuringThePushTurnPopsTheAppsPageOnceItSettles() {
        start(homePages)
        val h = noInstaller()
        rule.runOnIdle {
            shell.nav.push(Page.Apps)
            hello(h)
        }
        settle(1500)
        assertEquals(homePages, shell.nav.stack.toList())
    }

    @Test
    fun aLink16PeerListsNoAppsOnHome() {
        start(homePages, minor = 16)
        assertFalse(homeApps())
    }
}
