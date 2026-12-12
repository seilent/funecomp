package net.seilent.funecomp.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FloatDecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.generateDecayAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import net.seilent.funecomp.DriveSeam
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.hostGround
import net.seilent.funekit.kit.rememberCovers
import net.seilent.funekit.kit.settingMeasure
import net.seilent.funekit.kit.titleLines
import net.seilent.funekit.kit.touch.Velocity
import net.seilent.funekit.kit.valueLines
import net.seilent.funekit.kit.wideLine
import net.seilent.funekit.screens.host.IdleClock
import net.seilent.funekit.screens.host.IdleHold
import net.seilent.funekit.screens.host.LocalBleed
import net.seilent.funekit.screens.host.bleed

private const val MS_PER_S = 1000f
private const val PLACEHOLDER = "search"
private const val ROW_PRIMARY = "primary"
private const val ROW_SECONDARY = "secondary"
private const val NS_PER_S = 1_000_000_000L

@Composable
fun Float.dp() = with(LocalDensity.current) { this@dp.toDp() }

fun Modifier.press(onTap: (Offset) -> Unit, onLong: (() -> Unit)? = null, press: PressState? = null, onDown: () -> Unit = {}, step: PressedStep? = null, tag: String? = null) = composed {
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLong)
    val down by rememberUpdatedState(onDown)
    val hasLong = onLong != null
    val taken = if (tag == null) Modifier else DriveSeam.taken(tag)
    if (press == null && step == null) {
        taken.pointerInput(hasLong) {
            detectTapGestures(
                onPress = {
                    down()
                    tryAwaitRelease()
                },
                onLongPress = if (hasLong) { _: Offset -> long?.invoke() } else null,
                onTap = { tap(it) },
            )
        }
    } else {
        val scrolling = LocalScrolling.current
        val gesture = taken.pointerInput(hasLong, press, step, scrolling) { pressGesture(press, step, hasLong, scrolling, { long?.invoke() }, { down() }) { tap(it) } }
        if (press == null) gesture else gesture.pressGlow(LocalUi.current, press.word) { press }
    }
}.then(if (tag == null) Modifier else Modifier.testTag(tag))

private sealed interface Outcome {
    class Up(val change: PointerInputChange) : Outcome

    class Slop(val at: Long) : Outcome

    data object Gone : Outcome
}

private suspend fun AwaitPointerEventScope.track(first: PointerInputChange, slop: Float): Outcome {
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: return Outcome.Gone
        if (!c.pressed) return if (c.isConsumed) Outcome.Gone else Outcome.Up(c)
        if (c.isConsumed || c.isOutOfBounds(size, extendedTouchPadding) || (c.position - first.position).getDistance() > slop) return Outcome.Slop(c.uptimeMillis)
        val f = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == first.id }
        if (f != null && f.isConsumed) return Outcome.Slop(f.uptimeMillis)
    }
}

private suspend fun AwaitPointerEventScope.untilUp(first: PointerInputChange, consume: Boolean) {
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: return
        if (consume) c.consume()
        if (!c.pressed) return
    }
}

private suspend fun PointerInputScope.pressGesture(press: PressState?, step: PressedStep?, hasLong: Boolean, scrolling: () -> Boolean, long: () -> Unit, down: () -> Unit, tap: (Offset) -> Unit) = awaitEachGesture {
    val early = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val caught = scrolling()
    val first = awaitPointerEvent().changes.firstOrNull { it.id == early.id } ?: return@awaitEachGesture
    if (first.isConsumed || !first.pressed) return@awaitEachGesture
    first.consume()
    if (caught) {
        untilUp(first, false)
        return@awaitEachGesture
    }
    press?.down(first.uptimeMillis)
    step?.down(first.uptimeMillis)
    down()
    val slop = viewConfiguration.touchSlop
    val outcome = if (hasLong) withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { track(first, slop) } else track(first, slop)
    when (outcome) {
        null -> {
            press?.reset()
            step?.reset()
            long()
            untilUp(first, true)
        }
        is Outcome.Up -> {
            press?.tap(outcome.change.uptimeMillis)
            step?.up(outcome.change.uptimeMillis)
            outcome.change.consume()
            tap(outcome.change.position)
        }
        is Outcome.Slop -> {
            press?.cancel(outcome.at)
            step?.up(outcome.at)
            untilUp(first, false)
        }
        Outcome.Gone -> {
            press?.reset()
            step?.reset()
        }
    }
}

