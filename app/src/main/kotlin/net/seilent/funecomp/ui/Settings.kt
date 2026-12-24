package net.seilent.funecomp.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.Row as HRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import net.seilent.funecomp.DriveSeam
import net.seilent.funecomp.proto.AboutLine
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import kotlinx.coroutines.delay
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.EqForm
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funecomp.state.Playing
import net.seilent.funecomp.state.Rows as RowRules
import net.seilent.funekit.core.SleepLeft
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.screens.host.TypedAsk
import net.seilent.funekit.screens.settings.SETTINGS
import net.seilent.funekit.screens.settings.SettingFlag
import net.seilent.funekit.screens.settings.SettingKind
import net.seilent.funekit.screens.settings.SettingPivot
import net.seilent.funekit.screens.settings.SettingRow
import net.seilent.funekit.screens.settings.SettingsModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val BALANCE_KEY = "balance"
private const val ENTRY = "entry"
private const val ACCENT_KEY = "accentHue"
private const val ACCENT_OFF_KEY = "accentOff"
private const val EQ_KEY = "eq"
private const val EQ_EAR_KEY = "eqEar"
private const val CLOCK_KEY = "dateTime"
private const val SLEEP_KEY = "sleep"
private const val BT_CODEC_KEY = "btCodec"
private const val BT_CODEC_HEADPHONES_KEY = "btCodecHeadphones"
internal const val REFUSED_ON_DAP = "refused"
internal const val BT_PIVOT = "bluetooth"
private const val HALF_DB = 0.5f
private const val MILLI = 1000
private const val TYPE_VALUE = "type value"
private const val END_OF_TRACK = "END OF TRACK"
private const val END_LEFT = "end of track"
private const val OFF_VALUE = "0"
private const val ABOUT_KEY = "about"
private const val PHONE_APP_KEY = "companion"
private const val RESCAN_KEY = "rescan"
private const val CHECK_CARD_KEY = "checkCard"
private const val SYSTEM = "system"
private const val CREDIT = "seilent"
const val UPDATE_FIRMWARE = "update firmware"
private const val ABOUT_SHEET = "about.sheet"

fun Row.word(v: String?): String {
    if (v == null) return words.firstOrNull() ?: ""
    val i = values.indexOf(v)
    if (i >= 0 && i < words.size) return words[i]
    if (kind == Enums.RowKind.steps) {
        val n = v.toIntOrNull()
        if (n != null) {
            val j = values.indexOf(nearest(n)?.toString())
            if (j in words.indices) return words[j]
        }
    }
    return v
}

fun Row.nearest(n: Int): Int? = values.mapNotNull { it.toIntOrNull() }.minByOrNull { abs(it - n) }

fun sleepText(row: Row, minutes: Int, armed: Boolean = false): String = if (armed) END_LEFT else if (minutes > 0) "$minutes min left" else row.display(null)

fun sleepStart(row: Row, minutes: Int): String? = row.nearest(minutes)?.toString()

@Composable
fun sleepMinutes(device: DeviceState): Int {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(device.playback.receivedAt, device.playback.state.sleepLeftS) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                val left = device.sleepLeftMs(now)
                if (left <= 0) break
                delay(SleepLeft.nextDropMs(left) + 1)
            }
        }
    }
    return SleepLeft.minutes(device.sleepLeftMs(now))
}

fun balanceText(v: Int): String {
    if (v == 0) return "center"
    val db = abs(v) * HALF_DB
    val n = if (db % 1f == 0f) db.toInt().toString() else db.toString()
    return (if (v < 0) "l " else "r ") + n + " db"
}

fun Row.display(v: String?, live: String? = null): String = when (kind) {
    Enums.RowKind.range -> {
        val n = v?.toIntOrNull() ?: 0
        if (key == BALANCE_KEY) balanceText(n) else if (key == ACCENT_KEY) "" else n.toString()
    }
    Enums.RowKind.info, Enums.RowKind.action -> live ?: words.firstOrNull() ?: ""
    Enums.RowKind.draft -> if (values.isEmpty() || words.size != values.size) live ?: words.firstOrNull() ?: "" else word(v ?: values.first())
    else -> if (key == ACCENT_KEY) "" else word(v)
}

