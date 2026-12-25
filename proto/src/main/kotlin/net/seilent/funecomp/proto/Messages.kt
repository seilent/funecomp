package net.seilent.funecomp.proto

import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

object Groups {
    val core: Set<Int> = setOf(Msg.HELLO, Msg.PING, Msg.BYE, Msg.STATE, Msg.TRANSPORT, Msg.VOLUME)

    val members: Map<String, Set<Int>> = mapOf(
        "settings" to setOf(Msg.SCHEMA, Msg.SETTINGS, Msg.SET, Msg.DRAFT),
        "eq" to setOf(Msg.EQ, Msg.EQ_SET),
        "library" to setOf(Msg.LIB, Msg.LIB_GET, Msg.PLAY, Msg.ACTION),
        "queue" to setOf(Msg.QUEUE, Msg.QUEUE_OP),
        "image" to setOf(Msg.IMG_BEGIN, Msg.IMG_DATA, Msg.IMG_END, Msg.IMG_LIST, Msg.IMG_DEL, Msg.IMG_ABORT),
        "art" to setOf(Msg.ART_GET),
        "lyrics" to setOf(Msg.LRC_PUT, Msg.LRC_DEL),
        "update" to setOf(Msg.UPD_BEGIN, Msg.UPD_DATA, Msg.UPD_END, Msg.UPD_ABORT),
        "clockAuto" to emptySet(),
        "eqPresets" to setOf(Msg.EQ_PRESET),
        "artBlock" to setOf(Msg.ART_BLOCK),
        "lyricsGet" to setOf(Msg.LYR_GET),
        "artPick" to setOf(Msg.ART_PICK),
        "imgOrigin" to setOf(Msg.IMG_TAG),
        "stateClock" to emptySet(),
        "eqSlots" to emptySet(),
        "eqGraphic" to emptySet(),
        "eqPass" to emptySet(),
        "outputKinds" to emptySet(),
        "rowConfirm" to emptySet(),
        "search" to emptySet(),
        "lyricsOffset" to setOf(Msg.LYR_OFFSET),
        "playLog" to setOf(Msg.PLAYLOG_GET, Msg.PLAYLOG_ACK),
        "genres" to emptySet(),
        "queueAdd" to emptySet(),
        "receiver" to emptySet(),
        "phoneFiles" to setOf(Msg.STREAM_READ, Msg.STREAM_CANCEL, Msg.PHONE_LIST, Msg.PHONE_ART),
        "updSig" to emptySet(),
        "imgSource" to emptySet(),
        "eqStages" to emptySet(),
        "liveRows" to setOf(Msg.LIVE),
        "artId" to emptySet(),
        "svcLogin" to setOf(Msg.SVC_LOGIN, Msg.SVC_LOGIN_END, Msg.SVC_PKCE, Msg.SVC_KEYS),
        "receiverMode" to setOf(Msg.RECEIVER_MODE),
        "libSections" to emptySet(),
        "svcAccount" to setOf(Msg.SVC_LOGIN_START, Msg.SVC_LOGOUT, Msg.SVC_STATE),
        "imgFocusX" to emptySet(),
        "appPkg" to setOf(Msg.APP_BEGIN, Msg.APP_DATA, Msg.APP_END, Msg.APP_ABORT, Msg.APP_STATE),
        "heartState" to emptySet(),
        "trackArtist" to emptySet(),
        "libNext" to emptySet(),
        "libDelete" to setOf(Msg.LIB_DELETE, Msg.BIND_ASK),
        "cardLog" to emptySet(),
        "scrobWifi" to setOf(Msg.SCROB_AUTH),
        "quickplay" to setOf(Msg.QP_GET, Msg.QP_PIN),
        "playlistEdit" to setOf(Msg.PL_EDIT),
        "trackInfo" to setOf(Msg.TRACK_INFO),
        "artistSongs" to emptySet(),
        "books" to emptySet(),
        "web" to setOf(Msg.WEB_PAIR_BEGIN, Msg.WEB_PAIR_END, Msg.WEB_AUTH, Msg.WEB_SEALED, Msg.DEV_NAME, Msg.WEB_ACCOUNT, Msg.WEB_LOGIN_INFO, Msg.WEB_LOGIN_BEGIN, Msg.WEB_LOGIN_END, Msg.WEB_PLAY, Msg.WEB_PLAYED, Msg.WEB_PLAY_END, Msg.WEB_REMOTE, Msg.WEB_SCROB_GET, Msg.WEB_SCROB_LASTFM, Msg.WEB_SCROB_LB, Msg.WEB_SCROB_OUT, Msg.WEB_SCROB),
        "cardFiles" to setOf(Msg.STORAGE_GET, Msg.CARD_LIST, Msg.TRASH_LIST, Msg.CARD_OP, Msg.CARD_PUT, Msg.CARD_DATA, Msg.CARD_MARK, Msg.CARD_END, Msg.CARD_ACK, Msg.CARD_PLAN),
        "libPages" to setOf(Msg.LIB_INDEX),
        "nowState" to emptySet(),
        "rowPages" to emptySet(),
        "about" to emptySet(),
        "updNotice" to setOf(Msg.UPD_NOTICE),
        "playerPkg" to setOf(Msg.PKG_BEGIN, Msg.PKG_DATA, Msg.PKG_END, Msg.PKG_ABORT),
        "lyricsSyl" to setOf(Msg.LRC_DOC),
        "fetchShare" to setOf(Msg.FETCH_SKIP),
        "pkgGo" to emptySet(),
        "srcMade" to emptySet(),
        "playWhole" to emptySet(),
        "lyricsExact" to emptySet(),
        "updWant" to setOf(Msg.UPD_WANT, Msg.UPD_WANT_FAIL),
    )
    val unserved: Set<String> = setOf(
        "eqPass",
        "outputKinds",
        "rowConfirm",
        "receiver",
        "phoneFiles",
        "imgSource",
        "libNext",
        "web",
        "cardFiles",
        "libPages",
        "updNotice",
        "playWhole",
        "lyricsExact",
        "updWant",
    )
    private val bits: Map<String, Int> = Feature.names.entries.associate { it.value to it.key }

    fun group(type: Int): String? = members.entries.firstOrNull { type in it.value }?.key

    fun bit(group: String): Int? = bits[group]

    fun allowed(type: Int, features: Long): Boolean {
        val g = group(type) ?: return true
        val b = bit(g) ?: return false
        return (features ushr b) and 1L == 1L
    }

    fun mask(vararg groups: String): Long = groups.fold(0L) { m, g -> m or (1L shl (bit(g) ?: error("no feature $g"))) }

    val all: Long get() = mask(*members.keys.filter { bit(it) != null && it !in unserved }.toTypedArray())
}

data class Hello(val major: Int, val minor: Int, val appVersion: String?, val features: Long? = null) {
    fun encode() = tlv {
        u32(Tags.Hello.magic, Proto.magic.toLong())
        u16(Tags.Hello.major, major)
        u16(Tags.Hello.minor, minor)
        str(Tags.Hello.appVersion, appVersion)
        u64(Tags.Hello.features, features)
    }

    companion object {
        fun from(n: Node) = Hello(n.int(Tags.Hello.major) ?: -1, n.int(Tags.Hello.minor) ?: -1, n.str(Tags.Hello.appVersion), n.long(Tags.Hello.features))
    }
}

data class HelloReply(
    val major: Int,
    val minor: Int,
    val board: String?,
    val version: String?,
    val screenW: Int?,
    val screenH: Int?,
    val backdropW: Int?,
    val backdropH: Int?,
    val maxPayload: Int,
    val idleMs: Long,
    val busyMs: Long,
    val features: Long,
    val libRev: Long?,
    val settingsRev: Long?,
    val snapRev: Long? = null,
    val eqSlots: List<EqSlot> = emptyList(),
    val bandTypes: List<Int> = emptyList(),
    val phoneMime: List<String> = emptyList(),
    val phoneMaxRate: Long? = null,
    val phoneMaxBits: Int? = null,
    val services: List<SvcInfo> = emptyList(),
    val bindToken: ByteArray? = null,
    val bootId: Long? = null,
    val webNonce: ByteArray? = null,
    val webId: ByteArray? = null,
    val webAccount: Boolean? = null,
    val aboutLines: List<AboutLine> = emptyList(),
    val imageBuild: String? = null,
    val imageVersion: String? = null,
    val pkgMinSeq: Long? = null,
    val pkgArmed: String? = null,
    val pkgGoMin: Long? = null,
    val pkgPrompt: String? = null,
    val pkgWent: PkgWent? = null,
    val playlistsOff: Boolean? = null,
) {
    fun has(group: String) = Groups.bit(group)?.let { (features ushr it) and 1L == 1L } ?: false

    fun encode() = tlv {
        u32(Tags.HelloReply.magic, Proto.magic.toLong())
        u16(Tags.HelloReply.major, major)
        u16(Tags.HelloReply.minor, minor)
        str(Tags.HelloReply.board, board)
        str(Tags.HelloReply.version, version)
        u16(Tags.HelloReply.screenW, screenW)
        u16(Tags.HelloReply.screenH, screenH)
        u16(Tags.HelloReply.backdropW, backdropW)
        u16(Tags.HelloReply.backdropH, backdropH)
        u32(Tags.HelloReply.maxPayload, maxPayload.toLong())
        u32(Tags.HelloReply.idleMs, idleMs)
        u32(Tags.HelloReply.busyMs, busyMs)
        u64(Tags.HelloReply.features, features)
        u32(Tags.HelloReply.libRev, libRev)
        u32(Tags.HelloReply.settingsRev, settingsRev)
        u32(Tags.HelloReply.snapRev, snapRev)
        eqSlots.forEach { e -> rec(Tags.HelloReply.eqSlot) { e.write(this) } }
        bandTypes.forEach { enum(Tags.HelloReply.bandTypes, it) }
        phoneMime.forEach { str(Tags.HelloReply.phoneMime, it) }
        u32(Tags.HelloReply.phoneMaxRate, phoneMaxRate)
        u8(Tags.HelloReply.phoneMaxBits, phoneMaxBits)
        services.forEach { e -> rec(Tags.HelloReply.service) { e.write(this) } }
        bytes(Tags.HelloReply.bindToken, bindToken)
        u64(Tags.HelloReply.bootId, bootId)
        bytes(Tags.HelloReply.webNonce, webNonce)
        bytes(Tags.HelloReply.webId, webId)
        bool(Tags.HelloReply.webAccount, webAccount)
        aboutLines.forEach { a -> rec(Tags.HelloReply.aboutLine) { a.write(this) } }
        str(Tags.HelloReply.imageBuild, imageBuild)
        str(Tags.HelloReply.imageVersion, imageVersion)
        u32(Tags.HelloReply.pkgMinSeq, pkgMinSeq)
        str(Tags.HelloReply.pkgArmed, pkgArmed)
        u32(Tags.HelloReply.pkgGoMin, pkgGoMin)
        str(Tags.HelloReply.pkgPrompt, pkgPrompt)
        pkgWent?.let { w -> rec(Tags.HelloReply.pkgWent) { w.write(this) } }
        bool(Tags.HelloReply.playlistsOff, playlistsOff)
    }

    companion object {
        fun from(n: Node) = HelloReply(
            n.int(Tags.HelloReply.major) ?: -1,
            n.int(Tags.HelloReply.minor) ?: -1,
            n.str(Tags.HelloReply.board),
            n.str(Tags.HelloReply.version),
            n.int(Tags.HelloReply.screenW),
            n.int(Tags.HelloReply.screenH),
            n.int(Tags.HelloReply.backdropW),
            n.int(Tags.HelloReply.backdropH),
            n.int(Tags.HelloReply.maxPayload)?.coerceIn(256, Proto.maxPayload) ?: Proto.maxPayload,
            n.long(Tags.HelloReply.idleMs)?.takeIf { it > 0 } ?: Proto.keepaliveIdleMs.toLong(),
            n.long(Tags.HelloReply.busyMs)?.takeIf { it > 0 } ?: Proto.keepaliveBusyMs.toLong(),
            n.long(Tags.HelloReply.features) ?: 0L,
            n.long(Tags.HelloReply.libRev),
            n.long(Tags.HelloReply.settingsRev),
            n.long(Tags.HelloReply.snapRev),
            n.nodes(Tags.HelloReply.eqSlot).map { EqSlot.from(it) },
            n.ints(Tags.HelloReply.bandTypes),
            n.strs(Tags.HelloReply.phoneMime),
            n.long(Tags.HelloReply.phoneMaxRate),
            n.int(Tags.HelloReply.phoneMaxBits),
            n.nodes(Tags.HelloReply.service).map { SvcInfo.from(it) },
            n.bytes(Tags.HelloReply.bindToken),
            n.long(Tags.HelloReply.bootId),
            n.bytes(Tags.HelloReply.webNonce),
            n.bytes(Tags.HelloReply.webId),
            n.bool(Tags.HelloReply.webAccount),
            n.nodes(Tags.HelloReply.aboutLine).map { AboutLine.from(it) },
            n.str(Tags.HelloReply.imageBuild),
            n.str(Tags.HelloReply.imageVersion),
            n.long(Tags.HelloReply.pkgMinSeq),
            n.str(Tags.HelloReply.pkgArmed),
            n.long(Tags.HelloReply.pkgGoMin),
            n.str(Tags.HelloReply.pkgPrompt),
            n.node(Tags.HelloReply.pkgWent)?.let { PkgWent.from(it) },
            n.bool(Tags.HelloReply.playlistsOff),
        )
    }
}

