package net.seilent.funecomp.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import net.seilent.funecomp.Links
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sources.ArtSources
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.HomeShuffle
import net.seilent.funecomp.state.LibDelete
import net.seilent.funecomp.state.LibKey
import net.seilent.funecomp.state.ListPlays
import net.seilent.funecomp.state.LyricsFetch
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Toast as KitToast
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay as KitOverlay
import net.seilent.funekit.kit.stack.Phase as StackPhase
import net.seilent.funekit.screens.host.MenuHost
import net.seilent.funekit.screens.host.MusicModels
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.host.pageModels
import net.seilent.funekit.screens.music.MusicPage
import net.seilent.funekit.screens.music.hub.musicModel

private const val ACCENT_KEY = "accentHue"
private val PENDING = Any()
private const val ACCENT_OFF_KEY = "accentOff"
private const val BACKGROUND_INFO = "works with the screen off"
private const val RECONNECT_INFO = "the link restarts by itself"
private const val DETECTED = "detected"
const val PROMPT_GUARD_MS = 1000L
private const val PAIR = "pair"
private const val CANCEL = "cancel"

private class Touch(base: ViewConfiguration, private val slop: Float) : ViewConfiguration by base {
    override val longPressTimeoutMillis: Long get() = Tok.input_keyHoldMs.toLong()
    override val touchSlop: Float get() = slop
}

class Shell(
    val nav: Nav = Nav(),
    val overlay: Overlay = Overlay(),
    val sheet: SheetState = SheetState(),
    val toast: ToastState = ToastState(),
    gated: Boolean = false,
    front: Boolean = true,
) {
    var gated by mutableStateOf(gated)
    var front by mutableStateOf(front)
    var pick by mutableStateOf<PickFor?>(null)
    val keys = KeysFlow()
    var offset by mutableStateOf<OffsetEdit?>(null)
    val shuffle = HomeShuffle()
    val shown = mutableStateMapOf<LibKey, Shown>()
    val marks = mutableStateMapOf<Long, Mark>()
    var stale by mutableStateOf<ListPlays.Tap?>(null)
        private set
    val lists = ListPlays(LIB_PAGE) { stale = it }
    val music = MusicModels()
    val hostToast = KitToast()
    val menuHost = MenuHost()
    val models = pageModels { e, p -> musicModel(e, p as MusicPage, music.hub) }
    internal val own = OwnStates()
    internal var sides: OwnSides? = null
}

private fun deleteKey(p: Page) = when (p) {
    is Page.Album -> LibDelete.albumPage(p.key)
    is Page.Artist -> LibDelete.artistPage(p.name)
    else -> p.toString()
}

fun homeItems(device: DeviceState, link: LinkView): List<HomeItem> {
    val playlists = device.lib.pages[LibKey(Enums.View.playlists, "")]?.total
    val pivots = settingsPivots(device.schema.rows)
    val s = device.playback.state
    val playing = s.title ?: if (link.phase == Phase.LIVE) songs(s.slots ?: 0L) else statusText(link)
    return listOf(
        HomeItem("now playing", playing, Page.NowPlaying),
        HomeItem("music", "artists albums songs", Page.Music),
        HomeItem("connection", if (link.phase == Phase.LIVE) link.device ?: device.hello?.board ?: "" else statusText(link), Page.Connection),
        HomeItem("playlists", if (playlists != null && playlists > 0) (if (playlists == 1L) "1 playlist" else "$playlists playlists") else if (playlists == 0L) "0 playlists" else "", Page.Playlists),
        HomeItem("online", Page.Online(), onlinePivots(device)),
        HomeItem("settings", Page.Settings, pivots),
    )
}

