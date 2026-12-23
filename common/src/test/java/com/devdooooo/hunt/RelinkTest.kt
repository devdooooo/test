package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Test

class RelinkTest {
    @Test fun movingScreenIsLeftAlone() {
        val r = Relink(); var t = 1000L
        repeat(400) { assertFalse(r.due(t, t - 200)); assertTrue(r.fresh(t)); t += 250 }
    }

    /** 굳으면 8초 뒤 다시 연결하고, 화면이 돌아오면 처음 상태로 */
    @Test fun stuckThenRecovers() {
        val r = Relink(); r.due(1000, 1000)
        assertFalse(r.due(8900, 1000)); assertTrue(r.due(9000, 1000)); assertFalse(r.due(9250, 1000))
        assertFalse(r.fresh(9250)); assertFalse(r.fresh(11_400)); assertTrue(r.fresh(11_600))
        assertFalse(r.due(11_700, 11_600)); assertEquals(0, r.tries)
    }

    /** 정말 멈춘 화면: 다시 연결 직후의 한 장은 안 치므로 30초 감시가 그대로 동작, 재연결은 3번 뒤 드물게 */
    @Test fun reallyFrozenStillStops() {
        val r = Relink(); var frameAt = 1000L; val hits = mutableListOf<Long>(); var t = 1000L; r.due(t, frameAt)
        while (t < 100_000) { t += 250; if (r.due(t, frameAt)) hits += t; if (hits.isNotEmpty() && t - hits.last() == Relink.OFF + 250L && r.fresh(t)) frameAt = t }
        assertEquals(1000L, frameAt)
        assertEquals(listOf(9000L, 17_000L, 25_000L, 55_000L, 85_000L), hits)
    }
}
