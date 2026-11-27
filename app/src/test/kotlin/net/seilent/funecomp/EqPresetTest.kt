package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import net.seilent.funecomp.proto.EqName
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.AutoEq
import net.seilent.funecomp.state.AutoEqResult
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
class EqPresetTest {
    @get:Rule
    val rule = createComposeRule()

    private val wired = Enums.EqOutput.wired
    private val bt = Enums.EqOutput.bt
    private val hd650 = "/data/funeos/eq/Sennheiser HD 650.txt"
    private lateinit var kit: KitEq
    private fun eqPage(pivot: String = HEADPHONES_PIVOT) = listOf(Page.Home, Page.Settings, Page.Eq(pivot))

    private fun start(
        pages: List<Page> = eqPage(),
        minor: Int = Proto.minor,
        cardEq: List<String> = emptyList(),
        faults: List<String> = emptyList(),
        prep: (SimControl) -> Unit = {},
        wrap: (SimControl) -> Control = { it },
    ): Pair<SimControl, Shell> {
        val c = SimControl("ap80", minor = minor, faults = faults, cardEq = cardEq)
        prep(c)
        val control = wrap(c)
        val shell = Shell(Nav(pages))
        kit = KitEq(rule) { shell }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE), control, shell) }
        }
        settle(1000)
        return c to shell
    }

    private fun settle(ms: Long = 500) = kit.settle(ms)

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun item(i: Int) = tap("sheet.item.$i")

    private fun key(kind: EqKind, band: Int = -1) = eqKey(kit.slot, kind, band)

    private fun row(kind: EqKind) {
        kit.tap(key(kind))
        settle()
    }

    private fun importFile() {
        row(EqKind.Import)
        item(0)
    }

    private fun enter(text: String) {
        rule.onNodeWithTag("entry").performTextClearance()
        rule.onNodeWithTag("entry").performTextInput(text)
        rule.onNodeWithTag("entry").performImeAction()
        settle()
    }

    private fun toast(shell: Shell) = shell.toast.artist to shell.toast.title

    private fun kitToast(shell: Shell) = shell.hostToast.artist to shell.hostToast.title

    private fun saves(c: SimControl) = c.presets.filter { it.int(Tags.EqPreset.op) == Enums.EqPresetOp.save }

    private fun replaces(c: SimControl) = c.presets.map { it.bool(Tags.EqPreset.replace) }

    private fun profileText(text: String) = assertTrue("profile ${kit.value(key(EqKind.Profile))}", kit.value(key(EqKind.Profile)).equals(text, ignoreCase = true))

    private val presetKinds = setOf(EqKind.Profile, EqKind.SavePreset, EqKind.DeletePreset, EqKind.RenamePreset, EqKind.Import, EqKind.Preamp, EqKind.Band)

    private fun rows() = kit.keys().filter { EqKind.valueOf(it.split(':')[1]) in presetKinds }

    private fun saved(c: SimControl, name: String, output: Int = wired) =
        c.eqPreset(Enums.EqPresetOp.save, EqSlots.of(EqStage.USER, output), null, name, AutoEq.profile((AutoEq.parse(SimControl.HD650, name) as AutoEqResult.Ok).eq), false) { _, _ -> }

    @Test
    fun applyFromSearchSavesOnePresetAndPopsToTheEqPage() {
        val (c, shell) = start()
        row(EqKind.Import)
        item(1)
        settle(1500)
        rule.onNodeWithTag("aeq.field").performClick()
        rule.onNodeWithTag("aeq.field").performTextInput("hd 650")
        settle(300)
        tap("aeq.row.Sennheiser HD 650")
        assertEquals("Sennheiser HD 650", shell.sheet.title)
        assertEquals(listOf("apply", "cancel"), shell.sheet.items)
        assertEquals(0, shell.sheet.focus)
        assertEquals(listOf("preamp -6.1 db", "10 bands"), shell.sheet.info)
        val eqSets = c.sent.count { it == "EQ_SET" }
        item(0)
        settle(1500)
        assertEquals(1, c.presets.size)
        val f = c.presets.single()
        assertEquals(Enums.EqPresetOp.save, f.int(Tags.EqPreset.op))
        assertEquals(EqSlots.HEADPHONES, f.str(Tags.EqPreset.slot))
        assertEquals("Sennheiser HD 650", f.str(Tags.EqPreset.name))
        assertNull(f.bool(Tags.EqPreset.replace))
        assertEquals(-61, f.node(Tags.EqPreset.ints)?.let { Profile.from(it) }?.preamp10)
        assertEquals(eqSets, c.sent.count { it == "EQ_SET" })
        assertEquals(hd650, c.device.eq.getValue(EqSlots.HEADPHONES).key)
        assertEquals(Page.Eq(HEADPHONES_PIVOT), shell.nav.top)
        profileText("Sennheiser HD 650")
    }

    @Test
    fun applyFromFileKeepsTheStack() {
        val (c, shell) = start()
        importFile()
        item(0)
        assertEquals(eqPage(), shell.nav.stack.toList())
        assertEquals(hd650, c.device.eq.getValue(EqSlots.HEADPHONES).key)
        assertEquals(1, c.presets.size)
    }

    @Test
    fun aSecondImportAsksBeforeReplacingAndKeepSendsNothing() {
        val (c, shell) = start()
        importFile()
        item(0)
        importFile()
        item(0)
        assertEquals("replace preset?", shell.sheet.title)
        assertEquals(listOf("replace preset", "keep preset"), shell.sheet.items)
        assertEquals(1, shell.sheet.focus)
        assertEquals(listOf("Sennheiser HD 650"), shell.sheet.info)
        assertEquals(listOf<Boolean?>(null, null), replaces(c))
        item(1)
        assertEquals(2, c.presets.size)
        c.eqText = SimControl.HD650.replace("Preamp: -6.1 dB", "Preamp: -3.0 dB")
        importFile()
        item(0)
        item(0)
        assertEquals(listOf(null, null, null, true), replaces(c))
        assertEquals(-30, c.device.eq.getValue(EqSlots.HEADPHONES).ints?.preamp10)
        assertEquals(hd650, c.device.eq.getValue(EqSlots.HEADPHONES).key)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun aCardClashOffersThatProfileOrATypedName() {
        val (c, shell) = start(cardEq = listOf("sennheiser hd 650"))
        importFile()
        item(0)
        assertEquals("Sennheiser HD 650", shell.sheet.title)
        assertEquals(listOf("select that profile", "save as"), shell.sheet.items)
        assertEquals(listOf("name taken"), shell.sheet.info)
        assertEquals(0, shell.sheet.focus)
        assertTrue(replaces(c).none { it == true })
        val eqSets = c.sent.count { it == "EQ_SET" }
        item(0)
        assertEquals(eqSets + 1, c.sent.count { it == "EQ_SET" })
        assertEquals("autoeq/sennheiser hd 650.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
        profileText("sennheiser hd 650")
        assertEquals(1, c.presets.size)
    }

    @Test
    fun saveAsRefusesABadNameAndSavesATypedOne() {
        val (c, shell) = start(cardEq = listOf("Sennheiser HD 650"))
        importFile()
        item(0)
        item(1)
        assertEquals("save preset", shell.sheet.title)
        enter("custom")
        assertEquals("save preset" to "name not allowed", toast(shell))
        assertTrue(shell.sheet.shown)
        assertEquals(1, c.presets.size)
        enter("HD 650 mine")
        assertEquals(2, c.presets.size)
        assertEquals("HD 650 mine", c.presets.last().str(Tags.EqPreset.name))
        assertNull(c.presets.last().bool(Tags.EqPreset.replace))
        assertEquals("/data/funeos/eq/HD 650 mine.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun saveAsFromSearchPopsOnOk() {
        val (c, shell) = start(pages = eqPage() + Page.AutoEq(EqSlots.HEADPHONES), cardEq = listOf("Sennheiser HD 650"))
        rule.onNodeWithTag("aeq.field").performClick()
        rule.onNodeWithTag("aeq.field").performTextInput("hd 650")
        settle(300)
        tap("aeq.row.Sennheiser HD 650")
        item(0)
        item(1)
        enter("Sennheiser HD 650 mine")
        settle(1500)
        assertEquals(Page.Eq(HEADPHONES_PIVOT), shell.nav.top)
        assertEquals("/data/funeos/eq/Sennheiser HD 650 mine.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
    }

    @Test
    fun aNameOnBothAPresetAndACardTakesThePreset() {
        val (c, shell) = start(prep = { c ->
            saved(c, "sennheiser HD 650")
            val m = c.device.eq.getValue(EqSlots.HEADPHONES)
            c.device = c.device.copy(eq = c.device.eq + (EqSlots.HEADPHONES to m.copy(names = m.names + EqName("autoeq/Sennheiser HD 650.txt", "Sennheiser HD 650"))))
        })
        importFile()
        item(0)
        assertEquals("replace preset?", shell.sheet.title)
        item(0)
        assertEquals(listOf(null, null, true), replaces(c))
        assertEquals("/data/funeos/eq/sennheiser HD 650.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
    }

    @Test
    fun aTwelveWithNothingListedToastsNameTaken() {
        val (c, shell) = start(faults = listOf("eq-hidden=Sennheiser HD 650"))
        importFile()
        item(0)
        assertFalse(shell.sheet.shown)
        assertEquals("preset not saved" to "name taken", toast(shell))
        assertEquals(1, c.presets.size)
        assertEquals(listOf(Err.exists), c.failed)
    }

    @Test
    fun theBluetoothPivotSavesToBluetooth() {
        val (c, _) = start(pages = eqPage(BLUETOOTH_PIVOT))
        importFile()
        item(0)
        assertEquals(EqSlots.BLUETOOTH, c.presets.single().str(Tags.EqPreset.slot))
        assertEquals(hd650, c.device.eq.getValue(EqSlots.BLUETOOTH).key)
        assertEquals("off", c.device.eq.getValue(EqSlots.HEADPHONES).key)
    }

    @Test
    fun theBluetoothPivotOfAnOutputSessionSavesByOutput() {
        val (c, _) = start(pages = eqPage(BLUETOOTH_PIVOT), minor = 11)
        importFile()
        item(0)
        val f = c.presets.single()
        assertEquals(bt, f.int(Tags.EqPreset.output))
        assertNull(f.str(Tags.EqPreset.slot))
        assertNull(f.long(Tags.EqPreset.target))
        assertEquals(hd650, c.device.eq.getValue(EqSlots.BLUETOOTH).key)
        assertEquals("off", c.device.eq.getValue(EqSlots.HEADPHONES).key)
    }

    @Test
    fun tooManyPresetsToasts() {
        val (c, shell) = start(prep = { c -> (1..200).forEach { saved(c, "P$it") } })
        importFile()
        item(0)
        assertEquals("too many presets" to "Sennheiser HD 650", toast(shell))
        assertEquals(listOf(Err.noSpace), c.failed)
    }

    private fun oldConfirm(c: SimControl, shell: Shell) {
        importFile()
        assertEquals(listOf("cancel"), shell.sheet.items)
        assertEquals(listOf("preamp -6.1 db", "10 bands", "device has no eq presets"), shell.sheet.info)
        item(0)
        assertTrue(c.presets.isEmpty())
        assertFalse("EQ_PRESET" in c.sent)
    }

    @Test
    fun aMinor4PeerKeepsTheCancelOnlyConfirm() {
        val (c, shell) = start(minor = 4)
        oldConfirm(c, shell)
    }

    @Test
    fun aMinor5PeerWithoutTheBitKeepsTheCancelOnlyConfirm() {
        val (c, shell) = start(minor = 5, faults = listOf("features=${Groups.all and Groups.mask("eqPresets").inv()}"))
        assertEquals(5, c.device.hello?.minor)
        oldConfirm(c, shell)
    }

    @Test
    fun anInvalidNameHasNoApply() {
        val (c, shell) = start()
        c.eqFileName = "custom.txt"
        importFile()
        assertEquals(listOf("cancel"), shell.sheet.items)
        assertEquals(listOf("preamp -6.1 db", "10 bands", "invalid name"), shell.sheet.info)
    }

    @Test
    fun presetRowsFollowTheProfileKey() {
        val (c, _) = start(prep = { it.eqSet(EqSlots.HEADPHONES, key = "custom") })
        assertEquals(listOf(key(EqKind.Profile), key(EqKind.SavePreset), key(EqKind.Import), key(EqKind.Preamp), key(EqKind.Band, 0)), rows().take(5))
        saved(c, "HD 650")
        settle()
        assertEquals(listOf(key(EqKind.Profile), key(EqKind.DeletePreset), key(EqKind.RenamePreset), key(EqKind.Import), key(EqKind.Preamp), key(EqKind.Band, 0)), rows().take(6))
        c.eqSet(EqSlots.HEADPHONES, key = "autoeq/oratory1990/Headphone Model 007.txt")
        settle()
        assertEquals(listOf(key(EqKind.Profile), key(EqKind.Import), key(EqKind.Preamp), key(EqKind.Band, 0)), rows().take(4))
        c.eqSet(EqSlots.HEADPHONES, key = "off")
        settle()
        assertEquals(listOf(key(EqKind.Profile), key(EqKind.Import)), rows())
    }

    private fun bandText(text: String) {
        kit.tap(key(EqKind.Band, 0))
        settle()
        assertEquals("premise: the band sheet is up", "1", kit.fields?.title)
        kit.pick(GAIN)
        settle()
        assertEquals("the band's text by the pane", text.uppercase(), kit.hud?.line2)
        Espresso.pressBack()
        settle()
    }

    private fun editGain(c: SimControl, file: String) {
        kit.holdItem(GAIN)
        settle()
        enter("3.5")
        val e = c.device.eq.getValue(EqSlots.HEADPHONES)
        assertEquals("custom", e.key)
        assertEquals(35, e.ints?.bands?.first()?.gain10)
        assertTrue(file in c.device.eq.getValue(EqSlots.HEADPHONES).names.map { it.key })
    }

    @Test
    fun aPresetShowsItsBandsAndAnEditBecomesCustom() {
        val (c, _) = start(prep = { saved(it, "HD 650") })
        assertEquals("-6.1 DB", kit.value(key(EqKind.Preamp)))
        bandText("ls 105 hz +6.4 db q 0.70")
        editGain(c, "/data/funeos/eq/HD 650.txt")
    }

    @Test
    fun aCardFileShowsItsBandsAndAnEditBecomesCustom() {
        val card = "autoeq/oratory1990/Headphone Model 007.txt"
        val (c, _) = start(prep = { it.eqSet(EqSlots.HEADPHONES, key = card) })
        assertEquals("-3.0 DB", kit.value(key(EqKind.Preamp)))
        bandText("pk 1 khz -2.0 db q 1.41")
        editGain(c, card)
    }

    @Test
    fun noPresetRowsWithoutTheBit() {
        start(minor = 4, prep = { it.eqSet(EqSlots.HEADPHONES, key = "custom") })
        assertEquals(listOf(key(EqKind.Profile), key(EqKind.Import), key(EqKind.Preamp), key(EqKind.Band, 0)), rows().take(4))
    }

    @Test
    fun savePresetSendsNoNameOrInts() {
        val (c, _) = start(prep = { it.eqSet(EqSlots.HEADPHONES, key = "custom") })
        row(EqKind.SavePreset)
        val f = c.presets.single()
        assertEquals(EqSlots.HEADPHONES, f.str(Tags.EqPreset.slot))
        assertNull(f.str(Tags.EqPreset.name))
        assertNull(f.node(Tags.EqPreset.ints))
        assertEquals("/data/funeos/eq/Preset 1.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
        settle()
        assertEquals(listOf(key(EqKind.Profile), key(EqKind.DeletePreset), key(EqKind.RenamePreset), key(EqKind.Import), key(EqKind.Preamp)), rows().take(5))
        assertEquals("the focus keeps its index", key(EqKind.DeletePreset), kit.focused())
    }

    @Test
    fun deleteKeepsOrRemovesTheKeyCapturedAtOpen() {
        val (c, shell) = start(prep = {
            saved(it, "HD 650")
            it.eqSet(EqSlots.BLUETOOTH, key = "/data/funeos/eq/HD 650.txt")
        })
        row(EqKind.DeletePreset)
        assertTrue(kit.sheet)
        assertEquals("delete preset?", kit.menu.title)
        assertEquals(listOf("delete preset", "keep preset"), kit.menu.items)
        assertEquals(1, kit.menu.focus.row)
        kit.pick(1)
        settle()
        assertEquals(1, c.presets.size)
        row(EqKind.DeletePreset)
        c.eqSet(EqSlots.HEADPHONES, key = "custom")
        settle()
        assertTrue("premise: the dialog stays", kit.sheet)
        kit.pick(0)
        settle()
        val f = c.presets.last()
        assertEquals(Enums.EqPresetOp.remove, f.int(Tags.EqPreset.op))
        assertEquals("/data/funeos/eq/HD 650.txt", f.str(Tags.EqPreset.key))
        assertEquals("off", c.device.eq.getValue(EqSlots.BLUETOOTH).key)
        assertTrue(c.device.eq.getValue(EqSlots.HEADPHONES).names.none { it.preset == true })
    }

    @Test
    fun aNewCardKeepsTheRenameEntryOpen() {
        val (c, shell) = start(prep = { saved(it, "HD 650") })
        row(EqKind.RenamePreset)
        assertEquals("rename preset", shell.sheet.title)
        rule.runOnUiThread {
            c.sim.restart()
            c.unlink()
            c.rehello()
        }
        settle()
        assertTrue(shell.sheet.shown)
        assertEquals("rename preset", shell.sheet.title)
    }

    @Test
    fun aSheetOpeningOverAHeldKitRowCancelsItsTap() {
        val (c, shell) = start(prep = { it.eqSet(EqSlots.HEADPHONES, key = "custom") })
        val at = kit.at(key(EqKind.SavePreset))
        rule.onRoot().performTouchInput { down(at) }
        rule.waitForIdle()
        rule.runOnIdle { shell.sheet.open("confirm", listOf("apply", "cancel")) {} }
        settle(FRAME * 2)
        assertTrue("premise: our sheet's overlay is up", rule.runOnIdle { shell.nav.pages.overlay === shell.sheet.kit })
        rule.onRoot().performTouchInput { up() }
        settle()
        assertTrue("the held row's tap is cancelled", saves(c).isEmpty())
        item(1)
        kit.tap(key(EqKind.SavePreset))
        settle()
        assertEquals("a later tap on the row saves", 1, saves(c).size)
    }

    @Test
    fun renameRefusesLocallyAndMovesBothOutputs() {
        val (c, shell) = start(prep = {
            saved(it, "HD 650")
            saved(it, "Warm", bt)
            it.eqSet(EqSlots.BLUETOOTH, key = "/data/funeos/eq/HD 650.txt")
        })
        row(EqKind.RenamePreset)
        assertEquals("rename preset", shell.sheet.title)
        enter("a/b")
        assertEquals("rename preset" to "name not allowed", toast(shell))
        assertTrue(shell.sheet.shown)
        rule.onNodeWithTag("entry").assert(hasText("a/b"))
        enter("HD 650")
        assertFalse(shell.sheet.shown)
        assertEquals(2, c.presets.size)
        row(EqKind.RenamePreset)
        enter("WARM")
        assertEquals("rename preset" to "name taken", kitToast(shell))
        assertEquals(3, c.presets.size)
        assertTrue(shell.sheet.shown)
        assertEquals("rename preset", shell.sheet.title)
        rule.onNodeWithTag("entry").assert(hasText("WARM"))
        enter("hd 650")
        assertEquals("/data/funeos/eq/hd 650.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
        row(EqKind.RenamePreset)
        enter("Sennheiser")
        val r = c.presets.last()
        assertEquals(Enums.EqPresetOp.rename, r.int(Tags.EqPreset.op))
        assertEquals("/data/funeos/eq/hd 650.txt", r.str(Tags.EqPreset.key))
        assertNull(r.bool(Tags.EqPreset.replace))
        assertEquals("/data/funeos/eq/Sennheiser.txt", c.device.eq.getValue(EqSlots.HEADPHONES).key)
        assertEquals("/data/funeos/eq/Sennheiser.txt", c.device.eq.getValue(EqSlots.BLUETOOTH).key)
        profileText("Sennheiser")
    }

    @Test
    fun aDeviceRefusalOfTheNameToastsNameNotAllowed() {
        val (_, shell) = start(prep = { saved(it, "HD 650") }, wrap = { c ->
            object : Control by c {
                override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) =
                    done(if (name == "Bad") Err.badValue else Err.busy, null)
            }
        })
        row(EqKind.RenamePreset)
        enter("Bad")
        assertEquals("rename preset" to "name not allowed", kitToast(shell))
        assertTrue(shell.sheet.shown)
        rule.onNodeWithTag("entry").assert(hasText("Bad"))
        enter("Other")
        assertTrue("premise: uptime and the frame clock share one base", kit.oneBase)
        assertEquals("preset not renamed" to "HD 650", kitToast(shell))
        row(EqKind.DeletePreset)
        kit.pick(0)
        settle()
        assertEquals("preset not deleted" to "HD 650", kitToast(shell))
    }

    @Test
    fun aLateNameTakenAfterABackToSettingsReopensNoEntry() {
        val replies = ArrayList<() -> Unit>()
        val (_, shell) = start(prep = { saved(it, "HD 650") }, wrap = { c ->
            object : Control by c {
                override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) {
                    replies += { done(Err.exists, null) }
                }
            }
        })
        row(EqKind.RenamePreset)
        enter("WARM")
        assertEquals("premise: the rename waits for its reply", 1, replies.size)
        assertFalse("premise: the entry closed at done", shell.sheet.shown)
        Espresso.pressBack()
        settle(1500)
        assertEquals("premise: back on Settings", Page.Settings, shell.nav.top)
        val opened = shell.sheet.opened
        rule.runOnIdle { replies.single()() }
        settle()
        assertEquals("the entry did not reopen", opened, shell.sheet.opened)
        assertFalse("no sheet shows", shell.sheet.shown)
        assertNull("no overlay over Settings", shell.nav.pages.overlay)
    }

    @Test
    fun aPresetSaveFailureKeepsTheSearchPage() {
        val (_, shell) = start(pages = eqPage() + Page.AutoEq(EqSlots.HEADPHONES), wrap = { c ->
            object : Control by c {
                override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) =
                    done(-1, null)
            }
        })
        rule.onNodeWithTag("aeq.field").performClick()
        rule.onNodeWithTag("aeq.field").performTextInput("hd 650")
        settle(300)
        tap("aeq.row.Sennheiser HD 650")
        item(0)
        settle(1500)
        assertEquals(Page.AutoEq(EqSlots.HEADPHONES), shell.nav.top)
        assertEquals("preset not saved" to "Sennheiser HD 650", toast(shell))
    }

    @Test
    fun anImportDoneDuringTheBackFromSearchPopsNoSecondPage() {
        val replies = ArrayList<() -> Unit>()
        val (_, shell) = start(pages = eqPage() + Page.AutoEq(EqSlots.HEADPHONES), wrap = { c ->
            object : Control by c {
                override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) {
                    replies += { c.eqPreset(op, slot, key, name, ints, replace, mode, gains, done) }
                }
            }
        })
        rule.onNodeWithTag("aeq.field").performClick()
        rule.onNodeWithTag("aeq.field").performTextInput("hd 650")
        settle(300)
        tap("aeq.row.Sennheiser HD 650")
        item(0)
        settle(1500)
        assertEquals(1, replies.size)
        rule.runOnIdle { shell.nav.pop() }
        kit.settle(50, synced = false)
        assertEquals(Page.AutoEq(EqSlots.HEADPHONES), shell.nav.top)
        assertTrue(shell.nav.pages.moving)
        assertTrue(shell.nav.turning)
        rule.runOnIdle { replies.single()() }
        settle(1500)
        assertEquals(eqPage(), shell.nav.stack.toList())
    }

    private companion object {
        const val GAIN = 2
        const val FRAME = 16L
    }
}
