package net.seilent.funecomp.ui

import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.currentRecomposeScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import net.seilent.funecomp.DriveSeam
import net.seilent.funecomp.KitPhoneLyrics
import net.seilent.funecomp.Links
import net.seilent.funecomp.LyricPicks
import net.seilent.funecomp.Remote
import net.seilent.funecomp.linkapi.LinkLibrary
import net.seilent.funecomp.linkapi.LinkLyrics
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.EqStage
import net.seilent.funecomp.state.LibDelete
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funecomp.windowCarry
import net.seilent.funekit.Platform
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.LyricSearch
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.kept
import net.seilent.funekit.kit.Band
import net.seilent.funekit.kit.Covers
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.Play
import net.seilent.funekit.kit.StatusState
import net.seilent.funekit.kit.Toast as KitToast
import net.seilent.funekit.kit.art.AndroidImages
import net.seilent.funekit.kit.chromeOf
import net.seilent.funekit.kit.groundBands
import net.seilent.funekit.kit.home.HomeEntry
import net.seilent.funekit.kit.motion.MoveEnds
import net.seilent.funekit.kit.motion.MoveForms
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.motion.Overlay
import net.seilent.funekit.kit.proj.matrix
import net.seilent.funekit.kit.pxSize
import net.seilent.funekit.kit.rememberCovers
import net.seilent.funekit.kit.stack.HomeSide
import net.seilent.funekit.kit.stack.MovePaint
import net.seilent.funekit.kit.stack.PageKind
import net.seilent.funekit.kit.stack.PageLayer
import net.seilent.funekit.kit.stack.PageSide
import net.seilent.funekit.kit.stack.Phase
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.kit.stack.press
import net.seilent.funekit.kit.stack.watchHeld
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.kit.touch.Gesture
import net.seilent.funekit.kit.touch.Swipe
import net.seilent.funekit.kit.touch.Swipes
import net.seilent.funekit.kit.touch.arbiter
import net.seilent.funekit.screens.eq.EqEntry
import net.seilent.funekit.screens.eq.EqId
import net.seilent.funekit.screens.eq.EqModel
import net.seilent.funekit.screens.eq.EqPage
import net.seilent.funekit.screens.eq.EqRowsPane
import net.seilent.funekit.screens.eq.EqScreen
import net.seilent.funekit.screens.eq.ask
import net.seilent.funekit.screens.host.ApiQuickplay
import net.seilent.funekit.screens.host.Bleed
import net.seilent.funekit.screens.host.Fit
import net.seilent.funekit.screens.host.Fits
import net.seilent.funekit.screens.host.HomeLayer
import net.seilent.funekit.screens.host.HomeState
import net.seilent.funekit.screens.host.MusicApp
import net.seilent.funekit.screens.host.MusicEntry
import net.seilent.funekit.screens.host.MusicEnv
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.host.PhoneSession
import net.seilent.funekit.screens.host.Shown
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.host.npHasTrack
import net.seilent.funekit.screens.host.playOf
import net.seilent.funekit.screens.host.rememberHomeState
import net.seilent.funekit.screens.host.rememberMusicHost
import net.seilent.funekit.screens.music.MusicSource
import net.seilent.funekit.screens.music.nowplaying.NpFocus
import net.seilent.funekit.screens.music.nowplaying.NpPicture
import net.seilent.funekit.screens.music.nowplaying.NpSplit
import net.seilent.funekit.screens.music.nowplaying.OffsetEdit as KitOffsetEdit
import net.seilent.funekit.screens.music.nowplaying.PhoneLyrics as NpPhoneLyrics
import net.seilent.funekit.screens.music.nowplaying.PhoneRepeat
import net.seilent.funekit.screens.music.nowplaying.PhoneTrack
import net.seilent.funekit.screens.music.overlay.SheetDelete
import net.seilent.funekit.screens.music.overlay.SheetExtra
import net.seilent.funekit.screens.music.overlay.SheetKind
import net.seilent.funekit.screens.music.overlay.SheetTarget
import net.seilent.funekit.screens.music.pivotBy
import net.seilent.funekit.screens.music.pivotPan
import net.seilent.funekit.screens.music.pivotSwitch
import net.seilent.funekit.screens.saver.rememberScreenOffAfter
import net.seilent.funekit.screens.settings.HeaderLook
import net.seilent.funekit.screens.settings.SETTINGS
import net.seilent.funekit.screens.settings.SettingsId
import net.seilent.funekit.screens.settings.SettingsPage
import net.seilent.funekit.screens.settings.SettingsRows
import net.seilent.funekit.screens.settings.SettingsScreen

