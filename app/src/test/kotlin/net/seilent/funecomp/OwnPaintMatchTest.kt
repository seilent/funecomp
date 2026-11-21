package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.ONLINE_LYRICS
import net.seilent.funecomp.ui.OwnPaint
import net.seilent.funecomp.ui.OwnRow
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.Credit
import net.seilent.funekit.artist.Wikimedia
import net.seilent.funekit.gen.Tok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class OwnPaintMatchTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
    }

    private fun tag(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.TestTag)

    private fun start(page: Page, credits: List<ArtCache.Entry> = emptyList()) {
        val c = SimControl("v1")
        shell = Shell(Nav(listOf(Page.Home, page)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell, credits = credits) }
        }
        settle()
    }

    private fun paint(): OwnPaint {
        val top = shell.nav.pages.pages.last() as Screen.Own
        return checkNotNull(checkNotNull(shell.sides).paintOf(top)) { "no paint for ${top.page}" }
    }

    private fun rows(prefix: String) = rule.onAllNodes(SemanticsMatcher("row") { tag(it)?.startsWith(prefix) == true && tag(it)?.contains(".title") != true }, useUnmergedTree = true)
        .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }

    private fun titles(row: String) = rule.onAllNodes(hasAnyAncestor(hasTestTag(row)) and hasTestTag("settings.title"), useUnmergedTree = true)
        .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }

    private fun matches(prefix: String, hub: String, kind: (OwnRow) -> Boolean = { it is OwnRow.Setting }): OwnPaint {
        val p = paint()
        val shown = rows(prefix)
        val cells = (0 until p.count).filter { kind(p.rows[it]) }
        assertEquals("$prefix rows", shown.size, cells.size)
        assertTrue("$prefix has rows", shown.isNotEmpty())
        shown.zip(cells).forEach { (n, i) ->
            assertEquals("${tag(n)} top", n.positionInRoot.y, (p.rowY(i) - p.scroll).toFloat(), 0.5f)
            assertEquals("${tag(n)} height", n.size.height, p.rowY(i + 1) - p.rowY(i))
        }
        if (p.scroll == 0 && cells.first() == 0) assertEquals("$prefix list top", shown.first().positionInRoot.y, p.top.toFloat(), 0.5f)
        assertEquals("$prefix list bottom", rule.onNodeWithTag(hub).fetchSemanticsNode().size.height, p.bottom)
        return p
    }

    private fun show(pivot: String) {
        repeat(16) {
            val ns = rule.onAllNodes(SemanticsMatcher("pivot") { tag(it)?.startsWith("pivot.") == true }, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.positionInRoot.x }
            val hub = rule.onNodeWithTag("hub.settings").fetchSemanticsNode()
            val u = hub.size.width / Tok.canvasW
            val active = ns.indexOfFirst { abs(it.positionInRoot.x - hub.positionInRoot.x - Tok.hubEdge * u) < 1f }
            check(active >= 0) { "no active pivot" }
            if (tag(ns[active]) == "pivot.$pivot") return
            rule.onNodeWithTag(checkNotNull(tag(ns[active + 1])), useUnmergedTree = true).performClick()
            settle()
        }
        error("no pivot $pivot")
    }

    private fun lines(p: OwnPaint, row: String) = p.lines(p.rows.indexOfFirst { (it as? OwnRow.Setting)?.key == row })

    @Test
    fun theSettingsPaintMatchesItsRowsOnEveryPivotWithTwoLineTitles() {
        start(Page.Settings)
        show("output")
        val out = matches("set.", "hub.settings")
        assertEquals(titles("set.powerOnScale"), lines(out, "powerOnScale"))
        show("library")
        val lib = matches("set.", "hub.settings")
        assertEquals(titles("set.rescan"), lines(lib, "rescan"))
        assertEquals(titles("set.autoNowPlaying"), lines(lib, "autoNowPlaying"))
        assertEquals(listOf("RESCAN", "LIBRARY"), lines(lib, "rescan"))
    }

    @Test
    fun theConnectionPaintMatchesItsRows() {
        start(Page.Connection)
        matches("conn.", "hub.connection")
    }

    @Test
    fun theOnlineArtPaintMatchesItsRows() {
        start(Page.Online())
        matches("art.", "hub.online")
    }

    @Test
    fun theOnlineLyricsPaintMatchesItsRows() {
        start(Page.Online(ONLINE_LYRICS))
        matches("lyr", "hub.online")
    }

    @Test
    fun theArtListPaintsMatchTheirEmptyStates() {
        start(Page.ArtPicked)
        matches("art.picked.empty", "hub.picked") { it is OwnRow.State }
    }

    @Test
    fun theCreditsPaintMatchesItsMeasuredRowsWithAWrappedLine() {
        val long = "an author name long enough to wrap across the whole column width"
        start(Page.ArtCredits, listOf(entry("a", "Artist A", long), entry("b", "Artist B", "short"), entry("c", "Artist C", long)))
        val p = matches("art.credit.", "hub.credits") { it is OwnRow.Credit }
        assertTrue("a wrapped credit row is taller", p.rowY(1) - p.rowY(0) > p.rowY(2) - p.rowY(1))
    }

    private fun entry(key: String, name: String, author: String) = ArtCache.Entry("name:$key", name, null, Wikimedia.SOURCE, Credit(author, "cc by-sa 4.0", "https://example.org/$key"), "u", 1)

    @Test
    fun theEqPaintMatchesItsRows() {
        start(Page.Eq(Enums.EqOutput.wired))
        matches("eq.", "hub.eq")
    }

    @Test
    fun theUpdatePaintMatchesItsRows() {
        start(Page.Update)
        matches("update.", "hub.update")
    }
}
