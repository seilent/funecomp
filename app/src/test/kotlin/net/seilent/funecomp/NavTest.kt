package net.seilent.funecomp

import android.os.SystemClock
import android.view.KeyEvent
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Screen
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.stack.PlayOpen
import net.seilent.funekit.screens.music.MusicPage
import net.seilent.funekit.screens.settings.SETTINGS
import net.seilent.funekit.screens.settings.SettingsId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NavTest {
    @Test
    fun aHomeRootIsTheKitHomeUnderThePages() {
        val nav = Nav(listOf(Page.Home, Page.Settings, Page.ArtCredits))
        assertEquals(listOf(Page.Home, Page.Settings, Page.ArtCredits), nav.stack)
        assertEquals(listOf(SettingsId(SETTINGS), Page.ArtCredits), nav.pages.pages.map { (it as? Screen.Settings)?.id ?: (it as Screen.Own).page })
        assertEquals(Page.ArtCredits, nav.top)
    }

    @Test
    fun aGatedRootIsAPageOverTheKitHome() {
        val nav = Nav(listOf(Page.Connection))
        assertEquals(listOf(Page.Connection), nav.stack)
        assertEquals(listOf(Screen.Own(Page.Connection, root = true)), nav.pages.pages.toList())
        assertEquals(Page.Connection, nav.top)
    }

    @Test
    fun aKeyDuringAPlayOpenOnTheNavGateIsHeldAndReplayedAfterTheRelease() {
        val nav = Nav(listOf(Page.Home, Page.Music))
        val t0 = SystemClock.uptimeMillis()
        val keys = ArrayList<Pair<Int, Long>>()
        val h = nav.pages.pushOpen(Screen.Own(Page.NowPlaying), t0, BOUND)
        nav.pages.frame(t0)
        assertEquals(PlayOpen.State.Armed, h.state)
        assertEquals(MoveKind.T7, nav.pages.turn?.kind)
        assertTrue(nav.pages.armed)
        for ((action, at) in listOf(KeyEvent.ACTION_DOWN to KEY_DOWN, KeyEvent.ACTION_UP to KEY_UP)) {
            nav.gate.key(KeyEvent(t0 + KEY_DOWN, t0 + at, action, KeyEvent.KEYCODE_DPAD_DOWN, 0)) {
                keys += it.action to it.eventTime - t0
                true
            }
        }
        assertEquals(emptyList<Pair<Int, Long>>(), keys)
        h.done()
        nav.pages.frame(t0 + RELEASE)
        assertFalse(nav.pages.armed)
        assertEquals(emptyList<Pair<Int, Long>>(), keys)
        nav.pages.frame(t0 + REPLAY)
        assertEquals(listOf(KeyEvent.ACTION_DOWN to REPLAY, KeyEvent.ACTION_UP to REPLAY + KEY_UP - KEY_DOWN), keys)
        assertEquals(listOf(Page.Home, Page.Music, Page.NowPlaying), nav.stack)
        assertEquals(Screen.Own(Page.NowPlaying), nav.pages.top)
    }

    @Test
    fun theMusicPagesAreKitScreensReadBackAsPagesAndAResetKeepsThem() {
        val nav = Nav(listOf(Page.Home, Page.Music, Page.Kit(MusicPage.Album(7))))
        assertEquals(listOf(Page.Home, Page.Music, Page.Kit(MusicPage.Album(7))), nav.stack)
        val kept = nav.pages.pages.toList()
        assertEquals(listOf(MusicPage.Hub, MusicPage.Album(7)), kept.map { (it as Screen.Music).music.page })
        nav.reset(listOf(Page.Home, Page.Music, Page.NowPlaying))
        nav.pages.frame(SystemClock.uptimeMillis())
        assertEquals(listOf(kept[0], Screen.Own(Page.NowPlaying)), nav.pages.pages.toList())
        assertEquals(Page.NowPlaying, nav.top)
    }

    private companion object {
        const val BOUND = 500L
        const val KEY_DOWN = 20L
        const val KEY_UP = 30L
        const val RELEASE = 100L
        const val REPLAY = 116L
    }
}
