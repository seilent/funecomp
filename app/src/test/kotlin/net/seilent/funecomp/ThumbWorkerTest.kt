package net.seilent.funecomp

import net.seilent.funecomp.art.ThumbWorker
import net.seilent.funecomp.art.Thumbs
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.TcpTransport
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ThumbWorkerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val logs = CopyOnWriteArrayList<String>()
    private val told = CopyOnWriteArrayList<String>()
    private val got = CopyOnWriteArrayList<ByteArray?>()
    private var port = 0
    private var sim: Sim? = null
    private var session: Session? = null
    private var worker: ThumbWorker? = null

    @After
    fun tearDown() {
        worker?.stop()
        session?.close("done")
        sim?.stop()
    }

    private fun open(port: Int): HelloReply {
        val ready = CountDownLatch(1)
        var hello: HelloReply? = null
        val link = Session(TcpTransport("127.0.0.1", port), object : Session.Listener {
            override fun onHello(h: HelloReply) {
                hello = h
                ready.countDown()
            }
        }, Session.Config("test"))
        session = link
        Thread { link.run() }.apply { isDaemon = true }.start()
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        return hello!!
    }

    private fun covers(lib: Library) = tmp.newFolder("art").also { art ->
        val jpeg = java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (t in lib.tracks) javax.imageio.ImageIO.write(jpeg, "jpg", java.io.File(art, "${lib.albumKey(t.id)}.jpg"))
    }

    private fun fetched(): Triple<ThumbWorker, Long, String> {
        val lib = Library.synthetic()
        val art = covers(lib)
        val s = Sim(Options(Board.of("v1"), Faults(listOf("stall-ms=200")), artDir = art, log = { logs += it }))
        sim = s
        val port = s.listen(0)
        val hello = open(port)
        val worker = ThumbWorker(tmp.newFolder("thumb"), { session }).also { this.worker = it }
        hello.libRev?.let { worker.rev("tcp:127.0.0.1:$port", it) }
        worker.session()
        val track = lib.tracks.first().id
        worker.want(Thumbs.MEDIA, track, MediaLink.ART_PX, null)
        val end = System.currentTimeMillis() + 15_000
        while (logs.none { it.startsWith("art get") }) {
            check(System.currentTimeMillis() < end) { "no art get" }
            Thread.sleep(10)
        }
        worker.want(Thumbs.NOW_PLAYING, track, 667, null)
        while (worker.image(track, 667) == null) {
            check(System.currentTimeMillis() < end) { "no now playing image; media=${worker.media(track, MediaLink.ART_PX) != null} ${logs.filter { it.startsWith("art get") }}" }
            Thread.sleep(50)
        }
        return Triple(worker, track, "tcp:127.0.0.1:$port")
    }

    private fun waitFor(what: String, ms: Long = 15_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "$what: $told" }
            Thread.sleep(10)
        }
    }

    private fun failing(fault: String): Triple<ThumbWorker, Long, () -> Unit> {
        val lib = Library.synthetic()
        val s = Sim(Options(Board.of("v1"), Faults(listOf(fault)), artDir = covers(lib), log = { logs += it }))
        sim = s
        port = s.listen(0)
        val worker = ThumbWorker(tmp.newFolder("thumb"), { session }, log = { told += it }).also { this.worker = it }
        open(port).libRev?.let { worker.rev("tcp:127.0.0.1:$port", it) }
        worker.session()
        val track = lib.tracks.first().id
        val cancel = worker.cover(track, Thumbs.LARGE) { got += it }
        val failed = "thumb ${java.lang.Long.toUnsignedString(track)} px=${Thumbs.LARGE} -> failed"
        waitFor("no failed fetch") { failed in told }
        return Triple(worker, track, cancel)
    }

    @Test
    fun aThumbFetchedForTheMediaSlotAlsoReachesNowPlaying() {
        val (worker, track) = fetched()
        assertNotNull(worker.media(track, MediaLink.ART_PX))
        assertEquals(1, logs.count { it.startsWith("art get") && it.contains("offset=0 ") })
    }

    @Test
    fun aCoverFetchTheLinkDropsWaitsAndComesAfterTheReconnect() {
        val lib = Library.synthetic()
        val s = Sim(Options(Board.of("v1"), Faults(listOf("drop-on=ART_GET")), artDir = covers(lib), log = { logs += it }))
        sim = s
        val port = s.listen(0)
        val key = "tcp:127.0.0.1:$port"
        val lines = CopyOnWriteArrayList<String>()
        val worker = ThumbWorker(tmp.newFolder("thumb"), { session }, log = { lines += it }).also { this.worker = it }
        open(port).libRev?.let { worker.rev(key, it) }
        worker.session()
        val track = lib.tracks.first().id
        val got = CopyOnWriteArrayList<ByteArray?>()
        val cancel = worker.cover(track, 512) { got += it }
        val failed = "thumb ${java.lang.Long.toUnsignedString(track)} px=512 -> failed"
        val end = System.currentTimeMillis() + 15_000
        while (failed !in lines) {
            check(System.currentTimeMillis() < end) { "no dropped fetch: $lines" }
            Thread.sleep(10)
        }
        assertTrue(logs.any { it.endsWith("closed drop-on") })
        assertTrue("a fetch the link drops keeps its waiter", got.isEmpty())
        open(port).libRev?.let { worker.rev(key, it) }
        while (got.isEmpty()) {
            check(System.currentTimeMillis() < end) { "no cover after the reconnect: $lines" }
            Thread.sleep(10)
        }
        assertTrue(got.single()!!.isNotEmpty())
        worker.stop()
        cancel()
    }

    @Test
    fun aCoverFetchThatEndsWithNoAnswerWaitsForTheNextFetchOfItsKey() {
        val (worker, track) = failing("fail=ART_GET:${Err.noLibrary}:1")
        assertTrue("a fetch the unit answers noLibrary keeps its waiter", got.isEmpty())
        worker.want(Thumbs.MEDIA, track, MediaLink.ART_PX, null)
        waitFor("no cover from the media controls' fetch") { got.isNotEmpty() }
        assertTrue(got.single()!!.isNotEmpty())
    }

    @Test
    fun aCoverFetchThatEndsWithNoAnswerIsAskedAgainAtTheReconnect() {
        val (worker, _) = failing("fail=ART_GET:${Err.noLibrary}:1")
        assertTrue("premise: the waiter is kept", got.isEmpty())
        session?.close("reconnect")
        open(port).libRev?.let { worker.rev("tcp:127.0.0.1:$port", it) }
        worker.session()
        waitFor("no cover after the reconnect's rev") { got.isNotEmpty() }
        assertTrue(got.single()!!.isNotEmpty())
    }

    @Test
    fun aCoverTheUnitAnswersBusyPastItsTriesIsAskedAgainUntilTheImageComes() {
        val (_, track) = failing("busy=ART_GET:${BUSY + 1}")
        waitFor("no answer once the unit stops answering busy", (BUSY + 3) * Thumbs.BUSY_RETRY_MS) { got.isNotEmpty() }
        assertTrue(got.single()!!.isNotEmpty())
        assertEquals("each busy answer past the tries was asked again", BUSY + 1, told.count { it == "thumb ${java.lang.Long.toUnsignedString(track)} px=${Thumbs.LARGE} -> failed" })
    }

    @Test
    fun aCoverTheUnitHasNoArtForStaysNull() {
        val (worker, track) = failing("fail=ART_GET:${Err.notFound}:1")
        assertNull("a miss answers null", got.single())
        val asks = logs.count { it.contains("rx ART_GET") }
        worker.want(Thumbs.MEDIA, track, MediaLink.ART_PX, null)
        val again = CopyOnWriteArrayList<ByteArray?>()
        worker.cover(track, Thumbs.LARGE) { again += it }
        waitFor("no answer for the missed key") { again.isNotEmpty() }
        assertNull("a missed key answers null at once", again.single())
        assertEquals("a missed key asks no second ART_GET in the session", asks, logs.count { it.contains("rx ART_GET") })
        assertEquals("the first waiter got its null once", 1, got.size)
    }

    @Test
    fun aCancelledCoverWaiterGetsNothingFromALaterFetch() {
        val (worker, track, cancel) = failing("fail=ART_GET:${Err.noLibrary}:1")
        cancel()
        worker.want(Thumbs.MEDIA, track, MediaLink.ART_PX, null)
        waitFor("no media image") { worker.media(track, MediaLink.ART_PX) != null }
        assertTrue("the cancelled waiter gets nothing", got.isEmpty())
    }

    @Test
    fun aKeptAlbumCrcWhoseFileIsGoneIsAskedWithoutHaveAtOnce() {
        val lib = Library.synthetic()
        val (a, b) = lib.tracks
        val s = Sim(Options(Board.of("v1"), Faults(emptyList()), artDir = covers(lib), log = { logs += it }))
        sim = s
        port = s.listen(0)
        val dir = tmp.newFolder("thumb")
        val worker = ThumbWorker(dir, { session }, log = { told += it }).also { this.worker = it }
        open(port).libRev?.let { worker.rev("tcp:127.0.0.1:$port", it) }
        worker.session()
        worker.want(Thumbs.MEDIA, a.id, MediaLink.ART_PX, a.album)
        waitFor("no media image of the first track") { worker.media(a.id, MediaLink.ART_PX) != null }
        val crc = checkNotNull(worker.albumCrc(a.album, MediaLink.ART_PX))
        assertTrue(java.io.File(dir, "%08x.jpg".format(crc)).delete())
        worker.want(Thumbs.MEDIA, b.id, MediaLink.ART_PX, b.album)
        waitFor("no media image of the album's next track") { worker.media(b.id, MediaLink.ART_PX) != null }
        assertTrue("premise: the first ask sent the gone crc as have", "thumb ${java.lang.Long.toUnsignedString(b.id)} px=${Thumbs.LARGE} -> have" in told)
    }

    @Test
    fun aBootDropsTheDecodedImagesOnTheWorkerThread() {
        val (worker, track, key) = fetched()
        worker.boot(key)
        val end = System.currentTimeMillis() + 10_000
        while (worker.image(track, 667) != null || worker.media(track, MediaLink.ART_PX) != null) {
            check(System.currentTimeMillis() < end) { "decoded images kept after a boot" }
            Thread.sleep(20)
        }
    }

    private companion object {
        const val BUSY = 3
    }
}
