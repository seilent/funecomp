package net.seilent.funecomp.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Density
import net.seilent.funekit.gen.Glyphs
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Band
import net.seilent.funekit.kit.Chrome
import net.seilent.funekit.kit.Covers
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.SettingInk
import net.seilent.funekit.kit.SettingMeasure
import net.seilent.funekit.kit.Word
import net.seilent.funekit.kit.glyph
import net.seilent.funekit.kit.pageGround
import net.seilent.funekit.kit.penPx
import net.seilent.funekit.kit.ring
import net.seilent.funekit.kit.roleStyle
import net.seilent.funekit.kit.settingInk
import net.seilent.funekit.kit.settingTitle
import net.seilent.funekit.kit.settingValue
import net.seilent.funekit.kit.stack.DrawRecord
import net.seilent.funekit.kit.stack.HomeMove
import net.seilent.funekit.kit.stack.HomePaint
import net.seilent.funekit.kit.stack.PageKind
import net.seilent.funekit.kit.stack.PagePaint
import net.seilent.funekit.kit.stack.shifted
import net.seilent.funekit.kit.word
import kotlin.math.roundToInt
import net.seilent.funekit.Role as KitRole
import net.seilent.funekit.Roles as KitRoles

private const val HALF = 2
private const val WATERMARK = "funecomp"

internal sealed interface OwnRow {
    data class Setting(
        val title: String,
        val value: String,
        val key: String = "",
        val focused: Boolean = false,
        val info: Boolean = false,
        val sub: Boolean = false,
        val swatch: Boolean = false,
        val eqSlot: Boolean = false,
        val words: List<String> = emptyList(),
        val editable: Boolean = false,
    ) : OwnRow

    data class Label(val text: String) : OwnRow

    data class State(val text: String) : OwnRow

    data class Divider(val text: String) : OwnRow

    data class Head(val text: String, val height: Float, val baseline: Float) : OwnRow

    data class Space(val height: Float) : OwnRow

    class Tiles(val tiles: List<BrowseTile>, val focused: Int, val height: Float) : OwnRow

    class Paint(val height: Float, val draw: DrawScope.(OwnInk) -> Unit) : OwnRow

    data class Entry(val primary: String, val secondary: String, val focused: Boolean) : OwnRow

    data class Credit(val primary: String, val lines: List<String>, val focused: Boolean) : OwnRow
}

internal fun ownKind(p: Page): PageKind = when (p) {
    Page.Settings, Page.Connection, is Page.Online, Page.Firmware, Page.Apps, Page.Update, Page.ArtPicked, Page.ArtBlocked, Page.ArtCredits, is Page.AutoEq, is Page.Browse, is Page.Eq -> PageKind.Hub
    Page.NowPlaying, is Page.PickPreview, Page.Home, Page.Music, Page.Queue, Page.Playlists, is Page.Artist, is Page.Album, is Page.List -> PageKind.Plain
}

internal class OwnState {
    var pivot: String? = null
    var focus = 0
    var index = 0
    var offset = 0
    var note = ""
    var open = -1
    var rows: (() -> List<OwnRow>)? = null
}

internal class OwnStates {
    private val states = HashMap<Screen, OwnState>()
    var home: HomeShown? = null

    fun of(s: Screen): OwnState = states.getOrPut(s) { OwnState() }

    fun drop(s: Screen) {
        states.remove(s)
    }
}

internal class OwnModel(
    val header: String,
    val rows: List<OwnRow>,
    val pivots: List<String> = emptyList(),
    val pivot: Int = 0,
    val headerX: Float = Tok.page_headerX,
    val headerAlpha: Float = Roles.pageHeader.alpha,
    val top: Float? = null,
)

internal class OwnInk(private val ui: Ui, private val m: TextMeasurer, private val fonts: FontFamily.Resolver, private val density: Density, private val covers: Covers?, val accentOff: Boolean) {
    private val s = ui.scale
    private val measures = HashMap<KitRole, SettingMeasure>()

