package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.PhoneLine
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.artist.Response
import net.seilent.funekit.screens.music.nowplaying.PhoneRepeat
import net.seilent.funekit.screens.music.nowplaying.PhoneTrack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitPhoneRemoteTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sims = ArrayList<Sim>()
    private val idol = PhoneKey("Idol", "YOASOBI")
    private val body = "{\"syncedLyrics\":\"[00:01.00]rx-001\\n[00:02.00]rx-002\\n\",\"instrumental\":false}"

    @Before
    fun setUp() {
        scrobblesOff(app)
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        val e = app.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE).edit().putInt("defaults", 2)
        for (k in listOf("theaudiodb", "discogs", "fanarttv", "deezer", "youtube", "commons")) e.putBoolean(k, false)
        e.commit()
        Remote.resetArtist()
        Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Lyrics.init(app, object : Http {
            override fun get(url: String, headers: Map<String, String>): Response =
                if ("track_name=Idol&" in url) Response(200, body.toByteArray()) else Response(404, ByteArray(0))

            override fun post(url: String, headers: Map<String, String>, body: ByteArray): Response = Response(404, ByteArray(0))
        })
        Lyrics.set(LyricSources.LRCLIB, true)
        Lyrics.set(LyricSources.NETEASE, true)
        Links.npShown.value = true
    }

    @After
    fun tearDown() {
        Remote.onState = null
        Remote.onDrop = null
        Links.npShown.value = false
        Remote.stop()
        Lyrics.reset()
        Remote.resetArtist()
        sims.forEach { it.stop() }
        scrobblesReset()
    }

    private fun track() = PhoneTrack("", "Idol", "YOASOBI", "THE BOOK 3", true, false, 213_000, 0, 0, 1f, false, PhoneRepeat.Off, 0, 0, null)

    private fun lines() = runBlocking { Remote.phoneKit.lyrics(track()) }?.lines()

    private fun drain() {
        val done = CountDownLatch(1)
        assertTrue(Lyrics.phone { done.countDown() })
        assertTrue("premise: the lyrics executor drains", done.await(WAIT_S, TimeUnit.SECONDS))
    }

    private fun bumpedPast(at: Long): Boolean = runBlocking { withTimeoutOrNull(WAIT_S * 1000) { Remote.phoneKit.revision.first { it > at } } } != null

    private fun link(): Sim {
        val phoned = CountDownLatch(1)
        Remote.onState = { if (Remote.device.playback.state.source == Enums.Source.phone) phoned.countDown() }
        val s = Sim(Options(Board.of("v1"), Faults(emptyList()), phone = listOf(PhoneLine("Idol", "YOASOBI", "THE BOOK 3", 213_000, 0, false)), receiver = true)).also { sims += it }
        assertTrue("premise: the link starts", Remote.start(app, "tcp:127.0.0.1:${listenBelowEphemeral(s)}"))
        assertTrue("premise: a phone STATE arrives", phoned.await(WAIT_S, TimeUnit.SECONDS))
        Remote.phoneKit.idle()
        val gate = CountDownLatch(1)
        assertTrue(Lyrics.phone { gate.await(WAIT_S, TimeUnit.SECONDS) })
        val before = Remote.phoneKit.revision.value
        ShadowSystemClock.advanceBy(Duration.ofMillis(PhoneLyrics.SETTLE_MS))
        Remote.phoneKit.poke()
        assertTrue("premise: the phone key settles", bumpedPast(before))
        assertEquals("premise: the phone key settles", idol, Remote.phoneLyrics.settled)
        val at = Remote.phoneKit.revision.value
        gate.countDown()
        drain()
        assertTrue("the phone copy arriving bumps the revision", bumpedPast(at))
        return s
    }

    @Test
    fun phoneLyricsArrivingBumpTheRevisionAndReadUnshifted() {
        link()
        assertEquals("the copy reads unshifted", LINES, lines())
        assertEquals(0, Remote.phoneKit.offsetMs(track()))
    }

    @Test
    fun aPhoneOffsetChangeBumpsAndReadsTheNewOffset() {
        link()
        val at = Remote.phoneKit.revision.value
        Remote.phoneOffset(idol, 500) { _, _ -> }
        assertTrue("the offset change bumps the revision", bumpedPast(at))
        assertEquals(500, Remote.phoneKit.offsetMs(track()))
        assertEquals("the copy stays unshifted, the kit shifts it", LINES, lines())
    }

    @Test
    fun theCloseKeepsTheCopyReadableWithNoBump() {
        val sim = link()
        val at = Remote.phoneKit.revision.value
        val dropped = CountDownLatch(1)
        Remote.onDrop = { dropped.countDown() }
        sim.stop()
        assertTrue("premise: the link drops", dropped.await(WAIT_S, TimeUnit.SECONDS))
        Remote.phoneKit.idle()
        assertEquals("the close keeps the copy readable", LINES, lines())
        assertEquals("the close bumps nothing", at, Remote.phoneKit.revision.value)
    }

    @Test
    fun theStopBumpsAndTheCopyReadsNull() {
        link()
        val at = Remote.phoneKit.revision.value
        Remote.stop()
        assertTrue("the stop bumps the revision", bumpedPast(at))
        assertNull("the copy reads null after the stop", lines())
    }

    private companion object {
        const val WAIT_S = 10L
        val LINES = listOf("[00:01.00]rx-001", "[00:02.00]rx-002")
    }
}
