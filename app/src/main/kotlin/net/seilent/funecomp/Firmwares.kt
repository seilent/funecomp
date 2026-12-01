package net.seilent.funecomp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.link.UpdPush
import net.seilent.funecomp.proto.FwStatement
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.push.Firmware
import net.seilent.funecomp.push.FirmwareRefused
import net.seilent.funecomp.push.Release
import net.seilent.funecomp.push.Sums
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.ui.FirmwareView
import net.seilent.funecomp.ui.PICK_ONE
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickedFile
import net.seilent.funecomp.ui.UNSIGNED_FIRMWARE
import net.seilent.funecomp.ui.UNSIGNED_RELEASE
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.UrlHttp
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

object Firmwares {
    private const val PREFS = "firmware"
    private const val DAILY = "checkDaily"
    private const val PRE = "prereleases"
    private const val LAST = "lastCheck"
    private const val DAY_MS = 24L * 3600 * 1000
    private const val DAP_MIN = 50
    private const val PHONE_MIN = 20
    private const val WAKE = "firmware"
    private const val WAKE_MS = 60_000L
    internal const val BUSY_RETRY_MS = 5_000L
    private const val WRITE_ERROR = "write error"
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "firmware").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var firmware: Firmware? = null
    private var release: Release? = null
    private var run: HttpRun? = null
    private var board: String? = null
    private var version: String? = null
    @Volatile private var updSig = false
    @Volatile private var updater: Boolean? = null
    @Volatile private var checkedSig: Boolean? = null
    @Volatile private var unsigned = false
    private val sendExec = Executors.newSingleThreadExecutor { Thread(it, "firmware-send").apply { isDaemon = true } }
    private val retry = Executors.newSingleThreadScheduledExecutor { Thread(it, "firmware-retry").apply { isDaemon = true } }
    @Volatile private var pending: Source? = null
    private var retryNext: ScheduledFuture<*>? = null
    private var pickedUri: Uri? = null
    private var pickedSig: ByteArray? = null
    @Volatile private var stopSend = false
    private var stops = 0
    @Volatile private var busy = false
    @Volatile private var cardWait: Int? = null
    @Volatile var sending = false
        private set

    internal class Source(val name: String, val size: Long, val sig: ByteArray?, val open: (Long) -> InputStream) {
        var sums: Sums? = null
    }

    var view by mutableStateOf(FirmwareView())
        private set

    private fun set(f: (FirmwareView) -> FirmwareView) = synchronized(this) { view = f(view) }

    private fun upd(f: (FirmwareView) -> FirmwareView) = f

    fun init(c: Context, http: Http = UrlHttp(timeoutMs = 30_000)) {
        val app = c.applicationContext
        if (context === app) return
        context = app
        val v = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
        firmware = Firmware(File(app.filesDir, "firmware"), http, v)
        view = FirmwareView(checkDaily = prefs(app).getBoolean(DAILY, false), prereleases = prefs(app).getBoolean(PRE, true))
    }

    fun hello(board: String?, version: String?, updSig: Boolean = false, updater: Boolean = true) {
        this.board = board
        this.version = version
        this.updSig = updSig
        this.updater = updater
        cardWait = null
        val c = context ?: return
        if (!updater) return
        val p = prefs(c)
        if (checkedSig.let { it != null && it != updSig }) check()
        else if (p.getBoolean(DAILY, false) && System.currentTimeMillis() - p.getLong(LAST, 0) >= DAY_MS) check()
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
        val c = context ?: return
        if (updater == false) return
        val p = prefs(c)
        if (Remote.phase == Phase.LIVE && p.getBoolean(DAILY, false) && System.currentTimeMillis() - p.getLong(LAST, 0) >= DAY_MS) check()
        if (pending == null || sending || stopSend || Remote.device.playback.state.battery == null) return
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
            sendExec.execute {
                val f = fw.file(rel).takeIf { it.isFile } ?: return@execute
                val src = Source(f.name, f.length(), fw.signature(rel)) { off -> f.inputStream().also { skip(it, off) } }.apply { sums = fw.sums(rel) }
                main.post { if (stops == asked) send(src) }
            }
        }
    }

    internal fun send(f: File, sig: ByteArray?) = send(Source(f.name, f.length(), sig) { off -> f.inputStream().also { skip(it, off) } })

    internal fun send(src: Source) {
        if (sending || pending != null) return
        pending = src
        stopSend = false
        start(src)
    }

    fun stopSend() {
        stopSend = true
        stops++
        pending = null
        if (!sending) set { it.copy(send = "", info = "") }
    }

    private fun refusal(): String? {
        val c = context ?: return "not connected"
        val d = Remote.device
        if (Remote.phase != Phase.LIVE) return "not connected"
        if (Remote.apps.bulk) return Apps.SENDING
        if (!d.has("update")) return "device has no updater"
        val st = d.playback.state
        if (st.output != null && st.output != Enums.Output.wired && !PushGate.receiver(d)) return "dap on bluetooth output"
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
        if (sending || stopSend) return
        refusal()?.let { why ->
            if (pending === src) set { it.copy(info = why, send = paused(it.send.ifEmpty { "firmware 0%" })) }
            return
        }
        Remote.scanCancel?.invoke()
        sending = true
        set { it.copy(send = if (src.sums == null) running(it.send) else it.send.ifEmpty { "firmware 0%" }, info = "") }
        sendExec.execute {
            try {
                val v = try {
                    transfer(src)
                } catch (e: Exception) {
                    Log.w(Remote.TAG, "firmware send: $e")
                    if (pending === src) pending = null
                    upd { it.copy(send = "", info = "send failed") }
                }
                set(v)
            } finally {
                sending = false
                Remote.dropWake(WAKE)
            }
            Remote.sourcesChanged()
            val next = pending
            if (next != null && !stopSend && cardWait == null) retryIn(if (next === src && busy) BUSY_RETRY_MS else Proto.pushGateMs.toLong())
        }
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
        stopSend = false
        updSig = false
        updater = null
        checkedSig = null
        unsigned = false
        view = FirmwareView()
    }

    private fun open() = PushGate.open(Remote.device, SystemClock.elapsedRealtime()) || PushGate.receiver(Remote.device)

    private fun paused(send: String) = "paused ${send.removePrefix("paused ").removePrefix("firmware ")}"

    private fun running(send: String) = "firmware ${send.removePrefix("paused ").removePrefix("firmware ").ifEmpty { "0%" }}"

    private fun cardRefused() {
        cardWait = Remote.device.card.takeIf { !it.seen }?.epoch
    }

    private fun transfer(src: Source): (FirmwareView) -> FirmwareView {
        busy = false
        cardWait = null
        val s = Remote.session() ?: return upd { it.copy(send = paused(it.send), info = "not connected") }
        val sum = src.sums ?: src.open(0).use { Firmware.sums(it) }.also { src.sums = it }
        val b = board ?: return upd { it.copy(send = paused(it.send), info = "not connected") }
        if (!signedOk(src, sum, b)) {
            Log.i(Remote.TAG, "firmware send ${src.name} -> unsigned")
            if (pending === src) pending = null
            return upd { it.copy(send = "", info = UNSIGNED_FIRMWARE) }
        }
        val r = UpdPush(s, b, src.size, sum.md5, src.sig, src.open, gate = {
            !stopSend && Remote.phase == Phase.LIVE && refusal() == null && open()
        }) { at ->
            Remote.holdWake(WAKE, WAKE_MS)
            val t = "firmware ${if (src.size > 0) at * 100 / src.size else 0}%"
            if (t != view.send) set { it.copy(send = t) }
        }.run()
        Log.i(Remote.TAG, "firmware send ${src.name} -> ${r.javaClass.simpleName.lowercase()}${(r as? UpdPush.Outcome.Failed)?.error?.let { " ${it.code} ${it.text}" }.orEmpty()}")
        if (r !is UpdPush.Outcome.Done && stopSend) {
            if (pending === src) pending = null
            return upd { it.copy(send = "", info = "") }
        }
        return when (r) {
            is UpdPush.Outcome.Done -> {
                if (pending === src) pending = null
                upd { it.copy(send = "", info = "ready on the dap") }
            }
            is UpdPush.Outcome.Paused -> {
                val why = refusal() ?: if (!open()) "waiting for playback to settle" else ""
                upd { it.copy(send = paused(it.send), info = why) }
            }
            is UpdPush.Outcome.Aborted -> if (r.abort.code == Enums.AbortCode.busy || r.abort.code == Enums.AbortCode.noCard) {
                if (r.abort.code == Enums.AbortCode.noCard) cardRefused() else busy = true
                val why = if (r.abort.code == Enums.AbortCode.noCard) CardView.REFUSED else "dap busy"
                upd { it.copy(send = paused(it.send), info = why) }
            } else {
                if (pending === src) pending = null
                upd { it.copy(send = "", info = if (r.abort.code == Enums.AbortCode.writeError) WRITE_ERROR else "send aborted") }
            }
            is UpdPush.Outcome.Failed -> if (r.error?.code == Err.busy || r.error?.code == Err.noCard) {
                if (r.error?.code == Err.noCard) cardRefused() else busy = true
                val why = if (r.error?.code == Err.noCard) CardView.REFUSED else "dap busy"
                upd { it.copy(send = paused(it.send), info = why) }
            } else {
                if (pending === src) pending = null
                val why = if (r.error?.code == Err.badSignature) sigLine(r.error?.text, src) else r.error?.text?.takeIf { it.startsWith("remove ") || r.error?.code == Err.readOnly } ?: "send failed"
                upd { it.copy(send = "", info = why) }
            }
        }
    }

    private fun signedOk(src: Source, sums: Sums, board: String): Boolean {
        val sig = src.sig ?: return !Remote.device.has("updSig")
        val st = FwStatement.parse(sig) ?: return false
        return st.board == board && st.size == src.size && src.size <= 0xFFFFFFFFL && st.sha256 == sums.sha256
    }

    private fun sigLine(text: String?, src: Source) = when (text) {
        "older" -> src.sig?.let { FwStatement.parse(it) }?.let { "older ${it.version}" } ?: UNSIGNED_FIRMWARE
        "key" -> "unknown signing key"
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

    fun check(): Unit = exec.execute {
        val c = context ?: return@execute
        val f = firmware ?: return@execute
        val b = board
        val sig = updSig
        set { it.copy(status = "checking", info = "") }
        val v: (FirmwareView) -> FirmwareView = try {
            prefs(c).edit().putLong(LAST, System.currentTimeMillis()).apply()
            val r = f.check(b, version, prefs(c).getBoolean(PRE, true), sig)
            checkedSig = sig
            if (sig != updSig && updater != false) check()
            unsigned = r == Firmware.Check.Unsigned
            when (r) {
                is Firmware.Check.Found -> {
                    release = r.release
                    val ready = f.complete(r.release)
                    val signed = ready && f.signature(r.release) != null
                    upd { it.copy(status = "", info = if (r.newer == null) "device runs a dev build" else "", tag = r.release.tag, size = r.release.asset.size, newer = r.newer, ready = ready, signed = signed, sigListed = r.release.asset.sigUrl != null, download = "") }
                }
                Firmware.Check.Unsigned -> upd { it.copy(status = "", info = UNSIGNED_RELEASE, tag = null) }
                Firmware.Check.NoAsset -> upd { it.copy(status = "", info = if (b == null) "not connected" else "no release for $b", tag = null) }
                Firmware.Check.OnlyPre -> upd { it.copy(status = "", info = "only prereleases", tag = null) }
                Firmware.Check.NoPublic -> upd { it.copy(status = "", info = "no public releases", tag = null) }
                Firmware.Check.RateLimited -> upd { it.copy(status = "", info = "rate limited, try later") }
            }
        } catch (e: IOException) {
            Log.w(Remote.TAG, "firmware check: $e")
            upd { it.copy(status = "offline") }
        }
        set(v)
    }

    fun download() {
        val rel = release ?: return
        if (view.downloading) return
        val r = HttpRun()
        run = r
        val at = percent(firmware?.downloaded(rel) ?: 0, rel.asset.size)
        set { it.copy(downloading = true, download = at, info = "") }
        exec.execute {
            val f = firmware ?: return@execute
            val v: (FirmwareView) -> FirmwareView = try {
                r.on {
                    f.downloadSigned(rel) { have, size ->
                        val t = percent(have, size)
                        if (t != view.download) set { it.copy(download = t) }
                    }
                }
                val signed = f.signature(rel) != null
                upd { it.copy(downloading = false, ready = true, signed = signed, download = "") }
            } catch (e: FirmwareRefused) {
                val ready = f.complete(rel)
                upd { it.copy(downloading = false, download = "", ready = ready, signed = false, info = e.message ?: "") }
            } catch (e: IOException) {
                Log.w(Remote.TAG, "firmware download: $e")
                if (r.cancelled) {
                    f.clear(rel)
                    upd { it.copy(downloading = false, download = "", ready = false, signed = false) }
                } else if (f.complete(rel)) {
                    upd { it.copy(downloading = false, ready = true, signed = false, download = "paused 100%") }
                } else {
                    val left = percent(f.downloaded(rel), rel.asset.size)
                    upd { it.copy(downloading = false, download = "paused $left") }
                }
            }
            if (run === r) run = null
            set(v)
        }
    }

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
        prefs(c).edit().putBoolean(DAILY, checkDaily).putBoolean(PRE, prereleases).apply()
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
            pickedSig = sig
            set { it.copy(pickedName = name, pickedSize = size, info = "") }
            val p = PickedFile(name, size, board, match, sig != null && !match)
            main.post { done(p) }
        }
    }

    internal fun percent(have: Long, size: Long) = "${if (size > 0) (have * 100 / size).coerceIn(0, 100) else 0}%"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