internal fun Row.titleWords() = when (key) {
    CHECK_CARD_KEY -> words + "checking"
    RESCAN_KEY -> words + "scanning"
    else -> words
}

fun Row.editable() = !RowRules.readOnly(this) && when (kind) {
    Enums.RowKind.choice, Enums.RowKind.steps, Enums.RowKind.toggle, Enums.RowKind.range -> true
    Enums.RowKind.draft -> values.isNotEmpty()
    else -> false
}

fun draftKind(key: String?): Pair<Int, Int?>? = when (key) {
    CLOCK_KEY -> Enums.DraftKind.clock to null
    BT_CODEC_KEY -> Enums.DraftKind.btCodec to Enums.BtRole.receiver
    BT_CODEC_HEADPHONES_KEY -> Enums.DraftKind.btCodec to Enums.BtRole.headphones
    else -> Enums.DraftKind.names.entries.firstOrNull { it.value == key }?.let { it.key to null }
}

class Selector(val items: List<String>, val focus: Int, val info: List<String>, val typed: Boolean, val end: Int? = null)

class End(val armed: Boolean)

sealed class Send {
    data class Set(val key: String, val value: String) : Send()
    data class Draft(val kind: Int, val value: String, val role: Int? = null) : Send()
    data class Minutes(val minutes: Long) : Send()
    data class Refuse(val field: String, val range: String) : Send()
    data object End : Send()
}

private fun Row.sleep() = key == SLEEP_KEY && kind == Enums.RowKind.draft

fun Row.selector(live: String?, minutes: Int, end: End? = null): Selector {
    val items = values.map { word(it) }
    if (!sleep()) return Selector(items, values.indexOf(live).coerceAtLeast(0), emptyList(), false)
    val typed = max?.let { it > (min ?: 0) } == true
    val armed = end?.armed == true
    val info = when {
        armed -> listOf(sleepText(this, minutes, armed = true))
        minutes > 0 -> listOf(sleepText(this, minutes))
        else -> emptyList()
    }
    val at = values.indexOf(sleepStart(this, minutes)).coerceAtLeast(0)
    val e = end?.let { values.indexOf(OFF_VALUE) + 1 }
    val listed = if (e == null) items else items.take(e) + END_OF_TRACK + items.drop(e)
    val focus = if (e == null) at else if (armed) e else if (at >= e) at + 1 else at
    return Selector(if (typed) listed + TYPE_VALUE else listed, focus, info, typed, e)
}

fun Row.picked(i: Int, live: String?, minutes: Int, end: Int? = null, books: Boolean = false): Send? {
    if (end != null && i == end) return Send.End
    val v = values.getOrNull(if (end != null && i > end) i - 1 else i) ?: return null
    if (sleep()) {
        val m = v.toLongOrNull() ?: return null
        return if (m == 0L && minutes == 0 && !books) null else Send.Minutes(m)
    }
    if (v == live) return null
    if (kind == Enums.RowKind.draft) return draftKind(key)?.let { (k, role) -> Send.Draft(k, v, role) }
    return key?.let { Send.Set(it, v) }
}

fun Row.refusal() = Send.Refuse((label ?: key ?: "").lowercase(), "${min ?: 0} to ${max ?: min ?: 0}")

fun Row.refused(code: Int?) = if (code == Err.refused) Send.Refuse((label ?: key ?: "").lowercase(), REFUSED_ON_DAP) else null

fun Row.typedMinutes(text: String, minutes: Int, books: Boolean = false): Send? {
    val lo = min ?: 0
    val hi = max ?: lo
    val t = text.trim()
    val n = if (t.isNotEmpty() && t.all { it in '0'..'9' }) t.toIntOrNull() else null
    if (n == null || n !in lo..hi) return refusal()
    return if (n == 0 && minutes == 0 && !books) null else Send.Minutes(n.toLong())
}