data class PkgWent(val version: String?, val seq: Long?, val why: Int?) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.PkgWent.version, version)
        u32(Tags.PkgWent.seq, seq)
        enum(Tags.PkgWent.why, why)
    }

    companion object {
        fun from(n: Node) = PkgWent(n.str(Tags.PkgWent.version), n.long(Tags.PkgWent.seq), n.int(Tags.PkgWent.why))
    }
}

data class SvcInfo(
    val id: String?,
    val name: String?,
    val secrets: List<String> = emptyList(),
    val pkce: Boolean? = null,
    val signedIn: Boolean? = null,
    val account: String? = null,
    val downloads: Long? = null,
) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.SvcInfo.id, id)
        str(Tags.SvcInfo.name, name)
        secrets.forEach { str(Tags.SvcInfo.secret, it) }
        bool(Tags.SvcInfo.pkce, pkce)
        bool(Tags.SvcInfo.signedIn, signedIn)
        str(Tags.SvcInfo.account, account)
        u32(Tags.SvcInfo.downloads, downloads)
    }

    override fun toString() = "SvcInfo(id=$id, name=$name, secrets=$secrets, pkce=$pkce, signedIn=$signedIn, downloads=$downloads)"

    companion object {
        fun from(n: Node) = SvcInfo(
            n.str(Tags.SvcInfo.id),
            n.str(Tags.SvcInfo.name),
            n.strs(Tags.SvcInfo.secret),
            n.bool(Tags.SvcInfo.pkce),
            n.bool(Tags.SvcInfo.signedIn),
            n.str(Tags.SvcInfo.account),
            n.long(Tags.SvcInfo.downloads),
        )
    }
}

data class Bye(val reason: Int, val major: Int? = null, val minor: Int? = null) {
    fun encode() = tlv {
        enum(Tags.Bye.reason, reason)
        u16(Tags.Bye.major, major)
        u16(Tags.Bye.minor, minor)
    }

    companion object {
        fun from(n: Node) = Bye(n.int(Tags.Bye.reason) ?: -1, n.int(Tags.Bye.major), n.int(Tags.Bye.minor))
    }
}

data class ErrorReply(val code: Int, val text: String? = null, val refused: List<String> = emptyList(), val copy: Boolean = false, val heldGo: String? = null, val detail: String? = null) {
    fun encode() = tlv {
        u8(Tags.Error.code, code)
        str(Tags.Error.text, text)
        refused.forEach { str(Tags.Error.refused, it) }
        str(Tags.Error.detail, detail)
        bool(Tags.Error.copy, true.takeIf { copy })
        str(Tags.Error.heldGo, heldGo)
    }

    companion object {
        fun from(n: Node) = ErrorReply(
            n.int(Tags.Error.code) ?: -1,
            n.str(Tags.Error.text),
            n.strs(Tags.Error.refused),
            n.bool(Tags.Error.copy) == true,
            n.str(Tags.Error.heldGo),
            n.str(Tags.Error.detail),
        )
    }
}

data class PageInfo(val offset: Long, val total: Long, val more: Boolean) {
    companion object {
        val budget: Int get() = Proto.maxPayload * Proto.pageFillPct / 100

        fun read(n: Node, offset: Int, total: Int, more: Int) =
            PageInfo(n.long(offset) ?: 0, n.long(total) ?: 0, n.bool(more) ?: false)

        fun fill(sizes: List<Int>, from: Int, fixed: Int, budget: Int = this.budget, count: Int = Int.MAX_VALUE): Int {
            var used = fixed
            var n = 0
            while (from + n < sizes.size && n < count) {
                val s = sizes[from + n]
                if (n > 0 && used + s > budget) break
                used += s
                n++
            }
            return n
        }
    }
}

data class AboutLine(val title: String?, val value: String?, val mixed: Boolean? = null) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.AboutLine.title, title)
        str(Tags.AboutLine.value, value)
        bool(Tags.AboutLine.mixed, mixed)
    }

    companion object {
        fun from(n: Node) = AboutLine(n.str(Tags.AboutLine.title), n.str(Tags.AboutLine.value), n.bool(Tags.AboutLine.mixed))
    }
}

