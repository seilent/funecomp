package net.seilent.funecomp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funekit.gen.TokBoard
import net.seilent.funekit.kit.motion.MoveEnds
import net.seilent.funekit.kit.motion.MoveForms
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.motion.Overlay
import net.seilent.funekit.kit.motion.PageMove
import net.seilent.funekit.kit.stack.InputGate
import net.seilent.funekit.kit.stack.PageKind
import net.seilent.funekit.kit.stack.PageStack
import net.seilent.funekit.kit.stack.Phase
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.screens.host.MusicEntry
import net.seilent.funekit.screens.settings.SETTINGS
import net.seilent.funekit.screens.settings.SettingsId
const val ONLINE_ART = 0
const val ONLINE_LYRICS = 1
const val ONLINE_SCROBBLING = 2
const val ONLINE_STREAMING = 3

sealed interface Page {
    data object NowPlaying : Page
    data object Home : Page
    data object Music : Page
    data object Queue : Page
    data object Playlists : Page
    data object Settings : Page
    data object Connection : Page
    data object ArtPicked : Page
    data object ArtBlocked : Page
    data object ArtCredits : Page
    data object Firmware : Page
    data object Apps : Page
    data object Update : Page
    data class Online(val pivot: Int = ONLINE_ART) : Page
    data class AutoEq(val slot: String) : Page
    data class Artist(val name: String, val songs: Long? = null) : Page
    data class Album(val key: String, val title: String, val artist: String) : Page
    data class List(val view: Int, val key: String, val name: String) : Page
    data class Eq(val output: Int, val stage: EqStage = EqStage.USER) : Page
    data class Browse(val target: PickFor) : Page
    data class PickPreview(val target: PickFor, val previews: kotlin.collections.List<Preview>, val fromBrowse: Boolean = false) : Page
}

val LocalEntry = staticCompositionLocalOf { "" }

internal val LocalOwn = staticCompositionLocalOf { OwnState() }

internal val LocalOwnStates = staticCompositionLocalOf<OwnStates?> { null }

sealed interface Screen {
    data class Own(val page: Page, val root: Boolean = false) : Screen

    data class Music(val music: MusicEntry) : Screen

    data class Settings(val entry: Long, val id: SettingsId, val pivot: String? = null) : Screen
}

interface NavHooks {
    fun kind(s: Screen): PageKind = PageKind.Plain

    fun pageBack(s: Screen, at: Long): Boolean = (s as? Screen.Own)?.root == true

    fun retargets(s: Screen): Boolean = true

    fun enter(s: Screen) {}

    fun drop(s: Screen) {}

    fun started(t: Turn<Screen>) {}

    fun starting(t: Turn<Screen>) {}

    fun swapped(s: Screen, at: Long) {}

    fun closing(o: Overlay, at: Long) {}

    fun dropped(s: Screen, at: Long) {}

    fun ready(s: Screen): Boolean = true

    fun isNp(s: Screen): Boolean = false

    fun albumOf(s: Screen): Long = -1L

    fun ends(t: Turn<Screen>): MoveEnds = MoveEnds()

    fun popKind(t: Turn<Screen>): MoveKind = MoveKind.T4n
}

@Stable
class Nav(start: List<Page> = listOf(Page.Home, Page.NowPlaying), val gate: InputGate = InputGate()) {
    internal var hooks: NavHooks = object : NavHooks {}
        set(v) {
            field = v
            pages.pages.forEach(v::enter)
        }
    val move = PageMove()
    val pages = PageStack<Screen>(
        MoveForms.board(TokBoard.v1),
        { hooks.kind(it) },
        pageBack = { s, at -> hooks.pageBack(s, at) },
        retargets = { hooks.retargets(it) },
        move = move,
        enter = { hooks.enter(it) },
        drop = { hooks.drop(it) },
        started = { hooks.started(it) },
        starting = { hooks.starting(it) },
        swapped = { s, at -> hooks.swapped(s, at) },
        closing = { o, at -> hooks.closing(o, at) },
        dropped = { s, at -> hooks.dropped(s, at) },
        ready = { hooks.ready(it) },
        isNp = { hooks.isNp(it) },
        gate = gate,
        albumOf = { hooks.albumOf(it) },
    ) { hooks.ends(it) }

    init {
        pages.pages.addAll(screens(start))
    }

    val stack: List<Page>
        get() {
            val kit = pages.pages
            val root = (kit.firstOrNull() as? Screen.Own)?.root == true
            return (if (root) emptyList() else listOf(Page.Home)) + kit.mapNotNull { pageOf(it) }
        }

    val turning: Boolean get() = pages.phase != Phase.Rest

    val top: Page get() = stack.last()

