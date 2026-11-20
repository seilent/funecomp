package net.seilent.funecomp

import net.seilent.funecomp.proto.Band
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.ui.JumpLayout
import net.seilent.funecomp.ui.NP_THREE_NEXT_H
import net.seilent.funecomp.ui.NP_TIMES_ROW
import net.seilent.funecomp.ui.NP_WIDE_ROW_H
import net.seilent.funecomp.ui.Roles
import net.seilent.funecomp.ui.Shape
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.albumArtTop
import net.seilent.funecomp.ui.albumArtistBaseline
import net.seilent.funecomp.ui.albumRowsTop
import net.seilent.funecomp.ui.albumRowsX
import net.seilent.funecomp.ui.albumTextX
import net.seilent.funecomp.ui.albumTitleBaseline
import net.seilent.funecomp.ui.balanceText
import net.seilent.funecomp.ui.bandText
import net.seilent.funecomp.ui.contentTop
import net.seilent.funecomp.ui.detailLabelBaseline
import net.seilent.funecomp.ui.detailListX
import net.seilent.funecomp.ui.detailNameBaseline
import net.seilent.funecomp.ui.detailNameRight
import net.seilent.funecomp.ui.detailRingTop
import net.seilent.funecomp.ui.detailRowsTop
import net.seilent.funecomp.ui.display
import net.seilent.funecomp.ui.freqText
import net.seilent.funecomp.ui.gridHz
import net.seilent.funecomp.ui.headerBaseline
import net.seilent.funecomp.ui.headerScale
import net.seilent.funecomp.ui.homeMenuX
import net.seilent.funecomp.ui.homePitch
import net.seilent.funecomp.ui.homeRingEnter
import net.seilent.funecomp.ui.homeRingHitBottom
import net.seilent.funecomp.ui.homeRingHitRight
import net.seilent.funecomp.ui.homeRingX
import net.seilent.funecomp.ui.homeRingY
import net.seilent.funecomp.ui.homeSlotTop
import net.seilent.funecomp.ui.npAlbumBaseline
import net.seilent.funecomp.ui.npArt
import net.seilent.funecomp.ui.npArtTop
import net.seilent.funecomp.ui.npArtistBaseline
import net.seilent.funecomp.ui.npHeartFits
import net.seilent.funecomp.ui.npHeartHitPx
import net.seilent.funecomp.ui.npHeartYPx
import net.seilent.funecomp.ui.npLyricBottom
import net.seilent.funecomp.ui.npLyricTop
import net.seilent.funecomp.ui.npMarkCorner
import net.seilent.funecomp.ui.npMarkFits
import net.seilent.funecomp.ui.npNextBaseline
import net.seilent.funecomp.ui.npNextCount
import net.seilent.funecomp.ui.npPlayRing
import net.seilent.funecomp.ui.npProgressY
import net.seilent.funecomp.ui.npRingCenter
import net.seilent.funecomp.ui.npRingY
import net.seilent.funecomp.ui.npRowHit
import net.seilent.funecomp.ui.npSeekBottom
import net.seilent.funecomp.ui.npTextX
import net.seilent.funecomp.ui.npTitleBaseline
import net.seilent.funecomp.ui.npTransportX
import net.seilent.funecomp.ui.pivotBottom
import net.seilent.funecomp.ui.pivotTop
import net.seilent.funecomp.ui.step
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.gen.TokBoard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

