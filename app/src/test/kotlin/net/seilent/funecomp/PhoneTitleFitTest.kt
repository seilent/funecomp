package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.SvcInfo
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LEVEL_KEY
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.LocalUi
import net.seilent.funecomp.ui.NOTICE_KEY
import net.seilent.funecomp.ui.NOTICE_SUB
import net.seilent.funecomp.ui.NOTIFICATION
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.ONLINE_ART
import net.seilent.funecomp.ui.ONLINE_LYRICS
import net.seilent.funecomp.ui.ONLINE_SCROBBLING
import net.seilent.funecomp.ui.ONLINE_STREAMING
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.SettingsRow
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.penPx
import net.seilent.funekit.screens.settings.SettingsId
import net.seilent.funekit.screens.settings.SettingsModel
import net.seilent.funekit.screens.settings.settingsDraw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class PhoneTitleFitTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell

    private val kit = KitSettings(rule) { shell }

    private val services = listOf(
        SvcInfo("tidal", "TIDAL", listOf("client_id", "client_secret", "pkce_client_id", "pkce_client_secret"), true),
        SvcInfo("svcdemo", "SVCDEMO", emptyList(), false),
    )

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
    }

    private fun cut(leg: String): List<String> {
        val titles = rule.onAllNodesWithTag("settings.title", useUnmergedTree = true).fetchSemanticsNodes().map { n ->
            val out = ArrayList<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
            out.single()
        }.filter { it.layoutInput.constraints.hasBoundedWidth }
        assertTrue("$leg has no bounded title", titles.isNotEmpty())
        return titles.filter { it.multiParagraph.intrinsics.maxIntrinsicWidth > it.layoutInput.constraints.maxWidth + 0.5f }.map { "$leg: ${it.layoutInput.text.text}" }
    }

    private val infoLines = listOf(
        "pair on the device", "settings > system > pair phone app", "settings > system > phone app", "update from the card",
        "settings > system > about", "ready on the dap", "unsigned release", "unsigned firmware",
        "pick one image and its signature", "no public releases", "not connected", "only prereleases", "rate limited, try later",
        "send aborted", "send failed", "write error", "read only", "bluetooth receiver", "allow install unknown apps", "install cancelled", "install failed",
        "no app release", "dap busy", "sent to another dap", "dap has no app installer", "not an app package",
        "lyrics \u00a9 their owners", "queued",
    )

    private fun infoFit(w: Int, h: Int) {
        rule.setContent {
            Box(Modifier.requiredSize(w.dp, h.dp)) {
                BoxWithConstraints {
                    CompositionLocalProvider(LocalUi provides Ui.of(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())) {
                        Column { infoLines.forEachIndexed { i, t -> SettingsRow(t, "", Modifier.testTag("info.$i"), info = true) } }
                    }
                }
            }
        }
        settle()
        val found = ArrayList(cut("info $w x $h"))
        infoLines.forEachIndexed { i, t ->
            val n = rule.onAllNodes(hasAnyAncestor(hasTestTag("info.$i")) and hasTestTag("settings.title"), useUnmergedTree = true).fetchSemanticsNodes().size
            if (n !in 1..2) found += "$t: $n lines"
        }
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun everyInfoLineFitsTwoLinesAt411x960() = infoFit(411, 960)

    @Test
    @Config(qualifiers = "w360dp-h640dp-420dpi")
    fun everyInfoLineFitsTwoLinesAt360x640() = infoFit(360, 640)

    @Test
    fun everyPhoneTitleFitsAtTheNarrowestPortrait() {
        Svc.reset()
        val c = SimControl("v1", services = services)
        shell = Shell(Nav(listOf(Page.Home, Page.Connection)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) {
                App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell)
            }
        }
        settle()
        val found = ArrayList(cut("connection"))
        val pages = listOf(
            Page.Online(ONLINE_ART) to "online art",
            Page.Online(ONLINE_LYRICS) to "online lyrics",
            Page.Online(ONLINE_SCROBBLING) to "online scrobbling",
            Page.Online(ONLINE_STREAMING) to "online streaming",
            Page.Firmware to "firmware",
        )
        for ((page, leg) in pages) {
            rule.runOnIdle {
                shell.nav.popTo(Page.Home)
                shell.nav.push(page)
            }
            settle()
            if (page == Page.Online(ONLINE_STREAMING)) assertTrue(leg, rule.onAllNodesWithTag("svc.tidal", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            found += cut(leg)
        }
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun everyNotificationTitleAndTheSubLineFitOneLineAtTheNarrowestPortrait() {
        val c = SimControl("v1")
        shell = Shell(Nav(listOf(Page.Home, Page.Connection, Page.Notification)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) {
                App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell)
            }
        }
        settle()
        val fonts = createFontFamilyResolver(RuntimeEnvironment.getApplication())
        val d = settingsDraw(SettingsModel(1L, SettingsId(NOTIFICATION)), kit.scale, TextMeasurer(fonts, rule.density, LayoutDirection.Ltr), fonts, rule.density, null, Ink.white, true)
        val rows = kit.rows()
        assertEquals(listOf(LinkNotice.BATTERY, LEVEL_KEY, NOTICE_KEY), rows.map { it.key })
        val found = rows.flatMap { r ->
            val k = d.ink(r)
            val x = penPx(k.titleX64)
            listOfNotNull(
                "${r.title}: ${k.title.size} lines".takeIf { k.title.size != 1 },
                "${r.title} cut".takeIf { k.title.any { x + it.width > k.glowClip.x1 + 0.5f } },
                "${r.sub} cut".takeIf { k.sub?.let { x + it.width > k.right + 0.5f } == true },
            )
        }
        assertEquals(emptyList<String>(), found)
        assertEquals(NOTICE_SUB, rows.last().sub)
    }
}
