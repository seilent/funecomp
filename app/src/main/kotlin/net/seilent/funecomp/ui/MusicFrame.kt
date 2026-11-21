package net.seilent.funecomp.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.currentRecomposeScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.seilent.funekit.kept
import net.seilent.funekit.kit.Toast
import net.seilent.funekit.kit.groundBands
import net.seilent.funekit.kit.motion.MoveEnds
import net.seilent.funekit.kit.motion.MoveForms
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay
import net.seilent.funekit.kit.rememberCovers
import net.seilent.funekit.kit.stack.MovePaint
import net.seilent.funekit.kit.stack.PageKind
import net.seilent.funekit.kit.stack.PageSide
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.screens.host.MenuHost
import net.seilent.funekit.screens.host.MusicApp
import net.seilent.funekit.screens.host.MusicEntry
import net.seilent.funekit.screens.host.MusicEnv
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.host.PhoneSession
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.host.rememberMusicHost

class FrameApp(private val homeItem: () -> List<String>, private val cancelled: () -> Unit) : MusicApp<Screen> {
    override fun music(s: Screen): MusicEntry? = (s as? Screen.Music)?.music

    override fun screen(e: MusicEntry): Screen = Screen.Music(e)

    override fun homeHas(word: String): Boolean = word == MUSIC || word == PLAYLISTS

    override fun homeItem(word: String): Int = homeItem().indexOf(word)

    override fun homeBusy(now: Long): Boolean = false

    override fun homeLand() {}

    override fun homeFront(): Boolean = false

    override fun liftRow(top: Screen?): Int? = null

    override fun cancel(top: Screen?) = cancelled()

    override val phone: StateFlow<PhoneSession?> = MutableStateFlow(null)

    private companion object {
        const val MUSIC = "music"
        const val PLAYLISTS = "playlists"
    }
}

private class HostHooks(private val host: MusicHost<Screen>, private val paint: MovePaint, private val nav: Nav, private val fits: () -> Fits) : NavHooks {
    override fun kind(s: Screen): PageKind = host.kind(s) ?: PageKind.Plain

    override fun pageBack(s: Screen, at: Long): Boolean = (s as? Screen.Own)?.root == true || host.pageBack(s)

    override fun retargets(s: Screen): Boolean = host.retargets(s)

    override fun enter(s: Screen) = host.enter(s)

    override fun drop(s: Screen) = host.drop(s)

    override fun started(t: Turn<Screen>) = host.started(t)

    override fun starting(t: Turn<Screen>) = host.starting(t)

    override fun swapped(s: Screen, at: Long) = host.swapped(s, at)

    override fun dropped(s: Screen, at: Long) = host.dropped(s, at)

    override fun ready(s: Screen): Boolean = host.ready(s) ?: true

    override fun isNp(s: Screen): Boolean = host.isNp(s)

    override fun albumOf(s: Screen): Long = host.albumOf(s)

    override fun ends(t: Turn<Screen>): MoveEnds {
        val f = fits()
        fun side(s: Screen?) = s?.let { host.side(it) }?.let { PageSide(if (host.isNp(s)) f.np.scale else f.page.scale, it) }
        return paint.ends(t, null, side(t.from), side(t.to), nav.pages.forms)
    }

    override fun popKind(t: Turn<Screen>): MoveKind = host.popKind(t)
}

@Composable
fun MusicFrame(nav: Nav, shell: Shell, fits: Fits, accent: AccentState, volume: VolumeLevel, homeWords: () -> List<String>, cancel: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val covers = rememberCovers()
    val page = fits.page.scale
    val a = remember(page.touchPpu) { Arbiter(page) }
    val bands = remember(page.heightPx, accent.off) { groundBands(page.heightPx, accent.off) }
    val grid = remember(page) { page.kept() }
    val scope = currentRecomposeScope
    val now = remember { { SystemClock.uptimeMillis() } }
    val poke = remember(scope) { { scope.invalidate() } }
    val toast = remember { Toast() }
    val jump = remember { Overlay(OverKind.Jump) }
    val menuHost = remember { MenuHost() }
    val paint = remember(nav) { MovePaint(nav.move) }
    val app = remember { FrameApp(homeWords, cancel) }
    val env = MusicEnv(page, fits.np.scale, measurer, fonts, density, covers, bands, accent.hue, accent.off, a, now, poke, grid)
    val host = rememberMusicHost(app, shell.music, shell.models, env, null, null, volume, toast, jump, menuHost, paint)
    val fitsNow by rememberUpdatedState(fits)
    remember(nav, host) {
        host.stack = nav.pages
        nav.hooks = HostHooks(host, paint, nav) { fitsNow }
    }
    SideEffect {
        nav.pages.forms = MoveForms.board(page.board)
        host.applied()
    }
    host.StackClock { MoveKind.T4n }
}
