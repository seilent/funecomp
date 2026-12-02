package net.seilent.funecomp.state

class LastSent {
    var end: Boolean? = null
        private set

    fun sendEnd(on: Boolean) {
        end = on
    }

    fun endReplied(on: Boolean) {
        if (end == on) end = null
    }

    fun clear() {
        end = null
    }
}
