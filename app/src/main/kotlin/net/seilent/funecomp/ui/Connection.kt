package net.seilent.funecomp.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import net.seilent.funekit.gen.Tok
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.text.BasicText
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.screens.host.IdleHold
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.screens.settings.valueSheet

internal const val REMEDY = "settings > system > pair phone app"
internal const val PHONE_APP_PATH = "settings > system > phone app"
private const val DAP_BLUETOOTH_PATH = "pull down > bluetooth"
private const val PAIR_DEVICE = "pair a dap"
private const val PAIRING = "pairing"
private const val PAIRED = "paired"
private const val DETECTED_VALUE = "detected"
private const val DEVICE_SHEET = "device.sheet"
private const val PAIR_HINT = "not paired"
private const val NP_WHEN_IDLE = "now playing when idle"
const val BLOCKED = "blocked"
const val CREDITS = "credits"
private const val NO_PICKED = "no picked photos"
private const val NO_BLOCKED = "no blocked photos"
private const val NO_CREDITS = "no credits"
internal const val CONNECTION_DAP = "dap"
internal const val CONNECTION_SETTINGS = "settings"

fun byeText(reason: Int?) = when (reason) {
    Enums.ByeReason.refused -> "refused"
    Enums.ByeReason.companionOff -> "phone app off"
    Enums.ByeReason.replaced, Enums.ByeReason.streaming -> "in use"
    Enums.ByeReason.version -> "version"
    Enums.ByeReason.shutdown -> "shut down"
    Enums.ByeReason.install -> "restarting"
    Enums.ByeReason.bluetoothOff -> "dap bluetooth off"
    else -> "not connected"
}

fun statusText(link: LinkView) = when {
    !link.permission -> "no bluetooth permission"
    link.phase == Phase.LIVE -> "connected"
    link.bluetoothOff -> "bluetooth off"
    link.phase == Phase.CONNECTING || link.rejoining -> "connecting"
    link.phase == Phase.STOPPED -> byeText(link.bye)
    link.phase == Phase.DOWN -> byeText(link.bye)
    link.device != null -> "disconnected"
    else -> "not set"
}

fun batteryText(s: State) = "${s.battery}%" + if (s.charging == true) " charging" else ""

private class Line(val title: String, val value: String, val info: Boolean = false, val tag: String, val tap: (Int) -> Unit = {})

internal class ConnLine(val title: String, val value: String, val info: Boolean, val tag: String)

internal fun connectionLines(link: LinkView, bonded: List<Bonded>, gated: Boolean, phoneAppPath: String?, update: UpdateView, npWhenIdle: Boolean, device: DeviceState): List<ConnLine> = buildList {
    fun add(title: String, value: String, tag: String, info: Boolean = false) = add(ConnLine(title, value, info, tag))
    add("dap", link.device ?: "not set", "device")
    add("status", statusText(link), "status")
    if (phoneAppPath != null && link.bye == Enums.ByeReason.companionOff && link.phase != Phase.LIVE) add(phoneAppPath, "", "phoneapp", info = true)
    if (link.permission && link.bye == Enums.ByeReason.bluetoothOff && link.phase != Phase.LIVE && !link.bluetoothOff) add(DAP_BLUETOOTH_PATH, "", "byebtoff", info = true)
    val remedy = link.bye == Enums.ByeReason.refused && link.phase != Phase.LIVE
    val unpaired = link.address?.let { a -> bonded.none { it.address.equals(a, ignoreCase = true) } } ?: bonded.none { it.companion }
    val hint = link.permission && link.phase != Phase.LIVE && unpaired
    if (hint) add(PAIR_HINT, "", "pairhint", info = true)
    if (remedy) add(REMEDY, "", "remedy", info = true) else if (hint) add(REMEDY, "", "pairpath", info = true)
    if (hint) add("bluetooth settings", "", "btsettings")
    if (link.phase == Phase.LIVE && device.receiverMode) add(RECEIVER, if (device.receiving) ON else OFF, "receiver")
    if (gated) add("online", "", "online")
    link.battery?.let { add("background use", it.word, "background") }
    add("media controls", if (link.mediaControls) ON else OFF, "media")
    add(NOTIFICATION, "", "notification")
    add("reconnect after update", if (link.reconnect) ON else OFF, "reconnect")
    add(NP_WHEN_IDLE, if (npWhenIdle) ON else OFF, "npidle")
    add(UPDATE_APP, updateText(update), "update")
    if (link.phase != Phase.NONE) add("disconnect", "", "disconnect")
}

