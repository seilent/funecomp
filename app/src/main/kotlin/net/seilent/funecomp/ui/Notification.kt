package net.seilent.funecomp.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import net.seilent.funecomp.LinkNotice
import net.seilent.funekit.screens.settings.SettingKind
import net.seilent.funekit.screens.settings.SettingPivot
import net.seilent.funekit.screens.settings.SettingRow
import net.seilent.funekit.screens.settings.SettingsRows

const val NOTIFICATION = "notification"
internal const val LEVEL_KEY = "level"
internal const val NOTICE_KEY = "notice"
internal const val BELOW_LEVEL = "below level"
internal const val NOTICE_SUB = "android may stop funecomp in the background"
private const val DAP_BATTERY = "dap battery"
private const val LINK_NOTICE = "link notice"
private const val LEVEL_TITLE = "level"
private const val LEVEL_MIN = 5
private const val LEVEL_MAX = 50
private const val LEVEL_STEP = 5
private const val NO_PIVOT = ""
private val LEVELS = (LEVEL_MIN..LEVEL_MAX step LEVEL_STEP).toList()
private val LEVEL_VALUES = LEVELS.map { it.toString() }
private val LEVEL_WORDS = LEVELS.map(::percent)
private val BATTERY_VALUES = listOf(LinkNotice.ALWAYS, LinkNotice.BELOW, LinkNotice.OFF)
private val BATTERY_WORDS = listOf(LinkNotice.ALWAYS, BELOW_LEVEL, LinkNotice.OFF)

private fun percent(v: Int) = "$v%"

internal fun notificationRows(battery: String, level: Int): List<SettingRow> = buildList {
    val b = BATTERY_VALUES.indexOf(if (battery == LinkNotice.ALWAYS || battery == LinkNotice.OFF) battery else LinkNotice.BELOW)
    add(SettingRow(LinkNotice.BATTERY, DAP_BATTERY, BATTERY_WORDS[b], SettingKind.Choice, values = BATTERY_VALUES, words = BATTERY_WORDS, at = b, focus = b))
    val l = LEVELS.indexOf(level)
    if (BATTERY_VALUES[b] == LinkNotice.BELOW) add(SettingRow(LEVEL_KEY, LEVEL_TITLE, percent(level), SettingKind.Choice, values = LEVEL_VALUES, words = LEVEL_WORDS, at = l, focus = l.coerceAtLeast(0)))
    add(SettingRow(NOTICE_KEY, LINK_NOTICE, "", SettingKind.Action, sub = NOTICE_SUB))
}

class NotificationRows(private val control: Control) : SettingsRows {
    override val pivots: State<List<SettingPivot>> = derivedStateOf { listOf(SettingPivot(NO_PIVOT, notificationRows(control.notifyBattery(), control.notifyLevel()))) }

    override suspend fun set(key: String, value: String): Boolean {
        when (key) {
            LinkNotice.BATTERY -> if (value != control.notifyBattery()) control.notifyBattery(value)
            LEVEL_KEY -> {
                val pct = value.toIntOrNull() ?: return false
                if (pct != control.notifyLevel()) control.notifyLevel(pct)
            }
            else -> return false
        }
        return true
    }

    override fun action(key: String) {
        if (key == NOTICE_KEY) control.openLinkNotice()
    }
}
