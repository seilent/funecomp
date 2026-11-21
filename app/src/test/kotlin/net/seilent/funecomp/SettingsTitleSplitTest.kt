package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.LayoutDirection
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
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.SettingInk
import net.seilent.funekit.kit.Word
import net.seilent.funekit.kit.penFloor
import net.seilent.funekit.kit.penPx
import net.seilent.funekit.px
import net.seilent.funekit.screens.settings.SETTINGS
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
import java.awt.image.BufferedImage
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

    private fun texts(row: String) = rule.onAllNodes(hasAnyAncestor(hasTestTag(row)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }

    private fun titles(row: String) = texts(row).filter { tag(it) == "settings.title" }

    private lateinit var shell: Shell

    private val kit = KitSettings(rule) { shell }

    private fun ink(key: String): SettingInk {
        val fonts = createFontFamilyResolver(RuntimeEnvironment.getApplication())
        val d = settingsDraw(SettingsModel(1L, SettingsId(SETTINGS)), kit.scale, TextMeasurer(fonts, rule.density, LayoutDirection.Ltr), fonts, rule.density, null, Ink.white, false)
        return d.ink(kit.row(key))
    }

    private fun uncut(key: String, k: SettingInk, w: Word) = assertTrue("$key ${w.text} is cut", penPx(k.titleX64) + w.width <= k.glowClip.x1 + 0.5f)

    private fun show(pivot: String) {
        kit.pivot(pivot)
        settle()
    }

    private fun top(key: String): Int {
        val m = kit.model
        val p = m.pivot
        return px(kit.scale.board.page_contentTop, kit.scale.ppu) + m.tops(p)[m.rows(p).indexOfFirst { it.key == key }] - m.pane(p).px
    }

    private fun capture(): BufferedImage = rule.onRoot().pixels().also { System.gc() }

    private fun white(img: BufferedImage, x: Int, y: Int) = img.getRGB(x, y).let { minOf(it shr 16 and 0xff, it shr 8 and 0xff, it and 0xff) }

    private class Probe(val x: Int, val ys: List<Int>)

    private fun beside(k: SettingInk, line: Int, top: Int, rest: BufferedImage): Probe {
        val s = kit.scale
        val base = top + k.titleBase[line]
        val caps = (base - (Tok.capHeight * k.glowText[line].px).roundToInt()) until base
        val right = (s.left + penFloor(k.titleX64) until (s.left + k.glowClip.x1).coerceAtMost(rest.width)).last { x -> caps.any { y -> white(rest, x, y) >= INK } } + 1
        val x = right + ((Tok.pressGlowDilate + Tok.pressGlow / 2) * s.ppu).roundToInt()
        val ys = caps.filter { white(rest, x, it) < DARK }
        assertTrue("${k.title[line].text} has dark pixels beside its ink", ys.isNotEmpty())
        return Probe(x, ys)
    }

    private fun lift(p: Probe, rest: BufferedImage, now: BufferedImage) = p.ys.maxOf { white(now, p.x, it) - white(rest, p.x, it) }

    private fun startDevice() {
        val c = SimControl("v1")
        c.set("screenOffSeconds", "1800")
        shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle()
    }

    private fun split(key: String, first: String, second: String) {
        val k = ink(key)
        assertEquals(key, listOf(first, second), k.title.map { it.text })
        assertEquals("$key title pitch", px(Tok.settingsTitlePitch, kit.scale.ppu), k.titleBase[1] - k.titleBase[0])
        k.title.forEach { uncut(key, k, it) }
        assertEquals("$key value lines", 1, k.value.size)
    }

    @Test
    fun theDeviceTitlesSplitInTwoLinesAsTheDevice() {
        startDevice()
        show("output")
        split("powerOnScale", "POWER ON", "VOLUME")
        show("library")
        split("rescan", "RESCAN", "LIBRARY")
        split("autoNowPlaying", "AUTO NOW", "PLAYING")
        show("power")
        val key = "screenOffSeconds"
        val k = ink(key)
        assertEquals(key, listOf("SCREEN OFF AFTER"), k.title.map { it.text })
        uncut(key, k, k.title.single())
        assertEquals(key, listOf("30", "MIN"), k.value.map { it.text })
        val right = k.value.indices.map { penPx(k.valueX64[it]) + k.value[it].width }
        assertEquals("$key value lines end together", right[0], right[1], 1f)
        assertTrue("$key value lines stack", k.valueBase[1] > k.valueBase[0])
    }

    @Test
    fun aTwoLineTitleGlowsOnBothLinesWhilePressed() {
        startDevice()
        show("output")
        val key = "powerOnScale"
        val at = kit.at(key)
        settle()
        val k = ink(key)
        assertEquals(key, 2, k.title.size)
        val rest = capture()
        val y = top(key)
        val probes = k.title.indices.map { beside(k, it, y, rest) }
        rule.onRoot().performTouchInput { down(at) }
        rule.mainClock.advanceTimeBy(Tok.motion_pressGlow.toLong() + FRAME)
        rule.waitForIdle()
        val held = capture()
        probes.forEachIndexed { i, p -> assertTrue("${k.title[i].text} glows beside its ink: ${lift(p, rest, held)}", lift(p, rest, held) > LIFT) }
        rule.onRoot().performTouchInput { cancel() }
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
