package net.seilent.funecomp.sources

import net.seilent.funekit.artist.LyricSources

object LyricSet {
    class Hit(val title: String, val artist: String, val durationMs: Long?, val text: String)

    const val LRCRED = "lrcred"
    const val LYRICSPLUS = "lyricsplus"
    const val UNISON = "unison"
    val SYLLABLE = setOf(LRCRED, LYRICSPLUS, UNISON)
    val ORDER = LyricSources.ORDER + listOf(LRCRED, LYRICSPLUS, UNISON)
    const val LOOKUP = "${LrcRed.LOOKUP} ${LyricsPlus.LOOKUP} ${Unison.LOOKUP}"
    private val ISRC = Regex("^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$")

    fun label(id: String): String = if (id == LRCRED) "lrc.red" else id

    fun isrc(s: String?): String? = s?.takeIf { ISRC.matches(it) }
}
