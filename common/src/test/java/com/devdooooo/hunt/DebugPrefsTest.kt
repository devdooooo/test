package com.devdooooo.hunt

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [DebugPrefsTest.AdminShadow::class])
class DebugPrefsTest {
    @Implements(License::class, isInAndroidSdk = false)
    class AdminShadow {
        @Implementation
        fun isAdmin(ctx: Context): Boolean = allowed

        companion object {
            var allowed = false
        }
    }

    private lateinit var ctx: Context
    private lateinit var prefs: Prefs

    @Before
    fun prepare() {
        ctx = RuntimeEnvironment.getApplication()
        AdminShadow.allowed = false
        prefs = Prefs(ctx)
        prefs.admin = false
        prefs.debugRun = false
        prefs.huntLoopOn = false
        prefs.huntLoopMin = 37
    }

    @Test
    fun nonAdminIgnoresDebug() {
        prefs.admin = true
        prefs.debugRun = true
        assertFalse(prefs.admin)
        assertFalse(prefs.debugNow)
        assertFalse(prefs.loopOnNow)
        assertEquals(37, prefs.loopMinNow)
        assertFalse(prefs.huntLoopOn)
        assertEquals(37, prefs.huntLoopMin)
    }

    @Test
    fun adminUsesFiveMinutesWithoutSavingIt() {
        AdminShadow.allowed = true
        prefs.admin = true
        prefs.debugRun = true
        assertTrue(prefs.admin)
        assertTrue(prefs.debugNow)
        assertTrue(prefs.loopOnNow)
        assertEquals(5, prefs.loopMinNow)

        val saved = Prefs(ctx)
        assertTrue(saved.debugRun)
        assertFalse(saved.huntLoopOn)
        assertEquals(37, saved.huntLoopMin)

        saved.debugRun = false
        assertFalse(saved.debugNow)
        assertFalse(saved.loopOnNow)
        assertEquals(37, saved.loopMinNow)
    }

    @Test
    fun originalLoopSurvivesAdminExit() {
        AdminShadow.allowed = true
        prefs.admin = true
        prefs.huntLoopOn = true
        prefs.huntLoopMin = 90
        prefs.debugRun = true
        assertEquals(5, prefs.loopMinNow)

        prefs.admin = false
        assertFalse(prefs.debugNow)
        assertTrue(prefs.loopOnNow)
        assertEquals(90, prefs.loopMinNow)
        assertTrue(prefs.huntLoopOn)
        assertEquals(90, prefs.huntLoopMin)
    }
}
