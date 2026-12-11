package net.seilent.funecomp.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

const val PICK_APP = "pick file"
const val SEND_APP = "send"
private const val CANCEL = "cancel"
private const val APPS_SHEET = "apps.sheet"

internal class AppItem(val title: String, val value: String, val tag: String, val info: Boolean = false, val tap: (Int) -> Unit = {})

internal fun appItems(ctx: Ctx, view: AppsView): List<AppItem> {
    return buildList {
        add(AppItem(PICK_APP, view.picked, "pick") { ctx.control.appFile() })
        if (view.send.isNotEmpty()) add(AppItem("app", view.send.removePrefix("app "), "send") {
            ctx.sheet.open("app", listOf(STOP_SENDING, CANCEL), owner = APPS_SHEET) { if (it == 0) ctx.control.appStop() }
        }) else if (view.picked.isNotEmpty()) add(AppItem(SEND_APP, "", "send") { ctx.control.appSend() })
        if (view.info.isNotEmpty()) add(AppItem(view.info, "", "info", info = true))
    }
}

internal fun appsModel(items: List<AppItem>, st: OwnState) = OwnModel("apps", items.mapIndexed { i, l -> OwnRow.Setting(l.title, l.value, focused = i == st.focus) })

@Composable
fun AppsPage(ctx: Ctx, view: AppsView) {
    val ui = LocalUi.current
    val list = rememberLazyListState()
    var focus by rememberSaveable { mutableStateOf("pick") }
    LaunchedEffect(ctx.device.hello, ctx.device.installer, ctx.nav.turning) {
        if (ctx.device.hello == null || ctx.device.installer != false || ctx.nav.top != Page.Apps || ctx.nav.pages.moving) return@LaunchedEffect
        ctx.sheet.closeIf(APPS_SHEET)
        ctx.nav.popPage()
    }
    LaunchedEffect(view.send.isEmpty()) { if (view.send.isEmpty()) ctx.sheet.closeIf(APPS_SHEET) }
    val items = appItems(ctx, view)
    val at = items.indexOfFirst { it.tag == focus }.coerceAtLeast(0)
    val own = LocalOwn.current
    SideEffect { own.focus = at }
    OwnList(list)
    HubPage("apps", { ctx.nav.pop() }) {
        Rows(ui.contentTop, list) {
            itemsIndexed(items, key = { _, l -> l.tag }) { i, l ->
                SettingsRow(l.title, l.value, Modifier.enter().testTag("apps.${l.tag}"), focused = at == i, info = l.info) {
                    own.focus = i
                    focus = l.tag
                    l.tap(i)
                }
            }
        }
    }
}
