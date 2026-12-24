package net.seilent.funecomp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.seilent.funecomp.DriveSeam
import net.seilent.funecomp.Tap
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.touch.Slop
import net.seilent.funekit.kit.wrapAt
import net.seilent.funekit.px
import net.seilent.funekit.screens.host.Bleed
import net.seilent.funekit.screens.host.LocalBleed
import net.seilent.funekit.screens.host.bleed
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val OFF = "off"
internal const val ON = "on"
internal const val YES = "yes"
internal const val NO = "no"
private const val LINE_MAX = 2
private const val SHEET_TAG = "sheet"
internal const val PHOTO_SHEET = "artist photo"
internal const val ACCOUNT_SHEET = "account"

class Keep(val list: LazyListState, val index: Int, val top: Float)

data class SheetNames(val kind: String? = null, val items: Boolean = false, val lines: Set<Int> = emptySet())

internal data class DrawnLine(val text: String, val mixed: Boolean, val value: String, val at: Int)

internal data class DrawnSheet(val title: String, val items: List<String>, val lines: List<DrawnLine>, val values: List<String>, val focus: Int, val names: SheetNames?)

fun Ui.keep(list: LazyListState, index: Int) = Keep(list, index, px(contentTop) + scale.headerDrop)

val LocalSheet = staticCompositionLocalOf<SheetState?> { null }

@Stable
class SheetState {
    var shown by mutableStateOf(false)
        private set
    var title by mutableStateOf("")
        private set
    var items by mutableStateOf(emptyList<String>())
        private set
    private var lines by mutableStateOf<() -> List<String>>({ emptyList() })
    private var lineValues by mutableStateOf<() -> List<String>>({ emptyList() })
    private var lineMixed by mutableStateOf<() -> List<Boolean>>({ emptyList() })
    private var lineDrop by mutableStateOf<() -> List<Boolean>>({ emptyList() })
    private var values by mutableStateOf<() -> List<String>>({ emptyList() })
    private var itemCase by mutableStateOf<() -> List<Boolean>>({ emptyList() })
    var titleMixed by mutableStateOf(false)
        private set
    var oneLine by mutableStateOf(false)
        private set
    val info: List<String> get() = lines()
    val infoValues: List<String> get() = lineValues()
    val infoMixed: List<Boolean> get() = lineMixed()
    val infoDrop: List<Boolean> get() = lineDrop()
    val itemValues: List<String> get() = values()
    val itemMixed: List<Boolean> get() = itemCase()
    internal var drawn by mutableStateOf<DrawnSheet?>(null)
    internal var names: SheetNames? = null
        private set
    var focus by mutableIntStateOf(0)
    var entry by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set
    private var pick: (Int, Tap) -> Unit = { _, _ -> }
    private var dismiss: () -> Unit = {}
    private var onClosed: () -> Unit = {}
    private var marked by mutableStateOf<() -> Int>({ -1 })
    val markItem: Int get() = marked()
    var armed by mutableStateOf(false)
        private set
    private var rise = false
    internal var downAt = 0L
    var rising: (Long) -> Boolean = { false }
    var guard = 0L
        private set
    var opened by mutableIntStateOf(0)
        private set
    var owner: Any? = null
        private set
    var keep: Keep? = null
        private set
    var page: () -> Any? = { null }
    var started: () -> Boolean = { true }
    var stacked: () -> Unit = {}
    var cut: (Boolean) -> Unit = {}
    var ready: () -> Boolean = { true }
    var kit: Any? = null
    var entryClosed: () -> Unit = {}
    var settled: () -> Boolean = { true }
    private var openedOn: Any? = null
    var stoppedClose = false
        private set
    var rows = false
        private set
    var lands by mutableIntStateOf(0)
        private set
    var landOpened = 0
        private set
    val pageChanged: Boolean get() = page() != openedOn
    var past by mutableFloatStateOf(0f)
    var pastList by mutableStateOf<LazyListState?>(null)

