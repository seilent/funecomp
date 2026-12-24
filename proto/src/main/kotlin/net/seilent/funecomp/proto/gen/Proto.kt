package net.seilent.funecomp.proto.gen

enum class Base { U8, U16, U32, U64, I32, I64, BOOL, STR, BYTES, ENUM, RECORD }

class Field(val tag: Int, val name: String, val base: Base, val ref: String?, val list: Boolean)

class MsgInfo(val id: Int, val name: String, val dir: String, val push: Boolean)

object Pin {
    const val COMMIT = "5645ad717210cc6e045770e71857b8b100c1195a"
    const val PROTO_SHA256 = "38a4e77126dc24befd3c19cecd13e6e6d91092d539a1f90f676a609ef95ff9b9"
    const val VECTORS_SHA256 = "8d5fd3274588bce6bd9b510d056db45408f7eda18370b20adbd167a328c7aa83"
}

object Proto {
    const val uuid = "6238ed73-a581-4335-9d8a-df1ecf688118"
    const val magic = 0x50434446
    const val major = 1
    const val minor = 55
    const val headerBytes = 6
    const val tlvHeaderBytes = 3
    const val maxPayload = 16384
    const val flagReply = 0x01
    const val flagError = 0x02
    const val flagWant = 0x04
    const val flagReserved = 0xf8
    const val helloTimeoutMs = 5000
    const val requestTimeoutMs = 10000
    const val keepaliveIdleMs = 30000
    const val keepaliveBusyMs = 5000
    const val busyCapMs = 60000
    const val deadIntervals = 3
    const val pageFillPct = 75
    const val stateIntervalMs = 10000
    const val pushGateMs = 1000
    const val playMaxTracks = 500
    const val imgMaxBytes = 262144
    const val imgDataReserve = 16
    const val imgEndReplyMs = 5000
    const val imgSrcMaxBytes = 4194304
    const val imgSrcMaxSide = 8192
    const val imgRefetchGapMs = 2000
    const val imgRefetchIdleMs = 10000
    const val imgRefetchTries = 3
    const val refuseCount = 5
    const val refuseWindowMs = 10000
    val backoffMs: List<Long> = listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L)
    const val artChunk = 16320
    const val artMaxPx = 512
    const val artMinPx = 64
    const val lrcMaxBytes = 15360
    const val updChunk = 16320
    const val lyrLineMax = 4096
    const val searchMaxBytes = 256
    const val lyrOffsetMaxMs = 60000
    const val streamChunk = 16320
    const val streamWindowMax = 32
    const val streamStallMs = 60000
    const val phoneItemMaxBytes = 1024
    const val phoneListMs = 30000
    const val svcReplyMs = 90000
    const val svcPkceMs = 600000
    const val libDeleteMs = 90000
    const val bindTokenBytes = 16
    const val webNonceBytes = 16
    const val webMacBytes = 16
    const val webSasDigits = 6
    const val fileChunk = 16320
    const val fileMarkBytes = 4194304
    const val fileWindowBytes = 131072
    const val fileListMax = 256
    const val fileOpMax = 4096
    const val fileReserveBytes = 67108864
    const val webIdBytes = 8
    const val webPairNonceBytes = 16
    const val webKeyBytes = 32
    const val webCommitBytes = 32
    const val webSaltBytes = 32
    const val webShareBytes = 65
    const val webConfirmBytes = 32
    const val webScalarBytes = 32
    const val webLabelMaxBytes = 32
    const val webPassMinChars = 8
    const val webPassMaxBytes = 64
    const val webIterationsMin = 100000
    const val webIterationsMax = 10000000
    const val webStreamIdBytes = 16
    const val webStreamsMax = 2
    const val webPairEndMs = 10000
    const val webAccountMs = 300000
    const val webSampleMs = 5000
    const val playOriginsMax = 16
    const val pkgChunk = 16320
    const val lyrRecMax = 12000
    const val lrcDocMaxBytes = 65536
    const val lrcDocMaxZ = 16320
    const val fetchSkipS = 604800
    const val fetchAskMax = 32
    const val fetchGiveMax = 64
}

object Msg {
    const val HELLO = 0x01
    const val PING = 0x02
    const val BYE = 0x03
    const val STATE = 0x10
    const val SCHEMA = 0x11
    const val SETTINGS = 0x12
    const val EQ = 0x13
    const val QUEUE = 0x14
    const val LIB = 0x15
    const val LIVE = 0x16
    const val TRANSPORT = 0x20
    const val VOLUME = 0x21
    const val SET = 0x22
    const val DRAFT = 0x23
    const val EQ_SET = 0x24
    const val PLAY = 0x25
    const val QUEUE_OP = 0x26
    const val LIB_GET = 0x27
    const val ACTION = 0x28
    const val ART_GET = 0x29
    const val LRC_PUT = 0x2a
    const val LRC_DEL = 0x2b
    const val UPD_BEGIN = 0x2c
    const val UPD_DATA = 0x2d
    const val UPD_END = 0x2e
    const val UPD_ABORT = 0x2f
    const val IMG_BEGIN = 0x30
    const val IMG_DATA = 0x32
    const val IMG_END = 0x33
    const val IMG_LIST = 0x34
    const val IMG_DEL = 0x35
    const val IMG_ABORT = 0x36
    const val EQ_PRESET = 0x37
    const val ART_BLOCK = 0x38
    const val LYR_GET = 0x39
    const val ART_PICK = 0x3a
    const val IMG_TAG = 0x3b
    const val LYR_OFFSET = 0x3c
    const val PLAYLOG_GET = 0x3d
    const val PLAYLOG_ACK = 0x3e
    const val STREAM_READ = 0x3f
    const val STREAM_CANCEL = 0x40
    const val PHONE_LIST = 0x41
    const val PHONE_ART = 0x42
    const val SVC_LOGIN = 0x43
    const val SVC_LOGIN_END = 0x44
    const val SVC_PKCE = 0x45
    const val SVC_KEYS = 0x46
    const val RECEIVER_MODE = 0x47
    const val SVC_LOGIN_START = 0x48
    const val SVC_LOGOUT = 0x49
    const val SVC_STATE = 0x4a
    const val APP_BEGIN = 0x4b
    const val APP_DATA = 0x4c
    const val APP_END = 0x4d
    const val APP_ABORT = 0x4e
    const val APP_STATE = 0x4f
    const val LIB_DELETE = 0x50
    const val BIND_ASK = 0x51
    const val SCROB_AUTH = 0x52
    const val QP_GET = 0x53
    const val QP_PIN = 0x54
    const val PL_EDIT = 0x55
    const val TRACK_INFO = 0x56
    const val WEB_PAIR_BEGIN = 0x57
    const val WEB_PAIR_END = 0x58
    const val WEB_AUTH = 0x59
    const val WEB_SEALED = 0x5a
    const val DEV_NAME = 0x5b
    const val STORAGE_GET = 0x5c
    const val CARD_LIST = 0x5d
    const val TRASH_LIST = 0x5e
    const val CARD_OP = 0x5f
    const val CARD_PUT = 0x60
    const val CARD_DATA = 0x61
    const val CARD_MARK = 0x62
    const val CARD_END = 0x63
    const val CARD_ACK = 0x64
    const val WEB_ACCOUNT = 0x65
    const val WEB_LOGIN_INFO = 0x66
    const val WEB_LOGIN_BEGIN = 0x67
    const val WEB_LOGIN_END = 0x68
    const val WEB_PLAY = 0x69
    const val WEB_PLAYED = 0x6a
    const val WEB_PLAY_END = 0x6b
    const val CARD_PLAN = 0x6c
    const val LIB_INDEX = 0x6d
    const val WEB_REMOTE = 0x6e
    const val UPD_NOTICE = 0x6f
    const val UPD_WANT = 0x70
    const val UPD_WANT_FAIL = 0x71
    const val WEB_SCROB_GET = 0x72
    const val WEB_SCROB_LASTFM = 0x73
    const val WEB_SCROB_LB = 0x74
    const val WEB_SCROB_OUT = 0x75
    const val WEB_SCROB = 0x76
    const val PKG_BEGIN = 0x7b
    const val PKG_DATA = 0x7c
    const val PKG_END = 0x7d
    const val PKG_ABORT = 0x7e
    const val LRC_DOC = 0x7f
    const val FETCH_SKIP = 0x80
    val info: Map<Int, MsgInfo> = mapOf(
        HELLO to MsgInfo(HELLO, "HELLO", "app", false),
        PING to MsgInfo(PING, "PING", "both", false),
        BYE to MsgInfo(BYE, "BYE", "dev", true),
        STATE to MsgInfo(STATE, "STATE", "dev", true),
        SCHEMA to MsgInfo(SCHEMA, "SCHEMA", "dev", true),
        SETTINGS to MsgInfo(SETTINGS, "SETTINGS", "dev", true),
        EQ to MsgInfo(EQ, "EQ", "dev", true),
        QUEUE to MsgInfo(QUEUE, "QUEUE", "dev", true),
        LIB to MsgInfo(LIB, "LIB", "dev", true),
        LIVE to MsgInfo(LIVE, "LIVE", "dev", true),
        TRANSPORT to MsgInfo(TRANSPORT, "TRANSPORT", "app", false),
        VOLUME to MsgInfo(VOLUME, "VOLUME", "app", false),
        SET to MsgInfo(SET, "SET", "app", false),
        DRAFT to MsgInfo(DRAFT, "DRAFT", "app", false),
        EQ_SET to MsgInfo(EQ_SET, "EQ_SET", "app", false),
        PLAY to MsgInfo(PLAY, "PLAY", "app", false),
        QUEUE_OP to MsgInfo(QUEUE_OP, "QUEUE_OP", "app", false),
        LIB_GET to MsgInfo(LIB_GET, "LIB_GET", "app", false),
        ACTION to MsgInfo(ACTION, "ACTION", "app", false),
        ART_GET to MsgInfo(ART_GET, "ART_GET", "app", false),
        LRC_PUT to MsgInfo(LRC_PUT, "LRC_PUT", "app", false),
        LRC_DEL to MsgInfo(LRC_DEL, "LRC_DEL", "app", false),
        UPD_BEGIN to MsgInfo(UPD_BEGIN, "UPD_BEGIN", "app", false),
        UPD_DATA to MsgInfo(UPD_DATA, "UPD_DATA", "app", true),
        UPD_END to MsgInfo(UPD_END, "UPD_END", "app", false),
        UPD_ABORT to MsgInfo(UPD_ABORT, "UPD_ABORT", "dev", true),
        IMG_BEGIN to MsgInfo(IMG_BEGIN, "IMG_BEGIN", "app", false),
        IMG_DATA to MsgInfo(IMG_DATA, "IMG_DATA", "app", true),
        IMG_END to MsgInfo(IMG_END, "IMG_END", "app", false),
        IMG_LIST to MsgInfo(IMG_LIST, "IMG_LIST", "app", false),
        IMG_DEL to MsgInfo(IMG_DEL, "IMG_DEL", "app", false),
        IMG_ABORT to MsgInfo(IMG_ABORT, "IMG_ABORT", "dev", true),
        EQ_PRESET to MsgInfo(EQ_PRESET, "EQ_PRESET", "app", false),
        ART_BLOCK to MsgInfo(ART_BLOCK, "ART_BLOCK", "dev", false),
        LYR_GET to MsgInfo(LYR_GET, "LYR_GET", "app", false),
        ART_PICK to MsgInfo(ART_PICK, "ART_PICK", "dev", false),
        IMG_TAG to MsgInfo(IMG_TAG, "IMG_TAG", "app", false),
        LYR_OFFSET to MsgInfo(LYR_OFFSET, "LYR_OFFSET", "app", false),
        PLAYLOG_GET to MsgInfo(PLAYLOG_GET, "PLAYLOG_GET", "app", false),
        PLAYLOG_ACK to MsgInfo(PLAYLOG_ACK, "PLAYLOG_ACK", "app", false),
        STREAM_READ to MsgInfo(STREAM_READ, "STREAM_READ", "dev", false),
        STREAM_CANCEL to MsgInfo(STREAM_CANCEL, "STREAM_CANCEL", "dev", true),
        PHONE_LIST to MsgInfo(PHONE_LIST, "PHONE_LIST", "app", false),
        PHONE_ART to MsgInfo(PHONE_ART, "PHONE_ART", "dev", false),
        SVC_LOGIN to MsgInfo(SVC_LOGIN, "SVC_LOGIN", "dev", true),
        SVC_LOGIN_END to MsgInfo(SVC_LOGIN_END, "SVC_LOGIN_END", "dev", true),
        SVC_PKCE to MsgInfo(SVC_PKCE, "SVC_PKCE", "dev", false),
        SVC_KEYS to MsgInfo(SVC_KEYS, "SVC_KEYS", "app", false),
        RECEIVER_MODE to MsgInfo(RECEIVER_MODE, "RECEIVER_MODE", "app", false),
        SVC_LOGIN_START to MsgInfo(SVC_LOGIN_START, "SVC_LOGIN_START", "app", false),
        SVC_LOGOUT to MsgInfo(SVC_LOGOUT, "SVC_LOGOUT", "app", false),
        SVC_STATE to MsgInfo(SVC_STATE, "SVC_STATE", "dev", true),
        APP_BEGIN to MsgInfo(APP_BEGIN, "APP_BEGIN", "app", false),
        APP_DATA to MsgInfo(APP_DATA, "APP_DATA", "app", true),
        APP_END to MsgInfo(APP_END, "APP_END", "app", false),
        APP_ABORT to MsgInfo(APP_ABORT, "APP_ABORT", "dev", true),
        APP_STATE to MsgInfo(APP_STATE, "APP_STATE", "dev", true),
        LIB_DELETE to MsgInfo(LIB_DELETE, "LIB_DELETE", "app", false),
        BIND_ASK to MsgInfo(BIND_ASK, "BIND_ASK", "app", false),
        SCROB_AUTH to MsgInfo(SCROB_AUTH, "SCROB_AUTH", "app", false),
        QP_GET to MsgInfo(QP_GET, "QP_GET", "app", false),
        QP_PIN to MsgInfo(QP_PIN, "QP_PIN", "app", false),
        PL_EDIT to MsgInfo(PL_EDIT, "PL_EDIT", "app", false),
        TRACK_INFO to MsgInfo(TRACK_INFO, "TRACK_INFO", "app", false),
        WEB_PAIR_BEGIN to MsgInfo(WEB_PAIR_BEGIN, "WEB_PAIR_BEGIN", "app", false),
        WEB_PAIR_END to MsgInfo(WEB_PAIR_END, "WEB_PAIR_END", "app", false),
        WEB_AUTH to MsgInfo(WEB_AUTH, "WEB_AUTH", "app", false),
        WEB_SEALED to MsgInfo(WEB_SEALED, "WEB_SEALED", "app", true),
        DEV_NAME to MsgInfo(DEV_NAME, "DEV_NAME", "app", false),
        STORAGE_GET to MsgInfo(STORAGE_GET, "STORAGE_GET", "app", false),
        CARD_LIST to MsgInfo(CARD_LIST, "CARD_LIST", "app", false),
        TRASH_LIST to MsgInfo(TRASH_LIST, "TRASH_LIST", "app", false),
        CARD_OP to MsgInfo(CARD_OP, "CARD_OP", "app", false),
        CARD_PUT to MsgInfo(CARD_PUT, "CARD_PUT", "app", false),
        CARD_DATA to MsgInfo(CARD_DATA, "CARD_DATA", "app", true),
        CARD_MARK to MsgInfo(CARD_MARK, "CARD_MARK", "app", false),
        CARD_END to MsgInfo(CARD_END, "CARD_END", "app", false),
        CARD_ACK to MsgInfo(CARD_ACK, "CARD_ACK", "dev", true),
        WEB_ACCOUNT to MsgInfo(WEB_ACCOUNT, "WEB_ACCOUNT", "app", false),
        WEB_LOGIN_INFO to MsgInfo(WEB_LOGIN_INFO, "WEB_LOGIN_INFO", "app", false),
        WEB_LOGIN_BEGIN to MsgInfo(WEB_LOGIN_BEGIN, "WEB_LOGIN_BEGIN", "app", false),
        WEB_LOGIN_END to MsgInfo(WEB_LOGIN_END, "WEB_LOGIN_END", "app", false),
        WEB_PLAY to MsgInfo(WEB_PLAY, "WEB_PLAY", "app", false),
        WEB_PLAYED to MsgInfo(WEB_PLAYED, "WEB_PLAYED", "app", true),
        WEB_PLAY_END to MsgInfo(WEB_PLAY_END, "WEB_PLAY_END", "app", true),
        CARD_PLAN to MsgInfo(CARD_PLAN, "CARD_PLAN", "app", false),
        LIB_INDEX to MsgInfo(LIB_INDEX, "LIB_INDEX", "app", false),
        WEB_REMOTE to MsgInfo(WEB_REMOTE, "WEB_REMOTE", "dev", true),
        UPD_NOTICE to MsgInfo(UPD_NOTICE, "UPD_NOTICE", "app", false),
        UPD_WANT to MsgInfo(UPD_WANT, "UPD_WANT", "dev", false),
        UPD_WANT_FAIL to MsgInfo(UPD_WANT_FAIL, "UPD_WANT_FAIL", "app", true),
        WEB_SCROB_GET to MsgInfo(WEB_SCROB_GET, "WEB_SCROB_GET", "app", false),
        WEB_SCROB_LASTFM to MsgInfo(WEB_SCROB_LASTFM, "WEB_SCROB_LASTFM", "app", false),
        WEB_SCROB_LB to MsgInfo(WEB_SCROB_LB, "WEB_SCROB_LB", "app", false),
        WEB_SCROB_OUT to MsgInfo(WEB_SCROB_OUT, "WEB_SCROB_OUT", "app", false),
        WEB_SCROB to MsgInfo(WEB_SCROB, "WEB_SCROB", "dev", true),
        PKG_BEGIN to MsgInfo(PKG_BEGIN, "PKG_BEGIN", "app", false),
        PKG_DATA to MsgInfo(PKG_DATA, "PKG_DATA", "app", true),
        PKG_END to MsgInfo(PKG_END, "PKG_END", "app", false),
        PKG_ABORT to MsgInfo(PKG_ABORT, "PKG_ABORT", "dev", true),
        LRC_DOC to MsgInfo(LRC_DOC, "LRC_DOC", "app", false),
        FETCH_SKIP to MsgInfo(FETCH_SKIP, "FETCH_SKIP", "app", false),
    )
    val byName: Map<String, Int> = info.values.associate { it.name to it.id }
}

