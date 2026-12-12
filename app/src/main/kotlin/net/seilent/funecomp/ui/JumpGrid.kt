package net.seilent.funecomp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import net.seilent.funecomp.DriveSeam
import net.seilent.funekit.core.Section
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.Jump
import net.seilent.funekit.kit.JumpCells
import net.seilent.funekit.kit.JumpInk
import net.seilent.funekit.kit.jumpGrid
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.OverlayGate
import net.seilent.funekit.kit.motion.rememberOverlayFrame
import net.seilent.funekit.kit.rememberCovers
import net.seilent.funekit.kit.touch.Slop
import net.seilent.funekit.kit.touch.Swipe
import net.seilent.funekit.screens.host.LocalBleed
import net.seilent.funekit.screens.host.bleed
import net.seilent.funekit.screens.host.displayLead
import kotlin.math.max
import kotlin.math.roundToInt
import net.seilent.funekit.Roles as KitRoles
import net.seilent.funekit.kit.JumpGrid as KitJump
import net.seilent.funekit.kit.motion.Overlay as KitOverlay

const val JUMP_EXIT = -1
const val JUMP_NONE = -2
const val JUMP_SEARCH = -3
private const val SLOT_EXIT = 0
private const val EXIT_CELLS = 1

class JumpLayout(val cols: Int, val tile: Float, val left: Float, private val kit: Jump? = null) {
    val pitch = kit?.pitch ?: (tile + Tok.jumpGap)
    private val gap = kit?.gap ?: Tok.jumpGap
    private val top = kit?.top ?: Tok.jumpTop
    val searchCell = kit != null
    val slots = kit?.slotCount ?: SLOTS
    val rows = kit?.rows ?: ((SLOTS + cols - 1) / cols)
    val content = kit?.content() ?: (Tok.jumpTop + (rows - 1) * pitch + tile + Tok.jumpGap + Tok.jumpSearchH + Tok.edge)

    fun clip(h: Float) = if (searchCell) h else h - Tok.edge - Tok.jumpSearchH - Tok.jumpGap

    private fun bandEnd(h: Float) = if (searchCell) h - Tok.edge else clip(h)

    fun limit(h: Float) = max(0f, content - h)

    fun x(slot: Int) = left + (slot % cols) * pitch

    fun y(slot: Int) = top + (slot / cols) * pitch

    fun slot(i: Int) = when {
        kit == null -> i + EXIT_CELLS
        i == JUMP_SEARCH -> kit.slotOf(Jump.SEARCH)
        else -> kit.slotOf(i)
    }

    fun item(slot: Int) = when {
        kit == null -> if (slot == SLOT_EXIT) JUMP_EXIT else slot - EXIT_CELLS
        else -> kit.itemOf(slot).let { if (it == Jump.SEARCH) JUMP_SEARCH else it }
    }

    fun offsetFor(slot: Int, h: Float): Float {
        val at = y(slot)
        val off = when {
            at < Tok.edge -> at - Tok.edge
            at + tile > bandEnd(h) -> at + tile - bandEnd(h)
            else -> 0f
        }
        return off.coerceIn(0f, limit(h))
    }

    fun hit(x: Float, y: Float, offset: Float, h: Float, avail: Set<Int>): Int {
        val cx = x - (left - gap / 2)
        if (y >= clip(h)) return if (!searchCell && y < h && cx >= 0 && cx < cols * pitch) JUMP_SEARCH else JUMP_NONE
        val cy = y + offset - (top - gap / 2)
        if (cx < 0 || cy < 0) return JUMP_NONE
        val col = (cx / pitch).toInt()
        val slot = (cy / pitch).toInt() * cols + col
        if (col >= cols || slot >= slots) return JUMP_NONE
        val i = item(slot)
        return if (i == JUMP_EXIT || i == JUMP_SEARCH || i in avail) i else JUMP_NONE
    }

    companion object {
        val SLOTS = Tok.jumpCells.toInt() + EXIT_CELLS
        private val MARGIN = (Tok.canvasW - Tok.jumpCols * Tok.tileS - (Tok.jumpCols - 1) * Tok.jumpGap) / 2

        fun of(ui: Ui): JumpLayout {
            if (ui.scale.landscape != null) return Jump(ui.scale).let { JumpLayout(it.cols, it.tile, it.left, it) }
            val span = ui.w - 2 * MARGIN
            val cols = Tok.jumpCols.toInt()
            return JumpLayout(cols, (span - (cols - 1) * Tok.jumpGap) / cols, MARGIN)
        }
    }
}

private class JumpPress(private val a: PressState, private val b: PressState) {
    private var itemA by mutableIntStateOf(JUMP_NONE)
    private var itemB by mutableIntStateOf(JUMP_NONE)
    private var cur = a
    var kit: KitJump? = null