    fun open(
        title: String,
        items: List<String>,
        focus: Int = 0,
        info: List<String> = emptyList(),
        onDismiss: () -> Unit = {},
        owner: Any? = null,
        infoValues: () -> List<String> = { emptyList() },
        itemValues: () -> List<String> = { emptyList() },
        infoMixed: () -> List<Boolean> = { emptyList() },
        infoDrop: () -> List<Boolean> = { emptyList() },
        itemMixed: () -> List<Boolean> = { emptyList() },
        titleMixed: Boolean = false,
        infoLines: () -> List<String> = { info },
        keep: Keep? = null,
        guard: Long = 0L,
        rise: Boolean = false,
        mark: () -> Int = { -1 },
        named: SheetNames? = null,
        rows: Boolean = false,
        pick: (Int) -> Unit,
    ): Boolean = open(title, items, focus, info, onDismiss, owner, infoValues, itemValues, infoMixed, infoDrop, itemMixed, titleMixed, infoLines, keep, guard, rise, mark = mark, named = named, rows = rows) { i, _ -> pick(i) }

    fun open(
        title: String,
        items: List<String>,
        focus: Int = 0,
        info: List<String> = emptyList(),
        onDismiss: () -> Unit = {},
        owner: Any? = null,
        infoValues: () -> List<String> = { emptyList() },
        itemValues: () -> List<String> = { emptyList() },
        infoMixed: () -> List<Boolean> = { emptyList() },
        infoDrop: () -> List<Boolean> = { emptyList() },
        itemMixed: () -> List<Boolean> = { emptyList() },
        titleMixed: Boolean = false,
        infoLines: () -> List<String> = { info },
        keep: Keep? = null,
        guard: Long = 0L,
        rise: Boolean = false,
        oneLine: Boolean = false,
        mark: () -> Int = { -1 },
        named: SheetNames? = null,
        rows: Boolean = false,
        pick: (Int, Tap) -> Unit,
    ): Boolean {
        if (!settled()) return false
        if (rise && shown) close(dismissed = false)
        if (shown && entry != null) entryClosed()
        this.owner = owner
        this.rows = rows
        this.guard = guard
        armed = guard > 0
        this.rise = rise
        openedOn = page()
        stoppedClose = false
        opened++
        drawn = null
        names = named
        this.marked = mark
        this.keep = keep
        this.title = title
        this.lines = infoLines
        this.lineValues = infoValues
        this.lineMixed = infoMixed
        this.lineDrop = infoDrop
        this.itemCase = itemMixed
        this.titleMixed = titleMixed
        this.oneLine = oneLine
        this.values = itemValues
        this.items = items
        this.focus = focus
        this.entry = null
        this.pick = pick
        this.dismiss = onDismiss
        this.onClosed = {}
        shown = true
        stacked()
        return true
    }

    fun openEntry(title: String, owner: Any? = null, keep: Keep? = null, closed: () -> Unit = {}, entry: @Composable () -> Unit): Boolean {
        if (!settled()) return false
        if (shown && this.entry != null) entryClosed()
        this.owner = owner
        rows = false
        guard = 0L
        rise = false
        armed = false
        openedOn = page()
        stoppedClose = false
        opened++
        drawn = null
        names = null
        this.marked = { -1 }
        this.keep = keep
        this.title = title
        this.lines = { emptyList() }
        this.lineValues = { emptyList() }
        this.lineMixed = { emptyList() }
        this.lineDrop = { emptyList() }
        this.itemCase = { emptyList() }
        this.titleMixed = false
        this.oneLine = false
        this.values = { emptyList() }
        this.items = listOf("")
        this.focus = 0
        this.entry = entry
        this.pick = { _, _ -> }
        this.dismiss = {}
        this.onClosed = closed
        shown = true
        stacked()
        return true
    }

    fun press(i: Int) {
        if (!shown || entry != null || armed || (rise && rising(downAt))) return
        accept(i)
    }

    fun click(i: Int): Boolean {
        if (!shown || entry != null || armed || (rise && rising(SystemClock.uptimeMillis()))) return false
        accept(i)
        return true
    }

    fun unguard() {
        armed = false
    }

    fun scrim() {
        if (shown && !armed) close()
    }

    fun accept(i: Int) {
        if (!ready()) return
        focus = i
        dismiss = {}
        val p = pick
        close()
        p(i, Tap(SystemClock.elapsedRealtime()))
    }

    fun owns(owner: Any): Boolean = shown && this.owner == owner

    fun closeIf(owner: Any) {
        if (shown && this.owner == owner) close(dismissed = false)
    }