    fun height(r: OwnRow): Int = when (r) {
        is OwnRow.Setting -> ui.px(Tok.settingsPitch).roundToInt()
        is OwnRow.Label -> ui.px(labelAbove() + Tok.detailLabelDrop).roundToInt()
        is OwnRow.State, is OwnRow.Divider, is OwnRow.Entry -> ui.px(Tok.rowHeight).roundToInt()
        is OwnRow.Head -> ui.px(r.height).roundToInt()
        is OwnRow.Space -> ui.px(r.height).roundToInt()
        is OwnRow.Tiles -> ui.px(r.height).roundToInt()
        is OwnRow.Paint -> ui.px(r.height).roundToInt()
        is OwnRow.Credit -> maxOf(ui.px(Tok.rowHeight).roundToInt(), 2 * ui.px(Tok.rowTextInset).roundToInt() + credit(r).sumOf { it.size.height })
    }

    fun labelAbove(): Float = ui.board.detailLabelBaseline - ui.board.detailRingTop - Tok.detailRing

    fun setting(r: OwnRow.Setting): SettingInk {
        val (kit, role) = when {
            r.sub -> KitRoles.settingsSub to Roles.settingsSub
            r.info -> KitRoles.settingsValue to Roles.settingsValue
            else -> KitRoles.pageRowTitle to Roles.pageRowTitle
        }
        val meas = measures.getOrPut(kit) { rowMeasure(s, kit, fonts, density, covers, accentOff) }
        val value = shown(r.value, Roles.settingsValue.case)
        return settingInk(m, fonts, density, covers, meas, shown(r.title, role.case), value, r.words.map { shown(it, Roles.settingsValue.case) }, null, r.editable)
    }

    fun credit(r: OwnRow.Credit): List<TextLayoutResult> {
        val w = (ui.px(ui.w) - 2 * ui.px(Tok.hubEdge)).roundToInt().coerceAtLeast(0)
        val primary = m.measure(shown(r.primary, Roles.listPrimary.case), roleStyle(KitRoles.listPrimary, s, density, Ink.white), softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = w))
        return listOf(primary) + r.lines.map { m.measure(shown(it, Roles.listSecondary.case), roleStyle(KitRoles.listSecondary, s, density, Ink.white), constraints = Constraints(maxWidth = w)) }
    }

    fun entry(r: OwnRow.Entry): List<TextLayoutResult> {
        val w = (ui.px(ui.w) - 2 * ui.px(Tok.hubEdge)).roundToInt().coerceAtLeast(0)
        val p = m.measure(shown(r.primary, Roles.listPrimary.case), roleStyle(KitRoles.listPrimary, s, density, Ink.white), softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = w))
        if (r.secondary.isEmpty()) return listOf(p)
        return listOf(p, m.measure(shown(r.secondary, Roles.listSecondary.case), roleStyle(KitRoles.listSecondary, s, density, Ink.white), softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = w)))
    }

    fun text(text: String, role: KitRole): TextLayoutResult = m.measure(text, roleStyle(role, s, density, Ink.white), softWrap = false, maxLines = 1)

    fun line(text: String): TextLayoutResult = m.measure(shown(text, Roles.listPrimary.case), roleStyle(KitRoles.listPrimary, s, density, Ink.white), softWrap = false, maxLines = 1)

    fun word(text: String, role: KitRole): Word = m.word(text, role, roleStyle(role, s, density, Ink.white), fonts, density, covers)
}

