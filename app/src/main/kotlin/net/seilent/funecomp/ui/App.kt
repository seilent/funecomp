package net.seilent.funecomp.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalOverscrollFactory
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
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.seilent.funecomp.Grounds
import net.seilent.funecomp.Links
import net.seilent.funecomp.Lyrics
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sources.ArtSources
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.HomeShuffle
import net.seilent.funecomp.state.LibKey
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.Toast as KitToast
import net.seilent.funekit.kit.ToastPlace
import net.seilent.funekit.kit.home.HomeEntry
import net.seilent.funekit.kit.hostGround
import net.seilent.funekit.kit.motion.NpForm
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay as KitOverlay
import net.seilent.funekit.kit.stack.Phase as StackPhase
import net.seilent.funekit.kit.toastPlace
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.screens.host.MenuHost
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.host.MusicModels
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.host.pageModels
import net.seilent.funekit.screens.music.MusicPage
import net.seilent.funekit.screens.music.MusicSource
import net.seilent.funekit.screens.music.hub.musicModel
import net.seilent.funekit.screens.music.lists.playlistsCount

private const val ACCENT_KEY = "accentHue"
private val PENDING = Any()
private const val ACCENT_OFF_KEY = "accentOff"
private const val BACKGROUND_INFO = "works with the screen off"
private const val RECONNECT_INFO = "the link restarts by itself"
private const val DETECTED = "detected"
const val PROMPT_GUARD_MS = 1000L
private const val PAIR = "pair"
private const val CANCEL = "cancel"
private const val MUSIC_SUB = "albums artists playlists songs genres"
private const val NO_LISTS = "now playing saved"
private const val HISTORY_SUB = "recent new"

private class Touch(base: ViewConfiguration, private val slop: Float) : ViewConfiguration by base {
    override val longPressTimeoutMillis: Long get() = Tok.input_keyHoldMs.toLong()
    override val touchSlop: Float get() = slop
}

class Shell(
    val nav: Nav = Nav(),
    val sheet: SheetState = SheetState(),
    val toast: ToastState = ToastState(),
    gated: Boolean = false,
    front: Boolean = true,
) {
    var gated by mutableStateOf(gated)
    var front by mutableStateOf(front)
    var pick by mutableStateOf<PickFor?>(null)
    val keys = KeysFlow()
    var npOpens by mutableIntStateOf(0)
    var npDone by mutableIntStateOf(0)
    val npDue: Boolean get() = npOpens != npDone
    var volumeKey: ((Int) -> Unit)? = null
    var offsetEnd: (() -> Unit)? = null
    var plateShows by mutableIntStateOf(0)
        internal set
    internal var songArts = 0
    internal var newCards = 0
    val shuffle = HomeShuffle()
    val music = MusicModels()
    val hostToast = KitToast()
    val menuHost = MenuHost()
    val models = pageModels { e, p -> musicModel(e, p as MusicPage, music.hub) }
    internal val own = OwnStates()
    internal var host: MusicHost<Screen>? = null
    internal var frame: FrameApp? = null
    internal var arbiter: Arbiter? = null
}

data class HomeItem(override val word: String, override val sub: String, val page: Page) : HomeEntry

