package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StopRulesTest {
    private fun look(zone: Zone, ats: Boolean, place: Place? = null, townCombat: Boolean = false) =
        Reading(zone, 90, 90, ats, at = 200L, place = place, townCombat = townCombat)

    @Test fun choosesWhereToStop() {
        assertEquals(StopMove.STAY, stopMove(look(Zone.SAFE, false, Place.OREN), 100L))
        assertEquals(StopMove.OREN, stopMove(look(Zone.COMBAT, true), 100L))
        assertEquals(StopMove.HOME, stopMove(look(Zone.COMBAT, false), 100L))
        assertEquals(StopMove.HOME, stopMove(look(Zone.SAFE, false, Place.OREN, townCombat = true), 100L))
    }

    @Test fun oldScreenOnlyReturns() {
        assertEquals(StopMove.HOME, stopMove(look(Zone.SAFE, false, Place.OREN), 200L))
        assertEquals(StopMove.HOME, stopMove(null, 100L))
    }

    @Test fun repairNeedsConfirmedDamage() {
        assertTrue(repaired(0, 1))
        assertTrue(repaired(2, 3))
        assertFalse(repaired(1, 1))
        assertFalse(repaired(null, 1))
    }

    /** 예전에 저장된 '재개 켬'은 쓰지 않고, 새로 켠 값은 기억 */
    @Test fun deathStopsUnlessTurnedOnAgain() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("cfg", 0).edit().putBoolean("deathResume", true).commit()
        assertFalse(Prefs(app).deathResume)
        Prefs(app).deathResume = true
        assertTrue(Prefs(app).deathResume)
    }
}
