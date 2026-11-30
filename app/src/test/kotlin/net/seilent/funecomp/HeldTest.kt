package net.seilent.funecomp

import net.seilent.funecomp.ui.Held
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HeldTest {
    private fun rows(e: List<Held.Entry>) = e.map { listOf(it.name, it.token, it.value, it.row, it.branch) }

    @Test
    fun theHeldValuesKeepTheirBranchValues() {
        assertEquals(
            listOf(
                listOf("motion_trackHide", "motion_trackHide", 500f, "T9", "zt9"),
                listOf("motion_trackShow", "motion_trackShow", 400f, "T9", "zt9"),
            ),
            rows(Held.Track.entries),
        )
        assertEquals(listOf(listOf("homeSubtitleTailDrop", "homeSubtitleTailDrop", 11.3f, "Home", "kit")), rows(Held.Home.entries))
        assertEquals(3, Held.entries.size)
        assertEquals(setOf("Entry", "Track", "Home"), Held::class.java.declaredClasses.map { it.simpleName }.toSet())
        assertEquals(Held.entries.size, Held.entries.map { "${it.branch} ${it.name}" }.toSet().size)
    }

    @Test
    fun noSourceButHeldReadsAHeldNameFromTheTokens() {
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }.firstOrNull { File(it, "settings.gradle.kts").isFile }
        assertNotNull("no settings.gradle.kts above ${System.getProperty("user.dir")}", root)
        val names = Held.entries.joinToString("|") { it.token }
        val owner = "(?:Tok|(?:ui\\.)?board|TokBoard\\.(?:v1|r1|a105))"
        val reads = listOf(
            Regex("(?<![A-Za-z_.])$owner(?:\\.|::)($names)\\b"),
            Regex("^import net\\.seilent\\.funekit\\.gen\\.(?:Tok|TokBoard)\\.(?:\\w+\\.)?(?:\\*|($names)\\b)"),
            Regex("\\bwith\\($owner\\)|(?<![A-Za-z_.])$owner\\.(?:run|apply)\\s*\\{"),
        )
        val alias = Regex("\\b(?:val|var)\\s+(\\w+)\\s*(?::[^=]*)?=\\s*$owner(?![A-Za-z_.(])")
        val sources = listOf("app/src/main", "app/src/test").flatMap { File(root, it).walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.toList() }
        assertTrue("no sources under $root", sources.any { it.name == "Held.kt" } && sources.any { it.name == "HeldTest.kt" })
        val hits = sources.filter { it.name != "Held.kt" }.flatMap { f ->
            val text = f.readText()
            val aliases = alias.findAll(text).map { it.groupValues[1] }.toList()
            val viaAlias = if (aliases.isEmpty()) null else Regex("(?<![A-Za-z_.])(?:${aliases.joinToString("|")})(?:\\.|::)($names)\\b")
            text.lines().mapIndexedNotNull { i, l -> if (reads.any { it.containsMatchIn(l) } || viaAlias?.containsMatchIn(l) == true) "${f.relativeTo(root!!)}:${i + 1}" else null }
        }
        assertEquals(emptyList<String>(), hits)
    }
}
