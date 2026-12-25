package com.devdooooo.hunt

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DebugRunsTest {
    private lateinit var ctx: Context

    @Before
    fun prepare() {
        ctx = RuntimeEnvironment.getApplication()
        DebugRuns.clear(ctx)
    }

    @Test
    fun keepsLatestFifty() {
        val check = RoundCheck()
        check.note(Func.ENTER, true)
        for (turn in 1..53) {
            DebugRuns.add(ctx, check.result(turn), 300000L)
        }
        val rows = DebugRuns.all(ctx)
        assertEquals(50, rows.size)
        assertEquals(4, rows.first().getInt("turn"))
        assertEquals(53, rows.last().getInt("turn"))
        assertTrue(DebugRuns.text(ctx).startsWith("53판"))
    }

    @Test
    fun savesDetailsAndRecording() {
        val check = RoundCheck()
        check.note(Func.BUY, true, "화살 100개")
        check.note(Func.BUY, false, "물약 구매 실패")
        check.off(Func.SOUL)
        DebugRuns.add(ctx, check.result(3), 123000L, "round3.mp4", "중간에 멈춤")

        val row = DebugRuns.all(ctx).single()
        assertEquals(123000L, row.getLong("huntMs"))
        assertEquals("round3.mp4", row.getString("recording"))
        assertEquals("중간에 멈춤", row.getString("detail"))
        val buy = row.getJSONObject("functions").getJSONObject("BUY")
        assertEquals("FAIL", buy.getString("mark"))
        assertEquals(1, buy.getInt("ok"))
        assertEquals(1, buy.getInt("fail"))
        assertEquals(2, buy.getJSONArray("details").length())
        assertTrue(DebugRuns.text(ctx).contains("소울  안 씀"))
        assertTrue(DebugRuns.text(ctx).contains("사냥 2분 3초"))
        assertTrue(DebugRuns.clear(ctx))
        assertTrue(DebugRuns.all(ctx).isEmpty())
    }
}
