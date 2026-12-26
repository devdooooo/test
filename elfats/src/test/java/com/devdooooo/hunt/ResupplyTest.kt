package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ResupplyTest {
    private fun count(n: Int) = SlotNum.Range(n, n, n.toString())
    private val unread = SlotNum.merge(listOf(SlotNum.NONE))

    @Test fun reportAndBoundary() {
        val below = arrowBuyBelow(301, 300, 4300, 19)
        assertEquals(2348, below)
        for (n in listOf(398, 1975, 2347, 2348, 3954)) {
            assertEquals(if (n < below) 4300 - n else 0, buyCount(count(n), below - 1, 4300))
        }
    }

    @Test fun settingsAndLimits() {
        assertEquals(301, arrowBuyBelow(100, 300, 4300, 0))
        assertEquals(3000, arrowBuyBelow(3000, 300, 4300, 19))
        assertEquals(4300, arrowBuyBelow(301, 300, 4300, 600))
        assertEquals(2456, arrowBuyBelow(301, 300, 4300, 20))
    }

    @Test fun retryOnlyPotionOnce() = runBlocking {
        var attempts = 0
        val result = retryPotion(listOf(unread, unread, count(95)), 1) {
            attempts++
            count(150)
        }
        assertEquals(1, attempts)
        assertEquals(listOf(unread, count(150), count(95)), result)
    }

    @Test fun cannotReadIsNotZero() = runBlocking {
        val failed = retryPotion(listOf(unread), 0) { unread }.single()
        assertEquals(null, buyCount(failed, 30, 150))
        assertEquals(listOf(count(0)), retryPotion(listOf(count(0)), 0) { error("빈 칸 재시도") })
        assertEquals(listOf(unread), retryPotion(listOf(unread), -1) { error("다른 품목 재시도") })
    }
}
