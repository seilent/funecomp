package net.seilent.funecomp.proto

import net.seilent.funecomp.proto.gen.Tags

object Req {
    const val META_BYTES = 256

    fun cap(s: String?, max: Int = META_BYTES): String? {
        val b = s?.toByteArray(Charsets.UTF_8) ?: return null
        if (b.size <= max) return s
        var n = max
        while (n > 0 && b[n].toInt() and 0xC0 == 0x80) n--
        return String(b, 0, n, Charsets.UTF_8)
    }

    fun transport(cmd: Int, seekMs: Long? = null, on: Boolean? = null, repeat: Int? = null, skipMs: Int? = null, speedPct: Int? = null) = tlv {
        enum(Tags.Transport.cmd, cmd)
        u32(Tags.Transport.seekMs, seekMs)
        bool(Tags.Transport.on, on)
        enum(Tags.Transport.repeat, repeat)
        i32(Tags.Transport.skipMs, skipMs)
        u16(Tags.Transport.speedPct, speedPct)
    }

    fun volume(set: Int? = null, step: Int? = null, percent: Int? = null) = tlv {
        u16(Tags.Volume.set, set)
        i32(Tags.Volume.step, step)
        u8(Tags.Volume.percent, percent)
    }

    fun receiverMode(on: Boolean) = tlv { bool(Tags.ReceiverMode.on, on) }

    fun set(text: String) = tlv { str(Tags.Set.text, text) }

    fun draft(kind: Int, value: String? = null, role: Int? = null, minutes: Long? = null, unixS: Long? = null, zoneS: Int? = null, automatic: Boolean? = null, sleepEnd: Boolean? = null) = tlv {
        enum(Tags.Draft.kind, kind)
        str(Tags.Draft.`value`, value)
        enum(Tags.Draft.role, role)
        u32(Tags.Draft.minutes, minutes)
        i64(Tags.Draft.unixS, unixS)
        i32(Tags.Draft.zoneS, zoneS)
        bool(Tags.Draft.automatic, automatic)
        bool(Tags.Draft.sleepEnd, sleepEnd)
    }

    fun eqSet(slot: String? = null, output: Int? = null, key: String? = null, ints: Profile? = null, mode: Int? = null, graphicKey: String? = null, gains: List<GraphicBand>? = null, on: Boolean? = null, target: Long? = null) = tlv {
        require(slot == null || output == null)
        enum(Tags.EqSet.output, output)
        str(Tags.EqSet.slot, slot)
        str(Tags.EqSet.key, key)
        ints?.let { p -> rec(Tags.EqSet.ints) { p.write(this) } }
        enum(Tags.EqSet.mode, mode)
        str(Tags.EqSet.graphicKey, graphicKey)
        gains?.let { g -> rec(Tags.EqSet.gains) { g.forEach { b -> rec(Tags.Graphic.band) { b.write(this) } } } }
        bool(Tags.EqSet.on, on)
        u32(Tags.EqSet.target, target)
    }

    fun eqPreset(op: Int, output: Int? = null, key: String? = null, name: String? = null, ints: Profile? = null, replace: Boolean? = null, slot: String? = null, mode: Int? = null, gains: List<GraphicBand>? = null, target: Long? = null) = tlv {
        require(slot == null || output == null)
        enum(Tags.EqPreset.op, op)
        enum(Tags.EqPreset.output, output)
        str(Tags.EqPreset.key, key)
        str(Tags.EqPreset.name, name)
        str(Tags.EqPreset.slot, slot)
        enum(Tags.EqPreset.mode, mode)
        ints?.let { p -> rec(Tags.EqPreset.ints) { p.write(this) } }
        gains?.let { g -> rec(Tags.EqPreset.gains) { g.forEach { b -> rec(Tags.Graphic.band) { b.write(this) } } } }
        bool(Tags.EqPreset.replace, replace)
        u32(Tags.EqPreset.target, target)
    }