class LayoutTest {
    @Test
    fun theKitScaleOnTheFlip() {
        val ui = Ui.of(1080f, 2520f)
        assertEquals(1080f / 240f, ui.u, 1e-4f)
        assertEquals(240f, ui.w, 1e-3f)
        assertEquals(Shape.P, ui.shape)
        assertEquals(149.4f, ui.npArt, 1e-3f)
        assertEquals(358.243f, ui.npProgressY, 1e-3f)
        assertEquals(ui.npProgressY, ui.npArtTop + ui.npArt, 1e-3f)
        assertEquals(ui.npArtTop - 5.3f, ui.npAlbumBaseline, 1e-3f)
        assertEquals(ui.npAlbumBaseline - 24.4f, ui.npArtistBaseline, 1e-3f)
        assertEquals(397.743f, ui.npTitleBaseline, 1e-3f)
        for (album in listOf(ui, Ui.of(272f, 480f), Ui.of(360f, 640f))) {
            assertEquals(117f, album.albumArtistBaseline, 1e-3f)
            assertEquals(141f, album.albumTitleBaseline, 1e-3f)
            assertEquals(155f, album.albumArtTop, 1e-3f)
        }
        val zune = Ui.of(272f, 480f)
        assertEquals(137.129f, zune.npArt, 1e-3f)
        assertEquals(118.7f, zune.npArtTop, 1e-3f)
        assertEquals(89f, zune.npArtistBaseline, 1e-3f)
    }

    @Test
    fun theFlipNowPlayingArtStaysTheR1Art() {
        val ui = Ui.of(1078.875f, 2372f)
        assertEquals(527.6f, ui.h, 0.01f)
        assertEquals(Shape.P, ui.shape)
        assertEquals(TokBoard.r1.npArt, ui.npArt, 1e-3f)
        assertEquals(ui.npArtTop + ui.npArt, ui.npProgressY, 1e-3f)
    }

    @Test
    fun npBottomStackLiftsByAThirdOfTheSurplus() {
        val flip = Ui.of(411f, 960f - 148f / 2.625f)
        assertEquals(527.883f, flip.h, 1e-3f)
        assertEquals(336.832f, flip.npProgressY, 1e-3f)
        assertEquals(187.432f, flip.npArtTop, 1e-3f)
        assertEquals(157.732f, flip.npArtistBaseline, 1e-3f)
        assertEquals(376.332f, flip.npTitleBaseline, 1e-3f)
        assertEquals(459.182f, flip.npRingY, 1e-3f)
        val small = Ui.of(360f, 640f - 148f / 2.625f)
        assertEquals(389.333f, small.h, 1e-3f)
        assertEquals(221.633f, small.npProgressY, 1e-3f)
        assertEquals(261.133f, small.npTitleBaseline, 1e-3f)
        assertEquals(343.983f, small.npRingY, 1e-3f)
        val land = Ui(1.3037f, 704.5f, 272f, Shape.L)
        assertEquals(246f, land.npProgressY, 1e-3f)
        assertEquals(116f, land.npTitleBaseline, 1e-3f)
        assertEquals(216f, land.npRingY, 1e-3f)
    }

    @Test
    fun theLyricsBandIs298InPortraitUnlessItWouldStartAboveTheTextTop() {
        for (ui in listOf(Ui.of(272f, 480f), Ui.of(360f, 640f - 148f / 2.625f), Ui.of(411f, 960f - 148f / 2.625f))) {
            assertEquals(maxOf(Tok.npTextTop, ui.npLyricBottom - 298f), ui.npLyricTop, 1e-3f)
        }
        val flip = Ui.of(411f, 960f - 148f / 2.625f)
        assertEquals(298f, flip.npLyricBottom - flip.npLyricTop, 1e-3f)
        assertEquals(117.132f, flip.npLyricTop, 1e-3f)
        assertEquals(86f, Ui.of(272f, 480f).npLyricTop, 1e-3f)
        val land = Ui(1.3037f, 704.5f, 272f, Shape.L)
        assertEquals(60f, land.npLyricTop, 1e-3f)
        assertEquals(163.6f, land.npLyricBottom, 1e-3f)
    }

    @Test
    fun transportSitsAtTheRingMidpoints() {
        val ui = Ui.of(272f, 480f)
        assertEquals((ui.npRingCenter(0) + ui.npRingCenter(1)) / 2, ui.npTransportX(0), 1e-3f)
        assertEquals((ui.npRingCenter(1) + ui.npRingCenter(2)) / 2, ui.npTransportX(1), 1e-3f)
        assertEquals(75.9f, ui.npTransportX(0), 1e-3f)
    }

    @Test
    fun heartFitsOnArtOfTheRingAndBothInsets() {
        assertFalse(npHeartFits(45.6f))
        assertTrue(npHeartFits(45.7f))
    }

