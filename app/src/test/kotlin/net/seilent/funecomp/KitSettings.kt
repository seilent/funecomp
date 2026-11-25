package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.kit.Menu
import net.seilent.funekit.kit.MenuForm
import net.seilent.funekit.kit.Metrics
import net.seilent.funekit.kit.rolePx
import net.seilent.funekit.Roles
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.Scale
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.px
import net.seilent.funekit.screens.settings.AimKind
import net.seilent.funekit.screens.settings.SettingLook
import net.seilent.funekit.screens.settings.SettingRow
import net.seilent.funekit.screens.settings.SettingsModel
import net.seilent.funekit.screens.settings.ensureVisible
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

internal fun ComposeTestRule.frameOrigin(bars: WindowInsets): Offset {
    val f = onNodeWithTag("frame").fetchSemanticsNode().positionInRoot
    return f + Offset(bars.getLeft(density, LayoutDirection.Ltr).toFloat(), bars.getTop(density).toFloat())
}

internal class KitSettings(private val rule: ComposeTestRule, private val origin: () -> Offset = { Offset.Zero }, private val now: () -> Long = SystemClock::uptimeMillis, private val shell: () -> Shell) {
    val model: SettingsModel
        get() {
            val s = shell()
            val sc = s.nav.pages.pages.last { it is Screen.Settings } as Screen.Settings
            return s.models[sc.entry] as SettingsModel
        }

    val menu: Menu get() = shell().menuHost.menu

    val sheet: Boolean get() = shell().nav.pages.overlay.let { it?.kind == OverKind.Sheet && it !== shell().sheet.kit } && menu.items.isNotEmpty()

    val adjust: Boolean get() = shell().nav.pages.overlay?.kind == OverKind.Adjust

    private fun moving(): Boolean {
        val m = model
        val t = now()
        return m.switching(t) || m.motionActive(t) || m.aimKind != AimKind.None
    }

    private fun frame() {
        val target = SystemClock.uptimeMillis() + FRAME_MS
        rule.mainClock.advanceTimeBy(FRAME_MS)
        val now = SystemClock.uptimeMillis()
        if (now < target) ShadowSystemClock.advanceBy(Duration.ofMillis(target - now))
        rule.waitForIdle()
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

    fun rows(): List<SettingRow> = model.groups.flatMap { it.rows }

    fun shown(): List<SettingRow> = model.rows(model.pivot)

    fun row(key: String): SettingRow = rows().single { it.key == key }

    fun value(key: String): String = row(key).value

    fun pivot(name: String) {
        val m = model
        val p = m.names.indexOf(name)
        check(p >= 0) { "no pivot $name in ${m.names}" }
        if (p != m.pivot) running { rule.runOnIdle { m.switchTo(p, now()) } }
    }

    fun show(key: String) {
        val m = model
        m.groups.firstOrNull { g -> g.rows.any { it.key == key } }?.let { pivot(it.name) }
        val p = m.pivot
        val i = m.rows(p).indexOfFirst { it.key == key }
        check(i >= 0) { "no row $key" }
        val top = m.tops(p)[i]
        val h = m.heights(p)[i]
        val to = ensureVisible(top, h, m.pane(p).px, m.view, m.limit(p))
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

    val scale: Scale get() = checkNotNull(shell().sides?.fits).page.scale

    fun tapAt(o: Offset) {
        val p = o + origin()
        rule.onRoot().performTouchInput {
            down(p)
            up()
        }
        rule.waitForIdle()
    }

    fun tap(key: String) = tapAt(at(key))

    fun press(key: String) {
        val o = at(key) + origin()
        rule.onRoot().performTouchInput { down(o) }
        rule.waitForIdle()
    }

    fun bounds(key: String): Rect {
        val c = at(key) + origin()
        val m = model
        val h = m.heights(m.pivot)[m.rows(m.pivot).indexOfFirst { it.key == key }] / 2f
        val w = scale.widthPx / 2f
        return Rect(c.x - w, c.y - h, c.x + w, c.y + h)
    }

    fun look(key: String): SettingLook {
        val m = model
        val p = m.groups.indexOfFirst { g -> g.rows.any { it.key == key } }
        check(p >= 0) { "no row $key" }
        return m.look(p, m.rows(p).indexOfFirst { it.key == key }, now())
    }

    fun step(col: Int, up: Boolean) {
        val s = scale
        val p = s.stdPpu
        val x = s.left + if (col == 0) px(Tok.edge + Tok.adjustColumn, p) else px(Tok.canvasW - Tok.edge - Tok.adjustColumn, p)
        val y = if (up) px(Tok.overlayPlusY, p) else px(s.board.overlayMinusY, p)
        tapAt(Offset(x.toFloat(), y.toFloat()))
    }

    fun exitAdjust() {
        val s = scale
        val e = px(Tok.adjustExit, s.stdPpu) / 2
        tapAt(Offset((s.left + e).toFloat(), e.toFloat()))
    }

    fun item(i: Int): Offset {
        val m = menu
        val s = scale
        val mp = if (m.kept) s.stdPpu else s.ppu
        val pitch = px(Tok.settingsPitch, mp)
        val edge = px(Tok.edge, mp)
        val n = m.items.size
        check(m.form == MenuForm.Sheet || m.form == MenuForm.Dlg) { "item($i): not a sheet or a dialog" }
        check(m.lead == 0) { "item($i): the menu has ${m.lead} lead lines" }
        check(m.wraps.isEmpty() && m.subs.isEmpty()) { "item($i): rows taller than one pitch" }
        check(i in 0 until n) { "item($i): $n items" }
        val x = (s.left + s.widthPx / 2).toFloat()
        if (m.form == MenuForm.Dlg) return Offset(x, (px(Tok.contentTop, mp) + i * pitch + pitch / 2).toFloat())
        check(m.atTop) { "item($i): the sheet is scrolled" }
        val titlePx = rolePx(Roles.dialogTitle, s, s.stdPpu)
        val titleH = if (m.title.isEmpty()) 0 else Metrics.ascent(titlePx) + Metrics.descent(titlePx)
        check(m.bottomPx - m.panelTop == 2 * edge + titleH + n * pitch) { "item($i): the panel does not show its $n items at one pitch each" }
        return Offset(x, (m.panelTop + edge + titleH + i * pitch + pitch / 2).toFloat())
    }

    fun tapItem(i: Int) = tapAt(item(i))

    fun pick(i: Int) {
        rule.runOnIdle {
            val s = shell()
            if (s.menuHost.act(i)) s.nav.pages.accept()
        }
        rule.waitForIdle()
    }

    fun pick(word: String) {
        val i = menu.items.indexOf(word)
        check(i >= 0) { "no item $word in ${menu.items}" }
        pick(i)
    }

    private companion object {
        const val FRAME_MS = 16L
        const val SETTLE_MS = 1000L
    }
}