internal class OwnPaint(
    private val ui: Ui,
    private val model: OwnModel,
    private val ink: OwnInk,
    override val chrome: Chrome,
    override val kind: PageKind,
    override val item: Int,
    private val bands: List<Band>,
    private val accent: Color,
    private val at: Int,
    private val offset: Int,
    private val lit: Int,
) : PagePaint {
    val rows = model.rows
    private val tops = IntArray(rows.size + 1).also { t -> for (i in rows.indices) t[i + 1] = t[i] + ink.height(rows[i]) }
    private val settings = HashMap<Int, SettingInk>()
    private val words = HashMap<Int, Word>()
    private val texts = HashMap<Int, List<TextLayoutResult>>()
    private val captions = HashMap<BrowseTile, Word>()
    override val header: Word = chrome.header
    override val grounded: Boolean = true
    override val top: Int = ui.px(model.top ?: ui.contentTop).roundToInt()
    override val bottom: Int = ui.scale.heightPx
    override val count: Int = rows.size
    override val scroll: Int = tops[at.coerceIn(0, rows.size)] + offset

    override fun rowY(i: Int): Int = top + tops[i.coerceIn(0, rows.size)]

    fun lines(i: Int): List<String> = (rows.getOrNull(i) as? OwnRow.Setting)?.let { r -> settings.getOrPut(i) { ink.setting(r) }.lines }.orEmpty()

    override fun DrawScope.ground(leave: Float, arrive: Float) = pageGround(bands, accent, leave, arrive)

    override fun DrawScope.row(i: Int, y: Int, now: Long, rec: DrawRecord?, name: String) {
        val r = rows.getOrNull(i) ?: return
        shifted(rec, 0f, y.toFloat()) {
            when (r) {
                is OwnRow.Setting -> setting(i, r)
                is OwnRow.State -> {
                    val t = texts.getOrPut(i) { listOf(ink.line(r.text)) }.single()
                    drawText(t, Color.White, Offset(ui.px(Tok.hubEdge), (ink.height(r) - t.size.height) / 2f), Tok.alpha_low)
                }
                is OwnRow.Credit -> {
                    val ts = texts.getOrPut(i) { ink.credit(r) }
                    var y = ui.px(Tok.rowTextInset).roundToInt()
                    ts.forEachIndexed { k, t ->
                        val a = if (k > 0) Roles.listSecondary.alpha else if (r.focused) Roles.listPrimary.alpha else Roles.listPrimary.dim
                        drawText(t, Color.White, Offset(ui.px(Tok.hubEdge).roundToInt().toFloat(), y.toFloat()), a)
                        y += t.size.height
                    }
                }
                is OwnRow.Divider -> word(words.getOrPut(i) { ink.word(r.text, KitRoles.letterGlyph) }, ui.px(Tok.hubEdge), ink.height(r) - ui.px(Tok.letterInsetBaseline), Ink.white, Roles.letterGlyph.alpha)
                is OwnRow.Entry -> {
                    val ts = texts.getOrPut(i) { ink.entry(r) }
                    val h = ui.px(Tok.rowHeight)
                    val x = ui.px(Tok.hubEdge).roundToInt().toFloat()
                    val p = ts[0]
                    val py = if (ts.size > 1) ui.px(Tok.rowTextInset).roundToInt() else ((h - p.size.height) / 2).roundToInt()
                    drawText(p, Color.White, Offset(x, py.toFloat()), if (r.focused) Roles.listPrimary.alpha else Roles.listPrimary.dim)
                    ts.getOrNull(1)?.let { drawText(it, Color.White, Offset(x, (h - ui.px(Tok.rowTextInset) - it.size.height).roundToInt().toFloat()), Roles.listSecondary.alpha) }
                }
                is OwnRow.Head -> word(words.getOrPut(i) { ink.word(r.text, KitRoles.quickplayHeader) }, ui.px(Tok.hubEdge), ui.px(r.baseline), Ink.white, Roles.quickplayHeader.alpha)
                is OwnRow.Space -> {}
                is OwnRow.Tiles -> tiles(r)
                is OwnRow.Paint -> r.draw(this, ink)
                is OwnRow.Label -> word(words.getOrPut(i) { ink.word(r.text, KitRoles.sectionLabel) }, ui.px(Tok.hubEdge), ui.px(ink.labelAbove()), Ink.white, Roles.sectionLabel.alpha)
            }
        }
    }

    private fun DrawScope.tiles(r: OwnRow.Tiles) {
        val side = ui.px(Tok.gridTile)
        val band = ui.px(ui.board.tileCaptionBand)
        val edge = ui.px(Tok.focus_border)
        r.tiles.forEachIndexed { c, b ->
            val x = ui.px(Tok.gridX + c * (Tok.gridTile + Tok.gridGap))
            drawRect(Color(Tok.color_tile), Offset(x, 0f), Size(side, side))
            val img = b.image
            val k = maxOf(side / img.width, side / img.height)
            val sw = (side / k).roundToInt()
            val sh = (side / k).roundToInt()
            drawImage(img, IntOffset((img.width - sw) / HALF, (img.height - sh) / HALF), IntSize(sw, sh), IntOffset(x.roundToInt(), 0), IntSize(side.roundToInt(), side.roundToInt()))
            val w = captions.getOrPut(b) { ink.word(b.tile.caption, KitRoles.gridCaption) }
            clipRect(x, side, x + side, side + band) { word(w, x, side + ui.px(Tok.tileCaptionDrop), Ink.white, if (c == r.focused) Tok.alpha_full else Roles.gridCaption.alpha) }
            if (c == r.focused) drawRect(Color.White, Offset(x - edge / HALF, -edge / HALF), Size(side + edge, side + edge), style = Stroke(edge))
        }
    }

    private fun DrawScope.setting(i: Int, r: OwnRow.Setting) {
        val k = settings.getOrPut(i) { ink.setting(r) }
        val titleA = if (i == lit) Tok.alpha_full else if (r.focused) Roles.pageRowTitle.alpha else Roles.pageRowTitle.dim
        val valueA = if (r.focused) Tok.settingsValueFocused else Tok.settingsValueDim
        if (r.swatch) {
            val sw = ui.px(Tok.settingsSwatch)
            val right = ui.px(ui.w) - ui.px(Tok.hubEdge)
            drawRect(if (ink.accentOff) Ink.white else accent, Offset(right - sw, (ui.px(Tok.settingsPitch) - sw) / 2f), Size(sw, sw), alpha = valueA / Tok.settingsValueFocused)
        } else if (r.eqSlot) {
            val slot = penPx(k.titleX64) + (k.title.firstOrNull()?.width ?: 0f) + ui.px(Tok.eqValueGap)
            clipRect(slot, 0f, k.right.toFloat(), k.size.px.toFloat()) { settingValue(k, valueA) }
        } else {
            settingValue(k, valueA)
        }
        settingTitle(k, titleA)
    }
}

