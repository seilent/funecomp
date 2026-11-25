package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import java.io.File
import java.util.concurrent.Executor

class FakePort(override var store: String? = "dap", private val dir: File? = null) : LinkPort {
    inner class Ask(val type: Int, val body: Node, private val done: (Session.Result) -> Unit) {
        var answered = false
            private set

        fun ok(payload: ByteArray = ByteArray(0)) = answer(Session.Result.Ok(Node.decode("${Msg.info.getValue(type).name}.reply", payload)))

        fun fail(code: Int, text: String? = null) = answer(Session.Result.Failed(ErrorReply(code, text)))

        fun answer(r: Session.Result) {
            check(!answered) { "answered twice" }
            answered = true
            done(r)
        }
    }

    inner class Cover(val track: Long, val px: Int, private val done: (ByteArray?) -> Unit) {
        fun answer(bytes: ByteArray?) {
            check(covers.remove(this)) { "answered twice" }
            done(bytes)
        }
    }

    private val _up = MutableStateFlow(0L)
    override val up: StateFlow<Long> = _up
    override var bindToken: ByteArray? = null
    var now = 0L
    override val clock: () -> Long = { now }
    private lateinit var listener: LinkPort.Listener
    private val timers = ArrayList<Pair<Long, () -> Unit>>()
    val asks = ArrayList<Ask>()
    val covers = ArrayList<Cover>()
    var asked: (() -> Unit)? = null
    private var sessions = 0L
    var serial = 0L
        private set

    val open: List<Ask> get() = asks.filter { !it.answered }

    fun open(type: Int): List<Ask> = open.filter { it.type == type }

    fun one(type: Int): Ask = open(type).single()

    override fun request(type: Int, payload: ByteArray, done: (Session.Result) -> Unit) {
        if (serial == 0L) return done(Session.Result.Closed)
        asks += Ask(type, Node.decode(Msg.info.getValue(type).name, payload), done)
        asked?.invoke()
    }

    override fun listen(l: LinkPort.Listener) {
        listener = l
    }

    override fun after(ms: Long, block: () -> Unit) {
        timers += now + ms to block
    }

    override fun ids(): File? = dir

    override fun cover(track: Long, px: Int, done: (ByteArray?) -> Unit): () -> Unit {
        val c = Cover(track, px, done)
        covers += c
        return { covers -= c }
    }

    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
            timers.remove(next)
            now = next.first
            next.second()
        }
        now = end
    }

    fun hello(snap: Long = 1, lib: Long = 1, boot: Long? = 1, features: Long = Groups.all) {
        serial = ++sessions
        _up.value = serial
        listener.onHello(serial, HelloReply(Proto.major, Proto.minor, "v1", "test", null, null, null, null, Proto.maxPayload, 30_000, 5_000, features, lib, 1, snap, bootId = boot))
    }

    fun close() {
        val s = serial
        open.forEach { it.answer(Session.Result.Closed) }
        serial = 0
        _up.value = 0
        listener.onClosed(s)
    }

    fun stop() = listener.onStop()

    fun push(type: Int, payload: ByteArray) = listener.onPush(serial, type, Node.decode(Msg.info.getValue(type).name, payload))

    fun state(s: State) = push(Msg.STATE, s.encode())

    fun lib(view: Int, parent: String?, rows: List<LibRow>, offset: Long = 0, total: Long = offset + rows.size, snap: Long? = 1, libRev: Long = 1, sections: List<LibSection> = emptyList()) =
        push(Msg.LIB, Lib(libRev, view, parent, PageInfo(offset, total, offset + rows.size < total), rows, snap, sections).encode())

    companion object {
        val direct = Executor { it.run() }
    }
}
