package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Looper
import net.seilent.funecomp.art.Forward
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.sim.Track
import net.seilent.funecomp.ui.Phase
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.Response
import net.seilent.funekit.artist.Wikimedia
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BackdropChangeTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sims = ArrayList<Sim>()
    private val built = Built()
    private val faced = Remote.faced
    private val asked = CopyOnWriteArrayList<String>()
    private val release = CountDownLatch(1)
    @Volatile private var hold = false
    private val http = Http { url, _ ->
        if (hold) {
            asked += url
            release.await(HOLD_S, TimeUnit.SECONDS)
        }
        Response(404, ByteArray(0))
    }

    @Before
    fun setUp() {
        scrobblesOff(app)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        Remote.resetArtist()
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
    }

    @After
    fun tearDown() {
        release.countDown()
        built.destroy()
        Remote.stop()
        Remote.shown(false)
        sims.forEach { it.stop() }
        Remote.resetArtist()
        Remote.faced = faced
        scrobblesReset()
    }

    private fun track(id: Long, artist: String) = Track(id, artist, listOf(artist), "Album $id", artist, "Song $id", 200_000, "$artist/Album $id", "01 Song.flac")

    private fun jpeg(): ByteArray {
        val img = java.awt.image.BufferedImage(600, 800, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(120, 80, 40)
        g.fillRect(0, 0, 600, 800)
        g.dispose()
        return ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    private fun cache() = ArtCache(File(app.filesDir, "art"))

    private fun entry(name: String, file: String) = ArtCache.Entry("name:${Names.fold(name)}", name, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/$file", 1, "File:$file")

    private fun live(lib: Library) {
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1")), lib)
        sims += s
        Remote.shown(true)
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor(WAIT_MS) { Remote.phase == Phase.LIVE && Remote.backdrop?.entry?.key == entry(OLD, OLD_FILE).key && Remote.artIdle }
    }

    @Test
    fun aNewArtistWithNoCachedPhotoClearsTheBackdropAtTheChange() {
        cache().putHit(entry(OLD, OLD_FILE), jpeg())
        val past = Forward.QUEUE_AHEAD + 1
        live(Library((0 until past).map { track(FIRST + it, OLD) } + track(FIRST + past, NEW)))
        hold = true
        Remote.queueOp(Enums.QueueCmd.playAt, past)
        waitFor(WAIT_MS) { Remote.device.playback.state.artists == listOf(NEW) && asked.isNotEmpty() }
        assertNull("the old artist's photo leaves at the change while the new artist's lookup runs", Remote.backdrop)
        release.countDown()
        waitFor(WAIT_MS) { Remote.artIdle }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("the old photo does not come back once the lookup ends with nothing", Remote.backdrop)
    }

    @Test
    fun aNewArtistWhosePhotoDoesNotDecodeTakesTheOldPhotoDown() {
        val bad = "not an image".toByteArray()
        cache().putHit(entry(OLD, OLD_FILE), jpeg())
        cache().putHit(entry(NEW, NEW_FILE), bad)
        val tried = AtomicInteger()
        Remote.faced = { src, face ->
            if (src.contentEquals(bad)) tried.incrementAndGet()
            faced(src, face)
        }
        live(Library(listOf(track(FIRST, OLD), track(FIRST + 1, NEW))))
        Remote.transport(Enums.TransportCmd.next)
        waitFor(WAIT_MS) { Remote.device.playback.state.artists == listOf(NEW) && tried.get() > 0 && Remote.artIdle }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("the old artist's photo leaves when the new artist's photo does not decode", Remote.backdrop)
    }

    private companion object {
        const val OLD = "Artist Kept"
        const val FIRST = 11L
        const val NEW = "Artist Fresh"
        const val OLD_FILE = "A.jpg"
        const val NEW_FILE = "B.jpg"
        const val HOLD_S = 10L
        const val WAIT_MS = 10_000L
    }
}