internal class HomeShown(val items: List<Pair<String, String>>, val focus: Int, val music: Int, val ringOn: Boolean, val fit: Float, val column: ScrollState, val markBase: Float)

internal class OwnHome(private val ui: Ui, private val shown: HomeShown, ink: OwnInk) : HomePaint {
    private val names = shown.items.map { ink.word(it.first, KitRoles.homeItem) }
    private val subs = shown.items.map { ink.word(it.second, KitRoles.homeSubtitle) }
    private val mark = ink.word(WATERMARK, KitRoles.watermark)
    override val quickplay: Boolean = false

    override fun peekAlpha(at: Long): Float = 0f

    override fun baseline(item: Int): Float = Tok.homeFirstBaseline + item * ui.homePitch

    override fun DrawScope.peek(alpha: Float, now: Long, rec: DrawRecord?) {}

    override fun DrawScope.home(look: HomeMove, now: Long, rec: DrawRecord?) {
        val off = look.off * ui.scale.stdPpu
        val x = ui.px(ui.homeTextX + shown.fit)
        val drop = ui.px(Tok.homeSubtitleDrop + Tok.capHeight * Roles.homeSubtitle.size)
        clipRect(0f, 0f, ui.scale.widthPx.toFloat(), size.height) {
            if (shown.music >= 0) {
                val c = Offset(ui.px(ui.homeRingX + shown.fit), ui.px(ui.homeRingY(shown.music)) - off)
                val a = (if (shown.ringOn) Tok.alpha_full else Tok.alpha_mid) * look.items
                ring(c, ui.px(Tok.homeRingSize), ui.px(Tok.homeRingStroke), Ink.white, a)
                glyph(Glyphs.play, c, ui.px(Tok.homeRingSize / HALF), Ink.white, a)
            }
            word(mark, x, shown.markBase - off, Ink.white, if (look.watermark) Roles.watermark.alpha * look.items else 0f)
            for (i in names.indices) {
                val focus = if (i == shown.focus) Roles.homeItem.alpha else Roles.homeItem.dim
                val a = focus * if (i == look.sel) look.selAlpha else look.items
                val sa = if (look.sel < 0 || i == look.sel) look.sub else Roles.homeSubtitle.alpha * look.items
                val base = ui.px(baseline(i)) - off
                word(names[i], x, base, Ink.white, a)
                clipRect(right = ui.px(ui.w - Tok.edge)) { word(subs[i], x + ui.px(Tok.homeSubtitleX), base + drop, Ink.white, sa) }
            }
        }
    }
}

@Composable
internal fun OwnList(list: LazyListState) {
    val own = LocalOwn.current
    LaunchedEffect(list, own) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (i, o) ->
            own.index = i
            own.offset = o
        }
    }
}
