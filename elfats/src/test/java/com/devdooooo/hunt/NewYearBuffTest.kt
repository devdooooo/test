package com.devdooooo.hunt

import android.widget.Switch
import kotlinx.coroutines.runBlocking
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
class NewYearBuffTest {
    private fun eventSwitch(): Switch {
        val g = SettingsPage()
        g.tab(5)
        val c = g.card("이벤트")
        return g.all(c).filterIsInstance<Switch>()
            .first { it.text.toString() == "새해 버프" }
    }

    @Test
    fun defaultOff() {
        assertFalse(eventSwitch().isChecked)
    }

    @Test
    fun eventSwitchPersists() {
        val first = eventSwitch()
        assertFalse(first.isChecked)
        first.performClick()
        assertTrue(eventSwitch().isChecked)
        eventSwitch().performClick()
        assertFalse(eventSwitch().isChecked)
    }

    private class Fake {
        var time = 0L
        var flag: Pair<Float, Float>? = 1110f to 220f
        var giran = true
        var successAt = 0
        var fallbackCalls = 0
        val taps = mutableListOf<Pair<Float, Float>>()
        val checks = mutableListOf<Long>()

        suspend fun run(): Boolean = tryNewYearBuff(
            findFlag = { flag },
            fallback = {
                fallbackCalls++
                if (giran) 1170f to 240f else null
            },
            tap = { x, y ->
                taps.add(x to y)
                flag = null
            },
            received = {
                checks.add(time)
                taps.size == successAt
            },
            clock = { time },
            waitMs = { time += it }
        )
    }

    @Test
    fun firstSuccessStopsImmediately() = runBlocking {
        val f = Fake()
        f.successAt = 1
        assertTrue(f.run())
        assertEquals(1, f.taps.size)
        assertEquals(1, f.checks.size)
        assertEquals(0L, f.time)
    }

    @Test
    fun threeFailuresReturnFalse() = runBlocking {
        val f = Fake()
        assertFalse(f.run())
        assertEquals(3, f.taps.size)
        assertEquals(9000L, f.time)
        assertEquals((0L until 9000L step 250L).toList(), f.checks)
    }

    @Test
    fun reuseLastFlagWhenCovered() = runBlocking {
        val f = Fake()
        f.successAt = 2
        assertTrue(f.run())
        assertEquals(listOf(1110f to 220f, 1110f to 220f), f.taps)
        assertEquals(0, f.fallbackCalls)
    }

    @Test
    fun noFixedTapOutsideGiran() = runBlocking {
        val f = Fake()
        f.flag = null
        f.giran = false
        assertFalse(f.run())
        assertTrue(f.taps.isEmpty())
        assertTrue(f.checks.isEmpty())
        assertEquals(3, f.fallbackCalls)
    }

    @Test
    fun fixedTapOnlyAfterWaitingInGiran() = runBlocking {
        val f = Fake()
        f.flag = null
        f.successAt = 1
        assertTrue(f.run())
        assertEquals(listOf(1170f to 240f), f.taps)
        assertEquals(1500L, f.time)
    }

    @Test
    fun newYearTemplatesExist() {
        val assets = RuntimeEnvironment.getApplication().assets
        val files = assets.list("tpl").orEmpty().toSet()
        for (name in listOf("TALK_GIRAN", "BUFF_FLAG", "BUFF_MSG")) {
            assertTrue(
                "assets/tpl에 $name 그림이 없음",
                files.any { it.equals("$name.png", ignoreCase = true) }
            )
        }
    }
}
