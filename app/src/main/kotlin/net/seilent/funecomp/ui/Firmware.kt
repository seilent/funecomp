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
import net.seilent.funecomp.Firmwares
import net.seilent.funecomp.Players
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.PushGate
import java.util.Locale

private const val CANCEL = "cancel"
internal const val READY = "firmware ready"
internal const val PATH = "settings > system > about"
const val UNSIGNED_RELEASE = "unsigned"
const val UNSIGNED_FIRMWARE = "unsigned"
const val PICK_NO_IMAGE = "no firmware file"
const val TOO_MANY_FILES = "too many files"
const val CARD_FULL = "card full"
private const val PICK_HINT = "firmware and signature files"
private const val FIRMWARE_SHEET = "firmware.sheet"
private const val DOWNLOAD_SHEET = "firmware.download"
private const val SEND_SHEET = "firmware.send"
private const val PLAYER_SHEET = "firmware.player"
internal const val STOP_SENDING = "stop sending"
private const val PLAYER = "player"
private const val SENDING = "sending"
private const val CANCEL_DOWNLOAD = "cancel download"
private const val RELEASE_PAGE = "release page"
private const val AUTO_ASK = "firmware.ask"
private const val AUTO_SHEET = "firmware.auto"
private const val AUTO_TITLE = "auto update"
private const val AUTO_INFO = "install player updates when the dap is not in use"
private const val AUTO_PATH = "$PATH > $UPDATE_FIRMWARE"
private const val TURN_ON = "turn on"
private const val NOT_NOW = "not now"

@Immutable
data class FirmwareView(
    val status: String = "",
    val info: String = "",
    val note: FwNote? = null,
    val tag: String? = null,
    val size: Long = 0,
    val order: Int? = null,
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
    val auto: Boolean = false,
) {
    val holds get() = send.isNotEmpty() && !auto
    val newer get() = order?.let { it > 0 }
    val older get() = order?.let { it < 0 } == true
}

enum class FwNote { Ready, Installs, Confirm, DevBuild, OtherDap, RateLimited, Unsigned, BadSig }

enum class SendKind(val word: String) { Image("firmware"), Package("player update") }

enum class SendState { Sending, Checking, Paused }

fun sendState(v: FirmwareView, installing: Boolean = false) = when {
    v.total > 0 && v.sent >= v.total && (installing || !v.paused) -> SendState.Checking
    v.paused -> SendState.Paused
    else -> SendState.Sending
}

fun sendPercent(v: FirmwareView) = sendPercent(v.sent, v.total)

fun sendPercent(sent: Long, total: Long) = if (total > 0) (sent * 100 / total).toInt().coerceIn(0, 99) else 0

@Immutable
data class PickedFile(val name: String, val size: Long, val board: String?, val signed: Boolean, val mismatch: Boolean, val why: String? = null)

const val MB_STEP = 100_000L

fun mbText(bytes: Long): String = String.format(Locale.ROOT, "%.1f", bytes / 1_000_000.0)

fun sizeText(bytes: Long) = if (bytes < 0) "size unknown" else "${mbText(bytes)} mb"

fun firmwareText(v: FirmwareView, p: PlayerView) = when {
    v.send.isNotEmpty() -> sendValue(v)
    v.downloading -> v.download
    v.ready && !v.older -> "downloaded"
    v.tag != null && v.newer == true -> v.tag
    p.title.isNotEmpty() -> p.value
    else -> p.line
}

private fun sendValue(v: FirmwareView) = when {
    sendState(v) == SendState.Checking -> CHECKING
    v.send.startsWith("${v.kind.word} ") -> "$SENDING ${v.send.removePrefix("${v.kind.word} ")}"
    else -> v.send
}

internal class FwItem(val title: String, val value: String, val tag: String, val info: Boolean = false, val tap: (Int) -> Unit = {})

