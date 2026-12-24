package net.seilent.funecomp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.screens.settings.SettingPivot
import net.seilent.funekit.screens.settings.SettingsRows

const val LED = "led"
const val HOLD = "hold"
internal const val ROW_PAGE_PIVOT = ""
internal val ROW_PAGES = listOf(LED, HOLD)

internal fun DeviceState.rowPage(key: String): String? =
    schema.rows.firstOrNull { it.key == key }?.page?.takeIf { p -> p in ROW_PAGES && rowPages && schema.rows.any { it.pivot == p } }

private fun DeviceState.pagePivot(name: String): SettingPivot? {
    if (rowPage(name) != name) return null
    return SettingPivot(ROW_PAGE_PIVOT, schema.rows.filter { it.pivot == name }.map { settingRowOf(it) })
}

class PageRows(private val name: String, private val rows: DeviceRows, private val device: () -> DeviceState) : SettingsRows by rows {
    override val pivots: State<List<SettingPivot>> = derivedStateOf { listOfNotNull(device().pagePivot(name)) }
}

@Composable
internal fun rememberPageRows(ctx: Ctx, rows: DeviceRows, live: () -> DeviceState): Map<String, SettingsRows> {
    val now by rememberUpdatedState(ctx)
    val liveNow by rememberUpdatedState(live)
    val scope = rememberCoroutineScope()
    for (name in ROW_PAGES) {
        val page = Page.RowPage(name)
        val listed = ctx.device.rowPage(name) == name
        LaunchedEffect(listed) {
            if (listed || page !in now.nav.stack) return@LaunchedEffect
            if (now.nav.top == page && now.nav.pages.overlay == null) now.nav.pop() else now.nav.reset(now.nav.stack.filter { it != page })
        }
    }
    return remember(rows) {
        val send: (String, String) -> Unit = { k, v -> scope.launch(start = CoroutineStart.UNDISPATCHED) { rows.set(k, v) } }
        ROW_PAGES.associateWith { name -> if (name == LED) LedRows(rows, { liveNow() }) { key -> ledSheet(now, send, key) } else PageRows(name, rows) { liveNow() } }
    }
}