fun Row.actionCmd(): Int? = Enums.ActionCmd.names.entries.firstOrNull { it.value == key }?.key

internal fun Row.same(o: Row) = values == o.values && words == o.words && flags == o.flags && kind == o.kind && min == o.min && max == o.max

fun settingsRows(rows: List<Row>): List<Row> {
    val listed = rows.filter { it.kind != Enums.RowKind.action || it.actionCmd() != null }
    val shown = listed.filter { it.pivot != BT_PIVOT && it.pivot !in ROW_PAGES && it.key !in USB_DAC_MOVED }
    if (listed.isEmpty() || shown.any { it.key == ABOUT_KEY }) return shown
    return shown + Row(ABOUT_KEY, "ABOUT", SYSTEM, Enums.RowKind.info)
}

fun settingsPivots(rows: List<Row>) = settingsRows(rows).mapNotNull { it.pivot }.distinct()

internal fun DeviceState.eqStage(key: String): EqStage? = when {
    !has("eq") -> null
    key == EQ_KEY -> EqStage.USER
    key == EQ_EAR_KEY && eqForm == EqForm.STAGES -> EqStage.CORRECTION
    else -> null
}

internal fun DeviceState.settingText(r: Row, v: String?, minutes: Int): String {
    val key = r.key ?: ""
    val stage = eqStage(key)
    val armed = r.sleep() && playback.state.sleepEnd == true
    return when {
        stage != null -> EqSlots.value(playingEqSlot(stage)?.let { eq[it] })
        key == ABOUT_KEY -> hello?.version ?: ""
        key == SCROBBLE_KEY -> scrobWord ?: r.display(v, liveWord(key))
        r.sleep() -> sleepText(r, if (armed) 0 else minutes, armed)
        else -> r.display(v, liveWord(key))
    }
}

private val KINDS = mapOf(
    Enums.RowKind.choice to SettingKind.Choice,
    Enums.RowKind.steps to SettingKind.Steps,
    Enums.RowKind.range to SettingKind.Range,
    Enums.RowKind.toggle to SettingKind.Toggle,
    Enums.RowKind.action to SettingKind.Action,
    Enums.RowKind.draft to SettingKind.Draft,
    Enums.RowKind.info to SettingKind.Info,
)

private val FLAGS = mapOf(
    Enums.RowFlag.readOnly to SettingFlag.ReadOnly,
    Enums.RowFlag.restart to SettingFlag.Restart,
    Enums.RowFlag.boardOnly to SettingFlag.BoardOnly,
    Enums.RowFlag.confirm to SettingFlag.Confirm,
)

private val NO_WRAP = setOf("maxVolume", "powerOnScale", "brightness")

internal const val ACCENT_OFF_WORD = "off"

private fun Row.accentValues(off: Boolean): List<String> {
    val lo = min ?: 0
    val st = (step ?: 1).coerceAtLeast(1)
    return (if (off) listOf(ACCENT_OFF_WORD) else emptyList()) + (lo..(max ?: lo) step st).map { it.toString() }
}

private fun accentSwatch(v: String): Color = if (v == ACCENT_OFF_WORD) white(Tok.alpha_full) else accentFor(v.toIntOrNull())

internal fun DeviceState.settingPivots(minutes: Int): List<SettingPivot> {
    val folded = schema.rows.any { it.key == ACCENT_KEY }
    val off = schema.rows.any { it.key == ACCENT_OFF_KEY }
    val rows = settingsRows(schema.rows).filter { !folded || it.key != ACCENT_OFF_KEY }
    return rows.mapNotNull { it.pivot }.distinct().map { p -> SettingPivot(p, rows.filter { it.pivot == p }.map { settingRow(it, minutes, off) }) }
}

internal fun DeviceState.settingRowOf(r: Row): SettingRow = settingRow(r, 0, false)

internal fun DeviceState.usbDacPivot(): SettingPivot = SettingPivot(
    USB_DAC_PIVOT,
    USB_DAC_TITLES.mapNotNull { (k, title) -> schema.rows.firstOrNull { it.key == k }?.let { settingRow(it, 0, false).copy(title = title, sub = null) } },
)

