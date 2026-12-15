package net.seilent.funecomp.ui

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import net.seilent.funecomp.Grounds
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.screens.saver.SaverGate
import net.seilent.funekit.screens.saver.SaverMode

private const val SAVER_MODE = "saverMode"
private const val SAVER_BLUR = "saverBlur"
private const val SAVER_LYRICS_SCENE = "saverLyricsScene"

internal fun saverGate(d: DeviceState, link: LinkView, played: Boolean, shown: Boolean, offAfterMs: Long): SaverGate {
    val v = d.settings.values
    val mode = when {
        link.phase != Phase.LIVE || !d.playback.seen || !Grounds.known(d) || v[SAVER_MODE] == "off" -> SaverMode.Off
        !shown && played != (d.playback.state.playing == true) -> SaverMode.Off
        v[SAVER_MODE] == "charge" -> if (d.playback.state.charging == true) SaverMode.On else SaverMode.Off
        else -> SaverMode.On
    }
    return SaverGate(mode, offAfterMs = offAfterMs, blur = v[SAVER_BLUR] == "on", lyricsScene = v[SAVER_LYRICS_SCENE] == "on")
}

internal fun showBars(w: Window) = WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())

private fun offAfter(c: Context): Long {
    val v = Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0)
    return if (v <= 0 || v == Int.MAX_VALUE) 0L else v.toLong()
}

@Composable
internal fun rememberOffAfter(): Long {
    val context = LocalContext.current
    var ms by remember(context) { mutableLongStateOf(offAfter(context)) }
    DisposableEffect(context) {
        val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(self: Boolean) {
                ms = offAfter(context)
            }
        }
        context.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_OFF_TIMEOUT), false, o)
        onDispose { context.contentResolver.unregisterContentObserver(o) }
    }
    return ms
}
