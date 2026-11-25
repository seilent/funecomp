package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class SetFocusTest {
    @get:Rule
    val rule = createComposeRule()

    private val shell = Shell(Nav(listOf(Page.Home, Page.Settings)))

    private val kit = KitSettings(rule) { shell }

    private var sim: SimControl? = null

    private fun start(restore: StateRestorationTester? = null): SimControl {
        val c = SimControl("ap80").also { sim = it }
        rule.mainClock.autoAdvance = false
        val content = @Composable { Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) } }
        if (restore != null) restore.setContent(content) else rule.setContent(content)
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

    private fun frame() = settle(16)

    private fun now() = SystemClock.uptimeMillis()

    private fun walk(to: String) {
        kit.pivot(to)
        settle(1000)
    }

    private fun tap(key: String) {
        rule.mainClock.autoAdvance = true
        kit.show(key)
        rule.mainClock.autoAdvance = false
        kit.tap(key)
        settle(600)
    }

    private fun focusOn(key: String) {
        tap(key)
        if (kit.sheet) {
            rule.runOnIdle { shell.nav.pages.close() }
            settle(600)
        }
        if (shell.sheet.shown) {
            shell.sheet.close()
            settle(600)
        }
    }

    private fun schema(c: SimControl, edit: (List<Row>) -> List<Row>) {
        val s = c.device.schema
        c.device = c.device.copy(schema = s.copy(rev = (s.rev ?: 0) + 1, rows = edit(s.rows)))
    }

    private fun row(key: String, pivot: String) = Row(key, key.uppercase(), pivot, Enums.RowKind.choice, listOf("a", "b"), words = listOf("A", "B"))

    private fun insertBefore(c: SimControl, at: String, vararg add: Row) = schema(c) { rows ->
        val i = rows.indexOfFirst { it.key == at }
        rows.subList(0, i) + add.toList() + rows.subList(i, rows.size)
    }

    private fun drop(c: SimControl, vararg keys: String) = schema(c) { rows -> rows.filter { it.key !in keys } }

    private fun exists(key: String) = kit.shown().any { it.key == key }

    private fun top(key: String): Int {
        val m = kit.model
        val p = m.pivot
        return m.tops(p)[m.rows(p).indexOfFirst { it.key == key }] - m.pane(p).px
    }

    private fun title(key: String): Float {
        val m = kit.model
        val p = m.pivot
        return m.look(p, m.rows(p).indexOfFirst { it.key == key }, now()).title
    }

    private fun focused(key: String): Boolean {
        val m = kit.model
        val p = m.pivot
        val rows = m.rows(p)
        val i = rows.indexOfFirst { it.key == key }
        return i >= 0 && m.focusRow(p) == i && rows.indices.all { abs(m.look(p, it, now()).title - if (it == i) Tok.type_settingsItem_alpha else Tok.type_settingsItem_alphaDim) < 0.005f }
    }

    private fun still(): Boolean {
        val m = kit.model
        return !m.switching(now()) && !m.motionActive(now())
    }

    @Test
    fun aRowInsertedAboveKeepsFocusWithNoFade() {
        val c = start()
        walk("display")
        focusOn("batteryPercent")
        assertTrue(focused("batteryPercent"))
        val before = top("batteryPercent")
        insertBefore(c, "clock", row("navOrder", "display"), row("navButton", "display"))
        repeat(8) {
            frame()
            assertEquals(Tok.type_settingsItem_alpha, title("batteryPercent"), 0.005f)
        }
        assertTrue(top("batteryPercent") > before)
        assertTrue(focused("batteryPercent"))
        settle(600)
        assertTrue(focused("batteryPercent"))
        kit.tap("clock")
        val seen = (1..4).map {
            frame()
            title("clock")
        }
        assertTrue("the tapped title steps and holds through its fade: $seen", seen.all { abs(it - Tok.type_settingsItem_alpha) < 0.005f })
        settle(600)
        if (kit.sheet) rule.runOnIdle { shell.nav.pages.close() }
        settle(600)
        assertTrue(focused("clock"))
    }

    @Test
    fun rowsAddedThenRemovedKeepTheFocusedKey() {
        val c = start()
        walk("display")
        focusOn("batteryPercent")
        insertBefore(c, "clock", row("navOrder", "display"), row("navButton", "display"))
        settle(600)
        assertTrue(focused("batteryPercent"))
        drop(c, "navOrder", "navButton")
        settle(600)
        assertTrue(focused("batteryPercent"))
    }

    @Test
    fun aRemovedKeyFallsBackToItsIndexAndKeepsTheNewRow() {
        val c = start()
        walk("display")
        focusOn("clock")
        drop(c, "clock")
        settle(600)
        assertTrue(focused("batteryPercent"))
        insertBefore(c, "brightness", row("navOrder", "display"))
        settle(600)
        assertTrue(focused("batteryPercent"))
    }

    @Test
    fun theLastRowRemovedMovesFocusToTheNewLast() {
        val c = start()
        walk("power")
        focusOn("inlineRemote")
        drop(c, "inlineRemote")
        settle(600)
        assertTrue(focused("screenOffKeys"))
    }

    @Test
    fun aPivotInsertedBeforeKeepsTheShownPivotWithNoMotion() {
        val c = start()
        walk("power")
        schema(c) { rows -> listOf(row("extraRow", "extra")) + rows }
        repeat(20) {
            frame()
            assertTrue(exists("lockKnob"))
            assertTrue(still())
        }
        assertFalse(exists("extraRow"))
    }

    @Test
    fun aRemovedPivotShowsItsNeighbour() {
        val c = start()
        walk("connect")
        drop(c, "usbMode", "usbStorage")
        settle(1000)
        assertFalse(exists("usbMode"))
        assertTrue(exists("about"))
    }

    @Test
    fun eachPivotKeepsItsOwnFocus() {
        start()
        val at = top("outputPriority")
        focusOn("powerOnScale")
        walk("display")
        focusOn("scale")
        assertTrue(focused("scale"))
        walk("library")
        walk("effects")
        walk("output")
        assertTrue(focused("powerOnScale"))
        assertEquals(at, top("outputPriority"))
        walk("display")
        assertTrue(focused("scale"))
    }

    @Test
    fun aRangeEditWhoseRowLeavesEndsKeepingItsValue() {
        val c = start()
        val was = c.device.settings.values["balance"]
        tap("balance")
        assertTrue(kit.adjust)
        kit.step(0, false)
        settle(600)
        val stepped = c.device.settings.values["balance"]
        assertNotEquals(was, stepped)
        val sets = c.sent.count { it == "SET" }
        drop(c, "balance")
        settle(600)
        assertEquals(sets, c.sent.count { it == "SET" })
        assertEquals(stepped, c.device.settings.values["balance"])
        assertFalse(kit.adjust)
        Espresso.pressBack()
        settle(1000)
        assertEquals(Page.Home, shell.nav.top)
    }

    @Test
    fun pivotAndFocusSurviveRecreation() {
        val restore = StateRestorationTester(rule)
        val c = start(restore)
        walk("screens")
        focusOn("artistPhoto")
        restore.emulateSavedInstanceStateRestore()
        settle(1000)
        assertTrue(exists("artistPhoto"))
        insertBefore(c, "saverMode", row("navOrder", "screens"))
        settle(600)
        assertTrue(focused("artistPhoto"))
    }

    @Test
    fun aClearedSchemaDrawsNoStaleRows() {
        val c = start()
        walk("display")
        assertTrue(exists("brightness"))
        schema(c) { emptyList() }
        settle(600)
        assertFalse(exists("brightness"))
    }

    @Test
    fun aRefillWithoutTheHeldPivotShowsTheFirstPivot() {
        val c = start()
        walk("power")
        val all = c.device.schema.rows
        schema(c) { emptyList() }
        settle(600)
        schema(c) { all.filter { it.pivot != "power" } }
        settle(1000)
        assertEquals(0, kit.model.pivot)
        assertTrue(exists("outputPriority"))
    }

    @Test
    fun aRefillThatNamesTheHeldPivotShowsIt() {
        val c = start()
        walk("power")
        val all = c.device.schema.rows
        schema(c) { emptyList() }
        settle(600)
        schema(c) { all }
        settle(1000)
        assertEquals("power", kit.model.names[kit.model.pivot])
        assertTrue(exists("lockKnob"))
    }

    @Test
    fun aRangeEditWhoseRowMovesToAnotherPivotEnds() {
        val c = start()
        tap("balance")
        kit.step(0, false)
        settle(600)
        val sets = c.sent.count { it == "SET" }
        schema(c) { rows -> rows.map { if (it.key == "balance") it.copy(pivot = "display") else it } }
        settle(600)
        assertEquals(sets, c.sent.count { it == "SET" })
        Espresso.pressBack()
        settle(1000)
        assertEquals(Page.Home, shell.nav.top)
    }

    @Test
    fun twoLastRowsRemovedMoveTheFocusToTheNewLast() {
        val c = start()
        walk("power")
        focusOn("inlineRemote")
        drop(c, "inlineRemote", "screenOffKeys")
        settle(600)
        assertTrue(focused("lockKnob"))
    }

    @Test
    fun aSchemaArrivingAfterARestoreShowsTheSavedPivotWithNoMotion() {
        val restore = StateRestorationTester(rule)
        val c = start(restore)
        walk("power")
        val all = c.device.schema.rows
        schema(c) { emptyList() }
        restore.emulateSavedInstanceStateRestore()
        settle(1000)
        schema(c) { all }
        val seen = (1..30).mapNotNull {
            frame()
            assertFalse(exists("outputPriority") || exists("brightness") || exists("usbMode"))
            if (exists("lockKnob")) still() else null
        }
        assertTrue(seen.size >= 29)
        assertTrue(seen.all { it })
    }
}
