package net.seilent.funecomp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.state.AutoEq
import net.seilent.funecomp.state.AutoEqResult
import net.seilent.funecomp.state.Clamp
import net.seilent.funekit.artist.AutoEqList
import net.seilent.funekit.core.AutoEq as AutoEqName
import net.seilent.funekit.core.Section
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.screens.host.Bleed
import net.seilent.funekit.screens.host.Fit
import net.seilent.funekit.screens.host.IdleHold
import kotlin.math.roundToInt

private const val TITLE = "import autoeq"
private const val FILE = "file"
private const val SEARCH = "search"
private const val CANCEL = "cancel"
private const val APPLY = "apply"
private const val REPLACE_TITLE = "replace preset?"
private const val REPLACE = "replace preset"
private const val KEEP = "keep preset"
private const val USE = "select that profile"
private const val SAVE_AS = "save as"
const val SAVE_PRESET = "save preset"
const val NAME_TAKEN = "name taken"
const val NAME_NOT_ALLOWED = "name not allowed"
const val NOT_SAVED = "preset not saved"
const val TOO_MANY = "too many presets"
private const val NO_PRESETS = "no presets"
private const val HEADER = "autoeq"
const val LOADING = "loading"
private const val FAILED = "search failed"
private const val NO_RESULTS = "no results"
private const val IME_KEY = "ime"
private const val STATE_TAG = "aeq.state"

fun clampText(c: Clamp): String {
    val band = if (c.filter == AutoEq.PREAMP) "" else "band ${c.filter} "
    return band + when (c.field) {
        AutoEq.FIELD_FC -> "fc ${freqText(c.from.toFloat())} to ${freqText(c.to.toFloat())}"
        AutoEq.FIELD_Q -> "q ${qText((c.from * 100).roundToInt())} to ${qText((c.to * 100).roundToInt())}"
        AutoEq.FIELD_GAIN -> "gain ${signed(c.from.toFloat(), true)} to ${signed(c.to.toFloat(), true)}"
        else -> "preamp ${signed(c.from.toFloat(), true)} to ${signed(c.to.toFloat(), true)}"
    }
}

fun autoEqLines(r: AutoEqResult, presets: Boolean): List<String> = when (r) {
    is AutoEqResult.Refused -> listOf(r.reason)
    is AutoEqResult.Ok -> buildList {
        val eq = r.eq
        add("preamp ${signed(eq.preamp.toFloat(), false)} db")
        add(if (eq.filters.size == 1) "1 band" else "${eq.filters.size} bands")
        eq.clamps.forEach { add(clampText(it)) }
        if (!AutoEqName.validName(eq.name)) add(NAME_NOT_ALLOWED)
        if (!presets) add(NO_PRESETS)
    }
}

internal data class AutoEqOwner(val slot: String)

fun autoEqImport(ctx: Ctx, slot: String, newCards: () -> Int) = ctx.sheet.open(TITLE, listOf(FILE, SEARCH), owner = AutoEqOwner(slot)) { i ->
    val seen = newCards()
    if (i == 0) ctx.control.eqFile { name, text -> if (newCards() == seen) autoEqConfirm(ctx, slot, AutoEqName.name(name), text, AutoEqOwner(slot), newCards) } else ctx.nav.push(Page.AutoEq(slot))
}

