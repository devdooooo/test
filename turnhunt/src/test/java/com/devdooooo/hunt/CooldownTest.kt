package com.devdooooo.hunt

import org.junit.Test
import org.junit.Assert.*

class CooldownTest {
    private fun xp(pct: Double) = Report.Exp(40, pct)

    @Test fun countsEdgesAndIgnoresDuplicateFrames() {
        val rate = CooldownRate()
        rate.observe(0, true, xp(9.0))
        rate.observe(200, false, xp(10.0))
        assertNull(rate.total(200))
        rate.observe(400, true, xp(10.0))
        rate.observe(600, true, xp(10.1))
        rate.observe(800, true, xp(10.2))
        rate.observe(1000, false, xp(10.2))
        rate.observe(1200, true, xp(10.2))
        rate.observe(1400, false, xp(10.2))
        rate.observe(1600, true, null)
        rate.observe(1800, false, null)
        val result = rate.total(2000)!!
        assertEquals(3, result.tries)
        assertEquals(1, result.hit)
        assertEquals(1, result.miss)
        assertTrue(Report.cooldownText(listOf(result, Report.Undead(2000, 10, 10, 0, 0, 0)), 0, 2000).contains("50%"))
    }

    @Test fun levelUpAndLostImage() {
        val r = CooldownRate()
        r.observe(0, false, xp(99.9))
        r.observe(230, true, Report.Exp(41, 0.1))
        r.observe(500, false, Report.Exp(41, 0.1))
        r.observe(1900, true, xp(30.0))
        assertEquals(1, r.total(2000)!!.tries)
        assertEquals(1, r.total(2000)!!.hit)
        assertNull(TurnIcon.read(ByteArray(324*160)))
    }
}
