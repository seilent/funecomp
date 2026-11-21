package net.seilent.funecomp

import net.seilent.funecomp.linkapi.LinkCore
import net.seilent.funecomp.linkapi.LinkVolume
import net.seilent.funekit.screens.host.VolumeLevel

object Links {
    val core: LinkCore by lazy { LinkCore(Remote) }
    val volume: VolumeLevel by lazy { Level(LinkVolume(core)) }
}

private class Level(private val v: LinkVolume) : VolumeLevel {
    override fun percent(): Int = v.percent()

    override fun stepPct(): Int = v.stepPct()

    override suspend fun step(detents: Int) = v.step(detents)

    override suspend fun set(pct: Int) = v.set(pct)

    override fun maxPct(): Int? = v.maxPct()
}
