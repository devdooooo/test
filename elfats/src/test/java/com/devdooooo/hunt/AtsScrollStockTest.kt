package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

/** ATS 매니저가 실제로 쓰는 이름 그대로: 귀환·축순이 1개면 숫자가 없어도 1개로 보고 모자란 만큼 삼 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AtsScrollStockTest {
    private val hunter by lazy { Robolectric.buildService(App.service).create().get().hunter }
    private val blank = SlotFont.Digits("", true)

    private fun read(label: String, digits: SlotFont.Digits, icon: Icon?, empty: Boolean = false) = runBlocking {
        val stock = hunter.scrollStock(label)!!
        var seq = 0L
        settleSlots(1, 4, 0, {}) { stock.feed(++seq, digits, Seen(icon, emptyMap(), if (empty) 1L else 0L), empty) }.single()
    }

    @Test fun lastScroll() {
        val items = listOf(Stock.RET to Icon.RET, Stock.TELE to Icon.TELE)
        for ((st, icon) in items) for (tab in 1..3) {
            val label = "${st.label} · F$tab 탭"
            val one = read(label, blank, icon)
            assertEquals(1, one.exact); assertFalse(one.empty)
            assertEquals(st.defKeep - 1, buyCount(one, st.defLess - 1, st.defKeep))
            assertEquals(0, resumeNeed(st.label, one, st.defLess, st.defKeep))   // 재개는 막지 않음
            val none = read(label, blank, null, empty = true)
            assertTrue(none.empty)
            assertEquals(st.defKeep, resumeNeed(st.label, none, st.defLess, st.defKeep))
            assertNull(read(label, blank, Icon.TP).exact)
            assertNull(read(label, blank, null).exact)
            assertEquals(7, read(label, SlotFont.Digits("7"), icon).exact)
        }
        for (label in listOf("귀환 주문서", "혈맹 귀환 주문서")) assertEquals(1, read(label, blank, Icon.RET).exact)
        assertEquals(1, read("축순", blank, Icon.TELE).exact)
    }

    @Test fun othersUntouched() {
        for (label in listOf("화살 · F1 탭", "체력 회복제 · F1 탭", "순간이동 주문서 · F1 탭", "숫돌 · F2 탭", "용기의 물약 · F1 탭"))
            assertNull(label, hunter.scrollStock(label))
        val one = SlotNum.merge(listOf(SlotNum("1")))
        assertEquals(buyCount(one, 5000, 10000), resumeNeed("화살", one, 5001, 10000))
    }

    /** 창고에서 못 꺼낸 것과 꺼낸 것을 1개일 때도 구분 */
    @Test fun warehouse() {
        val one = read("축순 · F2 탭", blank, Icon.TELE)
        assertEquals(WareRules.After.OK, WareRules.after(0, one))
        assertEquals(WareRules.After.SAME, WareRules.after(1, one))
    }
}
