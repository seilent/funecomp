package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.AboutLine
import net.seilent.funecomp.proto.ArtGetReply
import net.seilent.funecomp.proto.BindAskReply
import net.seilent.funecomp.proto.Band
import net.seilent.funecomp.proto.DraftReply
import net.seilent.funecomp.proto.Eq
import net.seilent.funecomp.proto.EqName
import net.seilent.funecomp.proto.EqPresetReply
import net.seilent.funecomp.proto.EqSlot
import net.seilent.funecomp.proto.FetchSkipReply
import net.seilent.funecomp.proto.FwStatement
import net.seilent.funecomp.proto.Graphic
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.ImgAbort
import net.seilent.funecomp.proto.ImgBeginReply
import net.seilent.funecomp.proto.ImgEntry
import net.seilent.funecomp.proto.ImgListReply
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibDeleteReply
import net.seilent.funecomp.proto.Live
import net.seilent.funecomp.proto.LrcReply
import net.seilent.funecomp.proto.LyrGetReply
import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.LyrOffsetReply
import net.seilent.funecomp.proto.LyrRole
import net.seilent.funecomp.proto.LyrWord
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.PkgAbort
import net.seilent.funecomp.proto.PkgBeginReply
import net.seilent.funecomp.proto.PkgWent
import net.seilent.funecomp.proto.PlEditReply
import net.seilent.funecomp.proto.PlStatement
import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.QpGetReply
import net.seilent.funecomp.proto.QpItem
import net.seilent.funecomp.proto.QpPinReply
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.QueueOpReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.Schema
import net.seilent.funecomp.proto.ScrobAuth
import net.seilent.funecomp.proto.ScrobDone
import net.seilent.funecomp.proto.SetReply
import net.seilent.funecomp.proto.SkipRec
import net.seilent.funecomp.proto.SourceJpeg
import net.seilent.funecomp.proto.Settings
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.SvcKeys
import net.seilent.funecomp.proto.SvcLogin
import net.seilent.funecomp.proto.SvcLoginEnd
import net.seilent.funecomp.proto.SvcPkce
import net.seilent.funecomp.proto.TlvWriter
import net.seilent.funecomp.proto.TrackInfoReply
import net.seilent.funecomp.proto.UpdAbort
import net.seilent.funecomp.proto.UpdBeginReply
import net.seilent.funecomp.proto.listView
import net.seilent.funecomp.proto.lyricsCrc
import net.seilent.funecomp.proto.lyricsCrcFull
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.sim.gen.SimTok
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.EqSlots
import net.seilent.funekit.core.ArtKey
import net.seilent.funekit.core.AutoEq
import net.seilent.funekit.core.Lrc
import net.seilent.funekit.gen.Tok
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.roundToInt

interface Out {
    fun push(type: Int, payload: ByteArray)

    fun pkce(q: SvcPkce, done: (String) -> Unit): Boolean = false

    fun drop(reason: String) {}

    fun bye(reason: Int, major: Int? = null, minor: Int? = null) {}

    val phone: String get() = "phone"

    val minor: Int
}

private class Forms(val rows: List<Row>, val legacy: List<Row>, val live: String, val rich: List<Row>)

private class Sent(val schema: Long, val legacy: Long, val live: Long)

private class PartCopy(val inf: File, val want: String, val until: Long)

private class WentLine(val version: String, val seq: Long, val why: Int)

private class ScrobSet(val rev: Long, val enabled: Int, val logins: Int, var phone: String?, var confirmedS: Long, val auth: List<Pair<Int?, String>> = emptyList())

fun scrobSum(a: ScrobAuth): String = MessageDigest.getInstance("SHA-256").digest(a.write(TlvWriter()).toByteArray()).joinToString("") { "%02x".format(it) }

private class ScrobLog {
    val sent = LongArray(SCROB_SERVICES)
    val bits = HashMap<Long, Int>()
    var served = 0L
    var until = 0L
}

private class Listen(val seq: Long, val send: ScrobDone?)

private class ScrobWin(val key: String, val log: Long, val entries: List<Listen>)

sealed class Answer {
    class Ok(val payload: ByteArray = ByteArray(0), val state: Boolean = false, val then: ((Out) -> Unit)? = null, val batch: Boolean = false) : Answer()
    class Fail(val code: Int, val text: String, val refused: List<String> = emptyList(), val before: ((Out) -> Unit)? = null, val then: ((Out) -> Unit)? = null, val copy: Boolean = false, val held: String? = null, val detail: String? = null) : Answer()
    class Later(val ms: Long, val at: Long? = null, val then: () -> Answer) : Answer()
}

private const val FULL_VOLUME = 255
private const val VOLUME_SPAN = 132
private const val ART_QUALITY = 0.85f
private const val UPDATE_BATTERY_MIN = 30
private const val UPDATE_BATTERY_MIN_OLD = 50
private const val BATTERY_MINOR = 29
private const val PREV_RESTART_MS = 3000L
private const val MIB = 1L shl 20
private const val UPDATE_RESERVE = 64L shl 20
private const val STAGE_RESERVE = 1L shl 20
private const val LIBRARY = 1
private const val PHONE = 2
private const val ARTISTS = "artists"
private const val BY_ALBUM = "album"
private const val POWER_MENU = "powerMenu"
private const val NEW_ROWS_MINOR = 26
private val NEW_ROWS = setOf(ARTISTS, POWER_MENU)
const val FEATURES_MINOR = 47
private const val SRC_MINOR = 50
private const val ORDER_MINOR = 51
private const val HOLD_MINOR = 55
private const val BOOKS = "books"
private const val PLAYLISTS = "playlists"
private const val HISTORY = "history"
private const val APPS = "apps"
private const val CHARGE_SPEED = "chargeSpeed"
private const val USB_MODE = "usbMode"
private const val HOLD = "hold"
private const val LISTS_OFF = "playlists off"
private val SWITCH_ROWS = setOf("kanaKeys", "normalization", BOOKS, PLAYLISTS, HISTORY, "nowPlayingWhenIdle", APPS)
const val STAGE_MINOR = 58
private val WALKMANS = setOf("a30", "a40", "a50")
private const val MINOR_UPDATES = "minorUpdates"
private const val FIRMWARE = "firmware"
private const val CARD_ART_W = 720
private const val CARD_ART_H = 1280
private const val CARD_ART_RGB = 0x203040
private const val CARD_ART_STEP = 0x050301
private const val UNIT_PHOTO = "unit:deezer"
private const val LRCLIB_GET = "https://lrclib.net/api/get"
private const val LRCLIB_SEARCH = "https://lrclib.net/api/search"
private const val NETEASE_SEARCH = "https://music.163.com/api/cloudsearch/pc"
private const val NETEASE_LYRIC = "https://music.163.com/api/song/lyric"
private const val KEPT_SONG = "1"
private const val DAY_S = 86_400L
const val SRC_MADE_FROM_S = 1735689600L

private fun wide(s: String) = s.map { if (it in '!'..'~') (it.code - '!'.code + 0xFF01).toChar() else it }.joinToString("")
private const val CROSS_MIN_MS = 30_000L
private const val CROSS_CAP_MS = 240_000L
const val USB_DAC_TEXT = "usb dac"
private const val SKIP_MAX_MS = 3_600_000
private const val BOOK_SLOT = 2
private const val BOOK_AT_MS = 900_000L
private const val ABOUT_BINARY = "/usr/bin/funeos"
private const val ABOUT_PACKAGE = "/data/funeos/player/funeos"
private const val ABOUT_OUTPUT = "44100 S16_LE"
private const val DAMAGED = "file damaged"
private const val BATTERY_LOW = "battery under $UPDATE_BATTERY_MIN%, plug it in first"
private const val BATTERY_LOW_OLD = "battery under $UPDATE_BATTERY_MIN_OLD%, charge or plug in first"
private const val BOOK_SPEED = 150
private val BOOK_SPEEDS = setOf(75, 100, 125, 150, 175, 200)
private val DAC_TRANSPORT = setOf(Enums.TransportCmd.toggle, Enums.TransportCmd.play, Enums.TransportCmd.next, Enums.TransportCmd.prev, Enums.TransportCmd.seek, Enums.TransportCmd.skip, Enums.TransportCmd.speed)
private const val BIND_COOL_MS = 60_000L
private const val BIND_COOL_MAX_MS = 3_600_000L
private const val BOND_MINOR = 23
private const val AUTO_PREAMP_MINOR = 24
private const val ROWS_FIRST_MINOR = 26
private const val PHONE_TAG_MINOR = 26
private const val PLAY_TAG_MINOR = 25
private const val EMPTY_LIST_MINOR = 25
private const val AUDIBLE_MINOR = 26
private const val GO_MINOR = 28
const val COPY_MINOR = 38
private const val PREPARING = "preparing"
private const val GO_CHECK_MS = 1000L
private const val PLAYER_GO = "player.go"
private const val PLAYER_ARMED = "player.armed"
private const val PLAYER_WENT = "player.went"
private const val PLAYER_FLOOR = "player.floor"
private const val PKG_STATE_MINOR = 39
private const val BACK_MINOR = 42
private const val CARD_QUEUE_MINOR = 36
private const val RX_LIMIT_MS = 8000L
private const val LINK_KEY_MAX = 4096
private const val LIBRARY_ORIGIN = ":library"
private const val BOOK_ORIGIN = ":book:"
private const val QP_PIN_MAX = 4096
private const val SCROB_SERVICES = 2
private const val SCROB_PAUSED = "on (paused)"
private const val SCROB_GRACE_MS = 120_000L
private const val SCROB_LEASE_MS = 86_400_000L
private const val SCROB_BATCH = 50
private const val SCROB_FUTURE_S = 600L
private const val SCROB_HOLD_S = 14 * 3600L + SCROB_FUTURE_S
private const val SCROB_LASTFM_AGE_S = 14 * 24 * 3600L
private const val SCROB_LISTEN_MIN_S = 1033430400L
private const val SCROB_CONFIRM_WRITE_S = 86400L
const val SHUFFLE_SEED = 7
private const val SEARCH_KEPT = 4
private const val FAVORITES = "Playlists/favorites.m3u8"
private const val FAVORITES_NAME = "favorites"
private const val HEARTS_SETTLE_MS = 100L
private val SEARCH = setOf(Enums.View.searchArtists, Enums.View.searchAlbums, Enums.View.searchSongs)

class Lyr(val kind: Int, val lines: List<LyrLine>, private val parsed: List<Lrc.Line> = emptyList()) {
    val crc: Long = lyricsCrc(kind, lines)

    val level: Int = Lrc.level(parsed)

    val records: List<LyrLine> by lazy { if (kind != Enums.LyricsKind.synced) lines else parsed.map { l -> Lrc.cut(l.text).let { t -> LyrLine(l.ms, t, l.endMs, under(l.words, t), l.roles.map { r -> Lrc.cut(r.text).let { rt -> LyrRole(role(r.kind), rt, under(r.words, rt)) } }) } } }

    val crcFull: Long by lazy { lyricsCrcFull(kind, records) }

    fun shifted(by: Int): Lyr = if (kind != Enums.LyricsKind.synced) this else Lyr(kind, lines.map { it.copy(ms = ((it.ms ?: 0) - by).coerceAtLeast(0)) }, Lrc.shift(parsed, by.toLong()))

    companion object {
        fun parse(bytes: ByteArray): Lyr? {
            val p = Lrc.parse(bytes)
            if (p.lines.isNotEmpty()) return Lyr(Enums.LyricsKind.synced, p.lines.map { LyrLine(it.ms, cut(it.text)) }, p.lines)
            if (p.plain.isNotEmpty()) return Lyr(Enums.LyricsKind.plain, p.plain.map { LyrLine(null, cut(it)) })
            return null
        }

        private fun cut(s: String) = Req.cap(s, Proto.lyrLineMax)!!

        private fun under(words: List<Lrc.Word>, text: String): List<LyrWord> {
            val n = text.toByteArray(Charsets.UTF_8).size
            return words.filter { it.byte < n }.map { LyrWord(it.byte, it.ms, it.end, it.joins) }
        }

        private fun role(k: Lrc.RoleKind) = when (k) {
            Lrc.RoleKind.Translit -> Enums.LyrRole.translit
            Lrc.RoleKind.Translation -> Enums.LyrRole.translation
            Lrc.RoleKind.Background -> Enums.LyrRole.background
        }
    }
}
private val MD5 = Regex("^[0-9a-f]{32}$")
private val ISRC = Regex("^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$")
private val PKG_NAME = Regex("[A-Za-z0-9_+][A-Za-z0-9._+-]*")
private const val EQ_DIR = "/data/funeos/eq/"
private const val GRAPHIC_DIR = "/data/funeos/eq/graphic/"
private val LED_SLOTS = listOf(
    "ledIdle" to "IDLE", "ledUpTo48k" to "UP TO 48K", "ledUpTo192k" to "UP TO 192K", "ledHigher" to "HIGHER", "ledDsd" to "DSD",
    "ledSbc" to "SBC", "ledAacAptx" to "AAC AND APTX", "ledLdac" to "LDAC", "ledPhone" to "PHONE STREAM", "ledUsbAudio" to "USB AUDIO",
    "ledCharging" to "CHARGING",
)
private val LED_BY_RATE = setOf("ledPhone", "ledUsbAudio")
private val LED_LEVELS = listOf("low", "mid", "high")

private class LedBoard(val picks: List<Pair<String, String>>, val defaults: List<Int>)

private val LED_BOARDS = mapOf(
    "v1" to LedBoard(
        listOf(
            "blue" to "BLUE", "deepBlue" to "DEEP BLUE", "yellow" to "YELLOW", "seaBlue" to "SEA BLUE", "orange" to "ORANGE",
            "green" to "GREEN", "magenta" to "MAGENTA", "redPulse" to "RED PULSE", "white" to "WHITE", "off" to "OFF",
        ),
        listOf(0, 2, 3, 4, 8, 5, 1, 6, -1, -1, 7),
    ),
    "r1" to LedBoard(
        listOf("blue" to "BLUE", "red" to "RED", "magenta" to "MAGENTA", "redPulse" to "RED PULSE", "off" to "OFF"),
        listOf(0, 0, 2, 2, 2, 0, 0, 2, -1, -1, 3),
    ),
)

private class HoldLock(val key: String, val title: String, val word: String)

private val HOLD_SCREEN = HoldLock("holdScreen", "SCREEN", "SCREEN")
private val HOLD_POWER = HoldLock("holdPower", "POWER KEY", "POWER")
private val HOLD_LOCKS = listOf(HOLD_SCREEN, HoldLock("holdVolume", "VOLUME KEYS", "VOLUME"), HoldLock("holdPlay", "PLAY/PAUSE", "PLAY"), HoldLock("holdSkip", "PREV/NEXT", "PREV/NEXT"), HOLD_POWER)
private val HOLD_ROWS = HOLD_LOCKS.map { Row(it.key, it.title, HOLD, Enums.RowKind.toggle, listOf("off", "on"), words = listOf("OFF", "ON"), flags = listOf(Enums.RowFlag.boardOnly)) }

private fun holdSet(v: String?) = HOLD_LOCKS.filter { if (it === HOLD_SCREEN) v != "keys" else it !== HOLD_POWER && v != "screen" }

private fun holdNear(set: List<HoldLock>) = if (set.all { it === HOLD_SCREEN }) "screen" else if (HOLD_SCREEN in set) "both" else "keys"

private fun holdWord(set: List<HoldLock>) = when (set.size) {
    0 -> "NONE"
    HOLD_LOCKS.size -> "ALL"
    else -> set.joinToString(", ") { it.word }
}

private fun holdOn(p: Map<String, String>) = HOLD_LOCKS.filter { p[it.key] == "on" }

private val UPDATE_ROW = Row("update", "UPDATE FIRMWARE", "system", Enums.RowKind.action, flags = listOf(Enums.RowFlag.readOnly, Enums.RowFlag.boardOnly), page = FIRMWARE)
private val AUTO_UPDATE_ROW = Row(MINOR_UPDATES, "AUTO UPDATE", FIRMWARE, Enums.RowKind.toggle, listOf("off", "on"), words = listOf("OFF", "ON"), flags = listOf(Enums.RowFlag.boardOnly))
private val BT_AUDIO_ROW = Row("btAudio", "BLUETOOTH", "bluetooth", Enums.RowKind.toggle, listOf("off", "on"), words = listOf("OFF", "ON"))
private val BT_CODEC_HEADPHONES_ROW = Row(
    "btCodecHeadphones", "CODEC", "bluetooth", Enums.RowKind.draft, listOf("auto", "ldac", "aptx", "aac", "sbc"),
    words = listOf("AUTO", "LDAC", "APTX", "AAC", "SBC"), flags = listOf(Enums.RowFlag.restart),
)
private val FRESH_BAND = Band(Enums.BandType.peak, 34, 1_000_000, 0, 140)
private const val GRAPHIC_BANDS = 10
private const val GRAPHIC_FIRST_GRID = 4
private const val GRAPHIC_GRID_STEP = 6
private val DAP_BAND_TYPES = listOf(Enums.BandType.off, Enums.BandType.peak, Enums.BandType.lowShelf, Enums.BandType.highShelf)
private val EAR_LABELS = mapOf(EqSlots.HEADPHONES to "HEADPHONES", EqSlots.BLUETOOTH to "BLUETOOTH", EqSlots.EAR_HEADPHONES to "CORRECTION HEADPHONES", EqSlots.EAR_BLUETOOTH to "CORRECTION BLUETOOTH")
private val CARD_PROFILE = Profile(-30, listOf(Band(Enums.BandType.peak, -1, 1_000_000, -20, 141)))
private val AUTO_CARD_PROFILE = Profile(-62, listOf(Band(Enums.BandType.peak, -1, 105_000, 62, 70)), autoPreamp = true)
private val ORIGIN_PROFILE = Profile(-30, listOf(Band(Enums.BandType.peak, -1, 105_000, 30, 70), Band(Enums.BandType.peak, -1, 3_000_000, -20, 141)))
private val ORIGIN_GAINS = listOf(30, 20, 10, 0, -10, 0, 10, 20, 30, 40)
private val EXPORT_SWAPPED = "\\:*?\"<>|".toSet()
private const val EXPORT_TRIES = 999

private fun eqNameOrder(x: String, y: String): Int {
    val a = x.toByteArray(Charsets.UTF_8)
    val b = y.toByteArray(Charsets.UTF_8)
    fun u(v: Byte) = v.toInt() and 0xff
    fun digit(v: Byte) = u(v) in '0'.code..'9'.code
    fun fold(v: Int) = if (v in 'A'.code..'Z'.code) v + ('a' - 'A') else v
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) {
        if (digit(a[i]) && digit(b[j])) {
            var ie = i
            var je = j
            while (ie < a.size && digit(a[ie])) ie++
            while (je < b.size && digit(b[je])) je++
            while (i + 1 < ie && u(a[i]) == '0'.code) i++
            while (j + 1 < je && u(b[j]) == '0'.code) j++
            if (ie - i != je - j) return (ie - i) - (je - j)
            for (k in 0 until ie - i) if (a[i + k] != b[j + k]) return u(a[i + k]) - u(b[j + k])
            i = ie
            j = je
            continue
        }
        val c = fold(u(a[i])) - fold(u(b[j]))
        if (c != 0) return c
        i++
        j++
    }
    if (a.size - i != b.size - j) return (a.size - i) - (b.size - j)
    return java.util.Arrays.compareUnsigned(a, b)
}

private fun whole(v: Float): String {
    val n = v.roundToInt()
    require(n.toFloat() == v) { "token $v is not a whole number" }
    return n.toString()
}

class Device(private val opts: Options, lib: Library, private val clock: () -> Long) {
    @Volatile var lib: Library = if (opts.faults.book) lib.withBook() else lib
        private set
    private val board = opts.board
    private val faults = opts.faults
    private val lock = Any()
    val svc = SvcAccounts(opts, lock) { now() }

    private val conditions = HashMap<String, List<Triple<String, String, Boolean>>>()
    private val subs = HashMap<String, String>()
    val rows: List<Row> = loadRows().filter { opts.minor >= NEW_ROWS_MINOR || it.key !in NEW_ROWS }.let { r -> if (opts.minor >= FEATURES_MINOR) r else r.filter { it.key !in SWITCH_ROWS }.map { older(it) } }
    private val pivots = rows.mapNotNull { it.pivot }.distinct()
    private val pkgRows = board.playerPkg && opts.minor >= NEW_ROWS_MINOR
    private val led = LED_BOARDS[board.name]?.takeIf { rows.any { it.key == "led" } }
    private val ledRows: List<Row> = led?.let { l ->
        LED_SLOTS.flatMap { (key, title) ->
            val rate = key in LED_BY_RATE
            listOf(
                Row(
                    key, title, "led", Enums.RowKind.choice, listOfNotNull("byRate".takeIf { rate }) + l.picks.map { it.first },
                    words = listOfNotNull("BY RATE".takeIf { rate }) + l.picks.map { it.second }, flags = listOf(Enums.RowFlag.boardOnly),
                ),
                Row(
                    "${key}Level", "$title BRIGHTNESS", "led", Enums.RowKind.choice, LED_LEVELS,
                    words = LED_LEVELS.map { it.uppercase() }, flags = listOf(Enums.RowFlag.boardOnly),
                ),
            )
        }
    }.orEmpty()
    private var schemaRev = 1L
    private var legacyRev = 1L
    private var liveRev = 1L
    private var formsShown: Forms? = null
    private val schemaAt = java.util.WeakHashMap<Out, Sent>()
    private var scanUntil = Long.MIN_VALUE
    private var scanLeft = 0
    private var wallAt = System.currentTimeMillis() - clock()

