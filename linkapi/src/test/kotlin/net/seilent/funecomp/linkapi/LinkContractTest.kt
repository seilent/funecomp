package net.seilent.funecomp.linkapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Playlist
import net.seilent.funecomp.sim.Sim
import net.seilent.funekit.api.Card
import net.seilent.funekit.api.Caps
import net.seilent.funekit.api.Edge
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.SeamContract
import net.seilent.funekit.api.Subject
import net.seilent.funekit.api.Wait
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class LinkContractTest : SeamContract() {
    @get:Rule
    val tmp = TemporaryFolder()

    override fun TestScope.open(edge: Edge): Subject {
        val clock = { testScheduler.currentTime }
        val lib = when (edge) {
            Edge.Main -> main()
            Edge.Empty -> Library(emptyList())
            Edge.Huge -> Library.huge()
            Edge.Unavailable -> throw UnsupportedOperationException("the link has no roots")
        }
        val faults = Faults(listOf("bind-window", "scan-ticks=$SCAN_TICKS", "busy=LIB_GET:0"))
        val sim = Sim(Options(Board.of("v1"), faults, deviceClock = clock, lrcDir = if (edge == Edge.Main) lrc(lib) else null, rescanLib = if (edge == Edge.Empty) Library.main() else null), lib)
        val timers = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "simport-after").apply { isDaemon = true } }
        val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }
        val port = SimPort(sim, clock, { ms, block -> timers.schedule(Runnable { block() }, ms, TimeUnit.MILLISECONDS) })
        val core = LinkCore(port, inbox)
        val player = LinkPlayer(core)
        val library = LinkLibrary(core)
        val quickplay = LinkQuickplay(core)
        val favorites = LinkFavorites(core, MutableStateFlow(true))
        val playlists = LinkPlaylists(core)
        val fetch = MutableStateFlow(true)
        val lyrics = LinkLyrics(core, fetch, MutableStateFlow(true)) { fetch.value = it }
        backgroundScope.coroutineContext.job.invokeOnCompletion {
            port.stop()
            timers.shutdownNow()
            inbox.shutdownNow()
        }
        port.start()
        runBlocking {
            withTimeout(WAIT_MS) {
                player.state.first { it.queueRevision != 0L }
                if (edge == Edge.Main) {
                    quickplay.pin(Kind.Album, sim.device.lib.tracks.first { it.album == "Zenith" }.id)
                    quickplay.pin(Kind.Artist, core.ids.of(Kind.Artist, "Mara"))
                    quickplay.pin(Kind.Song, sim.device.lib.tracks.first { it.title == "Ocean" }.id)
                }
            }
        }
        return Subject(
            player = player,
            library = library,
            quickplay = quickplay,
            favorites = favorites,
            playlists = playlists,
            lyrics = lyrics,
            leaseMs = 0,
            elapsedNanos = { testScheduler.currentTime * NANOS },
            built = { port.rows.get() },
            loads = { port.loads.get() },
            imageSide = { throw UnsupportedOperationException("the link offers no art refs") },
            wait = REAL,
            caps = Caps(lease = false, scanProgress = false, scanFailed = false, rowFields = false, trackGenre = false, artRefs = false, fetchDefault = true, firstIndex = true),
            change = { sim.change() },
            dropSome = { folder -> sim.dropSome(checkNotNull(core.ids.key(Kind.Folder, folder))) },
            busy = { faults.busy.getValue(Msg.LIB_GET).set(BUSY_ANSWERS) },
            card = { c ->
                sim.card(
                    when (c) {
                        Card.Present -> Enums.Card.ready
                        Card.Out -> Enums.Card.out
                        Card.Error -> Enums.Card.error
                        Card.Held -> Enums.Card.busy
                    },
                )
            },
        )
    }

    private fun lrc(lib: Library): File = tmp.newFolder().also { File(it, "${java.lang.Long.toUnsignedString(lib.tracks[1].id)}.lrc").writeText(LRC) }

    private fun main(): Library {
        val m = Library.main()
        val lists = m.playlists.map { if (it.name == HELD) Playlist(it.name, it.source.removeSuffix("8"), it.tracks) else it }
        return Library(m.tracks, playlists = lists).also { l -> l.favor(m.tracks.filter { it.title in FAVORED }.map { it.id }) }
    }

    private companion object {
        const val WAIT_MS = 20_000L
        const val NANOS = 1_000_000L
        const val SCAN_TICKS = 4
        const val BUSY_ANSWERS = 2
        const val HELD = "お気に入り"
        const val LRC = "[00:01.00]a0\n[00:03.00]a1\n"
        val FAVORED = setOf("Wave", "Yew")
        val REAL = object : Wait {
            override suspend fun <T> within(block: suspend () -> T): T = withContext(Dispatchers.Default) { withTimeout(WAIT_MS) { block() } }
        }
    }
}