    fun push(p: Page) {
        if (top == p && !pages.moving) return
        pages.touch()
        pages.push(screen(p), MoveKind.T2)
    }

    fun pop(): Boolean {
        if (stack.size <= 1 && !pages.moving) return false
        pages.back { hooks.popKind(it) }
        return true
    }

    fun popPage(): Boolean {
        if (stack.size <= 1 && !pages.moving) return false
        val kit = pages.pages
        pages.pop(hooks.popKind(Turn(MoveKind.T4n, kit.lastOrNull(), kit.getOrNull(kit.lastIndex - 1), popping = true)))
        return true
    }

    fun reset(list: List<Page>) {
        pages.reset(screens(list, pages.pages.filterIsInstance<Screen.Settings>()))
    }

    fun replaceRoot(p: Page) {
        reset(listOf(p) + stack.drop(1))
    }

    fun popTo(p: Page) {
        val i = stack.lastIndexOf(p)
        if (i < 0) {
            push(p)
            return
        }
        if (i == stack.size - 1) return
        reset(stack.take(i + 1))
    }

    private fun screens(list: List<Page>, kept: List<Screen.Settings> = emptyList()): List<Screen> {
        val left = kept.toMutableList()
        fun at(p: Page): Screen = (if (p == Page.Settings) left.removeFirstOrNull() else null) ?: screen(p)
        val first = list.firstOrNull() ?: return emptyList()
        if (first == Page.Home) return list.drop(1).map(::at)
        return listOf(Screen.Own(first, root = true)) + list.drop(1).map(::at)
    }

    private fun screen(p: Page): Screen = if (p == Page.Settings) Screen.Settings(pages.entry(), SettingsId(SETTINGS)) else Screen.Own(p)

    private fun pageOf(s: Screen): Page? = when (s) {
        is Screen.Own -> s.page
        is Screen.Settings -> Page.Settings
        is Screen.Music -> null
    }
}

fun debugPages(name: String): List<Page>? {
    val base = listOf(Page.Home)
    return when (name) {
        "home" -> base
        "nowplaying" -> base + Page.NowPlaying
        "queue" -> base + Page.NowPlaying + Page.Queue
        "music" -> base + Page.Music
        "playlists" -> base + Page.Playlists
        "settings" -> base + Page.Settings
        "eq" -> base + Page.Settings + Page.Eq(0)
        "autoeq" -> base + Page.Settings + Page.Eq(0) + Page.AutoEq(EqSlots.HEADPHONES)
        "connection" -> base + Page.Connection
        "art" -> base + Page.Online()
        "artpicked" -> base + Page.Online() + Page.ArtPicked
        "artblocked" -> base + Page.Online() + Page.ArtBlocked
        "artcredits" -> base + Page.Online() + Page.ArtCredits
        "scrobbling" -> base + Page.Online(ONLINE_SCROBBLING)
        "firmware" -> base + Page.Settings + Page.Firmware
        "lyrics" -> base + Page.Online(ONLINE_LYRICS)
        "online" -> base + Page.Online()
        "streaming" -> base + Page.Online(ONLINE_STREAMING)
        else -> when {
            name.startsWith("artist:") -> base + Page.Music + Page.Artist(name.removePrefix("artist:"))
            name.startsWith("browse:") -> base + Page.Online() + Page.Browse(PickFor(name.removePrefix("browse:")))
            name.startsWith("album:") -> {
                val p = name.removePrefix("album:").split('|')
                base + Page.Music + Page.Album(p[0], p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
            }
            else -> null
        }
    }
}

@Composable
internal fun Pages(nav: Nav, sessions: BrowseSessions, own: OwnStates, content: @Composable (Page) -> Unit) {
    val top = nav.top
    val shownKey = "${nav.stack.lastIndex}/$top"
    val holder = rememberSaveableStateHolder()
    val slots = LocalPressSlots.current
    val kept = remember { HashSet<String>() }
    val keys = nav.stack.mapIndexed { i, p -> "$i/$p" }.toSet()
    SideEffect {
        val drop = kept - keys
        drop.forEach { holder.removeState(it) }
        kept.removeAll(drop)
        kept.addAll(keys)
    }
    DisposableEffect(keys) {
        sessions.sync(nav.stack, keys)
        onDispose {}
    }
    DisposableEffect(nav, sessions) { onDispose { sessions.stopAll() } }
    LaunchedEffect(top) { slots?.reset() }
    val state = (nav.pages.pages.lastOrNull() as? Screen.Own)?.let { own.of(it) } ?: OwnState()
    key(shownKey) { holder.SaveableStateProvider(shownKey) { CompositionLocalProvider(LocalEntry provides shownKey, LocalOwn provides state, LocalOwnStates provides own) { content(top) } } }
}
