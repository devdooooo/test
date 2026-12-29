package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 구매: 틀리면 처음부터 3번까지, 사고 나면 모자란 만큼만 한 번 더, 모르면 더 사지 않음 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class BuyTest {
    @Test fun retryRequiresBothQuantityAndAmount() {
        assertEquals(true, sameBuyValues(40, 25, 40, 25, 1000))
        assertEquals(false, sameBuyValues(40, 25, 41, 25, 1000))
        assertEquals(false, sameBuyValues(40, 25, 40, 26, 1000))
        assertEquals(false, sameBuyValues(40, 25, 40, 25, 900))
        assertEquals(false, sameBuyValues(40, 25, null, 25, 1000))
        assertEquals(false, sameBuyValues(40, null, 40, null, null))
    }
    /** [bag] = 가진 개수 (null = 숫자를 못 읽음). [results] = 살 때마다: 산 비율대로 들어온 개수, -1 = 개수가 틀려서 안 삼, -2 = 눌렀는데 모름 */
    private class Shop(svc: TapService, var bag: Int?, private val results: List<Int>) : HunterBase(svc) {
        init { seeTpl = { null } }
        override suspend fun normalHome(n: Int) = false
        override fun outOfGame() = false
        val asked = ArrayList<Int>(); var fails = 0
        override suspend fun pause(ms: Long) {}
        override fun noteQty(failed: Boolean, msg: String) {}
        override fun noteBuy(msg: String) {}
        override fun noteFail(msg: String, crops: List<android.graphics.Bitmap>) { fails++ }
        override suspend fun openBiusTalk() = false
        override suspend fun tapTpl(name: String, timeout: Long, after: Long, double: Boolean) = false
        override suspend fun closeWindows() {}
        fun go(have: Int, keep: Int) = runBlocking {
            buyUntilKept("축순", have, keep - have, keep, { bag?.let { if (it == 0) SlotNum.merge(listOf(SlotNum.ZERO)) else SlotNum.Range(it, it, "$it") } ?: SlotNum.merge(listOf(SlotNum.NONE)) }) { n, _ ->
                val r = results[asked.size]; asked += n
                when (r) { -1 -> Bought.RETRY; -2 -> Bought.UNSURE; else -> { bag = bag?.plus(r); Bought.OK } }
            }
        }
        val stuck get() = "축순" in emptyAfterBuy
        /** 비우스 대화가 안 열려 못 사는 경우. 멈춘 이유 또는 null */
        fun arrival(tp: Int?, ret: Int?): Stop? = try {
            checkBiusArrivalFailure(listOf(BiusItem(100, Goods.TP, tp, 10), BiusItem(100, Goods.RET, ret, 10)))
            null
        } catch (e: Stop) { e }

        fun bius(have: Int): Stop? = runBlocking {
            try { buyAllAtBius(listOf(BiusItem(100, Goods.RET, have, 100 - have, 1, 12))); null } catch (e: Stop) { e }
        }
    }
    private fun shop(bag: Int?, vararg r: Int) = Shop(Robolectric.buildService(App.service).create().get(), bag, r.toList())

    @Test fun nineteenOfHundredBuysEightyOne() = shop(19, 81).let { assertEquals(true, it.go(19, 100)); assertEquals(listOf(81), it.asked); assertEquals(100, it.bag) }
    @Test fun wrongCountStartsOverThreeTimes() {
        shop(19, -1, -1, 81).let { assertEquals(true, it.go(19, 100)); assertEquals(listOf(81, 81, 81), it.asked) }
        shop(19, -1, -1, -1).let { assertEquals(false, it.go(19, 100)); assertEquals(3, it.asked.size); assertEquals(3, it.fails) }
    }
    @Test fun shortageIsFilledOnce() {
        shop(19, 50, 31).let { it.go(19, 100); assertEquals(listOf(81, 31), it.asked) }
        shop(19, 50, 10).let { it.go(19, 100); assertEquals(listOf(81, 31), it.asked) }
        shop(19, 50, -1).let { assertEquals(true, it.go(19, 100)); assertEquals(listOf(81, 31), it.asked) }
    }
    @Test fun unknownResultIsNotBoughtAgain() {
        shop(19, -2).let { assertEquals(true, it.go(19, 100)); assertEquals(listOf(81), it.asked) }
        shop(null, -2).let { assertEquals(true, it.go(19, 100)); assertEquals(1, it.asked.size) }
        shop(null, 81).let { assertEquals(true, it.go(19, 100)); assertEquals(1, it.asked.size) }
        // 0개에서 샀는데도 칸이 비어 있으면 더 안 사고 실패로 알림 → 부른 쪽이 멈춤 (Doo 12/29)
        shop(0, 0).let { assertEquals(false, it.go(0, 100)); assertEquals(1, it.asked.size); assertEquals(true, it.stuck) }
    }

    /** 0개인데 못 사면 멈추고, 남은 게 있으면 이번 구매만 건너뜀 (Doo 12/29) */
    @Test fun biusArrivalRequiresKnownZero() {
        val s = shop(1)
        check(s.arrival(0, 1)?.fatal == true)
        check(s.arrival(1, 0)?.fatal == true)
        check(s.arrival(1, 1) == null)
        check(s.arrival(null, null) == null)
    }

    @Test fun biusFailureStopsOnlyFromZero() {
        shop(0).bius(0).let { assertEquals(true, it?.fatal); assertEquals(true, it?.msg?.contains("0개인데 사지 못해")) }
        assertEquals(null, shop(5).bius(5))
    }
}
