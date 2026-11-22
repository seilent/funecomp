package net.seilent.funecomp

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.seilent.funecomp.linkapi.LinkCore
import net.seilent.funecomp.linkapi.LinkLibrary
import net.seilent.funecomp.linkapi.LinkPlayer
import net.seilent.funecomp.linkapi.LinkPort
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import net.seilent.funekit.api.Listing
import java.util.concurrent.Executors

internal class KitPlay {
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }
    private val core = LinkCore(Remote, inbox)
    private val library = LinkLibrary(core)
    private val player = LinkPlayer(core)

    fun songs(): Throwable? = ask { player.play(Listing.Songs, library.generation.first { it != 0L }, 0, 0, false) }

    fun shuffle(): Throwable? = ask { player.play(Listing.Songs, library.generation.first { it != 0L }, -1, 0, true) }

    fun tracks(ids: List<Long>): Throwable? = ask { player.play(ids, 0, 0) }

    fun enqueue(ids: List<Long>): Throwable? = ask { player.enqueue(ids) }

    fun playNext(ids: List<Long>): Throwable? = ask { player.playNext(ids) }

    private fun ask(block: suspend () -> Unit): Throwable? = runBlocking { runCatching { withTimeout(WAIT_MS) { block() } }.exceptionOrNull() }

    fun close() {
        Remote.listen(NONE)
        Remote.listen(Links.core)
        inbox.shutdownNow()
    }

    private companion object {
        const val WAIT_MS = 10_000L
        val NONE = object : LinkPort.Listener {
            override fun onHello(serial: Long, hello: HelloReply) {}

            override fun onPush(serial: Long, type: Int, body: Node) {}

            override fun onClosed(serial: Long) {}
        }
    }
}
