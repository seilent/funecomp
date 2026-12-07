package net.seilent.funecomp

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.SettingsMirror
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.Scheme

object Grounds {
    private const val KEY = "background"
    private const val BLACK = "black"
    private const val GRAY = "gray"
    private const val STORED = "background."
    private const val EXTRA = "black"
    private const val FEATURE = "settings"
    private val lock = Any()
    private var unit: String? = null

    private var stored by mutableStateOf<String?>(null)

    private fun scheme(word: String?) = if (word == BLACK) Scheme.Black else Scheme.Dark

    fun wanted(s: SettingsMirror) = scheme(if (s.rev < 0) stored else s.values[KEY])

    fun known(d: DeviceState) = d.settings.rev >= 0 || !d.has(FEATURE)

    fun load(c: Context, spec: String?) = synchronized(lock) {
        val dap = spec?.let { BindTokens.key(it) }
        unit = dap
        stored = dap?.let { prefs(c).getString(STORED + it, null) }
    }

    fun store(c: Context, dap: String, s: SettingsMirror) {
        if (s.rev < 0) return
        val word = s.values[KEY] ?: GRAY
        synchronized(lock) {
            val p = prefs(c)
            if (p.getString(STORED + dap, null) != word) p.edit().putString(STORED + dap, word).apply()
            if (dap == unit) stored = word
        }
    }

    fun pass(i: Intent): Intent = i.putExtra(EXTRA, Ink.scheme == Scheme.Black)

    fun take(i: Intent) {
        Ink.scheme = if (i.getBooleanExtra(EXTRA, false)) Scheme.Black else Scheme.Dark
    }

    private fun prefs(c: Context) = c.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE)
}
