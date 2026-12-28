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
    fun appendsToExistingHistory() {
        val file = java.io.File(ctx.filesDir, "debug_rounds.jsonl")
        file.writeText("""{"turn":7,"detail":"기존 기록"}""" + "\n")
        DebugRuns.add(ctx, RoundCheck().result(8), 1000L)
        val rows = DebugRuns.all(ctx)
        assertEquals(listOf(7, 8), rows.map { it.getInt("turn") })
        assertEquals("기존 기록", rows.first().getString("detail"))
    }

    @Test
    fun failedWritePreservesHistory() {
        val check = RoundCheck()
        DebugRuns.add(ctx, check.result(1), 1000L)
        val blocked = java.io.File(ctx.filesDir, "debug_rounds.jsonl.tmp")
        assertTrue(blocked.mkdir())
        try {
            DebugRuns.add(ctx, check.result(2), 1000L)
            assertEquals(1, DebugRuns.all(ctx).single().getInt("turn"))
        } finally {
            blocked.delete()
        }
        DebugRuns.add(ctx, check.result(3), 1000L)
        assertEquals(listOf(1, 3), DebugRuns.all(ctx).map { it.getInt("turn") })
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
        assertEquals((4..53).toList(), rows.map { it.getInt("turn") })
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