    @Test
    fun theMarkFitsBesideARingArtAndInTheCornerOfTwoRingsArt() {
        assertFalse(npMarkFits(29.6f, false))
        assertTrue(npMarkFits(29.7f, false))
        assertFalse(npMarkFits(87.8f, true))
        assertTrue(npMarkFits(87.9f, true))
    }

    @Test
    fun aShortWideCanvasTakesTheCoverRows() {
        val cover = Ui(3.4406f, 361.56f, 320f, Shape.SW)
        assertEquals(264f, cover.npRingY, 1e-3f)
        assertEquals(126f, cover.npArt, 1e-3f)
        assertEquals(174f, cover.npTextX, 1e-3f)
        assertEquals(206f, cover.npProgressY, 1e-3f)
        assertEquals(60f, cover.npLyricTop, 1e-3f)
        assertEquals(224f, cover.npLyricBottom, 1e-3f)
    }

    @Test
    fun landscapeTakesTheFuneosRows() {
        val land = Ui(1080f / 272f, 2520f * 272f / 1080f, 272f, Shape.L)
        assertEquals(minOf(168f, land.h - 106f), land.npArt, 1e-3f)
    }

    @Test
    fun homeRingSitsLeftOfMusic() {
        val portrait = Ui.of(411f, 960f)
        assertEquals(25.7f, portrait.homeRingX, 1e-3f)
        assertEquals(146.6f, portrait.homeRingY(1), 1e-3f)
        assertEquals(0f, portrait.homeMenuX, 1e-3f)
        assertEquals(44f, portrait.homeRingHitRight, 1e-3f)
        assertEquals(127.81f, portrait.homeSlotTop(1), 1e-3f)
        assertEquals(170.9f, portrait.homeRingHitBottom(1), 1e-3f)
        val land = Ui(2f, 480f, 300f, Shape.L)
        assertEquals(265.7f, land.homeRingX, 1e-3f)
        assertEquals(139.6f, land.homeRingY(1), 1e-3f)
        assertEquals(240f, land.homeMenuX, 1e-3f)
        assertEquals(284f, land.homeRingHitRight, 1e-3f)
        assertEquals(120.81f, land.homeSlotTop(1), 1e-3f)
        assertEquals(163.9f, land.homeRingHitBottom(1), 1e-3f)
    }

    @Test
    fun homeRingEntersOverThePeek() {
        assertEquals(0f, homeRingEnter(0f), 1e-6f)
        val half = homeRingEnter(210f)
        assertTrue(half > 0.5f && half < 1f)
        assertEquals(1f, homeRingEnter(420f), 1e-6f)
        assertEquals(1f, homeRingEnter(1000f), 1e-6f)
    }

    @Test
    fun rangeRows() {
        val accent = Row("accentHue", "ACCENT", "display", Enums.RowKind.range, min = 0, max = 350, step = 10)
        assertEquals("", accent.display("230"))
        assertEquals("240", accent.step("230", 1))
        assertEquals("0", accent.step("350", 1))
        assertEquals("350", accent.step("0", -1))
        assertEquals("250", accent.step("237", 1))
        val balance = Row("balance", "BALANCE", "output", Enums.RowKind.range, min = -20, max = 20, step = 1)
        assertEquals("r 1.5 db", balance.display("3"))
        assertEquals("20", balance.step("20", 1))
        assertEquals("-20", balance.step("-20", -1))
    }

    @Test
    fun valueTexts() {
        assertEquals("center", balanceText(0))
        assertEquals("l 2.5 db", balanceText(-5))
        assertEquals("r 10 db", balanceText(20))
        assertEquals("105 hz", freqText(105f))
        assertEquals("2.4 khz", freqText(2400f))
        assertEquals("20 khz", freqText(20000f))
        assertEquals(1000f, gridHz(34), 1e-3f)
        assertEquals(20f, gridHz(0), 1e-3f)
        assertEquals(20000f, gridHz(60), 1e-3f)
        assertEquals("ls 105 hz +5.5 db q 0.70", bandText(Band(Enums.BandType.lowShelf, -1, 105_000, 55, 70)))
        assertEquals("off", bandText(null))
    }

