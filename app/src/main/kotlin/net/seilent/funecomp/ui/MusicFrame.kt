package net.seilent.funecomp.ui

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.currentRecomposeScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.seilent.funecomp.Links
import net.seilent.funecomp.Remote
import net.seilent.funecomp.linkapi.LinkLibrary
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibDelete
import net.seilent.funecomp.windowCarry
import net.seilent.funekit.api.Kind
import net.seilent.funekit.kept
import net.seilent.funekit.kit.Band
import net.seilent.funekit.kit.Covers
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.Play
import net.seilent.funekit.kit.StatusState
import net.seilent.funekit.kit.Toast as KitToast
import net.seilent.funekit.kit.chromeOf
import net.seilent.funekit.kit.groundBands
import net.seilent.funekit.kit.motion.MoveEnds
import net.seilent.funekit.kit.motion.MoveForms
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay
import net.seilent.funekit.kit.pageStatus
import net.seilent.funekit.kit.rememberCovers
import net.seilent.funekit.kit.rememberStatusInk
import net.seilent.funekit.kit.stack.HomeSide
import net.seilent.funekit.kit.stack.MovePaint
import net.seilent.funekit.kit.stack.MoveStatus
import net.seilent.funekit.kit.stack.PageKind
import net.seilent.funekit.kit.stack.PageLayer
import net.seilent.funekit.kit.stack.PageSide
import net.seilent.funekit.kit.stack.Phase
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.kit.stack.watchHeld
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.kit.touch.Gesture
import net.seilent.funekit.kit.touch.Swipe
import net.seilent.funekit.kit.touch.Swipes
import net.seilent.funekit.kit.touch.arbiter
import net.seilent.funekit.screens.host.MusicApp
import net.seilent.funekit.screens.host.MusicEntry
import net.seilent.funekit.screens.host.MusicEnv
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.host.PhoneSession
import net.seilent.funekit.screens.host.Shown
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.host.rememberMusicHost
import net.seilent.funekit.screens.music.MusicSource
import net.seilent.funekit.screens.music.overlay.SheetDelete
import net.seilent.funekit.screens.music.overlay.SheetExtra
import net.seilent.funekit.screens.music.overlay.SheetKind
import net.seilent.funekit.screens.music.overlay.SheetTarget
import net.seilent.funekit.screens.music.pivotBy
import net.seilent.funekit.screens.music.pivotPan
import net.seilent.funekit.screens.music.pivotSwitch
import net.seilent.funekit.screens.settings.HeaderLook
import net.seilent.funekit.screens.settings.SETTINGS
import net.seilent.funekit.screens.settings.SettingsId
import net.seilent.funekit.screens.settings.SettingsPage
import net.seilent.funekit.screens.settings.SettingsRows
import net.seilent.funekit.screens.settings.SettingsScreen

class FrameApp(
    private val homeItem: () -> List<String>,
    private val cancelled: () -> Unit,
    override val settingsPages: List<SettingsPage> = emptyList(),
    private val delete: (SheetTarget) -> SheetDelete? = { null },
    private val extras: (SheetTarget) -> List<SheetExtra> = { emptyList() },
) : MusicApp<Screen> {
    override fun music(s: Screen): MusicEntry? = (s as? Screen.Music)?.music

    override fun screen(e: MusicEntry): Screen = Screen.Music(e)

    override fun homeHas(word: String): Boolean = word == MUSIC || word == PLAYLISTS || word == SETTINGS

    override fun homeItem(word: String): Int = homeItem().indexOf(word)

    override fun homeBusy(now: Long): Boolean = false

    override fun homeLand() {}

    override fun homeFront(): Boolean = false

    override fun liftRow(top: Screen?): Int? = null

    override fun cancel(top: Screen?) = cancelled()

    override val phone: StateFlow<PhoneSession?> = MutableStateFlow(null)

    override fun settings(s: Screen): SettingsScreen? = (s as? Screen.Settings)?.let { SettingsScreen(it.entry, it.id, it.pivot) }

    override fun sheetDelete(t: SheetTarget): SheetDelete? = delete(t)

    override fun sheetExtras(t: SheetTarget): List<SheetExtra> = extras(t)

    override fun log(line: String) {
        Log.i(Remote.TAG, line)
    }

    private companion object {
        const val MUSIC = "music"
        const val PLAYLISTS = "playlists"
    }
}

