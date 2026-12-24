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
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funekit.api.Listing
import net.seilent.funekit.gen.TokBoard
import net.seilent.funekit.kit.motion.MoveEnds
import net.seilent.funekit.kit.motion.MoveForms
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.motion.Overlay
import net.seilent.funekit.kit.motion.PageMove
import net.seilent.funekit.kit.stack.InputGate
import net.seilent.funekit.kit.stack.NO_ALBUM
import net.seilent.funekit.kit.stack.PageKind
import net.seilent.funekit.kit.stack.PageStack
import net.seilent.funekit.kit.stack.Phase
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.screens.eq.EqId
import net.seilent.funekit.screens.host.MusicEntry
import net.seilent.funekit.screens.music.MusicPage
import net.seilent.funekit.screens.settings.SETTINGS
import net.seilent.funekit.screens.settings.SettingsId
const val ONLINE_ART = 0
const val ONLINE_LYRICS = 1
const val ONLINE_SCROBBLING = 2
const val ONLINE_STREAMING = 3
private const val EQ_HEADER = "eq"
private const val CORRECTION_HEADER = "correction eq"
private const val HEADPHONES_PIVOT = "jack"

internal fun eqHeader(stage: EqStage): String = if (stage == EqStage.CORRECTION) CORRECTION_HEADER else EQ_HEADER

sealed interface Page {
    data object Home : Page
    data object Music : Page
    data object Playlists : Page
    data object Settings : Page
    data object Connection : Page
    data object Notification : Page
    data object UsbDac : Page
    data class RowPage(val name: String) : Page
    data object ArtPicked : Page
    data object ArtBlocked : Page
    data object ArtCredits : Page
    data object Firmware : Page
    data object Apps : Page
    data object Update : Page
    data class Online(val pivot: Int = ONLINE_ART) : Page
    data class AutoEq(val slot: String) : Page
    data class Kit(val page: MusicPage) : Page
    data class Eq(val pivot: String?, val stage: EqStage = EqStage.USER) : Page
    data class Browse(val target: PickFor) : Page
    data class PickPreview(val target: PickFor, val previews: kotlin.collections.List<Preview>, val fromBrowse: Boolean = false) : Page
}

val LocalEntry = staticCompositionLocalOf { "" }

internal val LocalOwn = staticCompositionLocalOf { OwnState() }

sealed interface Screen {
    data class Own(val page: Page, val root: Boolean = false) : Screen

    data class Music(val music: MusicEntry) : Screen

    data class Settings(val entry: Long, val id: SettingsId, val pivot: String? = null) : Screen

    data class Eq(val entry: Long, val id: EqId, val pivot: String? = null) : Screen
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

    fun landed() {}

    fun ready(s: Screen): Boolean = true

    fun isNp(s: Screen): Boolean = false

    fun albumOf(s: Screen): Long = NO_ALBUM

    fun found(s: Screen): Boolean = true

    fun ends(t: Turn<Screen>): MoveEnds = MoveEnds()

    fun popKind(t: Turn<Screen>): MoveKind = MoveKind.T4n
}

@Stable
class Nav(start: List<Page> = listOf(Page.Home), val gate: InputGate = InputGate()) {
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
        landed = { hooks.landed() },
        ready = { hooks.ready(it) },
        isNp = { hooks.isNp(it) },
        gate = gate,
        albumOf = { hooks.albumOf(it) },
        found = { hooks.found(it) },
    ) { hooks.ends(it) }

    init {
        pages.pages.addAll(screens(start))
    }

    val stack: List<Page>
        get() {
            val kit = pages.pages
            val root = (kit.firstOrNull() as? Screen.Own)?.root == true
            return (if (root) emptyList() else listOf(Page.Home)) + kit.map(::pageOf)
        }

    val turning: Boolean get() = pages.phase != Phase.Rest

    val top: Page get() = stack.last()

    fun push(p: Page, kind: MoveKind = MoveKind.T2) {
        if (top == p && !pages.moving) return
        pages.touch()
        pages.push(screen(p), kind)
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

    fun off(d: DeviceState): Boolean = when (val p = (pages.top as? Screen.Music)?.music?.page) {
        MusicPage.Playlists -> d.playlistsOff
        is MusicPage.ListView -> d.playlistsOff && p.listing is Listing.PlaylistTracks
        MusicPage.History -> d.historyOff
        else -> false
    }

    fun reset(list: List<Page>) {
        pages.reset(screens(list, pages.pages.filter { it !is Screen.Own }))
    }

    fun replaceRoot(p: Page) {
        reset(listOf(p) + stack.drop(1))
    }

    private fun screens(list: List<Page>, kept: List<Screen> = emptyList()): List<Screen> {
        val left = kept.toMutableList()
        fun at(p: Page): Screen = left.firstOrNull { pageOf(it) == p }?.also { left.remove(it) } ?: screen(p)
        val first = list.firstOrNull() ?: return emptyList()
        if (first == Page.Home) return list.drop(1).map(::at)
        return listOf(Screen.Own(first, root = true)) + list.drop(1).map(::at)
    }

    private fun screen(p: Page): Screen = when (p) {
        Page.Settings -> Screen.Settings(pages.entry(), SettingsId(SETTINGS))
        Page.Notification -> Screen.Settings(pages.entry(), SettingsId(NOTIFICATION))
        Page.UsbDac -> Screen.Settings(pages.entry(), SettingsId(USB_DAC_HEADER))
        is Page.RowPage -> Screen.Settings(pages.entry(), SettingsId(p.name))
        Page.Music -> Screen.Music(MusicEntry(pages.entry(), MusicPage.Hub))
        Page.Playlists -> Screen.Music(MusicEntry(pages.entry(), MusicPage.Playlists))
        is Page.Kit -> Screen.Music(MusicEntry(pages.entry(), p.page))
        is Page.Eq -> Screen.Eq(pages.entry(), EqId(eqHeader(p.stage)), p.pivot)
        else -> Screen.Own(p)
    }

    private fun pageOf(s: Screen): Page = when (s) {
        is Screen.Own -> s.page
        is Screen.Settings -> when (s.id.header) {
            NOTIFICATION -> Page.Notification
            USB_DAC_HEADER -> Page.UsbDac
            in ROW_PAGES -> Page.RowPage(s.id.header)
            else -> Page.Settings
        }
        is Screen.Eq -> Page.Eq(s.pivot, EqStage.entries.first { eqHeader(it) == s.id.header })
        is Screen.Music -> when (val p = s.music.page) {
            MusicPage.Hub -> Page.Music
            MusicPage.Playlists -> Page.Playlists
            else -> Page.Kit(p)
        }
    }
}

fun debugPages(name: String): List<Page>? {
    val base = listOf(Page.Home)
    return when (name) {
        "home" -> base
        "nowplaying" -> base + Page.Kit(MusicPage.NowPlaying)
        "music" -> base + Page.Music
        "playlists" -> base + Page.Playlists
        "settings" -> base + Page.Settings
        "eq" -> base + Page.Settings + Page.Eq(HEADPHONES_PIVOT)
        "autoeq" -> base + Page.Settings + Page.Eq(HEADPHONES_PIVOT) + Page.AutoEq(EqSlots.HEADPHONES)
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
            name.startsWith("browse:") -> base + Page.Online() + Page.Browse(PickFor(name.removePrefix("browse:")))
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
    key(shownKey) { holder.SaveableStateProvider(shownKey) { CompositionLocalProvider(LocalEntry provides shownKey, LocalOwn provides state) { content(top) } } }
}
