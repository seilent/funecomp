package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistEditSimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }
    }

    private var t = 1000L
    private val lib = Library.main()
    private val noBit = Groups.all and Groups.mask("playlistEdit").inv()

    private fun device(vararg faults: String, l: Library = Library.main(), minor: Int = Proto.minor) = Device(Options(Board.of("v1"), Faults(faults.toList()), minor = minor), l) { t }

    private fun link(d: Device, features: Long = Groups.all) = Sink().also { d.linked(it, features, "phone") }

    private fun req(d: Device, type: Int, payload: ByteArray, out: Out) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun fail(a: Answer) = (a as Answer.Fail).let { it.code to it.text }

    private fun edit(d: Device, out: Out, payload: ByteArray) = PlEditReply.from(Node.decode("PL_EDIT.reply", (req(d, Msg.PL_EDIT, payload, out) as Answer.Ok).payload))

    private fun rows(d: Device, out: Sink, view: Int, parent: String): List<LibRow> {
        out.frames.clear()
        assertTrue(req(d, Msg.LIB_GET, Req.libGet(view, parent, 0, 100, d.lib.rev), out) is Answer.Ok)
        return out.frames.filter { it.first == Msg.LIB }.flatMap { Lib.from(Node.decode("LIB", it.second)).rows }
    }

    private fun lists(d: Device, out: Sink) = rows(d, out, Enums.View.playlists, "")

    private fun tracks(d: Device, out: Sink, source: String) = rows(d, out, Enums.View.playlists, source).map { it.first!! }

    private fun favorites(d: Device, out: Sink) = rows(d, out, Enums.View.favorites, "").map { it.first!! }

    private fun id(title: String) = lib.tracks.first { it.title == title }.id

    private fun key(id: Long) = java.lang.Long.toUnsignedString(id)

    @Test
    fun aPeerWithoutBit45GetsUnknownAndNoWritableRows() {
        val d = device()
        val plain = link(d, noBit)
        assertEquals(Err.unknown to "unknown", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.add, source = COMMUTE, tracks = listOf(id("Ice"))), plain)))
        assertTrue(lists(d, plain).all { it.writable == null })
        assertEquals(listOf(true, true, true), lists(d, link(d)).map { it.writable })
    }

    @Test
    fun listsComeInFoldedNameOrderAndACreatedListTakesItsPlace() {
        val d = device()
        val out = link(d)
        assertEquals(listOf("Commute", "Late Night", "お気に入り"), lists(d, out).map { it.name })
        val made = edit(d, out, Req.plEdit(Enums.PlOp.create, tracks = listOf(id("Ice"), id("Ink"))))
        assertEquals(PlEditReply(2, "playlist 1", "Playlists/playlist 1.m3u8", null, d.lib.rev), made)
        assertEquals(listOf("Commute", "Late Night", "playlist 1", "お気に入り"), lists(d, out).map { it.name })
        assertEquals(listOf(id("Ice"), id("Ink")), tracks(d, out, "Playlists/playlist 1.m3u8"))
        val second = edit(d, out, Req.plEdit(Enums.PlOp.create, view = Enums.View.albumTracks, parent = key(id("Amber")), snapRev = d.lib.snapRev))
        assertEquals("playlist 2" to 4L, second.name to second.added)
    }

    @Test
    fun anAddAppendsAndARemoveTakesTheRowItNames() {
        val d = device()
        val out = link(d)
        val before = tracks(d, out, COMMUTE)
        val rev = d.lib.rev
        assertEquals(PlEditReply(2, "Commute", null, null, rev + 1), edit(d, out, Req.plEdit(Enums.PlOp.add, source = COMMUTE, tracks = listOf(id("Ice"), id("Amber")))))
        assertEquals(before + id("Ice") + id("Amber"), tracks(d, out, COMMUTE))
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.remove, source = COMMUTE, tracks = listOf(id("Ice")), libRev = d.lib.rev, row = 0), out)))
        assertEquals(PlEditReply(libRev = rev + 2), edit(d, out, Req.plEdit(Enums.PlOp.remove, source = COMMUTE, tracks = listOf(id("Amber")), libRev = d.lib.rev, row = 0)))
        assertEquals(before.drop(1) + id("Ice") + id("Amber"), tracks(d, out, COMMUTE))
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.remove, source = COMMUTE, tracks = listOf(id("Ice")), libRev = rev, row = 3), out)))
    }

    @Test
    fun aMoveStepsOneRowAndAnswersTheNewRow() {
        val d = device()
        val out = link(d)
        val before = tracks(d, out, COMMUTE)
        val r = edit(d, out, Req.plEdit(Enums.PlOp.move, source = COMMUTE, tracks = listOf(before[0]), libRev = d.lib.rev, row = 0, step = 1))
        assertEquals(1L to d.lib.rev, r.row to r.libRev)
        assertEquals(listOf(before[1], before[0]) + before.drop(2), tracks(d, out, COMMUTE))
        assertEquals(Err.badValue to "badValue", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.move, source = COMMUTE, tracks = listOf(before[3]), libRev = d.lib.rev, row = 3, step = 1), out)))
        assertEquals(Err.badValue to "badValue", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.move, source = COMMUTE, tracks = listOf(before[2]), libRev = d.lib.rev, row = 2, step = 2), out)))
    }

    @Test
    fun favoritesAddPutsTheBatchFirstAndDropsPresentAndRepeatedTracks() {
        val d = device()
        val out = link(d)
        assertTrue(req(d, Msg.ACTION, Req.action(Enums.ActionCmd.favorite, id("Ice")), out) is Answer.Ok)
        val r = edit(d, out, Req.plEdit(Enums.PlOp.add, favorites = true, tracks = listOf(id("Ink"), id("Ice"), id("Jade"), id("Ink"))))
        assertEquals(PlEditReply(2, "favorites", null, null, d.lib.rev), r)
        assertEquals(listOf(id("Ink"), id("Jade"), id("Ice")), favorites(d, out))
        val rev = d.lib.rev
        assertEquals(PlEditReply(0, "favorites", null, null, rev), edit(d, out, Req.plEdit(Enums.PlOp.add, favorites = true, tracks = listOf(id("Jade")))))
        assertEquals(PlEditReply(libRev = rev + 1), edit(d, out, Req.plEdit(Enums.PlOp.remove, favorites = true, tracks = listOf(id("Jade")), libRev = rev, row = 1)))
        assertEquals(listOf(id("Ink"), id("Ice")), favorites(d, out))
    }

    @Test
    fun aDropNeedsTheBindTokenAndTheBootId() {
        val d = device("bind-window", minor = 22)
        val out = link(d)
        val token = d.helloReply(out).bindToken!!
        fun drop(tok: ByteArray?, boot: Long = Options.BOOT_ID, peer: Out = out) =
            req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.drop, source = LATE, libRev = d.lib.rev, bindToken = tok, bootId = boot), peer)
        assertEquals(Err.refused to "not allowed", fail(drop(null)))
        assertEquals(Err.refused to "not allowed", fail(drop(token.copyOf().also { it[0] = (it[0] + 1).toByte() })))
        assertEquals(Err.badValue to "badValue", fail(drop(ByteArray(15))))
        assertEquals(Err.refused to "not allowed", fail(drop(token, peer = link(d, Groups.all and Groups.mask("libDelete").inv()))))
        assertEquals(Err.staleRev to "library changed", fail(drop(token, boot = 7)))
        val rev = d.lib.rev
        assertEquals(PlEditReply(libRev = rev + 1), PlEditReply.from(Node.decode("PL_EDIT.reply", (drop(token) as Answer.Ok).payload)))
        assertEquals(listOf("Commute", "お気に入り"), lists(d, out).map { it.name })
    }

    @Test
    fun anM3uListIsShownButNotWritable() {
        val l = Library(Library.main().tracks, playlists = listOf(Playlist("Old", "Playlists/Old.m3u", lib.tracks.take(2).map { it.id })))
        val d = device(l = l)
        val out = link(d)
        assertEquals(listOf<Boolean?>(null), lists(d, out).map { it.writable })
        assertEquals(Err.refused to "refused", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.add, source = "Playlists/Old.m3u", tracks = listOf(id("Ice"))), out)))
    }

    @Test
    fun anAddTakesTrackIdsOrAnEditViewAndAnUnknownIdFailsTheWhole() {
        val d = device()
        val out = link(d)
        val before = tracks(d, out, COMMUTE)
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.add, source = COMMUTE, tracks = listOf(id("Ice"), 12345L)), out)))
        assertEquals(before, tracks(d, out, COMMUTE))
        assertEquals(Err.badValue to "badValue", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.add, source = COMMUTE, view = Enums.View.albums, libRev = d.lib.rev), out)))
        assertEquals(Err.badValue to "badValue", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.add, source = COMMUTE, tracks = listOf(id("Ice")), view = Enums.View.albumTracks), out)))
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.PL_EDIT, Req.plEdit(Enums.PlOp.add, source = "Playlists/Gone.m3u8", tracks = listOf(id("Ice"))), out)))
        assertEquals(2L, edit(d, out, Req.plEdit(Enums.PlOp.add, source = COMMUTE, view = Enums.View.artistSongs, parent = "Nightjar", snapRev = d.lib.snapRev)).added)
        assertEquals(before + id("Night Bus") + id("North"), tracks(d, out, COMMUTE))
    }

    private companion object {
        const val COMMUTE = "Playlists/Commute.m3u8"
        const val LATE = "Playlists/Late Night.m3u8"
    }
}