fun homeItems(device: DeviceState, link: LinkView, fit: (List<String>) -> String): List<HomeItem> {
    val playlists = device.lib.pages[LibKey(Enums.View.playlists, "")]?.total
    return listOfNotNull(
        HomeItem("music", MUSIC_SUB, Page.Music),
        HomeItem("online", fit(onlinePivots(device)), Page.Online()),
        HomeItem("connection", if (link.phase == Phase.LIVE) link.device ?: device.hello?.board ?: "" else statusText(link), Page.Connection),
        HomeItem("playlists", playlists?.takeIf { it > 0 }?.let { playlistsCount(it.toInt()) } ?: NO_LISTS, Page.Playlists),
        HomeItem("history", HISTORY_SUB, Page.Kit(MusicPage.History)),
        HomeItem("apps", device.appsWord.orEmpty(), Page.Apps).takeIf { device.installer == true },
        HomeItem("settings", fit(settingsPivots(device.schema.rows)), Page.Settings),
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
    picks: List<ArtPicks.Pick> = emptyList(),
    galleryMissing: Set<String> = emptySet(),
    scrobbleLabels: Boolean = true,
    svc: SvcView = SvcView(),
    insets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
    headerDrop: Int = 0,
    ime: WindowInsets = WindowInsets.ime,
    liveDevice: () -> DeviceState = { device },
    detected: Detected? = null,
    apps: AppsView = AppsView(),
    update: UpdateView = UpdateView(),
    player: PlayerView = PlayerView(),
    volume: VolumeLevel = control.level ?: Links.volume,
    music: MusicSource? = control.music ?: Links.music,
) {
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val bleed = Bleed(insets.getLeft(density, dir), insets.getTop(density), insets.getRight(density, dir), insets.getBottom(density))
    val root = Modifier.pointerInput(shell) {
        awaitPointerEventScope {
            while (true) {
                if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) {
                    shell.shuffle.end()
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(root).hostGround().windowInsetsPadding(insets)) {
        val fits = rememberFits(constraints.maxWidth, constraints.maxHeight, headerDrop)
        val ui = fits.boxPage.ui
        val base = LocalViewConfiguration.current
        val touch = remember(base, ui.u) { Touch(base, ui.px(Tok.touchSlop)) }
        val accent = device.settings.values.let { v -> AccentState(accentFor(v[ACCENT_KEY]?.toIntOrNull()), v[ACCENT_OFF_KEY]?.let { it == "on" } ?: (ACCENT_KEY !in v)) }
        val outer = LocalPressSlots.current
        val slots = remember(outer) { outer ?: PressSlots() }
        val held = if (link.everLive && link.phase != Phase.LIVE && !link.installing) (link.board ?: link.device ?: "") to statusText(link) else null
        CompositionLocalProvider(
            LocalStripRoom provides if (held != null) ui.px(Tok.toastHeight) else 0f,
            LocalPressSlots provides slots,
            LocalUi provides ui,
            LocalBleed provides fits.boxPage.bleed(bleed),
            LocalAccent provides accent,
            LocalViewConfiguration provides touch,
            LocalOverscrollFactory provides null,
            LocalSheet provides shell.sheet,
        ) {
            val nav = shell.nav
            val ground = Grounds.wanted(device.settings)
            val grounded = Grounds.known(device) && Ink.scheme == ground
            val still = nav.pages.phase == StackPhase.Rest && !nav.pages.taken && !nav.pages.armed && !shell.sheet.shown
            LaunchedEffect(ground, still) {
                if (still) {
                    while (nav.pages.moving) withFrameMillis {}
                    if (nav.pages.phase == StackPhase.Rest && !nav.pages.taken) Ink.scheme = ground
                }
            }
            val cutAsk = remember(nav) { intArrayOf(-1) }
            SideEffect {
                shell.sheet.page = { if (nav.pages.moving && nav.pages.asked != cutAsk[0]) PENDING else nav.top }
                shell.sheet.stacked = {
                    nav.pages.open(KitOverlay(OverKind.Sheet).also { shell.sheet.kit = it }) {
                        shell.arbiter?.cancel()
                        if (nav.pages.top?.let { s -> shell.host?.isNp(s) } == true) shell.music.np.cancelTouch()
                    }
                }
                shell.sheet.cut = {
                    val busy = nav.pages.moving
                    if (busy) nav.pages.close() else nav.pages.cut()
                    cutAsk[0] = if (busy) -1 else nav.pages.asked
                }
                shell.sheet.ready = { nav.pages.overlay?.moving(nav.pages.clock) != true }
                shell.sheet.settled = { nav.pages.phase == StackPhase.Rest && !(nav.pages.taken && nav.pages.overlay == null) && nav.pages.overlay?.kind != OverKind.Volume && nav.pages.overlay?.kind != OverKind.Dlg }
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
            val ctx = Ctx(device, control, nav, shell.sheet, shell.toast, browse) { current }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val main = remember { Handler(Looper.getMainLooper()) }
            suspend fun ringPlay(s: MusicSource): Boolean {
                val rev = s.player.state.value.queueRevision
                val done = CompletableDeferred<Boolean>()
                val t = shell.shuffle.tap { done.complete(it) }
                control.action(Enums.ActionCmd.shuffleLibrary) { code, _ -> main.post { shell.shuffle.replied(t, code) } }
                return coroutineScope {
                    val land = launch { s.player.state.first { it.queueRevision != rev }.let { p -> shell.shuffle.landed(t, p.playing && p.shuffle) } }
                    done.await().also { land.cancel() }
                }
            }
            LaunchedEffect(Unit) { snapshotFlow { Lyrics.on }.collect { Links.lyricsFetch.value = it } }
            LaunchedEffect(nav.top, nav.pages.armed, shell.sheet.shown, link.phase) {
                if ((nav.top != Page.Home && !nav.pages.armed) || shell.sheet.shown || link.phase != Phase.LIVE) shell.shuffle.end()
            }
            LaunchedEffect(shell.npDue, link.phase, link.device, device.playback.seen) {
                if (shell.npDue && !device.playback.seen && ((link.phase == Phase.STOPPED) || ((link.phase == Phase.NONE) && (link.device == null)))) shell.npDone = shell.npOpens
            }
            LaunchedEffect(shell.sheet.shown) { if (shell.sheet.shown) slots.drop() }
            DisposableEffect(control, shell.hostToast, lifecycle) {
                val sink: (String, String) -> Unit = { line, title -> shell.hostToast.show(SystemClock.uptimeMillis(), line, title) }
                val started = LifecycleEventObserver { _, e ->
                    if (e == Lifecycle.Event.ON_START) control.refusals(sink)
                    if (e == Lifecycle.Event.ON_STOP) {
                        control.refusals(null, sink)
                        slots.reset()
                        shell.shuffle.end()
                    }
                }
                lifecycle.addObserver(started)
                onDispose {
                    lifecycle.removeObserver(started)
                    control.refusals(null, sink)
                }
            }
            LaunchedEffect(shell.gated, link.phase, link.askBattery, link.askReconnect, shell.sheet.shown, nav.pages.overlay, nav.pages.taken, shell.pick, nav.turning, grounded) {
                if (shell.gated && link.phase == Phase.LIVE && nav.pages.overlay?.kind != OverKind.Dlg) {
                    while (nav.pages.moving) withFrameMillis {}
                    shell.gated = false
                    if (nav.top == Page.Connection) {
                        shell.sheet.close()
                        nav.reset(listOf(Page.Home))
                        shell.npOpens++
                    } else {
                        nav.replaceRoot(Page.Home)
                        shell.sheet.restack()
                    }
                }
                if (link.askBattery && link.phase == Phase.LIVE && grounded && !shell.sheet.shown && nav.pages.overlay == null) {
                    shell.sheet.open("background", listOf("allow", "not now"), info = listOf(BACKGROUND_INFO), onDismiss = { control.backgroundLater() }) {
                        if (it == 0) control.allowBackground() else control.backgroundLater()
                    }
                }
                if (link.askReconnect && link.phase == Phase.LIVE && grounded && !shell.sheet.shown && nav.pages.overlay == null) {
                    shell.sheet.open("reconnect after update", listOf("on", "off"), info = listOf(RECONNECT_INFO), onDismiss = { control.reconnect(false) }) {
                        control.reconnect(it == 0)
                    }
                }
                val pick = shell.pick
                if (pick != null && !shell.gated && grounded && !shell.sheet.shown && !nav.pages.taken && !nav.turning) {
                    shell.pick = null
                    control.pickHandled(pick.name)
                    pickSheet(ctx, pick)
                }
            }
            var prompted by remember { mutableStateOf<Detected?>(null) }
            LaunchedEffect(detected) {
                prompted?.takeIf { it != detected }?.let { shell.sheet.closeIf(it) }
            }
            LaunchedEffect(detected, link.phase, link.askBattery, link.askReconnect, shell.sheet.shown, nav.pages.overlay, shell.pick, nav.turning, grounded) {
                val d = detected ?: return@LaunchedEffect
                if (!grounded || shell.sheet.shown || nav.pages.overlay != null || shell.pick != null || nav.turning) return@LaunchedEffect
                if ((link.askBattery || link.askReconnect) && link.phase == Phase.LIVE) return@LaunchedEffect
                prompted = d
                shell.sheet.open(d.name.lowercase(), listOf(PAIR, CANCEL), info = listOf(DETECTED), owner = d, onDismiss = { control.laterBoard(d.address) }, guard = PROMPT_GUARD_MS) {
                    if (it == 0) control.pairBoard(d.address) else control.cancelBoard(d.address)
                }
            }
            val sendIdle = !firmware.holds && updateProgress(update) == null
            var askedIn by remember { mutableStateOf<HelloReply?>(null) }
            LaunchedEffect(link.phase, device.settings, device.schema.rows, shell.front, shell.gated, shell.sheet.shown, nav.pages.overlay, nav.pages.taken, shell.pick, nav.turning, sendIdle, grounded) {
                if (link.phase != Phase.LIVE || !shell.front || shell.gated || shell.sheet.shown || nav.pages.overlay != null || nav.pages.taken || shell.pick != null || nav.turning || !sendIdle || !grounded) return@LaunchedEffect
                val unit = control.autoUpdateDue() ?: return@LaunchedEffect
                control.autoUpdateAsking(true)
                if (autoUpdateAsk(ctx)) {
                    askedIn = device.hello
                    control.autoUpdateOpened(unit)
                } else {
                    control.autoUpdateAsking(false)
                }
            }
            LaunchedEffect(link.phase, device.hello) { if (link.phase != Phase.LIVE || device.hello !== askedIn) autoUpdateEnd(ctx) }
            LaunchedEffect(shell.sheet.shown, shell.sheet.opened) { control.autoUpdateAsking(autoUpdateAsking(ctx)) }
            DisposableEffect(control) { onDispose { control.autoUpdateAsking(false) } }
            SvcSheets(ctx, shell, svc, ime.getBottom(density) > 0)
            if (link.phase == Phase.LIVE) libList(device, control, Enums.View.playlists, "")
            val usbDac = remember { UsbDacOpen() }
            val settingRows = rememberSettingsRows(ctx, firmware, player, liveDevice, usbDac) { shell.host?.typed(it) }
            val notificationRows = remember(control) { NotificationRows(control) }
            val usbDacRows = remember(settingRows) { UsbDacRows(settingRows, liveDevice) }
            UsbDacEffects(ctx, usbDac, settingRows)
            RowEdits(shell)
            val ledRows = rememberLedRows(ctx, settingRows, liveDevice)
            val fit = rememberSubFit(fits.home.scale)
            MusicFrame(ctx, shell, fits, bleed, accent, volume, settingRows, notificationRows, usbDacRows, ledRows, { homeItems(device, link, fit) }, { p, st ->
                when (p) {
                    Page.Connection -> connectionModel(connectionLines(link, control.bonded(), shell.gated, PHONE_APP_PATH, update), st, device)
                    Page.Firmware -> firmwareModel(firmwareItems(ctx, firmware, player) { null }, st)
                    Page.Apps -> appsModel(appItems(ctx, apps), st)
                    Page.Update -> updateModel(updateItems(ctx, update), st)
                    is Page.Online -> onlineModel(st, p.pivot, device, sources, picks.size, blocked.size, credits.size, link.lyrics, scrobbleItems(device, scrobble, scrobbleLabels))
                    Page.ArtPicked -> pickedModel(picks, galleryMissing, st)
                    Page.ArtBlocked -> blockedModel(blocked, st)
                    Page.ArtCredits -> creditsModel(credits, st)
                    is Page.AutoEq -> autoEqModel(st)
                    is Page.Browse -> browseModel(p, st)
                    is Page.PickPreview -> previewModel(fits.of(p).ui, p, st)
                    Page.Notification, Page.UsbDac, Page.Led -> null
                    Page.Home, Page.Music, Page.Playlists, Page.Settings, is Page.Eq, is Page.Kit -> null
                }
            }, device.playback.state.battery ?: -1, music, art, picks, {
                slots.drop()
                shell.shuffle.end()
            }, {
                if (!playRefused(device, shell.toast)) {
                    val host = shell.host
                    if (host?.playOpen(NpForm.Ring) { s -> ringPlay(s) } != true) control.action(Enums.ActionCmd.shuffleLibrary)
                }
            }, {
                InFit(fits.boxPage, bleed) {
                    val sending = sendProgress(firmware, link.installing)
                    val up = nav.pages.overlay
                    val atTop = remember(up, up?.revision) { up != null && toastPlace(up.kind, up.closing, false) == ToastPlace.Top }
                    SendOverlay(shell, sending ?: updateProgress(update), fits.page, bleed) { if (sending != null) control.firmwareStopSend() else control.updateCancel() }
                    Sheet(shell.sheet, remember(ime, insets) { ime.exclude(insets) })
                    Toast(shell.toast, held, (up?.kind == OverKind.Volume) || (up?.kind == OverKind.Dlg) || shell.toast.grid, shell.sheet.shown || atTop || (ime.getBottom(density) > 0), nav.pages.top?.let { s -> shell.host?.isNp(s) } == true)
                }
            }) {
                BackHandler(shell.sheet.shown) {
                    if (shell.sheet.armed) return@BackHandler
                    shell.sheet.close()
                }
                Pages(nav, browse, shell.own) { page ->
                    InFit(fits.of(page), bleed) {
                        when (page) {
                            Page.Home, Page.Music, Page.Playlists, is Page.Kit -> {}
                            Page.Settings, Page.Notification, Page.UsbDac, Page.Led, is Page.Eq -> {}
                            Page.Connection -> ConnectionPage(ctx, link, gated = shell.gated, phoneAppPath = PHONE_APP_PATH, update = update)
                            is Page.Online -> OnlinePage(ctx, page, sources, onSources, credits, onCredit, blocked, picks, scrobble, link.lyrics, scrobbleLabels, shell.keys, svc.held)
                            Page.ArtPicked -> ArtPickedPage(ctx, picks, galleryMissing)
                            Page.ArtBlocked -> ArtBlockedPage(ctx, blocked)
                            Page.ArtCredits -> ArtCreditsPage(ctx, credits, onCredit)
                            Page.Firmware -> FirmwarePage(ctx, firmware, player)
                            Page.Apps -> AppsPage(ctx, apps)
                            Page.Update -> UpdatePage(ctx, update)
                            is Page.AutoEq -> AutoEqPage(ctx, page, remember(ime, insets) { ime.exclude(insets) }, fits.boxPage, bleed) { shell.newCards }
                            is Page.Browse -> BrowsePage(ctx, page, remember(ime, insets) { ime.exclude(insets) })
                            is Page.PickPreview -> PickPreviewPage(ctx, page)
                        }
                    }
                }
            }
        }
    }
}

internal fun Fits.of(p: Page) = when (p) {
    Page.Home -> home
    else -> page
}
