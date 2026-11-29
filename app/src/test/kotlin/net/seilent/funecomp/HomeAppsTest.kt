package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.homeItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class HomeAppsTest {
    @get:Rule
    val rule = createComposeRule()

    private val link = LinkView(Phase.LIVE, "V1", everLive = true)
    private lateinit var c: SimControl
    private lateinit var shell: Shell

    private fun start(faults: List<String> = emptyList(), minor: Int = Proto.minor) {
        c = SimControl("v1", minor = minor, faults = faults)
        shell = Shell(Nav(listOf(Page.Home)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, link, c, shell) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun names() = homeItems(c.device, link).map { it.name }

    private fun shownSub(): String {
        val texts = rule.onAllNodes(hasAnyAncestor(hasTestTag("home.apps")) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].joinToString("") }
        return texts.single { it.lowercase() != "apps" }
    }

    @Test
    fun aUnitWithTheInstallerListsAppsBeforeSettingsWithItsWordAndTheTapOpensTheAppsPage() {
        start()
        assertEquals(listOf("now playing", "music", "connection", "playlists", "online", "apps", "settings"), names())
        assertEquals("no apps", shownSub().lowercase())
        rule.onNodeWithTag("home.apps").performClick()
        settle(1500)
        assertEquals(listOf(Page.Home, Page.Apps), shell.nav.stack.toList())
    }

    @Test
    fun theSubIsTheWordTheUnitSent() {
        start(listOf("apps=TIDAL+Qobuz"))
        assertEquals("tidal qobuz", shownSub().lowercase())
    }

    @Test
    fun anOlderUnitShowsTheEntryWithNoSub() {
        start(minor = 22)
        assertEquals("apps", names()[5])
        assertEquals("", homeItems(c.device, link)[5].subtitle)
    }

    @Test
    fun aUnitWithoutTheInstallerAndNoLinkListNoApps() {
        start(NO_INSTALLER_FAULTS)
        assertFalse("apps" in names())
        assertFalse("apps" in homeItems(DeviceState(), LinkView(Phase.DOWN, "V1", everLive = true)).map { it.name })
    }
}
