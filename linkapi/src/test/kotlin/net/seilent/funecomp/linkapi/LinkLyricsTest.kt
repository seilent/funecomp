package net.seilent.funecomp.linkapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.LyrGetReply
import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.proto.lyricsCrc
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Out
import net.seilent.funecomp.sim.Sim
import net.seilent.funekit.api.LyricCopy
import net.seilent.funekit.core.Lrc
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

@OptIn(ExperimentalCoroutinesApi::class)
class LinkLyricsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val timers = Channel<Pair<Long, () -> Unit>>(Channel.UNLIMITED)
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }
    private val logs = CopyOnWriteArrayList<String>()
    @Volatile private var onLog: (String) -> Unit = {}
    private val ports = ArrayList<SimPort>()
    private val lib = Library.synthetic()
    private val track = lib.tracks.first().id
    private val id = java.lang.Long.toUnsignedString(track)

    @After
    fun tearDown() {
        ports.forEach { it.stop() }
        inbox.shutdownNow()
    }

    private class Asks(r: Rig) {
        private val q = LinkedBlockingQueue<FakePort.Ask>()

        init {
            r.port.asked = { q.put(r.port.asks.last()) }
        }

        fun next(): FakePort.Ask = checkNotNull(q.poll(WAIT_S, TimeUnit.SECONDS)) { "no ask came" }
    }

    private fun next(events: LinkedBlockingQueue<Any>): Any = checkNotNull(events.poll(WAIT_S, TimeUnit.SECONDS)) { "nothing came" }

    private fun copy(n: Int, tag: String = "x") = (0 until n).map { LyrLine(it * 1000L, "$tag$it") }

    private fun crc(all: List<LyrLine>) = lyricsCrc(Enums.LyricsKind.synced, all)

    private fun head(all: List<LyrLine>, upTo: Int = all.size) = LyrGetReply(crc(all), Enums.LyricsKind.synced, all.size.toLong(), 0, upTo < all.size, all.take(upTo)).encode()

    private fun TestScope.started(all: List<LyrLine> = copy(3), snap: Long = 3): Rig = Rig().also {
        it.port.hello(snap = snap, lib = 7)
        it.port.state(State(track = 5, lyrics = true, lyricsCrc = crc(all), snapRev = snap))
        runCurrent()
    }

    private fun texts(text: String?) = checkNotNull(text) { "no lyrics read" }.lines().map { it.substringAfter(']') }

    private fun Rig.gets() = port.asks.count { it.type == Msg.LYR_GET }

    private fun inline(r: Rig, vararg replies: (FakePort.Ask) -> Unit): LinkLyrics {
        val q = ArrayDeque(replies.toList())
        r.port.asked = { q.removeFirst()(r.port.asks.last()) }
        return LinkLyrics(r.core, MutableStateFlow(true), r.shown, Dispatchers.Unconfined) {}
    }

    private fun ready(all: List<LyrLine>) = State(track = 5, lyrics = true, lyricsCrc = crc(all), snapRev = 3, card = Enums.Card.ready)

    @Test
    fun aCardRefusalUnderAReadyStateAsksOnceMoreOnTheNextReadyState() = runTest {
        val all = copy(2)
        val r = Rig()
        r.port.hello(snap = 3, lib = 7)
        r.port.state(ready(all))
        runCurrent()
        val lyrics = inline(r, { it.fail(Err.noCard) }, { it.ok(head(all)) })
        val got = async { lyrics.lyrics(5) }
        runCurrent()
        assertEquals("premise: the card refusal came", 1, r.gets())
        assertFalse("the read waits for the card", got.isCompleted)
        r.port.state(ready(all))
        runCurrent()
        assertEquals("the next ready STATE asks once more", 2, r.gets())
        assertEquals(2, texts(got.await()).size)
        r.port.state(ready(all))
        runCurrent()
        assertEquals("and only once", 2, r.gets())
    }

    @Test
    fun aFailedReadOfAnEarlierSessionBumpsNothingAfterAReconnect() = runTest {
        val r = started()
        val lyrics = inline(r, { it.fail(Err.badValue) })
        val got = async { lyrics.lyrics(5) }
        runCurrent()
        assertNull(got.await())
        r.port.close()
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        val at = lyrics.revision.value
        r.shown.value = false
        r.shown.value = true
        assertEquals("a failure of the old session asks nothing after the reconnect", at, lyrics.revision.value)
    }

    @Test
    fun aNoLibraryOrStaleReadIsAskedAgainWhenNowPlayingOpens() = runTest {
        val r = started()
        val lyrics = inline(r, { it.fail(Err.noLibrary) }, { it.fail(Err.staleRev) })
        val got = async { lyrics.lyrics(5) }
        runCurrent()
        assertNull(got.await())
        val at = lyrics.revision.value
        r.shown.value = false
        r.shown.value = true
        assertEquals("a noLibrary read is asked again on the next open", at + 1, lyrics.revision.value)
        val stale = async { lyrics.lyrics(5) }
        runCurrent()
        assertNull(stale.await())
        r.shown.value = false
        r.shown.value = true
        assertEquals("a staleRev read is asked again on the next open", at + 2, lyrics.revision.value)
    }

    @Test
    fun aBusyAfterARestartWaitsTheFirstBackoffAgain() = runTest {
        val all = copy(6)
        val r = started(all)
        val lyrics = inline(
            r,
            { it.fail(Err.busy) },
            {
                r.shown.value = false
                it.ok(head(all, 3))
            },
            { it.fail(Err.busy) },
            { it.ok(head(all)) },
        )
        val got = async { lyrics.lyrics(5) }
        runCurrent()
        assertEquals("premise: the first ask is busy", 1, r.gets())
        r.port.advance(Proto.backoffMs[0])
        runCurrent()
        assertEquals("premise: the backoff asks again and the hide cuts the read", 2, r.gets())
        r.shown.value = true
        runCurrent()
        assertEquals("premise: the next show restarts the read and is busy", 3, r.gets())
        r.port.advance(Proto.backoffMs[0] - 1)
        runCurrent()
        assertEquals(3, r.gets())
        r.port.advance(1)
        runCurrent()
        assertEquals("a busy after a restart waits the first backoff again", 4, r.gets())
        assertEquals(6, texts(got.await()).size)
    }

    @Test
    fun aNewSessionBumpsTheRevision() = runTest {
        val r = Rig()
        val at = r.lyrics.revision.value
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        val first = r.lyrics.revision.value
        assertTrue("a hello bumps the revision", first > at)
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = 1, snapRev = 3))
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = 1, snapRev = 3, positionMs = 1000))
        assertEquals("a STATE of the same copy bumps nothing", first, r.lyrics.revision.value)
        r.port.close()
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        assertTrue("the next session bumps it again", r.lyrics.revision.value > first)
    }

    @Test
    fun aReadStopsBetweenPagesWhenNowPlayingLeavesAndResumesOnTheNextShow() = runTest {
        val all = copy(6)
        val r = started(all)
        val events = LinkedBlockingQueue<Any>()
        r.port.asked = { events.put(r.port.asks.last()) }
        val got = async(Dispatchers.Default) { r.lyrics.lyrics(5) }
        val first = next(events) as FakePort.Ask
        assertEquals(0L, first.body.long(Tags.LyrGet.offset))
        backgroundScope.launch(Dispatchers.Unconfined) { r.shown.subscriptionCount.collect { if (it > 0) events.put(GATE) } }
        r.shown.value = false
        first.ok(head(all, 3))
        assertSame("the read waits at the gate before any later page", GATE, next(events))
        assertEquals("no page is asked while now playing is gone", 1, r.gets())
        assertFalse(got.isCompleted)
        r.shown.value = true
        val again = next(events) as FakePort.Ask
        assertEquals("the next show reads the copy from its start", 0L, again.body.long(Tags.LyrGet.offset))
        again.ok(head(all))
        assertEquals(all.map { it.text }, texts(got.await()))
        assertEquals(2, r.gets())
    }

    @Test
    fun aFailedReadIsAskedAgainWhenNowPlayingOpens() = runTest {
        val r = started()
        val asks = Asks(r)
        val got = async { r.lyrics.lyrics(5) }
        runCurrent()
        asks.next().fail(Err.badValue)
        assertNull(got.await())
        val at = r.lyrics.revision.value
        r.shown.value = false
        assertEquals("no bump while now playing is gone", at, r.lyrics.revision.value)
        r.shown.value = true
        assertEquals("the next open bumps the revision once", at + 1, r.lyrics.revision.value)
        r.shown.value = false
        r.shown.value = true
        assertEquals("a later open bumps nothing more", at + 1, r.lyrics.revision.value)
    }

    @Test
    fun theReadWaitsForNowPlayingAndAsksOnce() = runTest {
        val all = copy(3)
        val r = started(all)
        r.shown.value = false
        val asks = Asks(r)
        val got = async { r.lyrics.lyrics(5) }
        runCurrent()
        assertEquals("the read waits at the gate", 1, r.shown.subscriptionCount.value)
        assertEquals(0, r.gets())
        r.shown.value = true
        runCurrent()
        asks.next().ok(head(all))
        assertEquals(3, texts(got.await()).size)
        val at = r.lyrics.revision.value
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = crc(all), snapRev = 3, positionMs = 1000))
        assertEquals("a seek bumps nothing, so the copy is read once", at, r.lyrics.revision.value)
        assertEquals(1, r.gets())
    }

    @Test
    fun notFoundReadsNoneAndAsksNoMoreOnAReopen() = runTest {
        val r = started()
        val asks = Asks(r)
        val got = async { r.lyrics.lyrics(5) }
        runCurrent()
        asks.next().fail(Err.notFound)
        assertNull(got.await())
        val at = r.lyrics.revision.value
        r.shown.value = false
        r.shown.value = true
        assertEquals("a reopen asks nothing again", at, r.lyrics.revision.value)
        assertEquals(1, r.gets())
    }

    @Test
    fun aStaleIdAsksOnceUntilSnapRevMoves() = runTest {
        val all = copy(2)
        val r = started(all)
        val asks = Asks(r)
        val got = async { r.lyrics.lyrics(5) }
        runCurrent()
        asks.next().fail(Err.staleRev)
        assertNull(got.await())
        val at = r.lyrics.revision.value
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = crc(all), snapRev = 3))
        assertEquals("the same snap asks nothing again", at, r.lyrics.revision.value)
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = crc(all), snapRev = 4))
        assertEquals("a snap move bumps the revision", at + 1, r.lyrics.revision.value)
        val again = async { r.lyrics.lyrics(5) }
        runCurrent()
        asks.next().ok(head(all))
        assertEquals(2, texts(again.await()).size)
        assertEquals(2, r.gets())
    }

    @Test
    fun aCopyReadAtTheReleaseIsDroppedAtATrackChange() = runTest {
        val held = copy(2, "b")
        val later = copy(3, "c")
        val r = started()
        val lyrics = inline(r, { it.ok(head(held)) }, { it.ok(head(later)) })
        lyrics.hold(5)
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = crc(held), snapRev = 3))
        lyrics.hold(null)
        runCurrent()
        assertEquals("premise: the release read the unit's copy", 1, r.gets())
        r.port.state(State(track = 6, lyrics = true, lyricsCrc = 9, snapRev = 3))
        r.port.state(State(track = 5, lyrics = true, lyricsCrc = crc(later), snapRev = 3))
        runCurrent()
        assertEquals("a read after a track change takes the unit's copy", later.map { it.text }, texts(lyrics.lyrics(5)))
        assertEquals(2, r.gets())
    }

    private fun lrc(text: String) = File(tmp.root.resolve("lrc").apply { mkdirs() }, "$id.lrc").writeText(text)

    private fun lines(n: Int, tag: String = "x", len: Int = 64) = (0 until n).joinToString("") { "[%02d:%02d.00]%s\n".format(it / 60, it % 60, (tag + it).padEnd(len, '.').take(len)) }

    private fun stamped(n: Int, tag: String) = (0 until n).joinToString("") { i ->
        (0 until 3).joinToString("") { k -> "[%02d:%02d.00]".format((i * 3 + k) / 60, (i * 3 + k) % 60) } + (tag + i).padEnd(40, '.') + "\n"
    }

    private fun open(minor: Int = Proto.minor, features: Long? = null, faults: List<String> = emptyList()): Pair<SimPort, LinkLyrics> {
        val f = Faults(faults)
        val sim = Sim(Options(Board.of("v1"), f, minor = minor, lrcDir = tmp.root.resolve("lrc"), log = { s -> logs += s; onLog(s) }), lib)
        if (features != null) f.features = features
        val p = SimPort(sim, { System.nanoTime() / 1_000_000 }, { ms, block -> timers.trySend(ms to block) }).also { ports += it }
        val core = LinkCore(p, inbox)
        val lyrics = LinkLyrics(core, MutableStateFlow(true), MutableStateFlow(true)) {}
        p.start()
        runBlocking { withTimeout(WAIT_MS) { core.live.first { it != 0L } } }
        return p to lyrics
    }

    private fun neverTwoPending() {
        var pending = 0
        for (l in logs) {
            if (" rx LYR_GET " in l) pending++
            if (" tx LYR_GET " in l) pending--
            assertTrue(l, pending <= 1)
        }
    }

    @Test(timeout = 30_000)
    fun anLrcPutBetweenPagesReadsOnlyTheNewText() = runBlocking {
        lrc(stamped(160, "old"))
        val (p, lyrics) = open()
        val text = stamped(160, "new").toByteArray()
        var fired = false
        onLog = { s ->
            if (!fired && s.startsWith("lyr get track=$id offset=0 ")) {
                fired = true
                p.sim.device.request(Msg.LRC_PUT, Node.decode("LRC_PUT", Req.lrcPut(track, lib.rev, text, CRC32().apply { update(text) }.value)), object : Out {
                    override fun push(type: Int, payload: ByteArray) {}
                })
            }
        }
        val first = withTimeout(WAIT_MS) { lyrics.lyrics(track) }
        assertTrue("premise: the put restarted the read", logs.any { it == "lyr restart track=$id" })
        assertNull("a copy for another crc than STATE's is not shown", first)
        val at = lyrics.revision.value
        p.request(Msg.TRANSPORT, Req.transport(Enums.TransportCmd.seek, seekMs = 1000)) {}
        withTimeout(WAIT_MS) { lyrics.revision.first { it > at } }
        val got = texts(withTimeout(WAIT_MS) { lyrics.lyrics(track) })
        assertTrue("the STATE of the new crc reads only the new text", got.isNotEmpty() && got.all { it.startsWith("new") })
        neverTwoPending()
    }

    @Test(timeout = 30_000)
    fun busyIsRetriedOnTheBackoff() = runBlocking {
        lrc(lines(2))
        val (p, lyrics) = open(faults = listOf("busy=LYR_GET:2"))
        val read = async(Dispatchers.Default) { runCatching { lyrics.lyrics(track) } }
        val timed = withTimeout(WAIT_MS) {
            select<Pair<Long, () -> Unit>?> {
                timers.onReceive { it }
                read.onJoin { null }
            }
        }
        assertFalse("a busy waits on its backoff instead of ending the read", read.isCompleted)
        val (first, fire) = checkNotNull(timed)
        assertEquals(Proto.backoffMs[0], first)
        assertEquals(1, p.asked(Msg.LYR_GET))
        assertFalse(read.isCompleted)
        fire()
        val (second, again) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(Proto.backoffMs[1], second)
        assertEquals(2, p.asked(Msg.LYR_GET))
        again()
        assertEquals(2, texts(withTimeout(WAIT_MS) { read.await() }.getOrThrow()).size)
        assertEquals(3, p.asked(Msg.LYR_GET))
    }

    @Test(timeout = 30_000)
    fun theReadGateIsBit11NotTheMinor() = runBlocking {
        lrc(lines(2))
        val (old, oldLyrics) = open(minor = 6)
        assertNull(withTimeout(WAIT_MS) { oldLyrics.lyrics(track) })
        assertEquals(0, old.asked(Msg.LYR_GET))
        val (masked, maskedLyrics) = open(features = Groups.all and Groups.mask("lyricsGet").inv())
        assertNull(withTimeout(WAIT_MS) { maskedLyrics.lyrics(track) })
        assertEquals(0, masked.asked(Msg.LYR_GET))
        val (forced, forcedLyrics) = open(minor = 6, features = Groups.all)
        assertEquals(2, texts(withTimeout(WAIT_MS) { forcedLyrics.lyrics(track) }).size)
        assertEquals(1, forced.asked(Msg.LYR_GET))
    }

    @Test(timeout = 30_000)
    fun a1024LineFileTakesSixPages() = runBlocking {
        lrc(lines(1024, len = 53))
        val (p, lyrics) = open()
        assertEquals(1024, texts(withTimeout(WAIT_MS) { lyrics.lyrics(track) }).size)
        assertEquals(6, p.asked(Msg.LYR_GET))
        neverTwoPending()
    }

    @Test(timeout = 30_000)
    fun fifteenLinesOf4096BytesTakeEightPages() = runBlocking {
        lrc((0 until 15).joinToString("") { "[00:%02d.00]%s\n".format(it, "a".repeat(4097)) })
        val (p, lyrics) = open()
        val got = texts(withTimeout(WAIT_MS) { lyrics.lyrics(track) })
        assertEquals(15, got.size)
        assertTrue(got.all { it.length == Proto.lyrLineMax })
        assertEquals(8, p.asked(Msg.LYR_GET))
    }

    private fun ms(c: LyricCopy?) = Lrc.parse(checkNotNull(c) { "no copy read" }.text.toByteArray()).lines.map { it.ms }

    @Test(timeout = 30_000)
    fun anOffsetSetShiftsTheLinesOnceAndADifferentBodyResetsIt() = runBlocking {
        lrc("[00:01.00]one\n[00:03.00]two\n")
        val (p, lyrics) = open()
        val first = withTimeout(WAIT_MS) { lyrics.copy(track) }
        assertEquals(listOf(1000L, 3000L), ms(first))
        assertEquals("premise: the copy is read at no offset", 0, withTimeout(WAIT_MS) { lyrics.offsetMs(track) })
        val set = lyrics.revision.value
        withTimeout(WAIT_MS) { lyrics.setOffset(track, 1500) }
        withTimeout(WAIT_MS) { lyrics.revision.first { it > set } }
        val shifted = withTimeout(WAIT_MS) { lyrics.copy(track) }
        assertEquals("the copy carries the offset its lines hold", 1500, shifted?.carriedMs)
        assertEquals("the lines are the unit's, shifted once", listOf(0L, 1500L), ms(shifted))
        assertEquals("the offset reads back", 1500, withTimeout(WAIT_MS) { lyrics.offsetMs(track) })
        val body = "[00:01.00]one\n[00:03.00]two\n[00:05.00]three\n".toByteArray()
        val put = lyrics.revision.value
        p.request(Msg.LRC_PUT, Req.lrcPut(track, lib.rev, body, CRC32().apply { update(body) }.value)) {}
        withTimeout(WAIT_MS) { lyrics.revision.first { it > put } }
        val reset = withTimeout(WAIT_MS) { lyrics.copy(track) }
        assertEquals("a different body carries no offset", 0, reset?.carriedMs)
        assertEquals(listOf(1000L, 3000L, 5000L), ms(reset))
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val WAIT_S = 10L
        val GATE = Any()
    }
}
