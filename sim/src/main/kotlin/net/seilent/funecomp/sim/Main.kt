package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.SvcInfo
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funekit.core.Host
import net.seilent.funekit.core.JvmSys
import java.io.File
import java.time.LocalTime
import kotlin.system.exitProcess

private const val USAGE = "usage: sim --board ap80|v1|r1|a105|a30|a40|a50 (--listen <port> | --connect <host:port>) [--lib <file>] " +
    "[--fault <spec>]... [--idle-ms <n>] [--busy-ms <n>] [--img-dir <dir>] [--minor <n>] [--img-cap <bytes>] " +
    "[--art-dir <dir>] [--lrc-dir <dir>] [--upd-dir <dir>] [--upd-keys <hex>,...] [--upd-seq <n>] [--battery <from>:<to>@<ms>] [--battery-charging on|off] [--card <freeMiB>:<totalMiB>] " +
    "[--curve v1|linear] [--max-pct <n>] [--card-eq <name>,...] [--card-eq-auto <name>,...] [--through <name>] [--source local|phone] [--artists album|track] [--eq-headset <name>] [--rescan-lib <file>] [--rescan-art-dir <dir>]... [--version <s>] [--image-build <hex>] [--image-version <s>] [--pkg-min-seq <n>] [--pkg-go-min <n>] [--backdrop <w>x<h>] [--lyr-offset <id>:<ms>]... " +
    "[--playlog <file>] [--playlog-id <hex>] [--playlog-cap <n>] [--cardlog <file>] [--card-key <key>] [--boot-id <n>] [--no-bind] [--receiver] [--phone <file>] [--headset] [--bt-role receiver|headphones] [--companion] [--svc <id>:<name>:<secret>+...[:pkce]]... [--svc-state <id>:<in|out|unknown>[:<account>[:<downloads>]]]... [--quiet]"

