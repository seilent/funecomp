package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.LayoutDirection
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.Scale
import net.seilent.funekit.gen.Glyph
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Band
import net.seilent.funekit.kit.Chrome
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.JumpCells
import net.seilent.funekit.kit.JumpGrid
import net.seilent.funekit.kit.JumpInk
import net.seilent.funekit.kit.Menu
import net.seilent.funekit.kit.MenuInk
import net.seilent.funekit.kit.MenuPlan
import net.seilent.funekit.kit.RowInk
import net.seilent.funekit.kit.ThumbRect
import net.seilent.funekit.kit.Word
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.settingMeasure
import net.seilent.funekit.kit.stack.DrawRecord
import net.seilent.funekit.px
import net.seilent.funekit.screens.eq.EqDraw
import net.seilent.funekit.screens.eq.EqKind
import net.seilent.funekit.screens.eq.EqLook
import net.seilent.funekit.screens.eq.EqMeasure
import net.seilent.funekit.screens.eq.EqModel
import net.seilent.funekit.screens.eq.EqPane
import net.seilent.funekit.screens.eq.RowEnter
import net.seilent.funekit.screens.music.nowplaying.AdjustHud
import net.seilent.funekit.screens.settings.AimKind
import net.seilent.funekit.screens.settings.FieldSheet
import net.seilent.funekit.screens.settings.ensureVisible
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.abs

internal const val HEADPHONES_PIVOT = "headphones"

internal const val BLUETOOTH_PIVOT = "bluetooth"

internal fun eqKey(slot: String, kind: EqKind, band: Int = -1): String = if (kind == EqKind.Band || kind == EqKind.Gain) "$slot:${kind.name}:$band" else "$slot:${kind.name}"

private class DrawnWords : DrawRecord {
    val texts = HashMap<String, String>()

    override fun move(dx: Float, dy: Float, block: () -> Unit) = block()

    override fun zoom(z: Float, px: Float, py: Float, block: () -> Unit) = block()

    override fun fade(f: Float, block: () -> Unit) = block()

    override fun clip(x0: Float, y0: Float, x1: Float, y1: Float, block: () -> Unit) = block()

    override fun skip(reason: String, block: () -> Unit) = block()

    override fun hide(reason: String, block: () -> Unit) = block()

    override fun on(c: Color, block: () -> Unit) = block()

    override fun word(name: String, wd: Word, x: Float, base: Float, alpha: Float, color: Color) {
        texts[name] = wd.text
    }

    override fun ring(name: String, c: Offset, d: Float, alpha: Float) = Unit

    override fun glyphs(name: String, gs: List<Glyph>, c: Offset, slot: Float, alpha: Float, ringD: Float, ringStroke: Float) = Unit

    override fun row(name: String, ink: RowInk, s: Scale, w: Int, alpha: Float, focused: Boolean, press: Float, glow: Boolean, accent: Color, accentOff: Boolean, focusShown: Boolean) = Unit

    override fun thumbParts(name: String, r: ThumbRect, alpha: Float, bands: List<Band>, accent: Color) = Unit

    override fun chrome(name: String, c: Chrome, now: Long, w: Int) = Unit

    override fun jump(name: String, g: JumpGrid, ink: JumpInk, cells: JumpCells, s: Scale, off: Float, now: Long, h: Int) = Unit

    override fun menuRegions(name: String, menu: Menu, ink: MenuInk, plan: MenuPlan, s: Scale, now: Long, w: Int, h: Int, accent: Color, accentOff: Boolean) = Unit
}

internal class KitEq(private val rule: ComposeTestRule, private val origin: () -> Offset = { Offset.Zero }, private val now: () -> Long = SystemClock::uptimeMillis, private val shell: () -> Shell) {
    val screen: Screen.Eq get() = shell().nav.pages.pages.last { it is Screen.Eq } as Screen.Eq

    val model: EqModel get() = shell().models[screen.entry] as EqModel

    val header: String get() = model.id.header

    val pivot: String get() = model.names[model.pivot]

    val menu: Menu get() = shell().menuHost.menu

    val sheet: Boolean get() = shell().nav.pages.overlay.let { (it?.kind == OverKind.Sheet || it?.kind == OverKind.Dlg) && it !== shell().sheet.kit } && menu.items.isNotEmpty()

    val fields: FieldSheet? get() = shell().host?.fieldSheet

    val hud: AdjustHud? get() = fields?.hud?.takeIf { it.shown }

    val oneBase: Boolean get() = abs(SystemClock.uptimeMillis() - rule.mainClock.currentTime) < Tok.motion_valueChange.toLong()

    val scale: Scale get() = checkNotNull(shell().sides?.fits).page.scale

    private fun moving(): Boolean {
        val m = model
        val t = now()
        return m.switching(t) || m.motionActive(t) || m.aimKind != AimKind.None
    }