data class State(
    val source: Int? = null,
    val output: Int? = null,
    val track: Long? = null,
    val title: String? = null,
    val artist: String? = null,
    val artists: List<String> = emptyList(),
    val mbids: List<String> = emptyList(),
    val durationMs: Long? = null,
    val positionMs: Long? = null,
    val sampleMs: Long? = null,
    val sentMs: Long? = null,
    val playing: Boolean? = null,
    val shuffle: Boolean? = null,
    val repeat: Int? = null,
    val volume: Int? = null,
    val maxVolume: Int? = null,
    val battery: Int? = null,
    val queueRev: Long? = null,
    val slot: Long? = null,
    val slots: Long? = null,
    val libRev: Long? = null,
    val album: String? = null,
    val sleepLeftS: Long? = null,
    val charging: Boolean? = null,
    val cardFreeMiB: Long? = null,
    val cardTotalMiB: Long? = null,
    val volumePct: Int? = null,
    val volumeStepPct: Int? = null,
    val lyrics: Boolean? = null,
    val maxVolumePct: Int? = null,
    val favorite: Boolean? = null,
    val snapRev: Long? = null,
    val lyricsPlain: Boolean? = null,
    val lyricsCrc: Long? = null,
    val positionHeld: Boolean? = null,
    val eqSlot: String? = null,
    val card: Int? = null,
    val lyricsOffsetMs: Int? = null,
    val playLogSeq: Long? = null,
    val receiver: Boolean? = null,
    val phoneName: String? = null,
    val phoneArtCrc: Long? = null,
    val phoneTrackNo: Long? = null,
    val phoneTracks: Long? = null,
    val phoneFile: Long? = null,
    val buffering: Boolean? = null,
    val aheadMs: Long? = null,
    val imgHold: Boolean? = null,
    val updHold: Boolean? = null,
    val eqEarSlot: String? = null,
    val service: String? = null,
    val serviceKey: Long? = null,
    val cardLogSeq: Long? = null,
    val scrobAuthRev: Long? = null,
    val scrobRefused: Int? = null,
    val qpRev: Long? = null,
    val scanFound: Long? = null,
    val book: Boolean? = null,
    val speedPct: Int? = null,
    val sleepEnd: Boolean? = null,
    val scanFailed: Boolean? = null,
    val listKey: String? = null,
    val genre: String? = null,
    val folder: String? = null,
    val albumKey: String? = null,
    val aboutLines: List<AboutLine> = emptyList(),
    val appsWord: String? = null,
    val scrobParked: Int? = null,
    val scrobWord: String? = null,
    val lyricsSyl: Int? = null,
    val lyricsCrcFull: Long? = null,
    val isrc: String? = null,
    val cardQueue: Boolean? = null,
    val artRev: Long? = null,
    val lyricsFrom: Int? = null,
    val heart: Int? = null,
) {
    val library: Long? get() = track?.takeIf { it != 0L && service == null }

    fun encode() = tlv {
        enum(Tags.State.source, source)
        enum(Tags.State.output, output)
        u64(Tags.State.track, track)
        str(Tags.State.title, title)
        str(Tags.State.artist, artist)
        artists.forEach { str(Tags.State.artists, it) }
        mbids.forEach { str(Tags.State.mbids, it) }
        u32(Tags.State.durationMs, durationMs)
        u32(Tags.State.positionMs, positionMs)
        u64(Tags.State.sampleMs, sampleMs)
        u64(Tags.State.sentMs, sentMs)
        bool(Tags.State.playing, playing)
        bool(Tags.State.positionHeld, positionHeld)
        bool(Tags.State.shuffle, shuffle)
        enum(Tags.State.repeat, repeat)
        u16(Tags.State.volume, volume)
        u16(Tags.State.maxVolume, maxVolume)
        u8(Tags.State.battery, battery)
        u32(Tags.State.queueRev, queueRev)
        u32(Tags.State.slot, slot)
        u32(Tags.State.slots, slots)
        u32(Tags.State.libRev, libRev)
        str(Tags.State.album, album)
        u32(Tags.State.sleepLeftS, sleepLeftS)
        bool(Tags.State.charging, charging)
        u32(Tags.State.cardFreeMiB, cardFreeMiB)
        u32(Tags.State.cardTotalMiB, cardTotalMiB)
        u8(Tags.State.volumePct, volumePct)
        u8(Tags.State.volumeStepPct, volumeStepPct)
        bool(Tags.State.lyrics, lyrics)
        bool(Tags.State.lyricsPlain, lyricsPlain)
        u8(Tags.State.maxVolumePct, maxVolumePct)
        bool(Tags.State.favorite, favorite)
        enum(Tags.State.heart, heart)
        u32(Tags.State.snapRev, snapRev)
        u32(Tags.State.lyricsCrc, lyricsCrc)
        str(Tags.State.eqSlot, eqSlot)
        enum(Tags.State.card, card)
        i32(Tags.State.lyricsOffsetMs, lyricsOffsetMs)
        u32(Tags.State.playLogSeq, playLogSeq)
        bool(Tags.State.receiver, receiver)
        str(Tags.State.phoneName, phoneName)
        u32(Tags.State.phoneArtCrc, phoneArtCrc)
        u32(Tags.State.phoneTrackNo, phoneTrackNo)
        u32(Tags.State.phoneTracks, phoneTracks)
        u64(Tags.State.phoneFile, phoneFile)
        bool(Tags.State.buffering, buffering)
        u32(Tags.State.aheadMs, aheadMs)
        bool(Tags.State.imgHold, imgHold)
        bool(Tags.State.updHold, updHold)
        str(Tags.State.eqEarSlot, eqEarSlot)
        str(Tags.State.service, service)
        u64(Tags.State.serviceKey, serviceKey)
        u32(Tags.State.cardLogSeq, cardLogSeq)
        u32(Tags.State.scrobAuthRev, scrobAuthRev)
        u8(Tags.State.scrobRefused, scrobRefused)
        u32(Tags.State.qpRev, qpRev)
        u32(Tags.State.scanFound, scanFound)
        bool(Tags.State.book, book)
        u16(Tags.State.speedPct, speedPct)
        bool(Tags.State.sleepEnd, sleepEnd)
        bool(Tags.State.scanFailed, scanFailed)
        str(Tags.State.listKey, listKey)
        str(Tags.State.genre, genre)
        str(Tags.State.folder, folder)
        str(Tags.State.albumKey, albumKey)
        aboutLines.forEach { a -> rec(Tags.State.aboutLine) { a.write(this) } }
        str(Tags.State.appsWord, appsWord)
        u8(Tags.State.scrobParked, scrobParked)
        str(Tags.State.scrobWord, scrobWord)
        u8(Tags.State.lyricsSyl, lyricsSyl)
        enum(Tags.State.lyricsFrom, lyricsFrom)
        u32(Tags.State.lyricsCrcFull, lyricsCrcFull)
        str(Tags.State.isrc, isrc)
        u32(Tags.State.artRev, artRev)
        bool(Tags.State.cardQueue, cardQueue)
    }

    companion object {
        fun from(n: Node) = State(
            n.int(Tags.State.source),
            n.int(Tags.State.output),
            n.long(Tags.State.track),
            n.str(Tags.State.title),
            n.str(Tags.State.artist),
            n.strs(Tags.State.artists),
            n.strs(Tags.State.mbids),
            n.long(Tags.State.durationMs),
            n.long(Tags.State.positionMs),
            n.long(Tags.State.sampleMs),
            n.long(Tags.State.sentMs),
            n.bool(Tags.State.playing),
            n.bool(Tags.State.shuffle),
            n.int(Tags.State.repeat),
            n.int(Tags.State.volume),
            n.int(Tags.State.maxVolume),
            n.int(Tags.State.battery),
            n.long(Tags.State.queueRev),
            n.long(Tags.State.slot),
            n.long(Tags.State.slots),
            n.long(Tags.State.libRev),
            n.str(Tags.State.album),
            n.long(Tags.State.sleepLeftS),
            n.bool(Tags.State.charging),
            n.long(Tags.State.cardFreeMiB),
            n.long(Tags.State.cardTotalMiB),
            n.int(Tags.State.volumePct),
            n.int(Tags.State.volumeStepPct),
            n.bool(Tags.State.lyrics),
            n.int(Tags.State.maxVolumePct),
            n.bool(Tags.State.favorite),
            n.long(Tags.State.snapRev),
            n.bool(Tags.State.lyricsPlain),
            n.long(Tags.State.lyricsCrc),
            n.bool(Tags.State.positionHeld),
            n.str(Tags.State.eqSlot),
            n.int(Tags.State.card),
            n.int(Tags.State.lyricsOffsetMs),
            n.long(Tags.State.playLogSeq),
            n.bool(Tags.State.receiver),
            n.str(Tags.State.phoneName),
            n.long(Tags.State.phoneArtCrc),
            n.long(Tags.State.phoneTrackNo),
            n.long(Tags.State.phoneTracks),
            n.long(Tags.State.phoneFile),
            n.bool(Tags.State.buffering),
            n.long(Tags.State.aheadMs),
            n.bool(Tags.State.imgHold),
            n.bool(Tags.State.updHold),
            n.str(Tags.State.eqEarSlot),
            n.str(Tags.State.service),
            n.long(Tags.State.serviceKey),
            n.long(Tags.State.cardLogSeq),
            n.long(Tags.State.scrobAuthRev),
            n.int(Tags.State.scrobRefused),
            n.long(Tags.State.qpRev),
            n.long(Tags.State.scanFound),
            n.bool(Tags.State.book),
            n.int(Tags.State.speedPct),
            n.bool(Tags.State.sleepEnd),
            n.bool(Tags.State.scanFailed),
            n.str(Tags.State.listKey),
            n.str(Tags.State.genre),
            n.str(Tags.State.folder),
            n.str(Tags.State.albumKey),
            n.nodes(Tags.State.aboutLine).map { AboutLine.from(it) },
            n.str(Tags.State.appsWord),
            n.int(Tags.State.scrobParked),
            n.str(Tags.State.scrobWord),
            n.int(Tags.State.lyricsSyl),
            n.long(Tags.State.lyricsCrcFull),
            n.str(Tags.State.isrc),
            n.bool(Tags.State.cardQueue),
            n.long(Tags.State.artRev),
            n.int(Tags.State.lyricsFrom),
        )
    }
}

data class Row(
    val key: String?,
    val label: String?,
    val pivot: String?,
    val kind: Int?,
    val values: List<String> = emptyList(),
    val min: Int? = null,
    val max: Int? = null,
    val step: Int? = null,
    val words: List<String> = emptyList(),
    val flags: List<Int> = emptyList(),
    val sub: String? = null,
    val page: String? = null,
) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.Row.key, key)
        str(Tags.Row.label, label)
        str(Tags.Row.pivot, pivot)
        enum(Tags.Row.kind, kind)
        values.forEach { str(Tags.Row.`value`, it) }
        i32(Tags.Row.min, min)
        i32(Tags.Row.max, max)
        i32(Tags.Row.step, step)
        words.forEach { str(Tags.Row.word, it) }
        flags.forEach { enum(Tags.Row.flag, it) }
        str(Tags.Row.sub, sub)
        str(Tags.Row.page, page)
    }

    val size: Int get() = TlvWriter().rec(Tags.Schema.row) { write(this) }.size

    companion object {
        fun from(n: Node) = Row(
            n.str(Tags.Row.key),
            n.str(Tags.Row.label),
            n.str(Tags.Row.pivot),
            n.int(Tags.Row.kind),
            n.strs(Tags.Row.`value`),
            n.int(Tags.Row.min),
            n.int(Tags.Row.max),
            n.int(Tags.Row.step),
            n.strs(Tags.Row.word),
            n.ints(Tags.Row.flag),
            n.str(Tags.Row.sub),
            n.str(Tags.Row.page),
        )
    }
}

data class Schema(
    val rev: Long?,
    val pivot: String?,
    val pivotIndex: Int?,
    val pivotCount: Int?,
    val page: PageInfo,
    val rows: List<Row>,
) {
    val last: Boolean get() = !page.more && pivotIndex != null && pivotCount != null && pivotIndex == pivotCount - 1

    fun encode() = tlv {
        str(Tags.Schema.pivot, pivot)
        u32(Tags.Schema.offset, page.offset)
        u32(Tags.Schema.total, page.total)
        bool(Tags.Schema.more, page.more)
        rows.forEach { r -> rec(Tags.Schema.row) { r.write(this) } }
        u32(Tags.Schema.rev, rev)
        u8(Tags.Schema.pivotIndex, pivotIndex)
        u8(Tags.Schema.pivotCount, pivotCount)
    }

    companion object {
        fun from(n: Node) = Schema(
            n.long(Tags.Schema.rev),
            n.str(Tags.Schema.pivot),
            n.int(Tags.Schema.pivotIndex),
            n.int(Tags.Schema.pivotCount),
            PageInfo.read(n, Tags.Schema.offset, Tags.Schema.total, Tags.Schema.more),
            n.nodes(Tags.Schema.row).map { Row.from(it) },
        )
    }
}

data class Settings(val rev: Long, val text: String) {
    fun encode() = tlv {
        u32(Tags.Settings.rev, rev)
        str(Tags.Settings.text, text)
    }

    companion object {
        fun from(n: Node) = Settings(n.long(Tags.Settings.rev) ?: 0, n.str(Tags.Settings.text) ?: "")
    }
}

data class Live(val rev: Long, val text: String) {
    fun encode() = tlv {
        u32(Tags.Live.rev, rev)
        str(Tags.Live.text, text)
    }

    companion object {
        fun from(n: Node) = Live(n.long(Tags.Live.rev) ?: 0, n.str(Tags.Live.text) ?: "")
    }
}

data class Band(val type: Int, val grid: Int, val milliHz: Int, val gain10: Int, val q100: Int) {
    fun write(o: TlvWriter) = o.apply {
        enum(Tags.Band.type, type)
        i32(Tags.Band.grid, grid)
        i32(Tags.Band.milliHz, milliHz)
        i32(Tags.Band.gain10, gain10)
        i32(Tags.Band.q100, q100)
    }

    companion object {
        fun from(n: Node) = Band(
            n.int(Tags.Band.type) ?: -1,
            n.int(Tags.Band.grid) ?: -1,
            n.int(Tags.Band.milliHz) ?: 0,
            n.int(Tags.Band.gain10) ?: 0,
            n.int(Tags.Band.q100) ?: 0,
        )
    }
}