    fun down(i: Int, now: Long) {
        val k = kit
        if (k != null) return k.down(if (i == JUMP_SEARCH) Jump.SEARCH else i, now)
        cur = when (i) {
            itemA -> a
            itemB -> b
            else -> (if (cur === a) b else a).also {
                it.reset()
                if (it === a) itemA = i else itemB = i
            }
        }
        cur.down(now)
    }

    fun of(i: Int) = when (i) {
        itemA -> a
        itemB -> b
        else -> null
    }

    fun tap(now: Long) {
        val k = kit
        if (k != null) k.press.tap(now) else cur.tap(now)
    }

    fun release(now: Long) {
        val k = kit
        if (k != null) k.press.cancel(now) else cur.cancel(now)
    }

    fun drop() {
        val k = kit
        if (k != null) k.press.drop() else cur.reset()
    }

    fun reset() {
        a.reset()
        b.reset()
    }
}

private class WhileNode(var shown: State<Boolean>, var props: SemanticsPropertyReceiver.() -> Unit) : Modifier.Node(), SemanticsModifierNode, ObserverModifierNode {
    override fun onAttach() = onObservedReadsChanged()

    override fun onObservedReadsChanged() {
        observeReads { shown.value }
        invalidateSemantics()
    }

    override fun SemanticsPropertyReceiver.applySemantics() {
        if (shown.value) props()
    }
}

private data class WhileElement(val shown: State<Boolean>, val props: SemanticsPropertyReceiver.() -> Unit) : ModifierNodeElement<WhileNode>() {
    override fun create() = WhileNode(shown, props)

    override fun update(node: WhileNode) {
        node.shown = shown
        node.props = props
        node.invalidateSemantics()
    }
}

private fun Modifier.semanticsWhile(shown: State<Boolean>, props: SemanticsPropertyReceiver.() -> Unit) = this then WhileElement(shown, props)

