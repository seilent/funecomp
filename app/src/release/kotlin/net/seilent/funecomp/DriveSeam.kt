package net.seilent.funecomp

import android.media.session.MediaSession
import androidx.compose.ui.Modifier
import net.seilent.funecomp.ui.DriveParts
import net.seilent.funekit.kit.touch.TouchPhase

internal object DriveSeam {
    fun attach(parts: DriveParts): () -> Unit = {}

    fun media(token: () -> MediaSession.Token?) {}

    fun touch(phase: TouchPhase, x: Float, y: Float, downAt: Long, pointer: Long, uptime: Long) {}

    fun hit(tag: String, downAt: Long? = null, pointer: Long? = null) {}

    fun list(tag: String): Modifier = Modifier

    fun taken(tag: String): Modifier = Modifier
}