data class Profile(val preamp10: Int, val bands: List<Band>, val autoPreamp: Boolean = false) {
    fun write(o: TlvWriter) = o.apply {
        i32(Tags.Profile.preamp10, preamp10)
        bool(Tags.Profile.autoPreamp, true.takeIf { autoPreamp })
        bands.forEach { b -> rec(Tags.Profile.band) { b.write(this) } }
    }

    companion object {
        fun from(n: Node) = Profile(n.int(Tags.Profile.preamp10) ?: 0, n.nodes(Tags.Profile.band).map { Band.from(it) }, n.bool(Tags.Profile.autoPreamp) == true)
    }
}

data class EqName(val key: String, val name: String?, val preset: Boolean? = null) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.EqName.key, key)
        str(Tags.EqName.name, name)
        bool(Tags.EqName.preset, preset)
    }

    val size: Int get() = TlvWriter().rec(Tags.Eq.profile) { write(this) }.size
}

data class EqSlot(val key: String?, val label: String?) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.EqSlot.key, key)
        str(Tags.EqSlot.label, label)
    }

    companion object {
        fun from(n: Node) = EqSlot(n.str(Tags.EqSlot.key), n.str(Tags.EqSlot.label))
    }
}

data class GraphicBand(val grid: Int, val gain10: Int) {
    fun write(o: TlvWriter) = o.apply {
        i32(Tags.GraphicBand.grid, grid)
        i32(Tags.GraphicBand.gain10, gain10)
    }

    companion object {
        fun from(n: Node) = GraphicBand(n.int(Tags.GraphicBand.grid) ?: -1, n.int(Tags.GraphicBand.gain10) ?: 0)
    }
}

data class Graphic(val preamp10: Int, val bands: List<GraphicBand>) {
    fun write(o: TlvWriter) = o.apply {
        i32(Tags.Graphic.preamp10, preamp10)
        bands.forEach { b -> rec(Tags.Graphic.band) { b.write(this) } }
    }

    companion object {
        fun from(n: Node) = Graphic(n.int(Tags.Graphic.preamp10) ?: 0, n.nodes(Tags.Graphic.band).map { GraphicBand.from(it) })
    }
}

data class Eq(
    val output: Int?,
    val key: String?,
    val names: List<EqName>,
    val ints: Profile?,
    val page: PageInfo,
    val slot: String? = null,
    val mode: Int? = null,
    val graphicKey: String? = null,
    val graphicNames: List<EqName> = emptyList(),
    val gains: Graphic? = null,
    val graphicOffset: Long? = null,
    val graphicTotal: Long? = null,
    val on: Boolean? = null,
    val target: Long? = null,
    val headset: String? = null,
    val origin: String? = null,
    val total10: Int? = null,
    val totalOff: String? = null,
    val peak10: Int? = null,
    val act: List<Int> = emptyList(),
) {
    fun encode() = tlv {
        enum(Tags.Eq.output, output)
        str(Tags.Eq.slot, slot)
        str(Tags.Eq.key, key)
        names.forEach { e -> rec(Tags.Eq.profile) { e.write(this) } }
        ints?.let { p -> rec(Tags.Eq.ints) { p.write(this) } }
        u32(Tags.Eq.offset, page.offset)
        u32(Tags.Eq.total, page.total)
        bool(Tags.Eq.more, page.more)
        enum(Tags.Eq.mode, mode)
        str(Tags.Eq.graphicKey, graphicKey)
        gains?.let { g -> rec(Tags.Eq.gains) { g.write(this) } }
        graphicNames.forEach { e -> rec(Tags.Eq.graphicName) { e.write(this) } }
        u32(Tags.Eq.graphicOffset, graphicOffset)
        u32(Tags.Eq.graphicTotal, graphicTotal)
        bool(Tags.Eq.on, on)
        u32(Tags.Eq.target, target)
        str(Tags.Eq.headset, headset)
        str(Tags.Eq.origin, origin)
        i32(Tags.Eq.total10, total10)
        str(Tags.Eq.totalOff, totalOff)
        i32(Tags.Eq.peak10, peak10)
        act.forEach { enum(Tags.Eq.act, it) }
    }

    companion object {
        private fun names(n: Node, tag: Int) = n.nodes(tag).map { EqName(it.str(Tags.EqName.key) ?: "", it.str(Tags.EqName.name), it.bool(Tags.EqName.preset)) }

        fun from(n: Node) = Eq(
            n.int(Tags.Eq.output),
            n.str(Tags.Eq.key),
            names(n, Tags.Eq.profile),
            n.node(Tags.Eq.ints)?.let { Profile.from(it) },
            PageInfo.read(n, Tags.Eq.offset, Tags.Eq.total, Tags.Eq.more),
            n.str(Tags.Eq.slot),
            n.int(Tags.Eq.mode),
            n.str(Tags.Eq.graphicKey),
            names(n, Tags.Eq.graphicName),
            n.node(Tags.Eq.gains)?.let { Graphic.from(it) },
            n.long(Tags.Eq.graphicOffset),
            n.long(Tags.Eq.graphicTotal),
            n.bool(Tags.Eq.on),
            n.long(Tags.Eq.target),
            n.str(Tags.Eq.headset),
            n.str(Tags.Eq.origin),
            n.int(Tags.Eq.total10),
            n.str(Tags.Eq.totalOff),
            n.int(Tags.Eq.peak10),
            n.ints(Tags.Eq.act),
        )
    }
}

data class QueueItem(
    val track: Long?,
    val title: String?,
    val artists: List<String> = emptyList(),
    val mbids: List<String> = emptyList(),
    val album: String? = null,
    val durationMs: Long? = null,
    val lyrics: Boolean? = null,
    val lyricsPlain: Boolean? = null,
    val phoneFile: Long? = null,
    val service: String? = null,
    val serviceKey: Long? = null,
    val book: Boolean? = null,
    val lyricsSyl: Int? = null,
    val isrc: String? = null,
    val lyricsFrom: Int? = null,
) {
    val library: Long? get() = track?.takeIf { it != 0L && service == null }

    fun write(o: TlvWriter) = o.apply {
        u64(Tags.QueueItem.track, track)
        str(Tags.QueueItem.title, title)
        artists.forEach { str(Tags.QueueItem.artists, it) }
        mbids.forEach { str(Tags.QueueItem.mbids, it) }
        str(Tags.QueueItem.album, album)
        u32(Tags.QueueItem.durationMs, durationMs)
        bool(Tags.QueueItem.lyrics, lyrics)
        bool(Tags.QueueItem.lyricsPlain, lyricsPlain)
        u64(Tags.QueueItem.phoneFile, phoneFile)
        str(Tags.QueueItem.service, service)
        u64(Tags.QueueItem.serviceKey, serviceKey)
        bool(Tags.QueueItem.book, book)
        u8(Tags.QueueItem.lyricsSyl, lyricsSyl)
        str(Tags.QueueItem.isrc, isrc)
        enum(Tags.QueueItem.lyricsFrom, lyricsFrom)
    }

    val size: Int get() = TlvWriter().rec(Tags.Queue.item) { write(this) }.size
}

data class Queue(val rev: Long, val page: PageInfo, val items: List<QueueItem>) {
    fun encode() = tlv {
        u32(Tags.Queue.rev, rev)
        u32(Tags.Queue.offset, page.offset)
        u32(Tags.Queue.total, page.total)
        bool(Tags.Queue.more, page.more)
        items.forEach { i -> rec(Tags.Queue.item) { i.write(this) } }
    }

    companion object {
        fun from(n: Node) = Queue(
            n.long(Tags.Queue.rev) ?: 0,
            PageInfo.read(n, Tags.Queue.offset, Tags.Queue.total, Tags.Queue.more),
            n.nodes(Tags.Queue.item).map {
                QueueItem(
                    it.long(Tags.QueueItem.track), it.str(Tags.QueueItem.title), it.strs(Tags.QueueItem.artists), it.strs(Tags.QueueItem.mbids),
                    it.str(Tags.QueueItem.album), it.long(Tags.QueueItem.durationMs), it.bool(Tags.QueueItem.lyrics),
                    it.bool(Tags.QueueItem.lyricsPlain), it.long(Tags.QueueItem.phoneFile), it.str(Tags.QueueItem.service), it.long(Tags.QueueItem.serviceKey),
                    it.bool(Tags.QueueItem.book), it.int(Tags.QueueItem.lyricsSyl), it.str(Tags.QueueItem.isrc), it.int(Tags.QueueItem.lyricsFrom),
                )
            },
        )
    }
}

data class LibRow(
    val name: String?,
    val count: Long?,
    val first: Long?,
    val key: String?,
    val mbid: String? = null,
    val artist: String? = null,
    val noDelete: Boolean? = null,
    val album: String? = null,
    val albumKey: String? = null,
    val albumArtist: String? = null,
    val writable: Boolean? = null,
    val codec: Int? = null,
    val durationMs: Long? = null,
    val year: Int? = null,
    val favorite: Boolean? = null,
    val spotMs: Long? = null,
    val art: Long? = null,
) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.LibRow.name, name)
        u32(Tags.LibRow.count, count)
        u64(Tags.LibRow.first, first)
        str(Tags.LibRow.key, key)
        str(Tags.LibRow.mbid, mbid)
        str(Tags.LibRow.artist, artist)
        u64(Tags.LibRow.art, art)
        bool(Tags.LibRow.noDelete, noDelete)
        str(Tags.LibRow.album, album)
        str(Tags.LibRow.albumKey, albumKey)
        str(Tags.LibRow.albumArtist, albumArtist)
        bool(Tags.LibRow.writable, writable)
        u8(Tags.LibRow.codec, codec)
        u32(Tags.LibRow.durationMs, durationMs)
        u16(Tags.LibRow.year, year)
        bool(Tags.LibRow.favorite, favorite)
        u32(Tags.LibRow.spotMs, spotMs)
    }

    val size: Int get() = TlvWriter().rec(Tags.Lib.row) { write(this) }.size
}

fun listView(view: Int?) = view == Enums.View.playlists || view == Enums.View.favorites || view == Enums.View.disliked

data class LibSection(val letter: String?, val rows: Long?) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.LibSection.letter, letter)
        u32(Tags.LibSection.rows, rows)
    }
}

data class Lib(val libRev: Long, val view: Int, val parent: String?, val page: PageInfo, val rows: List<LibRow>, val snapRev: Long? = null, val sections: List<LibSection> = emptyList()) {
    fun encode() = tlv {
        u32(Tags.Lib.libRev, libRev)
        enum(Tags.Lib.view, view)
        str(Tags.Lib.parent, parent)
        u32(Tags.Lib.snapRev, snapRev)
        sections.forEach { c -> rec(Tags.Lib.section) { c.write(this) } }
        u32(Tags.Lib.offset, page.offset)
        u32(Tags.Lib.total, page.total)
        bool(Tags.Lib.more, page.more)
        rows.forEach { r -> rec(Tags.Lib.row) { r.write(this) } }
    }

