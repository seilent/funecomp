package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.LocalUi
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.SettingsRow
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.titleWords
import net.seilent.funekit.gen.Tok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class SettingsTitleSplitTest {
    @get:Rule
    val rule = createComposeRule()

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
    }

    private fun tag(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.TestTag)

    private fun text(n: SemanticsNode) = n.config[SemanticsProperties.Text].joinToString("") { it.text }

    private fun layout(n: SemanticsNode): TextLayoutResult {
        val out = ArrayList<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    private fun texts(row: String) = rule.onAllNodes(hasAnyAncestor(hasTestTag(row)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }

    private fun titles(row: String) = texts(row).filter { tag(it) == "settings.title" }

    private fun values(row: String) = texts(row).filter { tag(it) != "settings.title" }

    private fun baseline(n: SemanticsNode) = n.positionInRoot.y + layout(n).firstBaseline

    private fun uncut(row: String, n: SemanticsNode) {
        val t = layout(n)
        assertTrue("$row ${text(n)} is cut", !t.layoutInput.constraints.hasBoundedWidth || t.multiParagraph.intrinsics.maxIntrinsicWidth <= t.layoutInput.constraints.maxWidth + 0.5f)
    }

    private fun u() = rule.onNodeWithTag("hub.settings").fetchSemanticsNode().size.let { Ui.of(it.width.toFloat(), it.height.toFloat()).u }

    private fun show(pivot: String) {
        repeat(16) {
            val hub = rule.onNodeWithTag("hub.settings").fetchSemanticsNode()
            val ns = rule.onAllNodes(SemanticsMatcher("pivot") { tag(it)?.startsWith("pivot.") == true }, useUnmergedTree = true)
                .fetchSemanticsNodes().sortedBy { it.positionInRoot.x }
            val active = ns.indexOfFirst { abs(it.positionInRoot.x - hub.positionInRoot.x - Tok.hubEdge * u()) < 1f }
            check(active >= 0) { "no active settings pivot" }
            if (tag(ns[active]) == "pivot.$pivot") return
            rule.onNodeWithTag(checkNotNull(tag(ns[active + 1])), useUnmergedTree = true).performClick()
            settle()
        }
        error("no pivot $pivot")
    }

    private fun capture(): BufferedImage = rule.onRoot().pixels().also { System.gc() }

    private fun white(img: BufferedImage, x: Int, y: Int) = img.getRGB(x, y).let { minOf(it shr 16 and 0xff, it shr 8 and 0xff, it and 0xff) }

    private class Probe(val x: Int, val ys: List<Int>)

    private fun beside(line: SemanticsNode, rest: BufferedImage): Probe {
        val t = layout(line)
        val base = baseline(line).roundToInt()
        val caps = (base - (Tok.capHeight * with(rule.density) { t.layoutInput.style.fontSize.toPx() }).roundToInt()) until base
        val b = line.boundsInRoot
        val right = (b.left.roundToInt() until b.right.roundToInt().coerceAtMost(rest.width)).last { x -> caps.any { y -> white(rest, x, y) >= INK } } + 1
        val x = right + ((Tok.pressGlowDilate + Tok.pressGlow / 2) * u()).roundToInt()
        val ys = caps.filter { white(rest, x, it) < DARK }
        assertTrue("${text(line)} has dark pixels beside its ink", ys.isNotEmpty())
        return Probe(x, ys)
    }

    private fun lift(p: Probe, rest: BufferedImage, now: BufferedImage) = p.ys.maxOf { white(now, p.x, it) - white(rest, p.x, it) }

    private fun startDevice() {
        val c = SimControl("v1")
        c.set("screenOffSeconds", "1800")
        val shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle()
    }

    private fun split(row: String, first: String, second: String) {
        val t = titles(row)
        assertEquals(row, listOf(first, second), t.map { text(it) })
        assertEquals("$row title pitch", Tok.settingsTitlePitch * u(), baseline(t[1]) - baseline(t[0]), 1f)
        assertEquals("$row title x", t[0].positionInRoot.x, t[1].positionInRoot.x, 0.5f)
        t.forEach { uncut(row, it) }
        assertEquals("$row value lines", 1, values(row).size)
    }

    @Test
    fun theDeviceTitlesSplitInTwoLinesAsTheDevice() {
        startDevice()
        show("output")
        split("set.powerOnScale", "POWER ON", "VOLUME")
        show("library")
        split("set.rescan", "RESCAN", "LIBRARY")
        split("set.autoNowPlaying", "AUTO NOW", "PLAYING")
        show("power")
        val row = "set.screenOffSeconds"
        val t = titles(row)
        assertEquals(row, listOf("SCREEN OFF AFTER"), t.map { text(it) })
        uncut(row, t.single())
        val v = values(row)
        assertEquals(row, listOf("30", "MIN"), v.map { text(it) })
        val right = v.map { it.positionInRoot.x + layout(it).size.width }
        assertEquals("$row value lines end together", right[0], right[1], 1f)
        assertTrue("$row value lines stack", baseline(v[1]) > baseline(v[0]))
    }

    @Test
    fun aTwoLineTitleGlowsOnBothLinesWhilePressed() {
        startDevice()
        show("output")
        val row = "set.powerOnScale"
        val lines = titles(row)
        assertEquals(row, 2, lines.size)
        val rest = capture()
        val probes = lines.map { beside(it, rest) }
        rule.onNodeWithTag(row, useUnmergedTree = true).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(Tok.motion_pressGlow.toLong() + FRAME)
        rule.waitForIdle()
        val held = capture()
        probes.forEachIndexed { i, p -> assertTrue("${text(lines[i])} glows beside its ink: ${lift(p, rest, held)}", lift(p, rest, held) > LIFT) }
        rule.onNodeWithTag(row, useUnmergedTree = true).performTouchInput { cancel() }
        settle()
    }

    @Test
    fun aTitleStaysWholeWhenAWordStillDoesNotFitBesideItsWiderLine() {
        val wide = "W".repeat(30)
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) {
                BoxWithConstraints {
                    CompositionLocalProvider(LocalUi provides Ui.of(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())) {
                        Column {
                            SettingsRow("power on volume", "last", Modifier.testTag("split"), words = listOf("last"))
                            SettingsRow("power on volume", "last", Modifier.testTag("kept"), words = listOf("last", wide))
                        }
                    }
                }
            }
        }
        settle()
        assertEquals(listOf("POWER ON", "VOLUME"), titles("split").map { text(it) })
        assertEquals(listOf("POWER ON VOLUME"), titles("kept").map { text(it) })
    }

    @Test
    fun theCardCheckAndRescanRowsMeasureTheirLiveWords() {
        assertEquals(listOf("checking"), Row("checkCard", "CHECK CARD", "library", Enums.RowKind.action).titleWords())
        assertEquals(listOf("scanning"), Row("rescan", "RESCAN LIBRARY", "library", Enums.RowKind.action).titleWords())
        assertEquals(listOf("OFF", "ON"), Row("autoNowPlaying", "AUTO NOW PLAYING", "library", Enums.RowKind.toggle, listOf("off", "on"), words = listOf("OFF", "ON")).titleWords())
    }

    private companion object {
        const val FRAME = 16L
        const val INK = 40
        const val DARK = 80
        const val LIFT = 8
    }
}