    fun play(view: Int? = null, parent: String? = null, libRev: Long? = null, start: Long? = null, shuffle: Boolean? = null, tracks: List<Long> = emptyList(), snapRev: Long? = null, phoneList: Long? = null, service: String? = null, serviceKey: Long? = null) = tlv {
        enum(Tags.Play.view, view)
        str(Tags.Play.parent, parent)
        u32(Tags.Play.libRev, libRev)
        u32(Tags.Play.snapRev, snapRev)
        u32(Tags.Play.start, start)
        bool(Tags.Play.shuffle, shuffle)
        tracks.forEach { u64(Tags.Play.track, it) }
        u32(Tags.Play.phoneList, phoneList)
        str(Tags.Play.service, service)
        u64(Tags.Play.serviceKey, serviceKey)
    }

    fun queueOp(
        cmd: Int,
        rev: Long? = null,
        offset: Long? = null,
        count: Long? = null,
        slot: Long? = null,
        to: Long? = null,
        tracks: List<Long> = emptyList(),
        view: Int? = null,
        parent: String? = null,
        libRev: Long? = null,
        snapRev: Long? = null,
        phoneList: Long? = null,
    ) = tlv {
        enum(Tags.QueueOp.cmd, cmd)
        u32(Tags.QueueOp.rev, rev)
        u32(Tags.QueueOp.offset, offset)
        u32(Tags.QueueOp.count, count)
        u32(Tags.QueueOp.slot, slot)
        u32(Tags.QueueOp.to, to)
        tracks.forEach { u64(Tags.QueueOp.track, it) }
        enum(Tags.QueueOp.view, view)
        str(Tags.QueueOp.parent, parent)
        u32(Tags.QueueOp.libRev, libRev)
        u32(Tags.QueueOp.snapRev, snapRev)
        u32(Tags.QueueOp.phoneList, phoneList)
    }

    fun libGet(view: Int, parent: String?, offset: Long, count: Long, libRev: Long?, snapRev: Long? = null) = tlv {
        enum(Tags.LibGet.view, view)
        str(Tags.LibGet.parent, parent)
        u32(Tags.LibGet.offset, offset)
        u32(Tags.LibGet.count, count)
        u32(Tags.LibGet.libRev, libRev)
        u32(Tags.LibGet.snapRev, snapRev)
    }

    fun action(cmd: Int, track: Long? = null) = tlv {
        enum(Tags.Action.cmd, cmd)
        u64(Tags.Action.track, track)
    }

    fun libDelete(track: Long?, album: Long?, count: Long?, snapRev: Long?, bindToken: ByteArray?, bootId: Long?) = tlv {
        u64(Tags.LibDelete.track, track)
        u64(Tags.LibDelete.album, album)
        u32(Tags.LibDelete.count, count)
        u32(Tags.LibDelete.snapRev, snapRev)
        bytes(Tags.LibDelete.bindToken, bindToken)
        u64(Tags.LibDelete.bootId, bootId)
    }

    fun bindAsk() = tlv {}

    fun qpGet(offset: Long, count: Long, rev: Long? = null, full: Boolean? = null) = tlv {
        u32(Tags.QpGet.offset, offset)
        u32(Tags.QpGet.count, count)
        u32(Tags.QpGet.rev, rev)
        bool(Tags.QpGet.full, full)
    }

    fun qpPin(kind: Int, key: String, on: Boolean, snapRev: Long? = null) = tlv {
        enum(Tags.QpPin.kind, kind)
        str(Tags.QpPin.key, key)
        bool(Tags.QpPin.on, on)
        u32(Tags.QpPin.snapRev, snapRev)
    }

    fun plEdit(
        op: Int,
        source: String? = null,
        favorites: Boolean? = null,
        tracks: List<Long> = emptyList(),
        view: Int? = null,
        parent: String? = null,
        libRev: Long? = null,
        snapRev: Long? = null,
        row: Long? = null,
        step: Int? = null,
        bindToken: ByteArray? = null,
        bootId: Long? = null,
        to: Long? = null,
        name: String? = null,
    ) = tlv {
        enum(Tags.PlEdit.op, op)
        str(Tags.PlEdit.source, source)
        bool(Tags.PlEdit.favorites, favorites)
        tracks.forEach { u64(Tags.PlEdit.track, it) }
        enum(Tags.PlEdit.view, view)
        str(Tags.PlEdit.parent, parent)
        u32(Tags.PlEdit.libRev, libRev)
        u32(Tags.PlEdit.snapRev, snapRev)
        u32(Tags.PlEdit.row, row)
        i32(Tags.PlEdit.step, step)
        bytes(Tags.PlEdit.bindToken, bindToken)
        u64(Tags.PlEdit.bootId, bootId)
        u32(Tags.PlEdit.to, to)
        str(Tags.PlEdit.name, name)
    }

