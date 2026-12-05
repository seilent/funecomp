package net.seilent.funecomp.ui

import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Metrics
import kotlin.math.min
import kotlin.math.roundToInt

private const val PIVOT_TOP = 74f
private const val PIVOT_BOTTOM = 106f
private const val PIVOT_BASELINE_DROP = 21f
private const val CONTENT_TOP = 128f
private const val NP_ART_TOP = 155f

private fun Ui.shortK(anchor: Float): Float = ((Ui.PORTRAIT_H / Ui.SHORT_SIDE * w - boxH) / ((NP_ART_TOP - anchor) * w / Ui.SHORT_SIDE)).coerceIn(0f, 1f)
private fun Ui.byK(tall: Float, short: Float, anchor: Float) = tall + (short - tall) * shortK(anchor)

val Ui.pivotTop: Float get() = when (shape) {
    Shape.P -> PIVOT_TOP
    Shape.SN -> byK(PIVOT_TOP, board.pivotTop, Tok.albumArtTop)
    Shape.SW, Shape.L -> board.pivotTop
}
val Ui.pivotBottom: Float get() = when (shape) {
    Shape.P -> PIVOT_BOTTOM
    Shape.SN -> byK(PIVOT_BOTTOM, board.pivotBottom, Tok.albumArtTop)
    Shape.SW, Shape.L -> board.pivotBottom
}
val Ui.pivotBaseline get() = pivotTop + PIVOT_BASELINE_DROP

val Ui.contentTop: Float get() = when (shape) {
    Shape.P -> CONTENT_TOP
    Shape.SN -> byK(CONTENT_TOP, Tok.contentTop, Tok.albumArtTop)
    Shape.SW, Shape.L -> Tok.contentTop
}

val Ui.headerScale: Float get() = when (shape) {
    Shape.P -> w / Tok.canvasW
    Shape.SN -> byK(w / Tok.canvasW, 1f, Tok.albumArtTop)
    Shape.SW, Shape.L -> 1f
}
val Ui.headerBaseline get() = Tok.page_headerBaseline * headerScale
val Ui.headerEnd get() = headerBaseline + (board.pivotTop - Tok.page_headerBaseline) * headerScale

fun Ui.headerEndAbove(line: Role) = min(headerEnd, Metrics.capTop(px(pivotBaseline).roundToInt(), fontPx(line.size).roundToInt()) / u)
