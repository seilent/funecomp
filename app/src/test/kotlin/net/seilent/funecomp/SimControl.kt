package net.seilent.funecomp

import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.seilent.funecomp.art.Thumbs
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.linkapi.LinkCore
import net.seilent.funecomp.linkapi.LinkPort
import net.seilent.funecomp.proto.ArtGetReply
import net.seilent.funecomp.proto.DraftReply
import net.seilent.funecomp.proto.EqPresetReply
import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.LyrOffsetReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.SvcInfo
import net.seilent.funecomp.proto.SvcKey
import net.seilent.funecomp.proto.SvcLogout
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.sim.Answer
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Device
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Out
import net.seilent.funecomp.sim.SHUFFLE_SEED
import net.seilent.funecomp.sim.SvcAcct
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.Heart
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funecomp.state.SvcOpens
import net.seilent.funecomp.ui.Bonded
import net.seilent.funecomp.ui.BrowseTile
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.Detected
import net.seilent.funecomp.ui.Flight
import net.seilent.funecomp.ui.LIB_PAGE
import net.seilent.funecomp.ui.OffsetEdit
import net.seilent.funecomp.ui.PickedFile
import net.seilent.funecomp.ui.Previewed
import net.seilent.funecomp.ui.UnitPhoto
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.AutoEqIndex
import net.seilent.funekit.artist.AutoEqList
import net.seilent.funekit.artist.BrowseFeed
import net.seilent.funekit.artist.Tile
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.music.MusicSource
import net.seilent.funekit.screens.music.overlay.DeleteDone
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

internal val NO_UPDATER_FAULTS = listOf("features=${Groups.all and Groups.mask("update", "updSig", "svcLogin", "svcAccount", "appPkg").inv()}")

internal val NO_INSTALLER_FAULTS = listOf("features=${Groups.all and Groups.mask(Apps.APP_BIT).inv()}")