@Composable
fun AutoEqPage(ctx: Ctx, page: Page.AutoEq, ime: WindowInsets, box: Fit, bleed: Bleed, newCards: () -> Int) {
    val ui = LocalUi.current
    val boxUi = remember(box) { Ui.of(box.scale, box.box) }
    val query = rememberSaveable { mutableStateOf("") }
    var focus by rememberSaveable { mutableStateOf("") }
    var grid by rememberSaveable { mutableStateOf<Int?>(null) }
    var letters by remember { mutableStateOf(emptySet<Int>()) }
    var list by remember { mutableStateOf<AutoEqList?>(null) }
    var failed by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) {
        ctx.control.autoEqList { l ->
            list = l
            failed = l == null
        }
    }
    var view by remember { mutableStateOf<AutoEqList.View?>(null) }
    val token = AutoEqOwner(page.slot)
    CloseOnNewTarget(ctx, page.slot, token)
    val state = rememberLazyListState()
    val jump = rememberScrollState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val field = remember { FocusRequester() }
    LaunchedEffect(list) {
        val l = list ?: return@LaunchedEffect
        snapshotFlow { query.value }.collectLatest { q ->
            val v = ctx.control.autoEqView(l, q)
            if (v.items != view?.items) {
                view = v
                state.scrollToItem(0)
            }
        }
    }
    LaunchedEffect(grid, view) {
        val v = view
        if (grid != null && v != null) letters = v.letters
    }
    val scope = rememberCoroutineScope()
    val own = LocalOwn.current
    SideEffect {
        val v = view
        own.rows = {
            when {
                failed -> listOf(OwnRow.State(FAILED))
                v == null -> listOf(OwnRow.State(LOADING))
                v.items.isEmpty() -> listOf(OwnRow.State(NO_RESULTS))
                else -> v.items.map { item ->
                    when (item) {
                        is AutoEqList.Divider -> OwnRow.Divider(Section.letter(item.letter))
                        is AutoEqList.Hit -> OwnRow.Entry(item.row.entry.name, item.row.entry.source, focus == item.key)
                    }
                }
            }
        }
    }
    OwnList(state)
    Box(Modifier.fillMaxSize()) {
        HubPage(HEADER, { ctx.nav.pop() }, headerEnd = ui.headerEndAbove(Roles.listPrimary)) {
            val shown = view
            when {
                failed -> StateLine(FAILED, STATE_TAG) {
                    failed = false
                    tries++
                }
                shown == null -> StateLine(LOADING, STATE_TAG)
                shown.items.isEmpty() -> StateLine(NO_RESULTS, STATE_TAG)
                else -> Rows(ui.contentTop, state, tail = 1, under = ime) {
                    items(shown.items, contentType = { it is AutoEqList.Divider }) { item ->
                        when (item) {
                            is AutoEqList.Divider -> DividerRow(item.letter) {
                                keyboard?.hide()
                                focusManager.clearFocus()
                                letters = shown.letters
                                val g = JumpLayout.of(boxUi)
                                jump.dispatchRawDelta(ui.px(g.offsetFor(g.slot(item.letter), boxUi.h)) - jump.value)
                                grid = item.letter
                            }
                            is AutoEqList.Hit -> {
                                val e = item.row.entry
                                ListRow(e.name, Modifier.testTag("aeq.row.${e.name}"), e.source, focused = focus == item.key, onTap = {
                                    focus = item.key
                                    val seen = newCards()
                                    ctx.control.autoEqProfile(e) { text -> if (newCards() == seen) autoEqConfirm(ctx, page.slot, AutoEqName.name(e.name), text, token, newCards) }
                                })
                            }
                        }
                    }
                    item(IME_KEY, IME_KEY) { Spacer(Modifier.windowInsetsBottomHeight(ime)) }
                }
            }
            SearchField(query.value, { query.value = it }, "aeq.field", ImeAction.Done, modifier = Modifier.focusRequester(field), idle = ctx.idle, top = ctx.nav.top == page)
        }
        val shown = list != null && grid != null
        IdleHold(ctx.idle, ctx.nav.top == page && shown, LocalUptime.current)
        DisposableEffect(shown) {
            ctx.toast.grid = shown
            onDispose { ctx.toast.grid = false }
        }
        if (list != null) {
            InFitUi(box, bleed) {
                JumpGrid(letters, grid ?: JUMP_NONE, grid != null, jump, { letter ->
                    view?.index?.get(AutoEqList.Divider(letter).key)?.let { scope.launch { state.scrollToItem(it) } }
                    grid = null
                }, {
                    grid = null
                    field.requestFocus()
                    keyboard?.show()
                }) { grid = null }
            }
        }
    }
}

