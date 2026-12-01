package net.seilent.funecomp.push

import net.seilent.funekit.artist.Names
import net.seilent.funekit.core.ArtKey
import net.seilent.funekit.core.Tsv
import java.io.File
import java.io.IOException

class CardChoices(
    private val file: File,
    private val dirSync: (File) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    class Choice(val name: String, val mbid: String?, val at: Long)

    private val choices = ArrayList<Choice>()

    init {
        load()
    }

    @Synchronized
    fun add(name: String, mbid: String?, at: Long) {
        val n = name.trim()
        val m = Names.mbid(mbid)
        choices.removeAll { matches(it, n, m) && (it.mbid == null || m == null || it.mbid == m) }
        choices += Choice(n, m, at)
        save()
    }

    @Synchronized
    fun chosen(name: String, mbid: String?): Boolean = choices.any { matches(it, name, Names.mbid(mbid)) }

    @Synchronized
    fun drop(name: String, mbid: String?) {
        val m = Names.mbid(mbid)
        if (choices.removeAll { matches(it, name, m) }) save()
    }

    @Synchronized
    fun list(): List<Choice> = choices.toList()

    private fun matches(c: Choice, name: String, mbid: String?): Boolean =
        (mbid != null && c.mbid == mbid) || Names.fold(c.name) == Names.fold(name) || ArtKey.fold(c.name) == ArtKey.fold(name)

    private fun load() {
        if (!file.isFile) return
        val read = try {
            file.readLines()
        } catch (e: IOException) {
            log("art card choices: $e")
            return
        }
        read.forEachIndexed { i, line ->
            if (line.isEmpty()) return@forEachIndexed
            val p = line.split('\t').map { Tsv.unescape(it) }
            val at = p.getOrNull(2)?.toLongOrNull()
            if (p.size != FIELDS || at == null || p[0].isBlank()) log("art card choices: line ${i + 1} skipped") else choices += Choice(p[0], Names.mbid(p[1]), at)
        }
    }

    private fun save() {
        val dir = file.absoluteFile.parentFile
        try {
            dir.mkdirs()
            syncedWrite(file, choices.joinToString("") { c -> listOf(c.name, c.mbid ?: "", c.at.toString()).joinToString("\t", postfix = "\n") { Tsv.escape(it) } }, dir, dirSync)
        } catch (e: IOException) {
            File(file.path + ".tmp").delete()
            log("art card choices: $e")
        }
    }

    companion object {
        private const val FIELDS = 3
    }
}
