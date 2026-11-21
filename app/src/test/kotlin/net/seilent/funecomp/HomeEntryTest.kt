package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibKey
import net.seilent.funecomp.state.LibList
import net.seilent.funecomp.state.LibMirror
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shape
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funecomp.ui.homeItems
import net.seilent.funecomp.ui.statusText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h1000dp-420dpi")
class HomeEntryTest {
    @get:Rule
    val rule = createComposeRule()

    private var sim: SimControl? = null

    private class Frame(val w: Int, val h: Int, val c: SimControl, val link: LinkView, val shell: Shell, val bars: WindowInsets?)

    private var frame by mutableStateOf<Frame?>(null)
    private var shown = false

    private fun start(w: Int, h: Int, link: LinkView = LinkView(Phase.LIVE, "AP80", everLive = true), bars: WindowInsets? = null): Shell {
        val c = SimControl("ap80").also { sim = it }
        val shell = Shell(Nav(listOf(Page.Home)))
        if (!shown) {
            shown = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val f = frame ?: return@setContent
                key(f) { Box(Modifier.requiredSize(f.w.dp, f.h.dp)) { if (f.bars == null) App(f.c.device, f.link, f.c, f.shell) else App(f.c.device, f.link, f.c, f.shell, insets = f.bars) } }
            }
        }
        frame = Frame(w, h, c, link, shell, bars)
        settle(1000)
        return shell
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun scrollMax() = rule.onNodeWithTag("home.column").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    private fun ui() = rule.onNodeWithTag("home").fetchSemanticsNode().size.let { Ui.of(it.width.toFloat(), it.height.toFloat()) }

    @Test
    fun nowPlayingIsTheFirstHomeItemWithItsStateAsSubtitle() {
        val c = SimControl("ap80")
        val live = LinkView(Phase.LIVE, "AP80")
        val items = homeItems(c.device, live)
        assertEquals(listOf("now playing", "music", "connection", "playlists", "online", "settings"), items.map { it.name })
        assertEquals(Page.NowPlaying, items[0].page)
        assertEquals("art lyrics scrobbling", items[4].subtitle)
        assertEquals(Page.Online(), items[4].page)
        assertEquals(c.device.playback.state.title, items[0].subtitle)
        val p = c.device.playback
        val empty = c.device.copy(playback = p.copy(state = p.state.copy(track = null, title = null, slots = 0)))
        assertEquals("0 songs", homeItems(empty, live)[0].subtitle)
        val queued = c.device.copy(playback = p.copy(state = p.state.copy(track = null, title = null, slots = 12)))
        assertEquals("12 songs", homeItems(queued, live)[0].subtitle)
        val down = LinkView(Phase.DOWN, "AP80", everLive = true)
        assertEquals(c.device.playback.state.title, homeItems(c.device, down)[0].subtitle)
        assertEquals(statusText(down), homeItems(DeviceState(), down)[0].subtitle)
        assertEquals("", homeItems(DeviceState(), live)[3].subtitle)
        val none = DeviceState(lib = LibMirror(pages = mapOf(LibKey(Enums.View.playlists, "") to LibList(total = 0))))
        assertEquals("0 playlists", homeItems(none, live)[3].subtitle)
    }

    @Test
    fun theSettingsSubtitleReadsTheSettingsPivots() {
        val c = SimControl("ap80")
        val live = LinkView(Phase.LIVE, "AP80")
        val rows = c.device.schema.rows
        assertEquals(rows.mapNotNull { it.pivot }.distinct().joinToString(" "), homeItems(c.device, live)[5].subtitle)
        val noSystem = c.device.copy(schema = c.device.schema.copy(rows = rows.filter { it.pivot != "system" }))
        assertTrue(rows.any { it.pivot == "system" })
        assertTrue(homeItems(noSystem, live)[5].subtitle.endsWith(" system"))
        assertEquals("", homeItems(DeviceState(), live)[5].subtitle)
    }

    @Test
    fun thePlaylistsTotalIsFetchedAtLiveSoTheHomeShowsItsCount() {
        start(411, 960)
        val c = sim!!
        assertEquals(1, c.sent.count { it == "LIB_GET" })
        assertEquals(0L, c.device.lib.pages[LibKey(Enums.View.playlists, "")]?.total)
        assertEquals("0 playlists", homeItems(c.device, LinkView(Phase.LIVE, "AP80"))[3].subtitle)
    }

    @Test
    fun beforeTheFirstLiveNoPlaylistsPageIsAsked() {
        start(411, 960, LinkView(Phase.CONNECTING, "AP80"))
        assertEquals(0, sim!!.sent.count { it == "LIB_GET" })
    }

    @Test
    fun theNowPlayingRowOpensNowPlayingAndBackReturnsHome() {
        val shell = start(411, 960)
        rule.onNodeWithTag("home.now playing").performClick()
        settle(1000)
        assertEquals(listOf(Page.Home, Page.NowPlaying), shell.nav.stack.toList())
        shell.nav.pop()
        settle(1000)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
    }

    @Test
    fun aReturnFromAPageShowsHomeSettledWithNoEnter() {
        val shell = start(411, 960)
        settle(3000)
        val at = rule.onNodeWithTag("home.settings").fetchSemanticsNode().positionInRoot
        rule.onNodeWithTag("home.settings").performClick()
        settle(1500)
        assertEquals(Page.Settings, shell.nav.top)
        rule.runOnIdle { shell.nav.pop() }
        rule.waitForIdle()
        repeat(120) { if (shell.nav.turning || shell.nav.top != Page.Home) rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        assertEquals(Page.Home, shell.nav.top)
        assertEquals(at, rule.onNodeWithTag("home.settings").fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun aTallPortraitHomeDoesNotScrollAndAShortOneScrollsToItsLastItem() {
        start(411, 960)
        assertEquals(0f, scrollMax())
        val s = SIZES.first { it.name == "360x640" }
        start(s.w.toInt(), s.h.toInt(), bars = s.bars)
        val ui = ui()
        assertEquals(s.name, (475.62f - ui.h) * ui.u, scrollMax(), 1f)
    }

    @Test
    fun landscapeHomeScrollsToTheLastItem() {
        val shell = start(960, 600)
        val ui = ui()
        assertEquals(Shape.L, ui.shape)
        assertEquals((433.62f - ui.h) * ui.u, scrollMax(), 1f)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("home.column").performTouchInput { swipeUp() }
        rule.mainClock.autoAdvance = false
        settle(1000)
        rule.onNodeWithTag("home.settings").performClick()
        settle(1000)
        assertEquals(listOf(Page.Home, Page.Settings), shell.nav.stack.toList())
    }
}
