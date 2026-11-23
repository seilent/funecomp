package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.ApplicationInfo
import android.os.Looper
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.state.OffsetSend
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.OffsetEdit
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitOffsetDropTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val app get() = RuntimeEnvironment.getApplication()
    private val sims = ArrayList<Sim>()
    private val lib = Library.synthetic()
    private val stated = CountDownLatch(1)
    private val dropped = CountDownLatch(1)
    private val sent = CopyOnWriteArrayList<Int?>()
    private val replies = LinkedBlockingQueue<Int>()
    private val control = object : Control by Remote {
        override fun lyricsOffset(track: Long, ms: Int?, done: (Int?, Int?) -> Unit) {
            sent += ms
            Remote.lyricsOffset(track, ms) { code, got ->
                done(code, got)
                replies.put(sent.size)
            }
        }
    }

    @Before
    fun setUp() {
        scrobblesOff(app)
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Remote.onState = { stated.countDown() }
        Remote.onDrop = { dropped.countDown() }
    }

    @After
    fun tearDown() {
        Remote.onState = null
        Remote.onDrop = null
        Remote.stop()
        sims.forEach { it.stop() }
        scrobblesReset()
    }

    private fun live(): Sim {
        val dir = tmp.newFolder("lrc")
        File(dir, "${java.lang.Long.toUnsignedString(lib.tracks.first().id)}.lrc").writeText("[00:01.00]one\n[00:03.00]two\n")
        val s = Sim(Options(Board.of("v1"), Faults(emptyList()), lrcDir = dir), lib).also { sims += it }
        assertTrue("premise: the link starts", Remote.start(app, "tcp:127.0.0.1:${listenBelowEphemeral(s)}"))
        assertTrue("premise: a STATE arrives", stated.await(WAIT_S, TimeUnit.SECONDS))
        return s
    }

    private fun reply() = checkNotNull(replies.poll(WAIT_S, TimeUnit.SECONDS)) { "no LYR_OFFSET reply" }

    @Test
    fun aLinkDropEndsTheKitOffsetEditWithTheSessionDown() {
        val sim = live()
        val track = checkNotNull(Remote.device.playback.state.library) { "premise: a library track plays" }
        var ended = 0
        val e = OffsetEdit(track, 0, control, up = { Remote.device.has(OffsetEdit.GROUP) }) { ended++ }
        control.lyricsOffsetEdit(e)
        e.open()
        reply()
        e.begin()
        e.step(1)
        reply()
        assertEquals("premise: the step went out", OffsetSend.STEP, sent.last())
        val before = sent.size
        sim.stop()
        assertTrue("premise: the link drops", dropped.await(WAIT_S, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the drop ends the kit offset edit", 1, ended)
        assertFalse("the edit is over", e.editing)
        assertEquals("nothing is sent after the drop", before, sent.size)
    }

    private companion object {
        const val WAIT_S = 10L
    }
}
