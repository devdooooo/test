package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoundCheckTest {
    @Test
    fun emptyRound() {
        val check = RoundCheck()
        assertFalse(check.hasMarks)
        assertEquals(5, check.result(1).items.size)
        assertEquals("입장- 구매- 소울- 텔포- 귀환-", check.short())
        assertTrue(check.table().contains("구매  할 일 없음"))
    }

    @Test
    fun failWinsRegardlessOfOrder() {
        val check = RoundCheck()
        check.note(Func.BUY, null)
        check.note(Func.BUY, true, "화살")
        check.note(Func.BUY, false, "주문서")
        check.note(Func.BUY, true, "숫돌")
        check.note(Func.BUY, false, "물약")
        val item = check.result(2).items.getValue(Func.BUY)
        assertEquals(Mark.FAIL, item.mark)
        assertEquals(2, item.ok)
        assertEquals(2, item.fail)
        assertEquals(1, item.unsure)
        assertEquals(listOf("화살", "주문서", "숫돌", "물약"), item.details)
        assertTrue(check.hasMarks)
    }

    @Test
    fun successWinsOverUnknown() {
        val check = RoundCheck()
        check.note(Func.SOUL, null)
        assertEquals(Mark.UNSURE, check.result(1).items.getValue(Func.SOUL).mark)
        check.note(Func.SOUL, true)
        check.note(Func.SOUL, null)
        val item = check.result(1).items.getValue(Func.SOUL)
        assertEquals(Mark.OK, item.mark)
        assertEquals(1, item.ok)
        assertEquals(2, item.unsure)
    }

    @Test
    fun disabledIsDifferentFromUnused() {
        val check = RoundCheck()
        check.off(Func.SOUL)
        assertFalse(check.hasMarks)
        assertTrue(check.table().contains("소울  안 씀"))
        assertTrue(check.table().contains("구매  할 일 없음"))
        check.note(Func.SOUL, true)
        check.off(Func.SOUL)
        assertTrue(check.table().contains("소울  됨 1"))
    }

    @Test
    fun shortAndTable() {
        val check = RoundCheck()
        check.note(Func.ENTER, true)
        check.note(Func.SOUL, true)
        check.note(Func.TELE, true)
        check.note(Func.HOME, false)
        assertEquals("입장✓ 구매- 소울✓ 텔포✓ 귀환✗", check.short())
        assertEquals(
            "입장  됨 1\n구매  할 일 없음\n소울  됨 1\n텔레포트  됨 1\n귀환  안 됨 1",
            check.table()
        )
    }

    @Test
    fun resetKeepsPreviousResult() {
        val check = RoundCheck()
        check.note(Func.ENTER, true, "입장 완료")
        val old = check.result(7)
        check.reset()
        check.note(Func.ENTER, false)
        assertEquals(7, old.turn)
        assertEquals(Mark.OK, old.items.getValue(Func.ENTER).mark)
        assertEquals(listOf("입장 완료"), old.items.getValue(Func.ENTER).details)
        assertEquals(Mark.FAIL, check.result(8).items.getValue(Func.ENTER).mark)
        check.reset()
        assertFalse(check.hasMarks)
        assertEquals(Mark.NONE, check.result(9).items.getValue(Func.ENTER).mark)
    }
}
