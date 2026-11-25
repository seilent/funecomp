package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.ArtBlock
import net.seilent.funecomp.proto.ArtPick
import net.seilent.funecomp.proto.SvcLogin
import net.seilent.funecomp.proto.SvcLoginEnd
import net.seilent.funecomp.proto.SvcPkce
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture

class Sim(private val opts: Options, lib: Library = Library.synthetic()) {
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
    val device = Device(opts, lib, opts.deviceClock ?: clock)
    private val connects = ArrayDeque<Long>()
    private var server: ServerSocket? = null
    private var ids = 0
    @Volatile private var running = true

    @Volatile var current: Conn? = null
        private set

    fun listen(port: Int, bind: InetAddress = InetAddress.getLoopbackAddress()): Int {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(bind, port))
        server = s
        opts.log("sim ${opts.board.name} listening on ${s.localPort}")
        Thread({
            while (running) {
                val sock = try {
                    s.accept()
                } catch (_: Exception) {
                    break
                }
                accept(sock)
            }
        }, "sim-accept").apply {
            isDaemon = true
            start()
        }
        return s.localPort
    }

    fun connect(host: String, port: Int) {
        while (running) {
            val sock = Socket()
            try {
                sock.connect(InetSocketAddress(host, port), 5000)
                serve(sock).join()
            } catch (e: Exception) {
                opts.log("sim connect $host:$port failed: ${e.message}")
            }
            Thread.sleep(1000)
        }
    }

    private fun accept(sock: Socket) {
        val now = clock()
        synchronized(connects) {
            while (connects.isNotEmpty() && now - connects.first() > Proto.refuseWindowMs) connects.removeFirst()
            if (connects.size >= Proto.refuseCount) {
                opts.log("sim refused a connection past the rate")
                sock.close()
                return
            }
            connects.addLast(now)
        }
        current?.let { if (it.closed == null) it.bye(Enums.ByeReason.replaced) }
        serve(sock)
    }

    private fun serve(sock: Socket): Thread {
        if (opts.faults.restart) device.restart()
        sock.tcpNoDelay = true
        val c = Conn(++ids, sock.getInputStream(), sock.getOutputStream(), { sock.close() }, device, opts, clock)
        current = c
        return Thread({ c.run() }, "sim-conn-$ids").apply {
            isDaemon = true
            start()
        }
    }

    fun insert(card: String) {
        device.card(Enums.Card.out)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
        device.insert(card)
        device.card(Enums.Card.ready)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun block(cmd: Int, name: String): ArtBlock {
        val (n, mbid, crc) = device.drawn(name) ?: error("$name not stored")
        return ArtBlock(cmd, n, mbid?.takeIf { it.isNotEmpty() }, crc)
    }

    fun askBlock(cmd: Int, name: String): String = askBlock(block(cmd, name))

    fun askBlock(q: ArtBlock): String {
        val c = current?.takeIf { it.closed == null && it.asks } ?: error("no connection with art block")
        val done = CompletableFuture<String>()
        check(c.ask(Msg.ART_BLOCK, q.encode(), Proto.requestTimeoutMs.toLong()) { done.complete(it) }) { "an ask is pending" }
        return done.get()
    }

    fun askPick(q: ArtPick): String {
        val c = current?.takeIf { it.closed == null && it.picks } ?: error("no connection with art pick")
        val done = CompletableFuture<String>()
        check(c.ask(Msg.ART_PICK, q.encode(), Proto.requestTimeoutMs.toLong()) { done.complete(it) }) { "an ask is pending" }
        return done.get()
    }

    private fun svcConn() = current?.takeIf { it.closed == null && it.svc } ?: error("no connection with svc login")

    fun svcLogin(l: SvcLogin) = svcConn().push(Msg.SVC_LOGIN, l.encode())

    fun svcEnd(e: SvcLoginEnd) = svcConn().svcEnd(e)

    fun svcState(a: SvcAcct) = device.svcSet(current?.takeIf { it.closed == null }, a)

    fun svcBoot() = device.svcBoot()

    fun askPkce(q: SvcPkce): String {
        val done = CompletableFuture<String>()
        check(svcConn().pkce(q) { done.complete(it) }) { "an ask is pending" }
        return done.get()
    }

    fun source(v: Int) {
        device.source(v)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun output(v: Int) {
        device.output(v)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun rescan(lib: Library) {
        device.rescan(lib)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun change() = device.change()

    fun dropSome() {
        device.dropSome()
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun dropSome(folder: String) {
        device.dropSome(folder)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun card(value: Int) {
        device.card(value)
        current?.takeIf { it.closed == null }?.let { it.push(Msg.STATE, device.state(out = it)) }
    }

    fun stop() {
        running = false
        server?.close()
        current?.close("stopped")
    }
}
