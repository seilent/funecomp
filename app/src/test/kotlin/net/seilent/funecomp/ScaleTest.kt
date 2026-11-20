package net.seilent.funecomp

import net.seilent.funecomp.ui.Bleed
import net.seilent.funecomp.ui.Fits
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Shape
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.of
import net.seilent.funecomp.ui.volume
import net.seilent.funekit.Dpi
import net.seilent.funekit.Insets
import net.seilent.funekit.Nav
import net.seilent.funekit.Scale
import net.seilent.funekit.Surface
import net.seilent.funekit.Window
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.gen.TokBoard
import net.seilent.funekit.scale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

private val MOVED = setOf("left", "widthPx", "w", "fit")

private val TOKENS = TokBoard.Board::class.java.declaredMethods.filter { Modifier.isAbstract(it.modifiers) && (it.parameterCount == 0) }

private fun tokens(b: TokBoard.Board) = TOKENS.associate { it.name to it.invoke(b) }

class ScaleTest {
    private val floorPerU = TokBoard.r1.minTextPx / TokBoard.r1.u

    private val none = Insets(0, 0, 0, 0)

    private val panel = Dpi(403.411f, 403.411f, 440, 1080, 2520, 1, 1080, 2520)

    private fun kit(surface: Surface, dpi: Dpi? = null) = scale(Window(1244, 1101, 0, none, none, none, none, none, dpi), Nav.None, surface, false)

    private fun keepsTheKitFields(name: String, kit: Scale, s: Scale) {
        assertNull("$name fit", s.fit)
        assertEquals("$name w", s.widthPx / s.ppu, s.w, 1e-4f)
        val fields = Scale::class.java.declaredFields.filter { (!Modifier.isStatic(it.modifiers)) && (it.name !in MOVED) }
        assertTrue("premise: statusBar and coast are among the kept fields", listOf("statusBar", "coast").all { n -> fields.any { (it.name == n) } })
        assertTrue("premise: minTextPx is among the board's tokens", TOKENS.any { (it.name == "getMinTextPx") })
        for (f in fields) {
            f.isAccessible = true
            val want = f.get(kit)
            val got = f.get(s)
            if (want is TokBoard.Board) {
                assertEquals("$name keeps the kit's ${f.name} class", want.javaClass, got?.javaClass)
                assertEquals("$name keeps the kit's ${f.name}", tokens(want), (got as? TokBoard.Board)?.let(::tokens))
            } else {
                assertEquals("$name keeps the kit's ${f.name}", want, got)
            }
        }
    }

    @Test
    fun cover474x419IsShortWideAtTheV1Height() {
        val ui = Ui.of(1244f, 1101f)
        assertEquals(1101f / TokBoard.v1.canvasH, ui.u, 1e-4f)
        assertEquals(361.56f, ui.w, 0.01f)
        assertEquals(TokBoard.v1.canvasH, ui.h, 0.01f)
        assertEquals(Shape.SW, ui.shape)
        assertEquals(TokBoard.v1.type_npViewNext_size, ui.board.type_npViewNext_size)
        assertEquals(TokBoard.v1.tileCaptionBand, ui.board.tileCaptionBand)
        assertEquals(floorPerU * ui.u, ui.board.minTextPx, 1e-3f)
        assertEquals(1048f / TokBoard.v1.canvasH, Ui.of(948f, 1048f).u, 1e-4f)
    }

    @Test
    fun theCoverHomeAndPagesTakeTheWholeWindowOnTheKitScale() {
        val fits = Fits(1244, 1101, null)
        for ((f, surface) in listOf(fits.home to Surface.Home, fits.page to Surface.Page)) {
            val kit = kit(surface)
            assertEquals("premise: the kit holds $surface to the v1 column", 826, kit.widthPx)
            assertEquals("$surface", 0, f.scale.left)
            assertEquals("$surface", 1244, f.scale.widthPx)
            assertEquals("$surface", 361.56f, f.scale.w, 0.01f)
            assertEquals("$surface", Shape.SW, f.ui.shape)
            assertEquals("$surface", 361.56f, f.ui.w, 0.01f)
            assertEquals("$surface", Bleed(3, 5, 7, 9), f.bleed(Bleed(3, 5, 7, 9)))
            keepsTheKitFields("$surface", kit, f.scale)
        }
        val phone = Fits(1244, 1101, panel)
        for ((f, surface) in listOf(phone.home to Surface.Home, phone.page to Surface.Page)) {
            val kit = kit(surface, panel)
            assertTrue("premise: the kit coasts on a phone panel", kit.coast)
            keepsTheKitFields("$surface", kit, f.scale)
        }
    }

