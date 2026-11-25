package net.seilent.funecomp

import android.content.Context
import android.util.Log
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.Transport
import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.Frame
import net.seilent.funecomp.proto.FrameReader
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.PlayLogReply
import net.seilent.funecomp.proto.ScrobDone
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.artist.Accounts
import net.seilent.funekit.artist.AppPair
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import net.seilent.funekit.artist.ScrobbleQueue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobblesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val bodies = CopyOnWriteArrayList<String>()

    private val net = object : Http {
        override fun get(url: String, headers: Map<String, String>) = Response(200, "{\"valid\":true,\"user_name\":\"fake\"}".toByteArray())

        override fun post(url: String, headers: Map<String, String>, body: ByteArray): Response {
            check(url.startsWith("https://api.listenbrainz.org/")) { "sent to $url" }
            bodies += String(body)
            return Response(200, "{\"status\":\"ok\"}".toByteArray())
        }
    }

    private val idle = object : Transport {
        override fun open() {}

        override fun read(buf: ByteArray) = -1

        override fun write(bytes: ByteArray) {}

        override fun close() {}
    }

    private fun session() = Session(idle, object : Session.Listener {}, Session.Config("test"))

    @Before
    fun setUp() {
        app.getSharedPreferences("scrobble", Context.MODE_PRIVATE).edit().putBoolean("listenbrainz", true).putString("token", "fake-token").commit()
        Scrobbles.init(app, AppPair.EMPTY, net) {}
        Scrobbles.idle()
    }

    @After
    fun tearDown() {
        sessions.forEach { it.close("test") }
        Scrobbles.reset()
        BindTokens.reset()
    }

    private val sessions = ArrayList<Session>()
    private val at = System.currentTimeMillis() / 1000 - 86400
    private val entered = CountDownLatch(1)
    private val go = CountDownLatch(1)
    private val reads = AtomicInteger()
    private val tries = AtomicInteger()
    @Volatile private var down = false

    private val account = object : Http {
        override fun get(url: String, headers: Map<String, String>): Response {
            if ("/listens" !in url) return Response(200, "{\"valid\":true,\"user_name\":\"fake\"}".toByteArray())
            tries.incrementAndGet()
            if (down) throw IOException("offline")
            val n = reads.incrementAndGet()
            Log.i(Remote.TAG, "test get $n ${url.substringAfter("max_ts=").substringBefore('&')}")
            if (n == 1) {
                entered.countDown()
                check(go.await(5, TimeUnit.SECONDS))
            }
            val page = if (n == 1) List(100) { "{\"listened_at\":${at + 30},\"track_metadata\":{\"artist_name\":\"Filler\",\"track_name\":\"F$it\"}}" } else listOf("{\"listened_at\":$at,\"track_metadata\":{\"artist_name\":\"Radiohead\",\"track_name\":\"Airbag\"}}")
            return Response(200, "{\"payload\":{\"count\":${page.size},\"listens\":[${page.joinToString(",")}]}}".toByteArray())
        }

        override fun post(url: String, headers: Map<String, String>, body: ByteArray): Response {
            Log.i(Remote.TAG, "test post ${if ("playing_now" in String(body)) "now" else "listen"}")
            return Response(200, "{\"status\":\"ok\"}".toByteArray())
        }
    }

    private class Dap(val board: String, private val reply: (Node) -> ByteArray?) : Transport {
        private val inbound = LinkedBlockingQueue<ByteArray>()
        private val reader = FrameReader()
        private var pending: ByteArray? = null
        private val held = ArrayList<Frame>()
        @Volatile private var closed = false
        val asked: MutableList<Node> = CopyOnWriteArrayList()
        val holding = CountDownLatch(1)

        override fun open() {}

        override fun read(buf: ByteArray): Int {
            var b = pending
            while (b == null) {
                if (closed) return -1
                b = inbound.poll(50, TimeUnit.MILLISECONDS)
            }
            val n = minOf(buf.size, b.size)
            b.copyInto(buf, 0, 0, n)
            pending = if (n < b.size) b.copyOfRange(n, b.size) else null
            return n
        }

        override fun write(bytes: ByteArray) {
            if (closed) throw IOException("closed")
            for (f in reader.feed(bytes)) {
                if (!f.wantsReply) continue
                when (f.type) {
                    Msg.HELLO -> inbound.put(Frame(f.type, Proto.flagReply, f.seq, HelloReply(Proto.major, Proto.minor, board, "fake", 240, 320, 240, 320, Proto.maxPayload, 30_000, 5_000, Groups.all, 1, 1).encode()).encode())
                    Msg.PLAYLOG_GET, Msg.PLAYLOG_ACK -> {
                        val n = Node.decode(Msg.info.getValue(f.type).name, f.payload)
                        asked += n
                        val body = reply(n)
                        synchronized(held) {
                            if (body == null) {
                                held += f
                                holding.countDown()
                            } else {
                                inbound.put(Frame(f.type, Proto.flagReply, f.seq, body).encode())
                            }
                        }
                    }
                    else -> inbound.put(Frame(f.type, Proto.flagReply or Proto.flagError, f.seq, ErrorReply(3).encode()).encode())
                }
            }
        }

        fun release(code: Int) = synchronized(held) {
            held.forEach { inbound.put(Frame(it.type, Proto.flagReply or Proto.flagError, it.seq, ErrorReply(code).encode()).encode()) }
            held.clear()
            inbound.put(Frame(Msg.STATE, 0, 900, State().encode()).encode())
        }

        override fun close() {
            closed = true
        }
    }

    private fun linkedTo(dap: Dap, playLog: Boolean = true, pushed: CountDownLatch? = null, cardLog: Boolean = false): Session {
        val ready = CountDownLatch(1)
        val s = Session(dap, object : Session.Listener {
            override fun onHello(hello: HelloReply) = ready.countDown()

            override fun onPush(type: Int, body: Node) {
                pushed?.countDown()
            }
        }, Session.Config("test"))
        sessions += s
        Thread { s.run() }.apply { isDaemon = true }.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        Scrobbles.linked(s, playLog, dap.board, cardLog)
        return s
    }

    private fun exposed(seq: Long = 1, startLocalS: Long = at, zoneS: Int? = 0, title: String = "Airbag") =
        PlayEntry(seq, startLocalS, 200_000, 240_000, 7, title, "Radiohead", listOf("Radiohead"), zoneS = zoneS, exposed = true)

    private fun checking(net: Http = account) {
        Scrobbles.reset()
        app.getSharedPreferences("scrobble", Context.MODE_PRIVATE).edit().putString("listenbrainzUser", "fake").commit()
        val dir = File(app.filesDir, "scrobble")
        File(dir, "own.listenbrainz").apply { dir.mkdirs() }.writeText("from\t${at - 86400}\nc\t0\n")
        ShadowLog.clear()
        Scrobbles.init(app, AppPair.EMPTY, net) {}
    }

    private fun events() = ShadowLog.getLogsForTag(Remote.TAG).map { it.msg }.filter { it.startsWith("test ") || it.startsWith("playlog: ack error") || it.startsWith("playlog: get error") }

    private fun waitFor(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            Thread.sleep(20)
        }
    }

    private fun state(pos: Long) = State(
        source = Enums.Source.local, track = 7, title = "Airbag", artist = "Radiohead", durationMs = 60_000,
        positionMs = pos, sampleMs = 1_000_000 + pos, playing = true, libRev = 3,
    )

    private fun play() {
        Scrobbles.state(state(0), 2_000_000_000_000)
        Scrobbles.state(state(31_000), 2_000_000_031_000)
        Scrobbles.idle()
    }

    private fun listens() = bodies.count { "playing_now" !in it }

    private fun nowPlaying() = bodies.count { "playing_now" in it }

    @Test
    fun withTheLogTheCrossingQueuesNothingAndNowPlayingStillGoes() {
        Scrobbles.linked(session(), true)
        play()
        assertEquals(0, listens())
        assertEquals(1, nowPlaying())
    }

    @Test
    fun withoutTheLogTheCrossingGoesOutLive() {
        Scrobbles.linked(session(), false)
        play()
        assertEquals(1, listens())
        assertEquals(1, nowPlaying())
    }

    @Test
    fun aBookSendsNoNowPlayingAndNoListen() {
        Scrobbles.linked(session(), false)
        Scrobbles.state(state(0).copy(book = true), 2_000_000_000_000)
        Scrobbles.state(state(31_000).copy(book = true), 2_000_000_031_000)
        Scrobbles.idle()
        assertEquals(0, nowPlaying())
        assertEquals(0, listens())
    }

    @Test
    fun aSecondYieldWhileAFlushIsPendingPostsNoOther() {
        Scrobbles.reset()
        ScrobbleQueue(File(app.filesDir, "scrobble")).addLog(0xA1, listOf(exposed().logged()), setOf(Accounts.LISTEN_BRAINZ), ZoneOffset.UTC, at + 86400)
        checking()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        Scrobbles.state(State(), 0)
        Scrobbles.flush()
        Scrobbles.state(State(), 0)
        down = true
        go.countDown()
        Scrobbles.idle()
        Scrobbles.idle()
        Scrobbles.idle()
        assertEquals(2, tries.get())
    }

    @Test
    fun aQueuedGetReplyStopsTheCheckBetweenReads() {
        Scrobbles.reset()
        ScrobbleQueue(File(app.filesDir, "scrobble")).addLog(0xA1, listOf(exposed().logged()), setOf(Accounts.LISTEN_BRAINZ), ZoneOffset.UTC, at + 86400)
        down = true
        checking()
        Scrobbles.idle()
        val pushed = CountDownLatch(1)
        val dap = Dap("v1") { null }
        linkedTo(dap, pushed = pushed)
        assertTrue(dap.holding.await(5, TimeUnit.SECONDS))
        down = false
        Scrobbles.flush()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        dap.release(3)
        assertTrue(pushed.await(5, TimeUnit.SECONDS))
        go.countDown()
        Scrobbles.idle()
        Scrobbles.idle()
        assertEquals(listOf("test get 1 ${at + 61}", "playlog: get error 3", "test get 2 ${at + 31}"), events())
    }

    @Test
    fun aQueuedStateStopsTheCheckBetweenReadsAndTheFlushBehindItKeepsItsReads() {
        Scrobbles.reset()
        ScrobbleQueue(File(app.filesDir, "scrobble")).addLog(0xA1, listOf(exposed().logged()), setOf(Accounts.LISTEN_BRAINZ), ZoneOffset.UTC, at + 86400)
        checking()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        Scrobbles.state(state(0), 2_000_000_000_000)
        Scrobbles.state(state(1_000), 2_000_000_001_000)
        go.countDown()
        Scrobbles.idle()
        Scrobbles.idle()
        assertEquals(listOf("test get 1 ${at + 61}", "test post now", "test get 2 ${at + 31}"), events())
    }

    @Test
    fun anAllowPickDuringACheckAsksBetweenItsReadsWhileItsTapLives() {
        Scrobbles.reset()
        BindTokens.reset()
        ScrobbleQueue(File(app.filesDir, "scrobble")).addLog(0xA1, listOf(exposed().logged()), setOf(Accounts.LISTEN_BRAINZ), ZoneOffset.UTC, at + 86400)
        checking()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val asks = CopyOnWriteArrayList<String>()
        val request = BindAsk.Request { _, type, _, _, _ -> asks += Msg.info.getValue(type).name }
        val hello = HelloReply(1, Proto.minor, "v1", "t", 240, 320, 240, 320, 16384, 30_000, 5_000, Groups.all, 1, 1, 4)
        val device = DeviceState().withHello(hello, LINK_FEATURES).withState(State(scrobAuthRev = 0), 0)
        val auths = ScrobAuths(request, BindAsk(request), { "rfcomm:AA:BB:CC:00:00:01" to Any() }, { device }, Scrobbles::wanted, Scrobbles::authPrefs, Scrobbles::later)
        auths.hello()
        auths.state()
        auths.allow(Tap(0) { if (reads.get() >= 2) Tap.LIFE_MS + 1 else 0 }) {}
        go.countDown()
        Scrobbles.idle()
        Scrobbles.idle()
        assertTrue("premise: the check read again after the pick", reads.get() >= 2)
        assertEquals(listOf("BIND_ASK"), asks)
    }

    @Test
    fun aQueuedAckResultStopsTheCheckBetweenReads() {
        checking()
        val pushed = CountDownLatch(1)
        val dap = Dap("v1") { n -> if (n.scope == "PLAYLOG_ACK") null else PlayLogReply(0xA1, 1, false, listOf(exposed()), 1).encode() }
        linkedTo(dap, pushed = pushed)
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertTrue(dap.holding.await(5, TimeUnit.SECONDS))
        dap.release(3)
        assertTrue(pushed.await(5, TimeUnit.SECONDS))
        go.countDown()
        Scrobbles.idle()
        Scrobbles.idle()
        assertEquals(listOf("test get 1 ${at + 61}", "playlog: ack error 3", "test get 2 ${at + 31}"), events())
    }

    private val offline = Http { _, _ -> throw IOException("offline") }

    private fun stored(board: String, vararg entries: PlayEntry): List<Pair<Long, Int?>> {
        Scrobbles.reset()
        Scrobbles.zone = { ZoneId.of("Asia/Tokyo") }
        Scrobbles.init(app, AppPair.EMPTY, offline) {}
        linkedTo(Dap(board) { n -> if (n.scope == "PLAYLOG_ACK") ByteArray(0) else PlayLogReply(0xA1, entries.size.toLong(), false, entries.toList(), 1).encode() })
        val dir = File(app.filesDir, "scrobble")
        waitFor { ScrobbleQueue(dir).after(Accounts.LISTEN_BRAINZ).size == entries.size }
        return ScrobbleQueue(dir).after(Accounts.LISTEN_BRAINZ).map { it.startS to it.z }
    }

    @Test
    fun aPocketBlockEntryWithNoZoneIsStoredAsUtcAndOneWithAZoneUsesIt() {
        assertEquals(listOf(at to 0, at + 300 - 3600 to 3600), stored("pb", exposed(1, at, null), exposed(2, at + 300, 3600, "Lucky")))
    }

    @Test
    fun anotherBoardsEntryWithNoZoneIsReadInThePhoneZone() {
        assertEquals(listOf(at - 32400 to 32400), stored("v1", exposed(1, at, null)))
    }

    private var answer = "{\"status\":\"ok\"}"
    private var code = 200

    private val service = object : Http {
        override fun get(url: String, headers: Map<String, String>) = Response(200, "{\"valid\":true,\"user_name\":\"fake\"}".toByteArray())

        override fun post(url: String, headers: Map<String, String>, body: ByteArray) = Response(code, answer.toByteArray())
    }

    private fun cardGets(dap: Dap) = dap.asked.count { it.scope == "PLAYLOG_GET" && it.bool(3) == true }

    private fun settle(s: Session, dap: Dap) {
        var rounds = 0
        do {
            check(++rounds <= 8)
            val seen = dap.asked.size
            Scrobbles.idle()
            assertTrue(s.call(Msg.PING, ByteArray(0)) is Session.Result.Failed)
        } while (rounds < 2 || dap.asked.size != seen)
    }

    private fun cardDap(entries: (Int) -> List<PlayEntry>): Dap {
        val n = AtomicInteger()
        return Dap("v1") { q ->
            when {
                q.scope == "PLAYLOG_ACK" -> ByteArray(0)
                q.bool(3) == true -> entries(n.incrementAndGet()).let { PlayLogReply(0xC1, it.lastOrNull()?.seq ?: 0, false, it, null).encode() }
                else -> PlayLogReply(0xA1, null, false, emptyList(), null).encode()
            }
        }
    }

    private fun plain(seq: Long) = PlayEntry(seq, at + seq * 300, 200_000, 240_000, 7, "Track $seq", "Radiohead", listOf("Radiohead"), zoneS = 0)

    @Test
    fun theCardLogIsReadFromASignInUntilASignOutOrAnExpiredToken() {
        Scrobbles.reset()
        app.getSharedPreferences("scrobble", Context.MODE_PRIVATE).edit().putString("token", "").commit()
        Scrobbles.init(app, AppPair.EMPTY, service) {}
        val dap = cardDap { n -> if (n == 2) listOf(plain(1)) else emptyList() }
        val s = linkedTo(dap, cardLog = true)
        settle(s, dap)
        assertEquals(0, cardGets(dap))
        Scrobbles.listenBrainzToken("tok")
        waitFor { cardGets(dap) == 1 }
        Scrobbles.signOut(Accounts.LISTEN_BRAINZ)
        Scrobbles.idle()
        Scrobbles.state(State(cardLogSeq = 4), 0)
        settle(s, dap)
        assertEquals(1, cardGets(dap))
        code = 401
        answer = "{\"code\":401}"
        Scrobbles.listenBrainzToken("tok")
        waitFor { cardGets(dap) == 2 && app.getSharedPreferences("scrobble", Context.MODE_PRIVATE).getString("token", "") == "" }
        Scrobbles.idle()
        Scrobbles.state(State(cardLogSeq = 9), 0)
        settle(s, dap)
        assertEquals(2, cardGets(dap))
    }

    @Test
    fun aKeyRefusalStopsTheCardLogAndALaterSendStartsIt() {
        Scrobbles.reset()
        app.getSharedPreferences("scrobble", Context.MODE_PRIVATE).edit().putBoolean("listenbrainz", false).putBoolean("lastfm", true)
            .putString("apiKey", "k".repeat(32)).putString("secret", "s".repeat(32)).putString("lastfmSession", "sk").commit()
        code = 403
        answer = "{\"error\":10,\"message\":\"Invalid API key\"}"
        Scrobbles.init(app, AppPair.EMPTY, service) {}
        val dap = cardDap { n -> if (n == 1) listOf(plain(1)) else emptyList() }
        val s = linkedTo(dap, cardLog = true)
        waitFor { Scrobbles.view.keyRefused.isNotEmpty() }
        Scrobbles.state(State(cardLogSeq = 5), 0)
        settle(s, dap)
        assertEquals(1, cardGets(dap))
        code = 200
        answer = "{\"scrobbles\":{\"@attr\":{\"accepted\":1,\"ignored\":0}}}"
        Scrobbles.flush()
        waitFor { cardGets(dap) == 2 }
    }

    private val sent = CopyOnWriteArrayList<Pair<String, String>>()

    private val both = object : Http {
        override fun get(url: String, headers: Map<String, String>) = Response(200, "{\"valid\":true,\"user_name\":\"fake\"}".toByteArray())

        override fun post(url: String, headers: Map<String, String>, body: ByteArray): Response {
            val b = String(body)
            if (url.startsWith("https://ws.audioscrobbler.com/")) {
                val form = b.split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                if (form["method"] == "track.scrobble") form.filterKeys { it.startsWith("track[") }.values.forEach { sent += Accounts.LAST_FM to it }
                return Response(200, "{\"scrobbles\":{\"@attr\":{\"accepted\":1,\"ignored\":0}}}".toByteArray())
            }
            check(url.startsWith("https://api.listenbrainz.org/")) { "sent to $url" }
            if ("playing_now" !in b) Regex("\"track_name\":\"([^\"]+)\"").findAll(b).forEach { sent += Accounts.LISTEN_BRAINZ to it.groupValues[1] }
            return Response(200, "{\"status\":\"ok\"}".toByteArray())
        }
    }

    private fun sentTo(service: String) = sent.filter { it.first == service }.map { it.second }.sorted()

    private fun bothOn() {
        Scrobbles.reset()
        app.getSharedPreferences("scrobble", Context.MODE_PRIVATE).edit().putBoolean("lastfm", true)
            .putString("apiKey", "k".repeat(32)).putString("secret", "s".repeat(32)).putString("lastfmSession", "sk").commit()
        Scrobbles.init(app, AppPair.EMPTY, both) {}
    }

    private fun doneDap(reply: (Int) -> PlayLogReply): Dap {
        val n = AtomicInteger()
        return Dap("v1") { q ->
            when {
                q.scope == "PLAYLOG_ACK" -> ByteArray(0)
                q.bool(3) == true -> reply(n.incrementAndGet()).encode()
                else -> PlayLogReply(0xA1, null, false, emptyList(), null).encode()
            }
        }
    }

    private fun item(seq: Long) = ScrobDone(seq, at + seq * 300, "Radiohead", "Track $seq", 3)

    private fun acks(dap: Dap) = dap.asked.filter { it.scope == "PLAYLOG_ACK" }

    @Test
    fun aCardEntryTheUnitSentGoesOnlyToTheServicesItLacks() {
        bothOn()
        val dap = cardDap { n -> if (n == 1) listOf(plain(1).copy(sentTo = 1), plain(2).copy(sentTo = 2), plain(3).copy(sentTo = 3), plain(4)) else emptyList() }
        val s = linkedTo(dap, cardLog = true)
        waitFor { sentTo(Accounts.LAST_FM).size >= 2 && sentTo(Accounts.LISTEN_BRAINZ).size >= 2 }
        settle(s, dap)
        assertEquals(listOf("Track 2", "Track 4"), sentTo(Accounts.LAST_FM))
        assertEquals(listOf("Track 1", "Track 4"), sentTo(Accounts.LISTEN_BRAINZ))
    }

    @Test
    fun aDoneItemSentInTwoSessionsIsAckedAtEachSessionsTopAndSentToNoService() {
        bothOn()
        for (round in 1..2) {
            val dap = doneDap { n -> PlayLogReply(0xC1, 0, false, emptyList(), null, done = if (n == 1) listOf(item(5)) else emptyList()) }
            val s = linkedTo(dap, cardLog = true)
            waitFor { acks(dap).isNotEmpty() }
            settle(s, dap)
            val k = acks(dap).single()
            assertEquals("round $round", 5L, k.long(Tags.PlaylogAck.doneUpTo))
            assertEquals("round $round", null, k.long(Tags.PlaylogAck.upTo))
            s.close("test")
            Scrobbles.unlinked()
        }
        assertEquals(emptyList<String>(), sentTo(Accounts.LAST_FM) + sentTo(Accounts.LISTEN_BRAINZ))
    }

    @Test
    fun aDoneItemTheRecordCannotTakeIsNotAcked() {
        File(app.filesDir, "scrobble/own.${Accounts.LISTEN_BRAINZ}").mkdirs()
        bothOn()
        val dap = doneDap { n -> PlayLogReply(0xC1, 0, false, emptyList(), null, done = if (n == 1) listOf(item(5)) else emptyList()) }
        val s = linkedTo(dap, cardLog = true)
        waitFor { cardGets(dap) >= 1 }
        settle(s, dap)
        assertTrue(ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("playlog done store: ") })
        assertEquals(emptyList<Node>(), acks(dap))
    }

    @Test
    fun aStateAfterTheLinkClosedIsNotScrobbledLive() {
        Scrobbles.linked(session(), true)
        Scrobbles.unlinked()
        play()
        assertEquals(0, listens())
    }
}
