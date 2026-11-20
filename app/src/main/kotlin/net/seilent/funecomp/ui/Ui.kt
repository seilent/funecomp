package net.seilent.funecomp.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import net.seilent.funecomp.R
import net.seilent.funekit.Dpi
import net.seilent.funekit.Insets
import net.seilent.funekit.Nav as NavMode
import net.seilent.funekit.Platform
import net.seilent.funekit.Scale
import net.seilent.funekit.Surface
import net.seilent.funekit.Window
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.gen.TokBoard
import net.seilent.funekit.gen.TokFit
import net.seilent.funekit.scale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Shape { P, SN, SW, L }

@Immutable
class Ui(val u: Float, val w: Float, val h: Float, val shape: Shape, val board: TokBoard.Board = TokFit.at(h, u), val scale: Scale = canvasScale(u, w, h, board)) {
    fun px(v: Float) = v * u

    fun fontPx(v: Float) = max(board.minTextPx, v * u).roundToInt().toFloat()

    companion object {
        const val PORTRAIT_W = 272f
        const val PORTRAIT_H = 480f
        const val LANDSCAPE_W = 480f
        const val LANDSCAPE_H = 272f
        val SHORT_SIDE = TokBoard.v1.canvasH

        fun of(s: Scale) = Ui(s.ppu, s.w, s.h, shapeOf(s.w, s.h), s.board, s)

        fun of(widthPx: Float, heightPx: Float) = of(leftEdge(canvas(widthPx.roundToInt(), heightPx.roundToInt(), null), Surface.Page))

        fun shapeOf(w: Float, h: Float): Shape {
            val portrait = min(w / PORTRAIT_W, h / PORTRAIT_H)
            val landscape = min(w / LANDSCAPE_W, h / LANDSCAPE_H)
            val short = min(w / SHORT_SIDE, h / SHORT_SIDE)
            return when {
                landscape > portrait && landscape > short -> Shape.L
                portrait >= short -> Shape.P
                w <= h -> Shape.SN
                else -> Shape.SW
            }
        }
    }
}

private const val NO_SDK = 0
private val NONE = Insets(0, 0, 0, 0)

private fun canvasScale(u: Float, w: Float, h: Float, board: TokBoard.Board) =
    Scale(u, u, w, h, h, 0, (w * u).roundToInt(), (h * u).roundToInt(), board, NavMode.None, false, h, true, true, false, 0f, 0f, null, false)

private fun canvas(widthPx: Int, heightPx: Int, dpi: Dpi?) = Window(widthPx, heightPx, NO_SDK, NONE, NONE, NONE, NONE, NONE, dpi)

@Immutable
class Fit(val scale: Scale, private val canvasW: Int) {
    val ui = Ui.of(scale)

    fun bleed(b: Bleed) = Bleed(b.left + scale.left, b.top, b.right + canvasW - scale.left - scale.widthPx, b.bottom)
}

private fun leftEdge(w: Window, surface: Surface): Scale {
    val s = scale(w, NavMode.None, surface, false)
    val widthPx = if (surface == Surface.NowPlaying) s.widthPx else w.widthPx
    if ((s.left == 0) && (s.widthPx == widthPx)) return s
    return Scale(
        ppu = s.ppu,
        stdPpu = s.stdPpu,
        w = widthPx / s.ppu,
        h = s.h,
        stdH = s.stdH,
        left = 0,
        widthPx = widthPx,
        heightPx = s.heightPx,
        board = s.board,
        nav = s.nav,
        navOn = s.navOn,
        stdContentBottom = s.stdContentBottom,
        edgeBack = s.edgeBack,
        bottomSwipe = s.bottomSwipe,
        statusBar = s.statusBar,
        stdStatusOverlap = s.stdStatusOverlap,
        stdNavOverlap = s.stdNavOverlap,
        stdImeTop = s.stdImeTop,
        large = s.large,
        fit = null,
        coast = s.coast,
    )
}

@Immutable
class Fits(widthPx: Int, heightPx: Int, dpi: Dpi?) {
    private val window = canvas(widthPx, heightPx, dpi)
    val home = Fit(leftEdge(window, Surface.Home), widthPx)
    val page = Fit(leftEdge(window, Surface.Page), widthPx)
    val np = Fit(leftEdge(window, Surface.NowPlaying), widthPx)
}

@Composable
fun rememberFits(widthPx: Int, heightPx: Int): Fits {
    val activity = LocalActivity.current
    val config = LocalConfiguration.current
    val dpi = remember(activity, config) { activity?.let { Platform.dpi(it) } }
    return remember(widthPx, heightPx, dpi) { Fits(widthPx, heightPx, dpi) }
}

