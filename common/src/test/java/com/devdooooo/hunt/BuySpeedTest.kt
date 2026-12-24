package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 구매 대기 줄이기: 빨리 넘어가도 확인은 그대로 (Doo 12/24) */
class BuySpeedTest {
    @Test fun quantityNeedsTwoMatchingLooks() {
        val q = QuickQty(40, 100)
        assertFalse(q.feed(0, 4000, 100))
        assertFalse("너무 붙어 있으면 두 번으로 안 침", q.feed(100, 4000, 100))
        assertTrue(q.feed(200, 4000, 100))
    }

    @Test fun wrongOrUnreadQuantityIsNeverAccepted() {
        for ((total, cell) in listOf<Pair<Int?, Int?>>(4000 to null, null to 100, 4000 to 10, 400 to 100, 4000 to 0)) {
            val q = QuickQty(40, 100)
            for (t in 0L..3000L step 100L) assertFalse("$total $cell", q.feed(t, total, cell))
        }
        // 맞는 것 사이에 틀린 것이 끼면 처음부터
        val q = QuickQty(40, 100)
        q.feed(0, 4000, 100); q.feed(150, 400, 10)
        assertFalse(q.feed(300, 4000, 100)); assertTrue(q.feed(500, 4000, 100))
    }

    /** [reads] = 칸마다 차례로 읽히는 값 */
    private fun settle(vararg reads: List<String>): Pair<List<SlotNum.Range>, Int> {
        var waits = 0; val at = IntArray(reads.size)
        val r = runBlocking { settleSlots(reads.size, 4, 500, { waits++ }) { k -> SlotNum(reads[k][at[k]++]) } }
        return r to waits
    }

    @Test fun slotsOfOneTabShareTheWait() {
        val (r, waits) = settle(listOf("130", "130"), listOf("12", "12"), listOf("4435", "4435"))
        assertEquals(listOf(130, 12, 4435), r.map { it.exact }); assertEquals(1, waits)
    }

    @Test fun eachSlotStillNeedsTheSameNumberTwice() {
        val (r, waits) = settle(listOf("130", "130"), listOf("12", "72", "72"), listOf("", "", "", ""))
        assertEquals(130, r[0].exact); assertEquals(72, r[1].exact); assertFalse(r[2].known); assertEquals(3, waits)
        // 한 칸씩 읽을 때([settleSlot])와 같은 결과
        for (l in listOf(listOf("9", "8", "9", "8"), listOf("1*", "12", "1*", "12"), listOf("5", "5"))) {
            var i = 0
            assertEquals(runBlocking { settleSlot(4, 500, {}) { SlotNum(l[i++]) } }, settle(l).first[0])
        }
    }

    @Test fun listStopsOnlyWhenNothingMoved() {
        val a = FloatArray(1000) { if (it % 10 == 0) 200f else 20f }
        assertFalse(listMoved(a, a.copyOf()))
        assertFalse("조금 깜빡임", listMoved(a, a.copyOf().also { for (i in 0 until 8) it[i] = 120f }))
        assertTrue("넘어감", listMoved(a, FloatArray(1000) { a[(it + 5) % 1000] }))
        assertTrue("못 읽으면 움직인 것으로", listMoved(a, null))
    }
}
