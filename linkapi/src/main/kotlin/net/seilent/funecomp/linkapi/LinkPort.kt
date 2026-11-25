package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.StateFlow
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import java.io.File

interface LinkPort {
    val store: String?
    val bindToken: ByteArray?
    val up: StateFlow<Long>
    val clock: () -> Long

    fun request(type: Int, payload: ByteArray, done: (Session.Result) -> Unit)
    fun listen(l: Listener)
    fun after(ms: Long, block: () -> Unit)
    fun ids(): File?
    fun cover(track: Long, px: Int, done: (ByteArray?) -> Unit): () -> Unit

    interface Listener {
        fun onHello(serial: Long, hello: HelloReply)
        fun onPush(serial: Long, type: Int, body: Node)
        fun onClosed(serial: Long)
        fun onStop() {}
    }
}
