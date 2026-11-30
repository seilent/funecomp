package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.ScrobAuth as AuthRecord
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.sim.Track
import net.seilent.funecomp.sim.scrobSum
import net.seilent.funecomp.state.ScrobAuth
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.SCROBBLE_KEY
import net.seilent.funecomp.ui.WIFI
import net.seilent.funecomp.ui.scrobbleItems
import net.seilent.funecomp.ui.settingRowOf
import net.seilent.funekit.artist.Accounts
import net.seilent.funekit.artist.AppPair
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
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
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobWifiFlowTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("scrobble", Context.MODE_PRIVATE)
    private val sims = ArrayList<Sim>()
    private val logs = CopyOnWriteArrayList<String>()
    private val listenBrainz = CopyOnWriteArrayList<String>()
    private val lastFm = CopyOnWriteArrayList<String>()
    private val built = Built()
    private val pair = AppPair("k", "s")
    private val short = Track(11, "Radiohead", listOf("Radiohead"), "OK Computer", "Radiohead", "Lucky", 31_000, "Radiohead/OK Computer", "01 Lucky.flac")
    private val noCard = LINK_FEATURES and Groups.mask("cardLog").inv()
    @Volatile private var keyRefused = false

    private val net = object : Http {
        override fun get(url: String, headers: Map<String, String>): Response {
            if (url.startsWith("https://ws.audioscrobbler.com/")) {
                check("?method=user.getrecenttracks&user=u&" in url && "&api_key=k&" in url) { "lastfm $url" }
                return Response(200, "{\"recenttracks\":{\"track\":[],\"@attr\":{\"total\":\"0\"}}}".toByteArray())
            }
            check(url.startsWith("https://api.listenbrainz.org/")) { "got $url" }
            check(headers["Authorization"] == "Token t") { "real credentials" }
            if ("/listens" in url) return Response(200, "{\"payload\":{\"count\":0,\"listens\":[]}}".toByteArray())
            return Response(200, "{\"valid\":true,\"user_name\":\"v\"}".toByteArray())
        }

        override fun post(url: String, headers: Map<String, String>, body: ByteArray): Response {
            if (url.startsWith("https://ws.audioscrobbler.com/")) {
                val form = String(body).split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                check(form["sk"] == "sk" && form["api_key"] == "k") { "real credentials" }
                check(form["method"] == "track.scrobble" || form["method"] == "track.updateNowPlaying") { "lastfm ${form["method"]}" }
                if (form["method"] == "track.scrobble" && keyRefused) return Response(403, "{\"error\":10,\"message\":\"Invalid API key\"}".toByteArray())
                if (form["method"] == "track.scrobble") lastFm += form.filterKeys { it.startsWith("track[") }.values
                return Response(200, "{\"scrobbles\":{\"@attr\":{\"accepted\":1,\"ignored\":0}}}".toByteArray())
            }
            check(url.startsWith("https://api.listenbrainz.org/1/submit-listens")) { "sent to $url" }
            check(headers["Authorization"] == "Token t") { "real credentials" }
            val b = String(body)
            if ("playing_now" !in b) listenBrainz += Regex("\"track_name\":\"([^\"]+)\"").findAll(b).map { it.groupValues[1] }
            return Response(200, "{\"status\":\"ok\"}".toByteArray())
        }
    }

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        BindTokens.init(app, JvmSeal(), Executor { it.run() })
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
        Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
    }

    @After
    fun tearDown() {
        Remote.features = LINK_FEATURES
        built.destroy()
        Remote.stop()
        sims.forEach { it.stop() }
        Scrobbles.reset()
        BindTokens.reset()
        Remote.resetArtist()
        Lyrics.reset()
        Firmwares.reset()
        prefs.edit().clear().commit()
    }

    private fun accounts(lastFmOn: Boolean = true, listenBrainzOn: Boolean = true, token: Boolean = true, pair: AppPair = this.pair) {
        val e = prefs.edit().putBoolean("lastfm", lastFmOn).putString("lastfmUser", "u").putString("lastfmSession", "sk").putBoolean("listenbrainz", listenBrainzOn)
        if (token) e.putString("token", "t").putString("listenbrainzUser", "v")
        e.commit()
        Scrobbles.init(app, pair, net) {}
    }

    private fun seed(n: Int) = (1..n).map {
        PlayEntry(0, System.currentTimeMillis() / 1000 - 7200 + it * 60, 150_000, 300_000, 12, "Seed $it", "Radiohead", listOf("Radiohead"), zoneS = 0)
    }

    private fun sim(vararg faults: String, board: String = "v1", minor: Int = Proto.minor, card: List<PlayEntry> = emptyList()): Pair<Sim, Int> {
        val s = Sim(Options(Board.of(board), Faults(faults.toList()), minor = minor, log = { logs += it }, cardLog = card), Library(listOf(short)))
        sims += s
        return s to s.listen(0)
    }

    private fun window(minor: Int) = if (minor < 23) arrayOf("bind-window") else emptyArray()

    private fun link(port: Int) =
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:$port"))).create().startCommand(0, 1)

    private fun closes() = logs.count { it.startsWith("conn ") && " closed " in it }

    private fun unlink(c: ServiceController<LinkService>) {
        val n = closes()
        built.destroy(c)
        waitFor { Remote.phase != Phase.LIVE && closes() > n }
    }

    private fun waitFor(ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun wifi() = scrobbleItems(Remote.device, Scrobbles.view, false).firstOrNull { it.tag == "wifi" }?.value

    private fun appLogs() = ShadowLog.getLogsForTag(Remote.TAG).map { it.msg }

    private fun fulls() = appLogs().filter { it.startsWith("scrob auth full rev ") && " -> " in it }

    private fun confirms() = appLogs().filter { it.startsWith("scrob auth confirm rev ") && " -> " in it }

    private fun applied() = appLogs().count { it.startsWith("state applied") }

    private fun drained() {
        Scrobbles.idle()
        Scrobbles.idle()
    }

    private fun unitLogins(s: Sim) = s.device.scrobLogins.map { it.first }

    private fun pushed(vararg faults: String, minor: Int = Proto.minor, card: List<PlayEntry> = seed(2), row: String = ScrobAuth.ON_THE_DAP, features: Long = noCard, linked: () -> Unit = {}): Pair<Sim, Int> {
        Remote.features = features
        val (s, port) = sim(*window(minor), *faults, minor = minor, card = card)
        val c = link(port)
        waitFor(20_000) { wifi() == row }
        linked()
        unlink(c)
        Remote.features = LINK_FEATURES
        return s to port
    }

    private fun main(port: Int): ActivityController<Main> = page(port).also { link(port) }

    private fun page(port: Int): ActivityController<Main> {
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, "tcp:127.0.0.1:$port").commit()
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN).putExtra(Main.EXTRA_PAGE, "scrobbling")).create().start().resume().visible())
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
        while (shadowOf(app).nextStartedService != null) Unit
        return a
    }

    private fun finger(tag: String) {
        rule.waitForIdle()
        rule.onNodeWithTag(tag).performTouchInput {
            down(center)
            up()
        }
        rule.waitForIdle()
    }

    private fun allow() {
        finger("scrobble.wifi")
        finger("sheet.item.0")
    }

    @Test
    fun bothLoginsReachAUnitAtTheMinorOrAt22WithTheirFieldsAndTheRowReadsOnTheDap() {
        accounts()
        for (minor in listOf(Proto.minor, 22)) {
            val (s, port) = sim(*window(minor), minor = minor)
            val c = link(port)
            waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
            assertEquals(listOf(AuthRecord(Enums.ScrobService.lastfm, "u", "sk", "k", "s"), AuthRecord(Enums.ScrobService.listenbrainz, "v", "t")).map { it.service to scrobSum(it) }, s.device.scrobLogins)
            assertEquals(prefs.getLong(ScrobAuths.AUTH_REV, 0), Remote.device.playback.state.scrobAuthRev)
            assertTrue(logs.any { it.startsWith("scrob auth rev ") && "enabled 3 logins 3" in it })
            unlink(c)
        }
    }

    @Test
    fun aMinor21UnitAndAnAp80GetNoFrameAndShowNoRow() {
        accounts()
        for ((board, minor) in listOf("v1" to 21, "ap80" to Proto.minor)) {
            val (_, port) = sim(*window(minor), board = board, minor = minor)
            val n = applied()
            val c = link(port)
            waitFor { Remote.phase == Phase.LIVE && applied() > n }
            drained()
            assertNull(wifi())
            unlink(c)
        }
        assertTrue(appLogs().none { it.startsWith("scrob auth") })
        assertTrue(logs.none { it.startsWith("scrob auth rev ") })
    }

    @Test
    fun anAp80WithBit43TakesTheLogins() {
        accounts()
        val (s, port) = sim("features=${Groups.all}", board = "ap80")
        link(port)
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        assertEquals(listOf(Enums.ScrobService.lastfm, Enums.ScrobService.listenbrainz), unitLogins(s))
    }

    @Test
    fun whileLinkedTheUnitRunsNoWindowAndThePhoneSendsTheCardLog() {
        accounts()
        val (s, port) = sim("scrob-window", card = seed(2))
        link(port)
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP && listenBrainz.size == 2 && lastFm.size == 2 && s.device.cardPlays.isEmpty() }
        assertTrue(logs.none { it.startsWith("scrob window") })
        assertEquals(listOf("Seed 1", "Seed 2"), listenBrainz.sorted())
        assertEquals(listOf("Seed 1", "Seed 2"), lastFm.sorted())
    }

    @Test
    fun aWindowWhileThePhoneIsAwaySendsBothAndThePhoneSendsNeitherAfterTheRelink() {
        accounts()
        val (s, port) = pushed()
        assertEquals("acked up to 2, 2 done items", s.device.scrobArm())
        assertTrue(s.device.cardPlays.isEmpty())
        link(port)
        waitFor(20_000) { appLogs().any { it.startsWith("cardlog ack ") && " done 2 -> ok" in it } }
        Scrobbles.idle()
        assertEquals(emptyList<String>(), listenBrainz.toList())
        assertEquals(emptyList<String>(), lastFm.toList())
    }

    @Test
    fun listenBrainzOnWithNoTokenStopsBothAndThePhoneSendsEveryPlayToBothAfterTheRelink() {
        accounts(token = false)
        val (s, port) = pushed(row = ScrobAuth.PHONE_SENDS)
        assertEquals(listOf(Enums.ScrobService.lastfm), unitLogins(s))
        assertTrue(logs.any { it.startsWith("scrob auth rev ") && "enabled 3 logins 1" in it })
        assertNull(s.device.scrobArm())
        assertEquals(2, s.device.cardPlays.size)
        Scrobbles.listenBrainzToken("t")
        waitFor { Scrobbles.view.accounts.token == "t" }
        link(port)
        waitFor(20_000) { listenBrainz.size == 2 && lastFm.size == 2 }
        Scrobbles.idle()
        assertEquals(listOf("Seed 1", "Seed 2"), listenBrainz.sorted())
        assertEquals(listOf("Seed 1", "Seed 2"), lastFm.sorted())
    }

    @Test
    fun aRefusedListenBrainzReadsPhoneSendsWithItsWayOutAndNoWindowRunsForEither() {
        accounts()
        val (s, _) = pushed("scrob-refused=2", row = ScrobAuth.PHONE_SENDS) {
            assertEquals(listOf("new token"), Scrobbles.view.wifiWays)
            assertEquals("refused on the dap", Scrobbles.view.tokenRow)
            assertEquals("u", Scrobbles.view.lastFmRow)
        }
        assertNull(s.device.scrobArm())
        assertEquals(2, s.device.cardPlays.size)
    }

    @Test
    fun aParkedServiceOnAMinor22UnitReadsOnTheDapRunsNoWindowAndThePhoneSendsBoth() {
        accounts()
        val (s, port) = pushed("scrob-park=1", minor = 22)
        assertNull(s.device.scrobArm())
        assertEquals(2, s.device.cardPlays.size)
        link(port)
        waitFor(20_000) { listenBrainz.size == 2 && lastFm.size == 2 }
        Scrobbles.idle()
        assertEquals(listOf("Seed 1", "Seed 2"), listenBrainz.sorted())
        assertEquals(listOf("Seed 1", "Seed 2"), lastFm.sorted())
    }

    @Test
    fun aParkedServiceOnABit54UnitReadsPhoneSendsAndBothScrobbleRowsReadTheSentWord() {
        accounts()
        val about = Groups.mask("about")
        val (s, _) = pushed("scrob-park=1", "features=${Groups.all or about}", row = ScrobAuth.PHONE_SENDS, features = noCard or about) {
            waitFor { Remote.device.schema.rows.any { it.key == SCROBBLE_KEY } }
            val d = Remote.device
            assertEquals("on (stopped)", scrobbleItems(d, Scrobbles.view, false).first { it.tag == "dap" }.value)
            assertEquals("on (stopped)", d.settingRowOf(d.schema.rows.first { it.key == SCROBBLE_KEY }).value)
        }
        assertNull(s.device.scrobArm())
        assertEquals(2, s.device.cardPlays.size)
    }

    @Test
    fun aUnitStillLoadingAnswersBusyAndTheNextStatePushesOnce() {
        accounts()
        val (s, port) = sim("scrob-load=600000", "state-hold")
        link(port)
        waitFor(20_000) { fulls().size == 1 && wifi() == ScrobAuth.WAITING }
        assertTrue(fulls().single().endsWith("-> error 3 busy"))
        s.device.scrobLoad()
        s.device.stateRelease()
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        Scrobbles.idle()
        assertEquals(2, fulls().size)
        assertTrue(fulls().last().endsWith("-> ok"))
    }

    @Test
    fun aStoreThatLandsAfterItsBusyTakesOneConfirmAndReadsOnTheDap() {
        accounts()
        val (s, port) = sim("scrob-late", "state-hold")
        link(port)
        waitFor(20_000) { fulls().size == 1 && wifi() == ScrobAuth.WAITING && logs.any { it.startsWith("scrob auth landed late") } }
        assertTrue(fulls().single().endsWith("-> error 3 busy"))
        assertTrue(confirms().isEmpty())
        s.device.stateRelease()
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        Scrobbles.idle()
        assertEquals(1, fulls().size)
        assertTrue(confirms().single().endsWith("-> ok"))
    }

    @Test
    fun aWipeForAnotherBoundPhoneGivesOneFullPush() {
        accounts()
        val (s, port) = sim()
        link(port)
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        s.device.rebind("other")
        waitFor(20_000) { wifi() == ScrobAuth.NOT_PAIRED }
        assertEquals(2, fulls().size)
        assertTrue(logs.contains("scrob login wiped, companion phone changed"))
    }

    @Test
    fun aBuildWithNoPairSendsNothingWhileLastFmIsOnAndItsListenBrainzSetWithItOff() {
        accounts(pair = AppPair.EMPTY)
        val (s, port) = sim()
        link(port)
        waitFor(20_000) { wifi() == ScrobAuth.NOT_IN_THIS_BUILD }
        drained()
        assertTrue(appLogs().none { it.startsWith("scrob auth") })
        assertTrue(unitLogins(s).isEmpty())
        Scrobbles.set(Scrobbles.view.accounts.copy(lastFm = false))
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        assertEquals(listOf(Enums.ScrobService.listenbrainz), unitLogins(s))
    }

    @Test
    fun aLastFmKeyTheServiceRefusedStaysInTheSet() {
        keyRefused = true
        accounts()
        val (s, port) = sim(card = seed(1))
        link(port)
        waitFor(20_000) { Scrobbles.view.lastFmRow == "app key refused" && wifi() == ScrobAuth.ON_THE_DAP }
        Scrobbles.signOut(Accounts.LISTEN_BRAINZ)
        waitFor(20_000) { unitLogins(s) == listOf(Enums.ScrobService.lastfm) }
    }

    @Test
    fun signingOutOfOneSendsTheOtherAloneAndOfBothTheClearAnd54GoesTo0() {
        accounts()
        val (s, port) = sim()
        link(port)
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        Scrobbles.signOut(Accounts.LISTEN_BRAINZ)
        waitFor(20_000) { unitLogins(s) == listOf(Enums.ScrobService.lastfm) && wifi() == ScrobAuth.PHONE_SENDS }
        assertEquals(listOf("new token"), Scrobbles.view.wifiWays)
        s.device.stateHold()
        Scrobbles.signOut(Accounts.LAST_FM)
        waitFor(20_000) { wifi() == ScrobAuth.CLEARING && appLogs().any { it.startsWith("scrob auth clear rev ") && it.endsWith("-> ok") } }
        assertTrue(logs.contains("scrob login wiped, cleared by the phone app"))
        s.device.stateRelease()
        waitFor(20_000) { wifi() == ScrobAuth.OFF }
        assertEquals(0L, Remote.device.playback.state.scrobAuthRev)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
    fun allowPickedOnTheWifiRowStoresTheTokenAndTheSetGoes() {
        accounts(lastFmOn = false)
        val (s, port) = sim("bind=allow", minor = 22)
        main(port)
        waitFor(20_000) { wifi() == ScrobAuth.ALLOW }
        allow()
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        assertEquals(listOf(Enums.ScrobService.listenbrainz), unitLogins(s))
        assertTrue(logs.contains("bind ask allowed"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
    fun aDeclinedAskReadsItsLineAndStoresNoToken() = refusedAsk("bind=cool", Apps.DECLINED)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
    fun aScreenOffAskReadsItsLineAndStoresNoToken() = refusedAsk("bind=screen", LibDeletes.WAKE)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
    fun theWifiSheetClosesWhenTheRowMovesOn() {
        accounts(lastFmOn = false)
        val (_, port) = sim("bind=allow", minor = 22)
        val a = main(port)
        waitFor(20_000) { wifi() == ScrobAuth.ALLOW }
        finger("scrobble.wifi")
        assertTrue(a.get().shell.sheet.shown)
        Scrobbles.signOut(Accounts.LISTEN_BRAINZ)
        waitFor(20_000) { wifi() == ScrobAuth.OFF }
        rule.waitForIdle()
        assertFalse(a.get().shell.sheet.shown)
    }

    @Test
    fun aPendingBondIsAskedAgainAtTheNextStateAndTheSetGoes() {
        accounts()
        val skew = AtomicLong()
        val s = Sim(Options(Board.of("v1"), Faults(listOf("bind-pending=60000", "state-hold")), log = { logs += it }, deviceClock = { System.nanoTime() / 1_000_000 + skew.get() }), Library(listOf(short))).also { sims += it }
        link(s.listen(0))
        waitFor(20_000) { wifi() == ScrobAuth.WAITING && logs.contains("bind ask busy") }
        assertTrue(fulls().isEmpty())
        skew.addAndGet(60_000)
        s.device.stateRelease()
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        assertEquals(listOf("bind ask busy", "bind ask allowed"), logs.filter { it.startsWith("bind ask ") })
        assertEquals(1, fulls().size)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
    fun aPendingBondIsAskedAgainWhenTheScrobblingPageShowsWithNoState() {
        accounts()
        val skew = AtomicLong()
        val s = Sim(Options(Board.of("v1"), Faults(listOf("bind-pending=60000", "state-hold")), log = { logs += it }, deviceClock = { System.nanoTime() / 1_000_000 + skew.get() }), Library(listOf(short))).also { sims += it }
        val port = s.listen(0)
        link(port)
        waitFor(20_000) { wifi() == ScrobAuth.WAITING && appLogs().any { it.startsWith("bind ask scrob auth -> error ") } }
        skew.addAndGet(60_000)
        page(port)
        waitFor(20_000) { logs.contains("bind ask allowed") }
        assertEquals(listOf("bind ask busy", "bind ask allowed"), logs.filter { it.startsWith("bind ask ") })
        s.device.stateRelease()
        waitFor(20_000) { wifi() == ScrobAuth.ON_THE_DAP }
        assertEquals(1, fulls().size)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
    fun anUnpairedPhoneReadsTheUnitsWordAndItsWifiSheetOffersNoAllow() {
        accounts(lastFmOn = false)
        val (s, port) = sim()
        s.device.rebind("other")
        val a = main(port)
        waitFor(20_000) { wifi() == ScrobAuth.NOT_PAIRED && logs.contains("bind ask refused") }
        finger("scrobble.wifi")
        assertTrue(a.get().shell.sheet.shown)
        assertEquals(WIFI, a.get().shell.sheet.title)
        assertFalse("allow" in a.get().shell.sheet.items)
        assertEquals(1, logs.count { it.startsWith("bind ask ") })
        assertTrue(unitLogins(s).isEmpty())
    }

    private fun refusedAsk(fault: String, line: String) {
        accounts(lastFmOn = false)
        val (s, port) = sim(fault, minor = 22)
        val a = main(port)
        waitFor(20_000) { wifi() == ScrobAuth.ALLOW }
        val shows = a.get().shell.toast.shows
        allow()
        waitFor(20_000) { a.get().shell.toast.shows > shows }
        assertEquals(WIFI to line, a.get().shell.toast.artist to a.get().shell.toast.title)
        assertNull(BindTokens.get(BindTokens.key("tcp:127.0.0.1:$port")))
        assertTrue(unitLogins(s).isEmpty())
        assertEquals(ScrobAuth.ALLOW, wifi())
    }
}
