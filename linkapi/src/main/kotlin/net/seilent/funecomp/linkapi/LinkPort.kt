package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.StateFlow
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import java.io.File

interface LinkPort {
    val store: String?
    val up: StateFlow<Long>
    val clock: () -> Long
    val albumArtists: Boolean

    fun request(type: Int, payload: ByteArray, done: (Session.Result) -> Unit)
    suspend fun bound(allowed: suspend (ByteArray) -> Boolean): String?
    fun listen(l: Listener)
    fun after(ms: Long, block: () -> Unit)
    fun ids(): File?
    fun cover(track: Long, px: Int, named: Long?, artId: Long = 0L, done: (Cover) -> Unit): () -> Unit

    sealed interface Cover {
        class Bytes(val jpeg: ByteArray) : Cover
        data object None : Cover
        data object Again : Cover
    }

    interface Listener {
        fun onHello(serial: Long, hello: HelloReply)
        fun onPush(serial: Long, type: Int, body: Node)
        fun onClosed(serial: Long)
        fun onStop() {}
        fun onArt() {}
    }
}