private fun DeviceState.settingRow(r: Row, minutes: Int, off: Boolean): SettingRow {
    val key = r.key ?: ""
    val v = settings.values[key]
    val kind = KINDS[r.kind] ?: SettingKind.Info
    val flags = r.flags.mapNotNull { FLAGS[it] }.toSet()
    val text = settingText(r, v, if (r.sleep() && playback.state.sleepEnd != true) minutes else 0)
    if (key == ACCENT_KEY) {
        val values = r.accentValues(off)
        val at = if (off && settings.values[ACCENT_OFF_KEY] == "on") 0 else values.indexOf(v)
        return SettingRow(key, r.label ?: key, text, kind, values = values, words = values, at = at, focus = at.coerceAtLeast(0), flags = flags, sub = r.sub, swatch = accentSwatch(values.getOrElse(at) { v ?: "" }), swatches = values.map(::accentSwatch))
    }
    val sheet = r.editable() && kind != SettingKind.Range && !r.sleep()
    val words = if (sheet) r.values.map { r.word(it) } else r.words
    val at = r.values.indexOf(v)
    val focus = if (at >= 0 || kind != SettingKind.Steps) at.coerceAtLeast(0) else r.values.indexOf(v?.toIntOrNull()?.let { r.nearest(it) }?.toString()).coerceAtLeast(0)
    return SettingRow(
        key, r.label ?: key, text, kind,
        values = r.values, words = words, shows = r.titleWords() - words.toSet(), at = at, focus = focus, wrap = key !in NO_WRAP,
        min = r.min ?: 0, max = r.max ?: 0, step = (r.step ?: 1).coerceAtLeast(1), level = v?.toIntOrNull() ?: 0, flags = flags,
        pressLook = key != PHONE_APP_KEY, sub = r.sub, tall = key == EQ_EAR_KEY,
    )
}

private class AboutItem(val title: String, val value: () -> String = { "" }, val act: () -> Unit)

private fun aboutItems(ctx: Ctx, updater: Boolean?, firmware: () -> FirmwareView, player: () -> PlayerView) = buildList {
    if (updater != false) add(AboutItem(UPDATE_FIRMWARE, { firmwareText(firmware(), player()) }) { ctx.nav.push(Page.Firmware) })
}

private fun aboutLines(d: DeviceState): List<AboutLine> {
    val h = d.hello ?: return listOf(AboutLine(CREDIT, "", true))
    return if (d.about) d.aboutLines else listOf(AboutLine("fune ${h.version ?: ""}".trim(), "", true), AboutLine(CREDIT, "", true))
}

fun aboutSheet(ctx: Ctx, device: () -> DeviceState, firmware: () -> FirmwareView, player: () -> PlayerView) {
    val items = aboutItems(ctx, device().updater, firmware, player)
    ctx.sheet.open(
        ABOUT_KEY,
        items.map { it.title },
        owner = ABOUT_SHEET,
        infoLines = { aboutLines(device()).map { it.title.orEmpty() } },
        infoValues = { aboutLines(device()).map { it.value.orEmpty() } },
        infoMixed = { aboutLines(device()).map { it.mixed == true } },
        itemValues = { items.map { it.value() } },
        rows = true,
    ) { items[it].act() }
}

internal interface EditsRow {
    val header: String
    val key: String?
}

private fun Shell.rowEdit(o: EditsRow): Pair<SettingsModel, String>? {
    val key = o.key ?: return null
    val m = nav.pages.pages.filterIsInstance<Screen.Settings>().lastOrNull { it.id.header == o.header }?.let { models[it.entry] as? SettingsModel } ?: return null
    return m to key
}

@Composable
internal fun RowEdits(shell: Shell) {
    LaunchedEffect(shell) {
        var on: Pair<SettingsModel, String>? = null
        snapshotFlow { shell.sheet.shown to shell.sheet.opened }.collect { (shown, _) ->
            val next = (shell.sheet.owner as? EditsRow)?.takeIf { shown }?.let { shell.rowEdit(it) }
            on?.takeIf { it != next }?.let { (m, key) -> if (m.editing == key) m.endEdit() }
            next?.let { (m, key) -> m.edit(key, false) }
            on = next
        }
    }
}

