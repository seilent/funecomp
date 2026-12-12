package net.seilent.funecomp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.seilent.funecomp.DriveSeam
import net.seilent.funekit.Scale
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.roleStyle
import net.seilent.funekit.kit.textWidth
import net.seilent.funekit.px
import net.seilent.funekit.screens.host.Bleed
import net.seilent.funekit.screens.host.bleed
import kotlin.math.abs
import kotlin.math.min
import net.seilent.funekit.Roles as KitRoles

private const val MS_PER_S = 1000f
private const val SWIPE_DX = 10
private const val SWIPE_DY = 14
private const val HUB = "hub"

@Stable
class Entrance {
    val clock = Animatable(Float.MAX_VALUE)
    var dir by mutableIntStateOf(1)

    suspend fun run(dir: Int) {
        this.dir = dir
        clock.snapTo(0f)
        val total = maxOf(Tok.motion_pivotRows, Tok.motion_pivotRowFade)
        clock.animateTo(total, tween(total.toInt(), easing = LinearEasing))
    }

    suspend fun settle() = clock.snapTo(Float.MAX_VALUE)
}

val LocalEntrance = staticCompositionLocalOf<Entrance?> { null }

@Composable
fun Modifier.enter(): Modifier {
    val e = LocalEntrance.current ?: return this
    val shift = LocalUi.current.px(Tok.motion_pivotRowInShift)
    return graphicsLayer {
        val t = e.clock.value
        translationX = shift * e.dir * (1f - EaseOut.transform((t / Tok.motion_pivotRows).coerceIn(0f, 1f)))
        alpha = (t / Tok.motion_pivotRowFade).coerceIn(0f, 1f)
    }
}

@Stable
class PaneDrag {
    internal var land: () -> Unit = {}

    fun down() = land()
}

fun Modifier.pivotSwipe(slop: Float, swipe: Float, count: Int, active: () -> Int, slots: PressSlots?, pane: PaneDrag, onPivot: (Int) -> Unit) = pointerInput(count, slots, pane) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        pane.down()
        var dx = 0f
        var dy = 0f
        var decided = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull { it.id == down.id } ?: break
            if (!c.pressed) {
                if (decided) {
                    val t = c.position - down.position
                    val next = active() + if (t.x < 0) 1 else -1
                    if (abs(t.x) > swipe && abs(t.x) * SWIPE_DX > abs(t.y) * SWIPE_DY && next in 0 until count) onPivot(next)
                    c.consume()
                }
                break
            }
            val d = c.positionChange()
            dx += d.x
            dy += d.y
            if (!decided && abs(dx) > slop && abs(dx) > abs(dy)) {
                decided = true
                slots?.cut()
                DriveSeam.hit(HUB, down.uptimeMillis, down.id.value)
            }
            if (decided) c.consume()
            if (!decided && abs(dy) > slop) break
        }
    }
}

