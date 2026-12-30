package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.PlayEntry
import net.seilent.funecomp.proto.SvcInfo
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.EqSlots
import net.seilent.funekit.core.AutoEq
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class Board(
    val name: String,
    val screenW: Int,
    val screenH: Int,
    val backdropW: Int,
    val backdropH: Int,
    val schema: String,
    val wifi: Boolean,
    val playerPkg: Boolean,
    val svc: Boolean,
    val imageInstall: Boolean,
    val gl: Boolean,
) {
    fun withBackdrop(w: Int, h: Int) = Board(name, screenW, screenH, w, h, schema, wifi, playerPkg, svc, imageInstall, gl)

    companion object {
        fun of(name: String) = when (name) {
            "ap80" -> Board("ap80", 360, 480, 360, 480, "schema-ap80.txt", false, false, false, true, false)
            "v1" -> Board("v1", 240, 320, 240, 320, "schema-v1.txt", true, true, true, true, false)
            "r1" -> Board("r1", 480, 800, 480, 800, "schema-r1.txt", true, true, true, true, false)
            "a105" -> Board("a105", 720, 1280, 720, 1280, "schema-a105.txt", true, true, true, true, true)
            "a30", "a40", "a50" -> Board(name, 480, 800, 480, 800, "schema-a30.txt", true, true, false, false, true)
            else -> throw IllegalArgumentException("board must be ap80, v1, r1, a105, a30, a40 or a50, not $name")
        }
    }
}

class EnumFault(val type: Int, val tag: Int, val value: Int)

class CardArt(val n: Int, val source: String?, val form: Form) {
    enum class Form { ART, MISMATCH, SOURCE, SHOWN }
}

class SvcAt(val seq: Long, val host: String, val code: String, val ms: Long)

class SvcEndAt(val seq: Long, val result: Int, val ms: Long)

class SvcReply(val code: Int?, val seq: Long?, val text: String?, val ms: Long)

data class SvcAcct(val id: String, val signedIn: Boolean?, val account: String? = null, val downloads: Long? = null, val gated: Boolean = false) {
    companion object {
        fun parse(v: String): SvcAcct {
            val p = v.split(':', limit = 4)
            require(p.size >= 2 && p[0].isNotEmpty()) { "svc-state must be <id>:<in|out|unknown>[:<account>[:<downloads>]], not $v" }
            val signedIn = when (p[1]) {
                "in" -> true
                "out" -> false
                "unknown" -> null
                else -> throw IllegalArgumentException("svc-state: in, out or unknown, not ${p[1]}")
            }
            val dl = p.getOrNull(3)
            val downloads = if (dl == null || dl == "?") null else dl.toLongOrNull() ?: throw IllegalArgumentException("svc-state: bad downloads in $v")
            return SvcAcct(p[0], signedIn, p.getOrNull(2)?.takeIf { it.isNotEmpty() }, downloads, dl != null)
        }
    }
}

class CardRun(val holdMs: Long, val indexMs: Long, val start: Start) {
    sealed interface Start {
        class Delay(val ms: Long) : Start
        data object Hello : Start
        class Img(val bytes: Long) : Start
        class Upd(val bytes: Long) : Start
        data object Play : Start
        data object Manual : Start
        data object Queue : Start
        data object End : Start
        class Request(val type: Int) : Start
    }

    companion object {
        fun parse(v: String): CardRun {
            val run = v.substringBefore('@')
            val at = v.substringAfter('@', "0")
            val hold = run.substringBefore('+').toLongOrNull() ?: throw IllegalArgumentException("card-run: hold missing in $v")
            val index = run.substringAfter('+', "").toLongOrNull() ?: throw IllegalArgumentException("card-run: index missing in $v")
            val start = when {
                at == "hello" -> Start.Hello
                at == "play" -> Start.Play
                at == "manual" -> Start.Manual
                at == "queue" -> Start.Queue
                at == "end" -> Start.End
                at.startsWith("img:") -> Start.Img(at.removePrefix("img:").toLongOrNull() ?: throw IllegalArgumentException("card-run: bad bytes in $v"))
                at.startsWith("upd:") -> Start.Upd(at.removePrefix("upd:").toLongOrNull() ?: throw IllegalArgumentException("card-run: bad bytes in $v"))
                at.startsWith("msg:") -> Start.Request(Msg.byName[at.removePrefix("msg:")] ?: throw IllegalArgumentException("card-run: unknown msg in $v"))
                else -> Start.Delay(at.toLongOrNull() ?: throw IllegalArgumentException("card-run: bad start in $v"))
            }
            return CardRun(hold, index, start)
        }

        fun seq(v: String): List<Pair<Int, Long>> {
            val steps = v.split(',').map { it.trim() }
            return steps.mapIndexed { i, step ->
                val name = step.substringBefore(':')
                val value = Enums.Card.names.entries.firstOrNull { it.value == name }?.key ?: throw IllegalArgumentException("card-seq: unknown value $name")
                val ms = if (i == steps.lastIndex) 0L else step.substringAfter(':', "").toLongOrNull() ?: throw IllegalArgumentException("card-seq: duration missing in $step")
                value to ms
            }
        }
    }
}

