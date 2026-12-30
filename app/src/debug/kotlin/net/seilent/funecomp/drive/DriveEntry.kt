package net.seilent.funecomp.drive

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.media.AudioManager
import android.media.session.MediaController
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import net.seilent.funecomp.DriveSeam
import net.seilent.funecomp.Remote
import net.seilent.funecomp.state.RemoteVolume
import net.seilent.funekit.drive.Entry
import org.json.JSONObject
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

private const val MEDIA = "media"
private const val LEVEL = "level "
private const val REPLY = "r"
private const val SHELL_UID = 2000
private const val TOKEN_MS = 2000L
private val MEDIA_CMDS = setOf("next", "prev", "up", "down", "volume")

class DriveEntry : ContentProvider() {
    private val busy = AtomicBoolean(false)

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        if (method == MEDIA) media(arg.orEmpty().trim()) else Entry.call(checkNotNull(context), method, arg, extras)

    private fun media(cmd: String): Bundle {
        val uid = Binder.getCallingUid()
        if (uid != SHELL_UID) return err("media: uid $uid refused")
        if (!busy.compareAndSet(false, true)) return err("busy")
        try {
            val pct = if (cmd.startsWith(LEVEL)) cmd.removePrefix(LEVEL).toIntOrNull()?.takeIf { it in 0..100 } else null
            if (pct == null && cmd !in MEDIA_CMDS) return err("media: next, prev, up, down, volume or level <0 to 100>, not $cmd")
            val read = FutureTask { DriveSeam.token() }
            Handler(Looper.getMainLooper()).post(read)
            val token = try {
                read.get(TOKEN_MS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                read.cancel(false)
                return err("late")
            } catch (e: ExecutionException) {
                return err("fault ${e.cause?.javaClass?.simpleName}")
            }
            val c = MediaController(checkNotNull(context), token ?: return err("no session"))
            val sent = JSONObject().put("sent", cmd)
            if (pct != null) {
                val st = Remote.device.playback.state
                val spec = RemoteVolume.spec(st)
                val step = st.volumeStepPct?.takeIf { spec.absolute } ?: return err("media: the session has no level to set")
                val v = ((pct + step - 1) / step).coerceAtMost(spec.max)
                c.setVolumeTo(v, 0)
                sent.put("step", v).put("percent", RemoteVolume.percent(v, st))
            }
            when (cmd) {
                "next" -> c.transportControls.skipToNext()
                "prev" -> c.transportControls.skipToPrevious()
                "up" -> c.adjustVolume(AudioManager.ADJUST_RAISE, 0)
                "down" -> c.adjustVolume(AudioManager.ADJUST_LOWER, 0)
            }
            val s = c.playbackState
            val info = c.playbackInfo
            sent.put("remote", info.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE).put("volume", info.currentVolume).put("max", info.maxVolume)
            return reply(sent.put("actions", s?.actions).put("state", s?.state).toString())
        } finally {
            busy.set(false)
        }
    }

    private fun err(why: String): Bundle = reply(JSONObject().put("err", why).toString())

    private fun reply(r: String): Bundle = Bundle().apply { putString(REPLY, r) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = throw UnsupportedOperationException("query")

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("insert")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("update")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("delete")

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = throw UnsupportedOperationException("openFile")

    override fun getType(uri: Uri): String? = null
}
