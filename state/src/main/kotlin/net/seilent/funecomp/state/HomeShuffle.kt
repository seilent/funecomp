package net.seilent.funecomp.state

class HomeShuffle {
    class Tap internal constructor(internal val done: (Boolean) -> Unit = {}) {
        internal var replied = false
        internal var landed = false
    }

    private var armed: Tap? = null

    @Synchronized
    fun tap(done: (Boolean) -> Unit = {}): Tap {
        armed?.let(::drop)
        return Tap(done).also { armed = it }
    }

    @Synchronized
    fun replied(t: Tap, code: Int?): Boolean {
        if (armed !== t) return false
        if (code != null) {
            drop(t)
            return false
        }
        t.replied = true
        return due(t)
    }

    @Synchronized
    fun landed(t: Tap, ok: Boolean): Boolean {
        if (armed !== t || t.landed) return false
        if (!ok) {
            drop(t)
            return false
        }
        t.landed = true
        return due(t)
    }

    @Synchronized
    fun end() {
        armed?.let(::drop)
    }

    private fun drop(t: Tap) {
        armed = null
        t.done(false)
    }

    private fun due(t: Tap): Boolean {
        if (!t.replied || !t.landed) return false
        armed = null
        t.done(true)
        return true
    }
}
