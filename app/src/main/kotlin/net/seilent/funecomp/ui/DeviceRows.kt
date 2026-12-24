package net.seilent.funecomp.ui

import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.suspendCancellableCoroutine
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.screens.music.nowplaying.AdjustCol
import net.seilent.funekit.screens.settings.SettingAdjust
import net.seilent.funekit.screens.settings.SettingPivot
import net.seilent.funekit.screens.settings.SettingRow
import net.seilent.funekit.screens.settings.SettingsRows
import kotlin.coroutines.resume

private const val BALANCE_KEY = "balance"
private const val ACCENT_KEY = "accentHue"
private const val ACCENT_OFF_KEY = "accentOff"
private const val SLEEP_KEY = "sleep"
private val OPENED = setOf(SLEEP_KEY, "dateTime", "about")
private const val LEFT_DB = "left db"
private const val RIGHT_DB = "right db"

private fun halfDb(h: Int): String {
    val n = if (h < 0) -h else h
    return (if (h < 0) "-" else "") + (n / 2) + (if (n % 2 == 1) ".5" else ".0")
}

internal const val BALANCE_UNIT = "db"

internal const val BALANCE_ENTRY_MAX = 6

internal fun balanceTitle(side: Int) = if (side == 0) LEFT_DB else RIGHT_DB

internal fun balanceStart(level: Int, side: Int) = halfDb(if (side == 0) (if (level > 0) -level else 0) else (if (level < 0) level else 0))

internal fun balanceRange(lim: Int) = "${-lim / 2} to 0 $BALANCE_UNIT"

internal fun balanceTyped(text: String, side: Int, level: Int, lim: Int): Int? {
    val t = text.trim()
    if (t.isEmpty() || t.any { it !in "0123456789.-" }) return null
    val v = t.toDoubleOrNull() ?: return null
    if (v > 0 || v < -lim / 2.0) return null
    val h = -Math.round(-v * 2).toInt()
    return if (side == 0) (if (h < 0) -h else if (level > 0) 0 else level) else (if (h < 0) h else if (level < 0) 0 else level)
}

class DeviceRows(
    private val device: () -> DeviceState,
    private val control: Control,
    minutes: () -> Int = { 0 },
    private val opens: (String) -> Unit = {},
    private val typed: (SettingRow, Int) -> Unit = { _, _ -> },
    private val toast: (String, String) -> Unit = { _, _ -> },
    private val picks: (String, String?, String, Boolean) -> Unit = { _, _, _, _ -> },
) : SettingsRows {
    override val pivots: State<List<SettingPivot>> = derivedStateOf { device().settingPivots(minutes()) }

    private fun row(key: String): Row? = device().schema.rows.firstOrNull { it.key == key }

    private val sent = HashMap<String, Pair<String, Long>>()

    private fun asked(key: String): String? = sent[key]?.takeIf { (_, at) -> SystemClock.uptimeMillis() - at < Proto.requestTimeoutMs }?.first

    private fun settled(key: String, now: String?) = asked(key).let { it == null || it == now }

    private fun send(key: String, value: String): (Int?) -> Unit {
        val mine = value to SystemClock.uptimeMillis()
        sent[key] = mine
        return { code -> if (code != null && code >= 0) sent.remove(key, mine) }
    }

    private fun refused(r: Row?, code: Int?) {
        r?.refused(code)?.let { toast(it.field, it.range) }
    }

    override fun open(row: SettingRow): Boolean {
        if (row.key !in OPENED && device().eqStage(row.key) == null && device().rowPage(row.key) == null) return false
        if (row.key == SLEEP_KEY && !row.editable) return false
        opens(row.key)
        return true
    }

    override suspend fun set(key: String, value: String): Boolean {
        val d = device()
        val off = d.settings.values[ACCENT_OFF_KEY] == "on"
        val now = if (key == ACCENT_KEY && off) ACCENT_OFF_WORD else d.settings.values[key]
        if (value == now && settled(key, now) && (key == ACCENT_KEY || row(key)?.kind != Enums.RowKind.range)) return true
        val values = when {
            key != ACCENT_KEY -> listOf(key to value)
            value == ACCENT_OFF_WORD -> listOf(ACCENT_OFF_KEY to "on")
            off || asked(key) == ACCENT_OFF_WORD -> listOf(key to value, ACCENT_OFF_KEY to "off")
            else -> listOf(key to value)
        }
        val ended = send(key, value)
        val code = suspendCancellableCoroutine { c -> control.set(values) { c.resume(it) } }
        ended(code)
        refused(row(key), code)
        return code == null
    }

    override fun action(key: String) {
        row(key)?.actionCmd()?.let { control.action(it) }
    }

    override fun draft(key: String, value: String) {
        val r = row(key) ?: return
        val (kind, role) = draftKind(key) ?: return
        val now = device().settings.values[key]
        picks(key, now, value, false)
        if (now == value && settled(key, now)) return
        val ended = send(key, value)
        control.draft(kind, value = value, role = role, pending = { toast((r.label ?: key).lowercase(), DeviceState.CONFIRM) }) { code, _ ->
            ended(code)
            refused(r, code)
            if (code != null) picks(key, now, value, true)
        }
    }

    override fun adjust(row: SettingRow, level: Int): SettingAdjust? {
        if (row.key != BALANCE_KEY) return null
        val lim = row.max
        val cols = listOf(
            AdjustCol(halfDb(if (level > 0) -level else 0), LEFT_DB, level > 0, level >= 0 && level < lim),
            AdjustCol(halfDb(if (level < 0) level else 0), RIGHT_DB, level < 0, level <= 0 && level > -lim),
        )
        return SettingAdjust(cols, row.title.lowercase(), balanceText(level))
    }

    override fun hasEntry(row: SettingRow): Boolean = row.key == BALANCE_KEY

    override fun entry(row: SettingRow, side: Int) = typed(row, side)
}
