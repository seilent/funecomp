package net.seilent.funecomp

import android.content.Context
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.ui.OFF
import net.seilent.funecomp.ui.ON
import net.seilent.funecomp.ui.Phase

object AutoUpdate {
    private const val PREFS = "player"
    private const val ASKED = "asked."

    fun due(c: Context, d: DeviceState): String? {
        val unit = Remote.linkSpec ?: return null
        if (Remote.phase != Phase.LIVE || d.schema.rows.none { it.key == Firmwares.AUTO_UPDATE }) return null
        val p = prefs(c)
        if (p.getBoolean(ASKED + unit, false)) return null
        return when (d.settings.values[Firmwares.AUTO_UPDATE]) {
            OFF -> unit
            ON -> {
                p.edit().putBoolean(ASKED + unit, true).apply()
                null
            }
            else -> null
        }
    }

    fun opened(c: Context, unit: String) = prefs(c).edit().putBoolean(ASKED + unit, true).apply()

    fun asking(on: Boolean) {
        if (Players.asking != on) Players.asking = on
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