private fun pickFile(ctx: Ctx, sending: Boolean) = ctx.control.firmwareFile { p ->
    if (ctx.live().hello?.has("update") == false) return@firmwareFile
    val updater = ctx.device.has("update")
    val signing = ctx.device.has("updSig")
    val unsigned = (signing && !p.signed) || p.mismatch
    val send = updater && p.size > 0 && !unsigned && !sending
    val info = listOf(sizeText(p.size), p.board?.let { "for $it" } ?: "model unknown") + (if (unsigned) listOf(p.why ?: UNSIGNED_FIRMWARE) else emptyList()) +
        if (unsigned && signing && p.why == null) listOf(AUTO_PATH) else emptyList()
    ctx.sheet.open(p.name.ifEmpty { "firmware" }, if (send) listOf("send", CANCEL) else listOf(CANCEL), info = info, owner = FIRMWARE_SHEET, infoMixed = { info.map { it == AUTO_PATH } }, titleMixed = p.name.isNotEmpty()) {
        if (send && it == 0) ctx.control.firmwareSend(picked = true)
    }
}

internal fun firmwareItems(ctx: Ctx, view: FirmwareView, player: PlayerView, current: () -> FirmwareView = { view }, keep: (Int) -> Keep?): List<FwItem> {
    val board = ctx.device.hello?.board
    val signing = ctx.device.has("updSig")
    val old = view.ready && view.older
    val waiting = !old && view.ready && signing && !view.signed && view.sigListed
    val sending = view.send.isNotEmpty()
    return buildList {
        add(FwItem("check", view.status, "check") { ctx.control.firmwareCheck() })
        val live = view.send.startsWith("${view.kind.word} ") && PushGate.receiver(ctx.device) && (!ctx.device.cardDown || Firmwares.cardless(view.kind == SendKind.Package, ctx.device))
        val ended = player.title.isEmpty() && (view.note == FwNote.Installs || view.note == FwNote.Confirm)
        val line = if (ended) "" else view.info.ifEmpty { if (live) DeviceState.RECEIVER_MODE else "" }
        if (line.isNotEmpty()) add(FwItem(line, "", "info", info = true))
        if (view.note == FwNote.Unsigned) add(FwItem(AUTO_PATH, "", "card", info = true))
        if (view.note == FwNote.Ready) add(FwItem(PATH, "", "path", info = true))
        if ((view.info == CARD_FULL || view.info == Players.NO_ROOM) && view.need > 0) add(FwItem("${view.need} mb needed", "", "need", info = true))
        if (sending) add(FwItem(view.kind.word, sendValue(view), "send") {
            ctx.sheet.open(view.kind.word, listOf(STOP_SENDING, CANCEL), owner = SEND_SHEET, infoLines = { listOf(sendValue(current())) }) {
                if (it == 0 && current().send.isNotEmpty()) ctx.control.firmwareStopSend()
            }
        })
        val tag = view.tag
        if (tag != null) {
            val value = when {
                view.downloading -> view.download
                old -> "up to date"
                waiting && view.download.isNotEmpty() -> view.download
                view.ready -> "downloaded"
                view.download.isNotEmpty() -> view.download
                view.newer == true -> "newer"
                view.newer == false -> "up to date"
                else -> ""
            }
            add(FwItem("$tag, ${sizeText(view.size)}", value, "release") {
                when {
                    view.downloading -> ctx.sheet.open(tag, listOf(CANCEL_DOWNLOAD), owner = DOWNLOAD_SHEET) { ctx.control.firmwareCancel() }
                    waiting -> {
                        val items = listOfNotNull("download", CANCEL, "delete".takeIf { !sending })
                        ctx.sheet.open(tag, items, info = listOf(sizeText(view.size), board?.let { "for $it" } ?: "model unknown"), owner = FIRMWARE_SHEET) {
                            when (items[it]) {
                                "download" -> ctx.control.firmwareDownload()
                                "delete" -> ctx.control.firmwareDelete()
                            }
                        }
                    }
                    view.ready && signing && !view.signed && !old -> {
                        val items = listOfNotNull(CANCEL, "delete".takeIf { !sending })
                        val info = listOf(sizeText(view.size), board?.let { "for $it" } ?: "model unknown", UNSIGNED_RELEASE, AUTO_PATH)
                        ctx.sheet.open(tag, items, info = info, owner = FIRMWARE_SHEET, infoMixed = { info.map { it == AUTO_PATH } }) {
                            if (items[it] == "delete") ctx.control.firmwareDelete()
                        }
                    }
                    view.ready -> {
                        val send = ctx.device.has("update") && !sending && !old
                        val items = listOfNotNull("send".takeIf { send }, CANCEL, "delete".takeIf { !sending })
                        ctx.sheet.open(tag, items, info = listOf(sizeText(view.size), board?.let { "for $it" } ?: "model unknown"), owner = FIRMWARE_SHEET) {
                            when (items[it]) {
                                "send" -> ctx.control.firmwareSend(picked = false)
                                "delete" -> ctx.control.firmwareDelete()
                            }
                        }
                    }
                    else -> ctx.sheet.open(tag, listOf("download", CANCEL), info = listOf(sizeText(view.size)), owner = FIRMWARE_SHEET) { if (it == 0) ctx.control.firmwareDownload() }
                }
            })
        }
        addAll(playerItems(ctx, player, sending))
        val auto = ctx.device.schema.rows.firstOrNull { it.key == Firmwares.AUTO_UPDATE }?.takeIf { ctx.device.hello != null }
        val autoValue = ctx.device.settings.values[Firmwares.AUTO_UPDATE]
        if (auto != null && autoValue != null) {
            val title = (auto.label ?: Firmwares.AUTO_UPDATE).lowercase()
            add(FwItem(title, auto.word(autoValue).lowercase(), "autoupdate") { i ->
                onOffSheet(ctx, title, autoValue == ON, keep(i), AUTO_SHEET, rows = true) { autoUpdate(ctx, if (it) ON else OFF) }
            })
        }
        if (ctx.device.hello?.has("update") != false) add(FwItem("pick file", "", "pick") {
            if (signing) ctx.sheet.open("pick file", listOf("pick", CANCEL), info = listOf(PICK_HINT), owner = FIRMWARE_SHEET, infoMixed = { listOf(true) }) { if (it == 0) pickFile(ctx, sending) } else pickFile(ctx, sending)
        })
        add(FwItem("auto check", if (view.checkDaily) ON else OFF, "auto") { i -> onOffSheet(ctx, "auto check", view.checkDaily, keep(i), FIRMWARE_SHEET) { ctx.control.firmwareSettings(it, view.prereleases) } })
        add(FwItem("early releases", if (view.prereleases) ON else OFF, "pre") { i -> onOffSheet(ctx, "early releases", view.prereleases, keep(i), FIRMWARE_SHEET) { ctx.control.firmwareSettings(view.checkDaily, it) } })
    }
}

