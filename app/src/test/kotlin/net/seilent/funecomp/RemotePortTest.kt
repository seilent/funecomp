package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import net.seilent.funecomp.linkapi.LinkCore
import net.seilent.funecomp.linkapi.LinkLibrary
import net.seilent.funecomp.linkapi.LinkPlayer
import net.seilent.funecomp.linkapi.LinkPlaylists
import net.seilent.funecomp.linkapi.LinkPort
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.ui.Phase
import net.seilent.funekit.api.Card
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.NoCard
import net.seilent.funekit.api.TrackSet
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RemotePortTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sims = ArrayList<Sim>()
    private var service: ServiceController<LinkService>? = null
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }

    @Before
    fun setUp() {
        scrobblesOff(app)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
        Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
    }

    @After
    fun tearDown() {
        service?.destroy()
        Remote.stop()
        sims.forEach { it.stop() }
        Remote.listen(NONE)
        Remote.listen(Links.core)
        Remote.refusals(null)
        inbox.shutdownNow()
        scrobblesReset()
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

    private fun live(vararg faults: String) {
        val s = Sim(Options(Board.of("v1"), Faults(faults.toList())))
        sims += s
        val spec = "tcp:127.0.0.1:${s.listen(0)}"
        app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().putString(Main.EXTRA_LINK, spec).commit()
        service = Robolectric.buildService(LinkService::class.java, Intent(app, LinkService::class.java).putExtra(Main.EXTRA_LINK, spec)).create().startCommand(0, 1)
        waitFor { Remote.phase == Phase.LIVE }
    }

    @Test
    fun aPageAPlayAQueueEditAndAListEditGoThroughRemote() {
        val core = LinkCore(Remote, inbox)
        val library = LinkLibrary(core)
        val player = LinkPlayer(core)
        val playlists = LinkPlaylists(core)
        live()
        waitFor { Remote.up.value != 0L && player.state.value.queueRevision != 0L }
        runBlocking {
            withTimeout(WAIT_MS) {
                val ids = library.view().page(Listing.Songs, 0, 5).rows.map { it.id }
                assertEquals(5, ids.size)
                player.play(ids, 1, 0)
                waitFor { player.state.value.track == ids[1] && player.state.value.index == 1 }
                player.move(0, 4, player.state.value.queueRevision)
                assertEquals(ids.drop(1) + ids[0], library.view().page(Listing.Queue, 0, 10).rows.map { it.id })
                val made = playlists.create(TrackSet.Ids(ids.take(2)))
                assertEquals(ids.take(2), library.view().page(Listing.PlaylistTracks(checkNotNull(made)), 0, 10).rows.map { it.id })
            }
        }
        assertTrue(Remote.store?.startsWith("tcp:") == true)
    }

    @Test
    fun aStoppedLinkClosesThePortSessionAndTheNextOneServes() {
        val library = LinkLibrary(LinkCore(Remote, inbox))
        live()
        waitFor { Remote.up.value != 0L }
        val serial = Remote.up.value
        service?.destroy()
        service = null
        Remote.stop()
        assertEquals(0L, Remote.up.value)
        live()
        waitFor { Remote.up.value > serial }
        val total = runBlocking { withTimeout(WAIT_MS) { library.view().page(Listing.Songs, 0, 0).total } }
        assertTrue(total > 0)
    }

    @Test
    fun aCoreMadeAfterTheHelloHearsItAndServes() {
        live()
        waitFor { Remote.up.value != 0L }
        val library = LinkLibrary(LinkCore(Remote, inbox))
        waitFor { library.generation.value != 0L }
        val total = runBlocking { withTimeout(WAIT_MS) { library.view().page(Listing.Songs, 0, 0).total } }
        assertTrue(total > 0)
    }

    @Test
    fun aRefusedEditShowsTheRefusalToast() {
        val core = LinkCore(Remote, inbox)
        val playlists = LinkPlaylists(core)
        val library = LinkLibrary(core)
        val toasts = ArrayList<String>()
        Remote.refusals({ line, _ -> toasts += line })
        val hold = CountDownLatch(1)
        inbox.execute { hold.await() }
        live("card-seq=busy:60000,ready")
        val e = runBlocking {
            val edit = async(Dispatchers.Default) { runCatching { playlists.create(TrackSet.Ids(listOf(1L))) }.exceptionOrNull() }
            withTimeoutOrNull(HELD_MS) { edit.join() }
            assertFalse("an edit made on LIVE waits for the hello the core has queued", edit.isCompleted)
            hold.countDown()
            withTimeout(WAIT_MS) { edit.await() }
        }
        assertTrue("$e", e is NoCard)
        waitFor { library.state.value.card == Card.Held }
        waitFor { toasts.isNotEmpty() }
        assertEquals(listOf(CardView.REFUSED), toasts)
    }

    @Test
    fun thePortHearsTheHelloBeforeLive() {
        val phases = CopyOnWriteArrayList<Phase>()
        Remote.listen(object : LinkPort.Listener {
            override fun onHello(serial: Long, hello: HelloReply) {
                phases += Remote.phase
            }

            override fun onPush(serial: Long, type: Int, body: Node) {}

            override fun onClosed(serial: Long) {}
        })
        live()
        assertEquals(1, phases.size)
        assertTrue("${phases.single()}", phases.single() != Phase.LIVE)
    }

    @Test
    fun anEditWithNoSessionThrowsDisconnected() {
        val playlists = LinkPlaylists(LinkCore(Remote, inbox))
        val e = runBlocking { withTimeout(WAIT_MS) { runCatching { playlists.create(TrackSet.Ids(listOf(1L))) }.exceptionOrNull() } }
        assertTrue("$e", e is Disconnected)
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val HELD_MS = 200L
        val NONE = object : LinkPort.Listener {
            override fun onHello(serial: Long, hello: HelloReply) {}

            override fun onPush(serial: Long, type: Int, body: Node) {}

            override fun onClosed(serial: Long) {}
        }
    }
}