private fun sheetDelete(ctx: Ctx, src: MusicSource?, toast: KitToast, t: SheetTarget): SheetDelete? {
    val lib = src?.library as? LinkLibrary ?: return null
    val (store, session) = ctx.control.deleteTarget() ?: return null
    val album = t.kind == SheetKind.Album
    val row = if (album) lib.row(t.generation, Kind.Album, t.id) else t.track?.let { LibRow(t.title, 1, it, null) }
    val ask = row?.let { LibDelete.ask(ctx.live(), it, album, store, session, ctx.control.deleteWaiting) } ?: return null
    val confirm = KitConfirm(ctx.control, ask) { toast.show(SystemClock.uptimeMillis(), DeviceState.CONFIRM, ask.name) }
    return SheetDelete((ask.count ?: 1L).toInt(), if (album) lib.albumArtist(t.generation, t.id) else null, confirm::press)
}

private fun sheetExtras(ctx: Ctx, src: MusicSource?, t: SheetTarget): List<SheetExtra> {
    if (t.kind != SheetKind.Artist) return emptyList()
    val mbid = (src?.library as? LinkLibrary)?.row(t.generation, Kind.Artist, t.id)?.mbid
    val target = PickFor(t.title, mbid, library = true)
    return listOf(SheetExtra(PICK_IMAGE) { pickExtra(ctx, target) })
}

private class HostHooks(private val host: MusicHost<Screen>, private val paint: MovePaint, private val nav: Nav, private val own: OwnSides, private val sheet: SheetState, private val fits: () -> Fits) : NavHooks {
    override fun kind(s: Screen): PageKind = host.kind(s) ?: (s as? Screen.Own)?.let { own.kind(it.page) } ?: PageKind.Plain

    override fun pageBack(s: Screen, at: Long): Boolean = (s as? Screen.Own)?.root == true || host.pageBack(s)

    override fun retargets(s: Screen): Boolean = host.retargets(s)

    override fun enter(s: Screen) = host.enter(s)

    override fun drop(s: Screen) {
        host.drop(s)
        own.states.drop(s)
    }

    override fun started(t: Turn<Screen>) = host.started(t)

    override fun starting(t: Turn<Screen>) = host.starting(t)

    override fun swapped(s: Screen, at: Long) = host.swapped(s, at)

    override fun closing(o: Overlay, at: Long) {
        host.closing(o)
        if (o === sheet.kit && sheet.shown) sheet.closed(dismissed = true)
    }

    override fun dropped(s: Screen, at: Long) = host.dropped(s, at)

    override fun ready(s: Screen): Boolean = host.ready(s) ?: true

    override fun isNp(s: Screen): Boolean = host.isNp(s)

    override fun albumOf(s: Screen): Long = host.albumOf(s)

    override fun ends(t: Turn<Screen>): MoveEnds {
        val f = fits()
        fun side(s: Screen?, leaving: Boolean): PageSide? = when (s) {
            null -> null
            is Screen.Music, is Screen.Settings -> host.side(s)?.let { PageSide(if (host.isNp(s)) f.np.scale else f.page.scale, it) }
            is Screen.Own -> f.of(s.page).let { fit -> own.paint(s, fit, leaving && !t.popping)?.let { PageSide(fit.scale, it) } }
        }
        return paint.ends(t, own.home(f.home), side(t.from, true), side(t.to, false), nav.pages.forms)
    }

    override fun popKind(t: Turn<Screen>): MoveKind = host.popKind(t)
}

internal class OwnSides(private val measurer: TextMeasurer, private val fonts: FontFamily.Resolver, private val density: Density, private val covers: Covers?, val states: OwnStates) {
    var model: (Page, OwnState) -> OwnModel? = { _, _ -> null }
    var homeItems: () -> List<HomeItem> = { emptyList() }
    var bands: List<Band> = emptyList()
    var accent: Color = Ink.white
    var accentOff = false
    var fits: Fits? = null

    fun kind(p: Page): PageKind = ownKind(p)

    fun paint(s: Screen.Own, fit: Fit, lit: Boolean): OwnPaint? {
        val st = states.of(s)
        val m = model(s.page, st) ?: return null
        val chrome = chromeOf(measurer, fonts, fit.scale, density, m.header, m.pivots, covers).also {
            it.headerPen = m.headerX
            it.headerAlpha = m.headerAlpha
            if (m.pivots.isNotEmpty()) it.select(m.pivot)
        }
        val item = homeItems().indexOfFirst { it.page == s.page }
        return OwnPaint(fit.ui, m, ink(fit), chrome, ownKind(s.page), item, bands, accent, st.index, st.offset, if (lit) st.focus else -1)
    }