private fun playerItems(ctx: Ctx, p: PlayerView, sending: Boolean): List<FwItem> = buildList {
    if (p.line.isNotEmpty()) add(FwItem(PLAYER, p.line, "player.line") {
        if (p.built.isNotEmpty()) ctx.sheet.open(PLAYER, listOf(CANCEL), info = listOf("updates as of ${p.built.substringBefore('T')}"), owner = PLAYER_SHEET) {}
    })
    if (p.title.isNotEmpty()) add(FwItem(p.title, p.value, "player") {
        if (p.cancelDownload) {
            ctx.sheet.open(p.version, listOf(CANCEL_DOWNLOAD), owner = PLAYER_SHEET) { ctx.control.playerCancel() }
        } else {
            val items = listOfNotNull("send".takeIf { p.send && !sending }, CANCEL, "delete".takeIf { p.delete && !sending }, RELEASE_PAGE.takeIf { p.page.isNotEmpty() })
            ctx.sheet.open(p.version, items, info = p.info, owner = PLAYER_SHEET, infoMixed = { p.info.indices.map { it >= p.info.size - p.notes } }) {
                when (items[it]) {
                    "send" -> ctx.control.playerSend(p.version)
                    "delete" -> ctx.control.playerDelete()
                    RELEASE_PAGE -> ctx.control.firmwarePage(p.page)
                }
            }
        }
    })
}

