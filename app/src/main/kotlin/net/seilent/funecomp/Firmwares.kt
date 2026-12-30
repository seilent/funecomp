package net.seilent.funecomp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Base64
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.UpdPush
import net.seilent.funecomp.proto.FwStatement
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.push.Firmware
import net.seilent.funecomp.push.FirmwareRefused
import net.seilent.funecomp.push.FwSeq
import net.seilent.funecomp.push.Player
import net.seilent.funecomp.push.Release
import net.seilent.funecomp.push.Releases
import net.seilent.funecomp.push.Sums
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.ui.CARD_FULL
import net.seilent.funecomp.ui.CHECKING
import net.seilent.funecomp.ui.FirmwareView
import net.seilent.funecomp.ui.FwNote
import net.seilent.funecomp.ui.MB_STEP
import net.seilent.funecomp.ui.PATH
import net.seilent.funecomp.ui.PICK_NO_IMAGE
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickedFile
import net.seilent.funecomp.ui.READY
import net.seilent.funecomp.ui.SendKind
import net.seilent.funecomp.ui.SendState
import net.seilent.funecomp.ui.TOO_MANY_FILES
import net.seilent.funecomp.ui.UNSIGNED_FIRMWARE
import net.seilent.funecomp.ui.UNSIGNED_RELEASE
import net.seilent.funecomp.ui.byeText
import net.seilent.funecomp.ui.sendPercent
import net.seilent.funecomp.ui.sendState
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.UrlHttp
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object Firmwares {
    private const val PREFS = "firmware"
    private const val AUTO = "autoCheck"
    private const val PRE = "prereleases"
    private const val NOTIFIED = "firmwareNotified."
    private const val DAP_MIN = 30
    private const val DAP_MIN_OLD = 50
    private const val PHONE_MIN = 20
    private const val WAKE = "firmware"
    private const val WAKE_MS = 60_000L
    internal const val BUSY_RETRY_MS = 5_000L
    private const val WRITE_ERROR = "write error"
    private const val DEV_BUILD = Player.DEV_BUILD
    private const val STOPPED = "send stopped"
    private const val NOT_FOR_PLAYER = "not for this model"
    private const val DAMAGED = Firmware.DAMAGED
    private const val DAP_REFUSED = "refused"
    private const val SEND_FAILED = "send failed"
    private const val PHONE_FULL = "phone storage full"
    private const val RESERVE = 64L shl 20
    private const val V051 = 5_001_000L
    private const val V060 = 6_000_000L
    private const val BATTERY = "battery under "
    internal const val AUTO_UPDATE = "minorUpdates"
    const val INSTALLS = "update pending"
    private const val UPDATE_NEEDED = "firmware update needed"
    private const val PAUSED = "paused"
    private const val SENDING = "sending"
    private const val PENDING = "pending"
    private const val RELEASE = "release"
    private const val PICKED = "picked"
    private const val KEEP_MS = 24L * 60 * 60 * 1000
    private val INSIDE = setOf("a30", "a40", "a50", "m500")
    private val NEEDED = Regex("no space, (\\d{1,9}) MB needed")
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "firmware").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var firmware: Firmware? = null
    @Volatile private var release: Release? = null
    @Volatile private var checked: String? = null
    private val checking = AtomicBoolean(false)
    @Volatile private var quiet = false
    private val replay = AtomicBoolean(false)
    private var run: HttpRun? = null
    @Volatile private var board: String? = null
    @Volatile private var version: String? = null
    @Volatile private var linked: String? = null
    @Volatile private var updSig = false
    @Volatile private var updater: Boolean? = null
    @Volatile private var noImage: String? = null
    @Volatile private var checkedSig: Boolean? = null
    @Volatile private var unsigned = false
    private val sendExec = Executors.newSingleThreadExecutor { Thread(it, "firmware-send").apply { isDaemon = true } }
    private val retry = Executors.newSingleThreadScheduledExecutor { Thread(it, "firmware-retry").apply { isDaemon = true } }
    @Volatile private var pending: Source? = null
        set(v) {
            val was = field
            field = v
            if (v != null && v.pkg == null) keep(v) else if (v == null && was != null && was.pkg == null && !was.gone) keep(null)
        }
    @Volatile private var posted: Source? = null
    @Volatile private var held: Entry? = null
    private val stopLock = Any()
    @Volatile private var awaiting: Entry? = null
    @Volatile private var current: Source? = null
    private var retryNext: ScheduledFuture<*>? = null
    private var pickedUri: Uri? = null
    private var pickedSig: ByteArray? = null
    private var stops = 0
    private var pkgStops = 0
    @Volatile private var busy = false
    @Volatile private var cardWait: Int? = null
    @Volatile private var batteryWait: Pair<Int?, Boolean?>? = null
    @Volatile var sending = false
        private set
    @Volatile var onToast: ((String, String) -> Unit)? = null
    @Volatile var onNotice: (() -> Unit)? = null
    @Volatile private var result: String? = null
    @Volatile private var noticed: String? = null
    @Volatile private var pkgInfo: String? = null
    @Volatile private var pkgVersion: String? = null

    internal class Source(val name: String, val size: Long, val sig: ByteArray?, val pkg: Pkg? = null, val kept: String? = null, val restored: Boolean = false, val since: Long = System.currentTimeMillis(), val open: (Long) -> InputStream) {
        var sums: Sums? = null
        @Volatile var unit: String? = null
        @Volatile var gone = false
        @Volatile var stopped = false
        @Volatile var done = false
        @Volatile var at = 0L
        @Volatile var begun = false
        @Volatile var went = false
        @Volatile var goSent = false
        val kind get() = if (pkg != null) SendKind.Package else SendKind.Image
        val restoring get() = restored && !begun
        val onDap get() = pkg?.onDap == true
        val silent get() = pkg?.let { it.auto && it.onDap } == true

        fun end(pushed: Pushed, line: String = "", outcome: String? = null) = pkg?.end(pushed, line, outcome)

        fun close() = pkg?.held?.close()
    }

    internal enum class Pushed(val word: String) { Sent("sent"), Stopped("stopped"), Failed("failed") }

    private class Entry(val since: Long, val unit: String, val keep: String) {
        override fun toString() = "$since $unit $keep"

        companion object {
            fun parse(s: String?): Entry? {
                val p = s?.split(' ', limit = 3) ?: return null
                val since = p.getOrNull(0)?.toLongOrNull() ?: return null
                return if (p.size == 3) Entry(since, p[1], p[2]) else null
            }
        }
    }

    internal class Pkg(val player: Player, val held: Player.Held, val version: String, val sha256: String, val auto: Boolean, val onDap: Boolean, val tap: Long?, private val ended: (Pushed, String, String?) -> Unit) {
        private var last: Pushed? = null

        fun end(pushed: Pushed, line: String, outcome: String?) {
            synchronized(this) {
                if (last != null && (pushed != Pushed.Sent || last != Pushed.Stopped)) return
                last = pushed
                ended(pushed, line, outcome)
            }
        }
    }

    var view by mutableStateOf(FirmwareView())
        private set

    private fun set(f: (FirmwareView) -> FirmwareView) {
        synchronized(this) {
            val n = f(view).let { if (it.info != view.info && it.note == view.note) it.copy(note = null) else it }
            view = n
            if (n.info != pkgInfo) {
                pkgInfo = null
                pkgVersion = null
            }
        }
        notice()
    }

    private fun mark(src: Source?, v: FirmwareView) {
        val pkg = src?.pkg ?: return
        if (v.send.isNotEmpty() || v.info.isEmpty()) return
        pkgInfo = v.info
        pkgVersion = pkg.version
    }

    internal fun playerShown(version: String, armed: Boolean, failed: Boolean, sent: Boolean) = unmark { v, ver -> version != ver || (armed || sent) && (v.note == FwNote.Installs || v.note == FwNote.Confirm) || failed && v.note == null }

    internal fun playerArmed(armed: String?) = unmark { _, ver -> armed != ver }

    internal fun autoUpdateOff() = unmark { v, _ -> v.note == FwNote.Installs }

    private fun unmark(stale: (FirmwareView, String?) -> Boolean) = set { v -> if (pkgInfo.let { it != null && v.info == it && v.send.isEmpty() && stale(v, pkgVersion) }) v.copy(info = "") else v }

    fun clause(live: Boolean): String? {
        val v = view
        if (v.send.isEmpty() || v.auto) return result
        val word = v.kind.word
        return when (sendState(v)) {
            SendState.Paused -> "$word $PAUSED" + (if (v.total > 0) " ${sendPercent(v)}%" else "") + (if (live && v.info.isNotEmpty()) ", ${v.info}" else "")
            SendState.Checking -> "$CHECKING $word"
            SendState.Sending -> "$SENDING $word ${sendPercent(v)}%"
        }
    }

    fun shown() {
        result = null
        notice()
    }

    private fun notice() {
        val n = clause(Remote.phase == Phase.LIVE)
        if (n == noticed) return
        noticed = n
        onNotice?.invoke()
    }

    private fun upd(f: (FirmwareView) -> FirmwareView) = f

    fun init(c: Context, http: Http = UrlHttp(timeoutMs = 30_000)) {
        val app = c.applicationContext
        if (context === app) return
        context = app
        val v = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
        firmware = Firmware(File(app.filesDir, "firmware"), http, v)
        view = FirmwareView(checkDaily = prefs(app).getBoolean(AUTO, true), prereleases = prefs(app).getBoolean(PRE, true))
        val e = Entry.parse(prefs(app).getString(PENDING, null))
        if (e != null && fresh(e.since)) held = e else if (prefs(app).contains(PENDING)) retry.execute { prefs(app).edit().remove(PENDING).commit() }
    }

    private fun fresh(since: Long) = System.currentTimeMillis().let { it >= since && it - since < KEEP_MS }

    private fun keep(src: Source?) {
        val c = context ?: return
        held = null
        val line = src?.let { entry(it) }
        retry.execute {
            val e = prefs(c).edit()
            if (line != null) e.putString(PENDING, line.toString()) else e.remove(PENDING)
            e.commit()
        }
    }

    private fun forget(e: Entry) {
        val c = context ?: return
        if (held?.toString() == e.toString()) held = null
        retry.execute {
            val p = prefs(c)
            if (p.getString(PENDING, null) == e.toString()) p.edit().remove(PENDING).commit()
        }
    }

    private fun entry(src: Source) = src.kept?.let { k -> src.unit?.let { u -> Entry(src.since, u, k) } }

    private fun restore(e: Entry, updater: Boolean) {
        val c = context ?: return
        if (!updater || !fresh(e.since)) return forget(e)
        val k = e.keep.split(' ', limit = 4)
        when (k[0]) {
            RELEASE -> {
                awaiting = e
                check(background = true)
            }
            PICKED -> retry.execute {
                val uri = k.getOrNull(3)?.let { Uri.parse(it) }
                val size = k.getOrNull(1)?.toLongOrNull()
                val sig = k.getOrNull(2)?.takeIf { it != "-" }?.let { b -> try { Base64.decode(b, Base64.NO_WRAP) } catch (x: IllegalArgumentException) { null } }
                if (uri == null || size == null || size <= 0 || !opens(c, uri)) return@execute forget(e)
                val (name, known) = meta(c, uri)
                if (known >= 0 && known != size) return@execute forget(e)
                val src = Source(name, size, sig, kept = e.keep, restored = true, since = e.since) { off -> (c.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).also { skip(it, off) } }
                src.unit = e.unit
                main.post { resume(src) }
            }
            else -> forget(e)
        }
    }

    private fun opens(c: Context, uri: Uri) = try {
        c.contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }

    private fun released(e: Entry, r: Firmware.Check?, ver: String?) {
        val f = firmware ?: return
        val k = e.keep.split(' ', limit = 4)
        val rel = (r as? Firmware.Check.Found)?.release?.takeIf {
            k.size == 4 && it.tag == k[1] && it.asset.size == k[2].toLongOrNull() && it.asset.name == k[3] && Releases.newer(it.tag, ver) == true && f.complete(it)
        }
        if (rel == null) return forget(e)
        val file = f.file(rel)
        val src = Source(file.name, file.length(), f.signature(rel), kept = e.keep, restored = true, since = e.since) { off -> file.inputStream().also { skip(it, off) } }.apply { sums = f.sums(rel) }
        src.unit = e.unit
        main.post { resume(src) }
    }

    private fun resume(src: Source) {
        if (pending?.pkg == null && pending != null || src.stopped || (Remote.linkSpec ?: linked) != src.unit) return
        Log.i(Remote.TAG, "firmware send ${src.name} -> restored")
        send(src)
    }

    fun hello(board: String?, version: String?, updSig: Boolean = false, updater: Boolean = true, unit: String? = null, player: String? = null) {
        val moved = this.version != null && version != this.version
        this.board = board
        this.version = version
        this.updSig = updSig
        this.updater = updater
        noImage = board.takeIf { !updater && it in INSIDE }
        seen(board, version)
        cardWait = null
        batteryWait = null
        val swapped = linked != null && unit != linked
        linked = unit
        pending?.let { p ->
            if (p.unit == null) p.unit = unit
            else if (p.unit != unit) {
                p.gone = true
                synchronized(stopLock) {
                    if (pending === p) pending = null
                    entry(p)?.takeIf { !p.stopped }?.let { held = it }
                }
                if (p !== current) sendExec.execute { p.close() }
                if (p.silent) {
                    set { it.copy(send = "", info = "", paused = false) }
                } else {
                    set { it.copy(send = "", info = STOPPED, note = FwNote.OtherDap) }
                    onToast?.invoke(STOPPED, "")
                }
            }
        }
        pending?.takeIf { p -> p.pkg?.let { FwSeq.seq(it.version) <= FwSeq.device(player).seq } == true }?.let { p ->
            Log.i(Remote.TAG, "player send ${p.name} -> dropped, installed")
            p.gone = true
            synchronized(stopLock) { if (pending === p) pending = null }
            if (p !== current) sendExec.execute { p.close() }
            set { it.copy(send = "", info = "", paused = false) }
        }
        if (pending == null) held?.takeIf { it.unit == unit }?.let { restore(it, updater) }
        if (swapped) set { if (sent(it) || it.info == CARD_FULL || it.kind == SendKind.Image && it.info == Players.NO_ROOM) it.copy(info = "") else it }
        if (checked.let { it != null && it != board }) {
            main.post { other() }
            return
        }
        if (moved) versioned(version)
        if (!updater) return imageless()
        if (checkedSig.let { it != null && it != updSig }) check()
    }

    private fun seen(board: String?, version: String?) {
        val c = context ?: return
        val b = board ?: return
        val tag = Checks.noticed(c, NOTIFIED + b) ?: return
        if (Releases.newer(tag, version) == false) UpdateNotice.clearFirmware(c, b)
    }

    private fun found(c: Context, board: String, tag: String, newer: Boolean?, background: Boolean) {
        if (newer == false) UpdateNotice.clearFirmware(c, board)
        if (newer != true || !background || view.holds || Checks.noticed(c, NOTIFIED + board) == tag) return
        if (UpdateNotice.firmware(c, board, tag)) Checks.notified(c, NOTIFIED + board, tag)
    }

    fun due() {
        val c = context ?: return
        if (updater != true || !Remote.device.has("update") || checking.get() || view.downloading || checked.let { it != null && it != board } || !prefs(c).getBoolean(AUTO, true)) return
        if (Checks.take(c, Checks.FIRMWARE)) check(background = true)
    }

    private fun other() {
        if (checked.let { it == null || it == board }) return
        release = null
        checked = null
        run?.cancel()
        run = null
        set { it.copy(tag = null, size = 0, order = null, downloading = false, download = "", ready = false, signed = false, sigListed = false, info = if (it.note == FwNote.OtherDap) it.info else "") }
        check()
    }

    private fun imageless() {
        release = null
        checked = board
        checkedSig = updSig
        run?.cancel()
        run = null
        set { it.copy(status = "", tag = null, size = 0, order = null, downloading = false, download = "", ready = false, signed = false, sigListed = false, info = if (it.note == FwNote.OtherDap || it.send.isNotEmpty() || it.info == pkgInfo) it.info else "") }
    }

    private fun versioned(version: String?) = set { v ->
        val info = if (sent(v) || v.note == FwNote.DevBuild) "" else v.info
        val tag = v.tag ?: return@set v.copy(info = info)
        val n = Releases.order(tag, version)
        if (n == null && info.isEmpty()) v.copy(order = n, info = DEV_BUILD, note = FwNote.DevBuild) else v.copy(order = n, info = info)
    }

    fun dropped() {
        updater = null
    }

    fun opened() {
        if (updater == false) return
        val v = view
        if (unsigned || v.note == FwNote.BadSig || (v.ready && !v.signed && updSig)) check()
    }

    fun state() {
        if (context == null || updater == false && (pending?.pkg == null || !Remote.device.has("playerPkg"))) return
        if (pending == null || sending || Remote.device.playback.state.battery == null) return
        cardWait?.let { if (Remote.device.card.epoch <= it) return }
        cardWait = null
        batteryWait?.let { if (it == dapBattery()) return }
        batteryWait = null
        main.post { pending?.let { start(it) } }
    }

    fun send(picked: Boolean) {
        val c = context ?: return
        if (picked) {
            val uri = pickedUri ?: return
            val size = view.pickedSize.takeIf { it > 0 } ?: return
            val sig = pickedSig?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: "-"
            send(Source(view.pickedName, size, pickedSig, kept = "$PICKED $size $sig $uri") { off -> (c.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).also { skip(it, off) } })
        } else {
            val fw = firmware ?: return
            val rel = release?.takeIf { (Releases.order(it.tag, version) ?: 0) >= 0 } ?: return
            val asked = stops
            retry.execute {
                val f = fw.file(rel).takeIf { it.isFile } ?: return@execute
                val src = Source(f.name, f.length(), fw.signature(rel), kept = "$RELEASE ${rel.tag} ${rel.asset.size} ${rel.asset.name}") { off -> f.inputStream().also { skip(it, off) } }.apply { sums = fw.sums(rel) }
                main.post { if (stops == asked) send(src) }
            }
        }
    }

    internal fun send(f: File, sig: ByteArray?) = send(Source(f.name, f.length(), sig) { off -> f.inputStream().also { skip(it, off) } })

    internal fun send(src: Source) {
        val p = pending
        if (p?.pkg != null && src.pkg == null) {
            Log.i(Remote.TAG, "player send ${p.name} -> yields")
            p.gone = true
            pending = null
            if (p !== current) sendExec.execute { p.close() }
        }
        if (pending != null) {
            sendExec.execute { src.close() }
            return
        }
        if (!src.silent) result = null
        src.unit = Remote.linkSpec ?: linked
        batteryWait = null
        pending = src
        start(src)
    }

    internal fun pkg(player: Player, o: Player.Offer, unit: String, auto: Boolean, onDap: Boolean, tap: Long?, stopsAt: Int, ended: (Pushed, String, String?) -> Unit) {
        val held = player.hold(o) ?: return
        val src = Source("${o.entry.version}/${o.rel.asset.name}", held.size, held.sig, Pkg(player, held, o.entry.version, o.file.sha256, auto, onDap, tap, ended)) { off -> held.open(off) }
        posted = src
        main.post {
            when {
                pkgStops != stopsAt -> {
                    src.end(Pushed.Stopped)
                    sendExec.execute { src.close() }
                }
                Remote.linkSpec == unit -> send(src)
                else -> sendExec.execute { src.close() }
            }
            if (posted === src) posted = null
        }
    }

    internal fun free() = pending == null && !sending && refusal(true) == null && battery(true, true) == null

    internal fun pkgStops() = synchronized(stopLock) { pkgStops }

    internal fun packagePending() = posted != null || pending?.pkg != null

    internal fun stopPackage(keep: (String, String) -> Boolean) = main.post {
        val p = pending ?: return@post
        val pkg = p.pkg ?: return@post
        if (keep(pkg.version, pkg.sha256)) return@post
        Log.i(Remote.TAG, "player send ${p.name} -> pulled")
        p.gone = true
        pending = null
        if (p !== current) sendExec.execute { p.close() }
        set { it.copy(send = "", info = "", paused = false) }
    }

    fun stopSend() {
        val p = synchronized(stopLock) {
            val p = pending
            val cur = current
            p?.stopped = true
            cur?.stopped = true
            val live = listOfNotNull(p, cur).filter { !it.done }
            if (live.isEmpty() || live.any { it.pkg == null }) stops++
            if (live.any { it.pkg != null }) pkgStops++
            live.forEach { it.end(Pushed.Stopped) }
            pending = null
            listOfNotNull(p, cur).forEach { s -> entry(s)?.let { forget(it) } }
            if (p == null && cur == null) held?.let { forget(it) }
            p
        }
        if (p != null && p !== current) sendExec.execute { p.close() }
        val c = current?.takeIf { it.done && !it.gone }
        val n = c?.let { done(it) }
        set { v -> v.copy(send = "", info = n?.let { doneText(it) } ?: "", note = n, paused = false).also { w -> mark(c, w) } }
    }

    private fun refusal(pkg: Boolean): String? {
        if (context == null) return "not connected"
        val d = Remote.device
        if (Remote.phase != Phase.LIVE) return when (Remote.phase) {
            Phase.CONNECTING -> "connecting"
            Phase.DOWN, Phase.STOPPED -> if (Remote.rejoining) "connecting" else byeText(Remote.bye)
            else -> "not connected"
        }
        if (Remote.apps.bulk) return Apps.SENDING
        if (!d.has(if (pkg) "playerPkg" else "update")) return UPDATE_NEEDED
        if (PushGate.headset(d)) return PushGate.BLUETOOTH
        if (!cardless(pkg, d) && PushGate.card(d)) return CardView.REFUSED
        return null
    }

    private fun stages(h: HelloReply) = h.board in INSIDE && h.has("update")

    internal fun cardless(pkg: Boolean, d: DeviceState) = !pkg && d.hello?.let(::stages) == true

    private fun beginRefusal(src: Source): String? = refusal(src.pkg != null) ?: battery(!src.begun, src.pkg != null)

    private fun battery(phone: Boolean, pkg: Boolean): String? {
        val c = context ?: return "not connected"
        val dap = if (pkg && Remote.device.has("pkgGo")) null else dapLow(Remote.device.playback.state)
        return dap ?: if (phone) phoneLow(c) else null
    }

    private fun dapMin() = FwSeq.device(Remote.device.hello?.version).seq.let { if (it in 1 until V060) DAP_MIN_OLD else DAP_MIN }

    internal fun dapFloor(m: Int = dapMin()) = "$BATTERY$m%"

    private fun dapLow(st: State) = dapMin().let { m -> dapFloor(m).takeIf { (st.battery ?: 0) < m && st.charging != true } }

    private fun dapBattery() = Remote.device.playback.state.let { it.battery to it.charging }

    fun lowBattery(c: Context, st: State) = dapLow(st) ?: phoneLow(c)

    private fun phoneLow(c: Context): String? {
        val bm = c.getSystemService(BatteryManager::class.java)
        if (bm != null && bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < PHONE_MIN && !bm.isCharging) return "phone battery under $PHONE_MIN%"
        return null
    }

    private fun start(src: Source) {
        if (src.stopped) return
        if (sending) {
            if (pending === src && current !== src) {
                val why = beginRefusal(src)
                set { if (it.send.isNotEmpty() && it.auto == src.silent) it else it.of(src).let { v -> why?.let { w -> v.hold(w) } ?: v.copy(send = if (src.restoring) v.send else "${src.kind.word} 0%", info = "", paused = src.restoring) } }
            }
            return
        }
        if (src.kept?.split(' ', limit = 4)?.let { it.size == 4 && it[0] == RELEASE && (Releases.order(it[1], version) ?: 0) < 0 } == true) {
            Log.i(Remote.TAG, "firmware send ${src.name} -> dropped, older")
            pending = null
            set { it.copy(send = "", info = "", paused = false) }
            return
        }
        beginRefusal(src)?.let { why ->
            if (src.restoring && why == UPDATE_NEEDED) {
                Log.i(Remote.TAG, "firmware send ${src.name} -> dropped, $why")
                pending = null
                set { it.copy(send = "", info = "", paused = false) }
                return
            }
            if (pending === src) set { it.of(src).hold(why) }
            return
        }
        val short = shortfall(src)
        if (short > 0) {
            if (pending === src) set { it.of(src).copy(need = mb(short)).hold(CARD_FULL) }
            return
        }
        Remote.scanCancel?.invoke()
        sending = true
        current = src
        set { it.of(src).let { v -> v.copy(send = if (src.restoring) v.send else if (src.sums == null) running(v.send, src.kind) else v.send.ifEmpty { "${src.kind.word} 0%" }, info = "", paused = src.restoring) } }
        sendExec.execute {
            try {
                val v = try {
                    transfer(src)
                } catch (e: Exception) {
                    Log.w(Remote.TAG, "firmware send: $e")
                    src.end(Pushed.Failed, SEND_FAILED)
                    if (pending === src) pending = null
                    upd { it.copy(send = "", info = SEND_FAILED) }
                }
                var end: FirmwareView? = null
                set {
                    when {
                        src.gone -> it
                        src.stopped -> if (src.done && it.send.isEmpty()) done(src).let { n -> it.copy(info = doneText(n), note = n) }.also { w -> mark(src, w) } else it
                        else -> v(it).also { w ->
                            mark(src, w)
                            if (pending !== src && w.send.isEmpty()) {
                                if (!src.silent || !sent(w)) result = owed(w, src) else if (result?.startsWith("${w.kind.word} not sent") == true) result = null
                                end = w
                            }
                        }
                    }
                }
                end?.let { ended(it, src) }
            } finally {
                current = null
                sending = false
                if (pending !== src) src.close()
                if (src.pkg != null && pending !== src) Players.repick()
                Remote.dropWake(WAKE)
            }
            Remote.sourcesChanged()
            val next = pending
            if (next != null && cardWait == null && batteryWait == null) retryIn(if (next === src && busy) BUSY_RETRY_MS else Proto.pushGateMs.toLong())
        }
    }

    private fun FirmwareView.of(src: Source) = if (src.restoring) copy(kind = src.kind, sent = 0, total = 0, send = PAUSED, auto = src.silent) else copy(kind = src.kind, sent = src.at, total = src.size, auto = src.silent)

    private fun done(src: Source) = if (src.pkg == null) FwNote.Ready else if (src.went || Remote.device.settings.values[AUTO_UPDATE] == "on") FwNote.Installs else FwNote.Confirm

    private fun doneText(n: FwNote) = when (n) {
        FwNote.Ready -> READY
        FwNote.Installs, FwNote.Confirm -> INSTALLS
        else -> ""
    }

    private fun sent(v: FirmwareView) = v.note == FwNote.Ready || v.note == FwNote.Installs || v.note == FwNote.Confirm

    private fun title(v: FirmwareView, src: Source) = src.pkg?.let { "${SendKind.Package.word} ${it.version} pending" } ?: "${v.kind.word} ready"

    private fun owed(v: FirmwareView, src: Source) = if (onToast != null) null else if (sent(v)) title(v, src).takeIf { !src.onDap } else "${v.kind.word} not sent, ${v.info.ifEmpty { SEND_FAILED }}"

    private fun ended(v: FirmwareView, src: Source) {
        if (!sent(v)) onToast?.invoke("${v.kind.word} not sent", v.info.ifEmpty { SEND_FAILED }) else if (!src.onDap) onToast?.invoke(title(v, src), if (src.pkg == null) PATH else "")
    }

    private fun retryIn(ms: Long) = synchronized(retry) {
        retryNext?.cancel(false)
        retryNext = retry.schedule({ main.post { pending?.let { start(it) } } }, ms, TimeUnit.MILLISECONDS)
    }

    internal fun idle() {
        exec.submit {}.get()
    }

    private fun bare(send: String) = SendKind.entries.fold(send.removePrefix(PAUSED).trimStart()) { s, k -> s.removePrefix("${k.word} ") }

    private fun paused(send: String) = "$PAUSED ${bare(send)}".trimEnd()

    private fun FirmwareView.hold(why: String) = copy(send = paused(send.ifEmpty { "${kind.word} 0%" }), info = why, paused = true)

    private fun running(send: String, kind: SendKind) = "${kind.word} ${bare(send).ifEmpty { "0%" }}"

    private fun cardRefused() {
        cardWait = Remote.device.card.takeIf { !it.seen }?.epoch
    }

    private fun transfer(src: Source): (FirmwareView) -> FirmwareView {
        busy = false
        cardWait = null
        batteryWait = null
        val p = src.pkg
        val pkg = p != null
        val s = Remote.session() ?: return upd { it.hold(beginRefusal(src) ?: "not connected") }
        val h = s.hello ?: return upd { it.hold(beginRefusal(src) ?: "not connected") }
        val b = h.board ?: return upd { it.hold(beginRefusal(src) ?: "not connected") }
        if (p != null && !p.player.bound(p.held.sig, b, h.imageBuild)) {
            src.gone = true
            if (pending === src) pending = null
            set { it.copy(send = "", info = "", paused = false) }
            return upd { it }
        }
        val sum = src.sums ?: src.open(0).use { Firmware.sums(it) }.also { src.sums = it }
        if (p != null && !p.player.sendable(p.held.sig, src.size, sum.sha256, p.sha256)) {
            p.player.clear(p.held.rel)
            if (pending === src) pending = null
            return upd { it.copy(send = "", info = DAMAGED) }
        }
        if (p == null) sigRefusal(src, sum, b)?.let { why ->
            Log.i(Remote.TAG, "firmware send ${src.name} -> $why")
            if (pending === src) pending = null
            return upd { it.copy(send = "", info = why) }
        }
        val word = src.kind.word
        val go = p?.takeIf { !it.auto && h.has("pkgGo") && it.tap?.let { t -> fresh(t) } == true }
        src.went = go != null
        val kind = if (p != null) UpdPush.Kind.Package(b, src.size, unhex(sum.sha256), p.held.sig, go != null) else UpdPush.Kind.Image(b, src.size, sum.md5, src.sig)
        val inside = !pkg && stages(h)
        val full = if (inside) Players.NO_ROOM else CARD_FULL
        var end = false
        val again = go != null && src.goSent && Players.goOpen(src.unit, go.version)
        val got = UpdPush(s, kind, src.open, gate = {
            !src.stopped && !src.gone && Remote.phase == Phase.LIVE && refusal(pkg) == null
        }, stopped = { src.stopped || src.gone }, ending = {
            end = true
            go?.let {
                src.goSent = true
                Players.goSent(src.unit, it.version)
            }
        }) { at ->
            src.at = at
            src.begun = true
            Remote.holdWake(WAKE, WAKE_MS)
            val t = "$word ${if (src.size > 0) (at * 100 / src.size).coerceAtMost(99) else 0}%"
            if (t != view.send || at / MB_STEP != view.sent / MB_STEP || at >= src.size) set { if (src.gone || src.stopped) it else it.copy(send = t, sent = at, total = src.size, paused = false) }
        }.run()
        val copying = got is UpdPush.Outcome.Failed && got.error?.code == Err.busy && got.error?.copy == true
        val heldGo = (got as? UpdPush.Outcome.Failed)?.error?.takeIf { it.code == Err.busy }?.heldGo
        val taken = again && !end && !copying && got is UpdPush.Outcome.Failed && got.error?.code == Err.busy && (h.minor < Player.STATE_MINOR || heldGo == go?.version)
        if (heldGo != null) Players.goHeld(src.unit, heldGo)
        Log.i(Remote.TAG, "$word send ${src.name} -> ${got.javaClass.simpleName.lowercase()}${(got as? UpdPush.Outcome.Failed)?.error?.let { " ${it.code} ${it.text}" }.orEmpty()}${if (taken) ", taken" else if (copying) ", copy" else ""}")
        val r = if (taken) UpdPush.Outcome.Done(src.size, 0) else got
        if (go != null && (end || taken)) {
            if (r is UpdPush.Outcome.Done) Players.goDone() else if (r !is UpdPush.Outcome.Paused) Players.goFailed()
        }
        src.done = r is UpdPush.Outcome.Done
        if (r is UpdPush.Outcome.Done) done(src).let { n -> src.end(Pushed.Sent, doneText(n), if (src.went) Players.GO else if (n == FwNote.Installs) Players.ON else Players.OFF) }
        if (src.stopped) return upd { it }
        if (inside && end && r is UpdPush.Outcome.Failed && r.error?.code == Err.busy) {
            src.end(Pushed.Failed, SEND_FAILED)
            if (pending === src) pending = null
            return upd { it.copy(send = "", info = SEND_FAILED) }
        }
        return when (r) {
            is UpdPush.Outcome.Done -> {
                if (pending === src) pending = null
                val n = done(src)
                upd { it.copy(send = "", info = doneText(n), note = n) }
            }
            is UpdPush.Outcome.Paused -> upd { it.hold(pauseWhy(s, pkg)) }
            is UpdPush.Outcome.Aborted -> if (r.code == Enums.AbortCode.busy || r.code == Enums.AbortCode.noCard) {
                if (r.code == Enums.AbortCode.noCard) cardRefused() else busy = true
                val why = if (r.code == Enums.AbortCode.noCard) CardView.REFUSED else "busy"
                upd { it.hold(why) }
            } else {
                val why = when (r.code) {
                    Enums.AbortCode.writeError -> WRITE_ERROR
                    Enums.AbortCode.noSpace -> full
                    Enums.AbortCode.offsetMismatch -> SEND_FAILED
                    else -> SEND_FAILED
                }
                src.end(Pushed.Failed, why)
                if (pending === src) pending = null
                upd { it.copy(send = "", info = why, need = if (why == CARD_FULL && !pkg) mb(shortfall(src, r.offset)) else 0) }
            }
            is UpdPush.Outcome.Failed -> if (copying) {
                busy = true
                upd { if (src.restoring) it else it.copy(send = "$word ${sendPercent(src.at, src.size)}%", info = "", paused = false) }
            } else if (r.error?.code == Err.busy || r.error?.code == Err.noCard) {
                if (r.error?.code == Err.noCard) cardRefused() else busy = true
                val why = if (r.error?.code == Err.noCard) CardView.REFUSED else "busy"
                upd { it.hold(why) }
            } else if (r.error?.code == Err.refused && (r.error?.text?.startsWith(BATTERY) == true || pkg && FwSeq.device(h.version).seq < V051)) {
                if (pending === src) {
                    batteryWait = dapBattery()
                    synchronized(retry) { retryNext?.cancel(false) }
                }
                upd { it.hold(r.error?.text?.takeIf { t -> t.startsWith(BATTERY) }?.let { t -> clean(t) } ?: DAP_REFUSED) }
            } else {
                val why = when {
                    pkg -> if (r.error?.text == "refused") DAP_REFUSED else r.error?.text?.takeIf { it.isNotEmpty() }?.let { clean(it) } ?: SEND_FAILED
                    r.error?.code == Err.badSignature -> sigLine(r.error?.text, src)
                    else -> unitText(r.error?.code, r.error?.text, full)
                }
                src.end(Pushed.Failed, why)
                if (pending === src) pending = null
                upd { it.copy(send = "", info = why, need = if (pkg) 0 else needed(why, src, r.error?.text)) }
            }
        }
    }

    private fun pauseWhy(s: Session, pkg: Boolean) = refusal(pkg) ?: when {
        s.closedReason != null -> byeText(Remote.bye)
        else -> Apps.NO_ANSWER
    }

    private fun shortfall(src: Source, held: Long = src.at): Long {
        if (!src.begun || cardless(src.pkg != null, Remote.device)) return 0
        val free = Remote.device.playback.state.cardFreeMiB ?: return 0
        return src.size - held + RESERVE - (free shl 20)
    }

    private fun mb(bytes: Long) = if (bytes > 0) (bytes + 999_999) / 1_000_000 else 0

    private fun needed(why: String, src: Source, text: String?): Long = when (why) {
        CARD_FULL -> mb(shortfall(src))
        Players.NO_ROOM -> text?.let { NEEDED.matchEntire(it) }?.groupValues?.get(1)?.toLong() ?: 0L
        else -> 0L
    }

    private fun unitText(code: Int?, text: String?, full: String) = when {
        code == Err.noSpace || text == "no space" -> full
        text == "md5" -> DAMAGED
        text == "refused" -> DAP_REFUSED
        else -> text?.takeIf { it.isNotEmpty() }?.let { clean(it) } ?: SEND_FAILED
    }

    private fun clean(text: String) = text.map { if (it.isISOControl()) ' ' else it }.joinToString("")

    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun sigRefusal(src: Source, sums: Sums, board: String): String? {
        val sig = src.sig ?: return UNSIGNED_FIRMWARE.takeIf { Remote.device.has("updSig") }
        val st = FwStatement.parse(sig) ?: return UNSIGNED_FIRMWARE
        return when {
            st.board != board -> NOT_FOR_PLAYER
            st.size != src.size || src.size > 0xFFFFFFFFL || st.sha256 != sums.sha256 -> DAMAGED
            else -> null
        }
    }

    private fun sigLine(text: String?, src: Source) = when (text) {
        "older" -> src.sig?.let { FwStatement.parse(it) }?.let { Apps.OLDER } ?: UNSIGNED_FIRMWARE
        "key" -> Player.UNKNOWN_KEY
        "board" -> NOT_FOR_PLAYER
        "size" -> DAMAGED
        else -> UNSIGNED_FIRMWARE
    }

    private fun skip(input: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val k = input.skip(left)
            if (k <= 0) {
                if (input.read() < 0) throw IOException("short source")
                left--
            } else {
                left -= k
            }
        }
    }

    fun check(background: Boolean = false) {
        if (context == null || firmware == null) return
        if (updater == false) return imageless()
        if (!checking.compareAndSet(false, true)) {
            if (!background && quiet) {
                replay.set(true)
                set { it.copy(status = "checking") }
                if (!checking.get() && replay.getAndSet(false)) check()
            }
            return
        }
        quiet = background
        if (!background) set { it.copy(status = "checking", info = if (it.note == FwNote.OtherDap || it.send.isNotEmpty()) it.info else "") }
        exec.execute {
            val again = try {
                checkNow(background)
            } finally {
                checking.set(false)
            }
            if ((again || awaiting != null) && updater != false) check(background || !again) else if (again) set { it.copy(status = "") }
            if (replay.getAndSet(false)) {
                if (updater != false) check() else set { it.copy(status = "") }
            }
        }
    }

    private fun checkNow(background: Boolean): Boolean {
        val c = context ?: return false
        val f = firmware ?: return false
        val b = board
        val ver = version
        val sig = updSig
        val v: (FirmwareView) -> FirmwareView = try {
            val r = Checks.request(c, Checks.FIRMWARE) { f.check(b.takeUnless { it == noImage }, ver, prefs(c).getBoolean(PRE, true), sig) }
            if (updater == false) return false
            if (r is Firmware.Check.RateLimited || b == board && ver == version) awaiting?.let { e ->
                awaiting = null
                released(e, r, ver)
            }
            if (background && r is Firmware.Check.RateLimited) return false
            checkedSig = sig
            if (b != board || ver != version) return true
            checked = b
            unsigned = r == Firmware.Check.Unsigned
            when (r) {
                is Firmware.Check.Found -> {
                    release = r.release
                    if (b != null) found(c, b, r.release.tag, r.newer, background)
                    val ready = f.complete(r.release)
                    val signed = ready && f.signature(r.release) != null
                    upd {
                        if (background && it.tag == r.release.tag) {
                            it.copy(status = "", info = if (it.note == FwNote.RateLimited) "" else it.info, size = r.release.asset.size, order = r.order, ready = ready, signed = signed, sigListed = r.release.asset.sigUrl != null)
                        } else {
                            it.copy(status = "", info = when { it.send.isNotEmpty() -> it.info; r.newer == null -> DEV_BUILD; else -> if (it.note == FwNote.OtherDap) it.info else "" }, note = if (it.send.isEmpty() && r.newer == null) FwNote.DevBuild else it.note, tag = r.release.tag, size = r.release.asset.size, order = r.order, ready = ready, signed = signed, sigListed = r.release.asset.sigUrl != null, download = "")
                        }
                    }
                }
                Firmware.Check.Unsigned -> upd { it.copy(status = "", info = line(it, UNSIGNED_RELEASE), note = note(it, FwNote.Unsigned), tag = null) }
                Firmware.Check.NoAsset -> upd { it.copy(status = "", info = line(it, if (b == null) "not connected" else "no release"), tag = null) }
                Firmware.Check.OnlyPre -> upd { it.copy(status = "", info = line(it, "only early releases"), tag = null) }
                Firmware.Check.NoPublic -> upd { it.copy(status = "", info = line(it, "no release"), tag = null) }
                is Firmware.Check.RateLimited -> upd { it.copy(status = "", info = line(it, Checks.RATE_LIMITED), note = note(it, FwNote.RateLimited)) }
            }
        } catch (e: IOException) {
            if (b == board && ver == version) awaiting?.let { a ->
                awaiting = null
                forget(a)
            }
            Log.w(Remote.TAG, "firmware check: $e ${(e as? FirmwareRefused)?.step.orEmpty()}")
            if (updater == false) return false
            if (background) upd { it } else if (full(e)) upd { it.copy(status = "", info = line(it, PHONE_FULL)) } else upd { it.copy(status = Firmware.failure(e)) }
        }
        set(v)
        return sig != updSig
    }

    fun download() {
        val rel = release ?: return
        if (view.downloading) return
        val r = HttpRun()
        run = r
        val at = percent(firmware?.downloaded(rel) ?: 0, rel.asset.size)
        set { it.copy(downloading = true, download = at, info = line(it, "")) }
        exec.execute {
            val f = firmware ?: return@execute
            val v: (FirmwareView) -> FirmwareView = try {
                f.downloadSigned(rel, r) { have, size ->
                    val t = percent(have, size)
                    if (current(rel) && t != view.download) set { it.copy(download = t) }
                }
                val signed = f.signature(rel) != null
                upd { it.copy(downloading = false, ready = true, signed = signed, download = "") }
            } catch (e: FirmwareRefused) {
                val ready = f.complete(rel)
                upd { it.copy(downloading = false, download = "", ready = ready, signed = false, info = line(it, e.message ?: ""), note = if (e.step == Firmware.SIG_STEP) note(it, FwNote.BadSig) else it.note) }
            } catch (e: IOException) {
                Log.w(Remote.TAG, "firmware download: $e")
                val why = PHONE_FULL.takeIf { full(e) }
                if (r.cancelled) {
                    if (current(rel)) f.clear(rel)
                    upd { it.copy(downloading = false, download = "", ready = false, signed = false) }
                } else if (f.complete(rel)) {
                    upd { it.copy(downloading = false, ready = true, signed = false, download = "paused 100%", info = why ?: it.info) }
                } else {
                    val left = percent(f.downloaded(rel), rel.asset.size)
                    upd { it.copy(downloading = false, download = "paused $left", info = why ?: it.info) }
                }
            }
            if (run === r) run = null
            if (current(rel)) set(v)
        }
    }

    private fun current(rel: Release) = release.let { it === rel || (it != null && it.tag == rel.tag && it.asset.name == rel.asset.name && it.asset.size == rel.asset.size) }

    fun cancel() {
        run?.cancel()
    }

    fun delete() {
        val r = run
        if (r != null) {
            r.cancel()
            return
        }
        val rel = release ?: return
        exec.execute {
            firmware?.clear(rel)
            set { it.copy(ready = false, signed = false, download = "") }
        }
    }

    fun settings(checkDaily: Boolean, prereleases: Boolean) {
        val c = context ?: return
        val was = view
        val e = prefs(c).edit()
        if (checkDaily != was.checkDaily) e.putBoolean(AUTO, checkDaily)
        if (prereleases != was.prereleases) e.putBoolean(PRE, prereleases)
        e.apply()
        set { it.copy(checkDaily = checkDaily, prereleases = prereleases) }
        if (prereleases != was.prereleases) Players.repick()
    }

    private fun meta(c: Context, uri: Uri): Pair<String, Long> = try {
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) (it.getString(0) ?: "") to (if (it.isNull(1)) -1L else it.getLong(1)) else null
        }
    } catch (e: RuntimeException) {
        null
    } ?: ((uri.lastPathSegment?.substringAfterLast('/') ?: "") to -1L)

    private fun statement(c: Context, uri: Uri): ByteArray? {
        val head = try {
            c.contentResolver.openInputStream(uri)?.use { input ->
                val b = ByteArray(FwStatement.MAX + 1)
                var n = 0
                while (n < b.size) {
                    val k = input.read(b, n, b.size - n)
                    if (k < 0) break
                    n += k
                }
                b.copyOf(n)
            }
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        } ?: return null
        val magic = FwStatement.MAGIC.toByteArray(Charsets.ISO_8859_1)
        return head.takeIf { it.size <= FwStatement.MAX && it.size >= magic.size && it.copyOf(magic.size).contentEquals(magic) }
    }

    fun read(uris: List<Uri>, done: (PickedFile) -> Unit) {
        val c = context ?: return
        exec.execute {
            val sigs = ArrayList<ByteArray>()
            val images = ArrayList<Uri>()
            for (uri in uris) statement(c, uri)?.let { sigs += it } ?: images.add(uri)
            if (images.size != 1 || sigs.size > 1) {
                set { it.copy(info = if (images.isEmpty()) PICK_NO_IMAGE else TOO_MANY_FILES) }
                return@execute
            }
            val uri = images.single()
            val (name, size) = meta(c, uri)
            try {
                c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Log.w(Remote.TAG, "firmware pick: $e")
            }
            pickedUri = uri
            val sig = sigs.singleOrNull()
            val st = sig?.let { FwStatement.parse(it) }
            val match = st != null && st.board == board && st.size == size && size <= 0xFFFFFFFFL
            val why = when {
                st == null || match -> null
                st.board != board -> NOT_FOR_PLAYER
                else -> DAMAGED
            }
            pickedSig = sig
            set { it.copy(pickedName = name, pickedSize = size, info = line(it, "")) }
            val p = PickedFile(name, size, board, match, sig != null && !match, why)
            main.post { done(p) }
        }
    }

    private fun line(v: FirmwareView, text: String) = if (v.send.isNotEmpty()) v.info else text

    private fun note(v: FirmwareView, n: FwNote) = if (v.send.isNotEmpty()) v.note else n

    private fun full(e: Throwable) = generateSequence(e) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC }

    internal fun percent(have: Long, size: Long) = "${if (size > 0) (have * 100 / size).coerceIn(0, 100) else 0}%"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
