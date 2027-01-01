package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Test

/** 실시간 리포트: 지금 사냥의 경험치 계산 (폰 없이) */
class HuntLiveTest {
    private fun e(p: Double, lv: Int? = 56) = Report.Exp(lv, p)
    private fun started() = HuntLive().apply { begin("그림자 신전 1층", false); base(e(45.0)) }

    @Test fun gainAndPerHour() {
        val h = started()
        h.time(30_000); h.read(e(45.01)); assertNull(h.perHour)
        h.time(600_000); h.read(e(45.5))
        assertEquals(0.5, h.gain, 1e-9); assertEquals(3.0, h.perHour!!, 1e-9)
    }
    @Test fun oneWrongReadIsIgnored() {
        val h = started()
        h.read(e(45.2)); h.read(e(75.2)); h.read(e(45.21)); h.read(e(45.1))
        assertEquals(0.21, h.gain, 1e-9)
    }
    @Test fun bigChangeSeenTwiceIsTaken() {
        val h = started()
        h.read(e(48.0)); assertEquals(0.0, h.gain, 1e-9)
        h.read(e(48.01)); assertEquals(3.01, h.gain, 1e-9)
    }
    @Test fun levelUp() {
        val h = HuntLive().apply { begin(null, false); base(e(99.8)) }
        h.read(e(0.1, 57)); assertEquals(0.3, h.gain, 1e-6); assertEquals(57, h.exp!!.level)
        h.read(e(0.2, null)); assertEquals(57, h.exp!!.level)
    }
    /** 시작 때 못 읽었으면 처음 읽은 값부터 셈 */
    @Test fun lateBase() {
        val h = HuntLive().apply { begin(null, false); base(null) }
        h.time(120_000); assertNull(h.perHour)
        h.read(e(10.0)); h.time(180_000); h.read(e(10.1))
        assertEquals(6.0, h.perHour!!, 1e-6)
    }
    @Test fun pointsStayFew() {
        val h = started()
        for (i in 1..2000) { h.time(i * 5_000L); h.read(e(45.0 + i * 0.001)) }
        assertTrue(h.points.size in 60..240)
        h.begin(null, true); assertTrue(h.points.isEmpty() && !h.picked.any)
    }
}
