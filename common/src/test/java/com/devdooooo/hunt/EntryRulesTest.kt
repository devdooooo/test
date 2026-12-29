package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryRulesTest {
    @Test fun pcLandingNeverFallsThroughToPortal() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String>()
        suspend fun run(pc: Boolean, moving: Boolean) = enterHunt(pc, moving,
            { calls.add("pc"); false }, { calls.add("move") }, { calls.add("portal") })
        check(runCatching { run(true, true) }.exceptionOrNull() is EntryFail)
        check(calls == listOf("pc"))
        run(false, false)
        run(false, true)
        check(calls == listOf("pc", "portal", "move", "portal"))
    }

    @Test fun threeFailsRestThenThreeMoreStop() {
        val t = EntryTries()
        assertEquals(
            listOf(EntryNext.AGAIN, EntryNext.AGAIN, EntryNext.REST, EntryNext.AGAIN, EntryNext.AGAIN, EntryNext.STOP),
            List(6) { t.failed() }
        )
    }

    @Test fun successStartsOver() {
        val t = EntryTries()
        repeat(5) { t.failed() }
        t.reset()
        assertEquals(listOf(EntryNext.AGAIN, EntryNext.AGAIN, EntryNext.REST), List(3) { t.failed() })
    }

    private fun e(level: Int?, pct: Double) = Report.Exp(level, pct)

    @Test fun findsLowerExp() {
        assertTrue(ExpLoss.below(e(45, 50.0), e(45, 45.0)))
        assertTrue(ExpLoss.below(e(null, 50.0), e(45, 45.0)))
        assertTrue(ExpLoss.below(e(45, 2.0), e(44, 97.0)))   // 레벨이 내려감
        assertFalse(ExpLoss.below(e(45, 50.0), e(45, 50.0)))
        assertFalse(ExpLoss.below(e(45, 90.0), e(46, 10.0)))  // 레벨업
        assertFalse(ExpLoss.below(e(null, 90.0), e(null, 10.0)))   // 레벨업일 수 있음
        assertFalse(ExpLoss.below(e(39, 50.0), e(13, 45.0)))  // 레벨을 잘못 읽음
    }

    @Test fun oneWrongReadingIsNotLossWhileAlive() {
        val low = e(45, 45.0)
        assertFalse(ExpLoss.lost(null, e(45, 50.0), low, died = false))
        assertFalse(ExpLoss.lost(e(45, 40.0), e(45, 95.0), low, died = false))
        assertTrue(ExpLoss.lost(e(45, 49.0), e(45, 50.0), low, died = false))
        assertTrue(ExpLoss.lost(null, e(45, 50.0), low, died = true))
        assertFalse(ExpLoss.lost(null, null, low, died = true))
    }
}