    @Test
    fun theSeekBandEndsTheSk1HeightBelowTheProgressLine() {
        val p = Ui.of(1080f, 2520f)
        for (ui in listOf(Ui(3.4224f, 704.5f, 272f, Shape.L), Ui(3.4406f, 361.56f, 320f, Shape.SW), Ui.of(1244f, 1101f), p)) {
            assertEquals(ui.npProgressY + 25.29f, ui.npSeekBottom, 1e-3f)
        }
        assertEquals(p.npTitleBaseline - Tok.capHeight * Roles.npViewTitle.size, p.npSeekBottom, 1e-3f)
    }

    private class Win(val name: String, val wPx: Float, val hPx: Float, val shape: Shape, val u: Float, val w: Float, val h: Float)

    @Test
    fun everyWindowTakesItsShapeAndU() {
        val table = listOf(
            Win("360x640", 945f, 1532f, Shape.P, 945f / 240f, 240f, 1532f * 240f / 945f),
            Win("411x960", 1078.875f, 2372f, Shape.P, 1079f / 240f, 240f, 2372f * 240f / 1079f),
            Win("600x960", 1575f, 2372f, Shape.P, 1575f / 240f, 240f, 2372f * 240f / 1575f),
            Win("960x600", 2411f, 1427f, Shape.L, 1427f / 320f, 2411f * 320f / 1427f, 320f),
            Win("flip960x411", 2411f, 930.875f, Shape.L, 931f / 320f, 2411f * 320f / 931f, 320f),
            Win("1280x800", 3251f, 1952f, Shape.L, 1952f / 320f, 3251f * 320f / 1952f, 320f),
            Win("cover474x419", 1244f, 1101f, Shape.SW, 3.4406f, 361.56f, 320f),
            Win("sn411x438", 1078.875f, 1149.75f, Shape.SN, 1150f / 320f, 1079f * 320f / 1150f, 320f),
            Win("split top", 1078.875f, 1040.8f, Shape.SW, 1041f / 320f, 1079f * 320f / 1041f, 320f),
            Win("box 948x1048", 948f, 1048f, Shape.SN, 1048f / 320f, 948f * 320f / 1048f, 320f),
            Win("wm361x343", 947.625f, 900.375f, Shape.SW, 900f / 320f, 948f * 320f / 900f, 320f),
            Win("480x320", 1440f, 960f, Shape.SW, 3f, 480f, 320f),
            Win("320x480", 960f, 1440f, Shape.P, 960f / 240f, 240f, 1440f * 240f / 960f),
        )
        for (r in table) {
            val ui = Ui.of(r.wPx, r.hPx)
            assertEquals(r.name, r.shape, ui.shape)
            assertEquals(r.name, r.u, ui.u, 1e-3f)
            assertEquals(r.name, r.w, ui.w, 0.06f)
            assertEquals(r.name, r.h, ui.h, 0.06f)
        }
    }

    @Test
    fun uIsTheKitFitAndMovesAPixelAtATime() {
        for (w in 300..3000 step 9) for (h in 300..3000 step 9) {
            val wf = w.toFloat()
            val hf = h.toFloat()
            val u = Ui.of(wf, hf).u
            assertEquals("$w x $h", minOf(wf / 240f, hf / 320f), u, 1e-6f * u)
            if (abs(Ui.of(wf + 1f, hf).u - u) > 1f / 240f + 1e-5f) fail("$w x $h jumps in w")
            if (abs(Ui.of(wf, hf + 1f).u - u) > 1f / 320f + 1e-5f) fail("$w x $h jumps in h")
        }
    }

    @Test
    fun theHeartHitStaysInsideTheArtOnEveryWindow() {
        var least = Float.MAX_VALUE
        for (w in 300..3000 step 2) for (h in 300..3000 step 2) {
            val ui = Ui.of(w.toFloat(), h.toFloat())
            val art = ui.npArt
            if (npHeartFits(art) && art < least) least = art
            if (npHeartFits(art) && art < (ui.npHeartYPx(0f) + ui.npHeartHitPx / 2) / ui.u) fail("$w x $h ${ui.shape} art $art")
        }
        assertEquals(NP_TIMES_ROW, least, 0.5f)
    }