class Faults(specs: List<String>) {
    var dropAfterBytes: Long? = null
    var readHold: Pair<Long, Long>? = null
    var noAppend = false
    var stallMs = 0L
    var noRead = false
    var major = Proto.major
    var slowBps: Long? = null
    val refuse = HashSet<Int>()
    val noState = HashSet<Int>()
    val fail = HashMap<Int, Int>()
    val failLeft = HashMap<Int, AtomicInteger>()
    val writeError = HashSet<Int>()
    val writeErrorLeft = HashMap<Int, AtomicInteger>()
    val busy = HashMap<Int, AtomicInteger>()
    val busyPages = HashSet<Long>()
    val mute = HashMap<Int, AtomicInteger>()
    val muteCmd = HashMap<Int, Int>()
    var bye: Int? = null
    var restart = false
    var abortAt: Long? = null
    var abortCode = Enums.AbortCode.writeError
    var stageFree: Long? = null
    var updAbortAt: Long? = null
    var updAbortCode = Enums.AbortCode.busy
    var copyMs: Long? = null
    var phone = "phone"
    var appOpenMs = 0L
    var appDropMs = 0L
    var appAbortAt: Pair<Long, Int>? = null
    var appCheckMs = 0L
    var appAsk = "yes"
    var appAskMs = 0L
    var appPending = false
    var appStaged = false
    var appEndFail: Pair<Int, String>? = null
    var appStateLost = false
    var appRestart = false
    var appEndLost = false
    var appRedeliver = false
    var appBegins: List<Set<String>> = emptyList()
    var appEndBusy = false
    var appAbortLate = false
    var appAbortZero = false
    val enums = ArrayList<EnumFault>()
    var features = Groups.all
    var featuresGiven = false
    var askBlock: Pair<Int, Long>? = null
    var askPick: Pair<String, Long>? = null
    var favsBusy = 0
    var favsBusyText = "busy"
    var dislikes: String? = null
    var heartLateMs: Long? = null
    var libCut: Long? = null
    var libCutTimes = Int.MAX_VALUE
    @Volatile var libOkHold: CountDownLatch? = null
    val libSnapMove = java.util.concurrent.atomic.AtomicBoolean(false)
    var libBusyAfter: Pair<Int, Int>? = null
    var staleState = false
    val eqHidden = HashSet<String>()
    var eqHeadsetAt: Pair<String?, Long>? = null
    val eqOrigins = HashMap<String, String>()
    val eqGraphicOrigins = HashMap<String, String>()
    val eqTotal = HashMap<String, Int>()
    val eqTotalOff = HashMap<String, String>()
    val eqPeak = HashMap<String, Int?>()
    var eqExportReadOnly = false
    var eqExportNoCard = false
    var eqExportFull = false
    var eqExportLateMs: Long? = null
    var eqSetLateMs: Long? = null
    var lyricsLate: Long? = null
    val lyricsAbsent = HashSet<String>()
    val lrcOwn = HashSet<String>()
    val fetchFrom = HashMap<String, Int>()
    val fetchLate = HashMap<String, Int>()
    val fetchMiss = ArrayList<Pair<String, String>>()
    var fetchAgeDays = 0L
    val fetchPhotos = LinkedHashSet<String>()
    var delUntagged = false
    var delBeside = false
    var lyrGetAbsent = false
    var newlog = false
    var svcRowZero = false
    val dropAck = java.util.concurrent.atomic.AtomicBoolean(false)
    val dropOn: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    var bindLate = false
    var cardExpose = false
    var cardVerifyMs: Long? = null
    val cardLost = HashSet<Long>()
    var cardSwap: String? = null
    var cardArt: CardArt? = null
    var cardMade: Long? = null
    var cardPut: Pair<Long, Long>? = null
    var cardRun: CardRun? = null
    var cardSeq: List<Pair<Int, Long>> = emptyList()
    var cardOld = false
    var lateState = 0L
    var playLag = 0L
    var queueLag = 0L
    var playDrop = false
    var cardCoalesce = false
    var cardPage = false
    var artHold = 0L
    var artMs: Long? = null
    val artFallback = HashMap<String, String>()
    val artUnbound = HashSet<String>()
    val artSameId = HashMap<String, String>()
    val artStale = HashSet<String>()
    var artRebuildMs: Long? = null
    var artPendingMs: Long? = null
    var output: Pair<Int, Long>? = null
    var snapLate = 0L
    var phoneLateMeta: Long? = null
    var phoneStaleDuration = false
    var phoneSeek: Pair<Long, Long>? = null
    var phoneSuspend: Long? = null
    var phoneExit: Long? = null
    var phoneArtLate: Long? = null
    var imgSource = false
    var srcRoom = 6_442_450_944L
    var srcRefuse = 0
    var srcNoSpace = false
    val srcFail = HashSet<String>()
    val rowsOff = HashSet<String>()
    val rowPage = HashMap<String, String>()
    var scanMs: Long? = null
    var scanTicks: Int? = null
    var scanFail = false
    var sigBad: String? = null
    val sigBadLeft = AtomicInteger(0)
    var pkgRefuse: Pair<Int, String>? = null
    val pkgRefuseLeft = AtomicInteger(0)
    var pkgKeep = false
    var prompt: Pair<String, Long>? = null
    var went: Triple<String, Long, Int>? = null
    var goBackMs: Long? = null
    var pkgArm = false
    var pkgInstall = false
    var installRestart: Long? = null
    var pkgDisarmMs: Long? = null
    var pkgEndLateMs: Long? = null
    var armLateMs: Long? = null
    val autoUpdates = ArrayList<Pair<Long, String>>()
    var backgroundPlay: Pair<Long, String>? = null
    val unitPlays = ArrayList<Pair<Long, String>>()
    var favoritesKey = false
    val svcLogins = ArrayList<SvcAt>()
    var svcLoginBare = false
    val svcLoginEnds = ArrayList<SvcEndAt>()
    val svcPkces = ArrayList<SvcAt>()
    val svcPkceEnds = ArrayList<SvcEndAt>()
    var svcOff = false
    val svcStarts = ArrayList<SvcReply>()
    val svcLogouts = ArrayList<SvcReply>()
    var svcRemoving = false
    val svcStates = ArrayList<Pair<SvcAcct, Long>>()
    var svcReask = false
    val dropAfterReply = java.util.concurrent.atomic.AtomicBoolean(false)
    var dropBeforeEnd = false
    var dropRejoin = false
    val rejoinDrop = java.util.concurrent.atomic.AtomicBoolean(false)
    val svcStopped = HashSet<String>()
    var svcDoneMs: Long? = null
    var svcStartGap = false
    var svcKeysWaitMs: Long? = null
    var askHeldMs: Long? = null
    var replaceMs: Long? = null
    var usbDac = false
    var draftPending = false
    var bindWindow = false
    var bindToken: ByteArray? = null
    var bindAnswer = "allow"
    var bindMs = 300L
    var bindPendingMs = 0L
    var oldBind = false
    var delChanged = false
    var delReadonly = false
    var delCue: Long? = null
    var delPath = false
    var delMs = 200L
    var delFailed = 0
    var delRescanMs = 2000L
    val noDelete = HashSet<Long>()
    var book = false
    var bookPlay = false
    var noStretch = false
    var noBooks = false
    var bookLeak = false
    var adbOff = false
    var gpuOff = false
    var apps: List<String> = emptyList()
    var scrobWindow = false
    var scrobRefused = 0
    var scrobPark = 0
    var scrobHeld = 0
    var scrobCut: Pair<Int, Int>? = null
    var scrobBusy = false
    var scrobLateMs: Long? = null
    var scrobLoadMs = 0L
    var scrobLost = false
    var scrobExpire = false
    var scrobLeaseOver = false
    var stateHold = false
    var rx: Pair<Int, String>? = null
    var rxMs = 1500L
    var rxLeaveMs: Long? = null

