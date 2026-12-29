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
    private val pixels = kotlin.random.Random(67).nextBytes(200 * RejoinPage.WIDTH)

    private fun page(offset: Int, vararg cards: RejoinCard) = RejoinPage(
        pixels.copyOfRange(offset * RejoinPage.WIDTH, (offset + 100) * RejoinPage.WIDTH),
        cards.toList(), 200, 100
    )

    private val target = RejoinCard(0.97, 50, 55, 40)
    private val card = Look(list = true, page = page(0, target))

    private fun choose(plan: RejoinPlan, t: Long) {
        assertEquals(Act.SCROLL, plan.next(card, t))
        assertEquals(-1, plan.direction)
        assertEquals(Act.SCROLL, plan.next(card, t + 300))
        assertEquals(1, plan.direction)
        assertEquals(Act.CARD, plan.next(card, t + 600))
        assertEquals(Hit(100f, 110f), plan.chosen)
    }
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
        val all = Look(game = true, pip = true, popup = hit, use = hit, page = card.page)
        assertEquals(Act.BIG, plan.next(all, 60_000L))
        assertEquals(Act.OK, plan.next(all.copy(pip = false), 61_000L))
        assertEquals(Act.USE, plan.next(Look(use = hit, page = card.page), 62_000L))
        choose(plan, 63_000L)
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
        choose(plan, 60_000L)
        assertEquals(Act.WAIT, plan.next(use, 61_000L))
        assertEquals(Act.WAIT, plan.next(pip, 62_000L))
        assertEquals(Act.OK, plan.next(popup, 63_000L))
        assertEquals(Act.WAIT, plan.next(popup, 64_000L))
        assertEquals(Act.WAIT, plan.next(card, 67_999L))
        choose(plan, 68_600L)
    }

    @Test
    fun singleCardAndIncompleteScan() {
        choose(RejoinPlan(), 60_000L)
        val plan = RejoinPlan()
        assertEquals(Act.SCROLL, plan.next(card, 60_000L))
        assertEquals(Act.SCROLL, plan.next(card, 61_000L))
        assertEquals(Act.FAIL, plan.next(card, 150_000L))
        assertEquals(null, plan.chosen)
    }

    @Test
    fun noScrollOutsideList() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(Look(), 60_000L))
        assertEquals(Act.WAIT, plan.next(Look(), 70_000L))
        assertEquals(0, plan.scrollCount)
    }

    @Test
    fun missingPageCannotConfirmEnd() {
        val plan = RejoinPlan()
        assertEquals(Act.WAIT, plan.next(list, 60_000L))
        assertEquals(Act.USE, plan.next(use, 64_000L))
        assertEquals(Act.WAIT, plan.next(list, 65_000L))
        assertEquals(Act.WAIT, plan.next(list, 69_999L))
        assertEquals(Act.WAIT, plan.next(list, 70_000L))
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

    private fun fatal(block: () -> Unit): Stop {
        val e = runCatching(block).exceptionOrNull() as Stop
        assertTrue(e.fatal)
        return e
    }

    @Test fun similarOffscreenAndInsufficientMargin() {
        for (score in listOf(0.85, 0.84)) {
            val scan = RejoinScan()
            val top = page(0, target)
            val end = page(40, target.copy(x = 150, score = score))
            for (p in listOf(top, top, end)) assertEquals(null, scan.visit(p))
            assertTrue(fatal { scan.visit(end) }.msg.contains("여러 개"))
        }
    }

    @Test fun lastCardAndDuplicateAfterScroll() {
        val scan = RejoinScan()
        val weak = target.copy(score = 0.79)
        val top = page(0, weak)
        val end = page(30, weak.copy(y = 25), target)
        for (p in listOf(end, top, top, end)) assertEquals(null, scan.visit(p))
        assertEquals(target, scan.visit(end))
        assertEquals(2, scan.count)
    }

    @Test fun returnToEarlierCardAndRejectSkippedRows() {
        val top = page(0, target)
        val end = page(40)
        val scan = RejoinScan()
        for (p in listOf(top, top, end, end)) assertEquals(null, scan.visit(p))
        assertEquals(target, scan.visit(top))
        val lost = RejoinScan()
        lost.visit(top)
        lost.visit(top)
        fatal { lost.visit(page(80)) }
    }

    @Test fun lateThumbnailRescansThenStops() {
        val skipped = Look(list = true, page = page(80))
        val plan = RejoinPlan()
        plan.next(card, 60_000L)
        plan.next(card, 61_000L)
        assertEquals(1, plan.direction)
        assertEquals(Act.SCROLL, plan.next(skipped, 62_000L))
        assertEquals(-1, plan.direction)
        choose(plan, 63_000L)

        val empty = Look(list = true, page = page(0))
        val missing = RejoinPlan()
        var t = 60_000L
        fatal { repeat(20) { missing.next(empty, t); t += 500L } }
        assertEquals(null, missing.chosen)
    }

    private fun named(offset: Int, readable: Boolean, vararg cards: RejoinCard) = RejoinPage(
        page(offset).rows, cards.toList(), 200, 100, named = true, readable = readable)
    private val name = RejoinCard(1.0, 50, 55, 40, Hit(77f, 88f), named = true)

    @Test fun nameChoosesOnlyExactCard() {
        val scan = RejoinScan()
        val top = named(0, true, name)
        for (p in listOf(top, top)) assertEquals(null, scan.visit(p))
        assertEquals(Hit(77f, 88f), scan.visit(top)?.hit)

        val twice = RejoinScan()
        val both = named(0, true, name, name.copy(y = 90))
        twice.visit(both); twice.visit(both)
        assertTrue(fatal { twice.visit(both) }.msg.contains("여러 개"))

        for ((readable, msg) in listOf(true to RejoinCheck.NO_NAME, false to RejoinCheck.UNREADABLE)) {
            val none = RejoinScan()
            val empty = named(0, readable)
            none.visit(empty); none.visit(empty)
            assertEquals(msg, fatal { none.visit(empty) }.msg)
        }
        // 목록 맨 위 카드도 누른다
        val first = RejoinScan()
        val high = named(0, true, name.copy(y = 13))
        first.visit(high); first.visit(high)
        assertEquals(Hit(77f, 88f), first.visit(high)?.hit)
        // 잘려 보여 누를 곳이 없으면 누르지 않는다
        val cut = RejoinScan()
        val part = named(0, true, name.copy(press = null))
        cut.visit(part); cut.visit(part)
        fatal { cut.visit(part) }
    }

    @Test fun cardAroundName() {
        fun b(l: Int, t: Int, r: Int, b: Int, click: Boolean = false) = RejoinName.Box(l, t, r, b, click)
        val list = b(0, 170, 2800, 1530)
        val text = b(1016, 585, 1160, 625)
        val card = b(920, 580, 1880, 1320, true)
        assertEquals(card, RejoinName.cardBox(text, listOf(b(1016, 580, 1300, 660), card, list), list))
        assertEquals(null, RejoinName.cardBox(text, listOf(b(1016, 580, 1300, 660), list), list))
        assertEquals(null, RejoinName.cardBox(text, listOf(b(920, 580, 1880, 1530, true)), list))
        // 태블릿에서 본 맨 위 카드: 바깥 칸은 목록 끝에 붙어 있고 카드는 안쪽에 있다
        val top = b(920, 196, 1880, 973, true)
        assertEquals(top, RejoinName.cardBox(b(1016, 220, 1128, 264), listOf(b(920, 196, 1880, 324), top, b(0, 172, 2800, 1005)), b(0, 172, 2800, 1534)))
        assertEquals("가나8층", RejoinName.norm(" 가나 8층\n"))
    }

    @Test fun experienceAndDeathBoundaries() {
        fun check(old: Double, level: Int, now: Double, score: Double = 0.91) =
            RejoinCheck.compare(Report.Exp(40, old), Report.Exp(level, now), score)
        assertEquals(true, check(5.0, 40, 5.12))
        assertEquals(true, check(99.0, 41, 1.0))
        assertEquals(true, check(2.0, 39, 97.0))
        assertEquals(false, check(5.0, 41, 5.0))
        assertEquals(false, check(5.0, 40, 7.1))
        assertEquals(true, check(5.0, 40, 5.0, 0.838))
        assertEquals(false, check(5.0, 40, 5.0, 0.7))
        fatal { RejoinCheck.baseline(null) }
        fatal { RejoinCheck.baseline(Report.Exp(null, 1.0)) }
        assertEquals(RejoinCheck.UNKNOWN, fatal { RejoinCheck.requireMatch(null) }.msg)
    }
}