internal fun connectionUnitRows(device: DeviceState): List<Row> = if (device.hello == null) emptyList() else device.schema.rows.filter { it.pivot == BT_PIVOT }

internal fun connectionPivots(device: DeviceState): List<String> = if (connectionUnitRows(device).isEmpty()) emptyList() else listOf(CONNECTION_DAP, CONNECTION_SETTINGS)

private fun DeviceState.unitValue(r: Row) = settingText(r, settings.values[r.key], 0)

internal fun connectionModel(lines: List<ConnLine>, st: OwnState, device: DeviceState): OwnModel {
    val pivots = connectionPivots(device)
    val pivot = pivots.indexOf(st.pivot).coerceAtLeast(0)
    val rows = if (pivots.getOrNull(pivot) == CONNECTION_SETTINGS) {
        connectionUnitRows(device).mapIndexed { i, r -> OwnRow.Setting(r.label ?: r.key.orEmpty(), device.unitValue(r), focused = i == st.focus) }
    } else {
        lines.mapIndexed { i, l -> OwnRow.Setting(l.title, l.value, focused = i == st.focus) }
    }
    return OwnModel("connection", rows, pivots, pivot)
}

private class UnitOpen(val row: Row)

private class Choice(val name: String, val address: String?, val value: String = "", val act: () -> Unit = {})

