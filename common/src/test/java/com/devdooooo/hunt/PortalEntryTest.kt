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

    /** 이름표가 또렷하면 좁아도 한 장만 보고 바로, 다 가려졌으면 그래도 안 누름 */
    @Test fun clearLabelTapsAtOnce() {
        assertTrue(portalTapNow(11f, 0.1f, 10f, false, clear = true))
        assertFalse(portalTapNow(9f, 0.9f, 10f, false, clear = true))
    }
    @Test fun clockCountsFromArrival() {
        val c = PortalClock()
        assertEquals(null, c.text(5000))                // 도착을 못 봄
        c.arrived(1000); c.tapped(1300); c.tapped(2200); c.opened(2600)
        assertEquals("포탈 시간: 도착 → 누름 0.30 · 대화창 1.60 · 내딛음 2.10초", c.text(3100))
        assertEquals(null, c.text(3200))                // 한 번만 적음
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

    private val W = 196; private val H = 252
    private fun clean() = java.io.File("../common/src/main/assets/portal_clean.gray").readBytes()
    private val bl = -PORTAL_CORNER_X to PORTAL_CORNER_Y; private val br = PORTAL_CORNER_X to PORTAL_CORNER_Y
    private val tl = -PORTAL_CORNER_X to -PORTAL_CORNER_Y; private val tr = PORTAL_CORNER_X to -PORTAL_CORNER_Y
    private fun at(c: Pair<Int, Int>) = c.first.toFloat() to c.second.toFloat()
    private fun corner(gray: ByteArray, tried: List<Pair<Int, Int>> = emptyList(), shut: Set<Pair<Int, Int>> = emptySet(), ref: ByteArray? = clean()) =
        portalCorner(gray, ref, W, H, tried.map(::at)) { x, y -> (x - W / 2 to y - H / 2) !in shut }
    /** 원본을 어둡게([dark]) 하고 [spot] 둘레에 하얀 몹을 올린 그림 */
    private fun scene(dark: Int, vararg spot: Pair<Int, Int>) = clean().also { g ->
        for (i in g.indices) g[i] = ((g[i].toInt() and 255) - dark).coerceAtLeast(0).toByte()
        for ((cx, cy) in spot) for (y in -40..40) for (x in -20..20) {
            val px = W / 2 + cx + x; val py = H / 2 + cy + y
            if (px in 0 until W && py in 0 until H) g[py * W + px] = (240 - dark).toByte()
        }
    }

    @Test fun cleanPortalFits() = assertEquals(W * H, clean().size)
    /** 하얀 몹이 있는 모서리는 밝기만으로는 비어 보여도 고르지 않음 (밤처럼 어두워도 같음) */
    @Test fun whiteMobOnCornerIsSkipped() {
        for (dark in listOf(0, 70)) for (free in listOf(bl, br, tl, tr))
            assertEquals(free, corner(scene(dark, *(listOf(bl, br, tl, tr) - free).toTypedArray())))
    }
    /** 안 열리면 대각선 반대쪽, 그다음 남은 곳, 다 눌러 봤거나 막혔으면 null (예전 방식으로) */
    @Test fun missedCornerIsNotTappedAgain() {
        val g = scene(0)
        assertEquals(tr, corner(g, listOf(bl))); assertEquals(tl, corner(g, listOf(br)))
        assertTrue(corner(g, listOf(bl, tr)) in listOf(br, tl))
        assertEquals(br, corner(g, listOf(bl, tr), setOf(tl)))
        assertEquals(null, corner(g, listOf(bl, tr, br), setOf(tl)))
        assertEquals(null, corner(g, shut = setOf(bl, br, tl, tr)))
    }
    @Test fun worksWithoutCleanPicture() {
        assertEquals(bl, corner(scene(0), ref = null)); assertEquals(br, corner(scene(0), shut = setOf(bl), ref = null))
    }
    /** 내부 시험(파이썬)에서 고른 모서리와 앱 코드가 고른 모서리가 같음 */
    @Test fun sameAsSimulation() {
        val b = java.util.zip.GZIPInputStream(java.io.File("../common/src/test/resources/portal_corner.gz").inputStream()).use { it.readBytes() }
        val all = listOf(bl, br, tl, tr); val one = 2 + W * H
        assertTrue(b.size >= one * 4 && b.size % one == 0)
        for (k in 0 until b.size / one) {
            val p = k * one; val open = b[p].toInt()
            assertEquals("장면 $k", all[b[p + 1].toInt()], corner(b.copyOfRange(p + 2, p + one), shut = all.filterIndexed { i, _ -> open shr i and 1 == 0 }.toSet()))
        }
    }
}
