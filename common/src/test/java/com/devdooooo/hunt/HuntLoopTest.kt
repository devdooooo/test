package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HuntLoopTest {
    private val start = 10_000L
    private val minute = 60_000L

    @Test
    fun defaultTwentyMinutes() {
        assertFalse(huntLoopDue(true, 20, start, start))
        assertFalse(huntLoopDue(true, 20, start, start + 20 * minute - 1))
        assertTrue(huntLoopDue(true, 20, start, start + 20 * minute))
        assertTrue(huntLoopDue(true, 20, start, start + 21 * minute))
    }

    @Test
    fun disabledNeverReturns() {
        assertFalse(huntLoopDue(false, 20, start, start + 100 * minute))
    }

    @Test
    fun invalidStartOrClockDoesNotReturn() {
        assertFalse(huntLoopDue(true, 20, 0L, 30 * minute))
        assertFalse(huntLoopDue(true, 20, -1L, 30 * minute))
        assertFalse(huntLoopDue(true, 20, start, start - 1))
    }

    @Test
    fun invalidMinutesDoNotReturn() {
        for (min in listOf(Int.MIN_VALUE, -1, 0, 601, Int.MAX_VALUE)) {
            assertFalse(huntLoopDue(true, min, start, start + 1000 * minute))
        }
    }

    @Test
    fun minimumAndMaximumMinutes() {
        assertFalse(huntLoopDue(true, 1, start, start + minute - 1))
        assertTrue(huntLoopDue(true, 1, start, start + minute))
        assertFalse(huntLoopDue(true, 600, start, start + 600 * minute - 1))
        assertTrue(huntLoopDue(true, 600, start, start + 600 * minute))
    }

    @Test
    fun changingMinutesTakesEffectImmediately() {
        val now = start + 15 * minute
        assertFalse(huntLoopDue(true, 20, start, now))
        assertTrue(huntLoopDue(true, 10, start, now))
        assertFalse(huntLoopDue(true, 30, start, now))
        assertFalse(huntLoopDue(false, 10, start, now))
        assertTrue(huntLoopDue(true, 10, start, now))
    }

    @Test
    fun eachHuntStartsNewLoop() {
        val end = start + 20 * minute
        assertTrue(huntLoopDue(true, 20, start, end))

        val nextStart = end + 5 * minute
        assertFalse(huntLoopDue(true, 20, nextStart, nextStart))
        assertFalse(huntLoopDue(true, 20, nextStart, nextStart + 19 * minute))
        assertTrue(huntLoopDue(true, 20, nextStart, nextStart + 20 * minute))
    }

    @Test
    fun pausedHuntClockDoesNotAdvance() {
        val beforePause = start + 19 * minute
        val afterPause = beforePause
        assertFalse(huntLoopDue(true, 20, start, beforePause))
        assertFalse(huntLoopDue(true, 20, start, afterPause))
        assertTrue(huntLoopDue(true, 20, start, afterPause + minute))
    }

    @Test
    fun stopAfterFortyFiveMinutesAcrossThreeHunts() {
        val firstEnd = start + 20 * minute
        assertFalse(huntStopDue(45, 0L, start, firstEnd))
        val firstCarry = nextHuntCarryMs(true, 0L, start, firstEnd)
        assertEquals(20 * minute, firstCarry)

        val secondStart = firstEnd + 7 * minute
        val secondEnd = secondStart + 20 * minute
        assertFalse(huntStopDue(45, firstCarry, secondStart, secondEnd))
        val secondCarry = nextHuntCarryMs(true, firstCarry, secondStart, secondEnd)
        assertEquals(40 * minute, secondCarry)

        val thirdStart = secondEnd + 8 * minute
        assertFalse(huntStopDue(45, secondCarry, thirdStart, thirdStart + 5 * minute - 1))
        assertTrue(huntStopDue(45, secondCarry, thirdStart, thirdStart + 5 * minute))
        assertFalse(huntLoopDue(true, 20, thirdStart, thirdStart + 5 * minute))
    }

    @Test
    fun stopAndLoopCanBecomeDueTogether() {
        val now = start + 20 * minute
        assertTrue(huntStopDue(20, 0L, start, now))
        assertTrue(huntLoopDue(true, 20, start, now))
        assertTrue(huntStopDue(40, 20 * minute, start, now))
    }

    @Test
    fun otherReturnResetsCarry() {
        val carry = nextHuntCarryMs(false, 40 * minute, start, start + 3 * minute)
        assertEquals(0L, carry)

        val nextStart = start + 10 * minute
        assertFalse(huntStopDue(45, carry, nextStart, nextStart + 5 * minute))
    }

    @Test
    fun carryUsesActualElapsedTime() {
        val end = start + 20 * minute + 3500L
        val carry = nextHuntCarryMs(true, 0L, start, end)
        assertEquals(20 * minute + 3500L, carry)

        val nextStart = end + 10 * minute
        assertFalse(huntStopDue(40, carry, nextStart, nextStart + 20 * minute - 3501L))
        assertTrue(huntStopDue(40, carry, nextStart, nextStart + 20 * minute - 3500L))
    }

    @Test
    fun disabledStopDoesNotInterfereWithLoop() {
        val now = start + 20 * minute
        assertFalse(huntStopDue(0, 100 * minute, start, now))
        assertTrue(huntLoopDue(true, 20, start, now))
    }

    @Test
    fun stopCanRemainEnabledWhenLoopIsOff() {
        val now = start + 25 * minute
        assertFalse(huntLoopDue(false, 20, start, now))
        assertTrue(huntStopDue(45, 20 * minute, start, now))
    }

    @Test
    fun invalidStopValuesAndTimes() {
        assertFalse(huntStopDue(-1, 0L, start, start + minute))
        assertFalse(huntStopDue(601, 0L, start, start + 700 * minute))
        assertFalse(huntStopDue(20, 0L, 0L, 30 * minute))
        assertFalse(huntStopDue(20, 0L, start, start - 1))
        assertFalse(huntStopDue(20, -1L, start, start + 19 * minute))
        assertTrue(huntStopDue(20, 25 * minute, start, start))
    }

    @Test
    fun invalidCarryTimesResetSafely() {
        assertEquals(0L, nextHuntCarryMs(true, 20 * minute, 0L, 30 * minute))
        assertEquals(0L, nextHuntCarryMs(true, 20 * minute, start, start - 1))
        assertEquals(minute, nextHuntCarryMs(true, -1L, start, start + minute))
    }
}
