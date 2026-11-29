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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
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
import net.seilent.funecomp.ui.settingsPivots
import net.seilent.funecomp.ui.statusText
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    private var setup by mutableStateOf<Frame?>(null)
    private var shown = false

    private fun start(w: Int, h: Int, link: LinkView = LinkView(Phase.LIVE, "AP80", everLive = true), bars: WindowInsets? = null, c: SimControl = SimControl("ap80")): Shell {
        sim = c
        val shell = Shell(Nav(listOf(Page.Home)))
        if (!shown) {
            shown = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val f = setup ?: return@setContent
                key(f) { Box(Modifier.requiredSize(f.w.dp, f.h.dp)) { if (f.bars == null) App(f.c.device, f.link, f.c, f.shell) else App(f.c.device, f.link, f.c, f.shell, insets = f.bars) } }
            }
        }
        setup = Frame(w, h, c, link, shell, bars)
        settle(1000)
        return shell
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

    private fun noOwn(tags: List<String>) {
        for (tag in tags) assertTrue("no own $tag node", rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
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
        assertEquals(settingsPivots(rows).joinToString(" "), homeItems(c.device, live)[5].subtitle)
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
    fun theNowPlayingRowOpensTheKitNowPlayingByT7AndBackReturnsHome() {
        val shell = start(411, 960)
        rule.onNodeWithTag("home.now playing").performClick()
        val turn = firstTurn(shell) { frame() }
        assertEquals("the row opens now playing by T7", MoveKind.T7, turn?.kind)
        assertTrue("onto the kit now playing", shell.kitNp(turn?.to))
        settle(2000)
        assertEquals(KIT_NP, shell.nav.stack.toList())
        noOwn(OWN_TRANSPORT)
        shell.nav.pop()
        settle(1000)
        assertEquals(listOf(Page.Home), shell.nav.stack.toList())
    }

    @Test
    fun aBookTrackOpensTheKitNowPlayingWithNoBookControls() {
        val c = SimControl("v1", minor = 21, faults = listOf("bookplay"), appFeatures = LINK_FEATURES or Groups.mask("books"))
        val shell = start(411, 960, LinkView(Phase.LIVE, "V1", everLive = true), c = c)
        assertTrue("premise: a book plays", (c.device.playback.state.book == true))
        rule.onNodeWithTag("home.now playing").performClick()
        val turn = firstTurn(shell) { frame() }
        assertEquals("a book opens now playing by T7", MoveKind.T7, turn?.kind)
        assertTrue("onto the kit now playing", shell.kitNp(turn?.to))
        settle(2000)
        assertEquals(KIT_NP, shell.nav.stack.toList())
        val np = shell.music.np
        assertEquals("premise: the kit now playing holds the book", c.device.playback.state.library, np.shown.track)
        assertEquals("until the kit draws book controls it draws shuffle, repeat and the heart", listOf(NowPlayingModel.SHUFFLE, NowPlayingModel.REPEAT, NowPlayingModel.HEART), (0 until np.rings()).map(np::glyph))
        noOwn(OWN_TRANSPORT + OWN_BOOK)
    }

    @Test
    fun aPageOpenedBeforeTheNowPlayingOpenFiresKeepsItsPage() {
        val c = SimControl("ap80").also { it.holdQueue = true }
        val shell = start(411, 960, c = c)
        assertTrue("premise: the kit queue read is held", "QUEUE_OP" in c.parkedNames)
        assertNull("premise: the kit now playing has no track yet", shell.music.np.shown.track)
        rule.onNodeWithTag("home.now playing").performClick()
        settle(1000)
        assertTrue("premise: the open waits for the kit now playing's track", shell.npDue)
        rule.onNodeWithTag("home.music").performClick()
        assertTrue("premise: the page is asked while the open waits", (shell.npDue && shell.nav.pages.moving))
        c.holdQueue = false
        rule.runOnIdle { while (c.parkedNames.isNotEmpty()) c.answer() }
        var left = READ_FRAMES
        while ((shell.music.np.shown.track == null) && (left-- > 0)) frame()
        assertNotNull("premise: the read gives the kit now playing its track", shell.music.np.shown.track)
        assertTrue("premise: the track lands before the page rests", shell.nav.pages.moving)
        settle(2000)
        assertEquals("the open made from Home does not land over the page pushed before it", listOf(Page.Home, Page.Music), shell.nav.stack.toList())
        assertFalse("the page over Home ends the open", shell.npDue)
    }

    @Test
    fun aTapOnATrackWithNoQueueStaysHomeAndALaterQueueOpensNothing() {
        val shell = start(411, 960)
        val c = checkNotNull(sim)
        val full = c.sim.state()
        rule.runOnIdle { c.push(Msg.STATE, State.from(Node.decode("STATE", full)).copy(slots = 0L).encode()) }
        settle(1000)
        assertNotNull("premise: the unit names a track", c.device.playback.state.library)
        assertNull("premise: with no queue the kit now playing shows no track", shell.music.np.shown.track)
        rule.onNodeWithTag("home.now playing").performClick()
        settle(1000)
        assertEquals("the units' track guard keeps Home", listOf(Page.Home), shell.nav.stack.toList())
        rule.runOnIdle { c.push(Msg.STATE, full) }
        settle(2000)
        assertNotNull("premise: the queue gives the kit now playing its track", shell.music.np.shown.track)
        assertEquals("the queue landing later opens nothing", listOf(Page.Home), shell.nav.stack.toList())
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
    fun aV1HomeWithTheAppsEntryScrollsItsSevenItemsInPortraitAndLandscape() {
        val v1 = LinkView(Phase.LIVE, "V1", everLive = true)
        val s = SIZES.first { it.name == "360x640" }
        start(s.w.toInt(), s.h.toInt(), link = v1, bars = s.bars, c = SimControl("v1"))
        assertEquals("apps", homeItems(checkNotNull(sim).device, v1)[5].name)
        val p = ui()
        assertEquals(s.name, (530.62f - p.h) * p.u, scrollMax(), 1f)
        start(960, 600, link = v1, c = SimControl("v1"))
        val l = ui()
        assertEquals(Shape.L, l.shape)
        assertEquals((481.62f - l.h) * l.u, scrollMax(), 1f)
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

    @Test
    fun anOpenOnAPhoneSourceWithAQueueOpensOnThePhonesTrack() {
        val shell = start(411, 960)
        val c = checkNotNull(sim)
        val s = State.from(Node.decode("STATE", c.sim.state()))
        rule.runOnIdle { c.push(Msg.STATE, s.copy(source = Enums.Source.phone, output = Enums.Output.phoneReceiver, track = 0, title = "Idol", artist = "YOASOBI", artists = listOf("YOASOBI"), album = "THE BOOK 3", durationMs = 213_000, positionMs = 25_000, playing = true, receiver = true, phoneName = "Pixel", phoneTrackNo = 3, phoneTracks = 12).encode()) }
        settle(1000)
        assertTrue("premise: the unit keeps a queue", ((c.device.playback.state.slots ?: 0L) > 0L))
        assertTrue("premise: the kit now playing shows the phone's track", (shell.music.np.variant && (shell.music.np.shown.track != null)))
        rule.onNodeWithTag("home.now playing").performClick()
        val turn = firstTurn(shell) { frame() }
        assertEquals("a pending open on a phone source opens by T7", MoveKind.T7, turn?.kind)
        settle(2000)
        assertEquals(KIT_NP, shell.nav.stack.toList())
    }

    private companion object {
        val OWN_TRANSPORT = listOf("np.prev", "np.toggle", "np.nextTrack")
        val OWN_BOOK = listOf("np.skipBack", "np.skipAhead", "np.speed")
        const val READ_FRAMES = 10
    }
}