    companion object {
        fun from(n: Node) = Lib(
            n.long(Tags.Lib.libRev) ?: 0,
            n.int(Tags.Lib.view) ?: -1,
            n.str(Tags.Lib.parent),
            PageInfo.read(n, Tags.Lib.offset, Tags.Lib.total, Tags.Lib.more),
            n.nodes(Tags.Lib.row).map {
                LibRow(
                    it.str(Tags.LibRow.name), it.long(Tags.LibRow.count), it.long(Tags.LibRow.first), it.str(Tags.LibRow.key), it.str(Tags.LibRow.mbid), it.str(Tags.LibRow.artist), it.bool(Tags.LibRow.noDelete),
                    it.str(Tags.LibRow.album), it.str(Tags.LibRow.albumKey), it.str(Tags.LibRow.albumArtist), it.bool(Tags.LibRow.writable),
                    it.int(Tags.LibRow.codec), it.long(Tags.LibRow.durationMs), it.int(Tags.LibRow.year), it.bool(Tags.LibRow.favorite), it.long(Tags.LibRow.spotMs), it.long(Tags.LibRow.art),
                )
            },
            n.long(Tags.Lib.snapRev),
            n.nodes(Tags.Lib.section).map { LibSection(it.str(Tags.LibSection.letter), it.long(Tags.LibSection.rows)) },
        )
    }
}

data class SetReply(val rev: Long, val kept: List<String>, val refused: List<String>) {
    fun encode() = tlv {
        u32(Tags.SetReply.rev, rev)
        kept.forEach { str(Tags.SetReply.kept, it) }
        refused.forEach { str(Tags.SetReply.refused, it) }
    }

    companion object {
        fun from(n: Node) = SetReply(n.long(Tags.SetReply.rev) ?: 0, n.strs(Tags.SetReply.kept), n.strs(Tags.SetReply.refused))
    }
}

data class DraftReply(val status: Int?) {
    fun encode() = tlv {
        enum(Tags.DraftReply.status, status)
    }

    companion object {
        fun from(n: Node) = DraftReply(n.int(Tags.DraftReply.status))
    }
}

data class ImgBeginReply(val offset: Long, val crc: Long) {
    fun encode() = tlv {
        u32(Tags.ImgBeginReply.offset, offset)
        u32(Tags.ImgBeginReply.crc, crc)
    }

    companion object {
        fun from(n: Node) = ImgBeginReply(n.long(Tags.ImgBeginReply.offset) ?: 0, n.long(Tags.ImgBeginReply.crc) ?: 0)
    }
}

data class ImgEntry(
    val name: String,
    val mbid: String?,
    val origins: List<Int> = emptyList(),
    val full: Boolean? = null,
    val shownS: Long? = null,
    val crc: Long? = null,
    val srcCrc: Long? = null,
    val srcMadeS: Long? = null,
    val by: Int? = null,
) {
    val size: Int get() = TlvWriter().rec(Tags.ImgListReply.entry) { write(this) }.size

    fun write(w: TlvWriter) = w.apply {
        str(Tags.ImgEntry.name, name)
        str(Tags.ImgEntry.mbid, mbid)
        origins.forEach { enum(Tags.ImgEntry.origin, it) }
        bool(Tags.ImgEntry.full, full)
        u32(Tags.ImgEntry.shownS, shownS)
        u32(Tags.ImgEntry.crc, crc)
        u32(Tags.ImgEntry.srcCrc, srcCrc)
        u32(Tags.ImgEntry.srcMadeS, srcMadeS)
        if (by != null) rec(Tags.ImgEntry.prov) { enum(Tags.Prov.by, by) }
    }

    companion object {
        fun from(n: Node) = ImgEntry(
            n.str(Tags.ImgEntry.name) ?: "",
            n.str(Tags.ImgEntry.mbid),
            n.ints(Tags.ImgEntry.origin),
            n.bool(Tags.ImgEntry.full),
            n.long(Tags.ImgEntry.shownS),
            n.long(Tags.ImgEntry.crc),
            n.long(Tags.ImgEntry.srcCrc),
            n.long(Tags.ImgEntry.srcMadeS),
            n.node(Tags.ImgEntry.prov)?.int(Tags.Prov.by),
        )
    }
}

data class ImgListReply(val page: PageInfo, val entries: List<ImgEntry>, val bytes: Long? = null, val cap: Long? = null, val srcRoom: Long? = null) {
    fun encode() = tlv {
        u32(Tags.ImgListReply.offset, page.offset)
        u32(Tags.ImgListReply.total, page.total)
        bool(Tags.ImgListReply.more, page.more)
        entries.forEach { e ->
            rec(Tags.ImgListReply.entry) { e.write(this) }
        }
        u64(Tags.ImgListReply.bytes, bytes)
        u64(Tags.ImgListReply.cap, cap)
        u64(Tags.ImgListReply.srcRoom, srcRoom)
    }

    companion object {
        fun from(n: Node) = ImgListReply(
            PageInfo.read(n, Tags.ImgListReply.offset, Tags.ImgListReply.total, Tags.ImgListReply.more),
            n.nodes(Tags.ImgListReply.entry).map { ImgEntry.from(it) },
            n.long(Tags.ImgListReply.bytes),
            n.long(Tags.ImgListReply.cap),
            n.long(Tags.ImgListReply.srcRoom),
        )
    }
}

data class ImgAbort(val name: String, val offset: Long, val code: Int) {
    fun encode() = tlv {
        str(Tags.ImgAbort.name, name)
        u32(Tags.ImgAbort.offset, offset)
        enum(Tags.ImgAbort.code, code)
    }

    companion object {
        fun from(n: Node) = ImgAbort(n.str(Tags.ImgAbort.name) ?: "", n.long(Tags.ImgAbort.offset) ?: 0, n.int(Tags.ImgAbort.code) ?: -1)
    }
}

data class ArtGetReply(val crc: Long?, val total: Long?, val w: Int?, val h: Int?, val offset: Long, val data: ByteArray?, val art: Long? = null) {
    fun encode() = tlv {
        u32(Tags.ArtGetReply.crc, crc)
        u32(Tags.ArtGetReply.total, total)
        u16(Tags.ArtGetReply.w, w)
        u16(Tags.ArtGetReply.h, h)
        u64(Tags.ArtGetReply.art, art)
        u32(Tags.ArtGetReply.offset, offset)
        bytes(Tags.ArtGetReply.data, data)
    }

    companion object {
        fun from(n: Node) = ArtGetReply(
            n.long(Tags.ArtGetReply.crc),
            n.long(Tags.ArtGetReply.total),
            n.int(Tags.ArtGetReply.w),
            n.int(Tags.ArtGetReply.h),
            n.long(Tags.ArtGetReply.offset) ?: 0,
            n.bytes(Tags.ArtGetReply.data),
            n.long(Tags.ArtGetReply.art),
        )
    }
}

data class ArtBlock(val cmd: Int?, val name: String?, val mbid: String?, val crc: Long?) {
    fun encode() = tlv {
        enum(Tags.ArtBlock.cmd, cmd)
        str(Tags.ArtBlock.name, name)
        str(Tags.ArtBlock.mbid, mbid)
        u32(Tags.ArtBlock.crc, crc)
    }

    companion object {
        fun from(n: Node) = ArtBlock(n.int(Tags.ArtBlock.cmd), n.str(Tags.ArtBlock.name), n.str(Tags.ArtBlock.mbid), n.long(Tags.ArtBlock.crc))
    }
}

data class LyrWord(val byte: Int, val ms: Int, val end: Int, val joins: Boolean) {
    companion object {
        private const val SIZE = 10

        fun pack(words: List<LyrWord>): ByteArray {
            val o = ByteArrayOutputStream(words.size * SIZE)
            for (w in words) {
                val v = w.byte or (if (w.joins) 0x8000 else 0)
                o.write(v)
                o.write(v ushr 8)
                for (x in intArrayOf(w.ms, w.end)) for (i in 0 until 4) o.write(x ushr (8 * i))
            }
            return o.toByteArray()
        }

        fun unpack(b: ByteArray): List<LyrWord> {
            if (b.size % SIZE != 0) throw ProtoException("badValue", "words has ${b.size} bytes, wants a multiple of $SIZE")
            fun le(at: Int, n: Int): Int {
                var v = 0
                for (i in n - 1 downTo 0) v = (v shl 8) or (b[at + i].toInt() and 0xFF)
                return v
            }
            return List(b.size / SIZE) { k ->
                val v = le(k * SIZE, 2)
                LyrWord(v and 0x7FFF, le(k * SIZE + 2, 4), le(k * SIZE + 6, 4), v and 0x8000 != 0)
            }
        }
    }
}

data class LyrRole(val kind: Int?, val text: String, val words: List<LyrWord> = emptyList()) {
    fun write(o: TlvWriter) = o.apply {
        enum(Tags.LyrRole.kind, kind)
        str(Tags.LyrRole.text, text)
        if (words.isNotEmpty()) bytes(Tags.LyrRole.words, LyrWord.pack(words))
    }

    companion object {
        fun from(n: Node) = LyrRole(n.int(Tags.LyrRole.kind), n.str(Tags.LyrRole.text) ?: "", n.bytes(Tags.LyrRole.words)?.let { LyrWord.unpack(it) } ?: emptyList())
    }
}

data class LyrLine(val ms: Long?, val text: String, val endMs: Int? = null, val words: List<LyrWord> = emptyList(), val roles: List<LyrRole> = emptyList()) {
    fun write(o: TlvWriter) = o.apply {
        u32(Tags.LyrLine.ms, ms)
        str(Tags.LyrLine.text, text)
        i32(Tags.LyrLine.endMs, endMs)
        if (words.isNotEmpty()) bytes(Tags.LyrLine.words, LyrWord.pack(words))
        roles.forEach { r -> rec(Tags.LyrLine.role) { r.write(this) } }
    }

    val size: Int get() = TlvWriter().rec(Tags.LyrGetReply.line) { write(this) }.size

    companion object {
        fun from(n: Node) = LyrLine(
            n.long(Tags.LyrLine.ms),
            n.str(Tags.LyrLine.text) ?: "",
            n.int(Tags.LyrLine.endMs),
            n.bytes(Tags.LyrLine.words)?.let { LyrWord.unpack(it) } ?: emptyList(),
            n.nodes(Tags.LyrLine.role).map { LyrRole.from(it) },
        )
    }
}

data class ArtPick(val name: String?, val mbid: String?) {
    fun encode() = tlv {
        str(Tags.ArtPick.name, name)
        str(Tags.ArtPick.mbid, mbid)
    }

    companion object {
        fun from(n: Node) = ArtPick(n.str(Tags.ArtPick.name), n.str(Tags.ArtPick.mbid))
    }
}