    private fun Ui.getters() = listOf(
        pivotTop, pivotBottom, contentTop, npTextX, npArtTop, npAlbumBaseline, npArtistBaseline, npArt, npProgressY,
        npSeekBottom, npTitleBaseline, npNextBaseline, npRingY, npLyricBottom, npPlayRing, npRowHit,
        npRingCenter(0), npRingCenter(1), npRingCenter(2), detailNameBaseline, detailRingTop, detailLabelBaseline,
        detailRowsTop, detailNameRight, detailListX, albumArtistBaseline, albumTitleBaseline, albumArtTop, albumRowsTop,
        albumRowsX, albumTextX, homePitch, homeMenuX,
    )

    @Test
    fun shortNarrowMeetsPortraitAtTwoToThree() {
        val p = Ui.of(2400f, 3600f)
        val sn = Ui.of(2400f, 3599f)
        assertEquals(Shape.P, p.shape)
        assertEquals(Shape.SN, sn.shape)
        assertEquals(359.9f, sn.h, 1e-3f)
        assertEquals(p.npNextCount, sn.npNextCount)
        assertEquals(p.npMarkCorner, sn.npMarkCorner)
        p.getters().zip(sn.getters()).forEachIndexed { i, (a, b) -> assertEquals("$i", a, b, 0.2f) }
        assertEquals(86f, p.npLyricTop, 1e-3f)
        assertEquals(86f, sn.npLyricTop, 1e-3f)
    }

    private class Sn(
        val h: Float, val art: Float, val count: Int, val progress: Float, val title: Float, val lyricBottom: Float,
        val ring: Float, val play: Float, val hit: Float,
    )

