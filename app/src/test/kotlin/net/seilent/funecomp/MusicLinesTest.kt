package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class MusicLinesTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var c: SimControl
    private val out = listOf("card-seq=out")

    private fun settle(ms: Long = 1000) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun start(pages: List<Page>, lib: Library = Library.synthetic(), faults: List<String> = emptyList()) {
        c = SimControl("v1", lib, faults = faults)
        c.queuePage(0)
        val shell = Shell(Nav(pages))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle()
    }

    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun words(tag: String): List<String> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text.lowercase() } }

    private fun noCardInPlaceOfTheRows(row: String) {
        assertEquals(listOf("no card"), words("status"))
        assertEquals(0, count(row))
        assertEquals(0, count("count"))
        assertEquals(0, count("line"))
    }

    @Test
    fun cardOutShowsNoCardOnTheQueue() {
        start(listOf(Page.Home, Page.NowPlaying, Page.Queue), faults = out)
        noCardInPlaceOfTheRows("queue.0")
    }

    @Test
    fun anEmptyQueueSaysNothingHereWithNoCount() {
        start(listOf(Page.Home, Page.NowPlaying, Page.Queue), lib = Library(emptyList()))
        assertEquals(listOf("nothing here"), words("line"))
        assertEquals(0, count("count"))
    }
}
