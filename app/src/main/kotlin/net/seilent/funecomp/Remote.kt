package net.seilent.funecomp

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.seilent.funecomp.art.ArtWorker
import net.seilent.funecomp.art.BitmapCodec
import net.seilent.funecomp.art.Forward
import net.seilent.funecomp.art.Gallery
import net.seilent.funecomp.art.Memo
import net.seilent.funecomp.art.Pending
import net.seilent.funecomp.art.Precache
import net.seilent.funecomp.art.ThumbWorker
import net.seilent.funecomp.link.ArtGet
import net.seilent.funecomp.link.Link
import net.seilent.funecomp.link.LyrGet
import net.seilent.funecomp.link.Responder
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.TcpTransport
import net.seilent.funecomp.link.Transport
import net.seilent.funecomp.linkapi.Ids
import net.seilent.funecomp.linkapi.LinkPort
import net.seilent.funecomp.proto.AppState
import net.seilent.funecomp.proto.ArtBlock
import net.seilent.funecomp.proto.ArtPick
import net.seilent.funecomp.proto.ArtPickReply
import net.seilent.funecomp.proto.Bye
import net.seilent.funecomp.proto.DraftReply
import net.seilent.funecomp.proto.EqPresetReply
import net.seilent.funecomp.proto.FetchSkipReply
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.ImgEntry
import net.seilent.funecomp.proto.LrcReply
import net.seilent.funecomp.proto.LyrOffsetReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.SetReply
import net.seilent.funecomp.proto.SkipRec
import net.seilent.funecomp.proto.SourceJpeg
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.SvcKey
import net.seilent.funecomp.proto.SvcLogin
import net.seilent.funecomp.proto.SvcLoginEnd
import net.seilent.funecomp.proto.SvcPkce
import net.seilent.funecomp.proto.SvcPkceReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funecomp.push.CardChoices
import net.seilent.funecomp.push.FullPush
import net.seilent.funecomp.push.FullSource
import net.seilent.funecomp.push.Origins
import net.seilent.funecomp.push.SeenTimes
import net.seilent.funecomp.push.SentLog
import net.seilent.funecomp.sources.YouTubeArt
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.ClockSync
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.LastSent
import net.seilent.funecomp.state.LibKey
import net.seilent.funecomp.state.LyricsPlan
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.state.Reconnect
import net.seilent.funecomp.state.SvcLogins
import net.seilent.funecomp.state.SvcOpens
import net.seilent.funecomp.state.Wake
import net.seilent.funecomp.ui.BackdropArt
import net.seilent.funecomp.ui.BackdropRead
import net.seilent.funecomp.ui.BrowseTile
import net.seilent.funecomp.ui.Conflict
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LIB_PAGE
import net.seilent.funecomp.ui.OffsetEdit
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickFor
import net.seilent.funecomp.ui.Preview
import net.seilent.funecomp.ui.Previewed
import net.seilent.funecomp.ui.UnitPhoto
import net.seilent.funecomp.ui.artistTargets
import net.seilent.funekit.Kit
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtCrops
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.ArtistArt
import net.seilent.funekit.artist.Backdrop
import net.seilent.funekit.artist.BrowseFeed
import net.seilent.funekit.artist.Clock
import net.seilent.funekit.artist.Crop
import net.seilent.funekit.artist.GalleryStore
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.Offer
import net.seilent.funekit.artist.Offered
import net.seilent.funekit.artist.PickLink
import net.seilent.funekit.artist.PushLedger
import net.seilent.funekit.artist.Size
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.artist.StoreException
import net.seilent.funekit.artist.Sweep
import net.seilent.funekit.artist.Targets
import net.seilent.funekit.artist.Tile
import net.seilent.funekit.artist.UrlHttp
import net.seilent.funekit.artist.asExec
import net.seilent.funekit.core.ArtKey
import net.seilent.funekit.screens.music.overlay.DeleteDone
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32

val LINK_FEATURES = Groups.mask(
    "artBlock", "artPick", "imgOrigin", "playLog", "imgSource", "liveRows", "artId", "svcLogin", "svcAccount", "eqSlots", "eqStages", "appPkg", "trackArtist",
    "libDelete", "cardLog", "scrobWifi", "books", "libSections", "quickplay", "playlistEdit", "trackInfo", "artistSongs", "rowPages", "about",
    "playerPkg", "pkgGo", "lyricsSyl", "srcMade", "nowState", "fetchShare",
)

object Remote : Control, LinkPort {
    const val TAG = "Funecomp"
    const val RECEIVER = DeviceState.RECEIVER
    const val USB_DAC = DeviceState.USB_DAC
    internal val REFUSALS = mapOf(RECEIVER to DeviceState.RECEIVER_MODE, USB_DAC to DeviceState.USB_DAC_MODE)
    private val RECEIVER_WORDS = mapOf(USB_DAC to DeviceState.USB_DAC_MODE, "connected" to "bluetooth headphones connected", "timeout" to "took too long")
    private val QUEUE_PLAYS = setOf(Enums.QueueCmd.playAt, Enums.QueueCmd.playNext, Enums.QueueCmd.add)
    private val NP_READS = setOf(Msg.LYR_GET, Msg.LYR_OFFSET)
    private const val BACKDROP_SIDE = 2048
    private const val BOOT = "boot."
    private const val BACKDROP_MAX = 4096
    private const val REFETCH_SLACK_MS = 200L
    private const val FETCH_W = 360
    private const val FETCH_H = 480
    private const val FACES = 64
    private const val ATTEMPT_WAKE_MS = 20_000L
    private const val ATTEMPT = "attempt"
    private const val ART = "art"
    private const val ART_WAKE_MS = 60_000L
    private const val SWEEP = "sweep"
    private const val SWEPT = 2
    private const val BARE_SCAN = "barescan"
    private const val PHONE_TARGET = "phoneTarget"
    private const val DEVICE_TARGETS = "deviceTargets"
    private const val TRANSITION_PAD_MS = 1_000L
    private const val NOT_IN_FRONT = "phone app not open"
    private const val NOTIFICATIONS_OFF = "phone notifications off"
    private const val IDS = "linkapi"
    private const val SENT_LOG = "artsent.tsv"
    private const val CARD_CHOICES = "artcard.tsv"
    private const val SEEN_TIMES = "artseen.tsv"
    private const val DROPS = "artdrop.tsv"
    private val SECRET = Regex("([?&#;][^=&\\s]+|api_key|key|token|secret)=[^&\\s]*")
    private val artLog: (String) -> Unit = { Log.w(TAG, it.replace(SECRET, "$1=x")) }
    private val ASK_ERRORS = mapOf(
        Err.badValue to "bad value",
        Err.busy to "busy",
        Err.refused to "wrong artist not available",
        Err.staleRev to "stale rev",
        Err.notFound to "not found",
    )
    private val codec = BitmapCodec { Log.i(TAG, it) }
    private val decoded = Memo<BackdropArt>()
    private val faces = Memo<Found>(FACES)
    internal var forgetting: () -> Unit = {}
    internal var queuedAsk: () -> Unit = {}
    internal var dropsSaved: () -> Unit = {}
    @Volatile var pickAsk: ((PickFor) -> Boolean)? = null
    @Volatile var svcShown: (() -> Boolean)? = null
    @Volatile var svcFront: ((String) -> Unit)? = null
    @Volatile private var sessions = 0
    private val lastSent = LastSent()
    private val pickLock = Any()
    private var resolving: HttpRun? = null
    @Volatile private var app: Context? = null

    internal var faced: (ByteArray, (() -> Pair<Double, Double>?) -> Pair<Double, Double>?) -> Pair<Bitmap, Pair<Double, Double>?>? =
        { src, face -> codec.faced(src, decodeSide(src), face) }

    @Volatile private var browseStart = 0L
    internal var browseDecode: (ByteArray, Int) -> ImageBitmap? = { b, px -> codec.faced(b, px) { null }?.first?.asImageBitmap() }

    var device by mutableStateOf(DeviceState())
        private set

    var phase by mutableStateOf(Phase.NONE)
        private set

    var bluetoothOff by mutableStateOf(false)
        private set

    @Volatile var onPhase: (() -> Unit)? = null
    @Volatile var onTail: ((Long) -> Unit)? = null
    @Volatile var onState: (() -> Unit)? = null
    @Volatile var onDrop: (() -> Unit)? = null

    var bye by mutableStateOf<Int?>(null)
        private set

    var everLive by mutableStateOf(false)
        private set

    var installing by mutableStateOf(false)
        private set

    override var receiverAsked by mutableStateOf(false)
        private set

    var rejoining by mutableStateOf(false)
        private set

    var board by mutableStateOf<String?>(null)
        private set

    var backdrop by mutableStateOf<BackdropArt?>(null)
        internal set

    private var lastBackdropRead by mutableStateOf<BackdropRead?>(null)

    var credits by mutableStateOf<List<ArtCache.Entry>>(emptyList())
        private set

    var blocked by mutableStateOf<List<ArtBlocks.Record>>(emptyList())
        private set

    var picks by mutableStateOf<List<ArtPicks.Pick>>(emptyList())
        private set

    var galleryMissing by mutableStateOf<Set<String>>(emptySet())
        private set

    private val backdropLock = Any()
    private val blockedLock = Any()
    private val blockExec = Executors.newSingleThreadExecutor { Thread(it, "artblock").apply { isDaemon = true } }
    private val conflictExec = Executors.newSingleThreadExecutor { Thread(it, "artconflict").apply { isDaemon = true } }
    private val refreshLock = Any()
    private var refreshNames = HashSet<String>()
    private var refreshFor: List<String>? = null

