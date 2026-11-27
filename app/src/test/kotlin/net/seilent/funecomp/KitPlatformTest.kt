package net.seilent.funecomp

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.Window
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.sim.Out
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.PIN_LEAD_MS
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.RefreshPin
import net.seilent.funecomp.ui.RefreshPin.ModeInfo
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.zip.CRC32
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class KitPlatformTest {
    @get:Rule
    val rule = createComposeRule()

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private class Sample(val at: Long, val due: Long, val end: Long, val pin: Int)

    private lateinit var c: SimControl
    private lateinit var shell: Shell
    private lateinit var view: View
    private lateinit var window: Window
    private val owner = Owner()
    private val flip7 = listOf(1 to 120.00001f, 2 to 80f, 3 to 60f, 4 to 48f, 5 to 30f, 6 to 24f, 7 to 10f).map { (id, hz) -> ModeInfo(id, 1080, 2520, hz) }
    private var gen by mutableIntStateOf(0)
    private val sink = object : Out {
        override fun push(type: Int, payload: ByteArray) {}
    }

    @After
    fun tearDown() {
        Links.npShown.value = false
    }

    private tailrec fun activity(c: Context): Activity = if (c is Activity) c else activity((c as ContextWrapper).baseContext)

    private fun fresh() {
        shell = Shell(Nav(listOf(Page.Home)))
        shell.music.np.workContext = Dispatchers.Unconfined
    }

    private fun start(lyrics: String = BODY) {
        c = SimControl("v1", now = { SystemClock.elapsedRealtime() })
        put(lyrics)
        fresh()
        owner.registry.currentState = Lifecycle.State.RESUMED
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            view = LocalView.current
            remember(view) {
                window = activity(view.context).window
                RefreshPin(window) { flip7 to flip7[2] }.also { view.rootView.setTag(R.id.refresh_pin, it) }
            }
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                key(gen) {
                    Box(Modifier.offset(x = SHIFT.dp).requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell, art = null) }
                }
            }
        }
        settle(1000)
    }

    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(FRAME, left)
            val target = SystemClock.elapsedRealtime() + step
            rule.mainClock.advanceTimeBy(step)
            val now = SystemClock.elapsedRealtime()
            if (now < target) ShadowSystemClock.advanceBy(Duration.ofMillis(target - now))
            left -= step
        }
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        advance(ms)
        rule.waitForIdle()
    }

    private fun put(text: String) {
        val b = text.toByteArray()
        val s = c.device.playback.state
        c.sim.request(Msg.LRC_PUT, Node.decode("LRC_PUT", Req.lrcPut(s.track!!, s.libRev, b, CRC32().apply { update(b) }.value)), sink)
        c.push(Msg.STATE, c.sim.state())
    }

    private fun np(): NowPlayingModel = shell.music.np

    private fun host() = checkNotNull(shell.host)

    private fun open() {
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { host().openNowPlaying() })
        settle(2000)
        assertTrue("premise: the kit now playing is on top", shell.nav.pages.top?.let(host()::isNp) == true)
    }

    private fun lyrics(on: Boolean) {
        rule.runOnIdle { host().showLyrics(on) }
        settle(1000)
        assertEquals("premise: the lyrics view turns", on, np().lyricsShown())
    }

    private fun play(at: Long? = null) {
        rule.runOnIdle {
            c.transport(Enums.TransportCmd.play)
            if (at != null) c.transport(Enums.TransportCmd.seek, seekMs = at)
        }
        settle(500)
        assertTrue("premise: the unit plays", c.device.playback.state.playing == true)
    }

    private fun pin() = window.attributes.preferredDisplayModeId

    private fun samples(ms: Long): List<Sample> {
        val out = ArrayList<Sample>()
        val stop = rule.mainClock.currentTime + ms
        while (rule.mainClock.currentTime < stop) {
            advance(FRAME)
            rule.waitForIdle()
            val l = np().lyrics
            out += Sample(rule.mainClock.currentTime, l.nextDue, l.slideEnd, pin())
        }
        return out
    }

    @Test
    fun theScreenStaysOnWhileTheKitLyricsViewShows() {
        start()
        open()
        play()
        assertFalse("with no lyrics view the screen sleeps", view.keepScreenOn)
        lyrics(true)
        assertTrue("the lyrics view holds the screen while the unit plays", view.keepScreenOn)
        rule.runOnIdle { c.transport(Enums.TransportCmd.pause) }
        settle(500)
        assertFalse("a pause lets it sleep", view.keepScreenOn)
        play()
        assertTrue(view.keepScreenOn)
        owner.registry.currentState = Lifecycle.State.CREATED
        settle(100)
        assertFalse("a stopped activity lets it sleep", view.keepScreenOn)
        owner.registry.currentState = Lifecycle.State.RESUMED
        settle(100)
        assertTrue(view.keepScreenOn)
        rule.runOnIdle { shell.nav.pop() }
        settle(1000)
        assertFalse("off now playing it sleeps", view.keepScreenOn)
    }

    @Test
    fun theRefreshPinHoldsFromTheLeadThroughTheSlide() {
        ShadowSystemClock.advanceBy(Duration.ofMillis(CLOCK_GAP))
        start((0 until LINES).joinToString("") { "[00:%02d.00]l%d\n".format(it, it) })
        assertTrue("premise: the elapsed clock runs apart from the frame clock", abs(SystemClock.elapsedRealtime() - rule.mainClock.currentTime) > 4 * FRAME)
        open()
        lyrics(true)
        play(at = 1300)
        val seen = samples(PIN_SPAN)
        assertTrue("premise: a line falls due", seen.any { it.due >= 0 })
        assertTrue("premise: a slide runs", seen.any { it.end >= 0 && it.at < it.end - 2 * FRAME })
        val stable = seen.zipWithNext().filter { (p, s) -> (p.due == s.due) && (p.end == s.end) }.map { it.second }
        assertTrue("premise: ${stable.size} samples keep the due and end of the sample before them, at least the $STABLE the span leaves (${PIN_SPAN / FRAME} frames, the first and $MOVES_PER_LINE moves per line ${LINE_MS} ms apart taken out)", (stable.size >= STABLE))
        for (s in stable) {
            val lead = s.due >= 0 && s.at >= s.due - PIN_LEAD_MS + 2 * FRAME
            val slide = s.end >= 0 && s.at < s.end - 2 * FRAME
            if (lead || slide) assertEquals("held at ${s.at} due ${s.due} end ${s.end}", TOP, s.pin)
            val early = s.due < 0 || s.at < s.due - PIN_LEAD_MS - 2 * FRAME
            val over = s.end < 0 || s.at >= s.end + 2 * FRAME
            if (early && over) assertEquals("free at ${s.at} due ${s.due} end ${s.end}", 0, s.pin)
        }
        assertTrue("premise: the pin is free between a slide and the next lead", seen.any { it.pin == 0 } && seen.any { it.pin == TOP })
        owner.registry.currentState = Lifecycle.State.CREATED
        val stopped = samples(1500)
        assertTrue("a stop clears the pin", stopped.drop(2).all { it.pin == 0 })
        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue("a start arms it again", samples(2000).any { it.pin == TOP })
    }

    @Test
    fun aSheetOpeningOverAFingerInTheSeekBandEndsTheSeek() {
        start()
        open()
        val e = checkNotNull(np().seekBand) { "premise: the kit now playing holds a seek band" }
        val x = with(rule.density) { SHIFT.dp.roundToPx() } + checkNotNull(shell.sides?.fits).page.scale.left
        rule.onRoot().performTouchInput { down(Offset(x + e.x0 + (e.x1 - e.x0) * 3 / 4f, (e.y0 + e.y1) / 2f)) }
        settle(FRAME)
        assertTrue("premise: the finger seeks", np().seeking)
        val sent = c.sent.count { it == "TRANSPORT" }
        rule.runOnIdle { shell.sheet.open("confirm", listOf("apply", "cancel")) {} }
        settle(FRAME * 2)
        assertTrue("premise: our sheet's overlay is up", rule.runOnIdle { shell.nav.pages.overlay === shell.sheet.kit })
        assertFalse("the open ends the seek", np().seeking)
        rule.onRoot().performTouchInput { up() }
        settle(1000)
        assertEquals("the release under our sheet seeks nothing", sent, c.sent.count { it == "TRANSPORT" })
    }

    @Test
    fun theSeekBandIsTheOnlyGestureExclusion() {
        start()
        assertTrue("premise: no exclusion on Home", view.systemGestureExclusionRects.isEmpty())
        open()
        val e = checkNotNull(np().seekBand) { "premise: the kit now playing holds a seek band" }
        val x = with(rule.density) { SHIFT.dp.roundToPx() } + checkNotNull(shell.sides?.fits).page.scale.left
        assertEquals("the band is the only exclusion, at its rect in the page box", listOf(Rect(x + e.x0, e.y0, x + e.x1, e.y1)), view.systemGestureExclusionRects)
        lyrics(true)
        assertNull("premise: no band under the lyrics view", np().seekBand)
        assertTrue("the exclusion goes with the band", view.systemGestureExclusionRects.isEmpty())
        lyrics(false)
        assertEquals("and comes back with it", 1, view.systemGestureExclusionRects.size)
        rule.runOnIdle { shell.nav.pop() }
        settle(1000)
        assertTrue("off now playing there is none", view.systemGestureExclusionRects.isEmpty())
    }

    @Test
    fun theLyricsModeOutlivesARestartOnTheKitNowPlaying() {
        start()
        open()
        assertFalse("premise: the saved mode is off", np().lyrics.want)
        lyrics(true)
        assertTrue("the turn is saved", c.mode)
        fresh()
        gen++
        settle(1000)
        assertTrue("the new model starts in the saved mode", np().lyrics.want)
        open()
        assertTrue("the kit now playing opens on the lyrics view", np().lyricsShown())
    }

    private companion object {
        const val BODY = "[00:01.00]one\n[00:03.00]two\n"
        const val LINES = 12
        const val FRAME = 16L
        const val SHIFT = 8
        const val TOP = 1
        const val CLOCK_GAP = 1000L
        const val PIN_SPAN = 4000L
        const val LINE_MS = 1000L
        const val MOVES_PER_LINE = 3
        const val STABLE = PIN_SPAN / FRAME - 1 - MOVES_PER_LINE * (PIN_SPAN / LINE_MS + 1)
    }
}