class FrameApp(
    private val home: HomeState,
    private val cancelled: () -> Unit,
    override val settingsPages: List<SettingsPage> = emptyList(),
    override val eqPages: List<EqPage> = emptyList(),
    private val delete: (SheetTarget) -> SheetDelete? = { null },
    private val extras: (SheetTarget) -> List<SheetExtra> = { emptyList() },
    private val edit: (Long) -> OffsetEdit? = { null },
    phoneKit: KitPhoneLyrics? = null,
    private val phoneEdit: (PhoneKey) -> OffsetEdit? = { null },
    private val mode: () -> Boolean = { false },
    private val modeSaved: (Boolean) -> Unit = {},
    private val npWhenIdle: () -> Boolean = { false },
    private val artHold: () -> Boolean = { false },
    private val songArt: () -> Unit = {},
    private val wanted: (Long?) -> Boolean = { true },
    private val current: (NpPicture) -> Boolean = { true },
) : MusicApp<Screen> {
    var handed: OffsetEdit? = null
        private set

    override fun music(s: Screen): MusicEntry? = (s as? Screen.Music)?.music

    override fun screen(e: MusicEntry): Screen = Screen.Music(e)

    override fun homeHas(word: String): Boolean = home.has(word)

    override fun homeItem(word: String): Int = home.item(word)

    override fun homeBusy(now: Long): Boolean = home.panning(now)

    override fun homeLand() = home.land()

    override fun homeFront(): Boolean = home.front

    override fun cancel(top: Screen?) {
        if (top == null) home.cancel()
        cancelled()
    }

    override val phone = MutableStateFlow<PhoneSession?>(null)

    override val backdrop = MutableStateFlow<NpPicture?>(null)

    override fun backdropWanted(track: Long?): Boolean = wanted(track)

    override fun backdropCurrent(track: Long?, shown: NpPicture): Boolean = current(shown)

    override val lyricsView: Boolean get() = true

    override val mvOffered: Boolean get() = false

    override val lyricsMode: Boolean get() = mode()

    override fun lyricsModeChanged(on: Boolean) = modeSaved(on)

    override val idleReturn: Boolean get() = npWhenIdle()

    override fun npArtHold(): Boolean = artHold()

    override fun npSongArtShown() = songArt()

    override fun offset(track: Long): KitOffsetEdit? = edit(track)?.also { handed = it }

    override val phoneLyrics: NpPhoneLyrics? = phoneKit?.let { pk ->
        object : NpPhoneLyrics by pk {
            override fun offset(t: PhoneTrack): KitOffsetEdit? = pk.key()?.let(phoneEdit)?.also { handed = it }

            override fun search(t: PhoneTrack): LyricSearch? = pk.key()?.let(LyricPicks::phone)
        }
    }

    override fun settings(s: Screen): SettingsScreen? = (s as? Screen.Settings)?.let { SettingsScreen(it.entry, it.id, it.pivot) }

    override fun eq(s: Screen): EqScreen? = (s as? Screen.Eq)?.let { EqScreen(it.entry, it.id, it.pivot) }

    override suspend fun sheetDelete(t: SheetTarget): SheetDelete? = delete(t)

    override fun sheetExtras(t: SheetTarget): List<SheetExtra> = extras(t)

    override fun log(line: String) = homeLog(line)
}

private val HOME_SUB: (HomeEntry) -> String = { it.sub }

private fun homeLog(line: String) {
    Log.i(Remote.TAG, line)
}

