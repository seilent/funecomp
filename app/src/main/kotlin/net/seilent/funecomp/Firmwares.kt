package net.seilent.funecomp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.UpdPush
import net.seilent.funecomp.proto.FwStatement
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.push.Firmware
import net.seilent.funecomp.push.FirmwareRefused
import net.seilent.funecomp.push.Release
import net.seilent.funecomp.push.Releases
import net.seilent.funecomp.push.Sums
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.ui.CARD_FULL
import net.seilent.funecomp.ui.FirmwareView
import net.seilent.funecomp.ui.MB_STEP
import net.seilent.funecomp.ui.PATH
import net.seilent.funecomp.ui.PICK_ONE
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickedFile
import net.seilent.funecomp.ui.SendKind
import net.seilent.funecomp.ui.SendState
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
    private const val DAILY = "checkDaily"
    private const val PRE = "prereleases"
    private const val NOTIFIED = "firmwareNotified."
    private const val DAP_MIN = 50
    private const val PHONE_MIN = 20
    private const val WAKE = "firmware"
    private const val WAKE_MS = 60_000L
    internal const val BUSY_RETRY_MS = 5_000L
    private const val WRITE_ERROR = "write error"
    private const val READY = "ready on the dap"
    private const val DEV_BUILD = "device runs a dev build"
    private const val STOPPED = "send stopped"
    private const val OTHER_LINKED = "another dap linked"
    private const val OTHER_DAP = "$STOPPED, $OTHER_LINKED"
    private const val NOT_FOR_PLAYER = "not for this player"
    private const val NO_MATCH = "the file does not match its signature"
    private const val DAMAGED = "damaged in transfer, send again"
    private const val DAP_REFUSED = "dap refused"
    private const val SEND_AGAIN = "send again"
    private const val SEND_FAILED = "send failed"
    private const val PHONE_FULL = "phone storage full"
    private const val RESERVE = 64L shl 20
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
    @Volatile private var checkedSig: Boolean? = null
    @Volatile private var unsigned = false
    private val sendExec = Executors.newSingleThreadExecutor { Thread(it, "firmware-send").apply { isDaemon = true } }
    private val retry = Executors.newSingleThreadScheduledExecutor { Thread(it, "firmware-retry").apply { isDaemon = true } }
    @Volatile private var pending: Source? = null
    @Volatile private var current: Source? = null
    private var retryNext: ScheduledFuture<*>? = null
    private var pickedUri: Uri? = null
    private var pickedSig: ByteArray? = null
    private var stops = 0
    @Volatile private var busy = false
    @Volatile private var cardWait: Int? = null
    @Volatile var sending = false
        private set
    @Volatile var onToast: ((String, String) -> Unit)? = null
    @Volatile var onNotice: (() -> Unit)? = null
    @Volatile private var result: String? = null
    @Volatile private var noticed: String? = null

    internal class Source(val name: String, val size: Long, val sig: ByteArray?, val open: (Long) -> InputStream) {
        var sums: Sums? = null
        @Volatile var unit: String? = null
        @Volatile var gone = false
        @Volatile var stopped = false
        @Volatile var done = false
        @Volatile var at = 0L
        @Volatile var begun = false
    }

    var view by mutableStateOf(FirmwareView())
        private set

    private fun set(f: (FirmwareView) -> FirmwareView) {
        synchronized(this) { view = f(view) }
        notice()
    }

    fun clause(live: Boolean): String? {
        val v = view
        if (v.send.isEmpty()) return result
        val word = v.kind.word
        return if (sendState(v) == SendState.Paused) "$word paused ${sendPercent(v)}%" + (if (live && v.info.isNotEmpty()) ", ${v.info}" else "") else "$word ${sendPercent(v)}%"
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
        view = FirmwareView(checkDaily = prefs(app).getBoolean(DAILY, true), prereleases = prefs(app).getBoolean(PRE, true))
    }

    fun hello(board: String?, version: String?, updSig: Boolean = false, updater: Boolean = true, unit: String? = null) {
        val moved = this.version != null && version != this.version
        this.board = board
        this.version = version
        this.updSig = updSig
        this.updater = updater
        seen(board, version)
        cardWait = null
        val swapped = linked != null && unit != linked
        linked = unit
        pending?.let { p ->
            if (p.unit == null) p.unit = unit
            else if (p.unit != unit) {
                p.gone = true
                pending = null
                set { it.copy(send = "", info = OTHER_DAP) }
                onToast?.invoke(STOPPED, OTHER_LINKED)
            }
        }
        if (swapped) set { if (it.info == READY || it.info == CARD_FULL) it.copy(info = "") else it }
        if (checked.let { it != null && it != board }) {
            main.post { other() }
            return
        }
        if (moved) versioned(version)
        if (!updater) return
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
        if (newer != true || !background || view.send.isNotEmpty() || Checks.noticed(c, NOTIFIED + board) == tag) return
        if (UpdateNotice.firmware(c, board, tag)) Checks.notified(c, NOTIFIED + board, tag)
    }

    fun due() {
        val c = context ?: return
        if (updater != true || !Remote.device.has("update") || checking.get() || view.downloading || checked.let { it != null && it != board } || !prefs(c).getBoolean(DAILY, true)) return
        if (Checks.take(c, Checks.FIRMWARE)) check(background = true)
    }

    private fun other() {
        if (checked.let { it == null || it == board }) return
        release = null
        checked = null
        run?.cancel()
        run = null
        set { it.copy(tag = null, size = 0, newer = null, downloading = false, download = "", ready = false, signed = false, sigListed = false, info = if (it.info == OTHER_DAP) it.info else "") }
        if (updater != false) check()
    }

    private fun versioned(version: String?) = set { v ->
        val info = if (v.info == READY || v.info == DEV_BUILD) "" else v.info
        val tag = v.tag ?: return@set v.copy(info = info)
        val n = Releases.newer(tag, version)
        v.copy(newer = n, info = if (n == null && info.isEmpty()) DEV_BUILD else info)
    }

    fun dropped() {
        updater = null
    }

    fun opened() {
        if (updater == false) return
        val v = view
        if (unsigned || v.info == Firmware.BAD_SIG || (v.ready && !v.signed && updSig)) check()
    }

    fun state() {
        if (context == null || updater == false) return
        if (pending == null || sending || Remote.device.playback.state.battery == null) return
        cardWait?.let { if (Remote.device.card.epoch <= it) return }
        cardWait = null
        main.post { pending?.let { start(it) } }
    }

    fun send(picked: Boolean) {
        val c = context ?: return
        if (picked) {
            val uri = pickedUri ?: return
            val size = view.pickedSize.takeIf { it > 0 } ?: return
            send(Source(view.pickedName, size, pickedSig) { off -> (c.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).also { skip(it, off) } })
        } else {
            val fw = firmware ?: return
            val rel = release ?: return
            val asked = stops
            retry.execute {
                val f = fw.file(rel).takeIf { it.isFile } ?: return@execute
                val src = Source(f.name, f.length(), fw.signature(rel)) { off -> f.inputStream().also { skip(it, off) } }.apply { sums = fw.sums(rel) }
                main.post { if (stops == asked) send(src) }
            }
        }
    }

    internal fun send(f: File, sig: ByteArray?) = send(Source(f.name, f.length(), sig) { off -> f.inputStream().also { skip(it, off) } })

    internal fun send(src: Source) {
        if (pending != null) return
        result = null
        src.unit = Remote.linkSpec ?: linked
        pending = src
        start(src)
    }

    fun stopSend() {
        pending?.stopped = true
        current?.stopped = true
        stops++
        pending = null
        set { it.copy(send = "", info = if (current?.let { c -> c.done && !c.gone } == true) READY else "", paused = false) }
    }

    private fun refusal(): String? {
        val c = context ?: return "not connected"
        val d = Remote.device
        if (Remote.phase != Phase.LIVE) return when (Remote.phase) {
            Phase.CONNECTING -> "connecting"
            Phase.DOWN, Phase.STOPPED -> byeText(Remote.bye)
            else -> "not connected"
        }
        if (Remote.apps.bulk) return Apps.SENDING
        if (!d.has("update")) return "device has no updater"
        val st = d.playback.state
        if (PushGate.held(d)) return PushGate.BLUETOOTH
        if (PushGate.card(d)) return CardView.REFUSED
        return lowBattery(c, st)
    }

    fun lowBattery(c: Context, st: State): String? {
        if ((st.battery ?: 0) < DAP_MIN && st.charging != true) return "dap battery under $DAP_MIN%"
        val bm = c.getSystemService(BatteryManager::class.java)
        if (bm != null && bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < PHONE_MIN && !bm.isCharging) return "phone battery under $PHONE_MIN%"
        return null
    }

    private fun start(src: Source) {
        if (src.stopped) return
        if (sending) {
            if (pending === src && current !== src) {
                val why = refusal()
                set { if (it.send.isNotEmpty()) it else (why?.let { w -> it.hold(w) } ?: it.copy(send = "firmware 0%", info = "", paused = false)).of(src) }
            }
            return
        }
        refusal()?.let { why ->
            if (pending === src) set { it.hold(why).of(src) }
            return
        }
        val short = shortfall(src)
        if (short > 0) {
            if (pending === src) set { it.copy(need = mb(short)).hold(CARD_FULL).of(src) }
            return
        }
        Remote.scanCancel?.invoke()
        sending = true
        current = src
        set { it.copy(send = if (src.sums == null) running(it.send) else it.send.ifEmpty { "firmware 0%" }, info = "", paused = false).of(src) }
        sendExec.execute {
            try {
                val v = try {
                    transfer(src)
                } catch (e: Exception) {
                    Log.w(Remote.TAG, "firmware send: $e")
                    if (pending === src) pending = null
                    upd { it.copy(send = "", info = SEND_FAILED) }
                }
                var end: FirmwareView? = null
                set {
                    when {
                        src.gone -> it
                        src.stopped -> if (src.done && it.send.isEmpty()) it.copy(info = READY) else it
                        else -> v(it).also { w ->
                            if (pending !== src && w.send.isEmpty()) {
                                result = owed(w)
                                end = w
                            }
                        }
                    }
                }
                end?.let { ended(it) }
            } finally {
                current = null
                sending = false
                Remote.dropWake(WAKE)
            }
            Remote.sourcesChanged()
            val next = pending
            if (next != null && cardWait == null) retryIn(if (next === src && busy) BUSY_RETRY_MS else Proto.pushGateMs.toLong())
        }
    }

    private fun FirmwareView.of(src: Source) = copy(kind = SendKind.Image, sent = src.at, total = src.size)

    private fun owed(v: FirmwareView) = if (onToast != null) null else if (v.info == READY) "${v.kind.word} ready" else "${v.kind.word} not sent, ${v.info.ifEmpty { SEND_FAILED }}"

    private fun ended(v: FirmwareView) {
        val word = v.kind.word
        if (v.info == READY) onToast?.invoke("$word ready", PATH) else onToast?.invoke("$word not sent", v.info.ifEmpty { SEND_FAILED })
    }

    private fun retryIn(ms: Long) = synchronized(retry) {
        retryNext?.cancel(false)
        retryNext = retry.schedule({ main.post { pending?.let { start(it) } } }, ms, TimeUnit.MILLISECONDS)
    }

    internal fun idle() {
        exec.submit {}.get()
    }

    internal fun reset() {
        synchronized(retry) { retryNext?.cancel(false) }
        pending = null
        busy = false
        cardWait = null
        updSig = false
        updater = null
        checkedSig = null
        unsigned = false
        view = FirmwareView()
    }

    private fun open() = PushGate.bulk(Remote.device, SystemClock.elapsedRealtime())

    private fun paused(send: String) = "paused ${send.removePrefix("paused ").removePrefix("firmware ")}"

    private fun FirmwareView.hold(why: String) = copy(send = paused(send.ifEmpty { "firmware 0%" }), info = why, paused = true)

    private fun running(send: String) = "firmware ${send.removePrefix("paused ").removePrefix("firmware ").ifEmpty { "0%" }}"

    private fun cardRefused() {
        cardWait = Remote.device.card.takeIf { !it.seen }?.epoch
    }

    private fun transfer(src: Source): (FirmwareView) -> FirmwareView {
        busy = false
        cardWait = null
        val s = Remote.session() ?: return upd { it.hold(refusal() ?: "not connected") }
        val sum = src.sums ?: src.open(0).use { Firmware.sums(it) }.also { src.sums = it }
        val b = board ?: return upd { it.hold(refusal() ?: "not connected") }
        sigRefusal(src, sum, b)?.let { why ->
            Log.i(Remote.TAG, "firmware send ${src.name} -> $why")
            if (pending === src) pending = null
            return upd { it.copy(send = "", info = why) }
        }
        val r = UpdPush(s, b, src.size, sum.md5, src.sig, src.open, gate = {
            !src.stopped && Remote.phase == Phase.LIVE && refusal() == null && open()
        }, stopped = { src.stopped }) { at ->
            src.at = at
            src.begun = true
            Remote.holdWake(WAKE, WAKE_MS)
            val t = "firmware ${if (src.size > 0) (at * 100 / src.size).coerceAtMost(99) else 0}%"
            if (t != view.send || at / MB_STEP != view.sent / MB_STEP || at >= src.size) set { if (src.gone || src.stopped) it else it.copy(send = t, sent = at, paused = false) }
        }.run()
        Log.i(Remote.TAG, "firmware send ${src.name} -> ${r.javaClass.simpleName.lowercase()}${(r as? UpdPush.Outcome.Failed)?.error?.let { " ${it.code} ${it.text}" }.orEmpty()}")
        src.done = r is UpdPush.Outcome.Done
        if (src.stopped) return upd { it }
        return when (r) {
            is UpdPush.Outcome.Done -> {
                if (pending === src) pending = null
                upd { it.copy(send = "", info = READY) }
            }
            is UpdPush.Outcome.Paused -> upd { it.hold(pauseWhy(s)) }
            is UpdPush.Outcome.Aborted -> if (r.abort.code == Enums.AbortCode.busy || r.abort.code == Enums.AbortCode.noCard) {
                if (r.abort.code == Enums.AbortCode.noCard) cardRefused() else busy = true
                val why = if (r.abort.code == Enums.AbortCode.noCard) CardView.REFUSED else "dap busy"
                upd { it.hold(why) }
            } else {
                if (pending === src) pending = null
                val why = when (r.abort.code) {
                    Enums.AbortCode.writeError -> WRITE_ERROR
                    Enums.AbortCode.noSpace -> CARD_FULL
                    Enums.AbortCode.offsetMismatch -> SEND_AGAIN
                    else -> "send aborted"
                }
                upd { it.copy(send = "", info = why, need = if (why == CARD_FULL) mb(shortfall(src, r.abort.offset)) else 0) }
            }
            is UpdPush.Outcome.Failed -> if (r.error?.code == Err.busy || r.error?.code == Err.noCard) {
                if (r.error?.code == Err.noCard) cardRefused() else busy = true
                val why = if (r.error?.code == Err.noCard) CardView.REFUSED else "dap busy"
                upd { it.hold(why) }
            } else {
                if (pending === src) pending = null
                val why = if (r.error?.code == Err.badSignature) sigLine(r.error?.text, src) else unitText(r.error?.code, r.error?.text)
                upd { it.copy(send = "", info = why, need = if (why == CARD_FULL) mb(shortfall(src)) else 0) }
            }
        }
    }

    private fun pauseWhy(s: Session) = refusal() ?: when {
        s.closedReason != null -> byeText(Remote.bye)
        !open() -> PushGate.SETTLE
        else -> Apps.NO_ANSWER
    }

    private fun shortfall(src: Source, held: Long = src.at): Long {
        if (!src.begun) return 0
        val free = Remote.device.playback.state.cardFreeMiB ?: return 0
        return src.size - held + RESERVE - (free shl 20)
    }

    private fun mb(bytes: Long) = if (bytes > 0) (bytes + 999_999) / 1_000_000 else 0

    private fun unitText(code: Int?, text: String?) = when {
        code == Err.noSpace || text == "no space" -> CARD_FULL
        text == "md5" -> DAMAGED
        text == "refused" -> DAP_REFUSED
        else -> text?.takeIf { it.isNotEmpty() }?.map { if (it.isISOControl()) ' ' else it }?.joinToString("") ?: SEND_FAILED
    }

    private fun sigRefusal(src: Source, sums: Sums, board: String): String? {
        val sig = src.sig ?: return UNSIGNED_FIRMWARE.takeIf { Remote.device.has("updSig") }
        val st = FwStatement.parse(sig) ?: return UNSIGNED_FIRMWARE
        return when {
            st.board != board -> NOT_FOR_PLAYER
            st.size != src.size || src.size > 0xFFFFFFFFL || st.sha256 != sums.sha256 -> NO_MATCH
            else -> null
        }
    }

    private fun sigLine(text: String?, src: Source) = when (text) {
        "older" -> src.sig?.let { FwStatement.parse(it) }?.let { "older ${it.version}" } ?: UNSIGNED_FIRMWARE
        "key" -> "unknown signing key"
        "board" -> NOT_FOR_PLAYER
        "size" -> NO_MATCH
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
        if (!checking.compareAndSet(false, true)) {
            if (!background && quiet) {
                replay.set(true)
                set { it.copy(status = "checking") }
                if (!checking.get() && replay.getAndSet(false)) check()
            }
            return
        }
        quiet = background
        if (!background) set { it.copy(status = "checking", info = if (it.info == OTHER_DAP || it.send.isNotEmpty()) it.info else "") }
        exec.execute {
            val again = try {
                checkNow(background)
            } finally {
                checking.set(false)
            }
            if (again && updater != false) check(background) else if (again) set { it.copy(status = "") }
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
            val r = Checks.request(c, Checks.FIRMWARE) { f.check(b, ver, prefs(c).getBoolean(PRE, true), sig) }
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
                            it.copy(status = "", info = if (it.info == Checks.RATE_LIMITED) "" else it.info, size = r.release.asset.size, newer = r.newer, ready = ready, signed = signed, sigListed = r.release.asset.sigUrl != null)
                        } else {
                            it.copy(status = "", info = when { it.send.isNotEmpty() -> it.info; r.newer == null -> DEV_BUILD; else -> it.info.takeIf { i -> i == OTHER_DAP }.orEmpty() }, tag = r.release.tag, size = r.release.asset.size, newer = r.newer, ready = ready, signed = signed, sigListed = r.release.asset.sigUrl != null, download = "")
                        }
                    }
                }
                Firmware.Check.Unsigned -> upd { it.copy(status = "", info = line(it, UNSIGNED_RELEASE), tag = null) }
                Firmware.Check.NoAsset -> upd { it.copy(status = "", info = line(it, if (b == null) "not connected" else "no release for $b"), tag = null) }
                Firmware.Check.OnlyPre -> upd { it.copy(status = "", info = line(it, "only prereleases"), tag = null) }
                Firmware.Check.NoPublic -> upd { it.copy(status = "", info = line(it, "no public releases"), tag = null) }
                is Firmware.Check.RateLimited -> upd { it.copy(status = "", info = line(it, Checks.RATE_LIMITED)) }
            }
        } catch (e: IOException) {
            Log.w(Remote.TAG, "firmware check: $e")
            if (background) upd { it } else if (full(e)) upd { it.copy(status = "", info = line(it, PHONE_FULL)) } else upd { it.copy(status = "offline") }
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
                r.on {
                    f.downloadSigned(rel) { have, size ->
                        val t = percent(have, size)
                        if (current(rel) && t != view.download) set { it.copy(download = t) }
                    }
                }
                val signed = f.signature(rel) != null
                upd { it.copy(downloading = false, ready = true, signed = signed, download = "") }
            } catch (e: FirmwareRefused) {
                val ready = f.complete(rel)
                upd { it.copy(downloading = false, download = "", ready = ready, signed = false, info = line(it, e.message ?: "")) }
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
        if (checkDaily != was.checkDaily) e.putBoolean(DAILY, checkDaily)
        if (prereleases != was.prereleases) e.putBoolean(PRE, prereleases)
        e.apply()
        set { it.copy(checkDaily = checkDaily, prereleases = prereleases) }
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
                set { it.copy(info = PICK_ONE) }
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
                else -> NO_MATCH
            }
            pickedSig = sig
            set { it.copy(pickedName = name, pickedSize = size, info = line(it, "")) }
            val p = PickedFile(name, size, board, match, sig != null && !match, why)
            main.post { done(p) }
        }
    }

    private fun line(v: FirmwareView, text: String) = if (v.send.isNotEmpty()) v.info else text

    private fun full(e: Throwable) = generateSequence(e) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC }

    internal fun percent(have: Long, size: Long) = "${if (size > 0) (have * 100 / size).coerceIn(0, 100) else 0}%"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
