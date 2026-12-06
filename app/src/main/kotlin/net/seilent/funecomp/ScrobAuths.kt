package net.seilent.funecomp

import android.content.SharedPreferences
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.BindAskReply
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibDelete
import net.seilent.funecomp.state.ScrobAuth
import net.seilent.funecomp.state.ScrobWanted
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

class ScrobAuths(
    private val request: BindAsk.Request,
    private val bind: BindAsk,
    private val target: () -> Pair<String, Any?>?,
    private val live: () -> DeviceState,
    private val wanted: () -> ScrobWanted?,
    private val prefs: () -> SharedPreferences?,
    private val post: (() -> Unit) -> Unit,
    private val show: (ScrobAuth.Wifi?, Int) -> Unit = { _, _ -> },
    private val random: () -> Long = SecureRandom()::nextLong,
    private val log: (String) -> Unit = {},
) {
    private var run = ScrobAuth.Run()
    private var flying: ScrobAuth.Form? = null
    private var again = false
    private var known: Long? = null
    private var unstored: String? = null
    private var word: ScrobAuth.Wifi? = null
    private var bond: ScrobAuth.Bond? = null

    fun hello(untokened: Boolean = false) = post {
        run = ScrobAuth.Run()
        bond = null
        if (untokened && ScrobAuth.bondable(live())) bondAsk()
        step(false)
    }

    fun state() = post {
        if (bond == ScrobAuth.Bond.PENDING) bondAsk()
        val d = live()
        step(ScrobAuth.gate(d) && ScrobAuth.stated(run, ScrobAuth.held(d)))
    }

    fun changed() = post { step(true) }

    fun pageShown() = post { if (bond == ScrobAuth.Bond.PENDING) bondAsk() }

    fun closed() = post {
        run = ScrobAuth.Run()
        bond = null
        shown(null, 0)
    }

    fun allow(tap: Tap, done: (String?) -> Unit) = post {
        val t = target()
        if (t == null || word != ScrobAuth.Wifi.NOT_ALLOWED) done(null) else bind.ask(t.first, tap, t.second) { r -> post { bound(r, done) } }
    }

    internal fun reset() {
        run = ScrobAuth.Run()
        flying = null
        again = false
        known = null
        unstored = null
        word = null
        bond = null
    }

    private fun shown(w: ScrobAuth.Wifi?, refused: Int) {
        word = w
        show(w, refused)
    }

    private fun step(due: Boolean) {
        val d = live()
        val w = wanted()
        val p = prefs()
        if (!ScrobAuth.gate(d) || w == null || p == null) return shown(null, 0)
        val rev = if (due || (known == null && unstored == null)) stored(p, w) else known
        if (due && rev != null) send(d, w, rev)
        val held = ScrobAuth.held(d)
        val refused = ScrobAuth.refused(d)
        shown(ScrobAuth.row(w, held, refused, ScrobAuth.parked(d), rev ?: 0L, run, flying, LibDelete.bonds(d), bond), ScrobAuth.shownRefused(held, refused, rev ?: 0L))
    }

    private fun stored(p: SharedPreferences, w: ScrobWanted): Long? {
        val sum = w.sum
        val old = p.getLong(AUTH_REV, 0L)
        if (old != 0L && sum != unstored && p.getString(AUTH_SUM, null) == sum) return old.also { known = it }
        val rev = ScrobAuth.next(old, random)
        if (p.edit().putLong(AUTH_REV, rev).putString(AUTH_SUM, sum).commit()) {
            known = rev
            unstored = null
            return rev
        }
        if (sum != unstored) log("scrob auth: rev $rev not stored")
        unstored = sum
        known = null
        return null
    }

    private fun send(d: DeviceState, w: ScrobWanted, rev: Long) {
        if (bond != null) return
        if (flying != null) {
            again = true
            return
        }
        val f = ScrobAuth.form(w, ScrobAuth.held(d), rev, run)
        if (f == null) {
            run.noToken = false
            return
        }
        val t = target() ?: return
        val token = when (val r = BindTokens.read(t.first)) {
            is BindTokens.Read.Token -> r.bytes
            BindTokens.Read.None -> {
                run.noToken = true
                log("scrob auth ${f.name.lowercase()} rev $rev: no token")
                return
            }
            BindTokens.Read.NotLoaded -> return log("scrob auth: bind tokens not loaded")
        }
        run.noToken = false
        val payload = ScrobAuth.request(f, rev, w, token)
        val now = live()
        if (target() != t || now.hello !== d.hello || !ScrobAuth.gate(now)) {
            payload.fill(0)
            token.fill(0)
            return log("scrob auth ${f.name.lowercase()} rev $rev: the unit changed before the send")
        }
        val head = "scrob auth ${f.name.lowercase()} rev $rev records ${if (f == ScrobAuth.Form.FULL) w.logins.size else 0} bytes ${payload.size}"
        val on = run
        val once = AtomicBoolean(false)
        flying = f
        try {
            request.send(t.second, Msg.SCROB_AUTH, payload, Proto.svcReplyMs + bind.requestTimeoutMs) { r ->
                if (once.compareAndSet(false, true)) post { answered(on, f, head, t.first, token, r) }
            }
        } catch (e: RuntimeException) {
            if (once.compareAndSet(false, true)) {
                flying = null
                token.fill(0)
                on.stopped = true
                log("$head -> not sent, ${e.javaClass.simpleName}")
            }
        } finally {
            payload.fill(0)
        }
    }

    private fun answered(on: ScrobAuth.Run, f: ScrobAuth.Form, head: String, store: String, token: ByteArray, r: Session.Result) {
        flying = null
        val a = when (r) {
            is Session.Result.Ok -> ScrobAuth.Answer.OK
            is Session.Result.Failed -> ScrobAuth.answer(f, r.error.code, r.error.text)
            else -> null
        }
        log("$head -> ${if (r is Session.Result.Failed) "error ${r.error.code} ${r.error.text.orEmpty()}".trimEnd() else r.javaClass.simpleName.lowercase()}")
        if (a == ScrobAuth.Answer.NOT_ALLOWED) BindTokens.drop(store, token)
        token.fill(0)
        if (on !== run && !again) return
        if (on === run) ScrobAuth.apply(run, a)
        val next = again || (on === run && a == ScrobAuth.Answer.STALE)
        again = false
        step(next)
    }

    private fun bondAsk() {
        val t = target() ?: return
        bond = ScrobAuth.Bond.ASKING
        bind.untapped(t.first, t.second) { r -> post { bonded(t, r) } }
    }

    private fun bonded(t: Pair<String, Any?>, r: Session.Result) {
        val o = outcome(r)
        log(o.log)
        if (bond != ScrobAuth.Bond.ASKING || target() != t) return
        bond = when {
            o is LibDelete.Outcome.Send -> null
            o is LibDelete.Outcome.Wait && o.why == LibDelete.Why.BUSY -> ScrobAuth.Bond.PENDING
            o is LibDelete.Outcome.Wait && o.why == LibDelete.Why.NO_ANSWER -> ScrobAuth.Bond.UNANSWERED
            else -> ScrobAuth.Bond.REFUSED
        }
        step(false)
    }

    private fun outcome(r: Session.Result): LibDelete.Outcome = when (r) {
        is Session.Result.Ok -> BindAskReply.from(r.body).bindToken.let { t -> LibDelete.bindOutcome(WHAT, t, null, null).also { t?.fill(0) } }
        is Session.Result.Failed -> LibDelete.bindOutcome(WHAT, null, r.error.code, r.error.text)
        else -> LibDelete.bindOutcome(WHAT, null, null, null, LibDeletes.unanswered(r))
    }

    private fun bound(r: Session.Result, done: (String?) -> Unit) {
        val o = outcome(r)
        log(o.log)
        done((o as? LibDelete.Outcome.Wait)?.let { LibDeletes.line(it.why) })
    }

    companion object {
        const val AUTH_REV = "authRev"
        const val AUTH_SUM = "authSum"
        private const val WHAT = "scrob auth"
    }
}
