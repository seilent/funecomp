package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RescanSimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }
    }

    private var t = 1000L

    private fun device(vararg faults: String, l: Library = Library.main(), rescan: Library? = null) = Device(Options(Board.of("v1"), Faults(faults.toList()), rescanLib = rescan), l) { t }

    private fun link(d: Device, features: Long = Groups.all) = Sink().also { d.linked(it, features, "phone") }

    private fun req(d: Device, type: Int, payload: ByteArray, out: Out) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun fail(a: Answer) = (a as Answer.Fail).let { it.code to it.text }

    private fun rescan(d: Device, out: Out) = assertTrue(req(d, Msg.ACTION, Req.action(Enums.ActionCmd.rescan), out) is Answer.Ok)

    private fun state(d: Device, out: Out) = State.from(Node.decode("STATE", d.state(out = out)))

    private fun rows(d: Device, out: Sink, view: Int, parent: String): List<LibRow> {
        out.frames.clear()
        val a = req(d, Msg.LIB_GET, Req.libGet(view, parent, 0, 100, d.lib.rev), out)
        if (a is Answer.Fail && a.code == Err.busy) return rows(d, out, view, parent)
        assertTrue(a is Answer.Ok)
        return out.frames.filter { it.first == Msg.LIB }.flatMap { Lib.from(Node.decode("LIB", it.second)).rows }
    }

    @Test
    fun anUnchangedRescanPublishesNothing() {
        val d = device()
        val before = d.lib.rev to d.lib.snapRev
        rescan(d, link(d))
        assertEquals(before, d.lib.rev to d.lib.snapRev)
    }

    @Test
    fun aChangeIsPublishedByTheNextRescanOnce() {
        val d = device()
        val out = link(d)
        val first = d.lib.tracks.first()
        val snap = d.lib.snapRev
        d.change()
        assertEquals(first.title, d.lib.tracks.first().title)
        rescan(d, out)
        assertEquals(snap + 1, d.lib.snapRev)
        assertEquals("${first.title} (retag)" to first.id, d.lib.tracks.first().title to d.lib.tracks.first().id)
        rescan(d, out)
        assertEquals(snap + 1, d.lib.snapRev)
    }

    @Test
    fun aFailingScanPublishesNothing() {
        val d = device("scan-fail")
        val snap = d.lib.snapRev
        d.change()
        rescan(d, link(d))
        assertEquals(snap, d.lib.snapRev)
        assertFalse(d.lib.tracks.first().title.endsWith("(retag)"))
    }

    @Test
    fun aDropRemovesOneFolderAndPublishes() {
        val d = device()
        val folder = d.lib.tracks.last().folder
        val gone = d.lib.tracks.count { it.folder == folder }
        val (size, snap) = d.lib.tracks.size to d.lib.snapRev
        d.dropSome()
        assertEquals(size - gone, d.lib.tracks.size)
        assertTrue(d.lib.tracks.none { it.folder == folder })
        assertEquals(snap + 1, d.lib.snapRev)
    }

    @Test
    fun anEmptyLibraryScanSendsFoundToABit34PeerAndPublishesAtTheEnd() {
        val d = device("scan-ms=2000", l = Library(emptyList()), rescan = Library.main())
        val out = link(d)
        val plain = link(d, Groups.all and Groups.mask("libSections").inv())
        rescan(d, out)
        assertTrue(d.lib.tracks.isEmpty())
        assertEquals(0L, state(d, out).scanFound)
        assertNull(state(d, plain).scanFound)
        t += 1000
        assertEquals(39L, state(d, out).scanFound)
        t += 1000
        d.tick(out)
        assertEquals(78, d.lib.tracks.size)
        assertNull(state(d, out).scanFound)
    }

    @Test
    fun aTrackListWithAnUnknownIdAnswersStaleRev() {
        val d = device()
        val out = link(d)
        val known = d.lib.tracks[0].id
        assertEquals(Err.staleRev, fail(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.add, tracks = listOf(known, 12345L)), out)).first)
        assertEquals(Err.staleRev, fail(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.playNext, state(d, out).queueRev, tracks = listOf(12345L)), out)).first)
        assertEquals(Err.staleRev, fail(req(d, Msg.PLAY, Req.play(tracks = listOf(known, 12345L)), out)).first)
    }

    @Test
    fun aBookPlayWithoutBit48StartsAtTheFirstSentChapterUnshuffled() {
        val d = device("book", "nobooks")
        val out = link(d)
        val book = d.lib.books
        assertTrue(req(d, Msg.PLAY, Req.play(start = 1, shuffle = true, tracks = listOf(book[2].id, book[3].id)), out) is Answer.Ok)
        val s = state(d, out)
        assertEquals(listOf(0L, 2L), listOf(s.slot, s.slots))
        assertEquals(false to book[2].title, s.shuffle to s.title)
    }

    @Test
    fun theMusicViewsAndSearchLeaveTheBooksOut() {
        val d = device("book")
        val out = link(d)
        val author = Library.book().first().artist
        assertTrue(d.lib.books.any { it.artist == author })
        assertTrue(rows(d, out, Enums.View.artists, "").none { it.name == author })
        assertTrue(rows(d, out, Enums.View.searchArtists, author.substringBefore(' ').lowercase()).isEmpty())
        assertTrue(rows(d, out, Enums.View.searchSongs, "chapter").isEmpty())
        assertEquals(Err.staleRev, fail(req(d, Msg.LIB_GET, Req.libGet(Enums.View.artistSongs, author, 0, 100, d.lib.rev), out)).first)
    }

    @Test
    fun theMainSetHasEveryLetterTwoGenresTheNamedListsAndNestedFolders() {
        val l = Library.main()
        assertEquals(38, l.sections(Enums.View.songs, "")!!.size)
        assertEquals(listOf("Jazz", "Rock"), l.rows(Enums.View.genres, "")!!.map { it.name })
        assertEquals(listOf("Commute", "Late Night", "お気に入り"), l.playlists.map { it.name })
        assertEquals(4, l.tracks.count { it.album == "Amber Field" })
        assertEquals(listOf("Disc 1", "Disc 2"), l.rows(Enums.View.folders, "Bea/Blue Hours")!!.map { it.name })
    }

    @Test
    fun aScanOfTicksShowsScanningUntilItsLastTick() {
        val d = device("scan-ticks=3")
        val out = link(d)
        d.change()
        rescan(d, out)
        assertTrue(d.lib.tracks.first().title.endsWith("(retag)"))
        fun word() = d.schemaRows().single { it.key == "rescan" }.words
        assertEquals(listOf("SCANNING"), word())
        d.tick(out)
        d.tick(out)
        assertEquals(listOf("SCANNING"), word())
        d.tick(out)
        assertEquals(listOf("${d.lib.tracks.size} SONGS"), word())
    }

    @Test
    fun anEmptyLibraryScanOfTicksPublishesAtItsLastTick() {
        val d = device("scan-ticks=4", l = Library(emptyList()), rescan = Library.main())
        val out = link(d)
        rescan(d, out)
        assertEquals(0L, state(d, out).scanFound)
        d.tick(out)
        d.tick(out)
        assertEquals(39L, state(d, out).scanFound)
        d.tick(out)
        assertTrue(d.lib.tracks.isEmpty())
        d.tick(out)
        assertEquals(78, d.lib.tracks.size)
        assertNull(state(d, out).scanFound)
    }

    @Test
    fun aFolderDropRemovesEveryTrackUnderItAndPublishes() {
        val d = device()
        val snap = d.lib.snapRev
        val under = d.lib.tracks.count { it.folder.startsWith("Bea/") }
        val size = d.lib.tracks.size
        d.dropSome("Bea")
        assertEquals(2, under)
        assertEquals(size - under, d.lib.tracks.size)
        assertTrue(d.lib.tracks.none { it.folder.startsWith("Bea/") })
        assertEquals(snap + 1, d.lib.snapRev)
        d.dropSome("Nobody")
        assertEquals(snap + 1, d.lib.snapRev)
    }
}