@Composable
fun InFit(f: Fit, bleed: Bleed, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().layout { m, c ->
            val p = m.measure(Constraints.fixed(f.scale.widthPx, f.scale.heightPx))
            layout(c.maxWidth, c.maxHeight) { p.place(f.scale.left, 0) }
        },
    ) {
        CompositionLocalProvider(LocalUi provides f.ui, LocalBleed provides f.bleed(bleed), content = content)
    }
}

val LocalUi = staticCompositionLocalOf { Ui(1f, Tok.canvasW, TokBoard.v1.canvasH, Shape.SN) }

@Immutable
data class Bleed(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

val LocalBleed = staticCompositionLocalOf { Bleed() }

fun Modifier.bleed(b: Bleed) = layout { m, c ->
    require(c.hasBoundedWidth && c.hasBoundedHeight)
    val p = m.measure(Constraints.fixed(c.maxWidth + b.left + b.right, c.maxHeight + b.top + b.bottom))
    layout(c.maxWidth, c.maxHeight) { p.place(-b.left, -b.top) }
}

enum class Case { UPPER, LOWER, MIXED }

@Immutable
data class Role(val size: Float, val weight: FontWeight, val case: Case, val alpha: Float, val dim: Float = alpha)

internal fun weight(style: String) = when (style) {
    "Light" -> FontWeight.Light
    "SemiLight" -> FontWeight(350)
    "Bold" -> FontWeight.Bold
    else -> FontWeight.Normal
}

internal fun case(c: String) = when (c) {
    "upper" -> Case.UPPER
    "lower" -> Case.LOWER
    else -> Case.MIXED
}

object Roles {
    val pageHeader = Role(Tok.type_pageHeader_size, weight(Tok.type_pageHeader_style), case(Tok.type_pageHeader_case), Tok.type_pageHeader_alpha)
    val albumHeader = Role(Tok.type_albumHeader_size, weight(Tok.type_albumHeader_style), case(Tok.type_albumHeader_case), Tok.type_albumHeader_alpha)
    val homeItem = Role(Tok.type_homeItem_size, weight(Tok.type_homeItem_style), case(Tok.type_homeItem_case), Tok.type_homeItem_alpha, Tok.type_homeItem_alphaDim)
    val homeSubtitle = Role(Tok.type_homeSubtitle_size, weight(Tok.type_homeSubtitle_style), case(Tok.type_homeSubtitle_case), Tok.type_homeSubtitle_alpha)
    val pivotActive = Role(Tok.type_pivotActive_size, weight(Tok.type_pivotActive_style), case(Tok.type_pivotActive_case), Tok.type_pivotActive_alpha)
    val pivotInactive = Role(Tok.type_pivotInactive_size, weight(Tok.type_pivotInactive_style), case(Tok.type_pivotInactive_case), Tok.type_pivotInactive_alpha)
    val quickplayHeader = Role(Tok.type_quickplayHeader_size, weight(Tok.type_quickplayHeader_style), case(Tok.type_quickplayHeader_case), Tok.type_quickplayHeader_alpha)
    val quickplayHint = Role(Tok.type_quickplayHint_size, weight(Tok.type_quickplayHint_style), case(Tok.type_quickplayHint_case), Tok.type_quickplayHint_alpha)
    val sectionLabel = Role(Tok.type_sectionLabel_size, weight(Tok.type_sectionLabel_style), case(Tok.type_sectionLabel_case), Tok.type_sectionLabel_alpha)
    val listPrimary = Role(Tok.type_listPrimary_size, weight(Tok.type_listPrimary_style), case(Tok.type_listPrimary_case), Tok.type_listPrimary_alpha, Tok.type_listPrimary_alphaDim)
    val listPlaylist = Role(Tok.type_listPlaylist_size, weight(Tok.type_listPlaylist_style), case(Tok.type_listPlaylist_case), Tok.type_listPlaylist_alpha, Tok.type_listPlaylist_alphaDim)
    val listSecondary = Role(Tok.type_listSecondary_size, weight(Tok.type_listSecondary_style), case(Tok.type_listSecondary_case), Tok.type_listSecondary_alpha)
    val listCount = Role(Tok.type_listCount_size, weight(Tok.type_listCount_style), case(Tok.type_listCount_case), Tok.type_listCount_alpha)
    val detailName = Role(Tok.type_detailName_size, weight(Tok.type_detailName_style), case(Tok.type_detailName_case), Tok.type_detailName_alpha)
    val settingsItem = Role(Tok.type_settingsItem_size, weight(Tok.type_settingsItem_style), case(Tok.type_settingsItem_case), Tok.type_settingsItem_alpha, Tok.type_settingsItem_alphaDim)
    val pageRowTitle = Role(Tok.page_rowTitle, weight(Tok.type_settingsItem_style), case(Tok.type_settingsItem_case), Tok.type_settingsItem_alpha, Tok.type_settingsItem_alphaDim)
    val settingsValue = Role(Tok.type_settingsValue_size, weight(Tok.type_settingsValue_style), case(Tok.type_settingsValue_case), Tok.type_settingsValue_alpha)
    val settingsSub = Role(Tok.type_settingsSub_size, weight(Tok.type_settingsSub_style), case(Tok.type_settingsSub_case), Tok.type_settingsSub_alpha, Tok.type_settingsSub_alphaDim)
    val npArtist = Role(Tok.type_npArtist_size, weight(Tok.type_npArtist_style), case(Tok.type_npArtist_case), Tok.type_npArtist_alpha)
    val npAlbum = Role(Tok.type_npAlbum_size, weight(Tok.type_npAlbum_style), case(Tok.type_npAlbum_case), Tok.type_npAlbum_alpha)
    val npTitle = Role(Tok.type_npTitle_size, weight(Tok.type_npTitle_style), case(Tok.type_npTitle_case), Tok.type_npTitle_alpha)
    val npNext = Role(Tok.type_npNext_size, weight(Tok.type_npNext_style), case(Tok.type_npNext_case), Tok.type_npNext_alpha)
    val npViewArtist = Role(Tok.type_npViewArtist_size, weight(Tok.type_npViewArtist_style), case(Tok.type_npViewArtist_case), Tok.type_npViewArtist_alpha)
    val npViewAlbum = Role(Tok.type_npViewAlbum_size, weight(Tok.type_npViewAlbum_style), case(Tok.type_npViewAlbum_case), Tok.type_npViewAlbum_alpha)
    val npViewTitle = Role(Tok.type_npViewTitle_size, weight(Tok.type_npViewTitle_style), case(Tok.type_npViewTitle_case), Tok.type_npViewTitle_alpha)
    fun npViewNext(b: TokBoard.Board) = Role(b.type_npViewNext_size, weight(Tok.type_npViewNext_style), case(Tok.type_npViewNext_case), Tok.type_npViewNext_alpha)
    fun npRingText(b: TokBoard.Board) = Role(b.type_npViewNext_size, weight(Tok.type_npViewTime_style), case(Tok.type_npViewNext_case), Tok.alpha_full)
    val npViewTime = Role(Tok.type_npViewTime_size, weight(Tok.type_npViewTime_style), case(Tok.type_npViewTime_case), Tok.type_npViewTime_alpha)
    val npCount = Role(Tok.type_npCount_size, weight(Tok.type_npCount_style), case(Tok.type_npCount_case), Tok.type_npCount_alpha)
    val time = Role(Tok.type_time_size, weight(Tok.type_time_style), case(Tok.type_time_case), Tok.type_time_alpha)
    val volNumber = Role(Tok.vol_number, weight(Tok.type_overlayNumber_style), Case.MIXED, Tok.type_overlayNumber_alpha)
    val volArtist = Role(Tok.type_volArtist_size, weight(Tok.type_volArtist_style), case(Tok.type_volArtist_case), Tok.type_volArtist_alpha)
    val volTitle = Role(Tok.type_volTitle_size, weight(Tok.type_volTitle_style), case(Tok.type_volTitle_case), Tok.type_volTitle_alpha)
    val volLabel = Role(Tok.vol_label, FontWeight.Bold, Case.UPPER, Tok.alpha_mid)
    val volExit = Role(Tok.vol_exit, FontWeight.Bold, Case.UPPER, Tok.alpha_mid)
    val toastArtist = Role(Tok.type_toastArtist_size, weight(Tok.type_toastArtist_style), case(Tok.type_toastArtist_case), Tok.type_toastArtist_alpha)
    val toastTitle = Role(Tok.type_toastTitle_size, weight(Tok.type_toastTitle_style), case(Tok.type_toastTitle_case), Tok.type_toastTitle_alpha)
    val dialogTitle = Role(Tok.type_dialogTitle_size, weight(Tok.type_dialogTitle_style), case(Tok.type_dialogTitle_case), Tok.type_dialogTitle_alpha)
    val dialogItem = Role(Tok.type_dialogItem_size, weight(Tok.type_dialogItem_style), case(Tok.type_dialogItem_case), Tok.type_dialogItem_alpha, Tok.type_dialogItem_alphaDim)
    val gridCaption = Role(Tok.type_gridCaption_size, weight(Tok.type_gridCaption_style), case(Tok.type_gridCaption_case), Tok.type_gridCaption_alpha)
    val letterGlyph = Role(Tok.type_letterGlyph_size, weight(Tok.type_letterGlyph_style), case(Tok.type_letterGlyph_case), Tok.type_letterGlyph_alpha)
    val jumpExit = Role(Tok.type_jumpExit_size, weight(Tok.type_jumpExit_style), case(Tok.type_jumpExit_case), Tok.type_jumpExit_alpha)
    val watermark = Role(Tok.type_watermark_size, weight(Tok.type_watermark_style), case(Tok.type_watermark_case), Tok.type_watermark_alpha)
}

val albumHeaderTracking = Tok.tracking * Tok.type_albumHeader_size / Tok.type_pivotActive_size

val Selawik = FontFamily(
    Font(R.font.selawkl, FontWeight.Light),
    Font(R.font.selawksl, FontWeight(350)),
    Font(R.font.selawk, FontWeight.Normal),
    Font(R.font.selawkb, FontWeight.Bold),
)

fun white(alpha: Float) = Color(1f, 1f, 1f, alpha)

val Black = Color(Tok.color_black)

private val ACCENTS = listOf(
    Tok.accent_h0, Tok.accent_h10, Tok.accent_h20, Tok.accent_h30, Tok.accent_h40, Tok.accent_h50,
    Tok.accent_h60, Tok.accent_h70, Tok.accent_h80, Tok.accent_h90, Tok.accent_h100, Tok.accent_h110,
    Tok.accent_h120, Tok.accent_h130, Tok.accent_h140, Tok.accent_h150, Tok.accent_h160, Tok.accent_h170,
    Tok.accent_h180, Tok.accent_h190, Tok.accent_h200, Tok.accent_h210, Tok.accent_h220, Tok.accent_h230,
    Tok.accent_h240, Tok.accent_h250, Tok.accent_h260, Tok.accent_h270, Tok.accent_h280, Tok.accent_h290,
    Tok.accent_h300, Tok.accent_h310, Tok.accent_h320, Tok.accent_h330, Tok.accent_h340, Tok.accent_h350,
)

fun accentFor(hue: Int?): Color {
    val step = Tok.accent_hueStep.toInt()
    val n = Tok.accent_hueCount.toInt()
    val h = hue ?: return Color(Tok.accent_default)
    val i = ((Math.round(h.toFloat() / step) % n) + n) % n
    return Color(ACCENTS[i])
}

data class AccentState(val hue: Color, val off: Boolean)

val LocalAccent = staticCompositionLocalOf { AccentState(Color(Tok.accent_default), false) }

val Accent: Color
    @Composable get() = LocalAccent.current.let { if (it.off) white(Tok.alpha_full) else it.hue }

val AccentOff: Boolean
    @Composable get() = LocalAccent.current.off

fun shown(text: String, case: Case) = when (case) {
    Case.UPPER -> text.uppercase()
    Case.LOWER -> text.lowercase()
    Case.MIXED -> text
}

fun Modifier.at(x: Float, y: Float, ax: Float = 0f, ay: Float = 0f, unbounded: Boolean = false) = layout { m, c ->
    val p = m.measure(if (unbounded) Constraints() else c.copy(minWidth = 0, minHeight = 0))
    layout(c.maxWidth, c.maxHeight) {
        p.place((x - ax * p.width).roundToInt(), (y - ay * p.height).roundToInt())
    }
}

fun Modifier.atBaseline(x: Float, baseline: Float, maxWidth: Float? = null, ax: Float = 0f) = layout { m, c ->
    val limit = maxWidth?.roundToInt()?.coerceAtLeast(0) ?: Constraints.Infinity
    val p = m.measure(Constraints(maxWidth = limit))
    layout(c.maxWidth, c.maxHeight) {
        p.place((x - ax * p.width).roundToInt(), (baseline - p[FirstBaseline]).roundToInt())
    }
}

fun Modifier.atBottom(x: Float, bottom: Float, maxWidth: Float) = layout { m, c ->
    val p = m.measure(Constraints(maxWidth = maxWidth.roundToInt().coerceAtLeast(0)))
    layout(c.maxWidth, c.maxHeight) {
        p.place(x.roundToInt(), (bottom - p.height).roundToInt())
    }
}

@Composable
fun textStyle(role: Role, color: Color, tracking: Float = Tok.tracking): TextStyle {
    val ui = LocalUi.current
    return with(LocalDensity.current) {
        TextStyle(
            fontFamily = Selawik,
            fontWeight = role.weight,
            fontSize = ui.fontPx(role.size).toSp(),
            letterSpacing = ui.px(tracking).toSp(),
            color = color,
        )
    }
}

@Composable
fun RoleText(text: String, role: Role, modifier: Modifier, alpha: Float = role.alpha, color: Color = white(alpha), tracking: Float = Tok.tracking, glow: GlowWord? = null) {
    if (glow != null) {
        DisposableEffect(glow) {
            onDispose {
                glow.layout = null
                glow.at = null
            }
        }
    }
    BasicText(
        shown(text, role.case),
        if (glow == null) modifier else modifier.onGloballyPositioned { glow.at = it },
        style = textStyle(role, color, tracking),
        onTextLayout = if (glow == null) null else { t -> glow.layout = t },
        overflow = TextOverflow.Clip,
        softWrap = false,
        maxLines = 1,
    )
}
