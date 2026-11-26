package net.seilent.funecomp

import net.seilent.funecomp.art.ArtWorker
import net.seilent.funecomp.art.Forward
import net.seilent.funecomp.art.Pending
import net.seilent.funecomp.link.ImagePush
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.TcpTransport
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.ImgEntry
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funecomp.push.Origins
import net.seilent.funecomp.push.Releases
import net.seilent.funecomp.push.SentLog
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.FIRST_CARD
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.PhoneLine
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.sources.ArtSources
import net.seilent.funecomp.sources.YouTubeArt
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.ui.LIB_PAGE
import net.seilent.funekit.artist.Art
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.PushLedger
import net.seilent.funekit.artist.StoreException
import net.seilent.funekit.artist.Sweep
import net.seilent.funekit.core.ArtKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

class ForwardTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sims = ArrayList<Sim>()
    private val sessions = ArrayList<Session>()
    private val lines: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
    @Volatile private var device = DeviceState()

    @After
    fun tearDown() {
        sessions.forEach { it.close("done") }
        sims.forEach { it.stop() }
    }

    private fun lib(n: Int) = Library((1..n).map { i ->
        Library.track("Artist %03d".format(i), "Album $i", "Song $i", 1, 200_000, mbids = listOf("mb-%03d".format(i)))
    })

    private fun sim(n: Int = 200, minor: Int = 1, cap: Long = Options.IMG_CAP, vararg faults: String): Pair<Sim, Int> {
        val s = Sim(
            Options(Board.of("v1"), Faults(faults.toList()), log = { lines += it }, imgDir = tmp.newFolder(), minor = minor, imgCap = cap),
            lib(n),
        )
        sims += s
        return s to s.listen(0)
    }

    private fun session(port: Int, closed: CountDownLatch = CountDownLatch(1), config: Session.Config = Session.Config("test")): Session {
        val ready = CountDownLatch(1)
        device = DeviceState()
        val s = Session(TcpTransport("127.0.0.1", port), object : Session.Listener {
            override fun onHello(hello: HelloReply) {
                synchronized(this@ForwardTest) { device = device.withHello(hello) }
                ready.countDown()
            }

            override fun onPush(type: Int, body: Node) {
                synchronized(this@ForwardTest) { device = device.reduce(type, body, System.nanoTime() / 1_000_000) }
            }

            override fun onClosed(reason: String) = closed.countDown()
        }, config)
        sessions += s
        Thread { s.run() }.apply { isDaemon = true }.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        val end = System.nanoTime() + 5_000_000_000L
        while (device.playback.state.slots == null && System.nanoTime() < end) Thread.sleep(10)
        return s
    }

    private fun jpeg(w: Int, h: Int, size: Int = 2000): ByteArray {
        val head = byteArrayOf(-1, -40, -1, -64, 0, 17, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1)
        return ByteArray(size).also { head.copyInto(it); it[size - 2] = -1; it[size - 1] = -39 }
    }

    private class Lookups {
        val names: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val library: MutableList<Pair<String, Boolean>> = java.util.concurrent.CopyOnWriteArrayList()
        var gates = 0
    }

    private class Kept(@Volatile var holds: Boolean = true) : Forward.Marks {
        override fun begin() {}
        override fun mark(): Any = Unit
        override fun holds(mark: Any) = holds
    }

    private fun forward(
        looked: Lookups,
        sweeping: () -> Boolean = { true },
        retagging: () -> Boolean = { true },
        breaker: Sweep.Breaker = Sweep.Breaker({ 0L }),
        fail: Boolean = false,
        store: Boolean = false,
        missing: (String) -> Boolean = { false },
        marks: Forward.Marks? = null,
        blocks: Forward.Blocks? = null,
        log: (String) -> Unit = {},
        onLibGet: (Session) -> Unit = {},
        known: (String, String?) -> Boolean = { _, _ -> true },
        gate: () -> Boolean = { true },
        pending: Pending? = null,
        phoneGate: () -> Boolean = { false },
        cardDown: () -> Boolean = { false },
        upgrades: Forward.Upgrades? = null,
        version: (String) -> Int = { 0 },
        looking: () -> Boolean = { true },
        evicts: (String?) -> Boolean = { false },
        mine: (String, String?, Set<Long>) -> Boolean = { _, _, _ -> true },
        picked: () -> (String, String?) -> Boolean = { { _, _ -> false } },
    ) = Forward(
        { device },
        { n, m, w, h, library ->
            looked.names += n
            looked.library += n to library
            if (store) throw StoreException("write x.meta.tmp")
            if (fail) throw IOException("http 403: x")
            if (missing(n)) null else Art(jpeg(w, h, 2000 + version(n)), w, h, n, m, "test", null)
        },
        {
            looked.gates++
            gate()
        },
        { sweeping() && !breaker.open },
        retagging,
        { s, offset, rev ->
            onLibGet(s)
            val snap = device.lib.keyed(Enums.View.artists)
            s.call(Msg.LIB_GET, Req.libGet(Enums.View.artists, "", offset, LIB_PAGE, rev.takeUnless { snap }, rev.takeIf { snap }))
        },
        breaker,
        marks = marks,
        blocks = blocks,
        cached = known,
        cardDown = cardDown,
        pending = pending,
        phoneGate = phoneGate,
        upgrades = upgrades,
        looking = looking,
        evicts = evicts,
        mine = mine,
        picked = picked,
        log = log,
    )

    private class Ups(@Volatile var open: Boolean, val due: List<String>, val replace: Set<String> = emptySet(), val store: Set<String> = emptySet()) : Forward.Upgrades {
        val ran: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val done = Collections.synchronizedSet(HashSet<String>())
        override fun due() = due.filter { it !in done }.map { it to null }
        val ats = java.util.concurrent.ConcurrentHashMap<String, Long>()
        override fun run(name: String, mbid: String?, w: Int, h: Int): Forward.Upgraded? {
            if (!done.add(name)) return null
            ran += name
            if (name in store) throw StoreException("write x.meta.tmp")
            if (name in replace) ats[name] = 1
            return Forward.Upgraded(name in replace, 1000, name, 1)
        }
        override fun open() = open
        override fun at(key: String) = ats[key]
    }

    private val books = Session.Config("test", features = Groups.mask("books"))

    private fun stores() = synchronized(lines) { lines.filter { it.startsWith("stored name=") } }.map { it.removePrefix("stored name=").substringBefore(" mbid=") }

    @Test
    fun aTimedOutQueuePageIsAskedAgain() {
        val (_, port) = sim(10, 1, Options.IMG_CAP, "mute=QUEUE_OP:1")
        val looked = Lookups()
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val r = forward(looked, sweeping = { false }, log = { logs += it }).run(session(port, config = Session.Config("test", requestTimeoutMs = 500))) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf("art queue page 1 5 try 1 -> timeout", "art queue page 1 5 try 2 -> ok"), logs.filter { it.startsWith("art queue page") })
        assertEquals((1..6).map { "Artist %03d".format(it) }, looked.names.take(6))
    }

    @Test
    fun theArtistSweepReadsEveryRowOfACutPage() {
        val s = Sim(
            Options(Board.of("v1"), Faults(listOf("lib-cut=1")), log = { lines += it }, imgDir = tmp.newFolder(), minor = 1),
            Library((1..200).map { i -> Library.track("Artist %03d ".format(i) + "x".repeat(150), "Album $i", "Song $i", 1, 200_000, mbids = listOf("mb-%03d".format(i))) }),
        )
        sims += s
        val r = forward(Lookups()).run(session(s.listen(0))) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(200, s.device.stored.size)
    }

    @Test
    fun currentThenQueueThenTheLibraryEachPushedOnce() {
        val (sim, port) = sim()
        val looked = Lookups()
        val r = forward(looked).run(session(port)) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals((1..6).map { "Artist %03d".format(it) }, looked.names.take(6))
        assertEquals(200, sim.device.stored.size)
        assertEquals(200, stores().size)
        assertEquals(200, stores().toSet().size)
        assertTrue(lines.any { it.startsWith("stored name=Artist 002 mbid=mb-002") })
    }

    @Test
    fun aBookStatePushesNothingForItsAuthor() {
        val (sim, port) = sim(30, 21, Options.IMG_CAP, "bookplay")
        val looked = Lookups()
        val s = session(port, config = books)
        assertEquals(true, device.playback.state.book)
        val r = forward(looked).run(s) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertFalse("Natsume Soseki" in looked.names)
        assertTrue(sim.device.stored.keys.none { "soseki" in it })
        assertEquals(30, sim.device.stored.size)
    }

    @Test
    fun aBookQueueItemIsNotPushedAndAMusicItemAfterItIs() {
        val (sim, port) = sim(30, 21, Options.IMG_CAP, "bookplay")
        val looked = Lookups()
        val s = session(port, config = books)
        assertTrue(s.call(Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.add, tracks = listOf(sim.device.lib.tracks[0].id))) is Session.Result.Ok)
        val end = System.nanoTime() + 5_000_000_000L
        while (device.playback.state.slots != 6L && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(6L, device.playback.state.slots)
        val r = forward(looked, sweeping = { false }).run(s) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf("Artist 001"), looked.names)
    }

    @Test
    fun withNothingOnTheCurrentAndQueueStagesRunAndThePendingUpgradesAndTheSweepDoNot() {
        val (sim, port) = sim(30)
        val looked = Lookups()
        var listings = 0
        val ups = Ups(true, (1..30).map { "Artist %03d".format(it) })
        val r = forward(looked, onLibGet = { listings++ }, upgrades = ups, looking = { false }).run(session(port)) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertFalse(r.complete)
        assertEquals(0, listings)
        assertEquals((1..6).map { "Artist %03d".format(it) }, ups.ran.sorted())
        assertEquals((1..6).map { "Artist %03d".format(it) }, stores().sorted())
        assertEquals(6, sim.device.stored.size)
    }

    @Test
    fun theCurrentAndQueueArtistsUpgradeOnAnyNetworkAndTheRestOnlyWhenOpen() {
        val (_, port) = sim(30)
        val s = session(port)
        val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val ups = Ups(false, (1..30).map { "Artist %03d".format(it) })
        assertEquals(ArtPusher.Stop.DONE, forward(Lookups(), upgrades = ups, log = { logged += it }).run(s) { true }.stop)
        assertEquals((1..6).map { "Artist %03d".format(it) }, ups.ran.sorted())
        assertTrue(logged.contains("art upgrade 6 of 6 6000"))
        ups.open = true
        forward(Lookups(), upgrades = ups).run(s) { true }
        assertEquals((1..30).map { "Artist %03d".format(it) }, ups.ran.sorted())
    }

    @Test
    fun aBookAuthorIsNotAmongTheCurrentAndQueueUpgrades() {
        val (_, port) = sim(30, 21, Options.IMG_CAP, "bookplay")
        val s = session(port, config = books)
        val ups = Ups(false, listOf("Natsume Soseki") + (1..30).map { "Artist %03d".format(it) })
        assertEquals(ArtPusher.Stop.DONE, forward(Lookups(), sweeping = { false }, upgrades = ups).run(s) { true }.stop)
        assertEquals(emptyList<String>(), ups.ran.toList())
    }

    @Test
    fun aReplacedPhotoIsPushedAgain() {
        val (sim, port) = sim(30)
        val s = session(port)
        val versions = HashMap<String, Int>()
        val ups = Ups(true, listOf("Artist 001", "Artist 020"), setOf("Artist 001", "Artist 020"))
        val f = forward(Lookups(), upgrades = object : Forward.Upgrades by ups {
            override fun run(name: String, mbid: String?, w: Int, h: Int) = ups.run(name, mbid, w, h)?.also { if (it.replaced) synchronized(versions) { versions[name] = 1 } }
        }, version = { synchronized(versions) { versions[it] ?: 0 } })
        f.run(s) { true }
        assertEquals((1..6).map { "Artist %03d".format(it) } + "Artist 020", ups.ran.sorted())
        assertEquals(2, stores().count { it == "Artist 001" })
        assertEquals(1, stores().count { it == "Artist 002" })
        assertEquals(1, stores().count { it == "Artist 020" })
        assertEquals(1, stores().count { it == "Artist 019" })
        assertEquals(30, sim.device.stored.size)
    }

    private class Versioned(private val ups: Ups) : Forward.Upgrades by ups {
        val versions = java.util.concurrent.ConcurrentHashMap<String, Int>()
        override fun run(name: String, mbid: String?, w: Int, h: Int) = ups.run(name, mbid, w, h)?.also { if (it.replaced) versions[name] = 1 }
    }

    @Test
    fun anInterruptedRestUpgradeStillReachesTheDeviceOnTheNextRun() {
        val (_, port) = sim(30)
        val s = session(port)
        val ups = Ups(false, listOf("Artist 020", "Artist 021"), setOf("Artist 020", "Artist 021"))
        val v = Versioned(ups)
        val f = forward(Lookups(), upgrades = v, version = { v.versions[it] ?: 0 }, blocks = blocks(ArtBlocks(ledger = PushLedger()), "tcp:A"))
        f.run(s) { true }
        assertEquals(1, stores().count { it == "Artist 020" })
        ups.open = true
        f.run(s) { "Artist 020" !in ups.ran }
        assertFalse("Artist 021" in ups.ran)
        f.run(s) { true }
        assertEquals(2, stores().count { it == "Artist 020" })
        assertEquals(2, stores().count { it == "Artist 021" })
    }

    @Test
    fun aReplacedPhotoIsQueuedForEveryOtherDevice() {
        val (_, port) = sim(30)
        val s = session(port)
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.upgrades("tcp:B")
        val ups = Ups(false, listOf("Artist 020"), setOf("Artist 020"))
        val v = Versioned(ups)
        val f = forward(Lookups(), upgrades = v, version = { v.versions[it] ?: 0 }, blocks = blocks(records, "tcp:A"))
        f.run(s) { true }
        ups.open = true
        f.run(s) { true }
        assertEquals(2, stores().count { it == "Artist 020" })
        assertEquals(listOf("Artist 020"), records.ledger!!.upgrades("tcp:B").map { it.name })
        assertTrue(records.ledger!!.upgrades("tcp:A").isEmpty())
        assertTrue(records.ledger!!.pushes("tcp:B").isEmpty())
    }

    private fun begins() = synchronized(lines) { lines.filter { it.startsWith("begin name=") } }.map { it.removePrefix("begin name=").substringBefore(" origin=") }

    @Test
    fun anotherDeviceGetsAPendingUpgradeOnlyAfterTheCurrentArtistAndOnlyWhenItHoldsTheName() {
        val records = ArtBlocks(ledger = PushLedger())
        var dev = "tcp:A"
        val ups = Ups(false, emptyList())
        val bd = Forward.Blocks(records, { dev }, { n, m -> m ?: "name:$n" })
        val (_, portB) = sim(30)
        val b = session(portB)
        dev = "tcp:B"
        forward(Lookups(), upgrades = ups, blocks = bd).run(b) { true }
        records.ledger!!.upgraded("Artist 020", "Artist 020", null, 1, "tcp:A")
        records.ledger!!.upgraded("Artist 025", "Artist 025", null, 1, "tcp:A")
        records.ledger!!.upgraded("Artist 026", "Artist 026", null, 1, "tcp:A")
        ups.ats["Artist 020"] = 1
        ups.ats["Artist 025"] = 2
        ups.open = true
        synchronized(lines) { lines.clear() }
        forward(Lookups(), upgrades = ups, blocks = bd, version = { if (it == "Artist 020") 1 else 0 }).run(b) { true }
        val order = begins()
        assertEquals("Artist 001", order.first())
        assertTrue(order.indexOf("Artist 020") > order.indexOf("Artist 006"))
        assertEquals(listOf("Artist 020"), stores().filter { it == "Artist 020" })
        assertTrue(records.ledger!!.upgrades("tcp:B").isEmpty())
        assertTrue(records.ledger!!.upgrades("tcp:C").none { it.name == "Artist 025" || it.name == "Artist 026" })

        val (_, portC) = sim(10)
        val c = session(portC)
        dev = "tcp:C"
        synchronized(lines) { lines.clear() }
        forward(Lookups(), sweeping = { false }, upgrades = ups, blocks = bd).run(c) { true }
        assertFalse("Artist 020" in begins())
        assertTrue(records.ledger!!.upgrades("tcp:C").isEmpty())
    }

    @Test
    fun aPendingUpgradeKeepsThePhoneOrigin() {
        val records = ArtBlocks(ledger = PushLedger())
        val ups = Ups(false, emptyList())
        val (_, port) = sim(30, minor = Proto.minor)
        val s = session(port)
        val bd = Forward.Blocks(records, { "tcp:B" }, { n, m -> m ?: "name:$n" })
        forward(Lookups(), upgrades = ups, blocks = bd).run(s) { true }
        records.ledger!!.upgraded("Artist 020", "Artist 020", null, 1, "tcp:A", Origins.of(Enums.ImgOrigin.phone))
        ups.ats["Artist 020"] = 1
        ups.open = true
        synchronized(lines) { lines.clear() }
        forward(Lookups(), upgrades = ups, blocks = bd, version = { if (it == "Artist 020") 1 else 0 }).run(s) { true }
        assertTrue(synchronized(lines) { lines.toList() }.any { it == "begin name=Artist 020 origin=phone" })
    }

    @Test
    fun pendingUpgradesStopWhenTheUnmeteredGateCloses() {
        val records = ArtBlocks(ledger = PushLedger())
        val ups = Ups(false, emptyList())
        val (_, port) = sim(30)
        val s = session(port)
        val bd = Forward.Blocks(records, { "tcp:B" }, { n, m -> m ?: "name:$n" })
        forward(Lookups(), upgrades = ups, blocks = bd).run(s) { true }
        records.ledger!!.upgraded("Artist 020", "Artist 020", null, 1, "tcp:A")
        records.ledger!!.upgraded("Artist 021", "Artist 021", null, 1, "tcp:A")
        ups.ats["Artist 020"] = 1
        ups.ats["Artist 021"] = 1
        val gated = object : Forward.Upgrades by ups {
            override fun open() = stores().count { it == "Artist 020" } < 2
        }
        forward(Lookups(), upgrades = gated, blocks = bd, version = { if (it == "Artist 020" || it == "Artist 021") 1 else 0 }).run(s) { true }
        assertEquals(2, stores().count { it == "Artist 020" })
        assertEquals(1, stores().count { it == "Artist 021" })
        assertEquals(listOf("Artist 021"), records.ledger!!.upgrades("tcp:B").map { it.name })
    }

    @Test
    fun theRestUpgradesRunWhenTheSweepIsKept() {
        val (_, port) = sim(30)
        val s = session(port)
        val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val ups = Ups(false, listOf("Artist 025"))
        val f = forward(Lookups(), marks = Kept(), upgrades = ups, log = { logged += it })
        f.run(s) { true }
        f.run(s) { true }
        assertTrue(logged.contains("art sweep kept"))
        assertFalse("Artist 025" in ups.ran)
        logged.clear()
        ups.open = true
        f.run(s) { true }
        assertTrue(logged.contains("art sweep kept"))
        assertTrue("Artist 025" in ups.ran)
    }

    @Test
    fun placeholderNamesAreNeverLookedUp() {
        val names = listOf("unknown artist", "Artist 002", "null", "Artist 004", "NULL", "Artist 006", "Unknown Artist", "Artist 008")
        val s = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(names.mapIndexed { i, n ->
            Library.track(n, "Album $i", "Song $i", 1, 200_000)
        }))
        sims += s
        val looked = Lookups()
        forward(looked).run(session(s.listen(0))) { true }
        assertEquals(listOf("Artist 002", "Artist 004", "Artist 006", "Artist 008"), looked.names.sorted())
        assertEquals(4, s.device.stored.size)
    }

    @Test
    fun aSecondRunPushesNothingNew() {
        val (_, port) = sim(30)
        val s = session(port)
        val f = forward(Lookups())
        f.run(s) { true }
        val again = Lookups()
        val r = forward(again).run(s) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(30, stores().size)
        assertEquals((1..6).map { "Artist %03d".format(it) }, again.names)
    }

    private fun pages() = synchronized(lines) { lines.count { "rx LIB_GET" in it || "rx IMG_LIST" in it } }

    private fun next(s: Session) {
        val title = device.playback.state.title
        assertTrue(s.call(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.next)) is Session.Result.Ok)
        val end = System.nanoTime() + 5_000_000_000L
        while (device.playback.state.title == title && System.nanoTime() < end) Thread.sleep(10)
    }

    @Test
    fun trackChangesAfterAFinishedSweepDoNoSweepWork() {
        val (_, port) = sim(30)
        val s = session(port)
        val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val looked = Lookups()
        val f = forward(looked, missing = { it > "Artist 020" }, marks = Kept(), log = { logged += it })
        assertEquals(ArtPusher.Stop.DONE, f.run(s) { true }.stop)
        assertEquals(20, stores().size)
        repeat(3) {
            next(s)
            val names = looked.names.size
            val gates = looked.gates
            val pages = pages()
            assertEquals(ArtPusher.Stop.DONE, f.run(s) { true }.stop)
            assertEquals(6, looked.names.size - names)
            assertEquals(6, looked.gates - gates)
            assertEquals(pages, pages())
        }
        assertEquals(3, logged.count { it == "art sweep kept" })
        assertEquals(20, stores().size)
    }

    private fun favorite(s: Session) {
        val rev = device.lib.rev
        assertTrue(s.call(Msg.ACTION, Req.action(Enums.ActionCmd.favorite, device.playback.state.track)) is Session.Result.Ok)
        val end = System.nanoTime() + 5_000_000_000L
        while (device.lib.rev == rev && System.nanoTime() < end) Thread.sleep(10)
    }

    @Test
    fun aHeartTapKeepsTheSweepAndAMinor2PeerRelists() {
        for (minor in listOf(Proto.minor, 3, 2)) {
            val (_, port) = sim(30, minor)
            val s = session(port)
            val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
            val f = forward(Lookups(), marks = Kept(), log = { logged += it })
            assertEquals(ArtPusher.Stop.DONE, f.run(s) { true }.stop)
            favorite(s)
            val pages = pages()
            assertEquals(ArtPusher.Stop.DONE, f.run(s) { true }.stop)
            if (minor >= 3) {
                assertEquals(pages, pages())
                assertEquals(1, logged.count { it == "art sweep kept" })
            } else {
                assertTrue(pages() > pages)
            }
            lines.clear()
        }
    }

    @Test
    fun aMarkThatNoLongerHoldsSweepsAgain() {
        val (_, port) = sim(30)
        val s = session(port)
        val kept = Kept()
        val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val f = forward(Lookups(), marks = kept, log = { logged += it })
        f.run(s) { true }
        next(s)
        kept.holds = false
        f.run(s) { true }
        assertEquals(2, logged.count { it.startsWith("art sweep DONE") })
        assertTrue(logged.none { it == "art sweep kept" })
    }

    @Test
    fun queueWrapsWithRepeatAll() {
        val (_, port) = sim()
        val s = session(port)
        assertTrue(s.call(Msg.PLAY, Req.play(Enums.View.songs, "", device.lib.rev, 197, false)) is Session.Result.Ok)
        assertTrue(s.call(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.repeat, repeat = Enums.Repeat.all)) is Session.Result.Ok)
        Thread.sleep(200)
        val looked = Lookups()
        forward(looked, sweeping = { false }).run(s) { true }
        assertEquals(listOf(198, 199, 200, 1, 2, 3).map { "Artist %03d".format(it) }, looked.names)
    }

    @Test
    fun aProtocol10DeviceGetsTheCurrentArtistsOnly() {
        val (sim, port) = sim(minor = 0)
        val looked = Lookups()
        val r = forward(looked).run(session(port)) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf("Artist 001"), looked.names)
        assertEquals(setOf("artist 001"), sim.device.stored.keys)
    }

    @Test
    fun theSweepStopsBeforeNinetyPercentOfTheCap() {
        val (sim, port) = sim(cap = 50L * 2000)
        forward(Lookups()).run(session(port)) { true }
        assertEquals(45, sim.device.stored.size)
        assertTrue(lines.none { it.startsWith("evicted") })
    }

    @Test
    fun anEvictedArtistIsPushedAgainAsCurrent() {
        val (sim, port) = sim(10)
        val s = session(port)
        forward(Lookups(), sweeping = { false }).run(s) { true }
        assertTrue(s.call(Msg.IMG_DEL, Req.imgDel("Artist 001")) is Session.Result.Ok)
        forward(Lookups(), sweeping = { false }).run(s) { true }
        assertEquals(2, stores().count { it == "Artist 001" })
        assertTrue(sim.device.stored.containsKey("artist 001"))
    }

    @Test
    fun theSweepWaitsWhileTheAppIsShown() {
        val (sim, port) = sim()
        val looked = Lookups()
        forward(looked, sweeping = { false }).run(session(port)) { true }
        assertEquals(6, looked.names.size)
        assertEquals(6, sim.device.stored.size)
    }

    @Test
    fun aBurstOfForbiddenRepliesTripsTheBreaker() {
        val (sim, port) = sim()
        val looked = Lookups()
        val breaker = Sweep.Breaker({ 0L })
        forward(looked, breaker = breaker, fail = true).run(session(port)) { true }
        assertTrue(breaker.open)
        assertEquals(Sweep.TRIP, looked.names.size)
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun aLookupWhoseStoreFailsNeverTripsTheBreaker() {
        val (sim, port) = sim()
        val looked = Lookups()
        val breaker = Sweep.Breaker({ 0L })
        forward(looked, breaker = breaker, store = true).run(session(port)) { true }
        assertFalse(breaker.open)
        assertTrue(looked.names.size > Sweep.TRIP)
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun anUpgradeWhoseStoreFailsIsLoggedAndNeverTripsTheBreaker() {
        val (_, port) = sim(30)
        val names = (1..30).map { "Artist %03d".format(it) }
        val ups = Ups(true, names, store = names.toSet())
        val breaker = Sweep.Breaker({ 0L })
        val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        forward(Lookups(), breaker = breaker, upgrades = ups, log = { logged += it }).run(session(port)) { true }
        assertFalse(breaker.open)
        assertEquals(names, ups.ran.sorted())
        assertTrue(logged.contains("art upgrade Artist 001 not saved: write x.meta.tmp"))
    }

    @Test
    fun aDropMidSweepStopsTheRunAndResumingPushesEachArtistOnce() {
        val (sim, port) = sim(120, faults = arrayOf("drop-after-bytes=60000"))
        val looked = Lookups()
        var sessionsUsed = 0
        while (sim.device.stored.size < 120 && sessionsUsed++ < 20) {
            val closed = CountDownLatch(1)
            val s = session(port, closed)
            val worker = ArtWorker({ s }, { ss, run -> forward(looked).run(ss, run::live) }, { true }, {}) { _, _ -> }
            worker.want()
            val end = System.nanoTime() + 30_000_000_000L
            while (closed.count > 0 && sim.device.stored.size < 120 && System.nanoTime() < end) Thread.sleep(20)
            worker.cancel()
            val at = looked.names.size
            Thread.sleep(300)
            assertTrue("lookups after the drop ${looked.names.size - at}", looked.names.size - at <= 1)
            worker.stop()
        }
        assertEquals(120, sim.device.stored.size)
        assertTrue(sessionsUsed > 1)
        assertEquals(stores().size, stores().toSet().size)
    }

    private fun blocks(records: ArtBlocks, device: String) = Forward.Blocks(records, { device }, { n, m -> m ?: "name:$n" })

    private fun deleted() = synchronized(lines) { lines.filter { it.startsWith("deleted name=") }.map { it.removePrefix("deleted name=") } }

    private fun lists() = synchronized(lines) { lines.count { "rx IMG_LIST" in it } }

    @Test
    fun aBlockDeletesTheNameOnceAndTheNextRunLooksItUpAgain() {
        val (sim, port) = sim(30)
        val s = session(port)
        val records = ArtBlocks(ledger = PushLedger())
        forward(Lookups()).run(s) { true }
        records.add(ArtBlocks.Block("mb-002", "mb-002", "test", "x", "", "Artist 002", 1))
        val looked = Lookups()
        val f = forward(looked, missing = { it == "Artist 002" }, blocks = blocks(records, "tcp:A"))
        val r = f.run(s) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(listOf("Artist 002"), deleted())
        assertTrue("Artist 002" in looked.names)
        assertTrue("artist 002" !in sim.device.stored.keys)
        assertTrue(records.pending("tcp:A").isEmpty())
        val n = lists()
        f.run(s) { true }
        assertEquals(1, deleted().size)
        assertEquals(n, lists())
    }

    @Test
    fun deletesRunWithTheSweepOffAndEveryDeviceGetsItsOwn() {
        val (simA, portA) = sim(10)
        val a = session(portA)
        forward(Lookups()).run(a) { true }
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("mb-003", "mb-003", "test", "x", "", "Artist 003", 1))
        forward(Lookups(), sweeping = { false }, missing = { it == "Artist 003" }, blocks = blocks(records, "tcp:A")).run(a) { true }
        assertEquals(listOf("Artist 003"), deleted())
        assertTrue("artist 003" !in simA.device.stored.keys)
        val (simB, portB) = sim(10)
        val b = session(portB)
        forward(Lookups()).run(b) { true }
        assertTrue("artist 003" in simB.device.stored.keys)
        forward(Lookups(), missing = { it == "Artist 003" }, blocks = blocks(records, "tcp:B")).run(b) { true }
        assertEquals(listOf("Artist 003", "Artist 003"), deleted())
        assertTrue("artist 003" !in simB.device.stored.keys)
        forward(Lookups(), missing = { it == "Artist 003" }, blocks = blocks(records, "tcp:A")).run(session(portA)) { true }
        assertEquals(2, deleted().size)
    }

    @Test
    fun oneRecordDeletesEveryNameOnItsMbid() {
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(listOf(
            Library.track("Muto", "A", "One", 1, 200_000, mbids = listOf("mb-m")),
            Library.track("むと", "B", "Two", 1, 200_000, mbids = listOf("mb-m")),
            Library.track("Other", "C", "Three", 1, 200_000, mbids = listOf("mb-o")),
        )))
        sims += s0
        val s = session(s0.listen(0))
        forward(Lookups()).run(s) { true }
        assertEquals(3, s0.device.stored.size)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("name:x", "mb-m", "test", "x", "", "むと", 1))
        forward(Lookups(), missing = { it != "Other" }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(setOf("Muto", "むと"), deleted().toSet())
        assertEquals(setOf("other"), s0.device.stored.keys)
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun anUndoPushesTheNameEvenWithAHeldMarkAndAMissIsDone() {
        val (sim, port) = sim(30)
        val s = session(port)
        val records = ArtBlocks(ledger = PushLedger())
        val kept = Kept()
        forward(Lookups(), marks = kept).run(s) { true }
        val block = ArtBlocks.Block("mb-020", "mb-020", "test", "x", "", "Artist 020", 1)
        records.add(block)
        forward(Lookups(), missing = { it == "Artist 020" }, marks = kept, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue("artist 020" !in sim.device.stored.keys)
        records.remove(block)
        val before = stores().count { it == "Artist 020" }
        forward(Lookups(), marks = kept, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(before + 1, stores().count { it == "Artist 020" })
        assertTrue(records.ledger!!.pushes("tcp:A").isEmpty())
        records.add(ArtBlocks.Block("mb-021", "mb-021", "test", "x", "", "Artist 021", 2))
        records.remove(records.records().single())
        forward(Lookups(), missing = { it == "Artist 021" }, marks = kept, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(records.ledger!!.pushes("tcp:A").isEmpty())
    }

    @Test
    fun aBusyDeleteRetriesOnTheSessionListing() = deleteRetries("busy=IMG_DEL:2")

    @Test
    fun aCardRefusedDeleteRetriesOnTheSessionListing() = deleteRetries("fail=IMG_DEL:14:2")

    private fun deleteRetries(fault: String) {
        val (sim, port) = sim(30, 1, Options.IMG_CAP, fault)
        val s = session(port)
        forward(Lookups()).run(s) { true }
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("mb-004", "mb-004", "test", "x", "", "Artist 004", 1))
        val f = forward(Lookups(), missing = { it == "Artist 004" }, blocks = blocks(records, "tcp:A"))
        val n = lists()
        repeat(2) {
            f.run(s) { true }
            assertEquals(1, records.pending("tcp:A").size)
        }
        f.run(s) { true }
        assertTrue(records.pending("tcp:A").isEmpty())
        assertTrue("artist 004" !in sim.device.stored.keys)
        assertEquals(n + 1, lists())
    }

    @Test
    fun aFailedListingFallsThroughToThePushes() {
        val (_, port) = sim(30, 1, Options.IMG_CAP, "busy=IMG_LIST:1")
        val s = session(port)
        forward(Lookups(), sweeping = { false }).run(s) { true }
        val current = device.playback.state.artists.first()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("x", "x", "test", "x", "", "Nobody", 1))
        val logs = ArrayList<String>()
        val looked = Lookups()
        val r = forward(looked, sweeping = { false }, blocks = blocks(records, "tcp:A"), log = { logs += it }).run(s) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertTrue("art del list failed" in logs)
        assertTrue(current in looked.names)
        assertEquals(1, records.pending("tcp:A").size)
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aCardRefusedListingAtTheDeletesStopsWithGateAndNoFailedLine() {
        val (_, port) = sim(30, 1, Options.IMG_CAP, "fail=IMG_LIST:14:1")
        val s = session(port)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("x", "x", "test", "x", "", "Nobody", 1))
        val logs = ArrayList<String>()
        val looked = Lookups()
        val r = forward(looked, sweeping = { false }, blocks = blocks(records, "tcp:A"), log = { logs += it }).run(s) { true }
        assertEquals(ArtPusher.Stop.GATE, r.stop)
        assertTrue("art del list failed" !in logs)
        assertTrue(looked.names.isEmpty())
        assertEquals(1, records.pending("tcp:A").size)
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aCardRefusedListingAtTheRetagStopsWithGate() {
        val (_, s) = tagSim(tagLib("Gemma"), Proto.minor, "fail=IMG_LIST:14:1")
        seed(s, "gemma")
        assertEquals(ArtPusher.Stop.GATE, forward(Lookups(), sweeping = { false }, missing = ::fill).run(s) { true }.stop)
        assertTrue(tags().isEmpty())
        forward(Lookups(), sweeping = { false }, missing = ::fill).run(s) { true }
        assertEquals(listOf("gemma origin=library"), tags())
    }

    @Test
    fun aCardRefusedListingAtTheSweepStopsWithGateAndABusyOneKeepsPreempted() {
        for ((fault, stop) in listOf("fail=IMG_LIST:14:1" to ArtPusher.Stop.GATE, "busy=IMG_LIST:1" to ArtPusher.Stop.PREEMPTED)) {
            val (_, port) = sim(30, 1, Options.IMG_CAP, fault)
            val s = session(port)
            assertEquals(fault, stop, forward(Lookups(), retagging = { false }).run(s) { true }.stop)
        }
    }

    @Test
    fun aRejectDeletesOnlyItsNameOnTheMbid() {
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(listOf(
            Library.track("Muto", "A", "One", 1, 200_000, mbids = listOf("mb-m")),
            Library.track("むと", "B", "Two", 1, 200_000, mbids = listOf("mb-m")),
        )))
        sims += s0
        val s = session(s0.listen(0))
        forward(Lookups()).run(s) { true }
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Reject("mb-m", "mb-m", "むと", "むと", 1))
        forward(Lookups(), missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("むと"), deleted())
        assertEquals(setOf("muto"), s0.device.stored.keys)
    }

    @Test
    fun aNameRecordDeletesOnlyTheUntaggedEntryOfThatName() {
        val dj = "91352441-9f79-48c2-81ad-ccdd1e46915a"
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(listOf(
            Library.track("TSUKI", "A", "One", 1, 200_000),
            Library.track("ＴＳＵＫＩ", "B", "Two", 1, 200_000, mbids = listOf(dj)),
        )))
        sims += s0
        val s = session(s0.listen(0))
        forward(Lookups()).run(s) { true }
        assertEquals(setOf("tsuki", "ＴＳＵＫＩ"), s0.device.stored.keys)
        val records = ArtBlocks(ledger = PushLedger())
        val keyOf = { n: String, m: String? -> Names.mbid(m) ?: if (Names.fold(n) == "tsuki") dj else "name:${Names.fold(n)}" }
        records.add(ArtBlocks.Block("name:tsuki", null, "youtube", "x", "", "TSUKI", 1))
        records.ledger!!.addPush("TSUKI", null)
        val b = Forward.Blocks(records, { "tcp:A" }, keyOf)
        forward(Lookups(), missing = { it == "TSUKI" }, blocks = b).run(s) { true }
        assertEquals(listOf("TSUKI"), deleted())
        assertEquals(setOf("ＴＳＵＫＩ"), s0.device.stored.keys)
        assertTrue(records.pending("tcp:A").isEmpty())
        assertTrue(records.ledger!!.pushes("tcp:A").isEmpty())
        val before = stores().count { it == "TSUKI" }
        records.ledger!!.addPush("TSUKI", null)
        forward(Lookups(), blocks = b).run(s) { true }
        assertEquals(before + 1, stores().count { it == "TSUKI" })
        assertEquals(1, deleted().size)
    }

    @Test
    fun aLibraryPickBlockedUnderBothKeysDeletesTheTaggedAndTheUntaggedEntry() {
        val dj = "91352441-9f79-48c2-81ad-ccdd1e46915a"
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(listOf(
            Library.track("TSUKI", "A", "One", 1, 200_000, mbids = listOf(dj)),
            Library.track("ＴＳＵＫＩ", "B", "Two", 1, 200_000),
        )))
        sims += s0
        val s = session(s0.listen(0))
        forward(Lookups()).run(s) { true }
        assertEquals(setOf("tsuki", "ＴＳＵＫＩ"), s0.device.stored.keys)
        val keyOf = { n: String, m: String? -> Names.mbid(m) ?: "name:${Names.fold(n)}" }
        val only = ArtBlocks(ledger = PushLedger())
        only.add(ArtBlocks.Block(dj, dj, "youtube", "x", "", "TSUKI", 1))
        forward(Lookups(), missing = { true }, blocks = Forward.Blocks(only, { "tcp:A" }, keyOf)).run(s) { true }
        assertEquals(listOf("TSUKI"), deleted())
        forward(Lookups()).run(s) { true }
        val both = ArtBlocks(ledger = PushLedger())
        listOf(dj, "name:tsuki").forEach { both.add(ArtBlocks.Block(it, dj, "youtube", "x", "", "TSUKI", 2)) }
        forward(Lookups(), missing = { true }, blocks = Forward.Blocks(both, { "tcp:B" }, keyOf)).run(s) { true }
        assertEquals(setOf("TSUKI", "ＴＳＵＫＩ"), deleted().drop(1).toSet())
        assertTrue(both.pending("tcp:B").isEmpty())
    }

    private fun origins(sim: Sim): Map<String, Int?> = sim.device.begins.toList().toMap()

    private fun firstOrigins(sim: Sim): Map<String, Int?> = sim.device.begins.toList().distinctBy { it.first }.toMap()

    private fun source(sim: Sim, v: Int) {
        sim.source(v)
        val end = System.nanoTime() + 5_000_000_000L
        while (device.playback.state.source != v && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(v, device.playback.state.source)
    }

    private val library = Enums.ImgOrigin.library
    private val phone = Enums.ImgOrigin.phone

    @Test
    fun frontStagesTagByTheCachedRowsAndGoUntaggedUntilTheTagPassReadsThem() {
        for (src in listOf(Enums.Source.phone, Enums.Source.local)) {
            val (sim, port) = sim(30, Proto.minor)
            val s = session(port)
            source(sim, src)
            assertEquals(ArtPusher.Stop.DONE, forward(Lookups()).run(s) { true }.stop)
            val o = firstOrigins(sim)
            assertEquals(30, o.size)
            assertEquals(if (src == Enums.Source.phone) phone else null, o.getValue("Artist 001"))
            assertTrue((2..6).all { o.getValue("Artist %03d".format(it)) == null })
            assertTrue((7..30).all { o.getValue("Artist %03d".format(it)) == library })
            val stored = sim.device.stored
            assertEquals(if (src == Enums.Source.phone) 2 else 1, stored.getValue("artist 001").origins)
            assertTrue((2..30).all { stored.getValue("artist %03d".format(it)).origins == 1 })
            sim.device.begins.clear()
            forward(Lookups(), version = { 1 }).run(s) { true }
            val again = firstOrigins(sim)
            assertEquals(if (src == Enums.Source.phone) phone else library, again.getValue("Artist 001"))
            assertTrue((2..6).all { again.getValue("Artist %03d".format(it)) == library })
        }
    }

    @Test
    fun aHeldOrPendingNameTheRowsDoNotListIsPhoneAndUnreadableRowsSendNone() {
        val (sim, s) = dropSim()
        seed(s, "Nobody")
        seed(s, "Stranger")
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.hold("Nobody", null, "tcp:A")
        val ups = Ups(false, emptyList())
        val bd = blocks(records, "tcp:A")
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        forward(Lookups(), upgrades = ups, blocks = bd, version = { if (it == "Nobody") 1 else 0 }, log = { logs += it }).run(s) { true }
        assertEquals("$logs ${sim.device.begins.toList()}", phone, origins(sim)["Nobody"])
        records.ledger!!.upgraded("Stranger", "Stranger", null, 1, "tcp:Z")
        ups.ats["Stranger"] = 1
        ups.open = true
        sim.device.begins.clear()
        forward(Lookups(), upgrades = ups, blocks = bd, version = { if (it == "Stranger") 1 else 0 }, log = { logs += it }).run(s) { true }
        assertEquals("$logs ${sim.device.begins.toList()}", phone, origins(sim)["Stranger"])
    }

    @Test
    fun anUpgradeRecordSavedAsLibraryByAnOlderAppIsDecidedByTheRowsAtPushTime() {
        val (sim, s) = dropSim()
        seed(s, "Stranger")
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.upgraded("Stranger", "Stranger", null, 1, "tcp:Z", Origins.of(library))
        val ups = Ups(true, emptyList())
        ups.ats["Stranger"] = 1
        sim.device.begins.clear()
        forward(Lookups(), upgrades = ups, blocks = blocks(records, "tcp:A"), version = { if (it == "Stranger") 1 else 0 }).run(s) { true }
        assertEquals(sim.device.begins.toList().toString(), phone, origins(sim)["Stranger"])
    }

    @Test
    fun aFrontUpgradeSavesOnlyAPhoneOriginInItsRecord() {
        for (src in listOf(Enums.Source.local, Enums.Source.phone)) {
            val (sim, port) = sim(10, Proto.minor)
            val s = session(port)
            source(sim, src)
            forward(Lookups()).run(s) { true }
            val records = ArtBlocks(ledger = PushLedger())
            records.ledger!!.upgrades("tcp:Z")
            forward(Lookups(), upgrades = Ups(true, emptyList(), setOf("Artist 001")), blocks = blocks(records, "tcp:A")).run(s) { true }
            assertEquals(if (src == Enums.Source.phone) phone else null, Origins.wire(records.ledger!!.upgrades("tcp:Z").single { it.name == "Artist 001" }.origin))
        }
    }

    @Test
    fun aHeldNameWithUnreadableRowsGoesWithNoOrigin() {
        val s0 = Sim(Options(Board.of("v1"), Faults(listOf("busy=LIB_GET:1000")), log = { lines += it }, imgDir = tmp.newFolder()), Library(
            (1..7).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) },
        ))
        sims += s0
        val s = session(s0.listen(0))
        seed(s, "Nobody")
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.hold("Nobody", null, "tcp:A")
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A"), version = { if (it == "Nobody") 1 else 0 }, log = { logs += it }).run(s) { true }
        assertEquals("$logs ${s0.device.begins.toList()}", listOf("Nobody" to null), s0.device.begins.toList().filter { it.first == "Nobody" }.drop(1))
    }

    @Test
    fun aServiceRowArtistTheRowsDoNotListIsPhoneInTheQueueAndWhilePlaying() {
        val lib = Library(
            (1..3).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) },
            listOf(Library.track("Streamer", "Stream", "Live", 1, 200_000, service = "tidal", serviceKey = 167)),
        )
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), lib)
        sims += s0
        val s = session(s0.listen(0))
        forward(Lookups(), sweeping = { false }).run(s) { true }
        assertEquals(null, firstOrigins(s0).getValue("Streamer"))
        assertEquals(2, s0.device.stored.getValue("streamer").origins)
        s0.device.begins.clear()
        forward(Lookups(), sweeping = { false }, version = { 1 }).run(s) { true }
        assertEquals(library, firstOrigins(s0).getValue("Artist 002"))
        assertEquals(phone, firstOrigins(s0).getValue("Streamer"))
        repeat(3) { assertTrue(s.call(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.next)) is Session.Result.Ok) }
        val end = System.nanoTime() + 5_000_000_000L
        while (device.playback.state.artists != listOf("Streamer") && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(listOf("Streamer"), device.playback.state.artists)
        s0.device.begins.clear()
        forward(Lookups(), sweeping = { false }, version = { 2 }).run(s) { true }
        assertEquals(phone, firstOrigins(s0).getValue("Streamer"))
    }

    @Test
    fun anUnknownSourceSendsNoOriginAndAMinor8DeviceGetsNone() {
        val (sim, port) = sim(10, Proto.minor, Options.IMG_CAP, "enum=STATE.source=7")
        forward(Lookups()).run(session(port)) { true }
        val o = firstOrigins(sim)
        assertEquals(null, o.getValue("Artist 001"))
        assertTrue((2..6).all { o.getValue("Artist %03d".format(it)) == null })
        assertTrue((7..10).all { o.getValue("Artist %03d".format(it)) == library })
        lines.clear()
        val (old, oldPort) = sim(30, 8)
        val r = forward(Lookups()).run(session(oldPort)) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertEquals(30, old.device.stored.size)
        assertTrue(old.device.begins.all { it.second == null })
        assertTrue(lines.none { "rx IMG_TAG" in it })
    }

    @Test
    fun aRecordKeepsItsOriginAndAnOriginlessOneTakesTheRows() {
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library((1..12).map { i ->
            Library.track(if (i == 12) "BoA" else "Artist %03d".format(i), "Album $i", "Song $i", 1, 200_000)
        }))
        sims += s0
        val s = session(s0.listen(0))
        forward(Lookups()).run(s) { true }
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.addPush("Artist 010", null, Origins.of(phone))
        records.ledger!!.addPush("Artist 011", null)
        records.ledger!!.addPush("Nobody", null)
        records.ledger!!.addPush("ＢｏＡ", null)
        s0.device.begins.clear()
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        val o = firstOrigins(s0)
        assertEquals(phone, o.getValue("Artist 010"))
        assertEquals(library, o.getValue("Artist 011"))
        assertEquals(phone, o.getValue("Nobody"))
        assertEquals(phone, o.getValue("ＢｏＡ"))
        assertTrue(records.ledger!!.pushes("tcp:A").isEmpty())
        records.ledger!!.addPush("BOA", null)
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(library, firstOrigins(s0).getValue("BOA"))
    }

    @Test
    fun unreadableRowsLeaveAnOriginlessRecordPending() {
        val (sim, port) = sim(10, Proto.minor, Options.IMG_CAP, "busy=LIB_GET:1000")
        val s = session(port)
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.addPush("Nobody", null)
        records.ledger!!.addPush("Somebody", null, Origins.of(phone))
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val r = forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A"), log = { logs += it }).run(s) { true }
        assertEquals(ArtPusher.Stop.DONE, r.stop)
        assertTrue("art unblock rows failed" in logs)
        assertEquals(listOf("Nobody"), records.ledger!!.pushes("tcp:A").map { it.name })
        val o = firstOrigins(sim)
        assertFalse("Nobody" in o)
        assertEquals(phone, o.getValue("Somebody"))
        assertEquals(null, o.getValue("Artist 001"))
    }

    private fun tagLib(vararg names: String) = Library(
        (1..6).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) } +
            names.mapIndexed { i, n -> Library.track(n, "Other $i", "Tune $i", 1, 200_000) },
    )

    private fun tagSim(lib: Library, minor: Int = Proto.minor, vararg faults: String): Pair<Sim, Session> {
        val s = Sim(Options(Board.of("v1"), Faults(faults.toList()), log = { lines += it }, imgDir = tmp.newFolder(), minor = minor), lib)
        sims += s
        return s to session(s.listen(0))
    }

    private fun seed(s: Session, name: String, origin: Int? = null) =
        assertTrue(name, ImagePush(s, name, null, jpeg(240, 320), 240, 320, origin = origin).run() is ImagePush.Outcome.Done)

    private fun fill(name: String) = name.startsWith("Artist ")

    private fun tags() = synchronized(lines) { lines.filter { it.startsWith("tag name=") }.map { it.removePrefix("tag name=") } }

    @Test
    fun theRetagTagsListedNamesLibraryAndOnlyTheNamesThisAppPushedUntaggedPhone() {
        val (sim, s) = tagSim(tagLib("Gemma", "むト", "BoA", "Lead", "Phoned", "Libbed"), Proto.minor, "busy=LIB_GET:1")
        listOf("gemma", "むﾄ", "ＢｏＡ", " Lead", "Stranger", "Nobody").forEach { seed(s, it) }
        seed(s, "Phoned", phone)
        seed(s, "Libbed", library)
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.hold("Nobody", null, "tcp:A")
        var tagging = false
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val f = forward(Lookups(), sweeping = { tagging }, retagging = { tagging }, missing = ::fill, blocks = blocks(records, "tcp:A"), version = { if (it == "Nobody") 1 else 0 }, log = { logs += it })
        f.run(s) { true }
        assertEquals(listOf("Nobody" to null), sim.device.begins.toList().filter { it.first == "Nobody" }.drop(1))
        tagging = true
        assertEquals(ArtPusher.Stop.DONE, f.run(s) { true }.stop)
        assertEquals(setOf("gemma origin=library", " Lead origin=library", "Nobody origin=phone"), tags().toSet())
        assertEquals(3, tags().size)
        assertTrue("art tag tagged=3 gone=0 of 3" in logs)
        assertEquals(1, sim.device.stored.getValue("gemma").origins)
        assertEquals(2, sim.device.stored.getValue("nobody").origins)
        assertEquals(0, sim.device.stored.getValue("stranger").origins)
        assertEquals(0, sim.device.stored.getValue("ＢｏＡ").origins)
        assertEquals(0, sim.device.stored.getValue("むﾄ").origins)
    }

    @Test
    fun aLegacyJoinedNameThisAppDidNotPushStaysUntaggedSoTheScanCanPruneIt() {
        val (sim, s) = tagSim(tagLib("Gemma", "Hal"))
        seed(s, "Gemma & Hal")
        seed(s, "gemma")
        forward(Lookups(), missing = ::fill).run(s) { true }
        assertEquals(listOf("gemma origin=library"), tags())
        assertEquals(0, sim.device.stored.getValue("gemma & hal").origins)
    }

    @Test
    fun aPhotoTaggedLibraryForANameTheRowsDoNotListGetsPhoneAdded() {
        val (sim, s) = tagSim(tagLib("Gemma"))
        seed(s, "Ghost", library)
        seed(s, "Gemma", library)
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        forward(Lookups(), log = { logs += it }, missing = ::fill).run(s) { true }
        assertEquals(listOf("Ghost origin=phone"), tags())
        assertTrue("art tag tagged=1 gone=0 of 1" in logs)
        assertEquals(3, sim.device.stored.getValue("ghost").origins)
        assertEquals(1, sim.device.stored.getValue("gemma").origins)
    }

    @Test
    fun aGoneEntryIsPushedByTheSweepInTheSameRun() {
        val (sim, s) = tagSim(tagLib("Gemma"))
        seed(s, "Gemma")
        var deleted = false
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val f = forward(Lookups(), log = { logs += it }, missing = ::fill, onLibGet = { ss ->
            if (!deleted) {
                deleted = true
                assertTrue(ss.call(Msg.IMG_DEL, Req.imgDel("Gemma")) is Session.Result.Ok)
            }
        })
        sim.device.begins.clear()
        f.run(s) { true }
        assertTrue("art tag tagged=0 gone=1 of 1" in logs)
        assertEquals(library, origins(sim).getValue("Gemma"))
        assertEquals(1, sim.device.stored.getValue("gemma").origins)
    }

    @Test
    fun aBusyTagEndsThePassWithoutTheKeptMarkAndTheNextRunTags() = tagEnds("busy=IMG_TAG:1")

    @Test
    fun aCardRefusedTagEndsThePassWithoutTheKeptMarkAndTheNextRunTags() = tagEnds("fail=IMG_TAG:14:1")

    private fun tagEnds(fault: String) {
        val (_, s) = tagSim(tagLib("Gemma"), Proto.minor, fault)
        seed(s, "gemma")
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val f = forward(Lookups(), marks = Kept(), log = { logs += it }, missing = ::fill)
        f.run(s) { true }
        assertTrue(logs.none { it.startsWith("art tag tagged") })
        assertTrue(tags().isEmpty())
        f.run(s) { true }
        assertTrue("art tag tagged=1 gone=0 of 1" in logs)
        assertTrue(logs.none { it == "art sweep kept" })
        f.run(s) { true }
        assertEquals(1, logs.count { it == "art sweep kept" })
        assertEquals(1, tags().size)
    }

    @Test
    fun theRetagStopsWhenTheAppComesOnScreenAndRunsWithTheSweepOff() {
        val (_, s) = tagSim(tagLib("Gemma", "Hal"))
        seed(s, "gemma")
        seed(s, "hal")
        var checks = 0
        forward(Lookups(), retagging = { checks++ < 2 }, missing = ::fill).run(s) { true }
        assertEquals(1, tags().size)
        val (_, shown) = tagSim(tagLib("Gemma"))
        seed(shown, "gemma")
        lines.clear()
        forward(Lookups(), sweeping = { false }, retagging = { false }, missing = ::fill).run(shown) { true }
        assertTrue(tags().isEmpty())
        forward(Lookups(), sweeping = { false }, missing = ::fill).run(shown) { true }
        assertEquals(listOf("gemma origin=library"), tags())
    }

    @Test
    fun aChangedRescanPrunesTheJoinedPhotoAndTheSweepPushesTheSplitNames() {
        val fill = (1..6).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) }
        val (sim, s) = tagSim(Library(fill + Library.track("Gemma, Hal", "Duets", "One", 1, 200_000)))
        val f = forward(Lookups(), marks = Kept())
        f.run(s) { true }
        assertTrue("gemma, hal" in sim.device.stored.keys)
        val rev = device.lib.dataRev
        sim.rescan(Library(fill + Library.track("Gemma, Hal", "Duets", "One", 1, 200_000, albumArtist = "")))
        val end = System.nanoTime() + 5_000_000_000L
        while (device.lib.dataRev == rev && System.nanoTime() < end) Thread.sleep(10)
        assertTrue("pruned name=Gemma, Hal" in lines)
        sim.device.begins.clear()
        f.run(s) { true }
        assertEquals(mapOf("Gemma" to library, "Hal" to library), origins(sim).filterKeys { !it.startsWith("Artist") })
        assertTrue(listOf("gemma", "hal").all { it in sim.device.stored.keys })
        assertFalse("gemma, hal" in sim.device.stored.keys)
    }

    private fun dropSim(vararg extra: String): Pair<Sim, Session> {
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(
            (1..7).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) } +
                extra.mapIndexed { i, n -> Library.track(n, "Other $i", "Tune $i", 1, 200_000) },
        ))
        sims += s0
        return s0 to session(s0.listen(0))
    }

    @Test
    fun aDropDeletesLibraryPhoneAndUntaggedCopiesAlike() {
        val (sim, s) = dropSim()
        seed(s, "Lib", library)
        seed(s, "Ph", phone)
        seed(s, "Bare")
        val records = ArtBlocks(ledger = PushLedger())
        for (n in listOf("Lib", "Ph", "Bare")) records.drop("name:$n", null, n, 1)
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(setOf("Lib", "Ph", "Bare"), deleted().toSet())
        assertTrue(listOf("lib", "ph", "bare").none { it in sim.device.stored.keys })
        assertTrue(records.pending("tcp:A").isEmpty())
        assertTrue(records.records().isEmpty())
    }

    @Test
    fun aDropWithNoListedMatchIsAppliedAndAFailedDeleteStaysPending() {
        val (_, port) = sim(10, 1, Options.IMG_CAP, "busy=IMG_DEL:1")
        val s = session(port)
        seed(s, "Gone")
        val records = ArtBlocks(ledger = PushLedger())
        records.drop("name:Nobody", null, "Nobody", 1)
        records.drop("name:Gone", null, "Gone", 1)
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("name:Gone"), records.pending("tcp:A").map { it.key })
        assertTrue(deleted().isEmpty())
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("Gone"), deleted())
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aDropOnAKeyThePhoneHoldsIsAppliedWithNoDelete() {
        val (sim, s) = dropSim()
        seed(s, "Held")
        val records = ArtBlocks(ledger = PushLedger())
        records.drop("name:Held", null, "Held", 1)
        val b = Forward.Blocks(records, { "tcp:A" }, { n, m -> m ?: "name:$n" }, { it == "name:Held" })
        forward(Lookups(), sweeping = { false }, blocks = b).run(s) { true }
        assertTrue(deleted().isEmpty())
        assertTrue("held" in sim.device.stored.keys)
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aDropDeletesBeforeTheSameRunPushes() {
        val (_, s) = dropSim()
        forward(Lookups()).run(s) { true }
        val now = device.playback.state.artists.first()
        val records = ArtBlocks(ledger = PushLedger())
        records.drop("name:$now", null, now, 1)
        val before = synchronized(lines) { lines.size }
        forward(Lookups(), blocks = blocks(records, "tcp:A")).run(s) { true }
        val after = synchronized(lines) { lines.drop(before) }
        val del = after.indexOfFirst { it == "deleted name=$now" }
        val put = after.indexOfLast { it.startsWith("stored name=$now ") }
        assertTrue("$del $put", del >= 0 && put > del)
    }

    @Test
    fun anOrphanIsLookedUpOnceAndAHitReplacesTheCopy() {
        val (sim, s) = dropSim("Orphan", "Kept")
        assertTrue(ImagePush(s, "Orphan", null, jpeg(240, 320, 3000), 240, 320).run() is ImagePush.Outcome.Done)
        assertTrue(ImagePush(s, "Kept", null, jpeg(240, 320, 3000), 240, 320).run() is ImagePush.Outcome.Done)
        val looked = Lookups()
        val known: (String, String?) -> Boolean = { n, _ -> n != "Orphan" || "Orphan" in looked.names }
        forward(looked, known = known).run(s) { true }
        assertEquals(1, looked.names.count { it == "Orphan" })
        assertFalse("Kept" in looked.names)
        assertEquals(2, stores().count { it == "Orphan" })
        assertEquals(1, stores().count { it == "Kept" })
        assertTrue("orphan" in sim.device.stored.keys)
        forward(looked, known = known).run(s) { true }
        assertEquals(1, looked.names.count { it == "Orphan" })
    }

    @Test
    fun anOrphanMissWithAPlaceholderDropsTheCopyAndAPlainMissKeepsIt() {
        val (sim, s) = dropSim("Silhouette", "Plain")
        seed(s, "Silhouette")
        seed(s, "Plain")
        val records = ArtBlocks(ledger = PushLedger())
        val looked = Lookups()
        val f = Forward(
            { device },
            { n, m, w, h, _ ->
                looked.names += n
                when (n) {
                    "Silhouette" -> null.also { records.drop("name:$n", null, n, 1) }
                    "Plain" -> null
                    else -> Art(jpeg(w, h), w, h, n, m, "test", null)
                }
            },
            { true },
            { true },
            { true },
            { s2, offset, rev ->
                val snap = device.lib.keyed(Enums.View.artists)
                s2.call(Msg.LIB_GET, Req.libGet(Enums.View.artists, "", offset, LIB_PAGE, rev.takeUnless { snap }, rev.takeIf { snap }))
            },
            Sweep.Breaker({ 0L }),
            blocks = blocks(records, "tcp:A"),
            cached = { n, _ -> n !in setOf("Silhouette", "Plain") || n in looked.names },
            mine = { _, _, _ -> true },
        )
        f.run(s) { true }
        assertTrue(listOf("silhouette", "plain").all { it in sim.device.stored.keys })
        f.run(s) { true }
        assertEquals(listOf("Silhouette"), deleted())
        assertTrue("plain" in sim.device.stored.keys)
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aGatedOrphanHitIsPushedOverTheCopyOnceTheGateOpens() {
        val (sim, s) = dropSim("Orphan")
        assertTrue(ImagePush(s, "Orphan", null, jpeg(240, 320, 3000), 240, 320).run() is ImagePush.Outcome.Done)
        val records = ArtBlocks(ledger = PushLedger())
        val looked = Lookups()
        val known: (String, String?) -> Boolean = { n, _ -> n != "Orphan" || "Orphan" in looked.names }
        forward(looked, blocks = blocks(records, "tcp:A"), known = known, gate = { looked.names.lastOrNull() != "Orphan" }).run(s) { true }
        assertEquals(1, looked.names.count { it == "Orphan" })
        assertEquals(1, stores().count { it == "Orphan" })
        assertEquals(listOf("Orphan"), records.ledger!!.held("tcp:A").map { it.name })
        assertTrue(records.ledger!!.pushes("tcp:A").isEmpty())
        forward(looked, blocks = blocks(records, "tcp:A"), known = known).run(s) { true }
        assertEquals(2, stores().count { it == "Orphan" })
        assertTrue("orphan" in sim.device.stored.keys)
        assertTrue(records.ledger!!.held("tcp:A").isEmpty())
    }

    @Test
    fun currentAndQueueLookupsAreNotLibraryLookupsAndTheSweepIs() {
        val (_, port) = sim(30)
        val looked = Lookups()
        forward(looked).run(session(port)) { true }
        val first = (1..6).map { "Artist %03d".format(it) }.toSet()
        assertEquals(30, looked.library.map { it.first }.toSet().size)
        assertTrue(looked.library.filter { it.first in first }.none { it.second })
        assertTrue(looked.library.filter { it.first !in first }.all { it.second })
    }

    @Test
    fun anUnblockPushIsALibraryLookup() {
        val (_, s) = dropSim("Ub")
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.addPush("Ub", null)
        val looked = Lookups()
        forward(looked, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(looked.library.any { it.first == "Ub" })
        assertTrue(looked.library.filter { it.first == "Ub" }.all { it.second })
    }

    @Test
    fun orphanAndHeldRowsAreLibraryLookups() {
        val (_, s) = dropSim("Ha", "Oa")
        seed(s, "Ha")
        seed(s, "Oa")
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.hold("Ha", null, "tcp:A")
        val looked = Lookups()
        forward(looked, blocks = blocks(records, "tcp:A"), known = { n, _ -> n != "Oa" || n in looked.names }).run(s) { true }
        assertEquals(listOf(true), looked.library.filter { it.first == "Ha" }.map { it.second }.distinct())
        assertEquals(listOf(true), looked.library.filter { it.first == "Oa" }.map { it.second }.distinct())
    }

    private class Jump : net.seilent.funekit.artist.Clock {
        @Volatile var t = 1_000_000L
        override fun now() = t
        override fun park(until: Long) {
            if (until > t) t = until
        }
        override fun condition(): net.seilent.funekit.artist.Cond = object : net.seilent.funekit.artist.Cond {
            override fun await(run: net.seilent.funekit.artist.HttpRun?, until: Long?, ready: () -> Boolean) {
                while (!ready()) {
                    if (until == null || t >= until) return
                    park(until)
                }
            }
            override fun signalAll() {}
        }
    }

    @Test
    fun aLibraryRowWithADueSearchKeepsTheSweepOnMeteredAndSearchesAtTheUnmeteredEdge() {
        val (_, port) = sim(10)
        val s = session(port)
        val searched: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val http = net.seilent.funekit.artist.Http { url, _ ->
            when {
                url.startsWith("https://musicbrainz.org/ws/2/artist/?query=") -> net.seilent.funekit.artist.Response(200, "{\"artists\":[]}".toByteArray())
                url.startsWith("https://www.youtube.com/results?") -> {
                    if (!url.endsWith("&hl=en&gl=US")) searched += java.net.URLDecoder.decode(url.substringAfter("search_query=").substringBefore('&'), "UTF-8")
                    net.seilent.funekit.artist.Response(200, "<html><script>var ytInitialData = {\"estimatedResults\":\"0\"};</script></html>".toByteArray())
                }
                else -> net.seilent.funekit.artist.Response(404, ByteArray(0))
            }
        }
        var unmetered = false
        val a = net.seilent.funekit.artist.ArtistArt(
            http, net.seilent.funekit.artist.Codec { _, _ -> null }, net.seilent.funekit.artist.ArtCache(tmp.newFolder("art")),
            { YouTubeArt.with(ArtSources.COMMONS, true) }, Agents.of("0.1.0"), time = Jump(), extensions = listOf(YouTubeArt {}),
        )
        val logged: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val f = Forward(
            { device },
            { n, m, w, h, library -> a.get(n, m, w, h, !library || unmetered) },
            { true },
            { true },
            { true },
            { s2, offset, rev ->
                val snap = device.lib.keyed(Enums.View.artists)
                s2.call(Msg.LIB_GET, Req.libGet(Enums.View.artists, "", offset, LIB_PAGE, rev.takeUnless { snap }, rev.takeIf { snap }))
            },
            Sweep.Breaker({ 0L }),
            marks = object : Forward.Marks {
                override fun begin() = a.beginMark()
                override fun mark(): Any = a.mark()
                override fun holds(mark: Any) = mark is net.seilent.funekit.artist.ArtistArt.Mark && a.holds(mark, unmetered)
            },
            mine = { _, _, _ -> true },
            log = { logged += it },
        )
        val first = (1..6).map { "Artist %03d".format(it) }
        f.run(s) { true }
        assertEquals(first, searched.sorted())
        f.run(s) { true }
        assertEquals(1, logged.count { it == "art sweep kept" })
        assertEquals(first, searched.sorted())
        unmetered = true
        f.run(s) { true }
        assertEquals((1..10).map { "Artist %03d".format(it) }, searched.sorted())
        f.run(s) { true }
        assertEquals(2, logged.count { it == "art sweep kept" })
        assertEquals(10, searched.size)
    }

    @Test
    fun anOrphanReplaceDoesNotGrowTheBudget() {
        val orphans = listOf("Oa", "Ob", "Oc", "Od")
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder(), imgCap = 20_000), Library(
            (1..7).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) } +
                orphans.flatMap { n -> (1..2).map { i -> Library.track(n, "Two $n", "Tune $i", i, 200_000) } } +
                Library.track("Fresh", "Last", "Once", 1, 200_000),
        ))
        sims += s0
        val s = session(s0.listen(0))
        for (n in orphans) assertTrue(ImagePush(s, n, null, jpeg(240, 320, 3000), 240, 320).run() is ImagePush.Outcome.Done)
        val looked = Lookups()
        forward(looked, missing = { it.startsWith("Artist") }, known = { n, _ -> n !in orphans || n in looked.names }).run(s) { true }
        assertTrue(orphans.all { n -> looked.names.count { it == n } == 1 })
        assertEquals(1, stores().count { it == "Fresh" })
    }

    @Test
    fun heldOrphanPushesWaitBehindTheCurrentArtist() {
        val held = listOf("Ha", "Hb", "Hc")
        val (_, s) = dropSim(*held.toTypedArray())
        for (n in held) assertTrue(ImagePush(s, n, null, jpeg(240, 320, 3000), 240, 320).run() is ImagePush.Outcome.Done)
        val records = ArtBlocks(ledger = PushLedger())
        for (n in held) records.ledger!!.hold(n, null, "tcp:A")
        val now = device.playback.state.artists.first()
        val before = synchronized(lines) { lines.size }
        forward(Lookups(), blocks = blocks(records, "tcp:A")).run(s) { true }
        val after = synchronized(lines) { lines.drop(before) }
        val current = after.indexOfFirst { it.startsWith("stored name=$now ") }
        val first = after.indexOfFirst { l -> held.any { l.startsWith("stored name=$it ") } }
        assertTrue("$current $first", current >= 0 && first > current)
        assertTrue(held.all { n -> after.any { it.startsWith("stored name=$n ") } })
        assertTrue(records.ledger!!.held("tcp:A").isEmpty())
    }

    @Test
    fun aCardRefusedListingAtTheHeldPushesStopsWithGateAndKeepsThem() {
        val held = listOf("Ha", "Hb")
        val s0 = Sim(Options(Board.of("v1"), Faults(listOf("fail=IMG_LIST:14:1")), log = { lines += it }, imgDir = tmp.newFolder()), Library(
            (1..7).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) } +
                held.mapIndexed { i, n -> Library.track(n, "Other $i", "Tune $i", 1, 200_000) },
        ))
        sims += s0
        val s = session(s0.listen(0))
        val records = ArtBlocks(ledger = PushLedger())
        for (n in held) records.ledger!!.hold(n, null, "tcp:A")
        val r = forward(Lookups(), blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(ArtPusher.Stop.GATE, r.stop)
        assertEquals(held, records.ledger!!.held("tcp:A").map { it.name })
        forward(Lookups(), blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(records.ledger!!.held("tcp:A").isEmpty())
    }

    @Test
    fun anotherDeviceGetsNoneOfTheHeldPushes() {
        val (_, s) = dropSim("Ha")
        seed(s, "Ha")
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.hold("Ha", null, "tcp:A")
        forward(Lookups(), blocks = blocks(records, "tcp:B")).run(s) { true }
        assertEquals(1, stores().count { it == "Ha" })
        assertEquals(listOf("Ha"), records.ledger!!.held("tcp:A").map { it.name })
    }

    @Test
    fun aListedNameCachedUnderItsLibraryMbidIsNoOrphan() {
        val s0 = Sim(Options(Board.of("v1"), log = { lines += it }, imgDir = tmp.newFolder()), Library(
            (1..7).map { Library.track("Artist %03d".format(it), "Album $it", "Song $it", 1, 200_000) } +
                Library.track("Tagged", "Tags", "One", 1, 200_000, mbids = listOf("mb-t")),
        ))
        sims += s0
        val s = session(s0.listen(0))
        seed(s, "Tagged")
        val looked = Lookups()
        forward(looked, known = { n, m -> n != "Tagged" || m == "mb-t" }).run(s) { true }
        assertFalse("Tagged" in looked.names)
    }

    @Test
    fun aHeldPushGoesOutWithTheSweepOff() {
        val (sim, s) = dropSim("Ha")
        assertTrue(ImagePush(s, "Ha", null, jpeg(240, 320, 3000), 240, 320).run() is ImagePush.Outcome.Done)
        val records = ArtBlocks(ledger = PushLedger())
        records.ledger!!.hold("Ha", null, "tcp:A")
        val looked = Lookups()
        forward(looked, sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(2, stores().count { it == "Ha" })
        assertTrue("ha" in sim.device.stored.keys)
        assertTrue(records.ledger!!.held("tcp:A").isEmpty())
    }

    private val src = Session.Config("test", features = Groups.mask("imgOrigin", "imgSource"))

    private fun cardPort(lib: Library, vararg faults: String): Pair<Sim, Int> {
        val sim = Sim(Options(Board.of("v1"), Faults(listOf("img-source") + faults), log = { lines += it }, imgDir = tmp.newFolder(), minor = Proto.minor), lib)
        sims += sim
        return sim to sim.listen(0)
    }

    private fun cardSim(lib: Library, vararg faults: String): Pair<Sim, Session> = cardPort(lib, *faults).let { (sim, port) -> sim to session(port, config = src) }

    private fun crc(b: ByteArray) = CRC32().apply { update(b) }.value

    @Test
    fun aCardWrittenPhotoUnderAnotherCaseOfThePlayingArtistIsKeptUntilTheUserPicks() {
        val (sim, s) = cardSim(Library(listOf(Library.track("REJECTION", "A", "One", 1, 200_000), Library.track("rejection", "B", "Two", 1, 200_000))), "card-art=2")
        val photo = sim.device.stored.values.single()
        assertEquals("rejection", photo.name)
        assertEquals("REJECTION", device.playback.state.artists.first())
        var picks = false
        val f = forward(Lookups(), sweeping = { false }, mine = { _, _, _ -> false }, picked = { { n, _ -> picks && ArtKey.fold(n) == "rejection" } })
        assertEquals(ArtPusher.Stop.DONE, f.run(s) { true }.stop)
        assertTrue(begins(sim).toString(), begins(sim).isEmpty())
        assertTrue(tags().isEmpty())
        assertEquals(photo.crc, sim.device.stored.getValue("rejection").crc)
        picks = true
        f.run(s) { true }
        assertEquals("REJECTION", begins(sim).first().first)
        assertTrue(sim.device.stored.getValue("rejection").crc != photo.crc)
    }

    @Test
    fun anEntryWithNoCrcIsKeptUnderANameThisInstallSentUntilAListingShowsItsCrc() {
        val (sim, s) = cardSim(lib(1), "card-art=1:mismatch")
        assertEquals(0L, sim.device.stored.getValue("artist 001").crc)
        val bytes = jpeg(240, 320)
        val sent = SentLog(tmp.newFile())
        sent.add("Artist 001", "k", "test", "", "", crc(bytes), bytes.size.toLong())
        val f = forward(Lookups(), sweeping = { false }, mine = { n, _, c -> c.any { sent.sent(n, it) } })
        f.run(s) { true }
        assertTrue(begins(sim).isEmpty())
        val epoch = device.card.epoch
        sim.insert("b")
        waitUntil { device.card.epoch != epoch && !device.card.down }
        seed(s, "Artist 001")
        sim.device.begins.clear()
        f.run(s) { true }
        assertEquals(listOf("Artist 001"), begins(sim).map { it.first })
    }

    @Test
    fun theRetagLeavesCardWrittenPhotosUntaggedAndTagsThisInstallsOwn() {
        val (sim, s) = cardSim(tagLib("Gemma"), "card-art=2")
        val own = sim.device.stored.getValue("artist 002").crc
        forward(Lookups(), sweeping = { false }, missing = ::fill, mine = { _, _, c -> own in c }).run(s) { true }
        assertEquals(listOf("Artist 002 origin=library"), tags())
        assertEquals(0, sim.device.stored.getValue("artist 001").origins)
        assertEquals(1, sim.device.stored.getValue("artist 002").origins)
    }

    @Test
    fun thePhonePendingStageLeavesACardWrittenPhoto() {
        val (sim, s) = cardSim(lib(1), "card-art=1")
        val p = pending()
        p.take(listOf("Artist 001" to null))
        forward(Lookups(), sweeping = { false }, pending = p, phoneGate = { true }, mine = { _, _, _ -> false }).run(s) { true }
        assertTrue(begins(sim).toString(), begins(sim).isEmpty())
        assertTrue(p.list().isEmpty())
    }

    @Test
    fun aDeletedEntryLeavesTheSessionListing() {
        val (sim, s) = cardSim(lib(2), "card-art=1")
        val photo = sim.device.stored.values.single()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("name:${Names.fold(photo.name)}", null, "test", "x", "", photo.name, 1, crc = photo.crc))
        val f = forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A"))
        assertNull(f.listed(s))
        f.run(s) { true }
        assertEquals(listOf("Artist 001"), deleted())
        assertTrue(f.listed(s).toString(), f.listed(s)!!.none { it.name == "Artist 001" })
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun aRelistAskListsAgainInTheSessionAndAnswersWithTheFreshEntries() {
        val (sim, port) = cardPort(lib(1), "card-art=1:mismatch")
        val s = session(port, config = src)
        val f = forward(Lookups(), sweeping = { false }, missing = { true })
        f.run(s) { true }
        assertEquals("premise: the session listing holds the photo with no crc", 0L, f.listed(s)!!.single().crc ?: 0L)
        val p = jpeg(240, 320, 2100)
        sim.device.cardWrite("Artist 001", p)
        f.run(s) { true }
        assertEquals("premise: a run with no ask keeps the session listing", 0L, f.listed(s)!!.single().crc ?: 0L)
        var got: List<ImgEntry>? = null
        f.relist { got = it }
        f.run(s) { true }
        assertEquals(crc(p), got?.single()?.crc)
        assertEquals(crc(p), f.listed(s)!!.single().crc)
    }

    @Test
    fun aRelistAskTakenByAPreemptedRunIsAnsweredByTheNextRunAndOnlyOnceRequeued() {
        val (_, port) = cardPort(lib(1), "card-art=1")
        val s = session(port, config = src)
        val f = forward(Lookups(), sweeping = { false }, missing = { true })
        var answers = 0
        var got: List<ImgEntry>? = emptyList()
        val ask = { e: List<ImgEntry>? ->
            answers++
            got = e
        }
        f.relist(ask)
        assertEquals(ArtPusher.Stop.PREEMPTED, f.run(s) { false }.stop)
        assertEquals("a preempted run keeps the ask", 0, answers)
        assertEquals(ArtPusher.Stop.PREEMPTED, f.run(s) { false }.stop)
        assertEquals("the requeued ask is answered by the second preempted run", 1, answers)
        assertNull(got)
        f.relist(ask)
        f.run(s) { false }
        f.run(s) { true }
        assertEquals(2, answers)
        assertEquals(listOf("Artist 001"), got?.map { it.name })
    }

    @Test
    fun aRelistAskOnADownCardIsAnsweredWithNoListing() {
        val (_, s) = cardSim(lib(1), "card-art=1")
        val f = forward(Lookups(), sweeping = { false }, missing = { true }, cardDown = { true })
        var answers = 0
        var got: List<ImgEntry>? = emptyList()
        f.relist {
            answers++
            got = it
        }
        f.run(s) { true }
        assertEquals(1, answers)
        assertNull(got)
    }

    @Test
    fun aNotFoundDeleteLeavesTheSessionListing() {
        val (sim, s) = cardSim(lib(2), "card-art=1", "fail=IMG_DEL:${Err.notFound}:1")
        val photo = sim.device.stored.values.single()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("name:${Names.fold(photo.name)}", null, "test", "x", "", photo.name, 1, crc = photo.crc))
        val f = forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A"))
        f.run(s) { true }
        assertTrue("premise: the unit answered 10 and kept the photo", "artist 001" in sim.device.stored.keys)
        assertTrue(f.listed(s).toString(), f.listed(s)!!.none { it.name == "Artist 001" })
    }

    @Test
    fun aFailedSessionListingHoldsTheRunAndTheNextRunPushesNothingOverTheCardPhoto() {
        val (sim, s) = cardSim(lib(1), "card-art=1", "fail=IMG_LIST:${Err.badValue}:1")
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val f = forward(Lookups(), sweeping = { false }, mine = { _, _, _ -> false }, log = { logs += it })
        assertEquals(ArtPusher.Stop.GATE, f.run(s) { true }.stop)
        assertTrue(begins(sim).toString(), begins(sim).isEmpty())
        assertTrue(logs.toString(), "art pushes held, the listing failed" in logs)
        f.run(s) { true }
        assertTrue(logs.toString(), logs.any { it.startsWith("art list 1 kept 1 in ") })
        assertTrue(begins(sim).toString(), begins(sim).isEmpty())
    }

    @Test
    fun aCardSwapMidRunEndsTheRunUntilTheNewCardIsListed() {
        val (sim, s) = cardSim(lib(3), "card-art=1")
        var swapped = false
        val f = forward(Lookups(), sweeping = { false }, mine = { _, _, _ -> false }, missing = { n ->
            if (n == "Artist 002" && !swapped) {
                swapped = true
                val epoch = device.card.epoch
                sim.insert("b")
                waitUntil { device.card.epoch != epoch && !device.card.down }
            }
            false
        })
        val walks = lists()
        assertEquals(ArtPusher.Stop.PREEMPTED, f.run(s) { true }.stop)
        assertTrue("premise: the card moved inside the queue stage", swapped)
        assertTrue(begins(sim).toString(), begins(sim).isEmpty())
        assertEquals(walks + 1, lists())
        f.run(s) { true }
        assertTrue("the next run lists the new card", lists() > walks + 1)
        assertTrue(begins(sim).isNotEmpty())
    }

    @Test
    fun theSessionListingIsReadOnlyForItsSessionAndCard() {
        val (sim, s) = cardSim(lib(1), "card-art=1")
        val f = forward(Lookups(), sweeping = { false }, mine = { _, _, _ -> false })
        f.run(s) { true }
        assertEquals(listOf("Artist 001"), f.listed(s)?.map { it.name })
        assertNull("no session gets none", f.listed(null))
        val epoch = device.card.epoch
        sim.insert("b")
        waitUntil { device.card.epoch != epoch && !device.card.down }
        assertNull("a later card gets none", f.listed(s))
    }

    private fun blocked(name: String, vararg crcs: Long, key: String = "name:${Names.fold(name)}", mbid: String? = null, at: Long = 1, applied: Set<String> = emptySet()) =
        ArtBlocks.Block(key, mbid, "test", "x", "", name, at, applied, crcs = crcs.toSet())

    private fun client(port: Int): Session {
        val ready = CountDownLatch(1)
        val c = Session(TcpTransport("127.0.0.1", port), object : Session.Listener {
            override fun onHello(hello: HelloReply) = ready.countDown()
        }, src)
        sessions += c
        Thread { c.run() }.apply { isDaemon = true }.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        return c
    }

    private fun put(s: Session, name: String, bytes: ByteArray, mbid: String? = null) =
        assertTrue(name, ImagePush(s, name, mbid, bytes, 240, 320).run().let { it is ImagePush.Outcome.Done || it is ImagePush.Outcome.Have })

    private fun swapped(sim: Sim, card: String) {
        val epoch = device.card.epoch
        sim.insert(card)
        waitUntil { device.card.epoch != epoch && !device.card.down }
    }

    @Test
    fun aBlockDeletesItsBytesOnceOnTheCardThatHoldsThemAndAnotherPhonesLaterPushStays() {
        val (sim, port) = cardPort(lib(3))
        var s = session(port, config = src)
        val p = jpeg(240, 320, 2100)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Artist 002", crc(p)))
        val f = forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A"))
        f.run(s) { true }
        assertTrue(deleted().isEmpty())
        assertEquals(1, records.pending("tcp:A").size)
        swapped(sim, "b")
        put(s, "Artist 002", jpeg(240, 320, 2200))
        f.run(s) { true }
        assertTrue(deleted().isEmpty())
        assertEquals(1, records.pending("tcp:A").size)
        val other = client(port)
        put(other, "Artist 002", p)
        s.close("next")
        s = session(port, config = src)
        f.run(s) { true }
        assertEquals(listOf("Artist 002"), deleted())
        assertTrue(records.pending("tcp:A").isEmpty())
        put(client(port), "Artist 002", p)
        s.close("next")
        s = session(port, config = src)
        f.run(s) { true }
        assertEquals(1, deleted().size)
        assertEquals(crc(p), sim.device.stored.getValue("artist 002").crc)
    }

    @Test
    fun anEntryWithNoCrcIsNeverDeletedOnAUnitThatListsCrcs() {
        val (sim, s) = cardSim(lib(1), "card-art=1:mismatch")
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Artist 001", 7L, 0L))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(deleted().isEmpty())
        assertTrue("artist 001" in sim.device.stored.keys)
        assertEquals(1, records.pending("tcp:A").size)
    }

    @Test
    fun aRejectLeavesItsBytesUnderAnotherArtistsName() {
        val (sim, s) = cardSim(lib(1))
        val p = jpeg(240, 320, 2100)
        put(s, "Someone", p)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Reject("name:muto", null, "Muto", "Muto", 1, crcs = setOf(crc(p))))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(deleted().isEmpty())
        assertTrue("someone" in sim.device.stored.keys)
    }

    @Test
    fun aBlockReachesAnEntryUnderAnotherNameByItsMbidOrItsKey() {
        val (_, s) = cardSim(lib(1))
        val p = jpeg(240, 320, 2100)
        val q = jpeg(240, 320, 2200)
        put(s, "むと", p, "mb-x")
        put(s, "Other", q)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Muto", crc(p), key = "mb-x", mbid = "mb-x", at = 2))
        records.add(blocked("Someone", crc(q), key = "name:Other"))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(setOf("むと", "Other"), deleted().toSet())
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aRepickOfBlockedBytesIsPushedAndKeptAndTheRecordIsUnchanged() {
        val (sim, port) = cardPort(lib(1))
        var s = session(port, config = src)
        val p = jpeg(240, 320)
        val block = blocked("Artist 001", crc(p))
        val records = ArtBlocks(ledger = PushLedger())
        records.add(block)
        val b = Forward.Blocks(records, { "tcp:A" }, { n, m -> m ?: "name:$n" }, lift = { if (it == block) setOf(crc(p)) else emptySet() })
        forward(Lookups(), sweeping = { false }, blocks = b).run(s) { true }
        assertEquals(crc(p), sim.device.stored.getValue("artist 001").crc)
        s.close("next")
        s = session(port, config = src)
        forward(Lookups(), sweeping = { false }, blocks = b).run(s) { true }
        assertTrue(deleted().isEmpty())
        assertEquals(listOf<ArtBlocks.Record>(block), records.pending("tcp:A"))
    }

    @Test
    fun aPendingBlockWithNoMatchDoesNotHoldBackThePhoneStreamPush() {
        val sim = Sim(Options(Board.of("v1"), Faults(listOf("img-source")), log = { lines += it }, imgDir = tmp.newFolder(), phone = stream, receiver = true), lib(10))
        sims += sim
        val s = session(sim.listen(0), config = src)
        waitUntil { device.playback.state.source == Enums.Source.phone }
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("YOASOBI", 7L, key = "name:YOASOBI"))
        val p = pending()
        phoneForward(Lookups(), p, PushGate.PhoneArtRule.Any, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals("YOASOBI", begins(sim).first().first)
        assertEquals(1, records.pending("tcp:A").size)
    }

    @Test
    fun aLegacyNameRecordIsAppliedWithNoDeleteOnAUnitThatListsCrcsAndDeletesByNameOnMinor5() {
        val (sim, s) = cardSim(lib(1), "card-art=1")
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Artist 001"))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(deleted().isEmpty())
        assertTrue("artist 001" in sim.device.stored.keys)
        assertTrue(records.pending("tcp:A").isEmpty())
        val (_, port) = sim(1, 5, Options.IMG_CAP, "card-art=1")
        val old = ArtBlocks(ledger = PushLedger())
        old.add(blocked("Artist 001"))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(old, "tcp:A")).run(session(port)) { true }
        assertEquals(listOf("Artist 001"), deleted())
    }

    @Test
    fun onMinor5ABlockWithACrcSetAndNoMatchIsAppliedAtOnceAndALaterPhotoIsKept() {
        val (sim, port) = sim(1, 5)
        val s = session(port)
        val p = jpeg(240, 320, 2100)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Someone", crc(p)))
        val f = forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A"))
        f.run(s) { true }
        assertTrue(records.pending("tcp:A").isEmpty())
        put(s, "Someone", p)
        f.run(s) { true }
        assertTrue(deleted().isEmpty())
        assertTrue("someone" in sim.device.stored.keys)
    }

    @Test
    fun aCutAfterADeleteLeavesItsMarkSavedAndTheNextSessionDeletesNothingOfIt() {
        val (sim, port) = cardPort(lib(1))
        var s = session(port, config = src)
        val p = jpeg(240, 320, 2100)
        val q = jpeg(240, 320, 2200)
        put(s, "Ann", p)
        put(s, "Bea", q)
        val file = File(tmp.root, "artblock.tsv")
        val records = ArtBlocks(file, ledger = PushLedger())
        records.add(blocked("Ann", crc(p), at = 2))
        records.add(blocked("Bea", crc(q), at = 1))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { deleted().isEmpty() }
        assertEquals(listOf("Ann"), deleted())
        assertEquals(listOf("Bea"), ArtBlocks(file, ledger = PushLedger()).pending("tcp:A").map { it.name })
        put(client(port), "Ann", p)
        s.close("cut")
        s = session(port, config = src)
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(ArtBlocks(file, ledger = PushLedger()), "tcp:A")).run(s) { true }
        assertEquals(listOf("Ann", "Bea"), deleted())
        assertTrue("ann" in sim.device.stored.keys)
    }

    @Test
    fun aClearedDropAppliesAtTheFirstListingMatchedOrNot() {
        val (sim, s) = cardSim(lib(1), "card-art=1")
        val records = ArtBlocks(ledger = PushLedger())
        records.cleared("name:nobody", null, "Nobody", 1, setOf(7L))
        records.cleared("name:artist 001", null, "Artist 001", 1, setOf(sim.device.stored.values.single().crc))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("Artist 001"), deleted())
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun anUndoDropDeletesThePickedPhotoWhereTheAutoEntryIsHeld() {
        val (sim, s) = cardSim(lib(1))
        val picked = jpeg(240, 320, 2100)
        val auto = jpeg(240, 320, 2200)
        put(s, "Artist 001", picked)
        val drops = ArtBlocks()
        drops.cleared("name:artist 001", null, "Artist 001", 1, setOf(crc(picked), crc(auto)))
        val b = Forward.Blocks(ArtBlocks(ledger = PushLedger()), { "tcp:A" }, { n, m -> m ?: "name:${Names.fold(n)}" }, { it == "name:artist 001" }, drops, holds = { if (it == "name:artist 001") setOf(crc(auto)) else emptySet() })
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = b).run(s) { true }
        assertEquals(listOf("Artist 001"), deleted())
        assertTrue("artist 001" !in sim.device.stored.keys)
    }

    @Test
    fun aDropIsMarkedOnTheDropsInstanceAndRunsOnce() {
        val (sim, port) = cardPort(lib(1), "card-art=1")
        var s = session(port, config = src)
        val photo = sim.device.stored.values.single()
        val records = ArtBlocks(ledger = PushLedger())
        val drops = ArtBlocks()
        drops.cleared("name:artist 001", null, "Artist 001", 1, setOf(photo.crc))
        val b = Forward.Blocks(records, { "tcp:A" }, { n, m -> m ?: "name:$n" }, drops = drops)
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = b).run(s) { true }
        assertEquals(listOf("Artist 001"), deleted())
        assertTrue(drops.pending("tcp:A").isEmpty())
        sim.device.cardWrite("Artist 001", photo.bytes)
        s.close("next")
        s = session(port, config = src)
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = b).run(s) { true }
        assertEquals(1, deleted().size)
    }

    @Test
    fun aMatchedPassAfterAnUnseenCardSwapListsOnceMoreAndDeletesNothing() {
        val (sim, port) = cardPort(lib(1), "card-art=1", "busy=IMG_DEL:1")
        val s = session(port, config = src)
        val photo = sim.device.stored.values.single()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Artist 001", photo.crc))
        val f = forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A"))
        f.run(s) { true }
        assertEquals(1, records.pending("tcp:A").size)
        sim.device.insert("b")
        sim.device.cardWrite("Artist 001", jpeg(240, 320, 2200))
        val n = lists()
        f.run(s) { true }
        assertEquals(n + 1, lists())
        assertTrue(deleted().isEmpty())
        assertTrue("artist 001" in sim.device.stored.keys)
        assertEquals(1, records.pending("tcp:A").size)
    }

    @Test
    fun fullWidthAndHalfWidthNamesAreMatchedApart() {
        val (sim, s) = cardSim(lib(1), "card-art=3")
        val wide = sim.device.stored.values.single { it.name != "Artist 001" && it.name != "Card 0" }
        val half = sim.device.stored.getValue("card 0")
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Reject("name:card 0", null, "Card 0", "Card 0", 1, crcs = setOf(wide.crc, half.crc)))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("Card 0"), deleted())
        assertTrue(ArtKey.fold(wide.name) in sim.device.stored.keys)
    }

    @Test
    fun aBlockMadeAfterTheSessionListingDeletesInTheSameSession() {
        val (sim, s) = cardSim(lib(1))
        val records = ArtBlocks(ledger = PushLedger())
        val f = forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A"))
        f.run(s) { true }
        val photo = sim.device.stored.getValue("artist 001")
        records.add(blocked("Artist 001", photo.crc))
        f.run(s) { true }
        assertEquals(listOf("Artist 001"), deleted())
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aBlockDeletesTheOldBytesAfterItsKeysCacheWasRefetched() {
        val (sim, s) = cardSim(lib(1))
        val old = jpeg(240, 320, 2100)
        val new = jpeg(240, 320, 2200)
        put(s, "Artist 001", old)
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Artist 001", crc(old)))
        val b = Forward.Blocks(records, { "tcp:A" }, { n, m -> m ?: "name:${Names.fold(n)}" }, holds = { if (it == "name:artist 001") setOf(crc(new)) else emptySet() })
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = b).run(s) { true }
        assertEquals(listOf("Artist 001"), deleted())
        assertTrue("artist 001" !in sim.device.stored.keys)
    }

    @Test
    fun aNotFoundDeleteCountsAsDoneOnAUnitThatListsCrcs() {
        val (sim, s) = cardSim(lib(1), "card-art=1", "fail=IMG_DEL:10:1")
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked("Artist 001", sim.device.stored.values.single().crc))
        forward(Lookups(), sweeping = { false }, missing = { true }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun aBlockedPhotosBytesAreNotPushedUnderItsNameUntilTheUnblockAndAnotherNameGetsThem() {
        val (sim, port) = sim(2)
        val s = session(port)
        val p = jpeg(240, 320)
        val records = ArtBlocks(ledger = PushLedger())
        val block = blocked("Artist 001", crc(p), applied = setOf("tcp:A"))
        records.add(block)
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("Artist 002"), begins(sim).map { it.first })
        records.remove(block)
        sim.device.begins.clear()
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertTrue(begins(sim).toString(), "Artist 001" in begins(sim).map { it.first })
    }

    @Test
    fun aBannedPushFailsAndWritesNoRecord() {
        val (sim, port) = sim(1, Proto.minor, Options.IMG_CAP, "fail=IMG_BEGIN:${Err.refused}:1")
        val records = ArtBlocks(ledger = PushLedger())
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        forward(Lookups(), sweeping = { false }, blocks = blocks(records, "tcp:A"), log = { logs += it }).run(session(port)) { true }
        assertTrue(logs.toString(), logs.any { it.startsWith("art current DONE ") && "failed=1" in it })
        assertTrue(records.records().isEmpty())
        assertTrue(sim.device.stored.isEmpty())
    }

    private val stream = listOf(
        PhoneLine("Idol", "YOASOBI", "THE BOOK 3", 213_000, 0, true),
        PhoneLine("Bling-Bang-Bang-Born", "Creepy Nuts", "Bling-Bang-Bang-Born", 200_000, 0, true),
    )

    private fun phoneSim(vararg faults: String): Pair<Sim, Session> {
        val sim = Sim(Options(Board.of("v1"), Faults(faults.toList()), log = { lines += it }, imgDir = tmp.newFolder(), phone = stream, receiver = true), lib(10))
        sims += sim
        val s = session(sim.listen(0))
        waitUntil { device.playback.state.source == Enums.Source.phone }
        return sim to s
    }

    private fun waitUntil(ms: Long = 5_000, what: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000L
        while (!what() && System.nanoTime() < end) Thread.sleep(10)
        assertTrue(what())
    }

    private fun now() = System.nanoTime() / 1_000_000

    private fun pendingFile() = File(tmp.root, "art/pending.txt")

    private fun pending() = Pending(pendingFile())

    private fun phoneForward(
        looked: Lookups,
        p: Pending,
        rule: PushGate.PhoneArtRule,
        missing: (String) -> Boolean = { false },
        blocks: Forward.Blocks? = null,
        cardDown: () -> Boolean = { false },
    ) = forward(looked, missing = missing, blocks = blocks, gate = { PushGate.open(device, now()) }, pending = p, phoneGate = { PushGate.phoneArt(device, rule) }, cardDown = cardDown)

    private fun transport(s: Session, cmd: Int) = assertTrue(s.call(Msg.TRANSPORT, Req.transport(cmd)) is Session.Result.Ok)

    private fun pause(s: Session) {
        transport(s, Enums.TransportCmd.pause)
        waitUntil { device.playback.state.playing == false }
    }

    private fun begins(sim: Sim) = sim.device.begins.toList()

    private val released = "v0.4.4"

    private fun capped(version: String, art: Int, held: Boolean, dropped: String? = Forward.CAP_DROPPED) {
        val s = Sim(Options(Board.of("v1"), Faults(if (art > 0) listOf("card-art=$art") else emptyList()), log = { lines += it }, imgDir = tmp.newFolder(), minor = Proto.minor, version = version), lib(10))
        sims += s
        val p = pending().also { it.take(listOf("YOASOBI" to null)) }
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val looked = Lookups()
        forward(looked, pending = p, phoneGate = { true }, evicts = { Forward.evictsAtCap(it, dropped) }, log = { logs += it }).run(session(s.listen(0))) { true }
        val b = begins(s).map { it.first }
        assertEquals("$version $dropped", held, logs.any { it.startsWith("art pushes held, the unit lists ") })
        if (held) {
            assertEquals("$version $dropped", emptyList<String>(), b)
            assertEquals("$version $dropped", emptyList<String>(), looked.names.toList())
        } else {
            assertTrue("$version $dropped", "YOASOBI" in b && "Artist 002" in b)
        }
    }

    private fun patched(version: String, minor: Boolean = false): String {
        val v = checkNotNull(Releases.version(version))
        return if (minor) "v${v[0]}.${v[1] + 1}.0" else "v${v[0]}.${v[1]}.${v[2] + 1}"
    }

    @Test
    fun aUnitOverTheCapGetsNoPushOfAnyOrigin() {
        capped(released, 1, held = true)
        capped(released, 1, held = true, dropped = patched(released))
    }

    @Test
    fun theShippedRuleHoldsAnOlderUnitOverTheCapAndNoneAtTheRelease() {
        assertEquals(patched(released), Forward.CAP_DROPPED)
        capped(released, 1, held = true)
        for (v in listOf(patched(released), patched(released, minor = true))) capped(v, 1, held = false)
    }

    @Test
    fun aVersionThatDoesNotParseIsHeldOverTheCap() {
        capped("gate", 1, held = true)
        capped("gate", 1, held = true, dropped = released)
    }

    @Test
    fun atOrAboveThePassedReleaseThePushesGo() {
        capped(released, 1, held = false, dropped = released)
        capped(patched(released), 1, held = false, dropped = released)
    }

    @Test
    fun underTheCapThePushesGo() {
        capped(released, 0, held = false)
    }

    @Test
    fun aUnitCountsAsEvictingWithNoReleaseBelowTheReleaseOrUnparsed() {
        for (v in listOf(released, patched(released, minor = true), "gate", null)) assertTrue("$v", Forward.evictsAtCap(v, null))
        assertTrue(Forward.evictsAtCap(released, patched(released)))
        assertTrue(Forward.evictsAtCap("gate", released))
        assertTrue(Forward.evictsAtCap(null, released))
        assertFalse(Forward.evictsAtCap(released, released))
        assertFalse(Forward.evictsAtCap(patched(released), released))
    }

    @Test
    fun aDevBuildCountsAsNoCapAndAnyOtherUnparsedVersionAsBelow() {
        assertFalse(Forward.evictsAtCap("dev"))
        assertFalse(Forward.evictsAtCap("dev", released))
        for (v in listOf("gate", "sim.v1", "Dev", "dev-v1-0000000000", null)) assertTrue("$v", Forward.evictsAtCap(v))
    }

    @Test
    fun aDevUnitOverTheCapGetsItsLibraryAndPhonePushes() {
        capped("dev", 1, held = false)
        capped("dev", 1, held = false, dropped = patched(released))
    }

    @Test
    fun anUnparsedVersionOtherThanDevIsStillHeldOverTheCap() {
        capped("dev-v1-0000000000", 1, held = true)
        capped("sim.v1", 1, held = true)
    }

    @Test
    fun aFailedCapListingHoldsTheRunAndTheNextRunListsAgain() {
        val (sim, port) = sim(10, Proto.minor, Options.IMG_CAP, "fail=IMG_LIST:${Err.badValue}:1")
        val s = session(port)
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val f = forward(Lookups(), evicts = { true }, log = { logs += it })
        assertEquals(ArtPusher.Stop.GATE, f.run(s) { true }.stop)
        assertTrue(begins(sim).isEmpty())
        assertTrue(logs.toString(), "art pushes held, IMG_LIST error ${Err.badValue}" in logs)
        f.run(s) { true }
        assertTrue(begins(sim).isNotEmpty())
    }

    private fun capLists(evicting: Boolean): Int {
        val (_, port) = sim(10, Proto.minor)
        val s = session(port)
        val f = forward(Lookups(), evicts = { evicting })
        synchronized(lines) { lines.clear() }
        f.run(s) { true }
        f.run(s) { true }
        return lists()
    }

    @Test
    fun theCapTotalIsListedOncePerSession() {
        assertEquals(capLists(false) + 1, capLists(true))
    }

    @Test
    fun aRunThatStartsUnderTheCapStopsAtIt() {
        val (sim, port) = sim(10, Proto.minor, Forward.CAP_BYTES - 3001, "card-art=1")
        val s = session(port)
        val logs: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
        val r = forward(Lookups(), evicts = { true }, log = { logs += it }).run(s) { true }
        assertEquals(ArtPusher.Stop.HELD, r.stop)
        assertEquals(1, begins(sim).size)
        assertTrue(logs.toString(), "art pushes held, the unit lists ${Forward.CAP_BYTES - 1000} bytes and 2000 more at its cap" in logs)
    }

    @Test
    fun aHavePushLeavesTheKeptTotalAsItWas() {
        val (sim, port) = sim(1, Proto.minor, Forward.CAP_BYTES - 5001, "card-art=1")
        val s = session(port)
        val p = pending()
        val f = forward(Lookups(), pending = p, phoneGate = { true }, evicts = { true })
        f.run(s) { true }
        assertEquals(listOf("Artist 001"), begins(sim).map { it.first })
        f.run(s) { true }
        assertEquals(listOf("Artist 001", "Artist 001"), begins(sim).map { it.first })
        p.take(listOf("YOASOBI" to null))
        f.run(s) { true }
        assertEquals("YOASOBI", begins(sim).getOrNull(2)?.first)
    }

    @Test
    fun anUnblockDeleteListsTheTotalAgain() {
        val (sim, port) = sim(10, Proto.minor, Options.IMG_CAP, "card-art=1")
        val s = session(port)
        val name = sim.device.stored.values.single().name
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("name:${Names.fold(name)}", null, "test", "x", "", name, 1))
        val f = forward(Lookups(), missing = { it == name }, blocks = blocks(records, "tcp:A"), evicts = { true })
        assertEquals(ArtPusher.Stop.HELD, f.run(s) { true }.stop)
        assertEquals(listOf(name), deleted())
        assertTrue(begins(sim).isEmpty())
        f.run(s) { true }
        assertTrue(begins(sim).isNotEmpty())
    }

    @Test
    fun underTheHoldTheDeletesStageDeletesAndTheTotalIsListedAgain() {
        val (sim, port) = sim(10, Proto.minor, Options.IMG_CAP, "img-source", "card-art=1")
        val s = session(port, config = Session.Config("test", features = Groups.mask("imgOrigin", "imgSource")))
        val photo = sim.device.stored.values.single()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(blocked(photo.name, photo.crc))
        val f = forward(Lookups(), missing = { it == photo.name }, blocks = blocks(records, "tcp:A"), evicts = { true })
        assertEquals(ArtPusher.Stop.HELD, f.run(s) { true }.stop)
        assertTrue(sim.device.stored.isEmpty())
        assertTrue(begins(sim).isEmpty())
        f.run(s) { true }
        assertTrue(begins(sim).isNotEmpty())
    }

    @Test
    fun aCardInsertListsTheTotalAgain() {
        val (sim, port) = sim(10, Proto.minor, Options.IMG_CAP, "card-art=1")
        sim.insert("b")
        val s = session(port)
        val f = forward(Lookups(), evicts = { true })
        f.run(s) { true }
        val before = begins(sim).size
        assertTrue(before > 0)
        val epoch = device.card.epoch
        sim.insert(FIRST_CARD)
        val end = System.nanoTime() + 5_000_000_000L
        while (device.card.epoch == epoch || device.card.down) {
            check(System.nanoTime() < end) { "no card ready edge" }
            Thread.sleep(10)
        }
        assertEquals(ArtPusher.Stop.HELD, f.run(s) { true }.stop)
        assertEquals(before, begins(sim).size)
    }

    private fun endsFull(stage: String) {
        val faults = Faults(emptyList())
        val sim = Sim(Options(Board.of("v1"), faults, log = { lines += it }, imgDir = tmp.newFolder(), minor = Proto.minor), tagLib("Gemma"))
        sims += sim
        val s = session(sim.listen(0))
        seed(s, "gemma")
        seed(s, "Nobody")
        synchronized(lines) { lines.clear() }
        faults.fail[Msg.IMG_END] = Err.noSpace
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("name:${Names.fold("Nobody")}", null, "test", "x", "", "Nobody", 1))
        val first = when (stage) {
            "phone" -> "YOASOBI"
            "unblock" -> "Artist 002"
            else -> "Artist 001"
        }
        if (stage == "unblock") records.ledger!!.addPush(first, null, Origins.of(phone))
        val p = if (stage == "phone") pending().also { it.take(listOf(first to null)) } else null
        val r = forward(Lookups(), missing = { it != first && it != "Artist 001" }, blocks = blocks(records, "tcp:A"), pending = p, phoneGate = { true }).run(s) { true }
        assertTrue(stage, ArtPusher.full(r))
        assertEquals(stage, listOf("Nobody"), deleted())
        assertEquals(stage, listOf("gemma origin=library"), tags())
        assertEquals(stage, listOf(first), begins())
    }

    @Test
    fun anEndNoSpaceEndsTheDataPushesAndTheDeletesAndTheRetagStillRun() {
        for (stage in listOf("phone", "unblock", "current")) endsFull(stage)
    }

    @Test
    fun underPausedOnlyAPhoneArtistIsHeldWhileTheLinePlaysAndPushedAtThePause() {
        val (sim, s) = phoneSim()
        val p = pending()
        val f = phoneForward(Lookups(), p, PushGate.PhoneArtRule.PausedOnly)
        assertEquals(ArtPusher.Stop.GATE, f.run(s) { true }.stop)
        assertTrue(begins(sim).isEmpty())
        assertEquals(listOf("YOASOBI"), p.list().map { it.name })
        pause(s)
        f.run(s) { true }
        assertEquals(listOf("YOASOBI" to Enums.ImgOrigin.phone), begins(sim))
        assertEquals(setOf("yoasobi"), sim.device.stored.keys)
        assertTrue(p.list().isEmpty())
        assertEquals(0, sim.device.imgDuringStream)
        assertFalse(lines.any { it == "img during stream" })
    }

    @Test
    fun underAnyAPhoneArtistIsPushedWhileTheLinePlays() {
        val (sim, s) = phoneSim()
        val p = pending()
        phoneForward(Lookups(), p, PushGate.PhoneArtRule.Any).run(s) { true }
        assertEquals(true, device.playback.state.playing)
        assertEquals(listOf("YOASOBI" to Enums.ImgOrigin.phone), begins(sim))
        assertEquals(setOf("yoasobi"), sim.device.stored.keys)
        assertTrue(p.list().isEmpty())
        assertTrue(sim.device.imgDuringStream > 0)
        assertFalse(lines.any { "rx LIB_GET" in it || "rx QUEUE_OP" in it })
        assertTrue(lines.any { it == "img during stream" })
    }

    @Test
    fun anArtistSkippedWhilePlayingStaysPendingAndIsPushedAtTheNextPause() {
        val (sim, s) = phoneSim()
        val p = pending()
        val f = phoneForward(Lookups(), p, PushGate.PhoneArtRule.PausedOnly)
        f.run(s) { true }
        transport(s, Enums.TransportCmd.next)
        waitUntil { device.playback.state.title == "Bling-Bang-Bang-Born" }
        f.run(s) { true }
        assertTrue(begins(sim).isEmpty())
        assertEquals(listOf("YOASOBI", "Creepy Nuts"), p.list().map { it.name })
        pause(s)
        f.run(s) { true }
        assertEquals(setOf("YOASOBI", "Creepy Nuts"), begins(sim).map { it.first }.toSet())
        assertEquals(setOf("yoasobi", "creepy nuts"), sim.device.stored.keys)
        assertTrue(p.list().isEmpty())
        assertEquals(0, sim.device.imgDuringStream)
    }

    @Test
    fun tenClosedGateRunsKeepTheEntryAndARestartKeepsTheSet() {
        val (sim, s) = phoneSim()
        val f = phoneForward(Lookups(), pending(), PushGate.PhoneArtRule.PausedOnly)
        repeat(10) { assertEquals(ArtPusher.Stop.GATE, f.run(s) { true }.stop) }
        assertEquals("YOASOBI\t\n", pendingFile().readText())
        val again = pending()
        assertEquals(listOf("YOASOBI"), again.list().map { it.name })
        pause(s)
        phoneForward(Lookups(), again, PushGate.PhoneArtRule.PausedOnly).run(s) { true }
        assertEquals(listOf("YOASOBI" to Enums.ImgOrigin.phone), begins(sim))
        assertEquals("", pendingFile().readText())
    }

    @Test
    fun anArtistWithNoPhotoLeftLeavesTheSet() {
        val (sim, s) = phoneSim()
        val p = pending()
        phoneForward(Lookups(), p, PushGate.PhoneArtRule.Any, missing = { it == "YOASOBI" }).run(s) { true }
        assertTrue(p.list().isEmpty())
        assertTrue(sim.device.stored.isEmpty())
    }

    @Test
    fun aNetworkErrorKeepsTheEntry() {
        val (_, s) = phoneSim()
        val p = pending()
        forward(Lookups(), fail = true, gate = { PushGate.open(device, now()) }, pending = p, phoneGate = { PushGate.phoneArt(device, PushGate.PhoneArtRule.Any) }).run(s) { true }
        assertEquals(listOf("YOASOBI"), p.list().map { it.name })
    }

    @Test
    fun thePageExitPushesTheSetThroughTheOrdinaryGate() {
        val (sim, s) = phoneSim("phone-exit=5000")
        val p = pending()
        val f = phoneForward(Lookups(), p, PushGate.PhoneArtRule.PausedOnly)
        f.run(s) { true }
        assertEquals(Enums.Source.phone, device.playback.state.source)
        assertEquals(listOf("YOASOBI"), p.list().map { it.name })
        assertTrue(begins(sim).isEmpty())
        waitUntil(10_000) { device.playback.state.output == Enums.Output.wired && device.playback.state.source == Enums.Source.local }
        waitUntil { PushGate.open(device, now()) }
        f.run(s) { true }
        assertEquals("YOASOBI" to Enums.ImgOrigin.phone, begins(sim).first())
        assertTrue("yoasobi" in sim.device.stored.keys)
        assertTrue(p.list().isEmpty())
        assertEquals(0, sim.device.imgDuringStream)
    }

    @Test
    fun aPhonePushRefusedAtItsBeginStaysPendingAndTheBlockDeletesRun() {
        val (sim, s) = phoneSim("fail=IMG_BEGIN:${net.seilent.funecomp.proto.gen.Err.noSpace}")
        val p = pending()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("x", "x", "test", "x", "", "Nobody", 1))
        phoneForward(Lookups(), p, PushGate.PhoneArtRule.Any, blocks = blocks(records, "tcp:A")).run(s) { true }
        assertEquals(listOf("YOASOBI"), p.list().map { it.name })
        assertTrue(sim.device.stored.isEmpty())
        assertTrue(records.pending("tcp:A").isEmpty())
    }

    @Test
    fun anEntryWaitsWhileABlockDeleteOnItsResolvedKeyIsPending() {
        val (sim, s) = phoneSim()
        val p = pending()
        val records = ArtBlocks(ledger = PushLedger())
        records.add(ArtBlocks.Block("mb-y", "mb-y", "test", "x", "", "YOASOBI", 1))
        val b = Forward.Blocks(records, { "tcp:A" }, { n, m -> if (n == "YOASOBI") "mb-y" else m ?: "name:$n" })
        phoneForward(Lookups(), p, PushGate.PhoneArtRule.Any, blocks = b).run(s) { true }
        assertTrue(begins(sim).isEmpty())
        assertEquals(listOf("YOASOBI"), p.list().map { it.name })
    }

    @Test
    fun thePlayingArtistGoesBeforeOlderEntries() {
        pendingFile().apply { parentFile.mkdirs() }.writeText("Creepy Nuts\t\nOld One\t\n")
        val (sim, s) = phoneSim()
        phoneForward(Lookups(), pending(), PushGate.PhoneArtRule.Any).run(s) { true }
        assertEquals(listOf("YOASOBI", "Creepy Nuts", "Old One"), begins(sim).map { it.first })
    }

    @Test
    fun aCardRunClosesThePhoneStage() {
        val (sim, s) = phoneSim()
        val p = pending()
        p.take(listOf("YOASOBI" to null))
        assertEquals(ArtPusher.Stop.GATE, phoneForward(Lookups(), p, PushGate.PhoneArtRule.Any, cardDown = { true }).run(s) { true }.stop)
        assertTrue(begins(sim).isEmpty())
        assertEquals(listOf("YOASOBI"), p.list().map { it.name })
    }

    @Test
    fun aListSeenAgainIsNotAddedBackAfterItsPush() {
        val p = pending()
        val yoasobi = listOf("YOASOBI" to null)
        p.take(yoasobi)
        p.remove(listOf("YOASOBI"))
        p.take(yoasobi)
        assertTrue(p.list().isEmpty())
        p.take(emptyList())
        p.take(yoasobi)
        assertEquals(listOf(Pending.Entry("YOASOBI", null)), p.list())
        p.take(listOf("YOASOBI" to null, "Creepy Nuts" to "mb-c"))
        assertEquals(listOf(Pending.Entry("YOASOBI", null), Pending.Entry("Creepy Nuts", "mb-c")), Pending(pendingFile()).list())
    }
}
