package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SellScrollTest {
    @Test
    fun topSellRowContinuesScrolling() {
        assertEquals(514, SellScroll.nextY(554, 0, 75, true))
        assertEquals(514, SellScroll.nextY(554, 0, 100, true))
        assertEquals(514, SellScroll.nextY(554, 0, 151, true))
    }

    @Test
    fun noTopSellRowStopsScrolling() {
        assertNull(SellScroll.nextY(554, 0, null, true))
        assertNull(SellScroll.nextY(554, 0, 170, true))
        assertNull(SellScroll.nextY(554, 0, 74, true))
        assertNull(SellScroll.nextY(554, 0, 300, true))
    }

    @Test
    fun stationaryListMovesTapHigher() {
        assertEquals(494, SellScroll.nextY(554, 1, 100, false))
        assertEquals(454, SellScroll.nextY(514, 1, 100, false))
    }

    @Test
    fun stationaryListStillRequiresTopSellRow() {
        assertNull(SellScroll.nextY(514, 1, null, false))
        assertNull(SellScroll.nextY(514, 1, 170, false))
    }

    @Test
    fun stopsAtTopOrAttemptLimit() {
        assertEquals(60, SellScroll.nextY(80, 2, 100, true))
        assertEquals(60, SellScroll.nextY(100, 1, 100, false))
        assertNull(SellScroll.nextY(60, 3, 100, true))
        assertNull(SellScroll.nextY(60, 3, 100, false))
        assertNull(SellScroll.nextY(59, 3, 100, true))
        assertEquals(160, SellScroll.nextY(200, 7, 100, true))
        assertNull(SellScroll.nextY(200, 8, 100, true))
        assertNull(SellScroll.nextY(200, 8, 100, false))
    }

    @Test
    fun newlyPressedRowChecksOnceMoreAbove() {
        assertEquals(514, SellScroll.nextY(554, 0, 400, true, pressed = 1))
        assertNull(SellScroll.nextY(514, 1, 500, true, pressed = 0))
    }

    @Test
    fun shortListStopsAfterTwoUnmovedTaps() {
        assertEquals(494, SellScroll.nextY(554, 1, 100, false))
        assertNull(SellScroll.nextY(494, 2, 100, false))
    }

    @Test
    fun atMostEightUpwardTaps() {
        var y = SellScroll.BOTTOM_Y
        var attempts = 0
        while (true) {
            val next = SellScroll.nextY(y, attempts, 100, true) ?: break
            assertTrue(next < y)
            y = next
            attempts++
            assertTrue(attempts <= SellScroll.MAX_TRIES)
        }
        assertEquals(8, attempts)
        assertEquals(234, y)
    }

    @Test
    fun bottomAllowsUnreadableQuantity() {
        assertTrue(SellScroll.shouldPress(true, null, null))
        assertTrue(SellScroll.shouldPress(true, 0, null))
        assertFalse(SellScroll.shouldPress(true, 1, null))
        assertFalse(SellScroll.shouldPress(true, 10, null))
    }

    @Test
    fun overlappingRowsRequireConfirmedZero() {
        assertTrue(SellScroll.shouldPress(false, 0, null))
        assertFalse(SellScroll.shouldPress(false, 1, null))
        assertFalse(SellScroll.shouldPress(false, 2, null))
        assertFalse(SellScroll.shouldPress(false, null, null))
        assertTrue(SellScroll.shouldPress(false, null, 0))
        assertFalse(SellScroll.shouldPress(false, null, 1))
        assertFalse(SellScroll.shouldPress(false, null, 10))
    }

    @Test
    fun readableFirstQuantityWins() {
        assertFalse(SellScroll.shouldPress(false, 1, 0))
        assertTrue(SellScroll.shouldPress(false, 0, 1))
    }
}