@Composable
fun Pressable(onTap: (Offset) -> Unit, modifier: Modifier = Modifier, onLong: (() -> Unit)? = null, onDown: () -> Unit = {}, press: PressState = rememberPress(), step: PressedStep? = null, tag: String? = null, content: @Composable () -> Unit) {
    Box(modifier.press(onTap, onLong, press, onDown, step, tag)) { content() }
}

@Composable
fun ProgressBar(x: Float, y: Float, w: Float, thick: Float, fill: Float, tag: String) {
    Box(Modifier.at(x, y).size(w.dp(), thick.dp()).background(white(Tok.npBarTrack)).testTag("$tag.track"))
    Box(Modifier.at(x, y).size((w * fill).dp(), thick.dp()).background(Accent).testTag("$tag.progress"))
}

@Composable
fun PageSurface() {
    Box(
        Modifier.fillMaxSize().bleed(LocalBleed.current).hostGround().then(
            if (AccentOff) Modifier else Modifier.background(Brush.verticalGradient(listOf(Accent.copy(alpha = Tok.pageSurface_alphaTop), Accent.copy(alpha = 0f)))),
        ),
    )
}

@Composable
fun HeaderWord(text: String, role: Role, x: Float, tracking: Float, tag: String = "header", onBack: (() -> Unit)? = null, end: Float = LocalUi.current.headerEnd) {
    val ui = LocalUi.current
    val advance = rememberTextMeasurer().measure(shown(text, role.case), textStyle(role, white(role.alpha), tracking)).size.width.toFloat()
    val left = max(0f, x)
    val right = min(ui.px(ui.w), x + advance)
    val step = rememberStep()
    val drop = ui.scale.headerDrop.toFloat()
    val tapEnd = ui.px(max(Tok.headerBand, end))
    val own = LocalOwn.current
    SideEffect { if (onBack != null) own.back = Rect(left, -drop, right, tapEnd) }
    Box(Modifier.at(0f, -drop).fillMaxWidth().height((drop + ui.px(end)).dp()).clipToBounds().testTag("$tag.clip")) {
        RoleText(text, role, Modifier.atBaseline(x, drop + ui.px(Tok.page_headerBaseline)).testTag("$tag.word"), color = white(if (step.on) Tok.alpha_full else role.alpha), tracking = tracking)
    }
    val tap = if (onBack == null) {
        Modifier.testTag(tag)
    } else {
        Modifier.press({
            step.hold(Tok.motion_leave.toLong())
            onBack()
        }, step = step, tag = tag)
    }
    Box(Modifier.at(left, -drop).size(max(0f, right - left).dp(), (drop + tapEnd).dp()).then(tap))
}

@Composable
fun CroppedHeader(text: String, onBack: (() -> Unit)? = null, x: Float = Tok.page_headerX, alpha: Float = Roles.pageHeader.alpha, case: Case = Roles.pageHeader.case, weight: FontWeight = Roles.pageHeader.weight, end: Float = LocalUi.current.headerEnd) {
    val ui = LocalUi.current
    HeaderWord(text, Roles.pageHeader.copy(weight = weight, alpha = alpha, case = case), ui.px(x), Tok.trackingHeader, onBack = onBack, end = end)
}

