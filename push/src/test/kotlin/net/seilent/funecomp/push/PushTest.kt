package net.seilent.funecomp.push

import net.seilent.funecomp.link.ImagePush
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.TcpTransport
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Device
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funekit.artist.Art
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtistArt
import net.seilent.funekit.artist.AwtCodec
import net.seilent.funekit.artist.Backdrop
import net.seilent.funekit.artist.Clock
import net.seilent.funekit.artist.Cond
import net.seilent.funekit.artist.Credit
import net.seilent.funekit.artist.FakeTime
import net.seilent.funekit.artist.Fixtures
import net.seilent.funekit.artist.Images
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.ParkCond
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.artist.TEST_AGENT
import net.seilent.funekit.artist.Wikimedia
import net.seilent.funekit.core.ArtKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

class PushTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sims = ArrayList<Sim>()
    private val sessions = ArrayList<Session>()

    @After
    fun tearDown() {
        sessions.forEach { it.close("done") }
        sims.forEach { it.stop() }
    }

    private fun sim(vararg faults: String, board: String = "ap80", minor: Int = Proto.minor): Pair<Sim, Int> {
        val s = Sim(Options(Board.of(board), Faults(faults.toList()), 30_000, 5_000, 5_000, minor = minor))
        sims += s
        return s to s.listen(0)
    }

    private fun session(port: Int): Session {
        val ready = CountDownLatch(1)
        val s = Session(TcpTransport("127.0.0.1", port), object : Session.Listener {
            override fun onHello(hello: HelloReply) = ready.countDown()
        }, Session.Config("test"))
        sessions += s
        Thread { s.run() }.apply { isDaemon = true }.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        return s
    }

    private fun noise(w: Int, h: Int, seed: Long) = Backdrop.render(AwtCodec(), Images.png(Images.noise(w, h, seed)), w, h)!!

    private fun art(name: String, jpeg: ByteArray, w: Int, h: Int) = Art(jpeg, w, h, name, null, "test", null)

    @Test
    fun v1GetsItsOwnSize() {
        val (sim, port) = sim(board = "v1")
        val s = session(port)
        val sizes = ArrayList<Pair<Int, Int>>()
        val r = ArtPusher(s, { n, _, w, h ->
            sizes += w to h
            art(n, noise(w, h, 3), w, h)
        }) { true }.run(listOf("Mili" to null))
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf(240 to 320), sizes)
        assertTrue(sim.device.stored.containsKey("mili"))
    }

    @Test
    fun closedGateLooksUpButPushesNothing() {
        val (sim, port) = sim()
        val s = session(port)
        val looked = ArrayList<String>()
        val r = ArtPusher(s, { n, _, w, h ->
            looked += n
            art(n, noise(w, h, 2), w, h)
        }) { false }.run(listOf("Ado" to null, "Mili" to null))
        assertEquals(ArtPusher.Stop.GATE, r.stop)
        assertEquals(listOf("Ado", "Mili"), looked)
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun aChangedTriggerStopsAtTheNextArtist() {
        val (sim, port) = sim()
        val s = session(port)
        var keep = true
        val r = ArtPusher(s, { n, _, w, h ->
            keep = false
            art(n, noise(w, h, 3), w, h)
        }, { keep }) { true }.run(listOf("Ado" to null, "Mili" to null))
        assertEquals(ArtPusher.Stop.PREEMPTED, r.stop)
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun gateClosingDuringTheLookupStopsBeforeThePush() {
        val (sim, port) = sim()
        val s = session(port)
        var open = true
        val r = ArtPusher(s, { n, _, w, h ->
            open = false
            art(n, noise(w, h, 4), w, h)
        }) { open }.run(listOf("Ado" to null, "Mili" to null))
        assertEquals(ArtPusher.Stop.GATE, r.stop)
        assertTrue(r.pushed.isEmpty())
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun gateClosingMidPushStopsAndThePartialResumesLater() {
        val (sim, port) = sim()
        val s = session(port)
        val img = noise(360, 480, 6)
        var chunks = 0
        val lookup = { n: String, _: String?, w: Int, h: Int -> art(n, img, w, h) }
        val r = ArtPusher(s, lookup) { chunks++ < 4 }.run(listOf("Ado" to null))
        assertEquals(ArtPusher.Stop.GATE, r.stop)
        assertTrue(sim.device.stored.isEmpty())
        val again = ArtPusher(s, lookup) { true }.run(listOf("Ado" to null))
        assertEquals(ArtPusher.Stop.DONE, again.stop)
        assertTrue("from ${again.pushed["Ado"]}", again.pushed.getValue("Ado") > 0)
        assertEquals(CRC32().apply { update(img) }.value, sim.device.stored.getValue("ado").crc)
    }

    @Test
    fun aCardAbortOrACardRefusalEndsTheRunAbortedWithNoArtistRetry() {
        for ((fault, minor) in listOf("card-run=60000+0@img:1" to 15, "card-run=60000+0@0" to 15, "card-run=60000+0@img:1" to 14, "busy=IMG_BEGIN:5" to 15)) {
            val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
            val sim = Sim(Options(Board.of("ap80"), Faults(listOf(fault)), 30_000, 5_000, 5_000, log = { lines += it }, minor = minor))
            sims += sim
            val s = session(sim.listen(0))
            val looked = ArrayList<String>()
            val r = ArtPusher(s, { n, _, w, h -> looked += n; art(n, noise(w, h, 3), w, h) }) { true }.run(listOf("Ado" to null, "Eve" to null))
            assertEquals("$fault $minor", ArtPusher.Stop.ABORTED, r.stop)
            assertEquals("$fault $minor", listOf("Ado"), looked)
            assertEquals("$fault $minor", 1, lines.count { "rx IMG_BEGIN" in it })
            assertTrue(sim.device.stored.isEmpty())
        }
    }

    @Test
    fun rejectedImageSkipsThatArtistOnly() {
        val (sim, port) = sim()
        val s = session(port)
        val r = ArtPusher(s, { n, _, w, h ->
            if (n == "Bad") art(n, noise(256, 320, 1), w, h) else art(n, noise(w, h, 2), w, h)
        }) { true }.run(listOf("Bad" to null, "Good" to null))
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf("Bad"), r.failed)
        assertEquals(listOf("Good"), r.pushed.keys.toList())
        assertEquals(setOf("good"), sim.device.stored.keys)
    }

    @Test
    fun lookupCrashSkipsThatArtistOnly() {
        val (_, port) = sim()
        val s = session(port)
        val r = ArtPusher(s, { n, _, w, h ->
            if (n == "Bad") throw IllegalStateException("decoder") else art(n, noise(w, h, 2), w, h)
        }) { true }.run(listOf("Bad" to null, "Good" to null))
        assertEquals(listOf("Bad"), r.failed)
        assertEquals(listOf("Good"), r.pushed.keys.toList())
    }

    @Test
    fun interruptDuringTheLookupStopsTheRun() {
        val (sim, port) = sim()
        val s = session(port)
        val looked = ArrayList<String>()
        val time = FakeTime()
        val lookup = ArtistArt(Fixtures(), AwtCodec(), ArtCache(tmp.newFolder()), { Sources.COMMONS }, TEST_AGENT, { time.now }, object : Clock {
            override fun now() = time.now

            override fun park(until: Long) = throw InterruptedException("sleep")

            override fun condition(): Cond = ParkCond(this)
        })
        var thrown: Throwable? = null
        val t = Thread {
            try {
                ArtPusher(s, { n, m, w, h ->
                    looked += n
                    lookup.get(n, m, w, h)
                }) { true }.run(listOf("宇多田ヒカル" to null, "Radiohead" to null))
            } catch (e: Throwable) {
                thrown = e
            }
        }
        t.start()
        t.join(10_000)
        assertTrue(thrown is InterruptedException)
        assertEquals(listOf("宇多田ヒカル"), looked)
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun storedSkipIsByFoldedNameAndTheDeviceAnswersCaseVariants() {
        val (_, port) = sim()
        val s = session(port)
        val img = noise(360, 480, 8)
        var lookups = 0
        val lookup = { n: String, _: String?, w: Int, h: Int ->
            lookups++
            art(n, img, w, h)
        }
        ArtPusher(s, lookup) { true }.run(listOf("Sigur Rós" to null))
        val have = ArtPusher(s, lookup) { true }.stored()!!
        assertEquals(setOf(ArtKey.fold("Sigur Rós")), have)
        val r = ArtPusher(s, lookup) { true }.run(listOf("Sigur Rós" to null, "SIGUR RÓS" to null), have)
        assertEquals(listOf("Sigur Rós", "SIGUR RÓS"), r.stored)
        assertEquals("one lookup per folded name", 1, lookups)
        val v = ArtPusher(s, lookup) { true }.run(listOf("SIGUR RÓS" to null))
        assertEquals("the device answers a case variant as stored", listOf("SIGUR RÓS"), v.stored)
        assertEquals(2, lookups)
    }

    @Test
    fun pushResumesAfterTheLinkDropsMidImage() {
        val (sim, port) = sim("drop-after-bytes=131072")
        val img = noise(360, 480, 5)
        assertTrue("${img.size}", img.size > 140_000)
        val lookup = { n: String, _: String?, w: Int, h: Int -> art(n, img, w, h) }
        val first = ArtPusher(session(port), lookup) { true }.run(listOf("Sigur Rós" to null))
        assertEquals(ArtPusher.Stop.CLOSED, first.stop)
        assertTrue(sim.device.stored.isEmpty())
        var from = 0L
        var stop = ArtPusher.Stop.CLOSED
        repeat(4) {
            if (stop == ArtPusher.Stop.DONE) return@repeat
            val r = ArtPusher(session(port), lookup) { true }.run(listOf("Sigur Rós" to null))
            stop = r.stop
            r.pushed["Sigur Rós"]?.let { from = it }
        }
        assertEquals(ArtPusher.Stop.DONE, stop)
        assertTrue("resumed from $from", from > 0)
        assertEquals(CRC32().apply { update(img) }.value, sim.device.stored.getValue("sigur rós").crc)
    }

    @Test
    fun prefixCrcMismatchRestartsAtZero() {
        val (sim, port) = sim()
        val img = noise(360, 480, 9)
        val crc = CRC32().apply { update(img) }.value
        val s = session(port)
        val begin = s.call(Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, "Ichiko Aoba", null, img.size.toLong(), crc, 360, 480))
        assertTrue(begin is Session.Result.Ok)
        val chunk = s.hello!!.maxPayload - 16
        val junk = ByteArray(chunk * 3) { 0x55 }
        for (i in 0 until 3) assertTrue(s.push(Msg.IMG_DATA, Req.imgData(i.toLong() * chunk, junk.copyOfRange(i * chunk, (i + 1) * chunk))))
        assertTrue(s.call(Msg.IMG_LIST, Req.imgList(0, 10)) is Session.Result.Ok)
        val r = ImagePush(s, "Ichiko Aoba", null, img, 360, 480).run()
        assertTrue("got $r", r is ImagePush.Outcome.Done)
        assertEquals(0L, (r as ImagePush.Outcome.Done).from)
        assertEquals(crc, sim.device.stored.getValue("ichiko aoba").crc)
    }

    @Test
    fun aPushTheUnitTookIsReportedAsDoneAndAsHaveAndAFailedOrGatedOneIsNot() {
        val (sim, port) = sim()
        val s = session(port)
        val took = ArrayList<ArtPusher.Took>()
        val lookup = { n: String, _: String?, w: Int, h: Int -> Art(noise(w, h, 7), w, h, n, null, "test", null, key = "k:$n") }
        val first = ArtPusher(s, lookup, null, { true }, { true }) { took += it }.run(listOf("Ado" to null))
        assertEquals(setOf("Ado"), first.pushed.keys)
        val again = ArtPusher(s, lookup, null, { true }, { true }) { took += it }.run(listOf("Ado" to null))
        assertEquals(listOf("Ado"), again.stored)
        val crc = sim.device.stored.getValue("ado").crc
        assertEquals(listOf(Triple("Ado", "k:Ado", crc), Triple("Ado", "k:Ado", crc)), took.map { Triple(it.name, it.key, it.crc) })
        assertEquals(took[0].size, took[1].size)
        val gated = ArtPusher(s, lookup, null, { true }, { false }) { took += it }.run(listOf("Eve" to null))
        assertEquals(ArtPusher.Stop.GATE, gated.stop)
        val (_, refusing) = sim("fail=IMG_BEGIN:2")
        val failed = ArtPusher(session(refusing), lookup, null, { true }, { true }) { took += it }.run(listOf("Mili" to null))
        assertEquals(listOf("Mili"), failed.failed)
        assertEquals(2, took.size)
    }

    @Test
    fun aBeginNoSpaceSkipsThatPhotoAndTheRunGoesOn() {
        val (sim, port) = sim("fail=IMG_BEGIN:${Err.noSpace}:1")
        val r = ArtPusher(session(port), { n, _, w, h -> art(n, noise(w, h, 8), w, h) }) { true }.run(listOf("Ado" to null, "Mili" to null))
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf("Ado"), r.failed)
        assertEquals(setOf("Mili"), r.pushed.keys)
        assertEquals(setOf("mili"), sim.device.stored.keys)
    }

    @Test
    fun anEndNoSpaceEndsTheRunsDataPushes() {
        val (sim, port) = sim("fail=IMG_END:${Err.noSpace}:1")
        val r = ArtPusher(session(port), { n, _, w, h -> art(n, noise(w, h, 9), w, h) }) { true }.run(listOf("Ado" to null, "Mili" to null))
        assertTrue(ArtPusher.full(r))
        assertTrue(r.pushed.isEmpty())
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun aNoSpaceAbortFromTheUnitEndsTheRunsDataPushes() {
        val (sim, port) = sim("abort-at=1000@noSpace")
        val r = ArtPusher(session(port), { n, _, w, h -> art(n, noise(w, h, 10), w, h) }) { true }.run(listOf("Ado" to null, "Mili" to null))
        assertTrue(ArtPusher.full(r))
        assertTrue(r.aborted)
        assertTrue(r.pushed.isEmpty())
        assertEquals(listOf("Ado"), sim.device.begins.map { it.first })
    }

    @Test
    fun aNoSpaceEndOrAbortIsAFullCardAndNoOtherStopIs() {
        assertTrue(ArtPusher.full(ArtPusher.Report(ArtPusher.Stop.ABORTED, code = Enums.AbortCode.noSpace, aborted = true)))
        assertTrue(ArtPusher.full(ArtPusher.Report(ArtPusher.Stop.ABORTED, code = Err.noSpace)))
        assertFalse(ArtPusher.full(ArtPusher.Report(ArtPusher.Stop.ABORTED, code = Err.busy)))
        assertFalse(ArtPusher.full(ArtPusher.Report(ArtPusher.Stop.ABORTED, code = Enums.AbortCode.noSpace)))
        assertFalse(ArtPusher.full(ArtPusher.Report(ArtPusher.Stop.DONE)))
    }

    private fun meta(minor: Int, a: Art): Device.Meta {
        val (sim, port) = sim(minor = minor)
        ArtPusher(session(port), { _, _, _, _ -> a }) { true }.run(listOf(a.name to null))
        return sim.device.stored.values.single().meta
    }

    private fun origin(minor: Int, origin: Int?): List<Pair<String, Int?>> {
        val (sim, port) = sim(minor = minor)
        val a = art("Ado", noise(360, 480, 4), 360, 480)
        ArtPusher(session(port), { _, _, _, _ -> a }) { true }.run(listOf("Ado" to null), origin = origin)
        return sim.device.begins.toList()
    }

    @Test
    fun theImgBeginOriginGoesOutOnlyWithTheImgOriginBit() {
        assertEquals(listOf("Ado" to Enums.ImgOrigin.phone), origin(Proto.minor, Enums.ImgOrigin.phone))
        assertEquals(listOf("Ado" to Enums.ImgOrigin.library), origin(Proto.minor, Enums.ImgOrigin.library))
        assertEquals(listOf("Ado" to null), origin(Proto.minor, null))
        assertEquals(listOf("Ado" to null), origin(8, Enums.ImgOrigin.phone))
        assertEquals(null, ArtPusher.origin(Enums.Source.local))
        assertEquals(Enums.ImgOrigin.phone, ArtPusher.origin(Enums.Source.phone))
        assertEquals(Enums.ImgOrigin.phone, ArtPusher.origin(Enums.Source.phoneFile))
        assertEquals(null, ArtPusher.origin(null))
        assertEquals(null, ArtPusher.origin(7))
    }

    @Test
    fun theImgBeginMetaGoesOutOnlyWithTheArtBlockBit() {
        val img = noise(360, 480, 3)
        val credit = Credit("Jane Doe", "CC BY 4.0", "")
        assertEquals(Device.Meta(true, "fanart.tv", "Jane Doe"), meta(Proto.minor, Art(img, 360, 480, "Ado", null, Sources.FANART_TV, credit, true)))
        assertEquals(Device.Meta(false, "commons", null), meta(Proto.minor, Art(img, 360, 480, "Ado", null, Wikimedia.SOURCE, Credit(" ", "CC BY 4.0", ""))))
        assertEquals(Device.Meta(null, null, null), meta(5, Art(img, 360, 480, "Ado", null, Sources.FANART_TV, credit, true)))
    }

    @Test
    fun thePushTagsWrongArtistOnlyUnderTheResolverName() {
        val time = FakeTime()
        val cache = ArtCache(tmp.newFolder())
        val utada = "b539e453-c4fe-47e3-8a07-8517eac74429"
        val vtuber = "空星きらめ/Sorahoshi Kirame【にじさんじ】"
        val kirame = "0e7b3c4f-1f2a-4b5c-8d6e-7f8091a2b3c4"
        fun seed(key: String, name: String, mbid: String, by: String) {
            val src = Images.jpeg(Images.photo(600, 800), 92)
            cache.putHit(ArtCache.Entry(key, name, mbid, Wikimedia.SOURCE, null, "https://upload.wikimedia.org/$name.jpg", 1, "File:$name.jpg", "", by), src)
            cache.putRendered(key, 240, 320, Backdrop.render(AwtCodec(), src, 240, 320)!!)
        }
        cache.putMbid("宇多田ヒカル", utada, time.now)
        cache.putMbid("Utada Hikaru", utada, time.now)
        seed(utada, "宇多田ヒカル", utada, "宇多田ヒカル")
        cache.putMbid(vtuber, null, time.now)
        cache.putMbid("空星きらめ", kirame, time.now)
        seed("name:${Names.fold(vtuber)}", vtuber, kirame, "空星きらめ")
        val lookup = ArtistArt(Fixtures(), AwtCodec(), cache, { Sources.COMMONS }, TEST_AGENT, { time.now }, time)
        val (sim, port) = sim(board = "v1")
        val r = ArtPusher(session(port), lookup::get) { true }.run(listOf("Utada Hikaru" to null, "宇多田ヒカル" to null, vtuber to null))
        assertEquals(3, r.pushed.size + r.stored.size)
        val stored = sim.device.stored.values.associate { it.name to it.meta.wrong }
        assertEquals(mapOf("Utada Hikaru" to false, "宇多田ヒカル" to true, vtuber to true), stored)
    }
}