private class SleepOpen(val row: Row) : EditsRow {
    override val header: String get() = SETTINGS
    override val key: String? get() = row.key
}

private fun sleepEnd(d: DeviceState): End? {
    val s = d.playback.state
    val local = s.receiver != true && s.source != Enums.Source.phone && s.output != Enums.Output.usbDac && d.playing != Playing.None
    return if (d.books && local) End(armed = s.sleepEnd == true) else null
}

private fun minutesLeft(ctx: Ctx) = SleepLeft.minutes(ctx.live().sleepLeftMs(SystemClock.elapsedRealtime()))

private fun sleepSend(ctx: Ctx, s: Send?, row: Row) {
    when (s) {
        is Send.Minutes -> ctx.control.draft(Enums.DraftKind.sleep, minutes = s.minutes) { code, _ ->
            if (code == Err.badValue) row.refusal().let { ctx.toast.show(it.field, it.range) }
        }
        is Send.Refuse -> ctx.toast.show(s.field, s.range)
        Send.End -> ctx.control.endOfTrack { code, _ ->
            if (code == Err.refused || code == Err.badValue) ctx.toast.show((row.label ?: row.key ?: "").lowercase(), REFUSED_ON_DAP)
        }
        is Send.Set, is Send.Draft, null -> {}
    }
}

private fun typeMinutes(ctx: Ctx, r: Row, token: Any) {
    val hint = minutesLeft(ctx).toString()
    ctx.sheet.openEntry((r.label ?: r.key ?: "").lowercase(), owner = token) {
        Entry("", unit = r.words.lastOrNull()?.substringAfterLast(' ', "")?.lowercase().orEmpty(), keyboard = KeyboardType.Number, hint = hint, extras = "", decimals = 0) { text ->
            val s = r.typedMinutes(text, minutesLeft(ctx), ctx.live().books)
            if (s !is Send.Refuse) ctx.sheet.close()
            sleepSend(ctx, s, r)
        }
    }
}

private fun sleepSheet(ctx: Ctx, r: Row) {
    val key = r.key ?: return
    val token = SleepOpen(r)
    val d = ctx.live()
    val sel = r.selector(d.settings.values[key], minutesLeft(ctx), sleepEnd(d))
    ctx.sheet.open((r.label ?: key).lowercase(), sel.items, sel.focus, sel.info, owner = token, rows = true) { i ->
        if (sel.typed && i == sel.items.lastIndex) typeMinutes(ctx, r, token) else sleepSend(ctx, r.picked(i, ctx.live().settings.values[key], minutesLeft(ctx), sel.end, ctx.live().books), r)
    }
}

private fun balanceAsk(ctx: Ctx, row: SettingRow, side: Int): TypedAsk {
    fun level() = ctx.live().settings.values[row.key]?.toIntOrNull() ?: 0
    return TypedAsk(balanceTitle(side), balanceStart(level(), side), false, "-.", BALANCE_UNIT, 2, 1, BALANCE_ENTRY_MAX, { if (balanceTyped(it, side, level(), row.max) == null) balanceRange(row.max) else null }, { text ->
        balanceTyped(text, side, level(), row.max)?.let { b -> ctx.control.set(row.key, b.toString()) { code -> ctx.live().schema.rows.firstOrNull { it.key == row.key }?.refused(code)?.let { ctx.toast.show(it.field, it.range) } } }
    })
}

