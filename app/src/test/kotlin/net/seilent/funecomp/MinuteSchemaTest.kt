package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Roles
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h600dp-420dpi")
class MinuteSchemaTest {
    @get:Rule
    val rule = createComposeRule()

    private val shell = Shell(Nav(listOf(Page.Home, Page.Settings)))
    private var t = 0L

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private val kit = KitSettings(rule) { shell }

    private fun top(key: String): Int {
        val m = kit.model
        val p = m.pivot
        return m.tops(p)[m.rows(p).indexOfFirst { it.key == key }] - m.pane(p).px
    }

    private fun scrobbleFocused() = assertEquals(Roles.pageRowTitle.alpha, kit.look("scrobble").title, 0.005f)

    private fun minutes(c: SimControl, start: () -> Unit, check: (Int) -> Unit) {
        c.draft(Enums.DraftKind.clock, unixS = 1767225600, zoneS = 0) { _, _ -> }
        c.tick()
        rule.mainClock.autoAdvance = false
        rule.setContent { Box(Modifier.requiredSize(411.dp, 600.dp)) { App(c.device, LinkView(Phase.LIVE), c, shell) } }
        settle(1000)
        kit.pivot("system")
        settle(1000)
        assertEquals("2026-01-01 00:00", kit.value("dateTime"))
        kit.show("about")
        settle(600)
        kit.tap("scrobble")
        settle(1000)
        assertTrue(kit.sheet)
        val title = kit.menu.title
        val focus = kit.menu.focus.row
        val row = top("scrobble")
        scrobbleFocused()
        val scrolled = top("dateTime")
        val strip = kit.model.names to kit.model.pivot
        start()
        for (m in 1..5) {
            t += 60_000
            c.tick()
            repeat(8) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                scrobbleFocused()
            }
            settle(600)
            check(m)
            assertEquals("2026-01-01 00:0$m", kit.value("dateTime"))
            assertTrue(kit.sheet)
            assertEquals(title, kit.menu.title)
            assertEquals(row, top("scrobble"))
            scrobbleFocused()
            assertEquals(scrolled, top("dateTime"))
            assertEquals(strip, kit.model.names to kit.model.pivot)
            assertEquals(focus, kit.menu.focus.row)
        }
    }

    @Test
    fun aMinuteGivesABit30AppLiveAndNoSchema() {
        val c = SimControl("v1", now = { t })
        var rev = 0L
        var live = 0L
        var schemas = 0
        minutes(c, {
            rev = c.device.schema.rev!!
            live = c.device.liveRows.rev
            schemas = c.pushed.count { it == Msg.SCHEMA }
        }) { m ->
            assertEquals(rev, c.device.schema.rev)
            assertEquals(live + m, c.device.liveRows.rev)
            assertEquals(schemas, c.pushed.count { it == Msg.SCHEMA })
        }
    }

    @Test
    fun aMinuteSchemaKeepsTheSheetForAnAppWithoutBit30() {
        val c = SimControl("v1", now = { t }, appFeatures = LINK_FEATURES and Groups.mask("liveRows").inv())
        var rev = 0L
        minutes(c, { rev = c.device.schema.rev!! }) { m ->
            assertEquals(rev + m, c.device.schema.rev)
            assertEquals(-1L, c.device.liveRows.rev)
        }
    }
}
