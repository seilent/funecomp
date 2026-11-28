package net.seilent.funecomp

import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.EqForm
import net.seilent.funecomp.state.Rows
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.DeviceRows
import net.seilent.funecomp.ui.settingsPivots
import net.seilent.funecomp.ui.word
import net.seilent.funekit.screens.settings.SettingFlag
import net.seilent.funekit.screens.settings.SettingKind
import net.seilent.funekit.screens.settings.SettingRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceRowsTest {
    private val kinds = mapOf(
        Enums.RowKind.choice to SettingKind.Choice,
        Enums.RowKind.steps to SettingKind.Steps,
        Enums.RowKind.range to SettingKind.Range,
        Enums.RowKind.toggle to SettingKind.Toggle,
        Enums.RowKind.action to SettingKind.Action,
        Enums.RowKind.draft to SettingKind.Draft,
        Enums.RowKind.info to SettingKind.Info,
    )

    private fun DeviceRows.row(key: String): SettingRow = pivots.value.flatMap { it.rows }.single { it.key == key }

    @Test
    fun everyBoardsRowsKeepTheirPivotKindAndFlags() {
        for (board in listOf("v1", "r1", "ap80")) {
            val c = SimControl(board)
            val rows = DeviceRows({ c.device }, c)
            val schema = c.device.schema.rows
            assertEquals(board, settingsPivots(schema), rows.pivots.value.map { it.name })
            for (p in rows.pivots.value) for (r in p.rows) {
                val s = schema.firstOrNull { it.key == r.key } ?: continue
                assertEquals("$board ${r.key}", s.pivot, p.name)
                assertEquals("$board ${r.key}", kinds[s.kind], r.kind)
                assertEquals("$board ${r.key}", Rows.readOnly(s), SettingFlag.ReadOnly in r.flags)
                assertEquals("$board ${r.key}", Enums.RowFlag.boardOnly in s.flags, SettingFlag.BoardOnly in r.flags)
            }
            assertTrue(board, rows.pivots.value.flatMap { it.rows }.any { it.key == "about" })
        }
    }

    @Test
    fun aSetIsTrueOnlyWhenTheDapTookItAndTheValueIsInTheRowsWhenItReturns() {
        val c = SimControl("v1")
        val rows = DeviceRows({ c.device }, c)
        assertTrue(runBlocking { rows.set("scrobble", "off") })
        assertEquals("off", c.device.settings.values["scrobble"])
        assertEquals(c.device.schema.rows.single { it.key == "scrobble" }.word("off"), rows.row("scrobble").value)
        assertTrue(runBlocking { rows.set("balance", "3") })
        assertEquals(3, rows.row("balance").level)
    }

    @Test
    fun aRefusedOrUnsentSetIsFalseAndARefusalShowsItsToast() {
        val toasts = ArrayList<Pair<String, String>>()
        val c = SimControl("v1", faults = listOf("fail=SET:${Err.refused}:1"))
        val rows = DeviceRows({ c.device }, c, toast = { a, b -> toasts += a to b })
        assertFalse(runBlocking { rows.set("scrobble", "off") })
        assertEquals(listOf("scrobble" to "refused on the dap"), toasts)
        val bad = SimControl("v1", faults = listOf("fail=SET:${Err.badValue}:1"))
        assertFalse(runBlocking { DeviceRows({ bad.device }, bad).set("balance", "3") })
        val down = SimControl("v1")
        val unsent = object : Control by down {
            override fun set(values: List<Pair<String, String>>, done: (Int?) -> Unit) = done(-1)
        }
        assertFalse(runBlocking { DeviceRows({ down.device }, unsent).set("scrobble", "off") })
    }

    @Test
    fun theAccentRowFoldsAccentOffIntoItsFirstSwatch() {
        val c = SimControl("v1")
        val rows = DeviceRows({ c.device }, c)
        assertTrue(rows.pivots.value.flatMap { it.rows }.none { it.key == "accentOff" })
        val accent = rows.row("accentHue")
        assertEquals("off", accent.values.first())
        assertEquals(accent.values, accent.words)
        assertEquals(accent.values.size, accent.swatches.size)
        assertEquals(accent.values.indexOf(c.device.settings.values["accentHue"]), accent.at)
        assertTrue(runBlocking { rows.set("accentHue", "off") })
        assertEquals("accentOff=on\n", c.setTexts.last())
        assertEquals(0, rows.row("accentHue").at)
        assertTrue(runBlocking { rows.set("accentHue", "120") })
        assertEquals("accentHue=120\naccentOff=off\n", c.setTexts.last())
        assertTrue(runBlocking { rows.set("accentHue", "130") })
        assertEquals("accentHue=130\n", c.setTexts.last())
        assertEquals(accent.values.indexOf("130"), rows.row("accentHue").at)
    }

    @Test
    fun aPickOfTheValueAlreadySetSendsNothing() {
        val c = SimControl("v1")
        val rows = DeviceRows({ c.device }, c)
        assertTrue(runBlocking { rows.set("scrobble", c.device.settings.values["scrobble"]!!) })
        assertTrue(runBlocking { rows.set("accentHue", c.device.settings.values["accentHue"]!!) })
        assertTrue(c.setTexts.isEmpty())
        assertTrue(runBlocking { rows.set("accentHue", "off") })
        assertTrue(runBlocking { rows.set("accentHue", "off") })
        assertEquals(listOf("accentOff=on\n"), c.setTexts)
        rows.draft("usbMode", c.device.settings.values["usbMode"]!!)
        assertTrue(c.draftBodies.isEmpty())
    }

    @Test
    fun aPeerWithNoAccentOffRowGetsNoOffSwatch() {
        val c = SimControl("v1", faults = listOf("rows-off=accentOff"))
        assertTrue(c.device.schema.rows.none { it.key == "accentOff" })
        val accent = DeviceRows({ c.device }, c).row("accentHue")
        assertTrue("off" !in accent.values)
        assertEquals(accent.values.indexOf(c.device.settings.values["accentHue"]), accent.at)
    }

    @Test
    fun theBalanceAdjustReadsItsLevelArgument() {
        val c = SimControl("v1")
        val rows = DeviceRows({ c.device }, c)
        val balance = rows.row("balance")
        assertEquals(0, balance.level)
        val a = rows.adjust(balance, 3)!!
        assertEquals(listOf("-1.5", "0.0"), a.cols.map { it.num })
        assertEquals(listOf("left db", "right db"), a.cols.map { it.label })
        assertEquals(listOf(true, false), a.cols.map { it.up })
        assertEquals(listOf(true, false), a.cols.map { it.down })
        assertEquals("balance", a.line1)
        assertEquals("r 1.5 db", a.line2)
        val l = rows.adjust(balance, -balance.max)!!
        assertEquals(listOf("0.0", "-${balance.max / 2}.0"), l.cols.map { it.num })
        assertEquals(listOf(false, false), l.cols.map { it.down })
        assertEquals("center", rows.adjust(balance, 0)!!.line2)
        assertTrue(rows.hasEntry(balance))
        assertNull(rows.adjust(rows.row("scrobble"), 0))
        assertFalse(rows.hasEntry(rows.row("scrobble")))
    }

    @Test
    fun onlyTheSleepClockAboutLedAndEqRowsOpenTheirOwnSheetsOrPages() {
        val c = SimControl("v1")
        val opened = ArrayList<String>()
        val rows = DeviceRows({ c.device }, c, opens = { opened += it })
        val all = rows.pivots.value.flatMap { it.rows }
        val taken = all.filter { rows.open(it) }.map { it.key }.toSet()
        val eq = setOf("eq") + if (c.device.eqForm == EqForm.STAGES) setOf("eqEar") else emptySet()
        assertEquals(setOf("sleep", "dateTime", "about", "led") + eq, taken)
        assertEquals(taken, opened.toSet())
        assertTrue(c.setTexts.isEmpty())
    }

    @Test
    fun aSleepRowThatCannotBeEditedAnswersFalseAndOpensNothing() {
        val c = SimControl("v1")
        val opened = ArrayList<String>()
        val rows = DeviceRows({ c.device }, c, opens = { opened += it })
        assertFalse("no values", rows.open(SettingRow("sleep", "SLEEP TIMER", "", SettingKind.Draft)))
        assertFalse("read only", rows.open(SettingRow("sleep", "SLEEP TIMER", "off", SettingKind.Draft, values = listOf("off", "15"), flags = setOf(SettingFlag.ReadOnly))))
        assertTrue(opened.isEmpty())
        assertTrue("premise: an editable one opens its sheet", rows.open(SettingRow("sleep", "SLEEP TIMER", "off", SettingKind.Draft, values = listOf("off", "15"))))
        assertEquals(listOf("sleep"), opened)
    }

    @Test
    fun anActionAndADraftGoThroughTheControl() {
        val c = SimControl("v1")
        val toasts = ArrayList<Pair<String, String>>()
        val rows = DeviceRows({ c.device }, c, toast = { a, b -> toasts += a to b })
        rows.action("rescan")
        assertEquals(listOf(Enums.ActionCmd.rescan to null), c.actions)
        rows.draft("btCodec", "aac")
        assertEquals(Enums.DraftKind.btCodec, c.draftBodies.single().int(Tags.Draft.kind))
        rows.action("scrobble")
        rows.draft("scrobble", "on")
        assertEquals(1, c.actions.size)
        assertEquals(1, c.draftBodies.size)
        val p = SimControl("v1", faults = listOf("draftpending"))
        DeviceRows({ p.device }, p, toast = { a, b -> toasts += a to b }).draft("usbMode", "mtp")
        assertEquals("usb mode" to "confirm on the dap", toasts.single())
    }
}
