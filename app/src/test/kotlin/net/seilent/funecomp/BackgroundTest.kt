package net.seilent.funecomp

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.seilent.funecomp.art.Forward
import net.seilent.funecomp.art.Thumbs
import net.seilent.funecomp.proto.FwStatementBuilder
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sim.Battery
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.PhoneLine
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.Heart
import net.seilent.funecomp.state.LyricsPlan
import net.seilent.funecomp.state.PushGate
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Screen
import net.seilent.funekit.api.Anchor
import net.seilent.funekit.api.Player
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.kit.motion.MoveKind
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.screens.host.npHasTrack
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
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
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.concurrent.TimeUnit

private const val STACK_FRAMES_MS = 100L
private const val OPEN_MS = 2000L
private const val EVENT_MS = 5000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundTest {
    private val sims = ArrayList<Sim>()
    private val built = Built()
    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        scrobblesOff(app)
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        Remote.artist(app, net.seilent.funekit.artist.Http { _, _ -> net.seilent.funekit.artist.Response(404, ByteArray(0)) })
        Lyrics.init(app, net.seilent.funekit.artist.Http { _, _ -> net.seilent.funekit.artist.Response(404, ByteArray(0)) })
    }

    @After
    fun tearDown() {
        built.destroy()
        Remote.stop()
        Remote.shown(false)
        Lyrics.reset()
        Firmwares.reset()
        sims.forEach { it.stop() }
        scrobblesReset()
    }

    private val logs = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun sim(battery: Battery = Battery(87, 87, 0), lrcDir: java.io.File? = null, faults: List<String> = emptyList(), updDir: java.io.File? = null, minor: Int = Proto.minor, phone: List<PhoneLine> = emptyList(), receiver: Boolean = false, output: Int? = null, offsets: Map<Long, Int> = emptyMap(), lib: net.seilent.funecomp.sim.Library = net.seilent.funecomp.sim.Library.synthetic()): String {
        val s = Sim(Options(Board.of("v1"), net.seilent.funecomp.sim.Faults(faults), battery = battery, lrcDir = lrcDir, updDir = updDir, minor = minor, log = { logs += it }, phone = phone, receiver = receiver, lyrOffsets = offsets), lib)
        output?.let { s.device.output(it) }
        sims += s
        return "tcp:127.0.0.1:${s.listen(0)}"
    }

    private fun waitFor(ms: Long = 5000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun text(): String? {
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(1) ?: return null
        return n.extras.getCharSequence("android.text")?.toString()
    }

    private fun startIntent(spec: String) = Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, spec)

    private val swept = listOf("Swa", "Swb", "Swc")
    private val wire = ShadowNetwork.newInstance(7)

    private fun artPrefs() = app.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)

    private fun network(free: Boolean) {
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (free) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        for (cb in shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks) cb.onCapabilitiesChanged(wire, caps)
    }

    private fun sweepLink(urls: MutableList<String>, sweep: Int?, faults: List<String> = emptyList(), onUrl: (String) -> Unit = {}): ServiceController<LinkService> {
        val e = artPrefs().edit().putInt("defaults", 2)
        for (k in listOf("theaudiodb", "discogs", "fanarttv", "deezer", "youtube")) e.putBoolean(k, false)
        if (sweep != null) e.putInt("sweep", sweep)
        e.commit()
        Remote.resetArtist()
        Remote.artist(app, net.seilent.funekit.artist.Http { u, _ ->
            urls += u
            onUrl(u)
            net.seilent.funekit.artist.Response(404, ByteArray(0))
        })
        val names = listOf("Now") + List(Forward.QUEUE_AHEAD.toInt()) { "Q" } + swept
        val lib = net.seilent.funecomp.sim.Library(names.mapIndexed { i, n -> net.seilent.funecomp.sim.Track(i + 1L, n, listOf(n), "A$i", n, "T$i", 200_000, "a", "t$i.flac") })
        val s = Sim(Options(Board.of("v1"), net.seilent.funecomp.sim.Faults(faults), log = { logs += it }), lib)
        sims += s
        return built.service(Robolectric.buildService(LinkService::class.java, startIntent("tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
    }

    private fun looked(urls: List<String>, name: String) = urls.any { "query=$name&" in it }

    @Test
    fun aRefusedQueuePageIsAskedAgainForTheNextArtists() {
        Lyrics.set(LyricSources.LRCLIB, false)
        Lyrics.set(LyricSources.NETEASE, false)
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        sweepLink(urls, null, faults = listOf("busy=QUEUE_OP:1"))
        waitFor { Remote.phase == Phase.LIVE }
        network(false)
        waitFor(15_000) { logs.any { " rx QUEUE_OP " in it } && looked(urls, "Now") }
        waitFor(30_000) { looked(urls, "Q") }
    }

    private fun pageTries(offset: Long? = null) = org.robolectric.shadows.ShadowLog.getLogsForTag(Remote.TAG)
        .mapNotNull { Regex("art queue page ([0-9]+) [0-9]+ try ([0-9]+) -> (.+)").matchEntire(it.msg) }
        .filter { offset == null || it.groupValues[1].toLong() == offset }
        .map { it.groupValues[2].toInt() to it.groupValues[3] }

    @Test
    fun aQueuePageRefusedForGoodIsNotRetried() {
        Lyrics.set(LyricSources.LRCLIB, false)
        Lyrics.set(LyricSources.NETEASE, false)
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        sweepLink(urls, null, faults = listOf("fail=QUEUE_OP:${Err.noLibrary}"))
        waitFor { Remote.phase == Phase.LIVE }
        network(false)
        waitFor(15_000) { pageTries().contains(1 to "error ${Err.noLibrary}") }
        Thread.sleep(6000)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(pageTries().none { it.first >= 2 })
        assertFalse(looked(urls, "Q"))
    }

    @Test
    fun aBusyQueueStillLetsTheSweepRun() {
        Lyrics.set(LyricSources.LRCLIB, false)
        Lyrics.set(LyricSources.NETEASE, false)
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        sweepLink(urls, null, faults = listOf("busy=QUEUE_OP:100"))
        waitFor { Remote.phase == Phase.LIVE }
        network(true)
        waitFor(40_000) { artPrefs().getInt("sweep", 0) == 2 }
        assertTrue(swept.all { looked(urls, it) })
        assertTrue(pageTries().any { it.first == 4 })
        assertTrue(pageTries().none { it.first >= 5 })
    }

    @Test
    fun namesFromAnOkPageArePushedWhenTheWrapPageStaysBusy() {
        Lyrics.set(LyricSources.LRCLIB, false)
        Lyrics.set(LyricSources.NETEASE, false)
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        sweepLink(urls, null, faults = listOf("busy-page=0"))
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.queueRev != null }
        network(false)
        Remote.transport(Enums.TransportCmd.repeat, null, null, Enums.Repeat.all)
        waitFor { Remote.device.playback.state.repeat == Enums.Repeat.all }
        Remote.queueOp(Enums.QueueCmd.playAt, 7, null, emptyList())
        waitFor(30_000) { looked(urls, "Swc") }
        waitFor(15_000) { pageTries(0).any { it.first == 4 } }
        assertTrue(pageTries(8).contains(1 to "ok"))
        assertTrue(pageTries(0).none { it.first >= 5 })
    }

    @Test
    fun theFirstSweepWaitsForAnUnmeteredNetworkAndThenMarksItsPass() {
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        sweepLink(urls, null)
        waitFor { Remote.phase == Phase.LIVE }
        network(false)
        try {
            waitFor(15_000) { looked(urls, "Q") }
        } catch (e: IllegalStateException) {
            System.err.println("theFirstSweep urls " + urls.toList())
            org.robolectric.shadows.ShadowLog.getLogsForTag(Remote.TAG).takeLast(80).forEach { System.err.println("theFirstSweep app " + it.msg) }
            logs.takeLast(60).forEach { System.err.println("theFirstSweep sim " + it) }
            throw e
        }
        Thread.sleep(2500)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(swept.none { looked(urls, it) })
        assertEquals(0, artPrefs().getInt("sweep", 0))
        network(true)
        waitFor(20_000) { artPrefs().getInt("sweep", 0) == 2 }
        assertTrue(swept.all { looked(urls, it) })
    }

    @Test
    fun aSweptInstallSweepsOnAMeteredNetwork() {
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        sweepLink(urls, 2)
        waitFor { Remote.phase == Phase.LIVE }
        network(false)
        waitFor(20_000) { swept.all { looked(urls, it) } }
    }

    @Test
    fun aSweepCutByAMeteredNetworkLeavesThePassOpenAndGoesOnLater() {
        val urls = java.util.concurrent.CopyOnWriteArrayList<String>()
        val cut = java.util.concurrent.atomic.AtomicBoolean(false)
        sweepLink(urls, null) { u -> if (swept.any { "query=$it&" in u } && cut.compareAndSet(false, true)) network(false) }
        waitFor { Remote.phase == Phase.LIVE }
        network(true)
        waitFor(20_000) { cut.get() }
        Thread.sleep(2500)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, swept.count { looked(urls, it) })
        assertEquals(0, artPrefs().getInt("sweep", 0))
        network(true)
        waitFor(20_000) { artPrefs().getInt("sweep", 0) == 2 }
        assertTrue(swept.all { looked(urls, it) })
    }

    @Test
    fun serviceStaysUpAcrossADropAndStopClearsThePhase() {
        val spec = sim()
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(spec))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && text() == "connected" }
        sims.forEach { it.stop() }
        waitFor { Remote.phase != Phase.LIVE && text() != "connected" }
        assertFalse(shadowOf(c.get()).isStoppedBySelf)
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP)).startCommand(0, 2)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertEquals(Phase.NONE, Remote.phase)
        built.destroy(c)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(Remote.onPhase)

        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && text() == "connected" }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fetchedMediaArtHasTheMediaSize() {
        val dir = kotlin.io.path.createTempDirectory("art").toFile()
        val lib = net.seilent.funecomp.sim.Library.synthetic()
        val jpeg = java.awt.image.BufferedImage(1000, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (t in lib.tracks) javax.imageio.ImageIO.write(jpeg, "jpg", java.io.File(dir, "${lib.albumKey(t.id)}.jpg"))
        val s = Sim(Options(Board.of("v1"), artDir = dir))
        sims += s
        built.service(Robolectric.buildService(LinkService::class.java, startIntent("tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        val track = Remote.device.playback.state.track!!
        Remote.wantArt(Thumbs.MEDIA, track, MediaLink.ART_PX, Remote.device.playback.state.album)
        waitFor { Remote.mediaArt(track, MediaLink.ART_PX) != null }
        assertEquals(MediaLink.ART_PX, Remote.mediaArt(track, MediaLink.ART_PX)!!.width)
    }

    @Test
    fun eqPresetSaveRepliesWithTheKeyOnce() {
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        val got = java.util.concurrent.CopyOnWriteArrayList<Pair<Int?, String?>>()
        Remote.eqPreset(Enums.EqPresetOp.save, EqSlots.HEADPHONES, null, "HD 650", null, false) { code, key -> got += code to key }
        waitFor { got.isNotEmpty() }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf<Pair<Int?, String?>>(null to "/data/funeos/eq/HD 650.txt"), got.toList())
        assertTrue(logs.any { it == "eq preset 0 key=null -> ok /data/funeos/eq/HD 650.txt" })
    }

    @Test
    fun eqPresetWithoutTheBitFailsWithoutAFrame() {
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(minor = 4)))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        val got = java.util.concurrent.CopyOnWriteArrayList<Pair<Int?, String?>>()
        Remote.eqPreset(Enums.EqPresetOp.save, EqSlots.HEADPHONES, null, "HD 650", null, false) { code, key -> got += code to key }
        waitFor { got.isNotEmpty() }
        assertEquals(listOf<Pair<Int?, String?>>(-1 to null), got.toList())
        assertTrue(logs.none { "EQ_PRESET" in it })
    }

    @Test
    fun bluetoothOffPausesAndOnResumes() {
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF))
        waitFor { Remote.phase == Phase.DOWN && text() == "bluetooth off" }
        Thread.sleep(1500)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Phase.DOWN, Remote.phase)
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_ON))
        waitFor { Remote.phase == Phase.LIVE && text() == "connected" }
    }

    @Test
    fun mediaNotificationShowsTheSongWhileThePhoneControlsAreOn() {
        MediaLink.controls(app, true)
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.title != null }
        waitFor { title() == Remote.device.playback.state.title }
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(1)!!
        assertEquals("media", n.channelId)
        MediaLink.controls(app, false)
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_MEDIA)).startCommand(0, 2)
        waitFor { text() == "connected" }
        assertEquals("link", shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(1)!!.channelId)
    }

    @Test
    fun lowDapBatteryNotifiesOnceAndTheLinkTextCarriesIt() {
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(Battery.parse("17:14@300"))))).create().startCommand(0, 1)
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        waitFor { Remote.phase == Phase.LIVE && text()?.startsWith("connected, dap ") == true }
        assertTrue(text(), text() in setOf("connected, dap 15%", "connected, dap 14%"))
        waitFor { nm.getNotification(2) != null }
        val first = nm.getNotification(2)!!
        assertTrue(first.extras.getCharSequence("android.title")?.toString() in setOf("v1 battery 15%", "v1 battery 14%"))
        assertEquals("dap", first.channelId)
        waitFor { text() == "connected, dap 14%" }
        assertSame(first, nm.getNotification(2))
    }

    @Test
    fun aNotificationSettingChangeRepostsAtOnce() {
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.battery == 87 && text() == "connected" }
        assertEquals("link", nm.getNotification(1)!!.channelId)
        LinkNotice.battery(app, LinkNotice.ALWAYS)
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_MEDIA)).startCommand(0, 2)
        assertEquals("connected, dap 87%", text())
        LinkNotice.battery(app, LinkNotice.OFF)
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_MEDIA)).startCommand(0, 3)
        assertEquals("link", nm.getNotification(1)!!.channelId)
        assertEquals("connected", text())
    }

    @Test
    fun aServiceStartDeletesTheHiddenChannelOfAnEarlierBuildAndPostsOnLink() {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("link_hidden", "Link hidden", NotificationManager.IMPORTANCE_NONE))
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString("linkNotice", "hidden").commit()
        val c = built.service(Robolectric.buildService(LinkService::class.java)).create().startCommand(0, 1)
        assertNull(nm.getNotificationChannel("link_hidden"))
        assertEquals(NotificationManager.IMPORTANCE_MIN, nm.getNotificationChannel("link").importance)
        assertEquals("link", shadowOf(c.get()).lastForegroundNotification.channelId)
    }

    @Test
    fun lyricsArePutOncePerTrackAcrossADrop() {
        val dir = kotlin.io.path.createTempDirectory("lrc").toFile()
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Lyrics.init(app, net.seilent.funekit.artist.Http { url, _ ->
            calls += url
            net.seilent.funekit.artist.Response(200, "{\"syncedLyrics\":\"[00:01.00]line\\n\",\"instrumental\":false}".toByteArray())
        })
        Lyrics.set(LyricSources.NETEASE, false)
        Lyrics.set(LyricSources.LRCLIB, true)
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(lrcDir = dir)))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        Remote.queuePage(0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        waitFor { logs.count { it.startsWith("stored lrc") } >= 3 }
        Thread.sleep(1500)
        val first = logs.filter { it.startsWith("stored lrc") }.toSet()
        assertTrue(first.size in 3..1 + LyricsPlan.AHEAD)
        assertEquals(first.size, calls.size)
        assertEquals(first.size, logs.count { it.startsWith("stored lrc") })
        sims.forEach { it.stop() }
        waitFor { Remote.phase != Phase.LIVE }
        logs.clear()
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP)).startCommand(0, 2)
        built.destroy(c)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(lrcDir = dir)))).create().startCommand(0, 3)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        Remote.queuePage(0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        Thread.sleep(1500)
        shadowOf(Looper.getMainLooper()).idle()
        val second = logs.filter { it.startsWith("stored lrc") }
        assertEquals(second.toSet().size, second.size)
        assertTrue(second.none { it in first })
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aRefusedLyricsPutIsNotSentAgain() {
        Lyrics.init(app, net.seilent.funekit.artist.Http { _, _ ->
            net.seilent.funekit.artist.Response(200, "{\"syncedLyrics\":\"[00:01.00]line\\n\",\"instrumental\":false}".toByteArray())
        })
        Lyrics.set(LyricSources.NETEASE, false)
        Lyrics.set(LyricSources.LRCLIB, true)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("refuse=LRC_PUT"))))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        Remote.queuePage(0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        val end = System.currentTimeMillis() + 30_000
        while (logs.count { it.contains("rx LRC_PUT") } < 1 + LyricsPlan.AHEAD) {
            check(System.currentTimeMillis() < end) { "puts: ${logs.count { it.contains("rx LRC_PUT") }}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        Thread.sleep(500)
        val first = logs.count { it.contains("rx LRC_PUT") }
        assertEquals(1 + LyricsPlan.AHEAD, first)
        repeat(3) {
            Lyrics.poke()
            Remote.queuePage(0)
            Thread.sleep(300)
        }
        assertEquals(first, logs.count { it.contains("rx LRC_PUT") })
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    private val syntheticPlainBody = "{\"plainLyrics\":\"First line\\nSecond line\\n\",\"syncedLyrics\":null,\"instrumental\":false}"
    private val syntheticSyncedBody = "{\"syncedLyrics\":\"[00:01.00]line\\n\",\"instrumental\":false}"
    private val head = java.lang.Long.toUnsignedString(net.seilent.funecomp.sim.Library.synthetic().tracks.first().id)

    private fun lyricsFrom(body: String, code: Int = 200): MutableList<String> {
        java.io.File(app.filesDir, "lyrics").deleteRecursively()
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Lyrics.init(app, net.seilent.funekit.artist.Http { url, _ ->
            calls += url
            net.seilent.funekit.artist.Response(code, body.toByteArray())
        })
        Lyrics.set(LyricSources.NETEASE, false)
        Lyrics.set(LyricSources.LRCLIB, true)
        return calls
    }

    private fun live(spec: String): ServiceController<LinkService> {
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(spec))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        Remote.queuePage(0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        return c
    }

    private fun stored() = logs.filter { it.startsWith("stored lrc") }

    private fun neteaseFor(lrclib: (String) -> net.seilent.funekit.artist.Response, gets: MutableList<String>, posts: MutableList<String>) {
        java.io.File(app.filesDir, "lyrics").deleteRecursively()
        val tracks = net.seilent.funecomp.sim.Library.synthetic().tracks
        Lyrics.init(app, object : net.seilent.funekit.artist.Http {
            override fun get(url: String, headers: Map<String, String>): net.seilent.funekit.artist.Response {
                gets += url
                return lrclib(url)
            }

            override fun post(url: String, headers: Map<String, String>, body: ByteArray): net.seilent.funekit.artist.Response {
                val form = String(body, Charsets.UTF_8)
                posts += "$url $form"
                val json = if (url == net.seilent.funecomp.sources.NetEase.SEARCH) {
                    val q = java.net.URLDecoder.decode(form.substringAfter("s=").substringBefore('&'), "UTF-8")
                    val i = tracks.indexOfFirst { q == it.title || q.startsWith(it.title + " ") }
                    val t = tracks.getOrNull(i)
                    "{\"result\":{\"songs\":[${if (t == null) "" else "{\"id\":${i + 1},\"name\":\"${t.title.replace("\"", "")}\",\"alia\":[],\"tns\":[],\"dt\":${t.durationMs}}"}]},\"code\":200}"
                } else {
                    "{\"lrc\":{\"lyric\":\"${(1..5).joinToString("\\n") { "[00:0$it.00]ne$it" }}\"},\"code\":200}"
                }
                return net.seilent.funekit.artist.Response(200, json.toByteArray())
            }
        })
        org.robolectric.shadows.ShadowLog.clear()
    }

    private fun putsMatchStored(source: String) {
        var last = -1
        waitFor(15_000) {
            val n = stored().size
            val settled = n == last && puts(source) == n
            last = n
            if (!settled) Thread.sleep(500)
            settled
        }
    }

    private fun puts(source: String) = org.robolectric.shadows.ShadowLog.getLogsForTag(Remote.TAG).count { Regex("lrc put [0-9]+ [0-9]+ synced $source -> ok").matches(it.msg) }

    @Test
    fun aNeteaseSyncedIsPutWhenLrclibMisses() {
        val gets = java.util.concurrent.CopyOnWriteArrayList<String>()
        val posts = java.util.concurrent.CopyOnWriteArrayList<String>()
        neteaseFor({ net.seilent.funekit.artist.Response(404, ByteArray(0)) }, gets, posts)
        live(sim())
        waitFor(30_000) { stored().size >= 3 }
        Thread.sleep(1500)
        assertTrue(stored().all { it.endsWith("kind=synced") })
        putsMatchStored("netease")
        assertTrue(posts.any { it.startsWith(net.seilent.funecomp.sources.NetEase.LYRIC) })
        Lyrics.set(LyricSources.NETEASE, false)
    }

    @Test
    fun turningASourceOnAsksItForTracksAlreadyDone() {
        val gets = java.util.concurrent.CopyOnWriteArrayList<String>()
        val posts = java.util.concurrent.CopyOnWriteArrayList<String>()
        neteaseFor({ net.seilent.funekit.artist.Response(404, ByteArray(0)) }, gets, posts)
        Lyrics.set(LyricSources.NETEASE, false)
        live(sim())
        waitFor(30_000) { gets.size >= 1 + LyricsPlan.AHEAD }
        Thread.sleep(1000)
        assertTrue(posts.isEmpty())
        assertTrue(stored().isEmpty())
        Lyrics.set(LyricSources.NETEASE, true)
        waitFor(60_000) { stored().size >= 1 + LyricsPlan.AHEAD }
        putsMatchStored("netease")
        Lyrics.set(LyricSources.NETEASE, false)
    }

    @Test
    fun aFailingLrclibTripsOnlyItsOwnBreakerAndNeteaseStillPuts() {
        val gets = java.util.concurrent.CopyOnWriteArrayList<String>()
        val posts = java.util.concurrent.CopyOnWriteArrayList<String>()
        neteaseFor({ net.seilent.funekit.artist.Response(500, ByteArray(0)) }, gets, posts)
        live(sim())
        waitFor(60_000) { stored().size >= 1 + LyricsPlan.AHEAD }
        Thread.sleep(1000)
        assertEquals(3, gets.size)
        putsMatchStored("netease")
        assertEquals(0, puts("lrclib"))
        Lyrics.set(LyricSources.NETEASE, false)
    }

    @Test
    fun aPlainOnlyTrackGetsOnePlainPutOnA14Device() {
        lyricsFrom(syntheticPlainBody)
        live(sim())
        waitFor { stored().size >= 3 }
        Thread.sleep(1500)
        val s = stored()
        assertTrue(s.any { it.startsWith("stored lrc track=$head ") })
        assertTrue(s.all { it.endsWith("kind=plain") })
        assertEquals(s.map { it.substringBefore(" bytes") }.toSet().size, s.size)
        assertEquals(s.size, logs.count { it.contains("rx LRC_PUT") })
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    private fun plainDir() = kotlin.io.path.createTempDirectory("lrc").toFile().also { it.resolve("$head.lrc").writeText("Device words\n") }

    @Test
    fun aDevicePlainGetsNoPlainPut() {
        lyricsFrom(syntheticPlainBody)
        live(sim(lrcDir = plainDir()))
        waitFor { stored().size >= 3 }
        Thread.sleep(1500)
        assertTrue(stored().none { it.startsWith("stored lrc track=$head ") })
        assertEquals(stored().size, logs.count { it.contains("rx LRC_PUT") })
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aDevicePlainStillGetsASyncedPut() {
        lyricsFrom(syntheticSyncedBody)
        live(sim(lrcDir = plainDir()))
        waitFor { stored().any { it.startsWith("stored lrc track=$head ") } }
        assertTrue(stored().single { it.startsWith("stored lrc track=$head ") }.endsWith("kind=synced"))
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aMinor3DeviceGetsNoPlainPut() {
        val calls = lyricsFrom(syntheticPlainBody)
        live(sim(minor = 3))
        waitFor(30_000) { calls.size >= 1 + LyricsPlan.AHEAD }
        Thread.sleep(1500)
        assertEquals(0, logs.count { it.contains("rx LRC_PUT") })
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aRefusedPlainPutIsNotSentAgain() {
        lyricsFrom(syntheticPlainBody)
        live(sim(faults = listOf("refuse=LRC_PUT")))
        val end = System.currentTimeMillis() + 30_000
        while (logs.count { it.contains("rx LRC_PUT") } < 1 + LyricsPlan.AHEAD) {
            check(System.currentTimeMillis() < end) { "puts: ${logs.count { it.contains("rx LRC_PUT") }}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        Thread.sleep(500)
        val first = logs.count { it.contains("rx LRC_PUT") }
        assertEquals(1 + LyricsPlan.AHEAD, first)
        repeat(3) {
            Lyrics.poke()
            Remote.queuePage(0)
            Thread.sleep(300)
        }
        assertEquals(first, logs.count { it.contains("rx LRC_PUT") })
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    private fun puts() = logs.count { it.contains("rx LRC_PUT") }

    private fun allPut(): Int {
        waitFor(30_000) { puts() >= 1 + LyricsPlan.AHEAD }
        Thread.sleep(500)
        return puts()
    }

    private fun nextSession(drop: () -> Unit) {
        val hellos = logs.count { it.contains("rx HELLO") }
        drop()
        val end = System.currentTimeMillis() + 30_000
        while (logs.count { it.contains("rx HELLO") } <= hellos || Remote.phase != Phase.LIVE) {
            check(System.currentTimeMillis() < end) { "no second session" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(100)
        }
        settleLyrics()
    }

    private fun settleLyrics() {
        Remote.queuePage(0)
        repeat(8) {
            Lyrics.poke()
            Thread.sleep(1000)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        }
    }

    @Test
    fun aRefusedPutIsNotSentAgainInTheNextSessionToTheSameDevice() {
        lyricsFrom(syntheticPlainBody)
        live(sim(faults = listOf("refuse=LRC_PUT")))
        val first = allPut()
        nextSession { sims.last().current!!.close("drop") }
        assertTrue(logs.count { it.contains("rx QUEUE_OP") } > 0)
        assertEquals(first, puts())
        Lyrics.set(LyricSources.LRCLIB, true)
        settleLyrics()
        assertEquals(2 * first, puts())
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aPutErrorThatCanClearIsSentAgainInTheNextSession() {
        lyricsFrom(syntheticPlainBody)
        live(sim(faults = listOf("fail=LRC_PUT:${Err.noSpace}")))
        val first = allPut()
        nextSession { sims.last().current!!.close("drop") }
        assertEquals(2 * first, puts())
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    private fun stops() = appLog("lyrics stopped")

    @Test
    fun aCardWriteErrorStopsTheLyricsPassUntilTheNextSession() {
        lyricsFrom(syntheticPlainBody)
        org.robolectric.shadows.ShadowLog.clear()
        live(sim(faults = listOf("write-error=LRC_PUT:1")))
        waitFor(15_000) { stops().isNotEmpty() }
        settleLyrics()
        assertEquals(1, puts())
        assertEquals(listOf("lyrics stopped, error ${Err.readOnly} write error"), stops())
        nextSession { sims.last().current!!.close("drop") }
        waitFor(30_000) { puts() >= 2 + LyricsPlan.AHEAD }
        assertEquals(1, stops().size)
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aNewCardResumesALyricsPassACardWriteErrorStopped() {
        lyricsFrom(syntheticPlainBody)
        org.robolectric.shadows.ShadowLog.clear()
        live(sim(faults = listOf("write-error=LRC_PUT:1", "card-run=1000+500@manual")))
        waitFor(15_000) { stops().isNotEmpty() }
        settleLyrics()
        assertEquals(1, puts())
        sims.last().device.startCard()
        waitFor(30_000) { puts() >= 2 + LyricsPlan.AHEAD }
        assertEquals(1, stops().size)
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aWriteErrorOnA121UnitIsBusyAndThePassGoesOn() {
        lyricsFrom(syntheticPlainBody)
        org.robolectric.shadows.ShadowLog.clear()
        live(sim(minor = 21, faults = listOf("write-error=LRC_PUT:1")))
        waitFor(30_000) { puts() >= 2 + LyricsPlan.AHEAD }
        assertTrue(logs.any { it.endsWith("write error LRC_PUT -> busy") })
        assertEquals(emptyList<String>(), stops())
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    private val synth = net.seilent.funecomp.sim.Library.synthetic().tracks

    private fun uid(i: Int) = java.lang.Long.toUnsignedString(synth[i].id)

    private fun keyOf(t: net.seilent.funecomp.sim.Track, artist: String) = net.seilent.funekit.artist.Lrclib.Query(t.title, artist, t.album, t.durationMs).key

    private fun marker(i: Int): java.io.File {
        val t = synth[i]
        return java.io.File(app.filesDir, "lyrics").resolve("${keyOf(t, if (i == 0) t.artist else t.artists.joinToString(", "))}.ne.bad")
    }

    private fun mark(f: java.io.File) = f.apply { parentFile!!.mkdirs() }.writeText("1\nhan")

    private fun mark(i: Int) = mark(marker(i))

    private val oldSynced = (1..5).joinToString("\n") { "[00:0$it.00]あめが ふる$it\n[00:1$it.00]视线时间$it" } + "\n"

    private val oldPlain = (1..5).joinToString("\n") { "あめが ふる$it\n视线时间$it" } + "\n"

    private val glyphSynced = (1..5).joinToString("\n") { "[00:0$it.00]あめが 视る$it" } + "\n"

    private fun copy(i: Int, text: String) = kotlin.io.path.createTempDirectory("lrc").toFile().also { it.resolve("${uid(i)}.lrc").writeText(text) }

    private fun appLog(prefix: String) = org.robolectric.shadows.ShadowLog.getLogsForTag(Remote.TAG).map { it.msg }.filter { it.startsWith(prefix) }

    private fun putLines(i: Int) = appLog("lrc put ${uid(i)} ")

    private fun delLines(i: Int) = appLog("lrc del ${uid(i)} ").filter { " -> " in it }

    private fun verdicts(i: Int) = appLog("lrc del ${uid(i)} verdict ")

    private fun dels() = logs.count { it.contains("rx LRC_DEL") }

    private fun resets(i: Int) = logs.count { it == "lyr offset reset track=${uid(i)}" }

    private fun offsetSends() = logs.count { it.contains("rx LYR_OFFSET") }

    private fun lines(i: Int, vararg tails: String) = tails.map { Regex("lrc put ${uid(i)} [0-9]+ $it") }

    private fun matches(want: List<Regex>, got: List<String>) = want.size == got.size && want.zip(got).all { (r, g) -> r.matches(g) }

    private fun drainLyrics() {
        val drained = java.util.concurrent.CountDownLatch(1)
        assertTrue(Lyrics.phone { drained.countDown() })
        assertTrue(drained.await(10, TimeUnit.SECONDS))
    }

    private fun settle(n: Int = 3) = repeat(n) {
        Lyrics.poke()
        Thread.sleep(700)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
    }

    private fun heldLive(i: Int, body: String, code: Int = 200, copy: String = oldSynced, faults: List<String> = emptyList(), minor: Int = Proto.minor, late: Boolean = false, lib: net.seilent.funecomp.sim.Library = net.seilent.funecomp.sim.Library.synthetic()): ServiceController<LinkService> {
        lyricsFrom(body, code)
        if (late) Lyrics.set(LyricSources.LRCLIB, false)
        mark(i)
        org.robolectric.shadows.ShadowLog.clear()
        val c = live(sim(lrcDir = copy(i, copy), faults = faults, minor = minor, offsets = mapOf(synth[i].id to 500), lib = lib))
        if (late) {
            waitFor { Remote.device.queue.items.size > LyricsPlan.AHEAD }
            Lyrics.set(LyricSources.LRCLIB, true)
        }
        return c
    }

    private fun aSyncedCopyTakesASyncedAnswer(i: Int) {
        heldLive(i, syntheticSyncedBody, late = i == 0)
        waitFor(15_000) { putLines(i).any { it.endsWith("-> ok") } }
        drainLyrics()
        settle()
        assertTrue(putLines(i).toString(), matches(lines(i, "synced lrclib -> ok"), putLines(i)))
        assertFalse(marker(i).exists())
        assertEquals(0, dels())
        assertEquals(1, resets(i))
        assertEquals(0, offsetSends())
        if (i == 0) assertTrue(appLog("lrc put ").first().startsWith("lrc put ${uid(0)} "))
    }

    @Test
    fun aMarkedPlayingSyncedCopyIsReplacedFirst() = aSyncedCopyTakesASyncedAnswer(0)

    @Test
    fun aMarkedQueueSyncedCopyIsReplaced() = aSyncedCopyTakesASyncedAnswer(2)

    private fun aSyncedCopyTakesAPlainAnswer(i: Int) {
        heldLive(i, syntheticPlainBody)
        waitFor(15_000) { stored().any { it.startsWith("stored lrc track=${uid(i)} ") } }
        drainLyrics()
        settle()
        val del = logs.indexOfFirst { it.startsWith("lrc del track=${uid(i)} ") }
        val put = logs.indexOfFirst { it.startsWith("stored lrc track=${uid(i)} ") }
        assertTrue("$del $put", del in 0 until put)
        assertTrue(logs[put].endsWith("kind=plain"))
        assertEquals(1, dels())
        assertFalse(marker(i).exists())
        assertEquals(1, resets(i))
        assertEquals(0, offsetSends())
    }

    @Test
    fun aMarkedPlayingSyncedCopyWithAPlainAnswerIsDeletedThenPut() = aSyncedCopyTakesAPlainAnswer(0)

    @Test
    fun aMarkedQueueSyncedCopyWithAPlainAnswerIsDeletedThenPut() = aSyncedCopyTakesAPlainAnswer(2)

    private fun aPlainCopyTakesAPlainAnswer(i: Int) {
        heldLive(i, syntheticPlainBody, copy = oldPlain)
        waitFor(15_000) { stored().any { it.startsWith("stored lrc track=${uid(i)} ") } }
        drainLyrics()
        settle()
        assertEquals(1, putLines(i).size)
        assertTrue(putLines(i).single().endsWith("plain lrclib -> ok"))
        assertEquals(0, dels())
        assertFalse(marker(i).exists())
    }

    @Test
    fun aMarkedPlayingPlainCopyTakesOnePlainPut() = aPlainCopyTakesAPlainAnswer(0)

    @Test
    fun aMarkedQueuePlainCopyTakesOnePlainPut() = aPlainCopyTakesAPlainAnswer(2)

    @Test
    fun aMarkedQueuePlainCopyTakesOneSyncedPutAndNoWant() {
        heldLive(2, syntheticSyncedBody, copy = oldPlain)
        waitFor(15_000) { stored().any { it.startsWith("stored lrc track=${uid(2)} ") } }
        drainLyrics()
        settle()
        assertTrue(putLines(2).toString(), matches(lines(2, "synced lrclib -> ok"), putLines(2)))
        assertEquals(0, dels())
        assertFalse(marker(2).exists())
    }

    private fun aCopyWithNoAnswer(i: Int, faults: List<String> = emptyList(), minor: Int = Proto.minor): ServiceController<LinkService> {
        val c = heldLive(i, "", code = 404, copy = oldPlain, faults = faults, minor = minor)
        waitFor(15_000) { appLog("lrc del ${uid(i)} ").isNotEmpty() }
        drainLyrics()
        settle()
        return c
    }

    private fun aCopyWithNoAnswerIsDeleted(i: Int) {
        aCopyWithNoAnswer(i)
        assertEquals(1, dels())
        assertEquals(listOf("lrc del ${uid(i)} han -> ok flags false false"), delLines(i))
        assertEquals(listOf("lrc del ${uid(i)} verdict gone"), verdicts(i))
        assertFalse(marker(i).exists())
        assertEquals(0, resets(i))
        assertEquals(0, offsetSends())
    }

    @Test
    fun aMarkedPlayingPlainCopyWithNoAnswerIsDeleted() = aCopyWithNoAnswerIsDeleted(0)

    @Test
    fun aMarkedQueuePlainCopyWithNoAnswerIsDeleted() = aCopyWithNoAnswerIsDeleted(2)

    private fun aDeleteThatLeavesTheUsersLyricsDropsTheMarker(i: Int) {
        aCopyWithNoAnswer(i, listOf("del-beside"))
        assertEquals(1, dels())
        assertEquals(listOf("lrc del ${uid(i)} han -> ok flags false true"), delLines(i))
        assertEquals(listOf("lrc del ${uid(i)} verdict gone"), verdicts(i))
        assertFalse(marker(i).exists())
    }

    @Test
    fun aPlayingDeleteThatLeavesTheUsersLyricsDropsTheMarker() = aDeleteThatLeavesTheUsersLyricsDropsTheMarker(0)

    @Test
    fun aQueueDeleteThatLeavesTheUsersLyricsDropsTheMarker() = aDeleteThatLeavesTheUsersLyricsDropsTheMarker(2)

    private fun anUntaggedDeleteKeepsTheMarker(i: Int) {
        aCopyWithNoAnswer(i, listOf("del-untagged"))
        settle()
        assertEquals(1, dels())
        assertEquals(listOf("lrc del ${uid(i)} han -> ok"), delLines(i))
        assertEquals(listOf("lrc del ${uid(i)} verdict kept"), verdicts(i))
        assertTrue(marker(i).exists())
        nextSession { sims.last().current!!.close("drop") }
        assertEquals(2, dels())
        assertTrue(marker(i).exists())
    }

    @Test
    fun aPlayingUntaggedDeleteKeepsTheMarker() = anUntaggedDeleteKeepsTheMarker(0)

    @Test
    fun aQueueUntaggedDeleteKeepsTheMarker() = anUntaggedDeleteKeepsTheMarker(2)

    private fun aPre15CopyThatNeedsADeleteGetsNothing(i: Int, body: String, code: Int) {
        heldLive(i, body, code = code, minor = 14)
        waitFor(15_000) { appLog("lrc del ${uid(i)} ").isNotEmpty() }
        settle()
        assertEquals(listOf("lrc del ${uid(i)} kept, link below 1.15"), appLog("lrc del ${uid(i)} "))
        assertEquals(0, dels())
        assertEquals(emptyList<String>(), putLines(i))
        assertTrue(marker(i).exists())
    }

    @Test
    fun aPre15PlayingCopyWithNoAnswerGetsNothing() = aPre15CopyThatNeedsADeleteGetsNothing(0, "", 404)

    @Test
    fun aPre15QueueCopyWithNoAnswerGetsNothing() = aPre15CopyThatNeedsADeleteGetsNothing(2, "", 404)

    @Test
    fun aPre15QueueSyncedCopyWithAPlainAnswerGetsNothing() = aPre15CopyThatNeedsADeleteGetsNothing(2, syntheticPlainBody, 200)

    @Test
    fun aPre15QueueSyncedCopyTakesASyncedAnswer() {
        heldLive(2, syntheticSyncedBody, minor = 14)
        waitFor(15_000) { putLines(2).any { it.endsWith("-> ok") } }
        drainLyrics()
        settle()
        assertTrue(putLines(2).toString(), matches(lines(2, "synced lrclib -> ok"), putLines(2)))
        assertEquals(0, dels())
        assertFalse(marker(2).exists())
    }

    @Test
    fun aMarkerUnderThePlayingTracksSecondArtistKeyIsFoundAndDropped() {
        val lib = net.seilent.funecomp.sim.Library(listOf(net.seilent.funecomp.sim.Track(1L, "A / B", listOf("A", "B"), "Al", "A", "Song", 200_000, "a", "s.flac")) + List(6) { net.seilent.funecomp.sim.Track(it + 2L, "C$it", listOf("C$it"), "Al$it", "C$it", "T$it", 200_000, "a", "t$it.flac") })
        val t = lib.tracks[0]
        lyricsFrom(syntheticSyncedBody)
        val second = java.io.File(app.filesDir, "lyrics").resolve("${keyOf(t, "A, B")}.ne.bad")
        mark(second)
        org.robolectric.shadows.ShadowLog.clear()
        val dir = kotlin.io.path.createTempDirectory("lrc").toFile().also { it.resolve("1.lrc").writeText(oldSynced) }
        live(sim(lrcDir = dir, lib = lib))
        waitFor(15_000) { appLog("lrc put 1 ").any { it.endsWith("-> ok") } }
        drainLyrics()
        settle()
        assertEquals(1, appLog("lrc put 1 ").size)
        assertFalse(second.exists())
    }

    @Test
    fun aReadOnlyCardGetsOneDeletePerSession() {
        heldLive(2, "", code = 404, copy = oldPlain, faults = listOf("fail=LRC_DEL:${Err.readOnly}"))
        waitFor(15_000) { dels() >= 1 }
        settle(5)
        assertEquals(1, dels())
        assertEquals(listOf("lrc del ${uid(2)} han -> error ${Err.readOnly}"), delLines(2))
        assertTrue(marker(2).exists())
        nextSession { sims.last().current!!.close("drop") }
        assertEquals(2, dels())
        assertTrue(marker(2).exists())
    }

    @Test
    fun aCardWriteErrorOnADeleteStopsThePassForTheSession() {
        heldLive(2, "", code = 404, copy = oldPlain, faults = listOf("write-error=LRC_DEL"))
        waitFor(15_000) { stops().isNotEmpty() }
        val asked = reads()
        settle(5)
        assertEquals(1, dels())
        assertEquals(asked, reads())
        assertEquals(listOf("lyrics stopped, error ${Err.readOnly} write error"), stops())
        assertTrue(marker(2).exists())
        nextSession { sims.last().current!!.close("drop") }
        assertEquals(2, dels())
    }

    @Test
    fun aBusyDeleteIsTriedTwicePerSession() {
        heldLive(2, "", code = 404, copy = oldPlain, faults = listOf("busy=LRC_DEL:50"), lib = net.seilent.funecomp.sim.Library(listOf(synth[2])))
        waitFor(15_000) { dels() >= 1 }
        Lyrics.poke()
        waitFor(15_000) { dels() >= 2 }
        settle(5)
        assertEquals(2, dels())
        assertTrue(marker(2).exists())
        nextSession { sims.last().current!!.close("drop") }
        assertEquals(4, dels())
    }

    private fun aFailedHeldPutIsNotRepeated(code: Int) {
        heldLive(2, syntheticSyncedBody, faults = listOf("fail=LRC_PUT:$code"))
        waitFor(15_000) { putLines(2).isNotEmpty() }
        settle()
        assertTrue(putLines(2).toString(), matches(lines(2, "synced lrclib -> error $code"), putLines(2)))
        assertTrue(marker(2).exists())
    }

    @Test
    fun aHeldPutAnsweringNoSpaceIsNotRepeated() = aFailedHeldPutIsNotRepeated(Err.noSpace)

    @Test
    fun aHeldPutAnsweringStaleRevIsNotRepeated() = aFailedHeldPutIsNotRepeated(Err.staleRev)

    @Test
    fun aHeldPutAnsweringNoLibraryIsNotRepeated() = aFailedHeldPutIsNotRepeated(Err.noLibrary)

    @Test
    fun aHeldPutAnsweringNotFoundIsNotRepeated() = aFailedHeldPutIsNotRepeated(Err.notFound)

    @Test
    fun aNoCardAnswerToAHeldPutIsNotATry() {
        heldLive(0, syntheticSyncedBody, faults = listOf("fail=LRC_PUT:${Err.noCard}:2"), lib = net.seilent.funecomp.sim.Library(listOf(synth[0])))
        waitFor(15_000) { putLines(0).isNotEmpty() }
        Lyrics.poke()
        waitFor(15_000) { putLines(0).size >= 2 }
        Lyrics.poke()
        waitFor(15_000) { putLines(0).any { it.endsWith("-> ok") } }
        drainLyrics()
        assertTrue(putLines(0).toString(), matches(lines(0, "synced lrclib -> error ${Err.noCard}", "synced lrclib -> error ${Err.noCard}", "synced lrclib -> ok"), putLines(0)))
        assertFalse(marker(0).exists())
    }

    @Test
    fun aBusyHeldPutIsTriedTwicePerSession() {
        heldLive(0, syntheticSyncedBody, faults = listOf("busy=LRC_PUT:50"), lib = net.seilent.funecomp.sim.Library(listOf(synth[0])))
        waitFor(15_000) { putLines(0).isNotEmpty() }
        Lyrics.poke()
        waitFor(15_000) { putLines(0).size >= 2 }
        settle(5)
        assertTrue(putLines(0).toString(), matches(lines(0, "synced lrclib -> error ${Err.busy}", "synced lrclib -> error ${Err.busy}"), putLines(0)))
        assertTrue(marker(0).exists())
    }

    private fun aDapCopyIsJudgedBeforeADelete(copy: String, verdict: String, deleted: Boolean) {
        heldLive(0, "", code = 404, copy = copy)
        waitFor(15_000) { appLog("lrc del ${uid(0)} ").isNotEmpty() }
        drainLyrics()
        settle()
        assertEquals(if (deleted) 1 else 0, dels())
        assertTrue(appLog("lrc del ${uid(0)} ").toString(), appLog("lrc del ${uid(0)} ").contains(verdict))
    }

    @Test
    fun aCleanDapCopyDropsTheMarkersWithNothingSent() {
        aDapCopyIsJudgedBeforeADelete((1..5).joinToString("\n") { "[00:0$it.00]あめが 見る$it" } + "\n", "lrc del ${uid(0)} skipped, dap copy clean", false)
        assertFalse(marker(0).exists())
    }

    @Test
    fun anAbsentDapCopyDropsTheMarkersWithNothingSent() {
        heldLive(0, "", code = 404, copy = oldSynced, faults = listOf("lyrget-absent"))
        waitFor(15_000) { appLog("lrc del ${uid(0)} ").isNotEmpty() }
        drainLyrics()
        settle()
        assertEquals(0, dels())
        assertEquals(listOf("lrc del ${uid(0)} skipped, dap copy clean"), appLog("lrc del ${uid(0)} "))
        assertFalse(marker(0).exists())
    }

    @Test
    fun aGlyphOnlyDapCopyIsKeptWithNoReplacement() {
        aDapCopyIsJudgedBeforeADelete(glyphSynced, "lrc del ${uid(0)} kept, dap copy glyphs only", false)
        assertTrue(marker(0).exists())
    }

    @Test
    fun aMixedChineseDapCopyIsStillDeleted() {
        aDapCopyIsJudgedBeforeADelete(oldSynced, "lrc del ${uid(0)} verdict gone", true)
        assertFalse(marker(0).exists())
    }

    @Test
    fun aGlyphOnlySyncedCopyIsKeptOverAPlainAnswer() {
        heldLive(0, syntheticPlainBody, copy = glyphSynced)
        waitFor(15_000) { appLog("lrc del ${uid(0)} ").isNotEmpty() }
        settle()
        assertEquals(listOf("lrc del ${uid(0)} kept, dap copy glyphs only"), appLog("lrc del ${uid(0)} "))
        assertEquals(0, dels())
        assertEquals(emptyList<String>(), putLines(0))
        assertTrue(marker(0).exists())
    }

    private fun reads() = logs.count { it.contains("rx LYR_GET") }

    @Test
    fun aBusyDapReadKeepsTheCopyAndIsTriedTwicePerSession() {
        heldLive(2, "", code = 404, copy = oldPlain, faults = listOf("busy=LYR_GET:50"), lib = net.seilent.funecomp.sim.Library(listOf(synth[2])))
        waitFor(15_000) { reads() >= 1 }
        Lyrics.poke()
        waitFor(15_000) { reads() >= 2 }
        settle(5)
        assertEquals(2, reads())
        assertEquals(0, dels())
        assertTrue(marker(2).exists())
    }

    @Test
    fun aDapReadWithNoCardWaitsForTheCard() {
        heldLive(2, "", code = 404, copy = oldPlain, faults = listOf("card-run=2000+0@msg:LYR_GET"))
        waitFor(15_000) { appLog("lrc del ${uid(2)} verdict ").isNotEmpty() }
        drainLyrics()
        settle()
        assertEquals(2, reads())
        assertEquals(1, dels())
        assertFalse(marker(2).exists())
    }

    @Test
    fun anAnswerOverTheSizeLimitCountsAsNoAnswer() {
        val big = (1..500).joinToString("\\n") { "[${"%02d".format(it / 60)}:${"%02d".format(it % 60)}.00]line number $it of a long text" }
        heldLive(0, "{\"syncedLyrics\":\"$big\",\"instrumental\":false}", copy = oldSynced)
        waitFor(15_000) { appLog("lrc del ${uid(0)} ").any { "verdict" in it } }
        drainLyrics()
        settle()
        assertTrue(appLog("lyrics ").any { "bytes over ${Proto.lrcMaxBytes}" in it })
        assertEquals(1, dels())
        assertEquals(emptyList<String>(), putLines(0))
        assertFalse(marker(0).exists())
    }

    private fun twoKeyLib(): net.seilent.funecomp.sim.Library = net.seilent.funecomp.sim.Library(
        listOf(net.seilent.funecomp.sim.Track(1L, "C", listOf("C"), "Al0", "C", "T0", 200_000, "a", "t0.flac"), net.seilent.funecomp.sim.Track(2L, "A / B", listOf("A", "B"), "Al", "A", "Song", 200_000, "a", "s.flac")) +
            List(5) { net.seilent.funecomp.sim.Track(it + 3L, "D$it", listOf("D$it"), "Al$it", "D$it", "U$it", 200_000, "a", "u$it.flac") },
    )

    private fun songKey(artist: String) = java.io.File(app.filesDir, "lyrics").resolve("${keyOf(twoKeyLib().tracks[1], artist)}.ne.bad")

    @Test
    fun aMarkerLeftUnderTheOtherKeyNeverDeletesACleanCopy() {
        java.io.File(app.filesDir, "lyrics").deleteRecursively()
        Lyrics.init(app, net.seilent.funekit.artist.Http { url, _ ->
            if ("artist_name=A%2C%20B" in url) net.seilent.funekit.artist.Response(200, syntheticSyncedBody.toByteArray()) else net.seilent.funekit.artist.Response(404, ByteArray(0))
        })
        Lyrics.set(LyricSources.NETEASE, false)
        Lyrics.set(LyricSources.LRCLIB, true)
        val first = songKey("A / B")
        val second = songKey("A, B")
        mark(first)
        mark(second)
        org.robolectric.shadows.ShadowLog.clear()
        val dir = kotlin.io.path.createTempDirectory("lrc").toFile().also { it.resolve("2.lrc").writeText(oldSynced) }
        live(sim(lrcDir = dir, lib = twoKeyLib()))
        waitFor(15_000) { appLog("lrc put 2 ").any { it.endsWith("-> ok") } }
        drainLyrics()
        settle()
        assertFalse(second.exists())
        assertTrue(first.exists())
        Remote.transport(Enums.TransportCmd.next, null, null, null)
        waitFor { Remote.device.playback.state.library == 2L }
        nextSession { sims.last().current!!.close("drop") }
        waitFor(15_000) { appLog("lrc del 2 ").isNotEmpty() }
        drainLyrics()
        settle()
        assertEquals(0, dels())
        assertEquals(listOf("lrc del 2 skipped, dap copy clean"), appLog("lrc del 2 "))
        assertFalse(first.exists())
    }

    @Test
    fun markersUnderBothKeysOfThePlayingTrackAreDropped() {
        lyricsFrom(syntheticSyncedBody)
        val lib = twoKeyLib()
        val song = lib.tracks[1]
        val keys = listOf(songKey("A / B"), songKey("A, B"))
        keys.forEach { mark(it) }
        org.robolectric.shadows.ShadowLog.clear()
        val dir = kotlin.io.path.createTempDirectory("lrc").toFile().also { it.resolve("2.lrc").writeText(oldSynced) }
        live(sim(lrcDir = dir, lib = net.seilent.funecomp.sim.Library(listOf(song) + lib.tracks.filter { it != song })))
        waitFor(15_000) { appLog("lrc put 2 ").any { it.endsWith("-> ok") } }
        drainLyrics()
        settle()
        assertEquals(1, appLog("lrc put 2 ").size)
        assertTrue(keys.none { it.exists() })
    }

    @Test
    fun aMarkerUnderThePlayingTracksFirstKeyIsFound() {
        lyricsFrom(syntheticSyncedBody)
        val lib = twoKeyLib()
        val song = lib.tracks[1]
        val first = songKey("A / B")
        mark(first)
        org.robolectric.shadows.ShadowLog.clear()
        val dir = kotlin.io.path.createTempDirectory("lrc").toFile().also { it.resolve("2.lrc").writeText(oldSynced) }
        live(sim(lrcDir = dir, lib = net.seilent.funecomp.sim.Library(listOf(song) + lib.tracks.filter { it != song })))
        waitFor(15_000) { appLog("lrc put 2 ").any { it.endsWith("-> ok") } }
        settle()
        assertEquals(1, appLog("lrc put 2 ").size)
        assertFalse(first.exists())
    }

    @Test
    fun aPlainPutRefusedAfterADeleteIsNotSentAgainNextSession() {
        heldLive(2, syntheticPlainBody, faults = listOf("refuse=LRC_PUT"))
        waitFor(15_000) { putLines(2).isNotEmpty() }
        settle()
        assertEquals(1, dels())
        assertTrue(putLines(2).toString(), matches(lines(2, "plain lrclib -> error ${Err.refused}"), putLines(2)))
        nextSession { sims.last().current!!.close("drop") }
        assertEquals(1, putLines(2).size)
        assertEquals(1, dels())
        assertTrue(marker(2).exists())
    }

    @Test
    fun aFailedSourceSendsNothingForAMarkedCopy() {
        heldLive(0, "", code = 500)
        waitFor(15_000) { appLog("lyrics lrclib ").isNotEmpty() }
        settle(5)
        assertEquals(emptyList<String>(), putLines(0))
        assertEquals(0, dels())
        assertTrue(marker(0).exists())
    }

    @Test
    fun aCopyWithoutAMarkerIsLeftAlone() {
        lyricsFrom(syntheticSyncedBody)
        live(sim(lrcDir = copy(2, oldSynced)))
        waitFor(15_000) { stored().size >= 3 }
        settle()
        assertEquals(emptyList<String>(), putLines(2))
        assertEquals(0, dels())
    }

    @Test
    fun everySourceOffSendsNothingForAMarkedCopy() {
        lyricsFrom("", code = 404)
        Lyrics.set(LyricSources.LRCLIB, false)
        mark(2)
        live(sim(lrcDir = copy(2, oldPlain)))
        settle(4)
        assertEquals(0, dels())
        assertEquals(0, puts())
        assertTrue(marker(2).exists())
    }

    @Test
    fun aWantPutDropsAMarker() {
        lyricsFrom(syntheticSyncedBody)
        mark(2)
        live(sim())
        waitFor(15_000) { stored().any { it.startsWith("stored lrc track=${uid(2)} ") } }
        drainLyrics()
        settle()
        assertFalse(marker(2).exists())
        assertEquals(0, dels())
    }

    private val mixedBody = "rule=1\n" + (1..5).joinToString("\n") { "[00:0$it.00]あめが 视る$it" }

    @Test
    fun theSweepMarksARejectedCacheFileOnceAndRunsBeforeTheFirstLyricsRun() {
        Lyrics.reset()
        val dir = java.io.File(app.filesDir, "lyrics").apply { deleteRecursively(); mkdirs() }
        dir.resolve("abc.ne.lrc").writeText(mixedBody)
        app.getSharedPreferences("lyrics", Context.MODE_PRIVATE).edit().remove("nemix").commit()
        val gate = java.util.concurrent.CountDownLatch(1)
        Lyrics.phone { gate.await() }
        org.robolectric.shadows.ShadowLog.clear()
        Lyrics.init(app, net.seilent.funekit.artist.Http { _, _ -> net.seilent.funekit.artist.Response(200, syntheticSyncedBody.toByteArray()) })
        Lyrics.set(LyricSources.NETEASE, false)
        Lyrics.set(LyricSources.LRCLIB, true)
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        Lyrics.poke()
        gate.countDown()
        waitFor(15_000) { appLog("lrc put ").isNotEmpty() }
        val all = org.robolectric.shadows.ShadowLog.getLogsForTag(Remote.TAG).map { it.msg }
        assertTrue(all.indexOf("nemix sweep 1 1") in 0 until all.indexOfFirst { it.startsWith("lrc put ") })
        assertEquals("han", dir.resolve("abc.ne.bad").readText().substringAfter('\n'))
        assertFalse(dir.resolve("abc.ne.lrc").exists())
        assertEquals(net.seilent.funecomp.sources.NeMix.VERSION, app.getSharedPreferences("lyrics", Context.MODE_PRIVATE).getInt("nemix", 0))
        built.destroy(c)
        Lyrics.reset()
        dir.resolve("def.ne.lrc").writeText(mixedBody)
        Lyrics.init(app, net.seilent.funekit.artist.Http { _, _ -> net.seilent.funekit.artist.Response(404, ByteArray(0)) })
        Lyrics.phone {}
        Thread.sleep(300)
        assertTrue(dir.resolve("def.ne.lrc").exists())
        assertEquals(1, appLog("nemix sweep ").size)
    }

    @Test
    fun aSweepFileErrorLeavesTheKeyUnwrittenAndTheOtherFilesSwept() {
        Lyrics.reset()
        val dir = java.io.File(app.filesDir, "lyrics").apply { deleteRecursively(); mkdirs() }
        val locked = dir.resolve("abc.ne.lrc").apply { writeText(mixedBody) }
        dir.resolve("def.ne.lrc").writeText(mixedBody)
        try {
            locked.setReadable(false)
            assumeFalse(locked.canRead())
            app.getSharedPreferences("lyrics", Context.MODE_PRIVATE).edit().remove("nemix").commit()
            org.robolectric.shadows.ShadowLog.clear()
            Lyrics.init(app, net.seilent.funekit.artist.Http { _, _ -> net.seilent.funekit.artist.Response(404, ByteArray(0)) })
            val done = java.util.concurrent.CountDownLatch(1)
            Lyrics.phone { done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertTrue(appLog("nemix sweep abc.ne.lrc: ").isNotEmpty())
            assertEquals(listOf("nemix sweep 2 1 errors 1"), appLog("nemix sweep 2"))
            assertTrue(dir.resolve("def.ne.bad").isFile)
            assertFalse(app.getSharedPreferences("lyrics", Context.MODE_PRIVATE).contains("nemix"))
        } finally {
            locked.setReadable(true)
        }
    }

    @Test
    fun aSimThatRestartsListensBelowTheEphemeralRange() {
        val s = Sim(Options(Board.of("v1"), log = { logs += it }))
        sims += s
        val port = listenBelowEphemeral(s)
        assertTrue("$port", port in ephemeralLow() - 12_000 until ephemeralLow())
        assertTrue(logs.any { it == "sim v1 listening on $port" })
    }

    @Test
    fun aSimRestartedOnItsOldPortWaitsUntilThePortIsFree() {
        val holder = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        val port = holder.localPort
        val s = Sim(Options(Board.of("v1"), log = { logs += it }))
        sims += s
        Thread {
            Thread.sleep(300)
            holder.close()
        }.start()
        listenAgain(s, port)
        assertTrue(logs.any { it == "sim v1 listening on $port" })
    }

    @Test
    fun aRefusedPutIsSentAgainAfterAFirmwareChange() {
        lyricsFrom(syntheticPlainBody)
        val old = Sim(Options(Board.of("v1"), net.seilent.funecomp.sim.Faults(listOf("refuse=LRC_PUT")), log = { logs += it }))
        sims += old
        val port = listenBelowEphemeral(old)
        live("tcp:127.0.0.1:$port")
        val first = allPut()
        nextSession {
            old.stop()
            val updated = Sim(Options(Board.of("v1"), net.seilent.funecomp.sim.Faults(listOf("refuse=LRC_PUT")), log = { logs += it }, version = "sim.v1.next"))
            sims += updated
            listenAgain(updated, port)
        }
        assertEquals("sim.v1.next", Remote.device.hello?.version)
        assertEquals(2 * first, puts())
        Lyrics.set(LyricSources.LRCLIB, false)
    }

    @Test
    fun aFileErrorEndsTheTrackWithoutTrippingTheBreaker() {
        val calls = lyricsFrom(syntheticPlainBody)
        val blocked = java.io.File(app.filesDir, "lyrics")
        blocked.writeText("not a dir")
        live(sim())
        waitFor(30_000) {
            Lyrics.poke()
            Thread.sleep(200)
            calls.toSet().size >= 1 + LyricsPlan.AHEAD
        }
        Thread.sleep(1500)
        assertEquals(calls.toSet().size, calls.size)
        assertEquals(0, logs.count { it.contains("rx LRC_PUT") })
        Lyrics.set(LyricSources.LRCLIB, false)
        blocked.delete()
    }

    @Test
    fun aFirmwareSendResumesAfterDropsWithoutASecondTap() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val image = java.io.File(dir, "image.upt").apply { writeBytes(ByteArray(400_000) { (it * 13 + 5).toByte() }) }
        val card = java.io.File(dir, "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("drop-after-bytes=150000"), updDir = card)))).create().startCommand(0, 1)
        Firmwares.send(image, FwStatementBuilder.forFile("v1", image))
        val done = java.io.File(card, "v1.upt")
        val end = System.currentTimeMillis() + 30_000
        while (!done.exists()) {
            check(System.currentTimeMillis() < end) { "timed out: ${logs.filter { it.startsWith("upd") }} ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(100)
        }
        assertArrayEquals(image.readBytes(), done.readBytes())
        val trace = logs.filter { it.startsWith("upd begin") || it.endsWith("closed drop-after-bytes") }
        val resumed = trace.zipWithNext().filter { (a, _) -> a.endsWith("closed drop-after-bytes") }.map { it.second }
        assertTrue("$trace", resumed.isNotEmpty() && resumed.all { it.startsWith("upd begin") && !it.endsWith("offset=0") })
        waitFor { Firmwares.view.info == "ready on the dap" }
    }

    @Test
    fun aBusyFirmwareBeginPausesThenResumes() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val image = java.io.File(dir, "image.upt").apply { writeBytes(ByteArray(100_000) { (it * 7 + 3).toByte() }) }
        val card = java.io.File(dir, "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("busy=UPD_BEGIN:1"), updDir = card)))).create().startCommand(0, 1)
        Firmwares.send(image, FwStatementBuilder.forFile("v1", image))
        waitFor { Firmwares.view.info == "dap busy" }
        val done = java.io.File(card, "v1.upt")
        val end = System.currentTimeMillis() + 30_000
        while (!done.exists()) {
            check(System.currentTimeMillis() < end) { "timed out: ${logs.filter { it.startsWith("upd") }} ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(100)
        }
        assertArrayEquals(image.readBytes(), done.readBytes())
        waitFor { Firmwares.view.info == "ready on the dap" }
    }

    @Test
    fun aBusyAbortMidSendPausesThenResumesAtTheDeviceOffset() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val image = java.io.File(dir, "image.upt").apply { writeBytes(ByteArray(400_000) { (it * 11 + 1).toByte() }) }
        val card = java.io.File(dir, "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("upd-abort-at=150000"), updDir = card)))).create().startCommand(0, 1)
        Firmwares.send(image, FwStatementBuilder.forFile("v1", image))
        val done = java.io.File(card, "v1.upt")
        val end = System.currentTimeMillis() + 30_000
        while (!done.exists()) {
            check(System.currentTimeMillis() < end) { "timed out: ${logs.filter { it.startsWith("upd") }} ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(100)
        }
        assertArrayEquals(image.readBytes(), done.readBytes())
        val begins = logs.filter { it.startsWith("upd begin") }
        assertTrue("$begins", begins.last().substringAfter("offset=").toLong() >= 150_000)
        waitFor { Firmwares.view.info == "ready on the dap" }
    }

    private val idol = listOf(PhoneLine("Idol", "YOASOBI", "THE BOOK 3", 213_000, 0, true))

    private fun upd(faults: List<String> = emptyList(), phone: List<PhoneLine> = idol, output: Int? = null): Pair<ServiceController<LinkService>, java.io.File> {
        val card = java.io.File(kotlin.io.path.createTempDirectory("upd").toFile(), "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = faults, updDir = card, phone = phone, receiver = phone.isNotEmpty(), output = output)))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.battery != null }
        return c to java.io.File(card, "v1.upt")
    }

    private fun image(n: Int) = ByteArray(n) { (it * 17 + 3).toByte() }

    private fun landed(done: java.io.File, bytes: ByteArray) {
        val end = System.currentTimeMillis() + 30_000
        while (!done.exists()) {
            check(System.currentTimeMillis() < end) { "timed out: ${logs.filter { it.startsWith("upd") }} ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
            Thread.sleep(50)
        }
        assertArrayEquals(bytes, done.readBytes())
        waitFor(10_000) { Firmwares.view.info == "ready on the dap" }
    }

    @Test
    fun aFirmwareSendRunsWhileThePhoneStreams() {
        val (_, done) = upd()
        assertTrue(PushGate.receiver(Remote.device))
        assertEquals(true, Remote.device.playback.state.receiver)
        val bytes = image(300_000)
        Firmwares.send(HeldSource(bytes, Int.MAX_VALUE).source())
        landed(done, bytes)
        assertFalse(logs.any { it.startsWith("upd begin") && !it.endsWith("offset=0") })
    }

    @Test
    fun aCardRunDuringAStreamSendPausesWithCardNotAvailable() {
        val (_, done) = upd(listOf("card-run=3000+1000@upd:150000"))
        val bytes = image(400_000)
        Firmwares.send(HeldSource(bytes, Int.MAX_VALUE).source())
        waitFor(10_000) { Firmwares.view.info == CardView.REFUSED }
        landed(done, bytes)
    }

    @Test
    fun thePageExitMidSendPausesThenResumes() {
        val (_, done) = upd(listOf("phone-exit=4000"))
        val bytes = image(400_000)
        val held = HeldSource(bytes, 150_000)
        Firmwares.send(held.source())
        assertTrue(held.reached.await(10, TimeUnit.SECONDS))
        assertEquals(Enums.Source.phone, Remote.device.playback.state.source)
        waitFor(10_000) { Remote.device.playback.state.source == Enums.Source.local && Remote.device.playback.state.output == Enums.Output.wired }
        held.go.countDown()
        waitFor(10_000) { Firmwares.view.info == "waiting for playback to settle" }
        landed(done, bytes)
        assertTrue(logs.filter { it.startsWith("upd begin") }.last().substringAfter("offset=").toLong() >= 150_000)
    }

    @Test
    fun aFirmwareSendStaysRefusedOnBluetoothHeadphones() {
        upd(phone = emptyList(), output = Enums.Output.btHeadset)
        Firmwares.send(HeldSource(image(1000), Int.MAX_VALUE).source())
        waitFor { Firmwares.view.info == "dap on bluetooth output" }
        assertFalse(Firmwares.sending)
        assertFalse(logs.any { it.startsWith("upd begin") })
    }

    @Test
    fun aRevokedFirmwareSourceFailsAndALaterSendStillRuns() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val image = java.io.File(dir, "image.upt").apply { writeBytes(ByteArray(100_000) { (it * 5 + 9).toByte() }) }
        val card = java.io.File(dir, "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(updDir = card)))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.battery != null }
        Firmwares.send(Firmwares.Source("picked.upt", 1000, null) { throw SecurityException("grant revoked") })
        waitFor { Firmwares.view.info == "send failed" && !Firmwares.sending }
        Firmwares.send(image, FwStatementBuilder.forFile("v1", image))
        val done = java.io.File(card, "v1.upt")
        val end = System.currentTimeMillis() + 30_000
        while (!done.exists()) {
            check(System.currentTimeMillis() < end) { "timed out: ${logs.filter { it.startsWith("upd") }} ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(100)
        }
        assertArrayEquals(image.readBytes(), done.readBytes())
    }

    @Test
    fun aSendRightAfterStopIsNotDroppedByTheOldAttempt() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val first = java.io.File(dir, "first.upt").apply { writeBytes(ByteArray(400_000) { (it * 3 + 1).toByte() }) }
        val second = java.io.File(dir, "second.upt").apply { writeBytes(ByteArray(120_000) { (it * 17 + 4).toByte() }) }
        val card = java.io.File(dir, "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("slow-bps=200000"), updDir = card)))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.battery != null }
        Firmwares.send(first, FwStatementBuilder.forFile("v1", first))
        val end = System.currentTimeMillis() + 30_000
        while (!(Firmwares.sending && logs.any { it.contains("rx UPD_DATA") })) {
            check(System.currentTimeMillis() < end) { "never sending: ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(20)
        }
        Firmwares.stopSend()
        Firmwares.send(second, FwStatementBuilder.forFile("v1", second))
        val done = java.io.File(card, "v1.upt")
        while (!(done.exists() && done.readBytes().contentEquals(second.readBytes()))) {
            check(System.currentTimeMillis() < end) { "second not sent: ${logs.filter { it.startsWith("upd") }} ${Firmwares.view}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(100)
        }
    }

    @Test
    fun aLongBusyHoldKeepsOneRetryChain() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val image = java.io.File(dir, "image.upt").apply { writeBytes(ByteArray(10_000)) }
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("busy=UPD_BEGIN:100000"), updDir = java.io.File(dir, "card"))))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.battery != null }
        Firmwares.send(image, FwStatementBuilder.forFile("v1", image))
        val start = System.currentTimeMillis()
        var pokes = 0
        while (System.currentTimeMillis() - start < 30_000) {
            if (pokes < 5 && System.currentTimeMillis() - start >= (pokes + 1) * 5_000L - 2_500) {
                Firmwares.state()
                pokes++
            }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        val begins = logs.count { it.contains("rx UPD_BEGIN") }
        assertEquals("dap busy", Firmwares.view.info)
        assertTrue("$begins", begins <= 1 + pokes + 30_000 / Firmwares.BUSY_RETRY_MS.toInt() + 1)
    }

    @Test
    fun anUnreadableFirmwareSourceIsNotRetried() {
        val dir = kotlin.io.path.createTempDirectory("upd").toFile()
        val image = java.io.File(dir, "image.upt").apply { writeBytes(ByteArray(1000)) }
        val card = java.io.File(dir, "card")
        shadowOf(app.getSystemService(android.os.BatteryManager::class.java)).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        Firmwares.init(app)
        Firmwares.send(image, FwStatementBuilder.forFile("v1", image))
        image.delete()
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(updDir = card)))).create().startCommand(0, 1)
        waitFor { Firmwares.view.info == "send failed" }
        repeat(4) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(500)
        }
        assertEquals(1, org.robolectric.shadows.ShadowLog.getLogsForTag(Remote.TAG).count { it.msg.startsWith("firmware send: ") })
        assertEquals("send failed", Firmwares.view.info)
    }

    @Test
    fun aCardWriteErrorOnTheFirmwareBeginShowsTheUnitsWordsAndIsNotRetried() {
        val (_, done) = upd(listOf("write-error=UPD_BEGIN"))
        Firmwares.send(HeldSource(image(1000), Int.MAX_VALUE).source())
        waitFor { Firmwares.view.info == "write error" && !Firmwares.sending }
        repeat(4) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(500)
        }
        assertEquals(1, logs.count { it.contains("rx UPD_BEGIN") })
        assertEquals("write error" to "", Firmwares.view.info to Firmwares.view.send)
        assertFalse(done.exists())
    }

    @Test
    fun aCardWriteErrorOnTheFirmwareEndShowsTheUnitsWords() {
        val (_, done) = upd(listOf("write-error=UPD_END"))
        Firmwares.send(HeldSource(image(1000), Int.MAX_VALUE).source())
        waitFor(10_000) { Firmwares.view.info == "write error" && !Firmwares.sending }
        assertEquals("", Firmwares.view.send)
        assertTrue(logs.any { it.endsWith("write error UPD_END -> readOnly") })
        assertFalse(done.exists())
    }

    @Test
    fun aCardWriteErrorMidFirmwareSendShowsTheUnitsWordsAndIsNotRetried() {
        val (_, done) = upd(listOf("upd-abort-at=150000@writeError"))
        Firmwares.send(HeldSource(image(400_000), Int.MAX_VALUE).source())
        waitFor(10_000) { Firmwares.view.info == "write error" && !Firmwares.sending }
        repeat(4) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            Thread.sleep(500)
        }
        assertEquals(1, logs.count { it.contains("rx UPD_BEGIN") })
        assertEquals("write error" to "", Firmwares.view.info to Firmwares.view.send)
        assertFalse(done.exists())
    }

    private fun title(): String? =
        shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(1)?.extras?.getCharSequence("android.title")?.toString()

    @Test
    fun aWholeSourceShufflePlayStartsInsideTheSourceAndIsSentOnce() {
        val kit = KitPlay()
        try {
            val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
            waitFor { Remote.phase == Phase.LIVE && Remote.device.lib.rev != null && Remote.device.playback.state.queueRev != null }
            val rev = Remote.device.playback.state.queueRev!!
            assertNull(kit.shuffle())
            waitFor { Remote.device.playback.state.queueRev != rev }
            assertEquals(1, logs.count { " rx PLAY " in it })
            built.destroy(c)
        } finally {
            kit.close()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theFirstVolumeKeyOnlyShowsTheOverlay() {
        val spec = sim()
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, spec).commit()
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(spec))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.hello != null }
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java))).create().start().resume().visible()
        val main = a.get()
        fun volumes() = logs.count { " rx VOLUME " in it }
        fun key(repeat: Int = 0) = main.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_UP, repeat))
        fun shown() = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        fun quiet() {
            Thread.sleep(300)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(OVERLAY_SPAN + 100))
        }
        fun closed() {
            main.shell.nav.pages.close()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(OVERLAY_SPAN + 500))
            assertFalse("the plate is closed", main.shell.plate())
        }
        waitFor { !main.shell.gated }
        shown()
        assertNull("premise: no ask sheet is up", main.shell.nav.pages.overlay)
        assertTrue(key())
        shown()
        assertTrue(main.shell.plate())
        Thread.sleep(1000)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, volumes())
        closed()
        assertTrue(key())
        shown()
        key()
        waitFor { volumes() == 1 }
        quiet()
        assertEquals(1, volumes())
        closed()
        key()
        quiet()
        assertEquals(1, volumes())
        closed()
        key(repeat = 1)
        shown()
        assertTrue("a repeat with no plate up opens it", main.shell.plate())
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, volumes())
        key(repeat = 1)
        waitFor { volumes() == 2 }
    }

    private fun running(): ActivityController<Main> {
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, "tcp:127.0.0.1:1").commit()
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create().start().resume().visible()
        a.get().shell.gated = false
        a.get().shell.nav.reset(listOf(Page.Home, Page.Settings, Page.Eq(HEADPHONES_PIVOT)))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        return a
    }

    private fun reopen(a: ActivityController<Main>, intent: Intent) {
        a.pause().stop()
        a.newIntent(intent)
        a.restart().resume()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
    }

    private fun liveMain(rest: List<Page>? = listOf(Page.Home, Page.Settings)): ActivityController<Main> {
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
        val spec = sim()
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, spec).commit()
        live(spec)
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create().start().resume().visible()
        waitFor { !a.get().shell.gated && npHasTrack(a.get().shell.music.np) }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(OPEN_MS))
        assertEquals("premise: the cold start opens the kit now playing at the gate", KIT_NP, a.get().shell.nav.stack.toList())
        if (rest != null) {
            a.get().shell.nav.reset(rest)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(OPEN_MS))
            assertEquals("premise: the running app rests on its page", rest, a.get().shell.nav.stack.toList())
        }
        return a
    }

    private fun turnsDuring(a: ActivityController<Main>, act: () -> Unit): List<Turn<Screen>> {
        val nav = a.get().shell.nav
        val seen = java.util.concurrent.CopyOnWriteArrayList<Turn<Screen>>()
        val h = Snapshot.registerApplyObserver { _, _ -> nav.pages.turn?.let { if (seen.lastOrNull() !== it) seen += it } }
        try {
            act()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(OPEN_MS))
        } finally {
            h.dispose()
        }
        return seen
    }

    @Test
    fun aNotificationTapWhileRunningOpensTheKitNowPlayingByT7AndClosesTheSheet() {
        val a = liveMain()
        var dismissed = 0
        a.get().shell.sheet.open("background", listOf("allow", "not now"), onDismiss = { dismissed++ }) {}
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        assertTrue("premise: a sheet is up", a.get().shell.sheet.shown)
        val turn = turnsDuring(a) { reopen(a, Intent(app, Main::class.java).setAction(Main.ACTION_OPEN)) }.firstOrNull()
        assertEquals("the tap opens now playing by T7", MoveKind.T7, turn?.kind)
        assertNull("from Home", turn?.from)
        assertTrue("onto the kit now playing", a.get().shell.kitNp(turn?.to))
        assertEquals(KIT_NP, a.get().shell.nav.stack.toList())
        assertFalse(a.get().shell.sheet.shown)
        assertEquals(0, dismissed)
    }

    @Test
    fun anOpenWhileTheKitNowPlayingIsUpKeepsItWithNoTurn() {
        val a = liveMain(rest = null)
        val np = a.get().shell.nav.pages.top
        val turns = turnsDuring(a) { reopen(a, Intent(app, Main::class.java).setAction(Main.ACTION_OPEN)) }
        assertTrue("the open turns nothing: $turns", turns.isEmpty())
        assertEquals(KIT_NP, a.get().shell.nav.stack.toList())
        assertSame("the same kit now playing stays", np, a.get().shell.nav.pages.top)
        assertFalse("no open is left due", a.get().shell.npDue)
    }

    private fun stopped(a: ActivityController<Main>) {
        built.service(Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP))).create().startCommand(0, 1)
        assertEquals("premise: no link runs", Phase.NONE, Remote.phase)
        val shadow = shadowOf(app)
        while (shadow.nextStartedService != null) Unit
        assertFalse("premise: the stop leaves no open due", a.get().shell.npDue)
    }

    private fun restarted(a: ActivityController<Main>) {
        a.pause().stop()
        a.newIntent(Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))
        a.restart().resume()
        val start = checkNotNull(shadowOf(app).nextStartedService) { "premise: the launcher open restarts the link" }
        built.service(Robolectric.buildService(LinkService::class.java, start)).create().startCommand(0, 1)
    }

    @Test
    fun aLauncherOpenAfterANotificationStopWithNoLinkSetDropsTheOpen() {
        val a = running()
        stopped(a)
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().remove(Main.EXTRA_LINK).commit()
        reopen(a, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))
        assertNull("premise: with no link set nothing starts", shadowOf(app).nextStartedService)
        assertEquals(listOf(Page.Home), a.get().shell.nav.stack.toList())
        assertFalse("with no link set and no STATE the open is dropped, not left waiting", a.get().shell.npDue)
    }

    @Test
    fun aLauncherOpenAfterANotificationStopWaitsThroughConnecting() {
        val a = running()
        stopped(a)
        restarted(a)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        assertTrue("premise: the restarted link is trying: ${Remote.phase}", (Remote.phase == Phase.CONNECTING) || (Remote.phase == Phase.DOWN))
        assertEquals(listOf(Page.Home), a.get().shell.nav.stack.toList())
        assertTrue("a link that is trying keeps the open waiting for its first STATE", a.get().shell.npDue)
    }

    @Test
    fun aLauncherOpenThatRestartsTheLinkAfterANotificationStopOpensTheKitNowPlayingByT7() {
        val a = liveMain()
        stopped(a)
        var at: Phase? = null
        val h = Snapshot.registerApplyObserver { _, _ -> if ((at == null) && (a.get().shell.nav.pages.turn != null)) at = Remote.phase }
        val turn = try {
            turnsDuring(a) {
                restarted(a)
                waitFor { (Remote.phase == Phase.LIVE) && npHasTrack(a.get().shell.music.np) }
            }.firstOrNull()
        } finally {
            h.dispose()
        }
        assertEquals("the open waits for the restarted session's first STATE, not the last session's track", Phase.LIVE, at)
        assertEquals("the restarted link's first track opens now playing by T7", MoveKind.T7, turn?.kind)
        assertTrue("onto the kit now playing", a.get().shell.kitNp(turn?.to))
        assertEquals(KIT_NP, a.get().shell.nav.stack.toList())
    }

    private fun playingKit(): Player {
        val p = Links.music.player
        Remote.transport(Enums.TransportCmd.play)
        waitFor { p.state.value.playing && p.state.value.anchor.running }
        assertTrue("premise: the kit player holds the session's track", (p.state.value.track != null))
        return p
    }

    private fun cleared(p: Player) {
        val s = checkNotNull(runBlocking { withTimeoutOrNull(EVENT_MS) { p.state.first { it.track == null } } }) { "the kit player's track clears" }
        assertFalse("and its playing", s.playing)
        assertEquals("and its position", Anchor.NONE, s.anchor)
        assertEquals("and its queue view", -1 to 0, s.index to s.queueSize)
    }

    @Test
    fun aLauncherOpenAfterANotificationStopWithTheDapAwayShowsNoOldTrackOrRunningPosition() {
        val a = liveMain()
        val p = playingKit()
        stopped(a)
        sims.last().stop()
        restarted(a)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        assertTrue("premise: the DAP is away: ${Remote.phase}", (Remote.phase != Phase.LIVE))
        cleared(p)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        assertNull("the kit now playing shows no old track", a.get().shell.music.np.shown.track)
        assertEquals("the open waits on Home for the DAP", listOf(Page.Home), a.get().shell.nav.stack.toList())
    }

    @Test
    fun aNotificationStopWhileTheLinkIsDownClearsTheTrackTheDropKept() {
        val a = liveMain()
        val p = playingKit()
        val track = p.state.value.track
        sims.last().stop()
        waitFor { Remote.phase != Phase.LIVE }
        assertEquals("premise: the drop keeps the kit player's track", track, p.state.value.track)
        stopped(a)
        cleared(p)
    }

    @Test
    fun aSwitchToAnotherDapShowsNoTrackOfTheFirstBeforeTheSecondsState() {
        val a = liveMain()
        val p = playingKit()
        val spec = sim(faults = listOf("stall-ms=60000"))
        built.service(Robolectric.buildService(LinkService::class.java, startIntent(spec))).create().startCommand(0, 1)
        assertTrue("premise: the second DAP holds its HELLO, so no STATE of it comes: ${Remote.phase}", (Remote.phase != Phase.LIVE))
        cleared(p)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(STACK_FRAMES_MS))
        assertNull("the kit now playing shows no track of the first DAP", a.get().shell.music.np.shown.track)
    }

    @Test
    fun aLauncherOpenWhileRunningOpensTheKitNowPlaying() {
        val a = liveMain()
        val turn = turnsDuring(a) { reopen(a, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN)) }.firstOrNull()
        assertEquals(MoveKind.T7, turn?.kind)
        assertEquals(KIT_NP, a.get().shell.nav.stack.toList())
    }

    @Test
    fun aReturnFromHistoryKeepsThePage() {
        val a = running()
        reopen(a, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertEquals(listOf(Page.Home, Page.Settings, Page.Eq(HEADPHONES_PIVOT)), a.get().shell.nav.stack.toList())
    }

    @Test
    fun anOpenWhileGatedLeavesTheGateToReset() {
        val a = running()
        a.get().shell.gated = true
        a.get().shell.nav.reset(listOf(Page.Connection))
        reopen(a, Intent(app, Main::class.java).setAction(Main.ACTION_OPEN))
        assertEquals(listOf(Page.Connection), a.get().shell.nav.stack.toList())
    }

    @Test
    fun aDebugPageIntentKeepsItsPage() {
        val a = running()
        reopen(a, Intent(app, Main::class.java).setAction(Main.ACTION_OPEN).putExtra(Main.EXTRA_PAGE, "settings"))
        assertEquals(listOf(Page.Home, Page.Settings), a.get().shell.nav.stack.toList())
    }

    @Test
    fun aStartedLinkIsWantedUntilStop() {
        val prefs = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1)
        assertTrue(prefs.getBoolean(Main.WANTED, false))
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP)).startCommand(0, 2)
        assertFalse(prefs.contains(Main.WANTED))
    }

    @Test
    fun anUnusableSpecLeavesNothingWanted() {
        val prefs = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(Main.WANTED, true).commit()
        built.service(Robolectric.buildService(LinkService::class.java, startIntent("bogus:1"))).create().startCommand(0, 1)
        assertFalse(prefs.contains(Main.WANTED))
    }

    @Test
    fun aDestroyWithoutStopKeepsWanted() {
        val prefs = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
        built.destroy(built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim()))).create().startCommand(0, 1))
        assertTrue(prefs.getBoolean(Main.WANTED, false))
    }

    @Test
    fun aServiceStartedWithoutMainReadsTheLyricsPref() {
        Lyrics.reset()
        app.getSharedPreferences("lyrics", Context.MODE_PRIVATE).edit().putBoolean("netease", false).commit()
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("stall-ms=60000"))).putExtra(LinkService.EXTRA_UPDATED, true))).create().startCommand(0, 1)
        assertEquals(LyricSources(lrclib = true, netease = false), Lyrics.sources)
        Lyrics.set(LyricSources.LRCLIB, false)
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP)).startCommand(0, 2)
    }

    @Test
    fun anAskWrittenAfterCreateIsShownAtLiveAndOnStoresIt() {
        val prefs = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
        val spec = sim()
        prefs.edit().putString(Main.EXTRA_LINK, spec).commit()
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(spec))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create()
        prefs.edit().putBoolean(Main.RECONNECT_ASK, true).commit()
        a.start().resume().visible()
        waitFor { a.get().shell.sheet.shown }
        assertEquals("reconnect after update", a.get().shell.sheet.title)
        a.get().shell.sheet.accept(0)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(prefs.getBoolean(Main.RECONNECT, false))
        assertFalse(prefs.contains(Main.RECONNECT_ASK))
        a.pause().stop().destroy()
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP)).startCommand(0, 2)
    }

    @Test
    fun aBackgroundAnswerIsStoredOnThisPhoneOnly() {
        val prefs = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
        val spec = sim()
        prefs.edit().putString(Main.EXTRA_LINK, spec).commit()
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(spec))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create()
        a.start().resume().visible()
        waitFor { a.get().shell.sheet.shown }
        assertEquals("background", a.get().shell.sheet.title)
        a.get().shell.sheet.accept(1)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).getBoolean("batteryAsked", false))
        assertFalse(prefs.contains("batteryAsked"))
        a.pause().stop().destroy()
        c.withIntent(Intent(app, LinkService::class.java).setAction(LinkService.ACTION_STOP)).startCommand(0, 2)
    }

    @Test
    fun startGate() {
        assertTrue(Main.opens(Intent(Intent.ACTION_MAIN), debuggable = false))
        assertTrue(Main.opens(Intent(Main.ACTION_OPEN), debuggable = false))
        assertTrue(Main.opens(Intent().putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:1"), debuggable = true))
        assertFalse(Main.opens(Intent().putExtra(Main.EXTRA_LINK, "tcp:127.0.0.1:1"), debuggable = false))
        assertFalse(Main.opens(Intent(), debuggable = true))
        assertFalse(Main.opens(Intent(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY), debuggable = true))
        assertFalse(Main.opens(null, debuggable = true))
    }

    @Test
    fun aLauncherOpenStartsTheLinkAndAReturnDoesNot() {
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, "tcp:127.0.0.1:1").commit()
        val shadow = shadowOf(app)
        while (shadow.nextStartedService != null) Unit
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create().start().resume()
        assertEquals(LinkService::class.java.name, shadow.nextStartedService?.component?.className)
        a.pause().stop()
        assertNull(shadow.nextStartedService)
        a.restart().resume()
        assertNull(shadow.nextStartedService)
        a.pause().stop()
        a.newIntent(Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))
        a.restart().resume()
        assertEquals(LinkService::class.java.name, shadow.nextStartedService?.component?.className)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aHeartTapToastsFromTheStateAfterTheReplyAndKeepsTheThumbs() {
        val dir = kotlin.io.path.createTempDirectory("art").toFile()
        val lib = net.seilent.funecomp.sim.Library.synthetic()
        val jpeg = java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (t in lib.tracks) javax.imageio.ImageIO.write(jpeg, "jpg", java.io.File(dir, "${lib.albumKey(t.id)}.jpg"))
        val s = Sim(Options(Board.of("v1"), net.seilent.funecomp.sim.Faults(listOf("stale-state")), artDir = dir, log = { logs += it }), lib)
        sims += s
        built.service(Robolectric.buildService(LinkService::class.java, startIntent("tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        val st = Remote.device.playback.state
        Remote.wantArt(Thumbs.NOW_PLAYING, st.track!!, Thumbs.SMALL, st.album)
        waitFor { Remote.art(st.track!!, Thumbs.SMALL) != null }
        val toasts = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        val rev = Remote.device.lib.rev
        Remote.favorite(st) { line, title -> toasts += line to title }
        waitFor { toasts.isNotEmpty() && Remote.device.lib.rev != rev }
        assertEquals(listOf(Heart.ADDED to st.title), toasts)
        assertEquals(true, Remote.device.playback.state.favorite)
        assertEquals(1, logs.count { it.contains("rx ACTION") })
        val gets = logs.count { it.contains("rx ART_GET") }
        Remote.wantArt(Thumbs.MEDIA, st.track!!, Thumbs.SMALL, st.album)
        waitFor { Remote.mediaArt(st.track!!, Thumbs.SMALL) != null }
        assertEquals(gets, logs.count { it.contains("rx ART_GET") })
    }

    @Test
    fun aHeartTapSendsNothingWithoutTheSnapRev() {
        val s = Sim(Options(Board.of("v1"), minor = 2, log = { logs += it }))
        sims += s
        built.service(Robolectric.buildService(LinkService::class.java, startIntent("tcp:127.0.0.1:${s.listen(0)}"))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        Remote.favorite(Remote.device.playback.state) { _, _ -> }
        Thread.sleep(300)
        assertEquals(0, logs.count { it.contains("rx ACTION") })
    }

    @Test
    fun anActionAnswersDoneOnce() {
        val c = built.service(Robolectric.buildService(LinkService::class.java, startIntent(sim(faults = listOf("refuse=ACTION"))))).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE && Remote.device.playback.state.track != null }
        val calls = java.util.concurrent.CopyOnWriteArrayList<Pair<Int?, String?>>()
        Remote.action(Enums.ActionCmd.favorite, Remote.device.playback.state.track) { code, text -> calls += code to text }
        waitFor { calls.isNotEmpty() }
        Thread.sleep(300)
        assertEquals(listOf(Err.refused to "refused"), calls)
        built.destroy(c)
        Remote.stop()
        val closed = ArrayList<Pair<Int?, String?>>()
        Remote.action(Enums.ActionCmd.favorite, 1) { code, text -> closed += code to text }
        assertEquals(listOf(-1 to null), closed)
    }
}