private fun settingOpen(ctx: Ctx, key: String, firmware: () -> FirmwareView, player: () -> PlayerView) {
    val d = ctx.live()
    val stage = d.eqStage(key)
    when {
        stage != null -> {
            val slots = d.eqSlots.filter { EqSlots.stage(it) == stage }
            ctx.nav.push(Page.Eq(d.playingEqSlot(stage)?.let { eqPivots(d, slots).getOrNull(slots.indexOf(it)) }, stage), MoveKind.T3)
        }
        key == CLOCK_KEY -> ctx.sheet.open("date/time", listOf("set from phone"), rows = true) {
            val now = System.currentTimeMillis()
            ctx.control.draft(Enums.DraftKind.clock, unixS = now / MILLI, zoneS = java.util.TimeZone.getDefault().getOffset(now) / MILLI)
        }
        key == ABOUT_KEY -> aboutSheet(ctx, ctx.live, firmware, player)
        key == SLEEP_KEY -> d.schema.rows.firstOrNull { it.key == key }?.let { sleepSheet(ctx, it) }
        else -> d.rowPage(key)?.let { ctx.nav.push(Page.RowPage(it), MoveKind.T3) }
    }
}

@Composable
internal fun rememberSettingsRows(ctx: Ctx, firmware: FirmwareView, player: PlayerView, live: () -> DeviceState, usbDac: UsbDacOpen, typed: (TypedAsk) -> Unit): DeviceRows {
    val now by rememberUpdatedState(ctx)
    val typedNow by rememberUpdatedState(typed)
    val fw by rememberUpdatedState(firmware)
    val pl by rememberUpdatedState(player)
    val liveNow by rememberUpdatedState(live)
    val minutes = sleepMinutes(ctx.device)
    val minutesNow by rememberUpdatedState(minutes)
    LaunchedEffect(ctx.device.schema.rows) {
        val o = now.sheet.owner as? SleepOpen ?: return@LaunchedEffect
        val r = liveNow().schema.rows.firstOrNull { it.key == o.row.key }
        if (r == null || !r.same(o.row)) now.sheet.closeIf(o)
    }
    LaunchedEffect(ctx.device.playback.state.sleepEnd == true) { (now.sheet.owner as? SleepOpen)?.let { now.sheet.closeIf(it) } }
    LaunchedEffect(ctx.device.updater) { if (now.sheet.items != aboutItems(now, liveNow().updater, { fw }, { pl }).map { it.title }) now.sheet.closeIf(ABOUT_SHEET) }
    return remember(ctx.control) {
        DeviceRows({ liveNow() }, ctx.control, { minutesNow }, opens = { settingOpen(now, it, { fw }, { pl }) }, typed = { r, side -> typedNow(balanceAsk(now, r, side)) }, toast = { a, b -> now.toast.show(a, b) }, picks = { k, from, to, refused -> usbDac.picked(liveNow(), k, from, to, refused) })
    }
}

fun signed(v: Float, plus: Boolean): String {
    val r = (v * 10f).roundToInt() / 10f
    val s = String.format(Locale.ROOT, "%.1f", abs(r))
    return if (r < 0) "-$s" else if (plus && r > 0) "+$s" else s
}

fun freqText(f: Float): String {
    val r = f.roundToInt()
    if (r < MILLI) return "$r hz"
    val tenths = (f / 100f).roundToInt()
    return (if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}") + " khz"
}

fun qText(q100: Int) = String.format(Locale.ROOT, "%.2f", q100 / 100f)

internal fun eqPivots(device: DeviceState, slots: List<String>): List<String> {
    val labels = device.hello?.eqSlots.orEmpty().associate { it.key to it.label }
    val names = slots.map { s ->
        when (s) {
            EqSlots.HEADPHONES, EqSlots.EAR_HEADPHONES -> "jack"
            EqSlots.BLUETOOTH, EqSlots.EAR_BLUETOOTH -> "bluetooth"
            else -> (labels[s] ?: s).lowercase()
        }
    }
    return slots.mapIndexed { i, s -> names[i].takeIf { n -> names.count { it == n } == 1 && slots.none { it != s && it == n } } ?: s }
}

@Composable
fun OnNewTarget(ctx: Ctx, slot: String, act: () -> Unit) {
    val target = ctx.device.eq[slot]?.target
    var seen by remember(slot) { mutableStateOf(target) }
    LaunchedEffect(target) {
        if (target != seen) {
            act()
            seen = target
        }
    }
}

