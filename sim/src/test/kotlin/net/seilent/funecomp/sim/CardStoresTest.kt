package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.ImgListReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.core.ArtKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.zip.CRC32
import javax.imageio.ImageIO

class CardStoresTest {
    private class Sink : Out {
        override fun push(type: Int, payload: ByteArray) {}
    }

    private var t = 1000L
    private val lib = Library.synthetic()
    private val app = Groups.all or Groups.mask("imgSource")

    private fun options(vararg faults: String) = Options(Board.of("v1"), Faults(listOf("img-source") + faults))

    private fun device(vararg faults: String) = Device(options(*faults), lib) { t }

    private fun link(d: Device, phone: String = "phone") = Sink().also { d.linked(it, app, phone) }

    private fun ok(a: Answer) = (a as? Answer.Ok ?: throw AssertionError("failed: ${(a as Answer.Fail).code} ${a.text}")).payload

    private fun req(d: Device, out: Out, type: Int, payload: ByteArray) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun list(d: Device, out: Out) = ImgListReply.from(Node.decode("IMG_LIST.reply", ok(req(d, out, Msg.IMG_LIST, Req.imgList(0, 100)))))

    private fun crc(b: ByteArray) = CRC32().apply { update(b) }.value

    private fun jpeg(rgb: Int): ByteArray {
        val img = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until H) for (x in 0 until W) img.setRGB(x, y, rgb)
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    private fun store(d: Device, out: Out, name: String, img: ByteArray) {
        ok(req(d, out, Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, name, null, img.size.toLong(), crc(img), W, H)))
        var off = 0
        while (off < img.size) {
            val n = minOf(CHUNK, img.size - off)
            d.imgData(Node.decode("IMG_DATA", Req.imgData(off.toLong(), img.copyOfRange(off, off + n))), out)
            off += n
        }
        ok(req(d, out, Msg.IMG_END, Req.imgEnd(crc(img))))
    }

    private fun artists() = lib.rows(Enums.View.artists, "").orEmpty().mapNotNull { it.name }

    @Test
    fun cardArtListsEveryPhotoWithNoOriginNoMbidAndItsCrcAtOnce() {
        val n = artists().size + 3
        val d = device("card-art=$n@tool")
        val out = link(d)
        val l = list(d, out)
        assertEquals(n, l.entries.size)
        assertTrue(l.entries.all { it.origins.isEmpty() && it.mbid == null && it.srcCrc == null })
        assertTrue("the store is over the cap", l.bytes!! > Options.IMG_CAP)
        assertTrue(d.stored.values.all { it.meta == Device.Meta(false, "tool", null) && it.bytes.size < it.size })
        assertEquals(d.stored.values.map { crc(it.bytes) }.toSet(), l.entries.map { it.crc }.toSet())
        assertEquals(n, l.entries.mapNotNull { it.crc }.toSet().size)
    }

    @Test
    fun aCardPhotoWhoseSidecarHasAnotherSizeListsCrcZero() {
        val d = device("card-art=3@tool:mismatch")
        val out = link(d)
        assertEquals(listOf(0L, 0L, 0L), list(d, out).entries.map { it.crc })
        d.state(out = out)
        assertEquals(listOf(0L, 0L, 0L), list(d, out).entries.map { it.crc })
    }

    @Test
    fun aCardSourceWithNoPhotoIsHeldWithNoCrcUntilShown() {
        val d = device("card-art=${artists().size}@tool:source")
        val out = link(d)
        val held = { l: ImgListReply -> l.entries.all { it.crc == null && it.full == false && it.srcCrc == d.sources.getValue(ArtKey.fold(it.name)).crc } }
        val before = list(d, out)
        assertEquals(artists().size, before.entries.size)
        assertTrue(d.stored.isEmpty())
        assertTrue(held(before))
        d.state(out = out)
        assertTrue("a play shows no held source", held(list(d, out)))
        val playing = checkNotNull(lib.byId[lib.tracks.first().id]).artist
        val src = d.sources.getValue(ArtKey.fold(playing))
        ok(req(d, out, Msg.IMG_BEGIN, Req.imgBegin(Enums.ImgKind.artist, playing, null, src.bytes.size.toLong(), src.crc, src.w, src.h, full = true)))
        val shown = list(d, out).entries.filter { it.crc != null }
        assertEquals(listOf(playing), shown.map { it.name })
        assertEquals(listOf(true to null), shown.map { it.full to it.srcCrc })
        assertEquals(src.crc, shown.single().crc)
    }

    @Test
    fun twoNamesOneNfkcFormApartAreTwoPhotos() {
        val n = artists().size + 2
        val d = device("card-art=$n")
        val names = list(d, link(d)).entries.map { it.name }.filter { it !in artists() }
        assertEquals(2, names.size)
        assertEquals(1, names.map { Normalizer.normalize(it, Normalizer.Form.NFKC) }.toSet().size)
        assertEquals(2, names.map { ArtKey.fold(it) }.toSet().size)
        assertNull(d.stored.values.first { it.name == names[0] }.meta.source)
    }

    @Test
    fun anInsertedCardListsItsOwnStoreAndADeleteThereLeavesTheFirstCards() {
        val d = device("card-art=3@tool")
        val out = link(d)
        val first = list(d, out).entries.map { it.name }
        d.insert("b")
        assertTrue(list(d, out).entries.isEmpty())
        store(d, out, "Mili", jpeg(0x806040))
        ok(req(d, out, Msg.IMG_DEL, Req.imgDel(first[0])))
        assertEquals(listOf("Mili"), list(d, out).entries.map { it.name })
        d.insert(FIRST_CARD)
        assertEquals(first, list(d, out).entries.map { it.name })
        d.insert("b")
        assertEquals(listOf("Mili"), list(d, out).entries.map { it.name })
    }

    @Test
    fun aCardWriteListsItsPhotoWithItsMbidAndCrcOnTheInsertedCardOnly() {
        val d = device()
        val out = link(d)
        val img = jpeg(0x20a040)
        d.cardWrite("Card Photo", img, MBID)
        val e = list(d, out).entries.single()
        assertEquals(listOf("Card Photo", MBID), listOf(e.name, e.mbid))
        assertEquals(crc(img), e.crc)
        d.insert("b")
        assertTrue(list(d, out).entries.isEmpty())
        d.insert(FIRST_CARD)
        assertEquals(listOf("Card Photo"), list(d, out).entries.map { it.name })
    }

    @Test
    fun theUnitsBlockAskOnACardWrittenPhotoCarriesItsNameNoMbidAndTheStoredCrc() {
        val s = Sim(options("card-art=${artists().size}@tool"), lib)
        val name = artists().first()
        val q = s.block(Enums.BlockCmd.blockImage, name)
        assertEquals(name, q.name)
        assertNull(q.mbid)
        assertEquals(s.device.stored.getValue(ArtKey.fold(name)).crc, q.crc)
    }

    @Test
    fun aSecondPhoneDeletesAPhotoTheFirstPushed() {
        val d = device()
        val first = link(d, "phone-a")
        val second = link(d, "phone-b")
        store(d, first, "Mili", jpeg(0x406080))
        assertTrue("mili" in d.stored)
        ok(req(d, second, Msg.IMG_DEL, Req.imgDel("Mili")))
        assertFalse("mili" in d.stored)
        assertTrue(list(d, first).entries.isEmpty())
    }

    companion object {
        private const val CHUNK = 16368
        private const val MBID = "0b3a2c4d-1e2f-4a5b-8c6d-7e8f9a0b1c2d"
        private const val W = 240
        private const val H = 320
    }
}
