package net.seilent.funecomp

import net.seilent.funecomp.push.FwKeys

object PlayerSeam {
    @Volatile var base = "https://funeos.com"
        private set
    @Volatile var keys = FwKeys.RELEASE
        private set
    @Volatile var feedKeys = FwKeys.FEED
        private set

    fun set(base: String, keys: FwKeys, feedKeys: FwKeys) {
        this.base = base
        this.keys = keys
        this.feedKeys = feedKeys
    }
}
