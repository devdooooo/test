package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrowLowTest {
    private suspend fun settle(vararg values: Int): SlotNum.Range {
        var i = 0
        return settleArrow(values.size, 500L, {}) { SlotNum(values[i++].toString()) }
    }

    private suspend fun settleSlots(vararg values: SlotNum): SlotNum.Range {
        var i = 0
        return settleArrow(values.size, 500L, {}) { values[i++] }
    }

    @Test
    fun actualHuntReturnsOnSecondLow() = runBlocking {
        val track = ArrowTrack(348, 0L)
        val records = listOf(
            intArrayOf(296, 295, 294, 293),
            intArrayOf(285, 284, 282, 282),
            intArrayOf(273, 272, 271, 270),
            intArrayOf(261, 260, 259, 258),
            intArrayOf(249, 248, 247, 246),
            intArrayOf(239, 238, 237, 236),
            intArrayOf(228, 227, 226, 225),
            intArrayOf(219, 218, 217, 216),
            intArrayOf(208, 208)
        )
        var lowArrow = 0
        var returned = -1
        var reads = 0
        for ((i, values) in records.withIndex()) {
            val r = settle(*values)
            val n = track.feed(arrowNum(r), 300, 31_000L + i * 6000L)
            reads++
            assertFalse(track.doubt)
            assertEquals(values[1], n)
            if (n != null) {
                if (n <= 300) lowArrow++ else lowArrow = 0
                if (lowArrow >= 2) {
                    returned = n
                    break
                }
            }
        }
        assertEquals(2, reads)
        assertEquals(2, lowArrow)
        assertEquals(284, returned)
        assertTrue(returned in 282..295)

        // 예전에는 208발까지 내려갔던 기록도 각각 확정됨
        for (values in records) {
            assertEquals(values[1], settle(*values).exact)
        }
    }

    @Test
    fun decreasingCountsUseLatestValue() = runBlocking {
        assertEquals(599, settle(600, 599, 598, 597).exact)
        assertEquals(4285, settle(4286, 4285, 4284, 4283).exact)
        assertEquals(522, settle(524, 522, 521, 520).exact)
        assertEquals(297, settle(300, 297, 295, 294).exact)
        assertEquals(300, settle(300, 300, 299, 298).exact)
        assertEquals(299, settle(298, 300, 299, 298).exact)
    }

    @Test
    fun stopsAfterTwoGoodReads() = runBlocking {
        var reads = 0
        val waits = ArrayList<Long>()
        val r = settleArrow(4, 500L, { waits += it }) {
            reads++
            SlotNum((601 - reads).toString())
        }
        assertEquals(599, r.exact)
        assertEquals(2, reads)
        assertEquals(listOf(500L), waits)
    }

    @Test
    fun increasesAndLargeDropsDoNotSettle() = runBlocking {
        assertNull(settle(300, 301, 302, 303).exact)
        assertNull(settle(348, 344, 340, 336).exact)
        assertNull(settle(348, 34, 348, 34).exact)
        assertEquals(SlotNum.NONE, arrowNum(settle(348, 34, 348, 34)))
        assertEquals(339, settle(348, 100, 340, 339).exact)
    }

    @Test
    fun oneBadReadDoesNotCountAsLow() = runBlocking {
        val track = ArrowTrack(348, 0L)
        var lowArrow = 0
        val bad = arrowNum(settle(100, 100))
        val a = track.feed(bad, 300, 3000L)
        if (a != null && a <= 300) lowArrow++
        assertNull(a)
        assertTrue(track.doubt)
        assertEquals(0, lowArrow)

        val good = arrowNum(settle(341, 340))
        val b = track.feed(good, 300, 6000L)
        if (b != null && b <= 300) lowArrow++
        assertEquals(340, b)
        assertFalse(track.doubt)
        assertEquals(0, lowArrow)
    }

    @Test
    fun emptyNeedsTwoConsecutiveReads() = runBlocking {
        val empty = SlotNum.ZERO
        val none = SlotNum.NONE
        assertFalse(settleSlots(empty).empty)
        assertFalse(settleSlots(empty, none, none, none).empty)
        assertFalse(settleSlots(none, empty, none, empty).empty)
        assertFalse(settleSlots(SlotNum("348"), empty, none, none).empty)
        assertEquals(0, settleSlots(empty, empty).exact)
        assertEquals(0, settleSlots(none, empty, empty, none).exact)
        assertEquals(347, settleSlots(empty, SlotNum("348"), SlotNum("347")).exact)
    }

    @Test
    fun arrowNumKeepsUsableRanges() {
        assertEquals(SlotNum.ZERO, arrowNum(SlotNum.Range(0, 0, "0(빈칸)")))
        assertEquals(SlotNum("295"), arrowNum(SlotNum.Range(295, 295, "295")))
        assertEquals(SlotNum("29*"), arrowNum(SlotNum.Range(290, 299, "29*")))
        assertEquals(SlotNum("?87"), arrowNum(SlotNum.Range(87, 987, "?87")))
        assertEquals(SlotNum("??5*"), arrowNum(SlotNum.Range(50, 9959, "??5*")))
        assertEquals(SlotNum("**55"), arrowNum(SlotNum.Range(1055, 9955, "**55")))
        assertEquals(SlotNum("***"), arrowNum(SlotNum.Range(100, 999, "***")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.Range(0, 87, "0/87")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.Range(34, 348, "348/34")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.Range(0, 99, "??")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.Range(0, 99, "2?")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.Range(0, 99, "")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.Range(0, SlotNum.MAX, "29*")))
        assertEquals(SlotNum.NONE, arrowNum(SlotNum.merge(listOf(SlotNum.NONE))))
    }

    @Test
    fun rangeBelowMinCountsAsLow() {
        val track = ArrowTrack(348, 0L)
        val raw = arrowNum(SlotNum.Range(290, 299, "29*"))
        assertEquals(299, track.feed(raw, 300, 31_000L))
        assertFalse(track.doubt)
        assertEquals(284, track.feed(SlotNum("284"), 300, 37_000L))
        assertFalse(track.doubt)
    }

    @Test
    fun rangeAcrossMinIsNotLow() {
        val track = ArrowTrack(348, 0L)
        val raw = arrowNum(SlotNum.Range(300, 309, "30*"))
        assertNull(track.feed(raw, 300, 20_000L))
        assertFalse(track.doubt)
    }

    @Test
    fun paceUsesDefaultSpeedAndLimits() {
        assertEquals(30_000L, ArrowPace().next(4218, 0L, 300))
        assertEquals(25_000L, ArrowPace().next(348, 0L, 300))
        assertEquals(5000L, ArrowPace().next(305, 0L, 300))
        assertEquals(5000L, ArrowPace().next(295, 0L, 300))
        assertEquals(30_000L, ArrowPace().next(null, 0L, 300))
    }

    @Test
    fun paceUsesMeasuredSpeed() {
        val pace = ArrowPace()
        pace.next(402, 0L, 300)
        val gap = pace.next(348, 30_000L, 300)
        assertTrue("간격 $gap", gap in 27_000L..28_000L)
        assertEquals(5000L, pace.next(305, 54_000L, 300))
        assertTrue(pace.next(305, 60_000L, 300) >= 10_000L)
    }

    @Test
    fun paceUsesFasterOfRecentAndAverage() {
        val pace = ArrowPace()
        pace.next(380, 0L, 300)
        pace.next(340, 10_000L, 300)
        // 최근 1발/초, 처음부터 평균 2.5발/초
        assertEquals(13_000L, pace.next(330, 20_000L, 300))
        // 최근 3발/초, 처음부터 평균 2.6발/초
        assertEquals(6000L, pace.next(315, 25_000L, 300))
    }

    @Test
    fun paceClampsSpeed() {
        val fast = ArrowPace()
        fast.next(550, 0L, 300)
        assertEquals(6000L, fast.next(350, 1000L, 300))

        val slow = ArrowPace()
        slow.next(321, 0L, 300)
        assertEquals(21_000L, slow.next(320, 10_000L, 300))
    }

    @Test
    fun paceResetsAfterIncreaseAndUsesNewMin() {
        val pace = ArrowPace()
        pace.next(380, 0L, 300)
        pace.next(340, 10_000L, 300)
        assertEquals(25_000L, pace.next(348, 20_000L, 300))
        assertEquals(15_000L, pace.next(338, 25_000L, 310))
        assertEquals(5000L, pace.next(328, 30_000L, 325))
    }

    @Test
    fun paceEstimatesCountWithoutChangingHistory() {
        val pace = ArrowPace()
        pace.next(408, 0L, 300)
        assertEquals(25_000L, pace.next(348, 30_000L, 300))
        assertEquals(15_000L, pace.next(null, 40_000L, 300))
        assertEquals(10_000L, pace.next(null, 45_000L, 300))
        assertEquals(5000L, pace.next(null, 50_000L, 300))
        assertEquals(5000L, pace.next(304, 52_000L, 300))
    }

    @Test
    fun simulatedHuntReturnsNearMin() = runBlocking {
        val min = 300
        val speed = 1.7
        for (start in listOf(305, 315, 325, 348, 360, 399, 421, 524, 600, 1000, 4218, 4286)) {
            val track = ArrowTrack(start, 0L)
            val pace = ArrowPace()
            var at = 0L
            var gap = pace.next(start, at, min)
            var lowArrow = 0
            var reads = 0
            var returned = -1
            fun count(ms: Long) = (start - speed * ms / 1000.0).toInt().coerceAtLeast(0)

            while (reads < 200) {
                // 탭 전환과 판독에 합쳐서 약 2초
                at += gap + 1500L
                val r = settleArrow(4, 500L, { at += it }) {
                    SlotNum(count(at).toString())
                }
                reads++
                val n = track.feed(arrowNum(r), min, at)
                assertFalse("시작 $start, 시각 $at, 판독 $r", track.doubt)
                assertTrue(n != null)
                gap = pace.next(n, at, min)
                if (n != null && n <= min) {
                    lowArrow++
                    if (lowArrow >= 2) {
                        returned = n
                        break
                    }
                    gap = 3000L
                } else lowArrow = 0
            }

            assertTrue("시작 $start, 귀환 $returned, 판독 ${reads}회", returned in 270..300)
            // 멀리 있을 때는 30초마다 확인하고 기준 근처에서만 더 읽음
            val maxReads = ((start - min) / speed / 30.0).toInt() + 4
            assertTrue("시작 $start, 판독 ${reads}회, 허용 ${maxReads}회", reads <= maxReads)
        }
    }
}
