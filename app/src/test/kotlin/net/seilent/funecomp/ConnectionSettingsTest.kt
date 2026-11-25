package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.awt.image.BufferedImage
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class ConnectionSettingsTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(board: String = "v1", role: Int = Enums.BtRole.receiver, minor: Int = Proto.minor, page: Page = Page.Connection, off: Boolean = false): SimControl {
        shell = Shell(Nav(listOf(Page.Home, page)))
        val c = SimControl(board, minor = minor, btRole = role)
        if (off) c.set("accentOff", "on")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1"), c, shell) }
        }
        settle(1000)
        return c
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        var left = ms
        while (left > 0) {
            val step = minOf(16L, left)
            val target = SystemClock.elapsedRealtime() + step
            rule.mainClock.advanceTimeBy(step)
            val now = SystemClock.elapsedRealtime()
            if (now < target) ShadowSystemClock.advanceBy(Duration.ofMillis(target - now))
            left -= step
        }
        rule.waitForIdle()
    }

    private fun finger(tag: String, unmerged: Boolean = false) {
        rule.onNodeWithTag(tag, useUnmergedTree = unmerged).performTouchInput {
            down(center)
            up()
        }
        settle(600)
    }

    private fun toSettings() = finger("pivot.settings", unmerged = true)

    private fun toDap() {
        rule.onNodeWithTag("hub.connection").performTouchInput { swipeRight() }
        settle(600)
    }

    private fun unitKeys() = listOf("btAudio", "btCodec", "btCodecHeadphones").filter { rule.onAllNodesWithTag("conn.unit.$it").fetchSemanticsNodes().isNotEmpty() }

    private fun pivots() = listOf("dap", "settings").filter { rule.onAllNodesWithTag("pivot.$it", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    private fun pick(word: String) {
        val i = rule.runOnIdle { shell.sheet.items.indexOf(word) }
        assertTrue(word, i >= 0)
        finger("sheet.item.$i")
    }

    private fun scrim() {
        rule.onNodeWithTag("sheet").performTouchInput {
            down(Offset(centerX, 1f))
            up()
        }
        settle(600)
    }

    private fun writes(c: SimControl) = c.sent.filter { it == "SET" || it == "DRAFT" }

    private fun ink(tag: String): BufferedImage = rule.onNodeWithTag(tag).pixels().also { System.gc() }

    private fun argb(img: BufferedImage) = (0 until img.height).flatMap { y -> (0 until img.width).map { x -> img.getRGB(x, y) } }

    private fun tinted(img: BufferedImage) = argb(img).any { p -> maxOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF) - minOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF) > 30 }

    private fun lit(img: BufferedImage) = argb(img).any { p -> minOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF) > 128 }

    private fun codecSheet(off: Boolean): Pair<BufferedImage, BufferedImage> {
        start(off = off)
        toSettings()
        finger("conn.unit.btCodec")
        assertEquals(0, rule.runOnIdle { shell.sheet.markItem })
        return ink("sheet.item.0") to ink("sheet.item.1")
    }

    private fun sheetUp() = rule.runOnIdle { shell.sheet.shown }

    private fun toast() = shell.toast.artist to shell.toast.title

    private fun texts(tag: String): List<String> =
        rule.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

    private fun reads(tag: String, word: String) = assertTrue(texts(tag).toString(), texts(tag).any { it.equals(word, ignoreCase = true) })

    private fun codecPick(board: String) {
        val c = start(board)
        toSettings()
        finger("conn.unit.btCodec")
        assertEquals("codec", shell.sheet.title)
        assertEquals(listOf("AUTO", "APTX", "AAC", "SBC"), shell.sheet.items)
        pick("AAC")
        assertEquals(listOf("DRAFT"), writes(c))
        assertEquals(Enums.BtRole.receiver, c.draftBodies.single().int(Tags.Draft.role))
        assertEquals("aac", c.device.settings.values["btCodec"])
        reads("conn.unit.btCodec", "AAC")
    }

    @Test
    fun theSettingsPageListsNoBluetoothPivot() {
        val c = start(page = Page.Settings)
        assertTrue(c.device.schema.rows.any { it.pivot == BT })
        assertFalse(kit.model.names.toString(), BT in kit.model.names)
    }

    @Test
    fun theConnectionPageHasTheDapAndTheUnitsSettingsPivots() {
        start()
        assertEquals(listOf("dap", "settings"), pivots())
        assertTrue(rule.onAllNodesWithTag("conn.device").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theReceiverRoleListsCodecAlone() {
        start()
        toSettings()
        assertEquals(listOf("btCodec"), unitKeys())
    }

    @Test
    fun theHeadphonesRoleListsBluetoothThenCodec() {
        start(role = Enums.BtRole.headphones)
        toSettings()
        assertEquals(listOf("btAudio", "btCodecHeadphones"), unitKeys())
        val audio = rule.onNodeWithTag("conn.unit.btAudio").fetchSemanticsNode().boundsInRoot.top
        val codec = rule.onNodeWithTag("conn.unit.btCodecHeadphones").fetchSemanticsNode().boundsInRoot.top
        assertTrue(audio < codec)
    }

    @Test
    fun aCodecPickIsADraftWithTheReceiverRoleV1() = codecPick("v1")

    @Test
    fun aCodecPickIsADraftWithTheReceiverRoleAp80() = codecPick("ap80")

    @Test
    fun theCodecSheetMarksTheLiveValue() {
        val c = start()
        toSettings()
        finger("conn.unit.btCodec")
        assertEquals(0, rule.runOnIdle { shell.sheet.markItem })
        pick("APTX")
        assertEquals("aptx", c.device.settings.values["btCodec"])
        assertFalse(sheetUp())
        finger("conn.unit.btCodec")
        assertEquals(1, rule.runOnIdle { shell.sheet.markItem })
        assertEquals(1, rule.runOnIdle { shell.sheet.focus })
        scrim()
        assertFalse(sheetUp())
        assertEquals(listOf("DRAFT"), writes(c))
    }

    @Test
    fun theMarkedItemDrawsInTheAccentWithNoPressGlowAndTheOthersInWhite() {
        val (marked, other) = codecSheet(off = false)
        assertTrue(tinted(marked))
        assertFalse(tinted(other))
        assertTrue(lit(other))
        assertTrue("a press leaves the unmarked item as it was", argb(other) != argb(held("sheet.item.1")))
        assertTrue("a press glows on the marked item", argb(marked) == argb(held("sheet.item.0")))
    }

    private fun held(tag: String): BufferedImage {
        rule.onNodeWithTag(tag).performTouchInput { down(center) }
        settle(300)
        val img = ink(tag)
        rule.onNodeWithTag(tag).performTouchInput { cancel() }
        settle(600)
        return img
    }

    @Test
    fun underAccentOffTheMarkedItemDrawsInWhiteAsTheOthers() {
        val (marked, other) = codecSheet(off = true)
        assertFalse(tinted(marked))
        assertFalse(tinted(other))
        assertTrue(lit(marked))
        assertTrue(lit(other))
    }

    @Test
    fun aHeadphonesCodecPickIsADraftWithTheHeadphonesRole() {
        val c = start(role = Enums.BtRole.headphones)
        toSettings()
        finger("conn.unit.btCodecHeadphones")
        assertEquals("codec", shell.sheet.title)
        assertEquals(listOf("AUTO", "LDAC", "APTX", "AAC", "SBC"), shell.sheet.items)
        pick("LDAC")
        assertEquals(listOf("DRAFT"), writes(c))
        assertEquals(Enums.BtRole.headphones, c.draftBodies.single().int(Tags.Draft.role))
        assertEquals("ldac", c.device.settings.values["btCodecHeadphones"])
        reads("conn.unit.btCodecHeadphones", "LDAC")
    }

    @Test
    fun bluetoothOffIsASetAndTheRowReadsOff() {
        val c = start(role = Enums.BtRole.headphones)
        toSettings()
        finger("conn.unit.btAudio")
        assertEquals("bluetooth", shell.sheet.title)
        pick("OFF")
        assertEquals(listOf("SET"), writes(c))
        assertEquals("off", c.device.settings.values["btAudio"])
        reads("conn.unit.btAudio", "OFF")
    }

    @Test
    fun aCodecPickForARoleTheDapLeftIsRefusedWithTheRowLabel() {
        val c = start()
        toSettings()
        finger("conn.unit.btCodec")
        assertEquals("codec", shell.sheet.title)
        c.sim.btRole = Enums.BtRole.headphones
        pick("AAC")
        assertEquals(listOf("DRAFT"), writes(c))
        assertEquals(listOf(Err.refused), c.failed)
        assertEquals("codec" to "refused on the dap", toast())
        assertEquals("auto", c.device.settings.values["btCodec"])
    }

    @Test
    fun aRoleChangeInTheSchemaClosesTheCodecSheet() {
        val c = start()
        toSettings()
        finger("conn.unit.btCodec")
        assertTrue(sheetUp())
        rule.runOnIdle {
            val s = c.device.schema
            val audio = Row("btAudio", "BLUETOOTH", BT, Enums.RowKind.toggle, listOf("off", "on"), words = listOf("OFF", "ON"))
            c.device = c.device.copy(schema = s.copy(rows = s.rows.filter { it.key != "btCodec" } + audio))
        }
        settle(1000)
        assertFalse(sheetUp())
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aCodecRowTurningReadOnlyClosesItsSheet() {
        val c = start()
        toSettings()
        finger("conn.unit.btCodec")
        assertTrue(sheetUp())
        rule.runOnIdle {
            val s = c.device.schema
            c.device = c.device.copy(schema = s.copy(rows = s.rows.map { if (it.key == "btCodec") it.copy(flags = it.flags + Enums.RowFlag.readOnly) else it }))
        }
        settle(1000)
        assertFalse(sheetUp())
        assertEquals(emptyList<String>(), writes(c))
    }

    @Test
    fun aMinor21UnitKeepsTheSamePivot() {
        start(minor = 21)
        assertEquals(listOf("dap", "settings"), pivots())
        toSettings()
        assertEquals(listOf("btCodec"), unitKeys())
    }

    @Test
    fun anUnlinkClosesTheCodecSheetAndLeavesOneList() {
        val c = start()
        toSettings()
        finger("conn.unit.btCodec")
        assertTrue(sheetUp())
        rule.runOnIdle { c.unlink() }
        settle(1000)
        assertFalse(sheetUp())
        assertEquals(emptyList<String>(), pivots())
        assertTrue(rule.onAllNodesWithTag("conn.device").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun anUnlinkWithSettingsShownLandsOnTheOneList() {
        val c = start()
        toSettings()
        rule.runOnIdle { c.unlink() }
        settle(1000)
        assertEquals(emptyList<String>(), pivots())
        assertEquals(emptyList<String>(), unitKeys())
        assertTrue(rule.onAllNodesWithTag("conn.device").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun aRelinkOpensOnDap() {
        val c = start()
        toSettings()
        rule.runOnIdle { c.unlink() }
        settle(1000)
        rule.runOnIdle { c.rehello() }
        settle(1000)
        assertEquals(listOf("dap", "settings"), pivots())
        assertEquals(emptyList<String>(), unitKeys())
        assertTrue(rule.onAllNodesWithTag("conn.device").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theSettingsFocusIsKeptAcrossAPivotSwitch() {
        start(role = Enums.BtRole.headphones)
        toSettings()
        finger("conn.unit.btCodecHeadphones")
        scrim()
        toDap()
        toSettings()
        assertFalse(sheetUp())
        assertEquals(1, rule.runOnIdle { shell.own.of(shell.nav.pages.pages.last()).focus })
    }

    private companion object {
        const val BT = "bluetooth"
    }
}
