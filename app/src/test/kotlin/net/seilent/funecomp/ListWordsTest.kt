package net.seilent.funecomp

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.kit.MenuForm
import net.seilent.funekit.kit.np.NpLayout
import net.seilent.funekit.screens.music.hub.FAVORITES
import net.seilent.funekit.screens.music.hub.HUB_PLAYLISTS
import net.seilent.funekit.screens.music.hub.HUB_SONGS
import net.seilent.funekit.screens.music.hub.HubModel
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import net.seilent.funekit.screens.music.overlay.ADD_TO_PLAYLIST
import net.seilent.funekit.screens.music.overlay.DELETE_PLAYLIST
import net.seilent.funekit.screens.music.overlay.FAVS_UNREADABLE
import net.seilent.funekit.screens.music.overlay.NEW_PLAYLIST
import net.seilent.funekit.screens.music.overlay.NOT_READABLE
import net.seilent.funekit.screens.music.overlay.SheetKind
import net.seilent.funekit.screens.music.overlay.SheetTarget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class ListWordsTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private lateinit var c: SimControl
    private val kit by lazy { KitSettings(rule, now = { rule.mainClock.currentTime }) { shell } }

    @After
    fun tearDown() {
        Links.npShown.value = false
    }

    private fun start() {
        c = SimControl("v1", Library.main())
        shell = Shell(Nav(listOf(Page.Home, Page.Music)))
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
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

    private fun tap(o: Offset) {
        rule.onRoot().performTouchInput { down(o) }
        frame()
        rule.onRoot().performTouchInput { up() }
        frame()
    }

    private fun hub(): HubModel = checkNotNull(shell.models[(shell.nav.pages.top as Screen.Music).music.entry]) as HubModel

    private fun target(pivot: Int, pick: (SheetTarget) -> Boolean): SheetTarget {
        val h = hub()
        rule.runOnIdle { h.select(pivot) }
        settle(1000)
        val n = h.pane.map?.count ?: 0
        return checkNotNull((0 until n).firstNotNullOfOrNull { r -> h.target(pivot, r, 0)?.takeIf(pick) }) { "premise: the pane holds the row in $n rows" }
    }

    private fun sheet(t: SheetTarget) {
        assertTrue("premise: the sheet opens", rule.runOnIdle { checkNotNull(shell.host).openMusic(t) })
        settle(1000)
    }

    private fun tapWord(word: String) {
        val items = rule.runOnIdle { kit.menu.items }
        val i = items.indexOf(word)
        check(i >= 0) { "premise: $word on $items" }
        tap(kit.item(i))
        settle(1000)
    }

    private fun picker() {
        sheet(target(HUB_SONGS) { it.kind == SheetKind.Song })
        tapWord(ADD_TO_PLAYLIST)
        assertTrue("premise: the picker lists $LIST", rule.runOnIdle { LIST in kit.menu.items })
    }

    private fun edits() = c.sent.count { it == "PL_EDIT" }

    private fun toast() = shell.hostToast.artist to shell.hostToast.title

    private fun nothingAfter(what: String, sends: Int = 1, act: () -> Unit) {
        val sent = edits()
        val shows = shell.hostToast.shows
        act()
        assertEquals("premise: $what sends $sends PL_EDIT", sent + sends, edits())
        assertEquals("$what shows nothing", shows, shell.hostToast.shows)
    }

    private fun shown(what: String, words: Pair<String, String>, sends: Int = 1, act: () -> Unit) {
        val sent = edits()
        val shows = shell.hostToast.shows
        act()
        assertEquals("premise: $what sends $sends PL_EDIT", sent + sends, edits())
        assertEquals("$what shows one toast", shows + 1, shell.hostToast.shows)
        assertEquals(what, words, toast())
    }

    private fun busyTwice(text: String) = c.fail(Msg.PL_EDIT, Err.busy, 2, text)

    private fun tapPastResend(word: String) {
        tapWord(word)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Proto.backoffMs[0]))
        settle(1000)
    }

    private fun nowPlaying() {
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { checkNotNull(shell.host).openNowPlaying() })
        settle(2000)
    }

    private fun heart() {
        val np = shell.music.np
        val i = (0 until np.rings()).firstOrNull { np.glyph(it) == NowPlayingModel.HEART }
        checkNotNull(i) { "premise: the heart is on the kit now playing" }
        val f = checkNotNull(shell.sides?.fits)
        val g = NpLayout(f.np.scale)
        tap(Offset(f.page.scale.left + g.ringCx(i).toFloat(), g.ringCy.toFloat()))
        settle(1000)
    }

    @Test
    fun aTooBigAddShowsNothing() {
        start()
        picker()
        c.fail(Msg.PL_EDIT, Err.tooBig, 1, "tooBig")
        nothingAfter("a tooBig add") { tapWord(LIST) }
    }

    @Test
    fun aBlankBusyCreateShowsNothing() {
        start()
        picker()
        busyTwice("busy")
        nothingAfter("a busy create and its resend", 2) { tapPastResend(NEW_PLAYLIST) }
    }

    @Test
    fun aBlankBusyAddShowsNothing() {
        start()
        picker()
        busyTwice("busy")
        nothingAfter("a busy add and its resend", 2) { tapPastResend(LIST) }
    }

    @Test
    fun aBlankBusyDeleteShowsNothing() {
        start()
        sheet(target(HUB_PLAYLISTS) { it.kind == SheetKind.Playlist && it.writable })
        tapWord(DELETE_PLAYLIST)
        assertEquals("premise: the delete asks", MenuForm.Dlg, rule.runOnIdle { kit.menu.form })
        busyTwice("busy")
        nothingAfter("a busy delete and its resend", 2) { tapPastResend(DELETE_PLAYLIST) }
    }

    @Test
    fun anUnreadablePlaylistShowsTheKitsWords() {
        start()
        picker()
        busyTwice(NOT_READABLE)
        shown("an unreadable playlist and its resend", NOT_READABLE to LIST, 2) { tapPastResend(LIST) }
    }

    @Test
    fun unreadableFavoritesShowTheKitsWords() {
        start()
        picker()
        busyTwice(FAVS_UNREADABLE)
        shown("unreadable favorites and their resend", FAVS_UNREADABLE to "", 2) { tapPastResend(FAVORITES) }
    }

    @Test
    fun theUnitsOwnLineStillShows() {
        start()
        picker()
        c.fail(Msg.PL_EDIT, Err.readOnly, 1, READ_ONLY)
        shown("the unit's line", READ_ONLY to "") { tapWord(LIST) }
    }

    @Test
    fun aHeartsNoLibraryAndStaleRevShowNothing() {
        start()
        for ((code, text) in listOf(Err.noLibrary to "noLibrary", Err.staleRev to "staleRev")) {
            nowPlaying()
            val np = shell.music.np
            val on = np.favorite
            val actions = c.sent.count { it == "ACTION" }
            val shows = shell.hostToast.shows
            c.fail(Msg.ACTION, code, 1, text)
            heart()
            assertEquals("premise: the $text heart sends one ACTION", actions + 1, c.sent.count { it == "ACTION" })
            assertEquals("a $text heart shows nothing", shows, shell.hostToast.shows)
            assertEquals("a $text heart keeps the heart", on, np.favorite)
            rule.runOnIdle { shell.nav.pop() }
            settle(2000)
        }
    }

    private companion object {
        const val LIST = "Commute"
        const val READ_ONLY = "card read only"
    }
}
