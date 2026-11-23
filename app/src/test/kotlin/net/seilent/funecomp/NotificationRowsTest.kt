package net.seilent.funecomp

import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.ui.BELOW_LEVEL
import net.seilent.funecomp.ui.LEVEL_KEY
import net.seilent.funecomp.ui.NOTICE_KEY
import net.seilent.funecomp.ui.NOTICE_SUB
import net.seilent.funecomp.ui.NotificationRows
import net.seilent.funecomp.ui.notificationRows
import net.seilent.funekit.screens.settings.SettingKind
import net.seilent.funekit.screens.settings.SettingRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationRowsTest {
    private fun keys(battery: String) = notificationRows(battery, LinkNotice.LEVEL).map { it.key }

    private fun NotificationRows.row(key: String): SettingRow = pivots.value.flatMap { it.rows }.single { it.key == key }

    private fun NotificationRows.listed(): List<String> = pivots.value.single().rows.map { it.key }

    @Test
    fun theLevelRowIsListedOnlyUnderBelowLevel() {
        assertEquals(listOf(LinkNotice.BATTERY, LEVEL_KEY, NOTICE_KEY), keys(LinkNotice.BELOW))
        assertEquals(listOf(LinkNotice.BATTERY, NOTICE_KEY), keys(LinkNotice.ALWAYS))
        assertEquals(listOf(LinkNotice.BATTERY, NOTICE_KEY), keys(LinkNotice.OFF))
        val rows = notificationRows(LinkNotice.BELOW, 30)
        assertEquals(BELOW_LEVEL, rows[0].value)
        assertEquals(1, rows[0].at)
        assertEquals(SettingKind.Choice, rows[0].kind)
        assertEquals(listOf(LinkNotice.ALWAYS, LinkNotice.BELOW, LinkNotice.OFF), rows[0].values)
        assertEquals(listOf(LinkNotice.ALWAYS, BELOW_LEVEL, LinkNotice.OFF), rows[0].words)
        assertEquals("30%", rows[1].value)
        assertEquals(SettingKind.Choice, rows[1].kind)
        assertEquals((5..50 step 5).map { it.toString() }, rows[1].values)
        assertEquals((5..50 step 5).map { "$it%" }, rows[1].words)
        assertEquals(listOf(5, 5), listOf(rows[1].at, rows[1].focus))
        assertEquals(listOf(2, 2), notificationRows(LinkNotice.BELOW, LinkNotice.LEVEL)[1].let { listOf(it.at, it.focus) })
        assertEquals(listOf(-1, 0), notificationRows(LinkNotice.BELOW, 17)[1].let { listOf(it.at, it.focus) })
        assertEquals(LinkNotice.ALWAYS, notificationRows(LinkNotice.ALWAYS, 30)[0].value)
        assertEquals(LinkNotice.OFF, notificationRows(LinkNotice.OFF, 30)[0].value)
        assertEquals(BELOW_LEVEL, notificationRows("later", 30)[0].value)
    }

    @Test
    fun aSetLevelComesBackAfterAlways() {
        val c = SimControl("v1")
        val rows = NotificationRows(c)
        assertTrue(runBlocking { rows.set(LEVEL_KEY, "30") })
        assertEquals(30, c.notifyLevelValue)
        assertTrue(runBlocking { rows.set(LinkNotice.BATTERY, LinkNotice.ALWAYS) })
        assertEquals(LinkNotice.ALWAYS, c.notifyBatteryValue)
        assertEquals(listOf(LinkNotice.BATTERY, NOTICE_KEY), rows.listed())
        assertTrue(runBlocking { rows.set(LinkNotice.BATTERY, LinkNotice.BELOW) })
        assertEquals(LinkNotice.BELOW, c.notifyBatteryValue)
        assertEquals(30, c.notifyLevelValue)
        assertEquals("30%", rows.row(LEVEL_KEY).value)
        assertEquals(5, rows.row(LEVEL_KEY).at)
    }

    @Test
    fun aPickedLevelWordStoresItsValue() {
        val c = SimControl("v1")
        val rows = NotificationRows(c)
        val level = rows.row(LEVEL_KEY)
        assertEquals("15%", level.value)
        assertTrue(runBlocking { rows.set(LEVEL_KEY, level.values[level.words.indexOf("40%")]) })
        assertEquals(40, c.notifyLevelValue)
        assertEquals("40%", rows.row(LEVEL_KEY).value)
        assertEquals(7, rows.row(LEVEL_KEY).at)
        assertFalse(runBlocking { rows.set(LEVEL_KEY, "40%") })
        assertEquals(40, c.notifyLevelValue)
    }

    @Test
    fun theLinkNoticeRowIsAnActionWithTheSubLineUnderEveryChoiceAndOpensTheChannelSettings() {
        assertEquals("android may stop funecomp in the background", NOTICE_SUB)
        for (battery in listOf(LinkNotice.ALWAYS, LinkNotice.BELOW, LinkNotice.OFF)) {
            val row = notificationRows(battery, LinkNotice.LEVEL).last()
            assertEquals(listOf(NOTICE_KEY, "link notice", ""), listOf(row.key, row.title, row.value))
            assertEquals(SettingKind.Action, row.kind)
            assertEquals(NOTICE_SUB, row.sub)
            assertEquals(emptyList<String>(), row.values)
            assertFalse(row.editable)
        }
        val c = SimControl("v1")
        val rows = NotificationRows(c)
        assertEquals(NOTICE_SUB, rows.row(NOTICE_KEY).sub)
        rows.action(NOTICE_KEY)
        assertEquals(1, c.noticeOpens)
        rows.action(LEVEL_KEY)
        rows.action(LinkNotice.BATTERY)
        assertFalse(runBlocking { rows.set(NOTICE_KEY, "hidden") })
        assertEquals(1, c.noticeOpens)
    }
}