    fun trackInfo(track: Long, snapRev: Long? = null) = tlv {
        u64(Tags.TrackInfo.track, track)
        u32(Tags.TrackInfo.snapRev, snapRev)
    }

    fun imgBegin(kind: Int, name: String, mbid: String?, total: Long, crc: Long, w: Int, h: Int, wrongArtist: Boolean? = null, source: String? = null, credit: String? = null, origin: Int? = null, focus: Pair<Int, Int>? = null, full: Boolean? = null) = tlv {
        enum(Tags.ImgBegin.kind, kind)
        str(Tags.ImgBegin.name, name)
        str(Tags.ImgBegin.mbid, mbid)
        u32(Tags.ImgBegin.total, total)
        u32(Tags.ImgBegin.crc, crc)
        u16(Tags.ImgBegin.w, w)
        u16(Tags.ImgBegin.h, h)
        bool(Tags.ImgBegin.wrongArtist, wrongArtist)
        str(Tags.ImgBegin.source, cap(source))
        str(Tags.ImgBegin.credit, cap(credit))
        enum(Tags.ImgBegin.origin, origin)
        u16(Tags.ImgBegin.focusX, focus?.first)
        u16(Tags.ImgBegin.focusY, focus?.second)
        bool(Tags.ImgBegin.full, full)
    }

    fun imgData(offset: Long, data: ByteArray) = tlv {
        u32(Tags.ImgData.offset, offset)
        bytes(Tags.ImgData.`data`, data)
    }

    fun imgEnd(crc: Long) = tlv { u32(Tags.ImgEnd.crc, crc) }

    fun imgList(offset: Long, count: Long) = tlv {
        u32(Tags.ImgList.offset, offset)
        u32(Tags.ImgList.count, count)
    }

    fun imgDel(name: String) = tlv { str(Tags.ImgDel.name, name) }

    fun imgTag(name: String, origin: Int) = tlv {
        str(Tags.ImgTag.name, name)
        enum(Tags.ImgTag.origin, origin)
    }

    fun artGet(track: Long, px: Int, offset: Long = 0, have: Long? = null) = tlv {
        u64(Tags.ArtGet.track, track)
        u16(Tags.ArtGet.px, px)
        u32(Tags.ArtGet.offset, offset)
        u32(Tags.ArtGet.have, have)
    }

    fun lyrGet(track: Long?, offset: Long, have: Long?, phoneFile: Long? = null, haveFull: Long? = null) = tlv {
        u64(Tags.LyrGet.track, track)
        u32(Tags.LyrGet.offset, offset)
        u32(Tags.LyrGet.have, have)
        u64(Tags.LyrGet.phoneFile, phoneFile)
        u32(Tags.LyrGet.haveFull, haveFull)
    }

    fun lrcPut(track: Long?, libRev: Long?, text: ByteArray, crc: Long, snapRev: Long? = null, phoneFile: Long? = null, src: Int? = null) = tlv {
        u64(Tags.LrcPut.track, track)
        u32(Tags.LrcPut.libRev, libRev)
        u32(Tags.LrcPut.snapRev, snapRev)
        bytes(Tags.LrcPut.text, text)
        u32(Tags.LrcPut.crc, crc)
        u64(Tags.LrcPut.phoneFile, phoneFile)
        enum(Tags.LrcPut.src, src)
    }

    fun lrcDoc(track: Long?, libRev: Long?, rawBytes: Long, data: ByteArray, crc: Long, snapRev: Long? = null, src: Int? = null) = tlv {
        u64(Tags.LrcDoc.track, track)
        u32(Tags.LrcDoc.libRev, libRev)
        u32(Tags.LrcDoc.snapRev, snapRev)
        u32(Tags.LrcDoc.rawBytes, rawBytes)
        bytes(Tags.LrcDoc.data, data)
        u32(Tags.LrcDoc.crc, crc)
        enum(Tags.LrcDoc.src, src)
    }

