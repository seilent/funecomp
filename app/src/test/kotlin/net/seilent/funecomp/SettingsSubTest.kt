package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.px
import org.junit.Assert.assertEquals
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
class SettingsSubTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(minor: Int = Proto.minor, features: Long = LINK_FEATURES): SimControl {
        shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
        val c = SimControl("v1", minor = minor, appFeatures = features)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) }
        }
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

    private fun on(pivot: String): Int {
        kit.pivot(pivot)
        settle(1000)
        return kit.model.pivot
    }

    private fun at(p: Int, key: String): Int = kit.model.rows(p).indexOfFirst { it.key == key }.also { assertTrue("premise: $key on the pivot", it >= 0) }

    @Test
    fun aRichV1sRowsCarryTheUnitsSubs() {
        val c = start()
        val rows = kit.rows()
        assertTrue("premise: the unit sends subs", rows.any { c.sim.subOf(it.key) != null })
        for (r in rows) assertEquals(r.key, c.sim.subOf(r.key), r.sub)
    }

    @Test
    fun aRowWithASubTakesItsLineAndCorrectionEqReservesBothTwoLineBlocks() {
        start()
        val pitch = px(Tok.settingsPitch, kit.scale.ppu)
        val out = on("output")
        assertEquals(pitch, kit.model.heights(out)[at(out, "volumeStep")])
        assertTrue("a row with a sub is taller than the pitch", kit.model.heights(out)[at(out, "outputGain")] > pitch)
        val fx = on("effects")
        val heights = kit.model.heights(fx)
        val tops = kit.model.tops(fx)
        val eq = at(fx, "eqEar")
        assertTrue("CORRECTION EQ reserves the two line blocks", heights[eq] > heights[at(fx, "crossfeed")])
        assertEquals("the next row starts below it", tops[eq] + heights[eq], tops[eq + 1])
    }

    @Test
    fun aMinor21UnitGivesNoSub() {
        start(minor = 21)
        assertTrue(kit.rows().none { it.sub != null })
    }

    @Test
    fun aPeerWithoutBit53GetsNoSub() {
        start(features = LINK_FEATURES and Groups.mask("rowPages").inv())
        assertTrue(kit.rows().none { it.sub != null })
    }
}