object Err {
    const val unknown = 1
    const val badValue = 2
    const val busy = 3
    const val refused = 4
    const val tooBig = 5
    const val crc = 6
    const val staleRev = 7
    const val noLibrary = 8
    const val noSpace = 9
    const val notFound = 10
    const val readOnly = 11
    const val exists = 12
    const val cancelled = 13
    const val noCard = 14
    const val badSignature = 15
    const val off = 16
    const val ownLyrics = 17
    const val offline = 18
    val names: Map<Int, String> = mapOf(1 to "unknown", 2 to "badValue", 3 to "busy", 4 to "refused", 5 to "tooBig", 6 to "crc", 7 to "staleRev", 8 to "noLibrary", 9 to "noSpace", 10 to "notFound", 11 to "readOnly", 12 to "exists", 13 to "cancelled", 14 to "noCard", 15 to "badSignature", 16 to "off", 17 to "ownLyrics", 18 to "offline")
}

object Feature {
    const val settings = 0
    const val eq = 1
    const val library = 2
    const val queue = 3
    const val image = 4
    const val art = 5
    const val lyrics = 6
    const val update = 7
    const val clockAuto = 8
    const val eqPresets = 9
    const val artBlock = 10
    const val lyricsGet = 11
    const val artPick = 12
    const val imgOrigin = 13
    const val stateClock = 14
    const val eqSlots = 15
    const val eqGraphic = 16
    const val eqPass = 17
    const val outputKinds = 18
    const val rowConfirm = 19
    const val search = 20
    const val lyricsOffset = 21
    const val receiver = 22
    const val playLog = 23
    const val genres = 24
    const val queueAdd = 25
    const val phoneFiles = 26
    const val updSig = 27
    const val imgSource = 28
    const val eqStages = 29
    const val liveRows = 30
    const val artId = 31
    const val svcLogin = 32
    const val receiverMode = 33
    const val libSections = 34
    const val svcAccount = 35
    const val imgFocusX = 36
    const val appPkg = 37
    const val heartState = 38
    const val trackArtist = 39
    const val libNext = 40
    const val libDelete = 41
    const val cardLog = 42
    const val scrobWifi = 43
    const val quickplay = 44
    const val playlistEdit = 45
    const val trackInfo = 46
    const val artistSongs = 47
    const val books = 48
    const val web = 49
    const val cardFiles = 50
    const val libPages = 51
    const val nowState = 52
    const val rowPages = 53
    const val about = 54
    const val updNotice = 55
    const val playerPkg = 56
    const val lyricsSyl = 57
    const val fetchShare = 58
    const val pkgGo = 59
    const val srcMade = 60
    const val playWhole = 61
    const val lyricsExact = 62
    const val updWant = 63
    val names: Map<Int, String> = mapOf(0 to "settings", 1 to "eq", 2 to "library", 3 to "queue", 4 to "image", 5 to "art", 6 to "lyrics", 7 to "update", 8 to "clockAuto", 9 to "eqPresets", 10 to "artBlock", 11 to "lyricsGet", 12 to "artPick", 13 to "imgOrigin", 14 to "stateClock", 15 to "eqSlots", 16 to "eqGraphic", 17 to "eqPass", 18 to "outputKinds", 19 to "rowConfirm", 20 to "search", 21 to "lyricsOffset", 22 to "receiver", 23 to "playLog", 24 to "genres", 25 to "queueAdd", 26 to "phoneFiles", 27 to "updSig", 28 to "imgSource", 29 to "eqStages", 30 to "liveRows", 31 to "artId", 32 to "svcLogin", 33 to "receiverMode", 34 to "libSections", 35 to "svcAccount", 36 to "imgFocusX", 37 to "appPkg", 38 to "heartState", 39 to "trackArtist", 40 to "libNext", 41 to "libDelete", 42 to "cardLog", 43 to "scrobWifi", 44 to "quickplay", 45 to "playlistEdit", 46 to "trackInfo", 47 to "artistSongs", 48 to "books", 49 to "web", 50 to "cardFiles", 51 to "libPages", 52 to "nowState", 53 to "rowPages", 54 to "about", 55 to "updNotice", 56 to "playerPkg", 57 to "lyricsSyl", 58 to "fetchShare", 59 to "pkgGo", 60 to "srcMade", 61 to "playWhole", 62 to "lyricsExact", 63 to "updWant")
}

object Enums {
    object Source {
        const val local = 0
        const val phone = 1
        const val phoneFile = 2
        val names: Map<Int, String> = mapOf(0 to "local", 1 to "phone", 2 to "phoneFile")
    }
    object Output {
        const val wired = 0
        const val btHeadset = 1
        const val phoneReceiver = 2
        const val speaker = 3
        const val usbDac = 4
        val names: Map<Int, String> = mapOf(0 to "wired", 1 to "btHeadset", 2 to "phoneReceiver", 3 to "speaker", 4 to "usbDac")
    }
    object Repeat {
        const val off = 0
        const val all = 1
        const val one = 2
        val names: Map<Int, String> = mapOf(0 to "off", 1 to "all", 2 to "one")
    }
    object Card {
        const val out = 0
        const val error = 1
        const val busy = 2
        const val ready = 3
        const val unfinished = 4
        val names: Map<Int, String> = mapOf(0 to "out", 1 to "error", 2 to "busy", 3 to "ready", 4 to "unfinished")
    }
    object ByeReason {
        const val version = 0
        const val replaced = 1
        const val refused = 2
        const val companionOff = 3
        const val shutdown = 4
        const val streaming = 5
        const val bluetoothOff = 6
        const val install = 7
        const val features = 8
        val names: Map<Int, String> = mapOf(0 to "version", 1 to "replaced", 2 to "refused", 3 to "companionOff", 4 to "shutdown", 5 to "streaming", 6 to "bluetoothOff", 7 to "install", 8 to "features")
    }
    object RowKind {
        const val choice = 0
        const val steps = 1
        const val range = 2
        const val toggle = 3
        const val action = 4
        const val draft = 5
        const val info = 6
        val names: Map<Int, String> = mapOf(0 to "choice", 1 to "steps", 2 to "range", 3 to "toggle", 4 to "action", 5 to "draft", 6 to "info")
    }
    object RowFlag {
        const val readOnly = 0
        const val restart = 1
        const val boardOnly = 2
        const val confirm = 3
        val names: Map<Int, String> = mapOf(0 to "readOnly", 1 to "restart", 2 to "boardOnly", 3 to "confirm")
    }
    object EqOutput {
        const val wired = 0
        const val bt = 1
        val names: Map<Int, String> = mapOf(0 to "wired", 1 to "bt")
    }
    object BandType {
        const val off = 0
        const val peak = 1
        const val lowShelf = 2
        const val highShelf = 3
        const val bandPass = 4
        const val lowPass = 5
        const val highPass = 6
        const val allPass = 7
        val names: Map<Int, String> = mapOf(0 to "off", 1 to "peak", 2 to "lowShelf", 3 to "highShelf", 4 to "bandPass", 5 to "lowPass", 6 to "highPass", 7 to "allPass")
    }
    object EqMode {
        const val parametric = 0
        const val graphic = 1
        val names: Map<Int, String> = mapOf(0 to "parametric", 1 to "graphic")
    }
    object View {
        const val artists = 0
        const val albums = 1
        const val songs = 2
        const val artistAlbums = 3
        const val albumTracks = 4
        const val playlists = 5
        const val folders = 6
        const val favorites = 7
        const val searchArtists = 8
        const val searchAlbums = 9
        const val searchSongs = 10
        const val genres = 11
        const val artistSongs = 12
        const val genreAlbums = 13
        const val folderTracks = 14
        const val books = 15
        const val albumsAdded = 16
        const val through = 17
        const val disliked = 18
        val names: Map<Int, String> = mapOf(0 to "artists", 1 to "albums", 2 to "songs", 3 to "artistAlbums", 4 to "albumTracks", 5 to "playlists", 6 to "folders", 7 to "favorites", 8 to "searchArtists", 9 to "searchAlbums", 10 to "searchSongs", 11 to "genres", 12 to "artistSongs", 13 to "genreAlbums", 14 to "folderTracks", 15 to "books", 16 to "albumsAdded", 17 to "through", 18 to "disliked")
    }
    object TransportCmd {
        const val toggle = 0
        const val play = 1
        const val pause = 2
        const val next = 3
        const val prev = 4
        const val seek = 5
        const val shuffle = 6
        const val repeat = 7
        const val skip = 8
        const val speed = 9
        val names: Map<Int, String> = mapOf(0 to "toggle", 1 to "play", 2 to "pause", 3 to "next", 4 to "prev", 5 to "seek", 6 to "shuffle", 7 to "repeat", 8 to "skip", 9 to "speed")
    }
    object DraftKind {
        const val usbMode = 0
        const val btCodec = 1
        const val sleep = 2
        const val clock = 3
        val names: Map<Int, String> = mapOf(0 to "usbMode", 1 to "btCodec", 2 to "sleep", 3 to "clock")
    }
    object BtRole {
        const val receiver = 0
        const val headphones = 1
        val names: Map<Int, String> = mapOf(0 to "receiver", 1 to "headphones")
    }
    object DraftStatus {
        const val done = 0
        const val pending = 1
        val names: Map<Int, String> = mapOf(0 to "done", 1 to "pending")
    }
    object QueueCmd {
        const val page = 0
        const val playAt = 1
        const val remove = 2
        const val move = 3
        const val playNext = 4
        const val clear = 5
        const val add = 6
        val names: Map<Int, String> = mapOf(0 to "page", 1 to "playAt", 2 to "remove", 3 to "move", 4 to "playNext", 5 to "clear", 6 to "add")
    }
    object ActionCmd {
        const val rescan = 0
        const val shuffleLibrary = 1
        const val favorite = 2
        const val heart = 3
        val names: Map<Int, String> = mapOf(0 to "rescan", 1 to "shuffleLibrary", 2 to "favorite", 3 to "heart")
    }
    object ImgKind {
        const val artist = 0
        val names: Map<Int, String> = mapOf(0 to "artist")
    }
    object AbortCode {
        const val crc = 0
        const val badValue = 1
        const val noSpace = 2
        const val busy = 3
        const val offsetMismatch = 4
        const val superseded = 5
        const val writeError = 6
        const val noCard = 7
        val names: Map<Int, String> = mapOf(0 to "crc", 1 to "badValue", 2 to "noSpace", 3 to "busy", 4 to "offsetMismatch", 5 to "superseded", 6 to "writeError", 7 to "noCard")
    }
    object EqPresetOp {
        const val save = 0
        const val remove = 1
        const val rename = 2
        const val update = 3
        const val resetCustom = 4
        const val exportPreset = 5
        val names: Map<Int, String> = mapOf(0 to "save", 1 to "remove", 2 to "rename", 3 to "update", 4 to "resetCustom", 5 to "exportPreset")
    }
    object BlockCmd {
        const val blockImage = 0
        const val wrongArtist = 1
        val names: Map<Int, String> = mapOf(0 to "blockImage", 1 to "wrongArtist")
    }
    object LyricsKind {
        const val synced = 0
        const val plain = 1
        val names: Map<Int, String> = mapOf(0 to "synced", 1 to "plain")
    }
    object ImgOrigin {
        const val library = 0
        const val phone = 1
        val names: Map<Int, String> = mapOf(0 to "library", 1 to "phone")
    }
    object SvcLoginResult {
        const val done = 0
        const val expired = 1
        const val cancelled = 2
        const val failed = 3
        val names: Map<Int, String> = mapOf(0 to "done", 1 to "expired", 2 to "cancelled", 3 to "failed")
    }
    object AppResult {
        const val installed = 0
        const val declined = 1
        const val refused = 2
        const val updatePending = 3
        val names: Map<Int, String> = mapOf(0 to "installed", 1 to "declined", 2 to "refused", 3 to "updatePending")
    }
    object ScrobService {
        const val lastfm = 1
        const val listenbrainz = 2
        val names: Map<Int, String> = mapOf(1 to "lastfm", 2 to "listenbrainz")
    }
    object QpSection {
        const val pins = 0
        const val history = 1
        const val newAlbums = 2
        val names: Map<Int, String> = mapOf(0 to "pins", 1 to "history", 2 to "newAlbums")
    }
    object QpKind {
        const val song = 0
        const val album = 1
        const val artist = 2
        const val service = 3
        val names: Map<Int, String> = mapOf(0 to "song", 1 to "album", 2 to "artist", 3 to "service")
    }
    object PlOp {
        const val add = 0
        const val create = 1
        const val remove = 2
        const val move = 3
        const val drop = 4
        const val rename = 5
        val names: Map<Int, String> = mapOf(0 to "add", 1 to "create", 2 to "remove", 3 to "move", 4 to "drop", 5 to "rename")
    }
    object StorageKind {
        const val music = 0
        const val books = 1
        const val playlists = 2
        const val lyrics = 3
        const val art = 4
        const val parts = 5
        const val trash = 6
        const val other = 7
        val names: Map<Int, String> = mapOf(0 to "music", 1 to "books", 2 to "playlists", 3 to "lyrics", 4 to "art", 5 to "parts", 6 to "trash", 7 to "other")
    }
    object CardOpKind {
        const val mkdir = 0
        const val rename = 1
        const val move = 2
        const val trash = 3
        const val restore = 4
        const val cancel = 5
        const val close = 6
        val names: Map<Int, String> = mapOf(0 to "mkdir", 1 to "rename", 2 to "move", 3 to "trash", 4 to "restore", 5 to "cancel", 6 to "close")
    }
    object CardFs {
        const val vfat = 0
        const val exfat = 1
        const val other = 2
        val names: Map<Int, String> = mapOf(0 to "vfat", 1 to "exfat", 2 to "other")
    }
    object CardOpFail {
        const val overCap = 0
        const val locked = 1
        const val busy = 2
        const val notFound = 3
        const val exists = 4
        const val io = 5
        const val badName = 6
        const val nested = 7
        const val intoSelf = 8
        const val cueSub = 9
        const val recovered = 10
        const val notMade = 11
        val names: Map<Int, String> = mapOf(0 to "overCap", 1 to "locked", 2 to "busy", 3 to "notFound", 4 to "exists", 5 to "io", 6 to "badName", 7 to "nested", 8 to "intoSelf", 9 to "cueSub", 10 to "recovered", 11 to "notMade")
    }
    object LyrRole {
        const val translit = 0
        const val translation = 1
        const val background = 2
        val names: Map<Int, String> = mapOf(0 to "translit", 1 to "translation", 2 to "background")
    }
    object PkgWhy {
        const val file = 0
        const val changed = 1
        const val fit = 2
        const val bound = 3
        const val battery = 4
        const val busy = 5
        const val card = 6
        const val dev = 7
        const val cut = 8
        const val notSigned = 9
        const val signature = 10
        const val size = 11
        const val firmware = 12
        const val space = 13
        const val trust = 14
        const val older = 15
        const val pin = 16
        const val board = 17
        const val key = 18
        const val handoff = 19
        const val rescue = 20
        const val kept = 21
        const val other = 22
        const val back = 23
        const val keep = 24
        val names: Map<Int, String> = mapOf(0 to "file", 1 to "changed", 2 to "fit", 3 to "bound", 4 to "battery", 5 to "busy", 6 to "card", 7 to "dev", 8 to "cut", 9 to "notSigned", 10 to "signature", 11 to "size", 12 to "firmware", 13 to "space", 14 to "trust", 15 to "older", 16 to "pin", 17 to "board", 18 to "key", 19 to "handoff", 20 to "rescue", 21 to "kept", 22 to "other", 23 to "back", 24 to "keep")
    }
    object FetchKind {
        const val lyrics = 0
        const val artist = 1
        const val cover = 2
        val names: Map<Int, String> = mapOf(0 to "lyrics", 1 to "artist", 2 to "cover")
    }
    object FetchSrc {
        const val lrclib = 0
        const val netease = 1
        const val lrcred = 2
        const val musicbrainz = 3
        const val wikimedia = 4
        const val theaudiodb = 5
        const val discogs = 6
        const val deezer = 7
        const val hand = 8
        val names: Map<Int, String> = mapOf(0 to "lrclib", 1 to "netease", 2 to "lrcred", 3 to "musicbrainz", 4 to "wikimedia", 5 to "theaudiodb", 6 to "discogs", 7 to "deezer", 8 to "hand")
    }
    object ProvBy {
        const val unknown = 0
        const val phone = 1
        const val unit = 2
        const val service = 3
        const val dev = 4
        const val web = 5
        val names: Map<Int, String> = mapOf(0 to "unknown", 1 to "phone", 2 to "unit", 3 to "service", 4 to "dev", 5 to "web")
    }
    object Heart {
        const val none = 0
        const val favorite = 1
        const val disliked = 2
        val names: Map<Int, String> = mapOf(0 to "none", 1 to "favorite", 2 to "disliked")
    }
    object WebScrobRow {
        const val hidden = 0
        const val signedOut = 1
        const val signingIn = 2
        const val user = 3
        const val again = 4
        const val paused = 5
        const val phoneInUse = 6
        const val waiting = 7
        const val phoneUser = 8
        val names: Map<Int, String> = mapOf(0 to "hidden", 1 to "signedOut", 2 to "signingIn", 3 to "user", 4 to "again", 5 to "paused", 6 to "phoneInUse", 7 to "waiting", 8 to "phoneUser")
    }
    object WebScrobSign {
        const val none = 0
        const val starting = 1
        const val pending = 2
        const val done = 3
        const val failed = 4
        const val offline = 5
        const val cancelled = 6
        val names: Map<Int, String> = mapOf(0 to "none", 1 to "starting", 2 to "pending", 3 to "done", 4 to "failed", 5 to "offline", 6 to "cancelled")
    }
    val byName: Map<String, Map<Int, String>> = mapOf(
        "SOURCE" to Source.names,
        "OUTPUT" to Output.names,
        "REPEAT" to Repeat.names,
        "CARD" to Card.names,
        "BYE_REASON" to ByeReason.names,
        "ROW_KIND" to RowKind.names,
        "ROW_FLAG" to RowFlag.names,
        "EQ_OUTPUT" to EqOutput.names,
        "BAND_TYPE" to BandType.names,
        "EQ_MODE" to EqMode.names,
        "VIEW" to View.names,
        "TRANSPORT_CMD" to TransportCmd.names,
        "DRAFT_KIND" to DraftKind.names,
        "BT_ROLE" to BtRole.names,
        "DRAFT_STATUS" to DraftStatus.names,
        "QUEUE_CMD" to QueueCmd.names,
        "ACTION_CMD" to ActionCmd.names,
        "IMG_KIND" to ImgKind.names,
        "ABORT_CODE" to AbortCode.names,
        "EQ_PRESET_OP" to EqPresetOp.names,
        "BLOCK_CMD" to BlockCmd.names,
        "LYRICS_KIND" to LyricsKind.names,
        "IMG_ORIGIN" to ImgOrigin.names,
        "SVC_LOGIN_RESULT" to SvcLoginResult.names,
        "APP_RESULT" to AppResult.names,
        "SCROB_SERVICE" to ScrobService.names,
        "QP_SECTION" to QpSection.names,
        "QP_KIND" to QpKind.names,
        "PL_OP" to PlOp.names,
        "STORAGE_KIND" to StorageKind.names,
        "CARD_OP_KIND" to CardOpKind.names,
        "CARD_FS" to CardFs.names,
        "CARD_OP_FAIL" to CardOpFail.names,
        "LYR_ROLE" to LyrRole.names,
        "PKG_WHY" to PkgWhy.names,
        "FETCH_KIND" to FetchKind.names,
        "FETCH_SRC" to FetchSrc.names,
        "PROV_BY" to ProvBy.names,
        "HEART" to Heart.names,
        "WEB_SCROB_ROW" to WebScrobRow.names,
        "WEB_SCROB_SIGN" to WebScrobSign.names,
    )
}