@Composable
fun PivotStrip(labels: List<String>, active: Int, onPick: (Int) -> Unit, land: Int = 0) {
    val ui = LocalUi.current
    val measurer = rememberTextMeasurer()
    val activeStyle = textStyle(Roles.pivotActive, white(Roles.pivotActive.alpha))
    val inactiveStyle = textStyle(Roles.pivotInactive, white(Roles.pivotInactive.alpha))
    val resolver = LocalFontFamilyResolver.current
    val positions = remember(labels, active, ui, resolver) {
        val shownLabels = labels.map { shown(it, Roles.pivotActive.case) }
        val widths = shownLabels.mapIndexed { i, l -> measurer.measure(l, if (i == active) activeStyle else inactiveStyle).size.width.toFloat() }
        val inks = shownLabels.mapIndexed { i, l -> ink(l, if (i == active) Roles.pivotActive else Roles.pivotInactive, ui, resolver) }
        val p = ArrayList<Float>()
        var x = 0f
        for (i in labels.indices) {
            p += x
            if (i == labels.lastIndex) break
            x += when (i) {
                active - 1 -> widths[i] + ui.px(Tok.pivotLeadGap)
                active -> inks[i].right + ui.px(Tok.pivotActiveGap) - inks[i + 1].left
                else -> inks[i].right + ui.px(Tok.pivotGap) - inks[i + 1].left
            }.roundToInt()
        }
        p
    }
    val rest = ui.px(Tok.hubEdge)
    val last = remember { intArrayOf(active) }
    val pitch = if (last[0] != active && last[0] in positions.indices && active in positions.indices) positions[active] - positions[last[0]] else 0f
    val shift = remember(active) { Animatable(pitch) }
    SideEffect { last[0] = active }
    LaunchedEffect(active) { shift.animateTo(0f, tween(Tok.motion_pivotStrip.toInt(), easing = ExpOut6)) }
    LaunchedEffect(land) { if (land > 0) shift.snapTo(0f) }
    val row = (rest - (positions.getOrNull(active) ?: 0f) + shift.value).roundToInt()
    Box(Modifier.fillMaxWidth().height(ui.px(ui.pivotBottom).dp()).clipToBounds()) {
        labels.forEachIndexed { i, l ->
            val role = if (i == active) Roles.pivotActive else Roles.pivotInactive
            val step = rememberStep()
            val lifted = remember { booleanArrayOf(false) }
            val pick = Modifier.press({
                lifted[0] = true
                step.hold(Tok.motion_pivotStrip.toLong())
                onPick(i)
            }, onDown = { lifted[0] = false }, step = step, tag = "pivot.$l")
            RoleText(l, role, Modifier.atBaseline(row + positions[i], ui.px(ui.pivotBaseline)).then(pick), color = white(if (step.on && (i == active || !lifted[0])) Tok.alpha_full else role.alpha))
        }
    }
}

private fun inkPaint(role: Role, ui: Ui, resolver: FontFamily.Resolver): Paint {
    val size = ui.fontPx(role.size)
    return Paint().apply {
        typeface = resolver.resolve(Selawik, role.weight).value as Typeface
        textSize = size
        letterSpacing = ui.px(Tok.tracking) / size
    }
}

fun ink(text: String, role: Role, ui: Ui, resolver: FontFamily.Resolver): RectF {
    val paint = inkPaint(role, ui, resolver)
    val path = Path()
    paint.getTextPath(text, 0, text.length, 0f, 0f, path)
    return RectF().also {
        path.computeBounds(it, true)
        it.offset(-paint.letterSpacing * paint.textSize / 2, 0f)
    }
}

class MicroFling(private val k: Float, private val threshold: Float) : FloatDecayAnimationSpec {
    override val absVelocityThreshold: Float get() = threshold

    private fun t(nanos: Long) = nanos.toFloat() / NS_PER_S

    override fun getValueFromNanos(playTimeNanos: Long, initialValue: Float, initialVelocity: Float) =
        initialValue + initialVelocity / k * (1f - exp(-k * t(playTimeNanos)))

    override fun getDurationNanos(initialValue: Float, initialVelocity: Float): Long {
        if (abs(initialVelocity) <= threshold) return 0L
        return (ln(abs(initialVelocity) / threshold) / k * NS_PER_S).toLong()
    }

    override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: Float, initialVelocity: Float) =
        initialVelocity * exp(-k * t(playTimeNanos))

    override fun getTargetValue(initialValue: Float, initialVelocity: Float) =
        if (abs(initialVelocity) <= threshold) initialValue else initialValue + (initialVelocity - threshold * sign(initialVelocity)) / k
}

class FlingFeed {
    private var vel = Velocity(Tok.motion_flingWindow.toLong())
    private var lifted = false

    fun begin(t: Long, y: Float) {
        vel = Velocity(Tok.motion_flingWindow.toLong())
        lifted = false
        vel.add(t, y)
    }

    fun add(t: Long, y: Float) = vel.add(t, y)

    fun lift() {
        lifted = true
    }

    fun halt() {
        vel = Velocity(Tok.motion_flingWindow.toLong())
        lifted = true
    }

