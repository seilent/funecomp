package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.Frame
import net.seilent.funecomp.proto.FrameReader
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Hello
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.PlayLogReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.ScrobAuth
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ScrobAuthSimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }

        fun states() = frames.filter { it.first == Msg.STATE }.map { State.from(Node.decode("STATE", it.second)) }
    }

    private inner class App(port: Int, features: Long = Groups.all) {
        val sock = Socket("127.0.0.1", port).also { socks += it }
        val replies = LinkedBlockingQueue<Frame>()

        init {
            Thread {
                val r = FrameReader()
                val buf = ByteArray(8192)
                try {
                    while (true) {
                        val n = sock.getInputStream().read(buf)
                        if (n < 0) break
                        for (f in r.feed(buf, 0, n)) if (f.isReply) replies += f
                    }
                } catch (_: Exception) {
                }
            }.apply { isDaemon = true }.start()
            write(Frame(Msg.HELLO, Proto.flagWant, 1, Hello(Proto.major, Proto.minor, "t", features).encode()).encode())
            reply(1)
        }

        fun write(bytes: ByteArray) {
            sock.getOutputStream().write(bytes)
            sock.getOutputStream().flush()
        }

        fun reply(seq: Int): Frame {
            while (true) {
                val f = replies.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("no reply to seq $seq")
                if (f.seq == seq) return f
            }
        }

        fun error(seq: Int) = ErrorReply.from(Node.decode("error", reply(seq).payload)).let { it.code to it.text }
    }

    private val sims = ArrayList<Sim>()
    private val socks = ArrayList<Socket>()

    @After
    fun tearDown() {
        socks.forEach { it.close() }
        sims.forEach { it.stop() }
    }

    private var t = 1000L
    private var wall = 1_800_000_000_000L
    private val token = ByteArray(Proto.bindTokenBytes) { (0xa0 + it).toByte() }
    private val held = "bind-token=" + token.joinToString("") { "%02x".format(it) }
    private val lastfm = ScrobAuth(Enums.ScrobService.lastfm, "u", "sk", "k", "s")
    private val listenbrainz = ScrobAuth(Enums.ScrobService.listenbrainz, "v", "t")
    private val noScrob = Groups.all and Groups.mask("scrobWifi").inv()
    private val noCard = Groups.all and Groups.mask("cardLog").inv()
    private val withAbout = Groups.all or Groups.mask("about")
    private val noAbout = Groups.all and Groups.mask("about").inv()
    private val lease = 86_400_000L

    private fun play(track: Long, zone: Int? = ZONE, live: Boolean? = null, title: String = "Track $track") =
        PlayEntry(0, wall / 1000 - 7200 + track * 60 + (zone ?: 0), 120_000, 240_000, track, title, "Radiohead", listOf("Radiohead"), zoneS = zone, liveSeen = live)

    private fun plays(n: Int) = (1L..n).map { play(it) }

    private fun device(vararg faults: String, board: String = "v1", minor: Int = Proto.minor, card: List<PlayEntry> = emptyList()) =
        Device(Options(Board.of(board), Faults(listOf(held) + faults), minor = minor, wall = { wall }, cardLog = card), Library.synthetic()) { t }

    private fun link(d: Device, features: Long = Groups.all, app: String = "phone") = Sink().also { d.linked(it, features, app) }

    private fun auth(rev: Long? = 5, enabled: Int? = 3, records: List<ScrobAuth> = listOf(lastfm, listenbrainz), bind: ByteArray? = token) = Req.scrobAuth(rev, enabled, records, bind)

    private fun confirm(rev: Long = 5) = auth(rev, enabled = null, records = emptyList())

    private fun req(d: Device, out: Out, body: ByteArray = auth()) = d.request(Msg.SCROB_AUTH, Node.decode("SCROB_AUTH", body), out)

    private fun fail(a: Answer) = (a as Answer.Fail).let { it.code to it.text }

    private fun land(d: Device, a: Answer) = d.resolve(a as Answer.Later)

    private fun set(d: Device, out: Out, body: ByteArray = auth()) = assertTrue(land(d, req(d, out, body)) is Answer.Ok)

    private fun state(d: Device, out: Out) = State.from(Node.decode("STATE", d.state(out = out)))

    private fun scrob(d: Device, out: Out) = state(d, out).let { it.scrobAuthRev to it.scrobRefused }

    private fun parked(d: Device, out: Out) = state(d, out).let { it.scrobParked to it.scrobWord }

    private fun cardAsk(d: Device, out: Out, after: Long = 0, count: Long = 50) = d.request(Msg.PLAYLOG_GET, Node.decode("PLAYLOG_GET", Req.playLogGet(after, count, card = true)), out)

    private fun cardGet(d: Device, out: Out, after: Long = 0, count: Long = 50) =
        PlayLogReply.from(Node.decode("PLAYLOG_GET.reply", (cardAsk(d, out, after, count) as Answer.Ok).payload))

    private fun cardAck(d: Device, out: Out, log: Long, upTo: Long? = null, done: Long? = null) =
        d.request(Msg.PLAYLOG_ACK, Node.decode("PLAYLOG_ACK", Req.playLogAck(log, upTo, card = true, doneUpTo = done)), out)

    private fun window(d: Device) {
        val other = link(d, noCard, "other")
        d.tick(other)
        d.tick(other)
        d.unlinked(other)
    }

    private fun sent(vararg faults: String, card: List<PlayEntry> = plays(3), body: ByteArray = auth()): Device {
        val d = device("scrob-window", *faults, card = card)
        val phone = link(d)
        set(d, phone, body)
        d.unlinked(phone)
        window(d)
        return d
    }

    private fun vector(name: String) = File("../third_party/funeos/vectors.txt").readLines().filter { it.startsWith("hex $name ") }.joinToString("") { it.substringAfter("hex $name ") }
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun sim(vararg faults: String, board: String = "v1"): Sim = Sim(Options(Board.of(board), Faults(faults.toList()))).also { sims += it }

    @Test(timeout = 30_000)
    fun theUnitsGroupGateComesBeforeTheEnumCheckAndTheEnumCheckBeforeTheHandler() {
        val odd = Req.scrobAuth(5, 3, listOf(ScrobAuth(3, "u", "sk", "k", "s")), token)
        val ap80 = App(sim(held, board = "ap80").listen(0))
        ap80.write(Frame(Msg.SCROB_AUTH, Proto.flagWant, 2, odd).encode())
        assertEquals(Err.unknown to "unknown", ap80.error(2))
        val v1 = App(sim(held).listen(0), noScrob)
        v1.write(Frame(Msg.SCROB_AUTH, Proto.flagWant, 2, odd).encode())
        assertEquals(Err.badValue to "bad value", v1.error(2))
        v1.write(Frame(Msg.SCROB_AUTH, Proto.flagWant, 3, auth()).encode())
        assertEquals(Err.refused to "refused", v1.error(3))
    }

    @Test
    fun aPeerWithoutBit43OrNotTheBoundPhoneIsRefused() {
        val d = device()
        assertEquals(Err.refused to "refused", fail(req(d, link(d, noScrob))))
        assertEquals(Err.refused to "refused", fail(req(d, link(d, app = "other"))))
        assertTrue(req(d, link(d)) is Answer.Later)
    }

    @Test
    fun theBindTokenIsCheckedBeforeTheBody() {
        val d = device(minor = 22)
        val out = link(d)
        assertEquals(Err.refused to "not allowed", fail(req(d, out, auth(bind = null))))
        assertEquals(Err.badValue to "bad value", fail(req(d, out, auth(bind = token.copyOf(15)))))
        assertEquals(Err.refused to "not allowed", fail(req(d, out, auth(bind = token.copyOf().also { it[0] = 0 }))))
        assertEquals(Err.refused to "not allowed", fail(req(d, out, auth(rev = null, enabled = null, records = emptyList(), bind = null))))
        assertEquals(Err.refused to "not allowed", fail(req(d, out, auth(enabled = null, records = emptyList(), bind = null))))
        val none = Device(Options(Board.of("v1"), Faults(emptyList()), minor = 22, wall = { wall }), Library.synthetic()) { t }
        assertEquals(Err.refused to "not allowed", fail(req(none, link(none))))
    }

    @Test
    fun aBodyWithoutRevOrEnabledIsBadAndASecondWhileOneWaitsIsBusy() {
        val d = device()
        val out = link(d)
        assertEquals(Err.badValue to "bad value", fail(req(d, out, auth(rev = null))))
        assertEquals(Err.badValue to "bad value", fail(req(d, out, auth(enabled = null))))
        val first = req(d, out)
        assertEquals(Err.busy to "busy", fail(req(d, out, auth(rev = 6))))
        assertEquals(Err.busy to "busy", fail(req(d, out, confirm())))
        assertTrue(land(d, first) is Answer.Ok)
        assertEquals(5L to 0, scrob(d, out))
    }

    @Test
    fun theStoreStateAnswersBusyAfterTheBindAndShapeChecks() {
        val d = device("scrob-busy", minor = 22)
        val out = link(d)
        assertEquals(Err.refused to "not allowed", fail(req(d, out, auth(bind = null))))
        assertEquals(Err.badValue to "bad value", fail(req(d, out, auth(rev = null))))
        assertEquals(Err.busy to "busy", fail(req(d, out)))
        assertEquals(Err.busy to "busy", fail(req(d, out, confirm())))
        assertEquals(0L to 0, scrob(d, out))
    }

    @Test
    fun untilTheStateLoadsItIsBusyAndStateReadsZero() {
        val d = device("scrob-load=5000")
        val out = link(d)
        assertEquals(Err.busy to "busy", fail(req(d, out)))
        assertEquals(0L to 0, scrob(d, out))
        t += 5000
        set(d, out)
        assertEquals(5L to 0, scrob(d, out))
        d.restart()
        assertEquals(0L to 0, scrob(d, out))
        assertEquals(Err.busy to "busy", fail(req(d, out, confirm())))
        t += 5000
        assertEquals(5L to 0, scrob(d, out))
    }

    @Test
    fun aConfirmIsStaleWithNoSetOrAnotherRevAndWritesOnlyADayAfterTheLast() {
        val d = device()
        val out = link(d)
        assertEquals(Err.staleRev to "stale rev", fail(req(d, out, confirm())))
        set(d, out)
        assertTrue(req(d, out, confirm()) is Answer.Ok)
        assertEquals(Err.staleRev to "stale rev", fail(req(d, out, confirm(4))))
        wall += 86_399_000
        assertTrue(req(d, out, confirm()) is Answer.Ok)
        wall += 1000
        val write = req(d, out, confirm())
        assertTrue(write is Answer.Later)
        assertTrue(land(d, write) is Answer.Ok)
        assertTrue(req(d, out, confirm()) is Answer.Ok)
        assertEquals(5L to 0, scrob(d, out))
    }

    @Test
    fun aSetChecksEachRecordAndAClearWipes() {
        val d = device()
        val out = link(d)
        val bad = Err.badValue to "bad value"
        assertEquals(bad, fail(req(d, out, auth(rev = 0))))
        assertEquals(bad, fail(req(d, out, auth(enabled = 0))))
        assertEquals(bad, fail(req(d, out, auth(enabled = 4, records = emptyList()))))
        assertEquals(bad, fail(req(d, out, auth(records = listOf(lastfm, lastfm)))))
        assertEquals(bad, fail(req(d, out, auth(enabled = 2))))
        assertEquals(bad, fail(req(d, out, auth(records = listOf(lastfm, listenbrainz.copy(secret = ""))))))
        assertEquals(bad, fail(req(d, out, auth(records = listOf(lastfm.copy(apiKey = null), listenbrainz)))))
        assertEquals(bad, fail(req(d, out, auth(records = listOf(lastfm.copy(apiSecret = ""), listenbrainz)))))
        assertEquals(bad, fail(req(d, out, auth(records = listOf(ScrobAuth(null, "u", "sk", "k", "s"))))))
        set(d, out, auth(enabled = 2, records = listOf(listenbrainz.copy(user = ""))))
        assertEquals(5L to 0, scrob(d, out))
        assertEquals(bad, fail(req(d, out, auth(rev = 6, enabled = 0, records = listOf(listenbrainz)))))
        assertTrue(req(d, out, auth(rev = 6, enabled = 0, records = emptyList())) is Answer.Ok)
        assertEquals(0L to 0, scrob(d, out))
        assertEquals(Err.staleRev to "stale rev", fail(req(d, out, confirm())))
    }

    @Test
    fun aHeldPeerGetsNoStateFromEachHoldToItsReleaseAndTheLoadEndsAtTheHook() {
        val d = device("state-hold", "scrob-load=600000")
        val out = link(d)
        d.greet(out)
        assertEquals(1, out.states().size)
        assertEquals(Err.busy to "busy", fail(req(d, out)))
        d.tick(out)
        d.scrobLoad()
        set(d, out)
        d.tick(out)
        assertEquals(1, out.states().size)
        d.stateRelease()
        d.tick(out)
        assertEquals(listOf(0L, 5L), out.states().map { it.scrobAuthRev })
        d.tick(out)
        assertEquals(2, out.states().size)
        d.stateHold()
        assertTrue(req(d, out, auth(rev = 6, enabled = 0, records = emptyList())) is Answer.Ok)
        d.tick(out)
        assertEquals(2, out.states().size)
        d.stateRelease()
        d.tick(out)
        assertEquals(listOf(0L, 5L, 0L), out.states().map { it.scrobAuthRev })
    }

    @Test
    fun aLandedSetKeepsASumPerRecordAndAClearDropsThem() {
        val d = device()
        val out = link(d)
        set(d, out)
        assertEquals(listOf(lastfm, listenbrainz).map { it.service to scrobSum(it) }, d.scrobLogins)
        assertNotEquals(scrobSum(lastfm), scrobSum(lastfm.copy(secret = "sk2")))
        assertTrue(req(d, out, auth(rev = 6, enabled = 0, records = emptyList())) is Answer.Ok)
        assertTrue(d.scrobLogins.isEmpty())
    }

    @Test
    fun aLateStoreAnswersBusyThenReplacesTheSetAndMoves54() {
        val d = device("scrob-late=3000")
        val out = link(d)
        assertEquals(Err.busy to "busy", fail(land(d, req(d, out))))
        assertEquals(Err.busy to "busy", fail(req(d, out, auth(rev = 6))))
        assertEquals(0L to 0, scrob(d, out))
        t += 2999
        d.tick(out)
        assertEquals(emptyList<State>(), out.states())
        t += 1
        d.tick(out)
        assertEquals(5L, out.states().single().scrobAuthRev)
        d.tick(out)
        assertEquals(1, out.states().size)
        assertTrue(req(d, out, confirm()) is Answer.Ok)
    }

    @Test(timeout = 30_000)
    fun theVectorFramesAreAnsweredAsTheUnit() {
        val app = App(sim(held).listen(0))
        app.write(vector("scrob_auth"))
        assertArrayEquals(vector("scrob_auth_reply"), app.reply(90).encode())
        app.write(vector("scrob_auth_confirm"))
        assertArrayEquals(Frame(Msg.SCROB_AUTH, Proto.flagReply, 91).encode(), app.reply(91).encode())
        val fresh = App(sim(held).listen(0))
        fresh.write(vector("scrob_auth_confirm"))
        assertArrayEquals(vector("scrob_auth_stale"), fresh.reply(91).encode())
    }

    @Test
    fun aBit42And43PeersStateCarriesTheRevAndTheRefusedServices() {
        val d = device("scrob-refused=2", card = plays(2))
        val phone = link(d)
        set(d, phone, auth(rev = 9))
        val want = State.from(Node.decode("STATE", Frame.decode(vector("state_scrob_auth")).payload))
        val st = state(d, phone)
        assertEquals(want.scrobAuthRev to want.scrobRefused, st.scrobAuthRev to st.scrobRefused)
        assertNotNull(st.cardLogSeq)
    }

    @Test
    fun aPeerWithoutBit43GetsNeitherTagAndOneWithItGetsZeros() {
        val d = device()
        val phone = link(d)
        assertEquals(0L to 0, scrob(d, phone))
        set(d, phone)
        assertEquals(5L to 0, scrob(d, phone))
        assertEquals(null to null, scrob(d, link(d, noScrob)))
        assertEquals(5L to 0, scrob(d, link(d, app = "other")))
    }

    @Test
    fun aBit54PeerGetsTheParkedServicesAndTheStoppedWordWhileScrobbleIsOn() {
        val d = device("features=$withAbout", "scrob-park=2")
        val phone = link(d, withAbout)
        assertEquals(null to null, parked(d, phone))
        set(d, phone)
        assertEquals(2 to "on (stopped)", parked(d, phone))
        assertEquals(null to null, parked(d, link(d, noAbout)))
        assertTrue(d.request(Msg.SET, Node.decode("SET", Req.set("scrobble=off\n")), phone) is Answer.Ok)
        assertEquals(2 to null, parked(d, phone))
        val old = device("features=$withAbout", "scrob-park=2", minor = 22)
        val oldPhone = link(old, withAbout)
        set(old, oldPhone)
        assertEquals(null to null, parked(old, oldPhone))
    }

    @Test
    fun theAp80AndMinor17AdvertiseNoBit43UnlessTheFeaturesFaultSaysSo() {
        val bit = 1L shl Feature.scrobWifi
        assertEquals(bit, device().helloReply().features and bit)
        assertEquals(0L, device(board = "ap80").helloReply().features and bit)
        assertEquals(0L, device(minor = 17).helloReply().features and bit)
        assertEquals(bit, device(minor = 18).helloReply().features and bit)
        assertEquals(bit, device("features=${Groups.all}", board = "ap80").helloReply().features and bit)
    }

    @Test
    fun aBit43PeerWithoutLibDeleteGetsTheWindowToken() {
        val d = device("bind-window", minor = 22)
        val out = link(d, Groups.all and Groups.mask("libDelete").inv())
        assertEquals(Proto.bindTokenBytes, d.helloReply(out).bindToken?.size)
    }

    @Test
    fun aSetWithAnEnabledServiceItHasNoLoginRunsNoWindow() {
        val d = sent(body = auth(records = listOf(lastfm)))
        assertEquals(3, d.cardPlays.size)
        assertEquals(listOf(null, null, null), cardGet(d, link(d)).entries.map { it.sentTo })
    }

    @Test
    fun aFullWindowAcksTheEntriesIntoDoneItemsWithBothServices() {
        val d = sent(card = listOf(play(1), play(2, live = true), play(3)))
        assertEquals(0, d.cardPlays.size)
        val r = cardGet(d, link(d))
        assertEquals(emptyList<PlayEntry>(), r.entries)
        assertEquals(listOf(1L, 3L), r.done.map { it.seq })
        assertEquals(listOf(3, 3), r.done.map { it.sentTo })
        assertEquals(listOf("Track 1", "Track 3"), r.done.map { it.title })
        assertEquals(listOf("Radiohead", "Radiohead"), r.done.map { it.artist })
        assertEquals(listOf(wall / 1000 - 7200 + 60, wall / 1000 - 7200 + 180), r.done.map { it.startS })
        assertNull(r.doneLost)
    }

    @Test
    fun aHeldFaultStartsWithThatLoginSetSoAWindowRunsWithNoPush() {
        val d = device("scrob-window", "scrob-held=3", card = plays(2))
        val phone = link(d)
        assertEquals(1L to 0, scrob(d, phone))
        assertTrue(req(d, phone, confirm(1)) is Answer.Ok)
        d.rebind("phone")
        assertEquals(1L to 0, scrob(d, phone))
        d.unlinked(phone)
        window(d)
        assertEquals(0, d.cardPlays.size)
        assertEquals(listOf(3, 3), cardGet(d, link(d)).done.map { it.sentTo })
        val one = device("scrob-window", "scrob-held=2", card = plays(1))
        one.unlinked(link(one))
        window(one)
        assertEquals(listOf(2), cardGet(one, link(one)).done.map { it.sentTo })
    }

    @Test
    fun anArmedWindowRunsAtOnceAndAnswersItsEndOrNullWhenNoneOpens() {
        val d = device("scrob-held=3", card = plays(3))
        val phone = link(d)
        assertEquals(3, cardGet(d, phone).entries.size)
        assertNull(d.scrobArm())
        d.unlinked(phone)
        assertNull(d.scrobArm())
        val other = link(d, noCard, "other")
        d.tick(other)
        assertEquals(3, d.cardPlays.size)
        val free = device("scrob-held=3", card = plays(3))
        assertEquals("acked up to 3, 3 done items", free.scrobArm())
        assertEquals(0, free.cardPlays.size)
        assertNull(free.scrobArm())
        assertEquals("cut, lastfm answered retry", device("scrob-held=3", "scrob-cut=lastfm:1", card = plays(3)).scrobArm())
    }

    @Test
    fun aParkedOrRefusedServiceRunsNoWindowForEither() {
        for (f in listOf("scrob-park=1", "scrob-refused=1", "scrob-park=2", "scrob-refused=2")) {
            val d = sent(f)
            assertEquals(f, 3, d.cardPlays.size)
            assertEquals(f, listOf(null, null, null), cardGet(d, link(d)).entries.map { it.sentTo })
        }
    }

    @Test
    fun aCutWindowKeepsItsEntriesWithTheServicesThatSent() {
        fun tos(vararg faults: String, body: ByteArray = auth()) = sent(*faults, body = body).let { d -> cardGet(d, link(d)).entries.map { it.sentTo } }
        assertEquals(listOf(1, null, null), tos("scrob-cut=lastfm:1"))
        assertEquals(listOf(3, 1, 1), tos("scrob-cut=listenbrainz:1"))
        assertEquals(listOf(1, null, null), tos("scrob-cut=lastfm:1", body = auth(enabled = 1, records = listOf(lastfm))))
        assertEquals(listOf(2, null, null), tos("scrob-cut=listenbrainz:1", body = auth(enabled = 2, records = listOf(listenbrainz))))
        assertEquals(listOf(null, null, null), tos("scrob-cut=lastfm:0"))
    }

    @Test
    fun anEntryWithNoZoneEndsTheWindowBeforeIt() {
        val d = sent(card = listOf(play(1), play(2, zone = null), play(3)))
        assertEquals(listOf(2L, 3L), d.cardPlays.map { it.seq })
    }

    @Test
    fun aCardReaderDefersForTwoMinutesOrOnceItReadsAndAPeerWithoutTheGrantNever() {
        val d = device("scrob-window", card = plays(2))
        val phone = link(d)
        set(d, phone)
        t += 119_999
        d.tick(phone)
        d.tick(phone)
        assertEquals(2, d.cardPlays.size)
        t += 1
        d.tick(phone)
        d.tick(phone)
        assertEquals(0, d.cardPlays.size)
        val read = device("scrob-window", card = plays(2))
        val reader = link(read)
        set(read, reader)
        assertEquals(emptyList<PlayEntry>(), cardGet(read, reader, after = 2).entries)
        t += 300_000
        read.tick(reader)
        read.tick(reader)
        assertEquals(2, read.cardPlays.size)
        val plain = device("scrob-window", card = plays(2))
        val bound = link(plain)
        set(plain, bound)
        plain.unlinked(bound)
        val stranger = link(plain, app = "other")
        plain.tick(stranger)
        assertEquals(0, plain.cardPlays.size)
    }

    @Test
    fun servedEntriesStayOutOfTheWindowUntilTheirAckOrTheLeaseEnds() {
        val d = device("scrob-window", card = plays(3))
        val phone = link(d)
        set(d, phone)
        val r = cardGet(d, phone, count = 2)
        assertTrue(cardAck(d, phone, r.log!!, upTo = 1) is Answer.Ok)
        t += lease
        d.unlinked(phone)
        window(d)
        assertEquals(listOf(2L, 3L), d.cardPlays.map { it.seq })
        t += lease - 1
        window(d)
        assertEquals(listOf(2L, 3L), d.cardPlays.map { it.seq })
        t += 1
        window(d)
        assertEquals(0, d.cardPlays.size)
        val over = device("scrob-window", "scrob-lease-over", card = plays(3))
        val reader = link(over)
        set(over, reader)
        cardGet(over, reader, count = 2)
        over.unlinked(reader)
        window(over)
        assertEquals(0, over.cardPlays.size)
    }

    @Test
    fun aCardGetWhileTheWindowIsOpenServesNothingFromItsFirstEntry() {
        val d = device("scrob-window", card = plays(3))
        val phone = link(d)
        set(d, phone)
        d.unlinked(phone)
        val again = link(d)
        val r = cardGet(d, again)
        assertEquals(emptyList<PlayEntry>(), r.entries)
        assertEquals(0L, r.newest)
        d.tick(again)
        assertEquals(listOf(1L, 2L, 3L), cardGet(d, again).entries.map { it.seq })
        assertEquals(3, d.cardPlays.size)
    }

    @Test
    fun aCardRequestFromAPeerWithoutTheGrantIsRefused() {
        val d = device(card = plays(2))
        val phone = link(d)
        val log = cardGet(d, phone).log!!
        assertEquals(Err.refused to "refused", fail(cardAsk(d, link(d, app = "other"))))
        assertEquals(Err.refused to "refused", fail(cardAsk(d, link(d, noCard))))
        assertEquals(Err.refused to "refused", fail(cardAck(d, link(d, app = "other"), log, upTo = 1)))
        d.rebind("other")
        assertEquals(Err.refused to "refused", fail(cardAsk(d, phone)))
    }

    @Test
    fun doneItemsFollowTheEntriesOnlyOnAPageTheyDidNotFill() {
        val d = sent(card = plays(53))
        val again = link(d)
        val cut = cardGet(d, again, count = 2)
        assertEquals(listOf(51L, 52L), cut.entries.map { it.seq })
        assertEquals(true, cut.more)
        assertEquals(emptyList<Long>(), cut.done.map { it.seq })
        val all = cardGet(d, again)
        assertEquals(listOf(51L, 52L, 53L), all.entries.map { it.seq })
        assertEquals((1L..50L).toList(), all.done.map { it.seq })
        assertEquals(false, all.more)
        assertEquals((1L..50L).toList(), cardGet(d, again).done.map { it.seq })
        val long = sent(card = (1L..50L).map { play(it, title = "t".repeat(400)) })
        val page = cardGet(long, link(long))
        assertEquals(0, long.cardPlays.size)
        assertEquals(true, page.more)
        assertTrue(page.done.size in 1 until 50)
        assertEquals((1L..page.done.size).toList(), page.done.map { it.seq })
    }

    @Test
    fun doneUpToIsCheckedAgainstTheSessionsTop() {
        val d = sent(card = plays(2))
        val again = link(d)
        val log = cardGet(d, again).log!!
        val bad = Err.badValue to "badValue"
        assertEquals(bad, fail(cardAck(d, again, log, done = 3)))
        assertEquals(bad, fail(cardAck(d, link(d), log, done = 1)))
        assertEquals(bad, fail(cardAck(d, link(d, noScrob), log, done = 0)))
        assertEquals(bad, fail(cardAck(d, again, log)))
        assertTrue(cardAck(d, again, log, done = 1) is Answer.Ok)
        assertEquals(listOf(2L), cardGet(d, again).done.map { it.seq })
        assertTrue(cardAck(d, again, log, done = 2) is Answer.Ok)
        assertEquals(emptyList<Long>(), cardGet(d, again).done.map { it.seq })
    }

    @Test
    fun aDoneLostAckAtZeroClearsItOnlyForTheSessionSentIt() {
        val d = device("scrob-lost")
        val one = link(d)
        val two = link(d)
        val r = cardGet(d, one)
        assertEquals(true, r.doneLost)
        assertNull(cardGet(d, link(d, noScrob)).doneLost)
        assertTrue(cardAck(d, two, r.log!!, done = 0) is Answer.Ok)
        assertEquals(true, cardGet(d, one).doneLost)
        assertTrue(cardAck(d, one, r.log!!, done = 0) is Answer.Ok)
        assertNull(cardGet(d, one).doneLost)
    }

    @Test
    fun aWipeOnAClearARebindOrAnExpiryZeroes54AndLosesTheDoneItems() {
        val clear = sent(card = plays(2))
        val a = link(clear)
        assertTrue(req(clear, a, auth(rev = 6, enabled = 0, records = emptyList())) is Answer.Ok)
        assertEquals(0L to 0, scrob(clear, a))
        cardGet(clear, a).let { assertEquals(emptyList<Long>(), it.done.map { d -> d.seq }); assertEquals(true, it.doneLost) }
        val moved = sent(card = plays(2))
        moved.rebind("phone")
        assertEquals(5L to 0, scrob(moved, link(moved)))
        moved.rebind("other")
        val b = link(moved, app = "other")
        assertEquals(0L to 0, scrob(moved, b))
        cardGet(moved, b).let { assertEquals(emptyList<Long>(), it.done.map { d -> d.seq }); assertEquals(true, it.doneLost) }
        val old = sent("scrob-expire", card = plays(2))
        val c = link(old)
        assertEquals(0L to 0, scrob(old, c))
        cardGet(old, c).let { assertEquals(emptyList<Long>(), it.done.map { d -> d.seq }); assertEquals(true, it.doneLost) }
    }

    companion object {
        private const val ZONE = 32400
    }
}