    fun close(dismissed: Boolean = true) {
        if (!shown) return
        cut(false)
        closed(dismissed)
    }

    fun screenOff() {
        if (shown && rows) {
            closed(dismissed = false)
            cut(true)
        }
        landOpened = opened
        lands++
    }

    fun restack() {
        if (shown) stacked()
    }

    fun closed(dismissed: Boolean) {
        if (!shown) return
        stoppedClose = !started()
        shown = false
        armed = false
        owner = null
        rows = false
        keep = null
        pick = { _, _ -> }
        val d = dismiss
        dismiss = {}
        val c = onClosed
        onClosed = {}
        if (entry != null) entryClosed()
        if (dismissed) d()
        c()
    }
}

private suspend fun AwaitPointerEventScope.held(state: SheetState) {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    state.downAt = down.uptimeMillis
    if (!state.armed) return
    down.consume()
    DriveSeam.hit(SHEET_TAG, down.uptimeMillis, down.id.value)
    do {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        e.changes.forEach { it.consume() }
    } while (e.changes.any { it.pressed })
}

private fun Modifier.scrimTap(slop: Slop, state: SheetState) = pointerInput(slop, state) {
    awaitEachGesture {
        val d = awaitFirstDown(requireUnconsumed = false)
        if (d.isConsumed) return@awaitEachGesture
        d.consume()
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: return@awaitEachGesture
            if (c.isConsumed) return@awaitEachGesture
            c.consume()
            if (!slop.tap(d.position.x, d.position.y, c.position.x, c.position.y)) return@awaitEachGesture
            if (!c.pressed) {
                state.scrim()
                return@awaitEachGesture
            }
        }
    }
}

private fun firstRow(at: Int, total: Int, items: Int, rows: Int): Int = (if (items > rows) at - rows + 1 else minOf(at, total - rows)).coerceAtLeast(0)

fun onOffSheet(ctx: Ctx, title: String, on: Boolean, keep: Keep? = null, owner: Any? = null, rows: Boolean = false, set: (Boolean) -> Unit) {
    ctx.sheet.open(title, listOf(OFF, ON), if (on) 1 else 0, keep = keep, owner = owner, rows = rows) { if ((it == 1) != on) set(it == 1) }
}

private suspend fun SheetState.keepRow(k: Keep, panelTop: Float, gutter: Float, now: Boolean = false) {
    val lifted = if (pastList === k.list) past else 0f
    if (lifted == 0f) {
        past = 0f
        pastList = null
    }
    val info = k.list.layoutInfo
    val row = info.visibleItemsInfo.firstOrNull { it.index == k.index } ?: return
    val top = k.top.roundToInt().toFloat()
    val rowTop = top + row.offset
    val by = ceil(rowTop + row.size - (panelTop.roundToInt() - gutter))
    val d = keepLift(info.visibleItemsInfo.map { it.offset }, row.offset, by, gutter) ?: return
    val last = info.visibleItemsInfo.last()
    val left = if (last.index == info.totalItemsCount - 1) (last.offset + last.size - info.viewportEndOffset).toFloat() else 0f
    if (d > left) {
        pastList = k.list
        past = d - left
        withTimeoutOrNull(Tok.motion_sheet.toLong()) { snapshotFlow { k.list.layoutInfo.afterContentPadding }.first { it >= past - 1f } }
    }
    if (now) k.list.scrollBy(d) else k.list.animateScrollBy(d, tween(Tok.motion_scroll.toInt(), easing = EaseIn))
}

internal fun keepLift(tops: List<Int>, row: Int, by: Float, gutter: Float): Float? {
    if (by - row > gutter) return null
    val cap = min(by, row.toFloat())
    if (cap <= 0f) return null
    return tops.firstOrNull { it >= cap }?.toFloat()
}

private fun LazyListState.pastEnd(): Float {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return 0f
    if (last.index != info.totalItemsCount - 1) return 0f
    return (info.viewportEndOffset - last.offset - last.size).coerceAtLeast(0).toFloat()
}

private fun TextMeasurer.wrapped(text: String, style: TextStyle, width: Int): String {
    val w = { s: String -> measure(s, style, softWrap = false).size.width }
    if (w(text) <= width) return text
    val k = wrapAt(text, width, w)
    if (k <= 0) return text
    return text.substring(0, k) + "\n" + text.substring(k).trimStart(' ')
}

