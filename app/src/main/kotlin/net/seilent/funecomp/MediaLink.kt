package net.seilent.funecomp

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.graphics.Bitmap
import android.media.VolumeProvider
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.MediaGate
import net.seilent.funecomp.state.PanelGuard
import net.seilent.funecomp.state.RemoteVolume
import net.seilent.funecomp.ui.Control
import net.seilent.funekit.screens.host.VolumeLevel

class MediaLink(
    private val context: Context,
    private val control: Control,
    private val level: VolumeLevel,
    private val art: (Long?, String?) -> Bitmap? = { _, _ -> null },
    private val open: () -> PendingIntent? = { null },
    private val stop: () -> Unit,
) {
    private val gate = MediaGate()
    private var session: MediaSession? = null
    private var shown: List<Any?>? = null
    internal var volume: VolumeProvider? = null
        private set
    private var volumeKey: List<Any?>? = null
    var image: Bitmap? = null
        private set
    private var sending = false
    private var pending: Int? = null
    private var guard = PanelGuard()
    private var scope: CoroutineScope? = null

    val active: Boolean get() = gate.mode != MediaGate.Mode.OFF

    val token: MediaSession.Token? get() = session?.sessionToken

    fun live(device: DeviceState, setting: Boolean, sinkToDap: Boolean) {
        gate.live(device.playback.state, setting, sinkToDap)
        apply(device)
    }

    fun closed(device: DeviceState) {
        gate.closed()
        apply(device)
    }

    fun off() {
        gate.off()
        release()
        scope?.cancel()
        scope = null
        sending = false
    }

    fun notification(channel: String, open: PendingIntent, device: DeviceState): Notification? {
        val s = session ?: return null
        val st = device.playback.state
        return Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(st.title ?: "")
            .setContentText(artist(st))
            .setContentIntent(open)
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken))
            .setOngoing(true)
            .build()
    }

    private fun apply(device: DeviceState) {
        if (gate.mode == MediaGate.Mode.OFF) {
            release()
            return
        }
        val s = session ?: MediaSession(context, TAG).also {
            it.setCallback(callback)
            open()?.let { p -> it.setSessionActivity(p) }
            session = it
        }
        val st = device.playback.state
        val image = art(st.library, st.album)
        this.image = image
        val meta = listOf(device.playing, st.title, artist(st), st.album, st.durationMs, image)
        if (meta != shown) {
            shown = meta
            s.setMetadata(metadata(st, image))
        }
        remote(s, st)
        s.setPlaybackState(state(device, gate.mode == MediaGate.Mode.ACTIVE && st.playing == true, SystemClock.elapsedRealtime()))
        if (!s.isActive) s.isActive = true
    }

    private fun release() {
        session?.let {
            it.isActive = false
            it.release()
            art(null, null)
        }
        session = null
        image = null
        shown = null
        volume = null
        volumeKey = null
        pending = null
        guard = PanelGuard()
    }

    private fun remote(s: MediaSession, st: State) {
        val spec = RemoteVolume.spec(st)
        val key = listOf(spec.absolute, spec.max, st.volumeStepPct, st.maxVolumePct)
        val moved = guard.state(st, SystemClock.elapsedRealtime(), SystemClock.uptimeMillis())
        if (moved) pending = pending?.takeIf { it == 0 }
        val v = volume
        if (v == null || key != volumeKey) {
            val p = provider(spec, st)
            volume = p
            volumeKey = key
            s.setPlaybackToRemote(p)
        } else if (v.currentVolume != spec.current && (moved || !sending)) {
            v.currentVolume = spec.current
        }
        stand()
    }

    private fun stand() = guard.level(if (gate.mode == MediaGate.Mode.ACTIVE) volume?.currentVolume ?: 0 else 0, SystemClock.elapsedRealtime())

    private fun provider(spec: RemoteVolume.Spec, st: State): VolumeProvider {
        val type = if (spec.absolute) VolumeProvider.VOLUME_CONTROL_ABSOLUTE else VolumeProvider.VOLUME_CONTROL_RELATIVE
        val jobs = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main).also { scope = it }
        return object : VolumeProvider(type, spec.max, spec.current) {
            override fun onAdjustVolume(direction: Int) {
                guard.key(SystemClock.uptimeMillis())
                if (direction == 0) return
                val d = if (direction > 0) 1 else -1
                jobs.launch { quiet("volume step $d") { level.step(d) } }
            }

            override fun onSetVolumeTo(v: Int) {
                val to = guard.set(v, currentVolume, SystemClock.elapsedRealtime(), SystemClock.uptimeMillis())
                val pct = RemoteVolume.percent(to, st) ?: return
                currentVolume = to.coerceIn(0, spec.max)
                stand()
                send(jobs, pct)
            }
        }
    }

    private fun send(jobs: CoroutineScope, pct: Int) {
        if (sending) {
            pending = pct
            return
        }
        sending = true
        jobs.launch {
            try {
                quiet("volume set $pct") { level.set(pct) }
            } finally {
                sending = false
            }
            pending?.let {
                pending = null
                send(jobs, it)
            }
        }
    }

    private suspend fun quiet(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(Remote.TAG, "$what: $e")
        }
    }

    internal val callback = object : MediaSession.Callback() {
        override fun onPlay() = control.transport(Enums.TransportCmd.play)

        override fun onPause() = control.transport(Enums.TransportCmd.pause)

        override fun onSkipToNext() = control.transport(Enums.TransportCmd.next)

        override fun onSkipToPrevious() = control.transport(Enums.TransportCmd.prev)

        override fun onSeekTo(pos: Long) = control.transport(Enums.TransportCmd.seek, seekMs = pos)

        override fun onCustomAction(action: String, extras: android.os.Bundle?) {
            if (action == STOP) stop()
        }
    }

    companion object {
        const val TAG = "funecomp"
        const val STOP = "stop"
        const val ART_PX = 320
        private const val PREFS = "media"
        private const val CONTROLS = "controls"
        const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO

        fun artist(s: State) = s.artist ?: s.artists.joinToString(", ")

        fun controls(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(CONTROLS, true)

        fun controls(c: Context, on: Boolean) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(CONTROLS, on).apply()

        fun metadata(st: State, art: Bitmap? = null): MediaMetadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, st.title ?: "")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist(st))
            .putString(MediaMetadata.METADATA_KEY_ALBUM, st.album ?: "")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, st.durationMs ?: -1)
            .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
            .build()

        fun state(device: DeviceState, playing: Boolean, now: Long): PlaybackState {
            val position = device.positionMs(now)
            val held = playing && device.playback.state.positionHeld == true
            val state = when {
                held -> PlaybackState.STATE_BUFFERING
                playing -> PlaybackState.STATE_PLAYING
                else -> PlaybackState.STATE_PAUSED
            }
            return PlaybackState.Builder()
                .setActions(ACTIONS)
                .addCustomAction(PlaybackState.CustomAction.Builder(STOP, STOP, android.R.drawable.ic_menu_close_clear_cancel).build())
                .setState(state, position, if (playing && !held) (device.playback.state.speedPct ?: 100) / 100f else 0f, now)
                .build()
        }
    }
}