    @Test
    fun theCoverNowPlayingKeepsTheKitColumnAtTheLeftEdge() {
        val np = Fits(1244, 1101, null).np
        val kit = kit(Surface.NowPlaying)
        assertEquals("premise: the kit centres the column", 209, kit.left)
        assertEquals(826, np.scale.widthPx)
        assertEquals(0, np.scale.left)
        assertEquals(Tok.canvasW, np.ui.w, 0.1f)
        assertEquals(Shape.SN, np.ui.shape)
        assertEquals(Bleed(3, 5, 1244 - 826 + 7, 9), np.bleed(Bleed(3, 5, 7, 9)))
        keepsTheKitFields("NowPlaying", kit, np.scale)
        val phoneKit = kit(Surface.NowPlaying, panel)
        assertTrue("premise: the kit coasts on a phone panel", phoneKit.coast)
        keepsTheKitFields("NowPlaying", phoneKit, Fits(1244, 1101, panel).np.scale)
    }

    @Test
    fun aTallPhoneIsTheFitBaseWithTheTallBoardValues() {
        val ui = Ui.of(1080f, 2340f)
        assertEquals(1080f / Tok.canvasW, ui.u, 1e-4f)
        assertEquals(Tok.canvasW, ui.w, 0.01f)
        assertEquals(2340f / ui.u, ui.h, 0.01f)
        assertEquals(Shape.P, ui.shape)
        assertEquals(TokBoard.a105.type_npViewNext_size, ui.board.type_npViewNext_size)
        assertEquals(TokBoard.a105.tileCaptionBand, ui.board.tileCaptionBand)
        assertEquals(36f, ui.fontPx(1f), 0f)
    }

    @Test
    fun theDapCanvasKeepsTheV1TextFloor() {
        val ui = Ui(1f, Tok.canvasW, TokBoard.v1.canvasH, Shape.SN)
        assertEquals(TokBoard.v1.minTextPx, ui.board.minTextPx, 0f)
    }

    @Test
    fun aLandscapeWindowIsWholeForHomeAndPagesWhereNowPlayingKeepsTheColumnAtTheLeftEdge() {
        val fits = Fits(2400, 1080, null)
        for (f in listOf(fits.home, fits.page, fits.np)) assertEquals(1080f / TokBoard.v1.canvasH, f.ui.u, 1e-4f)
        for (f in listOf(fits.home, fits.page)) {
            assertEquals(2400, f.scale.widthPx)
            assertEquals(0, f.scale.left)
            assertEquals(Shape.L, f.ui.shape)
            assertEquals(Bleed(3, 5, 7, 9), f.bleed(Bleed(3, 5, 7, 9)))
        }
        assertEquals(810, fits.np.scale.widthPx)
        assertEquals(0, fits.np.scale.left)
        assertEquals(Bleed(3, 5, 2400 - 810 + 7, 9), fits.np.bleed(Bleed(3, 5, 7, 9)))
    }

    @Test
    fun aPagesSurfaceTakesThePhysicalSizeWhereHomeAndNowPlayingKeepTheFit() {
        val ppi = 403.411f
        val fits = Fits(1080, 2520, Dpi(ppi, ppi, 440, 1080, 2520, 1, 1080, 2520))
        val physical = TokBoard.a105.u * ppi / 407.94f
        assertEquals(physical, fits.page.ui.u, 1e-3f)
        assertEquals(1080f / physical, fits.page.ui.w, 0.05f)
        assertEquals(1080f / Tok.canvasW, fits.home.ui.u, 1e-4f)
        assertEquals(1080f / Tok.canvasW, fits.np.ui.u, 1e-4f)
        assertEquals(0, fits.page.scale.left)
        assertEquals(0, fits.home.scale.left)
        assertEquals("the physical page keeps the fit's touch size", 1080f / Tok.canvasW, fits.page.scale.touchPpu, 1e-4f)
    }

    @Test
    fun homeAndNowPlayingTakeTheirSurfacesAndEveryOtherPageThePageSurface() {
        val fits = Fits(1080, 2520, null)
        assertSame(fits.home, fits.of(Page.Home))
        assertSame(fits.np, fits.of(Page.NowPlaying))
        for (p in listOf(Page.Music, Page.Queue, Page.Settings, Page.Connection)) assertSame("$p", fits.page, fits.of(p))
    }

    @Test
    fun theVolumeOverlayTakesTheNowPlayingSurface() {
        val ppi = 403.411f
        val fits = Fits(1080, 2520, Dpi(ppi, ppi, 440, 1080, 2520, 1, 1080, 2520))
        assertSame(fits.np, fits.volume)
        assertEquals(1080f / Tok.canvasW, fits.volume.ui.u, 1e-4f)
    }
}