@Composable
private fun SheetLine(text: String, value: String, layout: TextLayoutResult, pitch: Float, h: Float, tag: String) {
    val ui = LocalUi.current
    val top = (pitch - layout.getLineBottom(0)) / 2
    Box(Modifier.size(ui.px(ui.w).dp(), h.dp()).testTag(tag)) {
        BasicText(
            text,
            Modifier.at(ui.px(Tok.edge), top).width(layout.layoutInput.constraints.maxWidth.toFloat().dp()).clipToBounds(),
            style = textStyle(Roles.dialogItem, white(Roles.dialogItem.dim)),
            overflow = TextOverflow.Clip,
            softWrap = layout.layoutInput.softWrap,
            maxLines = layout.layoutInput.maxLines,
        )
        if (value.isNotEmpty()) SheetValue(value, top + layout.firstBaseline, Tok.settingsValueDim)
    }
}

@Composable
private fun SheetValue(value: String, baseline: Float, alpha: Float) {
    val ui = LocalUi.current
    val measurer = rememberTextMeasurer()
    val c by animateColorAsState(white(alpha), tween(Tok.motion_focusAlpha.toInt()), label = "value")
    val role = Roles.settingsValue
    val w = measurer.measure(shown(value, role.case), textStyle(role, c)).size.width
    RoleText(value, role, Modifier.atBaseline(ui.px(ui.w) - ui.px(Tok.edge) - w, baseline), color = c)
}

