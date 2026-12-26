package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeleAgainTest {
    private fun tele() = DangerTele(75, 0, true, 120L)

    private fun DangerTele.sample(t: Long, hp: Int, can: Boolean = true) =
        feed(t, hp, can, false)

    private fun fired(hp: Int = 73): DangerTele {
        val d = tele()
        assertNull(d.sample(0L, hp))
        assertNull(d.sample(100L, hp))
        assertEquals("HP $hp% (기준 75%)", d.sample(200L, hp))
        return d
    }

    @Test
    fun fallingHpTeleportsAgainWithinTwoAndAHalfSeconds() {
        val d = fired()
        var againAt: Long? = null
        for (i in 1..25) {
            val elapsed = i * 100L
            val hp = if (i <= 15) 73 - i / 3 else 68 - (i - 15) * 8 / 10
            val why = d.sample(200L + elapsed, hp)
            if (elapsed < 1500L) assertNull(why)
            if (why != null && againAt == null) {
                againAt = elapsed
                assertEquals("HP 68% (기준 75%) · 텔레포트 뒤에도 72% → 68%", why)
                assertEquals(1400L, d.since)
            }
        }
        assertNotNull(againAt)
        assertTrue(againAt!! in 1500L..2500L)
    }

    @Test
    fun steadyLowHpDoesNotTeleportAgain() {
        val d = fired()
        for (i in 1..100) {
            assertNull(d.sample(200L + i * 100L, 73))
        }
    }

    @Test
    fun smallFluctuationsDoNotTeleportAgain() {
        val d = fired()
        val hp = intArrayOf(73, 72, 71, 72, 73)
        for (i in 1..100) {
            assertNull(d.sample(200L + i * 100L, hp[i % hp.size]))
        }
    }

    @Test
    fun damageBeforeMovementDoesNotCount() {
        val d = fired()
        for (i in 1..100) {
            val hp = if (i < 5) 73 - i * 2 else 65
            assertNull(d.sample(200L + i * 100L, hp))
        }
    }

    @Test
    fun slowRecoveryBelowThresholdDoesNotTeleportAgain() {
        val d = fired(65)
        for (i in 1..100) {
            assertNull(d.sample(200L + i * 100L, 65 + i / 11))
        }
    }

    @Test
    fun blockedTeleportForgetsOldDamage() {
        val d = fired()
        for (i in 1..30) {
            val hp = if (i <= 10) 73 else 68
            assertNull(d.sample(200L + i * 100L, hp, false))
        }
        assertNull(d.sample(3300L, 68))
        assertNull(d.sample(3500L, 68))
        assertNull(d.sample(3700L, 68))
    }

    @Test
    fun recentDamageCountsWhileBlocked() {
        val d = fired()
        for (i in 1..20) {
            val hp = if (i < 18) 73 else 70
            assertNull(d.sample(200L + i * 100L, hp, false))
        }
        assertEquals(
            "HP 70% (기준 75%) · 텔레포트 뒤에도 73% → 70%",
            d.sample(2300L, 70)
        )
        assertEquals(2000L, d.since)
    }

    @Test
    fun soulDamageIsIgnoredButNewDamageCounts() {
        val d = fired()
        assertNull(d.sample(700L, 73))
        assertNull(d.sample(1100L, 73))
        d.restDropUntil(1200L + SOUL_REST_MS)
        assertNull(d.sample(1300L, 70))
        assertNull(d.sample(1500L, 68))
        assertNull(d.sample(1699L, 68))
        assertNull(d.sample(1700L, 68))
        assertNull(d.sample(1900L, 68))
        assertNull(d.sample(2100L, 65))
        assertEquals(
            "HP 65% (기준 75%) · 텔레포트 뒤에도 68% → 65%",
            d.sample(2220L, 65)
        )
        assertEquals(2100L, d.since)
    }

    @Test
    fun soulRestClearsFallEvenWithoutReadingsDuringRest() {
        val d = fired()
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1400L, 70))
        d.restDropUntil(2000L)
        assertNull(d.sample(2000L, 68))
        assertNull(d.sample(2200L, 68))
    }

    @Test
    fun oneBadReadingDoesNotTeleportAgain() {
        val d = fired()
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1500L, 73))
        assertNull(d.sample(1700L, 65))
        assertNull(d.sample(1900L, 73))
        assertNull(d.sample(2100L, 73))
    }

    @Test
    fun homeTakesPriorityOverAnotherTeleport() {
        val g = HuntGuard(68, 2, tele(), 120L) { true }
        fun sample(t: Long, hp: Int) = g.checkHpValue(t, hp, false) { true }

        assertNull(sample(0L, 73))
        val first = sample(200L, 73)
        assertNotNull(first)
        assertFalse(first!!.home)
        assertNull(sample(700L, 73))
        assertNull(sample(1100L, 73))
        assertNull(sample(1500L, 68))
        val urgent = sample(1700L, 67)
        assertNotNull(urgent)
        assertTrue(urgent!!.home)
        assertEquals("HP 위험 67%", urgent.why)
        assertEquals(1500L, urgent.since)
    }

    @Test
    fun thirdTeleportWaitsAnotherFifteenHundredMilliseconds() {
        val d = fired()
        for (i in 1..14) {
            assertNull(d.sample(200L + i * 100L, if (i < 9) 73 else 69))
        }
        assertEquals(
            "HP 69% (기준 75%) · 텔레포트 뒤에도 73% → 69%",
            d.sample(1700L, 69)
        )
        for (i in 1..14) {
            assertNull(d.sample(1700L + i * 100L, if (i < 9) 69 else 65))
        }
        assertEquals(
            "HP 65% (기준 75%) · 텔레포트 뒤에도 69% → 65%",
            d.sample(3200L, 65)
        )
        assertEquals(2600L, d.since)
    }

    @Test
    fun attackOnlyUsesPreviousReadingTime() {
        val d = tele()
        assertNull(d.sample(1000L, 73))
        assertEquals("공격 알림", d.attackOnly(73, true))
        assertNull(d.sample(1500L, 73))
        assertNull(d.sample(1900L, 70))
        assertNull(d.sample(2100L, 70))
        assertNull(d.sample(2499L, 70))
        assertEquals(
            "HP 70% (기준 75%) · 텔레포트 뒤에도 73% → 70%",
            d.sample(2500L, 70)
        )
        assertEquals(1900L, d.since)
    }

    @Test
    fun attackOnlyWithoutPreviousUsesNextReadingTime() {
        val d = tele()
        assertEquals("공격 알림", d.attackOnly(73, true))
        assertNull(d.sample(5000L, 73))
        assertNull(d.sample(5500L, 73))
        assertNull(d.sample(5900L, 70))
        assertNull(d.sample(6100L, 70))
        assertNull(d.sample(6499L, 70))
        assertNotNull(d.sample(6500L, 70))
    }

    @Test
    fun attackOnlyClearsPreviousFall() {
        val d = fired()
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1400L, 70))
        assertEquals("공격 알림", d.attackOnly(70, true))
        for (i in 1..25) {
            assertNull(d.sample(1400L + i * 100L, 70))
        }
    }

    @Test
    fun minimumDurationIsRequired() {
        val d = fired()
        assertNull(d.sample(1500L, 73))
        assertNull(d.sample(1700L, 70))
        assertNull(d.sample(1800L, 70))
        assertNull(d.sample(1819L, 70))
        assertNotNull(d.sample(1820L, 70))
        assertEquals(1700L, d.since)
    }

    @Test
    fun twoHitsAreRequiredEvenWithoutMinimumDuration() {
        val d = DangerTele(75, 0, false)
        assertNull(d.sample(0L, 73))
        assertNotNull(d.sample(100L, 73))
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1600L, 70))
        assertNotNull(d.sample(1700L, 70))
        assertEquals(1600L, d.since)
    }

    @Test
    fun halfSecondGapRestartsConfirmation() {
        val d = fired()
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1500L, 70))
        assertNull(d.sample(2001L, 70))
        assertNotNull(d.sample(2121L, 70))
        assertEquals(2001L, d.since)
    }

    @Test
    fun threeSecondWindowKeepsRecentPeak() {
        val d = fired()
        assertNull(d.sample(700L, 73))
        assertNull(d.sample(3200L, 70))
        assertNotNull(d.sample(3320L, 70))
    }

    @Test
    fun peakOlderThanThreeSecondsExpires() {
        val d = fired()
        assertNull(d.sample(700L, 73))
        assertNull(d.sample(3701L, 70))
        assertNull(d.sample(3900L, 70))
    }

    @Test
    fun resetClearsFallButKeepsFiredHp() {
        val d = fired()
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1500L, 70))
        d.resetSamples()
        assertNull(d.sample(1700L, 70))
        assertNull(d.sample(1900L, 70))
    }

    @Test
    fun aboveThresholdClearsFallWithoutRearming() {
        val d = fired()
        assertNull(d.sample(1000L, 73))
        assertNull(d.sample(1500L, 70))
        assertNull(d.sample(1600L, 76))
        assertNull(d.sample(1700L, 70))
        assertNull(d.sample(1900L, 70))
    }

    @Test
    fun originalRearmSequenceStillWorks() {
        val d = DangerTele(65, 0, false)
        assertNull(d.sample(0L, 64))
        assertEquals("HP 64% (기준 65%)", d.sample(2000L, 64))
        assertNull(d.sample(4000L, 64))
        assertNull(d.sample(6000L, 60))
        assertNull(d.sample(8000L, 70))
        assertNull(d.sample(10000L, 60))
        assertEquals("HP 54% (기준 65%)", d.sample(12000L, 54))
    }
}
