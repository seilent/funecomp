package net.seilent.funecomp

import net.seilent.funecomp.push.syncedWrite
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funekit.core.Lrc
import net.seilent.funekit.core.Tsv
import java.io.File
import java.io.IOException

class PhonePicks(
    private val file: File,
    private val dirSync: (File) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    private var rows: LinkedHashMap<PhoneKey, String>? = null
    private val writes = Any()

    @Synchronized
    fun get(key: PhoneKey): String? = loaded()[key]

    fun put(key: PhoneKey, text: String) {
        synchronized(writes) {
            val copy = synchronized(this) {
                val r = loaded()
                add(r, key, text)
                LinkedHashMap(r)
            }
            save(copy)
        }
    }

    private fun loaded(): LinkedHashMap<PhoneKey, String> = rows ?: load().also { rows = it }

    private fun add(r: LinkedHashMap<PhoneKey, String>, key: PhoneKey, text: String) {
        r.remove(key)
        r[key] = text
        while (r.size > PhoneLyrics.OFFSETS) r.remove(r.keys.first())
    }

    private fun load(): LinkedHashMap<PhoneKey, String> {
        val r = LinkedHashMap<PhoneKey, String>()
        if (!file.isFile) return r
        val read = try {
            file.readLines()
        } catch (e: IOException) {
            val bad = File(file.path + BAD)
            log("phone picks: $e, ${if (file.renameTo(bad)) "moved to" else "not moved to"} ${bad.name}")
            return r
        }
        for (line in read) {
            val p = line.split('\t').map(Tsv::unescape)
            if (p.size != FIELDS || p[0].isEmpty() || p[1].isEmpty()) continue
            if (Lrc.parse(p[2].toByteArray(Charsets.UTF_8)).have != Lrc.Have.Synced) continue
            add(r, PhoneKey(p[0], p[1]), p[2])
        }
        return r
    }

    private fun save(r: Map<PhoneKey, String>) {
        val dir = file.absoluteFile.parentFile
        try {
            dir.mkdirs()
            syncedWrite(file, r.entries.joinToString("") { (k, text) -> listOf(k.title, k.artist, text).joinToString("\t", postfix = "\n") { Tsv.escape(it) } }, dir, dirSync)
        } catch (e: IOException) {
            File(file.path + ".tmp").delete()
            log("phone picks: $e")
        }
    }

    companion object {
        private const val FIELDS = 3
        private const val BAD = ".bad"
    }
}