private fun Modifier.placedAt(shown: () -> Boolean) = layout { m, c ->
    val p = m.measure(c)
    layout(p.width, p.height) { if (shown()) p.place(0, 0) }
}

internal const val ARTIST_PHOTO = "artistPhoto"
private const val QUICKPLAY = "quickplay"
private const val PER_MILLE = 1000f
private const val HALF = 0.5f
private const val THIRD = 1f / 3

private fun picture(a: BackdropArt): NpPicture = NpPicture(a.image, a.point?.let { NpFocus(it.first / PER_MILLE, it.second / PER_MILLE) } ?: NpFocus(HALF, a.face?.second?.toFloat() ?: THIRD))

private fun play(s: State): Play = when {
    s.playing == true -> Play.Playing
    s.source == Enums.Source.phone || (s.slots ?: 0L) > 0L -> Play.Paused
    else -> Play.None
}

private fun phoneTrack(d: DeviceState, control: Control): PhoneTrack? {
    val s = d.playback.state
    if (s.source != Enums.Source.phone) return null
    val playing = s.playing == true
    val repeat = when (s.repeat) {
        Enums.Repeat.all -> PhoneRepeat.All
        Enums.Repeat.one -> PhoneRepeat.One
        else -> PhoneRepeat.Off
    }
    val art = s.phoneArtCrc?.let(control::phoneCover)?.asAndroidBitmap()?.let(AndroidImages::image)
    return PhoneTrack(s.phoneName ?: "", s.title ?: "", s.artist ?: "", s.album ?: "", playing, !playing, s.durationMs ?: 0L, d.positionMs(d.playback.receivedAt), d.playback.receivedAt, (s.speedPct ?: 100) / 100f, s.shuffle == true, repeat, (s.phoneTrackNo ?: 0L).toInt(), (s.phoneTracks ?: 0L).toInt(), art)
}

private fun phoneSession(t: PhoneTrack, control: () -> Control) = PhoneSession(
    t,
    { control().transport(Enums.TransportCmd.toggle) },
    { on -> control().transport(Enums.TransportCmd.shuffle, on = on) },
    { r ->
        control().transport(
            Enums.TransportCmd.repeat,
            repeat = when (r) {
                PhoneRepeat.All -> Enums.Repeat.all
                PhoneRepeat.One -> Enums.Repeat.one
                PhoneRepeat.Off -> Enums.Repeat.off
            },
        )
    },
) { d -> control().transport(if (d > 0) Enums.TransportCmd.next else Enums.TransportCmd.prev) }

private fun offsetEdit(ctx: Ctx, shell: Shell, src: MusicSource?, track: Long): OffsetEdit? {
    val host = shell.host ?: return null
    val d = ctx.live()
    val s = d.playback.state
    if (!d.has(OffsetEdit.GROUP) || s.source != Enums.Source.local || s.library != track) return null
    return kitOffset(shell, ctx.control, host, track, shell.music.np.lyrics.offsetMs, hold = { t -> (src?.lyrics as? LinkLyrics)?.hold(t) }) { ctx.live().has(OffsetEdit.GROUP) }
}

private fun phoneOffsetEdit(ctx: Ctx, shell: Shell, key: PhoneKey): OffsetEdit? {
    val host = shell.host ?: return null
    return kitOffset(shell, ctx.control, host, 0, shell.music.np.lyrics.offsetMs, key) { true }
}

private fun sheetDelete(ctx: Ctx, src: MusicSource?, toast: KitToast, t: SheetTarget): SheetDelete? {
    val lib = src?.library as? LinkLibrary ?: return null
    val (store, session) = ctx.control.deleteTarget() ?: return null
    val album = t.kind == SheetKind.Album
    val row = if (album) lib.row(t.generation, Kind.Album, t.id) else t.track?.let { LibRow(t.title, 1, it, null) }
    val ask = row?.let { LibDelete.ask(ctx.live(), it, album, store, session, ctx.control.deleteWaiting) } ?: return null
    val confirm = KitConfirm(ctx.control, ask) { toast.show(SystemClock.uptimeMillis(), DeviceState.CONFIRM, ask.name) }
    return SheetDelete((ask.count ?: 1L).toInt(), if (album) lib.albumArtist(t.generation, t.id) else null, delete = confirm::press)
}