@Composable
fun JumpGrid(avail: Set<Int>, focus: Int, open: Boolean, scroll: ScrollState, onJump: (Int) -> Unit, onSearch: () -> Unit, onClose: () -> Unit) {
    val ui = LocalUi.current
    val g = JumpLayout.of(ui)
    val tile = ui.px(g.tile)
    val shown = rememberUpdatedState(open)
    val now = LocalUptime.current
    val view = LocalView.current
    val a = rememberPress()
    val b = rememberPress()
    val press = remember(a, b) { JumpPress(a, b) }
    val land = remember { KitJump() }
    val over = remember { KitOverlay(OverKind.Jump).also { it.lead = displayLead(view.display?.refreshRate) } }
    val gate = remember { OverlayGate() }
    var leaving by remember { mutableStateOf(false) }
    val wasOpen = remember { booleanArrayOf(open) }
    val searched = remember { booleanArrayOf(false) }
    val last = remember { intArrayOf(focus) }
    val ring = if (open) focus else last[0]
    SideEffect {
        if (open != wasOpen[0]) {
            if (open) {
                over.lead = displayLead(view.display?.refreshRate)
                press.reset()
                leaving = false
                over.open(now())
            } else if (searched[0]) {
                press.reset()
                leaving = false
            } else {
                over.close(now())
                leaving = true
            }
        }
        searched[0] = false
        wasOpen[0] = open
        if (open) last[0] = focus
        press.kit = if (g.searchCell) land else null
    }
    val frame = rememberOverlayFrame(over, now, { false }, { null }) { t ->
        if (leaving && over.done(t)) {
            press.reset()
            leaving = false
        }
    }
    val act = rememberUpdatedState { i: Int ->
        when {
            i == JUMP_EXIT -> {
                leaving = true
                onClose()
            }
            i == JUMP_SEARCH -> {
                searched[0] = true
                onSearch()
            }
            i in avail -> {
                leaving = true
                onJump(i)
            }
        }
    }
    BackHandler(open || leaving) { if (open && !leaving) act.value(JUMP_EXIT) }
    val hit by rememberUpdatedState { x: Float, y: Float -> g.hit(x / ui.u, y / ui.u, scroll.value / ui.u, ui.h, avail) }
    val slop by rememberUpdatedState(Slop(ui.px(Tok.touchSlop), ui.px(Tok.gesture_swipe)))
    val cut = ui.px(g.clip(ui.h)).roundToInt()
    val feed = remember { FlingFeed() }
    val paint = remember { Paint() }
    LaunchedEffect(open, leaving) {
        if (!open) {
            feed.halt()
            scroll.stopScroll(MutatePriority.PreventUserInput)
        }
    }
    Box(
        Modifier.fillMaxSize().layout { m, c ->
            val p = m.measure(c)
            layout(p.width, p.height) { if (shown.value || leaving) p.place(0, 0) }
        }.then(if (open) Modifier else Modifier.clearAndSetSemantics {}),
    ) {
        Box(Modifier.fillMaxSize().bleed(LocalBleed.current).drawBehind { if (shown.value || leaving) drawRect(Ink.bg, alpha = frame.value.let { if (over.closing || over.moving(it)) 1 - over.jumpLook(it).page else 1f }) }.press({}))
        Box(
            Modifier.fillMaxSize().clipToBounds().drawWithContent {
                if (shown.value || leaving) {
                    val l = over.jumpLook(frame.value)
                    if (l.alpha < 1f) {
                        paint.alpha = l.alpha
                        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), paint)
                    }
                    translate(top = ui.px(l.dyU).roundToInt().toFloat()) { this@drawWithContent.drawContent() }
                    if (l.alpha < 1f) drawContext.canvas.restore()
                }
            },
        ) {
            if (g.searchCell) LandCells(land, over, avail, focus, open, scroll)
            Box(
                Modifier.fillMaxSize().drawWithContent { clipRect(bottom = cut + 1f) { this@drawWithContent.drawContent() } }.flingFeed(feed).pointerInput(scroll) {
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!over.closing && over.moving(frame.value)) over.land(frame.value)
                        val calm = gate.down(over, now())
                        val top = scroll.value == 0
                        var low = first.position.y
                        var live = if (!calm || scroll.isScrollInProgress) JUMP_NONE else hit(first.position.x, first.position.y)
                        if (live != JUMP_NONE) DriveSeam.hit(jumpTag(live), first.uptimeMillis, first.id.value)
                        val pressable = live != JUMP_NONE && (live != JUMP_EXIT || press.kit != null)
                        if (pressable) press.down(live, first.uptimeMillis)
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == first.id }
                            if (c != null) low = minOf(low, c.position.y, c.historical.minOfOrNull { it.position.y } ?: low)
                            if (c == null || !c.pressed) {
                                val ok = shown.value && gate.passes(over, false)
                                val tap = c != null && !c.isConsumed && ok
                                if (pressable && live != JUMP_NONE) {
                                    if (tap) press.tap(c.uptimeMillis) else press.drop()
                                }
                                val down = c != null && ok && top && scroll.value == 0 && first.position.y - low <= slop.slop && slop.swipeDownOf(c.position.x - first.position.x, c.position.y - first.position.y) == Swipe.Down
                                if (tap && live != JUMP_NONE) {
                                    act.value(live)
                                } else if (down) {
                                    feed.halt()
                                    act.value(JUMP_EXIT)
                                }
                                break
                            }
                            if (live != JUMP_NONE && (c.position - first.position).getDistance() > viewConfiguration.touchSlop) {
                                if (pressable) press.release(c.uptimeMillis)
                                live = JUMP_NONE
                            }
                        }
                    }
                }.verticalScroll(scroll, flingBehavior = rememberFling(feed = feed)).then(if (open) Modifier.testTag("jump").then(DriveSeam.list("jump")) else Modifier),
            ) {
                Box(Modifier.size(ui.px(ui.w).dp(), ui.px(g.content).dp())) {
                    if (g.searchCell) {
                        val on = land.focus.let { if (it == Jump.SEARCH) JUMP_SEARCH else it }
                        for (slot in 0 until g.slots) {
                            val i = g.item(slot)
                            JumpTarget(i, ui.px(g.x(slot)), ui.px(g.y(slot)), tile, i == on, i == JUMP_EXIT || i == JUMP_SEARCH || i in avail, act, shown)
                        }
                    } else {
                        RoleText(
                            "exit",
                            Roles.jumpExit,
                            Modifier.at(ui.px(Tok.edge), ui.px(g.y(SLOT_EXIT)) + tile / 2, ay = 0.5f)
                                .semanticsWhile(shown) { onClick("exit") { act.value(JUMP_EXIT); true }; testTag = "jump.exit" },
                        )
                        for (i in 0 until Tok.jumpCells.toInt()) {
                            val slot = g.slot(i)
                            JumpLetter(i, ui.px(g.x(slot)), ui.px(g.y(slot)), tile, i == ring, i in avail, press, act, shown)
                        }
                    }
                }
            }
            if (!g.searchCell) {
                JumpSearch(g, press, act, shown)
                ScrollThumb(scroll, { scroll.isScrollInProgress || frame.value.let { !over.closing && over.moving(it) } }, {
                    if (!(shown.value || leaving) || scroll.viewportSize <= 0) null else ThumbSpan(ui.px(Tok.edge).roundToInt(), cut, cut.toLong(), scroll.maxValue.toLong() + cut, scroll.value.toLong())
                })
            }
        }
    }
}