private fun autoUpdate(ctx: Ctx, value: String) = ctx.control.set(Firmwares.AUTO_UPDATE, value) { code ->
    ctx.live().schema.rows.firstOrNull { it.key == Firmwares.AUTO_UPDATE }?.refused(code)?.let { ctx.toast.show(it.field, it.range) }
}

internal fun autoUpdateAsk(ctx: Ctx) = ctx.sheet.open(AUTO_TITLE, listOf(TURN_ON, NOT_NOW), info = listOf(AUTO_INFO, AUTO_PATH), owner = AUTO_ASK, infoMixed = { listOf(true, true) }, guard = PROMPT_GUARD_MS) { if (it == 0) autoUpdate(ctx, ON) }

internal fun autoUpdateAsking(ctx: Ctx) = ctx.sheet.owns(AUTO_ASK)

internal fun autoUpdateEnd(ctx: Ctx) = ctx.sheet.closeIf(AUTO_ASK)

internal fun firmwareModel(items: List<FwItem>, st: OwnState) = OwnModel("firmware", items.mapIndexed { i, l -> OwnRow.Setting(l.title, l.value, focused = i == st.focus) })

@Composable
fun FirmwarePage(ctx: Ctx, view: FirmwareView, player: PlayerView) {
    val ui = LocalUi.current
    var focus by remember { mutableStateOf("check") }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { ctx.control.firmwareOpened() }
    LaunchedEffect(ctx.device.hello, ctx.device.updater, ctx.nav.turning) {
        if (ctx.device.hello == null || ctx.device.updater != false || ctx.nav.top != Page.Firmware || ctx.nav.pages.moving) return@LaunchedEffect
        ctx.sheet.closeIf(FIRMWARE_SHEET)
        ctx.sheet.closeIf(DOWNLOAD_SHEET)
        ctx.sheet.closeIf(SEND_SHEET)
        ctx.sheet.closeIf(PLAYER_SHEET)
        ctx.sheet.closeIf(AUTO_SHEET)
        ctx.nav.popPage()
    }
    LaunchedEffect(view.downloading) { if (!view.downloading) ctx.sheet.closeIf(DOWNLOAD_SHEET) }
    LaunchedEffect(view.send.isEmpty()) { if (view.send.isEmpty()) ctx.sheet.closeIf(SEND_SHEET) }
    LaunchedEffect(player.version, player.built, player.cancelDownload, player.send, player.delete, player.page, view.send.isEmpty()) { ctx.sheet.closeIf(PLAYER_SHEET) }
    LaunchedEffect(ctx.device.hello != null, ctx.device.schema.rows.any { it.key == Firmwares.AUTO_UPDATE }, ctx.device.settings.values[Firmwares.AUTO_UPDATE]) { ctx.sheet.closeIf(AUTO_SHEET) }
    val now by rememberUpdatedState(view)
    fun keep(i: Int) = ui.keep(list, i)
    val items = firmwareItems(ctx, view, player, { now }, ::keep)
    val at = items.indexOfFirst { it.tag == focus }.coerceAtLeast(0)
    val own = LocalOwn.current
    SideEffect { own.focus = at }
    OwnList(list)
    HubPage("firmware", { ctx.nav.pop() }, count = firmwareText(view, player)) {
        Rows(ui.contentTop, list) {
            itemsIndexed(items, key = { _, l -> l.tag }) { i, l ->
                SettingsRow(l.title, l.value, Modifier.enter(), tag = "fw.${l.tag}", focused = at == i, info = l.info) {
                    own.focus = i
                    focus = l.tag
                    l.tap(i)
                }
            }
        }
    }
}
