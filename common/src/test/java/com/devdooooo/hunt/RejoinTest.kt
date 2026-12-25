package com.devdooooo.hunt

import com.devdooooo.hunt.RejoinPlan.Act
import com.devdooooo.hunt.RejoinPlan.Hit
import com.devdooooo.hunt.RejoinPlan.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RejoinTest {
    private val hit = Hit(100f, 200f)
    private val popup = Look(popup = hit)
    private val use = Look(use = hit)
    private val card = Look(card = hit, list = true)
    private val list = Look(list = true)
    private val game = Look(game = true)
    private val pip = Look(pip = true)

    @Test
    fun waitOneMinute() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(popup, 0L))
        assertEquals(Act.WAIT, plan.next(use, 10_000L))
        assertEquals(Act.WAIT, plan.next(card, 20_000L))
        assertEquals(Act.WAIT, plan.next(list, 30_000L))
        assertEquals(Act.WAIT, plan.next(popup, 59_999L))
        assertEquals(Act.OK, plan.next(popup, 60_000L))
    }

    @Test
    fun expandBeforeOneMinute() {
        val plan = RejoinPlan()
        assertEquals(Act.BIG, plan.next(pip, 0L))
        assertEquals(Act.WAIT, plan.next(pip, 2_999L))
        assertEquals(Act.BIG, plan.next(pip, 3_000L))
        assertEquals(Act.WAIT, plan.next(popup, 4_000L))
    }

    @Test
    fun actionOrder() {
        val plan = RejoinPlan()
        val all = Look(game = true, pip = true, popup = hit, use = hit, card = hit)
        assertEquals(Act.BIG, plan.next(all, 60_000L))
        assertEquals(Act.OK, plan.next(all.copy(pip = false), 61_000L))
        assertEquals(Act.USE, plan.next(Look(use = hit, card = hit), 62_000L))
        assertEquals(Act.CARD, plan.next(card, 63_000L))
        assertEquals(Act.WAIT, plan.next(game, 64_000L))
        assertEquals(Act.WAIT, plan.next(game, 65_000L))
        assertEquals(Act.DONE, plan.next(game, 66_000L))
    }

    @Test
    fun sameButtonCooldown() {
        val plan = RejoinPlan()
        assertEquals(Act.OK, plan.next(popup, 60_000L))
        assertEquals(Act.WAIT, plan.next(popup, 62_999L))
        assertEquals(Act.OK, plan.next(popup, 63_000L))
        assertEquals(Act.USE, plan.next(use, 63_500L))
        assertEquals(Act.WAIT, plan.next(use, 64_000L))
        assertEquals(Act.USE, plan.next(use, 66_500L))
    }

    @Test
    fun popupReturnsAfterCard() {
        val plan = RejoinPlan()
        assertEquals(Act.CARD, plan.next(card, 60_000L))
        assertEquals(Act.WAIT, plan.next(use, 61_000L))
        assertEquals(Act.WAIT, plan.next(pip, 62_000L))
        assertEquals(Act.OK, plan.next(popup, 63_000L))
        assertEquals(Act.WAIT, plan.next(popup, 64_000L))
        assertEquals(Act.WAIT, plan.next(card, 67_999L))
        assertEquals(Act.CARD, plan.next(card, 68_000L))
    }

    @Test
    fun scrollSixTimes() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(list, 60_000L))
        for (n in 1..6) {
            val t = 60_000L + n * 5_000L
            assertEquals(Act.WAIT, plan.next(list, t - 1L))
            assertEquals(Act.SCROLL, plan.next(list, t))
            assertEquals(n, plan.scrollCount)
        }
        assertEquals(Act.WAIT, plan.next(list, 95_000L))
        assertEquals(Act.WAIT, plan.next(list, 120_000L))
        assertEquals(6, plan.scrollCount)
    }

    @Test
    fun noScrollOutsideList() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(Look(), 60_000L))
        assertEquals(Act.WAIT, plan.next(Look(), 70_000L))
        assertEquals(0, plan.scrollCount)
    }

    @Test
    fun scrollTimerRestartsAfterButton() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(list, 60_000L))
        assertEquals(Act.USE, plan.next(use, 64_000L))
        assertEquals(Act.WAIT, plan.next(list, 65_000L))
        assertEquals(Act.WAIT, plan.next(list, 69_999L))
        assertEquals(Act.SCROLL, plan.next(list, 70_000L))
    }

    @Test
    fun failAfterNinetySeconds() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(Look(), 149_999L))
        assertEquals(Act.FAIL, plan.next(popup, 150_000L))
        assertEquals(Act.FAIL, plan.next(pip, 151_000L))
    }

    @Test
    fun automaticReturn() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(game, 0L))
        assertEquals(Act.WAIT, plan.next(game, 500L))
        assertEquals(Act.WAIT, plan.next(game, 1_000L))
        assertEquals(Act.WAIT, plan.next(game, 1_999L))
        assertEquals(Act.DONE, plan.next(game, 2_000L))
    }

    @Test
    fun threeGameReadingsRequired() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(game, 0L))
        assertEquals(Act.WAIT, plan.next(game, 3_000L))
        assertEquals(Act.DONE, plan.next(game, 3_500L))
    }

    @Test
    fun popupBreaksGameSequence() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(game, 0L))
        assertEquals(Act.WAIT, plan.next(game, 1_000L))
        assertEquals(Act.WAIT, plan.next(Look(game = true, popup = hit), 2_000L))
        assertEquals(Act.WAIT, plan.next(game, 3_000L))
        assertEquals(Act.WAIT, plan.next(game, 4_000L))
        assertEquals(Act.DONE, plan.next(game, 5_000L))
    }

    @Test
    fun awayBreaksGameSequence() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(game, 0L))
        assertEquals(Act.WAIT, plan.next(game, 1_000L))
        plan.interrupted()
        assertEquals(Act.WAIT, plan.next(game, 2_000L))
        assertEquals(Act.WAIT, plan.next(game, 3_000L))
        assertEquals(Act.DONE, plan.next(game, 4_000L))
    }

    @Test
    fun limitFiveInThirtyMinutes() {
        val limit = RejoinLimit()
        repeat(5) { assertTrue(limit.take(it * 1_000L)) }
        assertFalse(limit.take(5_000L))
        assertFalse(limit.take(1_799_999L))
        assertTrue(limit.take(1_800_000L))
        assertFalse(limit.take(1_800_999L))
        assertTrue(limit.take(1_801_000L))
        assertTrue(limit.take(3_700_000L))
    }
}
