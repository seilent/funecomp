package net.seilent.funecomp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.suspendCancellableCoroutine
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.BindAskReply
import net.seilent.funecomp.proto.LibDeleteReply
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibDelete
import net.seilent.funekit.screens.music.overlay.ALBUM_NOT_DELETED
import net.seilent.funekit.screens.music.overlay.DeleteDone
import net.seilent.funekit.screens.music.overlay.SONG_NOT_DELETED
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

class LibDeletes(
    private val exec: Executor,
    private val request: BindAsk.Request,
    private val bind: BindAsk,
    private val live: () -> DeviceState,
    private val post: (() -> Unit) -> Unit,
    private val log: (String) -> Unit = {},
) {
    private val sending = AtomicBoolean(false)
    private val waits = HashSet<DeleteAsk>()

    val waiting: Boolean get() = sending.get() || waits.isNotEmpty()

    fun delete(ask: DeleteAsk, tap: Tap, asking: () -> Unit): Deferred<DeleteDone> {
        val done = CompletableDeferred<DeleteDone>()
        val d = live()
        when {
            LibDelete.stale(ask, d) -> refused(done, "lib delete ${ask.what}: stale at the pick")
            d.cardDown -> done.complete(DeleteDone.NoCard)
            else -> exec.execute {
                val token = BindTokens.get(ask.store)
                when {
                    token == null -> post { bindAsk(ask, tap, asking, done) }
                    !sending.compareAndSet(false, true) -> {
                        token.fill(0)
                        refused(done, "lib delete ${ask.what}: another waits")
                    }
                    else -> send(ask, tap, token, asking, done)
                }
            }
        }
        return done
    }

    suspend fun drop(store: String, session: Any?, tap: Tap, asking: () -> Unit, allowed: suspend (ByteArray) -> Boolean): String? {
        var left: Tap? = tap
        var held = token(store)
        while (true) {
            if (held == null) {
                val o = asked(store, session, left, asking)
                left = null
                if (o !is LibDelete.Outcome.Send) return (o as? LibDelete.Outcome.Wait)?.let { line(it.why) } ?: LibDelete.NOT_ALLOWED
                held = token(store) ?: return LibDelete.NOT_ALLOWED.also { log("$PLAYLIST drop: no token after the bind ask") }
            }
            val t = held
            held = null
            val ok = try {
                allowed(t).also { if (!it) BindTokens.drop(store, t) }
            } finally {
                t.fill(0)
            }
            if (ok) return null
            log("$PLAYLIST drop -> not allowed")
            if (left == null) return LibDelete.NOT_ALLOWED
        }
    }

    internal fun reset() {
        sending.set(false)
        waits.clear()
    }

    private fun refused(done: CompletableDeferred<DeleteDone>, line: String) {
        log(line)
        done.complete(DeleteDone.Refused)
    }

    private fun send(ask: DeleteAsk, tap: Tap?, token: ByteArray, asking: () -> Unit, done: CompletableDeferred<DeleteDone>) {
        if (LibDelete.stale(ask, live())) {
            token.fill(0)
            sending.set(false)
            return refused(done, "lib delete ${ask.what}: stale at the send")
        }
        val payload = LibDelete.request(ask, token)
        val once = AtomicBoolean(false)
        try {
            request.send(ask.session, Msg.LIB_DELETE, payload, Proto.libDeleteMs + bind.requestTimeoutMs) { r ->
                if (once.compareAndSet(false, true)) {
                    payload.fill(0)
                    answered(ask, tap, token, r, asking, done)
                }
            }
        } catch (e: RuntimeException) {
            if (!once.compareAndSet(false, true)) return log("lib delete ${ask.what}: send threw after its answer, ${e.javaClass.simpleName}")
            payload.fill(0)
            token.fill(0)
            sending.set(false)
            refused(done, "lib delete ${ask.what}: not sent, ${e.javaClass.simpleName}")
        }
    }

    private fun answered(ask: DeleteAsk, tap: Tap?, token: ByteArray, r: Session.Result, asking: () -> Unit, done: CompletableDeferred<DeleteDone>) {
        sending.set(false)
        val o = when (r) {
            is Session.Result.Ok -> LibDelete.outcome(ask, LibDeleteReply.from(r.body), null, null)
            is Session.Result.Failed -> LibDelete.outcome(ask, null, r.error.code, r.error.text)
            else -> LibDelete.outcome(ask, null, null, null, unanswered(r))
        }
        log(o.log)
        if (o is LibDelete.Outcome.NotAllowed) BindTokens.drop(ask.store, token)
        token.fill(0)
        if (o is LibDelete.Outcome.NotAllowed) post { bindAsk(ask, tap, asking, done) } else done.complete(shown(ask, o))
    }

    private fun bindAsk(ask: DeleteAsk, tap: Tap?, asking: () -> Unit, done: CompletableDeferred<DeleteDone>) {
        waits += ask
        bindAsk(ask.what, ask.store, ask.session, tap, asking) { o -> bound(ask, o, asking, done) }
    }

    private fun bindAsk(what: String, store: String, session: Any?, tap: Tap?, asking: () -> Unit, next: (LibDelete.Outcome) -> Unit) {
        if (tap?.good == true && !LibDelete.bonds(live())) asking()
        bind.ask(store, tap, session) { r ->
            post {
                val o = when (r) {
                    is Session.Result.Ok -> BindAskReply.from(r.body).bindToken.let { t -> LibDelete.bindOutcome(what, t, null, null).also { t?.fill(0) } }
                    is Session.Result.Failed -> LibDelete.bindOutcome(what, null, r.error.code, r.error.text)
                    else -> LibDelete.bindOutcome(what, null, null, null, unanswered(r))
                }
                log(o.log)
                next(o)
            }
        }
    }

    private suspend fun asked(store: String, session: Any?, tap: Tap?, asking: () -> Unit): LibDelete.Outcome =
        suspendCancellableCoroutine { c -> post { bindAsk(PLAYLIST, store, session, tap, asking) { o -> c.resume(o) } } }

    private suspend fun token(store: String): ByteArray? = suspendCancellableCoroutine { c -> exec.execute { c.resume(BindTokens.get(store)) { _, t, _ -> t?.fill(0) } } }

    private fun bound(ask: DeleteAsk, o: LibDelete.Outcome, asking: () -> Unit, done: CompletableDeferred<DeleteDone>) {
        waits -= ask
        if (o !is LibDelete.Outcome.Send) {
            done.complete(shown(ask, o))
            return
        }
        when {
            LibDelete.stale(ask, live()) -> refused(done, "lib delete ${ask.what}: stale after the bind ask")
            !sending.compareAndSet(false, true) -> refused(done, "lib delete ${ask.what}: another waits")
            else -> exec.execute {
                val token = BindTokens.get(ask.store)
                if (token != null) {
                    send(ask, null, token, asking, done)
                } else {
                    sending.set(false)
                    refused(done, "lib delete ${ask.what}: no token after the bind ask")
                }
            }
        }
    }

    private fun shown(ask: DeleteAsk, o: LibDelete.Outcome): DeleteDone = when (o) {
        is LibDelete.Outcome.Done -> DeleteDone.Done
        is LibDelete.Outcome.Partly -> DeleteDone.Partly(o.kept.toInt())
        is LibDelete.Outcome.ReadOnly -> DeleteDone.ReadOnly
        is LibDelete.Outcome.Cue -> DeleteDone.Cue
        is LibDelete.Outcome.Card -> DeleteDone.NoCard
        is LibDelete.Outcome.Wait -> DeleteDone.Words(if (ask.album) ALBUM_NOT_DELETED else SONG_NOT_DELETED, line(o.why))
        else -> DeleteDone.Refused
    }

    companion object {
        const val WAKE = "wake and unlock the dap"
        private const val PLAYLIST = "playlist"

        internal fun unanswered(r: Session.Result) = when (r) {
            is Session.Result.Timeout -> LibDelete.Unanswered.TIMEOUT
            is Session.Result.NotReady -> LibDelete.Unanswered.NOT_READY
            is Session.Result.Unsupported -> LibDelete.Unanswered.UNSUPPORTED
            else -> LibDelete.Unanswered.CLOSED
        }

        internal fun line(why: LibDelete.Why) = when (why) {
            LibDelete.Why.SCREEN_OFF -> WAKE
            LibDelete.Why.DECLINED -> Apps.DECLINED
            LibDelete.Why.BUSY -> Apps.BUSY_STOP
            LibDelete.Why.NO_ANSWER -> Apps.NO_ANSWER
        }
    }
}
