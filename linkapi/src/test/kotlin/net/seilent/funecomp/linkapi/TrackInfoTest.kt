package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.seilent.funecomp.proto.TrackInfoReply
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.TrackInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class TrackInfoTest {
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }
    private var held: SimPort? = null

    @After
    fun tearDown() {
        held?.stop()
        inbox.shutdownNow()
    }

    @Test
    fun theSimsTrackInfoHasItsPathOnceAndTheOtherLinesInOrder() {
        val lib = Library.main()
        val sim = Sim(Options(Board.of("v1"), Faults(emptyList())), lib)
        val port = SimPort(sim, { System.nanoTime() / 1_000_000 }, { _, _ -> }).also { held = it }
        val core = LinkCore(port, inbox)
        val library = LinkLibrary(core)
        port.start()
        val t = lib.tracks.first { it.album.isNotEmpty() && it.genre.isNotEmpty() && it.service == null }
        val (info, ids) = runBlocking {
            withTimeout(WAIT_MS) {
                library.generation.first { it != 0L }
                library.view().let { v -> v.trackInfo(t.id) to v.trackIds(t.id) }
            }
        }
        val parts = t.folder.split('/')
        assertEquals((parts + t.file).joinToString("/"), info?.path)
        assertEquals(listOf(t.album, t.genre, "%d:%02d".format(t.durationMs / 60_000, t.durationMs / 1000 % 60)), info?.lines)
        assertEquals(parts.indices.map { core.ids.of(Kind.Folder, parts.take(it + 1).joinToString("/")) }, ids?.folders)
    }

    private fun TestScope.answered(lines: List<String>, pathRow: Long?): TrackInfo? {
        val r = Rig()
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        val info = async { r.library.view().trackInfo(10) }
        runCurrent()
        r.port.one(Msg.TRACK_INFO).ok(TrackInfoReply(lines, pathRow, 3).encode())
        runCurrent()
        return info.getCompleted()
    }

    @Test
    fun aPathRowMidListLeavesTheLinesAroundItInOrder() = runTest {
        assertEquals(TrackInfo("Music/A/one.flac", listOf("Album", "FLAC")), answered(listOf("Album", "Music / A / one.flac", "FLAC"), 1))
    }

    @Test
    fun noPathRowGivesNoPathAndEveryLine() = runTest {
        assertEquals(TrackInfo("", listOf("Album", "FLAC")), answered(listOf("Album", "FLAC"), null))
        assertEquals(TrackInfo("", listOf("Album", "FLAC")), answered(listOf("Album", "FLAC"), NO_ROW))
        assertEquals(TrackInfo("", listOf("Album", "FLAC")), answered(listOf("Album", "FLAC"), 2))
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val NO_ROW = 0xFFFFFFFFL
    }
}
