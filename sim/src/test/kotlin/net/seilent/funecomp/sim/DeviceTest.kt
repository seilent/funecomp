package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Band
import net.seilent.funecomp.proto.DraftReply
import net.seilent.funecomp.proto.Eq
import net.seilent.funecomp.proto.Frame
import net.seilent.funecomp.proto.FrameReader
import net.seilent.funecomp.proto.Hello
import net.seilent.funecomp.proto.ImgAbort
import net.seilent.funecomp.proto.ImgBeginReply
import net.seilent.funecomp.proto.ImgListReply
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.Schema
import net.seilent.funecomp.proto.SetReply
import net.seilent.funecomp.proto.Settings
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.SvcInfo
import net.seilent.funecomp.proto.SvcKey
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funekit.gen.Tok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

class DeviceTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }

        fun of(type: Int) = frames.filter { it.first == type }.map { Node.decode(Msg.info.getValue(type).name, it.second) }
    }

    private var t = 1000L
    private fun device(board: String = "ap80", vararg faults: String) =
        Device(Options(Board.of(board), Faults(faults.toList())), Library.synthetic()) { t }

    private fun req(d: Device, type: Int, payload: ByteArray, out: Sink = Sink()) =
        d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out).also { if (it is Answer.Ok && it.state) out.push(Msg.STATE, d.state()) }

    private fun ok(a: Answer) = (a as? Answer.Ok ?: throw AssertionError("failed: ${(a as Answer.Fail).code} ${a.text}")).payload

    private fun fail(a: Answer) = a as Answer.Fail

    private fun st(d: Device) = State.from(Node.decode("STATE", d.state()))

    private fun at(d: Device, slot: Long, repeat: Int) {
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.repeat, repeat = repeat)))
        ok(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.playAt, st(d).queueRev, slot = slot)))
    }

    @Test
    fun nextAtTheEndWithRepeatOffDoesNothing() {
        val d = device()
        val last = st(d).slots!! - 1
        at(d, last, Enums.Repeat.off)
        t += 5000
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.next)))
        val s = st(d)
        assertEquals(last, s.slot)
        assertEquals(5000L, s.positionMs)
        assertEquals(true, s.playing)
    }

    @Test
    fun nextAtTheEndWithRepeatAllWrapsToTheFirst() {
        val d = device()
        at(d, st(d).slots!! - 1, Enums.Repeat.all)
        t += 5000
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.next)))
        assertEquals(0L, st(d).slot)
        assertEquals(0L, st(d).positionMs)
    }

    @Test
    fun prevAtTheStartWithRepeatOffRestartsTheTrack() {
        val d = device()
        at(d, 0, Enums.Repeat.off)
        t += 2000
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.prev)))
        val s = st(d)
        assertEquals(0L, s.slot)
        assertEquals(0L, s.positionMs)
        assertEquals(true, s.playing)
    }

    @Test
    fun prevAtTheStartWithRepeatAllWrapsToTheLast() {
        val d = device()
        at(d, 0, Enums.Repeat.all)
        t += 2000
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.prev)))
        assertEquals(st(d).slots!! - 1, st(d).slot)
        assertEquals(0L, st(d).positionMs)
    }

    @Test
    fun prevFromThreeSecondsInRestartsTheTrack() {
        val d = device()
        at(d, 2, Enums.Repeat.off)
        t += 3000
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.prev)))
        assertEquals(2L, st(d).slot)
        assertEquals(0L, st(d).positionMs)
        t += 1000
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.prev)))
        assertEquals(1L, st(d).slot)
    }

    @Test
    fun schemaFilesParseForEveryBoard() {
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            assertTrue(d.rows.all { it.kind in Enums.RowKind.names })
            val out = Sink()
            d.greet(out)
            val pages = out.of(Msg.SCHEMA).map { Schema.from(it) }
            assertEquals(9, pages.last().pivotCount)
            assertTrue(pages.last().last)
            assertEquals(d.schemaRows().size, pages.sumOf { it.rows.size })
            val text = Settings.from(out.of(Msg.SETTINGS).single()).text
            val keys = text.lines().filter { it.isNotEmpty() }.map { it.substringBefore('=') }.toSet()
            val rowKeys = d.schemaRows().mapNotNull { it.key }.toSet()
            assertEquals(setOf("btCodecHeadphones", "saverSeconds"), keys - rowKeys)
            assertTrue(d.rows.none { it.key == "pairPhone" || it.key == "playKey" })
            val codec = d.rows.single { it.key == "btCodec" }
            assertEquals("bluetooth", codec.pivot)
            assertEquals("CODEC", codec.label)
            assertEquals(listOf("auto", "aptx", "aac", "sbc"), codec.values)
            assertEquals("LOCK VOLUME", d.rows.single { it.key == "lockKnob" }.label)
        }
        assertEquals(8, device("ap80").rows.first { it.key == "digitalFilter" }.values.size)
        assertEquals(listOf("FAST", "FAST PHASE", "SLOW", "SLOW PHASE", "NOS"), device("v1").rows.first { it.key == "digitalFilter" }.words)
        assertEquals(5, device("r1").rows.first { it.key == "digitalFilter" }.values.size)
        assertTrue(listOf("ap80", "v1", "r1").all { b -> device(b).rows.none { it.key == "dre" } })
        assertEquals(listOf(Enums.RowFlag.readOnly, Enums.RowFlag.boardOnly), device("v1").rows.first { it.key == "companion" }.flags)
    }

    @Test
    fun rowCountsAtTheDefaultsAndWithEveryRuntimeRowShown() {
        for ((b, n) in listOf("ap80" to 49, "v1" to 60, "r1" to 61)) assertEquals(b, n, device(b).schemaRows().size)
        for ((b, n) in listOf("ap80" to 53, "v1" to 65, "r1" to 66)) {
            val d = Device(Options(Board.of(b), headset = true, companion = true, services = listOf(SvcInfo("tidal", "TIDAL", listOf("client_id"), true))), Library.synthetic()) { t }
            ok(req(d, Msg.SET, Req.set("navBar=on\nlyricsStyle=mv\n")))
            assertEquals(b, n, d.schemaRows().size)
            assertEquals(b, d.rows.size, d.schemaRows().size)
        }
    }

    @Test
    fun theRowsOfEachBoardAreThePinnedFuneosRows() {
        val pinned = mapOf(
            "ap80" to listOf(
                "outputPriority", "volumeStep", "maxVolume", "powerOnScale", "balance", "digitalFilter", "sampleRate",
                "eqEar", "eq", "crossfeed", "tube", "stereoWidth", "replaygain", "crossfade", "folders", "rescan",
                "checkCard", "format", "playThrough", "resume", "brightness", "accentHue", "accentOff", "scale",
                "clock", "batteryPercent", "statusVolume", "saverMode", "screenLock", "saverLyricsScene", "saverBlur",
                "quickplay", "artistPhoto", "navBar", "navOrder", "navButton", "gestures", "lyricsStyle",
                "noSyncedLyrics", "screenOffSeconds", "sleep", "idleShutdownMinutes", "lockKnob", "screenOffKeys",
                "inlineRemote", "usbMode", "usbStorage", "dateTime", "companion", "companionPair", "scrobble",
                "about", "btCodec",
            ),
            "v1" to listOf(
                "outputPriority", "volumeStep", "maxVolume", "powerOnScale", "balance", "outputGain", "digitalFilter",
                "dsdOutput", "sampleRate", "eqEar", "eq", "crossfeed", "tube", "stereoWidth", "replaygain",
                "crossfade", "folders", "rescan", "checkCard", "format", "playThrough", "resume", "brightness", "led",
                "background", "accentHue", "accentOff", "bootLogo", "clock", "batteryPercent", "statusVolume",
                "saverMode", "screenLock", "saverLyricsScene", "saverBlur", "quickplay", "artistPhoto", "navBar",
                "navOrder", "navButton", "gestures", "lyricsStyle", "noSyncedLyrics", "screenOffSeconds", "sleep",
                "idleShutdownMinutes", "chargeLimit", "chargeSpeed", "lockKnob", "screenOffKeys", "inlineRemote",
                "usbMode", "usbFeedback", "usbOutput", "usbStorage", "usbDebug", "wifi", "webui", "streaming",
                "dateTime", "companion", "companionPair", "scrobble", "about", "btCodec",
            ),
            "r1" to listOf(
                "outputPriority", "volumeStep", "maxVolume", "powerOnScale", "balance", "outputGain", "digitalFilter",
                "dsdOutput", "sampleRate", "eqEar", "eq", "crossfeed", "tube", "stereoWidth", "replaygain",
                "crossfade", "folders", "rescan", "checkCard", "format", "playThrough", "resume", "brightness", "led",
                "background", "accentHue", "accentOff", "bootLogo", "clock", "batteryPercent", "statusVolume",
                "saverMode", "screenLock", "saverLyricsScene", "saverBlur", "quickplay", "artistPhoto", "navBar",
                "navOrder", "navButton", "gestures", "lyricsStyle", "noSyncedLyrics", "screenOffSeconds", "sleep",
                "idleShutdownMinutes", "chargeLimit", "chargeSpeed", "lockKnob", "screenOffKeys", "fourthKey",
                "inlineRemote", "usbMode", "usbFeedback", "usbOutput", "usbStorage", "usbDebug", "wifi", "webui",
                "streaming", "dateTime", "companion", "companionPair", "scrobble", "about", "btCodec",
            ),
        )
        for ((b, want) in pinned) assertEquals(b, want, device(b).rows.map { it.key })
    }

    @Test
    fun pivotsAsFuneos032080031() {
        val screens = listOf("saverMode", "screenLock", "saverLyricsScene", "saverBlur", "quickplay", "artistPhoto", "navBar", "navOrder", "navButton", "gestures", "lyricsStyle")
        for (b in listOf("ap80", "v1", "r1")) {
            val d = Device(Options(Board.of(b), companion = true, services = listOf(SvcInfo("tidal", "TIDAL", listOf("client_id"), true))), Library.synthetic()) { t }
            ok(req(d, Msg.SET, Req.set("navBar=on\n")))
            val out = Sink()
            d.greet(out)
            val rows = out.of(Msg.SCHEMA).map { Schema.from(it) }.flatMap { it.rows }
            fun on(p: String) = rows.filter { it.pivot == p }.map { it.key }
            assertEquals(b, listOf("output", "effects", "library", "display", "screens", "power", "connect", "system", "bluetooth"), rows.map { it.pivot }.distinct())
            assertEquals(b, screens, on("screens"))
            val usb = if (b == "ap80") listOf("usbMode", "usbStorage") else listOf("usbMode", "usbFeedback", "usbOutput", "usbStorage", "usbDebug", "wifi", "webui", "streaming")
            assertEquals(b, usb, on("connect"))
            assertEquals(b, listOf("dateTime", "companion", "companionPair", "scrobble", "about"), on("system"))
            val power = on("power")
            val settings = Settings.from(out.of(Msg.SETTINGS).single()).text.lines()
            assertTrue(b, rows.none { it.key == "swapTrackKeys" })
            assertTrue(b, settings.none { it.startsWith("swapTrackKeys=") })
            assertEquals(b, listOf("swapTrackKeys"), fail(req(d, Msg.SET, Req.set("swapTrackKeys=on\n"))).refused)
            if (b == "r1") {
                assertEquals(power.indexOf("screenOffKeys") + 1, power.indexOf("fourthKey"))
                assertEquals(power.indexOf("fourthKey") + 1, power.indexOf("inlineRemote"))
                assertTrue("fourthKey=play" in settings)
                val set = Sink()
                assertEquals(listOf("fourthKey"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("fourthKey=previous\n"), set)))).kept)
                assertTrue("fourthKey=previous" in Settings.from(set.of(Msg.SETTINGS).single()).text.lines())
            } else {
                assertTrue(b, rows.none { it.key == "fourthKey" })
                assertTrue(b, settings.none { it.startsWith("fourthKey=") })
                assertEquals(b, listOf("fourthKey"), fail(req(d, Msg.SET, Req.set("fourthKey=previous\n"))).refused)
            }
        }
    }

    @Test
    fun playThroughPlaylistNeedsTheCardsPick() {
        fun settings(d: Device) = Settings.from(Sink().also { d.greet(it) }.of(Msg.SETTINGS).single()).text.lines()
        fun kept(d: Device, text: String): SetReply = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set(text)))))
        for (b in listOf("ap80", "v1", "r1")) {
            val none = Device(Options(Board.of(b)), Library.synthetic()) { t }
            val f = fail(req(none, Msg.SET, Req.set("playThrough=playlist\n")))
            assertEquals(b, Err.refused, f.code)
            assertEquals(b, listOf("playThrough"), f.refused)
            assertTrue(b, "playThrough=off" in settings(none))
            assertEquals(b, listOf("playThrough"), kept(none, "playThrough=library\n").kept)
            assertTrue(b, "playThrough=library" in settings(none))
            val picked = Device(Options(Board.of(b), through = "favorites"), Library.synthetic()) { t }
            assertEquals(b, listOf("playThrough"), kept(picked, "playThrough=playlist\n").kept)
            assertTrue(b, "playThrough=playlist" in settings(picked))
            val both = Device(Options(Board.of(b), through = "favorites"), Library.synthetic()) { t }
            val r = kept(both, "playThrough=playlist\nnoSuchKey=on\n")
            assertEquals(b, listOf("playThrough"), r.kept)
            assertEquals(b, listOf("noSuchKey"), r.refused)
            val out = Device(Options(Board.of(b), Faults(listOf("card-seq=out:600000,ready")), through = "favorites"), Library.synthetic()) { t }
            out.greet(Sink())
            val g = fail(req(out, Msg.SET, Req.set("playThrough=playlist\n")))
            assertEquals(b, Err.refused, g.code)
            assertEquals(b, listOf("playThrough"), g.refused)
        }
    }

    @Test
    fun conditionedRowsComeAndGoWithANewRev() {
        val d = device("v1")
        val out = Sink()
        d.greet(out)
        val rev = Schema.from(out.of(Msg.SCHEMA).last()).rev
        assertTrue(d.schemaRows().none { it.key == "navOrder" || it.key == "navButton" })
        ok(req(d, Msg.SET, Req.set("navBar=on\n"), out))
        assertTrue("navOrder=backLeft" in Settings.from(out.of(Msg.SETTINGS).last()).text.lines())
        out.frames.clear()
        d.tick(out)
        val pages = out.of(Msg.SCHEMA).map { Schema.from(it) }
        assertTrue(pages.isNotEmpty() && pages.all { it.rev == rev!! + 1 })
        val screens = pages.flatMap { it.rows }.filter { it.pivot == "screens" }.map { it.key }
        assertEquals(screens.indexOf("navBar") + 1, screens.indexOf("navOrder"))
        assertEquals(screens.indexOf("navBar") + 2, screens.indexOf("navButton"))
        out.frames.clear()
        d.tick(out)
        assertTrue(out.of(Msg.SCHEMA).isEmpty())
        ok(req(d, Msg.SET, Req.set("navBar=off\n"), out))
        d.tick(out)
        assertTrue(d.schemaRows().none { it.key in setOf("navOrder", "navButton", "companionPair") })
        assertTrue(d.schemaRows().any { it.key == "outputPriority" })
        val pair = Device(Options(Board.of("v1"), companion = true), Library.synthetic()) { t }
        assertTrue(pair.schemaRows().any { it.key == "companionPair" })
    }

    @Test
    fun liveWordsMoveTheRevOnlyWhenTheyChange() {
        val d = device("v1")
        val out = Sink()
        d.greet(out)
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.clock, unixS = 1767225600, zoneS = 0), out))
        out.frames.clear()
        d.tick(out)
        val first = out.of(Msg.SCHEMA).map { Schema.from(it) }
        assertEquals(listOf("2026-01-01 00:00"), first.flatMap { it.rows }.single { it.key == "dateTime" }.words)
        val rev = first.last().rev!!
        out.frames.clear()
        t += 59_000
        d.tick(out)
        assertTrue(out.of(Msg.SCHEMA).isEmpty())
        t += 1_000
        d.tick(out)
        val next = out.of(Msg.SCHEMA).map { Schema.from(it) }
        assertEquals(rev + 1, next.last().rev)
        assertEquals(listOf("2026-01-01 00:01"), next.flatMap { it.rows }.single { it.key == "dateTime" }.words)
        assertEquals(listOf("${Library.synthetic().tracks.size} SONGS"), d.schemaRows().single { it.key == "rescan" }.words)
        assertEquals(listOf("sim.v1"), d.schemaRows().single { it.key == "about" }.words)
        assertEquals(emptyList<String>(), d.schemaRows().single { it.key == "folders" }.words)
    }

    @Test
    fun aRescanShowsScanningUntilItEnds() {
        val d = device("v1", "scan-ms=2000")
        val out = Sink()
        d.greet(out)
        val rev = Schema.from(out.of(Msg.SCHEMA).last()).rev!!
        ok(req(d, Msg.ACTION, Req.action(Enums.ActionCmd.rescan)))
        out.frames.clear()
        d.tick(out)
        val scanning = out.of(Msg.SCHEMA).map { Schema.from(it) }
        assertEquals(rev + 1, scanning.last().rev)
        assertEquals(listOf("SCANNING"), scanning.flatMap { it.rows }.single { it.key == "rescan" }.words)
        out.frames.clear()
        t += 2_000
        d.tick(out)
        val done = out.of(Msg.SCHEMA).map { Schema.from(it) }
        assertEquals(rev + 2, done.last().rev)
        assertEquals(listOf("${Library.synthetic().tracks.size} SONGS"), done.flatMap { it.rows }.single { it.key == "rescan" }.words)
        assertEquals(listOf("${Library.synthetic().tracks.size} SONGS"), device("v1").also { ok(req(it, Msg.ACTION, Req.action(Enums.ActionCmd.rescan))) }.schemaRows().single { it.key == "rescan" }.words)
    }

    @Test
    fun everyConnectionGetsTheNewSchema() {
        val d = device("v1")
        val a = Sink()
        val b = Sink()
        d.greet(a)
        d.greet(b)
        val rev = Schema.from(a.of(Msg.SCHEMA).last()).rev!!
        ok(req(d, Msg.SET, Req.set("navBar=on\n"), a))
        a.frames.clear()
        b.frames.clear()
        d.tick(a)
        d.tick(b)
        assertEquals(rev + 1, Schema.from(a.of(Msg.SCHEMA).last()).rev)
        assertEquals(rev + 1, Schema.from(b.of(Msg.SCHEMA).last()).rev)
        assertTrue(b.of(Msg.SCHEMA).map { Schema.from(it) }.flatMap { it.rows }.any { it.key == "navOrder" })
        b.frames.clear()
        d.tick(b)
        assertTrue(b.of(Msg.SCHEMA).isEmpty())
    }

    @Test
    fun rowsOffAndTheHeadsetValue() {
        val off = device("v1", "rows-off=checkCard+usbStorage", "rows-off=wifi")
        assertTrue(off.schemaRows().none { it.key in setOf("checkCard", "usbStorage", "wifi") })
        val d = device("v1")
        assertTrue(d.schemaRows().none { it.key == "output" })
        assertEquals(listOf("JACK"), d.schemaRows().single { it.key == "usbOutput" }.words)
        val h = Device(Options(Board.of("v1"), headset = true), Library.synthetic()) { t }
        assertEquals(listOf("headphones", "bluetooth"), h.schemaRows().single { it.key == "usbOutput" }.values)
    }

    @Test
    fun anR1HasTheClearedUsbRowsAndNamesItsUpdate() {
        val d = device("r1")
        val hello = d.helloReply()
        assertEquals("r1", hello.board)
        assertEquals(480 to 800, hello.screenW to hello.screenH)
        val usb = d.schemaRows().single { it.key == "usbMode" }
        assertEquals(listOf("prompt", "storage", "dock", "audio", "mtp"), usb.values)
        assertTrue(Enums.RowFlag.readOnly !in usb.flags)
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.usbMode, "storage")))
        assertTrue(d.schemaRows().map { it.key }.containsAll(listOf("usbFeedback", "usbOutput", "wifi", "outputGain", "bootLogo")))
        assertTrue(d.schemaRows().none { it.key in setOf("whenIdle", "scale", "streaming") })
        assertEquals(5, d.rows.single { it.key == "digitalFilter" }.values.size)
        assertTrue(d.schemaRows().none { it.key == "size" } && d.schemaRows().any { it.key == "usbDebug" } && d.schemaRows().any { it.key == "led" } && d.schemaRows().any { it.key == "chargeLimit" })
        assertEquals(listOf("prompt", "storage", "dock", "audio", "mtp"), device("v1").rows.single { it.key == "usbMode" }.values)
        assertEquals(listOf("prompt", "storage", "dock", "audio"), device("ap80").rows.single { it.key == "usbMode" }.values)
    }
    @Test
    fun crossfeedBrightnessAndArtistPhotoRowsOnEveryBoard() {
        for ((b, bright) in listOf("ap80" to "55", "v1" to "35", "r1" to "35")) {
            val d = device(b)
            val keys = d.rows.map { it.key }
            assertEquals(keys.indexOf("eq") + 1, keys.indexOf("crossfeed"))
            assertEquals("brightness", d.schemaRows().first { it.pivot == "display" }.key)
            val screens = d.schemaRows().filter { it.pivot == "screens" }.map { it.key }
            assertEquals(screens.indexOf("artistPhoto") + 1, screens.indexOf("navBar"))
            assertEquals(listOf("navBar", "gestures", "lyricsStyle"), screens.takeLast(3))
            val xf = d.rows.first { it.key == "crossfeed" }
            assertEquals(Enums.RowKind.choice, xf.kind)
            assertEquals(listOf("off", "default", "chuMoy", "janMeier"), xf.values)
            assertEquals(listOf("OFF", "DEFAULT", "CHU MOY", "JAN MEIER"), xf.words)
            val br = d.rows.first { it.key == "brightness" }
            assertEquals(Enums.RowKind.steps, br.kind)
            assertEquals((10..100 step 5).map { it.toString() }, br.values)
            assertEquals((10..100 step 5).map { "$it%" }, br.words)
            assertEquals(Enums.RowKind.toggle, d.rows.first { it.key == "artistPhoto" }.kind)
            val out = Sink()
            d.greet(out)
            val text = Settings.from(out.of(Msg.SETTINGS).single()).text.lines()
            assertTrue("crossfeed=off" in text && "brightness=$bright" in text && "artistPhoto=on" in text)
            val set = Sink()
            val r = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("crossfeed=chuMoy\nbrightness=72\nartistPhoto=off\n"), set))))
            assertEquals(listOf("crossfeed", "brightness", "artistPhoto"), r.kept)
            val s = Settings.from(set.of(Msg.SETTINGS).single()).text.lines()
            assertTrue("crossfeed=chuMoy" in s && "brightness=70" in s && "artistPhoto=off" in s)
            assertEquals(listOf("crossfeed"), fail(req(d, Msg.SET, Req.set("crossfeed=bs2b\n"))).refused)
        }
    }
    @Test
    fun saverRowsAndTheNewOutputRowsOnEveryBoard() {
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            val keys = d.rows.map { it.key }
            assertEquals(keys.indexOf("saverMode") + 1, keys.indexOf("screenLock"))
            assertEquals(keys.indexOf("screenLock") + 1, keys.indexOf("saverLyricsScene"))
            assertEquals(keys.indexOf("saverLyricsScene") + 1, keys.indexOf("saverBlur"))
            assertEquals(keys.indexOf("saverBlur") + 1, keys.indexOf("quickplay"))
            val scene = d.rows.first { it.key == "saverLyricsScene" }
            assertEquals(listOf("screens", "LYRICS SCENE", listOf("off", "on"), listOf("OFF", "ON")), listOf(scene.pivot, scene.label, scene.values, scene.words))
            assertEquals(Enums.RowKind.toggle, scene.kind)
            assertTrue(scene.flags.isEmpty())
            assertEquals(keys.indexOf("crossfeed") + 1, keys.indexOf("tube"))
            assertEquals(keys.indexOf("tube") + 1, keys.indexOf("stereoWidth"))
            assertEquals("LOCKSCREEN", d.rows.first { it.key == "screenLock" }.label)
            val row = d.rows.first { it.key == "saverBlur" }
            assertEquals("screens", row.pivot)
            assertEquals(Enums.RowKind.toggle, row.kind)
            assertEquals("SAVER BLUR", row.label)
            assertEquals(listOf("off", "on"), row.values)
            assertTrue(row.flags.isEmpty())
            assertEquals(listOf("OFF", "50%", "75%", "125%", "150%", "200%"), d.rows.first { it.key == "stereoWidth" }.words)
            assertEquals(listOf("OFF", "ON"), d.rows.first { it.key == "scrobble" }.words)
            val out = Sink()
            d.greet(out)
            val text = Settings.from(out.of(Msg.SETTINGS).single()).text.lines()
            assertTrue("saverBlur=off" in text && "screenLock=off" in text && "tube=off" in text && "stereoWidth=off" in text && "scrobble=on" in text)
            assertTrue(text.none { it.startsWith("saverDelay=") || it.startsWith("saverLyrics=") || it.startsWith("saverDrift=") })
            assertTrue("saverLyricsScene=off" in text)
            val set = Sink()
            val r = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("saverBlur=on\nstereoWidth=150\n"), set))))
            assertEquals(listOf("saverBlur", "stereoWidth"), r.kept)
            assertTrue("saverBlur=on" in Settings.from(set.of(Msg.SETTINGS).single()).text.lines())
            assertEquals(listOf("saverBlur"), fail(req(d, Msg.SET, Req.set("saverBlur=yes\n"))).refused)
        }
    }

    @Test
    fun backgroundGesturesAndLyricsRowsStartAtTheUnitsDefaults() {
        fun settings(out: Sink) = Settings.from(out.of(Msg.SETTINGS).last()).text.lines()
        fun screens(d: Device) = d.schemaRows().filter { it.pivot == "screens" }.mapNotNull { it.key }
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            val text = settings(Sink().also { d.greet(it) })
            assertTrue(b, "gestures=off" in text && "lyricsStyle=text" in text && "scrobble=on" in text)
            assertEquals(b, b != "ap80", "background=gray" in text)
            assertTrue(b, "noSyncedLyrics" !in screens(d) && text.none { it.startsWith("noSyncedLyrics=") })
            assertTrue(b, "noSyncedLyrics=saver" in settings(Sink().also { ok(req(d, Msg.SET, Req.set("lyricsStyle=mv\n"), it)) }))
            assertEquals(b, screens(d).indexOf("lyricsStyle") + 1, screens(d).indexOf("noSyncedLyrics"))
        }
        val v1 = device("v1")
        assertTrue("background=black" in settings(Sink().also { ok(req(v1, Msg.SET, Req.set("background=black\n"), it)) }))
        assertEquals(listOf("background"), fail(req(device("ap80"), Msg.SET, Req.set("background=black\n"))).refused)
    }

    @Test
    fun accentOffIsAToggleBesideTheHue() {
        fun settings(out: Sink) = Settings.from(out.of(Msg.SETTINGS).last()).text.lines()
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            val keys = d.rows.map { it.key }
            assertEquals(b, keys.indexOf("accentHue") + 1, keys.indexOf("accentOff"))
            val row = d.rows.first { it.key == "accentOff" }
            assertEquals(b, Enums.RowKind.toggle, row.kind)
            assertEquals(b, listOf("off", "on"), row.values)
            val hue = "accentHue=${Tok.accent_hueDefault.toInt()}"
            val out = Sink()
            d.greet(out)
            val first = Settings.from(out.of(Msg.SETTINGS).single()).text.lines()
            assertTrue(b, "accentOff=off" in first && hue in first)
            val on = Sink()
            assertEquals(b, listOf("accentOff"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("accentOff=on\n"), on)))).kept)
            assertTrue(b, "accentOff=on" in settings(on) && hue in settings(on))
            val step = Sink()
            assertEquals(b, listOf("accentHue"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("accentHue=90\n"), step)))).kept)
            assertTrue(b, "accentOff=on" in settings(step) && "accentHue=90" in settings(step))
            assertEquals(b, listOf("accentOff"), fail(req(d, Msg.SET, Req.set("accentOff=yes\n"))).refused)
        }
    }

    @Test
    fun saverOffKeepsTheScreensRowsAndSaverBlurLands() {
        fun settings(out: Sink) = Settings.from(out.of(Msg.SETTINGS).last()).text.lines()
        fun keys(d: Device) = Sink().also { d.greet(it) }.of(Msg.SCHEMA).map { Schema.from(it) }.flatMap { it.rows }.mapNotNull { it.key }
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            val off = Sink()
            assertEquals(b, listOf("saverMode"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("saverMode=off\n"), off)))).kept)
            val text = settings(off)
            assertTrue(b, "saverMode=off" in text && "saverSeconds=0" in text)
            val shown = keys(d)
            assertEquals(b, shown.indexOf("saverMode") + 1, shown.indexOf("screenLock"))
            assertEquals(b, shown.indexOf("screenLock") + 1, shown.indexOf("saverLyricsScene"))
            assertEquals(b, shown.indexOf("saverLyricsScene") + 1, shown.indexOf("saverBlur"))
            val blur = Sink()
            assertEquals(b, listOf("saverBlur"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("saverBlur=on\n"), blur)))).kept)
            assertTrue(b, "saverBlur=on" in settings(blur))
            assertEquals(b, listOf("navOrder"), fail(req(d, Msg.SET, Req.set("navOrder=backRight\n"))).refused)
            val on = Sink()
            ok(req(d, Msg.SET, Req.set("saverMode=charge\n"), on))
            assertTrue(b, "saverMode=charge" in settings(on) && "saverSeconds=10" in settings(on))
            for (v in listOf("10", "30")) {
                val screen = Sink()
                ok(req(d, Msg.SET, Req.set("screenOffSeconds=$v\n"), screen))
                assertTrue("$b $v", "screenOffSeconds=$v" in settings(screen))
            }
        }
    }

    @Test
    fun theScreensRowsHoldAtEverySaverAndLockValue() {
        val screens = listOf("saverMode", "screenLock", "saverLyricsScene", "saverBlur", "quickplay", "artistPhoto", "navBar", "gestures", "lyricsStyle")
        fun settings(out: Sink) = Settings.from(out.of(Msg.SETTINGS).last()).text.lines()
        fun keys(d: Device) = Sink().also { d.greet(it) }.of(Msg.SCHEMA).map { Schema.from(it) }.flatMap { it.rows }.filter { it.pivot == "screens" }.mapNotNull { it.key }
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            for (mode in listOf("off", "on", "charge")) for (lock in listOf("off", "on")) {
                val out = Sink().also { ok(req(d, Msg.SET, Req.set("saverMode=$mode\nscreenLock=$lock\n"), it)) }
                assertEquals("$b $mode $lock", screens, keys(d))
                assertTrue("$b $mode $lock", "screenLock=$lock" in settings(out) && "saverBlur=off" in settings(out))
            }
            assertEquals(b, listOf("screenLock"), fail(req(d, Msg.SET, Req.set("screenLock=yes\n"))).refused)
        }
    }

    @Test
    fun aConditionWithTwoClausesShowsWhenEitherHolds() {
        val d = Device(Options(Board("ap80", 360, 480, 360, 480, "schema-orwhen.txt", false)), Library.synthetic()) { t }
        fun shown() = d.schemaRows().mapNotNull { it.key }
        assertEquals("quickplay=off|navBar!=off", d.conditionOf("artistPhoto"))
        assertEquals("navBar=on", d.conditionOf("statusVolume"))
        assertEquals(listOf("quickplay", "navBar", "batteryPercent"), shown())
        ok(req(d, Msg.SET, Req.set("quickplay=off\n")))
        assertTrue("artistPhoto" in shown())
        ok(req(d, Msg.SET, Req.set("quickplay=on\nnavBar=on\n")))
        assertTrue("artistPhoto" in shown() && "statusVolume" in shown())
        ok(req(d, Msg.SET, Req.set("navBar=off\n")))
        assertFalse("artistPhoto" in shown() || "statusVolume" in shown())
    }

    @Test
    fun anEmptyClauseInAConditionIsRefusedAtLoad() {
        val e = assertThrows(IllegalArgumentException::class.java) { Device(Options(Board("ap80", 360, 480, 360, 480, "schema-emptyclause.txt", false)), Library.synthetic()) { t } }
        assertEquals("empty clause in when of artistPhoto: quickplay=off||navBar=on", e.message)
    }

    @Test
    fun theOldSaverSecondsKeyIsMappedAsTheDeviceDoes() {
        fun settings(out: Sink) = Settings.from(out.of(Msg.SETTINGS).last()).text.lines()
        fun set(d: Device, text: String, out: Sink) = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set(text), out)))).kept
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            assertEquals(b, listOf("saverMode"), fail(req(d, Msg.SET, Req.set("saverMode=maybe\n"))).refused)
            assertEquals(b, listOf("saverMode", "saverSeconds"), fail(req(d, Msg.SET, Req.set("saverMode=maybe\nsaverSeconds=30\n"))).refused)
            val off = Sink()
            assertEquals(b, listOf("saverSeconds", "saverMode"), set(d, "saverSeconds=0\n", off))
            assertTrue(b, "saverMode=off" in settings(off) && "saverSeconds=0" in settings(off))
            val on = Sink()
            assertEquals(b, listOf("saverSeconds", "saverMode"), set(d, "saverSeconds=30\n", on))
            assertTrue(b, "saverMode=on" in settings(on) && "saverSeconds=10" in settings(on))
            val snap = Sink()
            assertEquals(b, listOf("saverSeconds"), set(d, "saverSeconds=40\n", snap))
            assertTrue(b, "saverMode=on" in settings(snap) && "saverSeconds=10" in settings(snap))
            val tie = Sink()
            assertEquals(b, listOf("saverSeconds", "saverMode"), set(d, "saverSeconds=5\n", tie))
            assertTrue(b, "saverMode=off" in settings(tie) && "saverSeconds=0" in settings(tie))
            val six = Sink()
            assertEquals(b, listOf("saverSeconds", "saverMode"), set(d, "saverSeconds=6\n", six))
            assertTrue(b, "saverMode=on" in settings(six) && "saverSeconds=10" in settings(six))
        }
    }

    @Test
    fun theOldSaverSecondsKeyAtChargeKeepsCharge() {
        fun settings(out: Sink) = Settings.from(out.of(Msg.SETTINGS).last()).text.lines()
        fun set(d: Device, text: String, out: Sink) = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set(text), out)))).kept
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            ok(req(d, Msg.SET, Req.set("saverMode=charge\n")))
            val charge = Sink()
            assertEquals(b, listOf("saverSeconds"), set(d, "saverSeconds=60\n", charge))
            assertTrue(b, "saverMode=charge" in settings(charge) && "saverSeconds=10" in settings(charge))
            val off = Sink()
            assertEquals(b, listOf("saverSeconds", "saverMode"), set(d, "saverSeconds=0\n", off))
            assertTrue(b, "saverMode=off" in settings(off))
        }
    }

    @Test
    fun saverBlurIsAToggleBelowLockscreen() {
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            val keys = d.rows.map { it.key }
            assertEquals(b, keys.indexOf("screenLock") + 1, keys.indexOf("saverLyricsScene"))
            assertEquals(b, keys.indexOf("saverLyricsScene") + 1, keys.indexOf("saverBlur"))
            assertEquals(b, keys.indexOf("saverBlur") + 1, keys.indexOf("quickplay"))
            assertEquals(b, null, d.conditionOf("screenLock"))
            assertEquals(b, null, d.conditionOf("saverBlur"))
            val out = Sink()
            d.greet(out)
            assertTrue(b, "saverBlur=off" in Settings.from(out.of(Msg.SETTINGS).single()).text.lines())
            assertEquals(b, listOf("saverBlur"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("saverBlur=on\n"))))).kept)
        }
    }

    @Test
    fun theRemovedSaverKeysAreRefused() {
        for (b in listOf("ap80", "v1", "r1")) {
            val d = device(b)
            for (kv in listOf("saverDelay=30", "saverLyrics=on", "saverDrift=on")) {
                val f = fail(req(d, Msg.SET, Req.set("$kv\n")))
                assertEquals("$b $kv", Err.refused, f.code)
                assertEquals("$b $kv", listOf(kv.substringBefore('=')), f.refused)
            }
            val r = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("saverDelay=30\nquickplay=off\n")))))
            assertEquals(b, listOf("quickplay"), r.kept)
            assertEquals(b, listOf("saverDelay"), r.refused)
        }
    }

    @Test
    fun aSchemaWithNoSaverRowSendsNoSaverSeconds() {
        val d = Device(Options(Board("ap80", 360, 480, 360, 480, "schema-sleepmin.txt", false)), Library.synthetic()) { t }
        val out = Sink()
        d.greet(out)
        assertTrue(Settings.from(out.of(Msg.SETTINGS).single()).text.lines().none { it.startsWith("saverSeconds=") })
    }

    @Test
    fun boardRowsFollowTheBoardFlags() {
        val v1 = device("v1")
        val ap80 = device("ap80")
        val r1 = device("r1")
        for (d in listOf(v1, r1)) {
            assertTrue(d.rows.none { it.key == "size" || it.key == "scale" })
            val debug = d.rows.first { it.key == "usbDebug" }
            assertEquals(listOf("connect", "USB DEBUGGING", listOf("off", "on"), listOf("OFF", "ON")), listOf(debug.pivot, debug.label, debug.values, debug.words))
            assertEquals(Enums.RowKind.toggle, debug.kind)
            assertEquals(listOf(Enums.RowFlag.readOnly, Enums.RowFlag.boardOnly), debug.flags)
            val keys = d.rows.map { it.key }
            assertEquals(keys.indexOf("usbStorage") + 1, keys.indexOf("usbDebug"))
            assertEquals(keys.indexOf("usbDebug") + 1, keys.indexOf("wifi"))
        }
        val wifi = v1.rows.first { it.key == "wifi" }
        assertEquals(Enums.RowKind.info, wifi.kind)
        assertEquals(listOf(Enums.RowFlag.readOnly, Enums.RowFlag.boardOnly), wifi.flags)
        assertTrue(ap80.rows.any { it.key == "scale" } && ap80.rows.none { it.key == "size" || it.key == "wifi" || it.key == "usbDebug" })
        assertTrue(ap80.rows.none { it.key in setOf("whenIdle", "chargeLimit", "led", "dsdOutput", "outputGain", "usbFeedback", "usbOutput") })
        assertTrue(v1.rows.map { it.key }.containsAll(listOf("chargeLimit", "led", "dsdOutput", "outputGain", "usbFeedback", "usbOutput")))
        for (d in listOf(v1, r1)) assertTrue(d.rows.none { it.key == "whenIdle" || it.key == "autoNowPlaying" })
        for (d in listOf(v1, ap80, r1)) assertTrue(d.rows.none { it.key in setOf("btCodecHeadphones", "binary", "track", "pcm", "update", "exportSettings", "importSettings", "keyboardTest") })
        val out = Sink()
        v1.greet(out)
        assertTrue("usbDebug=off" in Settings.from(out.of(Msg.SETTINGS).single()).text.lines())
        assertEquals(listOf("usbDebug"), fail(req(v1, Msg.SET, Req.set("usbDebug=on\n"))).refused)
    }
    private fun pref(d: Device, key: String): String? {
        val out = Sink()
        d.greet(out)
        return Settings.from(out.of(Msg.SETTINGS).last()).text.lines().firstOrNull { it.startsWith("$key=") }?.substringAfter('=')
    }

    private val tidal = listOf(SvcInfo("tidal", "TIDAL", listOf("client_id"), true))

    @Test
    fun priorityDropsNewestWithoutAJackSwitch() {
        assertEquals(listOf("headphones", "bluetooth"), device("v1").schemaRows().single { it.key == "outputPriority" }.values)
        for (b in listOf("ap80", "r1")) assertEquals(b, listOf("newest", "headphones", "bluetooth"), device(b).schemaRows().single { it.key == "outputPriority" }.values)
    }

    @Test
    fun bootLogoOnTheV1AndR1AndPictureIsRefused() {
        assertTrue(device("ap80").schemaRows().none { it.key == "bootLogo" })
        for (b in listOf("v1", "r1")) {
            val d = device(b)
            val logo = d.schemaRows().single { it.key == "bootLogo" }
            assertEquals(b, listOf("fune", "picture"), logo.values)
            assertEquals(b, listOf("FUNE", "PICTURE"), logo.words)
            assertEquals("fune", pref(d, "bootLogo"))
            assertEquals(listOf("bootLogo"), fail(req(d, Msg.SET, Req.set("bootLogo=picture\n"))).refused)
            assertEquals(listOf("bootLogo"), fail(req(d, Msg.SET, Req.set("bootLogo=stock\n"))).refused)
            assertEquals("fune", pref(d, "bootLogo"))
        }
    }

    @Test
    fun streamingShowsWithServicesAndOffRefusesTheKeys() {
        assertTrue(device("v1").schemaRows().none { it.key == "streaming" })
        assertTrue(Device(Options(Board.of("ap80"), services = tidal), Library.synthetic()) { t }.schemaRows().none { it.key == "streaming" })
        for (b in listOf("v1", "r1")) {
            val d = Device(Options(Board.of(b), services = tidal), Library.synthetic()) { t }
            assertTrue(b, d.schemaRows().any { it.key == "streaming" })
            assertEquals("on", pref(d, "streaming"))
            ok(req(d, Msg.SVC_KEYS, Req.svcKeys("tidal", listOf(SvcKey("client_id", "x")))))
            ok(req(d, Msg.SET, Req.set("streaming=off\n")))
            assertEquals(Err.off, fail(req(d, Msg.SVC_KEYS, Req.svcKeys("tidal", listOf(SvcKey("client_id", "x"))))).code)
        }
    }

    @Test
    fun theHeadphonesRoleListsBluetoothAndItsCodec() {
        val d = Device(Options(Board.of("v1"), btRole = Enums.BtRole.headphones), Library.synthetic()) { t }
        val bt = d.schemaRows().filter { it.pivot == "bluetooth" }
        assertEquals(listOf("btAudio", "btCodecHeadphones"), bt.map { it.key })
        assertEquals(listOf("auto", "ldac", "aptx", "aac", "sbc"), bt[1].values)
        assertEquals("on", pref(d, "btAudio"))
        assertEquals(Err.refused, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aac", role = Enums.BtRole.receiver))).code)
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "opus", role = Enums.BtRole.headphones))).code)
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "ldac", role = Enums.BtRole.headphones)))
        assertEquals("ldac", pref(d, "btCodecHeadphones"))
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aptx")))
        assertEquals("aptx", pref(d, "btCodecHeadphones"))
        val r = device("v1")
        assertEquals(listOf("btCodec"), r.schemaRows().filter { it.pivot == "bluetooth" }.map { it.key })
        assertEquals(Err.refused, fail(req(r, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aac", role = Enums.BtRole.headphones))).code)
        r.btRole = Enums.BtRole.headphones
        assertEquals(listOf("btAudio", "btCodecHeadphones"), r.schemaRows().filter { it.pivot == "bluetooth" }.map { it.key })
        assertEquals(Err.refused, fail(req(r, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aac", role = Enums.BtRole.receiver))).code)
    }

    @Test
    fun aMaxVolumeSetKeepsThePowerOnLevelAndAGainRaiseLowersIt() {
        val v = device("v1")
        ok(req(v, Msg.SET, Req.set("powerOnScale=50\n")))
        ok(req(v, Msg.SET, Req.set("maxVolume=50\n")))
        assertTrue(pref(v, "powerOnScale")!!.toInt() > 50)
        ok(req(v, Msg.SET, Req.set("maxVolume=100\npowerOnScale=50\n")))
        assertEquals("50", pref(v, "powerOnScale"))
        ok(req(v, Msg.SET, Req.set("outputGain=low\n")))
        assertEquals("50", pref(v, "powerOnScale"))
        ok(req(v, Msg.SET, Req.set("outputGain=high\n")))
        assertTrue(pref(v, "powerOnScale")!!.toInt() < 50)
        val a = device("ap80")
        ok(req(a, Msg.SET, Req.set("powerOnScale=50\n")))
        ok(req(a, Msg.SET, Req.set("maxVolume=60\n")))
        assertEquals("50", pref(a, "powerOnScale"))
    }

    @Test
    fun chargeSpeedFollowsChargeLimitOnV1AndR1() {
        assertTrue(device("ap80").schemaRows().none { it.key == "chargeSpeed" })
        for (b in listOf("v1", "r1")) {
            val d = device(b)
            val keys = d.schemaRows().map { it.key }
            assertEquals(b, keys.indexOf("chargeLimit") + 1, keys.indexOf("chargeSpeed"))
            val first = Sink()
            ok(req(d, Msg.SET, Req.set("lockKnob=on\n"), first))
            assertTrue(b, "chargeSpeed=normal" in Settings.from(first.of(Msg.SETTINGS).single()).text.lines())
            val out = Sink()
            assertEquals(b, listOf("chargeSpeed"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("chargeSpeed=300\n"), out)))).kept)
            assertTrue(b, "chargeSpeed=300" in Settings.from(out.of(Msg.SETTINGS).single()).text.lines())
            for (w in listOf("700", "780", "fast", "300 MA")) assertEquals("$b $w", listOf("chargeSpeed"), fail(req(d, Msg.SET, Req.set("chargeSpeed=$w\n"))).refused)
            val kept = Sink()
            ok(req(d, Msg.SET, Req.set("lockKnob=off\n"), kept))
            assertTrue(b, "chargeSpeed=300" in Settings.from(kept.of(Msg.SETTINGS).single()).text.lines())
            val back = Sink()
            ok(req(d, Msg.SET, Req.set("chargeSpeed=normal\n"), back))
            assertTrue(b, "chargeSpeed=normal" in Settings.from(back.of(Msg.SETTINGS).single()).text.lines())
        }
    }

    @Test
    fun aRowTheSimDoesNotSendRefusesItsSet() {
        val d = device("v1", "rows-off=chargeSpeed")
        assertTrue(d.schemaRows().none { it.key == "chargeSpeed" })
        assertEquals(listOf("chargeSpeed"), fail(req(d, Msg.SET, Req.set("chargeSpeed=300\n"))).refused)
        assertEquals(listOf("streaming"), fail(req(device("v1"), Msg.SET, Req.set("streaming=off\n"))).refused)
        assertEquals(listOf("navOrder"), fail(req(device("v1"), Msg.SET, Req.set("navOrder=backRight\n"))).refused)
        val n = device("v1")
        val r = SetReply.from(Node.decode("SET.reply", ok(req(n, Msg.SET, Req.set("navBar=on\nnavOrder=backRight\n")))))
        assertEquals(listOf("navBar"), r.kept)
        assertEquals(listOf("navOrder"), r.refused)
    }

    @Test
    fun setMergesPlainRowsOnly() {
        val d = device()
        val out = Sink()
        val r = SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("balance=99\nvolumeStep=4\nclock=13h\nusbMode=dock\nbtRole=headphones\nsampleRate=1\n"), out))))
        assertEquals(listOf("balance", "volumeStep"), r.kept)
        assertEquals(listOf("clock", "usbMode", "btRole", "sampleRate"), r.refused)
        val s = Settings.from(out.of(Msg.SETTINGS).single())
        assertEquals(r.rev, s.rev)
        assertTrue("balance=20" in s.text.lines())
        assertTrue("volumeStep=5" in s.text.lines())
        assertTrue("clock=24h" in s.text.lines())
        assertTrue("usbMode=prompt" in s.text.lines())
        val hue = Sink()
        ok(req(d, Msg.SET, Req.set("accentHue=237\n"), hue))
        assertTrue("accentHue=240" in Settings.from(hue.of(Msg.SETTINGS).single()).text.lines())
        val top = Sink()
        ok(req(d, Msg.SET, Req.set("accentHue=359\n"), top))
        assertTrue("accentHue=0" in Settings.from(top.of(Msg.SETTINGS).single()).text.lines())
        val none = fail(req(d, Msg.SET, Req.set("companion=on\n")))
        assertEquals(Err.refused, none.code)
        assertEquals(listOf("companion"), none.refused)
    }

    @Test
    fun draftPendingAnswersAUsbModePickPendingAndKeepsTheMode() {
        val d = device("v1", "draftpending")
        val out = Sink()
        val reply = DraftReply.from(Node.decode("DRAFT.reply", ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.usbMode, "storage"), out))))
        assertEquals(Enums.DraftStatus.pending, reply.status)
        assertTrue(out.of(Msg.SETTINGS).isEmpty())
        val after = Sink()
        d.greet(after)
        assertTrue("usbMode=prompt" in Settings.from(after.of(Msg.SETTINGS).last()).text.lines())
        val codec = DraftReply.from(Node.decode("DRAFT.reply", ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aptx", Enums.BtRole.receiver)))))
        assertEquals(Enums.DraftStatus.done, codec.status)
    }

    @Test
    fun theUsbConfirmsCloseTakesOrKeepsTheAskedModeAtTheNextRev() {
        val d = device("v1", "draftpending")
        fun close(accept: Boolean) = Sink().also { d.usbConfirm(accept, it) }.of(Msg.SETTINGS).map { Settings.from(it) }
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.usbMode, "audio")))
        val rev = d.settingsRev
        val taken = close(true).single()
        assertEquals(rev + 1, taken.rev)
        assertTrue("usbMode=audio" in taken.text.lines())
        assertTrue(close(true).isEmpty())
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.usbMode, "storage")))
        val declined = close(false).single()
        assertEquals(rev + 2, declined.rev)
        assertTrue("usbMode=audio" in declined.text.lines())
        val entered = Sink().also { d.usbEnter("prompt", it) }.of(Msg.SETTINGS).map { Settings.from(it) }.single()
        assertEquals(rev + 3, entered.rev)
        assertTrue("usbMode=prompt" in entered.text.lines())
    }

    @Test
    fun draftRowsGoThroughDraft() {
        val d = device()
        val out = Sink()
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aac", Enums.BtRole.receiver), out))
        assertTrue("btCodec=aac" in Settings.from(out.of(Msg.SETTINGS).last()).text.lines())
        assertEquals(Err.refused, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "ldac", Enums.BtRole.headphones))).code)
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "ldac", Enums.BtRole.receiver))).code)
        val v1 = device("v1")
        ok(req(v1, Msg.DRAFT, Req.draft(Enums.DraftKind.btCodec, "aptx", Enums.BtRole.receiver)))
        ok(req(v1, Msg.DRAFT, Req.draft(Enums.DraftKind.usbMode, "mtp")))
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.usbMode, "mtp"))).code)
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.clock, unixS = -86400, zoneS = -18000))).code)
        val sleep = Sink()
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 30), sleep))
        assertEquals(1800L, State.from(sleep.of(Msg.STATE).last()).sleepLeftS)
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 37), sleep))
        assertEquals(2220L, State.from(sleep.of(Msg.STATE).last()).sleepLeftS)
        ok(req(v1, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 999), sleep))
        assertEquals(59940L, State.from(sleep.of(Msg.STATE).last()).sleepLeftS)
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 1000))).code)
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = -1))).code)
    }
    @Test
    fun draftSleepTakesTheRowMin() {
        val d = Device(Options(Board("ap80", 360, 480, 360, 480, "schema-sleepmin.txt", false)), Library.synthetic()) { t }
        assertEquals(Err.badValue, fail(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 4))).code)
        val out = Sink()
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 5), out))
        assertEquals(300L, State.from(out.of(Msg.STATE).last()).sleepLeftS)
    }

    @Test
    fun aBoardWithoutTheVolumeRowsGreetsAndAnswersASet() {
        val d = Device(Options(Board("ap80", 360, 480, 360, 480, "schema-novolume.txt", false)), Library.synthetic()) { t }
        val greet = Sink()
        d.greet(greet)
        assertTrue(greet.of(Msg.STATE).isNotEmpty())
        val out = Sink()
        assertEquals(listOf("quickplay"), SetReply.from(Node.decode("SET.reply", ok(req(d, Msg.SET, Req.set("quickplay=off\n"), out)))).kept)
        assertTrue("quickplay=off" in Settings.from(out.of(Msg.SETTINGS).last()).text.lines())
    }

    @Test
    fun sleepTimerCountsDownInStateAndPausesAtExpiry() {
        val d = device()
        ok(req(d, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.play)))
        ok(req(d, Msg.DRAFT, Req.draft(Enums.DraftKind.sleep, minutes = 30)))
        val greet = Sink()
        d.greet(greet)
        val row = greet.of(Msg.SCHEMA).flatMap { Schema.from(it).rows }.single { it.key == "sleep" }
        assertEquals(listOf("OFF", "15 MIN", "30 MIN", "45 MIN", "60 MIN", "90 MIN", "120 MIN"), row.words)
        assertEquals(0 to 999, row.min to row.max)
        assertEquals(null, row.step)
        t += 61_000
        assertEquals(1739L, State.from(Node.decode("STATE", d.state())).sleepLeftS)
        t = 1000L + 1_800_000
        val out = Sink()
        d.tick(out)
        d.tick(out)
        val states = out.of(Msg.STATE).map { State.from(it) }
        assertEquals(1, states.size)
        assertEquals(0L, states[0].sleepLeftS)
        assertEquals(false, states[0].playing)
    }

    @Test
    fun eqSetKeysAndRanges() {
        val d = device()
        assertEquals(Err.badValue, fail(req(d, Msg.EQ_SET, Req.eqSet(output = Enums.EqOutput.wired, key = "/etc/passwd"))).code)
        val out = Sink()
        ok(req(d, Msg.EQ_SET, Req.eqSet(output = Enums.EqOutput.bt, key = "autoeq/oratory1990/Headphone Model 007.txt"), out))
        val pages = out.of(Msg.EQ).map { Eq.from(it) }
        assertTrue(pages.size >= 2)
        assertTrue(pages.all { it.output == Enums.EqOutput.bt && it.key == "autoeq/oratory1990/Headphone Model 007.txt" })
        assertEquals(0L, pages.first().page.offset)
        assertFalse(pages.last().page.more)
        assertEquals(200, pages.sumOf { it.names.size })
        val bad = Profile(-10, listOf(Band(Enums.BandType.peak, -1, 1_000_000, 200, 141)))
        assertEquals(Err.badValue, fail(req(d, Msg.EQ_SET, Req.eqSet(output = Enums.EqOutput.wired, ints = bad))).code)
        val good = Profile(-35, listOf(Band(Enums.BandType.peak, -1, 3_150_000, -25, 200)))
        val o2 = Sink()
        ok(req(d, Msg.EQ_SET, Req.eqSet(output = Enums.EqOutput.wired, ints = good), o2))
        assertEquals(good, Eq.from(o2.of(Msg.EQ).first()).ints)
        assertEquals("custom", Eq.from(o2.of(Msg.EQ).first()).key)
    }

    @Test
    fun libraryKeysPerView() {
        val d = device()
        val out = Sink()
        ok(req(d, Msg.LIB_GET, Req.libGet(Enums.View.artists, "", 0, 500, d.lib.rev), out))
        val artists = out.frames.map { Lib.from(Node.decode("LIB", it.second)) }.flatMap { it.rows }
        assertTrue(artists.any { it.key == "宇多田ヒカル" })
        assertTrue(artists.any { it.key == "Skrillex" })
        assertTrue(artists.any { it.key == "n-buna" })
        val a = Sink()
        ok(req(d, Msg.LIB_GET, Req.libGet(Enums.View.artistAlbums, "Utada Hikaru", 0, 100, d.lib.rev), a))
        val albums = Lib.from(a.of(Msg.LIB).single()).rows
        assertTrue(albums.all { it.key == java.lang.Long.toUnsignedString(it.first!!) })
        assertEquals(setOf("First Love", "BADモード", "Hikari"), albums.map { it.name }.toSet())
        val tracks = Sink()
        val album = albums.first { it.name == "First Love" }
        ok(req(d, Msg.LIB_GET, Req.libGet(Enums.View.albumTracks, album.key, 0, 100, d.lib.rev), tracks))
        assertEquals(5, Lib.from(tracks.of(Msg.LIB).single()).rows.size)
        assertEquals(Err.staleRev, fail(req(d, Msg.LIB_GET, Req.libGet(Enums.View.albumTracks, "12345", 0, 100, d.lib.rev))).code)

        val play = Sink()
        ok(req(d, Msg.PLAY, Req.play(Enums.View.albumTracks, album.key, d.lib.rev, 2, false), play))
        val s = State.from(play.of(Msg.STATE).single())
        assertEquals("In My Room", s.title)
        assertEquals(5L, s.slots)
        assertEquals(Err.staleRev, fail(req(d, Msg.PLAY, Req.play(Enums.View.albumTracks, album.key, d.lib.rev + 1, 0, false))).code)
    }

    @Test
    fun queueOpsCheckTheRev() {
        val d = device()
        val first = Sink()
        d.greet(first)
        val rev = State.from(first.of(Msg.STATE).single()).queueRev!!
        assertEquals(Err.staleRev, fail(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.remove, rev + 5, slot = 0))).code)
        val out = Sink()
        ok(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.move, rev, slot = 0, to = 3), out))
        assertEquals(rev + 1, State.from(out.of(Msg.STATE).single()).queueRev)
        assertTrue(out.of(Msg.QUEUE).isEmpty())
        val page = Sink()
        ok(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = 0, count = 10), page))
        val q = Queue.from(page.of(Msg.QUEUE).single())
        assertEquals(10, q.items.size)
        assertTrue(q.page.more)
        assertEquals(rev + 1, q.rev)
    }

    @Test
    fun shuffleLibraryNeedsTracks() {
        val empty = Device(Options(Board.of("ap80")), Library(emptyList())) { t }
        val first = Sink()
        empty.greet(first)
        val rev = State.from(first.of(Msg.STATE).single()).queueRev
        val none = Sink()
        assertEquals(Err.noLibrary, fail(req(empty, Msg.ACTION, Req.action(Enums.ActionCmd.shuffleLibrary), none)).code)
        assertTrue(none.of(Msg.STATE).isEmpty())
        assertEquals(rev, State.from(Node.decode("STATE", empty.state())).queueRev)
        val d = device()
        val out = Sink()
        ok(req(d, Msg.ACTION, Req.action(Enums.ActionCmd.shuffleLibrary), out))
        val s = State.from(out.of(Msg.STATE).single())
        assertEquals(d.lib.tracks.size.toLong(), s.slots)
        assertEquals(true, s.shuffle)
    }

    private fun jpeg(size: Int, w: Int = 360, h: Int = 480): ByteArray {
        val head = byteArrayOf(-1, -40, -1, -64, 0, 17, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1)
        return ByteArray(size).also { head.copyInto(it); it[size - 2] = -1; it[size - 1] = -39 }
    }

    private fun crc(b: ByteArray) = CRC32().apply { update(b) }.value

    @Test
    fun imagePushRules() {
        val d = device()
        val img = jpeg(50_000)
        val out = Sink()
        fun begin(name: String) = ImgBeginReply.from(Node.decode("IMG_BEGIN.reply",
            ok(req(d, Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, name, null, img.size.toLong(), crc(img), 360, 480), out))))
        fun data(off: Int, n: Int) = d.imgData(Node.decode("IMG_DATA", Req.imgData(off.toLong(), img.copyOfRange(off, off + n))), out)
        assertEquals(0L, begin("Ichiko Aoba").offset)
        data(0, 16368)
        data(16368, 100)
        assertEquals(16368L, begin("Ichiko Aoba").offset)
        assertEquals(crc(img.copyOf(16368)), ImgBeginReply.from(Node.decode("IMG_BEGIN.reply",
            ok(req(d, Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, "Ichiko Aoba", null, img.size.toLong(), crc(img), 360, 480), out)))).crc)
        begin("Sigur Rós")
        val superseded = out.of(Msg.IMG_ABORT).map { ImgAbort.from(it) }
        assertEquals(Enums.AbortCode.superseded, superseded.last().code)
        assertEquals("Ichiko Aoba", superseded.last().name)
        data(5, 10)
        assertEquals(Enums.AbortCode.offsetMismatch, ImgAbort.from(out.of(Msg.IMG_ABORT).last()).code)
        assertEquals(Err.refused, fail(req(d, Msg.IMG_END, Req.imgEnd(crc(img)))).code)

        begin("Sigur Rós")
        var off = 0
        while (off < img.size) {
            val n = minOf(16368, img.size - off)
            data(off, n)
            off += n
        }
        ok(req(d, Msg.IMG_END, Req.imgEnd(crc(img))))
        assertEquals(img.size.toLong(), begin("sigur rós").offset)
        val list = ImgListReply.from(Node.decode("IMG_LIST.reply", ok(req(d, Msg.IMG_LIST, Req.imgList(0, 10)))))
        assertEquals(listOf("Sigur Rós"), list.entries.map { it.name })
        ok(req(d, Msg.IMG_DEL, Req.imgDel("SIGUR RÓS")))
        assertEquals(0L, ImgListReply.from(Node.decode("IMG_LIST.reply", ok(req(d, Msg.IMG_LIST, Req.imgList(0, 10))))).page.total)
    }

    private fun store(d: Device, name: String, img: ByteArray, w: Int = 360, h: Int = 480) {
        val out = Sink()
        ok(req(d, Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, name, null, img.size.toLong(), crc(img), w, h), out))
        var off = 0
        while (off < img.size) {
            val n = minOf(16368, img.size - off)
            d.imgData(Node.decode("IMG_DATA", Req.imgData(off.toLong(), img.copyOfRange(off, off + n))), out)
            off += n
        }
        ok(req(d, Msg.IMG_END, Req.imgEnd(crc(img))))
    }

    @Test
    fun aBackdropOverrideSetsTheHelloSizeAndTheImageSizeCheck() {
        val d = Device(Options(Board.of("v1").withBackdrop(480, 800), Faults(emptyList())), Library.synthetic()) { t }
        val hello = d.helloReply()
        assertEquals(480 to 800, hello.backdropW to hello.backdropH)
        assertEquals(240 to 320, hello.screenW to hello.screenH)
        val img = jpeg(5_000, 480, 800)
        assertEquals(Err.badValue, fail(req(d, Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, "Mili", null, img.size.toLong(), crc(img), 240, 320))).code)
        store(d, "Mili", img, 480, 800)
        assertEquals(listOf("Mili"), ImgListReply.from(Node.decode("IMG_LIST.reply", ok(req(d, Msg.IMG_LIST, Req.imgList(0, 10))))).entries.map { it.name })
    }

    private fun mbidLib() = Library(listOf(
        Library.track("Utada Hikaru, Skrillex", "Hikari", "Face My Fears", 1, 220_000, "Utada Hikaru", listOf("mb-u", "")),
        Library.track("Utada Hikaru", "First Love", "Automatic", 1, 200_000, "Utada Hikaru", listOf("mb-u")),
        Library.track("Mili", "Miracle Milk", "Rubber Child", 1, 200_000),
    ))

    @Test
    fun libFileSixthColumnHoldsTheMbids() {
        val f = java.io.File.createTempFile("lib", ".tsv")
        f.writeText("Utada Hikaru, Skrillex\tHikari\tFace My Fears\t220000\tUtada Hikaru\tmb-u;\nMili\tMiracle Milk\tRubber Child\t200000\n")
        val l = Library.load(f)
        f.delete()
        assertEquals(listOf("mb-u", ""), l.tracks[0].mbids)
        assertEquals(listOf(""), l.tracks[1].mbids)
        assertEquals("Utada Hikaru", l.tracks[0].albumArtist)
    }

    @Test
    fun protocol11TagsAndTheirAbsenceAt10() {
        for (minor in listOf(1, 0)) {
            val d = Device(Options(Board.of("ap80"), minor = minor), mbidLib()) { t }
            val q = Sink()
            ok(req(d, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = 0, count = 10), q))
            val items = Queue.from(q.of(Msg.QUEUE).single()).items
            val l = Sink()
            ok(req(d, Msg.LIB_GET, Req.libGet(Enums.View.artists, "", 0, 100, d.lib.rev), l))
            val rows = Lib.from(l.of(Msg.LIB).single()).rows.associateBy { it.name }
            val list = ImgListReply.from(Node.decode("IMG_LIST.reply", ok(req(d, Msg.IMG_LIST, Req.imgList(0, 10)))))
            val st = Sink()
            d.greet(st)
            assertEquals(listOf("mb-u", ""), State.from(st.of(Msg.STATE).single()).mbids)
            if (minor == 1) {
                assertEquals(listOf("Utada Hikaru", "Skrillex"), items[0].artists)
                assertEquals(listOf("mb-u", ""), items[0].mbids)
                assertEquals(listOf("Mili"), items[2].artists)
                assertEquals("mb-u", rows.getValue("Utada Hikaru").mbid)
                assertEquals(null, rows.getValue("Skrillex").mbid)
                assertEquals(0L, list.bytes)
                assertEquals(Options.IMG_CAP, list.cap)
            } else {
                assertTrue(items.all { it.artists.isEmpty() && it.mbids.isEmpty() })
                assertTrue(rows.values.all { it.mbid == null })
                assertEquals(null, list.bytes)
                assertEquals(null, list.cap)
            }
        }
    }

    @Test
    fun storeEvictsTheLeastRecentlyShownPastTheCap() {
        val d = Device(Options(Board.of("ap80"), imgCap = 120_000), mbidLib()) { t }
        store(d, "Utada Hikaru", jpeg(50_000))
        store(d, "Mili", jpeg(50_001))
        d.state()
        store(d, "Skrillex", jpeg(50_002))
        assertEquals(setOf("utada hikaru", "skrillex"), d.stored.keys)
        val list = ImgListReply.from(Node.decode("IMG_LIST.reply", ok(req(d, Msg.IMG_LIST, Req.imgList(0, 10)))))
        assertEquals(100_002L, list.bytes)
        store(d, "Mili", jpeg(130_000))
        assertEquals(setOf("mili"), d.stored.keys)
    }

    @Test
    fun aDeleteLogsTheNameAndRemovesTheStoredFile() {
        val dir = kotlin.io.path.createTempDirectory("img").toFile()
        val logs = ArrayList<String>()
        val d = Device(Options(Board.of("ap80"), imgDir = dir, log = { logs += it }), mbidLib()) { t }
        store(d, "Utada Hikaru", jpeg(50_000))
        assertEquals(1, dir.listFiles()!!.size)
        ok(req(d, Msg.IMG_DEL, Req.imgDel("Utada Hikaru")))
        ok(req(d, Msg.IMG_DEL, Req.imgDel("Mili")))
        assertEquals(0, dir.listFiles()!!.size)
        assertEquals(listOf("deleted name=Utada Hikaru", "absent name=Mili"), logs.filter { it.startsWith("deleted") || it.startsWith("absent") })
    }

    @Test
    fun faultsParse() {
        val f = Faults(listOf("drop-after-bytes=131072,stall-ms=10", "enum=STATE.output=9", "refuse=SET", "bye=companionOff", "busy=UPD_BEGIN:2", "upd-abort-at=4096"))
        assertEquals(131072L, f.dropAfterBytes)
        assertEquals(Msg.STATE, f.enums.single().type)
        assertEquals(setOf(Msg.SET), f.refuse)
        assertEquals(Enums.ByeReason.companionOff, f.bye)
        assertEquals(2, f.busy[Msg.UPD_BEGIN]?.get())
        assertEquals(4096L, f.updAbortAt)
        val n = Faults(listOf("fail=IMG_DEL:14:2", "fail=IMG_TAG:3"))
        assertEquals(14, n.fail[Msg.IMG_DEL])
        assertEquals(2, n.failLeft[Msg.IMG_DEL]?.get())
        assertEquals(null, n.failLeft[Msg.IMG_TAG])
        for (bad in listOf("fail=IMG_DEL:14:x", "nope=1", "enum=STATE.nope=1", "refuse=NOPE", "busy=UPD_BEGIN", "busy=NOPE:1")) {
            try {
                Faults(listOf(bad))
                throw AssertionError("$bad parsed")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    private fun longSongs(n: Int) = Library((1..n).map { Library.track("Artist", "Album", "Song $it " + "x".repeat(240), 1, 200_000) })

    private fun pages(out: Sink) = out.of(Msg.LIB).map { Lib.from(it) }

    @Test
    fun libCutStopsAfterAPageAndAnswersOk() {
        val d = Device(Options(Board.of("v1"), Faults(listOf("lib-cut=1"))), longSongs(400)) { t }
        val out = Sink()
        ok(req(d, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 0, 400, d.lib.rev), out))
        val first = pages(out)
        assertEquals(1, first.size)
        assertTrue(first[0].page.more)
        val k = first[0].rows.size.toLong()
        assertTrue(k in 1L..399L)
        val next = Sink()
        ok(req(d, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", k, 400 - k, d.lib.rev), next))
        assertEquals(listOf(k), pages(next).map { it.page.offset })

        val faults = Faults(listOf("lib-ok-hold"))
        val opts = Options(Board.of("v1"), faults)
        val held = Device(opts, longSongs(400)) { t }
        val input = ByteArrayOutputStream()
        input.write(Frame(Msg.HELLO, Proto.flagWant, 1, Hello(Proto.major, Proto.minor, "test").encode()).encode())
        input.write(Frame(Msg.LIB_GET, Proto.flagWant, 2, Req.libGet(Enums.View.songs, "", 0, 100, held.lib.rev)).encode())
        val output = ByteArrayOutputStream()
        val run = Thread { Conn(1, ByteArrayInputStream(input.toByteArray()), output, {}, held, opts) { t }.run() }.apply { start() }
        fun frames() = output.toByteArray().let { FrameReader().feed(it, 0, it.size) }
        val end = System.currentTimeMillis() + 10_000
        while (frames().filter { it.type == Msg.LIB }.sumOf { Lib.from(Node.decode("LIB", it.payload)).rows.size } < 100) {
            check(System.currentTimeMillis() < end) { "timed out" }
            Thread.sleep(10)
        }
        assertTrue(frames().none { it.type == Msg.LIB_GET && it.isReply })
        faults.libOkHold!!.countDown()
        run.join(10_000)
        assertTrue(frames().any { it.type == Msg.LIB_GET && it.isReply })

        val s = Device(Options(Board.of("v1"), Faults(listOf("lib-snap-move"))), longSongs(400)) { t }
        val snap = s.lib.snapRev
        val moved = Sink()
        ok(req(s, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 0, 100, s.lib.rev), moved))
        assertEquals(Msg.STATE, moved.frames.last().first)
        assertTrue(moved.frames.dropLast(1).isNotEmpty() && moved.frames.dropLast(1).all { it.first == Msg.LIB })
        assertEquals(snap + 1, State.from(moved.of(Msg.STATE).single()).snapRev)
        assertEquals(snap + 1, s.lib.snapRev)
        val again = Sink()
        ok(req(s, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 0, 100, s.lib.rev), again))
        assertTrue(again.of(Msg.STATE).isEmpty())

        val b = Device(Options(Board.of("v1"), Faults(listOf("lib-busy-after=1:2"))), longSongs(400)) { t }
        ok(req(b, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 0, 100, b.lib.rev)))
        assertEquals(Err.busy, fail(req(b, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 100, 100, b.lib.rev))).code)
        assertEquals(Err.busy, fail(req(b, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 100, 50, b.lib.rev))).code)
        ok(req(b, Msg.LIB_GET, Req.libGet(Enums.View.songs, "", 100, 50, b.lib.rev)))
        val songs = Enums.View.songs
        assertEquals(listOf(LibAsk(songs, 0, 100, null), LibAsk(songs, 100, 100, Err.busy), LibAsk(songs, 100, 50, Err.busy), LibAsk(songs, 100, 50, null)), b.libAsks)
    }
}