    init {
        val tokens = specs.flatMap { if (it.trim().startsWith("pkg-refuse=")) listOf(it) else it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.fold(ArrayList<String>()) { acc, t ->
            val step = '=' !in t && t.substringBefore(':') in Enums.Card.names.values
            if (step && acc.lastOrNull()?.startsWith("card-seq=") == true) acc[acc.lastIndex] = acc.last() + "," + t else acc += t
            acc
        }
        for (spec in tokens) {
            val k = spec.substringBefore('=')
            val v = spec.substringAfter('=', "")
            when (k) {
                "drop-after-bytes" -> dropAfterBytes = v.toLong()
                "read-hold" -> {
                    val bytes = v.substringBefore(':').toLongOrNull() ?: throw IllegalArgumentException("read-hold: bytes missing in $v")
                    val ms = v.substringAfter(':', "").toLongOrNull() ?: throw IllegalArgumentException("read-hold: ms missing in $v")
                    require(bytes >= 0 && ms > 0) { "read-hold: <bytes>:<ms>, not $v" }
                    readHold = bytes to ms
                }
                "no-append" -> noAppend = true
                "stall-ms" -> stallMs = v.toLong()
                "no-read" -> noRead = true
                "major" -> major = v.toInt()
                "slow-bps" -> slowBps = v.toLong()
                "refuse" -> refuse += Msg.byName[v] ?: throw IllegalArgumentException("refuse: unknown msg $v")
                "no-state" -> noState += Msg.byName[v] ?: throw IllegalArgumentException("no-state: unknown msg $v")
                "fail" -> {
                    val msg = v.substringBefore(':')
                    val rest = v.substringAfter(':', "")
                    val code = rest.substringBefore(':').toIntOrNull() ?: throw IllegalArgumentException("fail: code missing in $v")
                    val type = Msg.byName[msg] ?: throw IllegalArgumentException("fail: unknown msg $msg")
                    fail[type] = code
                    if (':' in rest) failLeft[type] = AtomicInteger(rest.substringAfter(':').toIntOrNull() ?: throw IllegalArgumentException("fail: bad count in $v"))
                }
                "write-error" -> {
                    val msg = v.substringBefore(':')
                    val type = Msg.byName[msg] ?: throw IllegalArgumentException("write-error: unknown msg $msg")
                    writeError += type
                    if (':' in v) writeErrorLeft[type] = AtomicInteger(v.substringAfter(':').toIntOrNull() ?: throw IllegalArgumentException("write-error: bad count in $v"))
                }
                "busy" -> {
                    val msg = v.substringBefore(':')
                    val n = v.substringAfter(':', "").toIntOrNull() ?: throw IllegalArgumentException("busy: count missing in $v")
                    busy[Msg.byName[msg] ?: throw IllegalArgumentException("busy: unknown msg $msg")] = AtomicInteger(n)
                }
                "busy-page" -> busyPages += v.toLongOrNull() ?: throw IllegalArgumentException("busy-page: offset missing in $v")
                "mute" -> {
                    val msg = v.substringBefore(':').substringBefore('.')
                    val n = v.substringAfter(':', "").toIntOrNull() ?: throw IllegalArgumentException("mute: count missing in $v")
                    val type = Msg.byName[msg] ?: throw IllegalArgumentException("mute: unknown msg $msg")
                    mute[type] = AtomicInteger(n)
                    val cmd = v.substringBefore(':').substringAfter('.', "")
                    if (cmd.isNotEmpty()) {
                        require(type == Msg.QUEUE_OP) { "mute: a cmd only for QUEUE_OP in $v" }
                        muteCmd[type] = Enums.QueueCmd.names.entries.firstOrNull { it.value == cmd }?.key ?: throw IllegalArgumentException("mute: unknown cmd $cmd")
                    }
                }
                "bye" -> bye = Enums.ByeReason.names.entries.firstOrNull { it.value == v }?.key
                    ?: throw IllegalArgumentException("bye: unknown reason $v")
                "restart" -> restart = true
                "img-source" -> imgSource = true
                "card-art" -> {
                    val head = v.substringBefore(':')
                    val n = head.substringBefore('@').toIntOrNull()
                    val form = when (v.substringAfter(':', "")) {
                        "" -> CardArt.Form.ART
                        "mismatch" -> CardArt.Form.MISMATCH
                        "source" -> CardArt.Form.SOURCE
                        "shown" -> CardArt.Form.SHOWN
                        else -> null
                    }
                    require(n != null && n > 0 && form != null) { "card-art: <n>[@<source>][:mismatch|:source|:shown], not $v" }
                    cardArt = CardArt(n, head.substringAfter('@', "").ifEmpty { null }, form)
                }
                "card-made" -> cardMade = v.toLongOrNull()?.takeIf { it in SRC_MADE_FROM_S..0xFFFFFFFFL } ?: throw IllegalArgumentException("card-made: epoch seconds $SRC_MADE_FROM_S to 4294967295, not $v")
                "card-put" -> {
                    val ms = v.substringBefore('+').toLongOrNull()
                    val walk = v.substringAfter('+', "").toLongOrNull()
                    require(ms != null && walk != null && ms >= 0 && walk > 0) { "card-put: <ms>+<walk ms>, not $v" }
                    cardPut = ms to walk
                }
                "src-room" -> srcRoom = v.toLong()
                "src-refuse" -> srcRefuse = v.toInt()
                "src-nospace" -> srcNoSpace = true
                "src-fail" -> srcFail += v.trim().lowercase()
                "abort-at" -> {
                    abortAt = v.substringBefore('@').toLong()
                    v.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { c ->
                        abortCode = Enums.AbortCode.names.entries.firstOrNull { it.value == c }?.key ?: throw IllegalArgumentException("abort-at: unknown code in $v")
                    }
                }
                "stage-free" -> stageFree = v.toLongOrNull()?.takeIf { it >= 0 }?.let { it shl 20 } ?: throw IllegalArgumentException("stage-free: MiB missing in $v")
                "upd-abort-at" -> {
                    updAbortAt = v.substringBefore('@').toLong()
                    v.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { c ->
                        updAbortCode = Enums.AbortCode.names.entries.firstOrNull { it.value == c }?.key ?: throw IllegalArgumentException("upd-abort-at: unknown code in $v")
                    }
                }
                "copy-ms" -> copyMs = v.toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("copy-ms: copy ms missing in $v")
                "phone" -> phone = v
                "app-open-ms" -> appOpenMs = v.toLong()
                "app-drop-ms" -> appDropMs = v.toLong()
                "app-abort-at" -> appAbortAt = v.substringBefore('@').toLong() to (Enums.AbortCode.names.entries.firstOrNull { it.value == v.substringAfter('@') }?.key ?: throw IllegalArgumentException("app-abort-at: unknown code in $v"))
                "app-check-ms" -> appCheckMs = v.toLong()
                "app-ask" -> appAsk = v.also { require(it == "yes" || it == "no" || it == "expire") { "app-ask: $v" } }
                "app-ask-ms" -> appAskMs = v.toLong()
                "app-pending" -> appPending = true
                "app-staged" -> appStaged = true
                "app-end-fail" -> appEndFail = v.substringBefore(':').toInt() to v.substringAfter(':', "")
                "app-state-lost" -> appStateLost = true
                "app-restart" -> appRestart = true
                "app-end-lost" -> appEndLost = true
                "app-redeliver" -> appRedeliver = true
                "app-begins" -> appBegins = v.split('/').map { b -> b.split('+').filter { it.isNotEmpty() && it != "ok" }.toSet().also { a -> require(a.all { it.substringBefore('@') in APP_STEPS && ('@' !in it || it.substringBefore('@') in APP_CUTS && appCutCode(it) != null) }) { "app-begins: $v" } } }
                "app-end-busy" -> appEndBusy = true
                "app-abort-late" -> appAbortLate = true
                "app-abort-zero" -> appAbortZero = true
                "features" -> {
                    features = v.toLong()
                    featuresGiven = true
                }
                "favs-busy" -> {
                    favsBusy = v.substringBefore(':').toIntOrNull() ?: throw IllegalArgumentException("favs-busy: count missing in $v")
                    favsBusyText = v.substringAfter(':', "busy")
                }
                "dislikes" -> dislikes = v.takeIf { it == "unreadable" || it == "full" } ?: throw IllegalArgumentException("dislikes: unreadable or full, not $v")
                "lib-cut" -> {
                    libCut = v.substringBefore(':').toLongOrNull() ?: throw IllegalArgumentException("lib-cut: bytes missing in $v")
                    if (':' in v) libCutTimes = v.substringAfter(':').toIntOrNull() ?: throw IllegalArgumentException("lib-cut: bad count in $v")
                }
                "lib-ok-hold" -> libOkHold = CountDownLatch(1)
                "lib-snap-move" -> libSnapMove.set(true)
                "lib-busy-after" -> libBusyAfter = (v.substringBefore(':').toIntOrNull() ?: throw IllegalArgumentException("lib-busy-after: answers missing in $v")) to
                    (v.substringAfter(':', "").toIntOrNull() ?: throw IllegalArgumentException("lib-busy-after: count missing in $v"))
                "ask-block" -> {
                    val cmd = Enums.BlockCmd.names.entries.firstOrNull { it.value == v.substringBefore('@') }?.key
                        ?: throw IllegalArgumentException("ask-block: unknown cmd in $v")
                    askBlock = cmd to (v.substringAfter('@', "").toLongOrNull() ?: throw IllegalArgumentException("ask-block: delay missing in $v"))
                }
                "ask-pick" -> {
                    val ms = v.substringAfterLast('@', "").toLongOrNull() ?: throw IllegalArgumentException("ask-pick: delay missing in $v")
                    askPick = v.substringBeforeLast('@') to ms
                }
                "stale-state" -> staleState = true
                "eq-hidden" -> eqHidden += v
                "eq-headset" -> eqHeadsetAt = v.substringBeforeLast('@') to (v.substringAfterLast('@', "").toLongOrNull() ?: throw IllegalArgumentException("eq-headset: delay missing in $v"))
                "eq-headset-off" -> eqHeadsetAt = null to (v.removePrefix("@").toLongOrNull() ?: throw IllegalArgumentException("eq-headset-off: delay missing in $v"))
                "eq-origin", "eq-graphic-origin" -> {
                    val (slot, name) = eqSlot(k, v, "<name>")
                    require(AutoEq.validName(name)) { "$k: name not allowed in $v" }
                    (if (k == "eq-origin") eqOrigins else eqGraphicOrigins)[slot] = name
                }
                "eq-total" -> eqSlot(k, v, "<tenths>").let { (slot, t) -> eqTotal[slot] = eqTenths(k, v, t) }
                "eq-total-off" -> eqSlot(k, v, "<WORDS>").let { (slot, w) ->
                    require(w.isNotEmpty()) { "eq-total-off: words missing in $v" }
                    eqTotalOff[slot] = w
                }
                "eq-peak" -> eqSlot(k, v, "<tenths>").let { (slot, t) -> eqPeak[slot] = if (t == "none") null else eqTenths(k, v, t) }
                "eq-export" -> when {
                    v == "readonly" -> eqExportReadOnly = true
                    v == "nocard" -> eqExportNoCard = true
                    v == "full" -> eqExportFull = true
                    else -> eqExportLateMs = v.takeIf { it.startsWith("late@") }?.substringAfter('@')?.toLongOrNull()
                        ?: throw IllegalArgumentException("eq-export: readonly, nocard, full or late@<ms>, not $v")
                }
                "lyrics-late" -> lyricsLate = v.toLong()
                "lyrics-absent" -> lyricsAbsent += v
                "lrc-own" -> lrcOwn += v
                "fetch-from", "fetch-late" -> (if (k == "fetch-from") fetchFrom else fetchLate)[v.substringBeforeLast(':')] = Enums.FetchSrc.names.entries.firstOrNull { it.value == v.substringAfterLast(':') }?.key ?: throw IllegalArgumentException("$k: <title>:<source>, not $v")
                "fetch-miss" -> {
                    val (title, what) = FETCH_MISS.matchEntire(v)?.destructured ?: throw IllegalArgumentException("fetch-miss: <title>:lrclib, lrclib-first, netease or id:<song>, not $v")
                    fetchMiss += title to what
                }
                "fetch-age" -> fetchAgeDays = v.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("fetch-age: days missing in $v")
                "fetch-photo" -> fetchPhotos += v
                "del-untagged" -> delUntagged = true
                "del-beside" -> delBeside = true
                "lyrget-absent" -> lyrGetAbsent = true
                "newlog" -> newlog = true
                "svc-row-zero" -> svcRowZero = true
                "drop-ack" -> dropAck.set(true)
                "drop-on" -> dropOn += Msg.byName[v] ?: throw IllegalArgumentException("drop-on: unknown msg $v")
                "bind-late" -> bindLate = true
                "card-expose" -> cardExpose = true
                "card-verify" -> cardVerifyMs = v.toLongOrNull() ?: throw IllegalArgumentException("card-verify: delay missing in $v")
                "card-lost" -> cardLost += v.split('+').map { it.toLongOrNull() ?: throw IllegalArgumentException("card-lost: bad seq in $v") }
                "card-swap" -> cardSwap = v.ifEmpty { throw IllegalArgumentException("card-swap: key missing") }
                "card-run" -> cardRun = CardRun.parse(v)
                "card-seq" -> cardSeq = CardRun.seq(v)
                "card-device" -> cardOld = when (v) {
                    "landed" -> false
                    "old" -> true
                    else -> throw IllegalArgumentException("card-device: landed or old, not $v")
                }
                "late-state" -> lateState = v.toLong()
                "play-lag" -> playLag = v.toLong()
                "queue-lag" -> queueLag = v.toLong()
                "play-drop" -> playDrop = true
                "card-coalesce" -> cardCoalesce = true
                "card-page" -> cardPage = true
                "art-hold" -> artHold = v.toLong()
                "art-ms" -> artMs = v.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("art-ms: encode ms missing in $v")
                "art-fallback" -> artFallback += artKeys(k, v)
                "art-unbound" -> artUnbound += artKey(k, v)
                "art-same-id" -> artKeys(k, v).let { (a, b) -> artSameId[b] = a }
                "art-stale" -> artStale += artKey(k, v)
                "art-pending-ms" -> artPendingMs = v.toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("art-pending-ms: ms missing in $v")
                "output" -> {
                    val o = Enums.Output.names.entries.firstOrNull { it.value == v.substringBefore('@') }?.key?.takeIf { it == Enums.Output.wired || it == Enums.Output.btHeadset }
                        ?: throw IllegalArgumentException("output: wired or btHeadset, not $v")
                    output = o to (v.substringAfter('@', "").toLongOrNull() ?: throw IllegalArgumentException("output: delay missing in $v"))
                }
                "snap-late" -> snapLate = v.toLong()
                "phone-late-meta" -> phoneLateMeta = v.toLong()
                "phone-stale-duration" -> phoneStaleDuration = true
                "phone-seek" -> phoneSeek = (v.substringBefore(':').toLongOrNull() ?: throw IllegalArgumentException("phone-seek: at missing in $v")) to
                    (v.substringAfter(':', "").toLongOrNull() ?: throw IllegalArgumentException("phone-seek: to missing in $v"))
                "phone-suspend" -> phoneSuspend = v.toLong()
                "phone-exit" -> phoneExit = v.toLong()
                "phone-art-late" -> phoneArtLate = v.toLong()
                "rows-off" -> rowsOff += v.split('+').filter { it.isNotEmpty() }
                "row-page" -> rowPage[v.substringBefore(':').ifEmpty { throw IllegalArgumentException("row-page: key missing in $v") }] =
                    v.substringAfter(':', "").ifEmpty { throw IllegalArgumentException("row-page: pivot missing in $v") }
                "scan-ms" -> scanMs = v.toLong()
                "scan-ticks" -> scanTicks = v.toInt()
                "scan-fail" -> scanFail = true
                "favorites-key" -> favoritesKey = true
                "sig-bad" -> {
                    sigBad = v.substringBefore(':').ifEmpty { throw IllegalArgumentException("sig-bad: text missing in $v") }
                    sigBadLeft.set(if (':' in v) v.substringAfter(':').toIntOrNull() ?: throw IllegalArgumentException("sig-bad: bad count in $v") else 1)
                }
                "pkg-refuse" -> {
                    val p = v.split(':', limit = 3)
                    val code = p[0].toIntOrNull() ?: Err.names.entries.firstOrNull { it.value == p[0] }?.key ?: throw IllegalArgumentException("pkg-refuse: unknown error in $v")
                    pkgRefuse = code to p.getOrNull(1).orEmpty().ifEmpty { throw IllegalArgumentException("pkg-refuse: text missing in $v") }
                    pkgRefuseLeft.set(p.getOrNull(2)?.let { it.toIntOrNull() ?: throw IllegalArgumentException("pkg-refuse: bad count in $v") } ?: 1)
                }
                "pkg-keep" -> pkgKeep = true
                "prompt" -> {
                    val p = v.split(':')
                    val seq = p.getOrNull(1)?.toLongOrNull()?.takeIf { it in 1..0xFFFFFFFFL }
                    if (p.size != 2 || p[0].isEmpty() || seq == null) throw IllegalArgumentException("prompt: <version>:<seq>, seq 1 to 4294967295, not $v")
                    prompt = p[0] to seq
                }
                "went" -> {
                    val p = v.split(':')
                    val seq = p.getOrNull(1)?.toLongOrNull()?.takeIf { it in 1..0xFFFFFFFFL }
                    val why = p.getOrNull(2)?.let { w -> Enums.PkgWhy.names.entries.firstOrNull { it.value == w }?.key }
                    if (p.size != 3 || p[0].isEmpty() || seq == null || why == null) throw IllegalArgumentException("went: <version>:<seq>:<why>, seq 1 to 4294967295, why a PKG_WHY name, not $v")
                    went = Triple(p[0], seq, why)
                }
                "pkg-arm" -> pkgArm = true
                "pkg-install" -> pkgInstall = true
                "install-restart" -> installRestart = v.toLongOrNull() ?: throw IllegalArgumentException("install-restart: delay missing in $v")
                "svc-login" -> {
                    val (seq, rest) = svcSeq(k, v)
                    svcLogins += SvcAt(seq, rest.substringBefore(':'), rest.substringAfter(':', "").ifEmpty { throw IllegalArgumentException("svc-login: code missing in $v") }, svcMs(k, v))
                }
                "svc-login-bare" -> svcLoginBare = true
                "svc-login-end" -> {
                    val (seq, rest) = svcSeq(k, v)
                    val result = Enums.SvcLoginResult.names.entries.firstOrNull { it.value == rest }?.key ?: throw IllegalArgumentException("svc-login-end: unknown result in $v")
                    svcLoginEnds += SvcEndAt(seq, result, svcMs(k, v))
                }
                "svc-pkce" -> {
                    val (seq, rest) = svcSeq(k, v)
                    svcPkces += SvcAt(seq, rest.ifEmpty { SVC_HOST }, "", svcMs(k, v))
                }
                "svc-pkce-end" -> svcPkceEnds += SvcEndAt(svcSeq(k, v).first, Enums.SvcLoginResult.cancelled, svcMs(k, v))
                "svc-keys" -> {
                    fail[Msg.SVC_KEYS] = v.substringBefore(':').toIntOrNull() ?: throw IllegalArgumentException("svc-keys: code missing in $v")
                    if (':' in v) failLeft[Msg.SVC_KEYS] = AtomicInteger(v.substringAfter(':').toIntOrNull() ?: throw IllegalArgumentException("svc-keys: bad count in $v"))
                }
                "svc-off" -> svcOff = true
                "svc-start" -> svcStarts += svcReply(k, v, seqOk = true)
                "svc-logout" -> svcLogouts += svcReply(k, v, seqOk = false)
                "svc-removing" -> svcRemoving = true
                "svc-state" -> svcStates += SvcAcct.parse(v.substringBeforeLast('@')) to svcMs(k, v)
                "svc-reask" -> svcReask = true
                "drop-after-reply" -> dropAfterReply.set(true)
                "drop-before-end" -> dropBeforeEnd = true
                "drop-rejoin" -> dropRejoin = true
                "svc-stopped" -> svcStopped += v.ifEmpty { throw IllegalArgumentException("svc-stopped: id missing") }
                "svc-done" -> svcDoneMs = v.toLongOrNull() ?: throw IllegalArgumentException("svc-done: delay missing in $v")
                "svc-start-gap" -> svcStartGap = true
                "svc-keys-wait" -> svcKeysWaitMs = v.toLongOrNull() ?: throw IllegalArgumentException("svc-keys-wait: delay missing in $v")
                "ask-held" -> askHeldMs = v.toLongOrNull() ?: throw IllegalArgumentException("ask-held: time missing in $v")
                "usbdac" -> usbDac = true
                "draftpending" -> draftPending = true
                "bind-window" -> {
                    bindWindow = true
                    oldBind = true
                }
                "bind-token" -> {
                    require(v.length == 2 * Proto.bindTokenBytes) { "bind-token: ${Proto.bindTokenBytes} bytes in hex, not $v" }
                    bindToken = v.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                }
                "bind" -> {
                    bindAnswer = v.also { require(it in BIND_ANSWERS) { "bind: one of $BIND_ANSWERS, not $v" } }
                    oldBind = true
                }
                "bind-ms" -> {
                    bindMs = v.toLong()
                    oldBind = true
                }
                "bind-pending" -> bindPendingMs = v.toLongOrNull() ?: throw IllegalArgumentException("bind-pending: time missing in $v")
                "del-changed" -> delChanged = true
                "del-readonly" -> delReadonly = true
                "del-cue" -> delCue = v.toULongOrNull()?.toLong() ?: throw IllegalArgumentException("del-cue: track missing in $v")
                "del-path" -> delPath = true
                "del-ms" -> delMs = v.toLong()
                "del-failed" -> delFailed = v.toInt()
                "del-rescan-ms" -> delRescanMs = v.toLong()
                "no-delete" -> noDelete += v.toULongOrNull()?.toLong() ?: throw IllegalArgumentException("no-delete: album first missing in $v")
                "book" -> book = true
                "bookplay" -> {
                    book = true
                    bookPlay = true
                }
                "nostretch" -> noStretch = true
                "nobooks" -> noBooks = true
                "bookleak" -> bookLeak = true
                "adb-off" -> adbOff = true
                "gpu-off" -> gpuOff = true
                "apps" -> apps = v.split('+').filter { it.isNotEmpty() }
                "scrob-window" -> scrobWindow = true
                "scrob-refused" -> scrobRefused = v.toInt().also { require(it in 1..3) { "scrob-refused: service bits 1 to 3, not $v" } }
                "scrob-park" -> scrobPark = v.toInt().also { require(it in 1..3) { "scrob-park: service bits 1 to 3, not $v" } }
                "scrob-held" -> scrobHeld = v.toInt().also { require(it in 1..3) { "scrob-held: service bits 1 to 3, not $v" } }
                "scrob-cut" -> {
                    val s = SCROB_SVC_NAMES.indexOf(v.substringBefore(':'))
                    val n = v.substringAfter(':', "").toIntOrNull()
                    require(s >= 0 && n != null && n >= 0) { "scrob-cut: <lastfm|listenbrainz>:<n>, not $v" }
                    scrobCut = s to n
                }
                "scrob-busy" -> scrobBusy = true
                "scrob-late" -> scrobLateMs = v.toLongOrNull() ?: 0L
                "scrob-load" -> scrobLoadMs = v.toLong()
                "scrob-lost" -> scrobLost = true
                "scrob-expire" -> scrobExpire = true
                "scrob-lease-over" -> scrobLeaseOver = true
                "state-hold" -> stateHold = true
                "rx" -> rx = (v.substringBefore(':').toIntOrNull() ?: throw IllegalArgumentException("rx: code missing in $v")) to
                    v.substringAfter(':', "").ifEmpty { throw IllegalArgumentException("rx: text missing in $v") }
                "rx-ms" -> rxMs = v.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("rx-ms: time missing in $v")
                "rx-leave" -> rxLeaveMs = v.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("rx-leave: time missing in $v")
                "enum" -> {
                    val target = v.substringBefore('=')
                    val msg = target.substringBefore('.')
                    val field = target.substringAfter('.')
                    val type = Msg.byName[msg] ?: throw IllegalArgumentException("enum: unknown msg $msg")
                    val tag = Tags.scopes[msg]?.values?.firstOrNull { it.name == field }?.tag
                        ?: throw IllegalArgumentException("enum: $msg has no field $field")
                    enums += EnumFault(type, tag, v.substringAfter('=').toInt())
                }
                else -> if (k.startsWith("replace@")) {
                    replaceMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("replace: delay missing in $k")
                } else if (k.startsWith("pkg-disarm@")) {
                    pkgDisarmMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("pkg-disarm: delay missing in $k")
                } else if (k.startsWith("go-back@")) {
                    goBackMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("go-back: delay missing in $k")
                } else if (k.startsWith("pkg-end-late@")) {
                    pkgEndLateMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("pkg-end-late: delay missing in $k")
                } else if (k.startsWith("eq-set-late@")) {
                    eqSetLateMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("eq-set-late: delay missing in $k")
                } else if (k.startsWith("heart-late@")) {
                    heartLateMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("heart-late: delay missing in $k")
                } else if (k.startsWith("arm-late@")) {
                    armLateMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("arm-late: delay missing in $k")
                } else if (k.startsWith("art-rebuild@")) {
                    artRebuildMs = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("art-rebuild: delay missing in $k")
                } else if (k.startsWith("auto-update@")) {
                    val ms = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("auto-update: delay missing in $k")
                    require(v == "on" || v == "off") { "auto-update: on or off, not $v" }
                    autoUpdates += ms to v
                } else if (k.startsWith("background-play@")) {
                    val ms = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("background-play: delay missing in $k")
                    require(v.isNotEmpty()) { "background-play: value missing in $spec" }
                    backgroundPlay = ms to v
                } else if (k.startsWith("unit-play@")) {
                    val ms = k.substringAfter('@').toLongOrNull() ?: throw IllegalArgumentException("unit-play: delay missing in $k")
                    require(v.isNotEmpty()) { "unit-play: <list key>, favorites or songs missing in $spec" }
                    unitPlays += ms to v
                } else {
                    throw IllegalArgumentException("unknown fault $k")
                }
            }
        }
        if (cardRun != null && cardSeq.isNotEmpty()) throw IllegalArgumentException("card-run and card-seq together")
        if (cardMade != null && cardArt?.form != CardArt.Form.SOURCE && cardArt?.form != CardArt.Form.SHOWN) throw IllegalArgumentException("card-made times the photos of card-art=<n>:source or :shown")
        if (cardPut != null && cardArt == null) throw IllegalArgumentException("card-put writes the photos of card-art")
    }

    private fun svcSeq(k: String, v: String): Pair<Long, String> {
        val head = v.substringBeforeLast('@')
        val seq = head.substringBefore(':').toLongOrNull() ?: throw IllegalArgumentException("$k: seq missing in $v")
        return seq to head.substringAfter(':', "")
    }

    private fun artKey(k: String, v: String, spec: String = v) = v.toULongOrNull()?.toString() ?: throw IllegalArgumentException("$k: album key missing in $spec")

    private fun artKeys(k: String, v: String) = artKey(k, v.substringBefore(':'), v) to artKey(k, v.substringAfter(':', ""), v)

    private fun eqSlot(k: String, v: String, what: String): Pair<String, String> {
        val slot = v.substringBefore(':')
        require(':' in v && slot in EQ_SLOTS) { "$k: <slot>:$what, slot one of ${EQ_SLOTS.joinToString(", ")}, not $v" }
        return slot to v.substringAfter(':')
    }

    private fun eqTenths(k: String, v: String, t: String) = t.toIntOrNull() ?: throw IllegalArgumentException("$k: <slot>:<tenths>, not $v")

    private fun svcMs(k: String, v: String) = v.substringAfterLast('@', "").toLongOrNull() ?: throw IllegalArgumentException("$k: delay missing in $v")

    private fun svcReply(k: String, v: String, seqOk: Boolean): SvcReply {
        val head = v.substringBeforeLast('@')
        val c = head.substringBefore(':')
        val code = if (c == "ok") null else c.toIntOrNull() ?: throw IllegalArgumentException("$k: ok or a code, not $c")
        val rest = head.substringAfter(':', "").ifEmpty { null }
        val seq = if (code == null && seqOk) rest?.let { it.toLongOrNull() ?: throw IllegalArgumentException("$k: bad seq in $v") } else null
        return SvcReply(code, seq, if (code != null) rest else null, svcMs(k, v))
    }

    companion object {
        const val SVC_HOST = "svcdemo.test"
        val BIND_ANSWERS = setOf("allow", "allowfail", "keep", "screen", "busy", "cool", "refused")
        private val EQ_SLOTS = listOf(EqSlots.HEADPHONES, EqSlots.BLUETOOTH, EqSlots.EAR_HEADPHONES, EqSlots.EAR_BLUETOOTH)
        private val FETCH_MISS = Regex("(.+):(lrclib|lrclib-first|netease|id:[0-9]+)")
        val SCROB_SVC_NAMES = listOf("lastfm", "listenbrainz")
    }
}

class Options(
    val board: Board = Board.of("ap80"),
    val faults: Faults = Faults(emptyList()),
    val idleMs: Long = if (board.name == "a105") RIDE_IDLE_MS else Proto.keepaliveIdleMs.toLong(),
    val busyMs: Long = Proto.keepaliveBusyMs.toLong(),
    val helloTimeoutMs: Long = Proto.helloTimeoutMs.toLong(),
    val log: (String) -> Unit = {},
    val imgDir: File? = null,
    val minor: Int = Proto.minor,
    val imgCap: Long = IMG_CAP,
    val artDir: File? = null,
    val lrcDir: File? = null,
    val updDir: File? = null,
    val battery: Battery = Battery(87, 87, 0),
    val cardFreeMiB: Long = 158_234,
    val cardTotalMiB: Long = 233_440,
    val curve: Boolean = board.name != "ap80",
    val maxPct: Int? = null,
    val cardEq: List<String> = emptyList(),
    val source: Int = Enums.Source.local,
    val rescanLib: Library? = null,
    val rescanArtDirs: List<File> = emptyList(),
    val version: String? = null,
    val lyrOffsets: Map<Long, Int> = emptyMap(),
    val playLog: List<PlayEntry> = emptyList(),
    val playLogId: Long = PlayLog.ID,
    val playLogCap: Int = PlayLog.CAP,
    val wall: () -> Long = { System.currentTimeMillis() },
    val deviceClock: (() -> Long)? = null,
    val phone: List<PhoneLine> = emptyList(),
    val receiver: Boolean = false,
    val headset: Boolean = false,
    val btRole: Int = Enums.BtRole.receiver,
    val companion: Boolean = false,
    val updKeys: Set<String>? = null,
    val updSeq: Long = 0,
    val services: List<SvcInfo> = emptyList(),
    val accounts: List<SvcAcct> = emptyList(),
    val eqHeadset: String? = null,
    val through: String? = null,
    val cardEqAuto: List<String> = emptyList(),
    val appReplyMs: Long = Proto.svcReplyMs.toLong(),
    val cardLog: List<PlayEntry> = emptyList(),
    val cardKey: String = CardLog.KEY,
    val bind: Boolean = true,
    val bootId: Long = freshBootId(),
    val shuffleSeed: Int? = null,
    val artists: String? = null,
    val imageBuild: String? = null,
    val imageVersion: String? = null,
    val pkgMinSeq: Long? = null,
    val pkgGoMin: Long? = null,
) {
    init {
        if (!board.wifi && !faults.featuresGiven) faults.features = faults.features and Groups.mask("scrobWifi", "fetchShare").inv()
        if (!(board.wifi && board.svc) && !faults.featuresGiven) faults.features = faults.features and Groups.mask("svcLogin", "svcAccount", "appPkg").inv()
        if (!board.imageInstall && minor < STAGE_MINOR && !faults.featuresGiven) faults.features = faults.features and Groups.mask("update", "updSig").inv()
        if (!board.playerPkg && !faults.featuresGiven) faults.features = faults.features and Groups.mask("playerPkg", "pkgGo").inv()
        if (minor < 2) faults.features = faults.features and Groups.mask("art", "lyrics", "update", "clockAuto").inv()
        if (minor < 5) faults.features = faults.features and Groups.mask("eqPresets").inv()
        if (minor < 6) faults.features = faults.features and Groups.mask("artBlock").inv()
        if (minor < 7) faults.features = faults.features and Groups.mask("lyricsGet").inv()
        if (minor < 8) faults.features = faults.features and Groups.mask("artPick").inv()
        if (minor < 9) faults.features = faults.features and Groups.mask("imgOrigin").inv()
        if (minor < 10) faults.features = faults.features and Groups.mask("stateClock").inv()
        if (minor < 12) faults.features = faults.features and Groups.mask("eqSlots", "eqGraphic").inv()
        if (minor < 13) faults.features = faults.features and Groups.mask("search").inv()
        if (minor < 15) faults.features = faults.features and Groups.mask("lyricsOffset", "playLog", "genres", "queueAdd", "updSig", "liveRows", "eqStages").inv()
        if (minor < 16) faults.features = faults.features and Groups.mask("svcLogin").inv()
        if (minor < 17) faults.features = faults.features and Groups.mask("imgFocusX", "svcAccount", "appPkg").inv()
        if (minor < 18) faults.features = faults.features and Groups.mask("cardLog", "trackArtist", "libDelete", "scrobWifi").inv()
        if (minor < 19) faults.features = faults.features and Groups.mask("quickplay", "playlistEdit", "trackInfo", "artistSongs").inv()
        if (minor < 20) faults.features = faults.features and Groups.mask("libSections").inv()
        if (minor < 21 || faults.noBooks) faults.features = faults.features and Groups.mask("books").inv()
        if (minor < 22) faults.features = faults.features and Groups.mask("web", "cardFiles", "libPages", "nowState", "rowPages").inv()
        if (minor < 23) faults.features = faults.features and Groups.mask("about").inv()
        if (minor < 26) faults.features = faults.features and Groups.mask("playerPkg").inv()
        if (minor < 27) faults.features = faults.features and Groups.mask("lyricsSyl").inv()
        if (minor < 28) faults.features = faults.features and Groups.mask("pkgGo").inv()
        if (minor < 29) faults.features = faults.features and Groups.mask("srcMade").inv()
        if (minor < 37) faults.features = faults.features and Groups.mask("receiverMode").inv()
        if (minor < 40) faults.features = faults.features and Groups.mask("fetchShare").inv()
        if (minor < 48) faults.features = faults.features and Groups.mask("artId").inv()
        if (minor < 53) faults.features = faults.features and Groups.mask("heartState").inv()
        require(faults.stageFree == null || !board.imageInstall && minor >= STAGE_MINOR) { "stage-free models a30, a40 and a50 from minor $STAGE_MINOR" }
        require(minor < 23 || !faults.oldBind) { "bind, bind-window and bind-ms model a unit below minor 23" }
        require(minor >= 23 || faults.bindPendingMs == 0L) { "bind-pending needs minor 23" }
        require(cardEqAuto.none { it in cardEq }) { "card-eq and card-eq-auto name one file" }
        require(minor >= 29 || faults.cardMade == null && faults.cardPut == null) { "card-made and card-put model a unit from minor 29" }
        require(faults.queueLag == 0L || minor >= 36 && faults.cardRun != null && !faults.cardOld) { "queue-lag models a landed card device from minor 36, with card-run" }
        require(minor >= 41 || faults.cardSeq.none { it.first == Enums.Card.unfinished }) { "card-seq unfinished models a unit from minor 41" }
        require(artists == null || minor >= 26) { "--artists models a unit from minor 26" }
        require(minor >= 48 || faults.artPendingMs == null && faults.artRebuildMs == null && (faults.artStale + faults.artUnbound + faults.artSameId.keys + faults.artFallback.keys).isEmpty()) { "the album art id faults model a unit from minor 48" }
        require(minor >= 53 || faults.dislikes == null && faults.heartLateMs == null) { "dislikes and heart-late model a unit from minor 53" }
        require(faults.artRebuildMs == null || rescanLib != null) { "art-rebuild counts from the rescan of --rescan-lib" }
        require(faults.autoUpdates.isEmpty() || board.playerPkg && minor >= 26) { "auto-update needs the AUTO UPDATE row: a board with player packages, from minor 26" }
        require(imageBuild == null || HEX32.matches(imageBuild)) { "--image-build is 32 lowercase hex, not $imageBuild" }
        require(pkgMinSeq == null || pkgMinSeq in updSeq + 1..0xFFFFFFFFL) { "--pkg-min-seq is above --upd-seq and at most 4294967295, not $pkgMinSeq" }
        require(pkgGoMin == null || pkgGoMin in updSeq + 1..(pkgMinSeq ?: updSeq + 1)) { "--pkg-go-min is above --upd-seq and at most --pkg-min-seq, not $pkgGoMin" }
        if ((receiver || faults.features and Groups.mask("receiverMode") != 0L) && minor >= 15) faults.features = faults.features or Groups.mask("receiver")
        if (faults.imgSource && minor >= 15) faults.features = faults.features or Groups.mask("imgSource")
    }

    companion object {
        const val IMG_CAP = 128L shl 20
        const val RIDE_IDLE_MS = 120_000L
        private val HEX32 = Regex("[0-9a-f]{32}")

        fun freshBootId(): Long = kotlin.random.Random.nextLong().takeIf { it != 0L } ?: 1L

        fun svc(v: String): SvcInfo {
            val p = v.split(':')
            require(p.size in 3..4 && p[0].isNotEmpty() && p[1].isNotEmpty()) { "svc must be <id>:<name>:<secrets>[:pkce], not $v" }
            require(p.size == 3 || p[3] == "pkce") { "svc: the fourth part is pkce, not ${p[3]}" }
            return SvcInfo(p[0], p[1], p[2].split('+').filter { it.isNotEmpty() }, p.size == 4)
        }
    }
}

class Battery(val from: Int, val to: Int, val everyMs: Long, private val charges: Boolean? = null) {
    val charging: Boolean get() = charges ?: (to > from)

    fun at(ms: Long): Int {
        if (everyMs <= 0 || from == to) return from
        val moved = (ms / everyMs).coerceAtMost(kotlin.math.abs(to - from).toLong()).toInt()
        return if (to > from) from + moved else from - moved
    }

    companion object {
        fun parse(s: String): Battery {
            val (range, every) = if ('@' in s) s.substringBefore('@') to s.substringAfter('@').toLong() else s to 0L
            val a = range.substringBefore(':').toInt()
            val b = range.substringAfter(':', range).toInt()
            return Battery(a.coerceIn(0, 100), b.coerceIn(0, 100), every)
        }
    }
}
