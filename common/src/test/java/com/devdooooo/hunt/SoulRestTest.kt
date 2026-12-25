package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoulRestTest {
    private fun tele(
        hpPct: Int = 0,
        dropPct: Int = 10,
        noti: Boolean = true,
        minMs: Long = 120L
    ) = DangerTele(hpPct, dropPct, noti, minMs)

    private fun guard(
        homePct: Int = 20,
        homeHits: Int = 2,
        hpPct: Int = 40,
        dropPct: Int = 10,
        noti: Boolean = true
    ) = HuntGuard(
        homePct,
        homeHits,
        tele(hpPct, dropPct, noti),
        120L
    ) { true }

    private fun HuntGuard.sample(
        t: Long,
        hp: Int,
        attack: Boolean = false,
        can: Boolean = true
    ): Urgent? = checkHpValue(t, hp, attack) { can }

    @Test
    fun restIsExactlyFiveHundredMilliseconds() {
        assertEquals(500L, SOUL_REST_MS)
    }

    @Test
    fun soulDropDoesNotTeleport() {
        val d = tele()
        assertNull(d.feed(900L, 100, true, false))
        d.restDropUntil(1000L + SOUL_REST_MS)

        assertNull(d.feed(1050L, 90, true, false))
        assertNull(d.feed(1200L, 90, true, false))
        assertNull(d.feed(1499L, 90, true, false))
        assertNull(d.feed(1500L, 90, true, false))
        assertNull(d.feed(1650L, 90, true, false))
        assertNull(d.feed(1900L, 90, true, false))
    }

    @Test
    fun newDropAfterRestTeleports() {
        val d = tele()
        assertNull(d.feed(900L, 100, true, false))
        d.restDropUntil(1500L)

        assertNull(d.feed(1100L, 90, true, false))
        assertNull(d.feed(1500L, 90, true, false))
        assertNull(d.feed(1600L, 80, true, false))

        val why = d.feed(1720L, 80, true, false)
        assertEquals("1초 안에 HP 90% → 80%", why)
        assertEquals(1600L, d.since)
    }

    @Test
    fun firstSampleAfterRestStartsFreshEvenWithoutSamplesDuringRest() {
        val d = tele()
        assertNull(d.feed(950L, 100, true, false))
        d.restDropUntil(1500L)

        assertNull(d.feed(1500L, 80, true, false))
        assertNull(d.feed(1650L, 80, true, false))
        assertNull(d.feed(1800L, 80, true, false))
    }

    @Test
    fun lastRestSampleCannotBecomeDropBaseline() {
        val d = tele()
        d.restDropUntil(1500L)

        assertNull(d.feed(1499L, 100, true, false))
        assertNull(d.feed(1500L, 90, true, false))
        assertNull(d.feed(1620L, 90, true, false))
    }

    @Test
    fun unfinishedDropConfirmationIsCleared() {
        val d = tele()
        assertNull(d.feed(800L, 100, true, false))
        assertNull(d.feed(950L, 90, true, false))

        d.restDropUntil(1500L)
        assertNull(d.feed(1100L, 90, true, false))
        assertNull(d.feed(1500L, 90, true, false))
        assertNull(d.feed(1650L, 90, true, false))
    }

    @Test
    fun secondSoulRestartsRest() {
        val d = tele()
        d.restDropUntil(1000L + SOUL_REST_MS)
        assertNull(d.feed(1200L, 90, true, false))

        d.restDropUntil(1400L + SOUL_REST_MS)
        assertNull(d.feed(1500L, 90, true, false))
        assertNull(d.feed(1600L, 80, true, false))
        assertNull(d.feed(1750L, 80, true, false))
        assertNull(d.feed(1899L, 80, true, false))
        assertNull(d.feed(1900L, 80, true, false))
        assertNull(d.feed(2050L, 80, true, false))

        assertNull(d.feed(2100L, 70, true, false))
        assertNotNull(d.feed(2220L, 70, true, false))
    }

    @Test
    fun hpThresholdStillTeleportsDuringRest() {
        val d = tele(hpPct = 40)
        d.restDropUntil(1500L)

        assertNull(d.feed(1050L, 40, true, false))
        assertEquals("HP 39% (기준 40%)", d.feed(1170L, 39, true, false))
        assertEquals(1050L, d.since)
    }

    @Test
    fun lowCountContinuesAcrossSoulTap() {
        val d = tele(hpPct = 40)
        assertNull(d.feed(950L, 40, true, false))

        d.restDropUntil(1500L)
        assertEquals("HP 39% (기준 40%)", d.feed(1070L, 39, true, false))
        assertEquals(950L, d.since)
    }

    @Test
    fun firedHpIsKeptAcrossSoulTap() {
        val d = tele(hpPct = 40)
        assertNull(d.feed(800L, 40, true, false))
        assertNotNull(d.feed(920L, 40, true, false))

        d.restDropUntil(1500L)
        assertNull(d.feed(1050L, 39, true, false))
        assertNull(d.feed(1200L, 39, true, false))
        assertNull(d.feed(1500L, 39, true, false))
        assertNull(d.feed(1650L, 39, true, false))
    }

    @Test
    fun furtherTenPercentLossStillRearmsHpThresholdDuringRest() {
        val d = tele(hpPct = 40)
        assertNull(d.feed(800L, 40, true, false))
        assertNotNull(d.feed(920L, 40, true, false))

        d.restDropUntil(1500L)
        assertEquals("HP 30% (기준 40%)", d.feed(1100L, 30, true, false))
    }

    @Test
    fun homeHpStillWorksDuringRest() {
        val g = guard()
        g.restDropUntil(1500L)

        assertNull(g.sample(1050L, 20))
        val urgent = g.sample(1170L, 19)
        assertNotNull(urgent)
        assertTrue(urgent!!.home)
        assertEquals("HP 위험 19%", urgent.why)
        assertEquals(1050L, urgent.since)
    }

    @Test
    fun homeCountContinuesAcrossSoulTap() {
        val g = guard()
        assertNull(g.sample(950L, 20))

        g.restDropUntil(1500L)
        val urgent = g.sample(1070L, 20)
        assertNotNull(urgent)
        assertTrue(urgent!!.home)
        assertEquals(950L, urgent.since)
    }

    @Test
    fun guardStillTeleportsAtHpThresholdDuringRest() {
        val g = guard()
        g.restDropUntil(1500L)

        assertNull(g.sample(1050L, 40))
        val urgent = g.sample(1170L, 39)
        assertNotNull(urgent)
        assertFalse(urgent!!.home)
        assertEquals("HP 39% (기준 40%)", urgent.why)
    }

    @Test
    fun attackNotificationStillWorksDuringRest() {
        val g = guard()
        g.restDropUntil(1500L)

        val urgent = g.sample(1100L, 90, attack = true)
        assertNotNull(urgent)
        assertFalse(urgent!!.home)
        assertEquals("공격 알림", urgent.why)
    }

    @Test
    fun attackOnlyStillWorksDuringRest() {
        val d = tele()
        d.restDropUntil(1500L)

        assertEquals("공격 알림", d.attackOnly(90, true))
        assertNull(d.attackOnly(90, false))
    }

    @Test
    fun homeStillTakesPriorityOverAttackDuringRest() {
        val g = guard()
        g.restDropUntil(1500L)

        assertNull(g.sample(1050L, 20, attack = true))
        val urgent = g.sample(1170L, 19, attack = true)
        assertNotNull(urgent)
        assertTrue(urgent!!.home)
    }

    @Test
    fun teleportPermissionStillAppliesDuringRest() {
        val g = guard()
        g.restDropUntil(1500L)

        assertNull(g.sample(1050L, 40, can = false))
        assertNull(g.sample(1170L, 39, can = false))
        assertNull(g.sample(1300L, 39, attack = true, can = false))
    }

    @Test
    fun afterGapCannotUsePreSoulHpDuringRest() {
        val d = tele(hpPct = 40)
        assertNull(d.feed(500L, 80, true, false))
        d.restDropUntil(1500L)

        assertNull(d.feed(1100L, 39, true, false))
        assertEquals("HP 39% (기준 40%)", d.feed(1220L, 39, true, false))
    }

    @Test
    fun afterGapCannotUsePreSoulHpAfterRest() {
        val d = tele(hpPct = 40)
        assertNull(d.feed(900L, 80, true, false))
        d.restDropUntil(1500L)

        assertNull(d.feed(1500L, 39, true, false))
        assertEquals("HP 39% (기준 40%)", d.feed(1620L, 39, true, false))
    }

    @Test
    fun afterGapCannotUseHpReadDuringRest() {
        val d = tele(hpPct = 40)
        d.restDropUntil(1500L)

        assertNull(d.feed(1200L, 80, true, false))
        assertNull(d.feed(1800L, 39, true, false))
        assertEquals("HP 39% (기준 40%)", d.feed(1920L, 39, true, false))
    }

    @Test
    fun afterGapWorksAgainWithTwoPostRestSamples() {
        val d = tele(hpPct = 40)
        d.restDropUntil(1500L)

        assertNull(d.feed(1500L, 80, true, false))
        assertEquals("HP 39% (기준 40%)", d.feed(2100L, 39, true, false))
        assertEquals(2100L, d.since)
    }

    @Test
    fun resetSamplesDoesNotCancelRest() {
        val d = tele()
        d.restDropUntil(1500L)
        d.resetSamples()

        assertNull(d.feed(1050L, 100, true, false))
        assertNull(d.feed(1150L, 90, true, false))
        assertNull(d.feed(1300L, 90, true, false))
        assertNull(d.feed(1500L, 90, true, false))
    }

    @Test
    fun recreatedGuardUsesSameRestDeadline() {
        val until = 1000L + SOUL_REST_MS
        val old = guard()
        old.restDropUntil(until)
        assertNull(old.sample(1050L, 100))

        // HunterBase가 보관한 종료 시각을 새 HuntGuard에 전달
        val fresh = guard()
        fresh.restDropUntil(until)
        assertNull(fresh.sample(1100L, 100))
        assertNull(fresh.sample(1200L, 90))
        assertNull(fresh.sample(1350L, 90))
        assertNull(fresh.sample(1500L, 90))

        assertNull(fresh.sample(1600L, 80))
        val urgent = fresh.sample(1720L, 80)
        assertNotNull(urgent)
        assertEquals("1초 안에 HP 90% → 80%", urgent!!.why)
    }

    @Test
    fun normalDropStillWorksWithoutSoul() {
        val d = tele()
        assertNull(d.feed(1000L, 100, true, false))
        assertNull(d.feed(1100L, 90, true, false))
        assertEquals("1초 안에 HP 100% → 90%", d.feed(1220L, 90, true, false))
    }

    @Test
    fun immediateDropModeAlsoRespectsRest() {
        val d = tele(minMs = 0L)
        assertNull(d.feed(900L, 100, true, false))
        d.restDropUntil(1500L)

        assertNull(d.feed(1100L, 90, true, false))
        assertNull(d.feed(1500L, 90, true, false))
        assertEquals("1초 안에 HP 90% → 80%", d.feed(1501L, 80, true, false))
    }
}
