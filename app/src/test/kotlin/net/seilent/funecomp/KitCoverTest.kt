package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import net.seilent.funecomp.art.Thumbs
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.sim.Track
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.np.NpLayout
import net.seilent.funekit.screens.host.npHasTrack
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class KitCoverTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val sims = ArrayList<Sim>()
    private val logs = CopyOnWriteArrayList<String>()
    private var service: ServiceController<LinkService>? = null
    private val open = ArrayList<ActivityController<Main>>()
    private lateinit var covers: File

    @Before
    fun setUp() {
        covers = tmp.newFolder("covers")
        scrobblesOff(app)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
    }

    @After
    fun tearDown() {
        open.filter { !it.get().isDestroyed }.forEach { it.pause().stop().destroy() }
        service?.destroy()
        Remote.stop()
        sims.forEach { it.stop() }
        Remote.resetThumbs()
        scrobblesReset()
    }

    private fun track(id: Long, album: String) = Track(id, "Artist $album", listOf("Artist $album"), album, "Artist $album", "Song $album", 200_000, "Artist $album/$album", "01 Song.flac")

    private fun paint(lib: Library, track: Long, rgb: Int) {
        val img = BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 600) for (x in 0 until 600) img.setRGB(x, y, rgb)
        ImageIO.write(img, "jpg", File(covers, "${lib.albumKey(track)}.jpg"))
    }

    private fun waitFor(ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            rule.waitForIdle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private fun live(lib: Library, faults: List<String> = emptyList()) {
        val s = Sim(Options(Board.of("v1"), Faults(faults), log = { logs += it }, artDir = covers), lib)
        sims += s
        val spec = "tcp:127.0.0.1:${s.listen(0)}"
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, spec).commit()
        service = Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, spec)).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
    }

    private fun main(): Shell {
        val a = Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN)).create().start().resume().visible()
        open += a
        waitFor { !a.get().shell.gated }
        val shell = a.get().shell
        rule.runOnIdle { shell.nav.reset(KIT_NP) }
        waitFor { shell.kitNp(shell.nav.pages.top) && npHasTrack(shell.music.np) && !shell.nav.pages.moving }
        return shell
    }

    private fun artGets() = logs.count { it.contains("rx ART_GET") }

    private fun bucket(shell: Shell) = Thumbs.bucket(NpLayout(checkNotNull(shell.sides?.fits).np.scale).artSide)

    private fun misses(track: Long, px: Int) = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg == "thumb $track px=$px -> failed" }

    private fun center(shell: Shell): Int {
        val f = checkNotNull(shell.sides?.fits)
        val g = NpLayout(f.np.scale)
        val img = rule.onRoot().pixels()
        System.gc()
        return img.getRGB(f.np.scale.left + g.artX + g.artSide / 2, g.artY + g.artSide / 2) and 0xFFFFFF
    }

    private fun shown(np: NowPlayingModel, rgb: Int): Boolean {
        val a = np.art ?: return false
        val c = a.toPixelMap()[a.width / 2, a.height / 2]
        return near((c.red * 255).toInt() shl 16 or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt(), rgb, COVER_SLACK)
    }

    private fun near(a: Int, b: Int, slack: Int) = (0..2).all { i -> abs((a shr (8 * i) and 0xff) - (b shr (8 * i) and 0xff)) <= slack }

    @Test
    fun theCoverComesFromTheUnitAndTheNotificationAtItsBucketAsksNoSecondArtGet() {
        val lib = Library(listOf(track(11, "Red"), track(12, "Blue")))
        paint(lib, 11, RED)
        live(lib)
        val shell = main()
        val np = shell.music.np
        waitFor { shown(np, RED) }
        assertTrue("the art square draws the unit's cover", near(center(shell), RED, COVER_SLACK))
        val px = bucket(shell)
        val gets = artGets()
        assertTrue("premise: the cover came by ART_GET", gets > 0)
        Remote.wantArt(Thumbs.MEDIA, 11, px, null)
        waitFor { Remote.mediaArt(11, px) != null }
        assertEquals("the notification reads the stored cover", gets, artGets())
    }

    @Test
    fun aTrackChangeShowsTheNextCover() {
        val lib = Library(listOf(track(11, "Red"), track(12, "Blue")))
        paint(lib, 11, RED)
        paint(lib, 12, BLUE)
        live(lib)
        val shell = main()
        val np = shell.music.np
        waitFor { shown(np, RED) }
        Remote.transport(Enums.TransportCmd.next)
        waitFor { Remote.device.playback.state.track == 12L && shown(np, BLUE) }
        assertTrue("the art square draws the next cover", near(center(shell), BLUE, COVER_SLACK))
    }

    @Test
    fun aTrackWithNoCoverKeepsTheTileAndLogsOneMiss() {
        val lib = Library(listOf(track(13, "Bare"), track(11, "Red")))
        paint(lib, 11, RED)
        live(lib)
        val shell = main()
        val px = bucket(shell)
        waitFor { misses(13, px) > 0 }
        rule.waitForIdle()
        assertNull(shell.music.np.art)
        assertTrue("the art square keeps color.tile", near(center(shell), (Tok.color_tile and 0xFFFFFFL).toInt(), TILE_SLACK))
        assertEquals(1, misses(13, px))
    }

    @Test
    fun aCoverWhoseFirstFetchGetsNoAnswerShowsAtTheNextFetchWithNoTrackChange() {
        val lib = Library(listOf(track(11, "Red"), track(12, "Blue")))
        paint(lib, 11, RED)
        live(lib, listOf("fail=ART_GET:${Err.noLibrary}:1"))
        val shell = main()
        val np = shell.music.np
        val px = bucket(shell)
        waitFor { misses(11, px) > 0 }
        assertEquals("premise: the one ART_GET was the cover's", 1, artGets())
        assertNull("premise: the first fetch brought no cover", np.art)
        Remote.wantArt(Thumbs.MEDIA, 11, px, null)
        waitFor { shown(np, RED) }
        assertEquals("the same track plays", 11L, Remote.device.playback.state.track)
        assertTrue("the art square draws the cover", near(center(shell), RED, COVER_SLACK))
    }

    @Test
    fun aUnitWithoutTheArtFeatureGetsNoArtGet() {
        val lib = Library(listOf(track(11, "Red"), track(12, "Blue")))
        paint(lib, 11, RED)
        live(lib, listOf("features=${Groups.all and Groups.mask("art").inv()}"))
        val shell = main()
        assertNull(shell.music.np.art)
        assertEquals(0, artGets())
    }

    companion object {
        private const val RED = 0xFF0000
        private const val BLUE = 0x0000FF
        private const val COVER_SLACK = 48
        private const val TILE_SLACK = 8
    }
}