    fun take(): Velocity? = vel.takeIf { lifted }.also { lifted = false }
}

fun Modifier.flingFeed(feed: FlingFeed) = pointerInput(feed) {
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        feed.begin(first.uptimeMillis, first.position.y)
        var id = first.id
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == id } ?: break
            c.historical.forEach { feed.add(it.uptimeMillis, it.position.y) }
            feed.add(c.uptimeMillis, c.position.y)
            if (c.pressed) continue
            val next = e.changes.firstOrNull { it.pressed }
            if (next == null) {
                if (!c.isConsumed) feed.lift()
                break
            }
            id = next.id
            feed.begin(next.uptimeMillis, next.position.y)
        }
    }
}

@Composable
fun rememberFling(retention: Float = Tok.motion_flingRetention, stop: Float = Tok.flingStop, feed: FlingFeed? = null): FlingBehavior {
    val ui = LocalUi.current
    return remember(ui.u, retention, stop, feed) {
        val k = MS_PER_S / Tok.motion_flingTick * -ln(retention)
        val decay = MicroFling(k, ui.px(stop)).generateDecayAnimationSpec<Float>()
        val cap = ui.px(Tok.flingCap)
        val gate = max(ui.px(Tok.flingMin), ui.px(stop))
        val window = Tok.motion_flingWindow.toLong()
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val vel = feed?.take()
                var v0 = (if (vel != null) -vel.perS() else initialVelocity).coerceIn(-cap, cap)
                if (abs(v0) < gate) return 0f
                if (vel != null && !vel.stilled() && vel.lastAt() - vel.movedAt() <= window) {
                    val keep = retention.pow((vel.lastAt() - vel.movedAt()) / Tok.motion_flingTick)
                    val glide = v0 * (1 - keep) / k
                    if (abs(glide - scrollBy(glide)) > 0.5f) return v0
                    v0 *= keep
                }
                var last = 0f
                var left = 0f
                AnimationState(0f, v0).animateDecay(decay) {
                    val delta = value - last
                    val used = scrollBy(delta)
                    last = value
                    if (abs(delta - used) > 0.5f) {
                        left = velocity
                        cancelAnimation()
                    }
                }
                return left
            }
        }
    }
}

@Composable
fun Rows(
    top: Float,
    state: LazyListState = rememberLazyListState(),
    x: Float = 0f,
    scroll: Boolean = true,
    show: Any? = null,
    size: ((Int) -> Float)? = null,
    tail: Int = 0,
    under: WindowInsets? = null,
    head: Int = 0,
    lead: Float = 0f,
    content: LazyListScope.() -> Unit,
) {
    val ui = LocalUi.current
    Box(
        Modifier.offset { IntOffset(ui.px(x).roundToInt(), ui.px(top).roundToInt()) }
            .size((ui.px(ui.w) - ui.px(x)).dp(), (ui.px(ui.h) - ui.px(top)).dp()).clipToBounds(),
    ) {
        val sheet = LocalSheet.current
        val past = if (sheet != null && sheet.pastList === state) sheet.past else 0f
        val bottom = past + LocalStripRoom.current
        val scrolling = remember(state) { { state.isScrollInProgress } }
        CompositionLocalProvider(LocalScrolling provides scrolling) {
            val feed = remember { FlingFeed() }
            LazyColumn(
                Modifier.fillMaxSize().flingFeed(feed).testTag("rows").then(DriveSeam.list("rows")),
                state = state,
                contentPadding = PaddingValues(bottom = bottom.dp()),
                flingBehavior = rememberFling(Tok.motion_listFlingRetention, Tok.motion_listFlingStop, feed),
                userScrollEnabled = scroll,
                content = content,
            )
        }
        val span = remember(state, show) { ListSpan() }
        val density = LocalDensity.current
        val leadPx = ui.px(lead).roundToInt()
        ScrollThumb(show, { state.isScrollInProgress }, { span.of(state, size, tail, under?.getBottom(density) ?: 0, bottom.roundToInt(), head, leadPx) })
    }
}

@Composable
fun StateLine(text: String, tag: String, onTap: (() -> Unit)? = null) {
    val ui = LocalUi.current
    Box(Modifier.at(0f, ui.px(ui.contentTop))) { StateRow(text, tag, onTap) }
}