    @Test
    fun shortNarrowTakesTheSectionFourValues() {
        val three = NP_THREE_NEXT_H
        val wide = NP_WIDE_ROW_H
        val rows = listOf(
            Sn(480f, 149.4f, 3, 304.91f, 344.41f, 383.21f, 427.26f, 64f, 64f),
            Sn(449f, 149.4f, 3, 281.3f, 320.8f, 359.6f, 403.65f, 64f, 64f),
            Sn(400f, 113.6f, 3, 232.3f, 271.8f, 310.6f, 354.65f, 64f, 64f),
            Sn(three, NP_TIMES_ROW, 3, three - 167.7f, three - 128.2f, three - 89.4f, three - 45.35f, 64f, 64f),
            Sn(three - 0.1f, NP_TIMES_ROW + 23.5f, 1, three - 144.2f, three - 104.7f, three - 89.5f, three - 45.45f, 64f, 64f),
            Sn(wide, NP_TIMES_ROW, 1, wide - 144.1f, wide - 104.6f, wide - 89.4f, wide - 45.35f, 64f, 64f),
            Sn(wide - 0.1f, wide - 228.6f, 1, wide - 109.9f, wide - 70.4f, wide - 55.2f, wide - 28.3f, 29.7f, 53.8f),
            Sn(320f, 91.5f, 1, 210.2f, 249.7f, 264.9f, 291.8f, 29.7f, 53.8f),
        )
        for (r in rows) {
            val ui = Ui(3f, 320f, r.h, Shape.SN)
            val n = "${r.h}"
            assertEquals(n, r.art, ui.npArt, 1e-3f)
            assertEquals(n, r.count, ui.npNextCount)
            assertEquals(n, r.progress, ui.npProgressY, 1e-3f)
            assertEquals(n, r.progress + 25.29f, ui.npSeekBottom, 1e-3f)
            assertEquals(n, r.title, ui.npTitleBaseline, 1e-3f)
            assertEquals(n, r.title + 15.2f, ui.npNextBaseline, 1e-3f)
            assertEquals(n, r.lyricBottom, ui.npLyricBottom, 1e-3f)
            assertEquals(n, 86f, ui.npLyricTop, 1e-3f)
            assertEquals(n, r.ring, ui.npRingY, 1e-3f)
            assertEquals(n, r.play, ui.npPlayRing, 1e-3f)
            assertEquals(n, r.hit, ui.npRowHit, 1e-3f)
            assertEquals(n, ui.npArtTop + ui.npArt, ui.npProgressY, 1e-3f)
            assertEquals(n, 14.3f, ui.npTextX, 1e-3f)
            assertFalse(n, ui.npMarkCorner)
            assertEquals(n, 0f, ui.homeMenuX, 1e-3f)
            assertEquals(n, 55f, ui.homePitch, 1e-3f)
            assertEquals(n, 320f * 31.9f / 240f, ui.npRingCenter(0), 1e-3f)
        }
        val tall = Ui(3f, 320f, 480f, Shape.SN)
        assertEquals(74f, tall.pivotTop, 1e-3f)
        assertEquals(106f, tall.pivotBottom, 1e-3f)
        assertEquals(128f, tall.contentTop, 1e-3f)
        assertEquals(125.81f, tall.npArtistBaseline, 1e-3f)
        assertEquals(150.21f, tall.npAlbumBaseline, 1e-3f)
        assertEquals(155.51f, tall.npArtTop, 1e-3f)
        assertEquals(110f, tall.detailNameBaseline, 1e-3f)
        assertEquals(150f, tall.detailRingTop, 1e-3f)
        assertEquals(200f, tall.detailLabelBaseline, 1e-3f)
        assertEquals(212f, tall.detailRowsTop, 1e-3f)
        assertEquals(155f, tall.albumArtTop, 1e-3f)
        assertEquals(283f, tall.albumRowsTop, 1e-3f)
        val mid = Ui(3f, 320f, 465f, Shape.SN)
        assertEquals(68.677f, mid.pivotTop, 0.05f)
        assertEquals(145.51f, mid.npArtTop, 1e-3f)
        assertEquals(268f, mid.albumRowsTop, 1e-3f)
        for ((h, top, bottom) in listOf(Triple(449f, 63f, 92.5f), Triple(400f, 63f, 92.5f), Triple(364.6f, 60.7875f, 89.624f), Triple(320f, 58f, 86f))) {
            val ui = Ui(3f, 320f, h, Shape.SN)
            val n = "$h"
            assertEquals(n, top, ui.pivotTop, 1e-3f)
            assertEquals(n, bottom, ui.pivotBottom, 1e-3f)
            assertEquals(n, 98f, ui.contentTop, 1e-3f)
            assertEquals(n, top + 36f, ui.detailNameBaseline, 1e-3f)
            assertEquals(n, top + 76f, ui.detailRingTop, 1e-3f)
            assertEquals(n, top + 126f, ui.detailLabelBaseline, 1e-3f)
            assertEquals(n, top + 138f, ui.detailRowsTop, 1e-3f)
            assertEquals(n, 86f, ui.albumArtistBaseline, 1e-3f)
            assertEquals(n, 110f, ui.albumTitleBaseline, 1e-3f)
            assertEquals(n, 124f, ui.albumArtTop, 1e-3f)
            assertEquals(n, 252f, ui.albumRowsTop, 1e-3f)
        }
    }