data class ArtPickReply(val shown: Boolean?) {
    fun encode() = tlv { bool(Tags.ArtPickReply.shown, shown) }

    companion object {
        fun from(n: Node) = ArtPickReply(n.bool(Tags.ArtPickReply.shown))
    }
}

data class LyrGetReply(val crc: Long?, val kind: Int?, val total: Long?, val offset: Long?, val more: Boolean?, val lines: List<LyrLine>, val offsetMs: Int? = null, val crcFull: Long? = null) {
    fun encode() = tlv {
        u32(Tags.LyrGetReply.crc, crc)
        enum(Tags.LyrGetReply.kind, kind)
        u32(Tags.LyrGetReply.total, total)
        u32(Tags.LyrGetReply.offset, offset)
        bool(Tags.LyrGetReply.more, more)
        lines.forEach { l -> rec(Tags.LyrGetReply.line) { l.write(this) } }
        i32(Tags.LyrGetReply.offsetMs, offsetMs)
        u32(Tags.LyrGetReply.crcFull, crcFull)
    }

    companion object {
        fun from(n: Node) = LyrGetReply(
            n.long(Tags.LyrGetReply.crc),
            n.int(Tags.LyrGetReply.kind),
            n.long(Tags.LyrGetReply.total),
            n.long(Tags.LyrGetReply.offset),
            n.bool(Tags.LyrGetReply.more),
            n.nodes(Tags.LyrGetReply.line).map { LyrLine.from(it) },
            n.int(Tags.LyrGetReply.offsetMs),
            n.long(Tags.LyrGetReply.crcFull),
        )
    }
}

data class LyrOffsetReply(val ms: Int) {
    fun encode() = tlv { i32(Tags.LyrOffsetReply.ms, ms.takeIf { it != 0 }) }

    companion object {
        fun from(n: Node) = LyrOffsetReply(n.int(Tags.LyrOffsetReply.ms) ?: 0)
    }
}

data class LrcReply(val lyrics: Boolean?, val lyricsPlain: Boolean?, val lyricsSyl: Int? = null) {
    fun encode() = tlv {
        bool(Tags.LrcPutReply.lyrics, lyrics)
        bool(Tags.LrcPutReply.lyricsPlain, lyricsPlain)
        u8(Tags.LrcPutReply.lyricsSyl, lyricsSyl)
    }

    companion object {
        fun from(n: Node) = LrcReply(n.bool(Tags.LrcPutReply.lyrics), n.bool(Tags.LrcPutReply.lyricsPlain), n.int(Tags.LrcPutReply.lyricsSyl))

        fun fromDoc(n: Node) = LrcReply(n.bool(Tags.LrcDocReply.lyrics), n.bool(Tags.LrcDocReply.lyricsPlain), n.int(Tags.LrcDocReply.lyricsSyl))

        fun fromDel(n: Node) = LrcReply(n.bool(Tags.LrcDelReply.lyrics), n.bool(Tags.LrcDelReply.lyricsPlain))
    }
}

data class SkipRec(val kind: Int?, val track: Long?, val src: Int?, val req: Long?, val ageS: Long?) {
    fun write(o: TlvWriter) = o.apply {
        enum(Tags.SkipRec.kind, kind)
        u64(Tags.SkipRec.track, track)
        enum(Tags.SkipRec.src, src)
        u64(Tags.SkipRec.req, req)
        u32(Tags.SkipRec.ageS, ageS)
    }

    companion object {
        fun from(n: Node) = SkipRec(n.int(Tags.SkipRec.kind), n.long(Tags.SkipRec.track), n.int(Tags.SkipRec.src), n.long(Tags.SkipRec.req), n.long(Tags.SkipRec.ageS))
    }
}

data class FetchSkipReply(val taken: Long?, val skips: List<SkipRec>) {
    fun encode() = tlv {
        u32(Tags.FetchSkipReply.taken, taken)
        skips.forEach { s -> rec(Tags.FetchSkipReply.skip) { s.write(this) } }
    }

    companion object {
        fun from(n: Node) = FetchSkipReply(n.long(Tags.FetchSkipReply.taken), n.nodes(Tags.FetchSkipReply.skip).map { SkipRec.from(it) })
    }
}

data class QueueOpReply(val added: Long?, val rev: Long?) {
    fun encode() = tlv {
        u32(Tags.QueueOpReply.added, added)
        u32(Tags.QueueOpReply.rev, rev)
    }

    companion object {
        fun from(n: Node) = QueueOpReply(n.long(Tags.QueueOpReply.added), n.long(Tags.QueueOpReply.rev))
    }
}

data class LibDeleteReply(val deleted: Long?, val failed: Long?) {
    fun encode() = tlv {
        u32(Tags.LibDeleteReply.deleted, deleted)
        u32(Tags.LibDeleteReply.failed, failed)
    }

    companion object {
        fun from(n: Node) = LibDeleteReply(n.long(Tags.LibDeleteReply.deleted), n.long(Tags.LibDeleteReply.failed))
    }
}

data class BindAskReply(val bindToken: ByteArray?) {
    fun encode() = tlv { bytes(Tags.BindAskReply.bindToken, bindToken) }

    companion object {
        fun from(n: Node) = BindAskReply(n.bytes(Tags.BindAskReply.bindToken))
    }
}

data class QpItem(
    val section: Int?,
    val kind: Int?,
    val name: String?,
    val key: String? = null,
    val first: Long? = null,
    val count: Long? = null,
    val artist: String? = null,
    val service: String? = null,
    val serviceKey: Long? = null,
) {
    fun write(o: TlvWriter) = o.apply {
        enum(Tags.QpItem.section, section)
        enum(Tags.QpItem.kind, kind)
        str(Tags.QpItem.name, name)
        str(Tags.QpItem.key, key)
        u64(Tags.QpItem.first, first)
        u32(Tags.QpItem.count, count)
        str(Tags.QpItem.artist, artist)
        str(Tags.QpItem.service, service)
        u64(Tags.QpItem.serviceKey, serviceKey)
    }

    val size: Int get() = TlvWriter().rec(Tags.QpGetReply.item) { write(this) }.size

    companion object {
        fun from(n: Node) = QpItem(
            n.int(Tags.QpItem.section),
            n.int(Tags.QpItem.kind),
            n.str(Tags.QpItem.name),
            n.str(Tags.QpItem.key),
            n.long(Tags.QpItem.first),
            n.long(Tags.QpItem.count),
            n.str(Tags.QpItem.artist),
            n.str(Tags.QpItem.service),
            n.long(Tags.QpItem.serviceKey),
        )
    }
}

data class QpGetReply(val rev: Long, val snapRev: Long?, val page: PageInfo, val items: List<QpItem>, val waiting: Boolean? = null, val counts: List<Long> = emptyList()) {
    fun encode() = tlv {
        u32(Tags.QpGetReply.rev, rev)
        u32(Tags.QpGetReply.snapRev, snapRev)
        u32(Tags.QpGetReply.offset, page.offset)
        u32(Tags.QpGetReply.total, page.total)
        bool(Tags.QpGetReply.more, page.more)
        items.forEach { i -> rec(Tags.QpGetReply.item) { i.write(this) } }
        bool(Tags.QpGetReply.waiting, waiting)
        counts.forEach { u32(Tags.QpGetReply.counts, it) }
    }

    companion object {
        fun from(n: Node) = QpGetReply(
            n.long(Tags.QpGetReply.rev) ?: 0,
            n.long(Tags.QpGetReply.snapRev),
            PageInfo.read(n, Tags.QpGetReply.offset, Tags.QpGetReply.total, Tags.QpGetReply.more),
            n.nodes(Tags.QpGetReply.item).map { QpItem.from(it) },
            n.bool(Tags.QpGetReply.waiting),
            n.longs(Tags.QpGetReply.counts),
        )
    }
}

data class QpPinReply(val rev: Long?) {
    fun encode() = tlv { u32(Tags.QpPinReply.rev, rev) }

    companion object {
        fun from(n: Node) = QpPinReply(n.long(Tags.QpPinReply.rev))
    }
}

data class PlEditReply(val added: Long? = null, val name: String? = null, val source: String? = null, val row: Long? = null, val libRev: Long? = null) {
    fun encode() = tlv {
        u32(Tags.PlEditReply.added, added)
        str(Tags.PlEditReply.name, name)
        str(Tags.PlEditReply.source, source)
        u32(Tags.PlEditReply.row, row)
        u32(Tags.PlEditReply.libRev, libRev)
    }

    companion object {
        fun from(n: Node) = PlEditReply(
            n.long(Tags.PlEditReply.added),
            n.str(Tags.PlEditReply.name),
            n.str(Tags.PlEditReply.source),
            n.long(Tags.PlEditReply.row),
            n.long(Tags.PlEditReply.libRev),
        )
    }
}

data class TrackInfoReply(val lines: List<String>, val pathRow: Long?, val snapRev: Long?, val genreRow: Long? = null) {
    fun encode() = tlv {
        lines.forEach { str(Tags.TrackInfoReply.line, it) }
        u32(Tags.TrackInfoReply.pathRow, pathRow)
        u32(Tags.TrackInfoReply.snapRev, snapRev)
        u32(Tags.TrackInfoReply.genreRow, genreRow)
    }

    companion object {
        fun from(n: Node) = TrackInfoReply(n.strs(Tags.TrackInfoReply.line), n.long(Tags.TrackInfoReply.pathRow), n.long(Tags.TrackInfoReply.snapRev), n.long(Tags.TrackInfoReply.genreRow))
    }
}

