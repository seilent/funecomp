package net.seilent.funecomp.link

import net.seilent.funecomp.proto.ArtGetReply
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Msg
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32

class ArtGet(private val session: Session, private val cancelled: () -> Boolean = { false }, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    sealed class Outcome {
        class Image(val crc: Long, val w: Int, val h: Int, val jpeg: ByteArray, val art: Long) : Outcome()
        class Have(val crc: Long, val w: Int, val h: Int, val art: Long) : Outcome()
        class Failed(val code: Int?) : Outcome()
        object Cancelled : Outcome()
        object Timeout : Outcome()
        object Closed : Outcome()
    }

    var sentAt: Long? = null
        private set

    fun run(track: Long, px: Int, have: Long? = null): Outcome {
        session.checkNotOwn("ArtGet.run")
        var r = call(track, px, 0, have) ?: return failed()
        repeat(RESTARTS + 1) {
            val crc = r.crc ?: return Outcome.Failed(null)
            val total = r.total?.takeIf { it in 1..MAX_BYTES } ?: return Outcome.Failed(null)
            val w = r.w ?: 0
            val h = r.h ?: 0
            val art = r.art ?: 0L
            if (r.data == null && have == crc) return Outcome.Have(crc, w, h, art)
            val out = ByteArrayOutputStream(total.toInt().coerceAtLeast(0))
            out.write(r.data ?: ByteArray(0))
            var restart: ArtGetReply? = null
            while (out.size() < total) {
                if (cancelled()) return Outcome.Cancelled
                val c = call(track, px, out.size().toLong(), crc) ?: return failed()
                if (c.crc != null && c.crc != crc) {
                    restart = c
                    break
                }
                val d = c.data ?: return Outcome.Failed(null)
                if (c.offset != out.size().toLong() || d.isEmpty()) return Outcome.Failed(null)
                out.write(d)
            }
            if (restart != null) {
                r = restart
                return@repeat
            }
            val jpeg = out.toByteArray()
            if (jpeg.size.toLong() != total || CRC32().apply { update(jpeg) }.value != crc) return Outcome.Failed(null)
            return Outcome.Image(crc, w, h, jpeg, art)
        }
        return Outcome.Failed(null)
    }

    private var failure: Outcome = Outcome.Failed(null)

    private fun failed(): Outcome = if (cancelled()) Outcome.Cancelled else failure

    private fun call(track: Long, px: Int, offset: Long, have: Long?): ArtGetReply? {
        if (cancelled()) return null
        if (sentAt == null) sentAt = clock()
        val latch = CountDownLatch(1)
        val result = AtomicReference<Session.Result>(Session.Result.Closed)
        session.request(Msg.ART_GET, Req.artGet(track, px, offset, have)) {
            result.set(it)
            latch.countDown()
        }
        latch.await()
        val r = result.get()
        if (r is Session.Result.Ok) return ArtGetReply.from(r.body)
        failure = when (r) {
            is Session.Result.Failed -> Outcome.Failed(r.error.code)
            Session.Result.Timeout -> Outcome.Timeout
            Session.Result.Closed -> Outcome.Closed
            else -> Outcome.Failed(null)
        }
        return null
    }

    companion object {
        private const val RESTARTS = 2
        const val MAX_BYTES = 4L shl 20
    }
}
