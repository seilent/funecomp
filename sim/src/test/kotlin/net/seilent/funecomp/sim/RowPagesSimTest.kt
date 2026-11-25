package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.Schema
import net.seilent.funecomp.proto.SetReply
import net.seilent.funecomp.proto.Settings
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RowPagesSimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }

        fun of(type: Int) = frames.filter { it.first == type }.map { Node.decode(Msg.info.getValue(type).name, it.second) }

        fun pages() = of(Msg.SCHEMA).map { Schema.from(it) }

        fun rows() = pages().flatMap { it.rows }

        fun settings() = Settings.from(of(Msg.SETTINGS).last()).text.lines().filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    private val rich = Groups.mask("settings", "liveRows", "rowPages")
    private val live = Groups.mask("settings", "liveRows")
    private val paged = Groups.mask("settings", "rowPages")

    private fun device(board: String, faults: List<String> = emptyList()) = Device(Options(Board.of(board), Faults(faults)), Library.synthetic()) { 1000L }

    private fun peer(d: Device, mask: Long) = Sink().also {
        d.linked(it, mask)
        d.greet(it)
    }

    private fun set(d: Device, out: Sink, text: String) = d.request(Msg.SET, Node.decode("SET", Req.set(text)), out)

    @Test
    fun aRichPeerGetsTheSubsThePageAndTheLedPivotOnTheV1AndR1() {
        for ((b, picks) in listOf("v1" to 10, "r1" to 5)) {
            val out = peer(device(b), rich)
            val rows = out.rows()
            assertEquals(b, "mode when a USB cable plugs in", rows.single { it.key == "usbMode" }.sub)
            assertEquals(b, "sends plays to scrobble services", rows.single { it.key == "scrobble" }.sub)
            assertNull(b, rows.single { it.key == "brightness" }.sub)
            assertEquals(b, "led", rows.single { it.key == "led" }.page)
            assertTrue(b, rows.filter { it.key != "led" }.all { it.page == null })
            val pivots = out.pages().map { it.pivot }.distinct()
            assertEquals(b, listOf("bluetooth", "led"), pivots.takeLast(2))
            val led = rows.filter { it.pivot == "led" }
            assertEquals(b, 22, led.size)
            val idle = led.first()
            assertEquals(b, listOf("ledIdle", "IDLE", Enums.RowKind.choice), listOf(idle.key, idle.label, idle.kind))
            assertEquals(b, picks, idle.values.size)
            assertEquals(b, listOf(Enums.RowFlag.boardOnly), idle.flags)
            val level = led[1]
            assertEquals(b, listOf("ledIdleLevel", "IDLE BRIGHTNESS"), listOf(level.key, level.label))
            assertEquals(b, listOf("low", "mid", "high"), level.values)
            assertEquals(b, listOf("LOW", "MID", "HIGH"), level.words)
            val phone = led.single { it.key == "ledPhone" }
            assertEquals(b, "PHONE STREAM", phone.label)
            assertEquals(b, "byRate", phone.values.first())
            assertEquals(b, "BY RATE", phone.words.first())
            assertEquals(b, picks + 1, phone.values.size)
        }
    }

    @Test
    fun theAp80SendsNoLedPivotAndNoPage() {
        val rows = peer(device("ap80"), rich).rows()
        assertTrue(rows.none { it.pivot == "led" || it.page != null })
        assertEquals("jack or headset when both connect", rows.single { it.key == "outputPriority" }.sub)
    }

    @Test
    fun aBit30OnlyOrABit53OnlyPeerGetsThePlainForm() {
        for (mask in listOf(live, paged)) {
            val out = peer(device("v1"), mask)
            val rows = out.rows()
            assertTrue("$mask", rows.isNotEmpty())
            assertTrue("$mask", rows.none { it.sub != null || it.page != null || it.pivot == "led" })
            assertTrue("$mask", out.settings().keys.none { it.startsWith("led") && it != "led" })
        }
    }

    @Test
    fun aDefaultSlotReadsItsDefaultKey() {
        val v1 = peer(device("v1"), rich).settings()
        assertEquals(listOf("blue", "yellow", "byRate", "byRate", "redPulse"), listOf("ledIdle", "ledUpTo48k", "ledPhone", "ledUsbAudio", "ledCharging").map { v1[it] })
        assertEquals("high", v1["ledIdleLevel"])
        val r1 = peer(device("r1"), rich).settings()
        assertEquals(listOf("blue", "magenta", "redPulse"), listOf("ledIdle", "ledUpTo192k", "ledCharging").map { r1[it] })
    }

    @Test
    fun aSlotSetIsTakenFromARichPeerOnly() {
        val d = device("v1")
        val out = peer(d, rich)
        val r = SetReply.from(Node.decode("SET.reply", (set(d, out, "ledIdle=deepBlue\n") as Answer.Ok).payload))
        assertEquals(listOf("ledIdle"), r.kept)
        assertEquals("deepBlue", out.settings()["ledIdle"])
        val plain = peer(d, live)
        val f = set(d, plain, "ledIdle=blue\n") as Answer.Fail
        assertEquals(Err.refused, f.code)
        assertEquals(listOf("ledIdle"), f.refused)
    }

    @Test
    fun aLevelOffIsRefused() {
        val d = device("v1")
        val out = peer(d, rich)
        val f = set(d, out, "ledIdleLevel=off\n") as Answer.Fail
        assertEquals(listOf("ledIdleLevel"), f.refused)
        assertEquals(listOf("ledIdleLevel"), SetReply.from(Node.decode("SET.reply", (set(d, out, "ledIdleLevel=low\n") as Answer.Ok).payload)).kept)
    }

    @Test
    fun rowsOffDropsALevelRow() {
        val rows = peer(device("v1", listOf("rows-off=ledIdleLevel")), rich).rows()
        assertTrue(rows.none { it.key == "ledIdleLevel" })
        assertEquals(21, rows.count { it.pivot == "led" })
    }

    @Test
    fun aRowPageFaultNamesThePageOfItsRowInTheRichFormOnly() {
        val d = device("v1", listOf("row-page=led:screens", "row-page=screenLock:power"))
        val rows = peer(d, rich).rows()
        assertEquals("screens", rows.single { it.key == "led" }.page)
        assertEquals("power", rows.single { it.key == "screenLock" }.page)
        assertTrue(peer(d, live).rows().all { it.page == null })
    }
}
