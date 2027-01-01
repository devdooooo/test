package com.devdooooo.hunt

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TurnPickupsTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clean() = Report.clear(ctx)

    @Test fun interruptedOnly() = runBlocking {
        val p = TurnPickups(ctx)
        p.begin()
        p.tick(this, 0, true) { Picked(2, 1) to null }
        p.result()
        p.end()
        assertTrue(Report.all(ctx).isEmpty())
        val text = Report.summary(ctx)
        assertEquals(3, Regex("날빠 2 · 마물 1").findAll(text).count())
        assertFalse(text.contains("이번 판"))
    }

    @Test fun savedOnceAndCleared() = runBlocking {
        val p = TurnPickups(ctx)
        val now = System.currentTimeMillis()
        HuntStats.addPicked(ctx, Picked(0, 3), now - 86400000L)
        p.begin()
        p.tick(this, 0, true) { Picked(1, 2) to null }
        p.result()
        p.end()
        val turn = Report.Turn(now, 1000, 900, 0.1)
        p.save(turn)
        assertEquals(turn.copy(nalppa = 1, mamul = 2), Report.all(ctx).single())
        val text = Report.summary(ctx)
        assertTrue(text.contains("이번 판 날빠 1 · 마물 2"))
        assertTrue(text.contains("날빠 1 · 마물 5"))
        assertTrue(text.contains("날빠 0 · 마물 3"))
        assertEquals(Picked(1, 5), HuntStats.picked(ctx, 0))
        Report.clear(ctx)
        assertEquals(Picked(), p.result())
        assertFalse(Report.summary(ctx).contains("날빠"))
    }

    @Test fun skipsTownAndResetsOnReturn() = runBlocking {
        val p = TurnPickups(ctx)
        val resets = mutableListOf<Boolean>()
        suspend fun step(at: Long, field: Boolean) {
            p.tick(this, at, field) { reset ->
                resets += reset
                (if (reset) Picked() else Picked(1)) to null
            }
            p.result()
        }
        step(0, true)
        p.begin()
        step(100, true)
        step(499, true)
        step(500, true)
        step(900, false)
        step(1300, true)
        p.end()
        step(1700, true)
        assertEquals(listOf(true, false, true), resets)
        assertEquals(Picked(1), p.result())
    }

    @Test fun failureDoesNotStopHunt() = runBlocking {
        val p = TurnPickups(ctx)
        p.begin()
        p.tick(this, 0, true) { error("판독 실패") }
        p.result()
        p.tick(this, 400, true) { reset -> Picked(if (reset) 1 else 2) to null }
        assertEquals(Picked(1), p.result())
        p.end()
    }
}