@Composable
fun App(
    device: DeviceState,
    link: LinkView,
    control: Control,
    shell: Shell,
    sources: Sources = ArtSources.DEFAULT,
    onSources: (Sources) -> Unit = {},
    art: BackdropArt? = null,
    credits: List<ArtCache.Entry> = emptyList(),
    onCredit: (ArtCache.Entry) -> Unit = {},
    scrobble: ScrobbleView = ScrobbleView(),
    firmware: FirmwareView = FirmwareView(),
    blocked: List<ArtBlocks.Record> = emptyList(),
    lyrics: LyricsFetch.Show = LyricsFetch.Show.Off,
    picks: List<ArtPicks.Pick> = emptyList(),
    galleryMissing: Set<String> = emptySet(),
    scrobbleLabels: Boolean = true,
    svc: SvcView = SvcView(),
    insets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
    ime: WindowInsets = WindowInsets.ime,
    liveDevice: () -> DeviceState = { device },
    detected: Detected? = null,
    apps: AppsView = AppsView(),
    update: UpdateView = UpdateView(),
    volume: VolumeLevel = Links.volume,
) {
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val bleed = Bleed(insets.getLeft(density, dir), insets.getTop(density), insets.getRight(density, dir), insets.getBottom(density))
    val root = Modifier.pointerInput(shell) {
        awaitPointerEventScope {
            while (true) {
                if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) {
                    shell.shuffle.end()
                    shell.lists.end()
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(root).background(Black).windowInsetsPadding(insets)) {
        val fits = rememberFits(constraints.maxWidth, constraints.maxHeight)
        val ui = fits.page.ui
        val base = LocalViewConfiguration.current
        val touch = remember(base, ui.u) { Touch(base, ui.px(Tok.touchSlop)) }
        val accent = AccentState(accentFor(device.settings.values[ACCENT_KEY]?.toIntOrNull()), device.settings.values[ACCENT_OFF_KEY] == "on")
        val outer = LocalPressSlots.current
        val slots = remember(outer) { outer ?: PressSlots() }
        val held = if (link.everLive && link.phase != Phase.LIVE) (link.board ?: link.device ?: "") to statusText(link) else null
        CompositionLocalProvider(
            LocalStripRoom provides if (held != null) ui.px(Tok.toastHeight) else 0f,
            LocalPressSlots provides slots,
            LocalUi provides ui,
            LocalBleed provides fits.page.bleed(bleed),
            LocalAccent provides accent,
            LocalViewConfiguration provides touch,
            LocalOverscrollFactory provides null,
            LocalSheet provides shell.sheet,
        ) {
            val nav = shell.nav
            val cutAsk = remember(nav) { intArrayOf(-1) }
            SideEffect {
                shell.sheet.page = { if (nav.pages.moving && nav.pages.asked != cutAsk[0]) PENDING else nav.top }
                shell.sheet.stacked = { nav.pages.open(KitOverlay(OverKind.Sheet).also { shell.sheet.kit = it }) }
                shell.sheet.cut = {
                    val busy = nav.pages.moving
                    if (busy) nav.pages.close() else nav.pages.cut()
                    cutAsk[0] = if (busy) -1 else nav.pages.asked
                }
                shell.sheet.ready = { nav.pages.overlay?.moving(nav.pages.clock) != true }
                shell.sheet.settled = { nav.pages.phase == StackPhase.Rest }
            }
            LaunchedEffect(nav.pages) {
                var was: KitOverlay? = null
                var at = shell.sheet.opened
                snapshotFlow { nav.pages.overlay to shell.sheet.opened }.collect { (o, n) ->
                    if (o == null && was != null && n == at && shell.sheet.shown) shell.sheet.closed(dismissed = false)
                    was = o
                    at = n
                }
            }
            val browse = remember(nav) { BrowseSessions() }
            val current by rememberUpdatedState(device)
            val ctx = Ctx(device, control, nav, shell.sheet, shell.toast, browse, shell.lists) { current }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val main = remember { Handler(Looper.getMainLooper()) }
            fun openNowPlaying() {
                if (nav.top == Page.Home && !shell.sheet.shown && nav.pages.overlay == null && !(shell.overlay.visible || shell.overlay.drawn)) nav.push(Page.NowPlaying)
            }
            LaunchedEffect(shell.overlay.shows) {
                slots.drop()
                shell.shuffle.end()
                shell.lists.end()
            }
            LaunchedEffect(nav.top, nav.stack.size, shell.sheet.shown) { shell.lists.page(nav.top, nav.stack.size, shell.sheet.shown) }
            LaunchedEffect(link.phase) { listStep(ctx, shell.lists.link(link.phase == Phase.LIVE)) }
            LaunchedEffect(nav.top, shell.sheet.shown, link.phase) {
                if (nav.top != Page.Home || shell.sheet.shown || link.phase != Phase.LIVE) shell.shuffle.end()
            }
            LaunchedEffect(device.playback.state) { if (shell.shuffle.state(device.playback.state)) openNowPlaying() }
            LaunchedEffect(shell.sheet.shown) { if (shell.sheet.shown) slots.drop() }
            DisposableEffect(control, shell.hostToast, lifecycle) {
                val sink: (String, String) -> Unit = { line, title -> shell.hostToast.show(SystemClock.uptimeMillis(), line, title) }
                val started = LifecycleEventObserver { _, e ->
                    if (e == Lifecycle.Event.ON_START) control.refusals(sink)
                    if (e == Lifecycle.Event.ON_STOP) {
                        control.refusals(null, sink)
                        slots.reset()
                        shell.shuffle.end()
                        shell.lists.stop()
                    }
                }
                lifecycle.addObserver(started)
                onDispose {
                    lifecycle.removeObserver(started)
                    control.refusals(null, sink)
                }
            }
            LaunchedEffect(shell.gated, link.phase, link.askBattery, link.askReconnect, shell.sheet.shown, nav.pages.overlay, shell.pick, nav.turning) {
                if (shell.gated && link.phase == Phase.LIVE) {
                    while (nav.pages.moving) withFrameMillis {}
                    shell.gated = false
                    if (nav.top == Page.Connection) {
                        shell.sheet.close()
                        nav.reset(listOf(Page.Home, Page.NowPlaying))
                    } else {
                        nav.replaceRoot(Page.Home)
                        shell.sheet.restack()
                    }
                }
                if (link.askBattery && link.phase == Phase.LIVE && !shell.sheet.shown && nav.pages.overlay == null) {
                    shell.sheet.open("background", listOf("allow", "not now"), info = listOf(BACKGROUND_INFO), onDismiss = { control.backgroundLater() }) {
                        if (it == 0) control.allowBackground() else control.backgroundLater()
                    }
                }
                if (link.askReconnect && link.phase == Phase.LIVE && !shell.sheet.shown && nav.pages.overlay == null) {
                    shell.sheet.open("reconnect after update", listOf("on", "off"), info = listOf(RECONNECT_INFO), onDismiss = { control.reconnect(false) }) {
                        control.reconnect(it == 0)
                    }
                }
                val pick = shell.pick
                if (pick != null && !shell.gated && !shell.sheet.shown && nav.pages.overlay == null && !nav.turning) {
                    shell.pick = null
                    control.pickHandled(pick.name)
                    pickSheet(ctx, pick)
                }
            }
            var prompted by remember { mutableStateOf<Detected?>(null) }
            LaunchedEffect(detected) {
                prompted?.takeIf { it != detected }?.let { shell.sheet.closeIf(it) }
            }
            LaunchedEffect(detected, link.phase, link.askBattery, link.askReconnect, shell.sheet.shown, nav.pages.overlay, shell.pick, nav.turning, shell.overlay.until) {
                val d = detected ?: return@LaunchedEffect
                if (shell.sheet.shown || nav.pages.overlay != null || shell.pick != null || nav.turning) return@LaunchedEffect
                if ((link.askBattery || link.askReconnect) && link.phase == Phase.LIVE) return@LaunchedEffect
                val wait = shell.overlay.until - SystemClock.uptimeMillis()
                if (wait > 0) delay(wait)
                prompted = d
                shell.sheet.open(d.name.lowercase(), listOf(PAIR, CANCEL), info = listOf(DETECTED), owner = d, onDismiss = { control.laterBoard(d.address) }, guard = PROMPT_GUARD_MS) {
                    if (it == 0) control.pairBoard(d.address) else control.cancelBoard(d.address)
                }
            }
            SvcSheets(ctx, shell, svc, ime.getBottom(density) > 0)
            val asked = shell.sheet.owner as? DeleteAsk
            LaunchedEffect(asked, device.hello, device.lib.snap) {
                if (asked != null && LibDelete.stale(asked, ctx.live())) shell.sheet.closeIf(asked)
            }
            val owed = control.deleteOwed
            LaunchedEffect(owed, device.hello, device.lib.snap, shell.sheet.shown) {
                if (owed != null) control.deleteExits({ nav.stack.map(::deleteKey) }, { shell.sheet.shown }) { nav.pop() }
            }
            if (link.phase == Phase.LIVE) libList(device, control, Enums.View.playlists, "")
            val open = nav.stack.filterIsInstance<Page.List>().mapTo(HashSet()) { LibKey(it.view, it.key) }
            SideEffect { (shell.shown.keys - open).forEach { shell.shown.remove(it) } }
            SideEffect {
                val listed = open.any { it.view == Enums.View.favorites }
                shell.marks.filterValues { it.replied && (if (it.ok) !listed else it.rev != device.lib.rev || it.hello !== device.hello) }.keys.forEach { shell.marks.remove(it) }
            }
            val stale = shell.stale
            LaunchedEffect(stale, if (stale != null) device.lib else null, device.playback.state.card) {
                if (stale == null) return@LaunchedEffect
                shell.lists.asks(device.lib).forEach { control.libGet(it.view, it.parent, it.offset) }
                listStep(ctx, shell.lists.decide(device.lib, device.playback.state.card))
            }
            LaunchedEffect(stale) {
                val t = stale ?: return@LaunchedEffect
                delay(ListPlays.BOUND_MS)
                listStep(ctx, shell.lists.timeout(t))
            }
            val settingRows = rememberSettingsRows(ctx, firmware, liveDevice)
            MusicFrame(nav, shell, fits, accent, volume, settingRows, { homeItems(device, link) }, { p, st ->
                when (p) {
                    Page.Connection -> connectionModel(connectionLines(link, control.bonded(), shell.gated, PHONE_APP_PATH, update), st)
                    Page.Firmware -> firmwareModel(firmwareItems(ctx, firmware) { null }, st)
                    Page.Apps -> appsModel(appItems(ctx, apps), st)
                    Page.Update -> updateModel(updateItems(ctx, update), st)
                    is Page.Online -> onlineModel(st, p.pivot, device, sources, picks.size, blocked.size, credits.size, link.lyrics, scrobbleItems(device, scrobble, scrobbleLabels))
                    Page.ArtPicked -> pickedModel(picks, galleryMissing, st)
                    Page.ArtBlocked -> blockedModel(blocked, st)
                    Page.ArtCredits -> creditsModel(credits, st)
                    is Page.AutoEq -> autoEqModel(st)
                    is Page.Browse -> browseModel(p, st)
                    is Page.Eq -> eqModel(p, device, st)
                    is Page.PickPreview -> previewModel(fits.of(p).ui, p, st)
                    Page.NowPlaying, Page.Home, Page.Music, Page.Queue, Page.Playlists, Page.Settings, is Page.Artist, is Page.Album, is Page.List -> null
                }
            }, device.playback.state.battery ?: -1, {
                slots.drop()
                shell.shuffle.end()
                shell.lists.end()
            }, {
                InFit(fits.volume, bleed) { VolumeOverlay(shell.overlay, device, control) }
                InFit(fits.page, bleed) {
                    Sheet(shell.sheet, remember(ime, insets) { ime.exclude(insets) })
                    Toast(shell.toast, held, shell.overlay.drawn || shell.toast.grid, shell.sheet.shown || ime.getBottom(density) > 0, nav.top == Page.NowPlaying)
                }
            }) {
                BackHandler(shell.sheet.shown) {
                    if (shell.sheet.armed) return@BackHandler
                    if (shell.offset?.back(shell.sheet) != true) shell.sheet.close()
                }
                Pages(nav, browse, shell.own) { page ->
                    InFit(fits.of(page), bleed) {
                        when (page) {
                            Page.NowPlaying -> NowPlaying(device, control, shell.toast, shell.overlay, { nav.pop() }, { nav.push(Page.Queue) }, nav.top == Page.NowPlaying, art, lyrics, liveDevice, shell) { held -> artSheet(ctx, held, picks) }
                            Page.Home -> Home(homeItems(device, link), device.loaded, {
                                if (!playRefused(device, shell.toast)) {
                                    val t = shell.shuffle.tap(liveDevice().playback.state.queueRev)
                                    control.action(Enums.ActionCmd.shuffleLibrary) { code, _ -> main.post { if (shell.shuffle.replied(t, code)) openNowPlaying() } }
                                }
                            }) { nav.push(it) }
                            Page.Music -> Music(ctx)
                            Page.Queue -> Queue(ctx)
                            Page.Playlists -> Playlists(ctx)
                            Page.Settings -> {}
                            Page.Connection -> ConnectionPage(ctx, link, gated = shell.gated, phoneAppPath = PHONE_APP_PATH, update = update)
                            is Page.Online -> OnlinePage(ctx, page, sources, onSources, credits, onCredit, blocked, picks, scrobble, link.lyrics, scrobbleLabels, shell.keys, svc.held)
                            Page.ArtPicked -> ArtPickedPage(ctx, picks, galleryMissing)
                            Page.ArtBlocked -> ArtBlockedPage(ctx, blocked)
                            Page.ArtCredits -> ArtCreditsPage(ctx, credits, onCredit)
                            Page.Firmware -> FirmwarePage(ctx, firmware)
                            Page.Apps -> AppsPage(ctx, apps)
                            Page.Update -> UpdatePage(ctx, update)
                            is Page.AutoEq -> AutoEqPage(ctx, page, remember(ime, insets) { ime.exclude(insets) })
                            is Page.Artist -> ArtistDetail(ctx, page)
                            is Page.Album -> AlbumDetail(ctx, page)
                            is Page.List -> ListPage(ctx, page, shell.shown, shell.marks)
                            is Page.Eq -> EqPage(ctx, page)
                            is Page.Browse -> BrowsePage(ctx, page, remember(ime, insets) { ime.exclude(insets) })
                            is Page.PickPreview -> PickPreviewPage(ctx, page)
                        }
                    }
                }
            }
        }
    }
}

internal val Fits.volume get() = np

internal fun Fits.of(p: Page) = when (p) {
    Page.Home -> home
    Page.NowPlaying -> np
    else -> page
}
