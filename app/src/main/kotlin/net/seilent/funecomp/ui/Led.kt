package net.seilent.funecomp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.screens.settings.SettingPivot
import net.seilent.funekit.screens.settings.SettingRow
import net.seilent.funekit.screens.settings.SettingsModel
import net.seilent.funekit.screens.settings.SettingsRows

const val LED = "led"
private const val LED_KEY = "led"
private const val LED_PIVOT = ""
private const val LEVEL = "level"
private const val COLOR = "color"
private const val BRIGHTNESS = "brightness"
private const val LEVEL_SUFFIX = "Level"

internal fun DeviceState.rowPage(key: String): String? =
    schema.rows.firstOrNull { it.key == key }?.page?.takeIf { p -> rowPages && schema.rows.any { it.pivot == p } }

private fun DeviceState.ledStates(): List<Row> {
    val page = schema.rows.filter { it.pivot == LED }
    val levels = page.mapNotNull { it.key?.plus(LEVEL_SUFFIX) }.toSet()
    return page.filter { it.key !in levels }
}

private fun DeviceState.ledLevel(key: String): Row? = schema.rows.firstOrNull { it.pivot == LED && it.key == key + LEVEL_SUFFIX }

private fun DeviceState.ledPivot(): SettingPivot? {
    if (rowPage(LED_KEY) != LED) return null
    val level = schema.rows.firstOrNull { it.key == LED_KEY } ?: return null
    return SettingPivot(LED_PIVOT, listOf(settingRowOf(level).copy(title = LEVEL, sub = null)) + ledStates().map { settingRowOf(it).copy(sub = null) })
}

class LedRows(private val rows: DeviceRows, private val device: () -> DeviceState, private val opens: (String) -> Unit) : SettingsRows by rows {
    override val pivots: State<List<SettingPivot>> = derivedStateOf { listOfNotNull(device().ledPivot()) }

    override fun open(row: SettingRow): Boolean {
        if (row.key == LED_KEY) return false
        opens(row.key)
        return true
    }
}

private class LedOpen(val state: Row, val level: Row?) {
    val parts: List<Row> get() = listOfNotNull(state, level)
}

private class LedEdit {
    var key: String? = null
}

private fun Shell.ledModel(): SettingsModel? = nav.pages.pages.filterIsInstance<Screen.Settings>().lastOrNull { it.id.header == LED }?.let { models[it.entry] as? SettingsModel }

private fun ledSheet(ctx: Ctx, send: (String, String) -> Unit, key: String, focus: Int = 0) {
    val d = ctx.live()
    val state = d.ledStates().firstOrNull { it.key == key } ?: return
    val owner = LedOpen(state, d.ledLevel(key))
    val parts = owner.parts
    ctx.sheet.open(
        (state.label ?: key).lowercase(),
        listOfNotNull(COLOR, BRIGHTNESS.takeIf { owner.level != null }),
        focus.coerceIn(0, parts.lastIndex),
        owner = owner,
        itemValues = { parts.map { r -> r.word(ctx.live().settings.values[r.key]) } },
    ) { i -> ledValue(ctx, send, owner, i) }
}

private fun ledValue(ctx: Ctx, send: (String, String) -> Unit, owner: LedOpen, i: Int) {
    val r = owner.parts.getOrNull(i) ?: return
    val key = r.key ?: return
    val back = { ledSheet(ctx, send, owner.state.key ?: key, i) }
    val sel = r.selector(ctx.live().settings.values[key], 0)
    ctx.sheet.open(if (i == 0) COLOR else BRIGHTNESS, sel.items, sel.focus, onDismiss = back, owner = owner, mark = { r.values.indexOf(ctx.live().settings.values[key]) }) { k ->
        r.values.getOrNull(k)?.let { send(key, it) }
        back()
    }
}

@Composable
internal fun rememberLedRows(ctx: Ctx, shell: Shell, rows: DeviceRows, live: () -> DeviceState): LedRows {
    val now by rememberUpdatedState(ctx)
    val liveNow by rememberUpdatedState(live)
    val scope = rememberCoroutineScope()
    val edit = remember { LedEdit() }
    val listed = ctx.device.rowPage(LED_KEY) == LED
    LaunchedEffect(shell) {
        snapshotFlow { shell.sheet.shown to shell.sheet.opened }.collect { (shown, _) ->
            val m = shell.ledModel() ?: return@collect
            val key = (shell.sheet.owner as? LedOpen)?.takeIf { shown }?.state?.key
            if (key != null) m.edit(key, false) else if (edit.key != null && m.editing == edit.key) m.endEdit()
            edit.key = key
        }
    }
    LaunchedEffect(listed) {
        if (listed || Page.Led !in now.nav.stack) return@LaunchedEffect
        if (now.nav.top == Page.Led && now.nav.pages.overlay == null) now.nav.pop() else now.nav.reset(now.nav.stack.filter { it != Page.Led })
    }
    return remember(rows) {
        val send: (String, String) -> Unit = { k, v -> scope.launch(start = CoroutineStart.UNDISPATCHED) { rows.set(k, v) } }
        LedRows(rows, { liveNow() }) { key -> ledSheet(now, send, key) }
    }
}
