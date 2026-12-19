package net.seilent.funecomp.ui

import android.view.Window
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
