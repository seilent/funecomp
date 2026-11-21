package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sources.YouTubeArt
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.BrowseTile
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.ONLINE_LYRICS
import net.seilent.funecomp.ui.OwnPaint
import net.seilent.funecomp.ui.OwnRow
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickFor
import net.seilent.funecomp.ui.Preview
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.AutoEqIndex
import net.seilent.funekit.artist.AutoEqList
import net.seilent.funekit.artist.Credit
import net.seilent.funekit.artist.Offer
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.artist.Tile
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
import kotlin.math.roundToInt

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

    private fun start(page: Page, credits: List<ArtCache.Entry> = emptyList(), c: SimControl = SimControl("v1")) {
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

    private fun matches(prefix: String, hub: String, kind: (OwnRow) -> Boolean = { it is OwnRow.Setting }) = matchesNodes(rows(prefix), prefix, hub, kind)

    private fun matchesNodes(shown: List<SemanticsNode>, prefix: String, hub: String, kind: (OwnRow) -> Boolean): OwnPaint {
        val p = paint()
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

    private val smallAutoEq = AutoEqList.build(
        AutoEqIndex.parse(listOf("Alpha One", "Alpha Two", "Beta One", "Gamma One", "Gamma Two").joinToString("\n") { "- [$it](./crinacle/711%20in-ear/${it.replace(' ', '-')})" }),
    )

    @Test
    fun theAutoEqPaintMatchesItsDividersAndHits() {
        val c = SimControl("v1")
        c.autoEq = smallAutoEq
        start(Page.AutoEq(EqSlots.HEADPHONES), c = c)
        val shown = (rows("aeq.div.") + rows("aeq.row.")).sortedBy { it.positionInRoot.y }
        val p = matchesNodes(shown, "aeq", "hub.autoeq") { it is OwnRow.Divider || it is OwnRow.Entry }
        assertEquals(3, p.rows.count { it is OwnRow.Divider })
        assertEquals(5, p.rows.count { it is OwnRow.Entry })
    }

    private fun tiles(source: String, n: Int) = (0 until n).map { BrowseTile(Tile(source, "$source $it", ByteArray(1), "https://e/$source/$it.jpg", "$source$it", null), ImageBitmap(8, 8)) }

    private fun matchesTileRows(p: OwnPaint) {
        val taken = HashMap<String, Int>()
        for (i in 0 until p.count) {
            val r = p.rows[i] as? OwnRow.Tiles ?: continue
            val section = r.tiles.first().tile.source
            val first = taken.getOrDefault(section, 0)
            taken[section] = first + r.tiles.size
            val n = rule.onNodeWithTag("pick.tile.$section.$first").fetchSemanticsNode()
            assertEquals("$section row $i top", (p.rowY(i) - p.scroll).toFloat(), n.positionInRoot.y, 0.5f)
        }
    }

    @Test
    fun theBrowsePaintMatchesItsHeadsTileRowsAndLoadingLine() {
        val c = SimControl("v1")
        c.tiles = tiles(Sources.DEEZER, 4) + tiles(Sources.DISCOGS, 3)
        start(Page.Browse(PickFor("TSUKI")), c = c)
        val shown = (rows("pick.head.") + rows("pick.state")).sortedBy { it.positionInRoot.y }
        val p = matchesNodes(shown, "pick", "hub.TSUKI") { it is OwnRow.Head || it is OwnRow.State }
        assertEquals(2, p.rows.count { it is OwnRow.Head })
        assertEquals(1, p.rows.count { it is OwnRow.Space })
        assertEquals(1, p.rows.count { it is OwnRow.State })
        assertEquals(7, p.rows.filterIsInstance<OwnRow.Tiles>().sumOf { it.tiles.size })
        matchesTileRows(p)
    }

    @Test
    fun thePickPreviewPaintIsOneFullPageRowWithTheLabelOnItsBaseline() {
        val offer = Offer(ArtPicks.IMAGE, YouTubeArt.SOURCE, "https://yt3.ggpht.com/a=s900", "https://yt3.ggpht.com/a", null, null, "TSUKI", ByteArray(1))
        start(Page.PickPreview(PickFor("TSUKI"), listOf(Preview(offer, ImageBitmap(30, 40)))))
        val p = paint()
        assertEquals(0, p.top)
        assertEquals(1, p.count)
        val page = rule.onNodeWithTag("pick.page").fetchSemanticsNode()
        assertEquals(page.size.height, p.rowY(1) - p.rowY(0))
        val ui = Ui.of(page.size.width.toFloat(), page.size.height.toFloat())
        val label = rule.onNodeWithTag("pick.label").fetchSemanticsNode()
        val out = ArrayList<TextLayoutResult>()
        label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        assertEquals(ui.px(ui.h - Tok.edge).roundToInt().toFloat(), label.positionInRoot.y + out.single().firstBaseline, 1f)
    }
}
