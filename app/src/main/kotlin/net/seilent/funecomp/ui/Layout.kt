package net.seilent.funecomp.ui

import net.seilent.funekit.gen.Tok
import kotlin.math.max
import kotlin.math.min

private const val PIVOT_TOP = 74f
private const val PIVOT_BOTTOM = 106f
private const val PIVOT_BASELINE_DROP = 21f
private const val CONTENT_TOP = 128f
private const val NP_ART_TOP = 155f
private const val NP_COLUMN_RIGHT = 216f
private const val DETAIL_RING_TOP = 150f
private const val ALBUM_ARTIST_BASELINE = 117f
private const val DETAIL_LABEL_BASELINE = 200f

private fun Ui.shortK(anchor: Float): Float = ((Ui.PORTRAIT_H / Ui.SHORT_SIDE * w - h) / ((NP_ART_TOP - anchor) * w / Ui.SHORT_SIDE)).coerceIn(0f, 1f)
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

val Ui.detailRingTop: Float get() = when (shape) {
    Shape.P, Shape.SN, Shape.SW -> DETAIL_RING_TOP - (PIVOT_TOP - pivotTop)
    Shape.L -> DETAIL_RING_TOP
}
val Ui.detailLabelBaseline: Float get() = when (shape) {
    Shape.P, Shape.SN, Shape.SW -> DETAIL_LABEL_BASELINE - (PIVOT_TOP - pivotTop)
    Shape.L -> contentTop + Tok.capHeight * Roles.sectionLabel.size
}
fun detailRingX(index: Int) = Tok.hubEdge + index * (Tok.detailRing + Tok.detailRingGap)

val Ui.albumArtistBaseline: Float get() = when (shape) {
    Shape.P -> ALBUM_ARTIST_BASELINE
    Shape.SN, Shape.SW, Shape.L -> ALBUM_ARTIST_BASELINE - (NP_ART_TOP - albumArtTop)
}
val Ui.albumArtTop: Float get() = when (shape) {
    Shape.P -> NP_ART_TOP
    Shape.SN -> byK(NP_ART_TOP, Tok.albumArtTop, Tok.albumArtTop)
    Shape.SW, Shape.L -> Tok.albumArtTop
}
val Ui.albumLead: Float get() = when (shape) {
    Shape.P, Shape.L -> 0f
    Shape.SN, Shape.SW -> Tok.tileL - Tok.tileS + albumArtTop - albumArtistBaseline + Tok.capHeight * Roles.npArtist.size
}
fun albumSide(y: Float) = Tok.tileL - min(y, Tok.tileL - Tok.tileS)
fun albumDock(y: Float) = max(0f, y - (Tok.tileL - Tok.tileS))
fun Ui.albumLineX(dock: Float, rise: Float): Float = when (shape) {
    Shape.P, Shape.L -> albumTextX
    Shape.SN, Shape.SW -> albumTextX + (Tok.albumArtX + Tok.tileS + Tok.tileLGutter - albumTextX) * min(dock, rise) / rise
}
val Ui.albumTextX: Float get() = when (shape) {
    Shape.P, Shape.SN, Shape.SW -> Tok.edge
    Shape.L -> NP_COLUMN_RIGHT
}
