package com.devdooooo.hunt

import com.devdooooo.hunt.StepWatch.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 공간의 일그러짐: 지금 누를지 · '발을 내딛는다'가 먹혔는지 (폰 없이) */
class PortalEntryTest {
    private fun tap(free: Float, vis: Float, before: Boolean) = portalTapNow(free, vis, 14f, before)

    @Test fun wideSpotIsTappedAtOnce() = assertTrue(tap(45f, 0.8f, false))
    @Test fun narrowSpotNeedsTwoLooks() {
        assertFalse(tap(18f, 0.8f, false))
        assertTrue(tap(18f, 0.8f, true))
    }
    /** 몹이 타원을 절반 넘게 가리면 넓어 보여도 한 번 더 봄 */
    @Test fun crowdedPortalNeedsTwoLooks() {
        assertFalse(tap(45f, 0.3f, false))
        assertTrue(tap(45f, 0.3f, true))
    }
    @Test fun coveredSpotIsNeverTapped() {
        assertFalse(tap(13f, 0.9f, true))
        assertFalse(tap(0f, 0f, true))
    }

    @Test fun closedWindowMeansStepWorked() {
        val w = StepWatch(1000)
        assertEquals(Act.WAIT, w.feed(1250, true))
        assertEquals(Act.GONE, w.feed(1500, false))
        assertEquals(50L, w.left(1500, 550))
        assertEquals(0L, w.left(1700, 550))
    }
    @Test fun missedStepIsTappedOnceMore() {
        val w = StepWatch(1000)
        assertEquals(Act.WAIT, w.feed(1699, true))
        assertEquals(Act.AGAIN, w.feed(1700, true))
        assertEquals(Act.WAIT, w.feed(2000, true))      // 다시 누른 때부터 새로 셈
        assertEquals(Act.GONE, w.feed(2100, false))
        assertEquals(150L, w.left(2100, 550))           // ATS 는 마지막으로 누른 때 기준
    }
    @Test fun stuckWindowStopsAfterTwoTaps() {
        val w = StepWatch(0)
        assertEquals(Act.AGAIN, w.feed(700, true))
        assertEquals(Act.STUCK, w.feed(1400, true))
    }
}
