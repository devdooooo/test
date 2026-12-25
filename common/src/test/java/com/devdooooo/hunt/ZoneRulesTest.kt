package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneRulesTest {
    private fun reading(
        zone: Zone = Zone.NORMAL,
        seen: Boolean = true,
        ats: Boolean = false,
        atsTime: Boolean = false
    ) = Reading(
        zone = zone,
        mp = 100,
        hp = 100,
        ats = ats,
        atsTime = atsTime,
        at = 0L,
        zoneSeen = seen
    )

    @Test
    fun normalThreeSeconds() {
        val stay = NormalStay()
        val r = reading()
        assertFalse(stay.feed(r, 0))
        assertFalse(stay.feed(r, 2900))
        assertFalse(stay.feed(r, 2999))
        assertTrue(stay.feed(r, 3000))
        assertTrue(stay.feed(r, 3500))
    }

    @Test
    fun sameReadingStillCounts() {
        val stay = NormalStay()
        val r = reading()
        assertFalse(stay.feed(r, 1000))
        assertFalse(stay.feed(r, 3900))
        assertTrue(stay.feed(r, 4000))
    }

    @Test
    fun heldNormalCannotStart() {
        val stay = NormalStay()
        val held = reading(seen = false)
        assertFalse(stay.feed(held, 1000))
        assertFalse(stay.feed(held, 5000))
        assertFalse(stay.feed(reading(), 6000))
        assertFalse(stay.feed(reading(), 8999))
        assertTrue(stay.feed(reading(), 9000))
    }

    @Test
    fun heldNormalKeepsStartButCannotFire() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(), 1000))
        assertFalse(stay.feed(reading(seen = false), 3900))
        assertFalse(stay.feed(reading(seen = false), 4000))
        assertFalse(stay.feed(reading(seen = false), 5000))
        assertTrue(stay.feed(reading(), 5100))
    }

    @Test
    fun safeRestartsTimer() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(), 1000))
        assertFalse(stay.feed(reading(Zone.SAFE), 3900))
        assertFalse(stay.feed(reading(), 4000))
        assertFalse(stay.feed(reading(), 6999))
        assertTrue(stay.feed(reading(), 7000))
    }

    @Test
    fun combatUnknownAndNullRestartTimer() {
        for (other in listOf(reading(Zone.COMBAT), reading(Zone.UNKNOWN), null)) {
            val stay = NormalStay()
            assertFalse(stay.feed(reading(), 1000))
            assertFalse(stay.feed(other, 3900))
            assertFalse(stay.feed(reading(), 4000))
            assertFalse(stay.feed(reading(), 6999))
            assertTrue(stay.feed(reading(), 7000))
        }
    }

    @Test
    fun atsWithTimeRestartsTimer() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(), 1000))
        assertFalse(stay.feed(reading(ats = true, atsTime = true), 4000))
        assertFalse(stay.feed(reading(), 4100))
        assertFalse(stay.feed(reading(), 7099))
        assertTrue(stay.feed(reading(), 7100))
    }

    @Test
    fun heldNormalWithAtsTimeAlsoRestartsTimer() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(), 1000))
        assertFalse(stay.feed(reading(seen = false, ats = true, atsTime = true), 4000))
        assertFalse(stay.feed(reading(), 4100))
        assertTrue(stay.feed(reading(), 7100))
    }

    @Test
    fun atsAloneDoesNotStopTimer() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(ats = true), 1000))
        assertTrue(stay.feed(reading(ats = true), 4000))
    }

    @Test
    fun timeWithoutAtsDoesNotStopTimer() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(atsTime = true), 1000))
        assertTrue(stay.feed(reading(atsTime = true), 4000))
    }

    @Test
    fun resetStartsOver() {
        val stay = NormalStay()
        assertFalse(stay.feed(reading(), 1000))
        stay.reset()
        assertFalse(stay.feed(reading(), 5000))
        assertFalse(stay.feed(reading(), 7999))
        assertTrue(stay.feed(reading(), 8000))
    }

    @Test
    fun customLimit() {
        val stay = NormalStay(500)
        assertFalse(stay.feed(reading(), 100))
        assertFalse(stay.feed(reading(), 599))
        assertTrue(stay.feed(reading(), 600))
    }

    @Test
    fun safeAlwaysBlocksTele() {
        val gate = TeleGate()
        val safe = reading(Zone.SAFE)
        assertFalse(gate.allow(safe, 0))
        gate.home(1000)
        assertFalse(gate.allow(safe, 1000))
        assertFalse(gate.allow(safe, 4000))
        assertFalse(gate.allow(safe, 10_999))
        assertFalse(gate.allow(safe, 11_000))
        assertFalse(gate.allow(safe, 20_000))
        assertFalse(gate.allow(reading(Zone.SAFE, seen = false), 21_000))
    }

    @Test
    fun noHomeAllowsOtherZones() {
        val gate = TeleGate()
        assertTrue(gate.allow(reading(Zone.NORMAL), 0))
        assertTrue(gate.allow(reading(Zone.COMBAT), 0))
        assertTrue(gate.allow(reading(Zone.UNKNOWN), 0))
        assertTrue(gate.allow(null, 0))
    }

    @Test
    fun homeBlocksFirstThreeSeconds() {
        val gate = TeleGate()
        gate.home(0)
        for (r in listOf(reading(), reading(Zone.COMBAT), reading(Zone.UNKNOWN), null)) {
            assertFalse(gate.allow(r, 0))
            assertFalse(gate.allow(r, 1000))
            assertFalse(gate.allow(r, 2999))
        }
    }

    @Test
    fun homeAllowsCombatAndNormalAfterThreeSeconds() {
        val gate = TeleGate()
        gate.home(1000)
        for (t in listOf(4000L, 6000L, 10_999L)) {
            assertTrue(gate.allow(reading(Zone.NORMAL), t))
            assertTrue(gate.allow(reading(Zone.COMBAT), t))
            assertFalse(gate.allow(reading(Zone.UNKNOWN), t))
            assertFalse(gate.allow(null, t))
            assertFalse(gate.allow(reading(Zone.SAFE), t))
        }
    }

    @Test
    fun homeExpiresAtTenSeconds() {
        val gate = TeleGate()
        gate.home(1000)
        assertFalse(gate.allow(null, 10_999))
        assertTrue(gate.allow(null, 11_000))
        assertTrue(gate.allow(reading(Zone.UNKNOWN), 11_001))
        assertFalse(gate.allow(reading(Zone.SAFE), 11_002))
    }

    @Test
    fun anotherHomeRestartsBlock() {
        val gate = TeleGate()
        gate.home(1000)
        assertTrue(gate.allow(reading(), 4000))
        gate.home(4100)
        assertFalse(gate.allow(reading(), 7099))
        assertTrue(gate.allow(reading(), 7100))
        assertFalse(gate.allow(null, 14_099))
        assertTrue(gate.allow(null, 14_100))
    }

    @Test
    fun requiredAndSavedOptionalKeys() {
        val need = setOf(Key.F1, Key.F5)
        val optional = setOf(Key.F5, Key.F9, Key.F11)
        val saved = setOf(Key.F1, Key.F9, Key.ESC)
        assertEquals(
            setOf(Key.F1, Key.F5, Key.F9),
            keysToFind(need, optional, saved)
        )
    }

    @Test
    fun requiredKeysRemainWithoutSavedPositions() {
        val need = setOf(Key.F1, Key.F5)
        assertEquals(need, keysToFind(need, setOf(Key.F9), emptySet()))
        assertEquals(need, keysToFind(need, emptySet(), setOf(Key.F11)))
    }

    @Test
    fun optionalKeysOnlyWhenSaved() {
        assertEquals(
            setOf(Key.F9),
            keysToFind(emptySet(), setOf(Key.F9, Key.F11), setOf(Key.F9))
        )
        assertTrue(keysToFind(emptySet(), emptySet(), emptySet()).isEmpty())
    }

    @Test
    fun zoneMemorySeenAndHeld() {
        val memory = ZoneMemory()
        assertFalse(memory.seen)

        assertEquals(
            ZoneMemory.Result(Zone.NORMAL, false),
            memory.feed(Zone.NORMAL, null, 1000)
        )
        assertTrue(memory.seen)

        assertEquals(
            ZoneMemory.Result(Zone.NORMAL, false),
            memory.feed(null, null, 1500)
        )
        assertFalse(memory.seen)

        assertEquals(
            ZoneMemory.Result(Zone.NORMAL, false),
            memory.feed(null, null, 2999)
        )
        assertFalse(memory.seen)

        assertEquals(
            ZoneMemory.Result(Zone.UNKNOWN, false),
            memory.feed(null, null, 3000)
        )
        assertFalse(memory.seen)

        assertEquals(
            ZoneMemory.Result(Zone.SAFE, false),
            memory.feed(Zone.SAFE, null, 3100)
        )
        assertTrue(memory.seen)
    }

    @Test
    fun zoneMemoryUnknownIsNotSeen() {
        val memory = ZoneMemory()
        assertEquals(
            ZoneMemory.Result(Zone.UNKNOWN, false),
            memory.feed(Zone.UNKNOWN, null, 1000)
        )
        assertFalse(memory.seen)

    }

    @Test
    fun zoneMemoryHeldNormalDoesNotTriggerReturn() {
        val memory = ZoneMemory()
        val stay = NormalStay()

        fun feed(z: Zone?, t: Long): Boolean {
            val result = memory.feed(z, null, t)
            return stay.feed(reading(result.zone, seen = memory.seen), t)
        }

        assertFalse(feed(Zone.NORMAL, 1000))
        assertFalse(feed(Zone.NORMAL, 3500))
        assertFalse(feed(null, 4000))
        assertFalse(feed(null, 5000))
        assertFalse(feed(Zone.COMBAT, 5100))
        assertFalse(feed(Zone.NORMAL, 5200))
        assertTrue(feed(Zone.NORMAL, 8200))
    }
}