    private fun frame(synced: Boolean = false) {
        val lag = SystemClock.uptimeMillis() - rule.mainClock.currentTime
        if (synced && lag > 0) rule.mainClock.advanceTimeBy(lag)
        val target = SystemClock.uptimeMillis() + FRAME_MS
        rule.mainClock.advanceTimeBy(FRAME_MS)
        val to = if (synced) maxOf(target, rule.mainClock.currentTime) else target
        val now = SystemClock.uptimeMillis()
        if (now < to) ShadowSystemClock.advanceBy(Duration.ofMillis(to - now))
        rule.waitForIdle()
    }

    fun settle(ms: Long, synced: Boolean = true) {
        rule.waitForIdle()
        var left = ms
        while (left > 0) {
            frame(synced)
            left -= FRAME_MS
        }
    }

    private fun running(block: () -> Unit) {
        block()
        rule.waitForIdle()
        var left = SETTLE_MS
        while (left > 0 && moving()) {
            frame()
            left -= FRAME_MS
        }
    }

    val pane: EqPane get() = checkNotNull(shell().frame).eqPages.first { it.id == model.id }.pane

    fun keys(): List<String> = model.rows(model.pivot).map { it.key }

    val slot: String get() = checkNotNull(keys().firstOrNull()) { "no rows on pivot ${model.pivot}" }.substringBefore(':')

    fun has(key: String): Boolean = key in keys()

    private fun drawn(i: Int): Map<String, String> {
        val m = model
        val p = m.pivot
        val s = scale
        val density = rule.density
        val fonts = createFontFamilyResolver(RuntimeEnvironment.getApplication())
        val measure = EqMeasure(s, TextMeasurer(fonts, density, LayoutDirection.Ltr), fonts, density, null, settingMeasure(s, fonts, density, null, false), Ink.white, false)
        val shown = pane
        val d = EqDraw(m, s, measure, { shown }, Ink.white)
        val rec = DrawnWords()
        val t = now()
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(ImageBitmap(1, 1)), Size(s.widthPx.toFloat(), s.heightPx.toFloat())) {
            with(d) { content(p, m.tops(p)[i], rec, PAGE) { r -> EqLook(m.look(p, r, t).copy(glow = null), RowEnter.Rest) } }
        }
        return rec.texts
    }

    private fun lines(key: String, part: String): String {
        val i = keys().indexOf(key)
        check(i >= 0) { "no row $key in ${keys()}" }
        val w = drawn(i)
        return generateSequence(0) { it + 1 }.map { w["$PAGE.row$i.$part$it"] }.takeWhile { it != null }.joinToString(" ")
    }

    fun title(key: String): String = lines(key, "title")

    fun value(key: String): String = lines(key, "value")

    fun focused(): String? = model.rows(model.pivot).getOrNull(model.focusRow(model.pivot))?.key

    fun pivot(name: String) {
        val m = model
        val p = m.names.indexOf(name)
        check(p >= 0) { "no pivot $name in ${m.names}" }
        if (p != m.pivot) running { rule.runOnIdle { m.switchTo(p, now()) } }
    }

    fun show(key: String) {
        val m = model
        val p = m.pivot
        val i = m.rows(p).indexOfFirst { it.key == key }
        check(i >= 0) { "no row $key in ${keys()}" }
        val to = ensureVisible(m.tops(p)[i], m.heights(p)[i], m.pane(p).px, m.view, m.limit(p))
        if (to != m.pane(p).px) running { rule.runOnIdle { m.aimTo(to, AimKind.Into) } }
    }

    fun at(key: String): Offset {
        show(key)
        val m = model
        val p = m.pivot
        val i = m.rows(p).indexOfFirst { it.key == key }
        val s = scale
        val y = px(s.board.page_contentTop, s.ppu) + m.tops(p)[i] - m.pane(p).px + m.heights(p)[i] / 2
        return Offset((s.left + s.widthPx / 2).toFloat(), y.toFloat())
    }

    fun tapAt(o: Offset) {
        val p = o + origin()
        rule.onRoot().performTouchInput {
            down(p)
            up()
        }
        rule.waitForIdle()
    }

    fun tap(key: String) = tapAt(at(key))

    fun holdAt(o: Offset) {
        val p = o + origin()
        rule.onRoot().performTouchInput { down(p) }
        settle(Tok.input_keyHoldMs.toLong() + FRAME_MS)
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
    }

    fun hold(key: String) = holdAt(at(key))

    fun pick(i: Int) {
        rule.runOnIdle {
            val s = shell()
            if (s.menuHost.act(i)) s.nav.pages.accept()
        }
        rule.waitForIdle()
    }

    fun holdItem(i: Int) {
        check(rule.runOnIdle { shell().menuHost.hold?.invoke(i) == true }) { "item $i of ${menu.items} takes no entry" }
        rule.waitForIdle()
    }

    fun holdNumber() {
        rule.onRoot().pixels().also { System.gc() }
        val s = scale
        val p = s.stdPpu
        holdAt(Offset(s.left + px(Tok.edge, p) + NUMBER_IN, px(s.board.overlayRingY, p) - NUMBER_IN))
    }

    private companion object {
        const val FRAME_MS = 16L
        const val SETTLE_MS = 1000L
        const val NUMBER_IN = 2f
        const val PAGE = "eq"
    }
}