    fun lrcDel(track: Long?, phoneFile: Long? = null) = tlv {
        u64(Tags.LrcDel.track, track)
        u64(Tags.LrcDel.phoneFile, phoneFile)
    }

    fun fetchSkip(tracks: List<Long>, libRev: Long?, snapRev: Long?) = tlv {
        u32(Tags.FetchSkip.libRev, libRev)
        u32(Tags.FetchSkip.snapRev, snapRev)
        tracks.forEach { u64(Tags.FetchSkip.track, it) }
    }

    fun lyrOffset(track: Long, ms: Int? = null) = tlv {
        u64(Tags.LyrOffset.track, track)
        i32(Tags.LyrOffset.ms, ms)
    }

    fun playLogGet(after: Long, count: Long, card: Boolean? = null) = tlv {
        u32(Tags.PlaylogGet.after, after)
        u32(Tags.PlaylogGet.count, count)
        bool(Tags.PlaylogGet.card, card)
    }

    fun playLogAck(log: Long, upTo: Long?, card: Boolean? = null, doneUpTo: Long? = null) = tlv {
        u64(Tags.PlaylogAck.log, log)
        u32(Tags.PlaylogAck.upTo, upTo)
        u32(Tags.PlaylogAck.doneUpTo, doneUpTo)
        bool(Tags.PlaylogAck.card, card)
    }

    fun scrobAuth(rev: Long?, enabled: Int? = null, auth: List<ScrobAuth> = emptyList(), bindToken: ByteArray? = null) = tlv {
        u32(Tags.ScrobAuthMsg.rev, rev)
        u8(Tags.ScrobAuthMsg.enabled, enabled)
        auth.forEach { a -> rec(Tags.ScrobAuthMsg.auth) { a.write(this) } }
        bytes(Tags.ScrobAuthMsg.bindToken, bindToken)
    }

    fun updBegin(board: String, size: Long, md5: String, sig: ByteArray? = null) = tlv {
        str(Tags.UpdBegin.board, board)
        u32(Tags.UpdBegin.size, size)
        str(Tags.UpdBegin.md5, md5)
        bytes(Tags.UpdBegin.sig, sig)
    }

    fun updData(offset: Long, data: ByteArray) = tlv {
        u32(Tags.UpdData.offset, offset)
        bytes(Tags.UpdData.data, data)
    }

    fun updEnd(md5: String) = tlv { str(Tags.UpdEnd.md5, md5) }

    fun pkgBegin(board: String, size: Long, sha: ByteArray, sig: ByteArray, go: Boolean) = tlv {
        str(Tags.PkgBegin.board, board)
        u32(Tags.PkgBegin.size, size)
        bytes(Tags.PkgBegin.sha, sha)
        bytes(Tags.PkgBegin.sig, sig)
        bool(Tags.PkgBegin.go, go.takeIf { it })
    }

    fun pkgData(offset: Long, data: ByteArray) = tlv {
        u32(Tags.PkgData.offset, offset)
        bytes(Tags.PkgData.data, data)
    }

    fun pkgEnd(sha: ByteArray, go: Boolean) = tlv {
        bytes(Tags.PkgEnd.sha, sha)
        bool(Tags.PkgEnd.go, go.takeIf { it })
    }

    fun appBegin(id: String, version: Long, size: Long, sha: ByteArray) = AppBegin(id, version, size, sha).encode()

    fun appData(offset: Long, data: ByteArray) = AppData(offset, data).encode()

    fun appEnd(sha: ByteArray) = AppEnd(sha).encode()

    fun svcKeys(service: String, keys: List<SvcKey>) = SvcKeys(service, keys).encode()

    fun svcLoginStart(service: String) = SvcLoginStart(service).encode()

    fun svcLogout(service: String, account: String, downloads: Long?) = SvcLogout(service, account, downloads).encode()
}
