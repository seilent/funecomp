package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import net.seilent.funecomp.link.ImagePush
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.TcpTransport
import net.seilent.funecomp.proto.ArtBlock
import net.seilent.funecomp.proto.FwStatementBuilder
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funecomp.push.Full
import net.seilent.funecomp.push.FullPush
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.sim.Track
import net.seilent.funecomp.ui.BackdropArt
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.UnitPhoto
import net.seilent.funecomp.ui.blockLines
import net.seilent.funekit.artist.Art
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.PushLedger
import net.seilent.funekit.artist.Response
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.artist.Wikimedia
import net.seilent.funekit.core.ArtKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ArtBlockTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sims = ArrayList<Sim>()
    private val faced = Remote.faced
    private val asked = CopyOnWriteArrayList<String>()
    private val http = Http { url, _ ->
        asked += url
        Response(404, ByteArray(0))
    }

    @Before
    fun setUp() {
        scrobblesOff(app)
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        Remote.resetArtist()
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
    }

    private val built = Built()

    @After
    fun tearDown() {
        built.destroy()
        Remote.stop()
        Remote.shown(false)
        sims.forEach { it.stop() }
        Remote.resetArtist()
        Remote.faced = faced
        Remote.forgetting = {}
        Remote.queuedAsk = {}
        Remote.phoneA2dp = Remote::a2dpPlaying
        scrobblesReset()
    }

    private fun jpeg(color: java.awt.Color = java.awt.Color(120, 80, 40)): ByteArray {
        val img = java.awt.image.BufferedImage(600, 800, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = color
        g.fillRect(0, 0, 600, 800)
        g.dispose()
        return ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    @Test
    fun aBlockedBackdropIsNotShownAgain() {
        val name = net.seilent.funecomp.sim.Library.synthetic().tracks.first().artists.first()
        val key = "name:${net.seilent.funekit.artist.Names.fold(name)}"
        ArtCache(File(app.filesDir, "art")).putHit(ArtCache.Entry(key, name, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/a.jpg", 1, "File:A.jpg"), jpeg())
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1")))
        sims += s
        Remote.shown(true)
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.backdrop?.entry?.key == key }
        val e = Remote.backdrop!!.entry!!
        assertTrue(e.sha.isNotEmpty())
        Remote.blockArt(e)
        assertNull(Remote.backdrop)
        waitFor { Remote.blocked.size == 1 }
        repeat(3) {
            Remote.reordered()
            Thread.sleep(300)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(Remote.backdrop?.entry?.key != key)
        }
        assertTrue(File(app.filesDir, "artblock.tsv").readText().contains("File:A.jpg"))
        Remote.unblock(Remote.blocked.single())
        assertTrue(Remote.blocked.isEmpty())
    }

    @Test
    fun aBlockLandingDuringTheBackdropDecodeIsNotShown() {
        val name = net.seilent.funecomp.sim.Library.synthetic().tracks.first().artists.first()
        val key = "name:${net.seilent.funekit.artist.Names.fold(name)}"
        val cache = ArtCache(File(app.filesDir, "art"))
        cache.putHit(ArtCache.Entry(key, name, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/a.jpg", 1, "File:A.jpg"), jpeg())
        val e = cache.hit(key)!!
        val decoding = CountDownLatch(1)
        val release = CountDownLatch(1)
        Remote.faced = { src, face ->
            decoding.countDown()
            release.await(5, TimeUnit.SECONDS)
            faced(src, face)
        }
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1")))
        sims += s
        Remote.shown(true)
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        assertTrue(decoding.await(5, TimeUnit.SECONDS))
        Remote.blockArt(e)
        waitFor { Remote.blocked.size == 1 }
        release.countDown()
        repeat(5) {
            Thread.sleep(200)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(Remote.backdrop?.entry?.key != key)
        }
    }

    @Test
    fun aBackdropDecodeEndingAfterTheAppStopsIsNotShown() {
        val release = CountDownLatch(1)
        val decoder = holdDecode(release)
        val seen = releaseWhenBlocked(decoder, release)
        Remote.shown(false)
        waitFor { Remote.artIdle }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("premise: the reset waited for the held decode", seen.get())
        assertNull("a decode that ends after onStop leaves no backdrop", Remote.backdrop)
    }

    @Test
    fun aBackdropDecodeOfThePreviousLinkEndingAfterAStartIsNotShown() {
        val release = CountDownLatch(1)
        val decoder = holdDecode(release)
        val seen = releaseWhenBlocked(decoder, release)
        val idle = java.net.ServerSocket(0).use { it.localPort }
        assertTrue("premise: the link starts", Remote.start(app, "tcp:127.0.0.1:$idle"))
        decoder.join(10_000)
        assertFalse("premise: the previous link's art thread ended", decoder.isAlive)
        assertTrue("premise: the start's reset waited for the held decode", seen.get())
        assertNull("a decode of the previous link that ends after the start leaves no backdrop", Remote.backdrop)
    }

    @Test
    fun aSupersededDecodeEndingAfterANewerPhotoLeavesItUp() {
        val release = CountDownLatch(1)
        val decoder = holdDecode(release)
        val newer = BackdropArt(ImageBitmap(8, 8))
        val seen = releaseWhenBlocked(decoder, release) { Remote.backdrop = newer }
        val idle = java.net.ServerSocket(0).use { it.localPort }
        assertTrue("premise: the link starts", Remote.start(app, "tcp:127.0.0.1:$idle"))
        decoder.join(10_000)
        assertFalse("premise: the previous link's art thread ended", decoder.isAlive)
        assertTrue("premise: the start's reset waited for the held decode", seen.get())
        assertSame("a superseded decode leaves a photo set after the start up", newer, Remote.backdrop)
    }

    private fun holdDecode(release: CountDownLatch): Thread {
        val name = Library.synthetic().tracks.first().artists.first()
        val key = "name:${Names.fold(name)}"
        ArtCache(File(app.filesDir, "art")).putHit(ArtCache.Entry(key, name, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/a.jpg", 1, "File:A.jpg"), jpeg())
        val held = CountDownLatch(1)
        var decoder: Thread? = null
        Remote.faced = { src, face ->
            if (held.count > 0) {
                decoder = Thread.currentThread()
                held.countDown()
                val end = System.currentTimeMillis() + 10_000
                while (release.count > 0 && System.currentTimeMillis() < end) {
                    try {
                        release.await(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                    }
                }
            }
            faced(src, face)
        }
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1")))
        sims += s
        Remote.shown(true)
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        assertTrue("premise: the backdrop decode is held", held.await(5, TimeUnit.SECONDS))
        return checkNotNull(decoder)
    }

    private fun releaseWhenBlocked(decoder: Thread, release: CountDownLatch, then: () -> Unit = {}): AtomicBoolean {
        val waiter = Thread.currentThread()
        val seen = AtomicBoolean()
        val mx = ManagementFactory.getThreadMXBean()
        Thread {
            val end = System.currentTimeMillis() + 10_000
            while (!seen.get() && System.currentTimeMillis() < end) {
                if (mx.getThreadInfo(waiter.id)?.let { it.threadState == Thread.State.BLOCKED && it.lockOwnerId == decoder.id } == true) seen.set(true) else Thread.sleep(2)
            }
            if (seen.get()) then()
            release.countDown()
        }.apply { isDaemon = true }.start()
        return seen
    }

    private val mbid = "b539e453-c4fe-47e3-8a07-8517eac74429"
    private val thumb = "https://r2.theaudiodb.com/images/media/artist/thumb/a.jpg"
    private val fanart = "https://r2.theaudiodb.com/images/media/artist/fanart/b.jpg"
    private val lines = CopyOnWriteArrayList<String>()
    private val chain = Http { url, _ ->
        asked += url
        when {
            url.contains("/ws/2/artist/?query=") -> Response(200, "{\"artists\":[{\"id\":\"$mbid\",\"name\":\"Utada Hikaru\",\"score\":100}]}".toByteArray())
            url.contains("artist-mb.php?i=$mbid") -> Response(200, "{\"artists\":[{\"strArtistThumb\":\"$thumb\",\"strArtistFanart\":\"$fanart\"}]}".toByteArray())
            url == thumb -> Response(200, jpeg(java.awt.Color(200, 40, 40)))
            url == fanart -> Response(200, jpeg(java.awt.Color(40, 40, 200)))
            else -> Response(404, ByteArray(0))
        }
    }

    private fun stored() = lines.filter { it.startsWith("stored name=Utada Hikaru ") }.map { it.substringAfterLast('/') }

    private fun deleted() = lines.filter { it == "deleted name=Utada Hikaru" }

    private fun chainSim(faults: List<String> = emptyList()): Pair<Sim, Int> {
        app.getSharedPreferences(Main.ART_PREFS, android.content.Context.MODE_PRIVATE).edit().putInt("defaults", 2).putString("order", "commons,theaudiodb,fanarttv,discogs,youtube,deezer").putBoolean("theaudiodb", true).putBoolean("discogs", false).putBoolean("fanarttv", false).putBoolean("deezer", false).putBoolean("youtube", false).commit()
        Remote.artist(app, chain)
        val s = Sim(Options(Board.of("v1"), Faults(faults), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }))
        sims += s
        return s to s.listen(0)
    }

    private fun link(port: Int) =
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:$port"))).create().startCommand(0, 1)

    @Test
    fun aBlockWhileLiveDeletesTheImageAndPushesTheNextCandidate() {
        val (_, port) = chainSim()
        Remote.shown(true)
        link(port)
        waitFor(10_000) { Remote.backdrop?.entry?.key == mbid && stored().isNotEmpty() }
        Remote.blockArt(Remote.backdrop!!.entry!!)
        waitFor(10_000) { deleted().isNotEmpty() && stored().size >= 2 }
        val first = stored()[0]
        assertTrue(stored()[1] != first)
        assertTrue(lines.indexOf("deleted name=Utada Hikaru") < lines.indexOfLast { it.startsWith("stored name=Utada Hikaru ") })
    }

    @Test
    fun aBlockWithNoLinkDeletesAfterTheNextHello() {
        val (_, port) = chainSim()
        Remote.shown(true)
        val c = link(port)
        waitFor(10_000) { Remote.backdrop?.entry?.key == mbid && stored().isNotEmpty() }
        val e = Remote.backdrop!!.entry!!
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE }
        Remote.blockArt(e)
        Thread.sleep(500)
        assertTrue(deleted().isEmpty())
        link(port)
        waitFor(10_000) { deleted().isNotEmpty() && stored().size >= 2 }
        assertTrue(stored()[1] != stored()[0])
    }

    @Test
    fun anUndoPushesTheUnblockedImageAgainEvenWithASlowForget() {
        val (_, port) = chainSim()
        Remote.shown(true)
        link(port)
        waitFor(10_000) { Remote.backdrop?.entry?.key == mbid && stored().isNotEmpty() }
        Remote.blockArt(Remote.backdrop!!.entry!!)
        waitFor(10_000) { stored().size >= 2 }
        val first = stored()[0]
        Remote.forgetting = { Thread.sleep(1500) }
        Remote.unblock(Remote.blocked.single())
        assertTrue(Remote.blocked.isEmpty())
        waitFor(10_000) { stored().size >= 3 }
        assertEquals(first, stored().last())
    }

    private val utadaJa = "宇多田ヒカル"
    private val utadaEn = "Utada Hikaru"
    private val vtuber = "空星きらめ/Sorahoshi Kirame【にじさんじ】"
    private val kirame = "0e7b3c4f-1f2a-4b5c-8d6e-7f8091a2b3c4"
    private val block = Enums.BlockCmd.blockImage
    private val wrong = Enums.BlockCmd.wrongArtist

    private fun cache() = ArtCache(File(app.filesDir, "art"))

    private fun seed(key: String, name: String, mbid: String?, by: String, vararg names: Pair<String, String?>): ArtCache.Entry {
        val c = cache()
        names.forEach { (n, m) -> c.putMbid(n, m, System.currentTimeMillis()) }
        c.putHit(ArtCache.Entry(key, name, mbid, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/${key.hashCode()}.jpg", 1, "File:${key.hashCode()}.jpg", "", by), jpeg())
        return c.hit(key)!!
    }

    private fun records(vararg r: ArtBlocks.Record) = ArtBlocks(File(app.filesDir, "artblock.tsv"), ledger = PushLedger()).apply {
        r.forEach { add(it) }
        save()
    }

    private fun track(vararg artists: String, mbids: List<String> = artists.map { "" }) =
        Library(listOf(Track(1, artists.joinToString(", "), artists.toList(), "Album", artists.first(), "Song", 200_000, "a", "a.flac", mbids)))

    private fun asking(lib: Library, vararg names: String, faults: List<String> = emptyList()): Sim {
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1"), Faults(faults), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), lib)
        sims += s
        Remote.shown(true)
        link(s.listen(0))
        waitFor(10_000) { Remote.phase == Phase.LIVE && names.all { n -> s.device.stored.values.any { it.name == n } } }
        return s
    }

    private fun blocks() = Remote.blocked

    @Test
    fun aDeviceBlockRecordsOnceAndTheRepeatIsOk() {
        val (s, port) = chainSim()
        Remote.shown(true)
        link(port)
        waitFor(10_000) { stored().isNotEmpty() }
        val q = s.block(block, utadaEn)
        assertEquals("ok", s.askBlock(q))
        assertEquals("ok", s.askBlock(q))
        val r = blocks().single() as ArtBlocks.Block
        assertEquals(mbid, r.key)
        assertEquals(q.crc, r.crc)
        waitFor(10_000) { deleted().isNotEmpty() && stored().size >= 2 }
        assertTrue(stored()[1] != stored()[0])
        assertTrue(File(app.filesDir, "artblock.tsv").readText().contains("\t${q.crc}\n"))
    }

    @Test
    fun aDeviceBlockOfAFullSourceMatchesThePushedBytes() {
        val (s, port) = chainSim(listOf("img-source"))
        Remote.shown(true)
        link(port)
        waitFor(10_000) { s.device.sources.isNotEmpty() }
        val q = s.block(block, utadaEn)
        assertEquals(s.device.sources.values.single().crc, q.crc)
        assertEquals("ok", s.askBlock(q))
        assertEquals(q.crc, (blocks().single() as ArtBlocks.Block).crc)
        waitFor(10_000) { lines.count { it.startsWith("stored source name=Utada Hikaru ") } >= 2 }
        assertTrue(lines.contains("deleted name=Utada Hikaru"))
    }

    @Test
    fun phoneBluetoothAudioPushesACropAndItsEndBringsTheSource() {
        val playing = java.util.concurrent.atomic.AtomicBoolean(true)
        Remote.phoneA2dp = { playing.get() }
        val (s, port) = chainSim(listOf("img-source"))
        Remote.shown(true)
        link(port)
        waitFor(10_000) { stored().isNotEmpty() }
        assertTrue(s.device.sources.isEmpty())
        assertTrue(s.device.fulls.isEmpty())
        playing.set(false)
        Remote.phoneAudio(false)
        waitFor(10_000) { s.device.sources.isNotEmpty() }
    }

    @Test
    fun theRepushGatesHoldTheArtWakeWhenOpen() {
        val (_, port) = chainSim(listOf("img-source"))
        link(port)
        waitFor(10_000) { Remote.phase == Phase.LIVE && Remote.device.playback.state.output != null }
        Remote.dropWake("art")
        assertTrue(Remote.refetchRearm())
        assertTrue("art" in Remote.wakeHeld)
        Remote.dropWake("art")
        waitFor(10_000) { Remote.refetchData() }
        assertTrue("art" in Remote.wakeHeld)
    }

    @Test
    fun noRenderedFileIsNotFoundAndANewImageIsStale() {
        val (s, port) = chainSim()
        Remote.shown(true)
        link(port)
        waitFor(10_000) { stored().isNotEmpty() }
        val q = s.block(block, utadaEn)
        val renders = File(app.filesDir, "art").listFiles { f -> f.name.endsWith(".240x320.jpg") }!!.toList()
        renders.forEach { it.writeBytes(jpeg(java.awt.Color(5, 5, 5))) }
        assertEquals("error 7 stale rev", s.askBlock(q))
        assertTrue(blocks().isEmpty())
        renders.forEach { it.delete() }
        assertEquals("error 10 not found", s.askBlock(q))
        assertEquals(setOf(q.crc!!), (blocks().single() as ArtBlocks.Block).crcs)
    }

    @Test
    fun wrongArtistWithATagMbidIsRefused() {
        seed(mbid, utadaEn, mbid, utadaEn, utadaEn to mbid)
        val s = asking(track(utadaEn, mbids = listOf(mbid)), utadaEn)
        assertEquals("error 4 wrong artist not offered", s.askBlock(wrong, utadaEn))
        assertTrue(blocks().isEmpty())
        val crc = s.block(wrong, utadaEn).crc
        Remote.wrongArtist(cache().hit(mbid)!!)
        waitFor { blocks().isNotEmpty() }
        assertEquals(crc, (blocks().single() as ArtBlocks.Reject).crc)
    }

    @Test
    fun twoNamesOnOneTagMbidBlockTheSharedKey() {
        seed(mbid, utadaJa, mbid, "", utadaJa to mbid, utadaEn to mbid)
        val s = asking(track(utadaJa, utadaEn, mbids = listOf(mbid, mbid)), utadaJa, utadaEn)
        val q = s.block(block, utadaEn)
        assertEquals(mbid, q.mbid)
        assertEquals("ok", s.askBlock(q))
        assertEquals(mbid, blocks().single().key)
        assertEquals("ok", s.askBlock(q))
        assertEquals(1, blocks().size)
    }

    @Test
    fun anAskWithoutTheMbidFindsTheEntryByTheResolvedName() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid, utadaEn to mbid)
        val s = asking(track(utadaEn), utadaEn)
        assertEquals("ok", s.askBlock(s.block(block, utadaEn).copy(mbid = null)))
        assertEquals(mbid, blocks().single().key)
    }

    @Test
    fun anAskByMbidAloneFindsAnEntryUnderAnotherKey() {
        val e = seed("name:${Names.fold(vtuber)}", vtuber, kirame, "空星きらめ", vtuber to null, "空星きらめ" to kirame)
        val s = asking(track(vtuber), vtuber)
        val crc = s.block(block, vtuber).crc
        assertEquals("ok", s.askBlock(ArtBlock(block, "Kirame", kirame, crc)))
        assertEquals(e.key, blocks().single().key)
    }

    @Test
    fun aVariantWinIsBlockedUnderItsOwnKey() {
        records(ArtBlocks.Reject("name:${Names.fold(vtuber)}", "6a3b5c7d-0000-4000-8000-000000000009", "空星きらめ", vtuber, 1))
        val e = seed("name:${Names.fold(vtuber)}", vtuber, kirame, "空星きらめ", vtuber to null, "空星きらめ" to kirame)
        val s = asking(track(vtuber), vtuber)
        waitFor { Remote.backdrop?.entry?.key == e.key }
        assertTrue(Remote.backdrop!!.wrongArtist)
        val q = s.block(block, vtuber)
        assertEquals(kirame, q.mbid)
        assertEquals("ok", s.askBlock(q))
        val b = blocks().filterIsInstance<ArtBlocks.Block>().single()
        assertEquals(e.key, b.key)
        assertEquals(2, blocks().size)
    }

    @Test
    fun aVariantWinTakesWrongArtistUnderTheCleanedName() {
        val e = seed("name:${Names.fold(vtuber)}", vtuber, kirame, "空星きらめ", vtuber to null, "空星きらめ" to kirame)
        val s = asking(track(vtuber), vtuber)
        assertEquals("ok", s.askBlock(wrong, vtuber))
        val r = blocks().single() as ArtBlocks.Reject
        assertEquals("空星きらめ", r.resolvedBy)
        assertEquals(e.key, r.key)
    }

    @Test
    fun wrongArtistFromTheDapFollowsTheResolverName() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid, utadaEn to mbid)
        val s = asking(track(utadaEn, utadaJa), utadaEn, utadaJa)
        waitFor { Remote.backdrop?.entry?.key == mbid }
        assertTrue(!Remote.backdrop!!.wrongArtist)
        val en = s.block(wrong, utadaEn)
        val ja = s.block(wrong, utadaJa)
        assertEquals("error 4 wrong artist not offered", s.askBlock(en))
        assertTrue(blocks().isEmpty())
        assertEquals("ok", s.askBlock(ja))
        assertEquals(utadaJa, (blocks().single() as ArtBlocks.Reject).resolvedBy)
        assertEquals("ok", s.askBlock(ja))
        assertEquals("error 4 wrong artist not offered", s.askBlock(en))
        assertEquals(1, blocks().size)
    }

    @Test
    fun aDeviceWrongArtistOnAChannelPhotoIsCoveredByItsChannelReject() {
        val tag = "chelly Ch."
        val key = "name:${Names.fold(tag)}"
        val chelly = "4dfe9c0b-7602-4189-9919-151d493d1028"
        val channel = "UC0OvtxMEg001QRAyOk9qZ8Q"
        val c = cache()
        c.putMbid(tag, null, System.currentTimeMillis())
        c.putHit(ArtCache.Entry(key, tag, chelly, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/chelly.jpg", 1, "File:chelly.jpg", "", tag, channel = channel), jpeg())
        records(ArtBlocks.Reject(key, chelly, tag, tag, 1, channel = channel))
        val s = asking(track(tag), tag)
        assertEquals("ok", s.askBlock(wrong, tag))
        assertTrue(recorded(tag))
        assertEquals(1, blocks().size)
        assertEquals(channel, (blocks().single() as ArtBlocks.Reject).channel)
    }

    @Test
    fun anUnblockPushAfterAReorderRefreshesWithNoSearchOnMetered() {
        val tag = "Zz Unseen"
        val prefs = app.getSharedPreferences(Main.ART_PREFS, android.content.Context.MODE_PRIVATE)
        prefs.edit().putInt("defaults", 2).putString("order", "commons,theaudiodb,fanarttv,discogs,youtube,deezer").putBoolean("theaudiodb", false).putBoolean("discogs", false).putBoolean("fanarttv", false).putBoolean("deezer", false).putBoolean("youtube", false).commit()
        val afterUnblock = CopyOnWriteArrayList<Boolean>()
        val a = Remote.artist(app, Http { url, _ ->
            if (url.startsWith("https://www.youtube.com/results?")) afterUnblock += ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("art unblock ") }
            Response(404, ByteArray(0))
        })
        val s = Sim(Options(Board.of("v1"), log = { lines += it }), track(tag))
        sims += s
        Remote.shown(true)
        link(s.listen(0))
        waitFor(10_000) { ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("art current ") } }
        waitFor(10_000) { Remote.artIdle }
        a.blocks.ledger!!.addPush(tag, null)
        a.blocks.save()
        prefs.edit().putBoolean("youtube", true).commit()
        Remote.reordered()
        Remote.sourcesChanged()
        waitFor(10_000) { afterUnblock.isNotEmpty() }
        assertEquals(true, afterUnblock.first())
    }

    @Test
    fun aRejectUnderAnotherResolverDoesNotCoverTheAsk() {
        records(ArtBlocks.Reject(mbid, mbid, utadaJa, utadaJa, 1))
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid, utadaEn to mbid)
        val s = asking(track(utadaEn), utadaEn)
        assertEquals("error 4 wrong artist not offered", s.askBlock(wrong, utadaEn))
        assertEquals(1, blocks().size)
    }

    @Test
    fun aRecordOfTheOtherKindDoesNotCoverTheAsk() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid)
        val s = asking(track(utadaJa), utadaJa)
        val q = s.block(block, utadaJa)
        assertEquals("ok", s.askBlock(q))
        waitFor { deleted(utadaJa) }
        assertTrue(s.askBlock(q.copy(cmd = wrong)).startsWith("error "))
        assertEquals(1, blocks().size)
    }

    @Test
    fun aRejectDoesNotCoverABlockImageAsk() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid)
        val s = asking(track(utadaJa), utadaJa)
        val q = s.block(wrong, utadaJa)
        assertEquals("ok", s.askBlock(q))
        waitFor { deleted(utadaJa) }
        assertTrue(s.askBlock(q.copy(cmd = block)).startsWith("error "))
        assertEquals(1, blocks().size)
    }

    @Test
    fun aRecordOfAnotherNameHoldingTheCrcDoesNotCoverTheAsk() {
        val (s, _) = rejection()
        val q = s.block(block, "rejection")
        Remote.artist(app, http).blocks.add(ArtBlocks.Block("name:stranger", null, "", "", "", "Stranger", 1, crc = q.crc, crcs = setOf(q.crc!!)))
        assertEquals(notFound, s.askBlock(q))
        assertEquals(setOf(q.crc!!), (blocks().single { it.key == rejectionKey } as ArtBlocks.Block).crcs)
    }

    @Test
    fun aSheetBlockThenADeviceAskBeforeTheDeleteIsOneRecord() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid)
        val s = asking(track(utadaJa), utadaJa, faults = listOf("busy=IMG_DEL:1000"))
        waitFor { Remote.backdrop?.entry?.key == mbid }
        val q = s.block(block, utadaJa)
        Remote.blockArt(Remote.backdrop!!.entry!!)
        assertEquals("ok", s.askBlock(q))
        assertEquals(1, blocks().size)
        assertTrue(!deleted(utadaJa))
    }

    @Test
    fun aDeviceBlockOnTheCardRecordsNoOriginAndPushesTheNextCandidateByTheRowsWithTheStateMbid() {
        val hold = CountDownLatch(1)
        app.getSharedPreferences(Main.ART_PREFS, android.content.Context.MODE_PRIVATE).edit().putInt("defaults", 2).putString("order", "commons,theaudiodb,fanarttv,discogs,youtube,deezer").putBoolean("theaudiodb", true).putBoolean("discogs", false).putBoolean("fanarttv", false).putBoolean("deezer", false).putBoolean("youtube", false).commit()
        Remote.artist(app, Http { url, h ->
            if (url == fanart) hold.await(10, TimeUnit.SECONDS)
            chain.get(url, h)
        })
        val s = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), track(utadaEn, mbids = listOf(mbid)))
        sims += s
        Remote.shown(true)
        link(s.listen(0))
        waitFor(10_000) { stored().isNotEmpty() }
        Thread.sleep(300)
        s.device.begins.clear()
        assertEquals("ok", s.askBlock(s.block(block, utadaEn).copy(mbid = "6a3b5c7d-0000-4000-8000-000000000009")))
        s.source(Enums.Source.phone)
        waitFor { Remote.device.playback.state.source == Enums.Source.phone }
        hold.countDown()
        waitFor(10_000) { stored().size >= 2 }
        assertEquals(utadaEn to Enums.ImgOrigin.library, s.device.begins.first())
        assertTrue(lines.last { it.startsWith("stored name=Utada Hikaru ") }.startsWith("stored name=Utada Hikaru mbid=$mbid "))
        waitFor { File(app.filesDir, "artblock.tsv").readLines().any { it.startsWith("push\t$utadaEn\t$mbid\t") } }
        assertTrue(File(app.filesDir, "artblock.tsv").readLines().none { it.startsWith("origin\t") })
    }

    @Test
    fun aDeviceWrongArtistRecordsAPushWithNoMbid() {
        seed("name:${Names.fold(vtuber)}", vtuber, kirame, "空星きらめ", vtuber to null, "空星きらめ" to kirame)
        val s = asking(track(vtuber), vtuber)
        assertEquals("ok", s.askBlock(wrong, vtuber))
        waitFor { deleted(vtuber) }
        waitFor { File(app.filesDir, "artblock.tsv").readLines().any { it.startsWith("push\t$vtuber\t\t") } }
        assertTrue(File(app.filesDir, "artblock.tsv").readLines().none { it.startsWith("origin\t") })
        Thread.sleep(500)
        assertTrue(lines.indexOfLast { it.startsWith("stored name=$vtuber ") } < lines.indexOf("deleted name=$vtuber"))
    }

    @Test
    fun theRetagWaitsForAFirmwareUpload() {
        Remote.artist(app, http)
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        val s = Sim(Options(Board.of("v1"), log = { lines += it }), track(utadaJa))
        sims += s
        val c = link(s.listen(0))
        waitFor(10_000) { Remote.phase == Phase.LIVE && Remote.device.playback.state.battery != null && lines.any { "rx IMG_LIST" in it } }
        Thread.sleep(500)
        val hold = CountDownLatch(1)
        Firmwares.send(Firmwares.Source("held.upt", 1000, FwStatementBuilder.forBytes("v1", ByteArray(1000))) {
            hold.await(30, TimeUnit.SECONDS)
            java.io.ByteArrayInputStream(ByteArray(1000))
        })
        waitFor { Firmwares.sending }
        val img = ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(240, 320, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()
        val crc = java.util.zip.CRC32().apply { update(img) }.value
        val sink = object : net.seilent.funecomp.sim.Out {
            override fun push(type: Int, payload: ByteArray) {}
        }
        s.device.request(Msg.IMG_BEGIN, Node.decode("IMG_BEGIN", Req.imgBegin(Enums.ImgKind.artist, utadaJa, null, img.size.toLong(), crc, 240, 320)), sink)
        s.device.imgData(Node.decode("IMG_DATA", Req.imgData(0, img)), sink)
        s.device.request(Msg.IMG_END, Node.decode("IMG_END", Req.imgEnd(crc)), sink)
        val rev = Remote.device.lib.dataRev
        s.rescan(s.device.lib)
        waitFor { Remote.device.lib.dataRev != rev }
        Remote.sourcesChanged()
        Thread.sleep(1500)
        assertTrue(Firmwares.sending)
        assertTrue(lines.none { it.startsWith("tag name=") })
        hold.countDown()
        waitFor(10_000) { !Firmwares.sending }
        waitFor(10_000) { lines.any { it == "tag name=$utadaJa origin=library" } }
        built.destroy(c)
        Firmwares.reset()
    }

    private fun held(): Pair<CountDownLatch, Sim> {
        val radiohead = seed("name:radiohead", "Radiohead", null, "")
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid)
        val s = asking(track(utadaJa), utadaJa)
        val latch = CountDownLatch(1)
        val holding = CountDownLatch(1)
        Remote.forgetting = {
            holding.countDown()
            latch.await(30, TimeUnit.SECONDS)
        }
        Remote.blockArt(radiohead)
        assertTrue(holding.await(5, TimeUnit.SECONDS))
        return latch to s
    }

    private fun ja() = blocks().count { it.key == mbid }

    @Test
    fun aSheetBlockQueuedBehindADeviceAskIsOneRecord() {
        val (latch, s) = held()
        val q = s.block(block, utadaJa)
        val queued = CountDownLatch(1)
        Remote.queuedAsk = { queued.countDown() }
        var answer = ""
        val t = Thread { answer = s.askBlock(q) }.apply { start() }
        assertTrue(queued.await(5, TimeUnit.SECONDS))
        Remote.blockArt(cache().hit(mbid)!!)
        latch.countDown()
        t.join(10_000)
        assertEquals("ok", answer)
        waitFor { logged("art block $utadaJa already recorded") == 1 }
        assertEquals(1, ja())
        assertEquals(q.crc, (blocks().single { it.key == mbid } as ArtBlocks.Block).crc)
    }

    @Test
    fun aSheetBlockEnqueuedBeforeADeviceAskCoversIt() {
        val (latch, s) = held()
        val q = s.block(block, utadaJa)
        Remote.blockArt(cache().hit(mbid)!!)
        val queued = CountDownLatch(1)
        Remote.queuedAsk = { queued.countDown() }
        var answer = ""
        val t = Thread { answer = s.askBlock(q) }.apply { start() }
        assertTrue(queued.await(5, TimeUnit.SECONDS))
        latch.countDown()
        t.join(10_000)
        assertEquals("ok", answer)
        assertEquals(1, ja())
        assertEquals(q.crc, (blocks().single { it.key == mbid } as ArtBlocks.Block).crc)
        assertTrue(recorded(utadaJa))
        waitFor(10_000) { deleted(utadaJa) }
    }

    @Test
    fun aDeviceAskAfterTheSheetRecordsForgetIsCoveredByItsShownCrc() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid)
        val s = asking(track(utadaJa), utadaJa)
        waitFor { Remote.backdrop?.entry?.key == mbid }
        val q = s.block(block, utadaJa)
        Remote.blockArt(Remote.backdrop!!.entry!!)
        waitFor { blocks().size == 1 && cache().hit(mbid) == null }
        assertEquals("ok", s.askBlock(q))
        assertEquals(1, ja())
        assertEquals(q.crc, (blocks().single { it.key == mbid } as ArtBlocks.Block).crc)
        assertFalse(recorded(utadaJa))
    }

    @Test
    fun aRetriedAskQueuedBehindTheFirstIsOneRecord() {
        val (latch, s) = held()
        val q = s.block(block, utadaJa)
        val queued = Semaphore(0)
        Remote.queuedAsk = { queued.release() }
        assertEquals("timeout", s.askBlock(q))
        var answer = ""
        val t = Thread { answer = s.askBlock(q) }.apply { start() }
        assertTrue(queued.tryAcquire(2, 5, TimeUnit.SECONDS))
        latch.countDown()
        t.join(10_000)
        assertEquals("ok", answer)
        assertEquals(1, ja())
        assertTrue(recorded(utadaJa))
    }

    @Test
    fun aBlockAndAWrongArtistDeleteThePhotoFilesAndKeepTheirRecords() {
        val utada = "b539e453-c4fe-47e3-8a07-8517eac74429"
        val dir = File(app.filesDir, "art")
        val block = seed("name:${Names.fold("Ichiko Aoba")}", "Ichiko Aoba", null, "")
        val reject = seed(utada, "Utada Hikaru", utada, "Utada Hikaru", "Utada Hikaru" to utada)
        val a = Remote.artist(app, http)
        for (e in listOf(block, reject)) assertTrue(a.render(e, 240, 320) != null)
        Remote.blockArt(block)
        Remote.wrongArtist(reject)
        waitFor { a.hitAt(block.key) == null && a.hitAt(reject.key) == null }
        assertTrue(dir.list()!!.none { it.endsWith(".src") || it.endsWith(".jpg") })
        val kept = ArtBlocks(File(app.filesDir, "artblock.tsv"), ledger = PushLedger()).records()
        assertTrue(kept.any { it is ArtBlocks.Block && it.key == block.key })
        assertTrue(kept.any { it is ArtBlocks.Reject && it.key == reject.key })
        assertEquals(2, Remote.blocked.size)
    }

    private fun recorded(name: String) = ShadowLog.getLogsForTag(Remote.TAG).any { it.msg == "art ask $name already recorded" }

    @Test
    fun aSheetBlockWithNoLinkStillRecordsThePushedCrc() {
        val (_, port) = chainSim(listOf("img-source"))
        Remote.shown(true)
        val c = link(port)
        val sent = File(app.filesDir, "artsent.tsv")
        waitFor(10_000) { Remote.backdrop?.entry?.key == mbid && sent.isFile && sent.length() > 0 }
        val e = Remote.backdrop!!.entry!!
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE }
        val push = checkNotNull(Remote.artist(app, chain).pushCrc(e))
        Remote.blockArt(e)
        waitFor { Remote.blocked.size == 1 }
        val r = Remote.blocked.single() as ArtBlocks.Block
        assertNull(r.crc)
        assertTrue(r.crcs.toString(), push in r.crcs)
        val file = File(app.filesDir, "artblock.tsv")
        waitFor { file.isFile && ArtBlocks(file, ledger = PushLedger()).records().isNotEmpty() }
        assertEquals(r.crcs, (ArtBlocks(file, ledger = PushLedger()).records().single() as ArtBlocks.Block).crcs)
    }

    private val ichiko = "Ichiko Aoba"

    private fun art() = File(app.filesDir, "art")

    @Test
    fun aSheetBlockAndWrongArtistFillTheShaOffTheTapThread() {
        val b = seed("name:${Names.fold(ichiko)}", ichiko, null, "")
        seed(mbid, utadaEn, mbid, utadaEn, utadaEn to mbid)
        val metas = listOf(b.key, mbid).map { k -> cacheFile(art(), k, ".meta").also { without(it, "sha") } }
        val a = Remote.artist(app, http)
        val held = CountDownLatch(1)
        Remote.forgetting = { held.await(30, TimeUnit.SECONDS) }
        Remote.clearArt(Sources.DEEZER)
        Remote.blockArt(cache().hit(b.key)!!)
        Remote.wrongArtist(cache().hit(mbid)!!)
        assertTrue(metas.none { props(it).containsKey("sha") })
        assertTrue(a.blocks.records().isEmpty())
        held.countDown()
        waitFor { a.blocks.records().size == 2 }
        assertTrue(a.blocks.records().filterIsInstance<ArtBlocks.Block>().single().sha.isNotEmpty())
    }

    @Test
    fun aSheetBlockAndWrongArtistWhoseShaFillFailsLogAndRecordNothing() {
        val b = seed("name:${Names.fold(ichiko)}", ichiko, null, "")
        seed(mbid, utadaEn, mbid, utadaEn, utadaEn to mbid)
        val tmps = listOf(b.key, mbid).map { k -> cacheFile(art(), k, ".meta").let { without(it, "sha"); jam(it) } }
        val a = Remote.artist(app, http)
        Remote.blockArt(cache().hit(b.key)!!)
        Remote.wrongArtist(cache().hit(mbid)!!)
        waitFor { logged("art block $ichiko not saved: write ${tmps[0].name}") == 1 && logged("art wrong artist $utadaEn not saved: write ${tmps[1].name}") == 1 }
        assertTrue(a.blocks.records().isEmpty())
    }

    @Test
    fun aSecondSheetBlockOrWrongArtistOfOnePhotoAddsNoRecord() {
        val b = seed("name:${Names.fold(ichiko)}", ichiko, null, "")
        val w = seed(mbid, utadaEn, mbid, utadaEn, utadaEn to mbid)
        val a = Remote.artist(app, http)
        repeat(2) {
            Remote.blockArt(b)
            Remote.wrongArtist(w)
        }
        waitFor { logged("art block $ichiko already recorded") == 1 && logged("art wrong artist $utadaEn already recorded") == 1 }
        assertEquals(2, a.blocks.records().size)
    }

    @Test
    fun aBlockWhoseSaveFailsStillForgetsThePhoto() {
        val b = seed("name:${Names.fold(ichiko)}", ichiko, null, "")
        val a = Remote.artist(app, http)
        val tmp = jam(File(app.filesDir, "artblock.tsv"))
        Remote.blockArt(b)
        waitFor { a.hitAt(b.key) == null }
        assertEquals(1, logged("art blocks not saved: write ${tmp.name}"))
        assertEquals(1, a.blocks.records().size)
        assertFalse(File(app.filesDir, "artblock.tsv").exists())
    }

    @Test
    fun anUnblockWhoseNameSaveFailsStillSavesTheBlocks() {
        records(ArtBlocks.Reject(mbid, mbid, utadaEn, utadaEn, 1))
        seed(mbid, utadaEn, mbid, utadaEn, utadaEn to mbid)
        val a = Remote.artist(app, http)
        val tmp = jam(File(art(), "names.properties"))
        Remote.unblock(a.blocks.records().single())
        waitFor { ArtBlocks(File(app.filesDir, "artblock.tsv"), ledger = PushLedger()).records().isEmpty() }
        assertEquals(1, logged("art names not saved: write ${tmp.name}"))
    }

    @Test
    fun anUnblockWhoseBlockSaveFailsLeavesTheFileAsItWas() {
        records(ArtBlocks.Block("name:${Names.fold(ichiko)}", null, Wikimedia.SOURCE, "File:I.jpg", "", ichiko, 1))
        val file = File(app.filesDir, "artblock.tsv")
        val before = file.readText()
        val a = Remote.artist(app, http)
        val tmp = jam(file)
        Remote.unblock(a.blocks.records().single())
        waitFor { logged("art blocks not saved: write ${tmp.name}") == 1 }
        assertTrue(a.blocks.records().isEmpty())
        assertEquals(before, file.readText())
    }

    @Test
    fun anAskWhoseShaFillFailsAnswersBusyAndRecordsNothing() {
        seed(mbid, utadaJa, mbid, utadaJa, utadaJa to mbid)
        val s = asking(track(utadaJa), utadaJa)
        waitFor(10_000) { Remote.artIdle }
        val meta = cacheFile(art(), mbid, ".meta")
        val tmp = jam(meta)
        without(meta, "sha")
        Remote.artist(app, http).cache.drop("name:none")
        assertEquals("error ${Err.busy} busy", s.askBlock(block, utadaJa))
        assertEquals(1, logged("art ask $utadaJa not saved: write ${tmp.name}"))
        assertTrue(blocks().isEmpty())
    }

    private fun logged(msg: String) = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg == msg }

    private val rejectionKey = "name:rejection"

    private fun rejectionLib(mbid: String = "") = Library(listOf(
        Library.track("REJECTION", "A", "One", 1, 200_000, mbids = listOf(mbid)),
        Library.track("rejection", "B", "Two", 1, 200_000, mbids = listOf(mbid)),
    ))

    private fun rejection(lib: Library = rejectionLib(), art: String? = "card-art=2@tool", listed: Int = 1): Pair<Sim, ServiceControl> {
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1"), Faults(listOfNotNull("img-source", art)), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), lib)
        sims += s
        Remote.shown(true)
        val port = s.listen(0)
        val c = link(port)
        waitFor(10_000) { Remote.phase == Phase.LIVE && ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list $listed kept $listed in ") } == 1 }
        return s to ServiceControl(port, c)
    }

    private class ServiceControl(val port: Int, val service: org.robolectric.android.controller.ServiceController<LinkService>)

    private fun otherPhone(port: Int): Session {
        val ready = CountDownLatch(1)
        val c = Session(TcpTransport("127.0.0.1", port), object : Session.Listener {
            override fun onHello(hello: HelloReply) = ready.countDown()
        }, Session.Config("test", features = Groups.mask("imgOrigin", "imgSource")))
        Thread { c.run() }.apply { isDaemon = true }.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        return c
    }

    private fun picture(w: Int, h: Int, color: java.awt.Color): ByteArray {
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply { this.color = color; fillRect(0, 0, w, h); dispose() }
        return ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    private fun cardPut(port: Int, name: String, color: java.awt.Color, mbid: String? = null) = cardWrite(port, name, picture(240, 320, color), 240, 320, mbid)

    private fun cardWrite(port: Int, name: String, bytes: ByteArray, w: Int, h: Int, mbid: String? = null) {
        val c = otherPhone(port)
        assertTrue(ImagePush(c, name, mbid, bytes, w, h).run() is ImagePush.Outcome.Done)
        c.close("card writer")
    }

    private fun sourcePut(port: Int, name: String, color: java.awt.Color) {
        val c = otherPhone(port)
        val b = picture(900, 1200, color)
        val full = FullPush({ Full(b, 900, 1200, CRC32().apply { update(b) }.value, null) }, { 1 })
        assertEquals(setOf(name), ArtPusher(c, { n, m, w, h -> Art(b, w, h, n, m, Sources.DEEZER, null, key = "other") }, full, { true }) { true }.run(listOf(name to null)).pushed.keys)
        c.close("other phone")
    }

    private val notFound = "error ${Err.notFound} not found"

    @Test
    fun aUnitBlockOnACardWrittenPhotoRecordsItOnceAndTheNextRunDeletesIt() {
        cache().putMbid("rejection", "0e7b3c4f-1f2a-4b5c-8d6e-7f8091a2b3c5", System.currentTimeMillis())
        val (s, _) = rejection()
        val q = s.block(block, "rejection")
        assertEquals(notFound, s.askBlock(q))
        assertEquals(notFound, s.askBlock(q))
        assertEquals(notFound, s.askBlock(ArtBlock(wrong, q.name, q.mbid, q.crc)))
        val r = blocks().single() as ArtBlocks.Block
        assertEquals(rejectionKey, r.key)
        assertEquals("", r.source)
        assertEquals(setOf(q.crc!!), r.crcs)
        assertTrue(blockLines(r).isEmpty())
        waitFor(10_000) { "deleted name=rejection" in lines }
        assertEquals(1, blocks().size)
    }

    @Test
    fun afterAClearAUnitBlockOnACardWrittenPhotoStillRecordsAndDeletes() {
        val (s, _) = rejection()
        Remote.clearArt(null)
        waitFor { ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("art clear all ") } }
        assertEquals(notFound, s.askBlock(s.block(block, "rejection")))
        assertEquals(1, blocks().size)
        waitFor(10_000) { "deleted name=rejection" in lines }
    }

    @Test
    fun wrongArtistOnACardWrittenPhotoGivesTheSameRecordAndItsDelete() {
        val (s, _) = rejection()
        assertEquals(notFound, s.askBlock(s.block(wrong, "rejection")))
        val r = blocks().single() as ArtBlocks.Block
        assertEquals(rejectionKey, r.key)
        waitFor(10_000) { "deleted name=rejection" in lines }
    }

    @Test
    fun wrongArtistOnACardWrittenPhotoWithATagMbidIsRefused() {
        val (s, _) = rejection(rejectionLib("0e7b3c4f-1f2a-4b5c-8d6e-7f8091a2b3c6"))
        assertEquals("error ${Err.refused} wrong artist not offered", s.askBlock(s.block(wrong, "rejection")))
        assertTrue(blocks().isEmpty())
    }

    @Test
    fun aSecondUnitDeletesItOnItsFirstSessionAndAnotherPhotoOfTheNameStays() {
        val (s, c) = rejection()
        assertEquals(notFound, s.askBlock(s.block(block, "rejection")))
        waitFor(10_000) { "deleted name=rejection" in lines }
        s.insert("b")
        cardPut(c.port, "rejection", java.awt.Color(10, 200, 90))
        built.destroy(c.service)
        waitFor { Remote.phase != Phase.LIVE }
        val other = Sim(Options(Board.of("v1"), Faults(listOf("img-source", "card-art=2@tool")), log = { lines += "other $it" }, imgDir = File(app.cacheDir, "img2").apply { deleteRecursively() }), rejectionLib())
        sims += other
        val done = lines.count { it == "deleted name=rejection" }
        link(other.listen(0))
        waitFor(10_000) { "other deleted name=rejection" in lines }
        assertEquals(done, lines.count { it == "deleted name=rejection" })
        assertTrue(s.device.stored.containsKey("rejection"))
    }

    @Test
    fun aUnitBlockTakesTheHeldSourceCrcOfAnotherPhoneAndNeverThisPhonesOwn() {
        ArtCache(File(app.filesDir, "art")).putHit(ArtCache.Entry(rejectionKey, "REJECTION", null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/r.jpg", 1, "File:R.jpg"), jpeg(java.awt.Color(30, 60, 200)))
        Remote.artist(app, http)
        val lib = Library(listOf(Library.track("REJECTION", "A", "One", 1, 200_000)) + (1..6).map { Library.track("Other $it", "B$it", "Two", 1, 200_000) })
        val s = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), lib)
        sims += s
        Remote.shown(true)
        val port = s.listen(0)
        val c = link(port)
        waitFor(10_000) { s.device.sources.values.any { ArtKey.fold(it.name) == "rejection" } }
        val own = s.device.sources.getValue("rejection").crc
        Remote.transport(Enums.TransportCmd.next)
        waitFor { Remote.device.playback.state.artists.firstOrNull() == "Other 1" }
        cardPut(port, "rejection", java.awt.Color(10, 200, 90))
        sourcePut(port, "Stranger", java.awt.Color(200, 10, 90))
        cardPut(port, "Stranger", java.awt.Color(90, 10, 200))
        waitFor { s.device.sources.getValue("rejection").aside && s.device.sources.getValue("stranger").aside }
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE }
        val lists = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list ") }
        link(port)
        waitFor(10_000) { Remote.phase == Phase.LIVE && ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list ") } > lists }
        assertEquals(own, s.device.sources.getValue("rejection").crc)
        assertTrue(s.device.sources.getValue("rejection").aside)
        val q = s.block(block, "rejection")
        assertEquals(notFound, s.askBlock(q))
        assertEquals(setOf(q.crc!!), (blocks().single { it.key == rejectionKey } as ArtBlocks.Block).crcs)
        val stranger = s.block(block, "Stranger")
        val held = s.device.sources.getValue("stranger").crc
        assertEquals(notFound, s.askBlock(stranger))
        assertEquals(setOf(stranger.crc!!, held), (blocks().single { it.key == "name:stranger" } as ArtBlocks.Block).crcs)
    }

    @Test
    fun theAskedCrcIsAnotherPhonesWhileThisPhoneHoldsItsOwnPhotoSoItIsRecordedAndTheOwnPhotoPushed() {
        ArtCache(File(app.filesDir, "art")).putHit(ArtCache.Entry(rejectionKey, "REJECTION", null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/r.jpg", 1, "File:R.jpg"), jpeg(java.awt.Color(30, 60, 200)))
        Remote.artist(app, http)
        val lib = Library(listOf(Library.track("REJECTION", "A", "One", 1, 200_000)) + (1..6).map { Library.track("Other $it", "B$it", "Two", 1, 200_000) })
        val s = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), lib)
        sims += s
        Remote.shown(true)
        val port = s.listen(0)
        val c = link(port)
        waitFor(10_000) { s.device.sources.values.any { ArtKey.fold(it.name) == "rejection" } }
        val own = s.device.sources.getValue("rejection").crc
        Remote.transport(Enums.TransportCmd.next)
        waitFor { Remote.device.playback.state.artists.firstOrNull() == "Other 1" }
        cardPut(port, "rejection", java.awt.Color(10, 200, 90))
        waitFor { s.device.sources.getValue("rejection").aside }
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE }
        val lists = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list ") }
        link(port)
        waitFor(10_000) { Remote.phase == Phase.LIVE && ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list ") } > lists }
        assertTrue("premise: the reconnect leaves this phone's own photo held aside", s.device.sources.getValue("rejection").aside)
        val q = s.block(block, "rejection")
        assertTrue(q.crc != own)
        assertEquals(notFound, s.askBlock(q))
        assertEquals(setOf(q.crc!!), (blocks().single() as ArtBlocks.Block).crcs)
        runCatching { waitFor(10_000) { "rejection" !in s.device.stored && "rejection" !in s.device.sources } }.getOrElse { throw AssertionError("the asked photo is still on the card; sim: $lines", it) }
        Remote.queueOp(Enums.QueueCmd.playAt, 0, null, emptyList())
        runCatching { waitFor(10_000) { s.device.sources["rejection"]?.let { it.crc == own && !it.aside } == true } }.getOrElse { throw AssertionError("this phone's own photo is not shown; sim: $lines", it) }
    }

    private fun unitPhoto(): UnitPhoto? {
        var answered = false
        var got: UnitPhoto? = null
        Remote.unitPhoto {
            got = it
            answered = true
        }
        waitFor(10_000) { answered }
        return got
    }

    @Test
    fun aHeldUnitPhotoIsReadFromAFreshListingAndItsBlockRecordsTheFreshCrcAndTheNextRunDeletesIt() {
        val (s, _) = rejection(art = "card-art=2@tool:mismatch")
        assertEquals("premise: the session listing holds the photo with no crc", 0L, s.device.stored.getValue("rejection").crc)
        s.device.cardWrite("rejection", picture(240, 320, java.awt.Color(10, 200, 90)))
        val fresh = s.device.stored.getValue("rejection").crc
        assertTrue("premise: the unit lists a crc for it now", fresh != 0L)
        val p = checkNotNull(unitPhoto())
        assertEquals("rejection", p.name)
        assertEquals("REJECTION", p.artist.name)
        assertTrue("the fresh listing shows the crc, so block image is offered", p.drawn)
        Remote.blockUnit(p.name, p.mbid)
        waitFor { blocks().isNotEmpty() }
        val r = blocks().single() as ArtBlocks.Block
        assertEquals(rejectionKey, r.key)
        assertEquals("", r.source)
        assertEquals(setOf(fresh), r.crcs)
        waitFor(10_000) { "deleted name=rejection" in lines }
    }

    @Test
    fun anUndrawnUnitPhotoOffersNoBlockAndABlockOfItWritesNothing() {
        rejection(art = "card-art=2@tool:mismatch")
        val p = checkNotNull(unitPhoto())
        assertFalse(p.drawn)
        Remote.blockUnit(p.name, p.mbid)
        assertTrue(blocks().isEmpty())
        assertEquals(1, logged("art block unit photo rejection not listed"))
    }

    @Test
    fun aBlockedPhonePhotoOfThePlayingArtistLeavesTheUnitPhotoOffered() {
        cache().putHit(ArtCache.Entry(rejectionKey, "REJECTION", null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/r.jpg", 1, "File:R.jpg"), jpeg(java.awt.Color(30, 60, 200)))
        val a = Remote.artist(app, http)
        val e = a.withSha(checkNotNull(a.cache.hit(rejectionKey)))
        a.blocks.add(ArtBlocks.Block(e.key, e.mbid, e.source, a.imageId(e), e.sha, e.name, System.currentTimeMillis()))
        a.blocks.save()
        assertTrue("premise: the phone photo is blocked and still a candidate", a.blocked(e) && a.candidates("REJECTION", null).isNotEmpty())
        rejection()
        val p = checkNotNull(unitPhoto())
        assertEquals("rejection", p.name)
        assertTrue("the hold offers block image", p.drawn)
    }

    @Test
    fun aUnitPhotoBlockedAgainOnAnotherCardReArmsItsOneRecordForThisUnitAndIsDeletedThere() {
        val (s, _) = rejection()
        val a = Remote.artist(app, http)
        val dev = checkNotNull(Remote.linkSpec)
        val record = { a.blocks.records().single() as ArtBlocks.Block }
        val first = s.device.stored.getValue("rejection")
        val p = checkNotNull(unitPhoto())
        Remote.blockUnit(p.name, p.mbid)
        waitFor(10_000) { "deleted name=rejection" in lines && dev in record().applied }
        val was = record()
        s.insert("b")
        waitFor(10_000) { ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("art list 0 kept 0 in ") } }
        s.device.cardWrite("rejection", first.bytes)
        assertEquals("premise: the second card holds the same bytes", first.crc, s.device.stored.getValue("rejection").crc)
        val again = checkNotNull(unitPhoto())
        assertTrue("premise: the hold offers block image on the second card", again.drawn)
        waitFor { Remote.artIdle }
        val held = CountDownLatch(1)
        Remote.forgetting = { held.await(30, TimeUnit.SECONDS) }
        Remote.blockUnit(again.name, again.mbid)
        waitFor { logged("art block unit photo rejection again") == 1 }
        val armed = record()
        assertFalse("the tap re-arms the record for this unit", dev in armed.applied)
        assertEquals(was.applied - dev, armed.applied)
        assertTrue(first.crc in armed.crcs)
        assertTrue("the re-armed record carries the tap's time", armed.at > was.at)
        assertEquals(1, logged("art block unit photo rejection again"))
        held.countDown()
        waitFor(10_000) { lines.count { it == "deleted name=rejection" } == 2 && dev in record().applied }
        assertFalse(s.device.stored.containsKey("rejection"))
        assertEquals(0, logged("art block unit photo rejection already recorded"))
        assertEquals(1, blocks().size)
    }

    @Test
    fun aWrongArtistPhonePhotoOfThePlayingArtistLeavesTheUnitPhotoOffered() {
        val m = "5d2c1b0a-9f8e-4d7c-a6b5-c4d3e2f1a0b9"
        cache().putHit(ArtCache.Entry(m, "REJECTION", m, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/w.jpg", 1, "File:W.jpg", resolvedBy = "REJECTION"), jpeg(java.awt.Color(200, 60, 30)))
        val a = Remote.artist(app, http)
        val e = checkNotNull(a.cache.hit(m))
        a.blocks.add(ArtBlocks.Reject(e.key, e.mbid, a.resolvedBy(e), e.name, System.currentTimeMillis()))
        a.blocks.save()
        assertTrue("premise: the phone photo is rejected, not blocked, and still a candidate", !a.blocked(e) && m in a.blocks.rejected(a.resolvedBy(e)) && a.candidates("REJECTION", null).isNotEmpty())
        rejection()
        val p = checkNotNull(unitPhoto())
        assertEquals("rejection", p.name)
        assertTrue("the hold offers block image", p.drawn)
    }

    @Test
    fun aPhoneCandidateForThePlayingArtistLeavesTheUnitPhotoUnoffered() {
        cache().putHit(ArtCache.Entry(rejectionKey, "REJECTION", null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/r.jpg", 1, "File:R.jpg"), jpeg(java.awt.Color(30, 60, 200)))
        rejection()
        assertNull(unitPhoto())
    }

    private fun twoArtists() = Library(listOf(Library.track("Kagura Nana, REJECTION", "A", "One", 1, 200_000, albumArtist = "Various")))

    @Test
    fun theUnitPhotoOfferedIsTheFirstTagArtistsWithNoPhoneCandidate() {
        rejection(twoArtists(), listed = 2)
        assertEquals("Kagura Nana", unitPhoto()?.name)
    }

    @Test
    fun aPhoneCandidateForTheFirstTagArtistOffersTheSecondsUnitPhoto() {
        cache().putHit(ArtCache.Entry("name:${Names.fold("Kagura Nana")}", "Kagura Nana", null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/k.jpg", 1, "File:K.jpg"), jpeg(java.awt.Color(30, 60, 200)))
        rejection(twoArtists(), listed = 2)
        assertEquals("REJECTION", unitPhoto()?.name)
    }

    @Test
    fun aUnitPhotoListedUnderAnotherNameIsFoundByTheTrackMbid() {
        val m = "0b3a2c4d-1e2f-4a5b-8c6d-7e8f9a0b1c2d"
        val (s, _) = rejection(rejectionLib(m), art = null, listed = 0)
        s.device.cardWrite("Rejection Official", picture(240, 320, java.awt.Color(10, 200, 90)), m)
        val p = checkNotNull(unitPhoto())
        assertEquals("Rejection Official", p.name)
        assertEquals(m, p.mbid)
        assertEquals("REJECTION", p.artist.name)
    }

    @Test
    fun twoBlockTapsOnOneUnitPhotoWriteOneRecord() {
        rejection()
        val p = checkNotNull(unitPhoto())
        val held = CountDownLatch(1)
        Remote.forgetting = { held.await(30, TimeUnit.SECONDS) }
        Remote.clearArt(Sources.DEEZER)
        Remote.blockUnit(p.name, p.mbid)
        Remote.blockUnit(p.name, p.mbid)
        held.countDown()
        waitFor { logged("art block unit photo rejection already recorded") == 1 }
        assertEquals(1, blocks().size)
        waitFor(10_000) { "deleted name=rejection" in lines }
        assertEquals(1, blocks().size)
    }

    @Test
    fun aUnitPhotoBlockRecordsOffTheTapThread() {
        rejection()
        val p = checkNotNull(unitPhoto())
        val held = CountDownLatch(1)
        Remote.forgetting = { held.await(30, TimeUnit.SECONDS) }
        Remote.clearArt(Sources.DEEZER)
        Remote.blockUnit(p.name, p.mbid)
        assertTrue(blocks().isEmpty())
        held.countDown()
        waitFor { blocks().size == 1 }
        waitFor(10_000) { "deleted name=rejection" in lines }
    }

    private fun strangerSetAside(lookup: Http): Int {
        app.getSharedPreferences(Main.ART_PREFS, android.content.Context.MODE_PRIVATE).edit().putInt("defaults", 2).putString("order", "commons,theaudiodb,fanarttv,discogs,youtube,deezer").putBoolean("theaudiodb", true).putBoolean("discogs", false).putBoolean("fanarttv", false).putBoolean("deezer", false).putBoolean("youtube", false).commit()
        Remote.artist(app, lookup)
        val s = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), rejectionLib())
        sims += s
        Remote.shown(true)
        val port = s.listen(0)
        val c = link(port)
        waitFor(10_000) { Remote.phase == Phase.LIVE && Remote.artIdle }
        sourcePut(port, "Stranger", java.awt.Color(200, 10, 90))
        cardPut(port, "Stranger", java.awt.Color(90, 10, 200))
        waitFor { s.device.sources.getValue("stranger").aside }
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE && Remote.artIdle }
        return port
    }

    private fun lists() = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list ") }

    @Test
    fun aUnitPhotoBlockWhoseNameRewriteFailsLogsAndRecordsNothing() {
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        val looking = CountDownLatch(1)
        val hold = CountDownLatch(1)
        val port = strangerSetAside(Http { url, h ->
            if (armed.get()) {
                looking.countDown()
                hold.await(30, TimeUnit.SECONDS)
            }
            http.get(url, h)
        })
        try {
            Remote.artist(app, http).cache.apply {
                drop(rejectionKey)
                forgetName("REJECTION")
            }
            armed.set(true)
            val walks = lists()
            link(port)
            assertTrue("premise: the relink's pass waits in a lookup after its walk", looking.await(10, TimeUnit.SECONDS))
            assertTrue(lists() > walks)
            val names = File(art(), "names.properties")
            without(names, ".kana")
            val tmp = jam(names)
            Remote.resetArtist()
            Remote.artist(app, http)
            Remote.blockUnit("Stranger", null)
            waitFor { logged("art block unit photo Stranger not saved: write ${tmp.name}") == 1 }
            assertTrue(blocks().isEmpty())
        } finally {
            hold.countDown()
        }
    }

    @Test
    fun aUnitBlockWhoseOwnTestCannotReadTheCacheLeavesTheHeldSourceCrcOut() {
        ArtCache(File(app.filesDir, "art")).putHit(ArtCache.Entry(rejectionKey, "REJECTION", null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/r.jpg", 1, "File:R.jpg"), jpeg(java.awt.Color(30, 60, 200)))
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }), rejectionLib())
        sims += s
        Remote.shown(true)
        val port = s.listen(0)
        val c = link(port)
        waitFor(10_000) { s.device.sources.values.any { ArtKey.fold(it.name) == "rejection" } }
        val own = s.device.sources.values.single().crc
        cardPut(port, "rejection", java.awt.Color(10, 200, 90))
        waitFor { s.device.sources.values.single().aside }
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE && Remote.artIdle }
        Remote.resetArtist()
        assertTrue(File(app.filesDir, "artsent.tsv").delete())
        val meta = cacheFile(art(), rejectionKey, ".meta")
        without(meta, "renders")
        jam(meta)
        Remote.artist(app, http)
        val walks = lists()
        link(port)
        waitFor(10_000) { Remote.phase == Phase.LIVE && lists() > walks }
        val q = s.block(block, "rejection")
        assertTrue("premise: the asked crc is the card photo's", q.crc != own)
        assertEquals(notFound, s.askBlock(q))
        assertEquals(setOf(q.crc!!), (blocks().single() as ArtBlocks.Block).crcs)
        assertTrue(logged("art crcs REJECTION not saved: write ${meta.name}.tmp") > 0)
    }

    private val utadaKey = "name:${Names.fold(utadaEn)}"

    private fun other() = ArtCache.Entry(utadaKey, utadaEn, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/b.jpg", 2, "File:B.jpg")

    private fun lists(kept: Int) = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art list 1 kept $kept in ") }

    private fun relisted(change: () -> Unit, kept: Int): Int {
        val name = utadaEn
        cache().putHit(ArtCache.Entry(utadaKey, name, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/a.jpg", 1, "File:A.jpg"), jpeg())
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }))
        sims += s
        val port = s.listen(0)
        Remote.shown(true)
        val c = link(port)
        val sent = File(app.filesDir, "artsent.tsv")
        waitFor(10_000) { Remote.phase == Phase.LIVE && s.device.sources.values.any { it.name == name } && sent.isFile && sent.readText().startsWith("${ArtKey.fold(name)}\t") }
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE }
        val before = s.device.fulls.count { it.first == name }
        val runs = ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art current ") }
        val walks = lists(kept)
        change()
        link(port)
        waitFor(10_000) { lists(kept) > walks && ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("art current ") } > runs }
        return s.device.fulls.count { it.first == name } - before
    }

    @Test
    fun withTheCacheGoneThePhotoThisInstallSentIsItsOwnByItsRow() {
        val added = relisted({
            val a = Remote.artist(app, http)
            a.forget(utadaKey)
            a.cache.putHit(other(), jpeg(java.awt.Color(20, 160, 60)))
        }, kept = 0)
        assertTrue(added > 0)
    }

    @Test
    fun withTheRowsGoneThePhotoTheCacheHoldsIsItsOwn() {
        val added = relisted({
            Remote.resetArtist()
            assertTrue(File(app.filesDir, "artsent.tsv").delete())
            Remote.artist(app, http)
        }, kept = 0)
        assertTrue(added > 0)
    }

    @Test
    fun aReinstallWithNoRowsKeepsEveryListedPhoto() {
        val added = relisted({
            Remote.resetArtist()
            assertTrue(File(app.filesDir, "artsent.tsv").delete())
            assertTrue(File(app.filesDir, "art").deleteRecursively())
            cache().putHit(other(), jpeg(java.awt.Color(20, 160, 60)))
            Remote.artist(app, http)
        }, kept = 1)
        assertEquals(0, added)
    }

    private fun cropRelisted(change: () -> Unit, kept: Int) {
        Remote.phoneA2dp = { true }
        val name = utadaEn
        cache().putHit(ArtCache.Entry(utadaKey, name, null, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/a.jpg", 1, "File:A.jpg"), jpeg())
        Remote.artist(app, http)
        val s = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = File(app.cacheDir, "img").apply { deleteRecursively() }))
        sims += s
        val port = s.listen(0)
        Remote.shown(true)
        val c = link(port)
        val sent = File(app.filesDir, "artsent.tsv")
        waitFor(10_000) { Remote.phase == Phase.LIVE && s.device.stored.values.any { it.name == name } && sent.isFile && sent.readText().startsWith("${ArtKey.fold(name)}\t") }
        assertTrue("premise: a crop went, no source", s.device.sources.values.none { it.name == name })
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE }
        Remote.resetArtist()
        assertTrue(sent.delete())
        change()
        Remote.artist(app, http)
        val walks = lists(kept)
        link(port)
        waitFor(10_000) { lists(kept) > walks }
    }

    @Test
    fun withTheRowsGoneACropThePhoneSentIsItsOwnByTheCachesCrcs() = cropRelisted({}, 0)

    @Test
    fun aCrcsFillThatFailsIsLoggedAndTheCropIsKeptAsAnotherPhones() {
        val meta = cacheFile(art(), utadaKey, ".meta")
        cropRelisted({
            without(meta, "renders")
            jam(meta)
        }, 1)
        assertTrue(logged("art crcs $utadaEn not saved: write ${meta.name}.tmp") > 0)
    }

    private fun deleted(name: String) = lines.contains("deleted name=$name")
}
