package net.seilent.funecomp.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GenSimTokTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun dir(ap80: String, v1: String, r1: String): File = tmp.newFolder().also {
        File(it, "tokens.txt").writeText(ap80)
        File(it, "tokens-v1.txt").writeText(v1)
        File(it, "tokens-r1.txt").writeText(r1)
    }

    private val base = "u 1.5 px_per_u\ncanvasH 320 u\nsettings.steps 5,10 pct\n"

    @Test
    fun eachBoardTakesItsOwnValueForTheNamedTokensOnly() {
        val d = dir(base, base.replace("u 1.5", "u 1.0"), base.replace("canvasH 320", "canvasH 400").replace("5,10", "1,5,10"))
        val kt = Gen.simTokKt(d, listOf("canvasH", "settings.steps"))
        assertTrue(kt.startsWith("package net.seilent.funecomp.sim.gen\n\nobject SimTok {\n    abstract class Board {\n"))
        assertTrue(kt.contains("        abstract val canvasH: Float\n        abstract val settings_steps: String\n    }\n"))
        assertTrue(kt.contains("    object ap80 : Board() {\n        override val canvasH: Float = 320f\n        override val settings_steps: String = \"5,10\"\n    }\n"))
        assertTrue(kt.contains("    object r1 : Board() {\n        override val canvasH: Float = 400f\n        override val settings_steps: String = \"1,5,10\"\n    }\n"))
        assertTrue(kt.contains("        \"v1\" -> v1\n"))
        assertFalse(kt.contains("val u:"))
    }

    @Test
    fun aNumberOnOneBoardAndAListOnAnotherIsAString() {
        val d = dir(base, base, base.replace("settings.steps 5,10", "settings.steps 5"))
        val kt = Gen.simTokKt(d, listOf("settings.steps"))
        assertTrue(kt.contains("        override val settings_steps: String = \"5\"\n"))
        assertTrue(kt.contains("        abstract val settings_steps: String\n"))
    }

    @Test
    fun aNameNoTokenFileHoldsFails() {
        val e = assertThrows(GenException::class.java) { Gen.simTokKt(dir(base, base, base), listOf("edge")) }
        assertEquals("simtok: edge is no token in tokens.txt", e.message)
    }

    @Test
    fun aNameMissingOrMovedInTokensR1Fails() {
        val missing = dir(base, base, "u 1.5 px_per_u\nsettings.steps 5,10 pct\n")
        assertThrows(GenException::class.java) { Gen.simTokKt(missing, listOf("u")) }
        val moved = dir(base, base, "canvasH 320 u\nu 1.5 px_per_u\nsettings.steps 5,10 pct\n")
        assertThrows(GenException::class.java) { Gen.simTokKt(moved, listOf("u")) }
        val renamed = dir(base, base, base.replace("canvasH", "canvasHeight"))
        val e = assertThrows(GenException::class.java) { Gen.simTokKt(renamed, listOf("u")) }
        assertTrue(e.message!!.contains("tokens-r1.txt"))
    }
}
