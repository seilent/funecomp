package net.seilent.funecomp.ui

import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.state.DeviceState

class DeviceRows(private val device: () -> DeviceState, private val control: Control) {
    class Item(val row: Row, val value: String?, val live: String?) {
        val key: String? get() = row.key
    }

    fun rows(): List<Item> {
        val d = device()
        return d.schema.rows.map { r -> Item(r, r.key?.let { d.settings.values[it] }, d.liveWord(r.key)) }
    }

    fun set(values: List<Pair<String, String>>, done: (Int?) -> Unit = {}) = control.set(values, done)

    fun action(key: String, done: (Int?, String?) -> Unit = { _, _ -> }): Boolean {
        val cmd = rows().firstOrNull { it.key == key }?.row?.actionCmd() ?: return false
        control.action(cmd, done = done)
        return true
    }

    fun draft(key: String, value: String, pending: () -> Unit = {}, done: (Int?, String?) -> Unit = { _, _ -> }): Boolean {
        val (kind, role) = draftKind(key) ?: return false
        control.draft(kind, value, role, pending = pending, done = done)
        return true
    }
}