@Composable
fun HubPage(
    header: String,
    onBack: () -> Unit,
    pivots: List<String> = emptyList(),
    active: Int = 0,
    onPivot: (Int) -> Unit = {},
    count: String? = null,
    keepEnd: Boolean = false,
    headerX: Float = Tok.page_headerX,
    headerAlpha: Float = Roles.pageHeader.alpha,
    headerCase: Case = Roles.pageHeader.case,
    headerWeight: FontWeight = Roles.pageHeader.weight,
    headerEnd: Float = LocalUi.current.headerEnd,
    headerWins: Boolean = false,
    content: @Composable (Int) -> Unit,
) {
    val entrance = remember { Entrance() }
    var shownPivot by rememberSaveable { mutableIntStateOf(active) }
    var shownName by rememberSaveable { mutableStateOf(pivots.getOrNull(active)) }
    val out = remember { Animatable(0f) }
    var dir by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    val pane = remember { PaneDrag() }
    val landed = remember { booleanArrayOf(false) }
    var land by remember { mutableIntStateOf(0) }
    pane.land = {
        if (out.isRunning) {
            landed[0] = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) { out.snapTo(1f) }
            land++
        } else if (entrance.clock.isRunning) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { entrance.settle() }
            land++
        }
    }
    val target = pivots.getOrNull(active)
    val named = pivots.isNotEmpty()
    val shownAt = if (!named) shownPivot else shownName?.let { pivots.indexOf(it) } ?: active
    SideEffect { if (named && shownAt >= 0 && shownAt != shownPivot) shownPivot = shownAt }
    LaunchedEffect(if (named) target else active) {
        val from = if (named) shownName?.let { pivots.indexOf(it) }?.takeIf { it >= 0 } ?: shownPivot else shownPivot
        if (if (named) target == shownName || shownName == null else active == shownPivot) {
            shownPivot = active
            shownName = target
            out.snapTo(0f)
            entrance.settle()
            return@LaunchedEffect
        }
        dir = if (active > from) 1 else -1
        landed[0] = false
        try {
            out.animateTo(1f, tween(Tok.motion_pivotOut.toInt(), easing = LinearEasing))
        } catch (e: CancellationException) {
            if (!landed[0] || !isActive) throw e
        }
        shownPivot = active
        shownName = target
        out.snapTo(0f)
        if (landed[0]) entrance.settle() else launch { entrance.run(dir) }
    }
    val ui = LocalUi.current
    val current by rememberUpdatedState(active)
    val slots = LocalPressSlots.current
    val swipe = if (pivots.size > 1) Modifier.pivotSwipe(ui.px(Tok.touchSlop), ui.px(Tok.gesture_swipe), pivots.size, { current }, slots, pane, onPivot) else Modifier
    val drop = ui.scale.headerDrop
    Box(Modifier.fillMaxSize().bleed(Bleed(top = drop)).then(swipe).testTag(HUB)) {
        Box(Modifier.fillMaxSize().padding(top = drop.toFloat().dp())) {
            PageSurface()
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    translationX = -dir * ui.px(Tok.motion_pivotPaneSpeed * Tok.motion_pivotOut / MS_PER_S) * out.value
                    alpha = 1f - out.value
                },
            ) {
                CompositionLocalProvider(LocalEntrance provides entrance) {
                    content(shownAt)
                }
            }
            val end = if (count.isNullOrEmpty()) headerEnd else min(headerEnd, ui.headerEndAbove(Roles.listCount))
            if (headerWins && pivots.isNotEmpty()) PivotStrip(pivots, active, onPivot, land)
            CroppedHeader(header, onBack = onBack, x = headerX, alpha = headerAlpha, case = headerCase, weight = headerWeight, end = end)
            if (!headerWins && pivots.isNotEmpty()) PivotStrip(pivots, active, onPivot, land)
            if (count != null) {
                val x = ui.px(Tok.hubEdge)
                val room = ui.px(ui.w) - 2 * x
                val measurer = rememberTextMeasurer()
                if (keepEnd && measurer.measure(shown(count, Roles.listCount.case), textStyle(Roles.listCount, white(Roles.listCount.alpha))).size.width > room) {
                    Box(Modifier.at(x, 0f).size(room.dp(), ui.px(ui.h).dp()).clipToBounds()) {
                        RoleText(count, Roles.listCount, Modifier.atBaseline(room, ui.px(ui.pivotBaseline), ax = 1f).testTag("count"))
                    }
                } else {
                    RoleText(count, Roles.listCount, Modifier.atBaseline(x, ui.px(ui.pivotBaseline)).testTag("count"))
                }
            }
        }
    }
}

@Composable
internal fun rememberSubFit(s: Scale): (List<String>) -> String {
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    return remember(s, fonts, density) {
        val width = textWidth(KitRoles.homeSubtitle, roleStyle(KitRoles.homeSubtitle, s, density, Ink.white, ppu = s.stdPpu), fonts, density, null, s.board.fontHanMinPx)
        val room = s.widthPx - px(s.homeLay.textX + Tok.homeSubtitleX + Tok.edge, s.stdPpu)
        val fit: (List<String>) -> String = { names -> wholeNames(names) { width(it) <= room } }
        fit
    }
}

fun wholeNames(names: List<String>, fits: (String) -> Boolean): String {
    var line = names.firstOrNull() ?: return ""
    for (n in names.drop(1)) {
        if (!fits("$line $n")) break
        line = "$line $n"
    }
    return line
}