    fun paintOf(s: Screen.Own): OwnPaint? = fits?.let { paint(s, it.of(s.page), false) }

    fun home(fit: Fit): HomeSide? = states.home?.let { HomeSide(fit.scale, OwnHome(fit.ui, it, ink(fit)), it.column.value / fit.scale.stdPpu) }

    private fun ink(fit: Fit) = OwnInk(fit.ui, measurer, fonts, density, covers, accentOff)
}

@Composable
internal fun MusicFrame(ctx: Ctx, shell: Shell, fits: Fits, accent: AccentState, volume: VolumeLevel, settings: SettingsRows, homeItems: () -> List<HomeItem>, model: (Page, OwnState) -> OwnModel?, battery: Int, src: MusicSource?, cancel: () -> Unit, over: @Composable () -> Unit, pages: @Composable () -> Unit) {
    val nav = ctx.nav
    val measurer = rememberTextMeasurer()
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val covers = rememberCovers()
    val page = fits.page.scale
    val a = remember(page.touchPpu) { Arbiter(page) }
    val bands = remember(page.heightPx, accent.off) { groundBands(page.heightPx, accent.off) }
    val grid = remember(page) { page.kept() }
    val scope = currentRecomposeScope
    val now = LocalUptime.current
    val poke = remember(scope) { { scope.invalidate() } }
    val toast = shell.hostToast
    val jump = remember { Overlay(OverKind.Jump) }
    val menuHost = shell.menuHost
    val paint = remember(nav) { MovePaint(nav.move) }
    val homeNow by rememberUpdatedState(homeItems)
    val ctxNow by rememberUpdatedState(ctx)
    val srcNow by rememberUpdatedState(src)
    val app = remember(settings) {
        FrameApp({ homeNow().map { it.name } }, cancel, listOf(SettingsPage(SettingsId(SETTINGS), settings, HeaderLook.Settings)), { sheetDelete(ctxNow, srcNow, toast, it) }) { sheetExtras(ctxNow, srcNow, it) }
    }
    val own = remember(measurer, fonts, density, covers) { OwnSides(measurer, fonts, density, covers, shell.own) }
    SideEffect {
        own.model = model
        own.homeItems = homeItems
        own.bands = bands
        own.accent = accent.hue
        own.accentOff = accent.off
        own.fits = fits
        shell.sides = own
    }
    val ink = if (accent.off) Ink.white else accent.hue
    val env = MusicEnv(page, fits.np.scale, measurer, fonts, density, covers, bands, ink, accent.off, a, now, poke, grid)
    val host = rememberMusicHost(app, shell.music, shell.models, env, src, null, volume, toast, jump, menuHost, paint)
    val fitsNow by rememberUpdatedState(fits)
    remember(nav, host, own) {
        host.stack = nav.pages
        nav.hooks = HostHooks(host, paint, nav, own, shell.sheet) { fitsNow }
        shell.host = host
    }
    LaunchedEffect(host) {
        var hello = ctxNow.device.hello
        var snap = ctxNow.device.lib.snap
        var card = hello?.let { ctxNow.control.deleteTarget()?.first to it.bootId }
        snapshotFlow { ctxNow.device }.collect { d ->
            if (d.hello === hello && d.lib.snap == snap) return@collect
            hello = d.hello
            snap = d.lib.snap
            val now = d.hello?.let { ctxNow.control.deleteTarget()?.first to it.bootId }
            host.closeLibrarySheets(newCard = now != null && card != null && now != card)
            if (now != null) card = now
        }
    }
    SideEffect {
        nav.pages.forms = MoveForms.board(page.board)
        host.applied()
    }
    host.StackClock { MoveKind.T4n }
    val status = remember { StatusState("", -1, false, Play.None, false, -1, -1) }
    val homeInk = rememberStatusInk(status, fits.home.scale, pageStatus())
    val pageInk = rememberStatusInk(status, page, pageStatus())
    val heldTarget by rememberUpdatedState { o: Offset -> host.heldTarget(nav.pages.turn?.from, o) ?: false }
    val heldSlop by rememberUpdatedState(a.slop)
    SideEffect {
        nav.gate.carry = { x, y -> windowCarry(page.left, paint.carry(x - page.left, y, nav.pages.clock)) }
        nav.gate.holds = { ev -> nav.pages.hold(ev.eventTime, heldTarget(Offset(ev.x - page.left, ev.y)), Gesture.Edge.None) }
        shell.volumeKey = { d ->
            if (!shell.sheet.shown) {
                shell.plateShows++
                if (nav.pages.overlay?.kind == OverKind.Volume) host.volPress(d) else host.openVolume(now())
            }
        }
    }
    DisposableEffect(nav.gate) {
        onDispose {
            nav.gate.carry = null
            nav.gate.holds = null
            shell.volumeKey = null
        }
    }
    val rest = nav.pages.phase == Phase.Rest
    val pivotTop = host.pivot(nav.pages.top)
    val npOn = nav.pages.top?.let(host::isNp) == true
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(npOn, lifecycle) {
        if (!npOn) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            Links.npShown.value = true
            try {
                awaitCancellation()
            } finally {
                Links.npShown.value = false
            }
        }
    }
    val swipes = Swipes(
        edges = false,
        bottom = false,
        turn = pivotTop != null || npOn,
        acts = { s -> (s == Swipe.Left || s == Swipe.Right) && (pivotTop == null || pivotTop.first.canSwitch(pivotBy(s))) },
        pan = if (npOn) host.npPan else pivotTop?.let { (pm, c) -> pivotPan(pm, c, { page.ppu }, now) { nav.pages.phase == Phase.Rest && nav.pages.overlay == null } },
        onSwipe = { s, _ ->
            if (pivotTop != null && nav.pages.phase == Phase.Rest && pivotBy(s) != 0 && pivotTop.first.canSwitch(pivotBy(s))) {
                pivotSwitch(pivotTop.first, pivotTop.second, pivotTop.first.pivot + pivotBy(s), now())
            } else if (npOn && nav.pages.phase == Phase.Rest) {
                host.skip(s)
            }
        },
    )
    Box(
        Modifier.fillMaxSize().pointerInput(nav.pages, page.left) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                host.down()
                var up: Long? = null
                var upX: Float? = null
                try {
                    if (nav.pages.moving || nav.pages.heldTap(d.uptimeMillis)) watchHeld(nav.pages, d, heldSlop, heldTarget(Offset(d.position.x - page.left, d.position.y)), Gesture.Edge.None, host.popKind)
                    var e = currentEvent
                    while (e.changes.any { it.pressed }) e = awaitPointerEvent(PointerEventPass.Initial)
                    up = e.changes.maxOfOrNull { it.uptimeMillis }
                    upX = e.changes.firstOrNull()?.position?.x?.minus(page.left)
                } finally {
                    host.up(up ?: now(), upX)
                }
            }
        },
    ) {
        PageLayer(visible = rest, frozen = !rest) { pages() }
        Box(Modifier.offset { IntOffset(page.left, 0) }.then(if (nav.pages.top.let { it is Screen.Settings || it is Screen.Music }) Modifier.arbiter(a, swipes) else Modifier)) {
            val kit = nav.pages.pages
            val modal = nav.pages.overlay?.let { it.kind == OverKind.Sheet || it.kind == OverKind.Dlg } == true
            val turn = nav.pages.turn
            val shown = listOfNotNull(kit.lastOrNull(), turn?.from, turn?.to).distinct().filter { it !is Screen.Own }.associateWith { s -> (rest && s === kit.lastOrNull() && !nav.pages.jumpSettled).let { Shown(it, !it || modal) } }
            Box(Modifier.graphicsLayer { alpha = if (nav.pages.overlay === jump && !nav.pages.jumpSettled) jump.jumpLook(nav.pages.clock).page else 1f }) {
                host.SettingsPages(shown)
                host.MusicPages(shown, status)
            }
            host.MoveCanvas(painter = !rest && nav.pages.turn != null, status = MoveStatus(homeInk, pageInk, ink, accent.off))
            host.JumpHost({ null }, { _, _ -> })
            host.MenuOverlayHost()
            host.VolumeHost()
        }
        over()
        Box(Modifier.offset { IntOffset(page.left, 0) }) { host.ToastHost(hidden = nav.pages.overlay?.kind == OverKind.Volume) }
    }
}