private fun sheetExtras(ctx: Ctx, src: MusicSource?, t: SheetTarget): List<SheetExtra> {
    if (t.kind != SheetKind.Artist) return emptyList()
    val mbid = (src?.library as? LinkLibrary)?.row(t.generation, Kind.Artist, t.id)?.mbid
    val target = PickFor(t.title, mbid, library = true)
    return listOf(SheetExtra(PICK_IMAGE) { pickExtra(ctx, target) })
}

private class HostHooks(private val host: MusicHost<Screen>, private val paint: MovePaint, private val nav: Nav, private val own: OwnSides, private val sheet: SheetState, private val home: HomeState, private val live: () -> DeviceState, private val fits: () -> Fits) : NavHooks {
    override fun kind(s: Screen): PageKind = host.kind(s) ?: (s as? Screen.Own)?.let { own.kind(it.page) } ?: PageKind.Plain

    override fun pageBack(s: Screen, at: Long): Boolean = (s as? Screen.Own)?.root == true || host.pageBack(s)

    override fun retargets(s: Screen): Boolean = host.retargets(s)

    override fun enter(s: Screen) = host.enter(s)

    override fun drop(s: Screen) {
        host.drop(s)
        own.states.drop(s)
    }

    override fun started(t: Turn<Screen>) = host.started(t)

    override fun starting(t: Turn<Screen>) {
        home.starting(t)
        host.starting(t)
    }

    override fun swapped(s: Screen, at: Long) = host.swapped(s, at)

    override fun closing(o: Overlay, at: Long) {
        host.closing(o)
        if (o === sheet.kit && sheet.shown) sheet.closed(dismissed = !nav.off(live()))
    }

    override fun dropped(s: Screen, at: Long) = host.dropped(s, at)

    override fun landed() = paint.landed()

    override fun ready(s: Screen): Boolean = host.ready(s) ?: true

    override fun isNp(s: Screen): Boolean = host.isNp(s)

    override fun albumOf(s: Screen): Long = host.albumOf(s)

    override fun found(s: Screen): Boolean = host.found(s)

    override fun ends(t: Turn<Screen>): MoveEnds {
        val f = fits()
        fun side(s: Screen?, leaving: Boolean): PageSide? = when (s) {
            null -> null
            is Screen.Music, is Screen.Settings, is Screen.Eq -> host.side(s)?.let { PageSide(if (host.isNp(s)) f.np.scale else f.page.scale, it) }
            is Screen.Own -> f.of(s.page).let { fit -> own.paint(s, fit, leaving && !t.popping)?.let { PageSide(fit.scale, it) } }
        }
        return paint.ends(t, HomeSide(f.home.scale, home.paint(host.feed != null), home.off()), side(t.from, true), side(t.to, false), nav.pages.forms)
    }

    override fun popKind(t: Turn<Screen>): MoveKind = host.popKind(t)
}

internal class OwnSides(private val measurer: TextMeasurer, private val fonts: FontFamily.Resolver, private val density: Density, private val covers: Covers?, val states: OwnStates) {
    var model: (Page, OwnState) -> OwnModel? = { _, _ -> null }
    var homeItem: (Page) -> Int = { -1 }
    var bands: List<Band> = emptyList()
    var accent: Color = Ink.white
    var accentOff = false

    fun kind(p: Page): PageKind = ownKind(p)

    fun paint(s: Screen.Own, fit: Fit, lit: Boolean): OwnPaint? {
        val st = states.of(s)
        val m = model(s.page, st) ?: return null
        val chrome = chromeOf(measurer, fonts, fit.scale, density, m.header, m.pivots, covers).also {
            it.headerPen = m.headerX
            it.headerAlpha = m.headerAlpha
            if (m.pivots.isNotEmpty()) it.select(m.pivot)
        }
        val ui = Ui.of(fit.scale, fit.box)
        return OwnPaint(ui, m, ink(ui), chrome, ownKind(s.page), homeItem(s.page), bands, accent, st.index, st.offset, if (lit) st.focus else -1)
    }

