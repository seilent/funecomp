package net.seilent.funecomp.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.PushGate
import java.util.Locale

private const val CANCEL = "cancel"
private const val READY = "ready on the dap"
internal const val PATH = "settings > system > about"
const val UNSIGNED_RELEASE = "unsigned release"
const val UNSIGNED_FIRMWARE = "unsigned firmware"
const val PICK_ONE = "pick one image and its signature"
const val CARD_FULL = "card full"
private const val FROM_CARD = "update from the card"
private const val PICK_HINT = "pick the image and its signature"
private const val FIRMWARE_SHEET = "firmware.sheet"
private const val SEND_SHEET = "firmware.send"
internal const val STOP_SENDING = "stop sending"

@Immutable
data class FirmwareView(
    val status: String = "",
    val info: String = "",
    val tag: String? = null,
    val size: Long = 0,
    val newer: Boolean? = null,
    val downloading: Boolean = false,
    val download: String = "",
    val ready: Boolean = false,
    val signed: Boolean = false,
    val sigListed: Boolean = false,
    val checkDaily: Boolean = true,
    val prereleases: Boolean = true,
    val send: String = "",
    val pickedName: String = "",
    val pickedSize: Long = 0,
    val need: Long = 0,
    val kind: SendKind = SendKind.Image,
    val sent: Long = 0,
    val total: Long = 0,
    val paused: Boolean = false,
)

enum class SendKind(val word: String) { Image("firmware"), Package("player") }

enum class SendState { Sending, Checking, Paused }

fun sendState(v: FirmwareView) = when {
    v.paused -> SendState.Paused
    v.total > 0 && v.sent >= v.total -> SendState.Checking
    else -> SendState.Sending
}

fun sendPercent(v: FirmwareView) = sendPercent(v.sent, v.total)

fun sendPercent(sent: Long, total: Long) = if (total > 0) (sent * 100 / total).toInt().coerceIn(0, 99) else 0

@Immutable
data class PickedFile(val name: String, val size: Long, val board: String?, val signed: Boolean, val mismatch: Boolean, val why: String? = null)

const val MB_STEP = 100_000L

fun mbText(bytes: Long): String = String.format(Locale.ROOT, "%.1f", bytes / 1_000_000.0)

fun sizeText(bytes: Long) = if (bytes < 0) "size unknown" else "${mbText(bytes)} mb"

fun firmwareText(v: FirmwareView) = when {
    v.send.isNotEmpty() -> v.send.removePrefix("firmware ")
    v.downloading -> v.download
    v.ready -> "downloaded"
    v.tag != null && v.newer == true -> v.tag
    else -> ""
}

internal class FwItem(val title: String, val value: String, val tag: String, val info: Boolean = false, val tap: (Int) -> Unit = {})

private fun pickFile(ctx: Ctx, sending: Boolean) = ctx.control.firmwareFile { p ->
    if (ctx.live().updater == false) return@firmwareFile
    val updater = ctx.device.has("update")
    val signing = ctx.device.has("updSig")
    val unsigned = (signing && !p.signed) || p.mismatch
    val send = updater && p.size > 0 && !unsigned && !sending
    val info = listOf(sizeText(p.size), "board ${p.board ?: "unknown"}") + (if (unsigned) listOf(p.why ?: UNSIGNED_FIRMWARE) else emptyList()) +
        if (unsigned && signing && p.why == null) listOf(FROM_CARD) else emptyList()
    ctx.sheet.open(p.name.ifEmpty { "firmware" }, if (send) listOf("send", CANCEL) else listOf(CANCEL), info = info, owner = FIRMWARE_SHEET, titleMixed = p.name.isNotEmpty()) {
        if (send && it == 0) ctx.control.firmwareSend(picked = true)
    }
}