class SimControl(
    board: String,
    lib: Library = Library.synthetic(),
    private val now: () -> Long = { 0L },
    private val artDir: File? = null,
    minor: Int = Proto.minor,
    faults: List<String> = emptyList(),
    cardEq: List<String> = emptyList(),
    schema: String? = null,
    private val appFeatures: Long = LINK_FEATURES,
    services: List<SvcInfo> = emptyList(),
    btRole: Int = Enums.BtRole.receiver,
    private val stateNow: () -> Long = now,
    through: String? = null,
    accounts: List<SvcAcct> = emptyList(),
) : Control, LinkPort {
    private val faultSet = Faults(faults)
    val sim = Device(Options(Board.of(board).let { b -> if (schema == null) b else Board(b.name, b.screenW, b.screenH, b.backdropW, b.backdropH, schema, b.wifi) }, faultSet, artDir = artDir, minor = minor, cardEq = cardEq, services = services, accounts = accounts, btRole = btRole, through = through, shuffleSeed = SHUFFLE_SEED), lib, now)
    var device by mutableStateOf(DeviceState())
    val sent = ArrayList<String>()
    val pushed = ArrayList<Int>()
    val failed = ArrayList<Int>()
    private val failText = HashMap<Int, String>()
    val actions = ArrayList<Pair<Int, Long?>>()
    var usage: Map<String?, ArtCache.Usage> = emptyMap()
    val cleared = ArrayList<String?>()
    var supports = 0
    private val heart = Heart()
    private var toast: ((String, String) -> Unit)? = null
    var holdReply = false
    var reply: (() -> Unit)? = null

    var edit: OffsetEdit? = null
    val offsets = ArrayList<Int?>()
    val offsetReplies = ArrayList<() -> Unit>()
    var holdOffsets = false
    var offsetFault: Int? = null
    var offsetFaultAfter = 0
    val holds = ArrayList<Long?>()

    var holdPlays = false
    var cutLyrics = false
    var holdVolumes = false
    var holdQueue = false
    var stateLate = 0L
    val volumes = ArrayList<Node>()
    private var port: LinkPort.Listener? = null
    private var serial = 1L
    private var lastState: Node? = null
    private val _up = MutableStateFlow(serial)
    override val up: StateFlow<Long> = _up
    override val store: String = DELETE_KEY
    override val bindToken: ByteArray? get() = device.hello?.bindToken?.copyOf()
    override val clock: () -> Long = SystemClock::elapsedRealtime
    val core: LinkCore by lazy { LinkCore(this, Executor { it.run() }) }
    override val music: MusicSource by lazy { Links.music(core, Dispatchers.Unconfined) }
    override val level: VolumeLevel by lazy { Links.volume(core) }

    private val out = object : Out {
        override fun push(type: Int, payload: ByteArray) {
            pushed += type
            val body = Node.decode(Msg.info.getValue(type).name, payload)
            val e = edit
            val mark = if (type == Msg.STATE) e?.mark() else null
            device = device.reduce(type, body, stateNow())
            if (type == Msg.SVC_STATE && services.isNotEmpty()) Svc.state(device.accounts)
            if (type == Msg.STATE) {
                lastState = body
                show(heart.state(State.from(body)))
                e?.state(State.from(body), mark)
            }
            if (link != null) port?.onPush(serial, type, body)
        }
    }

    fun push(type: Int, payload: ByteArray) = out.push(type, payload)

    override fun openSupport() {
        supports++
    }

    override fun lyricsOffset(track: Long, ms: Int?, done: (Int?, Int?) -> Unit) {
        offsets += ms
        val finish = {
            replying++
            val f = offsetFault?.takeIf { offsets.size > offsetFaultAfter }
            if (f != null) {
                done(f, null)
            } else {
                val a = call(Msg.LYR_OFFSET, Req.lyrOffset(track, ms))
                if (a is Answer.Fail) {
                    done(a.code, null)
                } else {
                    done(null, LyrOffsetReply.from(Node.decode("LYR_OFFSET.reply", (a as Answer.Ok).payload)).ms)
                    after(a)
                }
            }
            replying--
            if (replying == 0) while (queued.isNotEmpty()) queued.removeAt(0)()
        }
        when {
            holdOffsets -> offsetReplies += finish
            replying > 0 -> queued += finish
            else -> finish()
        }
    }

    private var replying = 0
    private val queued = ArrayList<() -> Unit>()

    fun replyOffset() = offsetReplies.removeAt(0)()

    override fun lyricsOffsetEdit(edit: OffsetEdit?) {
        this.edit = edit
    }

    override fun lyricsHold(track: Long?) {
        holds += track
    }

    private fun show(t: Heart.Toast?) {
        if (t != null) toast?.invoke(t.line, t.title)
    }

    init {
        sim.linked(out, appFeatures)
        device = device.withHello(HelloReply.from(Node.decode("HELLO.reply", sim.helloReply(out).encode())), appFeatures)
        sim.greet(out)
    }

    private fun call(type: Int, payload: ByteArray): Answer {
        sent += Msg.info.getValue(type).name
        faultSet.fail[type]?.let { code -> if ((faultSet.failLeft[type]?.getAndDecrement() ?: 1) > 0) return Answer.Fail(code, failText[type] ?: "fault $code").also { failed += code } }
        return sim.request(type, Node.decode(Msg.info.getValue(type).name, payload), out).let { if (it is Answer.Later) sim.resolve(it) else it }.also { if (it is Answer.Fail) failed += it.code }
    }

    private fun after(a: Answer) {
        if (a !is Answer.Ok || !a.state) return
        val push = { out.push(Msg.STATE, sim.state(out = out)) }
        if (stateLate > 0) Handler(Looper.getMainLooper()).postDelayed(push, stateLate) else push()
    }

    private fun req(type: Int, payload: ByteArray): Answer = call(type, payload).also { after(it) }

    fun tick() = sim.tick(out)

    fun lists(change: Library.() -> Unit) = sim.lists(out, change)

    val transports = ArrayList<Int>()

    override fun transport(cmd: Int, seekMs: Long?, on: Boolean?, repeat: Int?) {
        transports += cmd
        req(Msg.TRANSPORT, Req.transport(cmd, seekMs, on, repeat))
    }

    var endOfTracks = 0

    override fun endOfTrack(done: (Int?, String?) -> Unit) {
        endOfTracks++
        val a = req(Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, sleepEnd = true)) as? Answer.Fail
        done(a?.code, a?.text)
    }

    val skips = ArrayList<Int>()
    val speeds = ArrayList<Int>()

    override fun skip(ms: Int) {
        skips += ms
        req(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.skip, skipMs = ms))
    }

    override fun speed(pct: Int, done: (Int?, String?) -> Unit) {
        speeds += pct
        val a = req(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.speed, speedPct = pct)) as? Answer.Fail
        done(a?.code, a?.text)
    }

    override fun libGet(view: Int, parent: String, offset: Long) {
        req(Msg.LIB_GET, Req.libGet(view, parent, offset, LIB_PAGE, device.lib.libRev(view), device.lib.snapRev(view)))
    }

    fun play(view: Int?, parent: String?, start: Long, shuffle: Boolean, tracks: List<Long>) {
        val lib = device.lib.takeIf { tracks.isEmpty() }
        req(Msg.PLAY, Req.play(view, parent, lib?.libRev(view), start, shuffle, tracks, lib?.snapRev(view)))
    }

    override fun queuePage(offset: Long) {
        req(Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = offset, count = LIB_PAGE))
    }

    override fun queueOp(cmd: Int, slot: Long?, to: Long?, tracks: List<Long>) {
        req(Msg.QUEUE_OP, Req.queueOp(cmd, device.queue.rev ?: device.playback.state.queueRev, slot = slot, to = to, tracks = tracks))
    }

    val setTexts = ArrayList<String>()

    override fun set(values: List<Pair<String, String>>, done: (Int?) -> Unit) {
        val text = values.joinToString("") { (k, v) -> "$k=$v\n" }
        setTexts += text
        done((req(Msg.SET, Req.set(text)) as? Answer.Fail)?.code)
    }

    val draftBodies = ArrayList<Node>()

    override fun draft(kind: Int, value: String?, role: Int?, minutes: Long?, unixS: Long?, zoneS: Int?, pending: () -> Unit, done: (Int?, String?) -> Unit) {
        val payload = Req.draft(kind, value, role, minutes = minutes, unixS = unixS, zoneS = zoneS)
        draftBodies += Node.decode("DRAFT", payload)
        val a = req(Msg.DRAFT, payload)
        if (a is Answer.Ok && DraftReply.from(Node.decode("DRAFT.reply", a.payload)).status == Enums.DraftStatus.pending) pending()
        if (a is Answer.Fail) done(a.code, a.text) else done(null, null)
    }

    val eqSets = ArrayList<Node>()

    fun eqHeadset(name: String?) = sim.eqHeadset(name, out)

    fun usbConfirm(accept: Boolean) = sim.usbConfirm(accept, out.takeIf { link != null })

    fun usbEnter(mode: String) = sim.usbEnter(mode, out.takeIf { link != null })

    override fun eqSet(slot: String, key: String?, ints: Profile?, mode: Int?, graphicKey: String?, gains: List<GraphicBand>?, on: Boolean?, done: (Int?) -> Unit) {
        val payload = EqSlots.setRequest(device, slot, key, ints, mode, graphicKey, gains, on)
        eqSets += Node.decode("EQ_SET", payload)
        done((req(Msg.EQ_SET, payload) as? Answer.Fail)?.code)
    }

    val presets = ArrayList<Node>()

    override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) {
        if (!Groups.allowed(Msg.EQ_PRESET, device.hello?.features ?: 0)) return done(-1, null)
        val payload = EqSlots.presetRequest(device, op, slot, key, name, ints, replace.takeIf { it }, mode, gains)
        presets += Node.decode("EQ_PRESET", payload)
        val a = req(Msg.EQ_PRESET, payload)
        val finish = { if (a is Answer.Ok) done(null, EqPresetReply.from(Node.decode("EQ_PRESET.reply", a.payload)).key) else done((a as Answer.Fail).code, null) }
        if (holdPreset) heldPreset = finish else finish()
    }

    override fun action(cmd: Int, track: Long?, done: (Int?, String?) -> Unit) {
        actions += cmd to track
        val a = call(Msg.ACTION, Req.action(cmd, track))
        val finish = {
            if (a is Answer.Fail) done(a.code, a.text) else done(null, null)
            after(a)
        }
        if (holdReply) reply = finish else finish()
    }

    override fun favorite(s: State, toast: (String, String) -> Unit) {
        this.toast = toast
        val t = heart.tap(s) ?: return
        action(Enums.ActionCmd.favorite, t.track) { code, text -> show(heart.replied(t, code, text, now())) }
    }

    fun release() {
        val r = reply ?: return
        reply = null
        r()
    }

    var bonds = listOf(Bonded("AP80", "00:00:00:00:00:03", true), Bonded("V1", "00:00:00:00:00:01", true), Bonded("WH-1000XM4", "00:00:00:00:00:02"))
    var retries = 0
    var asks = 0
    var disconnects = 0
    var allows = 0
    var laters = 0
    var btSettings = 0

    override fun bonded() = bonds

    val paired = ArrayList<String>()
    val boardCancels = ArrayList<String>()
    var pairDevices = 0
    var connectionShows = 0

    val boardLaters = ArrayList<String>()
    var boards: Boards? = null
    var boardNow = 0L
    var flightNow: Flight? = null
    var detectedNow: List<Detected> = emptyList()
    var pickingNow = false

    override val flight: Flight? get() = flightNow

    override val picking: Boolean get() = pickingNow

    override fun detectedBoards(): List<Detected> = detectedNow

    override fun pairBoard(address: String) {
        paired += address
        boards?.taken(address)
    }

    override fun cancelBoard(address: String) {
        boardCancels += address
        boards?.cancel(address)
    }

    override fun laterBoard(address: String) {
        boardLaters += address
        boards?.later(address, boardNow)
    }

    override fun pairDevice() {
        pairDevices++
    }

    override fun connectionShown() {
        connectionShows++
    }

    val svc = ArrayList<String>()
    var secured = false
    var holdKeys = false
    var keysReply: (() -> Unit)? = null

    override fun svcSeen(service: String, seq: Long) {
        svc += "seen $service $seq"
        device = device.copy(logins = device.logins.seen(service, seq))
    }

    override fun svcSheet() {
        svc += "sheet"
    }

    override fun svcOpen(service: String, seq: Long) {
        svc += "open $service $seq"
    }

    var continued: () -> Unit = {}

    override fun svcContinue() {
        svc += "continue"
        continued()
    }

    val opens = SvcOpens()

    override fun svcTake(service: String, seq: Long, link: String, host: String?, listed: Boolean): SvcOpens.Verdict {
        val v = opens.take(service, seq, link, listed, host != null && opens.known(service, host), SvcOpens.Kind.OPEN, 0L)
        svc += "take $service $seq ${v.name.lowercase()}"
        return v
    }

    override fun svcKnown(service: String, host: String) {
        svc += "known $service $host"
        opens.remember(service, host)
    }

    var cancelled: () -> Unit = {}

    override fun svcCancel() {
        svc += "cancel"
        cancelled()
    }

    override fun svcKeys(service: String, keys: List<SvcKey>, done: (String) -> Unit) {
        svc += "keys $service ${keys.map { it.name }}"
        val finish = {
            val r = when (val a = req(Msg.SVC_KEYS, Req.svcKeys(service, keys))) {
                is Answer.Ok -> Session.Result.Ok(Node("SVC_KEYS.reply", emptyList()))
                is Answer.Fail -> Session.Result.Failed(ErrorReply(a.code, a.text))
                is Answer.Later -> error("unresolved")
            }
            done(Svc.keysLine(r))
        }
        if (holdKeys) keysReply = finish else finish()
    }

    var holdSvc = false
    private val svcReplies = ArrayList<(Boolean) -> Unit>()
    val logouts = ArrayList<SvcLogout>()

    fun svcReply(closed: Boolean = false) = svcReplies.removeAt(0)(closed)

    private fun svcReq(type: Int, payload: ByteArray, done: (Session.Result) -> Unit) {
        val run: (Boolean) -> Unit = { closed ->
            if (closed) {
                done(Session.Result.Closed)
            } else {
                val a = call(type, payload)
                if (a is Answer.Fail) a.before?.invoke(out)
                done(
                    when (a) {
                        is Answer.Ok -> Session.Result.Ok(Node.decode("${Msg.info.getValue(type).name}.reply", a.payload))
                        is Answer.Fail -> Session.Result.Failed(ErrorReply(a.code, a.text))
                        is Answer.Later -> error("unresolved")
                    },
                )
                when (a) {
                    is Answer.Ok -> a.then?.invoke(out)
                    is Answer.Fail -> a.then?.invoke(out)
                    is Answer.Later -> {}
                }
            }
        }
        if (holdSvc) svcReplies += run else run(false)
    }

    override fun svcStart(service: String, done: (String?) -> Unit) {
        Svc.start(service, { type, payload, _, r ->
            svc += "start $service"
            svcReq(type, payload, r)
        }, { null }, { svc += "front" }, {}, done)
    }

    override fun svcStartCancel(service: String) {
        svc += "decline $service"
        Svc.decline(service)
    }

    override fun svcLogout(service: String, account: String, downloads: Long?, done: (String?) -> Unit) {
        logouts += SvcLogout(service, account, downloads)
        Svc.logout(service, account, downloads, { type, payload, _, r -> svcReq(type, payload, r) }, { device.accounts?.get(service)?.signedIn == false }, {}, done)
    }

    override fun svcReopened() = Svc.reopened()

    val secures = ArrayList<Boolean>()

    override fun secure(on: Boolean) {
        secured = on
        secures += on
    }

    override fun openBluetoothSettings() {
        btSettings++
    }

    override fun retry() {
        retries++
    }

    override fun askPermission() {
        asks++
    }

    override fun disconnect() {
        disconnects++
    }

    override fun allowBackground() {
        allows++
    }

    override fun backgroundLater() {
        laters++
    }

    val reconnects = ArrayList<Boolean>()
    val medias = ArrayList<Boolean>()

    override fun mediaControls(on: Boolean) {
        medias += on
    }

    var notifyBatteryValue by mutableStateOf(LinkNotice.BELOW)
    var notifyLevelValue by mutableStateOf(LinkNotice.LEVEL)
    var noticeOpens = 0

    override fun notifyBattery() = notifyBatteryValue

    override fun notifyBattery(value: String) {
        notifyBatteryValue = value
    }

    override fun notifyLevel() = notifyLevelValue

    override fun notifyLevel(value: Int) {
        notifyLevelValue = value
    }

    override fun openLinkNotice() {
        noticeOpens++
    }

    var mode by mutableStateOf(false)

    override fun lyricsMode() = mode

    override fun lyricsMode(on: Boolean) {
        mode = on
    }

    var phoneMode by mutableStateOf(false)
    var phoneCovers by mutableStateOf<Map<Long, ImageBitmap>>(emptyMap())
    val phoneOffsets = HashMap<PhoneKey, Int>()
    val phoneOffsetAsks = ArrayList<Int?>()

    override fun phoneLyricsMode() = phoneMode

    override fun phoneLyricsMode(on: Boolean) {
        phoneMode = on
    }

    override fun phoneOffset(key: PhoneKey, ms: Int?, done: (Int?, Int?) -> Unit) {
        phoneOffsetAsks += ms
        if (ms != null) phoneOffsets[key] = ms
        done(null, phoneOffsets[key] ?: 0)
    }

    override fun phoneCover(crc: Long): ImageBitmap? = phoneCovers[crc]

    override fun reconnect(on: Boolean) {
        reconnects += on
    }

    var eqText: String? = HD650
    var eqFileName = "Sennheiser HD 650 ParametricEQ.txt"
    var holdFile = false
    var heldFile: (() -> Unit)? = null
    var holdProfile = false
    var heldProfile: (() -> Unit)? = null
    var holdPreset = false
    var heldPreset: (() -> Unit)? = null
    var autoEq: AutoEqList? = FULL
    var holdList = false
    var heldList: (() -> Unit)? = null
    var lists = 0
    val profiles = ArrayList<String>()

    override fun eqFile(done: (String, String?) -> Unit) {
        if (holdFile) heldFile = { done(eqFileName, eqText) } else done(eqFileName, eqText)
    }

    override fun autoEqList(done: (AutoEqList?) -> Unit) {
        lists++
        val l = autoEq
        if (holdList) heldList = { done(l) } else done(l)
    }

    val slow = HashMap<String, CompletableDeferred<Unit>>()

    override suspend fun autoEqView(list: AutoEqList, query: String): AutoEqList.View {
        slow[query]?.await()
        return list.view(query)
    }

    override fun autoEqProfile(entry: AutoEqIndex.Entry, done: (String?) -> Unit) {
        profiles += entry.name
        if (holdProfile) heldProfile = { done(eqText) } else done(eqText)
    }

    val arts = mutableStateMapOf<String, ImageBitmap>()
    val wanted = ArrayList<String>()
    private val crcs = HashMap<String, Long>()
    private val albumCrcs = HashMap<String, Long>()
    var holdArt = false
    private val heldArt = LinkedHashMap<String, Triple<Int, Long, Pair<Int, String?>>>()

    override fun wantArt(slot: Int, track: Long, px: Int, album: String?) {
        val p = Thumbs.bucket(px)
        val key = Thumbs.key(track, p)
        wanted += "$slot $key"
        if (key in arts) return
        if (holdArt) {
            heldArt[key] = Triple(slot, track, px to album)
            return
        }
        val (crc, bytes) = artBytes(track, p) ?: return
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let {
            crc?.let { v ->
                crcs[key] = v
                album?.let { a -> albumCrcs["$a:$p"] = v }
            }
            arts[key] = it.asImageBitmap()
        }
    }

    private fun artBytes(track: Long, px: Int): Pair<Long?, ByteArray>? {
        val out = ByteArrayOutputStream()
        var total = Long.MAX_VALUE
        var crc: Long? = null
        while (out.size() < total) {
            val a = req(Msg.ART_GET, Req.artGet(track, px, out.size().toLong())) as? Answer.Ok ?: return null
            val r = ArtGetReply.from(Node.decode("ART_GET.reply", a.payload))
            r.total?.let { total = it }
            r.crc?.let { crc = it }
            val d = r.data?.takeIf { it.isNotEmpty() } ?: return null
            out.write(d)
        }
        return crc to out.toByteArray()
    }

    fun releaseArt() {
        holdArt = false
        val w = heldArt.values.toList()
        heldArt.clear()
        for ((slot, track, pa) in w) wantArt(slot, track, pa.first, pa.second)
    }

    override fun art(track: Long, px: Int): ImageBitmap? = arts[Thumbs.key(track, Thumbs.bucket(px))]

    override fun artCrc(track: Long, px: Int): Long? = crcs[Thumbs.key(track, Thumbs.bucket(px))]

    override fun albumArtCrc(album: String, px: Int): Long? = albumCrcs["$album:${Thumbs.bucket(px)}"]

    val firmware = ArrayList<String>()

    var tiles: List<BrowseTile> = emptyList()
    var browsed: Boolean? = null
    var browseOrder: List<String>? = null
    var searched: BrowseFeed.Search? = null
    var browseSection: (BrowseTile) -> String = { it.tile.source }
    var previewed: Previewed? = null
    var gallery: Previewed? = null
    var taken: Previewed? = null

    override fun browse(name: String, mbid: String?, px: Int, sections: (List<String>) -> Unit, tile: (String, BrowseTile) -> Unit, sectionDone: (String) -> Unit, search: (BrowseFeed.Search) -> Unit, done: (Boolean) -> Unit): () -> Unit {
        val order = browseOrder ?: tiles.map(browseSection).distinct()
        sections(order)
        tiles.forEach { tile(browseSection(it), it) }
        if (browsed != null) order.forEach(sectionDone)
        searched?.let(search)
        browsed?.let(done)
        return {}
    }

    override fun pickLink(text: String, name: String, done: (Previewed) -> Unit): () -> Unit {
        previewed?.let(done)
        return {}
    }

    override fun pickGallery(done: (Previewed) -> Unit): () -> Unit {
        gallery?.let(done)
        return {}
    }

    override fun takeTile(t: Tile, done: (Previewed) -> Unit): () -> Unit {
        taken?.let(done)
        return {}
    }

    override fun firmwareCheck() {
        firmware += "check"
    }

    override fun firmwareDownload() {
        firmware += "download"
    }

    override fun firmwareCancel() {
        firmware += "cancel"
    }

    var pickSigned = true
    var pickMismatch = false

    override fun firmwareOpened() {
        firmware += "opened"
    }

    var pickName = "funeos-v0.4.0-v1.upt"
    var holdPick = false
    var picked: (() -> Unit)? = null

    override fun firmwareFile(done: (PickedFile) -> Unit) {
        val p = PickedFile(pickName, 28_043_264, "v1", pickSigned, pickMismatch)
        if (holdPick) picked = { done(p) } else done(p)
    }

    override fun firmwareSettings(checkDaily: Boolean, prereleases: Boolean) {
        firmware += "settings $checkDaily $prereleases"
    }

    override fun firmwareSend(picked: Boolean) {
        firmware += if (picked) "send picked" else "send release"
    }

    override fun firmwareStopSend() {
        firmware += "stop send"
    }

    override fun artUsage(done: (Map<String?, ArtCache.Usage>) -> Unit) = done(usage)

    var unitAnswer: UnitPhoto? = null

    override fun unitPhoto(done: (UnitPhoto?) -> Unit) = done(unitAnswer)

    override fun clearArt(source: String?) {
        cleared += source
        val gone = usage[source] ?: return
        val total = usage[null]
        usage = when {
            source == null -> emptyMap()
            total == null -> usage - source
            else -> usage - source + (null to ArtCache.Usage(total.photos - gone.photos, total.bytes - gone.bytes))
        }
    }

    private var link: Any? = Any()
    private val parked = ArrayList<Triple<Int, Answer.Later, (Session.Result) -> Unit>>()
    val deleteSent = ArrayList<Pair<String, Node>>()
    val deleteTimeouts = ArrayList<Long>()
    val deleteLogs = ArrayList<String>()
    val parkedNames: List<String> get() = parked.map { Msg.info.getValue(it.first).name }

    private fun result(type: Int, a: Answer): Session.Result = when (a) {
        is Answer.Ok -> Session.Result.Ok(Node.decode("${Msg.info.getValue(type).name}.reply", a.payload))
        is Answer.Fail -> Session.Result.Failed(ErrorReply(a.code, a.text))
        is Answer.Later -> error("unresolved")
    }

    private val deleteRequest = BindAsk.Request { session, type, payload, timeoutMs, done ->
        val name = Msg.info.getValue(type).name
        sent += name
        deleteSent += name to Node.decode(name, payload)
        deleteTimeouts += timeoutMs
        if (session == null || session !== link) {
            done(Session.Result.Closed)
        } else {
            when (val a = sim.request(type, Node.decode(name, payload), out)) {
                is Answer.Later -> parked += Triple(type, a, done)
                else -> {
                    done(result(type, a))
                    after(a)
                }
            }
        }
    }

    val bindAsk = BindAsk(deleteRequest) { deleteLogs += it }

    val deletes = LibDeletes(Executor { it.run() }, deleteRequest, bindAsk, { device }, { it() }, log = { deleteLogs += it })

    fun fail(type: Int, code: Int, times: Int, text: String? = null) {
        faultSet.fail[type] = code
        faultSet.failLeft[type] = AtomicInteger(times)
        if (text == null) failText.remove(type) else failText[type] = text
    }

    fun answer(i: Int = 0) {
        val (type, later, done) = parked.removeAt(i)
        val a = sim.resolve(later)
        done(result(type, a))
        after(a)
    }

    fun unlink() {
        link = null
        sim.unlinked(out)
        device = device.unlinked()
        val all = parked.toList()
        parked.clear()
        all.forEach {
            sim.resolve(it.second)
            it.third(Session.Result.Closed)
        }
        _up.value = 0
        port?.onClosed(serial)
    }

    fun rehello(greet: Boolean = true) {
        link = Any()
        _up.value = ++serial
        sim.linked(out, appFeatures)
        device = device.withHello(HelloReply.from(Node.decode("HELLO.reply", sim.helloReply(out).encode())), appFeatures)
        device.hello?.let { port?.onHello(serial, it) }
        if (greet) sim.greet(out)
    }

    fun greet() = sim.greet(out)

    override fun request(type: Int, payload: ByteArray, done: (Session.Result) -> Unit) {
        if (link == null) return done(Session.Result.Closed)
        if (cutLyrics && type == Msg.LYR_GET && (Node.decode("LYR_GET", payload).long(Tags.LyrGet.offset) ?: 0L) > 0L) {
            cutLyrics = false
            sent += Msg.info.getValue(type).name
            return done(Session.Result.Closed)
        }
        if (type == Msg.VOLUME) volumes += Node.decode("VOLUME", payload)
        val a = call(type, payload)
        if ((holdPlays && type == Msg.PLAY) || (holdVolumes && type == Msg.VOLUME) || (holdQueue && type == Msg.QUEUE_OP)) {
            parked += Triple(type, Answer.Later(0) { a }, done)
            return
        }
        done(result(type, a))
        after(a)
    }

    override fun listen(l: LinkPort.Listener) {
        port = l
        if (link == null) return
        device.hello?.let { l.onHello(serial, it) }
        lastState?.let { l.onPush(serial, Msg.STATE, it) }
    }

    override fun after(ms: Long, block: () -> Unit) {
        Handler(Looper.getMainLooper()).postDelayed(block, ms)
    }

    override fun ids(): File? = null

    override fun cover(track: Long, px: Int, done: (ByteArray?) -> Unit): () -> Unit {
        if (artDir == null) done(null) else Handler(Looper.getMainLooper()).post { done(artBytes(track, Thumbs.bucket(px))?.second) }
        return {}
    }

    override fun deleteTarget(): Pair<String, Any?>? = link?.let { DELETE_KEY to it }

    override val deleteWaiting: Boolean get() = deletes.waiting

    override suspend fun libDelete(ask: DeleteAsk, tap: Tap, asking: () -> Unit): DeleteDone = deletes.delete(ask, tap, asking).await()

    companion object {
        const val DELETE_KEY = "tcp:127.0.0.1:7700"

        val HD650 = """
            Preamp: -6.1 dB
            Filter 1: ON LSC Fc 105 Hz Gain 6.4 dB Q 0.70
            Filter 2: ON PK Fc 8800 Hz Gain 5.1 dB Q 1.42
            Filter 3: ON PK Fc 118 Hz Gain -3.1 dB Q 0.50
            Filter 4: ON PK Fc 37 Hz Gain 0.7 dB Q 3.96
            Filter 5: ON PK Fc 3169 Hz Gain -1.7 dB Q 3.89
            Filter 6: ON HSC Fc 10000 Hz Gain -2.1 dB Q 0.70
            Filter 7: ON PK Fc 1227 Hz Gain -1.2 dB Q 2.53
            Filter 8: ON PK Fc 2055 Hz Gain 1.2 dB Q 3.23
            Filter 9: ON PK Fc 587 Hz Gain 0.4 dB Q 1.19
            Filter 10: ON PK Fc 5332 Hz Gain -1.1 dB Q 5.75
        """.trimIndent()

        private val INDEX by lazy { File("../kit/artist/src/test/resources/autoeq/index.md").readText() }

        val FULL: AutoEqList by lazy { AutoEqList.build(AutoEqIndex.parse(INDEX)) }

        val NO_Q: AutoEqList by lazy { AutoEqList.build(AutoEqIndex.parse(INDEX.lines().filterNot { it.startsWith("- [Q", ignoreCase = true) }.joinToString("\n"))) }

        val KANJI: AutoEqList by lazy { AutoEqList.build(AutoEqIndex.parse(INDEX.replaceFirst("\n- [", "\n- [漢字 HP1](./crinacle/711%20in-ear/x)\n- ["))) }
    }
}
