package net.seilent.funecomp.ui

import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateListOf
import net.seilent.funecomp.Apps
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.Band
import net.seilent.funecomp.proto.EqName
import net.seilent.funecomp.proto.EqPresetReply
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.EqDefault
import net.seilent.funecomp.state.EqForm
import net.seilent.funecomp.state.EqMirror
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funekit.api.engine.EqLevels
import net.seilent.funekit.core.AutoEq
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.screens.eq.EqBand
import net.seilent.funekit.screens.eq.EqBandType
import net.seilent.funekit.screens.eq.EqChoice
import net.seilent.funekit.screens.eq.EqEntry
import net.seilent.funekit.screens.eq.EqField
import net.seilent.funekit.screens.eq.EqGain
import net.seilent.funekit.screens.eq.EqKind
import net.seilent.funekit.screens.eq.EqOutcome
import net.seilent.funekit.screens.eq.EqPivot
import net.seilent.funekit.screens.eq.EqRow
import net.seilent.funekit.screens.eq.EqRows
import net.seilent.funekit.screens.eq.EqSaved
import net.seilent.funekit.screens.eq.EqSnap
import net.seilent.funekit.screens.eq.eqGridOf
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private const val ON_WORD = "on"
private const val OFF_WORD = "off"
private const val PARAMETRIC = "parametric"
private const val GRAPHIC = "graphic"
private const val CUSTOM = "custom"
private const val IMPORT_TITLE = "import autoeq"
private const val NOT_RESET = "custom not reset"
private const val EXPORTED = "exported"
private const val NOT_EXPORTED = "preset not exported"
private const val INI = ".ini"

private val ACT_ROWS = mapOf(
    Enums.EqPresetOp.save to EqKind.SavePreset,
    Enums.EqPresetOp.update to EqKind.UpdatePreset,
    Enums.EqPresetOp.resetCustom to EqKind.ResetCustom,
    Enums.EqPresetOp.remove to EqKind.DeletePreset,
    Enums.EqPresetOp.rename to EqKind.RenamePreset,
    Enums.EqPresetOp.exportPreset to EqKind.ExportPreset,
)

private val KIT_TYPES = listOf(
    Enums.BandType.off to EqBandType.Off,
    Enums.BandType.peak to EqBandType.Peak,
    Enums.BandType.lowShelf to EqBandType.LowShelf,
    Enums.BandType.highShelf to EqBandType.HighShelf,
)

private class Laid(val slot: String, val target: Long?, val lay: (EqMirror) -> EqMirror)

private class Snap(val m: EqMirror?) : EqSnap

private fun kitType(t: Int): EqBandType = KIT_TYPES.firstOrNull { it.first == t }?.second ?: EqBandType.Off

private fun linkType(t: EqBandType): Int = KIT_TYPES.first { it.second == t }.first

private fun EqBand.band(): Band = Band(linkType(type), grid, milliHz, gain10, q100)

private fun Band.kit(): EqBand = EqBand(kitType(type), milliHz, grid, gain10, q100)

private fun Band.with(field: EqField, value: Int): Band = when (field) {
    EqField.Type -> copy(type = linkType(EqBandType.entries[value]))
    EqField.Freq -> copy(milliHz = value, grid = eqGridOf(value))
    EqField.Gain -> copy(gain10 = value)
    EqField.Q -> copy(q100 = value)
}

private fun Profile?.orFlat(): Profile = this ?: Profile(0, emptyList())