@Composable
fun StateRow(text: String, tag: String, onTap: (() -> Unit)? = null) {
    val ui = LocalUi.current
    val h = ui.px(Tok.rowHeight)
    val step = rememberStep()
    val tap = if (onTap == null) Modifier.testTag(tag) else Modifier.press({ onTap() }, step = step, tag = tag)
    Box(Modifier.size(ui.px(ui.w).dp(), h.dp()).then(tap)) {
        RoleText(text, Roles.listPrimary, Modifier.at(ui.px(Tok.hubEdge), h / 2, ay = 0.5f), alpha = if (step.on) Tok.alpha_full else Tok.alpha_low)
    }
}

@Composable
fun ListRow(
    primary: String,
    modifier: Modifier = Modifier,
    secondary: String = "",
    focused: Boolean = false,
    tag: String? = null,
    onTap: () -> Unit = {},
) {
    val ui = LocalUi.current
    val rowW = ui.px(ui.w)
    val rowH = ui.px(Tok.rowHeight)
    val textX = ui.px(Tok.hubEdge)
    val c by animateColorAsState(
        white(if (focused) Roles.listPrimary.alpha else Roles.listPrimary.dim),
        tween(Tok.motion_focusAlpha.toInt()),
        label = "row",
    )
    val press = rememberPress()
    Pressable({ onTap() }, modifier.size(rowW.dp(), rowH.dp()), press = press, tag = tag) {
        Layout(
            content = {
                RoleText(primary, Roles.listPrimary, Modifier.layoutId(ROW_PRIMARY).testTag(ROW_PRIMARY), color = c, glow = press.word)
                if (secondary.isNotEmpty()) RoleText(secondary, Roles.listSecondary, Modifier.layoutId(ROW_SECONDARY))
            },
            modifier = Modifier.fillMaxSize(),
        ) { m, cons ->
            fun part(id: String) = m.firstOrNull { it.layoutId == id }
            val p = part(ROW_PRIMARY)!!.measure(Constraints(maxWidth = (rowW - ui.px(Tok.hubEdge) - textX).roundToInt().coerceAtLeast(0)))
            val s = part(ROW_SECONDARY)?.measure(Constraints(maxWidth = (rowW - ui.px(Tok.hubEdge) - textX).roundToInt().coerceAtLeast(0)))
            layout(cons.maxWidth, cons.maxHeight) {
                val py = if (s != null) ui.px(Tok.rowTextInset).roundToInt() else ((rowH - p.height) / 2).roundToInt()
                p.place(textX.roundToInt(), py)
                s?.place(textX.roundToInt(), (rowH - ui.px(Tok.rowTextInset) - s.height).roundToInt())
            }
        }
    }
}

