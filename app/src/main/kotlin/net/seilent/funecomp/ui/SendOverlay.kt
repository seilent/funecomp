package net.seilent.funecomp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import net.seilent.funecomp.DriveSeam
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.dialogPivot
import net.seilent.funekit.kit.motion.Modal
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay as KitOverlay
import net.seilent.funekit.kit.motion.rememberOverlayFrame
import net.seilent.funekit.kit.stack.Phase as StackPhase
import net.seilent.funekit.screens.host.Bleed
import net.seilent.funekit.screens.host.Fit
import net.seilent.funekit.screens.host.LocalBleed
import net.seilent.funekit.screens.host.bleed

private const val KEEP_LINKED = "stay connected"
private const val SENDING = "sending"
internal const val CHECKING = "checking"
private const val PAUSED = "paused"
private const val SEND_TAG = "send"

@Immutable
data class ProgressView(val word: String, val state: String, val line: String = "", val sent: Long = 0, val total: Long = 0, val bar: Boolean = true, val stop: String? = null)

fun sendProgress(v: FirmwareView, installing: Boolean): ProgressView? {
    if (v.send.isEmpty() || v.auto) return null
    val state = sendState(v, installing)
    val first = when (state) {
        SendState.Sending -> SENDING
        SendState.Checking -> CHECKING
        SendState.Paused -> PAUSED
    }
    return ProgressView(v.kind.word, first, if (state == SendState.Paused) v.info else KEEP_LINKED, v.sent, v.total, bar = v.total > 0, stop = STOP_SENDING)
}

@Composable
fun SendOverlay(shell: Shell, view: ProgressView?, page: Fit, bleed: Bleed, stop: () -> Unit) {
    val nav = shell.nav
    val wanted by rememberUpdatedState(view != null)
    var held by remember { mutableStateOf<KitOverlay?>(null) }
    var still by remember { mutableStateOf(view != null) }
    var guardAt by remember { mutableLongStateOf(0L) }
    val uptime = LocalUptime.current
    val keyboard = LocalSoftwareKeyboardController.current
    TrackWait(shell, held != null)
    LaunchedEffect(nav) {
        snapshotFlow { listOf(wanted, shell.sheet.shown, nav.pages.phase, nav.pages.overlay, nav.pages.taken, held?.revision) }.collect {
            val o = held
            val up = nav.pages.overlay
            if (o != null && ((o.start > 0L && up !== o) || (o.start == 0L && !nav.pages.taken))) {
                held = null
                still = wanted && o.start > 0L && !o.closing
            }
            val h = held
            if (wanted && h == null && !shell.sheet.shown && nav.pages.phase == StackPhase.Rest && !nav.pages.taken) {
                val k = KitOverlay(OverKind.Dlg).also { it.back = { true } }
                held = k
                val asked = nav.pages.open(k) {
                    shell.arbiter?.cancel()
                    keyboard?.hide()
                    guardAt = uptime()
                }
                if (!asked) held = null
            } else if (!wanted && h != null && up === h && !h.closing) {
                nav.pages.close()
            }
        }
    }
    LaunchedEffect(shell.front) {
        if (!shell.front) return@LaunchedEffect
        guardAt = uptime()
        val h = held
        if (!wanted && h != null && nav.pages.overlay === h) nav.pages.cutOverlay(h)
    }
    val o = held
    SideEffect { shell.sendHeld = o }
    BackHandler(o != null) {}
    if (o == null || o.revision == 0) return
    SendLayer(o, view, still && !o.closing, { uptime() - guardAt >= PROMPT_GUARD_MS && !o.closing }, stop, { nav.pages.clock }, page, bleed)
}