class DeviceEq(
    private val device: () -> DeviceState,
    private val control: Control,
    private val stage: EqStage,
    private val opens: (EqEntry) -> Boolean,
    private val toast: (String, String) -> Unit,
    private val imports: (String) -> Unit,
) : EqRows {
    private val laid = mutableStateListOf<Laid>()
    private val opened = HashMap<String, Int?>()

    @Volatile
    var said: Pair<String, String>? = null
        private set

    override val pivots: State<List<EqPivot>> = derivedStateOf {
        val d = device()
        val slots = d.eqSlots.filter { EqSlots.stage(it) == stage }
        val names = eqPivots(d, slots)
        slots.mapIndexed { i, s -> pivotOf(d, s, names[i]) }
    }

    private fun view(d: DeviceState, slot: String): EqMirror? {
        val m = d.eq[slot] ?: return null
        return laid.filter { it.slot == slot && it.target == m.target }.fold(m) { a, l -> l.lay(a) }
    }

    private fun view(slot: String): EqMirror? = view(device(), slot)

    private fun graphicOf(d: DeviceState, m: EqMirror?): Boolean = d.has("eqGraphic") && d.eqForm != EqForm.OUTPUT && m?.graphic == true

    private fun originOf(m: EqMirror, graphic: Boolean): String? = if (graphic) m.heldGraphicOrigin else m.heldOrigin

    private fun nameOf(m: EqMirror, key: String, graphic: Boolean): String =
        (if (graphic) m.graphicNames else m.names).firstOrNull { it.key == key }?.name ?: if (graphic) EqSlots.presetName(key) else EqSlots.sourceName(key)

    private fun originName(m: EqMirror, graphic: Boolean): String = originOf(m, graphic)?.let { nameOf(m, it, graphic) }.orEmpty()

    private fun presetRows(d: DeviceState, slot: String, eq: EqMirror?, key: String, entry: EqName?, graphic: Boolean): List<EqRow> {
        if (key == OFF_WORD) return emptyList()
        if (!EqSlots.acts(d) || eq == null || key == EqSlots.DEFAULT) {
            return listOfNotNull(EqRow(EqKind.SavePreset).takeIf { key == CUSTOM }) + if (entry?.preset == true) listOf(EqRow(EqKind.DeletePreset), EqRow(EqKind.RenamePreset)) else emptyList()
        }
        val m = d.eq[slot]
        val acts = if (m != null && (eq.key != m.key || eq.graphicKey != m.graphicKey || eq.mode != m.mode)) EqSlots.actsFor(d, eq) else eq.act
        return acts.mapNotNull { op -> ACT_ROWS[op]?.let { EqRow(it, if (it == EqKind.UpdatePreset) originName(eq, graphic) else "") } }
    }

    private fun pivotOf(d: DeviceState, slot: String, name: String): EqPivot {
        val eq = view(d, slot)
        val graphics = d.has("eqGraphic") && d.eqForm != EqForm.OUTPUT
        val graphic = graphicOf(d, eq)
        val presets = d.has("eqPresets")
        val rows = ArrayList<EqRow>()
        if (d.eqForm == EqForm.STAGES) rows += EqRow(EqKind.On, if (eq?.on != false) ON_WORD else OFF_WORD)
        if (graphics) rows += EqRow(EqKind.Mode, if (graphic) GRAPHIC else PARAMETRIC)
        val ints = eq?.ints.orFlat()
        val total = eq?.total10 != null || eq?.totalOff != null
        var gains: List<EqGain> = emptyList()
        var auto = 0
        if (graphic) {
            val gkey = eq?.graphicKey ?: OFF_WORD
            val gentry = eq?.graphicNames.orEmpty().firstOrNull { it.key == gkey }
            rows += EqRow(EqKind.Preset, EqSlots.presetText(eq))
            if (presets) rows += presetRows(d, slot, eq, gkey, gentry, true)
            val g = eq?.gains
            if (g != null && gkey != OFF_WORD && gentry != null && (gkey != EqSlots.DEFAULT || eq.defaultForm() == EqDefault.GRAPHIC)) {
                rows += EqRow(EqKind.AutoPreamp)
                if (total) rows += EqRow(EqKind.Total)
                rows += g.bands.indices.map { EqRow(EqKind.Gain, band = it) }
                gains = g.bands.map { EqGain(it.grid, it.gain10) }
                auto = g.preamp10
            }
        } else {
            val key = eq?.key ?: OFF_WORD
            val entry = eq?.names?.firstOrNull { it.key == key }
            rows += EqRow(EqKind.Profile, EqSlots.profileText(eq))
            if (presets) rows += presetRows(d, slot, eq, key, entry, false)
            rows += EqRow(EqKind.Import, title = IMPORT_TITLE)
            val listed = if (key == EqSlots.DEFAULT) eq?.defaultForm() == EqDefault.CUSTOM else key == CUSTOM || entry != null && key != OFF_WORD
            if (listed) {
                rows += EqRow(EqKind.Preamp)
                if (total) rows += EqRow(EqKind.Total)
                if (eq?.peak10 != null) rows += EqRow(EqKind.Peak)
                rows += ints.bands.indices.map { EqRow(EqKind.Band, band = it) }
                if (ints.bands.size < Tok.eq_bands.toInt()) rows += EqRow(EqKind.AddBand)
                if (ints.bands.size > 1) rows += EqRow(EqKind.RemoveBand)
            }
        }
        if (total && rows.none { it.kind == EqKind.Total }) rows += EqRow(EqKind.Total)
        val allowed = d.hello?.bandTypes.orEmpty()
        val types = KIT_TYPES.filter { allowed.isEmpty() || it.first in allowed }.map { it.second }
        return EqPivot(
            slot,
            name,
            rows,
            preamp10 = ints.preamp10,
            bands = ints.bands.map { it.kit() },
            autoPreamp10 = auto,
            gains = gains,
            types = types,
            headset = eq?.headset?.takeIf { slot == EqSlots.EAR_BLUETOOTH },
            target = eq?.target,
            levels = eq?.takeIf { it.total10 != null || it.totalOff != null || it.peak10 != null }?.let { EqLevels(preamp10 = it.total10, peak10 = it.peak10, totalOff = it.totalOff?.lowercase()) },
        )
    }

    override fun choices(slot: String, kind: EqKind): List<EqChoice> {
        val eq = view(slot)
        val names = when (kind) {
            EqKind.Profile -> eq?.names.orEmpty()
            EqKind.Preset -> eq?.graphicNames.orEmpty()
            else -> emptyList()
        }
        return names.map { EqChoice(it.key, it.name ?: it.key) }
    }

    override fun current(slot: String, kind: EqKind): String? {
        val eq = view(slot) ?: return null
        return when (kind) {
            EqKind.On -> if (eq.on != false) ON_WORD else OFF_WORD
            EqKind.Mode -> if (eq.graphic) GRAPHIC else PARAMETRIC
            EqKind.Profile -> eq.key
            EqKind.Preset -> eq.graphicKey
            else -> null
        }
    }

    override fun entry(e: EqEntry): Boolean {
        for (slot in device().eqSlots) keyOf(slot)?.let { opened[it] = modeOf(slot) }
        return opens(e)
    }

    private suspend fun set(slot: String, lay: (EqMirror) -> EqMirror, noSpace: Boolean = false, send: (done: (Int?) -> Unit) -> Unit): EqOutcome {
        val l = Laid(slot, device().eq[slot]?.target, lay)
        laid += l
        val code = try {
            suspendCoroutine<Int?> { c -> send { c.resume(it) } }
        } finally {
            laid -= l
        }
        return when (code) {
            null -> EqOutcome.Done
            Err.staleRev -> EqOutcome.Stale
            Err.noSpace -> if (noSpace) EqOutcome.NoSpace else EqOutcome.Refused
            else -> EqOutcome.Refused
        }
    }

    private suspend fun preset(op: Int, slot: String?, key: String?, name: String?, mode: Int?, rename: Boolean): EqOutcome {
        val code = suspendCoroutine<Int?> { c -> control.eqPreset(op, slot, key, name, null, false, mode) { code, _ -> c.resume(code) } }
        return when (code) {
            null -> EqOutcome.Done
            Err.staleRev -> EqOutcome.Stale
            Err.noSpace -> EqOutcome.NoSpace
            Err.exists -> if (rename) EqOutcome.NameTaken else EqOutcome.Failed
            Err.badValue -> if (rename) EqOutcome.NameNotAllowed else EqOutcome.Failed
            else -> EqOutcome.Failed
        }
    }

    private fun modeOf(slot: String): Int? = if (graphicOf(device(), view(slot))) Enums.EqMode.graphic else null

    private fun keyOf(slot: String): String? = view(slot)?.let { if (modeOf(slot) == null) it.key else it.graphicKey }

    private suspend fun profile(slot: String, change: (Profile) -> Profile): EqOutcome {
        val p = change(view(slot)?.ints.orFlat()).copy(autoPreamp = false)
        return set(slot, { it.copy(ints = p) }) { done -> control.eqSet(slot, ints = p, done = done) }
    }

    override suspend fun on(slot: String, on: Boolean): EqOutcome =
        set(slot, { it.copy(on = on) }) { done -> control.eqSet(slot, on = on, done = done) }

    override suspend fun mode(slot: String, graphic: Boolean): EqOutcome {
        val mode = if (graphic) Enums.EqMode.graphic else Enums.EqMode.parametric
        return set(slot, { it.copy(mode = mode) }) { done -> control.eqSet(slot, mode = mode, done = done) }
    }

    override suspend fun pick(slot: String, kind: EqKind, key: String): EqOutcome = when (kind) {
        EqKind.Preset -> set(slot, { it.copy(mode = Enums.EqMode.graphic, graphicKey = key) }) { done -> control.eqSet(slot, mode = Enums.EqMode.graphic, graphicKey = key, done = done) }
        else -> set(slot, { it.copy(key = key) }) { done -> control.eqSet(slot, key = key, done = done) }
    }

    override suspend fun save(slot: String): EqSaved = EqSaved(preset(Enums.EqPresetOp.save, slot, null, null, modeOf(slot), false), "")

    override suspend fun update(slot: String, name: String): EqOutcome {
        val eq = view(slot) ?: return EqOutcome.Failed
        val graphic = modeOf(slot) != null
        val origin = originOf(eq, graphic) ?: return EqOutcome.Failed
        if (originName(eq, graphic) != name) return EqOutcome.Failed
        return preset(Enums.EqPresetOp.update, slot, origin, null, modeOf(slot), false).let { if (it == EqOutcome.Stale) EqOutcome.Failed else it }
    }

    override suspend fun resetCustom(slot: String): EqOutcome {
        if (preset(Enums.EqPresetOp.resetCustom, slot, null, null, modeOf(slot), false) == EqOutcome.Done) return EqOutcome.Done
        say(NOT_RESET, "")
        return EqOutcome.Failed
    }

    override suspend fun delete(slot: String, key: String): EqOutcome = preset(Enums.EqPresetOp.remove, null, key, null, modeOf(slot), false)

    override fun renameRefusal(slot: String, key: String, name: String): String? {
        val eq = view(slot)
        val names = listOfNotNull(eq?.graphicNames, eq?.names).firstOrNull { l -> l.any { it.key == key } }.orEmpty().filter { '/' in it.key }
        val fold = AutoEq.foldKey(name)
        return when {
            names.any { it.key == key && (it.name ?: it.key) == name } -> null
            !AutoEq.validName(name) -> NAME_NOT_ALLOWED
            names.any { it.key != key && AutoEq.foldKey(it.name ?: it.key) == fold } -> NAME_TAKEN
            else -> null
        }
    }

    override suspend fun rename(slot: String, key: String, name: String): EqOutcome = preset(Enums.EqPresetOp.rename, null, key, name, opened[key], true)

    override fun import(slot: String) = imports(slot)

    override fun export(slot: String) {
        val eq = view(slot) ?: return
        val key = keyOf(slot) ?: return
        val mode = modeOf(slot)
        val name = nameOf(eq, key, mode != null)
        control.eqExport(slot, key, mode) { r -> exported(r, name)?.let { (line, title) -> say(line, title) } }
    }

    private fun say(line: String, title: String) {
        said = line to title
        toast(line, title)
    }

    private fun exported(r: Session.Result, name: String): Pair<String, String>? = when (r) {
        is Session.Result.Ok -> EXPORTED to (EqPresetReply.from(r.body).file?.let { if (it.lowercase().endsWith(INI)) EqSlots.presetName(it) else EqSlots.sourceName(it) } ?: name)
        is Session.Result.Failed -> when {
            r.error.code == Err.readOnly || r.error.code == Err.noSpace || r.error.text == CardView.REFUSED -> r.error.text.orEmpty() to r.error.detail.orEmpty()
            r.error.code == Err.busy -> NOT_EXPORTED to Apps.BUSY
            else -> null
        }
        Session.Result.Timeout, Session.Result.Closed -> NOT_EXPORTED to Apps.NO_ANSWER
        else -> null
    }

    override suspend fun preamp(slot: String, preamp10: Int): EqOutcome = profile(slot) { it.copy(preamp10 = preamp10) }

    override suspend fun band(slot: String, band: Int, field: EqField, value: Int): EqOutcome =
        profile(slot) { p -> p.copy(bands = p.bands.mapIndexed { i, b -> if (i == band) b.with(field, value) else b }) }

    override suspend fun gain(slot: String, band: Int, gain10: Int): EqOutcome {
        val g = view(slot)?.gains ?: return EqOutcome.Refused
        val edited = g.bands.mapIndexed { i, b -> if (i == band) b.copy(gain10 = gain10) else b }
        return set(slot, { m -> m.copy(gains = m.gains?.let { it.copy(bands = it.bands.mapIndexed { i, b -> if (i == band) b.copy(gain10 = gain10) else b }) }) }) { done ->
            control.eqSet(slot, mode = Enums.EqMode.graphic, gains = edited, done = done)
        }
    }

    override suspend fun add(slot: String, band: EqBand): EqOutcome = profile(slot) { it.copy(bands = it.bands + band.band()) }

    override suspend fun remove(slot: String): EqOutcome = profile(slot) { it.copy(bands = it.bands.dropLast(1)) }

    override fun snapshot(slot: String): EqSnap = Snap(view(slot))

    override suspend fun restore(slot: String, snap: EqSnap): EqOutcome {
        val m = (snap as Snap).m ?: return EqOutcome.Refused
        val now = device().eq[slot] ?: return EqOutcome.Refused
        if (now.target != m.target) return EqOutcome.Stale
        val sent = laid.any { it.slot == slot }
        val para = sent || now.key != m.key || now.ints != m.ints
        val graph = sent || now.graphicKey != m.graphicKey || now.gains != m.gains
        if (!para && !graph && now.mode == m.mode && now.on == m.on) return EqOutcome.Done
        val lay = { e: EqMirror -> e.copy(key = m.key, ints = m.ints, mode = m.mode, graphicKey = m.graphicKey, gains = m.gains, on = m.on) }
        if (m.key == EqSlots.DEFAULT || m.graphicKey == EqSlots.DEFAULT) return set(slot, lay, true) { done -> control.eqSet(slot, key = EqSlots.DEFAULT, done = done) }
        return set(slot, lay, true) { done ->
            control.eqSet(
                slot,
                key = m.key.takeIf { para },
                ints = m.ints.takeIf { para && m.key == CUSTOM },
                mode = m.mode,
                graphicKey = m.graphicKey.takeIf { graph },
                gains = m.gains?.bands.takeIf { graph && m.graphicKey == CUSTOM },
                on = m.on,
                done = done,
            )
        }
    }
}
