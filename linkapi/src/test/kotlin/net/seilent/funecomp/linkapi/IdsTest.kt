package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class IdsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val writes = ArrayList<() -> Unit>()

    private fun ids(cap: Int = Ids.CAP) = Ids(tmp.root, { _, block -> writes += block }, cap)

    @Test
    fun eachKindHashesItsKeyApartAndTheFolderRootIsZero() {
        val kinds = listOf(Kind.Artist, Kind.Genre, Kind.Playlist, Kind.Folder)
        val same = kinds.map { Ids.id(it, "Night") }
        assertEquals(kinds.size, same.distinct().size)
        assertEquals(Ids.fnv("a:Night"), Ids.id(Kind.Artist, "Night"))
        assertEquals(0L, Ids.id(Kind.Folder, ""))
        val t = ids()
        t.use("dap")
        for ((k, id) in kinds.zip(same)) assertEquals(id, t.of(k, "Night"))
        for ((k, id) in kinds.zip(same)) assertEquals("Night", t.key(k, id))
        assertEquals("", t.key(Kind.Folder, 0))
        assertEquals("18446744073709551615", t.key(Kind.Album, -1))
        assertEquals("12", t.key(Kind.Song, 12))
        assertNull(t.key(Kind.Artist, Ids.id(Kind.Genre, "Night") + 1))
    }

    @Test
    fun aMissAnswersAnEmptyPageWithNoSend() = runTest {
        val r = Rig()
        r.port.hello()
        val view = r.library.view()
        val p = async { view.page(Listing.ArtistAlbums(Ids.id(Kind.Artist, "Nobody")), 0, 10) }
        runCurrent()
        assertEquals(0, p.await().total)
        assertTrue(p.await().rows.isEmpty())
        assertEquals(view.generation, p.await().generation)
        assertTrue(r.port.open(Msg.LIB_GET).isEmpty())
    }

    @Test
    fun writesAreBatchedAndReplaceTheFileAtOnce() {
        val t = ids()
        t.use("dap")
        t.of(Kind.Artist, "tab\there")
        t.of(Kind.Folder, "a/b\nc")
        assertEquals(1, writes.size)
        writes.removeAt(0)()
        assertTrue(tmp.root.listFiles()!!.none { it.name.endsWith(".tmp") })
        val file = tmp.root.listFiles()!!.single()
        assertEquals("${Ids.crc("dap")}.tsv", file.name)
        assertEquals(2, file.readLines().size)
        val back = ids()
        back.use("dap")
        assertEquals("tab\there", back.key(Kind.Artist, Ids.id(Kind.Artist, "tab\there")))
        assertEquals("a/b\nc", back.key(Kind.Folder, Ids.id(Kind.Folder, "a/b\nc")))
        t.of(Kind.Artist, "tab\there")
        assertTrue(writes.isEmpty())
    }

    @Test
    fun eachStoreKeepsItsOwnTable() {
        val t = ids()
        t.use("one")
        val a = t.of(Kind.Artist, "A")
        t.use("two")
        assertNull(t.key(Kind.Artist, a))
        t.use("one")
        assertEquals("A", t.key(Kind.Artist, a))
        writes.forEach { it() }
        assertEquals(1, tmp.root.listFiles()!!.size)
    }

    @Test
    fun theCapDropsTheLeastRecentlyUsed() {
        val t = ids(cap = 3)
        t.use("dap")
        val (a, b, c) = listOf("a", "b", "c").map { t.of(Kind.Artist, it) }
        assertEquals("a", t.key(Kind.Artist, a))
        val d = t.of(Kind.Artist, "d")
        assertEquals(3, t.size)
        assertNull(t.key(Kind.Artist, b))
        assertEquals("a", t.key(Kind.Artist, a))
        assertEquals("c", t.key(Kind.Artist, c))
        assertEquals("d", t.key(Kind.Artist, d))
        assertNotEquals(a, d)
        assertFalse(t.size > 3)
    }
}
