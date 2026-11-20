package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.TrackInfoReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.core.Section
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibViewSimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }
    }

    private var t = 1000L
    private val lib = Library.main()

    private fun device(vararg faults: String, l: Library = Library.main()) = Device(Options(Board.of("v1"), Faults(faults.toList())), l) { t }

    private fun link(d: Device, features: Long = Groups.all) = Sink().also { d.linked(it, features, "phone") }

    private fun req(d: Device, type: Int, payload: ByteArray, out: Out) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun fail(a: Answer) = (a as Answer.Fail).let { it.code to it.text }

    private fun read(d: Device, out: Sink, view: Int, parent: String = "", offset: Long = 0): Pair<Answer, List<Lib>> {
        out.frames.clear()
        val a = req(d, Msg.LIB_GET, Req.libGet(view, parent, offset, 100, d.lib.rev), out)
        return a to out.frames.filter { it.first == Msg.LIB }.map { Lib.from(Node.decode("LIB", it.second)) }
    }

    private fun rows(d: Device, out: Sink, view: Int, parent: String = ""): List<LibRow> =
        read(d, out, view, parent).also { assertTrue(it.first is Answer.Ok) }.second.flatMap { it.rows }

    private fun without(vararg groups: String) = Groups.all and Groups.mask(*groups).inv()

    @Test
    fun aSearchAnswersBusyFirstThenEachKindInTheLibraryOrder() {
        val d = device()
        val out = link(d)
        assertEquals(Err.busy to "busy", fail(read(d, out, Enums.View.searchSongs, "night").first))
        assertEquals(listOf("Lantern", "Lull", "Night Bus", "North"), rows(d, out, Enums.View.searchSongs, "night").map { it.name })
        assertEquals(listOf("Nightjar"), rows(d, out, Enums.View.searchArtists, "night").map { it.name })
        assertEquals(listOf("Late Night Radio", "Neon Coast"), rows(d, out, Enums.View.searchAlbums, "night").map { it.name })
        assertEquals(Err.busy to "busy", fail(read(d, out, Enums.View.searchArtists, "night bus").first))
        assertEquals(listOf("Night Bus"), rows(d, out, Enums.View.searchSongs, "night bus").map { it.name })
        assertTrue(req(d, Msg.PLAY, Req.play(Enums.View.searchSongs, "night", d.lib.rev, 2), out) is Answer.Ok)
        assertEquals("Night Bus", State.from(Node.decode("STATE", d.state(out = out))).title)
    }

    @Test
    fun aSearchKeepsTheFourNewestQueries() {
        val d = device()
        val out = link(d)
        for (q in listOf("night", "amber", "blue", "rain", "zero")) {
            assertEquals(q, Err.busy, fail(read(d, out, Enums.View.searchSongs, q).first).first)
            assertTrue(q, read(d, out, Enums.View.searchSongs, q).first is Answer.Ok)
        }
        assertTrue(read(d, out, Enums.View.searchSongs, "amber").first is Answer.Ok)
        assertEquals(Err.busy, fail(read(d, out, Enums.View.searchSongs, "night").first).first)
    }

    @Test
    fun aQueryOverTheByteCapIsBadValueAndADeviceWithoutBit20ServesNoSearch() {
        val d = device()
        assertEquals(Err.badValue, fail(read(d, link(d), Enums.View.searchSongs, "a".repeat(257)).first).first)
        val off = device("features=${without("search")}")
        assertEquals(Err.badValue to "bad view", fail(read(off, link(off), Enums.View.searchSongs, "night").first))
    }

    @Test
    fun artistSongsListTheArtistsTracksForABit47Peer() {
        val d = device()
        val out = link(d)
        assertEquals(listOf("Amber", "Anchor Field", "Arbor Rain", "Autumn Wind"), rows(d, out, Enums.View.artistSongs, "Ash Lane").map { it.name })
        assertEquals(Err.badValue to "bad value", fail(read(d, out, Enums.View.artistSongs, "").first))
        assertEquals(Err.staleRev to "stale rev", fail(read(d, out, Enums.View.artistSongs, "Nobody").first))
        assertEquals(Err.badValue to "bad view", fail(read(d, link(d, without("artistSongs")), Enums.View.artistSongs, "Ash Lane").first))
    }

    @Test
    fun trackRowsCarryTheirAlbumForABit47PeerButNotOnTheAlbumsOwnRows() {
        val d = device()
        val out = link(d)
        val amber = lib.tracks.first { it.title == "Amber" }
        val song = rows(d, out, Enums.View.songs).first { it.name == "Amber" }
        assertEquals(Triple("Amber Field", java.lang.Long.toUnsignedString(amber.id), "Ash Lane"), Triple(song.album, song.albumKey, song.albumArtist))
        assertTrue(rows(d, out, Enums.View.albumTracks, java.lang.Long.toUnsignedString(amber.id)).all { it.album == null && it.albumKey == null })
        assertTrue(rows(d, out, Enums.View.albums).all { it.albumKey == null })
        assertTrue(rows(d, link(d, without("artistSongs")), Enums.View.songs).all { it.album == null })
    }

    @Test
    fun theFirstPageCarriesTheSectionRunsForABit34Peer() {
        val d = device()
        val out = link(d)
        val songs = read(d, out, Enums.View.songs).second
        val runs = songs.first().sections
        assertEquals((0 until Section.count).map { Section.letter(it) }, runs.map { it.letter })
        assertEquals(lib.tracks.size.toLong(), runs.sumOf { it.rows ?: 0L })
        assertEquals(4L, runs[1].rows)
        assertTrue(songs.drop(1).all { it.sections.isEmpty() })
        assertTrue(read(d, out, Enums.View.songs, offset = 2).second.all { it.sections.isEmpty() })
        assertTrue(read(d, link(d, without("libSections")), Enums.View.songs).second.all { it.sections.isEmpty() })
        assertEquals(Section.count, read(d, out, Enums.View.artists).second.first().sections.size)
        assertEquals(Section.count, read(d, out, Enums.View.albums).second.first().sections.size)
        assertTrue(read(d, out, Enums.View.genres).second.all { it.sections.isEmpty() })
    }

    @Test
    fun aViewOfMoreThan38RunsSendsNoSections() {
        val zigzag = (0 until 40).map { Library.track("Artist $it", "Album $it", if (it % 2 == 0) "Alpha $it" else "Beta $it", 1, 200_000) }
        val d = device(l = Library(zigzag))
        assertTrue(read(d, link(d), Enums.View.songs).second.all { it.sections.isEmpty() })
    }

    @Test
    fun trackInfoListsTheAlbumGenreLengthAndThePathRow() {
        val d = device()
        val out = link(d)
        val amber = lib.tracks.first { it.title == "Amber" }
        val a = req(d, Msg.TRACK_INFO, Req.trackInfo(amber.id, d.lib.snapRev), out) as Answer.Ok
        val want = TrackInfoReply(listOf("Amber Field", "Jazz", "3:00", "Ash Lane / Amber Field / 01 Amber.flac"), 3, d.lib.snapRev)
        assertEquals(want, TrackInfoReply.from(Node.decode("TRACK_INFO.reply", a.payload)))
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.TRACK_INFO, Req.trackInfo(12345), out)))
        assertEquals(Err.unknown to "unknown", fail(req(d, Msg.TRACK_INFO, Req.trackInfo(amber.id), link(d, without("trackInfo")))))
    }

    @Test
    fun theHugeSetListsItsArtistsAndPlaysWhole() {
        val d = device(l = Library.huge())
        val out = link(d)
        val artists = read(d, out, Enums.View.artists).second
        assertEquals(1000L, artists.first().page.total)
        assertTrue(artists.flatMap { it.rows }.all { it.count == 50L })
        assertTrue(req(d, Msg.PLAY, Req.play(Enums.View.songs, "", d.lib.rev, 49_999), out) is Answer.Ok)
        val s = State.from(Node.decode("STATE", d.state(out = out)))
        assertEquals(50_000L to 49_999L, s.slots to s.slot)
    }

    @Test
    fun theHugeSetsSongsRunThroughEverySectionInOrder() {
        val runs = Library.huge().sections(Enums.View.songs, "")!!
        assertEquals((0 until Section.count).map { Section.letter(it) }, runs.map { it.letter })
        assertEquals(50_000L, runs.sumOf { it.rows ?: 0L })
    }
}
