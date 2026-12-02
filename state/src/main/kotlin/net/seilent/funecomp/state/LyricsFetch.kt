package net.seilent.funecomp.state

import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.gen.Err

object LyricsFetch {
    data class Copy(val crc: Long, val kind: Int, val lines: List<LyrLine>)

    sealed interface Show {
        data object Off : Show
        data class Phone(val key: PhoneKey, val follow: Boolean?, val copy: Copy?) : Show
    }

    const val LYRFLAGS_MINOR = 15
    val CARD_CODES = setOf(Err.busy, Err.staleRev, Err.noLibrary, Err.notFound, Err.noCard)

    fun lyrflags(d: DeviceState) = (d.hello?.minor ?: -1) >= LYRFLAGS_MINOR
}