    private val tok = SimTok.of(board.name)
    private val prefs = linkedMapOf(
        "volumeStep" to whole(Tok.volume_stepDefault),
        "accentHue" to whole(Tok.accent_hueDefault), "accentOff" to if (opts.minor >= NEW_ROWS_MINOR) "on" else "off", "saverMode" to "on",
        "screenOffSeconds" to whole(Tok.settings_screenOffDefault),
        "idleShutdownMinutes" to whole(Tok.settings_idleDefault), "lockKnob" to "off", "screenOffKeys" to "all", "hold" to "screen", "swapTrackKeys" to "off",
        "inlineRemote" to "on", "clock" to "24h", "batteryPercent" to "off", "playThrough" to "off",
        "usbMode" to "prompt", "btCodec" to "auto", "btCodecHeadphones" to "auto", "digitalFilter" to "0",
        "balance" to "0", "maxVolume" to whole(Tok.settings_maxVolumeDefault), "powerOnScale" to "0", "replaygain" to "off",
        "quickplay" to "on", "resume" to "position",
        "crossfade" to whole(Tok.settings_crossfadeDefault), "crossfeed" to "off", "artistPhoto" to "on",
        "brightness" to whole(tok.settings_brightnessDefault),
        "outputPriority" to "headphones", "outputGain" to "high", "dsdOutput" to "dop", "tube" to "off", "stereoWidth" to "off",
        "led" to "high", "background" to if (opts.minor >= NEW_ROWS_MINOR) "black" else "gray", "screenLock" to "off", "saverLyricsScene" to "off", "saverBlur" to "off", "nowPlayingWhenIdle" to "on", "statusVolume" to "off", "navBar" to "off", "navOrder" to "backLeft",
        "navButton" to "play", "gestures" to "off", "lyricsStyle" to "text", "noSyncedLyrics" to "saver", "mvStyle" to "classic", "chargeLimit" to "off", CHARGE_SPEED to if (opts.minor >= FEATURES_MINOR) "500" else "normal", "fourthKey" to "play", "usbFeedback" to "on", "usbOutput" to "headphones",
        "companion" to if (opts.companion) "on" else "off", "scrobble" to "on", "usbDebug" to "off",
        "bootLogo" to "fune", "streaming" to if (opts.services.isNotEmpty()) "on" else "off", "btAudio" to "on",
        ARTISTS to BY_ALBUM, POWER_MENU to "on",
        "kanaKeys" to "off", "normalization" to "off", BOOKS to "on", PLAYLISTS to "on", HISTORY to "on", APPS to "on",
    ).apply {
        if (board.name == "r1") put("outputGain", "low")
        rows.firstOrNull { it.key == "usbMode" }?.values?.singleOrNull()?.let { put("usbMode", it) }
        keys.retainAll(rows.mapNotNull { it.key }.toSet() + setOf("btCodec", "btCodecHeadphones", "btAudio"))
        if (opts.minor >= FEATURES_MINOR && HOLD in this) for (l in HOLD_LOCKS) put(l.key, if (l === HOLD_SCREEN) "on" else "off")
        led?.let { l ->
            LED_SLOTS.forEachIndexed { i, (key, _) ->
                put(key, l.defaults[i].let { d -> if (d < 0) "byRate" else l.picks[d].first })
                put("${key}Level", "high")
            }
        }
        val steps = tok.settings_maxVolumeSteps.split(',').map { it.toInt() }
        opts.maxPct?.let { n -> put("maxVolume", steps.minBy { kotlin.math.abs(it - n) }.toString()) }
        if (pkgRows) put(MINOR_UPDATES, autoFile()?.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it in AUTO_UPDATE_ROW.values } ?: "off")
        opts.artists?.let { put(ARTISTS, it) }
    }
    private val byAlbum: Boolean get() = prefs[ARTISTS] == BY_ALBUM
    private val listsOff: Boolean get() = prefs[PLAYLISTS] == "off"
    private val appsOff: Boolean get() = prefs[APPS] == "off"
    private val byeOwed = HashSet<Out>()

    var settingsRev = 1L
        private set
    private var sleepLeftS = 0L
    private var sleepSetAt = 0L
    private var sleepEnd = false

    private class Preset(val name: String, val profile: Profile)

    private class GraphicPreset(val name: String, val gains: List<Int>)

    private class EqUnit(var on: Boolean) {
        var key = "off"
        var custom = Profile(0, listOf(FRESH_BAND))
        var mode = Enums.EqMode.parametric
        var graphicKey = "off"
        var gains: List<Int> = List(GRAPHIC_BANDS) { 0 }
        var origin: String? = null
        var graphicOrigin: String? = null

        fun copy() = EqUnit(on).also {
            it.key = key
            it.custom = custom
            it.mode = mode
            it.graphicKey = graphicKey
            it.gains = gains
            it.origin = origin
            it.graphicOrigin = graphicOrigin
        }

        fun same(o: EqUnit) = on == o.on && key == o.key && custom == o.custom && mode == o.mode && graphicKey == o.graphicKey && gains == o.gains
    }

    private val presets = HashMap<String, Preset>()
    private val autoCards = opts.cardEqAuto.map { "autoeq/$it.txt" }.toSet()
    private val cards: List<EqName> = ((1..198).map { EqName("autoeq/oratory1990/Headphone Model %03d.txt".format(it), "Headphone Model %03d".format(it)) } +
        (opts.cardEq + opts.cardEqAuto).map { EqName("autoeq/$it.txt", it) }).sortedWith { a, b -> eqNameOrder(a.key.substringAfterLast('/'), b.key.substringAfterLast('/')) }
    private var eqNames: List<EqName> = listEq()
    private val eqUnits = linkedMapOf(EqSlots.HEADPHONES to EqUnit(true), EqSlots.BLUETOOTH to EqUnit(true), EqSlots.EAR_HEADPHONES to EqUnit(true), EqSlots.EAR_BLUETOOTH to EqUnit(true))
    private val eqTargets = HashMap<String, Long>().apply { eqUnits.keys.forEach { put(it, 1L) } }
    private var eqHeadset: String? = opts.eqHeadset
    private val headsetPicks = HashMap<String, EqUnit>()
    private val graphicPresets = linkedMapOf(GRAPHIC_DIR + "Rock.ini" to GraphicPreset("Rock", listOf(40, 30, 10, 0, -10, -20, 0, 10, 30, 60)))
    private val exported = HashMap<String, Any>()
    private val exportsSeen = HashSet<Out>()
    private val exportsHeld = HashSet<Out>()

    private var queue: MutableList<Long> = (if (faults.bookPlay) this.lib.books else lib.tracks + lib.services).map { it.id }.toMutableList()
        set(v) {
            field = v
            queueOrigins = MutableList(v.size) { null }
        }
    private var queueOrigins: MutableList<String?> = MutableList(queue.size) { null }
    private var slot = if (faults.bookPlay) BOOK_SLOT else 0
    private var playing = faults.bookPlay
    private var positionMs = if (faults.bookPlay) BOOK_AT_MS else 0L
    private var positionAt = clock()
    private var bookSpeed = if (faults.bookPlay) BOOK_SPEED else 100
    private var bookPlay = faults.bookPlay
    private var musicRepeat = Enums.Repeat.off
    private val spots = HashMap<Pair<String, String>, Pair<Int, Long>>()
    private var shuffle = false
    private var rowOf: MutableList<Int>? = null
    private var repeat = Enums.Repeat.off
    private var volume = 60
    private val maxVolume: Int get() = percentVolume(prefs["maxVolume"]?.toIntOrNull() ?: 100)
    private var queueRev = 1L
    private var lastStateAt = 0L
    private var stopped = false
    private val playLog = PlayLog(opts.playLogId, opts.playLogCap, opts.playLog)
    private var connects = 0
    private val linked = HashMap<Out, Long>()
    val apps = AppStage(opts, { now() }, { ms, f -> svc.timer.schedule({ synchronized(lock) { f() } }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) }, { linked.toMap() }, { o, t, p -> send(o, t, p) })
    private var zoneS: Int? = null
    private var playTrack: Long? = null
    private var playFresh = true
    private var playStart = 0L
    private var played = 0L
    private var playAt = 0L
    private var playLogged = false
    private val cardLog = CardLog(opts.playLogId, opts.cardKey, opts.cardLog, faults.cardLost, faults.scrobLost)
    private var firstPeer: String? = null
    private var firstSessions = 0
    private var bound = false
    private var comp = 0
    private val bitPeers = HashSet<Out>()
    private val cardPeers = HashSet<Out>()
    private val cardTop = HashMap<Out, HashMap<Long, Long>>()
    private val cardDone = HashMap<Out, HashMap<Long, Long>>()
    private val cardLostSent = HashMap<Out, HashSet<Long>>()
    private val cardRead = HashSet<Out>()
    private val helloAt = HashMap<Out, Long>()
    private val peerApp = HashMap<Out, String>()
    private var cardFindAt: Long? = null

    data class Meta(val wrong: Boolean?, val source: String?, val credit: String?)
    class Stored(val name: String, val mbid: String?, val crc: Long, val bytes: ByteArray, var at: Long, var meta: Meta, var origins: Int = 0, val shownS: Long = 0, val size: Long = bytes.size.toLong())
    class Partial(val name: String, val total: Long, val crc: Long, val w: Int, val h: Int, val data: ByteArrayOutputStream = ByteArrayOutputStream(), var origins: Int = 0, val full: Boolean = false, var focus: Pair<Int, Int>? = null)
    class Src(val name: String, val mbid: String?, val crc: Long, val bytes: ByteArray, val w: Int, val h: Int, var aside: Boolean, var meta: Meta, var focus: Pair<Int, Int>?, var shownS: Long, var origins: Int = 0, val failed: Boolean = false, var demoted: Boolean = false, val made: Long = 0) {
        val shows: Boolean get() = !aside && !failed && !demoted
    }

    private var images = LinkedHashMap<String, Stored>()
    private val partials = HashMap<String, Partial>()
    private var srcs = LinkedHashMap<String, Src>()
    private var srcRefused = 0
    private var artRev = 0L
    private val artShown = HashMap<Out, Long>()
    private var cardPut = faults.cardPut
    private var cardPutAt: Long? = null
    private var unsettled = false
    private var push: Partial? = null
    private var pushMbid: String? = null
    private var pushMeta = Meta(null, null, null)
    private var pushDropped = false
    private var abortFired = false
    private var updAbortFired = false
    private var storeClock = 0L
    private var shown: String? = null
    private val v11: Boolean get() = opts.minor >= 1
    private val v12: Boolean get() = opts.minor >= 2
    private val v13: Boolean get() = opts.minor >= 3
    private val v14: Boolean get() = opts.minor >= 4
    private val v15: Boolean get() = opts.minor >= 5
    private val v19: Boolean get() = opts.minor >= 9
    private val v110: Boolean get() = opts.minor >= 10
    private val v133: Boolean get() = opts.minor >= 33
    private val v134: Boolean get() = opts.minor >= 34
    private val v135: Boolean get() = opts.minor >= 35
    private var source = opts.source
    private val started = clock()
    private val output: Int get() = faults.output?.takeIf { now() - started >= it.second }?.first ?: Enums.Output.wired
    private var outputSent = Enums.Output.wired
    private var rescanLib = opts.rescanLib
    private val rescanArtDirs = ArrayDeque(opts.rescanArtDirs)
    private var artDir = opts.artDir
    private val artIds = HashMap<String, Long>()
    private var artUntil: Long? = null
    private var artRebuildAt: Long? = null
    private var lastBattery = -1
    private val lyrs = HashMap<Long, Lyr>()
    private val offsets = HashMap<Long, Int>(opts.lyrOffsets.filterValues { it != 0 })
    private val phone = HashMap<Long, ByteArray>()
    private val fetchedLate = HashMap<Long, Pair<Lyr, ByteArray>>()
    private val lrcSrcs = HashMap<Long, Int?>()
    private var artCache: Cached? = null
    private val encodes = ArrayDeque<Encode>()
    private var encodeFree = 0L
    private val inside = opts.board.name in WALKMANS && opts.minor >= STAGE_MINOR
    private var upd: Upd? = null
    private var pkg: Pkg? = null
    private var pkgOut: Out? = null
    private var partCopy: PartCopy? = null
    private val copyWait = HashSet<Out>()
    private var running: PlStatement? = null
    private var armed: String? = null
    private var go: PlStatement? = null
    private var goTick: java.util.concurrent.ScheduledFuture<*>? = null
    private var goHeld = Long.MIN_VALUE
    private var goDue = false
    private var prompt: Pair<String, Long>? = faults.prompt
    private var went: WentLine? = null
    private var floor = 0L
    private var goBack = true
    private var armLate = faults.armLateMs?.let { clock() + it } ?: Long.MIN_VALUE
    private val disarms = HashMap<String, Int>()
    private var favsBusy = faults.favsBusy
    private var heartsAt: Long? = null
    private var dislikesLost = false
    private var libAnswers = 0
    private var libBusied = 0
    private var libCuts = 0
    private var flagTrack: Long? = null
    private var flagAt = 0L
    private var late = false
    private class CardEdge(val at: Long, val value: Int, val mounted: Boolean, val index: Boolean, val art: Boolean = false)
    private var cardEdges: List<CardEdge> = emptyList()
    private var cardForced: CardEdge? = null
    private var lagBusy = false
    private var cardArmed = faults.cardRun != null || faults.cardSeq.isNotEmpty()
    private var cardGate = Enums.Card.ready
    private var cardLyrics: Long? = null
    private var snapAt: Long? = null
    private data class CardKey(val value: Int, val mounted: Boolean, val at: Long?, val queue: Boolean?)
    private val cardSent = HashMap<Out, CardKey>()
    private var pushOut: Out? = null
    private var updOut: Out? = null
    private val stream = Phone(opts, clock)
    private var rxLeaveAt = faults.rxLeaveMs?.takeIf { opts.receiver }?.let { started + it }
    private var rxRole = false
    private var bootId = opts.bootId
    private val bonds: Boolean get() = opts.minor >= BOND_MINOR
    private val autoPreamps: Boolean get() = opts.minor >= AUTO_PREAMP_MINOR
    private var bindHeld: ByteArray? = faults.bindToken?.copyOf() ?: if (bonds) bindBytes() else null
    private var bindPendingUntil = Long.MIN_VALUE
    private var bindWindow = faults.bindWindow
    private var bindOut: Out? = null
    private var bindCoolMs = BIND_COOL_MS
    private var bindCoolUntil = Long.MIN_VALUE
    private var scrobSet: ScrobSet? = faults.scrobHeld.takeIf { it != 0 }?.let { ScrobSet(1, it, it, null, opts.wall() / 1000) }
    private var scrobPending: ScrobSet? = null
    private var scrobLandAt: Long? = null
    private var scrobWait = false
    private var scrobLoadAt = started + faults.scrobLoadMs
    private var scrobDiskS = scrobSet?.confirmedS ?: 0L
    private var scrobWin: ScrobWin? = null
    private var scrobArmed = faults.scrobWindow
    private var scrobCut = faults.scrobCut
    private var stateHeld = faults.stateHold
    private val greeted = HashSet<Out>()
    private var backgroundPlay = faults.backgroundPlay
    private val unitPlays = ArrayList(faults.unitPlays)
    private val scrobLogs = HashMap<Long, ScrobLog>()
    private val scrobShown = HashMap<Out, Pair<Long, Int>>()
    private val lyrShown = HashMap<Out, List<Any?>>()
    private val heartShown = HashMap<Out, Pair<Long, Int?>>()
    private val queueLyrShown = HashMap<Out, HashMap<Int, List<Any?>>>()
    private var delWait = false
    private var delGone: Set<Long> = emptySet()
    private var delGuard: Set<Long> = emptySet()
    private var delRescanAt: Long? = null
    private var runs = 0
    private var qpRev = 1L
    private val pins = ArrayList<Pair<Int, String>>()
    private val history = ArrayList<Long>()
    private val searched = LinkedHashSet<String>()
    private var scanNext: Library? = null
    private var scanFrom = 0L
    private var scanSent: Long? = null
    private var scanSentAt = 0L
    private var scanFailed = false

    init {
        if (cardPut == null) faults.cardArt?.let { cardArt(it) }
        for (name in faults.fetchPhotos) {
            val bytes = cardPhoto(CARD_ART_RGB)
            images[fold(name)] = Stored(name, null, crc(bytes), bytes, ++storeClock, Meta(false, UNIT_PHOTO, null))
        }
        eqFaults()
        artPend(started)
        opts.lrcDir?.listFiles { f -> f.name.endsWith(".lrc") }?.forEach { f ->
            val id = f.name.removeSuffix(".lrc").toULongOrNull()?.toLong()
            val bytes = f.readBytes()
            val l = Lyr.parse(bytes)
            if (id != null && l != null) {
                if (this.lib.byId[id]?.title in faults.fetchLate) {
                    fetchedLate[id] = l to bytes
                    return@forEach
                }
                lyrs[id] = l
                phone[id] = bytes
            }
        }
    }

    private fun offsetOf(id: Long) = if (allowed(Msg.LYR_OFFSET)) offsets[id] ?: 0 else 0

    private fun served(id: Long) = lyrs[id]?.shifted(offsetOf(id))

    private fun offsetTag(id: Long) = if (allowed(Msg.LYR_OFFSET)) offsets[id]?.takeIf { it != 0 } else null

    private fun hasSynced(id: Long) = lyrs[id]?.kind == Enums.LyricsKind.synced

    private fun hasPlain(id: Long) = lyrs[id]?.kind == Enums.LyricsKind.plain

    private fun storeLevel(id: Long) = lyrs[id]?.takeIf { lib.byId[id]?.title !in faults.lrcOwn }?.level

    private fun lrcSrc(id: Long) = if (id in lrcSrcs) lrcSrcs[id] else lib.byId[id]?.title?.let { faults.fetchFrom[it] ?: faults.fetchLate[it] }

    private fun lyricsFrom(id: Long) = storeLevel(id)?.let { lrcSrc(id) }

    private fun fetchLand(id: Long) {
        val (l, bytes) = fetchedLate.remove(id)?.takeIf { id !in lyrs } ?: return
        lyrs[id] = l
        phone[id] = bytes
        opts.log("fetch stored track=${java.lang.Long.toUnsignedString(id)}")
    }

    private fun reqEnc(s: String, form: Boolean = false) = s.toByteArray().joinToString("") { b ->
        val c = (b.toInt() and 0xFF).toChar()
        when {
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in ".-_" || c == (if (form) '~' else '*') -> c.toString()
            form && c == ' ' -> "+"
            else -> "%%%02X".format(b)
        }
    }

    private fun reqKey(method: String, url: String, body: String = "") = Library.hash64("$method $url\n$body")

    private fun joined(t: Track) = t.artists.joinToString(", ")

    private fun lrclibGet(t: Track) =
        reqKey("GET", "$LRCLIB_GET?track_name=${reqEnc(t.title)}&artist_name=${reqEnc(joined(t))}${if (t.durationMs > 0) "&duration=${(t.durationMs + 500) / 1000}" else ""}")

    private fun lrclibSearch(t: Track) = reqKey("GET", "$LRCLIB_SEARCH?track_name=${reqEnc(t.title)}&artist_name=${reqEnc(joined(t))}")

    private fun neteaseSearch(t: Track) = reqKey("POST", NETEASE_SEARCH, "s=${reqEnc("${t.title} ${t.artists.firstOrNull().orEmpty()}", true)}&type=1&limit=10&offset=0")

    private fun neteaseLyric(song: String) = reqKey("POST", NETEASE_LYRIC, "id=$song&lv=1&tv=-1")

    private fun fetchRecs(t: Track): List<SkipRec> {
        if (faults.fetchAgeDays * DAY_S >= Proto.fetchSkipS) return emptyList()
        val lrclib = Enums.FetchSrc.lrclib
        val netease = Enums.FetchSrc.netease
        val missed = faults.fetchMiss.filter { it.first == t.title }.flatMap { (_, what) ->
            when (what) {
                "lrclib" -> listOf(lrclib to lrclibGet(t), lrclib to lrclibSearch(t))
                "lrclib-first" -> listOf(lrclib to lrclibGet(t))
                "netease" -> listOf(netease to neteaseSearch(t))
                else -> listOf(netease to neteaseLyric(what.removePrefix("id:")))
            }
        }
        val kept = when (lyricsFrom(t.id)) {
            lrclib -> lrclib to lrclibGet(t)
            netease -> netease to neteaseLyric(KEPT_SONG)
            else -> null
        }
        return (missed + listOfNotNull(kept)).map { (src, req) -> SkipRec(Enums.FetchKind.lyrics, t.id, src, req, faults.fetchAgeDays * DAY_S) }
    }

    private fun isrc(t: Track) = t.isrc?.takeIf { ISRC.matches(it) }

    class Art(val crc: Long, val w: Int, val h: Int, val bytes: ByteArray)
    private class Cached(val track: Long, val px: Int, val rev: Long, val art: Art)
    private class Encode(val track: Long, val px: Int, val rev: Long, val end: Long, val cover: Boolean) {
        var art: Art? = null
        var done = false
    }
    class Upd(val board: String, val size: Long, val md5: String, val part: File, val sha256: String?, val sig: String?)
    class Pkg(val size: Long, val sha256: String, val st: PlStatement, val sig: ByteArray, val part: File, val dest: File, val stored: Boolean) {
        val at: Long get() = if (stored) size else part.length()
    }
    @Volatile var btRole = opts.btRole

    private fun cardArt(a: CardArt) {
        val named = lib.rows(Enums.View.artists, "").orEmpty().mapNotNull { it.name }
        val n = a.n
        val size = opts.imgCap / n + 1
        for (i in 0 until n) {
            val name = named.getOrNull(i) ?: (i - named.size).let { j -> if (j % 2 == 0) wide("Card ${j / 2}") else "Card ${j / 2}" }
            val bytes = cardPhoto(CARD_ART_RGB + i * CARD_ART_STEP)
            val meta = Meta(false, a.source, null)
            val had = (images.remove(fold(name))?.origins ?: 0) or (srcs.remove(fold(name))?.origins ?: 0)
            when (a.form) {
                CardArt.Form.SOURCE, CardArt.Form.SHOWN ->
                    srcs[fold(name)] = Src(name, null, crc(bytes), bytes, CARD_ART_W, CARD_ART_H, false, meta, null, 0, had, demoted = a.form == CardArt.Form.SOURCE, made = faults.cardMade ?: madeNow())
                CardArt.Form.MISMATCH -> images[fold(name)] = Stored(name, null, 0, bytes, ++storeClock, meta, had, size = size)
                CardArt.Form.ART -> images[fold(name)] = Stored(name, null, crc(bytes), bytes, ++storeClock, meta, had, size = size)
            }
        }
        opts.log("card art $n ${a.form.name.lowercase()} photos")
        faults.cardMade?.let { opts.log("card made $it") }
    }

    private fun cardPhoto(rgb: Int): ByteArray {
        val img = BufferedImage(CARD_ART_W, CARD_ART_H, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(rgb)
        g.fillRect(0, 0, CARD_ART_W, CARD_ART_H)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "jpg", out)
        return out.toByteArray()
    }

    private fun unitPhoto(key: String) = srcs[key]?.shows != true && images[key]?.meta?.source == UNIT_PHOTO

    private fun cardWrite() {
        val (_, walkMs) = cardPut ?: return
        val at = cardPutAt ?: return
        if (!unsettled && now() >= at) {
            unsettled = true
            opts.log("card put unsettled $walkMs ms")
        }
        if (now() < at + walkMs) return
        unsettled = false
        cardPut = null
        faults.cardArt?.let { cardArt(it) }
        artRev++
    }

    private fun artBusy(type: Int): Answer.Fail? {
        if (!unsettled) return null
        opts.log("art busy ${Msg.info[type]?.name}")
        return Answer.Fail(Err.busy, "busy")
    }

    private fun artState(a: Answer, out: Out): Answer {
        if (a !is Answer.Ok || !both(out, Feature.srcMade) || artShown[out] == artRev) return a
        artShown[out] = artRev
        return Answer.Ok(a.payload, state = true)
    }

    private fun showing(key: String): Triple<Boolean, Long, Pair<Int, Int>?>? =
        srcs[key]?.takeIf { it.shows }?.let { Triple(true, it.crc, it.focus) } ?: images[key]?.let { Triple(false, it.crc, null) }

    private fun artStored() {
        artRev++
        val (ms, _) = cardPut ?: return
        if (cardPutAt == null) cardPutAt = now() + ms
    }

    private fun madeNow() = if (zoneS == null) 0L else (wallAt + now()) / 2000 * 2

    fun drawn(name: String): Triple<String, String?, Long>? = synchronized(lock) {
        val k = fold(name)
        srcs[k]?.takeIf { it.shows }?.let { Triple(it.name, it.mbid, it.crc) } ?: images[k]?.let { Triple(it.name, it.mbid, it.crc) }
    }

    val pushing: String? get() = synchronized(lock) { push?.name }

    private fun flat() = Profile(0, emptyList())

    private fun sentProfile(n: Node) = Profile.from(n).copy(autoPreamp = false)

    private fun n(v: Long?, default: Long): Int = (v ?: default).coerceIn(0L, 1_000_000L).toInt()

    private fun loadRows(): List<Row> {
        val text = Device::class.java.getResourceAsStream("/${board.schema}")!!.bufferedReader().readText()
        return text.lines().filter { it.isNotBlank() }.map { line ->
            val p = line.split('\t')
            fun list(s: String) = if (s == "-") emptyList() else s.split(',')
            val range = list(p[6]).map { it.toInt() }
            p.getOrNull(9)?.takeIf { it != "-" }?.let { subs[p[1]] = it }
            p.getOrNull(8)?.takeIf { it != "-" }?.let { c ->
                val clauses = c.split('|')
                require(clauses.none { it.isEmpty() }) { "empty clause in when of ${p[1]}: $c" }
                conditions[p[1]] = clauses.map { Triple(it.substringBefore('=').removeSuffix("!"), it.substringAfter('='), "!=" !in it) }
            }
            Row(
                p[1], p[3], p[0],
                Enums.RowKind.names.entries.first { it.value == p[2] }.key,
                list(p[4]), range.getOrNull(0), range.getOrNull(1), range.getOrNull(2),
                list(p[5]),
                list(p[7]).map { f -> Enums.RowFlag.names.entries.first { it.value == f }.key },
            )
        }
    }

    private fun older(r: Row): Row = when (r.key) {
        CHARGE_SPEED -> r.copy(values = listOf("normal") + r.values, words = listOf("NORMAL") + r.words)
        USB_MODE -> if (board.name in WALKMANS) r.copy(values = listOf("charge"), words = listOf("CHARGE"), flags = listOf(Enums.RowFlag.readOnly)) else r.values.indexOf("web").let { i -> if (i < 0) r else r.copy(values = r.values.take(i), words = r.words.take(i)) }
        else -> r
    }

    private fun cardStart(at: Long) {
        if (!cardArmed) return
        cardArmed = false
        cardLyrics = queue.getOrNull(slot)
        cardForced = null
        val run = faults.cardRun
        cardEdges = if (run != null) {
            val ready = at + run.holdMs + run.indexMs + faults.artHold
            if (faults.snapLate > 0) snapAt = ready + faults.snapLate
            listOfNotNull(
                CardEdge(at, Enums.Card.busy, false, false),
                CardEdge(at + run.holdMs, Enums.Card.busy, true, true),
                if (faults.artHold > 0) CardEdge(at + run.holdMs + run.indexMs, Enums.Card.busy, true, false, art = true) else null,
                CardEdge(ready, Enums.Card.ready, true, false),
            )
        } else {
            var t = at
            faults.cardSeq.map { (v, ms) -> CardEdge(t, v, v == Enums.Card.ready, false).also { t += ms } }
        }
        opts.log("card run from $at")
    }

    private fun edgeAt(t: Long) = cardEdges.lastOrNull { it.at <= t }

    private fun stateEdge(): CardEdge? {
        if (lagBusy) {
            if (lagging()) return CardEdge(now(), Enums.Card.busy, true, false)
            lagBusy = false
        }
        val lag = edgeAt(now() - faults.lateState)
        if (faults.cardCoalesce) return lag?.takeIf { it.value == Enums.Card.ready }
        val f = cardForced ?: return lag
        if (lag != null && lag.at >= f.at) {
            cardForced = null
            return lag
        }
        return f
    }

    private fun forceCard() {
        if (faults.cardCoalesce) return
        if (lagging()) {
            lagBusy = true
            return
        }
        val e = edgeAt(now()) ?: return
        if (e.value != Enums.Card.ready && stateCard() == Enums.Card.ready) cardForced = e
    }

    private fun stateCard() = stateEdge()?.value ?: Enums.Card.ready

    private fun mounted() = stateEdge()?.mounted ?: true

    private fun heartsRead() = favsBusy == 0 && !dislikesLost && stateEdge().let { it == null || it.value == Enums.Card.ready || it.art }

    private fun cardAbort() = if (!faults.cardOld && opts.minor >= 15) Enums.AbortCode.noCard else Enums.AbortCode.busy

    private fun cardEdge() {
        val v = edgeAt(now())?.value ?: Enums.Card.ready
        if (v == cardGate) return
        val was = cardGate
        cardGate = v
        opts.log("card gate ${Enums.Card.names[v]}")
        if (v == Enums.Card.ready) faults.cardSwap?.let {
            faults.cardSwap = null
            cardLog.key = it
            opts.log("cardlog card $it")
        }
        if (was != Enums.Card.ready || v == Enums.Card.ready) return
        if (faults.cardOld && edgeAt(now())?.mounted == true) return
        val p = push
        val o = pushOut
        if (cardAbort() == Enums.AbortCode.noCard && ((p != null && !pushDropped && o != null) || (upd != null && updOut != null && !inside) || (pkg != null && pkgOut != null))) forceCard()
        if (p != null && !pushDropped && o != null) {
            cardPush(o)
            opts.log("card stop img name=${p.name} at=${p.data.size()}")
            abort(o, p, cardAbort())
        }
        val u = upd
        val uo = updOut
        if (u != null && uo != null && !inside) {
            cardPush(uo)
            opts.log("card stop upd at=${u.part.length()}")
            send(uo, Msg.UPD_ABORT, UpdAbort(u.part.length(), cardAbort()).encode())
            upd = null
        }
        val k = pkg
        val ko = pkgOut
        if (k != null && ko != null) {
            cardPush(ko)
            opts.log("card stop pkg at=${k.at}")
            send(ko, Msg.PKG_ABORT, PkgAbort(k.at, cardAbort()).encode())
            pkg = null
        }
    }

    private fun cardKey() = CardKey(stateCard(), mounted(), if (faults.cardCoalesce) stateEdge()?.at else null, cardQueue())

    private fun cardPush(out: Out) {
        val c = cardKey()
        val was = cardSent[out]
        if (cardEdges.isEmpty() || was == c) return
        cardSent[out] = c
        if (was?.copy(queue = c.queue) == c) opts.log("card queue ${if (c.queue == true) 1 else 0}")
        else opts.log("card state ${Enums.Card.names[c.value]}${if (c.mounted) "" else " unmounted"}")
        send(out, Msg.STATE, state(out = out))
    }

    private fun lagging(): Boolean {
        if (faults.playLag <= 0) return false
        val r = cardEdges.lastOrNull { it.value == Enums.Card.ready } ?: return false
        val from = r.at + faults.lateState
        return now() >= from && now() < from + faults.playLag
    }

    private fun queueLagging(): Boolean {
        if (faults.queueLag <= 0) return false
        val r = cardEdges.lastOrNull { it.value == Enums.Card.ready } ?: return false
        return now() >= r.at && now() < r.at + faults.queueLag
    }

    private fun queueOk(e: CardEdge?): Boolean =
        (e == null || e.value == Enums.Card.ready || e.art) && !lagging() && !queueLagging()

    private fun cardQueue(): Boolean? = if (opts.minor >= CARD_QUEUE_MINOR) queueOk(stateEdge()) else null

    private fun queueCmd(cmd: Int?): Boolean =
        cmd in setOf(Enums.TransportCmd.next, Enums.TransportCmd.prev, Enums.TransportCmd.seek, Enums.TransportCmd.toggle, Enums.TransportCmd.play)

    private fun queueRefused(type: Int, b: Node): Boolean =
        type == Msg.PLAY || type == Msg.TRANSPORT && b.int(Tags.Transport.cmd).let { queueCmd(it) && transportRefused(it) }

    private fun playCmd(type: Int, b: Node): Boolean = when (type) {
        Msg.PLAY -> true
        Msg.QUEUE_OP -> b.int(Tags.QueueOp.cmd) in setOf(Enums.QueueCmd.playAt, Enums.QueueCmd.playNext, Enums.QueueCmd.add)
        Msg.ACTION -> b.int(Tags.Action.cmd) == Enums.ActionCmd.shuffleLibrary || b.int(Tags.Action.cmd) == Enums.ActionCmd.rescan
        Msg.TRANSPORT -> transportRefused(b.int(Tags.Transport.cmd))
        else -> false
    }

    private fun transportRefused(cmd: Int?): Boolean {
        if (stream.current() != null) return false
        return when (cmd) {
            Enums.TransportCmd.toggle, Enums.TransportCmd.play -> !playing && !stream.receiver
            Enums.TransportCmd.next, Enums.TransportCmd.prev -> !(stream.player() && !playing)
            Enums.TransportCmd.seek, Enums.TransportCmd.shuffle, Enums.TransportCmd.skip, Enums.TransportCmd.speed -> true
            else -> false
        }
    }

    private fun noCard() = if (opts.minor >= 15) Answer.Fail(Err.noCard, CardView.REFUSED) else Answer.Fail(Err.busy, CardView.REFUSED)

    private fun dacRefuse() = if (faults.usbDac) Answer.Fail(Err.refused, USB_DAC_TEXT) else null

    private fun cardRefusal(type: Int, b: Node): Answer.Fail? {
        if (cardEdges.isEmpty() || inside && (type == Msg.UPD_BEGIN || type == Msg.UPD_END)) return null
        val e = edgeAt(now())
        if (e == null || e.value == Enums.Card.ready) {
            if (queueLagging() && queueRefused(type, b)) return noCard()
            if (!lagging() || !playCmd(type, b)) return null
            if (faults.cardOld && type == Msg.ACTION && lib.tracks.isEmpty()) return null
            return if (faults.cardOld) Answer.Fail(Err.busy, "busy") else noCard()
        }
        return if (faults.cardOld) oldRefusal(type, b, !e.mounted) else landedRefusal(type, b, !e.mounted || e.art, opts.minor >= CARD_QUEUE_MINOR && queueOk(e))
    }

    private fun landedRefusal(type: Int, b: Node, artHeld: Boolean, queued: Boolean): Answer.Fail? = when (type) {
        Msg.LYR_GET -> if (b.long(Tags.LyrGet.track) == cardLyrics) null else noCard()
        Msg.PLAY, Msg.ACTION, Msg.LRC_PUT, Msg.LRC_DOC, Msg.LRC_DEL, Msg.LYR_OFFSET, Msg.FETCH_SKIP, Msg.IMG_BEGIN, Msg.IMG_END, Msg.IMG_DEL, Msg.IMG_TAG, Msg.UPD_BEGIN, Msg.UPD_END, Msg.PKG_BEGIN, Msg.PKG_END, Msg.APP_BEGIN, Msg.APP_END, Msg.QP_PIN, Msg.PL_EDIT -> noCard()
        Msg.QUEUE_OP -> if (b.int(Tags.QueueOp.cmd) == Enums.QueueCmd.page && !faults.cardPage) null else noCard()
        Msg.TRANSPORT -> b.int(Tags.Transport.cmd).let { if (transportRefused(it) && !(queued && queueCmd(it))) noCard() else null }
        Msg.IMG_LIST -> if (artHeld) noCard() else null
        else -> null
    }

    private fun oldRefusal(type: Int, b: Node, hold: Boolean): Answer.Fail? {
        val busy = Answer.Fail(Err.busy, "busy")
        return when (type) {
            Msg.PLAY, Msg.QUEUE_OP, Msg.IMG_BEGIN, Msg.IMG_LIST, Msg.IMG_DEL, Msg.IMG_TAG, Msg.LRC_PUT, Msg.LRC_DOC -> if (hold) busy else null
            Msg.UPD_BEGIN, Msg.PKG_BEGIN -> busy
            Msg.LYR_GET -> if (hold && b.long(Tags.LyrGet.track) != queue.getOrNull(slot)) busy else null
            Msg.ACTION -> when (b.int(Tags.Action.cmd)) {
                Enums.ActionCmd.shuffleLibrary -> if (lib.tracks.isEmpty() || !hold) null else Answer.Fail(Err.busy, CardView.REFUSED)
                Enums.ActionCmd.favorite, Enums.ActionCmd.heart -> Answer.Fail(Err.busy, CardView.REFUSED)
                else -> null
            }
            else -> null
        }
    }

    private fun dropped(type: Int): Boolean {
        if (type != Msg.PLAY || !faults.playDrop || !faults.cardOld) return false
        val e = edgeAt(now()) ?: return false
        return e.index && e.value != Enums.Card.ready
    }

    fun restart() = synchronized(lock) {
        cardLog.restart()
        scrobLoadAt = now() + faults.scrobLoadMs
        comp = 0
        partials.clear()
        push = null
        artRev = 0
        apps.restart()
        bootId = (bootId + 1).takeIf { it != 0L } ?: 1L
        if (bonds) bindHeld = bindBytes()
        bindOut = null
        bindCoolMs = BIND_COOL_MS
        bindCoolUntil = Long.MIN_VALUE
        delWait = false
        delGone = emptySet()
        delGuard = emptySet()
        delRescanAt = null
        faults.armLateMs?.let { armLate = clock() + it }
        prompt = null
        runs++
    }

    fun helloReply(out: Out? = null) = synchronized(lock) {
        HelloReply(
            faults.major, opts.minor, board.name, version(), board.screenW, board.screenH,
            board.backdropW, board.backdropH, Proto.maxPayload, opts.idleMs, opts.busyMs,
            if (out == null || out in bitPeers) features() else features() and Groups.mask("cardLog").inv(), lib.rev, settingsRev,
            if (v13) lib.snapRev else null,
            services = if (svcBoth(out?.let { linked[it] } ?: 0L)) opts.services else emptyList(),
            eqSlots = if (devBit(Feature.eqSlots)) EAR_LABELS.entries.take(if (devBit(Feature.eqStages) && appBit(out, Feature.eqStages)) 4 else 2).map { EqSlot(it.key, it.value) } else emptyList(),
            bandTypes = if (devBit(Feature.eqSlots)) DAP_BAND_TYPES else emptyList(),
            bindToken = bindIssue(out),
            bootId = bootId.takeIf { delBoth(out) },
            aboutLines = if (both(out, Feature.about)) aboutFixed() else emptyList(),
            imageBuild = if (devBit(Feature.playerPkg)) imageBuild() else null,
            imageVersion = if (devBit(Feature.playerPkg)) imageVersion() else null,
            pkgMinSeq = if (devBit(Feature.playerPkg)) pkgMinSeq() else null,
            pkgArmed = armedName(),
            pkgGoMin = if (devBit(Feature.pkgGo)) pkgGoMin() else null,
            pkgPrompt = if (pkgStates()) promptShown()?.first else null,
            pkgWent = if (pkgStates()) wentShown(out) else null,
            playlistsOff = if (listsOff) true else null,
        ).also { h ->
            if (opts.minor >= FEATURES_MINOR) opts.log("hello books ${if (h.has("books")) "on" else "off"} playlists ${if (listsOff) "off" else "on"}")
            if (pkgStates()) opts.log("hello pkg prompt ${h.pkgPrompt ?: "-"} went ${h.pkgWent?.version ?: "-"} ${h.pkgWent?.why?.let { Enums.PkgWhy.names[it] } ?: "-"}")
        }
    }

    private fun pkgStates() = opts.minor >= PKG_STATE_MINOR && devBit(Feature.playerPkg)

    private fun promptShown() = prompt?.takeIf { it.second > runningSeq() }

    private fun wentShown(out: Out?): PkgWent? {
        val w = went ?: return null
        if (w.seq <= runningSeq() || w.version == go?.version || w.version == armed || w.version == promptShown()?.first) return null
        if (w.why == Enums.PkgWhy.battery && !batteryLow() || w.why == Enums.PkgWhy.card && mounted()) return null
        val old = minOf(out?.minor ?: opts.minor, opts.minor) < BACK_MINOR
        val why = when {
            old && w.why == Enums.PkgWhy.back -> Enums.PkgWhy.kept
            old && w.why == Enums.PkgWhy.keep -> Enums.PkgWhy.other
            else -> w.why
        }
        return PkgWent(w.version, w.seq, why)
    }

    private fun aboutFixed(): List<AboutLine> {
        val head = listOf(AboutLine("fune ${version()}", "", true), AboutLine("seilent", "", true))
        return if (running == null) head + AboutLine(ABOUT_BINARY, "", true) else head + AboutLine("firmware", imageVersion()) + AboutLine(ABOUT_PACKAGE, "", true)
    }

    private fun version() = running?.version ?: opts.version ?: "sim.${board.name}"

    private fun imageVersion() = opts.imageVersion ?: opts.version ?: "sim.${board.name}"

    private fun imageBuild() = opts.imageBuild ?: MessageDigest.getInstance("MD5").digest("$ABOUT_BINARY ${imageVersion()}".toByteArray()).joinToString("") { "%02x".format(it) }

    private fun runningSeq() = running?.seq ?: opts.updSeq

    private fun pkgMinSeq() = minOf(maxOf(runningSeq() + 1, opts.pkgMinSeq ?: 0L, floor), 0xffffffffL)

    private fun pkgGoMin() = opts.pkgGoMin?.let { minOf(maxOf(runningSeq() + 1, it), pkgMinSeq()) } ?: pkgMinSeq()

    private fun aboutLive(): List<AboutLine> = buildList {
        if (mounted() && opts.cardFreeMiB >= 0 && opts.cardTotalMiB > 0) add(AboutLine("card", "${sizeWord(opts.cardFreeMiB)} free of ${sizeWord(opts.cardTotalMiB)}", false))
        if (playing) add(AboutLine("output", ABOUT_OUTPUT, false))
        if (faults.gpuOff) add(AboutLine("gpu", "off", false))
        if (faults.adbOff) add(AboutLine("adb", "off", false))
    }

    private fun sizeWord(mib: Long): String {
        val b = mib * MIB
        val mb = (b + 500_000) / 1_000_000
        if (mb < 1000) return "$mb mb"
        val tenths = (b + 50_000_000) / 100_000_000
        return "${tenths / 10}.${tenths % 10} gb"
    }

    private fun appsWord() = faults.apps.joinToString(" ") { it.lowercase() }.ifEmpty { "no apps" }

    private fun delBoth(out: Out?) = devBit(Feature.libDelete) && appBit(out, Feature.libDelete)

    private fun bindPeer(out: Out?) = out != null && firstPeer != null && peerApp[out] == firstPeer

    private fun bonded(out: Out?) = bindPeer(out) && now() >= bindPendingUntil

    private fun bindIssue(out: Out?): ByteArray? {
        val scrob = devBit(Feature.scrobWifi) && appBit(out, Feature.scrobWifi)
        if (bonds) return bindHeld?.takeIf { bonded(out) && (delBoth(out) || scrob) }?.copyOf()
        if (!bindWindow || !bindPeer(out) || !(delBoth(out) || scrob)) return null
        bindWindow = false
        opts.log("bind token issued")
        return bindMake()
    }

    private fun bindBytes(): ByteArray = kotlin.random.Random.nextBytes(Proto.bindTokenBytes)

    private fun bindMake(): ByteArray = bindBytes().also { bindHeld = it.copyOf() }

    private fun features() = if (prefs[BOOKS] == "off") faults.features and Groups.mask("books").inv() else faults.features

    private fun devBit(bit: Int) = (features() ushr bit) and 1L == 1L

    private fun booksFor(out: Out?) = devBit(Feature.books) && appBit(out, Feature.books)

    private fun chapter() = lib.byId[queue.getOrNull(slot)]?.book == true

    private fun bookEntry() = bookPlay && chapter()

    private fun leaveBook() {
        if (bookEntry()) repeat = musicRepeat
        bookPlay = false
    }

    private fun bookOf(t: Track) = lib.books.filter { it.album == t.album && it.albumArtist == t.albumArtist }

    private fun sameBook(a: Track?, b: Track) = a?.book == true && a.album == b.album && a.albumArtist == b.albumArtist

    private fun rate() = if (chapter() && devBit(Feature.books) && !faults.noStretch) bookSpeed else 100

    private fun booksRefusal(type: Int, b: Node, out: Out): Answer.Fail? {
        val book = when (type) {
            Msg.TRANSPORT -> b.int(Tags.Transport.cmd).let { it == Enums.TransportCmd.skip || it == Enums.TransportCmd.speed }
            Msg.DRAFT -> b.int(Tags.Draft.kind) == Enums.DraftKind.sleep && b.bool(Tags.Draft.sleepEnd) != null
            else -> false
        }
        return if (book && !booksFor(out)) Answer.Fail(Err.refused, "refused") else null
    }

    private fun appBit(out: Out?, bit: Int) = out != null && ((linked[out] ?: 0L) ushr bit) and 1L == 1L

    private fun both(out: Out?, bit: Int) = devBit(bit) && appBit(out, bit)

    private fun trackArtist(out: Out) = devBit(Feature.trackArtist) && appBit(out, Feature.trackArtist)

    private fun slotsFor(out: Out?) = devBit(Feature.eqSlots) && appBit(out, Feature.eqSlots)

    private fun stagesFor(out: Out?) = slotsFor(out) && devBit(Feature.eqStages) && appBit(out, Feature.eqStages)

    private fun slotKeys(out: Out?) = if (stagesFor(out)) eqUnits.keys.toList() else listOf(EqSlots.HEADPHONES, EqSlots.BLUETOOTH)

    private fun playingUser() = if (output == Enums.Output.btHeadset) EqSlots.BLUETOOTH else EqSlots.HEADPHONES

    private fun playingEar() = if (output == Enums.Output.btHeadset) EqSlots.EAR_BLUETOOTH else EqSlots.EAR_HEADPHONES

    fun svcBoth(app: Long) = allowed(Msg.SVC_LOGIN) && Groups.allowed(Msg.SVC_LOGIN, app)

    private fun allowed(type: Int) = Groups.allowed(type, faults.features)

    private fun send(out: Out, type: Int, payload: ByteArray) {
        if (type == Msg.STATE && stateHeld && out in greeted) return
        if (allowed(type)) out.push(type, payload)
    }

    fun holds(out: Out) = synchronized(lock) { stateHeld && out in greeted }

    fun greet(out: Out, receipt: Long? = null) = synchronized(lock) {
        linked[out]?.let { apps.linked(out, it) }
        if (faults.cardSeq.isNotEmpty()) cardStart(now())
        cardEdge()
        cardWrite()
        cardSent[out] = cardKey()
        val rowsFirst = opts.minor >= ROWS_FIRST_MINOR
        if (rowsFirst) pushRows(out)
        send(out, Msg.STATE, state(receipt, out))
        greeted += out
        (faults.cardRun?.start as? CardRun.Start.Delay)?.let { cardStart(now() + it.ms) }
        if (!rowsFirst) pushRows(out)
        if (svcBoth(linked[out] ?: 0L)) svc.reask(out)
        if (svcAccountPeer(out)) svc.push(out, cardOk())
    }

    private val frozen = ThreadLocal<Long>()

    private fun now() = frozen.get() ?: clock()

    private fun position(): Long {
        val t = lib.byId[queue.getOrNull(slot)]
        val p = if (playing) positionMs + (now() - positionAt) * rate() / 100 else positionMs
        return minOf(p, t?.durationMs ?: p)
    }

    private fun mark() {
        positionMs = position()
        positionAt = now()
    }

    private fun sleepLeft(): Long = when {
        sleepEnd -> lib.byId[queue.getOrNull(slot)]?.let { t -> ((t.durationMs - position()).coerceAtLeast(0) * 100 / rate() + 999) / 1000 } ?: 0
        sleepLeftS <= 0 -> 0
        else -> maxOf(0L, sleepLeftS - (now() - sleepSetAt) / 1000)
    }

    private fun rowTrack(t: Track): Long? = if (t.service == null) t.id else if (faults.svcRowZero) 0L else null

    private fun svcApp(out: Out?) = out != null && ((linked[out] ?: 0L) ushr Feature.svcLogin) and 1L == 1L

    fun state(receipt: Long? = null, out: Out? = null): ByteArray = synchronized(lock) {
        if (frozen.get() != null) return@synchronized build(receipt, out)
        frozen.set(clock())
        try {
            build(receipt, out)
        } finally {
            frozen.remove()
        }
    }

    private fun build(receipt: Long?, out: Out?): ByteArray = run {
        rxEdge()
        cardEdge()
        val row = lib.byId[queue.getOrNull(slot)]
        val t = row?.takeIf { it.service == null && !it.book }
        val chapter = row?.book == true
        val bookPeer = booksFor(out) || faults.bookLeak
        val on = mounted()
        lastStateAt = now()
        val sample = if (v110) now() else receipt ?: now()
        val sent = if (v110) now() else sample
        val key = row?.artists?.map { fold(it) }?.firstOrNull { it in images }
        if (key != null && key != shown) images[key]?.at = ++storeClock
        shown = key
        val bat = battery()
        lastBattery = bat
        if (t?.id != flagTrack) {
            flagTrack = t?.id
            flagAt = now()
            late = faults.lyricsLate != null
        }
        if (late && now() - flagAt >= (faults.lyricsLate ?: 0)) late = false
        val unread = t != null && (late || t.title in faults.lyricsAbsent)
        val svc = row?.service?.takeIf { svcApp(out) }
        val scrob = if (out != null && scrobBit(out)) scrobNow().also { scrobShown[out] = it } else null
        val parked = if (both(out, Feature.about)) scrobParked() else 0
        val nowPeer = both(out, Feature.nowState)
        val local = row?.takeIf { nowPeer && it.service == null }
        val s = stream.over(State(
            source, output, row?.takeIf { !chapter || bookPeer }?.let { rowTrack(it) }, row?.title, row?.artist, row?.artists.orEmpty(),
            row?.mbids.orEmpty(), row?.durationMs, position(), sample, sent, playing, shuffle, repeat,
            volume, maxVolume, bat, queueRev, slot.toLong(), queue.size.toLong(), lib.rev, row?.album, sleepLeft(),
            if (v12) opts.battery.charging else null,
            if (v12 && on) opts.cardFreeMiB else null,
            if (v12 && on) opts.cardTotalMiB else null,
            if (v12) volumePercent(volume) else null,
            if (v12) prefs["volumeStep"]?.toIntOrNull() ?: 5 else null,
            if (v12 && t != null && !unread) hasSynced(t.id) else null,
            if (v12) prefs["maxVolume"]?.toIntOrNull() ?: 100 else null,
            if (v13 && t != null && favsBusy == 0) t.id in lib.favorites else null,
            if (v13) lib.snapRev else null,
            if (v14 && t != null && !unread) hasPlain(t.id) else null,
            if (allowed(Msg.LYR_GET) && t != null && !unread) served(t.id)?.crc else null,
            if (v110) false else null,
            lyricsOffsetMs = if (t != null && !unread && hasSynced(t.id)) offsetTag(t.id) else null,
            playLogSeq = if (allowed(Msg.PLAYLOG_GET)) playLog.newest else null,
            card = if (opts.minor >= 14) stateCard() else null,
            cardQueue = cardQueue(),
            eqSlot = if (slotsFor(out)) playingUser() else null,
            eqEarSlot = if (stagesFor(out)) playingEar() else null,
            service = svc,
            serviceKey = row?.serviceKey?.takeIf { svc != null },
            cardLogSeq = if (out != null && out in cardPeers) cardLog.newest().takeIf { it > 0 } else null,
            book = if (chapter && bookPeer) true else null,
            speedPct = if (chapter && bookPeer && !faults.noStretch) bookSpeed else null,
            sleepEnd = if (sleepEnd && booksFor(out)) true else null,
            scanFailed = if (nowPeer && scanFailed && !scanning()) true else null,
            listKey = if (nowPeer) queueOrigins.getOrNull(slot)?.takeIf { o -> (faults.favoritesKey && o == FAVORITES) || lib.playlists.any { it.source == o } } else null,
            genre = local?.genre?.ifEmpty { null },
            folder = local?.folder?.ifEmpty { null },
            qpRev = if (both(out, Feature.quickplay)) qpRev else null,
            scanFound = if (nowPeer || both(out, Feature.libSections)) scanFound(nowPeer).also { scanSent = it; scanSentAt = now() } else null,
            scrobParked = parked.takeIf { it != 0 },
            scrobWord = SCROB_PAUSED.takeIf { parked != 0 && prefs["scrobble"] == "on" },
            scrobAuthRev = scrob?.first,
            scrobRefused = scrob?.second,
            aboutLines = if (both(out, Feature.about)) aboutLive() else emptyList(),
            appsWord = if (both(out, Feature.about) && board.wifi && board.svc) appsWord() else null,
            lyricsSyl = if (both(out, Feature.lyricsSyl) && t != null && !unread) storeLevel(t.id) else null,
            lyricsFrom = if (both(out, Feature.fetchShare) && t != null && !unread) lyricsFrom(t.id) else null,
            lyricsCrcFull = if (both(out, Feature.lyricsSyl) && t != null && !unread) served(t.id)?.crcFull else null,
            isrc = if (both(out, Feature.lyricsSyl) && t != null) isrc(t) else null,
            artRev = if (out != null && both(out, Feature.srcMade)) artRev.also { artShown[out] = it } else null,
            heart = if (devBit(Feature.heartState) && row != null && row.service == null && heartsRead()) lib.heart(row.id) else null,
        ))
        if (out != null && both(out, Feature.lyricsSyl)) {
            val shown = listOf(s.lyricsSyl, s.lyricsCrcFull, s.isrc)
            if (lyrShown.put(out, shown) != shown && t != null) {
                opts.log("state lyrics track=${java.lang.Long.toUnsignedString(t.id)} syl=${s.lyricsSyl ?: "-"} crcfull=${s.lyricsCrcFull?.let { "%08x".format(it) } ?: "-"} isrc=${s.isrc ?: "-"}")
            }
        }
        if (out != null && row != null && devBit(Feature.heartState)) {
            val shown = row.id to s.heart
            if (heartShown.put(out, shown) != shown) opts.log("state heart track=${java.lang.Long.toUnsignedString(row.id)} ${s.heart?.let { Enums.Heart.names[it] } ?: "-"}")
        }
        s.encode()
    }

    private fun battery() = opts.battery.at(now() - started)

    private fun batteryLow() = battery() < (if (opts.minor >= BATTERY_MINOR) UPDATE_BATTERY_MIN else UPDATE_BATTERY_MIN_OLD) && !opts.battery.charging

    private fun batteryWhy() = if (opts.minor >= BATTERY_MINOR) BATTERY_LOW else BATTERY_LOW_OLD

    fun tick(out: Out) = synchronized(lock) {
        follow()
        if (queue.isEmpty()) sleepEnd = false
        rxEdge()
        btEdge()
        cardEdge()
        cardWrite()
        cardPush(out)
        scrobPoll()
        scrobTry()
        encoded()
        if (output != outputSent) {
            outputSent = output
            opts.log("output ${Enums.Output.names[output]}")
            send(out, Msg.STATE, state(out = out))
        }
        if (faults.scrobExpire && scrobHeld() != null) scrobWipe("not confirmed in 30 days")
        if (svcBoth(linked[out] ?: 0L)) svc.retry(out)
        if (svcAccountPeer(out)) svc.push(out, cardGate == Enums.Card.ready)
        snapAt?.let { at ->
            if (now() >= at) {
                snapAt = null
                lib.rev++
                lib.snapRev++
                opts.log("snap late rev=${lib.rev} snapRev=${lib.snapRev}")
                send(out, Msg.STATE, state(out = out))
            }
        }
        if (scanLeft > 0) scanLeft--
        scanNext?.let { next ->
            if (!reading()) {
                scanNext = null
                replace(next, requeue = queue.any { it !in next.byId })
                scanUntil = now()
                scanLeft = 0
                artPend(now())
                opts.log("scan done rev=${lib.rev} snapRev=${lib.snapRev}")
                send(out, Msg.STATE, state(out = out))
            }
        }
        heartsAt?.let { at ->
            if (now() >= at) {
                heartsAt = null
                lib.settleHearts()
                opts.log("hearts settled rev=${lib.rev}")
                send(out, Msg.STATE, state(out = out))
            }
        }
        artRebuildAt?.let { at ->
            if (now() >= at) {
                artRebuildAt = null
                artIds.clear()
                artPend(now())
                artMoved("art rebuild", out)
            }
        }
        artUntil?.let { at ->
            if (now() >= at && !reading()) {
                artUntil = null
                artMoved("art ids published", out)
            }
        }
        delRescanAt?.let { at ->
            if (now() >= at) {
                delRescanAt = null
                val gone = delGone
                delGone = emptySet()
                delGuard = delGuard - gone
                replace(lib.without(gone), requeue = false)
                opts.log("lib delete rescan rev=${lib.rev} snapRev=${lib.snapRev}")
                send(out, Msg.STATE, state(out = out))
            }
        }
        cardFindAt?.let { at ->
            if (now() >= at) {
                cardFindAt = null
                cardLog.verify()
                opts.log("cardlog find done on card ${cardLog.key}")
                send(out, Msg.STATE, state(out = out))
            }
        }
        if (!copying() && copyWait.remove(out)) send(out, Msg.STATE, state(out = out))
        schemaCheck(out)
        val t = lib.byId[queue.getOrNull(slot)]
        if (stream.tick(lastStateAt)) {
            send(out, Msg.STATE, state(out = out))
        } else if (sleepLeftS > 0 && sleepLeft() == 0L) {
            sleepLeftS = 0
            mark()
            playing = false
            opts.log("sleep expired")
            send(out, Msg.STATE, state(out = out))
        } else if (playing && t != null && position() >= t.durationMs) {
            ended()
            send(out, Msg.STATE, state(out = out))
        } else if (late && now() - flagAt >= (faults.lyricsLate ?: 0)) {
            send(out, Msg.STATE, state(out = out))
        } else if (playing && now() - lastStateAt >= Proto.stateIntervalMs) {
            send(out, Msg.STATE, state(out = out))
        } else if (battery() != lastBattery) {
            send(out, Msg.STATE, state(out = out))
        } else if (scanDue(out)) {
            send(out, Msg.STATE, state(out = out))
        } else if (scrobShown[out]?.let { it != scrobNow() } == true) {
            send(out, Msg.STATE, state(out = out))
        } else if (artShown[out]?.let { it != artRev } == true) {
            send(out, Msg.STATE, state(out = out))
        }
        follow()
    }

    private fun reading() = now() < scanUntil || scanLeft > 0

    private fun scanning() = reading() || artUntil != null

    private fun scanFound(any: Boolean): Long? {
        if (!scanning() || (!any && lib.tracks.isNotEmpty())) return null
        val next = scanNext ?: lib
        if (!reading()) return next.tracks.size.toLong()
        val ticks = faults.scanTicks
        if (ticks != null) return next.tracks.size.toLong() * (ticks - scanLeft) / ticks
        return next.tracks.size * (now() - scanFrom) / (scanUntil - scanFrom)
    }

    private fun scanDue(out: Out): Boolean {
        val any = both(out, Feature.nowState)
        if (!any && !both(out, Feature.libSections)) return false
        val found = scanFound(any)
        return (found == null) != (scanSent == null) || (found != scanSent && now() - scanSentAt >= Proto.pushGateMs)
    }

    fun linked(out: Out, features: Long, app: String? = null) = synchronized(lock) {
        if (faults.cardRun?.start == CardRun.Start.Hello) cardStart(now())
        linked[out] = features
        helloAt[out] = now()
        if (++connects == 2 && faults.newlog) {
            playLog.renew(playLog.id + 1)
            opts.log("playlog new log ${java.lang.Long.toHexString(playLog.id)}")
        }
        if (faults.cardExpose) cardLog.expose()
        val peer = app.orEmpty()
        peerApp[out] = peer
        if (opts.bind && firstPeer == null) {
            firstPeer = peer
            if (bonds) bindPendingUntil = now() + faults.bindPendingMs
            scrobSet?.takeIf { it.phone == null }?.phone = peer
        }
        if (peer == firstPeer) firstSessions++
        if (peer != firstPeer || (faults.bindLate && firstSessions < 2)) return@synchronized
        bound = true
        val card = (features ushr Feature.cardLog) and 1L == 1L
        comp = if (!Groups.allowed(Msg.PLAYLOG_GET, features)) 3 else if (card) 2 else 1
        if (!devBit(Feature.cardLog)) return@synchronized
        bitPeers += out
        if (card) cardPeers += out
    }

    fun unlinked(out: Out) = synchronized(lock) {
        if (bindOut === out) {
            bindOut = null
            bindDecline()
            opts.log("bind ask closed, declined")
        }
        linked.remove(out)
        svc.forget(out)
        cardSent.remove(out)
        bitPeers.remove(out)
        cardPeers.remove(out)
        cardTop.remove(out)
        cardDone.remove(out)
        cardLostSent.remove(out)
        helloAt.remove(out)
        scrobShown.remove(out)
        artShown.remove(out)
        lyrShown.remove(out)
        heartShown.remove(out)
        queueLyrShown.remove(out)
        greeted.remove(out)
        byeOwed.remove(out)
        peerApp.remove(out)
        if (pushOut === out) pushOut = null
        if (updOut === out) updOut = null
        if (pkgOut === out) pkgOut = null
        copyWait.remove(out)
        exportsSeen.remove(out)
        exportsHeld.remove(out)
        apps.unlinked(out)
        if (cardRead.remove(out) && cardRead.isEmpty()) scrobLogs.values.filter { it.served > 0 }.forEach { it.until = now() + SCROB_LEASE_MS }
        scrobTry()
    }

    private fun follow() {
        if (chapter() && !stopped) lib.byId[queue[slot]]?.let { t -> spots[t.album to t.albumArtist] = bookOf(t).indexOfFirst { it.id == t.id } to position() }
        val now = now()
        if (playing && (opts.minor < AUDIBLE_MINOR || volume > 0)) played += now - playAt
        playAt = now
        val t = lib.byId[queue.getOrNull(slot)]
        val pt = lib.byId[playTrack]
        if (pt != null && !pt.book && !playLogged && pt.durationMs > CROSS_MIN_MS && played >= minOf(pt.durationMs / 2, CROSS_CAP_MS)) {
            playLogged = true
            when (route()) {
                "phone" -> {
                    val e = playLog.append(entry(pt))
                    opts.log("playlog append seq ${e.seq} ${pt.title}${if (e.liveSeen == true) " liveSeen" else ""}")
                }
                "card" -> {
                    val queued = cardPeers.isNotEmpty()
                    val e = cardLog.append(entry(pt), queued)
                    opts.log("cardlog append seq ${e.seq} ${pt.title} on card ${cardLog.key}${if (queued) " queued" else ""}")
                }
            }
        }
        if (t?.id != playTrack || playFresh) {
            playTrack = t?.id
            playFresh = false
            played = 0
            playLogged = false
            playStart = opts.wall() - position()
        }
        if (playing && t != null && history.firstOrNull() != t.id) played(t.id)
    }

    private fun played(id: Long) {
        history.remove(id)
        history.add(0, id)
        if (history.size > Tok.history_tableCap.toInt()) history.removeAt(history.lastIndex)
        qpRev++
    }

    private fun route(): String? = when {
        prefs["scrobble"] != "on" -> null
        !devBit(Feature.cardLog) -> "phone"
        linked.values.any { !Groups.allowed(Msg.PLAYLOG_GET, it) } -> "phone"
        comp == 1 || (comp == 0 && bound && prefs["companion"] == "on") -> "phone"
        else -> "card"
    }

    private fun entry(t: Track): PlayEntry {
        val local = playStart / 1000 + (zoneS ?: 0)
        val mbids = t.mbids.takeIf { m -> m.size == t.artists.size && m.all { it.isNotEmpty() } }.orEmpty()
        val old = linked.values.any { !Groups.allowed(Msg.PLAYLOG_GET, it) }
        return PlayEntry(
            0, local, played, t.durationMs, rowTrack(t), t.title, t.artist, t.artists, mbids, t.album.ifEmpty { null },
            t.albumArtist.takeIf { it != t.artist }, t.no, zoneS, if (old) true else null,
            service = t.service, serviceKey = t.serviceKey,
        )
    }

    private fun ended() {
        advance(1, auto = true)
        if (sleepEnd) {
            sleepEnd = false
            playing = false
            opts.log("end of track")
        }
    }

    private fun advance(d: Int, auto: Boolean) {
        if (queue.isEmpty()) return
        val t = lib.byId[queue.getOrNull(slot)]
        if (auto && t != null && bookEntry() && !sameBook(lib.byId[queue.getOrNull(slot + 1)], t)) spots[t.album to t.albumArtist] = 0 to 0L
        if (auto && repeat == Enums.Repeat.one) {
            positionMs = 0
        } else {
            val s = slot + d
            when {
                s in queue.indices -> slot = s
                repeat == Enums.Repeat.all -> slot = if (s < 0) queue.size - 1 else 0
                auto -> {
                    playing = false
                    stopped = true
                }
                d > 0 -> return
            }
            positionMs = 0
        }
        positionAt = now()
        playFresh = true
    }

    private fun step(d: Int) {
        val plays = stopped && (slot + d in queue.indices || repeat == Enums.Repeat.all && queue.isNotEmpty())
        advance(d, auto = false)
        if (plays) playing = true
    }

    private fun structureRows(): List<Row> =
        rows.filter { r -> r.key !in faults.rowsOff && conditions[r.key]?.any { (k, v, eq) -> (prefs[k] == v) == eq } != false && (r.key != "streaming" || opts.services.isNotEmpty() && !appsOff) }
            .flatMap { structure(it) }

    private fun rich(rows: List<Row>): List<Row> {
        val page = led != null && rows.any { it.key == "led" }
        val held = opts.minor >= HOLD_MINOR && rows.any { it.key == HOLD }
        val base = rows.flatMap { r ->
            listOf(r.copy(sub = subs[r.key], page = faults.rowPage[r.key] ?: "led".takeIf { page && r.key == "led" } ?: HOLD.takeIf { held && r.key == HOLD })) + listOfNotNull(UPDATE_ROW.takeIf { pkgRows && r.key == "about" && it.key !in faults.rowsOff })
        }
        val lit = base + (if (page) ledRows else if (held) HOLD_ROWS else emptyList()).filter { it.key !in faults.rowsOff }
        return if (pkgRows && MINOR_UPDATES !in faults.rowsOff) lit + AUTO_UPDATE_ROW else lit
    }

    private fun richPeer(out: Out?) = out != null && livePeer(out) && both(out, Feature.rowPages)

    private fun pages(out: Out, rich: List<Row>): List<Row> =
        if (out.minor >= HOLD_MINOR) rich else rich.filter { it.pivot != HOLD }.map { if (it.page == HOLD) it.copy(page = null) else it }

    private fun shownRows(out: Out): List<Row> = structureRows().let { if (richPeer(out)) pages(out, rich(it)) else it }

    private fun legacy(rows: List<Row>): List<Row> = rows.map { r -> liveWord(r)?.let { r.copy(words = listOf(it)) } ?: r }

    private fun liveText(rows: List<Row>): String =
        rows.mapNotNull { r -> liveWord(r)?.replace('\r', ' ')?.replace('\n', ' ')?.takeIf { it.isNotEmpty() }?.let { "${r.key}=$it\n" } }.joinToString("")

    private fun forms(): Forms {
        val rows = structureRows()
        val f = Forms(rows, legacy(rows), liveText(rows), rich(rows))
        formsShown?.let { o ->
            if (f.rows != o.rows) schemaRev++
            if (f.legacy != o.legacy) legacyRev++
            if (f.live != o.live) liveRev++
        }
        formsShown = f
        return f
    }

    private fun livePeer(out: Out) = allowed(Msg.LIVE) && Groups.allowed(Msg.LIVE, linked[out] ?: 0L)

    private fun schemaCheck(out: Out) {
        val sent = schemaAt[out] ?: return
        pushForms(out, forms(), sent)
    }

    private fun pushForms(out: Out, f: Forms, sent: Sent?) {
        if (livePeer(out)) {
            if (sent?.live != liveRev) send(out, Msg.LIVE, Live(liveRev, f.live).encode())
            if (sent?.schema != schemaRev) if (richPeer(out)) pages(out, f.rich).let { r -> pushSchema(out, schemaRev, r, pivots + listOf("led", HOLD, FIRMWARE).filter { p -> r.any { it.pivot == p } }) } else pushSchema(out, schemaRev, f.rows, pivots)
        } else if (sent?.legacy != legacyRev) {
            pushSchema(out, legacyRev, f.legacy, pivots)
        }
        schemaAt[out] = Sent(schemaRev, legacyRev, liveRev)
    }

    private fun pushSchema(out: Out, rev: Long, shown: List<Row>, order: List<String>) {
        val fixed = Schema(rev, "system", 0, order.size, PageInfo(0, 0, false), emptyList()).encode().size + 8
        order.forEachIndexed { pi, pivot ->
            val prow = shown.filter { it.pivot == pivot }
            var at = 0
            do {
                val n = PageInfo.fill(prow.map { it.size }, at, fixed + pivot.length)
                val more = at + n < prow.size
                send(out, Msg.SCHEMA, Schema(rev, pivot, pi, order.size, PageInfo(at.toLong(), prow.size.toLong(), more), prow.subList(at, at + n)).encode())
                at += n
            } while (at < prow.size)
        }
    }

    private fun structure(r: Row): List<Row> = when (r.key) {
        "usbOutput" -> listOf(if (opts.headset || prefs["usbOutput"] == "bluetooth") r else r.copy(values = r.values.dropLast(1), words = r.words.dropLast(1)))
        "btCodec" -> if (btRole == Enums.BtRole.headphones) listOf(BT_AUDIO_ROW, BT_CODEC_HEADPHONES_ROW) else listOf(r)
        HOLD -> if (opts.minor < FEATURES_MINOR) listOf(r) else holdOn(prefs).let { on -> listOf(r.copy(words = r.values.map { v -> holdWord(if (v == holdNear(on)) on else holdSet(v)) })) }
        else -> listOf(r)
    }

    fun streamingOff(): Boolean = prefs["streaming"] == "off" || appsOff

    private fun svcOff(text: String): String? = if (appsOff) APPS_OFF else text.takeIf { faults.svcOff || streamingOff() }

    private fun liveWord(r: Row): String? = if (r.words.isNotEmpty() || r.kind == Enums.RowKind.range) null else when (r.key) {
        "about" -> version()
        "rescan" -> if (scanning()) "SCANNING" else if (lib.tracks.size == 1) "1 SONG" else "${lib.tracks.size} SONGS"
        "dateTime" -> wallClock()
        "sampleRate" -> "AUTO"
        "eq" -> eqWord(playingUser())
        "eqEar" -> eqWord(playingEar())
        "scale" -> "1.5"
        else -> null
    }

    private fun wallClock(): String {
        val ms = wallAt + now()
        val zone = zoneS?.let { java.time.ZoneOffset.ofTotalSeconds(it) } ?: java.time.ZoneId.systemDefault()
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(java.time.Instant.ofEpochMilli(ms).atZone(zone))
    }

    private fun eqWord(slot: String): String = when (val k = eqUnits.getValue(slot).takeIf { it.on }?.key ?: "off") {
        "off" -> "OFF"
        "custom" -> "CUSTOM"
        else -> (eqNames.firstOrNull { it.key == k }?.name ?: k).uppercase()
    }

    private fun settingsText(out: Out): String {
        val shown = shownRows(out).mapNotNull { it.key }.toSet() + setOf("btCodec", "btCodecHeadphones")
        return prefs.entries.filter { it.key in shown }.joinToString("") { "${it.key}=${it.value}\n" } + (saverSeconds()?.let { "saverSeconds=$it\n" } ?: "")
    }

    private fun saverSeconds() = when (prefs["saverMode"]) {
        null -> null
        "off" -> "0"
        else -> Tok.settings_saverSteps.split(',').first { it.toInt() > 0 }
    }

    private fun pushRows(out: Out) {
        pushForms(out, forms(), null)
        pushSettings(out)
        pushEqAll(out)
    }

    private fun pushSettings(out: Out) = send(out, Msg.SETTINGS, Settings(settingsRev, settingsText(out)).encode())

    private fun shownUnit(slot: String): EqUnit = eqHeadset?.takeIf { slot == EqSlots.EAR_BLUETOOTH }?.let { headsetPicks[it] } ?: eqUnits.getValue(slot)

    private fun following(slot: String) = slot == EqSlots.EAR_BLUETOOTH && eqHeadset != null && eqHeadset !in headsetPicks

    private fun graphicList(): List<EqName> = listOf(EqName("off", "OFF"), EqName("flat", "FLAT")) +
        graphicPresets.map { EqName(it.key, it.value.name, true) } + EqName("custom", "CUSTOM")

    private fun gainsOf(u: EqUnit): List<Int>? = when (u.graphicKey) {
        "off" -> null
        "flat" -> List(GRAPHIC_BANDS) { 0 }
        "custom" -> u.gains
        else -> graphicPresets[u.graphicKey]?.gains
    }

    private fun graphic(g: List<Int>) = Graphic(-maxOf(0, g.maxOrNull() ?: 0), g.mapIndexed { i, v -> GraphicBand(GRAPHIC_FIRST_GRID + GRAPHIC_GRID_STEP * i, v) })

    private fun profileOf(u: EqUnit): Profile = when {
        u.key == "custom" -> u.custom
        u.key in autoCards -> AUTO_CARD_PROFILE
        else -> presets[u.key]?.profile ?: if (cards.any { it.key == u.key }) CARD_PROFILE else flat()
    }

    private fun originOf(u: EqUnit): String? =
        if (u.mode == Enums.EqMode.graphic) u.graphicOrigin?.takeIf { u.graphicKey == "custom" && it in graphicPresets } else u.origin?.takeIf { u.key == "custom" && it in presets }

    private fun actsOf(u: EqUnit): List<Int> {
        val graphic = u.mode == Enums.EqMode.graphic
        val key = if (graphic) u.graphicKey else u.key
        if (key == "custom") return listOfNotNull(Enums.EqPresetOp.save, Enums.EqPresetOp.update.takeIf { originOf(u) != null }, Enums.EqPresetOp.resetCustom.takeIf { !graphic })
        if (if (graphic) key !in graphicPresets else key !in presets) return emptyList()
        return listOfNotNull(Enums.EqPresetOp.remove, Enums.EqPresetOp.rename, Enums.EqPresetOp.exportPreset.takeIf { v135 })
    }

    private fun peakOf(slot: String, u: EqUnit, key: String, ints: Profile): Int? {
        if (u.mode == Enums.EqMode.graphic || !u.on || key == "off" || eqNames.none { it.key == key }) return null
        if (slot in faults.eqPeak) return faults.eqPeak[slot]
        return ints.preamp10 + maxOf(0, ints.bands.maxOfOrNull { it.gain10 } ?: 0)
    }

    private fun eqFaults() {
        listOf(
            Triple("eq-total", faults.eqTotal.isNotEmpty(), 33),
            Triple("eq-total-off", faults.eqTotalOff.isNotEmpty(), 33),
            Triple("eq-peak", faults.eqPeak.isNotEmpty(), 33),
            Triple("eq-origin", faults.eqOrigins.isNotEmpty(), 34),
            Triple("eq-graphic-origin", faults.eqGraphicOrigins.isNotEmpty(), 34),
            Triple("eq-export", faults.eqExportReadOnly || faults.eqExportNoCard || faults.eqExportLateMs != null, 35),
        ).filter { (_, given, minor) -> given && opts.minor < minor }.forEach { (name, _, minor) -> opts.log("fault $name unused below minor $minor") }
        if (!v134) return
        for ((slot, name) in faults.eqOrigins) {
            val to = EQ_DIR + name + ".txt"
            presets[to] = Preset(name, ORIGIN_PROFILE)
            val u = eqUnits.getValue(slot)
            u.custom = ORIGIN_PROFILE
            u.key = "custom"
            u.origin = to
        }
        for ((slot, name) in faults.eqGraphicOrigins) {
            val to = GRAPHIC_DIR + name + ".ini"
            graphicPresets[to] = GraphicPreset(name, ORIGIN_GAINS)
            val u = eqUnits.getValue(slot)
            u.gains = ORIGIN_GAINS
            u.graphicKey = "custom"
            u.graphicOrigin = to
        }
        eqNames = listEq()
    }

    private fun defaultText(): String {
        val u = eqUnits.getValue(EqSlots.EAR_BLUETOOTH)
        if (u.mode == Enums.EqMode.graphic) {
            val p = u.graphicKey
            if ('/' !in p) return if (p == "off") "off" else "graphic $p"
            return "graphic " + (graphicPresets[p]?.name ?: (EqSlots.presetName(p) + " (missing)"))
        }
        val k = u.key
        if (k == "off" || k == "custom") return k
        return eqNames.firstOrNull { it.key == k }?.name ?: (EqSlots.sourceName(k) + " (missing)")
    }

    private fun pushEqAll(out: Out) = slotKeys(out).forEach { pushEq(out, it) }

    private fun pushEq(out: Out, slot: String) {
        val slots = slotsFor(out)
        val stages = stagesFor(out)
        val u = shownUnit(slot)
        val follow = stages && following(slot)
        val off = !stages && !eqUnits.getValue(slot).on
        val headset = stages && slot == EqSlots.EAR_BLUETOOTH && eqHeadset != null
        val defaultItem = if (headset) listOf(EqName(EqSlots.DEFAULT, "DEFAULT (${defaultText()})".uppercase())) else emptyList()
        val names = defaultItem + eqNames
        val key = when {
            off -> "off"
            follow -> EqSlots.DEFAULT
            else -> u.key
        }
        val ints = (if (follow) u.custom else profileOf(u)).let { if (autoPreamps) it else it.copy(autoPreamp = false) }
        val graphics = devBit(Feature.eqGraphic)
        val gnames = if (graphics) defaultItem + graphicList() else emptyList()
        val gkey = when {
            !graphics -> null
            off -> "off"
            follow -> EqSlots.DEFAULT
            else -> u.graphicKey
        }
        val gains = when {
            !graphics || off -> null
            follow -> gainsOf(u) ?: List(GRAPHIC_BANDS) { 0 }
            else -> gainsOf(u)
        }?.let { graphic(it) }
        val origin = if (v134) originOf(u) else null
        val total10 = if (v133) faults.eqTotal[slot] else null
        val totalOff = if (v133) faults.eqTotalOff[slot] else null
        val peak10 = if (v133) peakOf(slot, u, key, ints) else null
        val act = if (v134) actsOf(u) else emptyList()
        opts.log("eq push $slot total10=${total10 ?: "none"} totalOff=${totalOff ?: "none"} peak10=${peak10 ?: "none"} origin=${origin ?: "none"} act=${act.joinToString(",") { Enums.EqPresetOp.names[it] ?: "$it" }.ifEmpty { "none" }}")
        fun page(at: Int, n: Int, more: Boolean, gat: Int? = null, gn: Int = 0) = Eq(
            if (slots) null else EqSlots.output(slot), key, if (gat == null) names.subList(at, at + n) else emptyList(), ints,
            PageInfo(if (gat == null) at.toLong() else names.size.toLong(), names.size.toLong(), more),
            slot = if (slots) slot else null,
            mode = if (graphics) u.mode else null,
            graphicKey = gkey,
            graphicNames = gat?.let { gnames.subList(it, it + gn) } ?: emptyList(),
            gains = gains,
            graphicOffset = gat?.toLong(),
            graphicTotal = gat?.let { gnames.size.toLong() },
            on = if (stages) u.on else null,
            target = if (stages) eqTargets.getValue(slot) else null,
            headset = if (headset) eqHeadset else null,
            origin = origin,
            total10 = total10,
            totalOff = totalOff,
            peak10 = peak10,
            act = act,
        )
        val fixed = page(0, 0, false).encode().size + 8
        var at = 0
        do {
            val n = PageInfo.fill(names.map { it.size }, at, fixed)
            send(out, Msg.EQ, page(at, n, at + n < names.size || graphics).encode())
            at += n
        } while (at < names.size)
        if (!graphics) return
        val gfixed = page(0, 0, false, 0).encode().size + 8
        at = 0
        do {
            val n = PageInfo.fill(gnames.map { it.size }, at, gfixed)
            send(out, Msg.EQ, page(0, 0, at + n < gnames.size, at, n).encode())
            at += n
        } while (at < gnames.size)
    }

    fun eqHeadset(name: String?, out: Out?) = synchronized(lock) {
        if (name == eqHeadset) return@synchronized
        eqHeadset = name
        eqTargets[EqSlots.EAR_BLUETOOTH] = eqTargets.getValue(EqSlots.EAR_BLUETOOTH) + 1
        opts.log("eq headset ${name ?: "none"} target ${eqTargets[EqSlots.EAR_BLUETOOTH]}")
        if (out != null && stagesFor(out)) pushEq(out, EqSlots.EAR_BLUETOOTH)
    }

    private fun eqSlotOf(b: Node, out: Out, outputTag: Int, slotTag: Int, targetTag: Int): Pair<String?, Answer?> {
        val slot = b.str(slotTag)
        val o = b.int(outputTag)
        if (!slotsFor(out)) {
            if (slot != null) return null to Answer.Fail(Err.badValue, "bad value")
            val s = EqSlots.ofOutput(o) ?: return null to Answer.Fail(Err.badValue, "bad value")
            return s to null
        }
        if (o != null || slot == null || slot !in slotKeys(out)) return null to Answer.Fail(Err.badValue, "bad value")
        val t = if (stagesFor(out)) b.long(targetTag) else null
        if (t != null && t != eqTargets[slot]) return null to Answer.Fail(Err.staleRev, "stale rev")
        return slot to null
    }

    private fun editUnit(slot: String): EqUnit {
        val h = eqHeadset?.takeIf { slot == EqSlots.EAR_BLUETOOTH } ?: return eqUnits.getValue(slot)
        return headsetPicks.getOrPut(h) { eqUnits.getValue(slot).copy() }
    }

    fun request(type: Int, body: Node, out: Out): Answer = synchronized(lock) {
        follow()
        if (type == Msg.QUEUE_OP && body.int(Tags.QueueOp.cmd) == Enums.QueueCmd.page && faults.cardRun?.start == CardRun.Start.Queue && cardArmed) cardStart(now())
        if ((faults.cardRun?.start as? CardRun.Start.Request)?.type == type && cardArmed) cardStart(now())
        if ((type == Msg.IMG_END || type == Msg.UPD_END || type == Msg.PKG_END) && faults.cardRun?.start == CardRun.Start.End && cardArmed) {
            when (type) {
                Msg.IMG_END -> push = null
                Msg.UPD_END -> if (!inside) upd = null
                else -> pkg = null
            }
            cardStart(now())
        }
        rxEdge()
        cardEdge()
        gate(type, body, out)?.let { return@synchronized it }
        booksRefusal(type, body, out)?.let { return@synchronized it }
        if (type != Msg.LIB_DELETE) cardRefusal(type, body)?.let {
            opts.log("card refused ${Msg.info[type]?.name ?: "0x%02x".format(type)}")
            if (it.code == Err.noCard) forceCard()
            cardPush(out)
            return@synchronized it
        }
        if (dropped(type)) return@synchronized Answer.Ok()
        when (type) {
            Msg.TRANSPORT -> transport(body)
            Msg.VOLUME -> volume(body)
            Msg.SET -> set(body, out)
            Msg.DRAFT -> draft(body, out)
            Msg.EQ_SET -> faults.eqSetLateMs?.let { ms -> Answer.Later(ms) { eqSet(body, out) } } ?: eqSet(body, out)
            Msg.EQ_PRESET -> presetLogged(body, eqPreset(body, out))
            Msg.PLAY -> play(body, out)
            Msg.QUEUE_OP -> queueOp(body, out)
            Msg.LIB_GET -> libGet(body, out)
            Msg.ACTION -> action(body, out)
            Msg.IMG_BEGIN -> artState(imgBegin(body, out).also { duringStream() }, out)
            Msg.IMG_END -> artState(imgEnd(body).also { duringStream() }, out)
            Msg.IMG_LIST -> imgList(body, out)
            Msg.IMG_DEL -> artState(imgDel(body), out)
            Msg.IMG_TAG -> artState(imgTag(body), out)
            Msg.ART_GET -> artGet(body, out)
            Msg.LRC_PUT -> lrcPut(body, out)
            Msg.LRC_DOC -> lrcDoc(body, out)
            Msg.LRC_DEL -> lrcDel(body)
            Msg.LYR_GET -> lyrGet(body, out)
            Msg.LYR_OFFSET -> lyrOffset(body)
            Msg.FETCH_SKIP -> fetchSkip(body, out)
            Msg.UPD_BEGIN -> updBegin(body, out)
            Msg.UPD_END -> updEnd(body)
            Msg.PKG_BEGIN -> pkgBegin(body, out)
            Msg.PKG_END -> pkgEnd(body).let { a ->
                faults.pkgEndLateMs?.let { ms ->
                    val until = clock() + ms + GO_CHECK_MS
                    goHeld = until
                    opts.log("pkg end late $ms ms")
                    Answer.Later(ms) {
                        if (goHeld == until) goHeld = Long.MIN_VALUE
                        a
                    }
                } ?: a
            }
            Msg.APP_BEGIN -> apps.begin(body, out)
            Msg.APP_END -> apps.end(body, out)
            Msg.PLAYLOG_GET -> if (body.bool(Tags.PlaylogGet.card) == true && devBit(Feature.cardLog)) cardRoute(out) { cardLogGet(body, out) } else playLogGet(body)
            Msg.PLAYLOG_ACK -> if (body.bool(Tags.PlaylogAck.card) == true && devBit(Feature.cardLog)) cardRoute(out) { cardLogAck(body, out) } else playLogAck(body)
            Msg.RECEIVER_MODE -> receiverMode(body, out)
            Msg.SVC_KEYS -> svcKeys(body)
            Msg.SVC_LOGIN_START -> svcGate(body, out, Tags.SvcLoginStart.service) ?: svc.start(body, out, cardOk(), svcOff("off")) { o -> state(out = o) }
            Msg.SVC_LOGOUT -> svcGate(body, out, Tags.SvcLogout.service) ?: svc.logout(body, out, cardOk(), svcOff("off"))
            Msg.LIB_DELETE -> libDelete(body, out)
            Msg.BIND_ASK -> bindAsk(out)
            Msg.SCROB_AUTH -> scrobAuth(body, out)
            Msg.QP_GET -> qpGet(body, out)
            Msg.QP_PIN -> qpPin(body)
            Msg.PL_EDIT -> plEdit(body, out)
            Msg.TRACK_INFO -> trackInfo(body)
            else -> Answer.Fail(Err.unknown, "unknown")
        }.also { follow() }
    }

    private fun receiverMode(b: Node, out: Out): Answer {
        val on = b.bool(Tags.ReceiverMode.on) ?: return Answer.Fail(Err.badValue, "bad value")
        faults.rx?.let { (code, text) -> return rxFail(on, code, text) }
        if (!on) return rxOk(false, if (stream.receiver) rxEnd() else "")
        if (faults.usbDac) return rxFail(true, Err.refused, USB_DAC_TEXT)
        if (stream.receiver) {
            rxPause()
            return rxOk(true)
        }
        if (btRole == Enums.BtRole.headphones && opts.headset) return rxFail(true, Err.refused, "connected")
        val ms = minOf(faults.rxMs, RX_LIMIT_MS)
        return Answer.Later(ms, now() + ms) {
            when {
                out !in linked -> {
                    opts.log("receiver mode on dropped, session gone")
                    Answer.Fail(Err.cancelled, "cancelled")
                }
                faults.rxMs > RX_LIMIT_MS -> rxFail(true, Err.busy, "timeout")
                else -> {
                    rxEnter()
                    rxOk(true)
                }
            }
        }
    }

    private fun rxOk(on: Boolean, more: String = ""): Answer {
        opts.log("receiver mode ${if (on) "on" else "off"} -> ok$more")
        return changed()
    }

    private fun rxFail(on: Boolean, code: Int, text: String): Answer {
        opts.log("receiver mode ${if (on) "on" else "off"} -> $code $text")
        return Answer.Fail(code, text)
    }

    private fun rxPause() {
        if (!playing) return
        mark()
        playing = false
    }

    private fun rxEnter() {
        rxPause()
        if (btRole == Enums.BtRole.headphones) {
            btRole = Enums.BtRole.receiver
            rxRole = true
        }
        stream.receive(true)
        rxLeaveAt = faults.rxLeaveMs?.let { now() + it }
    }

    private fun rxEnd(): String {
        stream.receive(false)
        rxLeaveAt = null
        if (!rxRole) return ""
        rxRole = false
        btRole = Enums.BtRole.headphones
        return ", role back"
    }

    private fun rxEdge() {
        if (rxLeaveAt?.let { now() >= it } == true || !stream.receiver && (rxRole || rxLeaveAt != null)) opts.log("receiver mode ended${rxEnd()}")
    }

    private fun svcKeys(b: Node): Answer {
        val k = SvcKeys.from(b)
        val svc = opts.services.firstOrNull { it.id == k.service }
        opts.log("svc keys ${k.service} names=${k.keys.map { it.name }} bytes=${k.encode().size}")
        svcOff("streaming is off")?.let { return Answer.Fail(Err.off, it) }
        if (svc == null) return Answer.Fail(Err.notFound, "not installed")
        if (k.keys.isEmpty() || k.keys.any { it.name.isNullOrEmpty() || it.value.isNullOrEmpty() || it.name !in svc.secrets }) return Answer.Fail(Err.badValue, "bad key")
        return this.svc.keys(k.service) ?: Answer.Ok()
    }

    private fun svcGate(b: Node, out: Out, tag: Int): Answer.Fail? {
        val id = b.str(tag)
        if (id.isNullOrEmpty() || !id.all { it in 'a'..'z' || it in '0'..'9' }) return Answer.Fail(Err.badValue, "bad value")
        if (!svcAccountApp(out)) return Answer.Fail(Err.unknown, "unknown")
        return null
    }

    private fun svcAccountApp(out: Out?) = svcBoth(out?.let { linked[it] } ?: 0L) && appBit(out, Feature.svcAccount)

    private fun svcAccountPeer(out: Out) = devBit(Feature.svcAccount) && svcAccountApp(out)

    private fun cardOk(): Boolean {
        cardEdge()
        return cardGate == Enums.Card.ready
    }

    fun resolve(a: Answer.Later): Answer = synchronized(lock) { a.then() }

    fun due(a: Answer.Later): Boolean = synchronized(lock) { a.at == null || now() >= a.at }

    fun svcSet(out: Out?, a: SvcAcct) = synchronized(lock) {
        svc.set(a)
        if (out != null && svcAccountPeer(out)) svc.push(out, cardOk())
    }

    fun svcSeen(l: SvcLogin) = synchronized(lock) { svc.seen(l) }

    fun svcAsk(out: Out, q: SvcPkce) = synchronized(lock) { svc.asked(q)?.let { svc.ask(out, it) } }

    fun svcEnded(e: SvcLoginEnd) = synchronized(lock) { e.service?.let { s -> e.seq?.let { svc.ended(s, it) } } }

    private fun playLogGet(b: Node): Answer {
        val after = b.long(Tags.PlaylogGet.after) ?: 0
        val r = playLog.page(after, b.long(Tags.PlaylogGet.count))
        opts.log("playlog get after $after: ${r.entries.size} entries to ${r.entries.lastOrNull()?.seq ?: after} of ${r.newest ?: 0}")
        return Answer.Ok(r.encode())
    }

    private fun playLogAck(b: Node): Answer {
        val upTo = b.long(Tags.PlaylogAck.upTo)
        val code = playLog.ack(b.long(Tags.PlaylogAck.log), upTo)
        opts.log("playlog ack up to $upTo, ${code?.let { Err.names[it] } ?: "ok"}")
        return if (code == null) Answer.Ok(state = true) else Answer.Fail(code, Err.names.getValue(code))
    }

    private fun cardLogGet(b: Node, out: Out): Answer {
        if (!cardOk()) {
            opts.log("cardlog get, no card")
            return noCard()
        }
        cardRead += out
        val after = b.long(Tags.PlaylogGet.after) ?: 0
        val log = cardLog.sub(cardLog.key)
        val r = cardLog.page(after, b.long(Tags.PlaylogGet.count), scrobBit(out)) { sentTo(log, it) }
        if (cardFindAt == null && cardLog.stops()) faults.cardVerifyMs?.let { cardFindAt = now() + it }
        val top = cardTop.getOrPut(out) { HashMap() }
        top[log] = maxOf(top[log] ?: 0L, r.newest ?: 0L)
        r.done.maxOfOrNull { it.seq ?: 0L }?.let { d -> cardDone.getOrPut(out) { HashMap() }.let { m -> m[log] = maxOf(m[log] ?: 0L, d) } }
        if (r.doneLost == true) cardLostSent.getOrPut(out) { HashSet() } += log
        val last = r.entries.lastOrNull()?.seq
        if (last != null && devBit(Feature.scrobWifi)) scrobLogs.getOrPut(log) { ScrobLog() }.let {
            it.served = maxOf(it.served, last)
            it.until = now() + SCROB_LEASE_MS
        }
        opts.log("cardlog get after $after on card ${cardLog.key}: ${r.entries.size} entries to ${last ?: after} of ${r.newest}, held ${r.held ?: 0}, ${r.done.size} done")
        return Answer.Ok(r.encode())
    }

    private fun cardLogAck(b: Node, out: Out): Answer {
        val id = b.long(Tags.PlaylogAck.log)
        val upTo = b.long(Tags.PlaylogAck.upTo)
        val done = b.long(Tags.PlaylogAck.doneUpTo).takeIf { scrobBit(out) }
        val card = id?.let { cardLog.keyOf(it) }
        val code = when {
            id == null || (upTo == null && done == null) -> Err.badValue
            card == null -> Err.staleRev
            upTo != null && upTo > (cardTop[out]?.get(id) ?: 0L) -> Err.badValue
            done != null && done > (cardDone[out]?.get(id) ?: 0L) -> Err.badValue
            else -> null
        }
        if (code == null && done != null) cardLog.doneAck(card!!, done, cardLostSent[out]?.remove(id!!) == true)
        if (code == null && upTo != null) {
            scrobLogs[id!!]?.takeIf { it.served > 0 && upTo >= it.served }?.let {
                it.served = 0
                it.until = 0
            }
            cardLog.ack(card!!, upTo)
        }
        opts.log("cardlog ack up to $upTo${done?.let { ", done $it" }.orEmpty()}, ${code?.let { Err.names[it] } ?: "ok"}")
        return if (code == null) Answer.Ok(state = true) else Answer.Fail(code, Err.names.getValue(code))
    }

    private fun cardPeer(out: Out) = out in cardPeers && peerApp[out] == firstPeer

    private fun cardRoute(out: Out, served: () -> Answer) = if (cardPeer(out)) served() else Answer.Fail(Err.refused, "refused")

    private fun scrobBit(out: Out?) = both(out, Feature.scrobWifi)

    private fun scrobHeld() = scrobSet?.takeIf { now() >= scrobLoadAt }

    private fun refusedNow(s: Int) = scrobHeld() != null && svcOn(faults.scrobRefused, s)

    private fun parkedNow(s: Int) = scrobHeld() != null && svcOn(faults.scrobPark, s)

    private fun scrobParked() = (0 until SCROB_SERVICES).fold(0) { b, s -> if (parkedNow(s)) b or (1 shl s) else b }

    private fun scrobNow() = (scrobHeld()?.rev ?: 0L) to (0 until SCROB_SERVICES).fold(0) { b, s -> if (refusedNow(s)) b or (1 shl s) else b }

    private fun svcOn(bits: Int, s: Int) = (bits shr s) and 1 == 1

    private fun scrobUsable(): Boolean {
        val set = scrobHeld() ?: return false
        return set.enabled != 0 && (0 until SCROB_SERVICES).all { s -> !svcOn(set.enabled, s) || (svcOn(set.logins, s) && !refusedNow(s) && !parkedNow(s)) }
    }

    private fun scrobDefer() = cardPeers.any { it in cardRead || now() - helloAt.getValue(it) < SCROB_GRACE_MS }

    private fun scrobFree() = scrobUsable() && !scrobDefer() && cardOk()

    private fun sentTo(log: Long, seq: Long) = scrobLogs[log]?.let { l -> (0 until SCROB_SERVICES).fold(0) { b, s -> if (l.sent[s] >= seq) b or (1 shl s) else b } } ?: 0

    private fun scrobAuth(b: Node, out: Out): Answer {
        scrobPoll()
        val bad = Answer.Fail(Err.badValue, "bad value")
        if (!scrobBit(out) || !bindPeer(out) || (bonds && !bonded(out))) return Answer.Fail(Err.refused, "refused")
        if (!bonds) bindCheck(b.bytes(Tags.ScrobAuthMsg.bindToken))?.let { return it }
        val rev = b.long(Tags.ScrobAuthMsg.rev)
        val enabled = b.int(Tags.ScrobAuthMsg.enabled)
        val auth = b.nodes(Tags.ScrobAuthMsg.auth).map { ScrobAuth.from(it) }
        val confirm = enabled == null && auth.isEmpty()
        if (rev == null || (!confirm && enabled == null)) return bad
        if (scrobWait) return Answer.Fail(Err.busy, "busy")
        if (now() < scrobLoadAt || scrobLandAt != null || faults.scrobBusy) return Answer.Fail(Err.busy, "busy")
        val held = scrobSet
        val nowS = opts.wall() / 1000
        if (confirm) {
            if (held == null || held.rev != rev) return Answer.Fail(Err.staleRev, "stale rev")
            held.confirmedS = nowS
            return if (nowS - scrobDiskS < SCROB_CONFIRM_WRITE_S) Answer.Ok() else scrobStore(held)
        }
        if (rev == 0L) return bad
        if (enabled == 0) {
            if (auth.isNotEmpty()) return bad
            if (held != null) scrobWipe("cleared by the phone app")
            return Answer.Ok()
        }
        if (enabled!! and 3.inv() != 0) return bad
        var logins = 0
        for (a in auth) {
            val s = when (a.service) {
                Enums.ScrobService.lastfm -> 0
                Enums.ScrobService.listenbrainz -> 1
                else -> return bad
            }
            if (svcOn(logins, s) || !svcOn(enabled, s) || a.secret.isNullOrEmpty() || (s == 0 && (a.apiKey.isNullOrEmpty() || a.apiSecret.isNullOrEmpty()))) return bad
            logins = logins or (1 shl s)
        }
        opts.log("scrob auth rev $rev enabled $enabled logins $logins, storing")
        return scrobStore(ScrobSet(rev, enabled, logins, firstPeer, nowS, auth.map { it.service to scrobSum(it) }))
    }

    private fun scrobStore(set: ScrobSet): Answer {
        scrobWait = true
        return Answer.Later(0, now()) {
            scrobWait = false
            val late = faults.scrobLateMs
            if (late != null) {
                scrobPending = set
                scrobLandAt = now() + late
                Answer.Fail(Err.busy, "busy")
            } else {
                scrobLand(set)
                Answer.Ok()
            }
        }
    }

    private fun scrobLand(set: ScrobSet) {
        scrobSet = set
        scrobDiskS = set.confirmedS
    }

    private fun scrobPoll() {
        val at = scrobLandAt ?: return
        if (now() < at) return
        scrobLandAt = null
        scrobPending?.let { scrobLand(it) }
        scrobPending = null
        opts.log("scrob auth landed late, rev ${scrobSet?.rev}")
    }

    private fun scrobWipe(why: String) {
        scrobSet = null
        scrobDiskS = 0
        cardLog.doneWipe()
        opts.log("scrob login wiped, $why")
    }

    private fun listen(e: PlayEntry, nowS: Long): Listen? {
        val pass = Listen(e.seq, null)
        val local = e.startLocalS
        if (e.liveSeen == true || local == null) return pass
        val artist = (e.artist?.takeIf { it.isNotEmpty() } ?: e.artists.joinToString(", ")).trim()
        val title = e.title.orEmpty().trim()
        if (artist.isEmpty() || title.isEmpty()) return pass
        val startS = local - (e.zoneS ?: zoneS ?: return null)
        if (startS - nowS > SCROB_HOLD_S) return pass
        if (startS - nowS > SCROB_FUTURE_S) return null
        return Listen(e.seq, ScrobDone(e.seq, startS, artist, title, null))
    }

    private fun need(s: Int, startS: Long, nowS: Long) = if (s == 0) nowS - startS <= SCROB_LASTFM_AGE_S else startS >= SCROB_LISTEN_MIN_S

    private fun scrobTry() {
        val open = scrobWin
        if (open != null) {
            if (scrobFree() && open.key == cardLog.key) scrobRun(open) else scrobClose("closed")
            return
        }
        if (!scrobArmed || !scrobFree()) return
        val key = cardLog.key
        val log = cardLog.sub(key)
        val l = scrobLogs[log]
        val nowS = opts.wall() / 1000
        val win = ArrayList<Listen>()
        for (e in cardLog.front()) {
            if (win.size >= SCROB_BATCH) break
            if (l != null && !faults.scrobLeaseOver && l.served > 0 && e.seq <= l.served && now() < l.until) break
            win += listen(e, nowS) ?: break
        }
        if (win.isEmpty()) return
        val w = ScrobWin(key, log, win)
        scrobWin = w
        scrobArmed = false
        cardLog.hold(key, win.first().seq)
        opts.log("scrob window ${win.size} plays, ${win.first().seq} to ${win.last().seq}")
        if (win.all { it.send == null }) scrobRun(w)
    }

    private fun scrobClose(why: String) {
        scrobWin = null
        cardLog.hold(null, 0)
        opts.log("scrob window $why")
    }

    private fun scrobRun(w: ScrobWin) {
        val set = scrobHeld() ?: return scrobClose("closed")
        val l = scrobLogs.getOrPut(w.log) { ScrobLog() }
        val nowS = opts.wall() / 1000
        val last = w.entries.last().seq
        for (s in 0 until SCROB_SERVICES) {
            if (!svcOn(set.enabled, s) || l.sent[s] >= last) continue
            val sends = w.entries.filter { e -> e.seq > l.sent[s] && e.send?.let { need(s, it.startS!!, nowS) } == true }
            val cut = scrobCut?.takeIf { it.first == s && it.second < sends.size }
            val posted = if (cut != null) sends.take(cut.second) else sends
            posted.forEach { e -> l.bits[e.seq] = (l.bits[e.seq] ?: 0) or (1 shl s) }
            if (cut != null) {
                scrobCut = null
                posted.lastOrNull()?.let { l.sent[s] = it.seq }
                return scrobClose("cut, ${Faults.SCROB_SVC_NAMES[s]} answered retry")
            }
            l.sent[s] = last
        }
        val items = w.entries.mapNotNull { e -> e.send?.let { d -> l.bits[e.seq]?.let { d.copy(sentTo = it) } } }
        cardLog.doneAdd(w.key, items)
        cardLog.ack(w.key, last)
        l.bits.keys.removeAll { it <= last }
        scrobClose("acked up to $last, ${items.size} done items")
    }

    private fun viewServed(view: Int) = when (view) {
        Enums.View.genres -> genres
        in SEARCH -> devBit(Feature.search)
        Enums.View.through, Enums.View.disliked -> false
        else -> true
    }

    private fun viewFail(view: Int, out: Out): Answer.Fail? =
        if (!viewServed(view) || (view == Enums.View.artistSongs && !both(out, Feature.artistSongs))) Answer.Fail(Err.badValue, "bad view")
        else if (view == Enums.View.playlists && listsOff) Answer.Fail(Err.off, LISTS_OFF) else null

    private fun openFail(view: Int, parent: String): Answer.Fail? = when {
        view == Enums.View.artistSongs && parent.isEmpty() -> Answer.Fail(Err.badValue, "bad value")
        view == Enums.View.disliked && parent.isNotEmpty() -> Answer.Fail(Err.badValue, "badValue")
        view !in SEARCH -> null
        parent.toByteArray(Charsets.UTF_8).size > Proto.searchMaxBytes -> Answer.Fail(Err.badValue, "bad value")
        parent in searched -> null
        else -> {
            if (searched.size >= SEARCH_KEPT) searched.remove(searched.first())
            searched += parent
            Answer.Fail(Err.busy, "busy")
        }
    }

    private fun writable(source: String?) = source != null && source.endsWith(".m3u8", ignoreCase = true) && Library.listFold(source) != Library.listFold(FAVORITES)

    private val genres: Boolean get() = (faults.features ushr Groups.bit("genres")!!) and 1L == 1L

    private val queueAdd: Boolean get() = (faults.features ushr Groups.bit("queueAdd")!!) and 1L == 1L

    private fun changed() = Answer.Ok(state = true)

    private fun revCode(b: Node, libTag: Int, snapTag: Int, list: Boolean, need: Boolean): Int? {
        val snap = if (v13) b.long(snapTag) else null
        val rev = b.long(libTag)
        if (snap != null && list && rev == null) return Err.badValue
        if (snap != null && !list) return if (snap == lib.snapRev) null else Err.staleRev
        if (rev == null) return if (need) Err.staleRev else null
        return if (rev == lib.rev) null else Err.staleRev
    }

    private fun revFail(code: Int) = Answer.Fail(code, if (code == Err.staleRev) "stale rev" else "bad rev")

    private fun transport(b: Node): Answer {
        stream.transport(b)?.let { return it }
        if (b.int(Tags.Transport.cmd) in DAC_TRANSPORT) dacRefuse()?.let { return it }
        mark()
        when (b.int(Tags.Transport.cmd)) {
            Enums.TransportCmd.toggle -> playing = !playing
            Enums.TransportCmd.play -> playing = true
            Enums.TransportCmd.pause -> playing = false
            Enums.TransportCmd.next -> step(1)
            Enums.TransportCmd.prev -> if (!stopped && position() >= PREV_RESTART_MS) positionMs = 0 else step(-1)
            Enums.TransportCmd.seek -> {
                val ms = b.long(Tags.Transport.seekMs) ?: return Answer.Fail(Err.badValue, "no seekMs")
                val t = lib.byId[queue.getOrNull(slot)] ?: return Answer.Fail(Err.busy, "nothing playing")
                if (ms > t.durationMs) return Answer.Fail(Err.badValue, "seek past end")
                if (!stopped) positionMs = ms
            }
            Enums.TransportCmd.shuffle -> {
                if (bookEntry()) return Answer.Fail(Err.refused, "refused")
                val on = b.bool(Tags.Transport.on) ?: return Answer.Fail(Err.badValue, "no on")
                if (on != shuffle) reorder(on)
            }
            Enums.TransportCmd.repeat -> {
                if (bookEntry()) return Answer.Fail(Err.refused, "refused")
                repeat = b.int(Tags.Transport.repeat) ?: return Answer.Fail(Err.badValue, "no repeat")
            }
            Enums.TransportCmd.skip -> {
                val ms = b.int(Tags.Transport.skipMs)?.takeIf { it in -SKIP_MAX_MS..SKIP_MAX_MS } ?: return Answer.Fail(Err.badValue, "bad value")
                if (!chapter() || !skip(ms)) return Answer.Fail(Err.refused, "refused")
            }
            Enums.TransportCmd.speed -> {
                val pct = b.int(Tags.Transport.speedPct)?.takeIf { it in BOOK_SPEEDS } ?: return Answer.Fail(Err.badValue, "bad value")
                if (!chapter() || faults.noStretch) return Answer.Fail(Err.refused, "refused")
                bookSpeed = pct
            }
            else -> return Answer.Fail(Err.badValue, "no cmd")
        }
        if (playing) stopped = false
        positionAt = now()
        if (playing && faults.cardRun?.start == CardRun.Start.Play && cardArmed) cardStart(now())
        return changed()
    }

    private fun order(size: Int, first: Int, random: kotlin.random.Random): MutableList<Int> =
        (listOf(first) + (0 until size).filter { it != first }.shuffled(random)).toMutableList()

    private fun reorder(on: Boolean) {
        shuffle = on
        queueRev++
        if (on) {
            if (queue.isEmpty()) {
                rowOf = mutableListOf()
                return
            }
            val o = order(queue.size, slot, kotlin.random.Random(SHUFFLE_SEED))
            arrange(o)
            rowOf = o
            slot = 0
            return
        }
        val o = rowOf ?: return
        rowOf = null
        if (queue.isEmpty()) return
        slot = o[slot]
        arrange(o.indices.sortedBy { o[it] })
    }

    private fun arrange(slots: List<Int>) {
        val from = slots.mapTo(ArrayList<String?>()) { queueOrigins[it] }
        queue = slots.mapTo(ArrayList()) { queue[it] }
        queueOrigins = from
    }

    private fun moveSlot(from: Int, to: Int) {
        queue.add(to, queue.removeAt(from))
        queueOrigins.add(to, queueOrigins.removeAt(from))
        rowOf?.let { it.add(to, it.removeAt(from)) }
        if (from == slot) slot = to else if (from < slot && to >= slot) slot-- else if (from > slot && to <= slot) slot++
    }

    private fun skip(ms: Int): Boolean {
        if (!bookEntry()) {
            val t = lib.byId.getValue(queue[slot])
            val at = positionMs + ms
            if (at >= t.durationMs && slot == queue.lastIndex && repeat != Enums.Repeat.all) return false
            if (at >= t.durationMs) step(1) else positionMs = at.coerceAtLeast(0)
            return true
        }
        var at = positionMs + ms
        val from = slot
        while (true) {
            val t = lib.byId.getValue(queue[slot])
            if (at < 0) {
                val prev = lib.byId[queue.getOrNull(slot - 1)]?.takeIf { sameBook(it, t) }
                if (prev == null) {
                    at = 0
                    break
                }
                slot--
                at += prev.durationMs
            } else if (at >= t.durationMs) {
                if (!sameBook(lib.byId[queue.getOrNull(slot + 1)], t)) {
                    ended()
                    return true
                }
                at -= t.durationMs
                slot++
            } else {
                break
            }
        }
        positionMs = at
        if (slot != from) playFresh = true
        return true
    }

    private val steps: IntArray = IntArray(101).also { t ->
        var n = FULL_VOLUME - VOLUME_SPAN
        for (s in 1..100) {
            t[s] = n
            n += if (s <= VOLUME_SPAN - 99) 2 else 1
        }
    }

    private fun volumePercent(v: Int): Int {
        if (!opts.curve) return (v.coerceIn(0, FULL_VOLUME) * 100 + FULL_VOLUME / 2) / FULL_VOLUME
        if (v <= 0) return 0
        var s = 100
        while (s > 1 && steps[s] > v) s--
        return s
    }

    private fun percentVolume(pct: Int) = if (opts.curve) steps[pct.coerceIn(0, 100)] else (pct.coerceIn(0, 100) * FULL_VOLUME + 50) / 100

    private fun stepVolume(v: Int, detents: Int, pct: Int): Int {
        var n = percentVolume(volumePercent(v) + detents * pct)
        if (detents > 0 && n <= v) n = v + 1
        if (detents < 0 && n >= v) n = v - 1
        return n.coerceIn(0, FULL_VOLUME)
    }

    private fun volume(b: Node): Answer {
        val set = b.int(Tags.Volume.set)
        val step = b.int(Tags.Volume.step)
        val pct = if (v12) b.int(Tags.Volume.percent) else null
        volume = when {
            set != null -> set
            pct != null -> percentVolume(pct)
            step == 0 -> volume
            step != null -> stepVolume(volume, step, prefs["volumeStep"]?.toIntOrNull() ?: 5)
            else -> return Answer.Fail(Err.badValue, "no set or step")
        }.coerceIn(0, maxVolume)
        opts.log("volume set=${set ?: "-"} step=${step ?: "-"} percent=${pct ?: "-"}, now ${volumePercent(volume)}")
        return changed()
    }

    private val readOnlyToSet = setOf("usbMode", "btCodec", "btCodecHeadphones")
    private val setWhileHidden = setOf("saverMode", "saverSeconds")

    private fun scaleN(at: Int, top: Int): Int {
        val p = at.coerceIn(0, 100)
        if (!opts.curve) return percentVolume(p)
        if (p == 0) return 0
        val m = maxOf(1, volumePercent(top))
        val x = 99 + (p - 1) * (m - 1)
        val s = x / 99
        val r = x % 99
        return if (r != 0) steps[s] + r * (steps[s + 1] - steps[s]) / 99 else steps[s]
    }

    private fun powerOnN(power: Int, max: Int) = scaleN(power, percentVolume(max))

    private fun powerOnAt(n: Int, max: Int): Int {
        var best = -1
        for (s in tok.settings_powerOnSteps.split(',').map { it.toInt() }) {
            if (s > 0 && (best < 0 || (powerOnN(s, max) <= n && powerOnN(s, max) > powerOnN(best, max)))) best = s
        }
        return best
    }

    private fun powerOnKeep(next: MutableMap<String, String>) {
        val power = next["powerOnScale"]?.toIntOrNull() ?: return
        val before = prefs["maxVolume"]?.toIntOrNull() ?: return
        val max = next["maxVolume"]?.toIntOrNull() ?: return
        if (max == before || power <= 0) return
        next["powerOnScale"] = powerOnAt(powerOnN(power, before), max).toString()
    }

    private fun gainDb(v: String?) = when (v) {
        "high" -> 0
        "mid" -> -12
        else -> -24
    }

    private fun gainRaise(next: MutableMap<String, String>) {
        if ("outputGain" !in next) return
        val raise = gainDb(next["outputGain"]) - gainDb(prefs["outputGain"])
        val power = next["powerOnScale"]?.toIntOrNull() ?: return
        val max = next["maxVolume"]?.toIntOrNull() ?: return
        if (raise <= 0 || power <= 0) return
        next["powerOnScale"] = powerOnAt(powerOnN(power, max) - raise, max).toString()
    }

    private fun accept(key: String, value: String, out: Out): String? {
        if (key == "bootLogo" && value == "picture") return null
        if (key == "playThrough" && value == "playlist" && (opts.through == null || !mounted())) return null
        if (key in setWhileHidden) return when (key) {
            "saverMode" -> value.takeIf { it == "off" || it == "on" || it == "charge" }
            "saverSeconds" -> nearest(Tok.settings_saverSteps.split(','), value)
            else -> null
        }
        val r = shownRows(out).firstOrNull { it.key == key } ?: return null
        if (Enums.RowFlag.readOnly in r.flags || key in readOnlyToSet) return null
        if (key == MINOR_UPDATES) return value.takeIf { it in r.values } ?: prefs[key]
        if (key == CHARGE_SPEED && value == "normal" && value !in r.values) return "500"
        return when (r.kind) {
            Enums.RowKind.choice, Enums.RowKind.toggle -> value.takeIf { it in r.values }
            Enums.RowKind.steps -> nearest(r.values, value)
            Enums.RowKind.range -> {
                val n = value.toIntOrNull() ?: return null
                val lo = r.min ?: 0
                val st = (r.step ?: 1).coerceAtLeast(1)
                val snapped = lo + Math.floorDiv(n - lo + st / 2, st) * st
                val hi = r.max ?: Int.MAX_VALUE
                if (key == "accentHue" && hi != Int.MAX_VALUE) (lo + Math.floorMod(snapped - lo, hi - lo + st)).toString()
                else snapped.coerceIn(lo, hi).toString()
            }
            else -> null
        }
    }

    private fun nearest(values: List<String>, value: String): String? {
        val n = value.toIntOrNull() ?: return null
        return values.mapNotNull { it.toIntOrNull() }.minByOrNull { kotlin.math.abs(it - n) }?.toString()
    }

    private fun set(b: Node, out: Out): Answer {
        val text = b.str(Tags.Set.text) ?: return Answer.Fail(Err.badValue, "no text")
        opts.log("set ${text.trim().replace('\n', ' ')}")
        val kept = ArrayList<String>()
        val refused = ArrayList<String>()
        val next = LinkedHashMap(prefs)
        var mode = false
        var seconds: String? = null
        for (line in text.lines()) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim()
            val v = accept(k, line.substring(eq + 1).trim(), out)
            mode = mode || k == "saverMode"
            if (v == null || (k !in prefs && !(k == "saverSeconds" && "saverMode" in prefs))) refused += k else {
                if (k == "saverSeconds") seconds = v else next[k] = v
                if (k == HOLD) holdSet(v).let { on -> HOLD_LOCKS.filter { it.key in next }.forEach { next[it.key] = if (it in on) "on" else "off" } }
                if (HOLD_LOCKS.any { it.key == k }) next[HOLD] = holdNear(holdOn(next))
                kept += k
            }
        }
        if (mode && "saverMode" !in kept && seconds != null) {
            kept -= "saverSeconds"
            refused += "saverSeconds"
            seconds = null
        }
        if (kept.isEmpty()) return Answer.Fail(Err.refused, "refused", refused)
        if (seconds != null && !mode) {
            val old = if (seconds == "0") "off" else "on"
            if (old == "off" || prefs["saverMode"] == "off") {
                next["saverMode"] = old
                if ("saverMode" !in kept) kept += "saverMode"
            }
        }
        if (opts.minor >= NEW_ROWS_MINOR && "accentHue" in kept && "accentOff" !in kept && "accentOff" !in refused) {
            next["accentOff"] = "off"
            kept += "accentOff"
        }
        if ("powerOnScale" !in kept) powerOnKeep(next)
        gainRaise(next)
        val differs = next != prefs
        val switched = listOf(BOOKS, PLAYLISTS).filter { next[it] != prefs[it] }
        if (differs) {
            if (next[HISTORY] != prefs[HISTORY]) qpRev++
            if (next[APPS] != prefs[APPS]) apps.turn(next[APPS] == "on")
            if (BOOKS in switched && playing && chapter()) {
                mark()
                playing = false
            }
            val regrouped = next[ARTISTS] != prefs[ARTISTS]
            val was = prefs[MINOR_UPDATES]
            prefs.putAll(next)
            autoTurned(was)
            settingsRev++
            volume = volume.coerceAtMost(maxVolume)
            if (regrouped) {
                lib.rev++
                lib.snapRev++
                opts.log("artists ${prefs[ARTISTS]} rev=${lib.rev} snapRev=${lib.snapRev}")
            }
        }
        pushSettings(out)
        return Answer.Ok(SetReply(settingsRev, kept, refused).encode(), state = differs, then = if (switched.isEmpty()) null else ({ _: Out -> oweBye(switched) }))
    }

    private fun oweBye(switched: List<String>) {
        synchronized(lock) {
            val books = BOOKS in switched && (faults.features ushr Feature.books) and 1L == 1L
            byeOwed.addAll(linked.keys.filter { o -> books && appBit(o, Feature.books) || PLAYLISTS in switched && o.minor >= FEATURES_MINOR })
        }
    }

    fun byeDue(out: Out): Boolean = synchronized(lock) {
        out in byeOwed && !(upd != null && updOut === out) && !(pkg != null && pkgOut === out) && !apps.sending(out) && byeOwed.remove(out)
    }

    private fun draft(b: Node, out: Out): Answer {
        when (b.int(Tags.Draft.kind)) {
            Enums.DraftKind.usbMode -> {
                val r = rows.first { it.key == "usbMode" }
                if (Enums.RowFlag.readOnly in r.flags) return Answer.Fail(Err.refused, "refused")
                val v = b.str(Tags.Draft.`value`)?.takeIf { it in r.values } ?: return Answer.Fail(Err.badValue, "bad usb mode")
                if (faults.draftPending) return Answer.Ok(DraftReply(Enums.DraftStatus.pending).encode())
                prefs["usbMode"] = v
            }
            Enums.DraftKind.btCodec -> {
                val role = b.int(Tags.Draft.role) ?: btRole
                if (role != btRole) return Answer.Fail(Err.refused, "refused")
                val key = if (role == Enums.BtRole.headphones) "btCodecHeadphones" else "btCodec"
                val codecs = structureRows().firstOrNull { it.key == key }?.values.orEmpty()
                val v = b.str(Tags.Draft.`value`)?.takeIf { it in codecs } ?: return Answer.Fail(Err.badValue, "bad codec")
                prefs[key] = v
            }
            Enums.DraftKind.sleep -> {
                if (b.bool(Tags.Draft.sleepEnd) == true) {
                    if (b.long(Tags.Draft.minutes) != null) return Answer.Fail(Err.badValue, "bad value")
                    if (lib.byId[queue.getOrNull(slot)] == null || stream.receiver || stream.current() != null || faults.usbDac) return Answer.Fail(Err.refused, "refused")
                    sleepEnd = true
                    sleepLeftS = 0
                } else {
                    val m = b.long(Tags.Draft.minutes) ?: return Answer.Fail(Err.badValue, if (b.bool(Tags.Draft.sleepEnd) == null) "no minutes" else "bad value")
                    val r = rows.firstOrNull { it.key == "sleep" }
                    val ok = r?.max?.let { m in (r.min ?: 0).toLong()..it } ?: (m.toString() in r?.values.orEmpty())
                    if (!ok) return Answer.Fail(Err.badValue, "bad minutes")
                    sleepEnd = false
                    sleepLeftS = m * 60
                    sleepSetAt = now()
                }
            }
            Enums.DraftKind.clock -> {
                val s = b.long(Tags.Draft.unixS) ?: return Answer.Fail(Err.badValue, "bad clock")
                if (s < 1735689600L || s > 4102444799L) return Answer.Fail(Err.badValue, "bad clock")
                wallAt = s * 1000 - now()
                zoneS = b.int(Tags.Draft.zoneS)
                if (v12 && b.bool(Tags.Draft.automatic) == true) {
                    opts.log("clock auto unixS=$s zoneS=${b.int(Tags.Draft.zoneS) ?: 0}")
                    return Answer.Ok(net.seilent.funecomp.proto.tlv { enum(Tags.DraftReply.status, Enums.DraftStatus.done) })
                }
            }
            else -> return Answer.Fail(Err.badValue, "no kind")
        }
        settingsRev++
        pushSettings(out)
        return Answer.Ok(net.seilent.funecomp.proto.tlv { enum(Tags.DraftReply.status, Enums.DraftStatus.done) }, state = true)
    }

    private fun eqSet(b: Node, out: Out): Answer {
        val (slot, fail) = eqSlotOf(b, out, Tags.EqSet.output, Tags.EqSet.slot, Tags.EqSet.target)
        if (slot == null) return fail!!
        val stages = stagesFor(out)
        val on = b.bool(Tags.EqSet.on)
        val key = b.str(Tags.EqSet.key)
        val ints = b.node(Tags.EqSet.ints)?.let { sentProfile(it) }
        val mode = b.int(Tags.EqSet.mode)
        val gkey = b.str(Tags.EqSet.graphicKey)
        val gains = b.node(Tags.EqSet.gains)?.let { Graphic.from(it) }
        val param = key != null || ints != null
        val graph = gkey != null || gains != null
        if (mode == null && param && graph) return Answer.Fail(Err.badValue, "bad value")
        if (on == null && mode == null && !param && !graph) return Answer.Fail(Err.badValue, "bad value")
        if ((graph || mode != null) && !devBit(Feature.eqGraphic)) return Answer.Fail(Err.badValue, "bad value")
        if (mode != null && mode !in Enums.EqMode.names) return Answer.Fail(Err.badValue, "bad value")
        val ear = slot == EqSlots.EAR_BLUETOOTH && eqHeadset != null && stages
        if (key == EqSlots.DEFAULT || gkey == EqSlots.DEFAULT) {
            if (!ear) return Answer.Fail(Err.badValue, "bad value")
            if (on != null || ints != null || gains != null) return Answer.Fail(Err.badValue, "bad value")
            headsetPicks.remove(eqHeadset)
            pushEq(out, slot)
            return Answer.Ok()
        }
        if (key != null && eqNames.none { it.key == key }) return Answer.Fail(Err.badValue, "bad value")
        if (ints != null && !valid(ints)) return Answer.Fail(Err.badValue, "bad value")
        if (gkey != null && graphicList().none { it.key == gkey }) return Answer.Fail(Err.badValue, "bad value")
        if (gains != null && (gains.bands.size != GRAPHIC_BANDS || gains.bands.any { it.gain10 !in -240..120 })) return Answer.Fail(Err.badValue, "bad value")
        val following = ear && following(slot)
        val u = if (following) eqUnits.getValue(slot).copy() else if (ear) editUnit(slot) else eqUnits.getValue(slot)
        if (on != null) u.on = on else if (!stages) u.on = true
        if (param || graph || mode != null) {
            if (ints != null) {
                u.custom = ints
                u.key = "custom"
                u.origin = null
            }
            if (key != null) u.key = key
            if (gains != null) {
                u.gains = gains.bands.map { it.gain10 }
                u.graphicKey = "custom"
                u.graphicOrigin = null
            }
            if (gkey != null) u.graphicKey = gkey
            u.mode = mode ?: if (graph) Enums.EqMode.graphic else Enums.EqMode.parametric
        }
        if (following && !u.same(eqUnits.getValue(slot))) headsetPicks[eqHeadset!!] = u
        pushEq(out, slot)
        return Answer.Ok()
    }

    private fun listEq(): List<EqName> {
        val device = presets.entries.sortedWith { a, b -> eqNameOrder(a.key.removePrefix(EQ_DIR), b.key.removePrefix(EQ_DIR)) }
            .map { EqName(it.key, it.value.name, if (v15) true else null) }
        return listOf(EqName("off", "OFF"), EqName("custom", "CUSTOM")) + (device + cards).take(Tok.eq_profilesMax.toInt())
    }

    private fun eqTaken(name: String, except: String?): String? {
        val l = AutoEq.foldKey(name)
        eqNames.drop(2).firstOrNull { it.key != except && AutoEq.foldKey(it.name ?: "") == l }?.let { return it.key }
        val to = EQ_DIR + name + ".txt"
        return to.takeIf { it != except && (it in presets || name in faults.eqHidden) }
    }

    private fun eqNext(): String = generateSequence(1) { it + 1 }.map { "Preset $it" }.first { n ->
        eqNames.none { AutoEq.foldKey(it.name ?: "") == AutoEq.foldKey(n) } && EQ_DIR + n + ".txt" !in presets && n !in faults.eqHidden
    }

    private fun presetLogged(b: Node, a: Answer): Answer {
        if (a is Answer.Later) return Answer.Later(a.ms, a.at) { presetLogged(b, a.then()) }
        val r = (a as? Answer.Ok)?.let { EqPresetReply.from(Node.decode("EQ_PRESET.reply", it.payload)) }
        val told = if (a is Answer.Fail) "${a.code}" else "ok" + r?.key?.let { " $it" }.orEmpty() + r?.file?.let { " file=$it" }.orEmpty()
        opts.log("eq preset ${b.int(Tags.EqPreset.op)} key=${b.str(Tags.EqPreset.key)} -> $told")
        return a
    }

    private fun eqStored(out: Out, key: String?): Answer {
        eqNames = listEq()
        pushEqAll(out)
        return Answer.Ok(EqPresetReply(key).encode())
    }

    private fun allUnits() = eqUnits.values + headsetPicks.values

    private fun eqPreset(b: Node, out: Out): Answer {
        val op = b.int(Tags.EqPreset.op) ?: return Answer.Fail(Err.badValue, "bad value")
        val name = b.str(Tags.EqPreset.name)
        val path = b.str(Tags.EqPreset.key)
        val replace = b.bool(Tags.EqPreset.replace) == true
        if (op == Enums.EqPresetOp.save) {
            if (b.int(Tags.EqPreset.output)?.let { it !in Enums.EqOutput.names } == true) return Answer.Fail(Err.badValue, "bad value")
            val (slot, fail) = eqSlotOf(b, out, Tags.EqPreset.output, Tags.EqPreset.slot, Tags.EqPreset.target)
            if (slot == null) return fail!!
            val unit = editUnit(slot)
            if (b.int(Tags.EqPreset.mode) == Enums.EqMode.graphic) return graphicSave(b, out, unit, name, replace)
            val sent = b.node(Tags.EqPreset.ints)?.let { sentProfile(it) }
            if (sent != null && (sent.bands.isEmpty() || !valid(sent))) return Answer.Fail(Err.badValue, "bad value")
            val n = name ?: eqNext()
            if (!AutoEq.validName(n)) return Answer.Fail(Err.badValue, "bad value")
            val clash = eqTaken(n, null)
            if (clash != null && (!replace || clash !in presets)) return Answer.Fail(Err.exists, "exists")
            if (clash == null && presets.size >= Tok.eq_profilesMax.toInt()) return Answer.Fail(Err.noSpace, "no space")
            val to = clash ?: (EQ_DIR + n + ".txt")
            presets[to] = Preset(presets[to]?.name ?: n, sent ?: unit.custom)
            unit.key = to
            unit.mode = Enums.EqMode.parametric
            return eqStored(out, to)
        }
        if (op == Enums.EqPresetOp.update && v134 || op == Enums.EqPresetOp.resetCustom && v134 || op == Enums.EqPresetOp.exportPreset && v135) return eqAct(b, out, op)
        if (op != Enums.EqPresetOp.remove && op != Enums.EqPresetOp.rename) return Answer.Fail(Err.badValue, "bad value")
        if (path == null || (op == Enums.EqPresetOp.rename && name == null)) return Answer.Fail(Err.badValue, "bad value")
        if (path == "off" || path == "custom" || path == "flat") return Answer.Fail(Err.readOnly, "read only")
        if (path in graphicPresets) return graphicEdit(out, op, path, name, replace)
        if (eqNames.none { it.key == path }) return Answer.Fail(Err.notFound, "not found")
        val was = presets[path] ?: return Answer.Fail(Err.readOnly, "read only")
        if (op == Enums.EqPresetOp.remove) {
            presets.remove(path)
            allUnits().filter { it.key == path }.forEach { it.key = "off" }
            allUnits().filter { it.origin == path }.forEach { it.origin = null }
            return eqStored(out, null)
        }
        val n = name ?: return Answer.Fail(Err.badValue, "bad value")
        if (n == was.name) return eqStored(out, path)
        if (!AutoEq.validName(n)) return Answer.Fail(Err.badValue, "bad value")
        val clash = eqTaken(n, path)
        if (clash != null && (!replace || clash !in presets)) return Answer.Fail(Err.exists, "exists")
        val to = clash ?: (EQ_DIR + n + ".txt")
        presets.remove(path)
        presets[to] = Preset(clash?.let { presets[it]?.name } ?: n, was.profile)
        allUnits().filter { it.key == path }.forEach { it.key = to }
        allUnits().filter { it.origin == path }.forEach { it.origin = to }
        return eqStored(out, to)
    }

    private fun eqAct(b: Node, out: Out, op: Int): Answer {
        val (slot, fail) = eqSlotOf(b, out, Tags.EqPreset.output, Tags.EqPreset.slot, Tags.EqPreset.target)
        if (slot == null) return fail!!
        if (op == Enums.EqPresetOp.exportPreset && out in exportsHeld) return Answer.Fail(Err.busy, "busy")
        val unit = editUnit(slot)
        val graphic = unit.mode == Enums.EqMode.graphic
        val path = b.str(Tags.EqPreset.key)
        val listed = op in actsOf(unit)
        if (op == Enums.EqPresetOp.resetCustom) {
            if (!listed) return Answer.Fail(Err.staleRev, "stale rev")
            unit.custom = Profile(0, listOf(FRESH_BAND))
            unit.origin = null
            return eqStored(out, null)
        }
        if (op == Enums.EqPresetOp.update) {
            val sent = b.int(Tags.EqPreset.mode) == Enums.EqMode.graphic
            if (path == null || b.node(if (sent) Tags.EqPreset.ints else Tags.EqPreset.gains) != null) return Answer.Fail(Err.badValue, "bad value")
            if (!listed || graphic != sent || path != originOf(unit)) return Answer.Fail(Err.staleRev, "stale rev")
            if (graphic) {
                graphicPresets[path] = GraphicPreset(graphicPresets.getValue(path).name, unit.gains)
                unit.graphicKey = path
            } else {
                presets[path] = Preset(presets.getValue(path).name, unit.custom)
                unit.key = path
            }
            return eqStored(out, path)
        }
        if (path == null) return Answer.Fail(Err.badValue, "bad value")
        if (!listed || path != (if (graphic) unit.graphicKey else unit.key)) return Answer.Fail(Err.staleRev, "stale rev")
        if (faults.eqExportReadOnly) return Answer.Fail(Err.readOnly, "card read only", detail = "check it on a computer")
        if (faults.eqExportNoCard || !cardOk()) return noCard()
        if (faults.eqExportFull) return Answer.Fail(Err.noSpace, "card full")
        val name = if (graphic) graphicPresets.getValue(path).name else presets.getValue(path).name
        val content: Any = if (graphic) graphicPresets.getValue(path).gains else presets.getValue(path).profile
        val base = name.map { if (it in EXPORT_SWAPPED) '_' else it }.joinToString("")
        val ext = if (graphic) ".ini" else " ParametricEQ.txt"
        val ms = faults.eqExportLateMs
        if (ms == null || !exportsSeen.add(out)) return exportFile(base, ext, content)
        exportsHeld += out
        return Answer.Later(ms) {
            exportsHeld -= out
            exportFile(base, ext, content)
        }
    }

    private fun exportFile(base: String, ext: String, content: Any): Answer {
        val name = (1..EXPORT_TRIES).map { if (it > 1) "$base $it$ext" else base + ext }.firstOrNull { exported[it]?.equals(content) ?: true } ?: return noCard()
        exported[name] = content
        return Answer.Ok(EqPresetReply(null, "EQ/$name").encode())
    }

    private fun graphicSave(b: Node, out: Out, unit: EqUnit, name: String?, replace: Boolean): Answer {
        val sent = b.node(Tags.EqPreset.gains)?.let { Graphic.from(it) }
        if (sent != null && sent.bands.size != GRAPHIC_BANDS) return Answer.Fail(Err.badValue, "bad value")
        val n = name ?: graphicNext()
        if (!AutoEq.validName(n)) return Answer.Fail(Err.badValue, "bad value")
        val clash = graphicPresets.entries.firstOrNull { AutoEq.foldKey(it.value.name) == AutoEq.foldKey(n) }?.key
        if (clash != null && !replace) return Answer.Fail(Err.exists, "exists")
        val to = clash ?: (GRAPHIC_DIR + n + ".ini")
        graphicPresets[to] = GraphicPreset(graphicPresets[to]?.name ?: n, sent?.bands?.map { it.gain10 } ?: gainsOf(unit) ?: List(GRAPHIC_BANDS) { 0 })
        unit.graphicKey = to
        unit.mode = Enums.EqMode.graphic
        return eqStored(out, to)
    }

    private fun graphicNext(): String = generateSequence(1) { it + 1 }.map { "Preset $it" }.first { n ->
        graphicPresets.values.none { AutoEq.foldKey(it.name) == AutoEq.foldKey(n) } && GRAPHIC_DIR + n + ".ini" !in graphicPresets
    }

    private fun graphicEdit(out: Out, op: Int, path: String, name: String?, replace: Boolean): Answer {
        val was = graphicPresets.getValue(path)
        if (op == Enums.EqPresetOp.remove) {
            graphicPresets.remove(path)
            allUnits().filter { it.graphicKey == path }.forEach { it.graphicKey = "off" }
            allUnits().filter { it.graphicOrigin == path }.forEach { it.graphicOrigin = null }
            return eqStored(out, null)
        }
        val n = name ?: return Answer.Fail(Err.badValue, "bad value")
        if (n == was.name) return eqStored(out, path)
        if (!AutoEq.validName(n)) return Answer.Fail(Err.badValue, "bad value")
        val clash = graphicPresets.entries.firstOrNull { it.key != path && AutoEq.foldKey(it.value.name) == AutoEq.foldKey(n) }?.key
        if (clash != null && !replace) return Answer.Fail(Err.exists, "exists")
        val to = clash ?: (GRAPHIC_DIR + n + ".ini")
        graphicPresets.remove(path)
        graphicPresets[to] = GraphicPreset(n, was.gains)
        allUnits().filter { it.graphicKey == path }.forEach { it.graphicKey = to }
        allUnits().filter { it.graphicOrigin == path }.forEach { it.graphicOrigin = to }
        return eqStored(out, to)
    }

    private fun valid(p: Profile): Boolean {
        fun ok(b: Band) = b.type in Enums.BandType.off..Enums.BandType.highShelf && b.grid in -1..60 && b.milliHz in 20_000..20_000_000 &&
            b.gain10 in -240..120 && b.q100 in 10..1000
        return p.preamp10 in -240..0 && p.bands.size <= 10 && p.bands.all { ok(it) }
    }

    private fun play(b: Node, out: Out): Answer {
        stream.refuse()?.let { return it }
        dacRefuse()?.let { return it }
        if (both(out, Feature.quickplay) && (b.str(Tags.Play.service) != null || b.long(Tags.Play.serviceKey) != null)) return playService(b, out)
        val ids = b.longs(Tags.Play.track)
        val tagged = opts.minor >= PLAY_TAG_MINOR
        val drop = tagged && ids.isNotEmpty() && b.bool(Tags.Play.dropMissing) == true
        val list: List<Long> = if (ids.isNotEmpty()) {
            if (ids.size > Proto.playMaxTracks) return Answer.Fail(Err.tooBig, "too many tracks")
            if (!drop && ids.any { it !in lib.byId }) return Answer.Fail(Err.staleRev, "stale rev")
            ids
        } else {
            val view = b.int(Tags.Play.view) ?: return Answer.Fail(Err.badValue, "no view")
            viewFail(view, out)?.let { return it }
            revCode(b, Tags.Play.libRev, Tags.Play.snapRev, listView(view), true)?.let { return revFail(it) }
            val parent = b.str(Tags.Play.parent) ?: ""
            openFail(view, parent)?.let { return it }
            lib.tracksOf(view, parent, byAlbum) ?: return Answer.Fail(Err.staleRev, "stale rev")
        }
        if (list.isEmpty()) return Answer.Fail(Err.badValue, "nothing to play")
        val asked = n(b.long(Tags.Play.start), 0)
        if (asked !in list.indices) return Answer.Fail(Err.badValue, "bad start")
        if (drop && list[asked] !in lib.byId) return Answer.Fail(Err.staleRev, "staleRev")
        val named = ids.mapNotNull { lib.byId[it] }
        val first = named.firstOrNull()?.takeIf { f -> named.all { sameBook(it, f) } }
        if (tagged && first == null) playTagFail(b, list, asked)?.let { return it }
        val keep = list.map { it in lib.byId && it !in delGuard }
        val kept = list.filterIndexed { i, _ -> keep[i] }
        if (kept.isEmpty()) return Answer.Fail(Err.badValue, "nothing to play")
        val start = minOf((0 until asked).count { keep[it] }, kept.size - 1)
        sleepEnd = false
        if (first != null && devBit(Feature.books)) {
            val book = bookOf(first)
            val (at, ms) = if (ids.toSet() == book.map { it.id }.toSet()) spots[first.album to first.albumArtist] ?: (0 to 0L) else book.indexOfFirst { it.id == first.id } to 0L
            if (!bookEntry()) musicRepeat = repeat
            queue = book.map { it.id }.toMutableList()
            slot = at
            shuffle = false
            rowOf = null
            repeat = Enums.Repeat.off
            playing = true
            stopped = false
            playFresh = true
            positionMs = ms
            positionAt = now()
            bookPlay = true
            queueRev++
            return changed()
        }
        leaveBook()
        val exact = tagged && first == null && b.long(Tags.Play.startMs) != null
        val keeps = !exact && minOf(out.minor, opts.minor) < ORDER_MINOR
        val sh = first == null && (b.bool(Tags.Play.shuffle) == true || (shuffle && keeps))
        val at = if (first == null) start else 0
        val rows = IntArray(list.size).also { r -> var k = 0; for (i in list.indices) r[i] = if (keep[i]) k++ else -1 }
        val given = if (sh && tagged) b.ints(Tags.Play.order).map { rows[it] }.filter { it >= 0 }.takeIf { it.isNotEmpty() } else null
        val o = given?.toMutableList() ?: if (sh) order(kept.size, at, kotlin.random.Random.Default) else null
        queue = o?.mapTo(ArrayList()) { kept[it] } ?: kept.toMutableList()
        val origin = listOrigin(b, Tags.Play.track, Tags.Play.view, Tags.Play.parent)
        queueOrigins = MutableList(queue.size) { origin }
        rowOf = o
        slot = if (given != null) given.indexOf(at) else if (sh) 0 else at
        shuffle = sh
        playing = !(tagged && first == null && b.bool(Tags.Play.paused) == true)
        stopped = false
        playFresh = true
        positionMs = if (exact && keep[asked]) b.long(Tags.Play.startMs)!! else 0
        positionAt = now()
        backgroundPlay?.let { (ms, v) ->
            backgroundPlay = null
            svc.timer.schedule({ background(v) }, ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        unitPlays.forEach { (ms, v) -> svc.timer.schedule({ unitPlay(v) }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) }
        unitPlays.clear()
        queueRev++
        return changed()
    }

    private fun listOrigin(b: Node, track: Int, view: Int, parent: Int): String? = if (b.longs(track).isNotEmpty()) null else when (b.int(view)) {
        Enums.View.playlists -> b.str(parent)
        Enums.View.favorites -> FAVORITES
        else -> null
    }

    private fun playTagFail(b: Node, list: List<Long>, start: Int): Answer.Fail? {
        val bad = Answer.Fail(Err.badValue, "badValue")
        val n = list.size
        val order = b.ints(Tags.Play.order)
        if (order.isNotEmpty() && (order.size != n || order.any { it !in 0 until n } || order.toSet().size != n)) return bad
        val origins = b.strs(Tags.Play.origins)
        if (origins.size > Proto.playOriginsMax) return bad
        if (origins.any { o -> o.toByteArray().size > LINK_KEY_MAX || o.startsWith(BOOK_ORIGIN) || !(o.isEmpty() || o == LIBRARY_ORIGIN || o == FAVORITES || lib.playlists.any { it.source == o }) }) return bad
        val entries = b.ints(Tags.Play.entryOrigin)
        if ((origins.isNotEmpty() || entries.isNotEmpty()) && (entries.size != n || entries.any { it !in origins.indices })) return bad
        val ms = b.long(Tags.Play.startMs) ?: return null
        val dur = lib.byId[list[start]]?.durationMs ?: 0L
        return if (ms != 0L && dur > 0L && ms >= dur) bad else null
    }

    private fun queuePage(out: Out, offset: Int, count: Int) {
        val items = queue.map { id ->
            val t = lib.byId[id]
            when {
                t?.service != null -> QueueItem(rowTrack(t), t.title, t.artists, t.mbids, t.album, t.durationMs, service = t.service, serviceKey = t.serviceKey)
                t?.book == true -> QueueItem(id, t.title, t.artists, t.mbids, t.album, t.durationMs, book = if (booksFor(out)) true else null)
                v12 && t != null -> QueueItem(id, t.title, t.artists, t.mbids, t.album, t.durationMs, hasSynced(id), if (v14) hasPlain(id) else null, lyricsSyl = if (both(out, Feature.lyricsSyl)) storeLevel(id) else null, isrc = if (both(out, Feature.lyricsSyl)) isrc(t) else null, lyricsFrom = if (both(out, Feature.fetchShare)) lyricsFrom(id) else null)
                v11 && t != null -> QueueItem(id, t.title, t.artists, t.mbids)
                else -> QueueItem(id, t?.title)
            }
        }
        val shown = queueLyrShown.getOrPut(out) { HashMap() }
        shown.keys.removeAll { it >= items.size }
        val end = minOf(items.size, offset + count)
        val fixed = Queue(queueRev, PageInfo(0, 0, false), emptyList()).encode().size + 8
        var at = offset
        do {
            val n = PageInfo.fill(items.map { it.size }, at, fixed, count = end - at)
            send(out, Msg.QUEUE, Queue(queueRev, PageInfo(at.toLong(), items.size.toLong(), at + n < items.size), items.subList(at, at + n)).encode())
            for (slot in at until at + n) {
                val item = items[slot]
                val now = listOf(item.lyricsSyl, item.isrc)
                if (shown.put(slot, now) != now && (item.lyricsSyl != null || item.isrc != null)) {
                    opts.log("queue lyrics slot=$slot track=${java.lang.Long.toUnsignedString(queue[slot])} lyricsSyl=${item.lyricsSyl ?: "-"} isrc=${item.isrc ?: "-"}")
                }
            }
            at += n
        } while (at < end)
        for (slot in offset until end) fetchLand(queue[slot])
    }

    private fun queueOp(b: Node, out: Out): Answer {
        val cmd = b.int(Tags.QueueOp.cmd) ?: return Answer.Fail(Err.badValue, "no cmd")
        if (cmd == Enums.QueueCmd.add) return add(b, out)
        val rev = b.long(Tags.QueueOp.rev)
        if (rev != null && rev != queueRev) return Answer.Fail(Err.staleRev, "stale rev")
        if (cmd != Enums.QueueCmd.page && rev == null) return Answer.Fail(Err.badValue, "no rev")
        val at = b.long(Tags.QueueOp.slot)?.let { n(it, 0) }
        fun inQueue(i: Int?) = i != null && i in queue.indices
        mark()
        when (cmd) {
            Enums.QueueCmd.page -> {
                val offset = n(b.long(Tags.QueueOp.offset), 0)
                if (offset > queue.size) return Answer.Fail(Err.badValue, "offset past end")
                queuePage(out, offset, n(b.long(Tags.QueueOp.count), 100))
                return Answer.Ok()
            }
            Enums.QueueCmd.playAt -> {
                stream.refuse()?.let { return it }
                dacRefuse()?.let { return it }
                val tagged = opts.minor >= PLAY_TAG_MINOR
                val ms = if (tagged) b.long(Tags.QueueOp.startMs) else null
                val item = at?.let { queue.getOrNull(it) }?.let { lib.byId[it] }
                if (item?.book == true && (ms != null || (tagged && b.bool(Tags.QueueOp.paused) != null))) return Answer.Fail(Err.badValue, "badValue")
                if (ms != null && ms != 0L && item != null && item.durationMs > 0L && ms >= item.durationMs) return Answer.Fail(Err.badValue, "badValue")
                if (!inQueue(at)) return Answer.Fail(Err.badValue, "bad slot")
                slot = at!!
                positionMs = ms ?: 0
                playing = !(tagged && b.bool(Tags.QueueOp.paused) == true)
                stopped = false
                playFresh = true
                positionAt = now()
                return changed()
            }
            Enums.QueueCmd.remove -> {
                if (!inQueue(at)) return Answer.Fail(Err.badValue, "bad slot")
                queue.removeAt(at!!)
                queueOrigins.removeAt(at)
                rowOf?.let { o ->
                    val r = o.removeAt(at)
                    for (i in o.indices) if (o[i] > r) o[i]--
                }
                if (at < slot) slot-- else if (at == slot) positionMs = 0
                slot = slot.coerceIn(0, maxOf(0, queue.size - 1))
            }
            Enums.QueueCmd.move -> {
                val to = b.long(Tags.QueueOp.to)?.let { n(it, 0) }
                if (!inQueue(at) || !inQueue(to)) return Answer.Fail(Err.badValue, "bad slot")
                moveSlot(at!!, to!!)
            }
            Enums.QueueCmd.playNext -> {
                if (b.longs(Tags.QueueOp.track).isEmpty() && b.int(Tags.QueueOp.view) == null) {
                    if (!inQueue(at) || at == slot || at == slot + 1) return Answer.Fail(Err.badValue, "bad slot")
                    moveSlot(at!!, if (at < slot) slot else slot + 1)
                } else {
                    val (ids, fail) = tracks(b, out)
                    val origin = listOrigin(b, Tags.QueueOp.track, Tags.QueueOp.view, Tags.QueueOp.parent)
                    if (fail != null) return fail
                    if (queue.isEmpty() || stopped) {
                        newQueue(ids, origin)
                    } else {
                        rowOf?.let { o ->
                            val row = (o.getOrNull(slot) ?: -1) + 1
                            for (i in o.indices) if (o[i] >= row) o[i] += ids.size
                            o.addAll(minOf(slot + 1, o.size), ids.indices.map { row + it })
                        }
                        queueOrigins.addAll(minOf(slot + 1, queue.size), ids.map { origin })
                        queue.addAll(minOf(slot + 1, queue.size), ids)
                    }
                    positionAt = now()
                    queueRev++
                    return Answer.Ok(if (queueAdd) QueueOpReply(ids.size.toLong(), queueRev).encode() else ByteArray(0), state = true)
                }
            }
            Enums.QueueCmd.clear -> {
                leaveBook()
                queue = mutableListOf()
                sleepEnd = false
                slot = 0
                shuffle = false
                rowOf = null
                playing = false
                stopped = true
                positionMs = 0
            }
            else -> return Answer.Fail(Err.badValue, "bad cmd")
        }
        positionAt = now()
        queueRev++
        return changed()
    }

    private fun tracks(b: Node, out: Out): Pair<List<Long>, Answer.Fail?> {
        fun no(code: Int, text: String) = emptyList<Long>() to Answer.Fail(code, text)
        val ids = b.longs(Tags.QueueOp.track)
        val view = b.int(Tags.QueueOp.view)
        if (ids.isEmpty() && view != null && queueAdd) {
            viewFail(view, out)?.let { return emptyList<Long>() to it }
            revCode(b, Tags.QueueOp.libRev, Tags.QueueOp.snapRev, listView(view), true)?.let { return no(it, if (it == Err.staleRev) "stale rev" else "bad rev") }
            val parent = b.str(Tags.QueueOp.parent) ?: ""
            openFail(view, parent)?.let { return emptyList<Long>() to it }
            val list = lib.tracksOf(view, parent, byAlbum) ?: return no(Err.staleRev, "stale rev")
            return if (list.isEmpty()) no(Err.badValue, "no tracks") else dropDeleting(list)
        }
        if (ids.isEmpty()) return no(Err.badValue, "bad tracks")
        if (ids.size > Proto.playMaxTracks) return no(Err.tooBig, "too many tracks")
        if (ids.any { it !in lib.byId }) return no(Err.staleRev, "stale rev")
        return dropDeleting(ids)
    }

    private fun dropDeleting(ids: List<Long>): Pair<List<Long>, Answer.Fail?> {
        val kept = ids.filter { it !in delGuard }
        return if (kept.isEmpty()) emptyList<Long>() to Answer.Fail(Err.badValue, "bad tracks") else kept to null
    }

    private fun add(b: Node, out: Out): Answer {
        if (!queueAdd) return Answer.Fail(Err.badValue, "bad cmd")
        val (ids, fail) = tracks(b, out)
        val origin = listOrigin(b, Tags.QueueOp.track, Tags.QueueOp.view, Tags.QueueOp.parent)
        if (fail != null) return fail
        mark()
        if (queue.isEmpty() || stopped) {
            newQueue(ids, origin)
        } else {
            rowOf?.addAll(queue.size until queue.size + ids.size)
            queue.addAll(ids)
            queueOrigins.addAll(ids.map { origin })
        }
        positionAt = now()
        queueRev++
        return Answer.Ok(QueueOpReply(ids.size.toLong(), queueRev).encode(), state = true)
    }

    private fun newQueue(ids: List<Long>, origin: String?) {
        leaveBook()
        queue = ids.toMutableList()
        queueOrigins = MutableList(ids.size) { origin }
        rowOf = if (shuffle) ids.indices.toMutableList() else null
        slot = 0
        playing = false
        stopped = false
        positionMs = 0
        playFresh = true
    }

    private fun libGet(b: Node, out: Out): Answer {
        faults.libBusyAfter?.let { (k, n) ->
            if (libAnswers >= k && libBusied < n) {
                libBusied++
                return Answer.Fail(Err.busy, "busy")
            }
        }
        libAnswers++
        val view = b.int(Tags.LibGet.view) ?: return Answer.Fail(Err.badValue, "no view")
        if (view != Enums.View.disliked) viewFail(view, out)?.let { return it }
        revCode(b, Tags.LibGet.libRev, Tags.LibGet.snapRev, listView(view), false)?.let { return revFail(it) }
        val parent = b.str(Tags.LibGet.parent) ?: ""
        openFail(view, parent)?.let { return it }
        val albums = view == Enums.View.albums || view == Enums.View.artistAlbums || view == Enums.View.searchAlbums
        val del = delBoth(out) && albums
        val ids = both(out, Feature.artId) && albums
        val lists = both(out, Feature.playlistEdit) && view == Enums.View.playlists && parent.isEmpty()
        val rows = lib.rows(view, parent, trackArtist(out), both(out, Feature.artistSongs) && view != Enums.View.albumTracks, byAlbum)?.map { r ->
            val plain = if (v11) r else r.copy(mbid = null)
            val row = if (ids) plain.copy(art = plain.key?.let { artId(it) }) else plain
            val kept = if (del && row.first?.let { f -> f in faults.noDelete } == true) row.copy(noDelete = true) else row
            if (lists && writable(kept.key)) kept.copy(writable = true) else kept
        } ?: return Answer.Fail(Err.staleRev, "stale rev")
        val offset = n(b.long(Tags.LibGet.offset), 0)
        if (offset > rows.size) return Answer.Fail(Err.badValue, "offset past end")
        val end = minOf(rows.size, offset + n(b.long(Tags.LibGet.count), 100))
        val sections = if (offset == 0 && rows.isNotEmpty() && both(out, Feature.libSections)) lib.sections(view, parent, byAlbum).orEmpty() else emptyList()
        val sectionBytes = sections.sumOf { c -> TlvWriter().rec(Tags.Lib.section) { c.write(this) }.size }
        val fixed = Lib(lib.rev, view, parent, PageInfo(0, 0, false), emptyList(), if (v13) lib.snapRev else null).encode().size + 8
        val cut = faults.libCut?.takeIf { libCuts < faults.libCutTimes }
        var bytes = 0L
        var at = offset
        do {
            val head = if (at == offset) sections else emptyList()
            val n = PageInfo.fill(rows.subList(at, end).map { it.size }, 0, fixed + if (at == offset) sectionBytes else 0, count = end - at)
            val page = Lib(lib.rev, view, parent, PageInfo(at.toLong(), rows.size.toLong(), at + n < rows.size), rows.subList(at, at + n), if (v13) lib.snapRev else null, head).encode()
            if (cut != null && at > offset && bytes + page.size > cut) {
                libCuts++
                break
            }
            send(out, Msg.LIB, page)
            bytes += page.size
            at += n
        } while (at < end)
        if (faults.libSnapMove.compareAndSet(true, false)) {
            rescan(null)
            send(out, Msg.STATE, state(out = out))
        }
        return Answer.Ok()
    }

    private fun action(b: Node, out: Out): Answer {
        when (b.int(Tags.Action.cmd)) {
            Enums.ActionCmd.rescan -> scan()
            Enums.ActionCmd.shuffleLibrary -> {
                stream.refuse()?.let { return it }
                dacRefuse()?.let { return it }
                if (lib.tracks.isEmpty()) return Answer.Fail(Err.noLibrary, "no library")
                val o = lib.tracks.indices.shuffled(opts.shuffleSeed?.let { kotlin.random.Random(it) } ?: kotlin.random.Random.Default).toMutableList()
                leaveBook()
                queue = o.mapTo(ArrayList()) { lib.tracks[it].id }
                rowOf = o
                sleepEnd = false
                slot = 0
                shuffle = true
                playing = true
                stopped = false
                positionMs = 0
                positionAt = now()
                queueRev++
            }
            Enums.ActionCmd.favorite -> {
                val id = b.long(Tags.Action.track) ?: return Answer.Fail(Err.badValue, "no track")
                if (id !in lib.byId) return Answer.Fail(Err.staleRev, "stale rev")
                if (lib.byId[id]?.book == true) return Answer.Fail(Err.refused, "refused")
                return heart(id, null, out)
            }
            Enums.ActionCmd.heart -> {
                val id = b.long(Tags.Action.track)
                val to = b.int(Tags.Action.heart)
                if (id == null || to == null) return Answer.Fail(Err.badValue, "badValue")
                val t = lib.byId[id]?.takeIf { it.service == null } ?: return Answer.Fail(Err.staleRev, "staleRev")
                if (t.book) return Answer.Fail(Err.refused, "refused")
                return faults.heartLateMs?.let { ms -> Answer.Later(ms) { heart(id, to, out) } } ?: heart(id, to, out)
            }
            else -> return Answer.Fail(Err.badValue, "no cmd")
        }
        return changed()
    }

    private fun heart(id: Long, set: Int?, out: Out): Answer {
        val was = lib.heart(id)
        val to = set ?: if (was == Enums.Heart.favorite) Enums.Heart.none else Enums.Heart.favorite
        val fail = when {
            favsBusy > 0 -> Answer.Fail(Err.busy, faults.favsBusyText).also { favsBusy-- }
            faults.dislikes == "unreadable" && (was == Enums.Heart.disliked || to == Enums.Heart.disliked) -> {
                dislikesLost = true
                Answer.Fail(Err.busy, "dislikes not readable", then = { o -> send(o, Msg.STATE, state(out = o)) })
            }
            faults.dislikes == "full" && to == Enums.Heart.disliked && was != to -> Answer.Fail(Err.tooBig, "dislikes full")
            else -> null
        }
        opts.log("action ${if (set == null) "favorite" else "heart"} track=${java.lang.Long.toUnsignedString(id)} ${Enums.Heart.names[was]} to ${Enums.Heart.names[to]}${fail?.let { " refused ${it.code} ${it.text}" } ?: ""}")
        if (fail != null) return fail
        if (was == to) return Answer.Ok()
        if (faults.staleState) send(out, Msg.STATE, state(out = out))
        lib.setHeart(id, to)
        if (was != Enums.Heart.none && to != Enums.Heart.none) heartsAt = now() + HEARTS_SETTLE_MS
        return changed()
    }

    private fun notAllowed() = Answer.Fail(Err.refused, "not allowed")

    private fun bindCheck(token: ByteArray?): Answer.Fail? {
        val held = bindHeld
        if (token == null || held == null) return notAllowed()
        if (token.size != Proto.bindTokenBytes) return Answer.Fail(Err.badValue, "bad value")
        return if (MessageDigest.isEqual(token, held)) null else notAllowed()
    }

    private fun libChanged(why: String = "library changed") = Answer.Fail(Err.staleRev, why)

    private fun cardDown(): Boolean = edgeAt(now())?.let { it.value != Enums.Card.ready } == true

    private fun libDelete(b: Node, out: Out): Answer {
        if (Msg.LIB_DELETE in faults.refuse || (!bonds && !bindPeer(out))) return Answer.Fail(Err.refused, "refused")
        (if (bonds) notAllowed().takeIf { !bonded(out) } else bindCheck(b.bytes(Tags.LibDelete.bindToken)))?.let { return it }
        if (delWait) return Answer.Fail(Err.busy, "delete waiting")
        if (cardDown()) {
            val f = noCard()
            if (f.code == Err.noCard) forceCard()
            cardPush(out)
            return f
        }
        val track = b.long(Tags.LibDelete.track)
        val album = b.long(Tags.LibDelete.album)
        val count = b.long(Tags.LibDelete.count)
        val snap = b.long(Tags.LibDelete.snapRev)
        val boot = b.long(Tags.LibDelete.bootId)
        if (snap == null || boot == null || (track == null) == (album == null) || (album != null && count == null)) return Answer.Fail(Err.badValue, "bad value")
        if (boot != bootId) return libChanged()
        if (snap != lib.snapRev) return libChanged()
        val tracks = if (album != null) lib.albumAt(album).orEmpty() else listOfNotNull(lib.byId[track]?.takeIf { it.service == null })
        if (tracks.isEmpty()) return Answer.Fail(Err.notFound, "not found")
        if (faults.delChanged) return libChanged()
        if (faults.delReadonly) return Answer.Fail(Err.readOnly, "card read only")
        if (album != null && count != tracks.size.toLong()) return libChanged("count changed")
        if (tracks.any { it.id in delGuard }) return Answer.Fail(Err.busy, "delete waiting")
        if (tracks.any { it.id == faults.delCue }) return Answer.Fail(Err.refused, "part of a cue image")
        if (faults.delPath || (album != null && album in faults.noDelete)) return Answer.Fail(Err.refused, "refused")
        val ids = tracks.mapTo(HashSet()) { it.id }
        delGuard = delGuard + ids
        dropQueued(ids)
        send(out, Msg.STATE, state(out = out))
        delWait = true
        val failed = faults.delFailed.coerceIn(0, tracks.size)
        opts.log("lib delete ${if (album != null) "album" else "song"} ${tracks.size} tracks, $failed failing")
        val run = runs
        return Answer.Later(faults.delMs, now() + faults.delMs) {
            if (run != runs) return@Later libChanged()
            delWait = false
            delGuard = delGuard - tracks.takeLast(failed).map { it.id }
            if (failed == 0 || album != null) {
                delGone = delGone + tracks.dropLast(failed).map { it.id }
                delRescanAt = now() + faults.delRescanMs
            }
            Answer.Ok(LibDeleteReply((tracks.size - failed).toLong(), failed.toLong()).encode())
        }
    }

    private fun dropQueued(ids: Set<Long>) {
        mark()
        val cur = queue.getOrNull(slot)
        val before = queue.take(slot).count { it in ids }
        rowOf?.let { o ->
            val kept = o.filterIndexed { i, _ -> queue[i] !in ids }
            val rows = kept.sorted()
            rowOf = kept.mapTo(ArrayList()) { rows.binarySearch(it) }
        }
        arrange(queue.indices.filter { queue[it] !in ids })
        slot = (slot - before).coerceIn(0, maxOf(0, queue.size - 1))
        if (cur in ids) positionMs = 0
        positionAt = now()
        queueRev++
    }

    private fun bindDecline() {
        bindCoolUntil = now() + bindCoolMs
        bindCoolMs = minOf(bindCoolMs * 2, BIND_COOL_MAX_MS)
    }

    private fun bindAsk(out: Out): Answer {
        if (bonds) return when {
            Msg.BIND_ASK in faults.refuse || !bindPeer(out) -> Answer.Fail(Err.refused, "refused")
            !bonded(out) -> Answer.Fail(Err.busy, "busy")
            else -> Answer.Ok(BindAskReply(bindHeld!!.copyOf()).encode())
        }.also { opts.log("bind ask ${(it as? Answer.Fail)?.text ?: "allowed"}") }
        val answer = faults.bindAnswer
        if (Msg.BIND_ASK in faults.refuse || answer == "refused" || !bindPeer(out)) return Answer.Fail(Err.refused, "refused")
        if (bindOut != null || answer == "busy") return Answer.Fail(Err.busy, "busy")
        if (answer == "screen") return Answer.Fail(Err.busy, "screen off")
        if (answer == "cool" || now() < bindCoolUntil) return Answer.Fail(Err.refused, "declined")
        bindOut = out
        opts.log("bind ask open")
        return Answer.Later(faults.bindMs, now() + faults.bindMs) { if (bindOut === out) bindEnd(answer) else Answer.Fail(Err.refused, "declined") }
    }

    private fun bindEnd(answer: String): Answer {
        bindOut = null
        val a = when (answer) {
            "allow" -> {
                bindCoolMs = BIND_COOL_MS
                bindCoolUntil = Long.MIN_VALUE
                Answer.Ok(BindAskReply(bindMake()).encode())
            }
            "allowfail" -> {
                bindHeld = null
                Answer.Fail(Err.busy, "busy")
            }
            else -> {
                bindDecline()
                Answer.Fail(Err.refused, "declined")
            }
        }
        opts.log("bind ask ${if (a is Answer.Fail) a.text else "allowed"}")
        return a
    }

    private fun gate(type: Int, b: Node, out: Out): Answer.Fail? {
        val bit = when (type) {
            Msg.QP_GET, Msg.QP_PIN -> Feature.quickplay
            Msg.PL_EDIT -> Feature.playlistEdit
            Msg.TRACK_INFO -> Feature.trackInfo
            Msg.ACTION -> if (b.int(Tags.Action.cmd) == Enums.ActionCmd.heart) Feature.heartState else return null
            Msg.LIB_GET -> if (b.int(Tags.LibGet.view) == Enums.View.disliked) Feature.heartState else return null
            Msg.PKG_BEGIN, Msg.PKG_END -> Feature.playerPkg
            else -> return null
        }
        if (!both(out, bit)) return Answer.Fail(Err.unknown, "unknown")
        if (type != Msg.PL_EDIT || b.int(Tags.PlEdit.op) != Enums.PlOp.drop) return null
        if (!delBoth(out) || !bindPeer(out)) return notAllowed()
        if (bonds) return notAllowed().takeIf { !bonded(out) }
        val token = b.bytes(Tags.PlEdit.bindToken)
        val held = bindHeld
        if (token == null || held == null) return notAllowed()
        if (token.size != Proto.bindTokenBytes) return Answer.Fail(Err.badValue, "badValue")
        return if (MessageDigest.isEqual(token, held)) null else notAllowed()
    }

    private fun songItem(section: Int, t: Track) = QpItem(section, Enums.QpKind.song, t.title, java.lang.Long.toUnsignedString(t.id), t.id, 1, t.artist.ifEmpty { null })

    private fun albumItem(section: Int, a: List<Track>) =
        QpItem(section, Enums.QpKind.album, a[0].album, java.lang.Long.toUnsignedString(a[0].id), a[0].id, a.size.toLong(), a[0].albumArtist.ifEmpty { null })

    private fun pinItem(pin: Pair<Int, String>): QpItem? {
        val (kind, key) = pin
        return when (kind) {
            Enums.QpKind.song -> lib.byId[key.toULong().toLong()]?.let { songItem(Enums.QpSection.pins, it) }
            Enums.QpKind.album -> lib.albumNamed(key.substringBefore('\u0000'), key.substringAfter('\u0000'))?.let { albumItem(Enums.QpSection.pins, it) }
            else -> lib.artistTracks(key, byAlbum)?.takeIf { lib.artistName(key, byAlbum) == key }?.let { QpItem(Enums.QpSection.pins, kind, key, key, it[0].id, it.size.toLong()) }
        }
    }

    private fun pinKey(kind: Int, key: String): Pair<Int, String>? = when (kind) {
        Enums.QpKind.song -> key.toULongOrNull()?.toLong()?.takeIf { lib.byId[it]?.service == null && it in lib.byId }?.let { kind to java.lang.Long.toUnsignedString(it) }
        Enums.QpKind.album -> key.toULongOrNull()?.toLong()?.let { lib.albumAt(it) }?.let { kind to "${it[0].album}\u0000${it[0].albumArtist}" }
        Enums.QpKind.artist -> lib.artistName(key, byAlbum)?.let { kind to it }
        else -> null
    }

    private fun qpGet(b: Node, out: Out): Answer {
        val svc = svcBoth(linked[out] ?: 0L)
        val tiles = Tok.quickplay_tiles.toInt()
        val pinned = pins.mapNotNull { pinItem(it) }
        val near = (if (prefs[HISTORY] == "off") emptyList() else history).withIndex().mapNotNull { (i, id) -> lib.byId[id]?.takeIf { it.service == null || (svc && i < Tok.history_rows.toInt()) } }.take(tiles)
        val recent = near.map { t -> if (t.service == null) songItem(Enums.QpSection.history, t) else QpItem(Enums.QpSection.history, Enums.QpKind.service, t.title, artist = t.artist.ifEmpty { null }, service = t.service, serviceKey = t.serviceKey) }
        val fresh = lib.newest(tiles).map { albumItem(Enums.QpSection.newAlbums, it) }
        val items = pinned + recent + fresh
        val counts = listOf(pinned.size.toLong(), recent.size.toLong(), fresh.size.toLong())
        val offset = n(b.long(Tags.QpGet.offset), 0)
        if (offset > 0 && b.long(Tags.QpGet.rev) != qpRev) return Answer.Fail(Err.staleRev, "staleRev")
        if (offset > items.size) return Answer.Fail(Err.badValue, "badValue")
        val end = minOf(items.size, offset + n(b.long(Tags.QpGet.count), items.size.toLong()))
        val fixed = QpGetReply(qpRev, lib.snapRev, PageInfo(0, 0, false), emptyList(), counts = counts).encode().size + 8
        val k = PageInfo.fill(items.subList(offset, end).map { it.size }, 0, fixed, count = end - offset)
        val page = PageInfo(offset.toLong(), items.size.toLong(), offset + k < items.size)
        return Answer.Ok(QpGetReply(qpRev, lib.snapRev, page, items.subList(offset, offset + k), counts = counts).encode())
    }

    private fun qpPin(b: Node): Answer {
        val kind = b.int(Tags.QpPin.kind)
        val key = b.str(Tags.QpPin.key)
        val on = b.bool(Tags.QpPin.on)
        if (kind == null || key == null || on == null || kind == Enums.QpKind.service) return Answer.Fail(Err.badValue, "badValue")
        if (kind == Enums.QpKind.album && !on && b.long(Tags.QpPin.snapRev) != lib.snapRev) return Answer.Fail(Err.staleRev, "staleRev")
        val pin = pinKey(kind, key) ?: return Answer.Fail(Err.staleRev, "staleRev")
        val at = pins.indexOf(pin)
        if (on && at < 0 && pins.size >= QP_PIN_MAX) return Answer.Fail(Err.noSpace, "noSpace")
        val moved = on != (at >= 0)
        if (moved) {
            if (on) pins += pin else pins.removeAt(at)
            qpRev++
        }
        return Answer.Ok(QpPinReply(qpRev).encode(), state = moved)
    }

    private fun playService(b: Node, out: Out): Answer {
        val svc = b.str(Tags.Play.service)
        val key = b.long(Tags.Play.serviceKey)
        if (svc == null || key == null || b.longs(Tags.Play.track).isNotEmpty() || b.int(Tags.Play.view) != null) return Answer.Fail(Err.badValue, "badValue")
        if (!svcBoth(linked[out] ?: 0L)) return Answer.Fail(Err.notFound, "notFound")
        val t = history.mapNotNull { lib.byId[it] }.firstOrNull { it.service == svc && it.serviceKey == key } ?: return Answer.Fail(Err.notFound, "notFound")
        leaveBook()
        queue = mutableListOf(t.id)
        sleepEnd = false
        slot = 0
        rowOf = if (shuffle) mutableListOf(0) else null
        playing = true
        stopped = false
        playFresh = true
        positionMs = 0
        positionAt = now()
        queueRev++
        return changed()
    }

    private fun editView(view: Int, parent: String) = view == Enums.View.artistAlbums || view == Enums.View.artistSongs || view == Enums.View.albumTracks ||
        ((view == Enums.View.folders || view == Enums.View.genres) && parent.isNotEmpty())

    private fun editTracks(b: Node, out: Out): Pair<List<Long>, Answer.Fail?> {
        fun no(code: Int, text: String) = emptyList<Long>() to Answer.Fail(code, text)
        val ids = b.longs(Tags.PlEdit.track)
        if (ids.isNotEmpty()) {
            if (ids.size > Proto.playMaxTracks) return no(Err.tooBig, "tooBig")
            return if (ids.any { lib.byId[it]?.service != null || it !in lib.byId }) no(Err.staleRev, "staleRev") else ids to null
        }
        val view = b.int(Tags.PlEdit.view) ?: return no(Err.badValue, "badValue")
        val parent = b.str(Tags.PlEdit.parent) ?: ""
        if (view == Enums.View.artistSongs && !both(out, Feature.artistSongs)) return no(Err.badValue, "badValue")
        if (!editView(view, parent)) return no(Err.badValue, "badValue")
        revCode(b, Tags.PlEdit.libRev, Tags.PlEdit.snapRev, listView(view), true)?.let { return no(it, if (it == Err.staleRev) "staleRev" else "badValue") }
        val list = lib.tracksOf(view, parent, byAlbum) ?: return no(Err.staleRev, "staleRev")
        return if (list.isEmpty()) no(Err.badValue, "badValue") else list to null
    }

    private fun plEdit(b: Node, out: Out): Answer {
        val op = b.int(Tags.PlEdit.op) ?: return Answer.Fail(Err.badValue, "badValue")
        val source = b.str(Tags.PlEdit.source)
        val fav = b.bool(Tags.PlEdit.favorites) == true
        val ids = b.longs(Tags.PlEdit.track)
        val view = b.int(Tags.PlEdit.view) != null
        val step = b.int(Tags.PlEdit.step)
        val one = (source != null) != fav
        val rows = b.long(Tags.PlEdit.row) != null && ids.size == 1 && !view && b.long(Tags.PlEdit.libRev) != null
        val shape = when (op) {
            Enums.PlOp.add -> one && ids.isNotEmpty() != view
            Enums.PlOp.create -> source == null && !fav && if (opts.minor >= EMPTY_LIST_MINOR) !(ids.isNotEmpty() && view) else ids.isNotEmpty() != view
            Enums.PlOp.remove -> one && rows
            Enums.PlOp.move -> one && rows && (step == 1 || step == -1)
            Enums.PlOp.drop -> source != null && !fav && b.long(Tags.PlEdit.libRev) != null && b.long(Tags.PlEdit.bootId) != null
            else -> false
        }
        if (!shape) return Answer.Fail(Err.badValue, "badValue")
        if (!fav && listsOff) return Answer.Fail(Err.off, LISTS_OFF)
        if (op == Enums.PlOp.drop && b.long(Tags.PlEdit.bootId) != bootId) return libChanged()
        val add = op == Enums.PlOp.add || op == Enums.PlOp.create
        if (!add && b.long(Tags.PlEdit.libRev) != lib.rev) return Answer.Fail(Err.staleRev, "staleRev")
        val (tracks, fail) = if (add && (ids.isNotEmpty() || view || op == Enums.PlOp.add)) editTracks(b, out) else emptyList<Long>() to null
        if (fail != null) return fail
        if (!fav && op != Enums.PlOp.create) {
            if (lib.playlists.none { it.source == source }) return Answer.Fail(Err.staleRev, "staleRev")
            if (!writable(source)) return Answer.Fail(Err.refused, "refused")
        }
        val list = source.takeIf { !fav }
        val reply = when (op) {
            Enums.PlOp.add -> if (list == null) {
                if (tracks.any { it in lib.disliked }) heartsAt = now() + HEARTS_SETTLE_MS
                PlEditReply(lib.favor(tracks).toLong(), FAVORITES_NAME)
            } else {
                lib.append(list, tracks)
                PlEditReply(tracks.size.toLong(), lib.playlists.first { it.source == list }.name)
            }
            Enums.PlOp.create -> {
                val n = generateSequence(1) { it + 1 }.first { !lib.taken("playlist $it", "Playlists/playlist $it.m3u8") }
                lib.create("playlist $n", "Playlists/playlist $n.m3u8", tracks)
                PlEditReply(tracks.size.toLong(), "playlist $n", "Playlists/playlist $n.m3u8")
            }
            Enums.PlOp.drop -> {
                lib.delete(list!!)
                if (list in queueOrigins) {
                    queueOrigins.replaceAll { o -> o.takeIf { it != list } }
                    queueRev++
                }
                PlEditReply()
            }
            else -> {
                val cur = lib.rowsOf(list).orEmpty().toMutableList()
                val row = n(b.long(Tags.PlEdit.row), 0)
                if (row !in cur.indices || cur[row] != ids[0]) return Answer.Fail(Err.staleRev, "staleRev")
                val to = if (op == Enums.PlOp.move) row + step!! else row
                if (to !in cur.indices) return Answer.Fail(Err.badValue, "badValue")
                val moved = cur.removeAt(row)
                if (op == Enums.PlOp.move) cur.add(to, moved)
                lib.setRows(list, cur)
                PlEditReply(row = to.toLong().takeIf { op == Enums.PlOp.move })
            }
        }
        return Answer.Ok(reply.copy(libRev = lib.rev).encode(), state = true)
    }

    private fun trackInfo(b: Node): Answer {
        val id = b.long(Tags.TrackInfo.track) ?: return Answer.Fail(Err.badValue, "badValue")
        val t = lib.byId[id]?.takeIf { it.service == null } ?: return Answer.Fail(Err.staleRev, "staleRev")
        val lines = listOfNotNull(t.album.ifEmpty { null }, t.genre.ifEmpty { null }, "%d:%02d".format(t.durationMs / 60_000, t.durationMs / 1000 % 60))
        val path = (t.folder.split('/') + t.file).joinToString(" / ")
        return Answer.Ok(TrackInfoReply(lines + path, lines.size.toLong(), lib.snapRev).encode())
    }

    internal fun fold(name: String) = ArtKey.fold(name)

    private fun appSource(out: Out?) = allowed(Msg.IMG_BEGIN) && (faults.features ushr Groups.bit("imgSource")!!) and 1L == 1L &&
        out != null && ((linked[out] ?: 0L) ushr Groups.bit("imgSource")!!) and 1L == 1L

    private fun btPlaying() = playing && (output == Enums.Output.btHeadset || output == Enums.Output.phoneReceiver)

    private fun btEdge() {
        val p = push ?: return
        val o = pushOut ?: return
        if (p.full && !pushDropped && btPlaying()) {
            opts.log("source abort bluetooth name=${p.name} at=${p.data.size()}")
            abort(o, p, Enums.AbortCode.busy)
        }
    }

    fun rescan(next: Library?) = synchronized(lock) { replace(next, requeue = true) }

    private fun replace(next: Library?, requeue: Boolean) {
        scanStart()
        val old = lib
        if (next != null) {
            next.rev = old.rev
            next.snapRev = old.snapRev
            next.favorites += old.favorites.filter { it in next.byId }
            if (requeue) leaveBook()
            next.disliked += old.disliked.filter { it in next.byId }
            lib = next
            if (requeue) {
                queue = next.tracks.map { it.id }.toMutableList()
                rowOf = if (shuffle) queue.indices.toMutableList() else null
                slot = 0
                queueRev++
            }
        }
        lib.rev++
        lib.snapRev++
        qpRev++
        searched.clear()
        if (v19) prune()
    }

    private fun scanStart() {
        faults.scanMs?.let {
            scanFrom = now()
            scanUntil = scanFrom + it
        }
        faults.scanTicks?.let { scanLeft = it }
    }

    private fun scan() {
        scanStart()
        scanFailed = faults.scanFail
        if (scanFailed) return
        val next = rescanLib ?: return
        rescanArtDirs.removeFirstOrNull()?.let { artDir = it }
        if (rescanArtDirs.isEmpty()) rescanLib = null
        artIds.entries.removeAll { (key, id) -> key !in faults.artStale && pictureId(key) != id }
        artRebuildAt = faults.artRebuildMs?.let { now() + it }
        if (lib.tracks.isEmpty() && reading()) {
            scanNext = next
        } else {
            replace(next, requeue = queue.any { it !in next.byId })
            artPend(now())
        }
    }

    private fun artPend(at: Long) {
        faults.artPendingMs?.let { artUntil = at + it }
    }

    private fun artMoved(what: String, out: Out) {
        lib.rev++
        lib.snapRev++
        opts.log("$what rev=${lib.rev} snapRev=${lib.snapRev}")
        send(out, Msg.STATE, state(out = out))
    }

    private fun prune() {
        val keep = lib.rows(Enums.View.artists, "").orEmpty().mapTo(HashSet()) { fold(it.name ?: "") }
        val joined = lib.tracks.filter { it.artists.size > 1 && !it.albumFixed }.mapTo(HashSet()) { fold(it.artists.joinToString(", ")) }
        val gone = images.entries.filter { (k, v) -> v.name.isNotBlank() && k !in keep && (v.origins == LIBRARY || (v.origins == 0 && k in joined)) }
        for ((k, v) in gone) {
            images.remove(k)
            opts.imgDir?.let { dir -> if (images.values.none { it.crc == v.crc }) File(dir, "%08x.jpg".format(v.crc)).delete() }
            opts.log("pruned name=${v.name}")
        }
        if (gone.isNotEmpty()) artRev++
    }

    private fun originBit(b: Node, tag: Int): Int = when (b.int(tag)) {
        null -> 0
        Enums.ImgOrigin.phone -> PHONE
        else -> LIBRARY
    }

    private fun origins(bits: Int) = listOfNotNull(Enums.ImgOrigin.library.takeIf { bits and LIBRARY != 0 }, Enums.ImgOrigin.phone.takeIf { bits and PHONE != 0 })

    private fun crc(b: ByteArray, n: Int = b.size) = CRC32().apply { update(b, 0, n) }.value

    private val chunk = Proto.maxPayload - Proto.imgDataReserve

    private fun abort(out: Out, p: Partial, code: Int) {
        send(out, Msg.IMG_ABORT, ImgAbort(p.name, p.data.size().toLong(), code).encode())
        pushDropped = true
    }

    private fun imgBegin(b: Node, out: Out): Answer {
        val name = b.str(Tags.ImgBegin.name)?.takeIf { it.isNotBlank() } ?: return Answer.Fail(Err.badValue, "no name")
        val total = b.long(Tags.ImgBegin.total) ?: return Answer.Fail(Err.badValue, "no total")
        val sum = b.long(Tags.ImgBegin.crc) ?: return Answer.Fail(Err.badValue, "no crc")
        val w = b.int(Tags.ImgBegin.w)
        val h = b.int(Tags.ImgBegin.h)
        if (b.int(Tags.ImgBegin.kind) != Enums.ImgKind.artist) return Answer.Fail(Err.badValue, "bad kind")
        val full = b.bool(Tags.ImgBegin.full) == true
        val key = fold(name)
        val meta = Meta(b.bool(Tags.ImgBegin.wrongArtist), b.str(Tags.ImgBegin.source), b.str(Tags.ImgBegin.credit))
        val fx = b.int(Tags.ImgBegin.focusX)
        val fy = b.int(Tags.ImgBegin.focusY)
        val was = showing(key)
        if (full) {
            if (!appSource(out)) return Answer.Fail(Err.badValue, "bad value")
            artBusy(Msg.IMG_BEGIN)?.let {
                push?.let { q -> if (!pushDropped) abort(out, q, Enums.AbortCode.superseded) }
                push = null
                return it
            }
            if (total > Proto.imgSrcMaxBytes) return Answer.Fail(Err.tooBig, "too big")
            if (w == null || h == null || w !in 1..Proto.imgSrcMaxSide || h !in 1..Proto.imgSrcMaxSide) return Answer.Fail(Err.badValue, "bad value")
            if ((fx == null) != (fy == null)) return Answer.Fail(Err.badValue, "bad value")
            val focus = if (fx != null && fy != null) fx to fy else null
            srcs[key]?.takeIf { it.crc == sum && it.bytes.size.toLong() == total }?.let {
                it.aside = false
                it.demoted = false
                it.meta = meta
                it.focus = focus
                push?.let { q -> if (!pushDropped) abort(out, q, Enums.AbortCode.superseded) }
                push = null
                opts.log("source rearm name=$name")
                if (showing(key) != was) artRev++
                return Answer.Ok(ImgBeginReply(total, sum).encode())
            }
            if (btPlaying()) return Answer.Fail(Err.busy, "busy")
            if (faults.srcNoSpace) return Answer.Fail(Err.noSpace, "no space")
        } else {
            if (total > Proto.imgMaxBytes) return Answer.Fail(Err.tooBig, "too big")
            if (w != board.backdropW || h != board.backdropH) return Answer.Fail(Err.badValue, "wrong size")
        }
        push?.let { if (!pushDropped) abort(out, it, Enums.AbortCode.superseded) }
        val bit = if (v19) originBit(b, Tags.ImgBegin.origin) else 0
        val origin = b.int(Tags.ImgBegin.origin)
        opts.log("begin name=$name origin=${origin?.let { Enums.ImgOrigin.names[it] } ?: ""}")
        images[key]?.let { it.origins = it.origins or bit }
        images[key]?.takeIf { !full }?.let { if (it.crc == sum && it.size == total) {
            srcs[key]?.let { s -> if (!s.aside) {
                s.aside = true
                opts.log("source aside name=${s.name}")
            } }
            if (it.meta != meta) {
                it.meta = meta
                opts.log("meta name=${it.name} ${line(meta)}")
            }
            if (showing(key) != was) artRev++
            push = null
            return Answer.Ok(ImgBeginReply(total, sum).encode())
        } }
        val kept = partials[key]?.takeIf { it.name == name && it.total == total && it.crc == sum && it.w == w && it.h == h && it.full == full }
        val p = kept ?: Partial(name, total, sum, w ?: 0, h ?: 0, full = full).also { partials[key] = it }
        if (full) p.focus = if (fx != null && fy != null) fx to fy else null
        p.origins = p.origins or bit
        val whole = p.data.size() / chunk * chunk
        if (whole != p.data.size()) {
            val bytes = p.data.toByteArray().copyOf(whole)
            p.data.reset()
            p.data.write(bytes)
        }
        push = p
        pushOut = out
        pushMbid = b.str(Tags.ImgBegin.mbid)
        pushMeta = meta
        pushDropped = false
        val bytes = p.data.toByteArray()
        return Answer.Ok(ImgBeginReply(bytes.size.toLong(), if (bytes.isEmpty()) 0 else crc(bytes)).encode())
    }

    private fun duringStream() {
        if (!stream.streaming()) return
        opts.log("img during stream")
    }

    fun imgData(b: Node, out: Out) = synchronized(lock) {
        cardEdge()
        duringStream()
        val p = push ?: return@synchronized
        if (pushDropped) return@synchronized
        val off = b.long(Tags.ImgData.offset) ?: return@synchronized abort(out, p, Enums.AbortCode.badValue)
        val data = b.bytes(Tags.ImgData.`data`) ?: return@synchronized abort(out, p, Enums.AbortCode.badValue)
        if (off == 0L && p.data.size() > 0) p.data.reset()
        if (off != p.data.size().toLong()) return@synchronized abort(out, p, Enums.AbortCode.offsetMismatch)
        if (off + data.size > p.total) return@synchronized abort(out, p, Enums.AbortCode.badValue)
        p.data.write(data)
        (faults.cardRun?.start as? CardRun.Start.Img)?.let { if (p.data.size() >= it.bytes) cardStart(now()) }
        cardEdge()
        if (pushDropped) return@synchronized
        val at = faults.abortAt
        if (at != null && !abortFired && p.data.size() >= at) {
            abortFired = true
            abort(out, p, faults.abortCode)
        }
    }

    private fun endSource(p: Partial, key: String, bytes: ByteArray): Answer {
        val i = SourceJpeg.read(bytes)
        if (i == null || !i.baseline || !i.upright || i.w != p.w || i.h != p.h) {
            partials.remove(key)
            opts.log("source refused name=${p.name} not baseline")
            return Answer.Fail(Err.badValue, "bad value")
        }
        if (srcRefused < faults.srcRefuse) {
            srcRefused++
            partials.remove(key)
            opts.log("source refused name=${p.name} fault")
            return Answer.Fail(Err.badValue, "bad value")
        }
        partials.remove(key)
        val old = images[key]
        val failed = key in faults.srcFail
        if (!failed) images.remove(key)
        srcs[key] = Src(p.name, pushMbid, p.crc, bytes, p.w, p.h, false, pushMeta, p.focus, opts.wall() / 1000, (srcs[key]?.origins ?: old?.origins ?: 0) or p.origins, failed, made = madeNow())
        artStored()
        opts.log("stored source name=${p.name} ${p.w}x${p.h} bytes=${bytes.size} focus=${p.focus?.let { "${it.first},${it.second}" } ?: "none"}")
        return Answer.Ok()
    }

    private fun imgEnd(b: Node): Answer {
        val p = push ?: return Answer.Fail(Err.badValue, "no push")
        if (pushDropped) return Answer.Fail(Err.refused, "aborted")
        val sum = b.long(Tags.ImgEnd.crc)
        val bytes = p.data.toByteArray()
        if (bytes.size.toLong() != p.total) return Answer.Fail(Err.badValue, "short")
        val key = fold(p.name)
        push = null
        if (sum != p.crc || crc(bytes) != p.crc) {
            partials.remove(key)
            return Answer.Fail(Err.crc, "crc")
        }
        if (p.full) return endSource(p, key, bytes)
        if (!Jpeg.baseline(bytes, p.w, p.h)) {
            partials.remove(key)
            return Answer.Fail(Err.badValue, "not baseline or wrong size")
        }
        partials.remove(key)
        srcs[key]?.let { s -> if (!s.aside) {
            s.aside = true
            opts.log("source aside name=${s.name}")
        } }
        images[key] = Stored(p.name, pushMbid, p.crc, bytes, ++storeClock, pushMeta, (images[key]?.origins ?: 0) or p.origins, opts.wall() / 1000)
        evict(key)
        artStored()
        opts.imgDir?.let { dir ->
            val f = File(dir.apply { mkdirs() }, "%08x.jpg".format(p.crc))
            f.writeBytes(bytes)
            opts.log("stored name=${p.name} mbid=${pushMbid ?: ""} ${p.w}x${p.h} bytes=${bytes.size} ${line(pushMeta)} file=${f.path}")
        }
        return Answer.Ok()
    }

    private fun line(m: Meta) = "wrong=${if (m.wrong == true) 1 else 0} source=${m.source ?: ""} credit=${m.credit ?: ""}"

    private fun bytes() = images.values.sumOf { it.size }

    private fun evict(keep: String) {
        while (bytes() > opts.imgCap) {
            val old = images.entries.filter { it.key != keep }.minByOrNull { it.value.at } ?: return
            images.remove(old.key)
            opts.log("evicted name=${old.value.name}")
        }
    }

    private fun imgList(b: Node, out: Out?): Answer {
        artBusy(Msg.IMG_LIST)?.let { return it }
        val src = appSource(out)
        val hidden = if (both(out, Feature.fetchShare)) emptySet<String>() else images.keys.filterTo(HashSet()) { unitPhoto(it) }
        val hiddenBytes = hidden.sumOf { images.getValue(it).size }
        val keys = images.keys + srcs.keys - hidden
        val prov = { k: String -> if (unitPhoto(k)) Enums.ProvBy.unit else null }
        val all = if (!src) keys.map { k ->
            val i = images[k]
            val s = srcs[k]
            ImgEntry(i?.name ?: s!!.name, i?.mbid ?: s?.mbid, if (v19) origins((i?.origins ?: 0) or (s?.origins ?: 0)) else emptyList(), by = prov(k))
        } else keys.map { k ->
            val i = images[k]
            val s = srcs[k]
            val shows = s?.shows == true
            ImgEntry(
                s?.name ?: i!!.name, s?.mbid ?: i?.mbid, origins((i?.origins ?: 0) or (s?.origins ?: 0)),
                shows, s?.shownS ?: i?.shownS, if (shows) s!!.crc else i?.crc, s?.takeIf { !it.shows }?.crc,
                s?.made?.takeIf { both(out, Feature.srcMade) && it in SRC_MADE_FROM_S..0xFFFFFFFFL }, prov(k),
            )
        }
        val offset = n(b.long(Tags.ImgList.offset), 0).coerceAtMost(all.size)
        val count = n(b.long(Tags.ImgList.count), 100)
        val size = if (!v11) null else (if (src) bytes() + srcs.values.sumOf { it.bytes.size.toLong() } else bytes()) - hiddenBytes
        val room = if (src) faults.srcRoom else null
        val cap = if (!v11) null else if (src) size!! + maxOf(room!!, opts.imgCap - bytes()) else opts.imgCap - hiddenBytes
        val fixed = ImgListReply(PageInfo(0, 0, false), emptyList(), size, cap, room).encode().size + 8
        val n = PageInfo.fill(all.map { it.size }, offset, fixed, count = count)
        return Answer.Ok(ImgListReply(PageInfo(offset.toLong(), all.size.toLong(), offset + n < all.size), all.subList(offset, offset + n), size, cap, room).encode())
    }

    private fun imgDel(b: Node): Answer {
        val name = b.str(Tags.ImgDel.name) ?: return Answer.Fail(Err.badValue, "no name")
        artBusy(Msg.IMG_DEL)?.let { return it }
        val gone = srcs.remove(fold(name))
        val old = images.remove(fold(name))
        if (gone != null || old != null) artRev++
        if (old == null && gone != null) {
            opts.log("deleted name=$name")
            return Answer.Ok()
        }
        if (old == null) {
            opts.log("absent name=$name")
            return Answer.Ok()
        }
        opts.imgDir?.let { dir -> if (images.values.none { it.crc == old.crc }) File(dir, "%08x.jpg".format(old.crc)).delete() }
        opts.log("deleted name=$name")
        return Answer.Ok()
    }

    private fun imgTag(b: Node): Answer {
        val name = b.str(Tags.ImgTag.name)?.takeIf { it.isNotEmpty() }
        if (name == null || b.int(Tags.ImgTag.origin) == null) return Answer.Fail(Err.badValue, "bad value")
        if (opts.minor >= PHONE_TAG_MINOR && originBit(b, Tags.ImgTag.origin) == PHONE && fold(name) in heldNames()) return Answer.Fail(Err.refused, "refused").also { opts.log("tag refused name=$name") }
        artBusy(Msg.IMG_TAG)?.let { return it }
        val s = images[fold(name)] ?: return Answer.Fail(Err.notFound, "not found").also { opts.log("tag absent name=$name") }
        val had = s.origins or (srcs[fold(name)]?.origins ?: 0)
        s.origins = s.origins or originBit(b, Tags.ImgTag.origin)
        if (had or s.origins != had) artRev++
        opts.log("tag name=$name origin=${Enums.ImgOrigin.names[b.int(Tags.ImgTag.origin)]}")
        return Answer.Ok()
    }

    private fun heldNames(): Set<String> = lib.rows(Enums.View.artists, "").orEmpty().mapTo(HashSet()) { fold(it.name ?: "") }

    private fun artGet(b: Node, out: Out): Answer {
        val track = b.long(Tags.ArtGet.track) ?: return Answer.Fail(Err.badValue, "no track")
        val px = b.int(Tags.ArtGet.px) ?: return Answer.Fail(Err.badValue, "no px")
        return artGet(track, px, b.long(Tags.ArtGet.offset) ?: 0, b.long(Tags.ArtGet.have), out)
    }

    private fun artGet(track: Long, px: Int, offset: Long, have: Long?, out: Out): Answer {
        if (track == 0L) return phoneArt(px, offset, have, out)
        if (track !in lib.byId) return Answer.Fail(Err.staleRev, "stale rev")
        val s = px.coerceIn(Proto.artMinPx, Proto.artMaxPx)
        encoded()
        artCache?.takeIf { it.track == track && it.px == s && it.rev == lib.snapRev }?.let { return serve(it.art, track, px, s, offset, have, out) }
        val ms = faults.artMs ?: return encode(track, s)?.let { a ->
            artCache = Cached(track, s, lib.snapRev, a)
            serve(a, track, px, s, offset, have, out)
        } ?: Answer.Fail(Err.notFound, "not found")
        val cover = coverFile(track) != null
        if (!cover && encodes.isEmpty()) return Answer.Fail(Err.notFound, "not found")
        val now = now()
        val e = Encode(track, s, lib.snapRev, maxOf(now, encodeFree) + if (cover) ms else 0L, cover)
        encodeFree = e.end
        encodes += e
        opts.log("art queued ${java.lang.Long.toUnsignedString(track)} depth ${encodes.size}")
        val at = minOf(e.end, now + Proto.requestTimeoutMs)
        return Answer.Later(at - now, at) {
            encoded()
            if (!e.done) Answer.Fail(Err.busy, "busy") else e.art?.let { serve(it, track, px, s, offset, have, out) } ?: Answer.Fail(Err.notFound, "not found")
        }
    }

    private fun encoded() {
        val now = now()
        while (encodes.firstOrNull()?.let { it.end <= now } == true) {
            val e = encodes.removeFirst()
            e.art = if (e.cover) encode(e.track, e.px) else null
            e.done = true
            e.art?.let { artCache = Cached(e.track, e.px, e.rev, it) }
            opts.log("art encoded ${java.lang.Long.toUnsignedString(e.track)}")
        }
    }

    private fun phoneArt(px: Int, offset: Long, have: Long?, out: Out): Answer {
        if (stream.current() == null) return Answer.Fail(Err.staleRev, "stale rev")
        val c = stream.cover() ?: return Answer.Fail(Err.notFound, "no art")
        return serve(Art(c.crc, c.w, c.h, c.bytes), 0L, px, px, offset, have, out)
    }

    private fun serve(a: Art, track: Long, px: Int, s: Int, offset: Long, have: Long?, out: Out): Answer {
        val art = if (offset == 0L && both(out, Feature.artId)) replyId(track) else null
        if (offset == 0L && have == a.crc) {
            opts.log("art have track=$track px=$s")
            return Answer.Ok(ArtGetReply(a.crc, a.bytes.size.toLong(), a.w, a.h, 0, null, art).encode())
        }
        if (offset > 0 && have != null && have != a.crc) {
            opts.log("art restart track=$track px=$s")
            return serve(a, track, px, s, 0, null, out)
        }
        if (offset !in 0..a.bytes.size.toLong()) return Answer.Fail(Err.badValue, "bad offset")
        val end = minOf(a.bytes.size.toLong(), offset + Proto.artChunk)
        val data = a.bytes.copyOfRange(offset.toInt(), end.toInt())
        opts.log("art get track=$track px=$s offset=$offset bytes=${data.size} total=${a.bytes.size}")
        return Answer.Ok(
            if (offset == 0L) ArtGetReply(a.crc, a.bytes.size.toLong(), a.w, a.h, 0, data, art).encode()
            else ArtGetReply(null, null, null, null, offset, data).encode(),
        )
    }

    private fun coverKey(track: Long): String? = lib.albumKey(track)?.let { faults.artFallback[it] ?: it }

    private fun coverFile(track: Long): File? = coverKey(track)?.let { pictureFile(it) }

    private fun pictureFile(key: String): File? = artDir?.let { File(it, "$key.jpg") }?.takeIf { it.isFile }

    private fun pictureId(key: String): Long? {
        val f = pictureFile(faults.artSameId[key] ?: key) ?: return null
        val sum = MessageDigest.getInstance("MD5").digest(f.readBytes())
        return (7 downTo 0).fold(0L) { id, i -> (id shl 8) or (sum[i].toLong() and 0xFF) }.takeIf { it != 0L } ?: 1L
    }

    private fun artId(key: String): Long? = artIds[key] ?: if (artUntil != null) null else pictureId(key)?.also {
        artIds[key] = it
        opts.log("art id $key ${java.lang.Long.toHexString(it)}")
    }

    private fun replyId(track: Long): Long? = if (lib.albumKey(track) in faults.artUnbound) null else coverKey(track)?.let { artId(it) }

    private fun encode(track: Long, px: Int): Art? {
        val f = coverFile(track) ?: return null
        val src = ImageIO.read(ByteArrayInputStream(f.readBytes())) ?: return null
        val side = minOf(src.width, src.height)
        val s = minOf(px, side)
        val out = BufferedImage(s, s, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        g.drawImage(src, 0, 0, s, s, x, y, x + side, y + side, null)
        g.dispose()
        val bytes = ByteArrayOutputStream()
        val w = ImageIO.getImageWritersByFormatName("jpeg").next()
        ImageIO.createImageOutputStream(bytes).use { ios ->
            w.output = ios
            val p = w.defaultWriteParam
            p.compressionMode = ImageWriteParam.MODE_EXPLICIT
            p.compressionQuality = ART_QUALITY
            w.write(null, IIOImage(out, null, null), p)
        }
        w.dispose()
        val jpeg = bytes.toByteArray()
        return Art(crc(jpeg), s, s, jpeg)
    }

    private fun srcBad(src: Int?) = opts.minor >= SRC_MINOR && src != null && src !in Enums.FetchSrc.names

    private fun lrcPut(b: Node, out: Out): Answer {
        val src = b.int(Tags.LrcPut.src)
        if (srcBad(src)) return Answer.Fail(Err.badValue, "bad value")
        val track = b.long(Tags.LrcPut.track) ?: return Answer.Fail(Err.badValue, "no track")
        if (b.long(Tags.LrcPut.libRev) == null && (!v13 || b.long(Tags.LrcPut.snapRev) == null)) return Answer.Fail(Err.badValue, "no rev")
        revCode(b, Tags.LrcPut.libRev, Tags.LrcPut.snapRev, false, true)?.let { return revFail(it) }
        if (track !in lib.byId) return Answer.Fail(Err.staleRev, "stale rev")
        val text = b.bytes(Tags.LrcPut.text) ?: return Answer.Fail(Err.badValue, "no text")
        if (text.size > Proto.lrcMaxBytes) return Answer.Fail(Err.tooBig, "too big")
        if (b.long(Tags.LrcPut.crc) != crc(text)) return Answer.Fail(Err.crc, "crc")
        return stored(track, text, src, out)
    }

    private fun lrcDoc(b: Node, out: Out): Answer {
        if (!both(out, Feature.lyricsSyl)) return Answer.Fail(Err.refused, "refused")
        val src = b.int(Tags.LrcDoc.src)
        if (srcBad(src)) return Answer.Fail(Err.badValue, "bad value")
        val track = b.long(Tags.LrcDoc.track) ?: return Answer.Fail(Err.badValue, "no track")
        val data = b.bytes(Tags.LrcDoc.data) ?: return Answer.Fail(Err.badValue, "no data")
        if (b.long(Tags.LrcDoc.libRev) == null && b.long(Tags.LrcDoc.snapRev) == null) return Answer.Fail(Err.badValue, "no rev")
        val sum = b.long(Tags.LrcDoc.crc) ?: return Answer.Fail(Err.badValue, "no crc")
        val raw = b.long(Tags.LrcDoc.rawBytes) ?: return Answer.Fail(Err.badValue, "no raw bytes")
        if (raw > Proto.lrcDocMaxBytes || data.size > Proto.lrcDocMaxZ) return Answer.Fail(Err.tooBig, "too big")
        revCode(b, Tags.LrcDoc.libRev, Tags.LrcDoc.snapRev, false, true)?.let { return revFail(it) }
        if (track !in lib.byId) return Answer.Fail(Err.staleRev, "stale rev")
        val text = inflate(data, raw.toInt()) ?: return Answer.Fail(Err.badValue, "bad value")
        if (crc(text) != sum) return Answer.Fail(Err.crc, "crc")
        opts.log("lrc doc track=${java.lang.Long.toUnsignedString(track)} raw=${text.size} data=${data.size}")
        return stored(track, text, src, out)
    }

    private fun inflate(data: ByteArray, raw: Int): ByteArray? {
        val f = Inflater()
        try {
            f.setInput(data)
            val out = ByteArray(raw)
            var n = 0
            while (n < raw) {
                val k = f.inflate(out, n, raw - n)
                if (k == 0 && (f.finished() || f.needsInput() || f.needsDictionary())) return null
                n += k
            }
            return out.takeIf { f.inflate(ByteArray(1)) == 0 && f.finished() && f.remaining == 0 }
        } catch (_: DataFormatException) {
            return null
        } finally {
            f.end()
        }
    }

    private fun stored(track: Long, text: ByteArray, src: Int?, out: Out): Answer {
        val by = src?.takeIf { opts.minor >= SRC_MINOR }
        val from = by?.let { Enums.FetchSrc.names[it] }
        if (from != null && "[funeos:$from]\n".length + text.size > Proto.lrcDocMaxBytes) return Answer.Fail(Err.tooBig, "too big")
        val parsed = Lyr.parse(text)
        val synced = parsed?.kind == Enums.LyricsKind.synced
        if (!synced && !v14) return Answer.Fail(Err.badValue, "not synced lrc")
        if (Lrc.parse(text).cut) return Answer.Fail(Err.tooBig, "too big")
        if (parsed == null) return Answer.Fail(Err.badValue, "empty")
        if (!synced && hasSynced(track)) return Answer.Fail(Err.refused, "refused")
        val was = phone[track]?.let { Lyr.parse(it) }
        if (synced && was != null && parsed.level < was.level) return Answer.Fail(Err.refused, "refused")
        opts.lrcDir?.let { File(it.apply { mkdirs() }, "${java.lang.Long.toUnsignedString(track)}.lrc").writeBytes(text) }
        val own = lib.byId.getValue(track).title in faults.lrcOwn
        if (!own) lyrs[track] = parsed
        val same = phone[track]?.contentEquals(text) == true && lrcSrc(track) == by
        phone[track] = text
        lrcSrcs[track] = by
        opts.log("stored lrc track=${java.lang.Long.toUnsignedString(track)} bytes=${text.size} kind=${if (synced) "synced" else "plain"}")
        if (opts.minor >= SRC_MINOR) opts.log("lrc src track=${java.lang.Long.toUnsignedString(track)} src ${from ?: "none"}")
        if (both(out, Feature.lyricsSyl) && opts.minor >= 15) storeLevel(track)?.let { opts.log("lrc reply track=${java.lang.Long.toUnsignedString(track)} syl=$it") }
        if (own) opts.log("lrc put track=${java.lang.Long.toUnsignedString(track)} not served")
        if (!same && offsets.remove(track) != null) opts.log("lyr offset reset track=${java.lang.Long.toUnsignedString(track)}")
        return Answer.Ok(lrcFlags(track, both(out, Feature.lyricsSyl)), state = queue.getOrNull(slot) == track)
    }

    private fun lrcFlags(track: Long, syl: Boolean = false) = if (opts.minor >= 15) LrcReply(hasSynced(track), hasPlain(track), if (syl) storeLevel(track) else null).encode() else ByteArray(0)

    private fun lrcDel(b: Node): Answer {
        val track = b.long(Tags.LrcDel.track) ?: return Answer.Fail(Err.badValue, "no track")
        val id = java.lang.Long.toUnsignedString(track)
        if (faults.delUntagged) {
            opts.log("lrc del untagged track=$id")
            return Answer.Ok()
        }
        opts.lrcDir?.let { File(it, "$id.lrc").delete() }
        phone.remove(track)
        lrcSrcs[track] = null
        if (faults.delBeside) {
            opts.log("lrc del track=$id beside")
            return Answer.Ok(lrcFlags(track))
        }
        val had = lyrs.remove(track) != null
        opts.log("lrc del track=$id had=$had")
        return Answer.Ok(lrcFlags(track), state = had && queue.getOrNull(slot) == track)
    }

    private fun lyrGet(b: Node, out: Out): Answer {
        val track = b.long(Tags.LyrGet.track) ?: return Answer.Fail(Err.badValue, "no track")
        if (track !in lib.byId) return Answer.Fail(Err.staleRev, "stale rev")
        if (faults.lyrGetAbsent) return Answer.Fail(Err.notFound, "not found")
        val l = served(track) ?: return Answer.Fail(Err.notFound, "not found")
        val offset = b.long(Tags.LyrGet.offset) ?: 0
        val have = b.long(Tags.LyrGet.have)
        val syl = both(out, Feature.lyricsSyl)
        val full = b.long(Tags.LyrGet.haveFull)?.takeIf { syl }
        val id = java.lang.Long.toUnsignedString(track)
        val ms = offsetTag(track)
        if (offset == 0L && (if (full != null) full == l.crcFull else have == l.crc)) {
            opts.log("lyr have track=$id")
            return Answer.Ok(LyrGetReply(l.crc, l.kind, l.lines.size.toLong(), 0, false, emptyList(), ms, l.crcFull.takeIf { syl }).encode())
        }
        if (offset > 0 && (if (full != null) full != l.crcFull else have != null && have != l.crc)) {
            opts.log("lyr restart track=$id")
            return lyrPage(id, l, 0, ms, syl)
        }
        if (offset >= l.lines.size) return Answer.Fail(Err.badValue, "offset over total")
        return lyrPage(id, l, offset.toInt(), ms, syl)
    }

    private fun lyrOffset(b: Node): Answer {
        val track = b.long(Tags.LyrOffset.track) ?: return Answer.Fail(Err.badValue, "no track")
        val ms = b.int(Tags.LyrOffset.ms)
        if (ms != null && ms !in -Proto.lyrOffsetMaxMs..Proto.lyrOffsetMaxMs) return Answer.Fail(Err.badValue, "out of range")
        if (lib.tracks.isEmpty()) return Answer.Fail(Err.noLibrary, "no library")
        if (track !in lib.byId) return Answer.Fail(Err.staleRev, "stale rev")
        val id = java.lang.Long.toUnsignedString(track)
        val old = offsets[track] ?: 0
        if (ms == null) {
            opts.log("lyr offset read track=$id ms=$old")
            return Answer.Ok(LyrOffsetReply(old).encode())
        }
        if (ms == 0) offsets.remove(track) else offsets[track] = ms
        opts.log("lyr offset set track=$id ms=$ms")
        return Answer.Ok(LyrOffsetReply(ms).encode(), state = ms != old && queue.getOrNull(slot) == track)
    }

    private fun fetchSkip(b: Node, out: Out): Answer {
        if (!both(out, Feature.fetchShare)) return Answer.Fail(Err.refused, "refused")
        val tracks = b.longs(Tags.FetchSkip.track)
        val gives = b.nodes(Tags.FetchSkip.give)
        if (gives.size > Proto.fetchGiveMax || tracks.size + b.strs(Tags.FetchSkip.name).size + b.strs(Tags.FetchSkip.album).size > Proto.fetchAskMax) return Answer.Fail(Err.tooBig, "too big")
        val need = tracks.isNotEmpty() || gives.any { it.int(Tags.SkipRec.kind) == Enums.FetchKind.lyrics }
        if (need) revCode(b, Tags.FetchSkip.libRev, Tags.FetchSkip.snapRev, false, true)?.let { return revFail(it) }
        if (lib.tracks.isEmpty()) return Answer.Fail(Err.noLibrary, "no library")
        val recs = tracks.mapNotNull { lib.byId[it] }.flatMap { fetchRecs(it) }
        opts.log("fetch skip asks=${tracks.joinToString(",") { java.lang.Long.toUnsignedString(it) }} skips=${recs.joinToString(" ") { "${Enums.FetchSrc.names[it.src]}:${java.lang.Long.toUnsignedString(it.req ?: 0)}" }}")
        return Answer.Ok(FetchSkipReply(gives.count { it.long(Tags.SkipRec.track) in lib.byId }.toLong(), recs).encode())
    }

    private fun lyrPage(id: String, l: Lyr, at: Int, ms: Int?, syl: Boolean): Answer {
        val recs = if (syl) l.records else l.lines
        recs.firstOrNull { it.size > Proto.lyrRecMax }?.let {
            opts.log("lyr record over ${Proto.lyrRecMax} track=$id bytes=${it.size}")
            return Answer.Fail(Err.badValue, "bad value")
        }
        val total = recs.size.toLong()
        val head = if (at == 0) LyrGetReply(l.crc, l.kind, total, 0, true, emptyList(), ms, l.crcFull.takeIf { syl }) else LyrGetReply(null, null, null, at.toLong(), true, emptyList())
        val n = PageInfo.fill(recs.map { it.size }, at, head.encode().size)
        val more = at + n < recs.size
        opts.log("lyr get track=$id offset=$at lines=$n total=$total")
        return Answer.Ok(head.copy(more = more, lines = recs.subList(at, at + n)).encode())
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun updName() = when (board.name) {
        "v1" -> "v1.upt"
        "r1" -> "r1.upt"
        "a105" -> "a105.upt"
        else -> if (inside) "${board.name}.upg" else "update.upt"
    }

    private fun copying() = partCopy?.let { now() < it.until } == true

    private fun copyBusy(inf: File, want: String, resumed: Boolean, out: Out): Answer.Fail? {
        if (partCopy == null && resumed && opts.minor >= COPY_MINOR) faults.copyMs?.let { partCopy = PartCopy(inf, want, now() + it) }
        val c = partCopy?.takeIf { copying() } ?: return null
        if (c.inf != inf || c.want != want) {
            copyWait -= out
            return Answer.Fail(Err.busy, "busy")
        }
        copyWait += out
        return Answer.Fail(Err.busy, PREPARING, copy = true)
    }

    private fun updBegin(b: Node, out: Out): Answer {
        val dir = opts.updDir ?: return Answer.Fail(Err.refused, "no update dir")
        val name = b.str(Tags.UpdBegin.board) ?: return Answer.Fail(Err.badValue, "no board")
        val size = b.long(Tags.UpdBegin.size) ?: return Answer.Fail(Err.badValue, "no size")
        val md5 = b.str(Tags.UpdBegin.md5)?.lowercase()?.takeIf { MD5.matches(it) } ?: return Answer.Fail(Err.badValue, "bad md5")
        if (name != board.name) return Answer.Fail(Err.badValue, "wrong board")
        val signed = (faults.features ushr Groups.bit("updSig")!!) and 1L == 1L
        val sig = b.bytes(Tags.UpdBegin.sig)?.takeIf { signed }
        val st = sig?.let { FwStatement.parse(it) }
        if (size > 0xFFFFFFFFL) return Answer.Fail(Err.badValue, "size")
        if (signed) {
            val why = when {
                sig == null || sig.isEmpty() -> "unsigned"
                st == null -> "signature"
                opts.updKeys?.contains(st.keyId) == false -> "key"
                st.board != board.name -> "board"
                st.size != size -> "size"
                else -> null
            }
            if (why != null) return Answer.Fail(Err.badSignature, why)
        }
        if (batteryLow()) {
            opts.log("upd begin size=$size refused ${Err.names[Err.refused]} ${batteryWhy()}")
            return Answer.Fail(Err.refused, batteryWhy())
        }
        val other = File(dir, if (board.name == "ap80") "ap80.upt" else "update.upt")
        if (!inside && other.exists()) return Answer.Fail(Err.badValue, "remove ${other.name}")
        if (st != null) {
            faults.sigBad?.let { text -> if (faults.sigBadLeft.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) return Answer.Fail(Err.badSignature, text) }
            if (st.seq < opts.updSeq) return Answer.Fail(Err.badSignature, "older")
        }
        val sigHash = sig?.let { sha256(it) }
        val want = if (sigHash == null) "$size $md5" else "$size $md5 $sigHash"
        val part = File(dir.apply { mkdirs() }, "${updName()}.part")
        val inf = File(dir, "${updName()}.inf")
        val same = !faults.noAppend && part.isFile && inf.isFile && inf.readText() == want
        copyBusy(inf, want, same && part.length() > 0, out)?.let { return it }
        if (!same) {
            part.delete()
            inf.writeText(want)
        }
        val room = size - part.length() + if (inside) STAGE_RESERVE else UPDATE_RESERVE
        if (inside) {
            if (room > (faults.stageFree ?: Long.MAX_VALUE)) return Answer.Fail(Err.noSpace, "no space, ${(room + MIB - 1) / MIB} MB needed")
        } else if (room > opts.cardFreeMiB * MIB) {
            return Answer.Fail(Err.noSpace, "no space")
        }
        upd = Upd(name, size, md5, part, st?.sha256, sigHash)
        updOut = out
        opts.log("upd begin size=$size offset=${part.length()}")
        return Answer.Ok(UpdBeginReply(part.length()).encode())
    }

    fun appData(b: Node, out: Out) = synchronized(lock) { apps.data(b, out) }

    fun updData(b: Node, out: Out) = synchronized(lock) {
        cardEdge()
        val u = upd ?: return@synchronized
        val off = b.long(Tags.UpdData.offset) ?: return@synchronized
        val data = b.bytes(Tags.UpdData.`data`) ?: return@synchronized
        if (off != u.part.length() || off + data.size > u.size) {
            send(out, Msg.UPD_ABORT, UpdAbort(u.part.length(), Enums.AbortCode.offsetMismatch).encode())
            upd = null
            return@synchronized
        }
        u.part.appendBytes(data)
        (faults.cardRun?.start as? CardRun.Start.Upd)?.let { if (u.part.length() >= it.bytes) cardStart(now()) }
        cardEdge()
        if (upd == null) return@synchronized
        val at = faults.updAbortAt
        if (at != null && !updAbortFired && u.part.length() >= at) {
            updAbortFired = true
            send(out, Msg.UPD_ABORT, UpdAbort(u.part.length(), faults.updAbortCode).encode())
            upd = null
        }
    }

    private fun updEnd(b: Node): Answer {
        val u = upd ?: return Answer.Fail(Err.badValue, "no transfer")
        upd = null
        val md5 = b.str(Tags.UpdEnd.md5)?.lowercase()
        if (u.part.length() != u.size) return Answer.Fail(Err.badValue, "short")
        val got = MessageDigest.getInstance("MD5").digest(u.part.readBytes()).joinToString("") { "%02x".format(it) }
        if (md5 != u.md5 || got != u.md5) {
            u.part.delete()
            File(u.part.parentFile, "${updName()}.inf").delete()
            return Answer.Fail(Err.crc, "md5")
        }
        if (u.sha256 != null && sha256(u.part.readBytes()) != u.sha256) {
            u.part.delete()
            File(u.part.parentFile, "${updName()}.inf").delete()
            return Answer.Fail(Err.badSignature, "signature")
        }
        val f = File(u.part.parentFile, updName())
        f.delete()
        u.part.renameTo(f)
        File(u.part.parentFile, "${updName()}.inf").delete()
        opts.log("stored upd file=${f.path} bytes=${f.length()} md5=$got sig=${u.sig?.take(8) ?: "none"}")
        return Answer.Ok()
    }

    private fun pkgStage() = "${board.name}-player.fnpl"

    private fun pkgDrop(p: Pkg) {
        p.part.delete()
        File(p.part.parentFile, "${pkgStage()}.inf").delete()
    }

    private fun pkgRefused(size: Long?, code: Int, text: String, copy: Boolean = false, held: String? = null): Answer {
        pkg = null
        opts.log("pkg begin size=${size ?: "none"} refused ${Err.names[code] ?: code} $text${held?.let { " held $it" }.orEmpty()}")
        return Answer.Fail(code, text, copy = copy, held = held)
    }

    private fun pkgHolds(f: File, size: Long, sig: ByteArray): Boolean {
        if (!f.isFile || f.length() != size) return false
        val n = sig.size + PlStatement.TAIL
        val tail = ByteArray(n)
        RandomAccessFile(f, "r").use {
            it.seek(size - n)
            it.readFully(tail)
        }
        return tail.copyOf(sig.size).contentEquals(sig) && PlStatement.tail(tail.copyOfRange(sig.size, n)) == sig.size.toLong()
    }

    private fun pkgBegin(b: Node, out: Out): Answer {
        val size = b.long(Tags.PkgBegin.size)
        val dir = opts.updDir ?: return pkgRefused(size, Err.refused, "no update dir")
        if (clock() < goHeld) return pkgRefused(size, Err.busy, "busy")
        go?.takeIf { goDue || !goWaits() }?.let { return pkgRefused(size, Err.busy, "busy", held = it.version.takeIf { pkgStates() }) }
        val sha = b.bytes(Tags.PkgBegin.sha)?.takeIf { it.size == 32 }?.joinToString("") { "%02x".format(it) }
        if (sha == null || b.str(Tags.PkgBegin.board) != board.name || size == null || size == 0L || size > 0xFFFFFFFFL) return pkgRefused(size, Err.badValue, "bad value")
        val sig = b.bytes(Tags.PkgBegin.sig)?.takeIf { it.size <= FwStatement.MAX } ?: return pkgRefused(size, Err.badSignature, DAMAGED)
        if (opts.minor < GO_MINOR && batteryLow()) return pkgRefused(size, Err.refused, batteryWhy())
        val goes = devBit(Feature.pkgGo) && b.bool(Tags.PkgBegin.go) == true
        val st = PlStatement.parse(sig) ?: return pkgRefused(size, Err.badSignature, DAMAGED)
        val trailer = sig.size + PlStatement.TAIL + st.notesSize + st.helperSize
        val on = prefs[MINOR_UPDATES] == "on"
        val why = when {
            size < trailer -> DAMAGED
            opts.updKeys?.contains(st.keyId) == false -> "signed with an unknown key"
            st.board != board.name || st.gl != board.gl -> "not for this player"
            size - trailer != st.size || !PKG_NAME.matches(st.version) || ".." in st.version -> DAMAGED
            st.pin != imageBuild() -> "for fune ${st.pinVersion}"
            st.seq < runningSeq() || ((on || goes) && st.seq < (if (goes) pkgGoMin() else pkgMinSeq())) -> "older"
            else -> null
        }
        if (why != null) return pkgRefused(size, Err.badSignature, why)
        faults.pkgRefuse?.let { (code, text) -> if (faults.pkgRefuseLeft.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) return pkgRefused(size, code, text) }
        val part = File(File(dir, ".funeos/player").apply { mkdirs() }, "${pkgStage()}.part")
        val dest = File(dir, "funeos-player/${board.name}-player-${st.version}.fnpl")
        if (pkgHolds(dest, size, sig)) {
            pkg = Pkg(size, sha, st, sig, part, dest, true)
            pkgOut = out
            opts.log("pkg begin size=$size offset=$size${if (goes) " go" else ""}")
            return Answer.Ok(PkgBeginReply(size).encode())
        }
        val inf = File(part.parentFile, "${pkgStage()}.inf")
        val want = "$size $sha ${sha256(sig)}"
        val resume = !faults.noAppend && part.isFile && inf.isFile && inf.readText() == want && part.length() <= size
        copyBusy(inf, want, resume && part.length() > 0, out)?.let { return pkgRefused(size, it.code, it.text, it.copy) }
        if (!resume) {
            part.delete()
            inf.delete()
        }
        if (size - part.length() > opts.cardFreeMiB * MIB - UPDATE_RESERVE) return pkgRefused(size, Err.noSpace, "no space")
        if (!resume) inf.writeText(want)
        pkg = Pkg(size, sha, st, sig, part, dest, false)
        pkgOut = out
        opts.log("pkg begin size=$size offset=${part.length()}${if (goes) " go" else ""}")
        return Answer.Ok(PkgBeginReply(part.length()).encode())
    }

    fun pkgData(b: Node, out: Out) = synchronized(lock) {
        cardEdge()
        val p = pkg?.takeIf { pkgOut === out } ?: return@synchronized
        val off = b.long(Tags.PkgData.offset) ?: return@synchronized
        val data = b.bytes(Tags.PkgData.`data`) ?: return@synchronized
        if (p.stored || off != p.part.length() || off + data.size > p.size) {
            send(out, Msg.PKG_ABORT, PkgAbort(p.at, Enums.AbortCode.offsetMismatch).encode())
            pkg = null
            return@synchronized
        }
        p.part.appendBytes(data)
        cardEdge()
        if (pkg == null) return@synchronized
        val at = faults.updAbortAt
        if (at != null && !updAbortFired && p.part.length() >= at) {
            updAbortFired = true
            send(out, Msg.PKG_ABORT, PkgAbort(p.part.length(), faults.updAbortCode).encode())
            pkg = null
        }
    }

    private fun pkgCheck(p: Pkg, f: File): Answer.Fail? {
        if (f.length() != p.size) return Answer.Fail(Err.crc, "crc")
        val bytes = f.readBytes()
        if (sha256(bytes) != p.sha256) return Answer.Fail(Err.crc, "crc")
        val n = p.sig.size
        val elf = p.st.size.toInt()
        val helper = elf + p.st.notesSize
        val tail = bytes.copyOfRange(bytes.size - n - PlStatement.TAIL, bytes.size)
        val whole = tail.copyOf(n).contentEquals(p.sig) && PlStatement.tail(tail.copyOfRange(n, tail.size)) == n.toLong() &&
            sha256(bytes.copyOf(elf)) == p.st.sha256 && sha256(bytes.copyOfRange(elf, helper)) == p.st.notesSha256 &&
            (!p.st.gl || sha256(bytes.copyOfRange(helper, helper + p.st.helperSize.toInt())) == p.st.helperSha256)
        return if (whole) null else Answer.Fail(Err.badSignature, DAMAGED)
    }

    private fun pkgEnd(b: Node): Answer {
        val p = pkg ?: return Answer.Fail(Err.badValue, "no transfer")
        pkg = null
        if (!p.stored && p.part.length() != p.size) return Answer.Fail(Err.badValue, "short")
        val sha = b.bytes(Tags.PkgEnd.sha)?.joinToString("") { "%02x".format(it) }
        val bad = if (sha != p.sha256) Answer.Fail(Err.crc, "crc") else pkgCheck(p, if (p.stored) p.dest else p.part)
        if (bad != null) {
            if (!p.stored) pkgDrop(p)
            return bad
        }
        if (!p.stored) {
            p.dest.parentFile.mkdirs()
            p.dest.delete()
            p.part.renameTo(p.dest)
            pkgDrop(p)
            opts.log("stored pkg file=${p.dest.path} sha256=${p.sha256}")
        }
        if (went?.let { it.version != p.st.version || it.seq != p.st.seq } == true) wentPut(null)
        val on = prefs[MINOR_UPDATES] == "on"
        val goes = devBit(Feature.pkgGo) && b.bool(Tags.PkgEnd.go) == true
        val older = on && !goes && p.st.seq < pkgMinSeq()
        if (goes && p.st.seq < pkgGoMin()) return Answer.Fail(Err.badSignature, "older")
        if (goes) {
            go = p.st
            unprompt(p.st.seq)
            armDrop()
            armLate = Long.MIN_VALUE
            goFile()?.writeText("funeos-player/${p.dest.name} ${sha256(p.sig)} ${p.st.seq}\n")
            opts.log("pkg go ${p.st.version}")
            goWatch()
            disarmIn(p.st.version)
        } else if (older) {
            opts.log("pkg not armed ${p.st.version} older")
        } else {
            if (on) go?.takeIf { it.version == p.st.version || it.seq < p.st.seq }?.let { g ->
                goDrop()
                opts.log("pkg go dropped ${g.version}")
            }
            if (on) {
                armed = p.st.version
                unprompt(p.st.seq)
                armLate = Long.MIN_VALUE
                armFile()?.writeText("funeos-player/${p.dest.name} ${sha256(p.sig)}\n")
                disarmIn(p.st.version)
            } else {
                prompt = p.st.version to p.st.seq
            }
            opts.log("pkg ${if (on) "armed" else "prompt"} ${p.st.version}")
        }
        if (faults.pkgInstall && !older) {
            running = p.st
            unprompt(p.st.seq)
            armDrop()
            if (goes) goDrop()
        }
        if (goes || on && !older) goBackIn()
        val after = faults.installRestart?.takeIf { on && !goes && !older && !faults.pkgInstall }
        if (after != null) {
            opts.log("pkg install restart ${p.st.version} in $after ms")
            return Answer.Ok(then = { o: Out ->
                svc.timer.schedule({
                    val due = synchronized(lock) { (armed == p.st.version).also { if (it) { running = p.st; unprompt(p.st.seq); armDrop() } } }
                    if (due) {
                        opts.log("pkg installed ${p.st.version}")
                        o.bye(Enums.ByeReason.install)
                        restart()
                    }
                }, after, java.util.concurrent.TimeUnit.MILLISECONDS)
            })
        }
        val relink = when {
            faults.pkgInstall && !older -> "pkg-install"
            on && !older && faults.pkgArm -> "pkg-arm"
            !on && faults.pkgKeep -> "pkg-keep"
            else -> null
        }
        return Answer.Ok(then = { o: Out ->
            if (goes) goTry()
            relink?.let { o.drop(it) }
        })
    }

    private fun goFile() = opts.updDir?.let { File(it, PLAYER_GO) }

    private fun armFile() = opts.updDir?.let { File(it, PLAYER_ARMED) }

    private fun autoFile() = opts.updDir?.let { File(it, MINOR_UPDATES) }

    private fun autoTurned(was: String?) {
        val v = prefs[MINOR_UPDATES]?.takeIf { it != was } ?: return
        autoFile()?.apply { parentFile.mkdirs() }?.writeText("$v\n")
        if (was != "on" || v != "off") return
        armed?.let { opts.log("pkg disarmed $it") }
        armDrop()
    }

    private fun autoUpdate(v: String) = synchronized(lock) {
        opts.log("auto update $v")
        val was = prefs[MINOR_UPDATES]
        if (was == v) return@synchronized
        prefs[MINOR_UPDATES] = v
        autoTurned(was)
        settingsRev++
        greeted.toList().forEach { pushSettings(it) }
    }

    private fun background(v: String) = synchronized(lock) {
        opts.log("background $v")
        if (prefs["background"] == v) return@synchronized
        prefs["background"] = v
        settingsRev++
        greeted.toList().forEach { pushSettings(it) }
    }

    private fun unitPlay(v: String) = synchronized(lock) {
        val (view, parent) = when (v) {
            "favorites" -> Enums.View.favorites to ""
            "songs" -> Enums.View.songs to ""
            else -> Enums.View.playlists to v
        }
        val ids = lib.tracksOf(view, parent, byAlbum).orEmpty().filter { it !in delGuard }
        if (ids.isEmpty()) return@synchronized opts.log("unit play $v: no songs")
        follow()
        newQueue(ids, if (view == Enums.View.favorites) FAVORITES else parent.ifEmpty { null })
        sleepEnd = false
        playing = true
        positionAt = now()
        queueRev++
        follow()
        greeted.toList().forEach { send(it, Msg.STATE, state(out = it)) }
    }

    private fun armedName(): String? {
        val v = (go?.version ?: armed?.takeIf { prefs[MINOR_UPDATES] == "on" })?.takeIf { devBit(Feature.playerPkg) } ?: return null
        if (clock() >= armLate) return v
        opts.log("pkg armed hidden $v")
        return null
    }

    private fun armDrop() {
        armed = null
        armFile()?.delete()
    }

    private fun disarmIn(v: String) {
        val ms = faults.pkgDisarmMs ?: return
        val n = (disarms[v] ?: 0) + 1
        disarms[v] = n
        svc.timer.schedule({
            synchronized(lock) {
                if (disarms[v] != n) return@schedule
                disarms.remove(v)
                if (armed == v) armDrop() else if (go?.version == v) goDrop() else return@schedule
                opts.log("pkg disarmed $v")
            }
        }, ms, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun goDrop() {
        go = null
        goTick?.cancel(false)
        goTick = null
        goFile()?.delete()
    }

    private fun goWatch() {
        if (goTick == null) goTick = svc.timer.scheduleAtFixedRate({ goTry() }, GO_CHECK_MS, GO_CHECK_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun goWaits() = clock() < goHeld || batteryLow() || edgeAt(now())?.mounted == false

    private fun goInstall(g: PlStatement) {
        goDrop()
        running = g
        unprompt(g.seq)
        opts.log("pkg installed ${g.version}")
    }

    private fun unprompt(seq: Long) {
        if (prompt?.let { it.second <= seq } == true) prompt = null
    }

    private fun wentFile() = opts.updDir?.let { File(it, PLAYER_WENT) }

    private fun floorFile() = opts.updDir?.let { File(it, PLAYER_FLOOR) }

    private fun wentPut(w: WentLine?) {
        went = w
        val f = wentFile() ?: return
        if (w == null) f.delete() else f.apply { parentFile.mkdirs() }.writeText("${w.version} ${w.seq} ${Enums.PkgWhy.names[w.why]}\n")
    }

    private fun wentRead(): WentLine? {
        val p = wentFile()?.takeIf { it.isFile }?.readText()?.trim()?.split(' ')?.takeIf { it.size == 3 } ?: return null
        val seq = p[1].toLongOrNull() ?: return null
        val why = Enums.PkgWhy.names.entries.firstOrNull { it.value == p[2] }?.key ?: return null
        return WentLine(p[0], seq, why)
    }

    private fun goBackIn() {
        val ms = faults.goBackMs ?: return
        if (!goBack) return
        goBack = false
        svc.timer.schedule({ goBackNow() }, ms, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun goBackNow() {
        val outs = synchronized(lock) {
            val top = listOfNotNull(marked(armFile(), 2)?.takeIf { it.version == armed }, go).maxByOrNull { it.seq } ?: return
            if (went?.let { it.why == Enums.PkgWhy.back && it.seq > top.seq } != true) wentPut(WentLine(top.version, top.seq, Enums.PkgWhy.back))
            armDrop()
            goDrop()
            running?.let { r ->
                running = null
                floor = r.seq + 1
                floorFile()?.writeText("$floor\n")
            }
            opts.log("pkg back ${top.version}")
            linked.keys.toList()
        }
        outs.forEach { it.bye(Enums.ByeReason.shutdown) }
        restart()
    }

    private fun goTry(start: Boolean = false) {
        val g = synchronized(lock) {
            val g = go?.takeIf { !goDue && !goWaits() } ?: return
            if (start) return goInstall(g)
            goDue = true
            g
        }
        svc.timer.schedule({
            val due = synchronized(lock) {
                goDue = false
                (go === g).also { if (it) goInstall(g) }
            }
            if (due) {
                synchronized(lock) { linked.keys.toList() }.forEach { it.bye(Enums.ByeReason.install) }
                restart()
            }
        }, faults.installRestart ?: 0L, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun marked(rec: File?, fields: Int): PlStatement? {
        val dir = opts.updDir ?: return null
        val p = rec?.takeIf { it.isFile }?.readText()?.trim()?.split(' ')?.takeIf { it.size == fields } ?: return null
        val f = File(dir, p[0]).takeIf { it.isFile && it.length() > PlStatement.TAIL } ?: return null
        val sig = RandomAccessFile(f, "r").use { r ->
            val tail = ByteArray(PlStatement.TAIL)
            r.seek(r.length() - PlStatement.TAIL)
            r.readFully(tail)
            val n = PlStatement.tail(tail)?.takeIf { it in 1..minOf(FwStatement.MAX.toLong(), r.length() - PlStatement.TAIL) } ?: return null
            ByteArray(n.toInt()).also {
                r.seek(r.length() - PlStatement.TAIL - n)
                r.readFully(it)
            }
        }
        return PlStatement.parse(sig)?.takeIf { sha256(sig) == p[1] && (p.size < 3 || it.seq.toString() == p[2]) && it.seq > runningSeq() }
    }

    private fun goRestore() {
        if (!devBit(Feature.pkgGo)) return
        val st = marked(goFile(), 3) ?: return
        go = st
        armFile()?.delete()
        opts.log("pkg go restored ${st.version}")
        goTry(start = true)
        if (go == null) return
        goWatch()
        disarmIn(st.version)
    }

    private fun armRestore() {
        if (go != null || prefs[MINOR_UPDATES] != "on" || !devBit(Feature.playerPkg)) return
        val st = marked(armFile(), 2)?.takeIf { it.seq >= pkgMinSeq() } ?: return armDrop()
        armed = st.version
        opts.log("pkg armed restored ${st.version}")
        disarmIn(st.version)
    }

    init {
        floor = floorFile()?.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
        faults.went?.let { (v, seq, why) -> wentPut(WentLine(v, seq, why)) } ?: run { went = wentRead() }
        goRestore()
        armRestore()
        for ((ms, v) in faults.autoUpdates) svc.timer.schedule({ autoUpdate(v) }, ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        faults.backgroundPlay?.let { (_, v) ->
            val values = rows.firstOrNull { it.key == "background" }?.values.orEmpty()
            require(v in values) { "background-play: one of the BACKGROUND values $values, not $v" }
        }
    }
}

object Jpeg {
    fun baseline(b: ByteArray, w: Int, h: Int): Boolean {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return false
        var i = 2
        while (i + 4 <= b.size) {
            if (b[i] != 0xFF.toByte()) return false
            val m = b[i + 1].toInt() and 0xFF
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (m == 0xC0 || m == 0xC1) {
                if (i + 9 > b.size) return false
                val hh = ((b[i + 5].toInt() and 0xFF) shl 8) or (b[i + 6].toInt() and 0xFF)
                val ww = ((b[i + 7].toInt() and 0xFF) shl 8) or (b[i + 8].toInt() and 0xFF)
                return hh == h && ww == w
            }
            if (m in 0xC2..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return false
            if (m == 0xDA) return false
            i += 2 + len
        }
        return false
    }
}