data class PlayEntry(
    val seq: Long,
    val startLocalS: Long? = null,
    val playedMs: Long? = null,
    val durationMs: Long? = null,
    val track: Long? = null,
    val title: String? = null,
    val artist: String? = null,
    val artists: List<String> = emptyList(),
    val mbids: List<String> = emptyList(),
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNo: Int? = null,
    val zoneS: Int? = null,
    val liveSeen: Boolean? = null,
    val phoneFile: Long? = null,
    val service: String? = null,
    val serviceKey: Long? = null,
    val exposed: Boolean? = null,
    val sentTo: Int? = null,
) {
    val library: Long? get() = track?.takeIf { it != 0L && service == null }

    fun write(o: TlvWriter) = o.apply {
        u32(Tags.PlayEntry.seq, seq)
        i64(Tags.PlayEntry.startLocalS, startLocalS)
        u32(Tags.PlayEntry.playedMs, playedMs)
        u32(Tags.PlayEntry.durationMs, durationMs)
        u64(Tags.PlayEntry.track, track)
        str(Tags.PlayEntry.title, title)
        str(Tags.PlayEntry.artist, artist)
        artists.forEach { str(Tags.PlayEntry.artists, it) }
        mbids.forEach { str(Tags.PlayEntry.mbids, it) }
        str(Tags.PlayEntry.album, album)
        str(Tags.PlayEntry.albumArtist, albumArtist)
        u16(Tags.PlayEntry.trackNo, trackNo)
        i32(Tags.PlayEntry.zoneS, zoneS)
        bool(Tags.PlayEntry.liveSeen, liveSeen)
        u64(Tags.PlayEntry.phoneFile, phoneFile)
        str(Tags.PlayEntry.service, service)
        u64(Tags.PlayEntry.serviceKey, serviceKey)
        bool(Tags.PlayEntry.exposed, exposed)
        u8(Tags.PlayEntry.sentTo, sentTo)
    }

    val size: Int get() = TlvWriter().rec(Tags.PlaylogGetReply.entry) { write(this) }.size

    companion object {
        fun from(n: Node) = PlayEntry(
            n.long(Tags.PlayEntry.seq) ?: 0,
            n.long(Tags.PlayEntry.startLocalS),
            n.long(Tags.PlayEntry.playedMs),
            n.long(Tags.PlayEntry.durationMs),
            n.long(Tags.PlayEntry.track),
            n.str(Tags.PlayEntry.title),
            n.str(Tags.PlayEntry.artist),
            n.strs(Tags.PlayEntry.artists),
            n.strs(Tags.PlayEntry.mbids),
            n.str(Tags.PlayEntry.album),
            n.str(Tags.PlayEntry.albumArtist),
            n.int(Tags.PlayEntry.trackNo),
            n.int(Tags.PlayEntry.zoneS),
            n.bool(Tags.PlayEntry.liveSeen),
            n.long(Tags.PlayEntry.phoneFile),
            n.str(Tags.PlayEntry.service),
            n.long(Tags.PlayEntry.serviceKey),
            n.bool(Tags.PlayEntry.exposed),
            n.int(Tags.PlayEntry.sentTo),
        )
    }
}

data class ScrobDone(val seq: Long?, val startS: Long?, val artist: String?, val title: String?, val sentTo: Int?) {
    fun write(o: TlvWriter) = o.apply {
        u32(Tags.ScrobDone.seq, seq)
        i64(Tags.ScrobDone.startS, startS)
        str(Tags.ScrobDone.artist, artist)
        str(Tags.ScrobDone.title, title)
        u8(Tags.ScrobDone.sentTo, sentTo)
    }

    companion object {
        fun from(n: Node) = ScrobDone(n.long(Tags.ScrobDone.seq), n.long(Tags.ScrobDone.startS), n.str(Tags.ScrobDone.artist), n.str(Tags.ScrobDone.title), n.int(Tags.ScrobDone.sentTo))
    }
}

data class ScrobAuth(val service: Int?, val user: String?, val secret: String?, val apiKey: String? = null, val apiSecret: String? = null) {
    fun write(o: TlvWriter) = o.apply {
        enum(Tags.ScrobAuth.service, service)
        str(Tags.ScrobAuth.user, user)
        str(Tags.ScrobAuth.secret, secret)
        str(Tags.ScrobAuth.apiKey, apiKey)
        str(Tags.ScrobAuth.apiSecret, apiSecret)
    }

    override fun toString() = "ScrobAuth(service=$service)"

    companion object {
        fun from(n: Node) = ScrobAuth(n.int(Tags.ScrobAuth.service), n.str(Tags.ScrobAuth.user), n.str(Tags.ScrobAuth.secret), n.str(Tags.ScrobAuth.apiKey), n.str(Tags.ScrobAuth.apiSecret))
    }
}

data class PlayLogReply(
    val log: Long?,
    val newest: Long?,
    val more: Boolean?,
    val entries: List<PlayEntry>,
    val first: Long?,
    val held: Long? = null,
    val done: List<ScrobDone> = emptyList(),
    val doneLost: Boolean? = null,
    val zoneS: Int? = null,
) {
    fun encode() = tlv {
        u64(Tags.PlaylogGetReply.log, log)
        u32(Tags.PlaylogGetReply.newest, newest)
        bool(Tags.PlaylogGetReply.more, more)
        entries.forEach { e -> rec(Tags.PlaylogGetReply.entry) { e.write(this) } }
        u32(Tags.PlaylogGetReply.first, first)
        u32(Tags.PlaylogGetReply.held, held)
        done.forEach { d -> rec(Tags.PlaylogGetReply.done) { d.write(this) } }
        bool(Tags.PlaylogGetReply.doneLost, doneLost)
        i32(Tags.PlaylogGetReply.zoneS, zoneS)
    }

    companion object {
        fun from(n: Node) = PlayLogReply(
            n.long(Tags.PlaylogGetReply.log),
            n.long(Tags.PlaylogGetReply.newest),
            n.bool(Tags.PlaylogGetReply.more),
            n.nodes(Tags.PlaylogGetReply.entry).map { PlayEntry.from(it) },
            n.long(Tags.PlaylogGetReply.first),
            n.long(Tags.PlaylogGetReply.held),
            n.nodes(Tags.PlaylogGetReply.done).map { ScrobDone.from(it) },
            n.bool(Tags.PlaylogGetReply.doneLost),
            n.int(Tags.PlaylogGetReply.zoneS),
        )
    }
}

fun lyricsCrc(kind: Int, lines: List<LyrLine>): Long {
    val c = CRC32()
    c.update(kind)
    for (l in lines) {
        if (kind == Enums.LyricsKind.synced) {
            val ms = l.ms ?: 0
            for (i in 0 until 4) c.update((ms ushr (8 * i)).toInt() and 0xFF)
        }
        c.update(l.text.toByteArray(Charsets.UTF_8))
        c.update(0x0A)
    }
    return c.value
}

fun lyricsCrcFull(kind: Int, lines: List<LyrLine>): Long {
    if (kind != Enums.LyricsKind.synced) return lyricsCrc(kind, lines)
    val c = CRC32()
    fun le(v: Long, n: Int) {
        for (i in 0 until n) c.update((v ushr (8 * i)).toInt() and 0xFF)
    }
    fun piece(text: String, words: List<LyrWord>) {
        val t = text.toByteArray(Charsets.UTF_8)
        le(t.size.toLong(), 2)
        c.update(t)
        le(words.size.toLong(), 2)
        c.update(LyrWord.pack(words))
    }
    c.update(kind)
    for (l in lines) {
        le(l.ms ?: 0, 4)
        le((l.endMs ?: -1).toLong(), 4)
        piece(l.text, l.words)
        c.update(l.roles.size)
        for (r in l.roles) {
            c.update(r.kind ?: 0)
            piece(r.text, r.words)
        }
    }
    return c.value
}

data class EqPresetReply(val key: String?, val file: String? = null) {
    fun encode() = tlv {
        str(Tags.EqPresetReply.key, key)
        str(Tags.EqPresetReply.file, file)
    }

    companion object {
        fun from(n: Node) = EqPresetReply(n.str(Tags.EqPresetReply.key), n.str(Tags.EqPresetReply.file))
    }
}

data class UpdBeginReply(val offset: Long) {
    fun encode() = tlv { u32(Tags.UpdBeginReply.offset, offset) }

    companion object {
        fun from(n: Node) = UpdBeginReply(n.long(Tags.UpdBeginReply.offset) ?: 0)
    }
}

data class UpdAbort(val offset: Long, val code: Int) {
    fun encode() = tlv {
        u32(Tags.UpdAbort.offset, offset)
        enum(Tags.UpdAbort.code, code)
    }

    companion object {
        fun from(n: Node) = UpdAbort(n.long(Tags.UpdAbort.offset) ?: 0, n.int(Tags.UpdAbort.code) ?: -1)
    }
}

data class PkgBeginReply(val offset: Long) {
    fun encode() = tlv { u32(Tags.PkgBeginReply.offset, offset) }

    companion object {
        fun from(n: Node) = PkgBeginReply(n.long(Tags.PkgBeginReply.offset) ?: 0)
    }
}

data class PkgAbort(val offset: Long, val code: Int) {
    fun encode() = tlv {
        u32(Tags.PkgAbort.offset, offset)
        enum(Tags.PkgAbort.code, code)
    }

    companion object {
        fun from(n: Node) = PkgAbort(n.long(Tags.PkgAbort.offset) ?: 0, n.int(Tags.PkgAbort.code) ?: -1)
    }
}

data class AppBegin(val id: String?, val version: Long?, val size: Long?, val sha: ByteArray?) {
    fun encode() = tlv {
        str(Tags.AppBegin.id, id)
        u32(Tags.AppBegin.version, version)
        u32(Tags.AppBegin.size, this@AppBegin.size)
        bytes(Tags.AppBegin.sha, sha)
    }

    companion object {
        fun from(n: Node) = AppBegin(n.str(Tags.AppBegin.id), n.long(Tags.AppBegin.version), n.long(Tags.AppBegin.size), n.bytes(Tags.AppBegin.sha))
    }
}

data class AppBeginReply(val offset: Long, val stage: Long?) {
    fun encode() = tlv {
        u32(Tags.AppBeginReply.offset, offset)
        u32(Tags.AppBeginReply.stage, stage)
    }

    companion object {
        fun from(n: Node) = AppBeginReply(n.long(Tags.AppBeginReply.offset) ?: 0, n.long(Tags.AppBeginReply.stage))
    }
}

data class AppData(val offset: Long?, val data: ByteArray?) {
    fun encode() = tlv {
        u32(Tags.AppData.offset, offset)
        bytes(Tags.AppData.data, data)
    }

    companion object {
        fun from(n: Node) = AppData(n.long(Tags.AppData.offset), n.bytes(Tags.AppData.data))
    }
}

data class AppEnd(val sha: ByteArray?) {
    fun encode() = tlv { bytes(Tags.AppEnd.sha, sha) }

    companion object {
        fun from(n: Node) = AppEnd(n.bytes(Tags.AppEnd.sha))
    }
}

data class AppAbort(val offset: Long, val code: Int) {
    fun encode() = tlv {
        u32(Tags.AppAbort.offset, offset)
        enum(Tags.AppAbort.code, code)
    }

    companion object {
        fun from(n: Node) = AppAbort(n.long(Tags.AppAbort.offset) ?: 0, n.int(Tags.AppAbort.code) ?: -1)
    }
}

data class AppState(val id: String?, val version: Long?, val state: Int?, val text: String?, val stage: Long?) {
    fun encode() = tlv {
        str(Tags.AppState.id, id)
        u32(Tags.AppState.version, version)
        enum(Tags.AppState.state, state)
        str(Tags.AppState.text, text)
        u32(Tags.AppState.stage, stage)
    }

    companion object {
        fun from(n: Node) = AppState(n.str(Tags.AppState.id), n.long(Tags.AppState.version), n.int(Tags.AppState.state), n.str(Tags.AppState.text), n.long(Tags.AppState.stage))
    }
}

