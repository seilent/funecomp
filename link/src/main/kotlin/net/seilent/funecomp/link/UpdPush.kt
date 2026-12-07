package net.seilent.funecomp.link

import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PkgAbort
import net.seilent.funecomp.proto.PkgBeginReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.UpdAbort
import net.seilent.funecomp.proto.UpdBeginReply
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference

class UpdPush(
    private val session: Session,
    private val kind: Kind,
    private val open: (Long) -> InputStream,
    private val gate: () -> Boolean = { true },
    private val stopped: () -> Boolean = { false },
    private val ending: () -> Unit = {},
    private val progress: (Long) -> Unit = {},
) {
    sealed class Kind(val size: Long, val begin: Int, val data: Int, val end: Int, val chunk: Int) {
        abstract val beginBody: ByteArray
        abstract val endBody: ByteArray

        abstract fun dataBody(offset: Long, data: ByteArray): ByteArray

        abstract fun offset(reply: Node): Long

        abstract fun listen(session: Session, abort: ((Int, Long) -> Unit)?)

        class Image(board: String, size: Long, md5: String, sig: ByteArray?) : Kind(size, Msg.UPD_BEGIN, Msg.UPD_DATA, Msg.UPD_END, Proto.updChunk) {
            override val beginBody = Req.updBegin(board, size, md5, sig)
            override val endBody = Req.updEnd(md5)

            override fun dataBody(offset: Long, data: ByteArray) = Req.updData(offset, data)

            override fun offset(reply: Node) = UpdBeginReply.from(reply).offset

            override fun listen(session: Session, abort: ((Int, Long) -> Unit)?) {
                session.updAbortListener = abort?.let { f -> { a: UpdAbort -> f(a.code, a.offset) } }
            }
        }

        class Package(board: String, size: Long, sha: ByteArray, sig: ByteArray, go: Boolean) : Kind(size, Msg.PKG_BEGIN, Msg.PKG_DATA, Msg.PKG_END, Proto.pkgChunk) {
            override val beginBody = Req.pkgBegin(board, size, sha, sig, go)
            override val endBody = Req.pkgEnd(sha, go)

            override fun dataBody(offset: Long, data: ByteArray) = Req.pkgData(offset, data)

            override fun offset(reply: Node) = PkgBeginReply.from(reply).offset

            override fun listen(session: Session, abort: ((Int, Long) -> Unit)?) {
                session.pkgAbortListener = abort?.let { f -> { a: PkgAbort -> f(a.code, a.offset) } }
            }
        }
    }

    sealed class Outcome {
        class Done(val from: Long, val chunks: Int) : Outcome()
        class Aborted(val code: Int, val offset: Long, val chunks: Int) : Outcome()
        class Failed(val error: ErrorReply?) : Outcome()
        class Paused(val at: Long) : Outcome()
    }

    private val ends = Any()
    private var ended = false

    fun run(): Outcome {
        session.checkNotOwn("UpdPush.run")
        val abort = AtomicReference<Pair<Int, Long>?>()
        fun aborted(chunks: Int) = abort.get()?.let { (code, offset) -> Outcome.Aborted(code, offset, chunks) }
        val size = kind.size
        kind.listen(session) { code, offset -> abort.set(code to offset) }
        session.pushBegin()
        try {
            if (stopped()) return Outcome.Paused(0)
            val begin = when (val r = session.call(kind.begin, kind.beginBody)) {
                is Session.Result.Ok -> r
                is Session.Result.Failed -> return Outcome.Failed(r.error)
                Session.Result.Unsupported -> return Outcome.Failed(null)
                else -> return Outcome.Paused(0)
            }
            val from = kind.offset(begin.body).coerceIn(0, size)
            var off = from
            var chunks = 0
            progress(off)
            if (off < size) open(off).use { input ->
                val buf = ByteArray(kind.chunk)
                while (off < size) {
                    aborted(chunks)?.let { return it }
                    if (!gate()) return Outcome.Paused(off)
                    val want = minOf(buf.size.toLong(), size - off).toInt()
                    var n = 0
                    while (n < want) {
                        val r = input.read(buf, n, want - n)
                        if (r < 0) return Outcome.Failed(null)
                        n += r
                    }
                    val at = off + n
                    if (!session.push(kind.data, kind.dataBody(off, buf.copyOf(n))) { synchronized(ends) { if (!ended) progress(at) } }) return Outcome.Paused(off)
                    off += n
                    chunks++
                }
            }
            aborted(chunks)?.let { return it }
            if (stopped()) return Outcome.Paused(off)
            ending()
            return when (val end = session.call(kind.end, kind.endBody, END_TIMEOUT_MS)) {
                is Session.Result.Ok -> Outcome.Done(from, chunks)
                is Session.Result.Failed -> aborted(chunks) ?: Outcome.Failed(end.error)
                else -> Outcome.Paused(off)
            }
        } finally {
            synchronized(ends) { ended = true }
            session.pushEnd()
            kind.listen(session, null)
        }
    }

    companion object {
        const val END_TIMEOUT_MS = 60_000L
    }
}
