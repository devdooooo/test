package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EmptyArrowTest {
    private val zero = SlotNum.ZERO
    private val none = SlotNum.NONE

    /** 숫자가 없다가 소울 뒤 잠깐 어두워진 기록이에요. */
    @Test fun shortCooldownNeverReturnsZero() {
        for (last in listOf<Int?>(null, 50, 9000)) {
            val empty = EmptyArrow()
            val track = ArrowTrack(last, 0L)
            val readings = List(16) { none } + List(3) { zero } + none
            readings.forEachIndexed { i, raw ->
                val at = i * 1000L
                val value = empty.feed(raw, at)
                assertSame("직전 $last, $i", none, value)
                assertNull("직전 $last, $i", track.feed(value, 100, at))
                assertEquals(i in 16..18, empty.pending)
                assertEquals(i == 16, empty.started)
            }
        }
    }

    @Test fun exactlyEightSeconds() {
        val empty = EmptyArrow()
        for (i in 0..7) {
            assertSame(none, empty.feed(zero, i * 1000L))
            assertTrue(empty.pending)
            assertEquals(i == 0, empty.started)
        }
        assertSame(none, empty.feed(zero, 7999L))
        assertSame(zero, empty.feed(zero, 8000L))
        assertFalse(empty.pending)
        assertFalse(empty.started)
        assertSame(zero, empty.feed(zero, 9000L))
    }

    @Test fun threeReadingsRequired() {
        val empty = EmptyArrow()
        assertSame(none, empty.feed(zero, 1000L))
        assertSame(none, empty.feed(zero, 7000L))
        assertSame(zero, empty.feed(zero, 9000L))
        assertFalse(empty.pending)
    }

    @Test fun unreadableOrNumberRestarts() {
        for (interrupt in listOf(none, SlotNum("1234"), SlotNum("1*"), SlotNum("0"))) {
            val empty = EmptyArrow()
            assertSame(none, empty.feed(zero, 0L))
            assertSame(none, empty.feed(zero, 4000L))
            assertSame(interrupt, empty.feed(interrupt, 5000L))
            assertFalse(empty.pending)
            assertSame(none, empty.feed(zero, 8000L))
            assertTrue(empty.started)
            assertSame(none, empty.feed(zero, 12000L))
            assertSame(zero, empty.feed(zero, 16000L))
            assertSame(interrupt, empty.feed(interrupt, 17000L))
            assertSame(none, empty.feed(zero, 18000L))
            assertTrue(empty.started)
        }
    }

    @Test fun moreThanTenSecondsRestarts() {
        val empty = EmptyArrow()
        assertSame(none, empty.feed(zero, 0L))
        assertSame(none, empty.feed(zero, 4000L))
        assertSame(none, empty.feed(zero, 14001L))
        assertTrue(empty.started)
        assertSame(none, empty.feed(zero, 18001L))
        assertSame(zero, empty.feed(zero, 22001L))
        assertSame(none, empty.feed(zero, 32002L))
        assertTrue(empty.started)
    }

    @Test fun tenSecondsKeepsReading() {
        val empty = EmptyArrow()
        assertSame(none, empty.feed(zero, 0L))
        assertSame(none, empty.feed(zero, 4000L))
        assertSame(zero, empty.feed(zero, 14000L))
    }

    @Test fun threeSecondTabGap() {
        val empty = EmptyArrow()
        val track = ArrowTrack(null, 0L)
        for (i in 0..5) {
            val at = i * 3000L
            val value = empty.feed(zero, at)
            assertSame(if (i < 3) none else zero, value)
            assertEquals(i < 3, empty.pending)
            assertEquals(if (i < 4) null else 0, track.feed(value, 100, at))
        }
    }

    @Test fun thirtySecondTabGapNeverConfirms() {
        val empty = EmptyArrow()
        val track = ArrowTrack(null, 0L)
        repeat(12) { i ->
            val at = i * 30000L
            val value = empty.feed(zero, at)
            assertSame(none, value)
            assertTrue(empty.pending)
            assertTrue(empty.started)
            assertNull(track.feed(value, 100, at))
        }
    }

    @Test fun trackStillRequiresTwoReadingsWithoutLast() {
        val empty = EmptyArrow()
        val track = ArrowTrack(null, 0L)
        fun read(at: Long) = track.feed(empty.feed(zero, at), 100, at)
        assertNull(read(0L))
        assertNull(read(4000L))
        assertNull(read(8000L))
        assertFalse(empty.pending)
        assertTrue(track.doubt)
        assertEquals(0, read(9000L))
        assertFalse(track.doubt)
    }

    @Test fun trackStillRequiresThreeForLargeDrop() {
        val empty = EmptyArrow()
        val track = ArrowTrack(9000, 0L)
        fun read(at: Long) = track.feed(empty.feed(zero, at), 100, at)
        assertNull(read(0L))
        assertNull(read(3000L))
        assertNull(read(6000L))
        assertNull(read(9000L))
        assertNull(read(12000L))
        assertEquals(0, read(15000L))
        assertFalse(track.doubt)
    }

    @Test fun normalNumbersStayUnchanged() {
        val empty = EmptyArrow()
        val before = ArrowTrack(500, 0L)
        val after = ArrowTrack(500, 0L)
        listOf("499", "498", "49*", "496", "", "494", "493").forEachIndexed { i, text ->
            val raw = SlotNum(text)
            val at = (i + 1) * 1000L
            val checked = empty.feed(raw, at)
            assertSame(raw, checked)
            assertFalse(empty.pending)
            assertEquals(before.feed(raw, 100, at), after.feed(checked, 100, at))
            assertEquals(before.doubt, after.doubt)
        }
    }
}