@Composable
private fun TrackWait(shell: Shell, up: Boolean) {
    val host = shell.hostToast
    val strip = shell.toast
    val np = shell.music.np
    val pages = shell.nav.pages
    val over by rememberUpdatedState(up)
    val uptime = LocalUptime.current
    LaunchedEffect(host, strip) {
        var was = false
        var owed = false
        var hides = strip.hides
        snapshotFlow { listOf(host.shows, strip.holding, strip.up, strip.hides, over) }.collect {
            val holding = strip.holding
            val under = over
            if (strip.hides != hides) owed = false
            hides = strip.hides
            val now = uptime()
            if (host.visible(now) && (under || (holding && (!was || host.isTrack)))) {
                if (holding && host.isTrack) owed = true
                host.hide()
            }
            if (owed && !holding && !strip.up) {
                owed = false
                val s = np.shown
                if (!under && s.track != null && listOfNotNull(pages.top, pages.turn?.to).none { shell.host?.isNp(it) == true }) host.show(now, if (np.variant) s.from else s.artist, s.title, track = true)
            }
            was = holding
        }
    }
}

@Composable
private fun SendLayer(o: KitOverlay, view: ProgressView?, rest: Boolean, armed: () -> Boolean, stop: () -> Unit, now: () -> Long, page: Fit, bleed: Bleed) {
    val ui = remember(page) { Ui.of(page.scale, page.box) }
    val live by rememberUpdatedState(view)
    var drawn by remember { mutableStateOf(view) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(o, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                live?.let { drawn = it }
                delay(Tok.motion_progress.toLong())
            }
        }
    }
    val frame = rememberOverlayFrame(o, now, { false }, { null })
    val md = if (rest) Modal(Tok.motion_dialogScrim, 1f, 1f) else o.dialog(frame.value)
    val edge = ui.px(Tok.hubEdge)
    val room = ui.px(ui.w) - 2 * edge
    val role = Roles.listCount.copy(case = Case.MIXED)
    val style = textStyle(role, white(role.alpha))
    val measurer = rememberTextMeasurer()
    val pitch = remember(style) { measurer.measure(shown(KEEP_LINKED, role.case), style).size.height.toFloat() }
    val base = ui.px(ui.pivotBaseline)
    val top = ui.px(ui.contentTop)
    val v = drawn ?: return
    val fill = if (v.total > 0) (v.sent.toFloat() / v.total).coerceIn(0f, 0.99f) else 0f
    Box(
        Modifier.fillMaxSize().testTag(SEND_TAG).then(DriveSeam.taken(SEND_TAG)).pointerInput(o) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val pass = if (armed()) PointerEventPass.Main else PointerEventPass.Initial
                if (pass == PointerEventPass.Initial) {
                    down.consume()
                    DriveSeam.hit(SEND_TAG, down.uptimeMillis, down.id.value)
                }
                do {
                    val e = awaitPointerEvent(pass)
                    e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
            }
        },
    ) {
        Box(Modifier.fillMaxSize().bleed(LocalBleed.current).background(Ink.bg.copy(alpha = md.scrim)))
        val pivot = dialogPivot(page.scale.widthPx, page.scale.heightPx)
        val drop = page.scale.headerDrop
        Box(Modifier.fillMaxSize().then(if (md.scale == 1f) Modifier else Modifier.clipToBounds())) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = md.alpha; scaleX = md.scale; scaleY = md.scale; transformOrigin = TransformOrigin(pivot.x / size.width, (drop + pivot.y) / size.height) }) {
                InFitUi(page, bleed) {
                    PageSurface()
                    CroppedHeader(v.word, end = ui.headerEndAbove(role))
                    RoleText(v.state, role, Modifier.atBaseline(edge, base, room).testTag("send.state"))
                    if (v.line.isNotEmpty()) RoleText(v.line, role, Modifier.atBaseline(edge, base + pitch, room).testTag("send.line"))
                    if (v.bar) {
                        ProgressBar(edge, top, room, ui.px(Tok.npProgressThick), fill, "send")
                        val step = top + ui.px(Tok.npTimeDrop)
                        RoleText("${sendPercent(v.sent, v.total)}%", role, Modifier.atBaseline(edge, step).testTag("send.pct"))
                        RoleText("${mbText(v.sent)} / ${sizeText(v.total)}", role, Modifier.atBaseline(ui.px(ui.w) - edge, step, ax = 1f).testTag("send.mb"))
                    }
                    v.stop?.let { word ->
                        SettingsRow(word, "", Modifier.at(0f, top + ui.px(Tok.settingsPitch)), tag = "send.stop", focused = true) {
                            if (armed()) stop()
                        }
                    }
                }
            }
        }
    }
}
