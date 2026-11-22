package net.seilent.funecomp

import android.app.PendingIntent
import android.content.Intent
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.PlaybackState
import android.os.Looper
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.Playback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaLinkTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sim = SimControl("ap80")
    private var stops = 0
    private val link by lazy { MediaLink(app, sim, sim.level) { stops++ } }

    private val st = State(
        source = Enums.Source.local, track = 7, title = "Airbag", artist = "Radiohead", album = "OK Computer",
        durationMs = 284_000, positionMs = 61_000, sampleMs = 5_000, sentMs = 5_040, playing = true,
    )

    private fun device(s: State = st, at: Long = 10_000) = DeviceState(playback = Playback(s, at), rttMs = 20)

    @Test
    fun metadataAndPlaybackState() {
        link.live(device(), setting = true, sinkToDap = false)
        assertTrue(link.active)
        assertNotNull(link.token)
        val m = MediaLink.metadata(st)
        assertEquals("Airbag", m.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Radiohead", m.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertEquals("OK Computer", m.getString(MediaMetadata.METADATA_KEY_ALBUM))
        assertEquals(284_000L, m.getLong(MediaMetadata.METADATA_KEY_DURATION))
        val p = MediaLink.state(device(), playing = true, now = 10_000)
        assertEquals(PlaybackState.STATE_PLAYING, p.state)
        assertEquals(1f, p.playbackSpeed)
        assertEquals(MediaLink.ACTIONS, p.actions)
        assertEquals(listOf("stop"), p.customActions.map { it.action })
    }

    @Test
    fun aServiceRowIsActiveWithItsTextAndAsksNoArt() {
        val asked = ArrayList<Long>()
        val m = MediaLink(app, sim, sim.level, { t, _ ->
            asked += t
            null
        }) { stops++ }
        val row = st.copy(track = null, album = null, service = "tidal", serviceKey = 167)
        m.live(device(row), setting = true, sinkToDap = false)
        assertTrue(m.active)
        assertEquals("Airbag", MediaLink.metadata(row).getString(MediaMetadata.METADATA_KEY_TITLE))
        m.live(device(row.copy(track = 9)), setting = true, sinkToDap = false)
        assertTrue(asked.isEmpty())
        m.live(device(st.copy(track = 0)), setting = true, sinkToDap = false)
        assertFalse(m.active)
        assertTrue(asked.isEmpty())
        m.live(device(), setting = true, sinkToDap = false)
        assertEquals(listOf(7L), asked)
        m.off()
    }

    @Test
    fun theSessionTakesTheOpenIntentOnceWhenItIsBuilt() {
        val open = PendingIntent.getActivity(app, 0, Intent(app, Main::class.java).setAction(Main.ACTION_OPEN), PendingIntent.FLAG_IMMUTABLE)
        var asked = 0
        val withOpen = MediaLink(app, sim, sim.level, open = {
            asked++
            open
        }) { stops++ }
        withOpen.live(device(), setting = true, sinkToDap = false)
        withOpen.live(device(st.copy(title = "Paranoid Android")), setting = true, sinkToDap = false)
        assertEquals(1, asked)
        withOpen.off()
    }

    @Test
    fun positionMapsThroughSentMs() {
        val p = MediaLink.state(device(at = 10_000), playing = true, now = 12_000)
        assertEquals(61_000L + 40 + 10 + 2_000, p.position)
        assertEquals(12_000L, p.lastPositionUpdateTime)
        val paused = MediaLink.state(device(st.copy(playing = false), at = 10_000), playing = false, now = 12_000)
        assertEquals(PlaybackState.STATE_PAUSED, paused.state)
        assertEquals(61_000L, paused.position)
        assertEquals(0f, paused.playbackSpeed)
    }

    @Test
    fun aHeldPositionIsBufferingAtSpeedZero() {
        val held = MediaLink.state(device(st.copy(positionHeld = true), at = 10_000), playing = true, now = 12_000)
        assertEquals(PlaybackState.STATE_BUFFERING, held.state)
        assertEquals(61_000L, held.position)
        assertEquals(0f, held.playbackSpeed)
        val released = MediaLink.state(device(st.copy(positionHeld = false), at = 10_000), playing = true, now = 12_000)
        assertEquals(PlaybackState.STATE_PLAYING, released.state)
        assertEquals(61_000L + 40 + 10 + 2_000, released.position)
        assertEquals(1f, released.playbackSpeed)
    }

    @Test
    fun aBookAt150PlaysAtOneAndAHalfAndHeldAtZero() {
        val book = st.copy(book = true, speedPct = 150)
        val p = MediaLink.state(device(book, at = 10_000), playing = true, now = 12_000)
        assertEquals(1.5f, p.playbackSpeed)
        assertEquals(61_000L + (40 + 10 + 2_000) * 3 / 2, p.position)
        val held = MediaLink.state(device(book.copy(positionHeld = true), at = 10_000), playing = true, now = 12_000)
        assertEquals(0f, held.playbackSpeed)
        assertEquals(61_000L, held.position)
    }

    @Test
    fun callbacksSendTransport() {
        link.live(device(), true, false)
        val t = link.callback
        t.onPause()
        t.onPlay()
        t.onSkipToNext()
        t.onSkipToPrevious()
        t.onSeekTo(30_000)
        assertEquals(5, sim.sent.count { it == "TRANSPORT" })
        t.onCustomAction("other", null)
        assertEquals(0, stops)
        t.onCustomAction("stop", null)
        assertEquals(1, stops)
    }

    @Test
    fun dropHoldsPausedThenReleases() {
        link.live(device(), true, false)
        link.closed(device())
        assertTrue(link.active)
        assertNotNull(link.token)
        link.live(device(), true, false)
        link.closed(device())
        link.closed(device())
        assertFalse(link.active)
        assertNull(link.token)
    }

    @Test
    fun inactiveRulesReleaseTheSession() {
        link.live(device(st.copy(source = Enums.Source.phone)), true, false)
        assertNull(link.token)
        link.live(device(), true, sinkToDap = true)
        assertNull(link.token)
        link.live(device(), setting = false, sinkToDap = false)
        assertNull(link.token)
        link.live(device(), true, false)
        assertNotNull(link.token)
        link.off()
        assertNull(link.token)
    }

    @Test
    fun notificationOnlyWhileActive() {
        val open = PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        assertNull(link.notification("media", open, device()))
        link.live(device(), true, false)
        val n = link.notification("media", open, device())!!
        assertEquals("media", n.channelId)
        assertEquals("Airbag", n.extras.getString("android.title"))
        assertEquals("Radiohead", n.extras.getString("android.text"))
    }

    private val v12 = st.copy(volume = 123, volumePct = 4, volumeStepPct = 2, maxVolumePct = 5)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun percents() = sim.volumes.mapNotNull { it.int(Tags.Volume.percent) }

    private fun steps() = sim.volumes.mapNotNull { it.int(Tags.Volume.step) }

    @Test
    fun absoluteVolumeFromThe12Tags() {
        link.live(device(v12), true, false)
        val p = link.volume!!
        assertEquals(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, p.volumeControl)
        assertEquals(3, p.maxVolume)
        assertEquals(2, p.currentVolume)
        p.onSetVolumeTo(3)
        idle()
        assertEquals(listOf(5), percents())
        p.onSetVolumeTo(1)
        idle()
        assertEquals(listOf(5, 2), percents())
        p.onAdjustVolume(0)
        idle()
        assertEquals(2, sim.sent.count { it == "VOLUME" })
        p.onAdjustVolume(1)
        idle()
        assertEquals(3, sim.sent.count { it == "VOLUME" })
        assertEquals(listOf(1), steps())
    }

    @Test
    fun dragsCoalesceToTheLastValue() {
        link.live(device(v12), true, false)
        sim.holdVolumes = true
        val p = link.volume!!
        p.onSetVolumeTo(1)
        p.onSetVolumeTo(2)
        p.onSetVolumeTo(3)
        idle()
        assertEquals(listOf(2), percents())
        sim.answer()
        idle()
        assertEquals(listOf(2, 5), percents())
    }

    @Test
    fun aMediaLinkAdjustStepsAtOnceWithNoPlate() {
        link.live(device(), true, false)
        val p = link.volume!!
        assertEquals(VolumeProvider.VOLUME_CONTROL_RELATIVE, p.volumeControl)
        p.onAdjustVolume(1)
        idle()
        assertEquals(listOf(1), steps())
        p.onAdjustVolume(-1)
        idle()
        assertEquals(listOf(1, -1), steps())
        assertEquals(emptyList<Int>(), percents())
    }

    @Test
    fun relativeWithoutThe12TagsAndRebuildOnAStepChange() {
        link.live(device(), true, false)
        assertEquals(VolumeProvider.VOLUME_CONTROL_RELATIVE, link.volume!!.volumeControl)
        link.live(device(v12), true, false)
        val a = link.volume!!
        assertEquals(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, a.volumeControl)
        link.live(device(v12.copy(volumePct = 2)), true, false)
        assertTrue(a === link.volume)
        assertEquals(1, a.currentVolume)
        link.live(device(v12.copy(volumeStepPct = 1)), true, false)
        assertEquals(5, link.volume!!.maxVolume)
    }
}
