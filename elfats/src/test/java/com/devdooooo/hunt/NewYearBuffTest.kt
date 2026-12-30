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
        var successAt = -1
        var iconAt: (Long) -> Boolean = { taps.size == successAt }
        var greenAt: (Long) -> Float? = { 0f }
        val tapTimes = mutableListOf<Long>()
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
                tapTimes.add(time)
                flag = null
            },
            icon = {
                checks.add(time)
                iconAt(time)
            },
            green = { _, _ -> greenAt(time) },
            clock = { time },
            waitMs = { time += it }
        )
    }

    @Test
    fun firstSuccessStopsImmediately() = runBlocking {
        val f = Fake()
        f.successAt = 1
        assertTrue(f.run())
        assertEquals(listOf(0L), f.tapTimes)
        assertEquals(listOf(0L, 0L), f.checks)
        assertEquals(0L, f.time)
    }

    @Test
    fun newIconStopsAfterOneTap() = runBlocking {
        val f = Fake()
        f.iconAt = { it >= 500L }
        assertTrue(f.run())
        assertEquals(listOf(0L), f.tapTimes)
        assertEquals(listOf(0L, 0L, 250L, 500L), f.checks)
        assertEquals(500L, f.time)
    }

    @Test
    fun existingIconWithGreenStopsImmediately() = runBlocking {
        val f = Fake()
        f.iconAt = { true }
        f.greenAt = { if (it >= 500L) 0.06f else 0f }
        assertTrue(f.run())
        assertEquals(listOf(0L), f.tapTimes)
        assertEquals(listOf(0L), f.checks)
        assertEquals(750L, f.time)
    }

    @Test
    fun existingIconWithoutGreenWaitsThreeSeconds() = runBlocking {
        val f = Fake()
        f.iconAt = { true }
        assertTrue(f.run())
        assertEquals(listOf(0L), f.tapTimes)
        assertEquals(listOf(0L, 3000L), f.checks)
        assertEquals(3000L, f.time)
    }

    @Test
    fun expiredIconWithoutGreenRetries() = runBlocking {
        val f = Fake()
        f.iconAt = { it < 3000L || f.taps.size >= 2 }
        assertTrue(f.run())
        assertEquals(listOf(0L, 3000L), f.tapTimes)
        assertEquals(listOf(0L, 3000L, 3000L, 3000L), f.checks)
        assertEquals(3000L, f.time)
    }

    @Test
    fun noIconAndNoGreenFailsAfterThreeTaps() = runBlocking {
        val f = Fake()
        assertFalse(f.run())
        assertEquals(listOf(0L, 3000L, 6000L), f.tapTimes)
        assertEquals(9000L, f.time)
        val expected = listOf(0L, 3000L, 6000L).flatMap { start ->
            listOf(start) + (start until (start + 3000L) step 250L).toList()
        }
        assertEquals(expected, f.checks)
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
    fun greenWithoutIconStopsAfterOneTap() = runBlocking {
        val f = Fake()
        f.greenAt = { if (it in 500L..2500L) 0.17f else 0f }
        assertTrue(f.run())
        assertEquals(listOf(0L), f.tapTimes)
        assertEquals(750L, f.time)
    }

    @Test
    fun waitForExistingGreenToDisappear() = runBlocking {
        val f = Fake()
        f.greenAt = {
            when {
                it < 1000L -> 0.03f
                it < 1500L -> 0f
                else -> 0.06f
            }
        }
        assertTrue(f.run())
        assertEquals(listOf(1000L), f.tapTimes)
        assertEquals(1750L, f.time)
    }

    @Test
    fun persistentGreenCannotProveSuccess() = runBlocking {
        val f = Fake()
        f.greenAt = { 0.42f }
        assertFalse(f.run())
        assertEquals(listOf(3000L, 9000L, 15000L), f.tapTimes)
        assertEquals(18000L, f.time)
    }

    @Test
    fun singleGreenFlashIsNotSuccess() = runBlocking {
        val f = Fake()
        f.greenAt = { if (it == 500L) 0.75f else 0f }
        assertFalse(f.run())
        assertEquals(3, f.taps.size)
    }

    @Test
    fun unreadableBeforeTapUsesIconOnly() = runBlocking {
        val f = Fake()
        f.greenAt = { if (it == 0L) null else 0.42f }
        f.successAt = 2
        assertTrue(f.run())
        assertEquals(listOf(0L, 6000L), f.tapTimes)
    }

    @Test
    fun unreadableSampleBreaksConsecutiveGreen() = runBlocking {
        val f = Fake()
        f.greenAt = {
            when (it) {
                500L, 1000L -> 0.17f
                750L -> null
                else -> 0f
            }
        }
        assertFalse(f.run())
        assertEquals(3, f.taps.size)
    }

    @Test
    fun greenShareMeasuresRgbPixels() {
        val gray = floatArrayOf(100f, 100f, 100f)
        val green = floatArrayOf(100f, 150f, 100f)
        assertEquals(0f, greenShare(gray), 0f)
        assertEquals(1f, greenShare(green), 0f)
        assertEquals(0.5f, greenShare(gray + green), 0f)
        assertEquals(0f, greenShare(floatArrayOf(100f, 112f, 100f)), 0f)
        assertEquals(0f, greenShare(floatArrayOf(80f, 120f, 108f)), 0f)
    }

    @Test
    fun newYearTemplatesExist() {
        val assets = RuntimeEnvironment.getApplication().assets
        val files = assets.list("tpl").orEmpty().toSet()
        for (name in listOf("TALK_GIRAN", "BUFF_FLAG", "BUFF_ICON")) {
            assertTrue(
                "assets/tpl에 $name 그림이 없음",
                files.any { it.equals("$name.png", ignoreCase = true) }
            )
        }
    }
}
