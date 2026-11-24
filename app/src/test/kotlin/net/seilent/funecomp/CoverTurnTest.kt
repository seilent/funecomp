package net.seilent.funecomp

import android.graphics.Matrix
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Fits
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.Insets
import net.seilent.funekit.Surface
import net.seilent.funekit.Window
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.np.NpLayout
import net.seilent.funekit.scale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w474dp-h420dp-420dpi")
class CoverTurnTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private lateinit var c: SimControl
    private lateinit var view: View

    @After
    fun tearDown() {
        Links.npShown.value = false
    }

    private fun start(pages: List<Page>) {
        c = SimControl("v1", now = { SystemClock.elapsedRealtime() })
        shell = Shell(Nav(pages))
        shell.music.np.workContext = Dispatchers.Unconfined
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            view = LocalView.current
            Box(Modifier.requiredSize(COVER_W.dp, COVER_H.dp).testTag("frame")) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    private fun fits(): Fits = checkNotNull(shell.sides?.fits)

    private fun host() = checkNotNull(shell.host)

    private fun npOnTop() = (shell.nav.pages.top?.let(host()::isNp) == true)

    private fun kitLeft(): Int {
        val p = fits().page.scale
        val none = Insets(0, 0, 0, 0)
        return scale(Window(p.widthPx, p.heightPx, 0, none, none, none, none, none), net.seilent.funekit.Nav.None, Surface.NowPlaying, false).left
    }

    private fun capture(): BufferedImage = rule.onNodeWithTag("frame").pixels().also { System.gc() }

    private fun luma(img: BufferedImage, x: Int, y: Int) = img.getRGB(x, y).let { maxOf(it shr 16 and 0xff, it shr 8 and 0xff, it and 0xff) }

    private fun litFrom(img: BufferedImage, x0: Int): Int {
        var n = 0
        for (y in 0 until img.height step ROW_STEP) for (x in x0 until img.width) if (luma(img, x, y) > DARK) n++
        return n
    }

    private fun litBefore(img: BufferedImage, x1: Int): Int {
        var n = 0
        for (y in 0 until img.height step ROW_STEP) for (x in 0 until minOf(x1, img.width)) if (luma(img, x, y) > DARK) n++
        return n
    }

    private fun rows(img: BufferedImage): Array<IntArray> = Array((img.height + ROW_STEP - 1) / ROW_STEP) { r -> IntArray(img.width) { x -> luma(img, x, r * ROW_STEP) } }

    private fun litColumns(r: Array<IntArray>, width: Int) = BooleanArray(width) { x -> r.any { (it[x] > DARK) } }

    private fun shift(moved: BufferedImage, rest: BufferedImage, reach: Int): Int {
        val a = rows(moved)
        val b = rows(rest)
        val litA = litColumns(a, moved.width)
        val litB = litColumns(b, rest.width)
        var best = 0
        var least = Double.MAX_VALUE
        for (i in 0..(2 * reach)) {
            val dx = if (i % 2 == 0) i / 2 else -(i + 1) / 2
            var cost = 0L
            var n = 0L
            for (x in maxOf(0, -dx) until minOf(rest.width, moved.width - dx)) {
                if ((!litA[x + dx]) && (!litB[x])) continue
                for (r in a.indices) {
                    cost += abs(a[r][x + dx] - b[r][x])
                    n++
                }
            }
            if (n == 0L) continue
            val mean = cost.toDouble() / n
            if (mean < least) {
                least = mean
                best = dx
            }
        }
        return best
    }

    private fun turnFrames(): Pair<BufferedImage, BufferedImage> {
        val first = capture()
        var last = first
        for (i in 0 until TURN_FRAMES) {
            if (!shell.nav.pages.moving) break
            frame()
            if (shell.nav.pages.moving) last = capture()
        }
        return first to last
    }

    private fun drawn(name: String, img: BufferedImage) = assertTrue("premise: $name draws", (litBefore(img, img.width) > LIT_MIN))

    private fun sameX(name: String, moved: BufferedImage, rest: BufferedImage, reach: Int) {
        drawn(name, moved)
        drawn(name, rest)
        val dx = shift(moved, rest, reach + SLACK)
        assertTrue("$name is $dx px off its rest x", (abs(dx) < reach / 2))
    }

    private fun carry(x: Float, y: Float): Matrix? {
        val m = checkNotNull(shell.nav.gate.carry) { "premise: the frame sets the carry" }
        return m(x, y)
    }

    private fun shift(m: Matrix?): Float? {
        if (m == null) return null
        val v = FloatArray(9)
        m.getValues(v)
        return hypot(v[Matrix.MTRANS_X], v[Matrix.MTRANS_Y])
    }

    private fun touch(action: Int, down: Long, at: Offset) {
        val ev = MotionEvent.obtain(down, rule.mainClock.currentTime, action, at.x, at.y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            rule.runOnIdle { shell.nav.gate.touch(ev) { e -> view.dispatchTouchEvent(e) } }
        } finally {
            ev.recycle()
        }
    }

    @Test
    fun aTurnFromTheWideHubIntoNowPlayingAndBackCarriesFromTheHubsLeftEdge() {
        start(listOf(Page.Home, Page.Music))
        val f = fits()
        assertEquals("premise: the hub takes the window", 0, f.page.scale.left)
        assertTrue("premise: now playing keeps the column", (f.np.scale.widthPx < f.page.scale.widthPx))
        val y = f.page.scale.heightPx / 2f
        val w = f.page.scale.widthPx.toFloat()
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { host().openNowPlaying() })
        val open = firstTurn(shell) { frame() }
        assertEquals("the hub opens now playing by T7", MoveKind.T7, open?.kind)
        assertNull("a turn into now playing carries no touch", carry(0f, y))
        settle(2000)
        assertTrue("premise: the kit now playing is on top", npOnTop())
        rule.runOnIdle { shell.nav.pop() }
        val back = firstTurn(shell) { frame() }
        assertEquals("now playing goes back to the hub by T8", MoveKind.T8, back?.kind)
        var turning = false
        for (i in 0 until TURN_FRAMES) {
            if (!shell.nav.pages.moving) break
            val far = listOf(w / 4, w / 2, w * 3 / 4).mapNotNull { shift(carry(it, y)) }.maxOrNull() ?: 0f
            if (far > 1f) {
                turning = true
                val hinge = shift(carry(0f, y))
                assertNotNull("frame $i: the window's left edge carries", hinge)
                assertEquals("frame $i: the hub turns on the window's left edge", 0f, checkNotNull(hinge), 0.5f)
            }
            frame()
        }
        assertTrue("premise: the hub under now playing turns", turning)
        settle(1000)
        assertEquals(listOf(Page.Home, Page.Music), shell.nav.stack.toList())
    }

    @Test
    fun nowPlayingAndItsPlateShareTheColumnAtTheWindowsLeftEdge() {
        start(listOf(Page.Home))
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { host().openNowPlaying() })
        settle(2000)
        assertTrue("premise: the kit now playing is on top", npOnTop())
        val np = fits().np.scale
        assertTrue("premise: the column is narrower than the window", (np.widthPx < fits().page.scale.widthPx))
        val before = capture()
        assertTrue("now playing draws in its column", (litBefore(before, np.widthPx) > LIT_MIN))
        assertEquals("now playing draws nothing right of its column at the window's left edge", 0, litFrom(before, np.widthPx))
        checkNotNull(shell.volumeKey)(1)
        settle(PLATE_LIT)
        assertTrue("premise: the plate is on the stack", shell.plate())
        val after = capture()
        assertEquals("the plate draws nothing right of the same column", 0, litFrom(after, np.widthPx))
        val cx = (Tok.canvasW / 2 * np.ppu).toInt()
        val cy = (shell.hud.board.vol_plusY * np.ppu).toInt()
        val half = (Tok.vol_plus / 2 * np.ppu).toInt()
        var rise = 0
        for (y in cy - half until cy + half) for (x in cx - half until cx + half) if (luma(after, x, y) - luma(before, x, y) > RISE) rise++
        assertTrue("the plate's plus sits over the column's centre counted from the window's left edge", (rise > 0))
    }

    @Test
    fun aTurnIntoNowPlayingAndBackStartsAndLandsWhereEachSurfaceRests() {
        start(listOf(Page.Home))
        val reach = kitLeft()
        assertTrue("premise: the kit centres its column", (reach > 0))
        val home = capture()
        rule.onNodeWithTag("home.now playing").performClick()
        val open = firstTurn(shell) { frame() }
        assertEquals("premise: the row opens now playing by T7", MoveKind.T7, open?.kind)
        val (openFirst, openLast) = turnFrames()
        settle(1000)
        assertTrue("premise: the kit now playing is on top", npOnTop())
        val np = capture()
        sameX("home at T7's first frame", openFirst, home, reach)
        sameX("now playing at T7's last frame", openLast, np, reach)
        rule.runOnIdle { shell.nav.pop() }
        val back = firstTurn(shell) { frame() }
        assertEquals("premise: back closes now playing by T8", MoveKind.T8, back?.kind)
        val (backFirst, backLast) = turnFrames()
        settle(1000)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
        val homeAgain = capture()
        sameX("now playing at T8's first frame", backFirst, np, reach)
        sameX("home at T8's last frame", backLast, homeAgain, reach)
    }

    @Test
    fun aTapCarriedThroughAT7LandsOnTheNowPlayingRingUnderIt() {
        start(listOf(Page.Home, Page.Music))
        val g = NpLayout(fits().np.scale)
        val origin = rule.onNodeWithTag("frame").fetchSemanticsNode().positionInRoot
        val at = Offset(origin.x + g.ringCx(1), origin.y + g.ringCy)
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { host().openNowPlaying() })
        val open = firstTurn(shell) { frame() }
        assertEquals("premise: the hub opens now playing by T7", MoveKind.T7, open?.kind)
        assertTrue("premise: the turn runs", shell.nav.pages.moving)
        assertTrue("premise: nothing sent yet", ("TRANSPORT" !in c.sent))
        assertEquals("premise: repeat is off", Enums.Repeat.off, c.device.playback.state.repeat ?: Enums.Repeat.off)
        val down = rule.mainClock.currentTime
        touch(MotionEvent.ACTION_DOWN, down, at)
        for (i in 0 until TURN_FRAMES) {
            if (!shell.nav.pages.moving) break
            frame()
        }
        assertTrue("premise: the carried down lands the turn", npOnTop())
        frame()
        touch(MotionEvent.ACTION_UP, down, at)
        settle(500)
        assertEquals("the carried tap lands on the repeat ring counted from the window's left edge", Enums.Repeat.all, c.device.playback.state.repeat)
    }

    private companion object {
        const val TURN_FRAMES = 120
        const val ROW_STEP = 8
        const val DARK = 24
        const val LIT_MIN = 200
        const val SLACK = 16
        const val PLATE_LIT = 400L
        const val RISE = 100
    }
}
