package net.seilent.funecomp.ui

object Held {
    class Entry(val name: String, val token: String, val value: Any, val row: String, val branch: String)

    object Track {
        const val motion_trackHide = 500f
        const val motion_trackShow = 400f

        val entries = listOf(
            Entry("motion_trackHide", "motion_trackHide", motion_trackHide, "T9", "zt9"),
            Entry("motion_trackShow", "motion_trackShow", motion_trackShow, "T9", "zt9"),
        )
    }

    object Home {
        const val homeSubtitleTailDrop = 11.3f

        val entries = listOf(
            Entry("homeSubtitleTailDrop", "homeSubtitleTailDrop", homeSubtitleTailDrop, "Home", "kit"),
        )
    }

    val entries get() = Track.entries + Home.entries
}
