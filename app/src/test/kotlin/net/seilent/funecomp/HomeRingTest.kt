package net.seilent.funecomp

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.homeItems
import net.seilent.funecomp.ui.homePitch
import net.seilent.funecomp.ui.homeSlotTop
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.MoveKind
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
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h1000dp-420dpi")
class HomeRingTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var sim: SimControl

    private fun start(lib: Library = Library.synthetic(), ms: Long = 1000, off: Boolean = false): Shell {
        val c = SimControl("ap80", lib).also { sim = it }
        if (off) c.set("accentOff", "on")
        val shell = Shell(Nav(listOf(Page.Home)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "AP80", everLive = true), c, shell) }
        }
        settle(ms)
        return shell
    }

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun ui(): Ui {
        val size = rule.onNodeWithTag("home").fetchSemanticsNode().size
        return Ui.of(size.width.toFloat(), size.height.toFloat())
    }

    private fun tapHome(x: Float, y: Float) {
        val ui = ui()
        rule.onNodeWithTag("home").performTouchInput { click(Offset(ui.px(x), ui.px(y))) }
        settle(1000)
    }

    private fun slotCenter(index: Int) = ui().let { it.homeSlotTop(index) + it.homePitch / 2 }

    private fun shot(): Bitmap {
        val view = rule.activity.window.decorView
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }.also { System.gc() }
    }

    private fun brightest(r: Rect): Int {
        val b = shot()
        var max = 0
        for (y in r.top.toInt() until r.bottom.toInt()) for (x in r.left.toInt() until r.right.toInt()) max = maxOf(max, (b.getPixel(x, y) shr 16) and 0xff)
        return max
    }

    private fun ringBrightness() = brightest(rule.onNodeWithTag("home.ring").fetchSemanticsNode().boundsInWindow)

    private fun glyphBrightness(): Int {
        val c = rule.onNodeWithTag("home.ring.glyph").fetchSemanticsNode().boundsInWindow.center
        val d = ui().px(4f)
        return brightest(Rect(c.x - d, c.y - d, c.x + d, c.y + d))
    }

    private fun alphas() = homeItems(sim.device, LinkView(Phase.LIVE, "AP80", everLive = true)).map { it.name }.associateWith { name ->
        val n = rule.onAllNodes(hasAnyAncestor(hasTestTag("home.$name")) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().single { it.config[SemanticsProperties.Text].joinToString("") == name }
        val out = ArrayList<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        out.single().layoutInput.style.color.alpha
    }

    private fun ringWidth() = rule.onNodeWithTag("home.ring.ring").fetchSemanticsNode().boundsInWindow.width

    private fun bars() = rule.onAllNodes(hasTestTag("bar") and hasAnyAncestor(hasTestTag("home")), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun homeDrawsNoBar() {
        val shell = start()
        assertEquals(0, bars())
        sim.holdReply = true
        rule.onNodeWithTag("home.ring").performClick()
        settle(1000)
        assertEquals(0, bars())
        tapHome(100f, slotCenter(4))
        assertEquals(listOf(Page.Home, Page.Online()), shell.nav.stack.toList())
        shell.nav.pop()
        settle(1000)
        assertEquals(0, bars())
    }

    @Test
    fun aRingTapShufflesTheLibraryAndOpensNowPlaying() {
        val shell = start()
        rule.onNodeWithTag("home.ring").performClick()
        settle(2000)
        assertEquals(listOf(Enums.ActionCmd.shuffleLibrary to null), sim.actions)
        assertEquals(KIT_NP, shell.nav.stack.toList())
        val s = sim.device.playback.state
        assertEquals(sim.sim.lib.tracks.size.toLong(), s.slots)
        assertEquals(true, s.shuffle)
        assertEquals(true, s.playing)
    }

    @Test
    fun aRingShuffleFromAnIdleUnitOpensTheKitNowPlayingOnTheNewTrack() {
        val shell = start()
        sim.queueOp(Enums.QueueCmd.clear)
        settle(1000)
        assertNull("premise: the unit holds no track", sim.device.playback.state.track)
        assertNull("premise: the kit now playing shows no track", shell.music.np.shown.track)
        rule.onNodeWithTag("home.ring").performClick()
        settle(2000)
        assertEquals("the shuffle opens now playing once it shows the new track", KIT_NP, shell.nav.stack.toList())
        val track = sim.device.playback.state.library
        assertNotNull("premise: the shuffle plays a track", track)
        assertEquals(track, shell.music.np.shown.track)
    }

    @Test
    fun aRingShuffleOnAPlayingUnitDrawsTheKitNowPlayingOnTheNewTrack() {
        val shell = start()
        sim.action(Enums.ActionCmd.shuffleLibrary)
        settle(1000)
        val first = sim.device.playback.state.library
        assertNotNull("premise: the seeded shuffle starts on a track", first)
        val old = sim.sim.lib.tracks.first { it.id != first }.id
        sim.play(null, null, 0, false, listOf(old))
        sim.transport(Enums.TransportCmd.play)
        settle(1000)
        assertEquals("premise: the unit plays a track other than the seeded first", old, sim.device.playback.state.library)
        assertEquals("premise: the kit now playing shows it", old, shell.music.np.shown.track)
        sim.holdQueue = true
        rule.onNodeWithTag("home.ring").performClick()
        var drawn: Long? = null
        var held = 0
        var left = SETTLE_FRAMES
        while (((drawn == null) || (held < HELD_FRAMES)) && (left-- > 0)) {
            frame()
            if (sim.parkedNames.isNotEmpty() && (++held == HELD_FRAMES)) {
                sim.holdQueue = false
                rule.runOnIdle { sim.answer() }
            }
            val t = shell.nav.pages.turn
            if ((drawn == null) && (t?.kind == MoveKind.T7) && !shell.nav.pages.armed) drawn = shell.music.np.shown.track
        }
        assertTrue("premise: the queue read after the landing was held $HELD_FRAMES frames", (held >= HELD_FRAMES))
        val now = sim.device.playback.state.library
        assertEquals("premise: the ring's shuffle starts on the seeded first", first, now)
        assertEquals("the kit now playing first draws on the new track", now, drawn)
        settle(2000)
        assertEquals(KIT_NP, shell.nav.stack.toList())
    }

    private fun lit(p: Int) = (p shr 16 and 0xff) > (Tok.alpha_mid * 255 / 2).toInt()

    private fun over(alpha: Float) = alpha * 255 + (1 - alpha) * (Tok.color_bg shr 16 and 0xFF).toFloat()

    @Test
    fun theRingIsTheDeviceRing() {
        start(off = true)
        sim.queueOp(Enums.QueueCmd.clear)
        settle(1000)
        val ui = ui()
        val u = ui.u
        val o = rule.onNodeWithTag("home").fetchSemanticsNode().boundsInWindow
        val b = shot()
        val row = (o.top + ui.px(146.6f)).roundToInt()
        val xs = (o.left.roundToInt() until (o.left + ui.px(50f)).roundToInt()).filter { lit(b.getPixel(it, row)) }
        val left = xs.first()
        val right = xs.last() + 1
        val stroke = generateSequence(left) { it + 1 }.takeWhile { lit(b.getPixel(it, row)) }.count()
        assertEquals(35f, (right - left) / u, 0.5f)
        assertEquals(4f, stroke / u, 0.5f)
        assertEquals(25.7f, ((left + right) / 2f - o.left) / u, 0.5f)
        val column = ((left + right) / 2f).roundToInt()
        val ys = ((o.top + ui.px(112f)).roundToInt() until (o.top + ui.px(172f)).roundToInt()).filter { lit(b.getPixel(column, it)) }
        assertEquals(35f, (ys.last() + 1 - ys.first()) / u, 0.5f)
        assertEquals(146.6f, ((ys.first() + ys.last() + 1) / 2f - o.top) / u, 0.5f)
    }

    private fun red(at: Offset) = shot().getPixel(at.x.roundToInt(), at.y.roundToInt()) shr 16 and 0xff

    @Test
    fun aHeldRingDrawsLit() {
        val shell = start()
        sim.queueOp(Enums.QueueCmd.clear)
        settle(1000)
        assertEquals(over(Tok.alpha_mid), ringBrightness().toFloat(), 3f)
        val u = ui().u
        val rest = alphas()
        val width = ringWidth()
        val box = rule.onNodeWithTag("home.ring.ring").fetchSemanticsNode().boundsInWindow
        val inside = Offset(box.center.x, box.center.y - (box.height / 2 - Tok.homeRingStroke * u) + DISC_IN * u)
        val outside = Offset(box.center.x, box.top - HALO_OUT * u)
        val inBase = red(inside)
        val outBase = red(outside)
        val ring = rule.onNodeWithTag("home.ring")
        ring.performTouchInput { down(center) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(255f, ringBrightness().toFloat(), 3f)
        assertEquals(255f, glyphBrightness().toFloat(), 3f)
        assertEquals(rest.keys, alphas().keys)
        alphas().forEach { (k, v) -> assertEquals(k, rest.getValue(k), v, 0.005f) }
        rule.mainClock.advanceTimeBy(150)
        alphas().forEach { (k, v) -> assertEquals("$k at +150", rest.getValue(k), v, 0.005f) }
        assertEquals("the disc inside the ring", Tok.vol_discAlpha, (red(inside) - inBase).toFloat() / (255 - inBase), 0.06f)
        assertTrue("the halo outside the ring: $outBase", red(outside) > outBase + 10)
        ring.performTouchInput { up() }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(255f, ringBrightness().toFloat(), 3f)
        assertEquals(rest.getValue("music"), alphas().getValue("music"))
        assertEquals("no disc after the up", inBase.toFloat(), red(inside).toFloat(), 3f)
        assertEquals(listOf(Enums.ActionCmd.shuffleLibrary to null), sim.actions)
        assertEquals(1f, ringWidth() / width, 0.002f)
        settle(2000)
        assertEquals(KIT_NP, shell.nav.stack.toList())
        shell.nav.pop()
        settle(1000)
        sim.queueOp(Enums.QueueCmd.clear)
        settle(1000)
        val slop = ui().px(Tok.touchSlop)
        ring.performTouchInput { down(center) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(255f, ringBrightness().toFloat(), 3f)
        ring.performTouchInput { moveBy(Offset(slop * 2, 0f)) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals("music back at the slop", rest.getValue("music"), alphas().getValue("music"))
        rule.mainClock.advanceTimeBy(Tok.motion_press.toLong())
        assertEquals("the ring at its idle look once the halo is back", over(Tok.alpha_mid), ringBrightness().toFloat(), 3f)
        ring.performTouchInput { up() }
        settle(1000)
        assertEquals(listOf(Enums.ActionCmd.shuffleLibrary to null), sim.actions)
    }

    @Test
    fun theRingPressLooksTheSameUnderAccentOff() {
        start(off = true)
        val ring = rule.onNodeWithTag("home.ring")
        ring.performTouchInput { down(center) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(255f, ringBrightness().toFloat(), 3f)
        assertEquals(255f, glyphBrightness().toFloat(), 3f)
        ring.performTouchInput { cancel() }
        settle(1000)
    }

    @Test
    fun aTapLeftOfNowPlayingSendsNothing() {
        val shell = start()
        tapHome(30f, 65f)
        assertTrue(sim.actions.isEmpty())
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
    }

    @Test
    fun tapsJustRightOfTheRingBoxOpenTheItems() {
        val shell = start()
        tapHome(45f, slotCenter(0))
        settle(1000)
        assertEquals(KIT_NP, shell.nav.stack.toList())
        shell.nav.pop()
        settle(1000)
        tapHome(45f, slotCenter(1))
        assertEquals(listOf(Page.Home, Page.Music), shell.nav.stack.toList())
        assertTrue(sim.actions.isEmpty())
        shell.nav.pop()
        settle(1000)
        tapHome(43.5f, slotCenter(1))
        settle(1000)
        assertEquals(listOf(Enums.ActionCmd.shuffleLibrary to null), sim.actions)
        assertEquals(KIT_NP, shell.nav.stack.toList())
        shell.nav.pop()
        settle(1000)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
    }

    @Test
    fun theRingFadesInToFullWhileATrackIsLoaded() {
        start(ms = 210)
        val half = ringBrightness()
        settle(790)
        val full = ringBrightness()
        assertEquals((Tok.alpha_full * 255).toInt().toFloat(), full.toFloat(), 3f)
        assertTrue(half < full)
    }

    @Test
    fun anEmptyQueueRestsAtTheIdleAlpha() {
        start(Library(emptyList()))
        assertEquals(over(Tok.alpha_mid), ringBrightness().toFloat(), 3f)
    }

    @Test
    fun aPhoneTrackLightsTheRing() {
        start()
        val p = sim.device.playback
        sim.device = sim.device.copy(playback = p.copy(state = p.state.copy(source = Enums.Source.phone, track = 0, title = null, artist = null, slots = 0)))
        settle(1000)
        assertEquals((Tok.alpha_full * 255).toInt().toFloat(), ringBrightness().toFloat(), 3f)
    }

    @Test
    fun anEmptyLibraryAnswersNoLibraryWithNoToast() {
        val shell = start(Library(emptyList()))
        val rev = sim.device.playback.state.queueRev
        val shows = shell.toast.shows
        val failed = sim.failed.size
        rule.onNodeWithTag("home.ring").performClick()
        settle(1000)
        assertEquals(listOf(Enums.ActionCmd.shuffleLibrary to null), sim.actions)
        assertEquals(listOf(Err.noLibrary), sim.failed.drop(failed))
        assertEquals(shows, shell.toast.shows)
        assertEquals(rev, sim.device.playback.state.queueRev)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
    }

    private companion object {
        const val DISC_IN = 1.5f
        const val HALO_OUT = 0.5f
        const val HELD_FRAMES = 6
        const val SETTLE_FRAMES = 40
    }
}
