package com.devdooooo.hunt

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmptySlotTest {
    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun sameSlotSurvivesRestart() {
        val p = Prefs(ctx)
        p.slotTab = 2
        p.setKey(Spot.TELE, Key.F11)
        p.setEmptyBought("순간이동 주문서", true)
        val next = Prefs(ctx)
        assertEquals(setOf("순간이동 주문서@F2 탭 F11"), next.emptyBought)
        assertEquals(setOf("순간이동 주문서"), next.restoreEmptyBought())
    }

    @Test fun changingSlotReleasesBlock() {
        val p = Prefs(ctx)
        p.slotTab = 1
        p.setKey(Spot.TELE, Key.F11)
        p.setEmptyBought("순간이동 주문서", true)
        p.setKey(Spot.TELE, Key.F10)
        assertTrue(Prefs(ctx).restoreEmptyBought().isEmpty())
        p.setKey(Spot.TELE, Key.F11)
        assertTrue(Prefs(ctx).emptyBoughtLabels().isEmpty())
    }

    @Test fun changingTabReleasesBlock() {
        val p = Prefs(ctx)
        p.slotTab = 1
        p.setKey(Spot.TELEPORT, Key.F6)
        p.setEmptyBought("축순", true)
        p.slotTab = 3
        assertTrue(Prefs(ctx).restoreEmptyBought().isEmpty())
        assertTrue(Prefs(ctx).emptyBought.isEmpty())
    }

    @Test fun returnUsesBerBeforeReturn() {
        val p = Prefs(ctx)
        p.slotTab = 1
        p.setKey(Spot.BER, Key.F9)
        p.setKey(Spot.RETURN, Key.F12)
        assertEquals("F1 탭 F9", p.boughtPlace("귀환 주문서"))
        assertEquals("F1 탭 F9", p.boughtPlace("혈맹 귀환 주문서"))
        p.setEmptyBought("혈맹 귀환 주문서", true)
        p.setKey(Spot.BER, Key.NONE)
        assertEquals("F1 탭 F12", p.boughtPlace("혈맹 귀환 주문서"))
        assertFalse("혈맹 귀환 주문서" in p.restoreEmptyBought())
    }

    @Test fun fallbackSlotsAndUnknownTeleport() {
        val p = Prefs(ctx)
        p.slotTab = 1
        p.setKey(Spot.TELE, Key.NONE)
        p.setKey(Spot.BER, Key.NONE)
        p.setKey(Spot.RETURN, Key.NONE)
        p.setKey(Spot.TELEPORT, Key.NONE)
        assertEquals("F1 탭 F11", p.boughtPlace("순간이동 주문서"))
        assertEquals("F1 탭 F12", p.boughtPlace("귀환 주문서"))
        assertNull(p.boughtPlace("축순"))
        p.setEmptyBought("축순", true)
        assertTrue(p.emptyBought.isEmpty())
    }

    @Test fun oldRecordDoesNotBlock() {
        val cfg = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val old = setOf("귀환 주문서@F1 탭 F12")
        cfg.edit().putStringSet("emptyBought", old).commit()
        val p = Prefs(ctx)
        assertTrue(p.restoreEmptyBought().isEmpty())
        assertEquals(old, cfg.getStringSet("emptyBought", emptySet()))
    }

    @Test fun clearingOneKeepsOthers() {
        val p = Prefs(ctx)
        p.setKey(Spot.TELEPORT, Key.F6)
        p.setEmptyBought("축순", true)
        p.setEmptyBought("귀환 주문서", true)
        p.setEmptyBought("축순", false)
        assertEquals(setOf("귀환 주문서"), Prefs(ctx).emptyBoughtLabels())
    }
}
