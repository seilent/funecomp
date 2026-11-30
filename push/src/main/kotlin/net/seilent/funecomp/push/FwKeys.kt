package net.seilent.funecomp.push

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

class FwKeys(hex: List<String>) {
    private val points = hex.map { unhex(it) }.associateBy { id(it) }

    fun point(id: String): ByteArray? = points[id]

    companion object {
        private val N = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
        private val SPKI = unhex("3059301306072a8648ce3d020106082a8648ce3d030107034200")
        private const val SIG = 64
        const val FW_TAG = "funeos-fw-v1"
        const val PLAYER_TAG = "funeos-player-v1"
        const val FEED_TAG = "funeos-feed-v1"

        val POINTS = listOf(
            "04681fcb7888eb9fb349d253089b75ed7e29bc0673f1c615f71cb890839505e09bb70ba9f16f447f6c70ef51d2a665b9b49dd549443603e11df9a771bb5775565a",
            "04ecec30fa6fefbf85f8050fa08bbe878e4744ea43bab784c2416de442f1057c247e2c0c0c8f5e40e30f936845bbc1e3afb9bfe39dd165400d4869d5fe5ddf15f2",
        )

        val FEED_POINTS = listOf(
            "04000e99fa698cfa12246c930205e163d1dbc20f79852cb7432116394897ba4db9840442a4e43a1ea716884c15a69777a6421c8de69f3ff84ec1bf2e977b291aef",
        )

        val RELEASE = FwKeys(POINTS)

        val FEED = FwKeys(FEED_POINTS)

        private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

        fun id(point: ByteArray): String = Firmware.sha256(point).take(16)

        private fun int(b: ByteArray): ByteArray {
            val v = b.copyOfRange(b.indexOfFirst { it != 0.toByte() }, b.size)
            val t = if (v[0] < 0) byteArrayOf(0) + v else v
            return byteArrayOf(0x02, t.size.toByte()) + t
        }

        fun der(raw: ByteArray): ByteArray? {
            if (raw.size != SIG) return null
            val r = raw.copyOfRange(0, SIG / 2)
            val s = raw.copyOfRange(SIG / 2, SIG)
            for (x in listOf(r, s)) {
                val v = BigInteger(1, x)
                if (v.signum() == 0 || v >= N) return null
            }
            val body = int(r) + int(s)
            return byteArrayOf(0x30, body.size.toByte()) + body
        }

        fun verify(point: ByteArray, statement: ByteArray, tag: String): Boolean {
            if (statement.size < SIG) return false
            return verify(point, statement.copyOfRange(0, statement.size - SIG), statement.copyOfRange(statement.size - SIG, statement.size), tag)
        }

        fun verify(point: ByteArray, body: ByteArray, rs: ByteArray, tag: String): Boolean {
            val sig = der(rs) ?: return false
            return try {
                val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(SPKI + point))
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(key)
                    update(tag.toByteArray(Charsets.ISO_8859_1))
                    update(0.toByte())
                    update(body)
                    verify(sig)
                }
            } catch (e: GeneralSecurityException) {
                false
            }
        }
    }
}
