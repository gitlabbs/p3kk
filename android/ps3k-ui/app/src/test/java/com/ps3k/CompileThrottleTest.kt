package com.ps3k

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompileThrottleTest {
    private fun input(
        screenOn: Boolean = true,
        availMb: Long = 3000,
        lowMemory: Boolean = false,
        thermal: Int = 0,
        battery: Int = 80,
        charging: Boolean = false,
    ) = CompileThrottle.Input(screenOn, availMb, lowMemory, thermal, battery, charging)

    @Test fun lightUseGetsTwo() {
        assertEquals(2, CompileThrottle.decide(input(availMb = 2500)).allowed)
    }

    @Test fun heavyAppGetsOne() {
        assertEquals(1, CompileThrottle.decide(input(availMb = 1500)).allowed)
    }

    @Test fun quietScreenOffGetsThree() {
        assertEquals(3, CompileThrottle.decide(input(screenOn = false, availMb = 2000)).allowed)
    }

    @Test fun screenOffButTightMemoryGetsFewer() {
        assertEquals(2, CompileThrottle.decide(input(screenOn = false, availMb = 1100)).allowed)
        assertEquals(1, CompileThrottle.decide(input(screenOn = false, availMb = 900)).allowed)
    }

    @Test fun pausesWhenMemoryRunsOut() {
        assertTrue(CompileThrottle.decide(input(availMb = 600)).paused)
        assertTrue(CompileThrottle.decide(input(lowMemory = true)).paused)
    }

    @Test fun pausesWhenHotOrBatteryLow() {
        assertTrue(CompileThrottle.decide(input(thermal = 3)).paused)
        assertTrue(CompileThrottle.decide(input(battery = 10)).paused)
        assertFalse(CompileThrottle.decide(input(battery = 10, charging = true)).paused)
        assertEquals(1, CompileThrottle.decide(input(thermal = 2)).allowed)
    }

    @Test fun governorLowersAtOnceAndRaisesSlowly() {
        val g = CompileThrottle.Governor(raiseAfter = 3)
        assertEquals(1, g.next(input(availMb = 1500)).allowed)
        // Memory frees up: not raised on the first two samples.
        assertEquals(1, g.next(input(availMb = 2600)).allowed)
        assertEquals(1, g.next(input(availMb = 2600)).allowed)
        assertEquals(2, g.next(input(availMb = 2600)).allowed)
        // A drop applies immediately.
        assertTrue(g.next(input(availMb = 500)).paused)
        // And a single good sample does not unpause.
        assertTrue(g.next(input(availMb = 2600)).paused)
    }
}
