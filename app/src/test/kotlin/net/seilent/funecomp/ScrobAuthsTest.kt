package net.seilent.funecomp

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.BindAskReply
import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.ScrobAuth as AuthRecord
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.ScrobAuth
import net.seilent.funecomp.state.ScrobLogin
import net.seilent.funecomp.state.ScrobWanted
import net.seilent.funekit.artist.AppPair
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobAuthsTest {
    private class Sent(val session: Any?, val type: Int, val payload: ByteArray, val body: Node, val storedRev: Long, val storedSum: String?, val timeoutMs: Long, val done: (Session.Result) -> Unit) {
        val name: String get() = Msg.info.getValue(type).name
        val rev: Long? get() = body.long(Tags.ScrobAuthMsg.rev)
        val form: ScrobAuth.Form
            get() = when {
                body.int(Tags.ScrobAuthMsg.enabled) == 0 -> ScrobAuth.Form.CLEAR
                body.int(Tags.ScrobAuthMsg.enabled) == null -> ScrobAuth.Form.CONFIRM
                else -> ScrobAuth.Form.FULL
            }
    }

    private class NoDisk(private val p: SharedPreferences) : SharedPreferences by p {
        override fun edit(): SharedPreferences.Editor = Edit(p.edit())

        private class Edit(private val e: SharedPreferences.Editor) : SharedPreferences.Editor by e {
            override fun putLong(key: String?, value: Long) = also { e.putLong(key, value) }

            override fun putString(key: String?, value: String?) = also { e.putString(key, value) }

            override fun commit(): Boolean {
                e.apply()
                return false
            }
        }
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("scrobble", Context.MODE_PRIVATE)
    private val key = "rfcomm:AA:BB:CC:00:00:01"
    private val token = ByteArray(16) { (it + 3).toByte() }
    private val lastFm = ScrobLogin(Enums.ScrobService.lastfm, "lfm-user-x", "lfm-sk-x", "lfm-key-x", "lfm-secret-x")
    private val listenBrainz = ScrobLogin(Enums.ScrobService.listenbrainz, "lb-user-x", "lb-token-x")
    private val both = ScrobWanted(3, listOf(lastFm, listenBrainz))
    private var session: Any? = Any()
    private var store = key
    private var switch = false
    private var hop: DeviceState? = null
    private val sent = ArrayList<Sent>()
    private val logs = ArrayList<String>()
    private var row: String? = null
    private var shownRefused = 0
    private var device = device()
    private var wanted: ScrobWanted? = both
    private var now = 1_000L

    private val request = BindAsk.Request { s, type, payload, timeoutMs, done ->
        val name = Msg.info.getValue(type).name
        sent += Sent(s, type, payload, Node.decode(name, payload.copyOf()), prefs.getLong(ScrobAuths.AUTH_REV, 0), prefs.getString(ScrobAuths.AUTH_SUM, null), timeoutMs, done)
    }
    private val bind: BindAsk = BindAsk(request, onStored = { auths.changed() })
    private val auths: ScrobAuths = ScrobAuths(request, bind, ::target, { device }, { wanted }, { prefs }, { it() }, { w, r -> row = w; shownRefused = r }, { 0x1234L }) { logs += it }

    private fun target(): Pair<String, Any?> {
        hop?.let {
            device = it
            session = Any()
            hop = null
        }
        return (store to session).also {
            if (switch) {
                session = Any()
                switch = false
            }
        }
    }

    private fun hello(minor: Int, features: Long) = HelloReply(1, minor, "v1", "t", 240, 320, 240, 320, 16384, 30_000, 5_000, features, 1, 1, 4)

    private fun device(minor: Int = Proto.minor, unit: Long = Groups.all, app: Long = LINK_FEATURES) = DeviceState().withHello(hello(minor, unit), app)

    private fun state(held: Long, refused: Int = 0) {
        device = device.withState(State(scrobAuthRev = held, scrobRefused = refused), now)
        auths.state()
    }

    private fun link(d: DeviceState = device(), untokened: Boolean = false) {
        device = d
        session = Any()
        auths.hello(untokened)
    }

    private fun binds() = sent.count { it.type == Msg.BIND_ASK }

    private fun bindOk() = sent.last { it.type == Msg.BIND_ASK }.done(Session.Result.Ok(Node.decode("BIND_ASK.reply", BindAskReply(token.copyOf()).encode())))

    private fun ok(i: Int = sent.lastIndex) = sent[i].done(Session.Result.Ok(Node.decode("SCROB_AUTH.reply", ByteArray(0))))

    private fun fail(code: Int, text: String, i: Int = sent.lastIndex) = sent[i].done(Session.Result.Failed(ErrorReply(code, text)))

    private fun scrobs() = sent.filter { it.type == Msg.SCROB_AUTH }

    private fun tap() = Tap(now) { now }

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        BindTokens.reset()
    }

    @After
    fun tearDown() {
        BindTokens.reset()
        Scrobbles.reset()
        prefs.edit().clear().commit()
    }

    @Test
    fun noFrameWithoutBit43OnEitherSideOrBelowMinor22() {
        BindTokens.put(key, token)
        val bit = Groups.mask("scrobWifi")
        for (d in listOf(device(minor = 21), device(unit = Groups.all and bit.inv()), device(app = LINK_FEATURES and bit.inv()))) {
            link(d)
            state(0)
            assertNull(row)
        }
        assertTrue(sent.isEmpty())
        link(device(minor = 22))
        state(0)
        assertEquals(ScrobAuth.Form.FULL, scrobs().single().form)
        assertEquals(Proto.svcReplyMs + Proto.requestTimeoutMs.toLong(), scrobs().single().timeoutMs)
        assertEquals(ScrobAuth.WAITING, row)
    }

    @Test
    fun noFrameAndNoBindAskWithoutATokenAndATap() {
        link(device(minor = 22))
        state(0)
        assertTrue(sent.isEmpty())
        assertEquals(ScrobAuth.ALLOW, row)
        val spent = tap().also { assertTrue(it.take()) }
        var line: String? = "unset"
        auths.allow(spent) { line = it }
        assertTrue(sent.isEmpty())
        assertNull(line)
        auths.allow(tap()) { line = it }
        assertEquals("BIND_ASK", sent.single().name)
        sent.single().done(Session.Result.Ok(Node.decode("BIND_ASK.reply", BindAskReply(token.copyOf()).encode())))
        assertNull(line)
        assertEquals(listOf("BIND_ASK", "SCROB_AUTH"), sent.map { it.name })
        assertArrayEquals(token, scrobs().single().body.bytes(Tags.ScrobAuthMsg.bindToken))
        ok()
        state(0x1234)
        assertEquals(ScrobAuth.ON_THE_DAP, row)
        line = "unset"
        auths.allow(tap()) { line = it }
        assertNull(line)
        assertEquals(2, sent.size)
    }

    @Test
    fun aHelloWithNoTokenAsksTheBindWithNoTapAtMinor23AndTheTokenSendsTheSet() {
        link(device(minor = 22), untokened = true)
        state(0)
        assertEquals(0, binds())
        link(untokened = true)
        assertEquals(listOf("BIND_ASK"), sent.map { it.name })
        assertEquals(ScrobAuth.WAITING, row)
        bindOk()
        assertArrayEquals(token, BindTokens.get(key))
        assertEquals(listOf("BIND_ASK", "SCROB_AUTH"), sent.map { it.name })
        assertArrayEquals(token, scrobs().single().body.bytes(Tags.ScrobAuthMsg.bindToken))
        link()
        state(0)
        assertEquals(1, binds())
    }

    @Test
    fun aBusyBondIsAskedAgainAtTheNextStateUntilItsToken() {
        link(untokened = true)
        fail(Err.busy, "busy")
        assertEquals(ScrobAuth.WAITING, row)
        assertEquals(1, binds())
        state(0)
        assertEquals(2, binds())
        fail(Err.busy, "busy")
        state(0)
        assertEquals(3, binds())
        assertTrue(scrobs().isEmpty())
        bindOk()
        assertEquals(1, scrobs().size)
        state(0)
        assertEquals(3, binds())
    }

    @Test
    fun aRefusedBondReadsTheUnitsWordForAnUnpairedPhoneAndAsksNoMore() {
        link(untokened = true)
        fail(Err.refused, "refused")
        state(0)
        state(0)
        assertEquals(1, binds())
        assertTrue(scrobs().isEmpty())
        assertEquals(ScrobAuth.NOT_PAIRED, row)
        link()
        state(0)
        assertEquals(1, binds())
    }

    @Test
    fun aTokenKeptFromAnEarlierBootSendsNoSetWhileTheBondIsAskedPendingOrRefused() {
        BindTokens.put(key, ByteArray(16) { 9 })
        link(untokened = true)
        state(0x10)
        assertTrue(scrobs().isEmpty())
        fail(Err.busy, "busy", sent.indexOfLast { it.type == Msg.BIND_ASK })
        state(0x11)
        assertEquals(2, binds())
        assertTrue(scrobs().isEmpty())
        fail(Err.refused, "refused", sent.indexOfLast { it.type == Msg.BIND_ASK })
        state(0x12)
        assertTrue(scrobs().isEmpty())
        assertEquals(ScrobAuth.NOT_PAIRED, row)
    }

    @Test
    fun aTimedOutBondReadsNotSentAndAsksNoMore() {
        link(untokened = true)
        sent.last().done(Session.Result.Timeout)
        assertEquals(ScrobAuth.NOT_SENT, row)
        state(0)
        auths.pageShown()
        assertEquals(1, binds())
        assertTrue(scrobs().isEmpty())
    }

    @Test
    fun theScrobblingPageAsksABusyBondAgainAndNoOther() {
        link(untokened = true)
        auths.pageShown()
        assertEquals(1, binds())
        fail(Err.busy, "busy")
        auths.pageShown()
        assertEquals(2, binds())
        bindOk()
        assertEquals(1, scrobs().size)
        auths.pageShown()
        link(untokened = true)
        fail(Err.refused, "refused")
        auths.pageShown()
        assertEquals(3, binds())
    }

    @Test
    fun theBindAsksEndsReadLibDeletesWords() {
        link(device(minor = 22))
        state(0)
        val lines = ArrayList<String?>()
        for ((code, text) in listOf(Err.busy to "screen off", Err.refused to "declined", Err.busy to "busy")) {
            auths.allow(tap()) { lines += it }
            sent.last().done(Session.Result.Failed(ErrorReply(code, text)))
        }
        auths.allow(tap()) { lines += it }
        sent.last().done(Session.Result.Timeout)
        assertEquals(listOf(LibDeletes.WAKE, Apps.DECLINED, Apps.BUSY_STOP, Apps.NO_ANSWER), lines)
        assertTrue(scrobs().isEmpty())
    }

    @Test(timeout = 20_000)
    fun tokensNotLoadedSendNothingAndLogTheLine() {
        BindTokens.init(app, JvmSeal(), Executor { })
        link()
        state(0)
        assertTrue(sent.isEmpty())
        assertTrue(logs.contains("scrob auth: bind tokens not loaded"))
        assertEquals(ScrobAuth.WAITING, row)
    }

    @Test
    fun theClearCarriesTag2WithZeroAndReadsOffOnceTheUnitHoldsNone() {
        BindTokens.put(key, token)
        wanted = ScrobWanted(0, emptyList())
        link()
        state(9)
        val c = scrobs().single()
        assertEquals(ScrobAuth.Form.CLEAR, c.form)
        assertEquals(0, c.body.int(Tags.ScrobAuthMsg.enabled))
        assertTrue(c.body.nodes(Tags.ScrobAuthMsg.auth).isEmpty())
        assertEquals(ScrobAuth.CLEARING, row)
        ok()
        state(0)
        assertEquals(ScrobAuth.OFF, row)
        assertEquals(1, scrobs().size)
    }

    @Test
    fun aClearAnsweredBadValueReadsNotSentAndATimedOutOneStaysClearing() {
        BindTokens.put(key, token)
        wanted = ScrobWanted(0, emptyList())
        link()
        state(9)
        assertEquals(ScrobAuth.Form.CLEAR, scrobs().single().form)
        fail(Err.badValue, "bad value")
        assertEquals(ScrobAuth.NOT_SENT, row)
        link()
        state(9)
        assertEquals(ScrobAuth.Form.CLEAR, scrobs().last().form)
        scrobs().last().done(Session.Result.Timeout)
        assertEquals(ScrobAuth.CLEARING, row)
        assertEquals(2, scrobs().size)
    }

    @Test
    fun theRevIsCommittedBeforeTheBuildAndMovesOnlyWithTheSum() {
        BindTokens.put(key, token)
        link()
        state(0)
        val first = scrobs().single()
        assertEquals(0x1234L, first.rev)
        assertEquals(first.rev, first.storedRev)
        assertEquals(both.sum, first.storedSum)
        ok()
        state(0x1234)
        assertEquals(ScrobAuth.ON_THE_DAP, row)
        link()
        state(0x1234)
        assertEquals(ScrobAuth.Form.CONFIRM, scrobs().last().form)
        assertEquals(0x1234L, scrobs().last().rev)
        ok()
        wanted = ScrobWanted(3, listOf(lastFm))
        auths.changed()
        assertEquals(ScrobAuth.Form.FULL, scrobs().last().form)
        assertEquals(0x1235L, scrobs().last().rev)
        assertEquals(0x1235L, scrobs().last().storedRev)
    }

    @Test
    fun thePayloadIsZeroedAfterTheSend() {
        BindTokens.put(key, token)
        link()
        state(0)
        val s = scrobs().single()
        assertTrue(s.payload.all { it == 0.toByte() })
        assertEquals(listOf("lfm-user-x", "lb-user-x"), s.body.nodes(Tags.ScrobAuthMsg.auth).map { AuthRecord.from(it).user })
        assertArrayEquals(token, BindTokens.get(key))
    }

    @Test
    fun noUserKeyOrTokenOfEitherServiceInALogLineOrAToString() {
        BindTokens.put(key, token)
        link()
        state(0)
        fail(Err.busy, "busy")
        state(0)
        ok()
        state(0x1234, 2)
        link()
        state(0x1234)
        fail(Err.staleRev, "stale rev")
        ok()
        val words = listOf("lfm-user-x", "lfm-sk-x", "lfm-key-x", "lfm-secret-x", "lb-user-x", "lb-token-x")
        val printed = logs + listOf(lastFm.toString(), listenBrainz.toString(), both.toString())
        for (w in words) assertTrue("$w printed", printed.none { w in it })
        assertTrue(logs.any { it.startsWith("scrob auth full rev 4660 records 2 bytes ") && it.endsWith(" -> ok") })
    }

    @Test
    fun oneInFlightAndTheChangesDuringItGoAfterItAsOne() {
        BindTokens.put(key, token)
        link()
        state(0)
        wanted = ScrobWanted(3, listOf(lastFm))
        auths.changed()
        wanted = ScrobWanted(1, listOf(lastFm))
        auths.changed()
        assertEquals(1, scrobs().size)
        ok()
        assertEquals(2, scrobs().size)
        assertEquals(1, scrobs().last().body.int(Tags.ScrobAuthMsg.enabled))
        assertEquals(0x1236L, scrobs().last().rev)
    }

    @Test
    fun anUnlinkInFlightEndsItAsClosedAndTheNextHelloSendsAgain() {
        BindTokens.put(key, token)
        link()
        state(0)
        auths.closed()
        scrobs().single().done(Session.Result.Closed)
        assertNull(row)
        assertEquals(1, scrobs().size)
        link()
        state(0)
        assertEquals(2, scrobs().size)
        assertEquals(ScrobAuth.Form.FULL, scrobs().last().form)
    }

    @Test
    fun aUnitSwitchBetweenTheBuildAndTheSendSendsOnNeither() {
        BindTokens.put(key, token)
        link()
        switch = true
        state(0)
        assertTrue(sent.isEmpty())
        assertEquals(1, logs.count { it.endsWith("the unit changed before the send") })
        link()
        hop = device(minor = 21)
        state(0)
        assertTrue(sent.isEmpty())
        assertEquals(2, logs.count { it.endsWith("the unit changed before the send") })
    }

    @Test
    fun aRevNotCommittedSendsNoFrameKeepsTheRowAndLogsOncePerSet() {
        BindTokens.put(key, token)
        prefs.edit().putLong(ScrobAuths.AUTH_REV, 0x77).putString(ScrobAuths.AUTH_SUM, ScrobWanted(3, listOf(lastFm)).sum).commit()
        val noDisk = ScrobAuths(request, bind, ::target, { device }, { wanted }, { NoDisk(prefs) }, { it() }, { w, r -> row = w; shownRefused = r }, { 0x1234L }) { logs += it }
        noDisk.hello()
        assertEquals(ScrobAuth.WAITING, row)
        device = device.withState(State(scrobAuthRev = 0x77, scrobRefused = 2), now)
        noDisk.state()
        assertTrue(sent.isEmpty())
        assertEquals(ScrobAuth.WAITING, row)
        assertEquals(0, shownRefused)
        noDisk.changed()
        device = device.withState(State(scrobAuthRev = 0x76), now)
        noDisk.state()
        assertTrue(sent.isEmpty())
        assertEquals(ScrobAuth.WAITING, row)
        assertEquals(listOf("scrob auth: rev 120 not stored"), logs)
        wanted = ScrobWanted(1, listOf(lastFm))
        noDisk.changed()
        assertTrue(sent.isEmpty())
        assertEquals(2, logs.size)
        assertTrue(logs.all { Regex("scrob auth: rev \\d+ not stored").matches(it) })
    }

    @Test
    fun ofTwoUnitsTheOneHoldingAnOlderRevGetsAFullPushAndAnUnlinkClearsTheRows() {
        BindTokens.put(key, token)
        link()
        state(0)
        ok()
        state(0x1234, 2)
        assertEquals(1, scrobs().size)
        assertEquals(ScrobAuth.PHONE_SENDS to 2, row to shownRefused)
        auths.closed()
        assertEquals(null to 0, row to shownRefused)
        store = "rfcomm:AA:BB:CC:00:00:02"
        BindTokens.put(store, token)
        link()
        state(0x1233)
        assertEquals(ScrobAuth.Form.FULL, scrobs().last().form)
        assertEquals(0x1234L, scrobs().last().rev)
    }

    @Test
    fun theStaleAnswerToAConfirmGivesOneFullPushAndNotAllowedDropsTheToken() {
        BindTokens.put(key, token)
        prefs.edit().putLong(ScrobAuths.AUTH_REV, 0x77).putString(ScrobAuths.AUTH_SUM, both.sum).commit()
        link(device(minor = 22))
        state(0x77)
        assertEquals(ScrobAuth.Form.CONFIRM, scrobs().single().form)
        fail(Err.staleRev, "stale rev")
        assertEquals(ScrobAuth.Form.FULL, scrobs().last().form)
        assertEquals(ScrobAuth.WAITING, row)
        fail(Err.refused, "not allowed")
        assertNull(BindTokens.get(key))
        assertEquals(ScrobAuth.ALLOW, row)
        assertEquals(2, scrobs().size)
        state(0x77)
        assertEquals(2, scrobs().size)
    }

    @Test
    fun theWantedSetIsTheWholeMaskWithARecordPerReadyServiceInLastFmOrder() {
        val none = Http { _, _ -> Response(404, ByteArray(0)) }
        prefs.edit().putBoolean("lastfm", true).putString("lastfmUser", "lfm-user-x").putString("lastfmSession", "lfm-sk-x")
            .putBoolean("listenbrainz", true).commit()
        Scrobbles.init(app, AppPair("lfm-key-x", "lfm-secret-x"), none) {}
        val w = Scrobbles.wanted()!!
        assertEquals(3, w.enabled)
        assertEquals(listOf(Enums.ScrobService.lastfm), w.logins.map { it.service })
        assertEquals("lfm-key-x" to "lfm-secret-x", w.logins.single().apiKey to w.logins.single().apiSecret)
        assertFalse(w.heldBack)
        prefs.edit().putString("token", "lb-token-x").putString("listenbrainzUser", "lb-user-x").commit()
        assertEquals(listOf(Enums.ScrobService.lastfm, Enums.ScrobService.listenbrainz), Scrobbles.wanted()!!.logins.map { it.service })
        BindTokens.put(key, token)
        val real = ScrobAuths(request, bind, ::target, { device }, Scrobbles::wanted, Scrobbles::authPrefs, { it() }, Scrobbles::wifiShown, { 0x1234L }) { Log.i(Remote.TAG, it) }
        real.hello()
        device = device.withState(State(scrobAuthRev = 0), now)
        real.state()
        assertEquals(2, scrobs().single().body.nodes(Tags.ScrobAuthMsg.auth).size)
        ok()
        val printed = ShadowLog.getLogs().map { it.msg }
        assertTrue(printed.any { it.startsWith("scrob auth full rev 4660 records 2 bytes ") && it.endsWith(" -> ok") })
        for (w in listOf("lfm-user-x", "lfm-sk-x", "lfm-key-x", "lfm-secret-x", "lb-user-x", "lb-token-x")) assertTrue("$w printed", printed.none { w in it })
        Scrobbles.reset()
        Scrobbles.init(app, AppPair.EMPTY, none) {}
        assertTrue(Scrobbles.wanted()!!.heldBack)
        prefs.edit().putBoolean("lastfm", false).commit()
        val lb = Scrobbles.wanted()!!
        assertFalse(lb.heldBack)
        assertEquals(2, lb.enabled)
        assertEquals(listOf(Enums.ScrobService.listenbrainz), lb.logins.map { it.service })
    }
}