@Composable
internal fun ConnectionPage(ctx: Ctx, link: LinkView, gated: Boolean = false, phoneAppPath: String? = null, update: UpdateView = UpdateView()) {
    val ui = LocalUi.current
    var focus by rememberSaveable { mutableStateOf("device") }
    val read = { ctx.control.bonded().sortedByDescending { it.companion } }
    var bonded by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(link.permission) {
        bonded = read()
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) { ctx.control.connectionShown() }
    LaunchedEffect(link.phase, ctx.device.hello, ctx.device.receiverMode, ctx.device.receiving) { receiverEnd(ctx) }
    val tryAgain: (Int) -> Unit = { if (link.permission) ctx.control.retry() else ctx.control.askPermission() }
    val scroll = rememberLazyListState()
    fun keep(i: Int) = ui.keep(scroll, i)
    var shownAt by remember { mutableStateOf(emptyList<String?>()) }
    var shownRow by remember { mutableIntStateOf(0) }
    fun chosen(name: String, address: String?) = link.address?.let { address.equals(it, ignoreCase = true) } ?: (name == link.device || address == link.device)
    fun choices(): List<Choice> {
        val flight = ctx.control.flight
        val boards = bonded.filter { (it.companion || chosen(it.name, it.address)) && it.address != flight?.address }
        val waiting = ctx.control.detectedBoards().filter { d -> d.address != flight?.address && boards.none { it.address == d.address } }
        return buildList {
            boards.forEach { b -> add(Choice(b.name, b.address) { ctx.control.choose(b.address) }) }
            flight?.let { add(Choice(it.name, it.address, if (it.paired) PAIRED else PAIRING)) }
            waiting.forEach { d -> add(Choice(d.name, d.address, DETECTED_VALUE) { ctx.control.pairBoard(d.address) }) }
            if (flight == null && !ctx.control.picking) add(Choice(PAIR_DEVICE, null) { ctx.control.pairDevice() })
        }
    }
    fun deviceSheet(i: Int, focused: String?) {
        val list = choices()
        val at = list.indexOfFirst { it.address != null && it.address == focused }.takeIf { it >= 0 }
            ?: list.indexOfFirst { chosen(it.name, it.address) }.coerceAtLeast(0)
        shownAt = list.map { it.address }
        shownRow = i
        ctx.sheet.open("dap", list.map { it.name }, at, owner = DEVICE_SHEET, itemValues = { list.map { it.value } }, keep = keep(i), named = SheetNames(items = true)) { list[it].act() }
    }
    IdleHold(ctx.idle, ctx.nav.top == Page.Connection && ctx.control.flight != null, LocalUptime.current)
    val rev = ctx.control.boardRev
    LaunchedEffect(rev) {
        bonded = read()
        if (ctx.sheet.owns(DEVICE_SHEET)) deviceSheet(shownRow, shownAt.getOrNull(ctx.sheet.focus))
    }
    val lines = connectionLines(link, bonded, gated, phoneAppPath, update, ctx.control.npWhenIdle(), ctx.device).map { l ->
        Line(l.title, l.value, l.info, l.tag, when (l.tag) {
            "device" -> { i ->
                if (!link.permission) {
                    ctx.control.askPermission()
                } else {
                    bonded = read()
                    val list = choices()
                    if (list.size == 1 && list[0].address == null) ctx.control.pairDevice() else if (list.isNotEmpty()) deviceSheet(i, link.address ?: link.device)
                }
            }
            "status", "phoneapp", "byebtoff", "remedy" -> tryAgain
            "btsettings" -> { _ -> ctx.control.openBluetoothSettings() }
            "receiver" -> { i -> receiverSheet(ctx, keep(i)) }
            "online" -> { _ -> ctx.nav.push(Page.Online()) }
            "background" -> { _ -> ctx.control.allowBackground() }
            "media" -> { i -> onOffSheet(ctx, "media controls", link.mediaControls, keep(i)) { ctx.control.mediaControls(it) } }
            "notification" -> { _ -> ctx.nav.push(Page.Notification) }
            "reconnect" -> { i -> onOffSheet(ctx, "reconnect after update", link.reconnect, keep(i)) { ctx.control.reconnect(it) } }
            "npidle" -> { i -> onOffSheet(ctx, NP_WHEN_IDLE, ctx.control.npWhenIdle(), keep(i)) { ctx.control.npWhenIdle(it) } }
            "update" -> { _ -> ctx.nav.push(Page.Update) }
            "disconnect" -> { _ -> ctx.control.disconnect() }
            else -> { _ -> }
        })
    }
    val at = lines.indexOfFirst { it.tag == focus }.coerceAtLeast(0)
    val own = LocalOwn.current
    val pivots = connectionPivots(ctx.device)
    var pivot by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(pivots.isEmpty()) { if (pivots.isEmpty()) pivot = 0 }
    val shownPivot = pivot.takeIf { it < pivots.size } ?: 0
    val unitRows = connectionUnitRows(ctx.device)
    LaunchedEffect(unitRows) {
        val o = ctx.sheet.owner as? UnitOpen ?: return@LaunchedEffect
        val now = unitRows.firstOrNull { it.key == o.row.key }
        if (now == null || !now.same(o.row) || !now.editable()) ctx.sheet.closeIf(o)
    }
    val scope = rememberCoroutineScope()
    val held = rememberSaveableStateHolder()
    SideEffect { own.pivot = pivots.getOrNull(shownPivot) }
    key(pivots.isEmpty()) {
        HubPage("connection", { ctx.nav.pop() }, pivots, shownPivot, { pivot = it }, headerWins = true) { shown ->
            held.SaveableStateProvider(pivots.getOrNull(shown) ?: CONNECTION_DAP) {
                if (pivots.getOrNull(shown) == CONNECTION_SETTINGS) {
                    UnitRows(ctx, scope)
                } else {
                    SideEffect { own.focus = at }
                    OwnList(scroll)
                    Rows(ui.contentTop, scroll) {
                        itemsIndexed(lines, key = { _, l -> l.tag }) { i, l ->
                            SettingsRow(l.title, l.value, Modifier.enter(), tag = "conn.${l.tag}", focused = at == i, info = l.info) {
                                own.focus = i
                                focus = l.tag
                                l.tap(i)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnitRows(ctx: Ctx, scope: CoroutineScope) {
    val ui = LocalUi.current
    val rows = connectionUnitRows(ctx.device)
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    val at = rows.indexOfFirst { it.key == focus }.coerceAtLeast(0)
    val list = rememberLazyListState()
    fun keep(i: Int) = ui.keep(list, i)
    val send = remember(ctx.control) { DeviceRows(ctx.live, ctx.control, toast = { a, b -> ctx.toast.show(a, b) }) }
    val own = LocalOwn.current
    SideEffect { own.focus = at }
    OwnList(list)
    Rows(ui.contentTop, list) {
        itemsIndexed(rows, key = { _, r -> r.key.orEmpty() }) { i, r ->
            SettingsRow(r.label ?: r.key.orEmpty(), ctx.device.unitValue(r), Modifier.enter(), tag = "conn.unit.${r.key}", focused = at == i, info = !r.editable()) {
                own.focus = i
                focus = r.key
                val key = r.key ?: return@SettingsRow
                if (!r.editable()) return@SettingsRow
                val sheet = valueSheet(ctx.live().settingRowOf(r))
                ctx.sheet.open(sheet.title, sheet.items, sheet.focus, owner = UnitOpen(r), keep = keep(i), mark = { sheet.mark }, rows = true) { k ->
                    val now = connectionUnitRows(ctx.live()).firstOrNull { it.key == key }
                    val v = r.values.getOrNull(if (r.kind == Enums.RowKind.steps) r.values.size - 1 - k else k)
                    if (now == null || !now.same(r) || !now.editable() || v == null) return@open
                    if (r.kind == Enums.RowKind.draft) send.draft(key, v) else scope.launch { send.set(key, v) }
                }
            }
        }
    }
}

fun artSheet(ctx: Ctx, held: BackdropArt?, picks: List<ArtPicks.Pick> = emptyList(), shown: () -> BackdropArt? = { held }, still: () -> Boolean = { true }) {
    val e = held?.entry ?: return artistChooser(ctx, ArtSheet)
    val s = ctx.device.playback.state
    val target = PickFor(e.name, s.mbids.getOrNull(s.artists.indexOfFirst { Names.fold(it) == Names.fold(e.name) }), origin = ArtPusher.origin(s.source))
    val pick = picks.firstOrNull { it.cacheKey == e.key }
    if (pick != null) return photoSheet(ctx, e, listOf(PICK_IMAGE, UNDO_PICK), target, pick, null)
    ctx.control.conflict(e.name, target.mbid, e) { c ->
        if (!still() || ctx.live().playback.state.artists != s.artists || shown()?.entry?.let { it.key == e.key && it.at == e.at } != true) return@conflict
        val choices = if (c == null) emptyList() else if (c.chosen) listOf(USE_PHONE_IMAGE) else listOf(KEEP_CARD_IMAGE, USE_PHONE_IMAGE)
        photoSheet(ctx, e, choices + BLOCK_IMAGE + (if (held.wrongArtist) listOf(WRONG_ARTIST) else emptyList()) + PICK_IMAGE, target, null, c)
    }
}

private fun photoSheet(ctx: Ctx, e: ArtCache.Entry, items: List<String>, target: PickFor, pick: ArtPicks.Pick?, c: Conflict?) {
    val info = listOfNotNull(CARD_IMAGE_LINE.takeIf { c != null }, listOfNotNull(Sources.label(e.source), e.credit?.author?.takeIf { it.isNotBlank() }).joinToString(", "))
    ctx.sheet.open(e.name, items, info = info, owner = ArtSheet, infoMixed = { listOf(c != null) }, titleMixed = true, named = SheetNames(PHOTO_SHEET, lines = setOf(info.lastIndex))) {
        when (items[it]) {
            KEEP_CARD_IMAGE -> c?.let { k -> ctx.control.keepCard(k.name, k.mbid) }
            USE_PHONE_IMAGE -> ctx.control.usePhone(target, e)
            BLOCK_IMAGE -> ctx.control.blockArt(e)
            WRONG_ARTIST -> ctx.control.wrongArtist(e)
            PICK_IMAGE -> pickSheet(ctx, target)
            UNDO_PICK -> pick?.let { p -> ctx.control.undoPick(p) }
        }
    }
}

fun backdropHold(ctx: Ctx, art: () -> BackdropArt?, picks: List<ArtPicks.Pick>, still: () -> Boolean): Boolean {
    val held = art()
    val s = ctx.device.playback.state
    if (ctx.device.settings.values[ARTIST_PHOTO] == "off" || artistTargets(s).isEmpty()) return false
    if (held?.entry != null) {
        artSheet(ctx, held, picks, art, still)
        return true
    }
    ctx.control.unitPhoto { p ->
        if (!still() || ctx.live().playback.state.artists != s.artists) return@unitPhoto
        if (p == null) artistChooser(ctx, ArtSheet) else unitSheet(ctx, p)
    }
    return true
}

private fun unitSheet(ctx: Ctx, p: UnitPhoto) {
    val items = if (p.drawn) listOf(BLOCK_IMAGE, PICK_IMAGE) else listOf(PICK_IMAGE)
    ctx.sheet.open(p.name, items, owner = ArtSheet, titleMixed = true, named = SheetNames(PHOTO_SHEET)) {
        when (items[it]) {
            BLOCK_IMAGE -> ctx.control.blockUnit(p.name, p.mbid)
            PICK_IMAGE -> pickSheet(ctx, p.artist)
        }
    }
}

@Composable
private fun ArtList(ctx: Ctx, title: String, keys: List<String>, empty: String, row: @Composable (Int, Modifier, Boolean, () -> Unit) -> Unit) {
    val ui = LocalUi.current
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    var last by rememberSaveable { mutableIntStateOf(0) }
    val found = keys.indexOf(focus)
    val at = if (found >= 0) found else last.coerceAtMost(keys.size - 1)
    val own = LocalOwn.current
    SideEffect {
        if (at >= 0) {
            last = at
            focus = keys[at]
        }
        own.focus = at
    }
    val list = rememberLazyListState()
    OwnList(list)
    HubPage(title, { ctx.nav.pop() }) {
        if (keys.isEmpty()) {
            StateLine(empty, "art.$title.empty")
        } else {
            Rows(ui.contentTop, list) {
                itemsIndexed(keys, key = { _, k -> k }) { i, k ->
                    row(i, Modifier.enter(), at == i) {
                        own.focus = i
                        focus = k
                    }
                }
            }
        }
    }
}

internal fun pickLines(p: ArtPicks.Pick, missing: Set<String>): List<String> = listOf(
    when {
        p.kind == ArtPicks.NONE || (p.source == Sources.GALLERY && p.sha in missing) -> NO_IMAGE
        p.failedAt != null -> LINK_BROKEN
        else -> Sources.label(p.source)
    },
)

internal fun blockLines(r: ArtBlocks.Record): List<String> = when (r) {
    is ArtBlocks.Block -> if (r.source.isEmpty()) emptyList() else listOf(Sources.label(r.source))
    is ArtBlocks.Reject -> listOf("wrong artist")
    is ArtBlocks.Drop -> emptyList()
}

internal fun artListModel(title: String, empty: String, rows: List<Pair<String, List<String>>>, st: OwnState) =
    OwnModel(title, if (rows.isEmpty()) listOf(OwnRow.State(empty)) else rows.mapIndexed { i, (name, lines) -> OwnRow.Credit(name, lines, i == st.focus) })

internal fun pickedModel(picks: List<ArtPicks.Pick>, missing: Set<String>, st: OwnState) = artListModel(PICKED, NO_PICKED, picks.map { it.name to pickLines(it, missing) }, st)

internal fun blockedModel(blocked: List<ArtBlocks.Record>, st: OwnState) = artListModel(BLOCKED, NO_BLOCKED, blocked.map { it.name to blockLines(it) }, st)

internal fun creditsModel(credits: List<ArtCache.Entry>, st: OwnState) = artListModel(CREDITS, NO_CREDITS, credits.mapNotNull { e -> e.credit?.let { e.name to listOf(it.author, it.license) } }, st)

@Composable
fun ArtPickedPage(ctx: Ctx, picks: List<ArtPicks.Pick>, missing: Set<String> = emptySet()) {
    ArtList(ctx, PICKED, picks.map { "picked ${it.key} ${it.at}" }, NO_PICKED) { j, m, focused, take ->
        val p = picks[j]
        val broken = p.kind != ArtPicks.NONE && p.failedAt != null
        CreditRow(p.name, pickLines(p, missing), m, tag = "art.picked.$j", focused = focused) {
            take()
            val items = listOf(UNDO_PICK) + if (broken) listOf(TRY_AGAIN) else emptyList()
            ctx.sheet.open(p.name, items, named = SheetNames(PHOTO_SHEET)) { k -> if (k == 0) ctx.control.undoPick(p) else ctx.control.tryAgain(p) }
        }
    }
}

@Composable
fun ArtBlockedPage(ctx: Ctx, blocked: List<ArtBlocks.Record>) {
    ArtList(ctx, BLOCKED, blocked.map { "blocked ${it.javaClass.simpleName} ${it.key} ${it.at}" }, NO_BLOCKED) { j, m, focused, take ->
        val r = blocked[j]
        CreditRow(r.name, blockLines(r), m, tag = "art.blocked.$j", focused = focused) {
            take()
            ctx.sheet.open(r.name, listOf("unblock"), named = SheetNames(PHOTO_SHEET)) { ctx.control.unblock(r) }
        }
    }
}

@Composable
fun ArtCreditsPage(ctx: Ctx, credits: List<ArtCache.Entry>, onCredit: (ArtCache.Entry) -> Unit) {
    val shown = credits.mapNotNull { e -> e.credit?.let { e to it } }
    ArtList(ctx, CREDITS, shown.map { "credit ${it.first.key}" }, NO_CREDITS) { j, m, focused, take ->
        val (e, c) = shown[j]
        CreditRow(e.name, listOf(c.author, c.license), m, tag = "art.credit.$j", focused = focused) {
            take()
            if (c.page.startsWith("https://")) onCredit(e)
        }
    }
}

@Composable
fun CreditRow(primary: String, lines: List<String>, modifier: Modifier = Modifier, tag: String? = null, focused: Boolean = false, onTap: () -> Unit) {
    val ui = LocalUi.current
    val rowW = ui.px(ui.w)
    val textX = ui.px(Tok.hubEdge)
    val textW = (rowW - 2 * textX).roundToInt().coerceAtLeast(0)
    val inset = ui.px(Tok.rowTextInset).roundToInt()
    val c by animateColorAsState(white(if (focused) Roles.listPrimary.alpha else Roles.listPrimary.dim), tween(Tok.motion_focusAlpha.toInt()), label = "credit")
    val secondary = textStyle(Roles.listSecondary, white(Roles.listSecondary.alpha))
    val press = rememberPress()
    Pressable({ onTap() }, modifier, press = press, tag = tag) {
        Layout(
            content = {
                RoleText(primary, Roles.listPrimary, Modifier, color = c, glow = press.word)
                lines.forEach { BasicText(shown(it, Roles.listSecondary.case), style = secondary) }
            },
        ) { m, _ ->
            val ps = m.map { it.measure(Constraints(maxWidth = textW)) }
            val h = maxOf(ui.px(Tok.rowHeight).roundToInt(), 2 * inset + ps.sumOf { it.height })
            layout(rowW.roundToInt(), h) {
                var y = inset
                ps.forEach {
                    it.place(textX.roundToInt(), y)
                    y += it.height
                }
            }
        }
    }
}
