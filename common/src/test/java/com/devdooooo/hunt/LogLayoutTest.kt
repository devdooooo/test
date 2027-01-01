package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogLayoutTest {
    private fun checkPlan(w: Int, h: Int, dp: Float, slots: Int): LogLayout.Plan {
        val p = LogLayout.plan(w, h, dp, slots)
        val m = Layout.ofScreen(w, h)
        val btnH = (36 * dp).toInt()
        val gap = (3 * dp).toInt()
        val totalH = if (p.narrow) maxOf(btnH, p.maxLogH)
            else btnH * p.lines + gap + p.maxLogH

        assertTrue(totalH <= h * 0.45f)
        assertTrue(p.btnW * ((slots + p.lines - 1) / p.lines) + (6 * dp).toInt() <= p.rowW)
        if (p.narrow) {
            assertEquals((40 * dp).toInt(), p.btnW)
            assertEquals((120 * dp).toInt(), p.logW)
            assertTrue(p.rowW + p.logW <= w)
            assertEquals(maxOf(btnH, m.gy.toInt()), p.maxLogH)
        } else {
            assertEquals(m.gx.toInt(), p.rowW)
            assertTrue(p.logW <= m.gx)
            assertTrue(p.btnW >= 26 * dp)
            assertTrue(p.btnW <= 44 * dp)
        }
        return p
    }

    private fun rowCount(p: LogLayout.Plan, dp: Float): Int =
        LogLayout.rows(p.maxLogH, (7 * dp).toInt(), (9.5f * dp).toInt())

    @Test fun phone() {
        val p = checkPlan(2340, 1080, 3f, 3)
        assertFalse(p.narrow)
        assertTrue(rowCount(p, 3f) >= 10)
    }

    @Test fun tablet() {
        val phone = checkPlan(2340, 1080, 3f, 3)
        for (slots in 3..4) {
            val p = checkPlan(2800, 1752, 2f, slots)
            assertFalse(p.narrow)
            assertEquals(232, p.rowW)
            assertEquals(232, p.logW)
            assertEquals(220 / slots, p.btnW)
            assertTrue(rowCount(p, 2f) > rowCount(phone, 3f))
        }
    }

    /** 리포트 버튼까지 5개: 폰은 한 줄, 태블릿은 게임을 가리지 않게 두 줄 */
    @Test fun fiveButtons() {
        assertEquals(1, checkPlan(2340, 1080, 3f, 5).lines)
        assertEquals(1, checkPlan(2340, 1080, 2.625f, 5).lines)
        for (dp in listOf(1.75f, 2f)) {
            val p = checkPlan(2800, 1752, dp, 5)
            assertFalse(p.narrow); assertEquals(2, p.lines)
            assertTrue(p.btnW >= 36 * dp)
        }
        assertEquals(1, checkPlan(2176, 1812, 2.5f, 5).lines)
    }

    @Test fun unfoldedFold() {
        for (slots in 3..4) {
            val p = checkPlan(2176, 1812, 2.5f, slots)
            assertTrue(p.narrow)
            assertEquals(90, p.maxLogH)
        }
    }

    @Test fun foldedFold() {
        for (slots in 3..4) {
            val p = checkPlan(2316, 904, 2.6f, slots)
            assertFalse(p.narrow)
        }
    }

    @Test fun purpleKeyLimitsHeight() {
        val p = LogLayout.plan(2800, 1752, 2f, 4, 1200f)
        assertEquals(1752 - 1200 - 8 - 72 - 6, p.maxLogH)
        val low = LogLayout.plan(2800, 1752, 2f, 4, 1700f)
        assertEquals(2, rowCount(low, 2f))
    }

    @Test fun rowLimits() {
        assertEquals(2, LogLayout.rows(0, 14, 19))
        assertEquals(6, LogLayout.rows(128, 14, 19))
        assertEquals(6, LogLayout.rows(146, 14, 19))
        assertEquals(40, LogLayout.rows(2000, 14, 19))
    }
}
