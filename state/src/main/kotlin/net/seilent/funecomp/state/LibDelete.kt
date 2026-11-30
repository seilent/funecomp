package net.seilent.funecomp.state

import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.LibDeleteReply
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto

class DeleteAsk(
    val store: String,
    val session: Any?,
    val album: Boolean,
    val first: Long,
    val count: Long?,
    val name: String,
    val snap: Long,
    val bootId: Long,
    val hello: HelloReply,
) {
    val what: String get() = if (album) "album" else "song"
}

object LibDelete {
    const val NOT_ALLOWED = "not allowed"
    const val CUE = "part of a cue image"
    const val BOND_MINOR = 23

    enum class Unanswered { TIMEOUT, CLOSED, NOT_READY, UNSUPPORTED }

    enum class Why { SCREEN_OFF, DECLINED, BUSY, NO_ANSWER }

    sealed interface Outcome {
        val log: String

        data class Done(override val log: String) : Outcome

        data class Partly(val kept: Long, override val log: String) : Outcome

        data class Refused(override val log: String) : Outcome

        data class ReadOnly(override val log: String) : Outcome

        data class Cue(override val log: String) : Outcome

        data class NotAllowed(override val log: String) : Outcome

        data class Card(override val log: String) : Outcome

        data class Send(override val log: String) : Outcome

        data class Wait(val why: Why, override val log: String) : Outcome
    }

    fun ask(device: DeviceState, row: LibRow, album: Boolean, store: String, session: Any? = null, waiting: Boolean = false): DeleteAsk? {
        val hello = device.hello ?: return null
        val boot = hello.bootId ?: return null
        val snap = device.lib.snap ?: return null
        val first = row.first ?: return null
        if (waiting) return null
        if (album && (row.count == null || row.noDelete == true)) return null
        return DeleteAsk(store, session, album, first, row.count.takeIf { album }, row.name.orEmpty(), snap, boot, hello)
    }

    fun bonds(d: DeviceState) = (d.hello?.minor ?: 0) >= BOND_MINOR

    fun stale(ask: DeleteAsk, device: DeviceState) = device.hello !== ask.hello || device.lib.snap != ask.snap

    fun request(ask: DeleteAsk, token: ByteArray): ByteArray =
        Req.libDelete(ask.first.takeIf { !ask.album }, ask.first.takeIf { ask.album }, ask.count.takeIf { ask.album }, ask.snap, token, ask.bootId)

    private fun ended(u: Unanswered, log: String): Outcome = if (u == Unanswered.TIMEOUT || u == Unanswered.CLOSED) Outcome.Wait(Why.NO_ANSWER, log) else Outcome.Refused(log)

    fun outcome(ask: DeleteAsk, reply: LibDeleteReply?, code: Int?, text: String?, unanswered: Unanswered? = null): Outcome {
        val head = "lib delete ${ask.what}"
        if (unanswered != null) return ended(unanswered, "$head -> ${unanswered.name.lowercase()}")
        if (code == null) {
            val failed = reply?.failed ?: 0
            val n = (reply?.deleted ?: 0) + failed
            val log = "$head -> ${reply?.deleted ?: 0} deleted, $failed failed"
            return when {
                failed <= 0 -> Outcome.Done(log)
                failed >= n -> Outcome.Refused(log)
                else -> Outcome.Partly(failed, log)
            }
        }
        val log = "$head -> error $code ${text.orEmpty()}".trimEnd()
        return when (code) {
            Err.refused -> when {
                notAllowed(code, text) -> Outcome.NotAllowed(log)
                text == CUE -> Outcome.Cue(log)
                else -> Outcome.Refused(log)
            }
            Err.readOnly -> Outcome.ReadOnly(log)
            Err.noCard -> Outcome.Card(log)
            else -> Outcome.Refused(log)
        }
    }

    fun notAllowed(code: Int?, text: String?) = code == Err.refused && text == NOT_ALLOWED

    fun bindOutcome(ask: DeleteAsk, token: ByteArray?, code: Int?, text: String?, unanswered: Unanswered? = null) = bindOutcome(ask.what, token, code, text, unanswered)

    fun bindOutcome(what: String, token: ByteArray?, code: Int?, text: String?, unanswered: Unanswered? = null): Outcome {
        val head = "bind ask $what"
        val log = when {
            unanswered != null -> "$head -> ${unanswered.name.lowercase()}"
            code != null -> "$head -> error $code ${text.orEmpty()}".trimEnd()
            else -> "$head -> token ${token?.size ?: 0} bytes"
        }
        return when {
            unanswered != null -> ended(unanswered, log)
            code == null -> if (token?.size == Proto.bindTokenBytes) Outcome.Send(log) else Outcome.Refused(log)
            code == Err.busy && text == SCREEN_OFF -> Outcome.Wait(Why.SCREEN_OFF, log)
            code == Err.busy -> Outcome.Wait(Why.BUSY, log)
            code == Err.refused && text == DECLINED -> Outcome.Wait(Why.DECLINED, log)
            else -> Outcome.Refused(log)
        }
    }

    private const val SCREEN_OFF = "screen off"
    private const val DECLINED = "declined"
}
