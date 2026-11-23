package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.Ui
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.RowKind
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.stack.Phase as StackPhase
import net.seilent.funekit.px
import net.seilent.funekit.screens.music.MusicPage
import net.seilent.funekit.screens.music.hub.HUB_SONGS
import net.seilent.funekit.screens.music.hub.HubGeo
import net.seilent.funekit.screens.music.hub.HubModel
import net.seilent.funekit.screens.music.hub.rowModel
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class KitMusicTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private lateinit var c: SimControl

    private fun start(pages: List<Page>) {
        c = SimControl("ap80")
        shell = Shell(Nav(pages))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "AP80", everLive = true), c, shell) }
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

    private fun u(): Float {
        val size = rule.onRoot().fetchSemanticsNode().size
        return Ui.of(size.width.toFloat(), size.height.toFloat()).u
    }

    private fun top(): Screen.Music = shell.nav.pages.top as Screen.Music

    private fun tap(x: Float, y: Float) {
        rule.onRoot().performTouchInput { down(Offset(x, y)) }
        frame()
        rule.onRoot().performTouchInput { up() }
        frame()
    }

    @Test
    fun theHomeMusicItemOpensTheKitHubAndTheHostDrawsIt() {
        start(listOf(Page.Home))
        rule.onNodeWithTag("home.music").performClick()
        settle(1500)
        assertEquals(Page.Music, shell.nav.top)
        assertEquals(MusicPage.Hub, top().music.page)
        val img = rule.onRoot().pixels().also { System.gc() }
        assertTrue("the kit hub draws", (0 until img.height / 4).any { y -> (0 until img.width).any { x -> img.getRGB(x, y) and 0xff > BRIGHT } })
    }

    @Test
    fun aPageOpenDrawsNoStatusBatteryWhereThePageAtRestHasNone() {
        start(listOf(Page.Home))
        assertTrue("premise: the unit reports a battery", ((c.device.playback.state.battery ?: -1) >= 0))
        val fits = checkNotNull(shell.sides?.fits)
        val dx = fits.page.scale.left
        val box = listOf(fits.home.scale, fits.page.scale).flatMap { s ->
            val size = px(Tok.statusHeight, s.ppu)
            val y0 = px(Tok.statusTop, s.ppu)
            val x1 = dx + px(s.w - Tok.edge, s.ppu)
            (y0 until y0 + size).flatMap { y -> (x1 - size until x1).map { x -> x to y } }
        }.toSet()
        fun lit(): Int {
            val img = rule.onRoot().pixels().also { System.gc() }
            return box.count { (x, y) -> img.getRGB(x, y).let { p -> maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff) } > BRIGHT }
        }
        assertEquals("premise: Home at rest draws nothing in the status battery box", 0, lit())
        rule.onNodeWithTag("home.music").performClick()
        val exit = ArrayList<Int>()
        var left = MAX_FRAMES
        while (exit.size < 2 && left-- > 0) {
            frame()
            if (shell.nav.pages.phase == StackPhase.Exit) exit += lit()
        }
        assertEquals("premise: two captures inside the open's exit", 2, exit.size)
        settle(1500)
        assertEquals(MusicPage.Hub, top().music.page)
        assertEquals("premise: the hub at rest draws nothing in the status battery box", 0, lit())
        assertEquals("the open draws no status battery the pages at rest lack", listOf(0, 0), exit)
    }

    @Test
    fun aSwipeOnTheKitHubSwitchesItsPivot() {
        start(listOf(Page.Home, Page.Music))
        val u = u()
        val hub = checkNotNull(shell.models[top().music.entry])
        assertEquals(0, hub.pivot)
        rule.onRoot().performTouchInput { down(center) }
        settle(FRAME)
        rule.onRoot().performTouchInput { moveBy(Offset(-LOCK * u, 0f)) }
        frame()
        rule.onRoot().performTouchInput { moveBy(Offset(-(DRAG - LOCK) * u, 0f)) }
        frame()
        rule.onRoot().performTouchInput { up() }
        settle(1000)
        assertEquals(1, hub.pivot)
        assertEquals(Page.Music, shell.nav.top)
    }

    @Test
    fun aHeldBackDuringAnArmedPlayOpenOnTheKitHubRefusesItAndTheLateReplyOpensNothing() {
        start(listOf(Page.Home, Page.Music))
        val hub = checkNotNull(shell.models[top().music.entry]) as HubModel
        rule.runOnIdle { hub.select(HUB_SONGS) }
        settle(1000)
        val count = hub.pane.map?.count ?: 0
        val row = checkNotNull((SONG_ROW until count).firstOrNull { hub.rowModel(HUB_SONGS, it)?.kind == RowKind.Item }) { "premise: the songs pane holds an item from row $SONG_ROW in $count rows" }
        c.holdPlays = true
        val s = checkNotNull(shell.sides?.fits).page.scale
        val geo = HubGeo(s)
        val pitch = geo.pitch(HUB_SONGS)
        tap(s.left + s.widthPx / 2f, geo.top + row * pitch + pitch / 2f)
        var left = MAX_FRAMES
        while (shell.nav.pages.turn?.kind != MoveKind.T7 && left-- > 0) frame()
        assertEquals("premise: the pick starts T7", MoveKind.T7, shell.nav.pages.turn?.kind)
        assertTrue("premise: the play open waits for its reply", shell.nav.pages.armed)
        assertEquals("premise: the play is held at the port", listOf("PLAY"), c.parkedNames)
        rule.runOnIdle { shell.nav.pages.heldBack { MoveKind.T4n } }
        settle(1000)
        assertFalse("the held back refuses the open", shell.nav.pages.armed)
        assertEquals(listOf(Page.Home, Page.Music), shell.nav.stack)
        rule.runOnIdle { c.answer() }
        settle(1000)
        assertEquals("the late reply opens nothing", listOf(Page.Home, Page.Music), shell.nav.stack)
        assertEquals(MusicPage.Hub, top().music.page)
    }

    @Test
    fun aPlayOpenOnTheKitHubOpensTheNowPlayingGateAndAPopClosesIt() {
        start(listOf(Page.Home, Page.Music))
        val hub = checkNotNull(shell.models[top().music.entry]) as HubModel
        rule.runOnIdle { hub.select(HUB_SONGS) }
        settle(1000)
        val count = hub.pane.map?.count ?: 0
        val row = checkNotNull((SONG_ROW until count).firstOrNull { hub.rowModel(HUB_SONGS, it)?.kind == RowKind.Item }) { "premise: the songs pane holds an item from row $SONG_ROW in $count rows" }
        assertFalse("premise: the gate is shut on the hub", Links.npShown.value)
        val s = checkNotNull(shell.sides?.fits).page.scale
        val geo = HubGeo(s)
        val pitch = geo.pitch(HUB_SONGS)
        tap(s.left + s.widthPx / 2f, geo.top + row * pitch + pitch / 2f)
        settle(2000)
        assertTrue("now playing on top opens the gate", Links.npShown.value)
        rule.runOnIdle { shell.nav.pop() }
        settle(2000)
        assertFalse("the pop shuts it", Links.npShown.value)
    }

    @Test
    fun aTapInThePlatesHideWindowCutsItAndPlaysTheHubRowUnderIt() {
        start(listOf(Page.Home, Page.Music))
        val hub = checkNotNull(shell.models[top().music.entry]) as HubModel
        rule.runOnIdle { hub.select(HUB_SONGS) }
        settle(1000)
        val count = hub.pane.map?.count ?: 0
        val row = checkNotNull((SONG_ROW until count).firstOrNull { hub.rowModel(HUB_SONGS, it)?.kind == RowKind.Item }) { "premise: the songs pane holds an item from row $SONG_ROW in $count rows" }
        c.holdPlays = true
        checkNotNull(shell.volumeKey)(1)
        settle(OVERLAY_OUT + 50)
        assertTrue("premise: the plate is in its hide window", shell.plate() && shell.hud.closing(rule.mainClock.currentTime))
        val s = checkNotNull(shell.sides?.fits).page.scale
        val geo = HubGeo(s)
        val pitch = geo.pitch(HUB_SONGS)
        tap(s.left + s.widthPx / 2f, geo.top + row * pitch + pitch / 2f)
        var left = MAX_FRAMES
        while (shell.nav.pages.turn?.kind != MoveKind.T7 && left-- > 0) frame()
        assertFalse("the tap cuts the plate", shell.plate())
        assertEquals("the hub row under the plate plays", listOf("PLAY"), c.parkedNames)
        assertEquals("the play opens now playing", MoveKind.T7, shell.nav.pages.turn?.kind)
        rule.runOnIdle { c.answer() }
        settle(2000)
    }

    @Test
    fun aBookPlayedFromAKitMusicPageOpensTheKitNowPlayingWithNoBookControls() {
        c = SimControl("v1", minor = 21, faults = listOf("bookplay"), appFeatures = LINK_FEATURES or Groups.mask("books"))
        shell = Shell(Nav(listOf(Page.Home, Page.Music)))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle(1000)
        assertTrue("premise: a book plays", c.device.playback.state.book == true)
        assertTrue("premise: the kit now playing opens from the kit hub", rule.runOnIdle { checkNotNull(shell.host).openNowPlaying() })
        settle(2000)
        assertTrue("premise: the kit now playing is on top", shell.nav.pages.top?.let(checkNotNull(shell.host)::isNp) == true)
        val np = shell.music.np
        assertEquals("premise: the kit now playing holds the book", c.device.playback.state.library, np.shown.track)
        assertEquals(
            "premise: until the kit draws book controls the kit now playing draws shuffle, repeat and the heart, and no skip or speed ring",
            listOf(NowPlayingModel.SHUFFLE, NowPlayingModel.REPEAT, NowPlayingModel.HEART),
            (0 until np.rings()).map(np::glyph),
        )
    }

    private companion object {
        const val FRAME = 16L
        const val SONG_ROW = 2
        const val MAX_FRAMES = 60
        const val LOCK = 30f
        const val DRAG = 100f
        const val BRIGHT = 128
    }
}
