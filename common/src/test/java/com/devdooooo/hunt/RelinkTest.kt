package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Test

class RelinkTest {
    /** 화면이 굳은 상태로 [until]까지 돌림. [answer] = 다시 연결할 때마다 들어오는 화면 (null 없음, true 새까만 빈 화면, false 멈춘 화면) */
    private fun frozen(r: Relink, until: Long, answer: (Int) -> Boolean?): Pair<List<Long>, Long?> {
        val hits = mutableListOf<Long>(); var t = 1000L; var brokenAt: Long? = null; r.due(t, 1000)
        while (t < until) {
            t += 250
            if (r.due(t, 1000)) hits += t
            if (r.broken && brokenAt == null) brokenAt = t
            if (hits.isNotEmpty() && t - hits.last() == Relink.OFF + 250L) answer(hits.size)?.let { assertFalse(r.fresh(t)); r.seen(t, it) }
        }
        return hits to brokenAt
    }

    @Test fun movingScreenIsLeftAlone() {
        val r = Relink(); var t = 1000L
        repeat(400) { assertFalse(r.due(t, t - 200)); assertTrue(r.fresh(t)); t += 250 }
        assertFalse(r.broken)
    }

    /** 굳으면 8초 뒤 다시 연결하고, 화면이 돌아오면 처음 상태로 */
    @Test fun stuckThenRecovers() {
        val r = Relink(); r.due(1000, 1000)
        assertFalse(r.due(8900, 1000)); assertTrue(r.due(9000, 1000)); assertFalse(r.due(9250, 1000))
        assertFalse(r.fresh(9250)); assertFalse(r.fresh(11_400)); assertTrue(r.fresh(11_600))
        assertFalse(r.due(11_700, 11_600)); assertEquals(0, r.tries)
    }

    /** 정말 멈춘 화면(퍼플 끊김): 다시 연결할 때 한 장은 오므로 공유가 끊긴 것으로 보지 않음. 재연결은 3번 뒤 드물게 */
    @Test fun stillPictureIsNotBroken() {
        val (hits, broken) = frozen(Relink(), 100_000) { false }
        assertEquals(listOf(9000L, 17_000L, 25_000L, 55_000L, 85_000L), hits)
        assertNull(broken)
    }

    /** 다시 연결해도 한 장도 안 옴 → 굳은 지 18초에 끊김으로 봄 (30초 감시보다 먼저) */
    @Test fun noPictureIsBroken() {
        val (hits, broken) = frozen(Relink(), 40_000) { null }
        assertEquals(listOf(9000L, 14_000L, 19_000L), hits)
        assertEquals(19_000L, broken)
    }

    /** 게임이 보이다가 빈 까만 화면만 오는 것도 끊긴 것 */
    @Test fun blankPictureIsBroken() = assertEquals(19_000L, frozen(Relink(), 40_000) { true }.second)

    /** ▶ 를 눌러 바로 다시 연결: 2번 해 보고 안 오면 끊김 */
    @Test fun forcedAtStart() {
        val r = Relink(); r.due(1000, 1000); assertTrue(r.force(2000)); assertEquals(1, r.tries)
        assertFalse(r.due(6900, 1000)); assertTrue(r.due(7000, 1000)); assertEquals(2, r.tries); assertFalse(r.broken)
        assertTrue(r.due(12_000, 1000)); assertTrue(r.broken)
        r.force(20_000); assertFalse(r.broken); assertTrue(r.fresh(23_000)); assertFalse(r.due(23_100, 23_000)); assertEquals(0, r.tries)
    }

    /** 한 번 놓쳐도 다음에 들어오면 끊긴 것이 아님 */
    @Test fun oneMissIsNotBroken() = assertNull(frozen(Relink(), 100_000) { if (it == 1) null else false }.second)

    /** 새 화면이 다시 들어오면 풀림 */
    @Test fun brokenClearsWhenPictureReturns() {
        val r = Relink(); frozen(r, 20_000) { null }; assertTrue(r.broken)
        assertTrue(r.fresh(30_000)); r.due(30_250, 30_000); assertFalse(r.broken); assertEquals(0, r.tries)
    }

    /** 화면이 꺼져 있던 시간은 굳은 것으로 안 침. 이미 끊긴 것으로 봤으면 그대로 */
    @Test fun screenOffIsNotStuck() {
        val r = Relink(); r.due(1000, 1000); var t = 1000L
        repeat(400) { t += 250; r.reset(t) }
        assertFalse(r.due(t + 7900, 1000)); assertTrue(r.due(t + 8000, 1000)); assertFalse(r.broken)
        val b = Relink(); frozen(b, 20_000) { null }; b.reset(21_000); assertTrue(b.broken)
    }
}