    private val lock = Any()
    private val stateLock = Any()
    @Volatile private var link: Link? = null
    @Volatile private var generation = 0
    private val _up = MutableStateFlow(0L)
    override val up: StateFlow<Long> = _up.asStateFlow()
    @Volatile private var port: LinkPort.Listener? = null
    private var ported = 0L
    private val portLock = Any()
    private var portHello: HelloReply? = null
    private var portState: Node? = null
    private var spec: String? = null
    internal val linkSpec: String? get() = spec
    private val asked = HashSet<String>()
    private val blocks = HashSet<String>()
    private var artist: ArtistArt? = null
    private var pending: Pending? = null
    private var sentLog: SentLog? = null
    private var cardChoices: CardChoices? = null
    private var seenTimes: SeenTimes? = null
    private var artDrops: ArtBlocks? = null
    @Volatile private var art: ArtWorker? = null
    @Volatile private var forward: Forward? = null
    @Volatile private var artKey: List<Any?>? = null
    @Volatile private var backdropFor: List<String>? = null
    @Volatile private var backdropRev = 0
    @Volatile private var shown = false
    private val trigger = AtomicInteger()
    @Volatile private var online = true
    @Volatile private var unmetered = false
    @Volatile private var targets = Targets.NONE
    @Volatile private var window: Size? = null
    private val tracked = HashMap<Network, Boolean>()
    private val breaker = Sweep.Breaker(SystemClock::elapsedRealtime)
    private var wake: Wake? = null
    private var exitLogged = false
    private val clockSync = ClockSync()
    private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "clock").apply { isDaemon = true } }
    private var transition: ScheduledFuture<*>? = null
    @Volatile private var thumbs: ThumbWorker? = null
    @Volatile private var mediaShown: (() -> Unit)? = null
    @Volatile private var precache: Precache? = null
    val phoneLyrics: PhoneLyrics = PhoneLyrics(Lyrics::phone, Lyrics::phoneChain, { phoneKit.poke() }, { Lyrics.picks }) { Log.i(TAG, it) }
    override val phoneKit: KitPhoneLyrics = KitPhoneLyrics(phoneLyrics, { device.playback.state }, Links.npShown)
    val phoneCover = PhoneCover({ crc, cancel -> link?.session?.let { ArtGet(it, cancel).run(PhoneCover.PHONE_TRACK, Proto.artMaxPx) } }, log = { Log.i(TAG, it) })
    @Volatile private var offset: OffsetEdit? = null
    private val refusalToast = AtomicReference<((String, String) -> Unit)?>()
    private val main = Handler(Looper.getMainLooper())
    private val stuckPlaceholders: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile internal var helloHook: (() -> Unit)? = null
    @Volatile internal var features = LINK_FEATURES
    private val sessionRequest = BindAsk.Request { s, type, payload, timeoutMs, done -> (s as? Session)?.request(type, payload, timeoutMs, done) ?: done(Session.Result.Closed) }
    private val binder: BindAsk = BindAsk(sessionRequest, onStored = { auths.changed() }) { Log.i(TAG, it) }
    internal val session: Session? get() = link?.session
    internal val deletes = LibDeletes(
        Executors.newSingleThreadExecutor { Thread(it, "deletes").apply { isDaemon = true } },
        sessionRequest,
        binder,
        { device },
        { main.post(it) },
        log = { Log.i(TAG, it) },
    )
    internal val auths: ScrobAuths = ScrobAuths(
        sessionRequest,
        binder,
        { deleteTarget() },
        { device },
        Scrobbles::wanted,
        Scrobbles::authPrefs,
        Scrobbles::later,
        Scrobbles::wifiShown,
        log = { Log.i(TAG, it) },
    ).also { Scrobbles.auths = it }

    fun debuggable(context: Context) = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    fun start(context: Context, spec: String): Boolean {
        if (!Main.mainProcess(context)) return false
        synchronized(lock) {
            if (spec == this.spec && link != null) {
                link?.foreground()
                return true
            }
            drop()
            Svc.init(context)
            BindTokens.init(context)
            precache(thumbs(context), context.applicationContext)
            val connect = connector(context.applicationContext, spec)
            if (connect == null) {
                Log.w(TAG, "link $spec not usable")
                return false
            }
            this.spec = spec
            update { DeviceState() }
            resetBackdrop()
            decoded.clear()
            bye = null
            installing = false
            rejoining = false
            everLive = false
            bluetoothOff = false
            phase(Phase.CONNECTING)
            Log.i(TAG, "link $spec")
            wake(context)
            val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
            val l = Link(connect, listener(generation, BindTokens.key(spec)), Reconnect(clock = SystemClock::elapsedRealtime), Session.Config(version, features = features), SystemClock::elapsedRealtime)
            link = l
            art = worker(context, l)
            l.start()
            return true
        }
    }

    fun stop() {
        clockOff()
        synchronized(lock) { drop() }
        wake?.drop(ATTEMPT)
        wake?.drop(ART)
        update { DeviceState() }
        phoneCover.clear()
        phoneKit.poke()
        everLive = false
        bye = null
        installing = false
        rejoining = false
        bluetoothOff = false
        phase(Phase.NONE)
    }

    fun userAction() = link?.userAction()

    fun kick(why: String) {
        val l = link ?: return
        if (phase == Phase.LIVE) return
        Log.i(TAG, "kick $why")
        wake?.hold(ATTEMPT, ATTEMPT_WAKE_MS)
        l.kick()
        if (l.stopped != null || l.paused) wake?.drop(ATTEMPT)
    }

    fun bluetooth(on: Boolean) {
        val l = synchronized(lock) { link?.takeIf { spec?.startsWith("rfcomm:") == true } } ?: return
        if (on == !bluetoothOff) return
        bluetoothOff = !on
        if (!on) {
            installing = false
            rejoining = false
        }
        Log.i(TAG, "bluetooth ${if (on) "on" else "off"}")
        if (on) {
            l.userAction()
            kick("bluetooth")
        } else {
            l.pause()
        }
        onPhase?.invoke()
    }

    fun shown(on: Boolean) {
        shown = on
        if (on) trigger.incrementAndGet()
        if (!on) {
            resetBackdrop()
            decoded.clear()
            thumbs?.unshown()
        }
        art?.want()
        precache?.poke(on)
    }

    fun logExit(context: Context) {
        if (exitLogged) return
        exitLogged = true
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val e = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return
        Log.i(TAG, "exit reason=${e.reason} status=${e.status} importance=${e.importance} at=${e.timestamp} ${e.description ?: ""}")
    }

    private fun network(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        online = cm.activeNetwork != null
        synchronized(tracked) { tracked.clear() }
        unmetered = false
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online = true
                breaker.network()
                Lyrics.network()
                art?.want()
                Scrobbles.flush()
            }

            override fun onLost(network: Network) {
                online = cm.activeNetwork != null
            }
        })
        cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                track(network, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            }

            override fun onLost(network: Network) = track(network, null)
        })
    }

    private fun track(network: Network, free: Boolean?) {
        val was = unmetered
        val now = synchronized(tracked) {
            if (free == null) tracked.remove(network) else tracked[network] = free
            tracked.values.any { it }
        }
        unmetered = now
        if (now == was) return
        Log.i(TAG, "art unmetered $now")
        if (now) art?.want()
    }

    private fun targets(c: Context): Targets {
        val p = c.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)
        return Targets.of(p.getString(PHONE_TARGET, null), p.getString(DEVICE_TARGETS, null)).also { targets = it }
    }

    internal fun decodeSide(src: ByteArray): Int {
        val win = window ?: return BACKDROP_SIDE
        val s = codec.bounds(src) ?: return BACKDROP_SIDE
        return Backdrop.side(s, win, BACKDROP_SIDE, BACKDROP_MAX)
    }

    fun window(context: Context, w: Int, h: Int) = synchronized(lock) {
        if (w <= 0 || h <= 0) return@synchronized
        window = Targets.grow(window, Size(w, h))
        val p = context.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)
        val old = Size.parse(p.getString(PHONE_TARGET, null))
        val now = Targets.grow(old, Targets.phone(w, h))
        if (now != old) {
            p.edit().putString(PHONE_TARGET, now.toString()).apply()
            Log.i(TAG, "art target $now")
        }
        targets(context)
    }

    private fun backdropSeen(hello: HelloReply) {
        val c = app ?: return
        val board = hello.board?.takeIf { it.isNotBlank() } ?: return
        val size = Size(hello.backdropW ?: return, hello.backdropH ?: return)
        synchronized(lock) {
            val p = c.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)
            val all = Targets.devices(p.getString(DEVICE_TARGETS, null))
            val now = Targets.grow(all[board], size)
            if (now != all[board]) p.edit().putString(DEVICE_TARGETS, Targets.devices(all + (board to now))).apply()
            targets(c)
        }
    }

    private fun scanBare(context: Context, a: ArtistArt, http: HttpRun) {
        val prefs = context.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(BARE_SCAN, false)) return
        try {
            val n = a.scanBare(http)
            if (n == null) {
                Log.i(TAG, "art bare scan skipped")
                return
            }
            prefs.edit().putBoolean(BARE_SCAN, true).apply()
            Log.i(TAG, "art bare scan dropped $n")
            if (n > 0) {
                resetBackdrop()
                decoded.clear()
            }
        } catch (e: IOException) {
            Log.w(TAG, "art bare scan: $e")
        }
    }

    private fun swept(context: Context) = context.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE).getInt(SWEEP, 0) >= SWEPT

    private fun wake(context: Context) {
        if (wake != null) return
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "funecomp:link").apply { setReferenceCounted(false) }
        wake = Wake({ wl.acquire(it) }, { if (wl.isHeld) wl.release() }, SystemClock::elapsedRealtime)
    }

    private fun phase(p: Phase) {
        phase = p
        onPhase?.invoke()
    }

    fun thumbs(context: Context): ThumbWorker = synchronized(lock) {
        val c = context.applicationContext
        thumbs ?: ThumbWorker(File(c.filesDir, "thumb"), { link?.session }, { device.card }, { device.has("art") }, ::unitScope, { Kit.host.art }) { Log.i(TAG, it) }.also {
            it.onArt = { synchronized(portLock) { port?.onArt() } }
            it.onMedia = { mediaShown?.invoke() }
            thumbs = it
        }
    }

    private fun precache(t: ThumbWorker, c: Context): Precache = synchronized(lock) {
        precache ?: Precache(
            t,
            { Links.music },
            { shown },
            { link?.session != null && device.has("art") },
            { device.has("quickplay") },
            ::refetchData,
            { device.playback.state.let { if (it.charging == true) Firmwares.lowBattery(c, it) else "dap not charging" } },
            { link?.session?.pushActive == true || art?.busy == true },
            ::fillUnit,
        ) { Log.i(TAG, it) }.also {
            precache = it
            t.onIdle = it::idle
            t.onCheck = { it.poke() }
        }
    }

    private fun fillUnit(): String? = store?.let { "${Ids.crc(it)} ${bootKey()}${if (device.has("artId")) " ids" else ""}" }

    private fun unitScope(): String? = store?.let { s -> device.lib.snap?.let { "${Ids.crc(s)}=${bootKey()}:$it" } }

    private fun bootKey(): String = device.hello?.bootId?.let { java.lang.Long.toUnsignedString(it) } ?: "0"

    fun wantArt(track: Long?, px: Int, album: String?) {
        if (track == null) thumbs?.unwant() else if (device.has("art")) thumbs?.want(track, px, album)
    }

    override fun cover(track: Long, px: Int, named: Long?, artId: Long, done: (LinkPort.Cover) -> Unit): () -> Unit {
        val t = thumbs
        if (t == null) {
            done(LinkPort.Cover.Again)
            return {}
        }
        return t.cover(track, px, named, artId, done)
    }

    override fun lyricsOffset(track: Long, ms: Int?, done: (Int?, Int?) -> Unit) {
        var got: Int? = null
        send(Msg.LYR_OFFSET, Req.lyrOffset(track, ms), "lyr offset ${java.lang.Long.toUnsignedString(track)} ${ms ?: "read"}", ok = { got = LyrOffsetReply.from(it).ms }, done = { code, _ -> done(code, got) })
    }

    override fun lyricsOffsetEdit(edit: OffsetEdit?) {
        offset = edit
    }

    override fun phoneOffset(key: PhoneKey, ms: Int?, done: (Int?, Int?) -> Unit) {
        if (ms != null && ms !in -Proto.lyrOffsetMaxMs..Proto.lyrOffsetMaxMs) return done(Err.badValue, null)
        if (ms != null) {
            phoneLyrics.offset(key, ms)
            phoneKit.poke()
        }
        done(null, phoneLyrics.offset(key))
    }

    override fun phoneCover(crc: Long): ImageBitmap? = phoneCover.image(crc)

    override fun lyricsMode() = app?.let { LyricsMode.on(it) } == true

    override fun lyricsMode(on: Boolean) {
        app?.let { LyricsMode.on(it, on) }
    }

    fun mediaArt(track: Long, px: Int): Bitmap? = thumbs?.media(track, px)

    fun onMediaArt(f: (() -> Unit)?) {
        mediaShown = f
    }

    fun artist(context: Context, http: Http = UrlHttp()): ArtistArt = synchronized(lock) {
        thumbs(context)
        app = context.applicationContext
        artist ?: run {
            val c = context.applicationContext
            val version = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
            network(c)
            val blocks = ArtBlocks(File(c.filesDir, "artblock.tsv"), ledger = PushLedger()) { Log.w(TAG, it) }
            val dropFile = File(c.filesDir, DROPS)
            val drops = ArtBlocks(dropFile) { Log.w(TAG, it) }
            moveDrops(blocks, drops, dropFile)
            artDrops = drops
            val picks = ArtPicks(File(c.filesDir, "artpick.tsv"), ArtCrops(File(c.filesDir, "artcrop.tsv")) { Log.w(TAG, it) }) { Log.w(TAG, it) }
            targets(c)
            ArtistArt(http, codec, ArtCache(File(c.filesDir, "art")), { Main.sources(c) }, Agents.of(version), online = { online }, blocks = blocks, picks = picks, gallery = GalleryStore(File(c.filesDir, "pickimg")), log = artLog, browseLog = { Log.i(TAG, it.replace(SECRET, "$1=x")) }, targets = { targets }, extensions = listOf(YouTubeArt(artLog))).also {
                artist = it
                showBlocked { blocks.records() }
                showPicks { picks.list() }
                blockExec.execute { gallery(it) }
                Thread({ credits = it.credits() }, "art-credits").apply { isDaemon = true }.start()
            }
        }
    }

    private fun dropped(d: ArtBlocks, key: String, mbid: String?, name: String, crcs: Set<Long>) =
        d.cleared(key, mbid, name, System.currentTimeMillis(), d.drops().firstOrNull { it.key == key }?.crcs.orEmpty() + crcs)

    private fun moveDrops(blocks: ArtBlocks, drops: ArtBlocks, file: File) {
        val moved = blocks.drops().filter { it.cleared }
        if (moved.isEmpty()) return
        for (d in moved) {
            if (drops.drops().any { it.key == d.key && it.at >= d.at }) continue
            drops.cleared(d.key, d.mbid, d.name, d.at, d.crcs)
            d.applied.forEach { drops.applied(d, it) }
        }
        saving("drops") { drops.save() }
        val landed = ArtBlocks(file) { Log.w(TAG, it) }.drops().mapTo(HashSet()) { it.key }
        if (moved.any { it.key !in landed }) {
            Log.w(TAG, "art drops not moved")
            return
        }
        moved.forEach { blocks.remove(it) }
        saving("blocks") { blocks.save() }
        Log.i(TAG, "art drops moved ${moved.size}")
    }

    private fun pending(context: Context): Pending = synchronized(lock) {
        pending ?: Pending(File(context.applicationContext.filesDir, "art/pending.txt")) { Log.w(TAG, it) }.also { pending = it }
    }

    private fun sentLog(context: Context): SentLog {
        synchronized(lock) { sentLog }?.let { return it }
        val l = SentLog(File(context.applicationContext.filesDir, SENT_LOG), dirSync = Scrobbles::syncDir) { Log.w(TAG, it) }
        return synchronized(lock) { sentLog ?: l.also { sentLog = it } }
    }

    private fun cardChoices(context: Context): CardChoices {
        synchronized(lock) { cardChoices }?.let { return it }
        val c = CardChoices(File(context.applicationContext.filesDir, CARD_CHOICES), dirSync = Scrobbles::syncDir) { Log.w(TAG, it) }
        return synchronized(lock) { cardChoices ?: c.also { cardChoices = it } }
    }

    private fun seenTimes(context: Context): SeenTimes {
        synchronized(lock) { seenTimes }?.let { return it }
        val t = SeenTimes(File(context.applicationContext.filesDir, SEEN_TIMES), dirSync = Scrobbles::syncDir) { Log.w(TAG, it) }
        return synchronized(lock) { seenTimes ?: t.also { seenTimes = it } }
    }

    fun sourcesChanged() {
        resetBackdrop()
        art?.want()
    }

    fun phoneAudio(playing: Boolean) {
        Log.i(TAG, "phone a2dp ${if (playing) "playing" else "idle"}")
        if (!playing) art?.want()
    }

    fun reordered() {
        synchronized(refreshLock) {
            refreshFor = device.playback.state.artists
            refreshNames = HashSet(device.playback.state.artists)
        }
        trigger.incrementAndGet()
        art?.want()
    }

    private fun refreshing(name: String): Boolean = synchronized(refreshLock) {
        if (refreshFor != device.playback.state.artists) refreshNames.clear()
        refreshNames.remove(name)
    }

    override fun blockArt(e: ArtCache.Entry) {
        val h = device.hello
        resetBackdrop()
        blockExec.execute {
            saving("block ${e.name}") {
                val a = artist ?: return@saving
                val s = a.withSha(e)
                if (a.blocked(s)) Log.i(TAG, "art block ${e.name} already recorded") else blockArt(s, shownCrc(a, e, h))
            }
        }
    }

    override fun wrongArtist(e: ArtCache.Entry) {
        val h = device.hello
        resetBackdrop()
        blockExec.execute {
            saving("wrong artist ${e.name}") {
                val a = artist ?: return@saving
                if (rejected(a, e)) Log.i(TAG, "art wrong artist ${e.name} already recorded") else wrongArtist(e, shownCrc(a, e, h))
            }
        }
    }

    override fun unitPhoto(done: (UnitPhoto?) -> Unit) {
        val f = forward
        val a = artist
        val w = art
        if (f == null || a == null || w == null || session() == null || device.hello?.has("imgSource") != true) return done(null)
        f.relist { entries ->
            val p = entries?.let { photoOf(a, device.playback.state, it) }
            main.post { done(p) }
        }
        trigger.incrementAndGet()
        w.want()
    }

    private fun photoOf(a: ArtistArt, st: State, entries: List<ImgEntry>): UnitPhoto? = artistTargets(st).firstNotNullOfOrNull { t ->
        val mbid = Names.mbid(t.mbid)
        entries.firstOrNull { ArtKey.fold(it.name) == ArtKey.fold(t.name) || (mbid != null && it.mbid == mbid) }
            ?.takeIf { a.candidates(t.name, mbid).all { a.blocked(it) || rejected(a, it) } }
            ?.let { UnitPhoto(it.name, Names.mbid(it.mbid) ?: mbid, (it.crc ?: 0L) != 0L, t) }
    }

    private fun rejected(a: ArtistArt, e: ArtCache.Entry): Boolean =
        if (e.channel.isNotEmpty()) e.channel in a.blocks.rejectedChannels(a.resolvedBy(e)) else e.mbid in a.blocks.rejected(a.resolvedBy(e))

    override fun blockUnit(name: String, mbid: String?) {
        val a = artist ?: return
        val e = forward?.listed(session())?.firstOrNull { ArtKey.fold(it.name) == ArtKey.fold(name) }
        val crc = e?.crc?.takeIf { it != 0L }
        if (crc == null) {
            Log.i(TAG, "art block unit photo $name not listed")
            return
        }
        val dev = spec
        blockExec.execute { saving("block unit photo $name") { unitBlock(a, "name:${Names.fold(name)}", name, mbid, crc, e, dev) } }
    }

    private fun shownCrc(a: ArtistArt, e: ArtCache.Entry, h: HelloReply?): Long? {
        h ?: return null
        if (h.has("imgSource")) a.pushCrc(e)?.let { return it }
        return a.renderedCrc(e, h.backdropW ?: return null, h.backdropH ?: return null)
    }

    private fun crcs(a: ArtistArt, e: ArtCache.Entry, w: Int?, h: Int?): Set<Long> =
        setOfNotNull(if (w != null && h != null) a.renderedCrc(e, w, h) else null, a.pushCrc(e))

    private fun blockSet(a: ArtistArt, e: ArtCache.Entry, crc: Long?): Set<Long> {
        val h = device.hello
        val s = a.withSha(e)
        return setOfNotNull(crc) + crcs(a, e, h?.backdropW, h?.backdropH) + app?.let { sentLog(it).crcs(s.source, a.imageId(s), s.sha) }.orEmpty()
    }

    private fun heldCrcs(context: Context, a: ArtistArt, key: String): Set<Long> =
        a.cache.crcs(key) + a.picks.list().filter { it.kind == ArtPicks.IMAGE && key in it.keys }.flatMapTo(HashSet()) { pickCrcs(context, a, it) }

    private fun pickCrcs(context: Context, a: ArtistArt, p: ArtPicks.Pick): Set<Long> =
        a.cache.crcs(p.cacheKey) + a.cache.hit(p.cacheKey)?.let { e -> sentLog(context).crcs(e.source, a.imageId(e), a.withSha(e).sha) }.orEmpty()

    private fun lifted(context: Context, a: ArtistArt, r: ArtBlocks.Record): Set<Long> {
        val f = Names.fold(r.name)
        return a.picks.list().filter { it.at > r.at && (r.key in it.keys || Names.fold(it.name) == f) }.flatMapTo(HashSet()) { pickCrcs(context, a, it) }
    }

    private fun own(context: Context, a: ArtistArt, name: String, mbid: String?, crcs: Set<Long>, unread: Boolean = false): Boolean =
        crcs.any { sentLog(context).sent(name, it) } || a.candidates(name, mbid).any { e -> ownCrcs(a, e)?.any { it in crcs } ?: unread }

    private fun pickTimes(a: ArtistArt): (String, String?) -> Long? {
        val picks = a.picks.list()
        val named = picks.groupBy { ArtKey.fold(it.name) }
        return { n, m -> (named[ArtKey.fold(n)].orEmpty() + listOfNotNull(a.picks.of(m, n)?.takeIf { it in picks })).maxOfOrNull { it.at } }
    }

    private fun ownCrcs(a: ArtistArt, e: ArtCache.Entry): Set<Long>? = try {
        a.cache.crcs(e.key)
    } catch (x: StoreException) {
        Log.w(TAG, "art crcs ${e.name} not saved: ${x.message}", x)
        null
    }

    private val ArtistArt.pushes: PushLedger get() = requireNotNull(blocks.ledger) { "art blocks with no push ledger" }

    private fun blockArt(e: ArtCache.Entry, crc: Long?, after: () -> Unit = {}) {
        val a = artist ?: return
        val s = a.withSha(e)
        a.blocks.add(ArtBlocks.Block(s.key, s.mbid, s.source, a.imageId(s), s.sha, s.name, System.currentTimeMillis(), crc = crc, crcs = blockSet(a, e, crc)))
        after()
        Log.i(TAG, "art block ${e.name} ${e.source} ${a.imageId(e)}")
        blockedArt(a) { a.forget(e) }
    }

    private fun wrongArtist(e: ArtCache.Entry, crc: Long?, after: () -> Unit = {}) {
        val a = artist ?: return
        val by = a.resolvedBy(e)
        a.blocks.add(ArtBlocks.Reject(e.key, e.mbid, by, e.name, System.currentTimeMillis(), crc = crc, channel = e.channel, crcs = blockSet(a, e, crc)))
        after()
        Log.i(TAG, "art wrong artist ${e.name} ${e.mbid} by $by")
        blockedArt(a) { a.forget(e) }
    }

    private fun artAsk(q: ArtBlock, st: State, dev: String?, w: Int?, h: Int?, r: Responder) {
        val cmd = q.cmd
        val name = q.name?.takeIf { it.isNotBlank() }
        val crc = q.crc
        val code = if (cmd == null || name == null || crc == null) Err.badValue else try {
            artAsk(cmd == Enums.BlockCmd.wrongArtist, name, Names.mbid(q.mbid), crc, st, dev, w, h)
        } catch (e: StoreException) {
            Log.w(TAG, "art ask $name not saved: ${e.message}", e)
            Err.busy
        }
        if (code == null) r.ok() else r.error(code, ASK_ERRORS.getValue(code))
        Log.i(TAG, "art ask ${Enums.BlockCmd.names[cmd ?: -1]} $name -> ${code ?: "ok"}")
    }

    private fun artAsk(wrong: Boolean, name: String, mbid: String?, crc: Long, st: State, dev: String?, w: Int?, h: Int?): Int? {
        val a = artist ?: return Err.busy
        val found = a.candidates(name, mbid).map { it to crcs(a, it, w, h) }
        var hits = found.filter { crc in it.second }.map { it.first }
        if (hits.size > 1 && mbid != null) hits = hits.filter { it.mbid == mbid }.ifEmpty { hits }
        val i = st.artists.indexOfFirst { Names.fold(it) == Names.fold(name) }
        val stMbid = st.mbids.getOrNull(i)?.takeIf { it.isNotBlank() }
        if (wrong) {
            if (stMbid != null) return Err.refused
            if (hits.any { !a.wrongArtistOffered(a.withSha(it), name) }) return Err.refused
        }
        if (hits.isNotEmpty()) {
            val origin = ArtPusher.origin(st.source)
            val push = { a.pushes.addPush(name, if (wrong) null else stMbid ?: mbid, Origins.of(origin)) }
            for (e in hits) {
                if (!wrong && a.picked(e)) {
                    blockPick(e, crc, origin)
                    continue
                }
                val done = if (!wrong) a.blocked(a.withSha(e)) else rejected(a, e)
                if (done) Log.i(TAG, "art ask ${e.name} already recorded")
                else if (wrong) wrongArtist(e, crc, push)
                else blockArt(e, crc, push)
            }
            return null
        }
        val key = "name:${Names.fold(name)}"
        if (unitRecord(a, key, crc) != null) return Err.notFound
        val keys = found.mapTo(HashSet()) { it.first.key } + a.keyOf(name, mbid)
        val r = a.blocks.covering(wrong, name, keys, mbid, crc, dev)
        if (r != null) return if (r is ArtBlocks.Reject && !a.resolves(r.resolvedBy, name)) Err.refused else null
        val c = app
        if (found.any { it.second.isNotEmpty() } && c != null && sentLog(c).sent(name, crc)) return Err.staleRev
        if (recorded(a, name, keys, crc)) return Err.notFound
        unitBlock(a, key, name, mbid, crc, forward?.listed(session())?.firstOrNull { ArtKey.fold(it.name) == ArtKey.fold(name) }, dev)
        return Err.notFound
    }

    private fun recorded(a: ArtistArt, name: String, keys: Set<String>, crc: Long): Boolean = a.blocks.records().any { r ->
        (r.key in keys || Names.fold(r.name) == Names.fold(name)) && when (r) {
            is ArtBlocks.Block -> crc in r.crcs + setOfNotNull(r.crc)
            is ArtBlocks.Reject -> crc in r.crcs + setOfNotNull(r.crc)
            is ArtBlocks.Drop -> false
        }
    }

    private fun unitRecord(a: ArtistArt, key: String, crc: Long): ArtBlocks.Block? =
        a.blocks.records().filterIsInstance<ArtBlocks.Block>().firstOrNull { it.key == key && it.source.isEmpty() && crc in it.crcs + setOfNotNull(it.crc) }

    private fun unitBlock(a: ArtistArt, key: String, name: String, mbid: String?, crc: Long, e: ImgEntry?, dev: String?) {
        val old = unitRecord(a, key, crc)
        if (old != null && (dev == null || dev !in old.applied)) {
            Log.i(TAG, "art block unit photo $name already recorded")
            return
        }
        val c = app
        val held = e?.srcCrc?.takeIf { c != null && !own(c, a, name, mbid, setOf(it), unread = true) }
        val now = System.currentTimeMillis()
        if (old != null) {
            synchronized(a.blocks) {
                a.blocks.remove(old)
                a.blocks.add(old.copy(at = now, applied = old.applied - setOfNotNull(dev), crcs = old.crcs + crc + setOfNotNull(held)))
            }
            Log.i(TAG, "art block unit photo $name again")
        } else {
            a.blocks.add(ArtBlocks.Block(key, mbid, "", "", "", name, now, crc = crc, crcs = setOfNotNull(crc, held)))
            Log.i(TAG, "art block unit photo $name")
        }
        blockedArt(a) {}
    }

    private fun blockPick(e: ArtCache.Entry, crc: Long?, origin: Int?) {
        val a = artist ?: return
        val p = a.picks.byCache(e.key) ?: return
        val s = a.withSha(e)
        val at = System.currentTimeMillis()
        val set = blockSet(a, e, crc)
        p.keys.forEach { k -> a.blocks.add(ArtBlocks.Block(k, p.mbid, s.source, a.imageId(s), s.sha, p.name, at, crc = crc, crcs = set)) }
        a.picks.add(p.copy(kind = ArtPicks.NONE, was = p.kind, failedAt = null))
        a.pushes.addPush(p.name, p.mbid, Origins.of(origin))
        Log.i(TAG, "art block pick ${p.name} ${s.source} ${a.imageId(s)}")
        showPicks { a.picks.list() }
        blockedArt(a) {
            saving("forget") { a.forget(e.key) }
            a.picks.save()
        }
    }

    private fun askPick(q: ArtPick, r: Responder) {
        val name = q.name?.trim()?.takeIf { it.isNotEmpty() }
        if (name == null || artist == null) {
            val code = if (name == null) Err.badValue else Err.busy
            r.error(code, ASK_ERRORS.getValue(code))
            Log.i(TAG, "art pick ask $name -> $code")
            return
        }
        val target = PickFor(name, Names.mbid(q.mbid), origin = ArtPusher.origin(device.playback.state.source))
        main.post {
            val ask = pickAsk
            val shown = ask?.invoke(target) == true
            val c = app
            val out = when {
                shown -> "shown".also { r.ok(ArtPickReply(true).encode()) }
                c != null && PickNotice.post(c, target) -> "notice".also { r.ok(ArtPickReply(false).encode()) }
                ask == null -> "${Err.refused} $NOT_IN_FRONT".also { r.error(Err.refused, NOT_IN_FRONT) }
                else -> "${Err.refused} $NOTIFICATIONS_OFF".also { r.error(Err.refused, NOTIFICATIONS_OFF) }
            }
            Log.i(TAG, "art pick ask $name -> $out")
        }
        queuedAsk()
    }

    override fun pickHandled(name: String) {
        app?.let { PickNotice.done(it, name) }
    }

    override fun svcSeen(service: String, seq: Long) = update { it.copy(logins = it.logins.seen(service, seq)) }

    override fun svcSheet() {
        app?.let { SvcNotice.clear(it) }
    }

    override fun svcLineShown(id: Int) {
        Svc.view.line?.takeIf { it.id == id }?.let { Log.i(TAG, "svc line shown ${it.line}") }
        Svc.lineShown(id)
    }

    override fun svcCancel() {
        Svc.cancel()
        if (device.logins.shown == null) app?.let { SvcNotice.clear(it) }
    }

    override fun svcKeys(service: String, keys: List<SvcKey>, done: (String) -> Unit) {
        val s = link?.session ?: return done(Svc.NO_REPLY)
        Svc.keys(service, keys, s::request, { Log.i(TAG, it) }) { line -> main.post { done(line) } }
    }

    override fun svcStart(service: String, done: (String?) -> Unit) {
        val s = link?.session ?: return done(Svc.NO_REPLY)
        Svc.start(service, s::request, { seq -> svcJoin(service, seq) }, { t -> main.post { svcFront?.invoke(t) } }, { Log.i(TAG, it) }) { line -> main.post { done(line) } }
    }

    private fun svcJoin(service: String, seq: Long): String? {
        val l = device.logins.open[service]?.takeIf { it.seq == seq } ?: return null
        update { it.copy(logins = it.logins.seen(service, seq, false)) }
        return l.uri
    }

    override fun svcStartCancel(service: String) = Svc.decline(service)

    override fun svcLogout(service: String, account: String, downloads: Long?, done: (String?) -> Unit) {
        val s = link?.session ?: return done(Svc.NO_REPLY)
        Svc.logout(service, account, downloads, s::request, { device.accounts?.get(service)?.signedIn == false }, { Log.i(TAG, it) }) { line -> main.post { done(line) } }
    }

    override fun svcReopened() = Svc.reopened()

    override fun svcTake(service: String, seq: Long, link: String, host: String?, listed: Boolean): SvcOpens.Verdict {
        val known = host != null && Svc.opens.known(service, host)
        val armed = Svc.armed(service, seq, link)
        val v = Svc.opens.take(service, seq, link, listed, known, SvcOpens.Kind.OPEN, SystemClock.elapsedRealtime(), Svc.spendTap() || armed)
        if (armed) Svc.armTaken(service, seq, link)
        Log.i(TAG, "svc take $service $seq listed=$listed known=$known armed=$armed -> ${v.name.lowercase()}")
        return v
    }

    override fun svcKnown(service: String, host: String) = Svc.opens.remember(service, host)

    fun svcUnseen() = update { it.copy(logins = it.logins.unseen()) }

    fun svcAway() {
        Svc.waiting?.let { (service, seq, link) -> svcNotice(service, seq, link) }
        device.logins.shown?.let { svcNotice(it.service, it.seq, it.uri.orEmpty()) }
    }

    private fun svcNotice(service: String, seq: Long, link: String) = main.post {
        val c = app ?: return@post
        if (svcShown?.invoke() == true || Svc.opens.opened(service, seq, link)) return@post
        val armed = Svc.armed(service, seq, link)
        val v = Svc.opens.take(service, seq, link, true, true, SvcOpens.Kind.NOTICE, SystemClock.elapsedRealtime(), armed)
        if (v == SvcOpens.Verdict.NONE) return@post
        val posted = SvcNotice.post(c, Svc.nameOf(service), silent = v == SvcOpens.Verdict.ASK)
        if (posted && armed) Svc.armNoticed(service, seq, link)
        Log.i(TAG, "svc notice ${if (posted) "posted" else "off"}${if (v == SvcOpens.Verdict.ASK) " silent" else ""}")
    }

    private fun svcPush(type: Int, body: Node, before: SvcLogins) {
        if (type == Msg.SVC_LOGIN) {
            val pushed = SvcLogin.from(body)
            Svc.loginSeen(pushed)
            val l = pushed.service?.let { device.logins.open[it] } ?: return
            if (before.open[l.service]?.seq == l.seq) return
            Log.i(TAG, "svc login ${l.service} ${l.seq} ok=${l.ok}")
            if (l.ok) {
                svcNotice(l.service, l.seq, l.uri.orEmpty())
                return
            }
            svcSeen(l.service, l.seq)
            Svc.refusedLogin(l.service, l.seq, l.uri.orEmpty())
            return
        }
        val e = SvcLoginEnd.from(body)
        val code = before.open[e.service]?.takeIf { it.seq == e.seq }
        if (code != null) Svc.over(e)
        val pkce = code == null && Svc.ended(e)
        Log.i(TAG, "svc login end ${e.service} ${e.seq} ${Enums.SvcLoginResult.names[e.result ?: -1]} ${if (code != null) "code" else if (pkce) "pkce" else "unknown"}")
        if (code != null && e.result == Enums.SvcLoginResult.done) Svc.signedIn(code.service)
        if ((code != null || pkce) && device.logins.shown == null && Svc.asking == null) app?.let { SvcNotice.clear(it) }
    }

    private fun svcAnswer(r: Responder): (Svc.Answer) -> Unit = { a ->
        when (a) {
            is Svc.Answer.Redirect -> r.ok(SvcPkceReply(a.url).encode())
            is Svc.Answer.Error -> r.error(a.code, a.text)
        }
        Log.i(TAG, "svc pkce answer ${if (a is Svc.Answer.Redirect) "redirect len=${a.url.length}" else "error ${(a as Svc.Answer.Error).code}"}")
    }

    private fun svcAsk(q: SvcPkce, r: Responder) {
        val out = Svc.pkce(q, device.hello, svcAnswer(r))
        Log.i(TAG, "svc pkce $out")
        Svc.waiting?.let { (service, seq, link) -> svcNotice(service, seq, link) }
    }

    override fun pickLink(text: String, name: String, done: (Previewed) -> Unit) = resolve(done, PickLink.UNREACHABLE, name) { a, r -> a.offer(text, r) }

    override fun takeTile(t: Tile, done: (Previewed) -> Unit) = resolve(done, PickLink.UNREACHABLE) { a, r -> a.take(t, r) }

    fun galleryPicked(read: () -> Gallery?, done: (Previewed) -> Unit) = resolve(done, PickLink.NOT_IMAGE) { a, _ ->
        read()?.let { g -> g.jpeg?.let { a.galleryOffer(it, g.name) } ?: Offered.Refused(PickLink.NOT_IMAGE) }
    }

    fun cancelPick() = synchronized(pickLock) { resolving?.cancel() }

    private fun resolve(done: (Previewed) -> Unit, failed: String, name: String = "", get: (ArtistArt, HttpRun) -> Offered?): () -> Unit {
        val run = HttpRun { Log.i(TAG, "art pick http ${it.replace(SECRET, "$1=x")}") }
        synchronized(pickLock) {
            resolving?.cancel()
            resolving = run
        }
        val a = artist
        Thread({
            val p = try {
                if (a == null) Previewed.Refused(failed) else previewed(a, name, get(a, run), run)
            } catch (e: IOException) {
                Previewed.Refused(failed)
            } catch (e: RuntimeException) {
                Log.w(TAG, "art pick: ${e.toString().replace(SECRET, "$1=x")}")
                Previewed.Refused(failed)
            }
            if (run.cancelled) {
                Log.i(TAG, "art pick cancelled")
                return@Thread
            }
            Log.i(TAG, "art pick offer -> ${(p as? Previewed.Refused)?.reason ?: (p as? Previewed.Ok)?.previews?.size?.let { "ok $it" } ?: "closed"}")
            main.post { if (!run.cancelled) done(p) }
        }, "art-pick").apply { isDaemon = true }.start()
        return { run.cancel() }
    }

    private fun previewed(a: ArtistArt, name: String, o: Offered?, run: HttpRun): Previewed {
        if (o == null) return Previewed.Closed
        if (o is Offered.Refused) return Previewed.Refused(o.reason)
        val h = device.hello
        val w = h?.backdropW ?: FETCH_W
        val hh = h?.backdropH ?: FETCH_H
        val drag = h != null && h.has("imgSource") && h.has("imgFocusX")
        val shown = (o as Offered.Ok).offers.mapNotNull { offer ->
            if (run.cancelled) return Previewed.Closed
            if (offer.kind == ArtPicks.ARTIST) {
                val src = offer.mbid?.let { m ->
                    try {
                        a.previewArtist(name.ifBlank { offer.title }, m, w, hh, run)
                    } catch (e: StoreException) {
                        Log.w(TAG, "art preview not saved: ${e.message}", e)
                        null
                    } catch (e: IOException) {
                        if (run.cancelled) return Previewed.Closed
                        null
                    }
                }
                Preview(offer, src?.let { preview(it, w, hh) })
            } else {
                offer.src?.let { src -> if (drag && (SourceJpeg.read(src)?.orientation ?: 0) <= 1) dragPreview(offer, src, w, hh) else preview(src, w, hh)?.let { Preview(offer, it) } }
            }
        }
        return if (shown.isEmpty()) Previewed.Refused(PickLink.NOT_IMAGE) else Previewed.Ok(shown)
    }

    internal fun preview(src: ByteArray, w: Int, h: Int, decode: (ByteArray, (() -> Pair<Double, Double>?) -> Pair<Double, Double>?) -> Pair<Bitmap, Pair<Double, Double>?>? = faced): ImageBitmap? {
        val (bmp, face) = decode(src) { it() } ?: return null
        val r = Crop.rect(bmp.width, bmp.height, w, h, face?.second)
        val crop = Bitmap.createBitmap(bmp, r.x, r.y, r.w, r.h)
        if (crop !== bmp) bmp.recycle()
        val side = maxOf(Resources.getSystem().displayMetrics.run { maxOf(widthPixels, heightPixels) }, maxOf(w, h) * 4)
        val long = maxOf(r.w, r.h)
        if (long <= side) return crop.asImageBitmap()
        val out = Bitmap.createScaledBitmap(crop, maxOf(1, r.w * side / long), maxOf(1, r.h * side / long), true)
        if (out !== crop) crop.recycle()
        return out.asImageBitmap()
    }

    override fun browse(name: String, mbid: String?, px: Int, sections: (List<String>) -> Unit, tile: (String, BrowseTile) -> Unit, sectionDone: (String) -> Unit, search: (BrowseFeed.Search) -> Unit, done: (Boolean) -> Unit): () -> Unit {
        val a = artist ?: run {
            sections(emptyList())
            done(false)
            return {}
        }
        val log: (String) -> Unit = { Log.i(TAG, it.replace(SECRET, "$1=x")) }
        val run = HttpRun { log("art browse http $it") }
        val n = AtomicInteger()
        val pool = Executors.newFixedThreadPool(a.browseWorkers) { r -> Thread(r, "art-browse-${n.incrementAndGet()}").apply { isDaemon = true } }
        run.onCancel { pool.shutdownNow() }
        val out = object : BrowseFeed.Out<ImageBitmap> {
            override fun sections(order: List<String>) = sections(order)

            override fun tile(section: String, t: Tile, image: ImageBitmap) = tile(section, BrowseTile(t, image))

            override fun sectionDone(section: String) = sectionDone(section)

            override fun search(outcome: BrowseFeed.Search) = search(outcome)

            override fun done(ok: Boolean) = done(ok)
        }
        val feed = BrowseFeed({ browseDecode(it, px) }, { main.post(it) }, Clock.SYSTEM, run, { r -> Thread(r, "art-browse-decode").apply { isDaemon = true } }, out, log)
        val t0 = SystemClock.elapsedRealtime()
        browseStart = t0
        Thread({
            Log.i(TAG, "art browse start $name")
            var ended = true
            try {
                a.browse(name, mbid, px, feed, pool.asExec(), run)
            } catch (e: IOException) {
                ended = false
            } catch (e: RuntimeException) {
                Log.w(TAG, "art browse: ${e.toString().replace(SECRET, "$1=x")}")
                feed.fail()
            } finally {
                pool.shutdown()
                val ok = if (ended && !run.cancelled) feed.result.toString() else "cancelled"
                Log.i(TAG, "art browse end $name -> $ok +${SystemClock.elapsedRealtime() - t0}")
                if (ended) feed.finish()
            }
        }, "art-browse").apply { isDaemon = true }.start()
        return { run.cancel() }
    }

    override fun browseShown(section: String) {
        Log.i(TAG, "art browse shown $section +${SystemClock.elapsedRealtime() - browseStart}")
    }

    internal fun dragPreview(offer: Offer, src: ByteArray, w: Int, h: Int, decode: (ByteArray, (() -> Pair<Double, Double>?) -> Pair<Double, Double>?) -> Pair<Bitmap, Pair<Double, Double>?>? = faced): Preview? {
        val (bmp, face) = decode(src) { it() } ?: return null
        val r = Crop.rect(bmp.width, bmp.height, w, h, face?.second)
        val side = maxOf(Resources.getSystem().displayMetrics.run { maxOf(widthPixels, heightPixels) }, maxOf(w, h) * 4)
        val f = minOf(1.0, side.toDouble() / maxOf(r.w, r.h), BACKDROP_MAX.toDouble() / maxOf(bmp.width, bmp.height))
        val out = if (f < 1.0) Bitmap.createScaledBitmap(bmp, maxOf(1, (bmp.width * f).toInt()), maxOf(1, (bmp.height * f).toInt()), true) else bmp
        val faceY = face?.second?.let { it * out.height / bmp.height }
        if (out !== bmp) bmp.recycle()
        val win = Crop.rect(out.width, out.height, w, h, faceY)
        return Preview(offer, null, out.asImageBitmap(), IntRect(win.x, win.y, win.x + win.w, win.y + win.h), faceY)
    }

    override fun pick(target: PickFor, offer: Offer, point: Pair<Int, Int>?) {
        val a = artist ?: return
        val (k, k2) = ArtPicks.keys(target.name, target.mbid, target.library)
        val mbid = if (offer.kind == ArtPicks.ARTIST) offer.mbid else Names.mbid(target.mbid)
        val p = ArtPicks.Pick(k, k2, target.name.trim(), offer.kind, offer.source, offer.url, offer.id, offer.src?.let { ArtCache.sha256(it) } ?: "", offer.credit, mbid, System.currentTimeMillis())
        Log.i(TAG, "art pick ${p.name} ${p.kind} ${p.source} ${p.keys}${point?.let { " point ${it.first},${it.second}" } ?: ""}")
        pickHandled(p.name)
        picked(a) {
            a.picks.list().filter { o -> o.keys.any { it in p.keys } }.forEach { saving("forget") { a.forget(it.cacheKey) } }
            a.picks.add(p)
            a.picks.setPoint(p, point)
            offer.src?.let {
                if (p.source == Sources.GALLERY) saving("gallery") { a.gallery?.put(it) }
                saving("pick") { a.store(p, it) }
            }
            a.pushes.addPush(p.name, mbid, Origins.of(if (target.library) Enums.ImgOrigin.library else target.origin))
            app?.let { c -> cardChoices(c).drop(p.name, mbid) }
        }
    }

    override fun conflict(name: String, mbid: String?, shown: ArtCache.Entry?, done: (Conflict?) -> Unit) {
        val a = artist
        val f = forward
        val c = app
        if (a == null || f == null || c == null) {
            main.post { done(null) }
            return
        }
        val s = session()
        conflictExec.execute {
            val r = conflictOf(c, a, f.foreignDrawn(s)[ArtKey.fold(name)], name, Names.mbid(mbid), shown)
            main.post { done(r) }
        }
    }

    private fun conflictOf(context: Context, a: ArtistArt, drawn: Set<Long>?, name: String, mbid: String?, shown: ArtCache.Entry?): Conflict? {
        if (drawn == null) return null
        if (a.picks.of(mbid, name) != null || a.picks.list().any { ArtKey.fold(it.name) == ArtKey.fold(name) }) return null
        val e = shown ?: a.cachedEntry(name, mbid) ?: return null
        if (a.picked(e) || a.blocked(e) || rejected(a, e)) return null
        val own = ownCrcs(a, e) ?: return null
        if (drawn.any { it in own }) return null
        val chosen = cardChoices(context).chosen(name, mbid)
        if (!chosen) Log.i(TAG, "art conflict $name offered")
        return Conflict(name, mbid, chosen)
    }

    override fun keepCard(name: String, mbid: String?) {
        val c = app ?: return
        conflictExec.execute {
            cardChoices(c).add(name, mbid, System.currentTimeMillis())
            Log.i(TAG, "art conflict $name card")
        }
    }

    override fun usePhone(target: PickFor, shown: ArtCache.Entry?) {
        val a = artist ?: return
        blockExec.execute {
            val e = shown ?: a.cachedEntry(target.name, Names.mbid(target.mbid)) ?: return@execute
            val src = a.source(e) ?: return@execute
            Log.i(TAG, "art conflict ${target.name} phone")
            val o = Offer(ArtPicks.IMAGE, e.source, e.url, e.id, e.credit, e.mbid, e.name, src)
            main.post { pick(target, o, null) }
        }
    }

    override fun undoPick(p: ArtPicks.Pick) {
        val a = artist ?: return
        val d = requireNotNull(artDrops) { "art drops with no artist" }
        Log.i(TAG, "art undo pick ${p.name}")
        pickHandled(p.name)
        picked(a) {
            val set = a.cache.hit(p.cacheKey)?.let { blockSet(a, it, null) }.orEmpty()
            a.picks.remove(p)
            p.keys.forEach { k -> dropped(d, k, p.mbid, p.name, set) }
            saving("drops") { d.save() }
            dropsSaved()
            saving("forget") { a.forget(p.cacheKey) }
            a.pushes.addPush(p.name, Names.mbid(p.key))
        }
    }

    override fun tryAgain(p: ArtPicks.Pick) {
        val a = artist ?: return
        Log.i(TAG, "art pick try again ${p.name}")
        picked(a) { a.picks.retry(p) }
    }

    private fun picked(a: ArtistArt, change: () -> Unit) {
        blockExec.execute {
            forgetting()
            saving("pick") { change() }
            saving("picks") { a.picks.save() }
            saving("blocks") { a.blocks.save() }
            gallery(a)
            resetBackdrop()
            decoded.clear()
            showPicks { a.picks.list() }
            trigger.incrementAndGet()
            art?.want()
            credits = a.credits()
        }
    }

    private fun showPicks(list: () -> List<ArtPicks.Pick>) = synchronized(blockedLock) { picks = list() }

    private fun gallery(a: ArtistArt) {
        a.pruneGallery()?.takeIf { it > 0 }?.let { Log.i(TAG, "art pick pruned $it") }
        galleryMissing = a.galleryMissing()
    }

    override fun unblock(r: ArtBlocks.Record) {
        val a = artist ?: return
        Log.i(TAG, "art unblock ${r.name}")
        showBlocked { blocked - r }
        blockExec.execute {
            forgetting()
            if (r is ArtBlocks.Block) {
                a.picks.none(r.key)?.takeIf { it.source == r.source && it.id == r.id }?.let { p ->
                    a.blocks.records().filter { it is ArtBlocks.Block && it != r && it.key in p.keys && it.at == r.at && it.source == r.source && it.id == r.id }.forEach { a.blocks.remove(it) }
                    a.picks.add(p.copy(kind = p.was, was = ""))
                    saving("picks") { a.picks.save() }
                    showPicks { a.picks.list() }
                }
            }
            if (r is ArtBlocks.Reject) {
                saving("names") { a.forgetName(r.resolvedBy) }
                saving("forget") { a.forget("name:${Names.fold(r.name)}") }
                saving("forget") { a.forget("name:${Names.fold(r.resolvedBy)}") }
            }
            saving("forget") { a.forget(r.key) }
            a.blocks.remove(r)
            saving("blocks") { a.blocks.save() }
            showBlocked { a.blocks.records() }
            trigger.incrementAndGet()
            art?.want()
        }
    }

    private fun showBlocked(list: () -> List<ArtBlocks.Record>) = synchronized(blockedLock) { blocked = list() }

    private fun saving(step: String, write: () -> Unit) {
        try {
            write()
        } catch (e: StoreException) {
            Log.w(TAG, "art $step not saved: ${e.message}", e)
        }
    }

    override fun clearArt(source: String?) {
        val a = artist ?: return
        val d = requireNotNull(artDrops) { "art drops with no artist" }
        blockExec.execute {
            forgetting()
            val crcs = HashMap<String, Set<Long>>()
            val sent = app?.let { sentLog(it) }
            val met = ArrayList<ArtCache.Entry>()
            val seen = { e: ArtCache.Entry, c: Set<Long> ->
                met += e
                crcs[e.key] = c + sent?.crcs(e.source, a.imageId(e), e.sha.ifEmpty { a.source(e)?.let { ArtCache.sha256(it) }.orEmpty() }).orEmpty()
            }
            val gone = try {
                if (source == null) a.clearAll(seen) else a.clearSource(source, seen)
            } catch (e: IOException) {
                Log.w(TAG, "art clear ${source ?: "all"} not saved: ${e.message}", e)
                try {
                    met.filter { a.hitAt(it.key) != it.at }
                } catch (_: IOException) {
                    emptyList()
                }
            }
            for (e in gone) dropped(d, e.key, e.mbid, e.name, crcs[e.key].orEmpty())
            saving("drops") { d.save() }
            if (source == null) app?.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)?.edit()?.remove(SWEEP)?.apply()
            Log.i(TAG, "art clear ${source ?: "all"} ${gone.size}")
            resetBackdrop()
            decoded.clear()
            trigger.incrementAndGet()
            art?.want()
            credits = a.credits()
        }
    }

    override fun artUsage(done: (Map<String?, ArtCache.Usage>) -> Unit) {
        val a = artist ?: return
        blockExec.execute {
            val u = a.usage()
            main.post { done(u) }
        }
    }

    override fun backdropRead() = lastBackdropRead

    override fun backdropOf(image: ImageBitmap) = backdrop?.takeIf { it.image === image }?.artists

    private fun resetBackdrop() = synchronized(backdropLock) {
        backdropRev++
        backdrop = null
        backdropFor = null
        lastBackdropRead = null
    }

    private fun blockedArt(a: ArtistArt, forget: () -> Unit) {
        resetBackdrop()
        showBlocked { a.blocks.records() }
        trigger.incrementAndGet()
        blockExec.execute {
            forgetting()
            saving("blocks") { a.blocks.save() }
            saving("picks") { forget() }
            decoded.clear()
            trigger.incrementAndGet()
            art?.want()
            credits = a.credits()
        }
    }

    fun session(): Session? = link?.session

    @Volatile var apps = Apps()

    fun bulkSending() = Firmwares.sending || apps.bulk

    fun holdWake(tag: String, ms: Long) = wake?.hold(tag, ms)

    fun dropWake(tag: String) = wake?.drop(tag)

    private fun gate(): Boolean {
        val bulk = bulkSending()
        val open = PushGate.open(device, SystemClock.elapsedRealtime()) && !bulk
        if (open) scanCancel?.invoke()
        if (open) wake?.hold(ART, ART_WAKE_MS) else wake?.drop(ART)
        return open
    }

    @Volatile var a2dp: android.bluetooth.BluetoothA2dp? = null

    @Volatile var phoneA2dp: () -> Boolean = ::a2dpPlaying

    @Volatile var mainA2dp: android.bluetooth.BluetoothA2dp? = null

    @Volatile var scanCancel: (() -> Unit)? = null

    val boards = Boards()

    internal fun a2dpPlaying(): Boolean {
        val p = a2dp ?: mainA2dp ?: return false
        return try {
            p.connectedDevices.any { p.isA2dpPlaying(it) }
        } catch (_: SecurityException) {
            false
        }
    }

    private fun bluetooth(): Boolean = PushGate.bluetooth(device) || phoneA2dp()

    internal fun refetchData(): Boolean = held(!bulkSending() && !phoneA2dp() && PushGate.refetch(device, SystemClock.elapsedRealtime()))

    internal fun refetchRearm(): Boolean = held(!bulkSending() && PushGate.rearm(device))

    private fun held(open: Boolean): Boolean {
        if (open) wake?.hold(ART, ART_WAKE_MS)
        return open
    }

    internal val wakeHeld: Set<String> get() = wake?.held ?: emptySet()

    private fun phoneGate(): Boolean {
        val open = PushGate.phoneArt(device) && !bulkSending() && !PushGate.card(device)
        if (open) wake?.hold(ART, ART_WAKE_MS)
        return open
    }

    internal fun libPage(s: Session, offset: Long, rev: Long?): Session.Result {
        val key = "lib ${Enums.View.artists}  $offset $rev"
        once(key)
        val snap = device.lib.keyed(Enums.View.artists)
        val r = s.call(Msg.LIB_GET, Req.libGet(Enums.View.artists, "", offset, LIB_PAGE, rev.takeUnless { snap }, rev.takeIf { snap }))
        forget(key)
        return r
    }

    private fun worker(context: Context, l: Link): ArtWorker {
        val (a, drops) = synchronized(lock) { artist(context) to requireNotNull(artDrops) { "art drops with no artist" } }
        val forward = Forward(
            { device },
            { name, mbid, w, h, library, http ->
                val search = !library || unmetered
                if (refreshing(name)) {
                    a.refresh(name, mbid, w, h, search, http).also { synchronized(backdropLock) { backdropFor = null } }
                } else {
                    a.get(name, mbid, w, h, search, http)
                }
            },
            ::gate,
            { !shown && online && !breaker.open && (unmetered || swept(context)) },
            { !shown && !bulkSending() },
            ::libPage,
            breaker,
            { online },
            { credits = a.credits() },
            object : Forward.Marks {
                override fun begin() = a.beginMark()
                override fun mark(): Any = a.mark()
                override fun holds(mark: Any) = mark is ArtistArt.Mark && a.holds(mark, unmetered)
            },
            Forward.Blocks(a.blocks, { spec }, a::keyOf, a::hasHit, drops, { r -> lifted(context, a, r) }, { k -> heldCrcs(context, a, k) }) { !bulkSending() && !PushGate.card(device) },
            a::known,
            { !shown },
            { PushGate.card(device) },
            pending(context),
            ::phoneGate,
            object : Forward.Upgrades {
                override fun due() = a.upgrades().map { it.name to it.mbid }
                override fun run(name: String, mbid: String?, w: Int, h: Int, http: HttpRun) =
                    a.cachedEntry(name, mbid)?.takeIf { a.upgradable(it) }?.let { e -> a.upgrade(e, w, h, http).let { Forward.Upgraded(it.replaced, it.bytes, e.key, it.at) } }
                override fun open() = !shown && online && !breaker.open && unmetered
                override fun at(key: String) = a.hitAt(key)
            },
            { Main.sources(context).anyOn },
            FullPush(FullSource(a.cache, a.codec, log = artLog) { k -> a.picks.byCache(k)?.let { a.picks.point(it) } }, ::bluetooth) { Log.i(TAG, it) },
            Forward.Refetch(
                ::refetchData,
                ::refetchRearm,
                { unmetered },
                { device.card.epoch },
                { device.playback.state.playing == true },
            ),
            { t -> t.key?.let { k -> a.cache.hit(k)?.let { e -> sentLog(context).add(t.name, k, e.source, a.imageId(e), a.withSha(e).sha, t.crc, t.size) } } },
            mine = { n, m, c -> own(context, a, n, m, c) },
            pushed = { n, crc, made -> sentLog(context).sent(n, crc, made) },
            times = { seenTimes(context) },
            picked = { pickTimes(a) },
            chosen = { n, m -> cardChoices(context).chosen(n, m) },
        ) { Log.i(TAG, it.replace(SECRET, "$1=x")) }
        this.forward = forward
        return ArtWorker(
            { l.session },
            { s, run ->
                try {
                    a.scanPlaceholders().takeIf { it > 0 }?.let { Log.i(TAG, "art placeholders dropped $it") }
                } catch (e: StoreException) {
                    if (stuckPlaceholders.add(e.message.orEmpty())) Log.w(TAG, "art placeholders not saved: ${e.message}", e)
                }
                scanBare(context, a, run.http)
                forward.run(s, run::live, run.http)
            },
            { final -> !shown || showBackdrop(a, final) },
            { http -> if (shown) fetch(a, http) },
            trigger = { trigger.get() },
            onHttp = { url ->
                Log.i(TAG, "art http ${url.replace(SECRET, "$1=x")}")
                if (PushGate.open(device, SystemClock.elapsedRealtime()) || PushGate.phoneArt(device)) wake?.hold(ART, ART_WAKE_MS)
            },
            ended = {
                wake?.drop(ART)
                precache?.poke()
            },
            later = { ms, go -> main.postDelayed({ go() }, ms) },
        ) { r, e ->
            try {
                if (r != null) Log.i(TAG, "art ${r.stop} ${r.counts()}")
                if (r?.complete == true && !swept(context)) context.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE).edit().putInt(SWEEP, SWEPT).apply()
                if (e != null) Log.w(TAG, "art: ${e.toString().replace(SECRET, "$1=x")}")
                credits = a.credits()
            } catch (t: Throwable) {
                Log.w(TAG, "art done: $t")
            }
        }
    }

    private fun fetch(a: ArtistArt, http: HttpRun) {
        val h = device.hello
        val w = h?.backdropW ?: FETCH_W
        val hh = h?.backdropH ?: FETCH_H
        for ((name, mbid) in Forward.playingArtists(device.playback.state)) {
            try {
                if (a.get(name, mbid, w, hh, run = http) != null) return
            } catch (e: IOException) {
                Log.w(TAG, "art fetch $name: ${e.toString().replace(SECRET, "$1=x")}")
            }
        }
    }

    private fun showBackdrop(a: ArtistArt, final: Boolean): Boolean {
        val s = device.playback.state
        if (s.artists == backdropFor && backdrop != null) return true
        val rev = backdropRev
        val found = s.artists.withIndex().firstNotNullOfOrNull { (i, n) -> a.cachedEntry(n, s.mbids.getOrNull(i))?.let { i to it } }
        val e = found?.second
        if (e == null) {
            if (final || backdrop?.artists != s.artists) {
                synchronized(backdropLock) {
                    backdropFor = s.artists
                    backdrop = null
                    lastBackdropRead = BackdropRead(s.artists, false)
                }
                decoded.clear()
            }
            return false
        }
        val full = a.withSha(e)
        val wrong = a.wrongArtistOffered(full, s.artists[found.first]) && s.mbids.getOrNull(found.first).isNullOrBlank()
        val id = "${e.key}@${e.at}"
        val art = decoded.get(id) {
            a.source(e)?.let { src -> faced(src) { detect -> faces.get(id) { Found(detect()) }?.at } }?.let { (bmp, face) ->
                BackdropArt(bmp.asImageBitmap(), face?.let { it.first / bmp.width to it.second / bmp.height })
            }
        } ?: return dropOthers(s.artists, rev)
        synchronized(backdropLock) {
            if (rev != backdropRev || a.blocked(full)) return dropOthers(s.artists, rev)
            backdropFor = s.artists
            backdrop = BackdropArt(art.image, art.face, full, wrong, point = if (a.picked(full)) a.picks.byCache(full.key)?.let { a.picks.point(it) } else null, artists = s.artists)
            lastBackdropRead = BackdropRead(s.artists, true)
        }
        return true
    }

    private fun dropOthers(artists: List<String>, rev: Int): Boolean {
        synchronized(backdropLock) {
            if (rev == backdropRev && backdrop?.artists != artists) resetBackdrop()
        }
        return false
    }

    private fun drop() {
        generation++
        sessions++
        portClosed()
        synchronized(portLock) { port?.onStop() }
        main.post { lastSent.clear() }
        app?.let {
            PickNotice.clear(it)
            SvcNotice.clear(it)
        }
        Svc.dropped()
        Scrobbles.unlinked()
        Firmwares.dropped()
        Players.dropped()
        spec = null
        synchronized(asked) {
            asked.clear()
            blocks.clear()
        }
        art?.stop()
        art = null
        artKey = null
        precache?.stop()
        val old = link ?: return
        link = null
        Log.i(TAG, "link stop")
        Thread({ old.stop() }, "link-stop").apply { isDaemon = true }.start()
    }

    override fun transport(cmd: Int, seekMs: Long?, on: Boolean?, repeat: Int?) {
        if (preRefused(device.transportRefusal(cmd))) return
        val refusable = cmd != Enums.TransportCmd.pause && cmd != Enums.TransportCmd.repeat
        send(Msg.TRANSPORT, Req.transport(cmd, seekMs, on, repeat), "transport ${Enums.TransportCmd.names[cmd]}", done = if (refusable) ::playRefused else ::refused)
    }

    override fun receiverMode(on: Boolean, done: (String?) -> Unit) {
        receiverAsked = true
        send(Msg.RECEIVER_MODE, Req.receiverMode(on), "receiver mode ${if (on) "on" else "off"}", done = { _, text ->
            main.post {
                receiverAsked = false
                done(text?.let { RECEIVER_WORDS[it] ?: it })
            }
        })
    }

    fun lrcPut(track: Long, libRev: Long?, snapRev: Long?, text: ByteArray, crc: Long, synced: Boolean, source: String, src: Int?, done: (Int?, String?) -> Unit) {
        val s = link?.session ?: return done(-1, null)
        s.request(Msg.LRC_PUT, Req.lrcPut(track, libRev, text, crc, snapRev, src = src)) { r ->
            if (r is Session.Result.Ok) {
                offset?.replaced(track)
                update { it.withLyrics(track, LrcReply.from(r.body)) }
            }
            Log.i(TAG, "lrc put ${java.lang.Long.toUnsignedString(track)} ${text.size} ${if (synced) "synced" else "plain"} $source -> ${if (r is Session.Result.Failed) "error ${r.error.code}" else r.javaClass.simpleName.lowercase()}")
            done(
                when (r) {
                    is Session.Result.Ok -> null
                    is Session.Result.Failed -> r.error.code
                    is Session.Result.Unsupported -> Err.unknown
                    else -> -1
                },
                (r as? Session.Result.Failed)?.error?.text,
            )
        }
    }

    fun lrcDoc(track: Long, libRev: Long?, snapRev: Long?, raw: ByteArray, data: ByteArray, level: Int, source: String, src: Int?, done: (Int?, String?) -> Unit) {
        val s = link?.session ?: return done(-1, null)
        s.request(Msg.LRC_DOC, Req.lrcDoc(track, libRev, raw.size.toLong(), data, CRC32().apply { update(raw) }.value, snapRev, src)) { r ->
            val flags = (r as? Session.Result.Ok)?.let { LrcReply.fromDoc(it.body) }
            if (flags != null) {
                offset?.replaced(track)
                update { it.withLyrics(track, flags) }
            }
            Log.i(TAG, "lrc doc ${java.lang.Long.toUnsignedString(track)} ${raw.size}/${data.size} level $level $source -> ${if (r is Session.Result.Failed) "error ${r.error.code}" else r.javaClass.simpleName.lowercase()}${flags?.lyricsSyl?.let { " syl $it" } ?: ""}")
            done(
                when (r) {
                    is Session.Result.Ok -> null
                    is Session.Result.Failed -> r.error.code
                    is Session.Result.Unsupported -> Err.unknown
                    else -> -1
                },
                (r as? Session.Result.Failed)?.error?.text,
            )
        }
    }

    fun lrcDel(track: Long, reason: String, done: (Int?, LrcReply?, String?) -> Unit) {
        val s = link?.session ?: return done(-1, null, null)
        s.request(Msg.LRC_DEL, Req.lrcDel(track)) { r ->
            val flags = (r as? Session.Result.Ok)?.let { LrcReply.fromDel(it.body) }?.takeIf { it.lyrics != null || it.lyricsPlain != null }
            if (flags != null) update { it.withLyrics(track, flags) }
            Log.i(TAG, "lrc del ${java.lang.Long.toUnsignedString(track)} $reason -> ${if (r is Session.Result.Failed) "error ${r.error.code}" else r.javaClass.simpleName.lowercase()}${flags?.let { " flags ${it.lyrics == true} ${it.lyricsPlain == true}" } ?: ""}")
            done(
                when (r) {
                    is Session.Result.Ok -> null
                    is Session.Result.Failed -> r.error.code
                    is Session.Result.Unsupported -> Err.unknown
                    else -> -1
                },
                flags,
                (r as? Session.Result.Failed)?.error?.text,
            )
        }
    }

    fun lyrGet(track: Long): LyrGet.Outcome? = link?.session?.let { LyrGet(it).run(track) }

    fun linkCut(): Boolean = link?.session?.let { it.closedReason != null || it.hello == null } ?: true

    fun fetchSkip(tracks: List<Long>, libRev: Long?, snapRev: Long?): List<SkipRec>? {
        val s = link?.session ?: return null
        val r = s.call(Msg.FETCH_SKIP, Req.fetchSkip(tracks, libRev, snapRev))
        val skips = (r as? Session.Result.Ok)?.let { FetchSkipReply.from(it.body).skips }
        Log.i(TAG, "fetch skip ${tracks.joinToString(",") { java.lang.Long.toUnsignedString(it) }} -> ${if (r is Session.Result.Failed) "error ${r.error.code}" else skips?.let { "${it.size} skips" } ?: r.javaClass.simpleName.lowercase()}")
        return skips
    }

    override fun libGet(view: Int, parent: String, offset: Long) {
        val lib = device.lib
        val rev = askRev(view)
        val start = offset / LIB_PAGE * LIB_PAGE
        val block = "libblock $view $parent $rev $start"
        val key = lib.askKey(view, parent, offset)
        val end = lib.pages[LibKey(view, parent)]?.total?.let { minOf(start + LIB_PAGE, it) } ?: (start + LIB_PAGE)
        if (end <= offset) return
        synchronized(asked) {
            if (block in blocks || key in asked) return
            blocks += block
            asked += key
        }
        libAsk(view, parent, offset, end - offset, block, rev, true)
    }

    private fun askRev(view: Int) = device.lib.let { it.snapRev(view) ?: it.libRev(view) }

    private fun queueAhead(s: State) {
        val from = (s.slot ?: return) + 1
        val n = minOf(LyricsPlan.AHEAD.toLong(), (s.slots ?: return) - from)
        if (n > 0) send(Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = from, count = n), "queue page $from $n, library swapped")
    }

    private fun unblock(block: String) = synchronized(asked) { blocks.remove(block) }

    private fun libAsk(view: Int, parent: String, offset: Long, count: Long, block: String, rev: Long?, first: Boolean, retry: Boolean = !first) {
        val lib = device.lib
        val key = lib.askKey(view, parent, offset)
        if (!first) once(key)
        send(Msg.LIB_GET, Req.libGet(view, parent, offset, count, lib.libRev(view), lib.snapRev(view)), key, done = { code, _ ->
            forget(key)
            when {
                code == null -> {
                    val list = device.lib.pages[LibKey(view, parent)]?.takeIf { askRev(view) == rev }
                    val m = list?.reAsk(offset, count)
                    if (list == null || m == null) unblock(block) else libAsk(view, parent, m, minOf(offset + count, list.total) - m, block, rev, false)
                }
                code == Err.busy && retry -> link?.session?.let { session ->
                    val at = SystemClock.uptimeMillis() + Proto.backoffMs.first()
                    main.postAtTime({
                        when {
                            link?.session !== session -> Unit
                            askRev(view) == rev -> libAsk(view, parent, offset, count, block, rev, false, false)
                            else -> unblock(block)
                        }
                    }, at)
                }
                else -> unblock(block)
            }
        })
    }

    override fun set(values: List<Pair<String, String>>, done: (Int?) -> Unit) = send(Msg.SET, Req.set(values.joinToString("") { (k, v) -> "$k=$v\n" }), "set " + values.joinToString(" ") { (k, v) -> "$k=$v" }, ok = { body ->
        val r = SetReply.from(body)
        update { it.withSetReply(r.rev) }
    }, done = { code, _ -> main.post { done(code) } })

    override fun draft(kind: Int, value: String?, role: Int?, minutes: Long?, unixS: Long?, zoneS: Int?, pending: () -> Unit, done: (Int?, String?) -> Unit) {
        val unarm = kind == Enums.DraftKind.sleep && minutes != null && device.books
        if (unarm) lastSent.sendEnd(false)
        send(
            Msg.DRAFT, Req.draft(kind, value, role, minutes = minutes, unixS = unixS, zoneS = zoneS), "draft ${Enums.DraftKind.names[kind]}",
            ok = { if (DraftReply.from(it).status == Enums.DraftStatus.pending) main.post { pending() } },
            done = { code, text ->
                main.post {
                    if (unarm) lastSent.endReplied(false)
                    done(code, text)
                }
            },
        )
    }

    override fun endOfTrack(done: (Int?, String?) -> Unit) {
        if (!device.books) return done(-1, null)
        if (lastSent.end ?: (device.playback.state.sleepEnd == true)) return done(null, null)
        lastSent.sendEnd(true)
        send(Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, sleepEnd = true), "draft sleep end", done = { code, text ->
            main.post {
                lastSent.endReplied(true)
                done(code, text)
            }
        })
    }

    override fun eqSet(slot: String, key: String?, ints: Profile?, mode: Int?, graphicKey: String?, gains: List<GraphicBand>?, on: Boolean?, done: (Int?) -> Unit) =
        send(Msg.EQ_SET, EqSlots.setRequest(device, slot, key, ints, mode, graphicKey, gains, on), "eq set slot=$slot key=$key graphicKey=$graphicKey on=$on", done = { code, _ -> main.post { done(code) } })

    override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) {
        var saved: String? = null
        send(
            Msg.EQ_PRESET, EqSlots.presetRequest(device, op, slot, key, name, ints, replace.takeIf { it }, mode, gains),
            "eq preset ${Enums.EqPresetOp.names[op]} slot=$slot key=$key replace=$replace",
            ok = { saved = EqPresetReply.from(it).key },
            done = { code, _ -> main.post { done(code, saved) } },
        )
    }

    override fun eqExport(slot: String, key: String, mode: Int?, done: (Session.Result) -> Unit) {
        var result: Session.Result = Session.Result.Closed
        send(
            Msg.EQ_PRESET, EqSlots.presetRequest(device, Enums.EqPresetOp.exportPreset, slot, key, null, null, null, mode),
            "eq preset ${Enums.EqPresetOp.names[Enums.EqPresetOp.exportPreset]} slot=$slot key=$key",
            ok = { result = Session.Result.Ok(it) },
            fail = { result = it },
            done = { _, _ -> main.post { done(result) } },
        )
    }

    override fun action(cmd: Int, track: Long?, done: (Int?, String?) -> Unit) {
        if (cmd == Enums.ActionCmd.rescan && preRefused(CardView.REFUSED.takeIf { device.cardDown })) return done(Err.noCard, CardView.REFUSED)
        send(Msg.ACTION, Req.action(cmd, track), "action ${Enums.ActionCmd.names[cmd]}", done = { code, text ->
            if (cmd == Enums.ActionCmd.shuffleLibrary || cmd == Enums.ActionCmd.rescan) playRefused(code, text) else refused(code, text)
            done(code, text)
        })
    }

    private fun preRefused(line: String?): Boolean {
        line ?: return false
        Log.i(TAG, "refused before send, $line")
        main.post { refusalToast.get()?.invoke(line, "") }
        return true
    }

    override fun refusals(show: ((String, String) -> Unit)?, owner: ((String, String) -> Unit)?) {
        if (owner == null) refusalToast.set(show) else refusalToast.compareAndSet(owner, show)
    }

    private fun playRefused(code: Int?, text: String?) {
        if (code == Err.noCard) main.post { refusalToast.get()?.invoke(CardView.REFUSED, "") }
        refused(code, text)
    }

    private fun refused(code: Int?, text: String?) {
        val line = text?.takeIf { code == Err.refused }?.let { REFUSALS[it] } ?: return
        main.post { refusalToast.get()?.invoke(line, "") }
    }

    private fun once(key: String) = synchronized(asked) { asked.add(key) }

    private fun forget(key: String) = synchronized(asked) { asked.remove(key) }

    override val store: String? get() = spec?.let { BindTokens.key(it) }

    override val clock: () -> Long = SystemClock::elapsedRealtime

    override val albumArtists: Boolean get() = device.albumArtists == true

    override fun request(type: Int, payload: ByteArray, done: (Session.Result) -> Unit) {
        val s = link?.session
        if (s == null || _up.value == 0L) return done(Session.Result.Closed)
        s.request(type, payload) { r ->
            if (r is Session.Result.Failed) {
                val e = r.error
                val quiet = type in NP_READS && (type != Msg.LYR_OFFSET || Node.decode("LYR_OFFSET", payload).int(Tags.LyrOffset.ms) == null)
                val card = e.code == Err.busy && (e.text == CardView.REFUSED || device.cardDown && (type == Msg.PLAY || type == Msg.QUEUE_OP && Node.decode("QUEUE_OP", payload).int(Tags.QueueOp.cmd) in QUEUE_PLAYS))
                if (quiet) refused(e.code, e.text) else playRefused(if (card) Err.noCard else e.code, e.text)
            }
            done(r)
        }
    }

    override fun listen(l: LinkPort.Listener) {
        synchronized(portLock) {
            port = l
            val serial = _up.value
            if (serial == 0L) return
            portHello?.let { l.onHello(serial, it) }
            portState?.let { l.onPush(serial, Msg.STATE, it) }
        }
    }

    override fun after(ms: Long, block: () -> Unit) {
        timer.schedule(Runnable { block() }, ms, TimeUnit.MILLISECONDS)
    }

    override fun ids(): File? = app?.let { File(it.filesDir, IDS) }

    private fun portClosed() {
        synchronized(portLock) {
            val serial = _up.value
            if (serial == 0L) return
            _up.value = 0
            portHello = null
            portState = null
            port?.onClosed(serial)
        }
    }

    private fun send(type: Int, payload: ByteArray, what: String, ok: ((Node) -> Unit)? = null, fail: ((Session.Result) -> Unit)? = null, done: ((Int?, String?) -> Unit)? = null) {
        val s = link?.session
        if (s == null) {
            Log.i(TAG, "$what: no session")
            fail?.invoke(Session.Result.Closed)
            done?.invoke(-1, null)
            return
        }
        s.request(type, payload) { r ->
            val out = when (r) {
                is Session.Result.Ok -> "ok"
                is Session.Result.Failed -> "error ${r.error.code} ${r.error.text}"
                else -> r.javaClass.simpleName.lowercase()
            }
            Log.i(TAG, "$what -> $out")
            if (r is Session.Result.Ok) ok?.invoke(r.body) else fail?.invoke(r)
            when (r) {
                is Session.Result.Ok -> done?.invoke(null, null)
                is Session.Result.Failed -> done?.invoke(r.error.code, r.error.text)
                else -> done?.invoke(-1, null)
            }
        }
    }

    fun clockChanged(why: String) {
        if (phase == Phase.LIVE && synchronized(clockSync) { clockSync.armed }) sendClock(why)
    }

    private fun sendClock(why: String) {
        val s = link?.session ?: return
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val (unixS, zoneS) = ClockSync.draft(now, zone)
        s.request(Msg.DRAFT, Req.draft(Enums.DraftKind.clock, unixS = unixS, zoneS = zoneS, automatic = true)) { r ->
            if (r is Session.Result.Failed) synchronized(clockSync) { clockSync.failed(r.error.code) }
            Log.i(TAG, "clock auto $why unixS=$unixS zoneS=$zoneS -> ${if (r is Session.Result.Failed) "error ${r.error.code}" else r.javaClass.simpleName.lowercase()}")
        }
        synchronized(clockSync) {
            transition?.cancel(false)
            transition = ClockSync.next(now, zone)?.let { at ->
                timer.schedule({ clockChanged("transition") }, (at - now).coerceAtLeast(0) + TRANSITION_PAD_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun clockOff() = synchronized(clockSync) {
        clockSync.closed()
        transition?.cancel(false)
        transition = null
    }

    private fun connector(context: Context, spec: String): (() -> Transport)? {
        if (spec.startsWith("rfcomm:")) {
            val addr = spec.removePrefix("rfcomm:")
            return { RfcommTransport(context, addr) }
        }
        if (!debuggable(context) || !spec.startsWith("tcp:")) return null
        val hostPort = spec.removePrefix("tcp:")
        val at = hostPort.lastIndexOf(':')
        if (at <= 0) return null
        val host = hostPort.substring(0, at)
        val port = hostPort.substring(at + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return { TcpTransport(host, port) }
    }

    private fun update(f: (DeviceState) -> DeviceState) = synchronized(stateLock) { device = f(device) }

    fun bindAsk(key: String, tap: Tap?, session: Session?, done: (Session.Result) -> Unit) = binder.ask(key, tap, session, done)

    override fun deleteTarget(): Pair<String, Any?>? = synchronized(lock) { spec?.let { BindTokens.key(it) to link?.session } }

    override val deleteWaiting: Boolean get() = deletes.waiting

    override suspend fun libDelete(ask: DeleteAsk, tap: Tap, asking: () -> Unit): DeleteDone = deletes.delete(ask, tap, asking).await()

    override suspend fun bound(allowed: suspend (ByteArray) -> Boolean): String? {
        val (store, session) = deleteTarget() ?: throw Disconnected()
        return deletes.drop(store, session, Tap(SystemClock.elapsedRealtime()), { refusalToast.get()?.invoke(DeviceState.CONFIRM, "") }, allowed)
    }

    override fun scrobAllow(tap: Tap, done: (String?) -> Unit) = auths.allow(tap) { line -> main.post { done(line) } }

    override fun scrobShown() = auths.pageShown()

    private fun listener(gen: Int, dap: String) = object : Link.Listener {
        private val live get() = gen == generation

        override fun onAttempt(at: Long) {
            if (!live) return
            if (phase != Phase.LIVE) phase(Phase.CONNECTING)
            Log.i(TAG, "attempt at=$at")
        }

        override fun onHello(raw: HelloReply) {
            helloHook?.invoke()
            raw.bindToken?.let { t ->
                Log.i(TAG, if (BindTokens.put(dap, t)) "bind token stored" else "bind token not stored, ${t.size} bytes")
                t.fill(0)
            }
            if (!live) return
            val hello = raw.copy(bindToken = null)
            artKey = null
            thumbs?.let { t ->
                val boot = hello.bootId?.let { java.lang.Long.toUnsignedString(it) }
                val prefs = app?.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE)
                val kept = boot?.let { prefs?.getString(BOOT + dap, null) }
                if (boot != null && prefs != null && kept != boot) {
                    Log.i(TAG, "boot changed, thumb index dropped")
                    t.boot(dap)
                }
                (hello.snapRev ?: hello.libRev)?.let { t.rev(dap, it, hello = true) }
                if (boot != null && kept != boot) prefs?.edit()?.putString(BOOT + dap, boot)?.commit()
                t.session()
            }
            update { it.withHello(hello, features) }
            if (hello.has("art")) precache?.start()
            backdropSeen(hello)
            synchronized(asked) {
                asked.clear()
                blocks.clear()
            }
            bye = null
            everLive = true
            board = hello.board
            Scrobbles.session(hello.has("stateClock"))
            link?.session?.let { Scrobbles.linked(it, hello.has("playLog"), hello.board, hello.has("cardLog"), raw.bindToken == null) }
            Firmwares.hello(hello.board, hello.imageVersion ?: hello.version, hello.has("updSig"), hello.has("update"), spec, hello.version)
            Players.hello(hello, spec)
            Checks.due()
            Lyrics.session()
            Svc.hello(hello, spec)
            if (synchronized(clockSync) { clockSync.hello(hello) }) sendClock("hello")
            synchronized(portLock) {
                if (!live) return
                val serial = ++ported
                _up.value = serial
                portHello = hello
                portState = null
                port?.onHello(serial, hello)
            }
            phase(Phase.LIVE)
            installing = false
            rejoining = false
            apps.hello(hello.board, spec)
            phoneLyrics.retry()
            wake?.drop(ATTEMPT)
            Log.i(TAG, "hello board=${hello.board} version=${hello.version} idle=${hello.idleMs} busy=${hello.busyMs}")
        }

        override fun onPush(type: Int, body: Node) {
            if (!live) return
            val edit = offset
            val mark = if (type == Msg.STATE) edit?.mark() else null
            val now = SystemClock.elapsedRealtime()
            var old = device.playback.state
            var epoch = device.card.epoch
            var logins = device.logins
            var mode = device.albumArtists
            val pushed = if (type == Msg.STATE) State.from(body) else null
            if (pushed?.source == Enums.Source.phone && old.source != Enums.Source.phone) phoneLyrics.mode = lyricsMode()
            update {
                old = it.playback.state
                epoch = it.card.epoch
                logins = it.logins
                mode = it.albumArtists
                it.reduce(type, body, now)
            }
            synchronized(portLock) {
                if (type == Msg.STATE) portState = body
                _up.value.takeIf { it != 0L }?.let { port?.onPush(it, type, body) }
            }
            if (type == Msg.SVC_LOGIN || type == Msg.SVC_LOGIN_END) svcPush(type, body, logins)
            if (type == Msg.SVC_STATE) Svc.state(device.accounts)
            if (type == Msg.APP_STATE) apps.state(AppState.from(body))
            if (type == Msg.SETTINGS) Players.settings()
            if (type == Msg.SETTINGS) app?.let { Grounds.store(it, dap, device.settings) }
            if (mode == null && device.albumArtists != null) art?.want()
            if (type == Msg.STATE || type == Msg.QUEUE) Lyrics.poke()
            if (type != Msg.STATE) return
            phoneKit.poke()
            val s = pushed!!
            if (old.snapRev != null && s.snapRev != null && s.snapRev != old.snapRev) queueAhead(s)
            edit?.state(s, mark)
            phoneCover.state(s)
            pending?.take(Forward.phoneArtists(s))
            (s.snapRev ?: s.libRev)?.let { r -> if (r != (old.snapRev ?: old.libRev)) thumbs?.rev(dap, r) }
            Scrobbles.state(s, System.currentTimeMillis(), device.card)
            Firmwares.state()
            Players.state()
            apps.card()
            onState?.invoke()
            Log.i(TAG, "state applied title=${s.title} artist=${s.artist} playing=${s.playing} volume=${s.volume}/${s.maxVolume} battery=${s.battery} charging=${s.charging} card=${s.cardFreeMiB}/${s.cardTotalMiB} pos=${s.positionMs} sent=${s.sentMs} sample=${s.sampleMs} rtt=${device.rttMs} at=$now lateMs=${device.playback.lateMs} held=${s.positionHeld}")
            if (old.title != null && old.title != s.title) Log.i(TAG, "title changed ${old.title} -> ${s.title}")
            val key = PushGate.artKey(device)
            val ready = device.card.epoch != epoch
            if (ready) {
                Log.i(TAG, "card ready edge ${device.card.epoch}")
                thumbs?.cardReady()
            }
            if (key != artKey || ready) {
                artKey = key
                trigger.incrementAndGet()
                art?.want()
            }
            if (old.playing == true && s.playing != true && device.has("imgSource")) main.postDelayed({ art?.want() }, Proto.imgRefetchIdleMs + REFETCH_SLACK_MS)
            precache?.poke(ready)
        }

        override fun onRefused(code: Int, abort: Boolean) {
            if (!live || code != if (abort) Enums.AbortCode.noCard else Err.noCard) return
            update { it.copy(card = it.card.refused()) }
            Log.i(TAG, "card refused ${if (abort) "abort" else "error"} $code")
        }

        override fun onRtt(ms: Long) {
            if (!live) return
            update { it.withRtt(ms) }
            Log.d(TAG, "rtt ms=$ms used=${device.rttMs} at=${SystemClock.elapsedRealtime()}")
        }

        override fun onRequest(type: Int, body: Node, responder: Responder): Boolean {
            if (!live) return false
            if (type == Msg.ART_PICK) {
                askPick(ArtPick.from(body), responder)
                return true
            }
            if (type == Msg.SVC_PKCE) {
                val q = SvcPkce.from(body)
                val at = sessions
                Svc.resume(q, svcAnswer(responder))?.let {
                    Log.i(TAG, "svc pkce $it")
                    return true
                }
                main.post { if (at == sessions) svcAsk(q, responder) }
                return true
            }
            if (type != Msg.ART_BLOCK) return false
            val q = ArtBlock.from(body)
            val dev = spec
            val h = device.hello
            val st = device.playback.state
            blockExec.execute { artAsk(q, st, dev, h?.backdropW, h?.backdropH, responder) }
            queuedAsk()
            return true
        }

        override fun onBye(bye: Bye) {
            if (!live) return
            this@Remote.bye = bye.reason
            installing = (bye.reason == Enums.ByeReason.shutdown || bye.reason == Enums.ByeReason.install) && (device.hello?.pkgArmed != null || Players.installs(spec))
            rejoining = bye.reason == Enums.ByeReason.features
            Log.i(TAG, "bye ${Enums.ByeReason.names[bye.reason] ?: bye.reason}${if (installing) ", install restart" else ""}")
        }

        override fun onClosed(reason: String) {
            if (!live) return
            val again = rejoining && !bluetoothOff
            if (phase != Phase.LIVE || bluetoothOff) rejoining = false
            app?.let {
                PickNotice.clear(it)
                SvcNotice.clear(it)
            }
            sessions++
            main.post { lastSent.clear() }
            portClosed()
            Svc.dropped(bye == null || bye == Enums.ByeReason.replaced || bye == Enums.ByeReason.features)
            apps.closed(bye, rejoining)
            offset?.end(false)
            phoneCover.clear()
            thumbs?.closed()
            precache?.stop()
            update { it.unlinked() }
            phoneKit.poke()
            art?.cancel()
            clockOff()
            Lyrics.session()
            Scrobbles.unlinked()
            phase(Phase.DOWN)
            onDrop?.invoke()
            if (again) wake?.hold(ATTEMPT, ATTEMPT_WAKE_MS) else wake?.drop(ATTEMPT)
            Log.i(TAG, "closed $reason")
        }

        override fun onStopped(stop: Reconnect.Stop) {
            if (!live) return
            installing = false
            rejoining = false
            phase(Phase.STOPPED)
            wake?.drop(ATTEMPT)
            Log.i(TAG, "stopped $stop")
        }

        override fun onWait(at: Long, tail: Boolean) {
            if (!live || !tail) return
            installing = false
            rejoining = false
            Log.i(TAG, "tail at=$at")
            onTail?.invoke(at)
        }
    }
}

private class Found(val at: Pair<Double, Double>?)