    @Test
    fun shortWideTakesTheSectionFourValues() {
        for (w in listOf(320f, 336.8f, 353.9f, 354.1f, 405.2f, 405.56f, 479.9f)) {
            val ui = Ui(3f, w, 320f, Shape.SW)
            val n = "$w"
            assertEquals(n, 58f, ui.pivotTop, 1e-3f)
            assertEquals(n, 86f, ui.pivotBottom, 1e-3f)
            assertEquals(n, 98f, ui.contentTop, 1e-3f)
            assertEquals(n, 126f, ui.npArt, 1e-3f)
            assertEquals(n, 72f, ui.npArtTop, 1e-3f)
            assertEquals(n, 174f, ui.npTextX, 1e-3f)
            assertEquals(n, 60f, ui.npArtistBaseline, 1e-3f)
            assertEquals(n, 84f, ui.npAlbumBaseline, 1e-3f)
            assertEquals(n, 116f, ui.npTitleBaseline, 1e-3f)
            assertEquals(n, 140f, ui.npNextBaseline, 1e-3f)
            assertEquals(n, 3, ui.npNextCount)
            assertEquals(n, 206f, ui.npProgressY, 1e-3f)
            assertEquals(n, 231.29f, ui.npSeekBottom, 1e-3f)
            assertEquals(n, 264f, ui.npRingY, 1e-3f)
            assertEquals(n, 64f, ui.npPlayRing, 1e-3f)
            assertEquals(n, 64f, ui.npRowHit, 1e-3f)
            assertEquals(n, w * 31.9f / 240f, ui.npRingCenter(0), 1e-3f)
            assertEquals(n, w * 119.9f / 240f, ui.npRingCenter(1), 1e-3f)
            assertEquals(n, w * 207.4f / 240f, ui.npRingCenter(2), 1e-3f)
            assertEquals(n, 60f, ui.npLyricTop, 1e-3f)
            assertEquals(n, 224f, ui.npLyricBottom, 1e-3f)
            assertTrue(n, ui.npMarkCorner)
            assertTrue(n, npMarkFits(ui.npArt, ui.npMarkCorner))
            assertTrue(n, npHeartFits(ui.npArt))
            assertEquals(n, 0f, ui.homeMenuX, 1e-3f)
            assertEquals(n, 55f, ui.homePitch, 1e-3f)
            assertEquals(n, 94f, ui.detailNameBaseline, 1e-3f)
            assertEquals(n, 134f, ui.detailRingTop, 1e-3f)
            assertEquals(n, 184f, ui.detailLabelBaseline, 1e-3f)
            assertEquals(n, w, ui.detailNameRight, 1e-3f)
            assertEquals(n, 0f, ui.detailListX, 1e-3f)
            assertEquals(n, 86f, ui.albumArtistBaseline, 1e-3f)
            assertEquals(n, 110f, ui.albumTitleBaseline, 1e-3f)
            assertEquals(n, 124f, ui.albumArtTop, 1e-3f)
            assertEquals(n, 252f, ui.albumRowsTop, 1e-3f)
            assertEquals(n, 0f, ui.albumRowsX, 1e-3f)
            assertEquals(n, 16f, ui.albumTextX, 1e-3f)
        }
        assertEquals(5, JumpLayout.of(Ui(3f, 354.38f, 320f, Shape.SW)).cols)
        assertEquals(6, JumpLayout.of(Ui(3f, 354.58f, 320f, Shape.SW)).cols)
    }

    @Test
    fun theHeaderScaleIsTheFrameOnP() {
        val p = Ui(1f, 272f, 480f, Shape.P)
        assertEquals(1.13333f, p.headerScale, 1e-4f)
        assertEquals(1.17204f, Ui(1f, 320f, 465f, Shape.SN).headerScale, 1e-4f)
        assertEquals(1f, Ui.of(1079f, 2372f).headerScale, 1e-4f)
        assertEquals(1f, Ui(1f, 320f, 449f, Shape.SN).headerScale, 1e-4f)
        val sw = Ui(1f, 480f, 320f, Shape.SW)
        assertEquals(1f, sw.headerScale, 1e-4f)
        assertEquals(1f, Ui(1f, 640f, 272f, Shape.L).headerScale, 1e-4f)
        assertEquals(58.933f, p.headerBaseline, 1e-3f)
        assertEquals(52f, sw.headerBaseline, 1e-3f)
    }

    @Test
    fun theShortBandAndAlbumDetailBlendOnTheAlbumArtTop() {
        val sn = Ui(1f, 320f, 460f, Shape.SN)
        assertEquals(66.90f, sn.pivotTop, 1e-2f)
        assertEquals(97.29f, sn.pivotBottom, 1e-2f)
        assertEquals(108.65f, sn.contentTop, 1e-2f)
        assertEquals(135.0f, sn.albumArtTop, 1e-2f)
        assertEquals(1.11828f, sn.headerScale, 1e-4f)
        assertEquals(124f, Ui(1f, 361.6f, 320f, Shape.SW).albumArtTop, 1e-3f)
    }
}