@Composable
fun CloseOnNewTarget(ctx: Ctx, slot: String, token: Any) = OnNewTarget(ctx, slot) { ctx.sheet.closeIf(token) }

@Composable
fun TextEntry(start: String, secret: Boolean = false, done: (String) -> Unit) = if (secret) SecretEntry(start, done) else Entry(start, done = done)

@Composable
fun SecretEntry(start: String, done: (String) -> Unit) {
    val ui = LocalUi.current
    val role = Roles.dialogItem
    val size = ui.fontPx(role.size)
    val tracking = ui.px(Tok.tracking) / size
    val color = Accent.toArgb()
    val face = LocalFontFamilyResolver.current.resolve(Selawik, role.weight).value as Typeface
    val cursor = with(LocalDensity.current) { CURSOR.roundToPx() }
    val drawable = remember(color, cursor) {
        GradientDrawable().apply {
            setColor(color)
            setSize(cursor, 0)
        }
    }
    val latest by rememberUpdatedState(done)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AndroidView(
        factory = { c ->
            object : EditText(c) {
                override fun getAutofillType() = View.AUTOFILL_TYPE_NONE
            }.apply {
                tag = "entry"
                background = null
                setPadding(0, 0, 0, 0)
                includeFontPadding = false
                inputType = SECRET_INPUT
                imeOptions = SECRET_IME
                transformationMethod = Dots
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                isSaveEnabled = false
                setText(start)
                setOnEditorActionListener { v, action, event ->
                    if (if (event == null) action == EditorInfo.IME_ACTION_DONE else event.action == KeyEvent.ACTION_DOWN) {
                        val text = v.text.toString()
                        v.clearFocus()
                        latest(text)
                    }
                    event != null || action == EditorInfo.IME_ACTION_DONE
                }
                setOnFocusChangeListener { v, has -> if (has) v.windowInsetsController?.show(WindowInsets.Type.ime()) }
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}

                    override fun onViewDetachedFromWindow(v: View) {
                        v.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
                    }
                })
            }
        },
        modifier = Modifier.focusRequester(focus).testTag(ENTRY),
        onRelease = { it.text.clear() },
        update = {
            it.typeface = face
            it.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            it.letterSpacing = tracking
            it.setTextColor(color)
            it.minWidth = cursor
            it.textCursorDrawable = drawable
        },
    )
}

const val SECRET_INPUT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
const val SECRET_IME = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
private val CURSOR = 2.dp

private object Dots : PasswordTransformationMethod() {
    override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
}

internal fun entryText(text: String, extras: String, decimals: Int): String? {
    val t = text.replace(',', '.')
    if (t.any { it !in '0'..'9' && it !in extras }) return null
    if (t.indexOf('-', 1) >= 0) return null
    if (t.count { it == '.' } > 1) return null
    if (t.substringAfter('.', "").length > decimals) return null
    return t
}

@Composable
fun Entry(start: String, unit: String = "", keyboard: KeyboardType = KeyboardType.Ascii, hint: String = "", extras: String? = null, decimals: Int = Int.MAX_VALUE, done: (String) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(start)) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val style = textStyle(Roles.dialogItem, Accent)
    HRow(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value,
            { v ->
                val t = if (v.text == value.text || extras == null) v.text else entryText(v.text, extras, decimals)
                if (t != null) value = v.copy(text = t)
            },
            Modifier.focusRequester(focus).width(IntrinsicSize.Min).testTag(ENTRY).then(DriveSeam.taken(ENTRY)),
            textStyle = style,
            singleLine = true,
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done(value.text) }),
            decorationBox = { field ->
                Box {
                    if (value.text.isEmpty() && hint.isNotEmpty()) RoleText(hint, Roles.dialogItem, Modifier, alpha = Tok.alpha_low)
                    field()
                }
            },
        )
        if (unit.isNotEmpty()) RoleText(" $unit", Roles.dialogItem, Modifier, alpha = Roles.dialogItem.dim)
    }
}
