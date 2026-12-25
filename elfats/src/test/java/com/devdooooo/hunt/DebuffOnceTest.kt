package com.devdooooo.hunt

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DebuffOnceTest {
    private lateinit var ctx: Context
    private lateinit var sp: SharedPreferences

    @Before
    fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
    }

    @Test
    fun savedOffTurnsOnOnce() {
        sp.edit().putBoolean("debuffOn", false).commit()

        val prefs = Prefs(ctx)

        assertTrue(prefs.debuffOn)
        assertTrue(sp.getBoolean("debuffOn", false))
        assertTrue(sp.getBoolean("debuffForced", false))
    }

    @Test
    fun manualOffStaysOff() {
        sp.edit().putBoolean("debuffOn", false).commit()
        val prefs = Prefs(ctx)
        assertTrue(prefs.debuffOn)

        prefs.debuffOn = false

        assertFalse(Prefs(ctx).debuffOn)
    }

    @Test
    fun freshInstallStartsOnAndKeepsManualOff() {
        val prefs = Prefs(ctx)
        assertTrue(prefs.debuffOn)
        assertTrue(sp.getBoolean("debuffForced", false))

        prefs.debuffOn = false

        assertFalse(Prefs(ctx).debuffOn)
    }

    @Test
    fun profileOffStaysOff() {
        sp.edit().putBoolean("debuffOn", false).commit()
        val prefs = Prefs(ctx)
        assertTrue(prefs.debuffOn)

        Profile.apply(ctx, JSONObject().put("debuffOn", 0), null)

        assertFalse(prefs.debuffOn)
        assertFalse(Prefs(ctx).debuffOn)
    }
}
