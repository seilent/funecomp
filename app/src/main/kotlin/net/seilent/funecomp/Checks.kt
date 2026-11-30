package net.seilent.funecomp

import android.content.Context
import net.seilent.funecomp.push.Firmware

object Checks {
    const val APP = "update"
    const val FIRMWARE = "firmware"
    const val PLAYER = "player"
    const val TIMER_MS = 30L * 60 * 1000
    private const val FLOOR_MS = 10L * 60 * 1000
    private const val RESET = "checkReset"
    const val RATE_LIMITED = "rate limited, try later"

    fun due() {
        Updates.due()
        Firmwares.due()
        Players.due()
    }

    @Synchronized
    fun take(c: Context, feed: String): Boolean {
        if (feed != PLAYER && held(c) != null) return false
        val now = System.currentTimeMillis()
        val last = prefs(c).getLong(last(feed), 0)
        if (now >= last && now - last < FLOOR_MS) return false
        ran(c, feed)
        return true
    }

    fun request(c: Context, feed: String, get: () -> Firmware.Check): Firmware.Check {
        held(c)?.let { return it }
        ran(c, feed)
        return get().also { if (it is Firmware.Check.RateLimited) limit(c, it.until) }
    }

    fun mark(c: Context, feed: String) = ran(c, feed)

    fun noticed(c: Context, key: String): String? = prefs(c).getString(key, null)

    fun notified(c: Context, key: String, tag: String) = prefs(c).edit().putString(key, tag).apply()

    private fun ran(c: Context, feed: String) = prefs(c).edit().putLong(last(feed), System.currentTimeMillis()).apply()

    private fun held(c: Context): Firmware.Check.RateLimited? {
        val until = prefs(c).getLong(RESET, 0)
        val now = System.currentTimeMillis()
        return if (now < until && until - now <= Firmware.HOUR_MS) Firmware.Check.RateLimited(until) else null
    }

    private fun limit(c: Context, until: Long) {
        val now = System.currentTimeMillis()
        prefs(c).edit().putLong(RESET, until.coerceIn(now, now + Firmware.HOUR_MS)).apply()
    }

    private fun last(feed: String) = "${feed}Check"

    private fun prefs(c: Context) = c.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE)
}