data class StreamRead(val file: Long?, val rev: Long?, val offset: Long?, val len: Long?, val landed: Long? = null) {
    fun encode() = tlv {
        u64(Tags.StreamRead.file, file)
        u64(Tags.StreamRead.rev, rev)
        u64(Tags.StreamRead.offset, offset)
        u32(Tags.StreamRead.len, len)
        u64(Tags.StreamRead.landed, landed)
    }

    companion object {
        fun from(n: Node) = StreamRead(n.long(Tags.StreamRead.file), n.long(Tags.StreamRead.rev), n.long(Tags.StreamRead.offset), n.long(Tags.StreamRead.len), n.long(Tags.StreamRead.landed))
    }
}

data class StreamReadReply(val offset: Long?, val size: Long?, val data: ByteArray?) {
    fun encode() = tlv {
        u64(Tags.StreamReadReply.offset, offset)
        u64(Tags.StreamReadReply.size, this@StreamReadReply.size)
        bytes(Tags.StreamReadReply.data, data)
    }

    companion object {
        fun from(n: Node) = StreamReadReply(n.long(Tags.StreamReadReply.offset), n.long(Tags.StreamReadReply.size), n.bytes(Tags.StreamReadReply.data))
    }
}

data class StreamCancel(val seqs: List<Int>) {
    fun encode() = tlv { seqs.forEach { u16(Tags.StreamCancel.seq, it) } }

    companion object {
        fun from(n: Node) = StreamCancel(n.ints(Tags.StreamCancel.seq))
    }
}

data class PhoneItem(
    val file: Long?,
    val rev: Long? = null,
    val size: Long? = null,
    val mime: String? = null,
    val durationMs: Long? = null,
    val title: String? = null,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNo: Int? = null,
    val discNo: Int? = null,
    val art: String? = null,
    val rate: Long? = null,
    val bits: Int? = null,
) {
    fun write(o: TlvWriter) = o.apply {
        u64(Tags.PhoneItem.file, file)
        u64(Tags.PhoneItem.rev, rev)
        u64(Tags.PhoneItem.size, this@PhoneItem.size)
        str(Tags.PhoneItem.mime, mime)
        u32(Tags.PhoneItem.durationMs, durationMs)
        str(Tags.PhoneItem.title, title)
        artists.forEach { str(Tags.PhoneItem.artists, it) }
        str(Tags.PhoneItem.album, album)
        str(Tags.PhoneItem.albumArtist, albumArtist)
        u16(Tags.PhoneItem.trackNo, trackNo)
        u16(Tags.PhoneItem.discNo, discNo)
        str(Tags.PhoneItem.art, art)
        u32(Tags.PhoneItem.rate, rate)
        u8(Tags.PhoneItem.bits, bits)
    }

    val recordBytes: Int get() = TlvWriter().rec(Tags.PhoneList.item) { write(this) }.size

    companion object {
        fun from(n: Node) = PhoneItem(
            n.long(Tags.PhoneItem.file),
            n.long(Tags.PhoneItem.rev),
            n.long(Tags.PhoneItem.size),
            n.str(Tags.PhoneItem.mime),
            n.long(Tags.PhoneItem.durationMs),
            n.str(Tags.PhoneItem.title),
            n.strs(Tags.PhoneItem.artists),
            n.str(Tags.PhoneItem.album),
            n.str(Tags.PhoneItem.albumArtist),
            n.int(Tags.PhoneItem.trackNo),
            n.int(Tags.PhoneItem.discNo),
            n.str(Tags.PhoneItem.art),
            n.long(Tags.PhoneItem.rate),
            n.int(Tags.PhoneItem.bits),
        )
    }
}

data class PhoneList(val list: Long?, val offset: Long?, val total: Long?, val items: List<PhoneItem>) {
    fun encode() = tlv {
        u32(Tags.PhoneList.list, list)
        u32(Tags.PhoneList.offset, offset)
        u32(Tags.PhoneList.total, total)
        items.forEach { i -> rec(Tags.PhoneList.item) { i.write(this) } }
    }

    companion object {
        fun from(n: Node) = PhoneList(
            n.long(Tags.PhoneList.list),
            n.long(Tags.PhoneList.offset),
            n.long(Tags.PhoneList.total),
            n.nodes(Tags.PhoneList.item).map { PhoneItem.from(it) },
        )
    }
}

data class PhoneArt(val art: String?, val px: Int?, val offset: Long?, val have: Long?) {
    fun encode() = tlv {
        str(Tags.PhoneArt.art, art)
        u16(Tags.PhoneArt.px, px)
        u32(Tags.PhoneArt.offset, offset)
        u32(Tags.PhoneArt.have, have)
    }

    companion object {
        fun from(n: Node) = PhoneArt(n.str(Tags.PhoneArt.art), n.int(Tags.PhoneArt.px), n.long(Tags.PhoneArt.offset), n.long(Tags.PhoneArt.have))
    }
}

data class PhoneArtReply(val crc: Long?, val total: Long?, val w: Int?, val h: Int?, val offset: Long?, val data: ByteArray?) {
    fun encode() = tlv {
        u32(Tags.PhoneArtReply.crc, crc)
        u32(Tags.PhoneArtReply.total, total)
        u16(Tags.PhoneArtReply.w, w)
        u16(Tags.PhoneArtReply.h, h)
        u32(Tags.PhoneArtReply.offset, offset)
        bytes(Tags.PhoneArtReply.data, data)
    }

    companion object {
        fun from(n: Node) = PhoneArtReply(
            n.long(Tags.PhoneArtReply.crc),
            n.long(Tags.PhoneArtReply.total),
            n.int(Tags.PhoneArtReply.w),
            n.int(Tags.PhoneArtReply.h),
            n.long(Tags.PhoneArtReply.offset),
            n.bytes(Tags.PhoneArtReply.data),
        )
    }
}

data class SvcLogin(val service: String?, val uri: String?, val host: String?, val userCode: String?, val expiresS: Long?, val seq: Long?) {
    fun encode() = tlv {
        str(Tags.SvcLogin.service, service)
        str(Tags.SvcLogin.uri, uri)
        str(Tags.SvcLogin.host, host)
        str(Tags.SvcLogin.userCode, userCode)
        u32(Tags.SvcLogin.expiresS, expiresS)
        u32(Tags.SvcLogin.seq, seq)
    }

    companion object {
        fun from(n: Node) = SvcLogin(
            n.str(Tags.SvcLogin.service),
            n.str(Tags.SvcLogin.uri),
            n.str(Tags.SvcLogin.host),
            n.str(Tags.SvcLogin.userCode),
            n.long(Tags.SvcLogin.expiresS),
            n.long(Tags.SvcLogin.seq),
        )
    }
}

data class SvcLoginEnd(val service: String?, val seq: Long?, val result: Int?, val reason: String? = null) {
    fun encode() = tlv {
        str(Tags.SvcLoginEnd.service, service)
        u32(Tags.SvcLoginEnd.seq, seq)
        enum(Tags.SvcLoginEnd.result, result)
        str(Tags.SvcLoginEnd.reason, reason)
    }

    companion object {
        fun from(n: Node) = SvcLoginEnd(n.str(Tags.SvcLoginEnd.service), n.long(Tags.SvcLoginEnd.seq), n.int(Tags.SvcLoginEnd.result), n.str(Tags.SvcLoginEnd.reason))
    }
}

data class SvcPkce(val service: String?, val authorizeUrl: String?, val host: String?, val redirectPrefix: String?, val seq: Long?) {
    fun encode() = tlv {
        str(Tags.SvcPkce.service, service)
        str(Tags.SvcPkce.authorizeUrl, authorizeUrl)
        str(Tags.SvcPkce.host, host)
        str(Tags.SvcPkce.redirectPrefix, redirectPrefix)
        u32(Tags.SvcPkce.seq, seq)
    }

    companion object {
        fun from(n: Node) = SvcPkce(
            n.str(Tags.SvcPkce.service),
            n.str(Tags.SvcPkce.authorizeUrl),
            n.str(Tags.SvcPkce.host),
            n.str(Tags.SvcPkce.redirectPrefix),
            n.long(Tags.SvcPkce.seq),
        )
    }
}

data class SvcPkceReply(val redirect: String?) {
    fun encode() = tlv { str(Tags.SvcPkceReply.redirect, redirect) }

    companion object {
        fun from(n: Node) = SvcPkceReply(n.str(Tags.SvcPkceReply.redirect))
    }
}

data class SvcKey(val name: String?, val value: String?) {
    fun write(o: TlvWriter) = o.apply {
        str(Tags.SvcKey.name, name)
        str(Tags.SvcKey.`value`, value)
    }

    override fun toString() = "SvcKey(name=$name)"

    companion object {
        fun from(n: Node) = SvcKey(n.str(Tags.SvcKey.name), n.str(Tags.SvcKey.`value`))
    }
}

data class SvcKeys(val service: String?, val keys: List<SvcKey>) {
    fun encode() = tlv {
        str(Tags.SvcKeys.service, service)
        keys.forEach { k -> rec(Tags.SvcKeys.key) { k.write(this) } }
    }

    companion object {
        fun from(n: Node) = SvcKeys(n.str(Tags.SvcKeys.service), n.nodes(Tags.SvcKeys.key).map { SvcKey.from(it) })
    }
}

data class SvcLoginStart(val service: String?) {
    fun encode() = tlv { str(Tags.SvcLoginStart.service, service) }

    companion object {
        fun from(n: Node) = SvcLoginStart(n.str(Tags.SvcLoginStart.service))
    }
}

data class SvcLoginStartReply(val seq: Long?) {
    fun encode() = tlv { u32(Tags.SvcLoginStartReply.seq, seq) }

    companion object {
        fun from(n: Node) = SvcLoginStartReply(n.long(Tags.SvcLoginStartReply.seq))
    }
}

data class SvcLogout(val service: String?, val account: String?, val downloads: Long? = null) {
    fun encode() = tlv {
        str(Tags.SvcLogout.service, service)
        str(Tags.SvcLogout.account, account)
        u32(Tags.SvcLogout.downloads, downloads)
    }

    override fun toString() = "SvcLogout(service=$service, downloads=$downloads)"

    companion object {
        fun from(n: Node) = SvcLogout(n.str(Tags.SvcLogout.service), n.str(Tags.SvcLogout.account), n.long(Tags.SvcLogout.downloads))
    }
}

data class SvcState(val services: List<SvcInfo>) {
    fun encode() = tlv { services.forEach { s -> rec(Tags.SvcState.service) { s.write(this) } } }

    companion object {
        fun from(n: Node) = SvcState(n.nodes(Tags.SvcState.service).map { SvcInfo.from(it) })
    }
}