@Composable
fun Sheet(state: SheetState, ime: WindowInsets) {
    val ui = LocalUi.current
    val progress = remember { Animatable(0f) }
    val panelTop = remember { floatArrayOf(0f) }
    val landed = remember(state) { intArrayOf(state.lands) }
    val landing = state.lands != landed[0] && state.opened == state.landOpened
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(state, lifecycle) {
        state.started = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        onDispose { state.started = { true } }
    }
    LaunchedEffect(state.shown, state.opened, state.lands) {
        val lands = state.lands
        val land = lands != landed[0] && state.opened == state.landOpened
        if (!land) landed[0] = lands
        if (state.shown) {
            val opening = progress.value < 1f
            if (land) {
                progress.snapTo(1f)
                landed[0] = lands
            }
            if (!land || opening) {
                if (state.pastList != null && state.pastList !== state.keep?.list) {
                    state.past = 0f
                    state.pastList = null
                }
                state.keep?.let { state.keepRow(it, panelTop[0], ui.px(Tok.gutter), now = land) }
                if (!land) progress.animateTo(1f, tween(Tok.motion_sheet.toInt(), easing = Decel))
            }
        } else if (land || progress.value == 0f || state.stoppedClose) {
            progress.snapTo(0f)
            landed[0] = lands
            state.past = 0f
            state.pastList = null
        } else if (state.pageChanged) {
            state.past = 0f
            state.pastList = null
            progress.animateTo(0f, tween(Tok.motion_sheet.toInt(), easing = Decel))
        } else {
            val back = state.pastList
            val over = back?.pastEnd() ?: 0f
            coroutineScope {
                launch { progress.animateTo(0f, tween(Tok.motion_sheet.toInt(), easing = Decel)) }
                if (back != null && over > 0f) back.animateScrollBy(-over, tween(Tok.motion_scroll.toInt(), easing = Decel))
                state.past = 0f
                state.pastList = null
            }
        }
    }
    LaunchedEffect(state.opened) {
        if (state.armed) {
            delay(state.guard)
            state.unguard()
        }
    }
    if (!state.shown && (progress.value <= 0f || state.stoppedClose || landing)) return
    val measurer = rememberTextMeasurer()
    val edge = ui.px(Tok.edge)
    val pitch = ui.px(Tok.settingsPitch).roundToInt().toFloat()
    val gutter = ui.px(Tok.gutter)
    val w = ui.px(ui.w)
    val titleRole = if (state.titleMixed) Roles.dialogTitle.copy(case = Case.MIXED) else Roles.dialogTitle
    val titleH = if (state.title.isEmpty()) 0f else measurer.measure(shown(state.title, titleRole.case), textStyle(titleRole, white(1f))).size.height.toFloat()
    val density = LocalDensity.current
    val lift = ime.getBottom(density).toFloat()
    val screenH = ui.px(ui.h) - lift
    val itemValues = state.itemValues
    val itemMixed = state.itemMixed
    val itemStyle = textStyle(Roles.dialogItem, white(1f))
    val valueStyle = textStyle(Roles.settingsValue, white(1f))
    fun slot(value: String) = (if (value.isEmpty()) w - 2 * edge else w - 2 * edge - measurer.measure(shown(value, Roles.settingsValue.case), valueStyle).size.width - gutter).coerceAtLeast(0f)
    val all = state.info
    val drop = state.infoDrop
    val keep = all.indices.filter { i ->
        val m = state.infoMixed.getOrElse(i) { false }
        val room = slot(state.infoValues.getOrElse(i) { "" }).roundToInt()
        val t = shown(all[i], if (m) Case.MIXED else Roles.dialogItem.case)
        !drop.getOrElse(i) { false } || if (m) measurer.measure(t, itemStyle, softWrap = true, constraints = Constraints(maxWidth = room)).lineCount <= LINE_MAX else measurer.measure(t, itemStyle, softWrap = false).size.width <= room
    }
    val lines = keep.map { all[it] }
    val lineValues = keep.map { state.infoValues.getOrElse(it) { "" } }
    val mixed = keep.map { state.infoMixed.getOrElse(it) { false } }
    SideEffect { state.drawn = DrawnSheet(state.title, state.items, lines.indices.map { DrawnLine(lines[it], mixed[it], lineValues[it], keep[it]) }, itemValues, state.focus, state.names) }
    val widths = lines.indices.map { slot(lineValues.getOrElse(it) { "" }).roundToInt() }
    val texts = remember(measurer, itemStyle, lines, mixed, widths, state.oneLine) {
        lines.mapIndexed { i, line ->
            val m = mixed.getOrElse(i) { false }
            val t = shown(line, if (m) Case.MIXED else Roles.dialogItem.case)
            if (state.oneLine || !m) t else measurer.wrapped(t, itemStyle, widths[i])
        }
    }
    val layouts = texts.mapIndexed { i, t -> measurer.measure(t, itemStyle, overflow = TextOverflow.Clip, softWrap = false, maxLines = if (state.oneLine) 1 else LINE_MAX, constraints = Constraints(maxWidth = widths[i])) }
    val heights = layouts.map { pitch + (it.getLineBottom(it.lineCount - 1) - it.getLineBottom(0)).roundToInt() }
    val wanted = edge + titleH + heights.sum() + state.items.size * pitch + edge
    val panelH = minOf(wanted, screenH)
    val full = if (state.entry != null) wanted else panelH
    val short = full - panelH
    val shift = if (short <= edge) short else edge + titleH
    panelTop[0] = screenH - panelH
    val p = if (landing) 1f else progress.value
    val panelY = screenH - panelH + (1f - p) * panelH
    val room = (full - edge - titleH).coerceAtLeast(0f)
    val rows = floor(room / pitch).toInt()
    val cap = maxOf(1, rows - minOf(state.items.size, 2)) * pitch
    var fixed = 0
    var fixedH = 0f
    while (fixed < heights.size && (fixed == 0 || fixedH + heights[fixed] <= cap)) {
        fixedH += heights[fixed]
        fixed++
    }
    val listH = (if (full == wanted) heights.sum() - fixedH + state.items.size * pitch else floor((room - fixedH) / pitch) * pitch).coerceAtLeast(0f)
    val listRows = floor(listH / pitch).toInt()
    val scrolled = lines.size - fixed
    val slop = remember(ui) { Slop(px(Tok.touchSlop, ui.scale.touchPpu).toFloat(), px(Tok.gesture_swipe, ui.scale.touchPpu).toFloat()) }
    val list = remember(state.title, state.items, state.shown) { LazyListState(firstRow(state.focus + scrolled, scrolled + state.items.size, state.items.size, listRows)) }
    Box(Modifier.fillMaxSize().testTag(SHEET_TAG).then(DriveSeam.taken(SHEET_TAG)).pointerInput(state) { awaitEachGesture { held(state) } }) {
        val b = LocalBleed.current
        Box(Modifier.fillMaxSize().bleed(b).background(Ink.bg.copy(alpha = Tok.scrim_sheet_alpha * p)).scrimTap(slop, state))
        Box(Modifier.fillMaxSize().drawWithContent { clipRect(-b.left.toFloat(), 0f, size.width + b.right, size.height) { this@drawWithContent.drawContent() } }) {
            Box(
                Modifier.offset { IntOffset(0, panelY.roundToInt()) }.size(w.dp(), panelH.dp()).bleed(Bleed(b.left, 0, b.right, 0))
                    .alpha(p).background(Color(Tok.color_bgElevated)).then(DriveSeam.taken("sheet.panel")).press({}),
            )
            Box(
                Modifier.offset { IntOffset(0, panelY.roundToInt()) }.size(w.dp(), panelH.dp())
                    .alpha(p).clipToBounds().testTag("sheet.panel"),
            ) {
                if (state.title.isNotEmpty()) RoleText(state.title, titleRole, Modifier.at(edge, edge - shift).width((w - 2 * edge).dp()).clipToBounds().testTag("sheet.title"))
                var y = edge + titleH - shift
                for (i in 0 until fixed) {
                    val at = y
                    Box(Modifier.offset { IntOffset(0, at.roundToInt()) }) {
                        SheetLine(texts[i], lineValues.getOrElse(i) { "" }, layouts[i], pitch, heights[i], if (i == 0) "sheet.info" else "sheet.info.$i")
                    }
                    y += heights[i]
                }
                Box(Modifier.offset { IntOffset(0, (edge + titleH + fixedH - shift).roundToInt()) }.size(w.dp(), listH.dp())) {
                    val scrolling = remember(list) { { list.isScrollInProgress } }
                    CompositionLocalProvider(LocalScrolling provides scrolling) {
                        val feed = remember { FlingFeed() }
                        LazyColumn(
                            Modifier.fillMaxSize().flingFeed(feed).testTag("sheet.list").then(DriveSeam.list("sheet.list")),
                            state = list,
                            flingBehavior = rememberFling(Tok.motion_listFlingRetention, Tok.motion_listFlingStop, feed),
                        ) {
                            items(scrolled, key = { "info${fixed + it}" }) { j ->
                                val i = fixed + j
                                SheetLine(texts[i], lineValues.getOrElse(i) { "" }, layouts[i], pitch, heights[i], if (i == 0) "sheet.info" else "sheet.info.$i")
                            }
                            itemsIndexed(state.items, key = { i, _ -> "item${state.opened}.$i" }) { i, item ->
                                val on = i == state.focus
                                val value = itemValues.getOrElse(i) { "" }
                                val press = rememberPress()
                                val step = rememberStep()
                                Box(
                                    Modifier.size(w.dp(), pitch.dp()).press({
                                        state.press(i)
                                        if (!state.shown) step.keep()
                                    }, press = press, step = step, tag = "sheet.item.$i").semantics { onClick { state.click(i) } },
                                ) {
                                    val entry = state.entry
                                    if (entry != null) {
                                        Box(Modifier.at(edge, pitch / 2, ay = 0.5f).width((w - 2 * edge).dp())) { entry() }
                                    } else {
                                        val marked = i == state.markItem
                                        val alpha = if (on) Roles.dialogItem.alpha else Roles.dialogItem.dim
                                        val c by animateColorAsState(if (marked) Accent.copy(alpha = alpha) else white(alpha), tween(Tok.motion_focusAlpha.toInt()), label = "item")
                                        val role = if (itemMixed.getOrElse(i) { false }) Roles.dialogItem.copy(case = Case.MIXED) else Roles.dialogItem
                                        RoleText(item, role, Modifier.at(edge, pitch / 2, ay = 0.5f).width(slot(value).dp()).clipToBounds(), color = if (step.on) (if (marked) Accent else white(Tok.alpha_full)) else c, glow = if (marked && !AccentOff) null else press.word)
                                        if (value.isNotEmpty()) {
                                            val t = measurer.measure(shown(item, role.case), itemStyle)
                                            SheetValue(value, (pitch - t.size.height) / 2 + t.firstBaseline, if (on) Tok.settingsValueFocused else Tok.settingsValueDim)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val span = remember(list) { ListSpan() }
                    ScrollThumb(list, { list.isScrollInProgress }, { span.of(list, { j -> if (j < scrolled) heights[fixed + j] else pitch }) })
                }
            }
        }
    }
}

@Stable
class ToastState {
    var artist by mutableStateOf("")
        private set
    var title by mutableStateOf("")
        private set
    var shows by mutableIntStateOf(0)
        private set
    var grid by mutableStateOf(false)
        internal set
    var holding by mutableStateOf(false)
        internal set
    var up by mutableStateOf(false)
        internal set
    var hides by mutableIntStateOf(0)
        private set
    internal var hidden = 0
        private set
    internal var holds = false
        private set

    fun show(artist: String, title: String, holds: Boolean = false) {
        this.artist = artist
        this.title = title
        this.holds = holds
        holding = holds
        shows++
    }

    fun hide() {
        artist = ""
        title = ""
        hidden = shows
        holds = false
        holding = false
        hides++
    }
}

internal enum class ToastPhase { HIDDEN, IN, HOLD, OUT }

internal class ToastLegs {
    private var live = false
    private var inAt = 0L
    private var holdAt = 0L
    private var inFrom = 0f
    private var fadeFrom = 0f
    var holdEnd = 0L
        private set

    fun phase(t: Long) = when {
        !live -> ToastPhase.HIDDEN
        t < holdAt -> ToastPhase.IN
        t < holdEnd -> ToastPhase.HOLD
        t < holdEnd + OUT_MS -> ToastPhase.OUT
        else -> ToastPhase.HIDDEN
    }

    fun pos(t: Long) = when (phase(t)) {
        ToastPhase.IN -> min(1f, inFrom + (t - inAt) / Tok.motion_toastRise)
        ToastPhase.HOLD -> 1f
        ToastPhase.OUT -> 1f - ((t - holdEnd - Tok.motion_toastOutMoveAt) / Tok.motion_toastOutMove).coerceIn(0f, 1f)
        ToastPhase.HIDDEN -> 0f
    }

    fun fade(t: Long) = when (phase(t)) {
        ToastPhase.IN -> if (inFrom >= 1f) 1f else fadeFrom + (1f - fadeFrom) * (pos(t) - inFrom) / (1f - inFrom)
        ToastPhase.HOLD -> 1f
        ToastPhase.OUT -> 1f - EaseOut.transform(((t - holdEnd - Tok.motion_toastOutAt) / Tok.motion_toastOut).coerceIn(0f, 1f))
        ToastPhase.HIDDEN -> 0f
    }

    fun show(t: Long, held: Boolean): ToastPhase {
        val p = phase(t)
        if (p == ToastPhase.HOLD) holdAt = t
        if (p == ToastPhase.HIDDEN || p == ToastPhase.OUT) {
            fadeFrom = if (p == ToastPhase.OUT) fade(t) else 0f
            inFrom = if (p == ToastPhase.OUT) pos(t) else 0f
            inAt = t
            holdAt = t + (Tok.motion_toastRise * (1f - inFrom)).roundToLong()
            live = true
        }
        holdEnd = if (held) Long.MAX_VALUE else holdAt + Tok.motion_toastHold.toLong()
        return p
    }

    fun leave(t: Long) {
        if (holdEnd == Long.MAX_VALUE) holdEnd = max(t, holdAt)
    }

    fun cut() {
        live = false
    }

    companion object {
        val OUT_MS = max(Tok.motion_toastOutAt + Tok.motion_toastOut, Tok.motion_toastOutMoveAt + Tok.motion_toastOutMove).toLong()
    }
}

internal val LocalStripRoom = compositionLocalOf { 0f }

@Composable
fun Toast(state: ToastState, held: Pair<String, String>? = null, covered: Boolean = false, over: Boolean = false, np: Boolean = false, ring: Int = 0, halo: Int = 0) {
    val ui = LocalUi.current
    val legs = remember { ToastLegs() }
    var now by remember { mutableLongStateOf(0L) }
    var top by remember { mutableStateOf(true) }
    var aside by remember { mutableStateOf(false) }
    var risen by remember { mutableStateOf(false) }
    val cover by rememberUpdatedState(covered)
    val place by rememberUpdatedState(over || np)
    val beside by rememberUpdatedState(held != null && np)
    LaunchedEffect(covered) {
        if (covered) risen = true
    }
    LaunchedEffect(over) {
        if (over) top = true
    }
    LaunchedEffect(held != null, over || np, np) {
        if (held != null) {
            top = over || np
            aside = np
        }
    }
    var artist by remember { mutableStateOf(held?.first ?: "") }
    var title by remember { mutableStateOf(held?.second ?: "") }
    val heldNow by rememberUpdatedState(held)
    val swapAt = remember { longArrayOf(-1L) }
    LaunchedEffect(held) {
        if (held != null && swapAt[0] < 0) {
            artist = held.first
            title = held.second
        }
    }
    val handled = remember { intArrayOf(state.shows) }
    val cuts = remember { intArrayOf(state.hides) }
    LaunchedEffect(state.shows, held != null, state.hides) {
        val gone = state.hides != cuts[0]
        val fresh = state.shows != handled[0] && state.hidden != state.shows
        handled[0] = state.shows
        cuts[0] = state.hides
        if (gone) {
            swapAt[0] = -1L
            if (held == null || legs.holdEnd != Long.MAX_VALUE) legs.cut()
        }
        if (fresh) {
            artist = state.artist
            title = state.title
        } else if (gone && held != null) {
            artist = held.first
            title = held.second
        }
        state.holding = if (fresh) state.holds else state.holding && held == null
        val t = withFrameMillis { it }
        if (held == null && !fresh) {
            legs.leave(if (swapAt[0] < 0) t else max(t, swapAt[0] + Tok.motion_toastHold.toLong()))
            swapAt[0] = -1L
        } else {
            val p = legs.show(t, held != null)
            if (p == ToastPhase.HIDDEN) {
                top = place
                aside = beside
            }
            if (p == ToastPhase.HIDDEN || p == ToastPhase.OUT) risen = cover
            if (fresh && held != null) swapAt[0] = t
        }
        state.up = legs.phase(t) != ToastPhase.HIDDEN
        now = t
        while (true) {
            val back = swapAt[0] + Tok.motion_toastHold.toLong()
            if (swapAt[0] >= 0 && now >= back) {
                heldNow?.let {
                    artist = it.first
                    title = it.second
                    state.holding = false
                }
                swapAt[0] = -1L
            }
            when (legs.phase(now)) {
                ToastPhase.HIDDEN -> {
                    state.holding = false
                    state.up = false
                    return@LaunchedEffect
                }
                ToastPhase.HOLD -> when {
                    legs.holdEnd != Long.MAX_VALUE -> delay(legs.holdEnd - now)
                    swapAt[0] >= 0 -> delay(back - now)
                    else -> return@LaunchedEffect
                }
                else -> {}
            }
            withFrameMillis { now = it }
        }
    }
    val full = risen && legs.phase(now) == ToastPhase.IN
    val e = if (full) 1f else legs.pos(now)
    val a = if (full) 1f else legs.fade(now)
    val cut = state.hides != cuts[0]
    val stands = held?.takeIf { cut && legs.holdEnd == Long.MAX_VALUE }
    if (e <= 0f || a <= 0f || covered || (cut && stands == null)) return
    val h = ui.px(Tok.toastHeight)
    val travel = ui.px(Tok.motion_toastTravel)
    val y = if (top) -travel * (1f - e) else ui.px(ui.h) - h + travel * (1f - e)
    val strip = if (top) h else (ui.px(ui.h) - y).coerceIn(0f, h)
    val edge = ui.px(Tok.edge)
    val clear = top && aside
    val left = if (clear) ring else 0
    val inset = if (clear) (ui.px(Tok.statusGap) - halo).coerceAtLeast(0f) else edge
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(
            Modifier.offset { IntOffset(left, y.roundToInt()) }.size((ui.px(ui.w) - left).dp(), strip.dp())
                .alpha(a).background(Black).testTag("toast"),
        ) {
            Box(Modifier.at(inset, 0f).size((ui.px(ui.w) - left - inset - edge).dp(), h.dp()).clipToBounds()) {
                RoleText(stands?.first ?: artist, Roles.toastArtist, Modifier.atBaseline(0f, ui.px(Tok.toastArtistBaseline)))
                RoleText(stands?.second ?: title, Roles.toastTitle, Modifier.atBaseline(0f, ui.px(Tok.toastTitleBaseline)).testTag("toast.title"))
            }
        }
    }
}
