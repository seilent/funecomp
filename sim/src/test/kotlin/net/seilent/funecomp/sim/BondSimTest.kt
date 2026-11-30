package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.BindAskReply
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.ScrobAuth
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BondSimTest {
    private class Sink : Out {
        override fun push(type: Int, payload: ByteArray) {}
    }

    private var t = 1000L
    private val neither = Groups.all and Groups.mask("libDelete", "scrobWifi").inv()

    private fun device(vararg faults: String, bind: Boolean = true) = Device(Options(Board.of("v1"), Faults(faults.toList()), bind = bind), Library.main()) { t }

    private fun link(d: Device, features: Long = Groups.all, app: String = "phone") = Sink().also { d.linked(it, features, app) }

    private fun req(d: Device, type: Int, payload: ByteArray, out: Out) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun fail(a: Answer) = (a as Answer.Fail).let { it.code to it.text }

    private fun ask(d: Device, out: Out) = req(d, Msg.BIND_ASK, Req.bindAsk(), out)

    private fun token(a: Answer) = BindAskReply.from(Node.decode("BIND_ASK.reply", (a as Answer.Ok).payload)).bindToken

    private fun song(d: Device, token: ByteArray?) = Req.libDelete(d.lib.tracks.last().id, null, null, d.helloReply().snapRev, token, Options.BOOT_ID)

    private fun drop(d: Device, token: ByteArray?) = Req.plEdit(Enums.PlOp.drop, source = LATE, libRev = d.lib.rev, bindToken = token, bootId = Options.BOOT_ID)

    private fun auth(token: ByteArray?) = Req.scrobAuth(5, 3, listOf(ScrobAuth(Enums.ScrobService.lastfm, "u", "sk", "k", "s"), ScrobAuth(Enums.ScrobService.listenbrainz, "v", "t")), token)

    @Test
    fun theBoundPeerGetsOneTokenPerBootInEveryHello() {
        val d = device()
        val out = link(d)
        val first = d.helloReply(out).bindToken!!
        assertEquals(Proto.bindTokenBytes, first.size)
        assertArrayEquals(first, d.helloReply(out).bindToken)
        assertArrayEquals(first, d.bindToken)
        assertNull(d.helloReply(link(d, app = "other")).bindToken)
        assertNull(d.helloReply(link(d, neither)).bindToken)
        d.restart()
        val next = d.helloReply(link(d)).bindToken!!
        assertFalse(first.contentEquals(next))
        assertArrayEquals(next, d.bindToken)
    }

    @Test
    fun aBindAskIsAnsweredAtOnceWithTheTokenToTheBoundPeerAndRefusedToAnyOther() {
        val d = device()
        val out = link(d)
        assertArrayEquals(d.bindToken, token(ask(d, out)))
        assertEquals(Err.refused to "refused", fail(ask(d, link(d, app = "other"))))
        val none = device(bind = false)
        assertEquals(Err.refused to "refused", fail(ask(none, link(none))))
        val r = device("refuse=BIND_ASK")
        assertEquals(Err.refused to "refused", fail(ask(r, link(r))))
    }

    @Test
    fun aPendingBondIsBusyUntilItsTimeThenTheSameSessionGetsTheToken() {
        val d = device("bind-pending=5000")
        val out = link(d)
        assertNull(d.helloReply(out).bindToken)
        assertEquals(Err.busy to "busy", fail(ask(d, out)))
        assertEquals(Err.refused to "not allowed", fail(req(d, Msg.LIB_DELETE, song(d, null), out)))
        assertEquals(Err.refused to "not allowed", fail(req(d, Msg.PL_EDIT, drop(d, null), out)))
        assertEquals(Err.refused to "refused", fail(req(d, Msg.SCROB_AUTH, auth(null), out)))
        t += 5000
        assertArrayEquals(d.bindToken, token(ask(d, out)))
        assertNotNull(d.helloReply(out).bindToken)
    }

    @Test
    fun deletesAndDropsCheckTheBondNotTheToken() {
        val d = device()
        val out = link(d)
        val other = link(d, app = "other")
        val wrong = ByteArray(Proto.bindTokenBytes)
        assertTrue(req(d, Msg.LIB_DELETE, song(d, null), out) is Answer.Later)
        assertEquals(Err.refused to "not allowed", fail(req(d, Msg.LIB_DELETE, song(d, d.bindToken), other)))
        val p = device()
        val po = link(p)
        assertEquals(Err.refused to "not allowed", fail(req(p, Msg.PL_EDIT, drop(p, p.bindToken), link(p, app = "other"))))
        assertTrue(req(p, Msg.PL_EDIT, drop(p, wrong), po) is Answer.Ok)
    }

    @Test
    fun scrobAuthChecksTheBondNotTheToken() {
        val d = device()
        assertTrue(req(d, Msg.SCROB_AUTH, auth(null), link(d)) is Answer.Later)
        assertEquals(Err.refused to "refused", fail(req(d, Msg.SCROB_AUTH, auth(d.bindToken), link(d, app = "other"))))
    }

    @Test
    fun theOldBindFaultsModelOnlyAUnitBelowMinor23() {
        for (f in listOf("bind-window", "bind=cool", "bind-ms=100")) {
            assertThrows(IllegalArgumentException::class.java) { Options(Board.of("v1"), Faults(listOf(f)), minor = 23) }
            Options(Board.of("v1"), Faults(listOf(f)), minor = 22)
        }
        assertThrows(IllegalArgumentException::class.java) { Options(Board.of("v1"), Faults(listOf("bind-pending=100")), minor = 22) }
    }

    private companion object {
        const val LATE = "Playlists/Late Night.m3u8"
    }
}
