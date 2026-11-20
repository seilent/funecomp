package net.seilent.funecomp

import net.seilent.funecomp.ui.Shape
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.volExitY
import net.seilent.funecomp.ui.volLabelY
import net.seilent.funecomp.ui.volMinusY
import net.seilent.funecomp.ui.volNumberY
import net.seilent.funecomp.ui.volPlusY
import net.seilent.funecomp.ui.volRingY
import net.seilent.funecomp.ui.volTextY
import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeGettersTest {
    private fun Ui.ys() = listOf(volPlusY, volNumberY, volRingY, volMinusY, volLabelY, volExitY, volTextY)

    private val v1 = listOf(56.5f, 64.6f, 159.4f, 263.6f, 271.2f, 6.6f, 290.8f)

    @Test
    fun everyYIsTheV1TokenAtTheV1CanvasHeight() {
        for (ui in listOf(Ui(3f, 320f, 320f, Shape.SN), Ui(3f, 361.6f, 320f, Shape.SW))) {
            ui.ys().zip(v1).forEachIndexed { i, (got, want) -> assertEquals("${ui.shape} $i", want, got, 1e-3f) }
        }
    }

    @Test
    fun everyYIsTheBoardFittedToTheCanvasHeightOnEveryShape() {
        val fitted = mapOf(
            635f to listOf(112.068f, 128.29f, 316.26f, 523.131f, 538.162f, 13.097f, 582.025f),
            480f to listOf(84.712f, 96.975f, 239.062f, 395.437f, 406.8f, 9.9f, 440.2f),
            341f to listOf(60.201f, 68.853f, 169.847f, 280.899f, 288.997f, 7.02f, 310.802f),
            272f to listOf(48.04f, 54.88f, 135.52f, 224.06f, 230.52f, 5.64f, 245.08f),
        )
        for (ui in listOf(Ui(3f, 272f, 635f, Shape.P), Ui(3f, 320f, 480f, Shape.SN), Ui(3f, 320f, 341f, Shape.SN), Ui(3f, 635f, 272f, Shape.L))) {
            ui.ys().zip(fitted.getValue(ui.h)).forEachIndexed { i, (got, want) -> assertEquals("${ui.shape} ${ui.h} $i", want, got, 2e-3f) }
        }
    }

    @Test
    fun portraitMeetsShortNarrowAtTwoToThree() {
        val p = Ui.of(2400f, 3600f)
        val sn = Ui.of(2400f, 3599f)
        assertEquals(Shape.P, p.shape)
        assertEquals(Shape.SN, sn.shape)
        p.ys().zip(sn.ys()).forEachIndexed { i, (a, b) -> assertEquals("$i", a, b, 0.2f) }
    }
}