fun main(args: Array<String>) {
    Host.install(JvmSys)
    var board = "ap80"
    var backdrop: String? = null
    var listen: Int? = null
    var connect: String? = null
    var lib: String? = null
    val faults = ArrayList<String>()
    var idle: Long? = null
    var busy: Long? = null
    var quiet = false
    var imgDir: String? = null
    var minor: Int? = null
    var imgCap: Long? = null
    var artDir: String? = null
    var lrcDir: String? = null
    var updDir: String? = null
    var updKeys: Set<String>? = null
    var updSeq: Long? = null
    var battery: String? = null
    var batteryCharging: Boolean? = null
    var card: String? = null
    var curve: String? = null
    var maxPct: String? = null
    val cardEq = ArrayList<String>()
    val cardEqAuto = ArrayList<String>()
    var through: String? = null
    var source: String? = null
    var artists: String? = null
    var rescanLib: String? = null
    val rescanArtDirs = ArrayList<String>()
    var version: String? = null
    var imageBuild: String? = null
    var imageVersion: String? = null
    var pkgMinSeq: Long? = null
    var pkgGoMin: Long? = null
    val lyrOffsets = HashMap<Long, Int>()
    var playLog: String? = null
    var playLogId: String? = null
    var playLogCap: Int? = null
    var cardLog: String? = null
    var cardKey: String? = null
    var bind = true
    var bootId: Long? = null
    var receiver = false
    var phone: String? = null
    var eqHeadset: String? = null
    var headset = false
    var btRole = Enums.BtRole.receiver
    var companion = false
    val services = ArrayList<SvcInfo>()
    val accounts = ArrayList<SvcAcct>()
    var i = 0
    fun value(): String = args.getOrNull(++i) ?: run {
        System.err.println(USAGE)
        exitProcess(2)
    }
    while (i < args.size) {
        when (args[i]) {
            "--board" -> board = value()
            "--listen" -> listen = value().toInt()
            "--connect" -> connect = value()
            "--lib" -> lib = value()
            "--fault" -> faults += value()
            "--idle-ms" -> idle = value().toLong()
            "--busy-ms" -> busy = value().toLong()
            "--img-dir" -> imgDir = value()
            "--minor" -> minor = value().toInt()
            "--img-cap" -> imgCap = value().toLong()
            "--art-dir" -> artDir = value()
            "--lrc-dir" -> lrcDir = value()
            "--upd-dir" -> updDir = value()
            "--upd-keys" -> updKeys = value().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            "--upd-seq" -> updSeq = value().toLong()
            "--battery" -> battery = value()
            "--battery-charging" -> batteryCharging = when (value()) {
                "on" -> true
                "off" -> false
                else -> throw IllegalArgumentException("--battery-charging on|off")
            }
            "--card" -> card = value()
            "--curve" -> curve = value()
            "--max-pct" -> maxPct = value()
            "--backdrop" -> backdrop = value()
            "--card-eq" -> cardEq += value().split(',').filter { it.isNotEmpty() }
            "--card-eq-auto" -> cardEqAuto += value().split(',').filter { it.isNotEmpty() }
            "--through" -> through = value()
            "--source" -> source = value()
            "--artists" -> artists = value().also { require(it == "album" || it == "track") { "--artists album|track" } }
            "--eq-headset" -> eqHeadset = value()
            "--rescan-lib" -> rescanLib = value()
            "--rescan-art-dir" -> rescanArtDirs += value()
            "--version" -> version = value()
            "--image-build" -> imageBuild = value().lowercase()
            "--image-version" -> imageVersion = value()
            "--pkg-min-seq" -> pkgMinSeq = value().toLong()
            "--pkg-go-min" -> pkgGoMin = value().toLong()
            "--lyr-offset" -> value().let { lyrOffsets[it.substringBefore(':').toULong().toLong()] = it.substringAfter(':').toInt() }
            "--playlog" -> playLog = value()
            "--playlog-id" -> playLogId = value()
            "--playlog-cap" -> playLogCap = value().toInt()
            "--cardlog" -> cardLog = value()
            "--card-key" -> cardKey = value()
            "--boot-id" -> bootId = java.lang.Long.parseUnsignedLong(value()).also { require(it != 0L) { "--boot-id is never 0" } }
            "--no-bind" -> bind = false
            "--receiver" -> receiver = true
            "--phone" -> phone = value()
            "--quiet" -> quiet = true
            "--headset" -> headset = true
            "--bt-role" -> btRole = when (value()) {
                "receiver" -> Enums.BtRole.receiver
                "headphones" -> Enums.BtRole.headphones
                else -> throw IllegalArgumentException("--bt-role receiver|headphones")
            }
            "--companion" -> companion = true
            "--svc" -> services += Options.svc(value())
            "--svc-state" -> accounts += SvcAcct.parse(value())
            else -> {
                System.err.println(USAGE)
                exitProcess(2)
            }
        }
        i++
    }
    if ((listen == null) == (connect == null)) {
        System.err.println(USAGE)
        exitProcess(2)
    }
    val base = Options()
    val b = backdrop?.let { v ->
        val wh = v.split('x').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 && it.all { n -> n > 0 } }
            ?: throw IllegalArgumentException("backdrop must be <w>x<h>, not $v")
        Board.of(board).withBackdrop(wh[0], wh[1])
    } ?: Board.of(board)
    val opts = Options(
        b,
        Faults(faults),
        idle ?: if (b.name == "a105") Options.RIDE_IDLE_MS else base.idleMs,
        busy ?: base.busyMs,
        base.helloTimeoutMs,
        if (quiet) ({}) else ({ s -> println("${LocalTime.now()} $s") }),
        imgDir?.let { File(it) },
        minor ?: base.minor,
        imgCap ?: base.imgCap,
        artDir?.let { File(it) },
        lrcDir?.let { File(it) },
        updDir?.let { File(it) },
        (battery?.let { Battery.parse(it) } ?: base.battery).let { Battery(it.from, it.to, it.everyMs, batteryCharging) },
        card?.substringBefore(':')?.toLong() ?: base.cardFreeMiB,
        card?.substringAfter(':')?.toLong() ?: base.cardTotalMiB,
        curve?.let { it == "v1" } ?: (b.name != "ap80"),
        maxPct?.toInt(),
        cardEq,
        source?.let { v -> Enums.Source.names.entries.firstOrNull { it.value == v }?.key ?: throw IllegalArgumentException("source must be local or phone, not $v") } ?: base.source,
        rescanLib?.let { Library.load(File(it)) },
        rescanArtDirs.map { File(it) },
        version,
        lyrOffsets,
        playLog?.let { PlayLog.parse(File(it)) } ?: base.playLog,
        playLogId?.let { java.lang.Long.parseUnsignedLong(it.removePrefix("0x"), 16) } ?: base.playLogId,
        playLogCap ?: base.playLogCap,
        cardLog = cardLog?.let { PlayLog.parse(File(it)) } ?: base.cardLog,
        cardKey = cardKey ?: base.cardKey,
        bind = bind,
        bootId = bootId ?: base.bootId,
        phone = phone?.let { PhoneLine.load(File(it)) }.orEmpty(),
        receiver = receiver,
        headset = headset,
        btRole = btRole,
        companion = companion,
        updKeys = updKeys,
        updSeq = updSeq ?: base.updSeq,
        services = services,
        accounts = accounts,
        eqHeadset = eqHeadset,
        through = through,
        cardEqAuto = cardEqAuto,
        artists = artists,
        imageBuild = imageBuild,
        imageVersion = imageVersion,
        pkgMinSeq = pkgMinSeq,
        pkgGoMin = pkgGoMin,
    )
    val sim = Sim(opts, lib?.let { Library.load(File(it)) } ?: Library.synthetic())
    listen?.let {
        sim.listen(it)
        Thread.currentThread().join()
    }
    connect?.let {
        val at = it.lastIndexOf(':')
        sim.connect(it.substring(0, at), it.substring(at + 1).toInt())
    }
}