    private fun ink(ui: Ui) = OwnInk(ui, measurer, fonts, density, covers, accentOff)
}

@Composable
internal fun MusicFrame(ctx: Ctx, shell: Shell, fits: Fits, bleed: Bleed, split: NpSplit?, accent: AccentState, volume: VolumeLevel, settings: SettingsRows, notification: SettingsRows, usbDac: SettingsRows, pageRows: Map<String, SettingsRows>, homeItems: () -> List<HomeItem>, model: (Page, OwnState) -> OwnModel?, battery: Int, src: MusicSource?, art: BackdropArt?, picks: List<ArtPicks.Pick>, cancel: () -> Unit, onRing: () -> Unit, over: @Composable () -> Unit, link: () -> LinkView, pages: @Composable () -> Unit) {
    val nav = ctx.nav
    val measurer = rememberTextMeasurer()
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val covers = rememberCovers()
    val page = fits.page.scale
    val box = fits.boxPage.scale
    val a = remember(page.touchPpu) { Arbiter(page) }
    val bands = remember(page.heightPx, page.headerDrop, accent.off) { groundBands(page.heightPx, accent.off, page.headerDrop) }
    val grid = remember(box) { box.kept() }
    val scope = currentRecomposeScope
    val now = LocalUptime.current
    val poke = remember(scope) { { scope.invalidate() } }
    val toast = shell.hostToast
    val homeWake = remember { Channel<Unit>(Channel.CONFLATED) }
    val homePoke: () -> Unit = remember(homeWake) { { homeWake.trySend(Unit) } }
    val entries = remember(homeItems) { homeItems() }
    val qp = remember(src) { src?.let { ApiQuickplay(it.library, it.player, it.quickplay) } }
    val qpOn = ctx.device.quickplay
    val home = rememberHomeState(entries, HOME_SUB, fits.home.scale, qp.takeIf { qpOn }, qpOn && ctx.device.settings.values[QUICKPLAY] != "off", now, homePoke, toast, covers, measurer, fonts, density, ::homeLog)
    LaunchedEffect(home) {
        var at = 0L
        while (true) {
            withFrameMillis { t ->
                home.tick(t)
                at = t
            }
            if (home.animating(at)) continue
            val due = home.wakeAt(at)
            if (due == null) homeWake.receive() else withTimeoutOrNull(due - at) { homeWake.receive() }
        }
    }
    val jump = remember { Overlay(OverKind.Jump) }
    val menuHost = shell.menuHost
    val paint = remember(nav) { MovePaint(nav.move) }
    val ctxNow by rememberUpdatedState(ctx)
    val srcNow by rememberUpdatedState(src)
    val artNow by rememberUpdatedState(art)
    val picksNow by rememberUpdatedState(picks)
    fun entry(e: EqEntry): Boolean = shell.host?.typed(e.ask()) != null
    for (slot in ctx.device.eqSlots) key(slot) {
        CloseOnNewTarget(ctx, slot, AutoEqOwner(slot))
    }
    val eqParts = remember(ctx.control) {
        EqStage.entries.map { stage ->
            lateinit var rows: DeviceEq
            fun shown(): String? {
                val sc = (nav.pages.top as? Screen.Eq)?.takeIf { it.id.header == eqHeader(stage) } ?: return null
                val m = shell.models[sc.entry] as? EqModel ?: return null
                val name = m.names.getOrNull(m.pivot) ?: return null
                return rows.pivots.value.firstOrNull { it.name == name }?.slot
            }
            rows = DeviceEq({ ctxNow.live() }, ctx.control, stage, { e -> shown() != null && entry(e) }, { line, title -> toast.show(SystemClock.uptimeMillis(), line, title) }) { slot -> autoEqImport(ctxNow, slot) { shell.newCards } }
            rows to EqPage(EqId(eqHeader(stage)), EqRowsPane(eqHeader(stage), rows))
        }
    }
    val eqPages = remember(eqParts) { eqParts.map { it.second } }
    val eqRows = remember(eqParts) { eqParts.map { it.first } }
    val eqNow by rememberUpdatedState(eqRows)
    val app = remember(settings, notification, usbDac, pageRows, eqPages, home) {
        FrameApp(
            home,
            cancel,
            listOf(SettingsPage(SettingsId(SETTINGS), settings, HeaderLook.Settings), SettingsPage(SettingsId(NOTIFICATION), notification, HeaderLook.Page), SettingsPage(SettingsId(USB_DAC_HEADER), usbDac, HeaderLook.Default, headerWins = true)) + pageRows.map { (name, rows) -> SettingsPage(SettingsId(name), rows, HeaderLook.Page) },
            eqPages,
            delete = { sheetDelete(ctxNow, srcNow, toast, it) },
            extras = { sheetExtras(ctxNow, srcNow, it) },
            edit = { offsetEdit(ctxNow, shell, srcNow, it) },
            phoneKit = ctx.control.phoneKit,
            phoneEdit = { phoneOffsetEdit(ctxNow, shell, it) },
            mode = { ctxNow.control.lyricsMode() },
            modeSaved = { ctxNow.control.lyricsMode(it) },
            npWhenIdle = { ctxNow.control.npWhenIdle() },
            artHold = {
                val arts = shell.songArts
                backdropHold(ctxNow, { artNow }, picksNow) { shell.songArts == arts && !shell.nav.pages.taken && shell.nav.pages.top?.let { s -> shell.host?.isNp(s) } == true }
            },
            songArt = {
                shell.songArts++
                shell.sheet.closeIf(ArtSheet)
            },
            wanted = { t -> t != null && ctxNow.live().let { d -> d.settings.values[ARTIST_PHOTO] != "off" && ctxNow.control.backdropRead().let { r -> r == null || r.artists != d.playback.state.artists || r.found } } },
            current = { p -> ctxNow.control.backdropOf(p.image) == ctxNow.live().playback.state.artists },
        )
    }
    LaunchedEffect(app) {
        snapshotFlow { phoneTrack(ctxNow.live(), ctxNow.control) }.collect { t -> app.phone.value = t?.let { phoneSession(it) { ctxNow.control } } }
    }
    LaunchedEffect(app) {
        snapshotFlow { artNow?.takeIf { ctxNow.device.settings.values[ARTIST_PHOTO] != "off" } }.collect { a -> app.backdrop.value = a?.let(::picture) }
    }
    val own = remember(measurer, fonts, density, covers) { OwnSides(measurer, fonts, density, covers, shell.own) }
    SideEffect {
        own.model = model
        own.homeItem = { p -> entries.firstOrNull { it.page == p }?.let { home.item(it.word) } ?: -1 }
        own.bands = bands
        own.accent = accent.hue
        own.accentOff = accent.off
        shell.arbiter = a
    }
    val ink = if (accent.off) Ink.white else accent.hue
    val env = MusicEnv(page, fits.np.scale, measurer, fonts, density, covers, bands, ink, accent.off, a, now, poke, grid, box)
    val host = rememberMusicHost(app, shell.music, shell.models, env, src, split, volume, toast, jump, menuHost, paint, shell.idle)
    val fitsNow by rememberUpdatedState(fits)
    remember(nav, host, own) {
        host.stack = nav.pages
        HostHooks(host, paint, nav, own, shell.sheet, home, { ctxNow.live() }) { fitsNow }.also {
            nav.hooks = it
            shell.host = host
            shell.frame = app
        }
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
            val newCard = now != null && card != null && now != card
            host.closeLibrarySheets(newCard = newCard)
            if (newCard) {
                shell.newCards++
                (shell.sheet.owner as? AutoEqOwner)?.let(shell.sheet::closeIf)
            }
            if (now != null) card = now
        }
    }
    SideEffect {
        nav.pages.forms = MoveForms.board(page.board)
        host.applied()
    }
    host.StackClock { MoveKind.T4n }
    LaunchedEffect(host, shell.npOpens, shell.npDone) {
        if (!shell.npDue) return@LaunchedEffect
        val t = shell.npOpens
        do {
            while (nav.pages.moving) withFrameMillis {}
            snapshotFlow { (nav.pages.top != null) || ((nav.pages.overlay == null) && ctxNow.live().playback.let { it.seen && ((npHasTrack(shell.music.np) && (shell.music.np.variant || (shell.music.np.shown.track == it.state.library))) || ((it.state.slots ?: 0L) == 0L)) }) }.first { it }
        } while (nav.pages.moving)
        while (nav.pages.top == null && home.panning(now())) withFrameMillis {}
        if (nav.pages.top == null) host.goNp()
        shell.npDone = t
    }
    val playing = play(ctx.device.playback.state)
    val offAfterMs = rememberScreenOffAfter()
    val saverGate = rememberUpdatedState(saverGate(ctx.device, link(), playOf(host.feed) == Play.Playing, host.saverShown, offAfterMs))
    val npStatus = remember(battery, playing) { StatusState("", battery, false, playing, false, -1, -1) }
    val heldTarget by rememberUpdatedState { o: Offset ->
        val from = nav.pages.turn?.from
        host.heldTarget(from, o) ?: ((from as? Screen.Own)?.let { shell.own.of(it).back }?.contains(Offset(o.x, o.y - page.headerDrop)) == true)
    }
    val heldSlop by rememberUpdatedState(a.slop)
    SideEffect {
        val left = bleed.left + page.left
        val top = bleed.top
        nav.gate.carry = { x, y -> windowCarry(left, top, paint.carry(x - left, y - top, nav.pages.clock)?.matrix()) }
        nav.gate.holds = { ev -> nav.pages.hold(ev.eventTime, heldTarget(Offset(ev.x - left, ev.y - top)), Gesture.Edge.None) }
        shell.volumeKey = { d, repeat ->
            if (!shell.sheet.shown) {
                val o = nav.pages.overlay
                if (o == null || o.hud == null && o.closing) host.openVolume(now()) else host.volumeDown(d, repeat, nav = false)
            }
        }
        shell.offsetEnd = { app.handed?.end() }
        shell.saverKey = { e -> host.saverKey(e.press()) }
        shell.saverLand = host::saverLand
        shell.screenOff = host::screenOff
        shell.saverShown = host::saverShown
    }
    DisposableEffect(nav.gate) {
        onDispose {
            nav.gate.carry = null
            nav.gate.holds = null
            shell.volumeKey = null
            shell.offsetEnd = null
            shell.saverKey = null
            shell.saverLand = null
            shell.screenOff = null
            shell.saverShown = null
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
            ctxNow.control.phoneKit?.poke()
            try {
                awaitCancellation()
            } finally {
                Links.npShown.value = false
                ctxNow.control.phoneKit?.poke()
            }
        }
    }
    val view = LocalView.current
    DisposableEffect(shell, a, nav.pages, nav.gate, host, home, view, lifecycle) {
        val off = DriveSeam.attach(DriveParts(a, nav, host, home, shell, view, lifecycle, { ctxNow }, link, { srcNow }, { eqNow }))
        onDispose { off() }
    }
    val np = shell.music.np
    val screenOn = rest && npOn && np.lyricsShown() && ctx.device.playback.state.playing == true && lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    val window = LocalActivity.current?.window
    DisposableEffect(window, screenOn) {
        if (screenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val barsOff = host.saverSoon || host.saverShown
    DisposableEffect(window, barsOff) {
        if (barsOff) window?.let { Platform.systemBars(it, false) }
        onDispose { if (barsOff) window?.let(::showBars) }
    }
    var pinned by remember { mutableStateOf(false) }
    LaunchedEffect(npOn, lifecycle, np) {
        if (!npOn) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                snapshotFlow { np.lyrics.nextDue to np.lyrics.slideEnd }.collectLatest { (due, end) ->
                    while (true) {
                        val t = now()
                        val lead = due >= 0 && t >= due - PIN_LEAD_MS
                        val slide = end >= 0 && t < end
                        pinned = lead || slide
                        val wake = when {
                            slide -> end
                            due >= 0 && !lead -> due - PIN_LEAD_MS
                            else -> break
                        }
                        delay(wake - t)
                    }
                }
            } finally {
                pinned = false
            }
        }
    }
    DisposableEffect(view, pinned) {
        val handle = if (pinned) RefreshPin.of(view).hold() else null
        onDispose { handle?.release() }
    }
    val config = LocalConfiguration.current
    if (pinned) LaunchedEffect(view, config) { RefreshPin.of(view).repick() }
    val atHome = nav.pages.top == null
    val homePan = remember(nav.pages, home) { home.homePan(nav.pages) }
    val swipes = if (atHome) {
        Swipes(edges = false, bottom = false, turn = true, acts = home::acts, onSwipe = { _, _ -> }, pan = homePan)
    } else {
        Swipes(
            edges = false,
            bottom = false,
            turn = pivotTop != null || npOn,
            acts = { s -> (s == Swipe.Left || s == Swipe.Right) && (pivotTop == null || pivotTop.first.canSwitch(pivotBy(s))) },
            pan = if (npOn) host.npPan else pivotTop?.let { (pm, c) -> pivotPan(pm, c, now) { nav.pages.phase == Phase.Rest && nav.pages.overlay == null } },
            onSwipe = { s, _ ->
                if (pivotTop != null && nav.pages.phase == Phase.Rest && pivotBy(s) != 0 && pivotTop.first.canSwitch(pivotBy(s))) {
                    pivotSwitch(pivotTop.first, pivotTop.second, pivotTop.first.step(pivotBy(s)), now())
                } else if (npOn && nav.pages.phase == Phase.Rest) {
                    host.skip(s)
                }
            },
        )
    }
    Box(
        Modifier.fillMaxSize().pointerInput(nav.pages, page.left, home) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                home.downBefore()
                host.down()
                home.downAfter(Offset(d.position.x - page.left, d.position.y))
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
        Box(Modifier.offset { IntOffset(page.left, 0) }.then(if (nav.pages.top.let { it == null || it is Screen.Settings || it is Screen.Eq || it is Screen.Music }) Modifier.arbiter(a, swipes) else Modifier)) {
            Box(Modifier.placedAt { nav.pages.top !is Screen.Own }) {
                HomeLayer(home, host, shell.music, src, box, a, onEntry = { e ->
                    home.land()
                    nav.push((e as HomeItem).page)
                }, onRing = onRing)
            }
            val kit = nav.pages.pages
            val modal = nav.pages.overlay?.let { it.kind == OverKind.Sheet || it.kind == OverKind.Dlg || it.kind == OverKind.Keyboard } == true
            val turn = nav.pages.turn
            val shown = listOfNotNull(kit.lastOrNull(), turn?.from, turn?.to).distinct().filter { it !is Screen.Own }.associateWith { s -> (rest && s === kit.lastOrNull() && !nav.pages.jumpSettled).let { Shown(it, !it || modal) } }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (nav.pages.overlay === jump && !nav.pages.jumpSettled) jump.jumpLook(nav.pages.clock).page else 1f }) {
                host.SettingsPages(shown)
                host.EqPages(shown)
                host.MusicPages(shown, npStatus)
                np.seekBand?.let { e -> Box(Modifier.offset { IntOffset(e.x0, e.y0) }.pxSize(e.w, e.h).systemGestureExclusion()) }
            }
            host.MoveCanvas(painter = !rest && nav.pages.turn != null)
            host.JumpHost({ null }, { _, _ -> })
            host.MenuOverlayHost()
            host.EntryHost()
            host.SaverHost(saverGate)
            host.VolumeHost()
            host.SaverInput()
        }
        over()
        host.ToastHost(hidden = nav.pages.overlay?.kind == OverKind.Volume)
    }
}
