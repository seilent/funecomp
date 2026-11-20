package net.seilent.funecomp

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.VolumeTilt
import net.seilent.funecomp.ui.platePose
import net.seilent.funecomp.ui.tiltMatrix
import net.seilent.funekit.gen.Tok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeTiltPoseTest {
    private val full = Math.toRadians(Tok.vol_tilt.toDouble()).toFloat()

    @Test
    fun thePoseIsTheTiltTimesTheTouchOverTheReach() {
        val p = platePose(44f, -88f, 88f, 14f)
        assertEquals(-0.12217305f, p.ry, 1e-6f)
        assertEquals(-0.2443461f, p.rx, 1e-6f)
        val corner = platePose(-176f, -176f, 88f, 14f)
        assertEquals(-0.2443461f, corner.rx, 1e-6f)
        assertEquals(0.2443461f, corner.ry, 1e-6f)
        val centre = platePose(0f, 0f, 88f, 14f)
        assertEquals(0f, centre.rx, 0f)
        assertEquals(0f, centre.ry, 0f)
        val edge = platePose(176f, 0f, 88f, 14f)
        assertEquals(0f, edge.rx, 0f)
        assertEquals(-0.2443461f, edge.ry, 1e-6f)
        val tokens = platePose(Tok.vol_tiltReach / 2, -Tok.vol_tiltReach)
        assertEquals(-full / 2, tokens.ry, 1e-6f)
        assertEquals(-full, tokens.rx, 1e-6f)
    }

    @Test
    fun theMatrixTurnsThePlaneAboutTheCentreSeenFromTheEyeWithNoDepth() {
        val plate = Rect(0f, 0f, 1080f, 2400f)
        val eye = Tok.motion_volumeTiltEye * plate.width
        val u = Ui.of(plate.width, plate.height).u
        for (touch in listOf(Offset(100f, 300f), Offset(980f, 2200f), Offset(540f, 400f), Offset(200f, 1200f))) {
            val pose = platePose((touch.x - plate.center.x) / u, (touch.y - plate.center.y) / u)
            val h = tiltMatrix(pose, 1f, plate.center.x, plate.center.y, eye)
            for (p in listOf(Offset(0f, 0f), Offset(1080f, 0f), Offset(0f, 2400f), Offset(1080f, 2400f), plate.center)) {
                val w = h[6] * p.x + h[7] * p.y + h[8]
                val got = Offset((h[0] * p.x + h[1] * p.y + h[2]) / w, (h[3] * p.x + h[4] * p.y + h[5]) / w)
                val want = tiltedPoint(p, touch, plate)
                assertEquals("$touch $p x", want.x, got.x, 0.5f)
                assertEquals("$touch $p y", want.y, got.y, 0.5f)
            }
        }
    }

    @Test
    fun theTiltHoldsAfterTheUpThenReturnsLinear() {
        val t = VolumeTilt()
        assertEquals(0f, t.k(0L), 0f)
        t.down(-50f, -20f)
        assertEquals(1f, t.k(1_000L), 0f)
        t.move(30f, Tok.vol_tiltReach / 2)
        assertEquals(full / 2, t.pose.rx, 1e-6f)
        t.up(2_000L)
        val hold = Tok.motion_volumeTiltHold.toLong()
        val back = Tok.motion_volumeTiltReturn.toLong()
        assertEquals(1f, t.k(2_000L + hold), 0f)
        assertEquals(0.5f, t.k(2_000L + hold + back / 2), 1e-3f)
        assertEquals(0f, t.k(2_000L + hold + back), 0f)
        assertTrue(t.moving(2_000L + hold + back - 1))
        assertFalse(t.moving(2_000L + hold + back))
        t.move(80f, 80f)
        assertEquals("a move after the up keeps the pose", full / 2, t.pose.rx, 1e-6f)
    }
}
