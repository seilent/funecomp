package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.Band
import net.seilent.funecomp.proto.Eq
import net.seilent.funecomp.proto.EqName
import net.seilent.funecomp.proto.Graphic
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.PageInfo
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.screens.eq.EqKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class EqStageTest {
    @get:Rule
    val rule = createComposeRule()

    private val wired = Enums.EqOutput.wired
    private val ints = Profile(-30, listOf(Band(Enums.BandType.peak, 34, 1000000, -20, 141)))
    private val card = "autoeq/oratory1990/Headphone Model 001.txt"
    private lateinit var kit: KitEq

    private fun eq(pivot: String = HEADPHONES_PIVOT, stage: EqStage = EqStage.USER) = listOf(Page.Home, Page.Settings, Page.Eq(pivot, stage))

    private fun start(pages: List<Page>, minor: Int = Proto.minor, app: Long = LINK_FEATURES, prep: (SimControl) -> Unit = {}, wrap: (SimControl) -> Control = { it }): Pair<SimControl, Shell> {
        val c = SimControl("v1", minor = minor, appFeatures = app)
        prep(c)
        val control = wrap(c)
        val shell = Shell(Nav(pages))
        kit = KitEq(rule) { shell }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), control, shell) }
        }
        settle(1000)
        c.eqSets.clear()
        c.presets.clear()
        return c to shell
    }

    private fun settle(ms: Long = 500) = kit.settle(ms)

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun item(i: Int) = tap("sheet.item.$i")

    private fun enter(text: String) {
        rule.onNodeWithTag("entry").performTextClearance()
        rule.onNodeWithTag("entry").performTextInput(text)
        rule.onNodeWithTag("entry").performImeAction()
        settle()
    }

    private fun key(kind: EqKind, slot: String = HP, band: Int = -1) = eqKey(slot, kind, band)

    private fun row(kind: EqKind, slot: String = HP) {
        kit.tap(key(kind, slot))
        settle()
    }

    private fun pick(i: Int) {
        kit.pick(i)
        settle()
    }

    private fun typeValue(kind: EqKind, slot: String = HP, band: Int = -1) {
        kit.hold(key(kind, slot, band))
        settle()
        assertEquals("premise: the hold opens the type value sheet", listOf(TYPE_VALUE), kit.menu.items)
        pick(0)
    }

    private fun has(kind: EqKind, slot: String = HP, band: Int = -1) = kit.has(key(kind, slot, band))

    private fun shows(kind: EqKind, text: String, slot: String = HP) = kit.value(key(kind, slot)).equals(text, ignoreCase = true)

    private fun tags(n: Node) = n.entries.map { it.tag }.toSet()

    private fun noStageBody(n: Node) {
        assertNull(n.str(Tags.EqPreset.slot))
        assertNull(n.long(Tags.EqPreset.target))
        assertNull(n.int(Tags.EqPreset.output))
    }

    private fun follow(c: SimControl, prep: () -> Unit = {}) {
        prep()
        c.eqHeadset("WH-1000XM4")
    }

    @Test
    fun eachStagePageOpensFromItsRowOnThePlayingPivot() {
        val (c, shell) = start(listOf(Page.Home, Page.Settings), prep = { it.eqSet(EqSlots.BLUETOOTH, key = "custom") })
        val settings = KitSettings(rule) { shell }
        settings.pivot("effects")
        settle(500)
        assertEquals("off", settings.value("eqEar"))
        settings.tap("eqEar")
        settle()
        assertEquals(Page.Eq(HEADPHONES_PIVOT, EqStage.CORRECTION), shell.nav.top)
        assertEquals("correction eq", kit.header)
        assertEquals(HEADPHONES_PIVOT, kit.pivot)
        Espresso.pressBack()
        settle(1000)
        val s = c.device.playback.state
        c.device = c.device.withState(s.copy(output = Enums.Output.btHeadset, eqSlot = EqSlots.BLUETOOTH, eqEarSlot = EqSlots.EAR_BLUETOOTH), 0)
        settle()
        settings.tap("eq")
        settle()
        assertEquals(Page.Eq(BLUETOOTH_PIVOT, EqStage.USER), shell.nav.top)
        assertEquals("eq", kit.header)
        assertEquals(BLUETOOTH_PIVOT, kit.pivot)
        assertTrue(shows(EqKind.Profile, "custom", EqSlots.BLUETOOTH))
    }

    @Test
    fun theEnableSheetSendsOnAlone() {
        val (c, _) = start(eq())
        assertTrue(shows(EqKind.On, "on"))
        row(EqKind.On)
        assertEquals(listOf("on", "off"), kit.menu.items)
        assertEquals(0, kit.menu.focus.row)
        pick(0)
        assertTrue("a pick of the current choice sends nothing", c.eqSets.isEmpty())
        row(EqKind.On)
        pick(1)
        val b = c.eqSets.single()
        assertEquals(setOf(Tags.EqSet.slot, Tags.EqSet.on, Tags.EqSet.target), tags(b))
        assertEquals(EqSlots.HEADPHONES, b.str(Tags.EqSet.slot))
        assertEquals(false, b.bool(Tags.EqSet.on))
        assertTrue(shows(EqKind.On, "off"))
        assertTrue(shows(EqKind.Profile, "off"))
        row(EqKind.On)
        assertEquals(1, kit.menu.focus.row)
    }

    @Test
    fun modeToGraphicAndBackKeepsBothSides() {
        val (c, _) = start(eq(), prep = { it.eqSet(EqSlots.HEADPHONES, ints = ints) })
        row(EqKind.Mode)
        pick(1)
        assertEquals(Enums.EqMode.graphic, c.eqSets.last().int(Tags.EqSet.mode))
        assertTrue(has(EqKind.Preset))
        assertFalse(has(EqKind.Profile))
        row(EqKind.Preset)
        pick(1)
        assertEquals("flat", c.eqSets.last().str(Tags.EqSet.graphicKey))
        assertEquals(Enums.EqMode.graphic, c.eqSets.last().int(Tags.EqSet.mode))
        assertTrue(has(EqKind.Gain, band = 0))
        row(EqKind.Mode)
        pick(0)
        assertTrue(shows(EqKind.Profile, "custom"))
        assertEquals("-3.0 DB", kit.value(key(EqKind.Preamp)))
        assertEquals("flat", c.device.eq.getValue(EqSlots.HEADPHONES).graphicKey)
    }

    @Test
    fun aGraphicBandTypedGainSendsTenGainsWithModeGraphic() {
        val (c, _) = start(eq(), prep = { it.eqSet(EqSlots.HEADPHONES, mode = Enums.EqMode.graphic, graphicKey = "flat") })
        assertTrue(has(EqKind.AutoPreamp))
        assertEquals("0.0 DB", kit.value(key(EqKind.AutoPreamp)))
        typeValue(EqKind.Gain, band = 3)
        enter("4.5")
        val b = c.eqSets.last()
        assertEquals(EqSlots.HEADPHONES, b.str(Tags.EqSet.slot))
        assertEquals(Enums.EqMode.graphic, b.int(Tags.EqSet.mode))
        val gains = Graphic.from(b.node(Tags.EqSet.gains)!!).bands
        assertEquals(List(10) { if (it == 3) 45 else 0 }, gains.map { it.gain10 })
        assertEquals("custom", c.device.eq.getValue(EqSlots.HEADPHONES).graphicKey)
        assertEquals("graphic custom", EqSlots.value(c.device.eq.getValue(EqSlots.HEADPHONES)))
    }

    @Test
    fun graphicWithPresetOffOrMissingListsNoPreampAndNoBands() {
        val (c, _) = start(eq(), prep = { it.eqSet(EqSlots.HEADPHONES, mode = Enums.EqMode.graphic, graphicKey = "off") })
        assertTrue(has(EqKind.Preset))
        assertFalse(has(EqKind.AutoPreamp))
        assertFalse(has(EqKind.Gain, band = 0))
        val gone = "/data/funeos/eq/graphic/Gone.ini"
        val m = c.device.eq.getValue(EqSlots.HEADPHONES)
        c.device = c.device.withEq(Eq(null, m.key, m.names, m.ints, PageInfo(0, m.total, false), slot = EqSlots.HEADPHONES, mode = Enums.EqMode.graphic, graphicKey = gone, graphicNames = m.graphicNames, graphicOffset = 0, graphicTotal = m.graphicNames.size.toLong(), on = true, target = m.target))
        settle()
        assertTrue(shows(EqKind.Preset, "Gone (missing)"))
        assertFalse(has(EqKind.AutoPreamp))
        assertFalse(has(EqKind.Gain, band = 0))
    }

    @Test
    fun aFollowingHeadsetTitlesTheProfileSheetAndListsTheDefaultFirst() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) })
        assertTrue(shows(EqKind.Profile, "default (off)", EAR_BT))
        row(EqKind.Profile, EAR_BT)
        assertEquals("profile WH-1000XM4", kit.menu.title)
        assertEquals("DEFAULT (OFF)", kit.menu.items.first())
        assertEquals(false, kit.menu.mixed.first())
        assertEquals(0, kit.menu.focus.row)
        pick(0)
        assertTrue("the following slot's default is the current choice and sends nothing", c.eqSets.isEmpty())
        assertTrue(shows(EqKind.Profile, "default (off)", EAR_BT))
    }

    @Test
    fun parametricRowsFollowOnlyACustomDefault() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) { it.eqSet(EqSlots.EAR_BLUETOOTH, ints = ints) } })
        assertTrue(shows(EqKind.Profile, "default (custom)", EAR_BT))
        assertEquals("-3.0 DB", kit.value(key(EqKind.Preamp, EAR_BT)))
        assertTrue(has(EqKind.Band, EAR_BT, 0))
        row(EqKind.Profile, EAR_BT)
        pick(2)
        val b = c.eqSets.last()
        assertEquals("custom", b.str(Tags.EqSet.key))
        assertEquals(EqSlots.EAR_BLUETOOTH, b.str(Tags.EqSet.slot))
        assertTrue(shows(EqKind.Profile, "default (custom)", EAR_BT))
        row(EqKind.Profile, EAR_BT)
        pick(1)
        assertTrue(shows(EqKind.Profile, "off", EAR_BT))
        assertFalse(has(EqKind.Preamp, EAR_BT))
    }

    @Test
    fun aFileOrOffDefaultListsNoParametricRows() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) { it.eqSet(EqSlots.EAR_BLUETOOTH, key = card) } })
        assertTrue(shows(EqKind.Profile, "default (headphone model 001)", EAR_BT))
        assertFalse(has(EqKind.Preamp, EAR_BT))
        assertFalse(has(EqKind.Band, EAR_BT, 0))
        c.eqHeadset(null)
        c.eqSet(EqSlots.EAR_BLUETOOTH, key = "off")
        c.eqHeadset("WH-1000XM4")
        settle()
        assertTrue(shows(EqKind.Profile, "default (off)", EAR_BT))
        assertFalse(has(EqKind.Preamp, EAR_BT))
    }

    @Test
    fun graphicRowsFollowOnlyAPresentGraphicDefault() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) { it.eqSet(EqSlots.EAR_BLUETOOTH, mode = Enums.EqMode.graphic, graphicKey = "flat") } })
        assertTrue(shows(EqKind.Preset, "default (graphic flat)", EAR_BT))
        assertTrue(has(EqKind.AutoPreamp, EAR_BT))
        assertTrue(has(EqKind.Gain, EAR_BT, 0))
        c.eqHeadset(null)
        c.eqSet(EqSlots.EAR_BLUETOOTH, mode = Enums.EqMode.graphic, graphicKey = "off")
        c.eqHeadset("WH-1000XM4")
        settle()
        assertEquals(List(10) { 0 }, c.device.eq.getValue(EqSlots.EAR_BLUETOOTH).gains!!.bands.map { it.gain10 })
        assertTrue(shows(EqKind.Preset, "default (off)", EAR_BT))
        assertFalse(has(EqKind.AutoPreamp, EAR_BT))
        assertFalse(has(EqKind.Gain, EAR_BT, 0))
        val m = c.device.eq.getValue(EqSlots.EAR_BLUETOOTH)
        val missing = listOf(EqName(EqSlots.DEFAULT, "DEFAULT (GRAPHIC GONE (MISSING))")) + m.graphicNames.drop(1)
        c.device = c.device.withEq(Eq(null, m.key, m.names, m.ints, PageInfo(0, m.total, false), slot = EqSlots.EAR_BLUETOOTH, mode = Enums.EqMode.graphic, graphicKey = EqSlots.DEFAULT, graphicNames = missing, gains = m.gains, graphicOffset = 0, graphicTotal = missing.size.toLong(), on = m.on, target = m.target, headset = m.headset))
        settle()
        assertFalse(has(EqKind.AutoPreamp, EAR_BT))
        assertFalse(has(EqKind.Gain, EAR_BT, 0))
    }

    @Test
    fun aHeadsetChangeClosesAnOpenSheetAndAStaleReplyDropsTheEdit() {
        val (c, shell) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) })
        row(EqKind.Profile, EAR_BT)
        assertTrue(kit.sheet)
        c.eqHeadset("Other")
        settle()
        assertFalse("the new target closes the pick sheet", kit.sheet)
        val toasts = shell.toast.shows to shell.hostToast.shows
        c.sim.eqHeadset("Third", null)
        row(EqKind.On, EAR_BT)
        pick(0)
        assertEquals(Err.staleRev, c.failed.last())
        assertEquals("a stale pick toasts nothing", toasts, shell.toast.shows to shell.hostToast.shows)
        assertTrue(shows(EqKind.On, "off", EAR_BT))
    }

    @Test
    fun anOwnPickStillListsTheDefaultFirstAndPickingItFollowsAgain() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) })
        row(EqKind.Profile, EAR_BT)
        pick(2)
        assertEquals("custom", c.eqSets.last().str(Tags.EqSet.key))
        assertTrue(shows(EqKind.Profile, "custom", EAR_BT))
        row(EqKind.Profile, EAR_BT)
        assertEquals("profile WH-1000XM4", kit.menu.title)
        assertEquals("DEFAULT (OFF)", kit.menu.items.first())
        assertEquals(2, kit.menu.focus.row)
        pick(0)
        val b = c.eqSets.last()
        assertEquals(setOf(Tags.EqSet.slot, Tags.EqSet.key, Tags.EqSet.target), tags(b))
        assertEquals(EqSlots.DEFAULT, b.str(Tags.EqSet.key))
        assertTrue(shows(EqKind.Profile, "default (off)", EAR_BT))
    }

    @Test
    fun theEnableOnAFollowingHeadsetMakesItsOwnPick() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) })
        assertTrue(shows(EqKind.Profile, "default (off)", EAR_BT))
        row(EqKind.On, EAR_BT)
        pick(0)
        assertEquals(true, c.eqSets.single().bool(Tags.EqSet.on))
        assertTrue(shows(EqKind.On, "on", EAR_BT))
        assertTrue(shows(EqKind.Profile, "off", EAR_BT))
        assertEquals("off", c.device.eq.getValue(EqSlots.EAR_BLUETOOTH).key)
    }

    @Test
    fun aGraphicDefaultPickFromAnOwnPresetSendsGraphicKeyDefault() {
        val (c, _) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) { it.eqSet(EqSlots.EAR_BLUETOOTH, mode = Enums.EqMode.graphic, graphicKey = "flat") } })
        row(EqKind.Preset, EAR_BT)
        assertEquals("preset WH-1000XM4", kit.menu.title)
        assertEquals("DEFAULT (GRAPHIC FLAT)", kit.menu.items.first())
        pick(1)
        assertTrue(shows(EqKind.Preset, "off", EAR_BT))
        row(EqKind.Preset, EAR_BT)
        pick(0)
        val b = c.eqSets.last()
        assertEquals(EqSlots.DEFAULT, b.str(Tags.EqSet.graphicKey))
        assertEquals(Enums.EqMode.graphic, b.int(Tags.EqSet.mode))
        assertEquals(EqSlots.EAR_BLUETOOTH, b.str(Tags.EqSet.slot))
        assertTrue(shows(EqKind.Preset, "default (graphic flat)", EAR_BT))
    }

    @Test
    fun aGraphicCustomSavesThenRenamesAndDeletesWithModeGraphic() {
        val gains = List(10) { GraphicBand(4 + 6 * it, 10) }
        val (c, _) = start(eq(), prep = { it.eqSet(EqSlots.HEADPHONES, mode = Enums.EqMode.graphic, gains = gains) })
        assertTrue(shows(EqKind.Preset, "custom"))
        row(EqKind.SavePreset)
        val save = c.presets.single()
        assertEquals(Enums.EqPresetOp.save, save.int(Tags.EqPreset.op))
        assertEquals(EqSlots.HEADPHONES, save.str(Tags.EqPreset.slot))
        assertEquals(Enums.EqMode.graphic, save.int(Tags.EqPreset.mode))
        assertEquals(1L, save.long(Tags.EqPreset.target))
        assertNull(save.str(Tags.EqPreset.name))
        assertNull(save.node(Tags.EqPreset.gains))
        assertNull(save.node(Tags.EqPreset.ints))
        assertTrue(shows(EqKind.Preset, "Preset 1"))
        assertTrue(has(EqKind.DeletePreset))
        assertEquals("the focus keeps its index", key(EqKind.DeletePreset), kit.focused())
        row(EqKind.RenamePreset)
        enter("Warm")
        val rename = c.presets.last()
        assertEquals(Enums.EqPresetOp.rename, rename.int(Tags.EqPreset.op))
        assertEquals("/data/funeos/eq/graphic/Preset 1.ini", rename.str(Tags.EqPreset.key))
        assertEquals("Warm", rename.str(Tags.EqPreset.name))
        assertEquals(Enums.EqMode.graphic, rename.int(Tags.EqPreset.mode))
        noStageBody(rename)
        assertTrue(shows(EqKind.Preset, "Warm"))
        row(EqKind.DeletePreset)
        assertEquals("delete preset?", kit.menu.title)
        pick(0)
        val remove = c.presets.last()
        assertEquals(Enums.EqPresetOp.remove, remove.int(Tags.EqPreset.op))
        assertEquals("/data/funeos/eq/graphic/Warm.ini", remove.str(Tags.EqPreset.key))
        assertEquals(Enums.EqMode.graphic, remove.int(Tags.EqPreset.mode))
        noStageBody(remove)
        assertTrue(shows(EqKind.Preset, "off"))
        assertEquals("the focus keeps its index", key(EqKind.Preset), kit.focused())
    }

    @Test
    fun aStaleSaveIsSilentAndAutoEqSheetsCloseOnANewHeadset() {
        val (c, shell) = start(eq(BLUETOOTH_PIVOT, EqStage.CORRECTION), prep = { follow(it) })
        row(EqKind.Profile, EAR_BT)
        pick(2)
        val toasts = shell.toast.shows to shell.hostToast.shows
        c.sim.eqHeadset("Third", null)
        row(EqKind.SavePreset, EAR_BT)
        assertEquals(Err.staleRev, c.failed.last())
        assertEquals(toasts, shell.toast.shows to shell.hostToast.shows)
        c.eqHeadset("WH-1000XM4")
        settle()
        row(EqKind.Import, EAR_BT)
        assertTrue(shell.sheet.shown)
        c.eqHeadset("Other")
        settle()
        assertFalse(shell.sheet.shown)
        row(EqKind.Import, EAR_BT)
        item(0)
        assertEquals(listOf("apply", "cancel"), shell.sheet.items)
        c.eqHeadset("WH-1000XM4")
        settle()
        assertFalse(shell.sheet.shown)
        row(EqKind.Import, EAR_BT)
        item(1)
        settle(1500)
        rule.onNodeWithTag("aeq.field").performClick()
        rule.onNodeWithTag("aeq.field").performTextInput("hd 650")
        settle(300)
        tap("aeq.row.Sennheiser HD 650")
        assertEquals(listOf("apply", "cancel"), shell.sheet.items)
        c.eqHeadset("Other")
        settle()
        assertFalse(shell.sheet.shown)
        assertEquals(toasts, shell.toast.shows to shell.hostToast.shows)
    }

    @Test
    fun aLateReplyForTheOtherStageOpensNoEntry() {
        val replies = ArrayList<() -> Unit>()
        val (_, shell) = start(eq(), prep = {
            it.eqSet(EqSlots.HEADPHONES, key = "custom")
            it.eqPreset(Enums.EqPresetOp.save, EqSlots.HEADPHONES, null, null, null, false) { _, _ -> }
        }, wrap = { c ->
            object : Control by c {
                override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) {
                    replies += { done(Err.exists, null) }
                }
            }
        })
        row(EqKind.RenamePreset)
        enter("WARM")
        assertEquals("premise: the rename waits for its reply", 1, replies.size)
        rule.runOnIdle { shell.nav.push(Page.Eq(HEADPHONES_PIVOT, EqStage.CORRECTION)) }
        settle(1500)
        assertEquals("premise: the correction eq page is on top", "correction eq", kit.header)
        val opened = shell.sheet.opened
        val shows = shell.hostToast.shows
        rule.runOnIdle { replies.single()() }
        settle()
        assertEquals("premise: the reply toasts", shows + 1, shell.hostToast.shows)
        assertEquals("rename preset" to "name taken", shell.hostToast.artist to shell.hostToast.title)
        assertEquals("the entry did not reopen", opened, shell.sheet.opened)
        assertFalse("no sheet shows", shell.sheet.shown)
        assertNull("no overlay over the correction page", shell.nav.pages.overlay)
    }

    @Test
    fun autoEqApplyOnTheCorrectionSlotSavesAPresetThere() {
        val (c, _) = start(eq(HEADPHONES_PIVOT, EqStage.CORRECTION))
        row(EqKind.Import, EAR_HP)
        item(0)
        item(0)
        val save = c.presets.last()
        assertEquals(Enums.EqPresetOp.save, save.int(Tags.EqPreset.op))
        assertEquals(EqSlots.EAR_HEADPHONES, save.str(Tags.EqPreset.slot))
        assertEquals(c.device.eq.getValue(EqSlots.EAR_HEADPHONES).target, save.long(Tags.EqPreset.target))
        assertNull(save.int(Tags.EqPreset.output))
        row(EqKind.RenamePreset, EAR_HP)
        enter("Mine")
        val rename = c.presets.last()
        assertEquals(Enums.EqPresetOp.rename, rename.int(Tags.EqPreset.op))
        assertEquals("Mine", rename.str(Tags.EqPreset.name))
        noStageBody(rename)
        row(EqKind.DeletePreset, EAR_HP)
        pick(0)
        val remove = c.presets.last()
        assertEquals(Enums.EqPresetOp.remove, remove.int(Tags.EqPreset.op))
        assertNull(remove.str(Tags.EqPreset.slot))
        assertNull(remove.long(Tags.EqPreset.target))
        assertNull(remove.int(Tags.EqPreset.output))
    }

    @Test
    fun aStageSessionSendsSlotAndTargetOnEveryEdit() {
        val (c, _) = start(eq(), prep = { it.eqSet(EqSlots.HEADPHONES, ints = ints) })
        row(EqKind.Profile)
        pick(CARD)
        typeValue(EqKind.Preamp)
        enter("-6")
        assertEquals(2, c.eqSets.size)
        for (b in c.eqSets) {
            assertEquals(EqSlots.HEADPHONES, b.str(Tags.EqSet.slot))
            assertEquals(1L, b.long(Tags.EqSet.target))
            assertNull(b.int(Tags.EqSet.output))
        }
    }

    @Test
    fun aTwoSlotSessionHasOneEqPageAndSendsSlotWithoutTarget() {
        val (c, shell) = start(listOf(Page.Home, Page.Settings), minor = 14, prep = { it.eqSet(EqSlots.HEADPHONES, ints = ints) })
        val settings = KitSettings(rule) { shell }
        settings.pivot("effects")
        settle(500)
        settings.tap("eqEar")
        settle()
        assertEquals(Page.Settings, shell.nav.top)
        settings.tap("eq")
        settle()
        assertEquals(Page.Eq(HEADPHONES_PIVOT, EqStage.USER), shell.nav.top)
        assertFalse(has(EqKind.On))
        assertTrue(has(EqKind.Mode))
        val m = c.device.eq.getValue(EqSlots.HEADPHONES)
        c.device = c.device.copy(eq = c.device.eq + (EqSlots.HEADPHONES to m.copy(target = 5)))
        settle()
        row(EqKind.Profile)
        pick(CARD)
        typeValue(EqKind.Preamp)
        enter("-6")
        assertEquals(2, c.eqSets.size)
        for (b in c.eqSets) {
            assertEquals(EqSlots.HEADPHONES, b.str(Tags.EqSet.slot))
            assertNull(b.long(Tags.EqSet.target))
            assertNull(b.bool(Tags.EqSet.on))
            assertNull(b.int(Tags.EqSet.output))
        }
    }

    @Test
    fun aTwoSlotSessionReadsOffForADisabledStage() {
        val (c, _) = start(eq(), app = LINK_FEATURES and Groups.mask("eqStages").inv(), prep = { it.eqSet(EqSlots.HEADPHONES, ints = ints) })
        assertTrue(shows(EqKind.Profile, "custom"))
        val other = object : net.seilent.funecomp.sim.Out {
            override fun push(type: Int, payload: ByteArray) {}
        }
        c.sim.linked(other, LINK_FEATURES)
        c.sim.request(Msg.EQ_SET, Node.decode("EQ_SET", Req.eqSet(slot = EqSlots.HEADPHONES, on = false, target = 1)), other)
        val two = object : net.seilent.funecomp.sim.Out {
            val eqs = ArrayList<ByteArray>()
            override fun push(type: Int, payload: ByteArray) {
                if (type == Msg.EQ) eqs += payload
            }
        }
        c.sim.linked(two, LINK_FEATURES and Groups.mask("eqStages").inv())
        c.sim.greet(two)
        two.eqs.forEach { c.push(Msg.EQ, it) }
        settle()
        assertTrue(shows(EqKind.Profile, "off"))
        assertFalse(has(EqKind.Preamp))
    }

    @Test
    fun anOutputSessionOnAGraphicDeviceHasNoModeRow() {
        start(eq(), app = LINK_FEATURES and Groups.mask("eqSlots", "eqStages").inv())
        assertTrue(has(EqKind.Profile))
        assertFalse(has(EqKind.Mode))
    }

    @Test
    fun anOutputSessionSendsOutputAndHasNoModeRow() {
        val (c, _) = start(eq(), minor = 11, prep = { it.eqSet(EqSlots.HEADPHONES, ints = ints) })
        assertFalse(has(EqKind.Mode))
        assertFalse(has(EqKind.On))
        row(EqKind.Profile)
        pick(CARD)
        typeValue(EqKind.Preamp)
        enter("-6")
        assertEquals(2, c.eqSets.size)
        for (b in c.eqSets) {
            assertEquals(wired, b.int(Tags.EqSet.output))
            assertNull(b.str(Tags.EqSet.slot))
            assertNull(b.long(Tags.EqSet.target))
        }
    }

    private companion object {
        const val HP = EqSlots.HEADPHONES
        const val EAR_HP = EqSlots.EAR_HEADPHONES
        const val EAR_BT = EqSlots.EAR_BLUETOOTH
        const val TYPE_VALUE = "type value"
        const val CARD = 2
    }
}
