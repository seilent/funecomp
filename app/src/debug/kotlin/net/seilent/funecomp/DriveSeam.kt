package net.seilent.funecomp

import android.media.session.MediaSession
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import net.seilent.funecomp.drive.compDrive
import net.seilent.funecomp.ui.DriveParts
import net.seilent.funekit.drive.Drive
import net.seilent.funekit.kit.touch.TouchPhase

internal object DriveSeam {
    @Volatile var token: () -> MediaSession.Token? = { null }
        private set

    fun attach(parts: DriveParts): () -> Unit = compDrive(parts)

    fun media(token: () -> MediaSession.Token?) {
        this.token = token
    }

    fun touch(phase: TouchPhase, x: Float, y: Float, downAt: Long, pointer: Long, uptime: Long) = Drive.ownTouch(phase, Offset(x, y), downAt, pointer, uptime)

    fun hit(tag: String, downAt: Long? = null, pointer: Long? = null) = Drive.ownHit(tag, downAt, pointer)

    fun list(tag: String): Modifier = Modifier.pointerInput(tag) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            Drive.ownHit(tag, d.uptimeMillis, d.id.value)
        }
    }

    fun taken(tag: String): Modifier = Modifier.pointerInput(tag) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            if (d.isConsumed) Drive.ownHit(tag, d.uptimeMillis, d.id.value)
        }
    }
}
