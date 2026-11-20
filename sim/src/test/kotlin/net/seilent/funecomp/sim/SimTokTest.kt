package net.seilent.funecomp.sim

import net.seilent.funecomp.sim.gen.SimTok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class SimTokTest {
    @Test
    fun eachBoardTakesItsOwnTokenFile() {
        assertEquals(55f, SimTok.ap80.settings_brightnessDefault)
        assertEquals(35f, SimTok.v1.settings_brightnessDefault)
        assertEquals(35f, SimTok.r1.settings_brightnessDefault)
        assertEquals("50,55,60,65,70,75,80,85,90,95,100", SimTok.ap80.settings_maxVolumeSteps)
        assertEquals("5,10,15,20,25,30,35,40,45,50,55,60,65,70,75,80,85,90,95,100", SimTok.v1.settings_maxVolumeSteps)
        assertEquals("0,10,15,20,25,30,35,40,45,50,55,60,65,70,75,80,85,90,95,100", SimTok.ap80.settings_powerOnSteps)
        assertEquals("0,1,5,10,15,20,25,30,35,40,45,50,55,60,65,70,75,80,85,90,95,100", SimTok.r1.settings_powerOnSteps)
    }

    @Test
    fun ofNamesEachSimBoard() {
        assertSame(SimTok.ap80, SimTok.of("ap80"))
        assertSame(SimTok.v1, SimTok.of("v1"))
        assertSame(SimTok.r1, SimTok.of("r1"))
        assertThrows(IllegalArgumentException::class.java) { SimTok.of("a105") }
    }
}