internal fun firmwareItems(ctx: Ctx, view: FirmwareView, current: () -> FirmwareView = { view }, keep: (Int) -> Keep?): List<FwItem> {
    val board = ctx.device.hello?.board
    val signing = ctx.device.has("updSig")
    val waiting = view.ready && signing && !view.signed && view.sigListed
    val sending = view.send.isNotEmpty()
    return buildList {
        add(FwItem("check", view.status, "check") { ctx.control.firmwareCheck() })
        val live = view.send.startsWith("firmware ") && PushGate.receiver(ctx.device) && !ctx.device.cardDown
        val line = view.info.ifEmpty { if (live) DeviceState.RECEIVER else "" }
        if (line.isNotEmpty()) add(FwItem(line, "", "info", info = true))
        if (view.info == UNSIGNED_RELEASE) add(FwItem(FROM_CARD, "", "card", info = true))
        if (view.info == READY) add(FwItem(PATH, "", "path", info = true))
        if (view.info == CARD_FULL && view.need > 0) add(FwItem("${view.need} mb needed", "", "need", info = true))
        if (sending) add(FwItem("firmware", view.send.removePrefix("firmware "), "send") {
            ctx.sheet.open("firmware", listOf(STOP_SENDING, CANCEL), owner = SEND_SHEET, infoLines = { listOf(current().send.removePrefix("firmware ")) }) {
                if (it == 0 && current().send.isNotEmpty()) ctx.control.firmwareStopSend()
            }
        })
        val tag = view.tag
        if (tag != null) {
            val value = when {
                view.downloading -> view.download
                waiting && view.download.isNotEmpty() -> view.download
                view.ready -> "downloaded"
                view.download.isNotEmpty() -> view.download
                view.newer == true -> "newer"
                view.newer == false -> "up to date"
                else -> ""
            }
            add(FwItem("$tag, ${sizeText(view.size)}", value, "release") {
                when {
                    view.downloading -> ctx.sheet.open(tag, listOf("cancel download"), owner = FIRMWARE_SHEET) { ctx.control.firmwareCancel() }
                    waiting -> {
                        val items = listOfNotNull("download", CANCEL, "delete".takeIf { !sending })
                        ctx.sheet.open(tag, items, info = listOf(sizeText(view.size), "board ${board ?: "unknown"}"), owner = FIRMWARE_SHEET) {
                            when (items[it]) {
                                "download" -> ctx.control.firmwareDownload()
                                "delete" -> ctx.control.firmwareCancel()
                            }
                        }
                    }
                    view.ready && signing && !view.signed -> {
                        val items = listOfNotNull(CANCEL, "delete".takeIf { !sending })
                        ctx.sheet.open(tag, items, info = listOf(sizeText(view.size), "board ${board ?: "unknown"}", UNSIGNED_RELEASE, FROM_CARD), owner = FIRMWARE_SHEET) {
                            if (items[it] == "delete") ctx.control.firmwareCancel()
                        }
                    }
                    view.ready -> {
                        val send = ctx.device.has("update") && !sending
                        val items = listOfNotNull("send".takeIf { send }, CANCEL, "delete".takeIf { !sending })
                        ctx.sheet.open(tag, items, info = listOf(sizeText(view.size), "board ${board ?: "unknown"}"), owner = FIRMWARE_SHEET) {
                            when (items[it]) {
                                "send" -> ctx.control.firmwareSend(picked = false)
                                "delete" -> ctx.control.firmwareCancel()
                            }
                        }
                    }
                    else -> ctx.sheet.open(tag, listOf("download", CANCEL), info = listOf(sizeText(view.size)), owner = FIRMWARE_SHEET) { if (it == 0) ctx.control.firmwareDownload() }
                }
            })
        }
        add(FwItem("pick file", "", "pick") {
            if (signing) ctx.sheet.open("pick file", listOf("pick", CANCEL), info = listOf(PICK_HINT), owner = FIRMWARE_SHEET) { if (it == 0) pickFile(ctx, sending) } else pickFile(ctx, sending)
        })
        add(FwItem("auto check", if (view.checkDaily) ON else OFF, "auto") { i -> onOffSheet(ctx, "auto check", view.checkDaily, keep(i), FIRMWARE_SHEET) { ctx.control.firmwareSettings(it, view.prereleases) } })
        add(FwItem("early releases", if (view.prereleases) ON else OFF, "pre") { i -> onOffSheet(ctx, "early releases", view.prereleases, keep(i), FIRMWARE_SHEET) { ctx.control.firmwareSettings(view.checkDaily, it) } })
    }
}

internal fun firmwareModel(items: List<FwItem>, st: OwnState) = OwnModel("firmware", items.mapIndexed { i, l -> OwnRow.Setting(l.title, l.value, focused = i == st.focus) })

@Composable
fun FirmwarePage(ctx: Ctx, view: FirmwareView) {
    val ui = LocalUi.current
    var focus by remember { mutableStateOf("check") }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { ctx.control.firmwareOpened() }
    LaunchedEffect(ctx.device.hello, ctx.device.updater, ctx.nav.turning) {
        if (ctx.device.hello == null || ctx.device.updater != false || ctx.nav.top != Page.Firmware || ctx.nav.pages.moving) return@LaunchedEffect
        ctx.sheet.closeIf(FIRMWARE_SHEET)
        ctx.sheet.closeIf(SEND_SHEET)
        ctx.nav.popPage()
    }
    LaunchedEffect(view.send.isEmpty()) { if (view.send.isEmpty()) ctx.sheet.closeIf(SEND_SHEET) }
    val now by rememberUpdatedState(view)
    fun keep(i: Int) = Keep(list, i, ui.px(ui.contentTop))
    val items = firmwareItems(ctx, view, { now }, ::keep)
    val at = items.indexOfFirst { it.tag == focus }.coerceAtLeast(0)
    val own = LocalOwn.current
    SideEffect { own.focus = at }
    OwnList(list)
    HubPage("firmware", { ctx.nav.pop() }, count = firmwareText(view)) {
        Rows(ui.contentTop, list) {
            itemsIndexed(items, key = { _, l -> l.tag }) { i, l ->
                SettingsRow(l.title, l.value, Modifier.enter().testTag("fw.${l.tag}"), focused = at == i, info = l.info) {
                    own.focus = i
                    focus = l.tag
                    l.tap(i)
                }
            }
        }
    }
}
