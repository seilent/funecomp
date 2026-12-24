package net.seilent.funecomp

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import net.seilent.funecomp.push.Firmware
import net.seilent.funecomp.push.FirmwareRefused
import net.seilent.funecomp.push.Player
import net.seilent.funecomp.push.Release
import net.seilent.funecomp.push.Releases
import net.seilent.funecomp.ui.MB_STEP
import net.seilent.funecomp.ui.UPDATE_NOT_INSTALLED
import net.seilent.funecomp.ui.UpdateNote
import net.seilent.funecomp.ui.UpdateView
import net.seilent.funecomp.ui.updateClause
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.UrlHttp
import net.seilent.funekit.gen.Tok
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class UpdateStatus : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updates.status(intent)
}

object Updates {
    private const val NOTIFIED = "updateNotified"
    private const val DIR = "update"
    private const val APK = "funecomp.apk"
    private const val REQUEST = 1
    const val ACTION_STATUS = "net.seilent.funecomp.UPDATE_STATUS"
    const val ALLOW = "install not allowed"
    private const val DOWNLOAD_FAILED = "download failed"
    private const val INSTALL_FAILED = "install failed"
    private const val INSTALL_CANCELLED = "install cancelled"
    private const val NOTICE_MS = 1000L
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "update").apply { isDaemon = true } }
    private var context: Context? = null
    private var installed = ""
    @Volatile private var feed: Firmware? = null
    @Volatile private var release: Release? = null
    private var run: HttpRun? = null
    @Volatile private var session = -1
    private var confirm: Intent? = null
    private var asked = false
    var front: ((Intent) -> Unit)? = null
    @Volatile private var onToast: ((String, String) -> Unit)? = null
    @Volatile private var result: String? = null
    @Volatile private var noticed: String? = null
    private var postedAt = 0L

    var view by mutableStateOf(UpdateView())
        private set

    private fun set(f: (UpdateView) -> UpdateView) {
        synchronized(this) { view = f(view).let { if (it.info != view.info && it.note == view.note) it.copy(note = null) else it } }
        repost()
    }

    private fun clause(): String? = updateClause(view) ?: result

    private fun repost() {
        val c = context ?: return
        synchronized(this) {
            val n = if (onToast == null) clause() else null
            if (n == noticed) return
            val now = SystemClock.elapsedRealtime()
            if (n != null && noticed != null && view.downloading && now - postedAt < NOTICE_MS) return
            val was = noticed
            noticed = n
            val tag = view.tag
            if (n != null && tag != null) {
                postedAt = now
                UpdateNotice.progress(c, tag, n)
            } else if (was != null) {
                UpdateNotice.clear(c)
            }
        }
    }

    fun shown(toast: (String, String) -> Unit) {
        synchronized(this) {
            onToast = toast
            result = null
        }
        repost()
    }

    fun left() {
        synchronized(this) { onToast = null }
        repost()
    }

    private fun end(why: String) {
        val toast = synchronized(this) {
            onToast.also { t -> if (why.isNotEmpty()) result = if (t == null) "$UPDATE_NOT_INSTALLED, $why" else null }
        }
        set { it.copy(downloading = false, download = "", got = 0, verifying = false, installing = false, info = why) }
        if (why.isNotEmpty()) toast?.invoke(UPDATE_NOT_INSTALLED, why)
    }

    fun init(c: Context, http: Http? = null, installed: String = BuildConfig.VERSION_NAME) {
        val app = c.applicationContext
        if (context === app && http == null) return
        context = app
        this.installed = installed
        feed = Firmware(File(app.cacheDir, DIR), http ?: UrlHttp(timeoutMs = 30_000), installed, Firmware.APP_URL)
        release = null
        run = null
        session = -1
        confirm = null
        asked = false
        result = null
        noticed = null
        view = UpdateView(installed = installed)
        exec.execute {
            UpdateNotice.clearProgress(app)
            val tag = Checks.noticed(app, NOTIFIED) ?: return@execute
            if (Releases.newer(tag, Releases.appVersion(installed)) == false) UpdateNotice.clear(app)
        }
    }

    internal fun idle() {
        exec.submit {}.get()
    }

    fun due() {
        val c = context ?: return
        val f = feed ?: return
        exec.execute {
            if (f !== feed || view.busy || !Checks.take(c, Checks.APP)) return@execute
            check(c, f, background = true)
        }
    }

    fun check() {
        val c = context ?: return
        val f = feed ?: return
        exec.execute { if (f === feed && !view.busy) check(c, f, background = false) }
    }

    private fun check(c: Context, f: Firmware, background: Boolean) {
        if (f !== feed) return
        if (!background) set { it.copy(status = "checking", info = "") }
        var why = ""
        val r = try {
            Checks.request(c, Checks.APP) { f.app(installed) }
        } catch (e: Exception) {
            Log.w(Remote.TAG, "update check: $e ${(e as? FirmwareRefused)?.step.orEmpty()}")
            why = Firmware.failure(e)
            null
        }
        if (f !== feed) return
        val failed = r == null || r is Firmware.Check.RateLimited
        if (r is Firmware.Check.Found) {
            release = r.release
            if (r.newer != true) UpdateNotice.clear(c) else if (background) notice(c, r.release.tag)
        } else if (!failed) {
            release = null
        }
        if (failed && background) return
        set {
            when (r) {
                null -> it.copy(status = why)
                is Firmware.Check.Found -> it.copy(status = "", info = if (it.note == UpdateNote.RateLimited) "" else it.info, tag = r.release.tag, size = r.release.asset.size, newer = r.newer)
                is Firmware.Check.RateLimited -> it.copy(status = "", info = Checks.RATE_LIMITED, note = UpdateNote.RateLimited)
                else -> it.copy(status = "", info = "no release", tag = null, newer = null)
            }
        }
    }

    private fun notice(c: Context, tag: String) {
        if (Checks.noticed(c, NOTIFIED) == tag) return
        if (UpdateNotice.post(c, tag)) Checks.notified(c, NOTIFIED, tag)
    }

    fun allow() = set { it.copy(info = ALLOW, note = UpdateNote.NotAllowed) }

    fun install() {
        val c = context ?: return
        val f = feed ?: return
        val rel = release ?: return
        if (view.busy || view.installing) return
        val r = HttpRun()
        run = r
        result = null
        set { it.copy(downloading = true, download = Firmwares.percent(0, rel.asset.size), got = 0, info = "") }
        exec.execute {
            var wrote = 0L
            val why = try {
                File(c.cacheDir, DIR).listFiles()?.forEach { if (it.isDirectory && it.name != rel.tag) it.deleteRecursively() }
                val apk = f.download(rel, run = r) { have, size ->
                    val t = Firmwares.percent(have, size)
                    val now = SystemClock.elapsedRealtime()
                    if (t != view.download || have >= size || (have / MB_STEP != view.got / MB_STEP && now - wrote >= Tok.motion_progress.toLong())) {
                        wrote = now
                        set { it.copy(download = t, got = have) }
                    }
                }
                if (r.cancelled) throw IOException("cancelled")
                Log.i(Remote.TAG, "update download: ${rel.tag}, ${apk.length()} bytes, sha256 matches")
                set { it.copy(downloading = false, download = "", got = 0, verifying = true) }
                val no = refusal(archive(c, apk), mine(c))
                Log.i(Remote.TAG, "update check of the apk: ${no ?: "signer and version ok"}")
                no ?: commit(c, apk)
            } catch (e: FirmwareRefused) {
                Log.w(Remote.TAG, "update download: $e ${e.step.orEmpty()}")
                e.message ?: DOWNLOAD_FAILED
            } catch (e: Exception) {
                Log.w(Remote.TAG, "update download: $e")
                if (r.cancelled) "" else DOWNLOAD_FAILED
            } finally {
                f.clear(rel)
            }
            if (run === r) run = null
            if (f !== feed) return@execute
            if (why == null) set { if (it.verifying) it.copy(verifying = false, installing = true, info = "") else it } else end(why)
        }
    }

    fun cancel() {
        run?.cancel()
    }

    private fun archive(c: Context, apk: File): PackageInfo? = c.packageManager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun mine(c: Context): PackageInfo? = c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun signers(p: PackageInfo?): List<String>? {
        val s = p?.signingInfo ?: return null
        if (s.hasMultipleSigners()) return null
        return s.signingCertificateHistory?.map { Firmware.sha256(it.toByteArray()) }?.takeIf { it.isNotEmpty() }
    }

    internal fun refusal(apk: PackageInfo?, mine: PackageInfo?): String? {
        if (apk == null) return Apps.DAMAGED
        if (mine == null || apk.packageName != mine.packageName) return "wrong file"
        val have = signers(apk)
        if (have == null || have != signers(mine)) return Player.UNKNOWN_KEY
        return if (apk.longVersionCode <= mine.longVersionCode) Apps.OLDER else null
    }

    private fun commit(c: Context, apk: File): String? {
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        var id = -1
        return try {
            pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
            id = pi.createSession(params)
            session = id
            pi.openSession(id).use { s ->
                s.openWrite(APK, 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val done = Intent(c, UpdateStatus::class.java).setAction(ACTION_STATUS)
                s.commit(PendingIntent.getBroadcast(c, REQUEST, done, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
            }
            null
        } catch (e: Exception) {
            Log.w(Remote.TAG, "update install: $e")
            if (id >= 0) runCatching { pi.abandonSession(id) }
            session = -1
            INSTALL_FAILED
        }
    }

    fun status(i: Intent) {
        if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != session) return
        asked = false
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)
                if (ask == null) {
                    end(INSTALL_FAILED)
                } else {
                    confirm = ask
                    show()
                }
            }
            PackageInstaller.STATUS_SUCCESS -> set { it.copy(installing = false) }
            PackageInstaller.STATUS_FAILURE_ABORTED -> end(INSTALL_CANCELLED)
            else -> {
                Log.w(Remote.TAG, "update install: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                end(INSTALL_FAILED)
            }
        }
    }

    fun resumed(canInstall: Boolean) {
        if (canInstall && view.note == UpdateNote.NotAllowed) set { it.copy(info = "") }
        if (asked) set { it.copy(installing = false) }
        asked = false
        show()
    }

    private fun show() {
        val f = front ?: return
        val i = confirm ?: return
        confirm = null
        asked = true
        f(i)
    }
}
