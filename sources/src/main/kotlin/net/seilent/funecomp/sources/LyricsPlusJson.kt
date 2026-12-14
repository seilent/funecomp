package net.seilent.funecomp.sources

import net.seilent.funekit.artist.J
import net.seilent.funekit.core.Lrc

internal object LyricsPlusJson {
    fun lines(j: J): List<Lrc.Line> {
        val word = when (j["type"].str) {
            "Word" -> true
            "Line" -> false
            else -> throw Miss("type")
        }
        val out = j["lyrics"].list.map { l ->
            val time = l["time"].long ?: throw Miss("line time")
            val end = l["duration"].long?.let { time + it }
            val main = SylText()
            val bg = SylText()
            if (word) {
                for (s in l["syllabus"].list) {
                    val at = s["time"].long ?: throw Miss("syllable time")
                    (if (s["isBackground"].bool == true) bg else main).add(s["text"].str ?: "", at, s["duration"].long?.let { at + it } ?: -1)
                }
            } else {
                main.add(l["text"].str ?: "", null, -1)
            }
            SylText.line(time, end, main, listOf(Lrc.RoleKind.Background to bg))
        }
        if (out.isEmpty()) throw Miss("no lines")
        return out
    }
}
