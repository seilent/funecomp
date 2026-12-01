package net.seilent.funecomp

import android.content.Context
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.ui.batteryText

object LinkNotice {
    const val BATTERY = "notifyBattery"
    const val BATTERY_LEVEL = "notifyBatteryLevel"
    const val ALWAYS = "always"
    const val BELOW = "below"
    const val OFF = "off"
    const val LEVEL = 15

    fun battery(c: Context): String = prefs(c).getString(BATTERY, null) ?: BELOW

    fun battery(c: Context, value: String) = prefs(c).edit().putString(BATTERY, value).apply()

    fun level(c: Context): Int = prefs(c).getInt(BATTERY_LEVEL, LEVEL)

    fun level(c: Context, value: Int) = prefs(c).edit().putInt(BATTERY_LEVEL, value).apply()

    fun shows(battery: String, level: Int, pct: Int?): Boolean = when {
        pct == null || battery == OFF -> false
        battery == ALWAYS -> true
        else -> pct <= level
    }

    fun text(status: String, st: State, battery: String, level: Int, send: String? = null): String {
        val head = if (send == null) status else "$status, $send"
        return if (shows(battery, level, st.battery)) "$head, dap ${batteryText(st)}" else head
    }

    private fun prefs(c: Context) = c.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
}