object Tags {
    object Hello {
        const val magic = 1
        const val major = 2
        const val minor = 3
        const val appVersion = 4
        const val features = 5
    }
    object HelloReply {
        const val magic = 1
        const val major = 2
        const val minor = 3
        const val board = 4
        const val version = 5
        const val screenW = 6
        const val screenH = 7
        const val backdropW = 8
        const val backdropH = 9
        const val maxPayload = 10
        const val idleMs = 11
        const val busyMs = 12
        const val features = 13
        const val libRev = 14
        const val settingsRev = 15
        const val snapRev = 16
        const val eqSlot = 17
        const val bandTypes = 18
        const val phoneMime = 19
        const val phoneMaxRate = 20
        const val phoneMaxBits = 21
        const val service = 22
        const val bindToken = 23
        const val bootId = 24
        const val webNonce = 25
        const val webId = 26
        const val webAccount = 27
        const val aboutLine = 28
        const val imageBuild = 29
        const val imageVersion = 30
        const val pkgMinSeq = 31
        const val pkgArmed = 32
        const val pkgGoMin = 33
        const val pkgPrompt = 34
        const val pkgWent = 35
        const val updateFile = 36
        const val playlistsOff = 37
        const val webUsbSetup = 38
    }
    object Bye {
        const val reason = 1
        const val major = 2
        const val minor = 3
    }
    object State {
        const val source = 1
        const val output = 2
        const val track = 3
        const val title = 4
        const val artist = 5
        const val artists = 6
        const val mbids = 7
        const val durationMs = 8
        const val positionMs = 9
        const val sampleMs = 10
        const val sentMs = 11
        const val playing = 12
        const val shuffle = 13
        const val repeat = 14
        const val volume = 15
        const val maxVolume = 16
        const val battery = 17
        const val queueRev = 18
        const val slot = 19
        const val slots = 20
        const val libRev = 21
        const val album = 22
        const val sleepLeftS = 23
        const val charging = 24
        const val cardFreeMiB = 25
        const val cardTotalMiB = 26
        const val volumePct = 27
        const val volumeStepPct = 28
        const val lyrics = 29
        const val maxVolumePct = 30
        const val favorite = 31
        const val snapRev = 32
        const val lyricsPlain = 33
        const val lyricsCrc = 34
        const val positionHeld = 35
        const val eqSlot = 36
        const val card = 37
        const val lyricsOffsetMs = 38
        const val receiver = 39
        const val playLogSeq = 40
        const val phoneName = 41
        const val phoneArtCrc = 42
        const val phoneTrackNo = 43
        const val phoneTracks = 44
        const val phoneFile = 45
        const val buffering = 46
        const val aheadMs = 47
        const val imgHold = 48
        const val updHold = 49
        const val eqEarSlot = 50
        const val service = 51
        const val serviceKey = 52
        const val cardLogSeq = 53
        const val scrobAuthRev = 54
        const val scrobRefused = 55
        const val qpRev = 56
        const val scanFound = 57
        const val book = 58
        const val speedPct = 59
        const val sleepEnd = 60
        const val scanFailed = 61
        const val listKey = 62
        const val genre = 63
        const val folder = 64
        const val albumKey = 65
        const val aboutLine = 66
        const val appsWord = 67
        const val scrobParked = 68
        const val scrobWord = 69
        const val lyricsSyl = 71
        const val lyricsCrcFull = 72
        const val isrc = 73
        const val lyricsFrom = 74
        const val lyricsWant = 75
        const val artRev = 76
        const val cardQueue = 77
        const val heart = 78
    }
    object Schema {
        const val pivot = 1
        const val offset = 2
        const val total = 3
        const val more = 4
        const val row = 5
        const val rev = 6
        const val pivotIndex = 7
        const val pivotCount = 8
    }
    object Settings {
        const val rev = 1
        const val text = 2
    }
    object Eq {
        const val output = 1
        const val key = 2
        const val profile = 3
        const val ints = 4
        const val offset = 5
        const val total = 6
        const val more = 7
        const val slot = 8
        const val mode = 9
        const val graphicKey = 10
        const val graphicName = 11
        const val gains = 12
        const val graphicOffset = 13
        const val graphicTotal = 14
        const val on = 15
        const val target = 16
        const val headset = 17
        const val gainMin10 = 18
        const val gainMax10 = 19
        const val origin = 20
        const val total10 = 21
        const val totalOff = 22
        const val peak10 = 23
        const val act = 24
    }
    object Queue {
        const val rev = 1
        const val offset = 2
        const val total = 3
        const val more = 4
        const val item = 5
    }
    object Lib {
        const val libRev = 1
        const val view = 2
        const val parent = 3
        const val offset = 4
        const val total = 5
        const val more = 6
        const val row = 7
        const val snapRev = 8
        const val section = 9
    }
    object Live {
        const val rev = 1
        const val text = 2
    }
    object Transport {
        const val cmd = 1
        const val seekMs = 2
        const val on = 3
        const val repeat = 4
        const val skipMs = 5
        const val speedPct = 6
    }
    object Volume {
        const val set = 1
        const val step = 2
        const val percent = 3
    }
    object Set {
        const val text = 1
    }
    object SetReply {
        const val rev = 1
        const val kept = 2
        const val refused = 3
    }
    object Draft {
        const val kind = 1
        const val `value` = 2
        const val role = 3
        const val minutes = 4
        const val unixS = 5
        const val zoneS = 6
        const val automatic = 7
        const val sleepEnd = 8
    }
    object DraftReply {
        const val status = 1
    }
    object EqSet {
        const val output = 1
        const val key = 2
        const val ints = 3
        const val slot = 4
        const val mode = 5
        const val graphicKey = 6
        const val gains = 7
        const val on = 8
        const val target = 9
    }
    object Play {
        const val view = 1
        const val parent = 2
        const val libRev = 3
        const val start = 4
        const val shuffle = 5
        const val track = 6
        const val snapRev = 7
        const val phoneList = 8
        const val service = 9
        const val serviceKey = 10
        const val startMs = 11
        const val paused = 12
        const val order = 13
        const val fromPlay = 14
        const val origins = 15
        const val entryOrigin = 16
        const val dropMissing = 17
        const val whole = 18
    }
    object QueueOp {
        const val cmd = 1
        const val rev = 2
        const val offset = 3
        const val count = 4
        const val slot = 5
        const val to = 6
        const val track = 7
        const val view = 8
        const val parent = 9
        const val libRev = 10
        const val snapRev = 11
        const val phoneList = 12
        const val startMs = 13
        const val paused = 14
        const val fromPlay = 15
    }
    object QueueOpReply {
        const val added = 1
        const val rev = 2
    }
    object LibGet {
        const val view = 1
        const val parent = 2
        const val offset = 3
        const val count = 4
        const val libRev = 5
        const val snapRev = 6
    }
    object LibGetReply {
        const val next = 1
    }
    object Action {
        const val cmd = 1
        const val track = 2
        const val service = 3
        const val serviceKey = 4
        const val heart = 5
    }
    object ArtGet {
        const val track = 1
        const val px = 2
        const val offset = 3
        const val have = 4
        const val service = 5
        const val serviceKey = 6
    }
    object ArtGetReply {
        const val crc = 1
        const val total = 2
        const val w = 3
        const val h = 4
        const val offset = 5
        const val `data` = 6
        const val art = 7
    }
    object LrcPut {
        const val track = 1
        const val libRev = 2
        const val text = 3
        const val crc = 4
        const val snapRev = 5
        const val phoneFile = 6
        const val src = 7
    }
    object LrcPutReply {
        const val lyrics = 1
        const val lyricsPlain = 2
        const val lyricsSyl = 3
    }
    object LrcDel {
        const val track = 1
        const val phoneFile = 2
        const val crc = 3
        const val offsetMs = 4
    }
    object LrcDelReply {
        const val lyrics = 1
        const val lyricsPlain = 2
    }
    object UpdBegin {
        const val board = 1
        const val size = 2
        const val md5 = 3
        const val sig = 4
    }
    object UpdBeginReply {
        const val offset = 1
    }
    object UpdData {
        const val offset = 1
        const val `data` = 2
    }
    object UpdEnd {
        const val md5 = 1
    }
    object UpdAbort {
        const val offset = 1
        const val code = 2
    }
    object ImgBegin {
        const val kind = 1
        const val name = 2
        const val mbid = 3
        const val total = 4
        const val crc = 5
        const val w = 6
        const val h = 7
        const val wrongArtist = 8
        const val source = 9
        const val credit = 10
        const val origin = 11
        const val focusX = 12
        const val focusY = 13
        const val full = 14
    }
    object ImgBeginReply {
        const val offset = 1
        const val crc = 2
    }
    object ImgData {
        const val offset = 1
        const val `data` = 2
    }
    object ImgEnd {
        const val crc = 1
    }
    object ImgList {
        const val offset = 1
        const val count = 2
    }
    object ImgListReply {
        const val offset = 1
        const val total = 2
        const val more = 3
        const val entry = 4
        const val bytes = 5
        const val cap = 6
        const val srcRoom = 7
    }
    object ImgDel {
        const val name = 1
    }
    object ImgAbort {
        const val name = 1
        const val offset = 2
        const val code = 3
    }
    object EqPreset {
        const val op = 1
        const val output = 2
        const val key = 3
        const val name = 4
        const val ints = 5
        const val replace = 6
        const val slot = 7
        const val mode = 8
        const val gains = 9
        const val target = 10
    }
    object EqPresetReply {
        const val key = 1
        const val file = 2
    }
    object ArtBlock {
        const val cmd = 1
        const val name = 2
        const val mbid = 3
        const val crc = 4
    }
    object LyrGet {
        const val track = 1
        const val offset = 2
        const val have = 3
        const val phoneFile = 4
        const val haveFull = 5
    }
    object LyrGetReply {
        const val crc = 1
        const val kind = 2
        const val total = 3
        const val offset = 4
        const val more = 5
        const val line = 6
        const val offsetMs = 7
        const val crcFull = 8
    }
    object ArtPick {
        const val name = 1
        const val mbid = 2
    }
    object ArtPickReply {
        const val shown = 1
    }
    object ImgTag {
        const val name = 1
        const val origin = 2
    }
    object LyrOffset {
        const val track = 1
        const val ms = 2
    }
    object LyrOffsetReply {
        const val ms = 1
    }
    object PlaylogGet {
        const val after = 1
        const val count = 2
        const val card = 3
    }
    object PlaylogGetReply {
        const val log = 1
        const val newest = 2
        const val more = 3
        const val entry = 4
        const val first = 5
        const val held = 6
        const val done = 7
        const val doneLost = 8
        const val zoneS = 9
    }
    object PlaylogAck {
        const val log = 1
        const val upTo = 2
        const val card = 3
        const val doneUpTo = 4
    }
    object StreamRead {
        const val file = 1
        const val rev = 2
        const val offset = 3
        const val len = 4
        const val landed = 5
    }
    object StreamReadReply {
        const val offset = 1
        const val size = 2
        const val `data` = 3
    }
    object StreamCancel {
        const val seq = 1
    }
    object PhoneList {
        const val list = 1
        const val offset = 2
        const val total = 3
        const val item = 4
    }
    object PhoneArt {
        const val art = 1
        const val px = 2
        const val offset = 3
        const val have = 4
    }
    object PhoneArtReply {
        const val crc = 1
        const val total = 2
        const val w = 3
        const val h = 4
        const val offset = 5
        const val `data` = 6
    }
    object SvcLogin {
        const val service = 1
        const val uri = 2
        const val host = 3
        const val userCode = 4
        const val expiresS = 5
        const val seq = 6
    }
    object SvcLoginEnd {
        const val service = 1
        const val seq = 2
        const val result = 3
        const val reason = 4
    }
    object SvcPkce {
        const val service = 1
        const val authorizeUrl = 2
        const val host = 3
        const val redirectPrefix = 4
        const val seq = 5
    }
    object SvcPkceReply {
        const val redirect = 1
    }
    object SvcKeys {
        const val service = 1
        const val key = 2
    }
    object ReceiverMode {
        const val on = 1
    }
    object SvcLoginStart {
        const val service = 1
    }
    object SvcLoginStartReply {
        const val seq = 1
    }
    object SvcLogout {
        const val service = 1
        const val account = 2
        const val downloads = 3
    }
    object SvcState {
        const val service = 1
    }
    object AppBegin {
        const val id = 1
        const val version = 2
        const val size = 3
        const val sha = 4
    }
    object AppBeginReply {
        const val offset = 1
        const val stage = 2
    }
    object AppData {
        const val offset = 1
        const val `data` = 2
    }
    object AppEnd {
        const val sha = 1
    }
    object AppAbort {
        const val offset = 1
        const val code = 2
    }
    object AppState {
        const val id = 1
        const val version = 2
        const val state = 3
        const val text = 4
        const val stage = 5
    }
    object LibDelete {
        const val track = 1
        const val album = 2
        const val count = 3
        const val snapRev = 4
        const val bindToken = 5
        const val bootId = 6
    }
    object LibDeleteReply {
        const val deleted = 1
        const val failed = 2
    }
    object BindAskReply {
        const val bindToken = 1
    }
    object ScrobAuthMsg {
        const val rev = 1
        const val enabled = 2
        const val auth = 3
        const val bindToken = 4
    }
    object QpGet {
        const val offset = 1
        const val count = 2
        const val rev = 3
        const val full = 4
    }
    object QpGetReply {
        const val rev = 1
        const val snapRev = 2
        const val offset = 3
        const val total = 4
        const val more = 5
        const val item = 6
        const val waiting = 7
        const val counts = 8
    }
    object QpPin {
        const val kind = 1
        const val key = 2
        const val on = 3
        const val snapRev = 4
    }
    object QpPinReply {
        const val rev = 1
    }
    object PlEdit {
        const val op = 1
        const val source = 2
        const val favorites = 3
        const val track = 4
        const val view = 5
        const val parent = 6
        const val libRev = 7
        const val snapRev = 8
        const val row = 9
        const val step = 10
        const val bindToken = 11
        const val bootId = 12
        const val to = 14
        const val name = 15
    }
    object PlEditReply {
        const val added = 1
        const val name = 2
        const val source = 3
        const val row = 4
        const val libRev = 5
    }
    object TrackInfo {
        const val track = 1
        const val snapRev = 2
    }
    object TrackInfoReply {
        const val line = 1
        const val pathRow = 2
        const val snapRev = 3
        const val genreRow = 4
        const val key = 5
    }
    object WebPairBegin {
        const val commit = 1
    }
    object WebPairBeginReply {
        const val key = 1
        const val nonce = 2
    }
    object WebPairEnd {
        const val key = 1
        const val nonce = 2
        const val label = 3
    }
    object WebPairEndReply {
        const val tokenId = 1
    }
    object WebAuth {
        const val tokenId = 1
        const val proof = 2
    }
    object WebAuthReply {
        const val name = 1
    }
    object WebSealed {
        const val ctr = 1
        const val frame = 2
        const val mac = 3
    }
    object DevName {
        const val name = 1
    }
    object DevNameReply {
        const val name = 1
    }
    object StorageGetReply {
        const val totalMiB = 1
        const val freeMiB = 2
        const val part = 3
        const val fs = 4
    }
    object CardList {
        const val dir = 1
        const val offset = 2
        const val rev = 3
    }
    object CardListReply {
        const val rev = 1
        const val total = 2
        const val offset = 3
        const val more = 4
        const val entry = 5
    }
    object TrashList {
        const val offset = 1
    }
    object TrashListReply {
        const val total = 1
        const val more = 2
        const val entry = 3
    }
    object CardOp {
        const val op = 1
        const val path = 2
        const val to = 3
        const val rev = 4
        const val trash = 5
        const val upload = 6
    }
    object CardOpReply {
        const val done = 1
        const val failed = 2
        const val failedPath = 3
        const val dropped = 4
        const val lists = 5
        const val failedWhy = 6
    }
    object CardPut {
        const val path = 1
        const val size = 2
        const val mtime = 3
        const val replace = 4
        const val restart = 5
    }
    object CardPutReply {
        const val id = 1
        const val offset = 2
    }
    object CardData {
        const val id = 1
        const val offset = 2
        const val `data` = 3
    }
    object CardMark {
        const val id = 1
        const val offset = 2
        const val sha256 = 3
    }
    object CardMarkReply {
        const val good = 1
    }
    object CardEnd {
        const val id = 1
        const val sha256 = 2
    }
    object CardEndReply {
        const val path = 1
    }
    object CardAck {
        const val id = 1
        const val durable = 2
        const val code = 3
        const val text = 4
        const val wrote = 5
    }
    object WebAccount {
        const val user = 1
        const val salt = 2
        const val iterations = 3
        const val verifier = 4
    }
    object WebAccountReply {
        const val tokenId = 1
    }
    object WebLoginInfo {
        const val user = 1
    }
    object WebLoginInfoReply {
        const val salt = 1
        const val iterations = 2
    }
    object WebLoginBegin {
        const val user = 1
        const val share = 2
    }
    object WebLoginBeginReply {
        const val share = 1
        const val confirm = 2
    }
    object WebLoginEnd {
        const val confirm = 1
        const val remember = 2
        const val label = 3
    }
    object WebLoginEndReply {
        const val name = 1
        const val tokenId = 2
    }
    object WebPlay {
        const val track = 1
        const val snapRev = 2
        const val handoff = 3
    }
    object WebPlayReply {
        const val stream = 1
        const val mime = 2
        const val size = 3
        const val playId = 4
        const val durationMs = 5
        const val beginMs = 6
        const val endMs = 7
        const val gainTrack = 8
        const val gainAlbum = 9
        const val handoffMs = 10
        const val untagged = 11
    }
    object WebPlayed {
        const val playId = 1
        const val positionMs = 2
        const val playing = 3
        const val seek = 4
        const val shuffle = 5
        const val repeat = 6
        const val volumePct = 7
    }
    object WebPlayEnd {
        const val playId = 1
    }
    object CardPlan {
        const val dir = 1
        const val bytes = 2
        const val files = 3
        const val dirs = 4
    }
    object CardPlanReply {
        const val ok = 1
        const val free = 2
        const val shortfall = 3
        const val dataShortfall = 5
    }
    object LibIndex {
        const val view = 1
        const val parent = 2
        const val key = 3
        const val libRev = 4
        const val snapRev = 5
    }
    object LibIndexReply {
        const val offset = 1
        const val total = 2
        const val libRev = 3
        const val snapRev = 4
    }
    object WebRemote {
        const val playId = 1
        const val cmd = 2
        const val seekMs = 3
        const val on = 4
        const val repeat = 5
        const val volumeStep = 6
    }
    object UpdNotice {
        const val sig = 1
        const val notes = 2
        const val player = 3
    }
    object UpdNoticeReply {
        const val due = 1
    }
    object UpdWant {
        const val version = 1
        const val seq = 2
        const val hash = 3
    }
    object UpdWantFail {
        const val version = 1
        const val seq = 2
        const val code = 3
    }
    object WebScrobGetReply {
        const val svc = 1
        const val pair = 2
        const val online = 3
        const val sign = 4
        const val tokenGen = 5
        const val leftMs = 6
    }
    object WebScrobLastfm {
        const val start = 1
    }
    object WebScrobLastfmReply {
        const val sign = 1
        const val tokenGen = 2
        const val leftMs = 3
        const val link = 4
    }
    object WebScrobLb {
        const val token = 1
    }
    object WebScrobLbReply {
        const val user = 1
    }
    object WebScrobOut {
        const val service = 1
    }
    object WebScrob {
        const val svc = 1
        const val pair = 2
        const val online = 3
        const val sign = 4
        const val tokenGen = 5
        const val leftMs = 6
    }
    object PkgBegin {
        const val board = 1
        const val size = 2
        const val sha = 3
        const val sig = 4
        const val go = 5
    }
    object PkgBeginReply {
        const val offset = 1
    }
    object PkgData {
        const val offset = 1
        const val `data` = 2
    }
    object PkgEnd {
        const val sha = 1
        const val go = 2
    }
    object PkgAbort {
        const val offset = 1
        const val code = 2
    }
    object LrcDoc {
        const val track = 1
        const val libRev = 2
        const val snapRev = 3
        const val rawBytes = 4
        const val `data` = 5
        const val crc = 6
        const val src = 7
    }
    object LrcDocReply {
        const val lyrics = 1
        const val lyricsPlain = 2
        const val lyricsSyl = 3
    }
    object FetchSkip {
        const val libRev = 1
        const val snapRev = 2
        const val give = 3
        const val track = 4
        const val name = 5
        const val album = 6
    }
    object FetchSkipReply {
        const val taken = 1
        const val skip = 2
        const val more = 3
    }
    object Error {
        const val code = 1
        const val text = 2
        const val refused = 3
        const val detail = 4
        const val copy = 5
        const val heldGo = 6
    }
    object Row {
        const val key = 1
        const val label = 2
        const val pivot = 3
        const val kind = 4
        const val `value` = 5
        const val min = 6
        const val max = 7
        const val step = 8
        const val word = 9
        const val flag = 10
        const val sub = 11
        const val page = 12
        const val draft = 13
        const val role = 14
    }
    object EqName {
        const val key = 1
        const val name = 2
        const val preset = 3
    }
    object Profile {
        const val preamp10 = 1
        const val band = 2
        const val autoPreamp = 3
    }
    object Band {
        const val type = 1
        const val grid = 2
        const val milliHz = 3
        const val gain10 = 4
        const val q100 = 5
    }
    object QueueItem {
        const val track = 1
        const val title = 2
        const val artists = 3
        const val mbids = 4
        const val album = 5
        const val durationMs = 6
        const val lyrics = 7
        const val lyricsPlain = 8
        const val phoneFile = 9
        const val service = 10
        const val serviceKey = 11
        const val book = 12
        const val row = 13
        const val origin = 14
        const val lyricsSyl = 15
        const val isrc = 16
        const val lyricsFrom = 17
        const val lyricsWant = 18
    }
    object LibRow {
        const val name = 1
        const val count = 2
        const val first = 3
        const val key = 4
        const val mbid = 5
        const val artist = 6
        const val art = 7
        const val noDelete = 9
        const val album = 10
        const val albumKey = 11
        const val albumArtist = 12
        const val writable = 13
        const val codec = 14
        const val durationMs = 15
        const val year = 16
        const val favorite = 17
        const val spotMs = 18
        const val trackNo = 19
        const val genre = 20
        const val added = 21
    }
    object ImgEntry {
        const val name = 1
        const val mbid = 2
        const val origin = 3
        const val full = 4
        const val shownS = 5
        const val crc = 6
        const val srcCrc = 7
        const val prov = 8
        const val srcMadeS = 9
    }
    object LyrLine {
        const val ms = 1
        const val text = 2
        const val endMs = 3
        const val words = 4
        const val role = 5
    }
    object LyrRole {
        const val kind = 1
        const val text = 2
        const val words = 3
    }
    object EqSlot {
        const val key = 1
        const val label = 2
    }
    object Graphic {
        const val preamp10 = 1
        const val band = 2
    }
    object GraphicBand {
        const val grid = 1
        const val gain10 = 2
    }
    object PlayEntry {
        const val seq = 1
        const val startLocalS = 2
        const val playedMs = 3
        const val durationMs = 4
        const val track = 5
        const val title = 6
        const val artist = 7
        const val artists = 8
        const val mbids = 9
        const val album = 10
        const val albumArtist = 11
        const val trackNo = 12
        const val zoneS = 13
        const val liveSeen = 14
        const val phoneFile = 15
        const val service = 16
        const val serviceKey = 17
        const val exposed = 18
        const val sentTo = 19
    }
    object PhoneItem {
        const val file = 1
        const val rev = 2
        const val size = 3
        const val mime = 4
        const val durationMs = 5
        const val title = 6
        const val artists = 7
        const val album = 8
        const val albumArtist = 9
        const val trackNo = 10
        const val discNo = 11
        const val art = 12
        const val rate = 19
        const val bits = 20
    }
    object SvcKey {
        const val name = 1
        const val `value` = 2
    }
    object SvcInfo {
        const val id = 1
        const val name = 2
        const val secret = 3
        const val pkce = 4
        const val signedIn = 5
        const val account = 6
        const val downloads = 7
    }
    object ScrobAuth {
        const val service = 1
        const val user = 2
        const val secret = 3
        const val apiKey = 4
        const val apiSecret = 5
    }
    object ScrobDone {
        const val seq = 1
        const val startS = 2
        const val artist = 3
        const val title = 4
        const val sentTo = 5
    }
    object QpItem {
        const val section = 1
        const val kind = 2
        const val name = 3
        const val key = 4
        const val first = 5
        const val count = 6
        const val artist = 7
        const val service = 8
        const val serviceKey = 9
    }
    object LibSection {
        const val letter = 1
        const val rows = 2
    }
    object StoragePart {
        const val kind = 1
        const val mib = 2
        const val files = 3
    }
    object CardRow {
        const val name = 1
        const val dir = 2
        const val size = 3
        const val mtime = 4
        const val track = 5
        const val locked = 6
    }
    object TrashRow {
        const val id = 1
        const val path = 2
        const val dir = 3
        const val size = 4
        const val files = 5
    }
    object AboutLine {
        const val title = 1
        const val `value` = 2
        const val mixed = 3
    }
    object PkgWent {
        const val version = 1
        const val seq = 2
        const val why = 3
    }
    object Prov {
        const val by = 1
        const val id = 2
        const val at = 3
        const val unit = 4
        const val clock = 5
        const val source = 6
        const val credit = 7
        const val sha256 = 8
    }
    object SkipRec {
        const val kind = 1
        const val track = 2
        const val name = 3
        const val album = 4
        const val src = 5
        const val req = 6
        const val ageS = 7
    }
    object ScrobSvcRow {
        const val service = 1
        const val row = 2
        const val user = 3
    }
    val scopes: Map<String, Map<Int, Field>> = mapOf(
        "HELLO" to mapOf(
            1 to Field(1, "magic", Base.U32, null, false),
            2 to Field(2, "major", Base.U16, null, false),
            3 to Field(3, "minor", Base.U16, null, false),
            4 to Field(4, "appVersion", Base.STR, null, false),
            5 to Field(5, "features", Base.U64, null, false),
        ),
        "HELLO.reply" to mapOf(
            1 to Field(1, "magic", Base.U32, null, false),
            2 to Field(2, "major", Base.U16, null, false),
            3 to Field(3, "minor", Base.U16, null, false),
            4 to Field(4, "board", Base.STR, null, false),
            5 to Field(5, "version", Base.STR, null, false),
            6 to Field(6, "screenW", Base.U16, null, false),
            7 to Field(7, "screenH", Base.U16, null, false),
            8 to Field(8, "backdropW", Base.U16, null, false),
            9 to Field(9, "backdropH", Base.U16, null, false),
            10 to Field(10, "maxPayload", Base.U32, null, false),
            11 to Field(11, "idleMs", Base.U32, null, false),
            12 to Field(12, "busyMs", Base.U32, null, false),
            13 to Field(13, "features", Base.U64, null, false),
            14 to Field(14, "libRev", Base.U32, null, false),
            15 to Field(15, "settingsRev", Base.U32, null, false),
            16 to Field(16, "snapRev", Base.U32, null, false),
            17 to Field(17, "eqSlot", Base.RECORD, "EqSlot", true),
            18 to Field(18, "bandTypes", Base.ENUM, "BAND_TYPE", true),
            19 to Field(19, "phoneMime", Base.STR, null, true),
            20 to Field(20, "phoneMaxRate", Base.U32, null, false),
            21 to Field(21, "phoneMaxBits", Base.U8, null, false),
            22 to Field(22, "service", Base.RECORD, "SvcInfo", true),
            23 to Field(23, "bindToken", Base.BYTES, null, false),
            24 to Field(24, "bootId", Base.U64, null, false),
            25 to Field(25, "webNonce", Base.BYTES, null, false),
            26 to Field(26, "webId", Base.BYTES, null, false),
            27 to Field(27, "webAccount", Base.BOOL, null, false),
            28 to Field(28, "aboutLine", Base.RECORD, "AboutLine", true),
            29 to Field(29, "imageBuild", Base.STR, null, false),
            30 to Field(30, "imageVersion", Base.STR, null, false),
            31 to Field(31, "pkgMinSeq", Base.U32, null, false),
            32 to Field(32, "pkgArmed", Base.STR, null, false),
            33 to Field(33, "pkgGoMin", Base.U32, null, false),
            34 to Field(34, "pkgPrompt", Base.STR, null, false),
            35 to Field(35, "pkgWent", Base.RECORD, "PkgWent", false),
            36 to Field(36, "updateFile", Base.STR, null, false),
            37 to Field(37, "playlistsOff", Base.BOOL, null, false),
            38 to Field(38, "webUsbSetup", Base.BOOL, null, false),
        ),
        "BYE" to mapOf(
            1 to Field(1, "reason", Base.ENUM, "BYE_REASON", false),
            2 to Field(2, "major", Base.U16, null, false),
            3 to Field(3, "minor", Base.U16, null, false),
        ),
        "STATE" to mapOf(
            1 to Field(1, "source", Base.ENUM, "SOURCE", false),
            2 to Field(2, "output", Base.ENUM, "OUTPUT", false),
            3 to Field(3, "track", Base.U64, null, false),
            4 to Field(4, "title", Base.STR, null, false),
            5 to Field(5, "artist", Base.STR, null, false),
            6 to Field(6, "artists", Base.STR, null, true),
            7 to Field(7, "mbids", Base.STR, null, true),
            8 to Field(8, "durationMs", Base.U32, null, false),
            9 to Field(9, "positionMs", Base.U32, null, false),
            10 to Field(10, "sampleMs", Base.U64, null, false),
            11 to Field(11, "sentMs", Base.U64, null, false),
            12 to Field(12, "playing", Base.BOOL, null, false),
            13 to Field(13, "shuffle", Base.BOOL, null, false),
            14 to Field(14, "repeat", Base.ENUM, "REPEAT", false),
            15 to Field(15, "volume", Base.U16, null, false),
            16 to Field(16, "maxVolume", Base.U16, null, false),
            17 to Field(17, "battery", Base.U8, null, false),
            18 to Field(18, "queueRev", Base.U32, null, false),
            19 to Field(19, "slot", Base.U32, null, false),
            20 to Field(20, "slots", Base.U32, null, false),
            21 to Field(21, "libRev", Base.U32, null, false),
            22 to Field(22, "album", Base.STR, null, false),
            23 to Field(23, "sleepLeftS", Base.U32, null, false),
            24 to Field(24, "charging", Base.BOOL, null, false),
            25 to Field(25, "cardFreeMiB", Base.U32, null, false),
            26 to Field(26, "cardTotalMiB", Base.U32, null, false),
            27 to Field(27, "volumePct", Base.U8, null, false),
            28 to Field(28, "volumeStepPct", Base.U8, null, false),
            29 to Field(29, "lyrics", Base.BOOL, null, false),
            30 to Field(30, "maxVolumePct", Base.U8, null, false),
            31 to Field(31, "favorite", Base.BOOL, null, false),
            32 to Field(32, "snapRev", Base.U32, null, false),
            33 to Field(33, "lyricsPlain", Base.BOOL, null, false),
            34 to Field(34, "lyricsCrc", Base.U32, null, false),
            35 to Field(35, "positionHeld", Base.BOOL, null, false),
            36 to Field(36, "eqSlot", Base.STR, null, false),
            37 to Field(37, "card", Base.ENUM, "CARD", false),
            38 to Field(38, "lyricsOffsetMs", Base.I32, null, false),
            39 to Field(39, "receiver", Base.BOOL, null, false),
            40 to Field(40, "playLogSeq", Base.U32, null, false),
            41 to Field(41, "phoneName", Base.STR, null, false),
            42 to Field(42, "phoneArtCrc", Base.U32, null, false),
            43 to Field(43, "phoneTrackNo", Base.U32, null, false),
            44 to Field(44, "phoneTracks", Base.U32, null, false),
            45 to Field(45, "phoneFile", Base.U64, null, false),
            46 to Field(46, "buffering", Base.BOOL, null, false),
            47 to Field(47, "aheadMs", Base.U32, null, false),
            48 to Field(48, "imgHold", Base.BOOL, null, false),
            49 to Field(49, "updHold", Base.BOOL, null, false),
            50 to Field(50, "eqEarSlot", Base.STR, null, false),
            51 to Field(51, "service", Base.STR, null, false),
            52 to Field(52, "serviceKey", Base.U64, null, false),
            53 to Field(53, "cardLogSeq", Base.U32, null, false),
            54 to Field(54, "scrobAuthRev", Base.U32, null, false),
            55 to Field(55, "scrobRefused", Base.U8, null, false),
            56 to Field(56, "qpRev", Base.U32, null, false),
            57 to Field(57, "scanFound", Base.U32, null, false),
            58 to Field(58, "book", Base.BOOL, null, false),
            59 to Field(59, "speedPct", Base.U16, null, false),
            60 to Field(60, "sleepEnd", Base.BOOL, null, false),
            61 to Field(61, "scanFailed", Base.BOOL, null, false),
            62 to Field(62, "listKey", Base.STR, null, false),
            63 to Field(63, "genre", Base.STR, null, false),
            64 to Field(64, "folder", Base.STR, null, false),
            65 to Field(65, "albumKey", Base.STR, null, false),
            66 to Field(66, "aboutLine", Base.RECORD, "AboutLine", true),
            67 to Field(67, "appsWord", Base.STR, null, false),
            68 to Field(68, "scrobParked", Base.U8, null, false),
            69 to Field(69, "scrobWord", Base.STR, null, false),
            71 to Field(71, "lyricsSyl", Base.U8, null, false),
            72 to Field(72, "lyricsCrcFull", Base.U32, null, false),
            73 to Field(73, "isrc", Base.STR, null, false),
            74 to Field(74, "lyricsFrom", Base.ENUM, "FETCH_SRC", false),
            75 to Field(75, "lyricsWant", Base.BOOL, null, false),
            76 to Field(76, "artRev", Base.U32, null, false),
            77 to Field(77, "cardQueue", Base.BOOL, null, false),
            78 to Field(78, "heart", Base.ENUM, "HEART", false),
        ),
        "SCHEMA" to mapOf(
            1 to Field(1, "pivot", Base.STR, null, false),
            2 to Field(2, "offset", Base.U32, null, false),
            3 to Field(3, "total", Base.U32, null, false),
            4 to Field(4, "more", Base.BOOL, null, false),
            5 to Field(5, "row", Base.RECORD, "Row", true),
            6 to Field(6, "rev", Base.U32, null, false),
            7 to Field(7, "pivotIndex", Base.U8, null, false),
            8 to Field(8, "pivotCount", Base.U8, null, false),
        ),
        "SETTINGS" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "text", Base.STR, null, false),
        ),
        "EQ" to mapOf(
            1 to Field(1, "output", Base.ENUM, "EQ_OUTPUT", false),
            2 to Field(2, "key", Base.STR, null, false),
            3 to Field(3, "profile", Base.RECORD, "EqName", true),
            4 to Field(4, "ints", Base.RECORD, "Profile", false),
            5 to Field(5, "offset", Base.U32, null, false),
            6 to Field(6, "total", Base.U32, null, false),
            7 to Field(7, "more", Base.BOOL, null, false),
            8 to Field(8, "slot", Base.STR, null, false),
            9 to Field(9, "mode", Base.ENUM, "EQ_MODE", false),
            10 to Field(10, "graphicKey", Base.STR, null, false),
            11 to Field(11, "graphicName", Base.RECORD, "EqName", true),
            12 to Field(12, "gains", Base.RECORD, "Graphic", false),
            13 to Field(13, "graphicOffset", Base.U32, null, false),
            14 to Field(14, "graphicTotal", Base.U32, null, false),
            15 to Field(15, "on", Base.BOOL, null, false),
            16 to Field(16, "target", Base.U32, null, false),
            17 to Field(17, "headset", Base.STR, null, false),
            18 to Field(18, "gainMin10", Base.I32, null, false),
            19 to Field(19, "gainMax10", Base.I32, null, false),
            20 to Field(20, "origin", Base.STR, null, false),
            21 to Field(21, "total10", Base.I32, null, false),
            22 to Field(22, "totalOff", Base.STR, null, false),
            23 to Field(23, "peak10", Base.I32, null, false),
            24 to Field(24, "act", Base.ENUM, "EQ_PRESET_OP", true),
        ),
        "QUEUE" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "offset", Base.U32, null, false),
            3 to Field(3, "total", Base.U32, null, false),
            4 to Field(4, "more", Base.BOOL, null, false),
            5 to Field(5, "item", Base.RECORD, "QueueItem", true),
        ),
        "LIB" to mapOf(
            1 to Field(1, "libRev", Base.U32, null, false),
            2 to Field(2, "view", Base.ENUM, "VIEW", false),
            3 to Field(3, "parent", Base.STR, null, false),
            4 to Field(4, "offset", Base.U32, null, false),
            5 to Field(5, "total", Base.U32, null, false),
            6 to Field(6, "more", Base.BOOL, null, false),
            7 to Field(7, "row", Base.RECORD, "LibRow", true),
            8 to Field(8, "snapRev", Base.U32, null, false),
            9 to Field(9, "section", Base.RECORD, "LibSection", true),
        ),
        "LIVE" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "text", Base.STR, null, false),
        ),
        "TRANSPORT" to mapOf(
            1 to Field(1, "cmd", Base.ENUM, "TRANSPORT_CMD", false),
            2 to Field(2, "seekMs", Base.U32, null, false),
            3 to Field(3, "on", Base.BOOL, null, false),
            4 to Field(4, "repeat", Base.ENUM, "REPEAT", false),
            5 to Field(5, "skipMs", Base.I32, null, false),
            6 to Field(6, "speedPct", Base.U16, null, false),
        ),
        "VOLUME" to mapOf(
            1 to Field(1, "set", Base.U16, null, false),
            2 to Field(2, "step", Base.I32, null, false),
            3 to Field(3, "percent", Base.U8, null, false),
        ),
        "SET" to mapOf(
            1 to Field(1, "text", Base.STR, null, false),
        ),
        "SET.reply" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "kept", Base.STR, null, true),
            3 to Field(3, "refused", Base.STR, null, true),
        ),
        "DRAFT" to mapOf(
            1 to Field(1, "kind", Base.ENUM, "DRAFT_KIND", false),
            2 to Field(2, "value", Base.STR, null, false),
            3 to Field(3, "role", Base.ENUM, "BT_ROLE", false),
            4 to Field(4, "minutes", Base.U32, null, false),
            5 to Field(5, "unixS", Base.I64, null, false),
            6 to Field(6, "zoneS", Base.I32, null, false),
            7 to Field(7, "automatic", Base.BOOL, null, false),
            8 to Field(8, "sleepEnd", Base.BOOL, null, false),
        ),
        "DRAFT.reply" to mapOf(
            1 to Field(1, "status", Base.ENUM, "DRAFT_STATUS", false),
        ),
        "EQ_SET" to mapOf(
            1 to Field(1, "output", Base.ENUM, "EQ_OUTPUT", false),
            2 to Field(2, "key", Base.STR, null, false),
            3 to Field(3, "ints", Base.RECORD, "Profile", false),
            4 to Field(4, "slot", Base.STR, null, false),
            5 to Field(5, "mode", Base.ENUM, "EQ_MODE", false),
            6 to Field(6, "graphicKey", Base.STR, null, false),
            7 to Field(7, "gains", Base.RECORD, "Graphic", false),
            8 to Field(8, "on", Base.BOOL, null, false),
            9 to Field(9, "target", Base.U32, null, false),
        ),
        "PLAY" to mapOf(
            1 to Field(1, "view", Base.ENUM, "VIEW", false),
            2 to Field(2, "parent", Base.STR, null, false),
            3 to Field(3, "libRev", Base.U32, null, false),
            4 to Field(4, "start", Base.U32, null, false),
            5 to Field(5, "shuffle", Base.BOOL, null, false),
            6 to Field(6, "track", Base.U64, null, true),
            7 to Field(7, "snapRev", Base.U32, null, false),
            8 to Field(8, "phoneList", Base.U32, null, false),
            9 to Field(9, "service", Base.STR, null, false),
            10 to Field(10, "serviceKey", Base.U64, null, false),
            11 to Field(11, "startMs", Base.U32, null, false),
            12 to Field(12, "paused", Base.BOOL, null, false),
            13 to Field(13, "order", Base.U16, null, true),
            14 to Field(14, "fromPlay", Base.U32, null, false),
            15 to Field(15, "origins", Base.STR, null, true),
            16 to Field(16, "entryOrigin", Base.U16, null, true),
            17 to Field(17, "dropMissing", Base.BOOL, null, false),
            18 to Field(18, "whole", Base.BOOL, null, false),
        ),
        "QUEUE_OP" to mapOf(
            1 to Field(1, "cmd", Base.ENUM, "QUEUE_CMD", false),
            2 to Field(2, "rev", Base.U32, null, false),
            3 to Field(3, "offset", Base.U32, null, false),
            4 to Field(4, "count", Base.U32, null, false),
            5 to Field(5, "slot", Base.U32, null, false),
            6 to Field(6, "to", Base.U32, null, false),
            7 to Field(7, "track", Base.U64, null, true),
            8 to Field(8, "view", Base.ENUM, "VIEW", false),
            9 to Field(9, "parent", Base.STR, null, false),
            10 to Field(10, "libRev", Base.U32, null, false),
            11 to Field(11, "snapRev", Base.U32, null, false),
            12 to Field(12, "phoneList", Base.U32, null, false),
            13 to Field(13, "startMs", Base.U32, null, false),
            14 to Field(14, "paused", Base.BOOL, null, false),
            15 to Field(15, "fromPlay", Base.U32, null, false),
        ),
        "QUEUE_OP.reply" to mapOf(
            1 to Field(1, "added", Base.U32, null, false),
            2 to Field(2, "rev", Base.U32, null, false),
        ),
        "LIB_GET" to mapOf(
            1 to Field(1, "view", Base.ENUM, "VIEW", false),
            2 to Field(2, "parent", Base.STR, null, false),
            3 to Field(3, "offset", Base.U32, null, false),
            4 to Field(4, "count", Base.U32, null, false),
            5 to Field(5, "libRev", Base.U32, null, false),
            6 to Field(6, "snapRev", Base.U32, null, false),
        ),
        "LIB_GET.reply" to mapOf(
            1 to Field(1, "next", Base.U32, null, false),
        ),
        "ACTION" to mapOf(
            1 to Field(1, "cmd", Base.ENUM, "ACTION_CMD", false),
            2 to Field(2, "track", Base.U64, null, false),
            3 to Field(3, "service", Base.STR, null, false),
            4 to Field(4, "serviceKey", Base.U64, null, false),
            5 to Field(5, "heart", Base.ENUM, "HEART", false),
        ),
        "ART_GET" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "px", Base.U16, null, false),
            3 to Field(3, "offset", Base.U32, null, false),
            4 to Field(4, "have", Base.U32, null, false),
            5 to Field(5, "service", Base.STR, null, false),
            6 to Field(6, "serviceKey", Base.U64, null, false),
        ),
        "ART_GET.reply" to mapOf(
            1 to Field(1, "crc", Base.U32, null, false),
            2 to Field(2, "total", Base.U32, null, false),
            3 to Field(3, "w", Base.U16, null, false),
            4 to Field(4, "h", Base.U16, null, false),
            5 to Field(5, "offset", Base.U32, null, false),
            6 to Field(6, "data", Base.BYTES, null, false),
            7 to Field(7, "art", Base.U64, null, false),
        ),
        "LRC_PUT" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "libRev", Base.U32, null, false),
            3 to Field(3, "text", Base.BYTES, null, false),
            4 to Field(4, "crc", Base.U32, null, false),
            5 to Field(5, "snapRev", Base.U32, null, false),
            6 to Field(6, "phoneFile", Base.U64, null, false),
            7 to Field(7, "src", Base.ENUM, "FETCH_SRC", false),
        ),
        "LRC_PUT.reply" to mapOf(
            1 to Field(1, "lyrics", Base.BOOL, null, false),
            2 to Field(2, "lyricsPlain", Base.BOOL, null, false),
            3 to Field(3, "lyricsSyl", Base.U8, null, false),
        ),
        "LRC_DEL" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "phoneFile", Base.U64, null, false),
            3 to Field(3, "crc", Base.U32, null, false),
            4 to Field(4, "offsetMs", Base.I32, null, false),
        ),
        "LRC_DEL.reply" to mapOf(
            1 to Field(1, "lyrics", Base.BOOL, null, false),
            2 to Field(2, "lyricsPlain", Base.BOOL, null, false),
        ),
        "UPD_BEGIN" to mapOf(
            1 to Field(1, "board", Base.STR, null, false),
            2 to Field(2, "size", Base.U32, null, false),
            3 to Field(3, "md5", Base.STR, null, false),
            4 to Field(4, "sig", Base.BYTES, null, false),
        ),
        "UPD_BEGIN.reply" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
        ),
        "UPD_DATA" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "data", Base.BYTES, null, false),
        ),
        "UPD_END" to mapOf(
            1 to Field(1, "md5", Base.STR, null, false),
        ),
        "UPD_ABORT" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "code", Base.ENUM, "ABORT_CODE", false),
        ),
        "IMG_BEGIN" to mapOf(
            1 to Field(1, "kind", Base.ENUM, "IMG_KIND", false),
            2 to Field(2, "name", Base.STR, null, false),
            3 to Field(3, "mbid", Base.STR, null, false),
            4 to Field(4, "total", Base.U32, null, false),
            5 to Field(5, "crc", Base.U32, null, false),
            6 to Field(6, "w", Base.U16, null, false),
            7 to Field(7, "h", Base.U16, null, false),
            8 to Field(8, "wrongArtist", Base.BOOL, null, false),
            9 to Field(9, "source", Base.STR, null, false),
            10 to Field(10, "credit", Base.STR, null, false),
            11 to Field(11, "origin", Base.ENUM, "IMG_ORIGIN", false),
            12 to Field(12, "focusX", Base.U16, null, false),
            13 to Field(13, "focusY", Base.U16, null, false),
            14 to Field(14, "full", Base.BOOL, null, false),
        ),
        "IMG_BEGIN.reply" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "crc", Base.U32, null, false),
        ),
        "IMG_DATA" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "data", Base.BYTES, null, false),
        ),
        "IMG_END" to mapOf(
            1 to Field(1, "crc", Base.U32, null, false),
        ),
        "IMG_LIST" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "count", Base.U32, null, false),
        ),
        "IMG_LIST.reply" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "total", Base.U32, null, false),
            3 to Field(3, "more", Base.BOOL, null, false),
            4 to Field(4, "entry", Base.RECORD, "ImgEntry", true),
            5 to Field(5, "bytes", Base.U64, null, false),
            6 to Field(6, "cap", Base.U64, null, false),
            7 to Field(7, "srcRoom", Base.U64, null, false),
        ),
        "IMG_DEL" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
        ),
        "IMG_ABORT" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "offset", Base.U32, null, false),
            3 to Field(3, "code", Base.ENUM, "ABORT_CODE", false),
        ),
        "EQ_PRESET" to mapOf(
            1 to Field(1, "op", Base.ENUM, "EQ_PRESET_OP", false),
            2 to Field(2, "output", Base.ENUM, "EQ_OUTPUT", false),
            3 to Field(3, "key", Base.STR, null, false),
            4 to Field(4, "name", Base.STR, null, false),
            5 to Field(5, "ints", Base.RECORD, "Profile", false),
            6 to Field(6, "replace", Base.BOOL, null, false),
            7 to Field(7, "slot", Base.STR, null, false),
            8 to Field(8, "mode", Base.ENUM, "EQ_MODE", false),
            9 to Field(9, "gains", Base.RECORD, "Graphic", false),
            10 to Field(10, "target", Base.U32, null, false),
        ),
        "EQ_PRESET.reply" to mapOf(
            1 to Field(1, "key", Base.STR, null, false),
            2 to Field(2, "file", Base.STR, null, false),
        ),
        "ART_BLOCK" to mapOf(
            1 to Field(1, "cmd", Base.ENUM, "BLOCK_CMD", false),
            2 to Field(2, "name", Base.STR, null, false),
            3 to Field(3, "mbid", Base.STR, null, false),
            4 to Field(4, "crc", Base.U32, null, false),
        ),
        "LYR_GET" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "offset", Base.U32, null, false),
            3 to Field(3, "have", Base.U32, null, false),
            4 to Field(4, "phoneFile", Base.U64, null, false),
            5 to Field(5, "haveFull", Base.U32, null, false),
        ),
        "LYR_GET.reply" to mapOf(
            1 to Field(1, "crc", Base.U32, null, false),
            2 to Field(2, "kind", Base.ENUM, "LYRICS_KIND", false),
            3 to Field(3, "total", Base.U32, null, false),
            4 to Field(4, "offset", Base.U32, null, false),
            5 to Field(5, "more", Base.BOOL, null, false),
            6 to Field(6, "line", Base.RECORD, "LyrLine", true),
            7 to Field(7, "offsetMs", Base.I32, null, false),
            8 to Field(8, "crcFull", Base.U32, null, false),
        ),
        "ART_PICK" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "mbid", Base.STR, null, false),
        ),
        "ART_PICK.reply" to mapOf(
            1 to Field(1, "shown", Base.BOOL, null, false),
        ),
        "IMG_TAG" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "origin", Base.ENUM, "IMG_ORIGIN", false),
        ),
        "LYR_OFFSET" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "ms", Base.I32, null, false),
        ),
        "LYR_OFFSET.reply" to mapOf(
            1 to Field(1, "ms", Base.I32, null, false),
        ),
        "PLAYLOG_GET" to mapOf(
            1 to Field(1, "after", Base.U32, null, false),
            2 to Field(2, "count", Base.U32, null, false),
            3 to Field(3, "card", Base.BOOL, null, false),
        ),
        "PLAYLOG_GET.reply" to mapOf(
            1 to Field(1, "log", Base.U64, null, false),
            2 to Field(2, "newest", Base.U32, null, false),
            3 to Field(3, "more", Base.BOOL, null, false),
            4 to Field(4, "entry", Base.RECORD, "PlayEntry", true),
            5 to Field(5, "first", Base.U32, null, false),
            6 to Field(6, "held", Base.U32, null, false),
            7 to Field(7, "done", Base.RECORD, "ScrobDone", true),
            8 to Field(8, "doneLost", Base.BOOL, null, false),
            9 to Field(9, "zoneS", Base.I32, null, false),
        ),
        "PLAYLOG_ACK" to mapOf(
            1 to Field(1, "log", Base.U64, null, false),
            2 to Field(2, "upTo", Base.U32, null, false),
            3 to Field(3, "card", Base.BOOL, null, false),
            4 to Field(4, "doneUpTo", Base.U32, null, false),
        ),
        "STREAM_READ" to mapOf(
            1 to Field(1, "file", Base.U64, null, false),
            2 to Field(2, "rev", Base.U64, null, false),
            3 to Field(3, "offset", Base.U64, null, false),
            4 to Field(4, "len", Base.U32, null, false),
            5 to Field(5, "landed", Base.U64, null, false),
        ),
        "STREAM_READ.reply" to mapOf(
            1 to Field(1, "offset", Base.U64, null, false),
            2 to Field(2, "size", Base.U64, null, false),
            3 to Field(3, "data", Base.BYTES, null, false),
        ),
        "STREAM_CANCEL" to mapOf(
            1 to Field(1, "seq", Base.U16, null, true),
        ),
        "PHONE_LIST" to mapOf(
            1 to Field(1, "list", Base.U32, null, false),
            2 to Field(2, "offset", Base.U32, null, false),
            3 to Field(3, "total", Base.U32, null, false),
            4 to Field(4, "item", Base.RECORD, "PhoneItem", true),
        ),
        "PHONE_ART" to mapOf(
            1 to Field(1, "art", Base.STR, null, false),
            2 to Field(2, "px", Base.U16, null, false),
            3 to Field(3, "offset", Base.U32, null, false),
            4 to Field(4, "have", Base.U32, null, false),
        ),
        "PHONE_ART.reply" to mapOf(
            1 to Field(1, "crc", Base.U32, null, false),
            2 to Field(2, "total", Base.U32, null, false),
            3 to Field(3, "w", Base.U16, null, false),
            4 to Field(4, "h", Base.U16, null, false),
            5 to Field(5, "offset", Base.U32, null, false),
            6 to Field(6, "data", Base.BYTES, null, false),
        ),
        "SVC_LOGIN" to mapOf(
            1 to Field(1, "service", Base.STR, null, false),
            2 to Field(2, "uri", Base.STR, null, false),
            3 to Field(3, "host", Base.STR, null, false),
            4 to Field(4, "userCode", Base.STR, null, false),
            5 to Field(5, "expiresS", Base.U32, null, false),
            6 to Field(6, "seq", Base.U32, null, false),
        ),
        "SVC_LOGIN_END" to mapOf(
            1 to Field(1, "service", Base.STR, null, false),
            2 to Field(2, "seq", Base.U32, null, false),
            3 to Field(3, "result", Base.ENUM, "SVC_LOGIN_RESULT", false),
            4 to Field(4, "reason", Base.STR, null, false),
        ),
        "SVC_PKCE" to mapOf(
            1 to Field(1, "service", Base.STR, null, false),
            2 to Field(2, "authorizeUrl", Base.STR, null, false),
            3 to Field(3, "host", Base.STR, null, false),
            4 to Field(4, "redirectPrefix", Base.STR, null, false),
            5 to Field(5, "seq", Base.U32, null, false),
        ),
        "SVC_PKCE.reply" to mapOf(
            1 to Field(1, "redirect", Base.STR, null, false),
        ),
        "SVC_KEYS" to mapOf(
            1 to Field(1, "service", Base.STR, null, false),
            2 to Field(2, "key", Base.RECORD, "SvcKey", true),
        ),
        "RECEIVER_MODE" to mapOf(
            1 to Field(1, "on", Base.BOOL, null, false),
        ),
        "SVC_LOGIN_START" to mapOf(
            1 to Field(1, "service", Base.STR, null, false),
        ),
        "SVC_LOGIN_START.reply" to mapOf(
            1 to Field(1, "seq", Base.U32, null, false),
        ),
        "SVC_LOGOUT" to mapOf(
            1 to Field(1, "service", Base.STR, null, false),
            2 to Field(2, "account", Base.STR, null, false),
            3 to Field(3, "downloads", Base.U32, null, false),
        ),
        "SVC_STATE" to mapOf(
            1 to Field(1, "service", Base.RECORD, "SvcInfo", true),
        ),
        "APP_BEGIN" to mapOf(
            1 to Field(1, "id", Base.STR, null, false),
            2 to Field(2, "version", Base.U32, null, false),
            3 to Field(3, "size", Base.U32, null, false),
            4 to Field(4, "sha", Base.BYTES, null, false),
        ),
        "APP_BEGIN.reply" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "stage", Base.U32, null, false),
        ),
        "APP_DATA" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "data", Base.BYTES, null, false),
        ),
        "APP_END" to mapOf(
            1 to Field(1, "sha", Base.BYTES, null, false),
        ),
        "APP_ABORT" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "code", Base.ENUM, "ABORT_CODE", false),
        ),
        "APP_STATE" to mapOf(
            1 to Field(1, "id", Base.STR, null, false),
            2 to Field(2, "version", Base.U32, null, false),
            3 to Field(3, "state", Base.ENUM, "APP_RESULT", false),
            4 to Field(4, "text", Base.STR, null, false),
            5 to Field(5, "stage", Base.U32, null, false),
        ),
        "LIB_DELETE" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "album", Base.U64, null, false),
            3 to Field(3, "count", Base.U32, null, false),
            4 to Field(4, "snapRev", Base.U32, null, false),
            5 to Field(5, "bindToken", Base.BYTES, null, false),
            6 to Field(6, "bootId", Base.U64, null, false),
        ),
        "LIB_DELETE.reply" to mapOf(
            1 to Field(1, "deleted", Base.U32, null, false),
            2 to Field(2, "failed", Base.U32, null, false),
        ),
        "BIND_ASK.reply" to mapOf(
            1 to Field(1, "bindToken", Base.BYTES, null, false),
        ),
        "SCROB_AUTH" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "enabled", Base.U8, null, false),
            3 to Field(3, "auth", Base.RECORD, "ScrobAuth", true),
            4 to Field(4, "bindToken", Base.BYTES, null, false),
        ),
        "QP_GET" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "count", Base.U32, null, false),
            3 to Field(3, "rev", Base.U32, null, false),
            4 to Field(4, "full", Base.BOOL, null, false),
        ),
        "QP_GET.reply" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "snapRev", Base.U32, null, false),
            3 to Field(3, "offset", Base.U32, null, false),
            4 to Field(4, "total", Base.U32, null, false),
            5 to Field(5, "more", Base.BOOL, null, false),
            6 to Field(6, "item", Base.RECORD, "QpItem", true),
            7 to Field(7, "waiting", Base.BOOL, null, false),
            8 to Field(8, "counts", Base.U32, null, true),
        ),
        "QP_PIN" to mapOf(
            1 to Field(1, "kind", Base.ENUM, "QP_KIND", false),
            2 to Field(2, "key", Base.STR, null, false),
            3 to Field(3, "on", Base.BOOL, null, false),
            4 to Field(4, "snapRev", Base.U32, null, false),
        ),
        "QP_PIN.reply" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
        ),
        "PL_EDIT" to mapOf(
            1 to Field(1, "op", Base.ENUM, "PL_OP", false),
            2 to Field(2, "source", Base.STR, null, false),
            3 to Field(3, "favorites", Base.BOOL, null, false),
            4 to Field(4, "track", Base.U64, null, true),
            5 to Field(5, "view", Base.ENUM, "VIEW", false),
            6 to Field(6, "parent", Base.STR, null, false),
            7 to Field(7, "libRev", Base.U32, null, false),
            8 to Field(8, "snapRev", Base.U32, null, false),
            9 to Field(9, "row", Base.U32, null, false),
            10 to Field(10, "step", Base.I32, null, false),
            11 to Field(11, "bindToken", Base.BYTES, null, false),
            12 to Field(12, "bootId", Base.U64, null, false),
            14 to Field(14, "to", Base.U32, null, false),
            15 to Field(15, "name", Base.STR, null, false),
        ),
        "PL_EDIT.reply" to mapOf(
            1 to Field(1, "added", Base.U32, null, false),
            2 to Field(2, "name", Base.STR, null, false),
            3 to Field(3, "source", Base.STR, null, false),
            4 to Field(4, "row", Base.U32, null, false),
            5 to Field(5, "libRev", Base.U32, null, false),
        ),
        "TRACK_INFO" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "snapRev", Base.U32, null, false),
        ),
        "TRACK_INFO.reply" to mapOf(
            1 to Field(1, "line", Base.STR, null, true),
            2 to Field(2, "pathRow", Base.U32, null, false),
            3 to Field(3, "snapRev", Base.U32, null, false),
            4 to Field(4, "genreRow", Base.U32, null, false),
            5 to Field(5, "key", Base.STR, null, true),
        ),
        "WEB_PAIR_BEGIN" to mapOf(
            1 to Field(1, "commit", Base.BYTES, null, false),
        ),
        "WEB_PAIR_BEGIN.reply" to mapOf(
            1 to Field(1, "key", Base.BYTES, null, false),
            2 to Field(2, "nonce", Base.BYTES, null, false),
        ),
        "WEB_PAIR_END" to mapOf(
            1 to Field(1, "key", Base.BYTES, null, false),
            2 to Field(2, "nonce", Base.BYTES, null, false),
            3 to Field(3, "label", Base.STR, null, false),
        ),
        "WEB_PAIR_END.reply" to mapOf(
            1 to Field(1, "tokenId", Base.U32, null, false),
        ),
        "WEB_AUTH" to mapOf(
            1 to Field(1, "tokenId", Base.U32, null, false),
            2 to Field(2, "proof", Base.BYTES, null, false),
        ),
        "WEB_AUTH.reply" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
        ),
        "WEB_SEALED" to mapOf(
            1 to Field(1, "ctr", Base.U32, null, false),
            2 to Field(2, "frame", Base.BYTES, null, false),
            3 to Field(3, "mac", Base.BYTES, null, false),
        ),
        "DEV_NAME" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
        ),
        "DEV_NAME.reply" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
        ),
        "STORAGE_GET.reply" to mapOf(
            1 to Field(1, "totalMiB", Base.U32, null, false),
            2 to Field(2, "freeMiB", Base.U32, null, false),
            3 to Field(3, "part", Base.RECORD, "StoragePart", true),
            4 to Field(4, "fs", Base.ENUM, "CARD_FS", false),
        ),
        "CARD_LIST" to mapOf(
            1 to Field(1, "dir", Base.STR, null, false),
            2 to Field(2, "offset", Base.U32, null, false),
            3 to Field(3, "rev", Base.U32, null, false),
        ),
        "CARD_LIST.reply" to mapOf(
            1 to Field(1, "rev", Base.U32, null, false),
            2 to Field(2, "total", Base.U32, null, false),
            3 to Field(3, "offset", Base.U32, null, false),
            4 to Field(4, "more", Base.BOOL, null, false),
            5 to Field(5, "entry", Base.RECORD, "CardRow", true),
        ),
        "TRASH_LIST" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
        ),
        "TRASH_LIST.reply" to mapOf(
            1 to Field(1, "total", Base.U32, null, false),
            2 to Field(2, "more", Base.BOOL, null, false),
            3 to Field(3, "entry", Base.RECORD, "TrashRow", true),
        ),
        "CARD_OP" to mapOf(
            1 to Field(1, "op", Base.ENUM, "CARD_OP_KIND", false),
            2 to Field(2, "path", Base.STR, null, true),
            3 to Field(3, "to", Base.STR, null, false),
            4 to Field(4, "rev", Base.U32, null, false),
            5 to Field(5, "trash", Base.U32, null, true),
            6 to Field(6, "upload", Base.U32, null, true),
        ),
        "CARD_OP.reply" to mapOf(
            1 to Field(1, "done", Base.U32, null, false),
            2 to Field(2, "failed", Base.U32, null, false),
            3 to Field(3, "failedPath", Base.STR, null, true),
            4 to Field(4, "dropped", Base.U32, null, false),
            5 to Field(5, "lists", Base.U32, null, false),
            6 to Field(6, "failedWhy", Base.ENUM, "CARD_OP_FAIL", true),
        ),
        "CARD_PUT" to mapOf(
            1 to Field(1, "path", Base.STR, null, false),
            2 to Field(2, "size", Base.U64, null, false),
            3 to Field(3, "mtime", Base.I64, null, false),
            4 to Field(4, "replace", Base.BOOL, null, false),
            5 to Field(5, "restart", Base.BOOL, null, false),
        ),
        "CARD_PUT.reply" to mapOf(
            1 to Field(1, "id", Base.U32, null, false),
            2 to Field(2, "offset", Base.U64, null, false),
        ),
        "CARD_DATA" to mapOf(
            1 to Field(1, "id", Base.U32, null, false),
            2 to Field(2, "offset", Base.U64, null, false),
            3 to Field(3, "data", Base.BYTES, null, false),
        ),
        "CARD_MARK" to mapOf(
            1 to Field(1, "id", Base.U32, null, false),
            2 to Field(2, "offset", Base.U64, null, false),
            3 to Field(3, "sha256", Base.BYTES, null, false),
        ),
        "CARD_MARK.reply" to mapOf(
            1 to Field(1, "good", Base.U64, null, false),
        ),
        "CARD_END" to mapOf(
            1 to Field(1, "id", Base.U32, null, false),
            2 to Field(2, "sha256", Base.BYTES, null, false),
        ),
        "CARD_END.reply" to mapOf(
            1 to Field(1, "path", Base.STR, null, false),
        ),
        "CARD_ACK" to mapOf(
            1 to Field(1, "id", Base.U32, null, false),
            2 to Field(2, "durable", Base.U64, null, false),
            3 to Field(3, "code", Base.ENUM, "ABORT_CODE", false),
            4 to Field(4, "text", Base.STR, null, false),
            5 to Field(5, "wrote", Base.U64, null, false),
        ),
        "WEB_ACCOUNT" to mapOf(
            1 to Field(1, "user", Base.STR, null, false),
            2 to Field(2, "salt", Base.BYTES, null, false),
            3 to Field(3, "iterations", Base.U32, null, false),
            4 to Field(4, "verifier", Base.BYTES, null, false),
        ),
        "WEB_ACCOUNT.reply" to mapOf(
            1 to Field(1, "tokenId", Base.U32, null, false),
        ),
        "WEB_LOGIN_INFO" to mapOf(
            1 to Field(1, "user", Base.STR, null, false),
        ),
        "WEB_LOGIN_INFO.reply" to mapOf(
            1 to Field(1, "salt", Base.BYTES, null, false),
            2 to Field(2, "iterations", Base.U32, null, false),
        ),
        "WEB_LOGIN_BEGIN" to mapOf(
            1 to Field(1, "user", Base.STR, null, false),
            2 to Field(2, "share", Base.BYTES, null, false),
        ),
        "WEB_LOGIN_BEGIN.reply" to mapOf(
            1 to Field(1, "share", Base.BYTES, null, false),
            2 to Field(2, "confirm", Base.BYTES, null, false),
        ),
        "WEB_LOGIN_END" to mapOf(
            1 to Field(1, "confirm", Base.BYTES, null, false),
            2 to Field(2, "remember", Base.BOOL, null, false),
            3 to Field(3, "label", Base.STR, null, false),
        ),
        "WEB_LOGIN_END.reply" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "tokenId", Base.U32, null, false),
        ),
        "WEB_PLAY" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "snapRev", Base.U32, null, false),
            3 to Field(3, "handoff", Base.BOOL, null, false),
        ),
        "WEB_PLAY.reply" to mapOf(
            1 to Field(1, "stream", Base.BYTES, null, false),
            2 to Field(2, "mime", Base.STR, null, false),
            3 to Field(3, "size", Base.U64, null, false),
            4 to Field(4, "playId", Base.U32, null, false),
            5 to Field(5, "durationMs", Base.U32, null, false),
            6 to Field(6, "beginMs", Base.U32, null, false),
            7 to Field(7, "endMs", Base.U32, null, false),
            8 to Field(8, "gainTrack", Base.I32, null, false),
            9 to Field(9, "gainAlbum", Base.I32, null, false),
            10 to Field(10, "handoffMs", Base.U32, null, false),
            11 to Field(11, "untagged", Base.BOOL, null, false),
        ),
        "WEB_PLAYED" to mapOf(
            1 to Field(1, "playId", Base.U32, null, false),
            2 to Field(2, "positionMs", Base.U32, null, false),
            3 to Field(3, "playing", Base.BOOL, null, false),
            4 to Field(4, "seek", Base.BOOL, null, false),
            5 to Field(5, "shuffle", Base.BOOL, null, false),
            6 to Field(6, "repeat", Base.ENUM, "REPEAT", false),
            7 to Field(7, "volumePct", Base.U8, null, false),
        ),
        "WEB_PLAY_END" to mapOf(
            1 to Field(1, "playId", Base.U32, null, false),
        ),
        "CARD_PLAN" to mapOf(
            1 to Field(1, "dir", Base.STR, null, false),
            2 to Field(2, "bytes", Base.U64, null, false),
            3 to Field(3, "files", Base.U32, null, false),
            4 to Field(4, "dirs", Base.U32, null, false),
        ),
        "CARD_PLAN.reply" to mapOf(
            1 to Field(1, "ok", Base.BOOL, null, false),
            2 to Field(2, "free", Base.U64, null, false),
            3 to Field(3, "shortfall", Base.U64, null, false),
            5 to Field(5, "dataShortfall", Base.U64, null, false),
        ),
        "LIB_INDEX" to mapOf(
            1 to Field(1, "view", Base.ENUM, "VIEW", false),
            2 to Field(2, "parent", Base.STR, null, false),
            3 to Field(3, "key", Base.STR, null, false),
            4 to Field(4, "libRev", Base.U32, null, false),
            5 to Field(5, "snapRev", Base.U32, null, false),
        ),
        "LIB_INDEX.reply" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "total", Base.U32, null, false),
            3 to Field(3, "libRev", Base.U32, null, false),
            4 to Field(4, "snapRev", Base.U32, null, false),
        ),
        "WEB_REMOTE" to mapOf(
            1 to Field(1, "playId", Base.U32, null, false),
            2 to Field(2, "cmd", Base.ENUM, "TRANSPORT_CMD", false),
            3 to Field(3, "seekMs", Base.U32, null, false),
            4 to Field(4, "on", Base.BOOL, null, false),
            5 to Field(5, "repeat", Base.ENUM, "REPEAT", false),
            6 to Field(6, "volumeStep", Base.I32, null, false),
        ),
        "UPD_NOTICE" to mapOf(
            1 to Field(1, "sig", Base.BYTES, null, false),
            2 to Field(2, "notes", Base.STR, null, false),
            3 to Field(3, "player", Base.STR, null, true),
        ),
        "UPD_NOTICE.reply" to mapOf(
            1 to Field(1, "due", Base.BOOL, null, false),
        ),
        "UPD_WANT" to mapOf(
            1 to Field(1, "version", Base.STR, null, false),
            2 to Field(2, "seq", Base.U32, null, false),
            3 to Field(3, "hash", Base.STR, null, false),
        ),
        "UPD_WANT_FAIL" to mapOf(
            1 to Field(1, "version", Base.STR, null, false),
            2 to Field(2, "seq", Base.U32, null, false),
            3 to Field(3, "code", Base.U8, null, false),
        ),
        "WEB_SCROB_GET.reply" to mapOf(
            1 to Field(1, "svc", Base.RECORD, "ScrobSvcRow", true),
            2 to Field(2, "pair", Base.BOOL, null, false),
            3 to Field(3, "online", Base.BOOL, null, false),
            4 to Field(4, "sign", Base.ENUM, "WEB_SCROB_SIGN", false),
            5 to Field(5, "tokenGen", Base.U32, null, false),
            6 to Field(6, "leftMs", Base.U32, null, false),
        ),
        "WEB_SCROB_LASTFM" to mapOf(
            1 to Field(1, "start", Base.BOOL, null, false),
        ),
        "WEB_SCROB_LASTFM.reply" to mapOf(
            1 to Field(1, "sign", Base.ENUM, "WEB_SCROB_SIGN", false),
            2 to Field(2, "tokenGen", Base.U32, null, false),
            3 to Field(3, "leftMs", Base.U32, null, false),
            4 to Field(4, "link", Base.BYTES, null, false),
        ),
        "WEB_SCROB_LB" to mapOf(
            1 to Field(1, "token", Base.BYTES, null, false),
        ),
        "WEB_SCROB_LB.reply" to mapOf(
            1 to Field(1, "user", Base.STR, null, false),
        ),
        "WEB_SCROB_OUT" to mapOf(
            1 to Field(1, "service", Base.U8, null, false),
        ),
        "WEB_SCROB" to mapOf(
            1 to Field(1, "svc", Base.RECORD, "ScrobSvcRow", true),
            2 to Field(2, "pair", Base.BOOL, null, false),
            3 to Field(3, "online", Base.BOOL, null, false),
            4 to Field(4, "sign", Base.ENUM, "WEB_SCROB_SIGN", false),
            5 to Field(5, "tokenGen", Base.U32, null, false),
            6 to Field(6, "leftMs", Base.U32, null, false),
        ),
        "PKG_BEGIN" to mapOf(
            1 to Field(1, "board", Base.STR, null, false),
            2 to Field(2, "size", Base.U32, null, false),
            3 to Field(3, "sha", Base.BYTES, null, false),
            4 to Field(4, "sig", Base.BYTES, null, false),
            5 to Field(5, "go", Base.BOOL, null, false),
        ),
        "PKG_BEGIN.reply" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
        ),
        "PKG_DATA" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "data", Base.BYTES, null, false),
        ),
        "PKG_END" to mapOf(
            1 to Field(1, "sha", Base.BYTES, null, false),
            2 to Field(2, "go", Base.BOOL, null, false),
        ),
        "PKG_ABORT" to mapOf(
            1 to Field(1, "offset", Base.U32, null, false),
            2 to Field(2, "code", Base.ENUM, "ABORT_CODE", false),
        ),
        "LRC_DOC" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "libRev", Base.U32, null, false),
            3 to Field(3, "snapRev", Base.U32, null, false),
            4 to Field(4, "rawBytes", Base.U32, null, false),
            5 to Field(5, "data", Base.BYTES, null, false),
            6 to Field(6, "crc", Base.U32, null, false),
            7 to Field(7, "src", Base.ENUM, "FETCH_SRC", false),
        ),
        "LRC_DOC.reply" to mapOf(
            1 to Field(1, "lyrics", Base.BOOL, null, false),
            2 to Field(2, "lyricsPlain", Base.BOOL, null, false),
            3 to Field(3, "lyricsSyl", Base.U8, null, false),
        ),
        "FETCH_SKIP" to mapOf(
            1 to Field(1, "libRev", Base.U32, null, false),
            2 to Field(2, "snapRev", Base.U32, null, false),
            3 to Field(3, "give", Base.RECORD, "SkipRec", true),
            4 to Field(4, "track", Base.U64, null, true),
            5 to Field(5, "name", Base.STR, null, true),
            6 to Field(6, "album", Base.STR, null, true),
        ),
        "FETCH_SKIP.reply" to mapOf(
            1 to Field(1, "taken", Base.U32, null, false),
            2 to Field(2, "skip", Base.RECORD, "SkipRec", true),
            3 to Field(3, "more", Base.BOOL, null, false),
        ),
        "error" to mapOf(
            1 to Field(1, "code", Base.U8, null, false),
            2 to Field(2, "text", Base.STR, null, false),
            3 to Field(3, "refused", Base.STR, null, true),
            4 to Field(4, "detail", Base.STR, null, false),
            5 to Field(5, "copy", Base.BOOL, null, false),
            6 to Field(6, "heldGo", Base.STR, null, false),
        ),
        "Row" to mapOf(
            1 to Field(1, "key", Base.STR, null, false),
            2 to Field(2, "label", Base.STR, null, false),
            3 to Field(3, "pivot", Base.STR, null, false),
            4 to Field(4, "kind", Base.ENUM, "ROW_KIND", false),
            5 to Field(5, "value", Base.STR, null, true),
            6 to Field(6, "min", Base.I32, null, false),
            7 to Field(7, "max", Base.I32, null, false),
            8 to Field(8, "step", Base.I32, null, false),
            9 to Field(9, "word", Base.STR, null, true),
            10 to Field(10, "flag", Base.ENUM, "ROW_FLAG", true),
            11 to Field(11, "sub", Base.STR, null, false),
            12 to Field(12, "page", Base.STR, null, false),
            13 to Field(13, "draft", Base.ENUM, "DRAFT_KIND", false),
            14 to Field(14, "role", Base.ENUM, "BT_ROLE", false),
        ),
        "EqName" to mapOf(
            1 to Field(1, "key", Base.STR, null, false),
            2 to Field(2, "name", Base.STR, null, false),
            3 to Field(3, "preset", Base.BOOL, null, false),
        ),
        "Profile" to mapOf(
            1 to Field(1, "preamp10", Base.I32, null, false),
            2 to Field(2, "band", Base.RECORD, "Band", true),
            3 to Field(3, "autoPreamp", Base.BOOL, null, false),
        ),
        "Band" to mapOf(
            1 to Field(1, "type", Base.ENUM, "BAND_TYPE", false),
            2 to Field(2, "grid", Base.I32, null, false),
            3 to Field(3, "milliHz", Base.I32, null, false),
            4 to Field(4, "gain10", Base.I32, null, false),
            5 to Field(5, "q100", Base.I32, null, false),
        ),
        "QueueItem" to mapOf(
            1 to Field(1, "track", Base.U64, null, false),
            2 to Field(2, "title", Base.STR, null, false),
            3 to Field(3, "artists", Base.STR, null, true),
            4 to Field(4, "mbids", Base.STR, null, true),
            5 to Field(5, "album", Base.STR, null, false),
            6 to Field(6, "durationMs", Base.U32, null, false),
            7 to Field(7, "lyrics", Base.BOOL, null, false),
            8 to Field(8, "lyricsPlain", Base.BOOL, null, false),
            9 to Field(9, "phoneFile", Base.U64, null, false),
            10 to Field(10, "service", Base.STR, null, false),
            11 to Field(11, "serviceKey", Base.U64, null, false),
            12 to Field(12, "book", Base.BOOL, null, false),
            13 to Field(13, "row", Base.U32, null, false),
            14 to Field(14, "origin", Base.STR, null, false),
            15 to Field(15, "lyricsSyl", Base.U8, null, false),
            16 to Field(16, "isrc", Base.STR, null, false),
            17 to Field(17, "lyricsFrom", Base.ENUM, "FETCH_SRC", false),
            18 to Field(18, "lyricsWant", Base.BOOL, null, false),
        ),
        "LibRow" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "count", Base.U32, null, false),
            3 to Field(3, "first", Base.U64, null, false),
            4 to Field(4, "key", Base.STR, null, false),
            5 to Field(5, "mbid", Base.STR, null, false),
            6 to Field(6, "artist", Base.STR, null, false),
            7 to Field(7, "art", Base.U64, null, false),
            9 to Field(9, "noDelete", Base.BOOL, null, false),
            10 to Field(10, "album", Base.STR, null, false),
            11 to Field(11, "albumKey", Base.STR, null, false),
            12 to Field(12, "albumArtist", Base.STR, null, false),
            13 to Field(13, "writable", Base.BOOL, null, false),
            14 to Field(14, "codec", Base.U8, null, false),
            15 to Field(15, "durationMs", Base.U32, null, false),
            16 to Field(16, "year", Base.U16, null, false),
            17 to Field(17, "favorite", Base.BOOL, null, false),
            18 to Field(18, "spotMs", Base.U32, null, false),
            19 to Field(19, "trackNo", Base.U16, null, false),
            20 to Field(20, "genre", Base.STR, null, false),
            21 to Field(21, "added", Base.I64, null, false),
        ),
        "ImgEntry" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "mbid", Base.STR, null, false),
            3 to Field(3, "origin", Base.ENUM, "IMG_ORIGIN", true),
            4 to Field(4, "full", Base.BOOL, null, false),
            5 to Field(5, "shownS", Base.U32, null, false),
            6 to Field(6, "crc", Base.U32, null, false),
            7 to Field(7, "srcCrc", Base.U32, null, false),
            8 to Field(8, "prov", Base.RECORD, "Prov", false),
            9 to Field(9, "srcMadeS", Base.U32, null, false),
        ),
        "LyrLine" to mapOf(
            1 to Field(1, "ms", Base.U32, null, false),
            2 to Field(2, "text", Base.STR, null, false),
            3 to Field(3, "endMs", Base.I32, null, false),
            4 to Field(4, "words", Base.BYTES, null, false),
            5 to Field(5, "role", Base.RECORD, "LyrRole", true),
        ),
        "LyrRole" to mapOf(
            1 to Field(1, "kind", Base.ENUM, "LYR_ROLE", false),
            2 to Field(2, "text", Base.STR, null, false),
            3 to Field(3, "words", Base.BYTES, null, false),
        ),
        "EqSlot" to mapOf(
            1 to Field(1, "key", Base.STR, null, false),
            2 to Field(2, "label", Base.STR, null, false),
        ),
        "Graphic" to mapOf(
            1 to Field(1, "preamp10", Base.I32, null, false),
            2 to Field(2, "band", Base.RECORD, "GraphicBand", true),
        ),
        "GraphicBand" to mapOf(
            1 to Field(1, "grid", Base.I32, null, false),
            2 to Field(2, "gain10", Base.I32, null, false),
        ),
        "PlayEntry" to mapOf(
            1 to Field(1, "seq", Base.U32, null, false),
            2 to Field(2, "startLocalS", Base.I64, null, false),
            3 to Field(3, "playedMs", Base.U32, null, false),
            4 to Field(4, "durationMs", Base.U32, null, false),
            5 to Field(5, "track", Base.U64, null, false),
            6 to Field(6, "title", Base.STR, null, false),
            7 to Field(7, "artist", Base.STR, null, false),
            8 to Field(8, "artists", Base.STR, null, true),
            9 to Field(9, "mbids", Base.STR, null, true),
            10 to Field(10, "album", Base.STR, null, false),
            11 to Field(11, "albumArtist", Base.STR, null, false),
            12 to Field(12, "trackNo", Base.U16, null, false),
            13 to Field(13, "zoneS", Base.I32, null, false),
            14 to Field(14, "liveSeen", Base.BOOL, null, false),
            15 to Field(15, "phoneFile", Base.U64, null, false),
            16 to Field(16, "service", Base.STR, null, false),
            17 to Field(17, "serviceKey", Base.U64, null, false),
            18 to Field(18, "exposed", Base.BOOL, null, false),
            19 to Field(19, "sentTo", Base.U8, null, false),
        ),
        "PhoneItem" to mapOf(
            1 to Field(1, "file", Base.U64, null, false),
            2 to Field(2, "rev", Base.U64, null, false),
            3 to Field(3, "size", Base.U64, null, false),
            4 to Field(4, "mime", Base.STR, null, false),
            5 to Field(5, "durationMs", Base.U32, null, false),
            6 to Field(6, "title", Base.STR, null, false),
            7 to Field(7, "artists", Base.STR, null, true),
            8 to Field(8, "album", Base.STR, null, false),
            9 to Field(9, "albumArtist", Base.STR, null, false),
            10 to Field(10, "trackNo", Base.U16, null, false),
            11 to Field(11, "discNo", Base.U16, null, false),
            12 to Field(12, "art", Base.STR, null, false),
            19 to Field(19, "rate", Base.U32, null, false),
            20 to Field(20, "bits", Base.U8, null, false),
        ),
        "SvcKey" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "value", Base.STR, null, false),
        ),
        "SvcInfo" to mapOf(
            1 to Field(1, "id", Base.STR, null, false),
            2 to Field(2, "name", Base.STR, null, false),
            3 to Field(3, "secret", Base.STR, null, true),
            4 to Field(4, "pkce", Base.BOOL, null, false),
            5 to Field(5, "signedIn", Base.BOOL, null, false),
            6 to Field(6, "account", Base.STR, null, false),
            7 to Field(7, "downloads", Base.U32, null, false),
        ),
        "ScrobAuth" to mapOf(
            1 to Field(1, "service", Base.ENUM, "SCROB_SERVICE", false),
            2 to Field(2, "user", Base.STR, null, false),
            3 to Field(3, "secret", Base.STR, null, false),
            4 to Field(4, "apiKey", Base.STR, null, false),
            5 to Field(5, "apiSecret", Base.STR, null, false),
        ),
        "ScrobDone" to mapOf(
            1 to Field(1, "seq", Base.U32, null, false),
            2 to Field(2, "startS", Base.I64, null, false),
            3 to Field(3, "artist", Base.STR, null, false),
            4 to Field(4, "title", Base.STR, null, false),
            5 to Field(5, "sentTo", Base.U8, null, false),
        ),
        "QpItem" to mapOf(
            1 to Field(1, "section", Base.ENUM, "QP_SECTION", false),
            2 to Field(2, "kind", Base.ENUM, "QP_KIND", false),
            3 to Field(3, "name", Base.STR, null, false),
            4 to Field(4, "key", Base.STR, null, false),
            5 to Field(5, "first", Base.U64, null, false),
            6 to Field(6, "count", Base.U32, null, false),
            7 to Field(7, "artist", Base.STR, null, false),
            8 to Field(8, "service", Base.STR, null, false),
            9 to Field(9, "serviceKey", Base.U64, null, false),
        ),
        "LibSection" to mapOf(
            1 to Field(1, "letter", Base.STR, null, false),
            2 to Field(2, "rows", Base.U32, null, false),
        ),
        "StoragePart" to mapOf(
            1 to Field(1, "kind", Base.ENUM, "STORAGE_KIND", false),
            2 to Field(2, "mib", Base.U32, null, false),
            3 to Field(3, "files", Base.U32, null, false),
        ),
        "CardRow" to mapOf(
            1 to Field(1, "name", Base.STR, null, false),
            2 to Field(2, "dir", Base.BOOL, null, false),
            3 to Field(3, "size", Base.U64, null, false),
            4 to Field(4, "mtime", Base.I64, null, false),
            5 to Field(5, "track", Base.U64, null, false),
            6 to Field(6, "locked", Base.BOOL, null, false),
        ),
        "TrashRow" to mapOf(
            1 to Field(1, "id", Base.U32, null, false),
            2 to Field(2, "path", Base.STR, null, false),
            3 to Field(3, "dir", Base.BOOL, null, false),
            4 to Field(4, "size", Base.U64, null, false),
            5 to Field(5, "files", Base.U32, null, false),
        ),
        "AboutLine" to mapOf(
            1 to Field(1, "title", Base.STR, null, false),
            2 to Field(2, "value", Base.STR, null, false),
            3 to Field(3, "mixed", Base.BOOL, null, false),
        ),
        "PkgWent" to mapOf(
            1 to Field(1, "version", Base.STR, null, false),
            2 to Field(2, "seq", Base.U32, null, false),
            3 to Field(3, "why", Base.ENUM, "PKG_WHY", false),
        ),
        "Prov" to mapOf(
            1 to Field(1, "by", Base.ENUM, "PROV_BY", false),
            2 to Field(2, "id", Base.U64, null, false),
            3 to Field(3, "at", Base.I64, null, false),
            4 to Field(4, "unit", Base.U64, null, false),
            5 to Field(5, "clock", Base.U8, null, false),
            6 to Field(6, "source", Base.STR, null, false),
            7 to Field(7, "credit", Base.STR, null, false),
            8 to Field(8, "sha256", Base.BYTES, null, false),
        ),
        "SkipRec" to mapOf(
            1 to Field(1, "kind", Base.ENUM, "FETCH_KIND", false),
            2 to Field(2, "track", Base.U64, null, false),
            3 to Field(3, "name", Base.STR, null, false),
            4 to Field(4, "album", Base.STR, null, false),
            5 to Field(5, "src", Base.ENUM, "FETCH_SRC", false),
            6 to Field(6, "req", Base.U64, null, false),
            7 to Field(7, "ageS", Base.U32, null, false),
        ),
        "ScrobSvcRow" to mapOf(
            1 to Field(1, "service", Base.U8, null, false),
            2 to Field(2, "row", Base.ENUM, "WEB_SCROB_ROW", false),
            3 to Field(3, "user", Base.STR, null, false),
        ),
    )
}
