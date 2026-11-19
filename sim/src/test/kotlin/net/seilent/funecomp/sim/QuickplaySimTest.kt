package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.QpGetReply
import net.seilent.funecomp.proto.QpItem
import net.seilent.funecomp.proto.QpPinReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickplaySimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }
    }

    private var t = 1000L
    private val lib = Library.main()
    private val noBit = Groups.all and Groups.mask("quickplay").inv()

    private fun device(vararg faults: String, minor: Int = Proto.minor, l: Library = Library.main()) = Device(Options(Board.of("v1"), Faults(faults.toList()), minor = minor), l) { t }

    private fun link(d: Device, features: Long = Groups.all) = Sink().also { d.linked(it, features, "phone") }

    private fun req(d: Device, type: Int, payload: ByteArray, out: Out) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun fail(a: Answer) = (a as Answer.Fail).let { it.code to it.text }

    private fun get(d: Device, out: Out, offset: Long = 0, count: Long = 100, rev: Long? = null) =
        QpGetReply.from(Node.decode("QP_GET.reply", (req(d, Msg.QP_GET, Req.qpGet(offset, count, rev), out) as Answer.Ok).payload))

    private fun pin(d: Device, out: Out, kind: Int, key: String, on: Boolean = true) = req(d, Msg.QP_PIN, Req.qpPin(kind, key, on, d.lib.snapRev), out)

    private fun state(d: Device, out: Out) = State.from(Node.decode("STATE", d.state(out = out)))

    private fun id(title: String) = lib.tracks.first { it.title == title }.id

    private fun key(id: Long) = java.lang.Long.toUnsignedString(id)

    private fun history(page: QpGetReply) = page.items.filter { it.section == Enums.QpSection.history }

    @Test
    fun aPeerOrADeviceWithoutBit44GetsUnknown() {
        val d = device()
        val plain = link(d, noBit)
        assertEquals(Err.unknown to "unknown", fail(req(d, Msg.QP_GET, Req.qpGet(0, 8), plain)))
        assertEquals(Err.unknown to "unknown", fail(pin(d, plain, Enums.QpKind.song, key(id("Amber")))))
        assertNull(state(d, plain).qpRev)
        val off = device("features=$noBit")
        assertEquals(Err.unknown to "unknown", fail(req(off, Msg.QP_GET, Req.qpGet(0, 8), link(off))))
        assertEquals(0L, device(minor = 18).helloReply().features and Groups.mask("quickplay"))
        assertEquals(Groups.mask("quickplay"), device().helloReply().features and Groups.mask("quickplay"))
    }

    @Test
    fun pinsComeInPinOrderAndAPinOfAPinnedItemKeepsItsPlace() {
        val d = device()
        val out = link(d)
        val amber = lib.tracks.first { it.album == "Amber Field" }
        for (p in listOf(Enums.QpKind.album to key(amber.id), Enums.QpKind.song to key(id("Drift")), Enums.QpKind.artist to "Nightjar", Enums.QpKind.album to key(amber.id))) {
            assertTrue(pin(d, out, p.first, p.second) is Answer.Ok)
        }
        val page = get(d, out)
        assertEquals(3L, page.counts[0])
        assertEquals(
            listOf(
                QpItem(Enums.QpSection.pins, Enums.QpKind.album, "Amber Field", key(amber.id), amber.id, 4, "Ash Lane"),
                QpItem(Enums.QpSection.pins, Enums.QpKind.song, "Drift", key(id("Drift")), id("Drift"), 1, "Dune"),
                QpItem(Enums.QpSection.pins, Enums.QpKind.artist, "Nightjar", "Nightjar", id("Night Bus"), 2),
            ),
            page.items.take(3),
        )
        assertTrue(pin(d, out, Enums.QpKind.song, key(id("Drift")), on = false) is Answer.Ok)
        assertTrue(pin(d, out, Enums.QpKind.song, key(id("Drift"))) is Answer.Ok)
        assertEquals(listOf("Amber Field", "Nightjar", "Drift"), get(d, out).items.take(3).map { it.name })
    }

    @Test
    fun aPinMovesTheRevisionThatTheReplyTheStateAndThePagesCarry() {
        val d = device()
        val out = link(d)
        val before = get(d, out).rev
        val a = pin(d, out, Enums.QpKind.song, key(id("Glow"))) as Answer.Ok
        val rev = QpPinReply.from(Node.decode("QP_PIN.reply", a.payload)).rev
        assertEquals(before + 1, rev)
        assertTrue(a.state)
        assertEquals(rev, state(d, out).qpRev)
        assertEquals(rev, get(d, out).rev)
        val again = pin(d, out, Enums.QpKind.song, key(id("Glow"))) as Answer.Ok
        assertEquals(rev, QpPinReply.from(Node.decode("QP_PIN.reply", again.payload)).rev)
    }

    @Test
    fun anAlbumUnpinAtAnOldSnapRevAndAMissingKeyAreStaleAndAServicePinIsBadValue() {
        val d = device()
        val out = link(d)
        val amber = key(lib.tracks.first { it.album == "Amber Field" }.id)
        assertTrue(pin(d, out, Enums.QpKind.album, amber) is Answer.Ok)
        val old = d.lib.snapRev
        d.rescan(null)
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.QP_PIN, Req.qpPin(Enums.QpKind.album, amber, false, old), out)))
        assertTrue(pin(d, out, Enums.QpKind.album, amber, on = false) is Answer.Ok)
        assertEquals(Err.staleRev to "staleRev", fail(pin(d, out, Enums.QpKind.song, "12345")))
        assertEquals(Err.staleRev to "staleRev", fail(pin(d, out, Enums.QpKind.artist, "Nobody")))
        assertEquals(Err.badValue to "badValue", fail(pin(d, out, Enums.QpKind.service, "1")))
    }

    @Test
    fun theHistoryListsPlayedTracksNewestFirstUpToEight() {
        val d = device()
        val out = link(d)
        val songs = lib.tracks.take(10)
        for (s in songs + songs[3]) assertTrue(req(d, Msg.PLAY, Req.play(tracks = listOf(s.id)), out) is Answer.Ok)
        val page = get(d, out)
        assertEquals(8L, page.counts[1])
        assertEquals((listOf(songs[3]) + songs.reversed().filter { it != songs[3] }).take(8).map { it.title }, history(page).map { it.name })
        assertTrue(history(page).all { it.kind == Enums.QpKind.song && it.count == 1L })
    }

    @Test
    fun newAlbumsAreTheLastAlbumsUpToEight() {
        val d = device()
        val page = get(d, link(d))
        assertEquals(listOf(0L, 0L, 8L), page.counts)
        assertEquals(lib.tracks.map { it.album }.distinct().reversed().take(8), page.items.map { it.name })
        assertTrue(page.items.all { it.section == Enums.QpSection.newAlbums && it.kind == Enums.QpKind.album })
    }

    @Test
    fun aPageAboveZeroNeedsTheCurrentRevision() {
        val d = device()
        val out = link(d)
        val head = get(d, out, count = 0)
        assertTrue(head.items.isEmpty())
        assertEquals(PageInfo(0, 8, true), head.page)
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.QP_GET, Req.qpGet(1, 2), out)))
        assertEquals(Err.staleRev to "staleRev", fail(req(d, Msg.QP_GET, Req.qpGet(1, 2, head.rev + 1), out)))
        val next = get(d, out, 1, 2, head.rev)
        assertEquals(PageInfo(1, 8, true), next.page)
        assertEquals(get(d, out).items.subList(1, 3), next.items)
        assertEquals(Err.badValue to "badValue", fail(req(d, Msg.QP_GET, Req.qpGet(9, 1, head.rev), out)))
    }

    @Test
    fun aServiceEntryListsAndPlaysByServiceAndKeyForASvcPeer() {
        val svc = Library.track("Quiet Harbor", "Signal Waters", "Signal Waters", 1, 200_000, service = "tidal", serviceKey = 23088)
        val d = device(l = Library(Library.main().tracks, services = listOf(svc)))
        val out = link(d)
        val plain = link(d, Groups.all and Groups.mask("svcLogin").inv())
        assertTrue(req(d, Msg.PLAY, Req.play(tracks = listOf(svc.id)), out) is Answer.Ok)
        assertTrue(req(d, Msg.PLAY, Req.play(tracks = listOf(lib.tracks[0].id)), out) is Answer.Ok)
        val entry = QpItem(Enums.QpSection.history, Enums.QpKind.service, "Signal Waters", artist = "Quiet Harbor", service = "tidal", serviceKey = 23088)
        assertEquals(listOf(lib.tracks[0].title, "Signal Waters"), history(get(d, out)).map { it.name })
        assertEquals(entry, history(get(d, out))[1])
        assertEquals(listOf(lib.tracks[0].title), history(get(d, plain)).map { it.name })
        assertTrue(req(d, Msg.PLAY, Req.play(service = "tidal", serviceKey = 23088), out) is Answer.Ok)
        assertEquals("Signal Waters", state(d, out).title)
        assertEquals(1L, state(d, out).slots)
        assertEquals(Err.notFound to "notFound", fail(req(d, Msg.PLAY, Req.play(service = "tidal", serviceKey = 1), out)))
        assertEquals(Err.notFound to "notFound", fail(req(d, Msg.PLAY, Req.play(service = "tidal", serviceKey = 23088), plain)))
        assertEquals(Err.badValue to "badValue", fail(req(d, Msg.PLAY, Req.play(tracks = listOf(svc.id), service = "tidal", serviceKey = 23088), out)))
    }
}
