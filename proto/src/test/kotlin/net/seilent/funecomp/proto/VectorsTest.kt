package net.seilent.funecomp.proto

import net.seilent.funecomp.proto.gen.Base
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VectorsTest {
    class Vec(val name: String, val from: String) {
        var bytes = ByteArray(0)
        var reads: List<Int>? = null
        var re: String? = null
        val dec = ArrayList<Pair<String, String>>()
        var act: String? = null
    }

    private val vecs = LinkedHashMap<String, Vec>()

    init {
        val path = System.getProperty("funecomp.vectors") ?: "../third_party/funeos/vectors.txt"
        File(path).readLines().forEach { line ->
            val p = line.split(' ', limit = 4)
            val v = if (p[0] == "vec") null else vecs.getValue(p[1])
            when (p[0]) {
                "vec" -> vecs[p[1]] = Vec(p[1], p[2])
                "hex" -> v!!.bytes += hex(p[2])
                "reads" -> v!!.reads = p[2].split(',').map { it.toInt() }
                "re" -> v!!.re = p[2]
                "dec" -> v!!.dec += p[2] to unescape(p.getOrElse(3) { "" })
                "act" -> v!!.act = p[2]
                else -> throw AssertionError("vectors.txt: unknown line kind ${p[0]}")
            }
        }
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun unescape(s: String): String {
        val o = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                o.append(
                    when (s[i + 1]) {
                        'n' -> '\n'
                        't' -> '\t'
                        else -> s[i + 1]
                    },
                )
                i += 2
            } else o.append(s[i++])
        }
        return o.toString()
    }

    class Run(val frames: List<Frame>, val lines: List<Pair<String, String>>, val act: String)

    private fun header(i: Int, b: ByteArray, at: Int): List<Pair<String, String>> {
        val len = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        val type = b[at + 2].toInt() and 0xFF
        val flags = b[at + 3].toInt() and 0xFF
        val seq = (b[at + 4].toInt() and 0xFF) or ((b[at + 5].toInt() and 0xFF) shl 8)
        return listOf(
            "$i.len" to len.toString(),
            "$i.type" to (Msg.info[type]?.name ?: "0x%02x".format(type)),
            "$i.flags" to "0x%02x".format(flags),
            "$i.seq" to seq.toString(),
        )
    }

    private fun run(v: Vec): Run {
        val reader = FrameReader()
        val frames = ArrayList<Frame>()
        val lines = ArrayList<Pair<String, String>>()
        val acts = ArrayList<String>()
        var at = 0
        var start = 0
        try {
            for (n in v.reads ?: listOf(v.bytes.size)) {
                for (f in reader.feed(v.bytes, at, n)) {
                    val i = frames.size
                    frames += f
                    lines += header(i, v.bytes, start)
                    start += Proto.headerBytes + f.payload.size
                    when (val c = Inbound.classify(f)) {
                        is Inbound.Accept -> {
                            lines += c.body.print("$i.body.")
                            acts += "accept"
                        }
                        is Inbound.Skip -> acts += "skip"
                        is Inbound.Reply -> {
                            if (Msg.info.containsKey(f.type)) lines += Node.decode(Inbound.scope(f), f.payload).print("$i.body.")
                            acts += "reply"
                        }
                        is Inbound.Close -> {
                            if (c.reason == "badMagic") lines += Node.decode(Inbound.scope(f), f.payload).print("$i.body.")
                            lines += "$i.close" to c.reason
                            acts += "close"
                        }
                    }
                }
                at += n
            }
            assertEquals("${v.name}: consumed", v.bytes.size, at)
        } catch (e: ProtoException) {
            lines += header(frames.size, v.bytes, start)
            lines += "${frames.size}.close" to e.reason
            acts += "close"
        }
        return Run(frames, lines, acts.distinct().single())
    }

    @Test
    fun everyVectorDecodesAsWritten() {
        assertTrue(vecs.isNotEmpty())
        for (v in vecs.values) {
            val r = run(v)
            assertEquals("${v.name}: dec lines", v.dec, r.lines)
            assertEquals("${v.name}: act", v.act, r.act)
        }
    }

    @Test
    fun repliesMatchTheirRequests() {
        for (v in vecs.values) {
            val req = v.re?.let { vecs.getValue(it) } ?: continue
            val a = run(v).frames.single()
            val b = run(req).frames.single()
            assertEquals(v.name, b.type, a.type)
            assertEquals(v.name, b.seq, a.seq)
            assertTrue(v.name, a.isReply)
            assertTrue(v.name, b.wantsReply)
            if (req.act == "reply") {
                val c = Inbound.classify(b) as Inbound.Reply
                assertTrue(v.name, a.isError)
                assertEquals(v.name, ErrorReply.from(Node.decode("error", a.payload)).code, c.code)
            }
        }
    }

    @Test
    fun acceptedFramesReEncodeByteEqual() {
        for (v in vecs.values) {
            if (v.act != "accept") continue
            val r = run(v)
            var at = 0
            for (f in r.frames) {
                val body = Node.decode(Inbound.scope(f), f.payload)
                val want = known(Inbound.scope(f), f.payload)
                assertArrayEquals("${v.name}: node re encode", want, body.encode())
                val t = typed(f, body) ?: want
                when {
                    f.type == Msg.STATE || f.type == Msg.PLAYLOG_GET && f.isReply -> assertEquals("${v.name}: typed re encode", fields(want), fields(t))
                    f.type == Msg.HELLO && f.isReply && !f.isError -> assertTrue("${v.name}: typed re encode", fields(t).containsAll(fields(want)))
                    else -> assertArrayEquals("${v.name}: typed re encode", want, t)
                }
                val whole = Frame(f.type, f.flags, f.seq, f.payload).encode()
                assertArrayEquals("${v.name}: frame re encode", v.bytes.copyOfRange(at, at + whole.size), whole)
                at += whole.size
            }
        }
    }

    private fun known(scope: String, b: ByteArray): ByteArray = tlv {
        for (t in Tlv.parse(b)) {
            val f = Tags.scopes[scope]?.get(t.tag) ?: continue
            raw(t.tag, if (f.base == Base.RECORD) known(f.ref!!, t.value) else t.value)
        }
    }

    private fun fields(b: ByteArray) = Tlv.parse(b).sortedBy { it.tag }.map { it.tag to it.value.toList() }

    private fun typed(f: Frame, n: Node): ByteArray? {
        if (f.isError) return ErrorReply.from(n).encode()
        if (f.isReply) return when (f.type) {
            Msg.HELLO -> HelloReply.from(n).encode()
            Msg.SET -> SetReply.from(n).encode()
            Msg.DRAFT -> DraftReply.from(n).encode()
            Msg.IMG_BEGIN -> ImgBeginReply.from(n).encode()
            Msg.IMG_LIST -> ImgListReply.from(n).encode()
            Msg.ART_GET -> ArtGetReply.from(n).encode()
            Msg.UPD_BEGIN -> UpdBeginReply.from(n).encode()
            Msg.APP_BEGIN -> AppBeginReply.from(n).encode()
            Msg.EQ_PRESET -> EqPresetReply.from(n).encode()
            Msg.LYR_GET -> LyrGetReply.from(n).encode()
            Msg.ART_PICK -> ArtPickReply.from(n).encode()
            Msg.PLAYLOG_GET -> PlayLogReply.from(n).encode()
            Msg.QUEUE_OP -> QueueOpReply.from(n).encode()
            Msg.LYR_OFFSET -> LyrOffsetReply.from(n).encode()
            Msg.LRC_PUT, Msg.LRC_DEL -> LrcReply.from(n).encode()
            Msg.STREAM_READ -> StreamReadReply.from(n).encode()
            Msg.PHONE_ART -> PhoneArtReply.from(n).encode()
            Msg.SVC_PKCE -> SvcPkceReply.from(n).encode()
            Msg.SVC_LOGIN_START -> SvcLoginStartReply.from(n).encode()
            Msg.QP_GET -> QpGetReply.from(n).encode()
            Msg.QP_PIN -> QpPinReply.from(n).encode()
            Msg.PL_EDIT -> PlEditReply.from(n).encode()
            Msg.TRACK_INFO -> TrackInfoReply.from(n).encode()
            else -> null
        }
        return when (f.type) {
            Msg.HELLO -> Hello.from(n).encode()
            Msg.BYE -> Bye.from(n).encode()
            Msg.STATE -> State.from(n).encode()
            Msg.SCHEMA -> Schema.from(n).encode()
            Msg.SETTINGS -> Settings.from(n).encode()
            Msg.LIVE -> Live.from(n).encode()
            Msg.EQ -> Eq.from(n).encode()
            Msg.QUEUE -> Queue.from(n).encode()
            Msg.LIB -> Lib.from(n).encode()
            Msg.IMG_ABORT -> ImgAbort.from(n).encode()
            Msg.UPD_ABORT -> UpdAbort.from(n).encode()
            Msg.APP_BEGIN -> AppBegin.from(n).encode()
            Msg.APP_DATA -> AppData.from(n).encode()
            Msg.APP_END -> AppEnd.from(n).encode()
            Msg.APP_ABORT -> AppAbort.from(n).encode()
            Msg.APP_STATE -> AppState.from(n).encode()
            Msg.ART_BLOCK -> ArtBlock.from(n).encode()
            Msg.ART_PICK -> ArtPick.from(n).encode()
            Msg.STREAM_READ -> StreamRead.from(n).encode()
            Msg.STREAM_CANCEL -> StreamCancel.from(n).encode()
            Msg.PHONE_LIST -> PhoneList.from(n).encode()
            Msg.PHONE_ART -> PhoneArt.from(n).encode()
            Msg.SVC_LOGIN -> SvcLogin.from(n).encode()
            Msg.SVC_LOGIN_END -> SvcLoginEnd.from(n).encode()
            Msg.SVC_PKCE -> SvcPkce.from(n).encode()
            Msg.SVC_KEYS -> SvcKeys.from(n).encode()
            Msg.SVC_LOGIN_START -> SvcLoginStart.from(n).encode()
            Msg.SVC_LOGOUT -> SvcLogout.from(n).encode()
            Msg.SVC_STATE -> SvcState.from(n).encode()
            else -> null
        }
    }

    @Test
    fun theDraftRepliesReadTheirStatus() {
        fun status(name: String) = run(vecs.getValue(name)).frames.single().let { DraftReply.from(Node.decode(Inbound.scope(it), it.payload)).status }
        assertEquals(Enums.DraftStatus.done, status("draft_clock_reply"))
        assertEquals(Enums.DraftStatus.pending, status("draft_codec_reply"))
    }

    private val protocol119 = setOf(Msg.QP_GET, Msg.QP_PIN, Msg.PL_EDIT, Msg.TRACK_INFO)

    private fun frame(name: String) = run(vecs.getValue(name)).frames.single()

    private fun protocol119Names(reply: Boolean) = vecs.values.filter { v -> run(v).frames.any { it.type in protocol119 && it.isReply == reply } }.map { it.name }.toSet()

    @Test
    fun protocol119BuildersMatchTheVectors() {
        val token = ByteArray(16) { (0xa0 + it).toByte() }
        val built = mapOf(
            "qp_get" to Req.qpGet(0, 8),
            "qp_get_head" to Req.qpGet(0, 0),
            "qp_get_next" to Req.qpGet(1, 2, rev = 5),
            "qp_get_norev" to Req.qpGet(1, 2),
            "qp_pin" to Req.qpPin(Enums.QpKind.album, "201", true, snapRev = 4),
            "qp_pin_service" to Req.qpPin(Enums.QpKind.service, "1", true, snapRev = 4),
            "pl_edit_add" to Req.plEdit(Enums.PlOp.add, source = "Playlists/mix.m3u8", tracks = listOf(201L, 202L)),
            "pl_edit_fav" to Req.plEdit(Enums.PlOp.add, favorites = true, view = Enums.View.albumTracks, parent = "201", libRev = 7, snapRev = 4),
            "pl_edit_create" to Req.plEdit(Enums.PlOp.create, view = Enums.View.artistSongs, parent = "Kirie Hanano", libRev = 7, snapRev = 4),
            "pl_edit_remove" to Req.plEdit(Enums.PlOp.remove, source = "Playlists/mix.m3u8", tracks = listOf(202L), libRev = 8, row = 1),
            "pl_edit_move" to Req.plEdit(Enums.PlOp.move, favorites = true, tracks = listOf(201L), libRev = 9, row = 0, step = 1),
            "pl_edit_drop" to Req.plEdit(Enums.PlOp.drop, source = "Playlists/mix.m3u8", libRev = 10, bindToken = token, bootId = 6840316954749546503),
            "track_info" to Req.trackInfo(201, snapRev = 4),
            "qp_get_full" to Req.qpGet(0, 8, full = true),
            "pl_edit_rename" to Req.plEdit(Enums.PlOp.rename, source = "Playlists/mix.m3u8", libRev = 10, name = "road mix"),
            "pl_edit_move_to" to Req.plEdit(Enums.PlOp.move, source = "Playlists/mix.m3u8", tracks = listOf(201L), libRev = 10, row = 0, to = 5),
        )
        assertEquals(protocol119Names(reply = false), built.keys)
        for ((name, b) in built) assertArrayEquals(name, frame(name).payload, b)
        assertArrayEquals("play_service", frame("play_service").payload, Req.play(service = "tidal", serviceKey = 23088))
    }

    @Test
    fun protocol119RepliesReadTheVectors() {
        val lamplight = QpItem(Enums.QpSection.pins, Enums.QpKind.song, "Lamplight", "201", 201, 1, "Kirie Hanano")
        val glassBird = QpItem(Enums.QpSection.pins, Enums.QpKind.album, "Glass Bird", "201", 201, 12, "Kirie Hanano")
        val kirie = QpItem(Enums.QpSection.pins, Enums.QpKind.artist, "Kirie Hanano", "Kirie Hanano", 201, 30)
        val signal = QpItem(Enums.QpSection.history, Enums.QpKind.service, "Signal Waters", artist = "Quiet Harbor", service = "tidal", serviceKey = 23088)
        val ember = QpItem(Enums.QpSection.newAlbums, Enums.QpKind.album, "Ember Lantern", "301", 301, 13, "Kirie Hanano")
        val counts = listOf(3L, 1L, 1L)
        val wait = QpGetReply(6, 4, PageInfo(0, 0, false), emptyList(), waiting = true)
        val info = listOf("Glass Bird", "J-Pop", "1999", "FLAC", "44.1 kHz", "16 bit", "stereo", "1000 kbps", "4:27", "33.4 MB", "Kirie Hanano / Glass Bird / 01 Lamplight.flac")
        val read = mapOf(
            "qp_get_reply" to QpGetReply(5, 4, PageInfo(0, 5, false), listOf(lamplight, glassBird, kirie, signal, ember), counts = counts),
            "qp_get_head_reply" to QpGetReply(5, 4, PageInfo(0, 5, true), emptyList(), counts = counts),
            "qp_get_next_reply" to QpGetReply(5, 4, PageInfo(1, 5, true), listOf(glassBird, kirie), counts = counts),
            "qp_get_wait" to wait,
            "qp_get_wait_stale" to wait,
            "qp_pin_reply" to QpPinReply(6),
            "pl_edit_add_reply" to PlEditReply(2, "mix", libRev = 8),
            "pl_edit_fav_reply" to PlEditReply(12, "favorites", libRev = 8),
            "pl_edit_create_reply" to PlEditReply(30, "playlist 1", "Playlists/playlist 1.m3u8", libRev = 8),
            "pl_edit_remove_reply" to PlEditReply(libRev = 9),
            "pl_edit_move_reply" to PlEditReply(row = 1, libRev = 10),
            "pl_edit_drop_reply" to PlEditReply(libRev = 11),
            "track_info_reply" to TrackInfoReply(info, 10, 4),
            "pl_edit_rename_reply" to PlEditReply(source = "Playlists/road mix.m3u8", libRev = 11),
            "pl_edit_move_to_reply" to PlEditReply(row = 5, libRev = 11),
            "track_info_genre_reply" to TrackInfoReply(info.take(4), 3, 4, 1),
        )
        val errors = mapOf(
            "qp_get_nobit" to (Err.unknown to "unknown"),
            "qp_get_norev_reply" to (Err.staleRev to "staleRev"),
            "qp_pin_card" to (Err.noCard to "card not available"),
            "qp_pin_full" to (Err.noSpace to "noSpace"),
            "qp_pin_service_reply" to (Err.badValue to "badValue"),
            "pl_edit_stale" to (Err.staleRev to "staleRev"),
            "pl_edit_m3u" to (Err.refused to "refused"),
            "pl_edit_token" to (Err.refused to "not allowed"),
            "pl_edit_ro" to (Err.readOnly to "card read only"),
            "pl_edit_big" to (Err.tooBig to "tooBig"),
            "pl_edit_waiting" to (Err.busy to "edit waiting"),
            "pl_edit_card" to (Err.noCard to "card not available"),
            "pl_edit_nobit" to (Err.unknown to "unknown"),
            "track_info_gone" to (Err.staleRev to "staleRev"),
            "pl_edit_rename_taken" to (Err.exists to "name taken"),
        )
        assertEquals(protocol119Names(reply = true), read.keys + errors.keys)
        for ((name, want) in read) {
            val f = frame(name)
            val n = Node.decode(Inbound.scope(f), f.payload)
            val got: Any = when (f.type) {
                Msg.QP_GET -> QpGetReply.from(n)
                Msg.QP_PIN -> QpPinReply.from(n)
                Msg.PL_EDIT -> PlEditReply.from(n)
                else -> TrackInfoReply.from(n)
            }
            assertEquals(name, want, got)
            assertArrayEquals(name, f.payload, typed(f, n))
        }
        for ((name, want) in errors) {
            val e = ErrorReply.from(Node.decode("error", frame(name).payload))
            assertEquals(name, want, e.code to e.text)
        }
        val page = frame("qp_get_reply").payload
        val records = Tlv.parse(page).filter { it.tag == Tags.QpGetReply.item }.map { Proto.tlvHeaderBytes + it.value.size }
        assertEquals(records, QpGetReply.from(Node.decode("QP_GET.reply", page)).items.map { it.size })
    }

    @Test
    fun protocol123BuildersMatchTheVectors() {
        assertArrayEquals(frame("hello_bit54").payload, Hello(1, 23, "0.1.0", 1L shl Feature.about).encode())
    }

    @Test
    fun protocol123RepliesReadTheVectors() {
        val hello = HelloReply.from(node("hello_reply_bit54"))
        assertTrue(hello.has("about"))
        assertEquals(listOf("fune v0.4.5", "seilent", "/usr/bin/funeos"), hello.aboutLines.map { it.title })
        assertEquals(listOf("", "", ""), hello.aboutLines.map { it.value })
        assertEquals(listOf(true, true, true), hello.aboutLines.map { it.mixed })
        val st = State.from(node("state_about"))
        assertEquals(listOf("output" to "44100 S16_LE", "adb" to "off"), st.aboutLines.map { it.title to it.value })
        assertEquals(listOf(false, false), st.aboutLines.map { it.mixed })
        assertEquals(Triple("tidal", 1, "on (stopped)"), Triple(st.appsWord, st.scrobParked, st.scrobWord))
        assertEquals(32400, PlayLogReply.from(node("playlog_get_reply_zone")).zoneS)
        assertEquals(-18000, PlayLogReply.from(node("playlog_get_reply_zone_negative")).zoneS)
    }

    @Test
    fun protocol122BuildersMatchTheVectors() {
        assertArrayEquals(frame("qp_get_full").payload, Req.qpGet(0, 8, full = true))
        assertArrayEquals(frame("pl_edit_rename").payload, Req.plEdit(Enums.PlOp.rename, source = "Playlists/mix.m3u8", libRev = 10, name = "road mix"))
        assertArrayEquals(frame("pl_edit_move_to").payload, Req.plEdit(Enums.PlOp.move, source = "Playlists/mix.m3u8", tracks = listOf(201L), libRev = 10, row = 0, to = 5))
    }

    private fun node(name: String) = frame(name).let { Node.decode(Inbound.scope(it), it.payload) }

    @Test
    fun protocol122RepliesReadTheVectors() {
        assertEquals(1L, TrackInfoReply.from(node("track_info_genre_reply")).genreRow)
        val st = State.from(node("state_now"))
        assertEquals(listOf(true, "Playlists/mix.m3u8", "J-Pop", "Kirie Hanano/Glass Bird", "9370176237436207425:201"), listOf(st.scanFailed, st.listKey, st.genre, st.folder, st.albumKey))
        val end = SvcLoginEnd.from(node("svc_login_end_failed"))
        assertEquals(Triple("tidal", Enums.SvcLoginResult.failed, "exit"), Triple(end.service, end.result, end.reason))
        val taken = ErrorReply.from(node("pl_edit_rename_taken"))
        assertEquals(Err.exists to "name taken", taken.code to taken.text)
    }

    @Test
    fun scrobAuthBuildersMatchTheVectors() {
        val token = ByteArray(Proto.bindTokenBytes) { (0xa0 + it).toByte() }
        val both = listOf(ScrobAuth(Enums.ScrobService.lastfm, "u", "sk", "k", "s"), ScrobAuth(Enums.ScrobService.listenbrainz, "v", "t"))
        assertArrayEquals(frame("scrob_auth").payload, Req.scrobAuth(5, 3, both, token))
        assertArrayEquals(frame("scrob_auth_confirm").payload, Req.scrobAuth(5, bindToken = token))
        assertArrayEquals(frame("playlog_ack_done").payload, Req.playLogAck(6563364156341409273, null, card = true, doneUpTo = 40))
        val read = node("scrob_auth").nodes(Tags.ScrobAuthMsg.auth).map { ScrobAuth.from(it) }
        assertEquals(both, read)
        assertEquals(listOf("ScrobAuth(service=1)", "ScrobAuth(service=2)"), read.map { it.toString() })
    }

    @Test
    fun aScrobAuthRecordPrintsItsServiceAndNoUserKeyOrSecret() {
        val words = listOf("lfm-user-x", "lfm-sk-x", "lfm-key-x", "lfm-secret-x")
        val printed = ScrobAuth(Enums.ScrobService.lastfm, words[0], words[1], words[2], words[3]).toString()
        assertEquals("ScrobAuth(service=1)", printed)
        for (w in words) assertFalse(w, w in printed)
    }

    @Test
    fun theRichSchemaPageReadsSubAndPage() {
        val rows = Schema.from(node("schema_page_rich")).rows
        assertEquals(listOf("mode when a USB cable plugs in", null), rows.map { it.sub })
        assertEquals(listOf(null, "led"), rows.map { it.page })
    }

    @Test
    fun everyMessageHasAVector() {
        val seen = vecs.values.flatMap { v -> run(v).frames.map { it.type } }.toSet()
        for ((id, info) in Msg.info) assertTrue("no vector for ${info.name}", id in seen)
    }

    @Test
    fun everyAcceptedFrameSplitsByteByByte() {
        for (v in vecs.values) {
            if (v.act != "accept") continue
            val whole = run(v).frames
            val r = FrameReader()
            val split = v.bytes.indices.flatMap { r.feed(v.bytes, it, 1) }
            assertEquals(v.name, whole.size, split.size)
            for (i in whole.indices) assertArrayEquals(v.name, whole[i].encode(), split[i].encode())
            assertEquals(v.name, 0, r.pending)
        }
    }
}