@Composable
private fun LandCells(kit: KitJump, over: KitOverlay, avail: Set<Int>, focus: Int, open: Boolean, scroll: ScrollState) {
    val ui = LocalUi.current
    val s = ui.scale
    val now = LocalUptime.current
    val m = rememberTextMeasurer()
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val covers = rememberCovers()
    val ink = remember(ui, m, fonts, density, covers) {
        val words = OwnInk(ui, m, fonts, density, covers, false)
        JumpInk(words.word("exit", KitRoles.jumpExit), (0 until Section.count).map { words.word(Section.letter(it), KitRoles.jumpCell) })
    }
    val jump = remember(s) { Jump(s) }
    val cells = remember(s, jump) { JumpCells(s, jump) }
    val opened = remember { arrayOfNulls<Any>(1) }
    SideEffect {
        val at = if (open) avail to focus else null
        if (at != null && at != opened[0]) kit.open(BooleanArray(Section.count) { it in avail }, focus, ui.h, s)
        opened[0] = at
        kit.use(jump)
    }
    val frame = rememberOverlayFrame(over, now, { t -> scroll.isScrollInProgress || kit.animating(t) }, kit::wakeAt, { Triple(kit.press.revision, kit.opens, scroll.isScrollInProgress) }) { t ->
        kit.press.look(t)
        kit.follow(scroll.value / ui.u)
        if (scroll.isScrollInProgress || kit.moved) kit.focusAfterScroll(kit.offset, t)
        kit.moved = scroll.isScrollInProgress
        kit.fade.track(kit.thumbOn(s), scroll.isScrollInProgress || (over.moving(t) && !over.closing), t)
    }
    Canvas(Modifier.fillMaxSize().clipToBounds()) { jumpGrid(kit, ink, cells, s, scroll.value / ui.u, frame.value) }
}

@Composable
private fun JumpTarget(i: Int, x: Float, y: Float, tile: Float, on: Boolean, has: Boolean, act: State<(Int) -> Unit>, shown: State<Boolean>) {
    val label = when (i) {
        JUMP_EXIT -> "exit"
        JUMP_SEARCH -> "search"
        else -> Section.letter(i)
    }
    Box(
        Modifier.at(x, y).size(tile.dp()).semanticsWhile(shown) {
            selected = on
            if (has) onClick(label) { act.value(i); true }
            testTag = jumpTag(i)
        },
    )
}

private fun jumpTag(i: Int): String = when (i) {
    JUMP_EXIT -> "jump.exit"
    JUMP_SEARCH -> "jump.search"
    else -> "jump.$i"
}

@Composable
private fun JumpSearch(g: JumpLayout, press: JumpPress, act: State<(Int) -> Unit>, shown: State<Boolean>) {
    val ui = LocalUi.current
    val word = remember { GlowWord() }
    val w = ui.px(g.x(g.cols - 1) + g.tile - g.left)
    val h = ui.px(Tok.jumpSearchH)
    Box(
        Modifier.at(ui.px(g.left), ui.px(ui.h - Tok.edge - Tok.jumpSearchH)).size(w.dp(), h.dp()).clipToBounds()
            .pressGlow(ui, word) { press.of(JUMP_SEARCH) }.semanticsWhile(shown) { onClick("search") { act.value(JUMP_SEARCH); true }; testTag = "jump.search" },
    ) {
        RoleText(
            "search",
            Roles.letterGlyph,
            Modifier.atBaseline(w - ui.px(Tok.letterInsetX), h - ui.px(Tok.letterInsetBaseline), ax = 1f),
            alpha = Roles.jumpExit.alpha,
            glow = word,
        )
    }
}

@Composable
private fun JumpLetter(i: Int, x: Float, y: Float, tile: Float, on: Boolean, has: Boolean, press: JumpPress, act: State<(Int) -> Unit>, shown: State<Boolean>) {
    val ui = LocalUi.current
    val letter = Section.letter(i)
    val word = remember { GlowWord() }
    Box(
        Modifier.at(x, y).size(tile.dp()).pressGlow(ui, word) { press.of(i) }
            .then(if (has) Modifier.border(ui.px(if (on) Tok.letterTileBorderFocused else Tok.letterTileBorder).dp(), white(if (on) Tok.alpha_full else Tok.alpha_low)) else Modifier)
            .clipToBounds().semanticsWhile(shown) {
                selected = on
                if (has) onClick(letter) { act.value(i); true }
                testTag = "jump.$i"
            },
    ) {
        RoleText(
            letter,
            Roles.letterGlyph,
            Modifier.atBaseline(tile - ui.px(Tok.letterInsetX), tile - ui.px(Tok.letterInsetBaseline), ax = 1f),
            alpha = if (has) Roles.letterGlyph.alpha else Tok.jump_emptyAlpha,
            glow = if (has) word else null,
        )
    }
}
