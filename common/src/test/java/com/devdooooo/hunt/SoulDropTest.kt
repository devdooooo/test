package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Test

class SoulDropTest {
    private val logs = mutableListOf<String>()
    private fun guard(limit: Int = 0, drop: Int = 10, home: Int = 0) =
        HuntGuard(home, 2, DangerTele(limit, drop, true, 120L), 120L) { true }

    private fun HuntGuard.hp(t: Long, value: Int, attack: Boolean = false) =
        checkHpValue(t, value, attack) { true }

    private fun HuntGuard.tap(t: Long = 0L) {
        beginSoulDrop(t) { logs.add(it) }
        restDropUntil(t + SOUL_REST_MS)
    }

    @Test fun delayedDrops() {
        for (t in listOf(1200L, 1500L, 2000L, 3300L)) for (loss in listOf(7, 10, 14)) {
            logs.clear()
            val g = guard()
            g.hp(0, 88)
            g.tap()
            g.hp(t - 200, 88)
            assertNull(g.hp(t, 88 - loss))
            assertTrue(logs.isEmpty())
            assertNull(g.hp(t + 120, 88 - loss))
            assertNull(g.hp(t + 250, 88 - loss))
            assertEquals(if (loss >= 10) 1 else 0, logs.size)
        }
    }

    @Test fun otherTriggers() {
        val g = guard()
        g.tap()
        g.hp(900, 65)
        assertNull(g.hp(1100, 51))
        assertNull(g.hp(1300, 31))
        assertFalse(g.hp(1420, 31)!!.home)
        val low = guard(60)
        low.tap()
        low.hp(100, 59)
        assertFalse(low.hp(220, 59)!!.home)
        assertEquals("공격 알림", guard().apply { tap() }.hp(200, 80, true)?.why)
        val home = guard(60, home = 35)
        home.tap()
        home.hp(900, 70)
        home.hp(1100, 31)
        assertTrue(home.hp(1220, 31)!!.home)
    }

    @Test fun expirationAndRecovery() {
        for (recover in listOf(true, false)) {
            val g = guard()
            g.hp(0, 88)
            g.tap()
            g.hp(3200, 88)
            g.hp(3400, 74)
            val base = if (recover) 85 else 74
            val at = if (recover) 3600L else 4000L
            assertNull(g.hp(at, base))
            assertNull(g.hp(at + 50, base))
            assertNull(g.hp(at + 100, base - 10))
            assertFalse(g.hp(at + 220, base - 10)!!.home)
        }
    }

    @Test fun repeatedAndCancelled() {
        val g = guard()
        g.tap()
        g.tap(3000)
        g.hp(4000, 88)
        g.hp(4100, 78)
        assertNull(g.hp(4220, 78))
        g.tap(4300)
        g.cancelSoul()
        g.hp(4400, 88)
        g.hp(4500, 78)
        assertNotNull(g.hp(4620, 78))
    }

    @Test fun gapsAndSettings() {
        for (loss in listOf(14, 20)) {
            val g = guard(75)
            g.tap()
            g.hp(900, 88)
            assertEquals(loss == 20, g.hp(2100, 88 - loss) != null)
        }
        val expired = guard(75)
        expired.tap()
        expired.hp(3000, 88)
        assertNull(expired.hp(4000, 74))
        for (drop in listOf(0, 25, 20)) {
            val g = guard(drop = drop)
            g.tap()
            g.hp(900, 88)
            g.hp(1100, 68)
            assertEquals(drop == 20, g.hp(1220, 68) != null)
        }
    }
}