@Composable
fun SettingsRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    tag: String? = null,
    focused: Boolean = false,
    editing: Boolean = false,
    info: Boolean = false,
    swatch: Color? = null,
    words: List<String> = emptyList(),
    editable: Boolean = false,
    onLong: (() -> Unit)? = null,
    onTap: (Float) -> Unit = {},
) {
    val ui = LocalUi.current
    val rowW = ui.px(ui.w)
    val rowH = ui.px(Tok.settingsPitch)
    val titleRole = Roles.pageRowTitle
    val tc by animateColorAsState(white(if (focused) Roles.pageRowTitle.alpha else Roles.pageRowTitle.dim), tween(Tok.motion_focusAlpha.toInt()), label = "title")
    val vc by animateColorAsState(
        if (editing) Accent else white(if (focused) Tok.settingsValueFocused else Tok.settingsValueDim),
        tween(Tok.motion_focusAlpha.toInt()),
        label = "value",
    )
    val measurer = rememberTextMeasurer()
    val t = measurer.measure(shown(title, titleRole.case), textStyle(titleRole, tc))
    val bold = Roles.settingsValue.copy(weight = FontWeight.Bold)
    val valueRole = if (editing && AccentOff) bold else Roles.settingsValue
    val v = measurer.measure(shown(value, valueRole.case), textStyle(valueRole, vc))
    val edgeX = ui.px(Tok.hubEdge)
    val right = rowW - edgeX
    val sw = ui.px(Tok.settingsSwatch)
    val press = rememberPress()
    val glow = if (info) null else press.word
    val step = rememberStep()
    val titleColor = if (step.on) white(Tok.alpha_full) else tc
    Pressable({
        if (!focused && !info) step.hold(Tok.motion_focusAlpha.toLong())
        onTap(it.x / rowW)
    }, modifier.size(rowW.dp(), rowH.dp()), onLong, press = press, step = if (info) null else step, tag = tag) {
        val valueColor = vc
        val fonts = LocalFontFamilyResolver.current
        val density = LocalDensity.current
        val covers = rememberCovers()
        val accentOff = AccentOff
        val meas = remember(ui, fonts, density, covers, accentOff) { settingMeasure(ui.scale, fonts, density, covers, accentOff) }
        val shownTitle = shown(title, titleRole.case)
        val shownValue = shown(value, valueRole.case)
        val titleRows = remember(meas, shownTitle, shownValue, words, editable, swatch != null) {
            if (swatch != null) listOf(shownTitle) else meas.titleLines(shownTitle, words.map { shown(it, valueRole.case) } + shownValue, editable)
        }
        val valueRows = remember(meas, titleRows, shownValue, editable, swatch != null) {
            if (swatch != null || shownValue.isEmpty()) listOf(shownValue) else meas.valueLines(meas.wideLine(titleRows), shownValue, editable)
        }
        val valueStyle = textStyle(valueRole, vc)
        val valueLeft = right - valueRows.maxOf { measurer.measure(it, valueStyle).size.width }
        val limit = when {
            swatch != null -> right - sw - ui.px(Tok.gutter) - edgeX
            value.isNotEmpty() -> valueLeft - ui.px(Tok.gutter) - edgeX
            else -> right - edgeX
        }
        val titlePitch = if (titleRows.size < 2) 0f else ui.px(Tok.settingsTitlePitch)
        val titleBase = (rowH - t.size.height - titlePitch) / 2 + t.firstBaseline
        titleRows.forEachIndexed { i, line ->
            RoleText(line, titleRole, Modifier.atBaseline(edgeX, titleBase + i * titlePitch, limit).testTag("settings.title"), color = titleColor, glow = if (i == 0) glow else glow?.line())
        }
        if (swatch != null) {
            Box(Modifier.at(right - sw, (rowH - sw) / 2).size(sw.dp()).background(swatch.copy(alpha = (if (focused) Tok.settingsValueFocused else Tok.settingsValueDim) / Tok.settingsValueFocused)))
        } else if (value.isNotEmpty()) {
            val valuePitch = if (valueRows.size < 2) 0f else v.size.height.toFloat()
            val valueBase = if (valueRows.size < 2) titleBase else (rowH - v.size.height - valuePitch) / 2 + v.firstBaseline
            valueRows.forEachIndexed { i, line ->
                val lw = measurer.measure(line, valueStyle).size.width
                RoleText(line, valueRole, Modifier.atBaseline(right - lw, valueBase + i * valuePitch), color = valueColor)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchField(text: String, onChange: (String) -> Unit, tag: String, ime: ImeAction, modifier: Modifier = Modifier, idle: IdleClock? = null, top: Boolean = true, onAction: () -> Unit = {}) {
    val ui = LocalUi.current
    var focused by remember { mutableStateOf(false) }
    IdleHold(idle, top && focused && WindowInsets.isImeVisible, LocalUptime.current)
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val act: KeyboardActionScope.() -> Unit = {
        keyboard?.hide()
        focus.clearFocus()
        onAction()
    }
    BasicTextField(
        text,
        onChange,
        Modifier.atBaseline(ui.px(Tok.hubEdge), ui.px(ui.pivotBaseline)).width(ui.px(ui.w - 2 * Tok.hubEdge).dp()).then(modifier).onFocusChanged { focused = it.isFocused }.testTag(tag).then(DriveSeam.taken(tag)),
        textStyle = textStyle(Roles.listPrimary, white(Roles.listPrimary.alpha)),
        singleLine = true,
        cursorBrush = SolidColor(Accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ime),
        keyboardActions = KeyboardActions(onDone = act, onSearch = act),
        decorationBox = { inner ->
            Box {
                if (text.isEmpty()) RoleText(PLACEHOLDER, Roles.listPrimary, Modifier, alpha = Tok.alpha_low)
                inner()
            }
        },
    )
}
