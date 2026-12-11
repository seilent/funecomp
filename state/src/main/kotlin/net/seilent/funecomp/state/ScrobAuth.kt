package net.seilent.funecomp.state

import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.ScrobAuth as AuthRecord
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import java.security.MessageDigest

class ScrobLogin(val service: Int, val user: String, val secret: String, val apiKey: String? = null, val apiSecret: String? = null) {
    val bit: Int get() = 1 shl (service - Enums.ScrobService.lastfm)

    fun record() = AuthRecord(service, user, secret, apiKey, apiSecret)

    override fun toString() = "ScrobLogin(service=$service)"
}

class ScrobWanted(val enabled: Int, val logins: List<ScrobLogin>, val heldBack: Boolean = false) {
    val empty: Boolean get() = logins.isEmpty()

    val usable: Boolean get() = enabled != 0 && (logins.fold(0) { m, l -> m or l.bit } and enabled) == enabled

    val sum: String
        get() {
            val md = MessageDigest.getInstance("SHA-256")
            val fields = listOf(enabled.toString()) + logins.flatMap { listOf(it.service.toString(), it.user, it.secret, it.apiKey.orEmpty(), it.apiSecret.orEmpty()) }
            for (f in fields) {
                val b = "${f.length}:$f".toByteArray(Charsets.UTF_8)
                md.update(b)
                b.fill(0)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

    override fun toString() = "ScrobWanted(enabled=$enabled, logins=${logins.size})"
}

object ScrobAuth {
    const val MINOR = 22
    private const val U32 = 0xFFFFFFFFL

    enum class Wifi(val word: String) {
        UNAVAILABLE("unavailable"),
        OFF("off"),
        CLEARING("turning off"),
        NOT_PAIRED("not paired"),
        NOT_ALLOWED("not allowed"),
        WAITING("waiting"),
        NOT_SENT("failed"),
        DAP("on"),
        PHONE("phone"),
    }

    enum class Form { CLEAR, CONFIRM, FULL }

    enum class Answer { OK, STALE, NOT_ALLOWED, REFUSED, BUSY, NOT_SENT }

    enum class Bond { ASKING, PENDING, REFUSED, UNANSWERED }

    class Run {
        var confirmed = false
        var stopped = false
        var rerun = false
        var full = false
        var noToken = false
        var held: Long? = null
        var last: Answer? = null
    }

    fun gate(d: DeviceState) = (d.hello?.minor ?: 0) >= MINOR && d.scrobWifi

    fun bondable(d: DeviceState) = LibDelete.bonds(d) && (d.libDelete || d.scrobWifi)

    fun held(d: DeviceState) = d.playback.state.scrobAuthRev ?: 0L

    fun refused(d: DeviceState) = d.playback.state.scrobRefused ?: 0

    fun parked(d: DeviceState) = d.scrobParked

    fun stated(r: Run, held: Long): Boolean {
        val due = r.held != held || r.rerun
        r.held = held
        r.rerun = false
        return due
    }

    fun next(rev: Long, random: () -> Long): Long = when {
        rev == 0L -> generateSequence { random() and U32 }.first { it != 0L }
        rev >= U32 -> 1L
        else -> rev + 1
    }

    fun form(w: ScrobWanted, held: Long, rev: Long, r: Run): Form? = when {
        w.heldBack || r.stopped -> null
        w.empty -> if (held == 0L) null else Form.CLEAR
        held == rev && !r.full -> if (r.confirmed) null else Form.CONFIRM
        else -> Form.FULL
    }

    fun request(f: Form, rev: Long, w: ScrobWanted, token: ByteArray): ByteArray = when (f) {
        Form.CLEAR -> Req.scrobAuth(rev, 0, emptyList(), token)
        Form.CONFIRM -> Req.scrobAuth(rev, null, emptyList(), token)
        Form.FULL -> Req.scrobAuth(rev, w.enabled, w.logins.map { it.record() }, token)
    }

    fun answer(f: Form, code: Int, text: String?): Answer = when {
        code == Err.staleRev && f == Form.CONFIRM -> Answer.STALE
        LibDelete.notAllowed(code, text) -> Answer.NOT_ALLOWED
        code == Err.refused -> Answer.REFUSED
        code == Err.busy -> Answer.BUSY
        else -> Answer.NOT_SENT
    }

    fun apply(r: Run, a: Answer?) {
        if (a == null) {
            r.stopped = true
            return
        }
        r.last = a
        when (a) {
            Answer.OK -> {
                r.confirmed = true
                r.full = false
            }
            Answer.STALE -> r.full = true
            Answer.BUSY -> r.rerun = true
            Answer.REFUSED, Answer.NOT_SENT -> r.stopped = true
            Answer.NOT_ALLOWED -> {}
        }
    }

    fun row(w: ScrobWanted, held: Long, refused: Int, parked: Int, rev: Long, r: Run, flying: Form?, bonds: Boolean = false, bond: Bond? = null): Wifi = when {
        w.heldBack -> Wifi.UNAVAILABLE
        w.empty && held == 0L -> Wifi.OFF
        r.last == Answer.REFUSED -> Wifi.NOT_PAIRED
        bonds && bond == Bond.REFUSED -> Wifi.NOT_PAIRED
        bonds && (bond == Bond.ASKING || bond == Bond.PENDING) -> Wifi.WAITING
        bonds && (bond == Bond.UNANSWERED || r.noToken || r.last == Answer.NOT_ALLOWED) -> Wifi.NOT_SENT
        r.noToken || r.last == Answer.NOT_ALLOWED -> Wifi.NOT_ALLOWED
        w.empty && r.last == Answer.NOT_SENT -> Wifi.NOT_SENT
        w.empty -> Wifi.CLEARING
        flying != null || r.last == Answer.BUSY || r.last == Answer.STALE -> Wifi.WAITING
        r.last == Answer.NOT_SENT -> Wifi.NOT_SENT
        held != 0L && held == rev -> if (w.usable && refused == 0 && parked == 0) Wifi.DAP else Wifi.PHONE
        else -> Wifi.WAITING
    }

    fun shownRefused(held: Long, refused: Int, rev: Long) = if (held != 0L && held == rev) refused else 0
}