internal fun autoEqModel(st: OwnState) = OwnModel(HEADER, st.rows?.invoke() ?: listOf(OwnRow.State(LOADING)))

@Composable
private fun DividerRow(letter: Int, onTap: () -> Unit) {
    val ui = LocalUi.current
    val h = ui.px(Tok.rowHeight)
    val l = Section.letter(letter)
    Box(Modifier.size(ui.px(ui.w).dp(), h.dp()).press({ onTap() }).testTag("aeq.div.$l")) {
        RoleText(l, Roles.letterGlyph, Modifier.atBaseline(ui.px(Tok.hubEdge), h - ui.px(Tok.letterInsetBaseline)))
    }
}

fun autoEqConfirm(ctx: Ctx, slot: String, name: String, text: String?, owner: Any, newCards: () -> Int) {
    val r = if (text == null) AutoEqResult.Refused("not readable") else AutoEq.parse(text, name)
    val presets = ctx.device.has("eqPresets")
    val eq = (r as? AutoEqResult.Ok)?.eq?.takeIf { presets && AutoEqName.validName(it.name) }
    if (eq == null) {
        val info = autoEqLines(r, presets)
        ctx.sheet.open(name.ifEmpty { TITLE }, listOf(CANCEL), info = info, owner = owner, infoMixed = { info.map { true } }, titleMixed = name.isNotEmpty()) {}
        return
    }
    val ints = AutoEq.profile(eq)
    val info = autoEqLines(r, true)
    ctx.sheet.open(name, listOf(APPLY, CANCEL), info = info, owner = owner, infoMixed = { info.map { true } }, titleMixed = true) { if (it == 0) savePreset(ctx, slot, name, ints, false, owner, newCards) }
}

private fun savePreset(ctx: Ctx, slot: String, name: String, ints: Profile, replace: Boolean, owner: Any, newCards: () -> Int) {
    val seen = newCards()
    ctx.control.eqPreset(Enums.EqPresetOp.save, slot, null, name, ints, replace) { code, _ ->
        when (code) {
            null -> imported(ctx)
            Err.exists -> if (newCards() == seen) clash(ctx, slot, name, ints, owner, newCards)
            Err.staleRev -> {}
            Err.noSpace -> ctx.toast.show(TOO_MANY, name)
            else -> ctx.toast.show(NOT_SAVED, name)
        }
    }
}

private fun imported(ctx: Ctx) {
    if (ctx.nav.top is Page.AutoEq && !ctx.nav.turning) ctx.nav.popPage()
}

private fun clash(ctx: Ctx, slot: String, name: String, ints: Profile, owner: Any, newCards: () -> Int) {
    val fold = AutoEqName.foldKey(name)
    val hit = ctx.device.eq[slot]?.names.orEmpty().firstOrNull { AutoEqName.foldKey(it.name ?: "") == fold }
    when {
        hit == null -> ctx.toast.show(NOT_SAVED, NAME_TAKEN)
        hit.preset == true -> ctx.sheet.open(REPLACE_TITLE, listOf(REPLACE, KEEP), 1, listOf(name), owner = owner, infoMixed = { listOf(true) }) { if (it == 0) savePreset(ctx, slot, name, ints, true, owner, newCards) }
        else -> ctx.sheet.open(name, listOf(USE, SAVE_AS), info = listOf(NAME_TAKEN), owner = owner, titleMixed = true) { i ->
            if (i == 0) {
                ctx.control.eqSet(slot, key = hit.key)
                imported(ctx)
            } else {
                ctx.sheet.openEntry(SAVE_PRESET, owner) {
                    TextEntry(name) { text ->
                        if (!AutoEqName.validName(text)) {
                            ctx.toast.show(SAVE_PRESET, NAME_NOT_ALLOWED)
                        } else {
                            ctx.sheet.close()
                            savePreset(ctx, slot, text, ints, false, owner, newCards)
                        }
                    }
                }
            }
        }
    }
}
