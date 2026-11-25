package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.seilent.funecomp.link.Link
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.link.TcpTransport
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.sim.Sim
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class SimPort(
    val sim: Sim,
    override val clock: () -> Long,
    private val later: (Long, () -> Unit) -> Unit,
    config: Session.Config = Session.Config(APP, features = Groups.all),
) : LinkPort {
    private val _up = MutableStateFlow(0L)
    override val up: StateFlow<Long> = _up
    override val store: String = APP
    @Volatile private var held: ByteArray? = null
    override val bindToken: ByteArray? get() = held?.copyOf()
    @Volatile private var listener: LinkPort.Listener? = null
    private var sessions = 0L
    private val asked = ConcurrentHashMap<Int, AtomicInteger>()
    val loads = AtomicLong()
    val rows = AtomicLong()
    private val port = sim.listen(0)
    private val link = Link({ TcpTransport("127.0.0.1", port) }, object : Link.Listener {
        override fun onHello(hello: HelloReply) {
            hello.bindToken?.let { held = it.copyOf() }
            val serial = ++sessions
            _up.value = serial
            listener?.onHello(serial, hello)
        }

        override fun onPush(type: Int, body: Node) {
            when (type) {
                Msg.LIB -> rows.addAndGet(Lib.from(body).rows.size.toLong())
                Msg.QUEUE -> rows.addAndGet(Queue.from(body).items.size.toLong())
            }
            listener?.onPush(_up.value, type, body)
        }

        override fun onClosed(reason: String) {
            val serial = _up.value
            _up.value = 0
            if (serial != 0L) listener?.onClosed(serial)
        }
    }, config = config)

    fun asked(type: Int): Int = asked[type]?.get() ?: 0

    fun start() = link.start()

    fun stop() {
        link.stop()
        sim.stop()
    }

    override fun request(type: Int, payload: ByteArray, done: (Session.Result) -> Unit) {
        val s = link.session
        if (s == null || _up.value == 0L) return done(Session.Result.Closed)
        asked.getOrPut(type) { AtomicInteger() }.incrementAndGet()
        if (type == Msg.LIB_GET && (Node.decode("LIB_GET", payload).long(Tags.LibGet.count) ?: 0L) > 0) loads.incrementAndGet()
        s.request(type, payload, done = done)
    }

    override fun listen(l: LinkPort.Listener) {
        listener = l
    }

    override fun after(ms: Long, block: () -> Unit) = later(ms, block)

    override fun ids(): File? = null

    override fun cover(track: Long, px: Int, done: (ByteArray?) -> Unit): () -> Unit {
        done(null)
        return {}
    }

    companion object {
        const val APP = "sim"
    }
}
