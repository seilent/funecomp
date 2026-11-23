package net.seilent.funecomp

import net.seilent.funecomp.proto.State
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkNoticeTest {
    private fun text(battery: String, pct: Int?, level: Int = LinkNotice.LEVEL, charging: Boolean? = null) = LinkNotice.text("connected", State(battery = pct, charging = charging), battery, level)

    @Test
    fun theDefaultLevelShowsTheBatteryAtFifteenAndHidesItAtSixteen() {
        assertEquals("connected", text(LinkNotice.BELOW, 16))
        assertEquals("connected, dap 15%", text(LinkNotice.BELOW, 15))
        assertEquals("connected, dap 14%", text(LinkNotice.BELOW, 14))
    }

    @Test
    fun chargingChangesNeitherSide() {
        assertEquals("connected", text(LinkNotice.BELOW, 16, charging = true))
        assertEquals("connected, dap 15% charging", text(LinkNotice.BELOW, 15, charging = true))
        assertEquals("connected, dap 87% charging", text(LinkNotice.ALWAYS, 87, charging = true))
    }

    @Test
    fun alwaysShowsEveryLevelAndOffNone() {
        assertEquals("connected, dap 87%", text(LinkNotice.ALWAYS, 87))
        assertEquals("connected, dap 100%", text(LinkNotice.ALWAYS, 100, level = 5))
        assertEquals("connected", text(LinkNotice.OFF, 5))
        assertEquals("connected", text(LinkNotice.OFF, 87, level = 50))
    }

    @Test
    fun aSetLevelMovesTheBoundary() {
        assertEquals("connected, dap 30%", text(LinkNotice.BELOW, 30, level = 30))
        assertEquals("connected", text(LinkNotice.BELOW, 31, level = 30))
        assertEquals("connected", text(LinkNotice.BELOW, 6, level = 5))
        assertEquals("connected, dap 5%", text(LinkNotice.BELOW, 5, level = 5))
    }

    @Test
    fun anUnknownStoredChoiceReadsAsBelowLevel() {
        assertEquals("connected, dap 15%", text("later", 15))
        assertEquals("connected", text("later", 16))
    }

    @Test
    fun noBatteryReadShowsNoBattery() {
        assertEquals("connected", text(LinkNotice.ALWAYS, null))
        assertEquals("connected", text(LinkNotice.BELOW, null))
    }
}
