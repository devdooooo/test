package com.devdooooo.hunt

import org.junit.Assert.assertTrue
import org.junit.Test

/** 태블릿 실제 인벤토리(12/23): inv_0 → 화살표 → inv_1 → 화살표 → inv_2(맨 위) → 화살표 → inv_3(그대로) */
class InvGridTest {
    private fun grid(n: Int): IntArray {
        val b = checkNotNull(javaClass.getResourceAsStream("/inv_$n.rgb")).readBytes()
        return IntArray(b.size / 3) { i -> (b[i * 3].toInt() and 255 shl 16) or (b[i * 3 + 1].toInt() and 255 shl 8) or (b[i * 3 + 2].toInt() and 255) }
    }
    @Test fun oneRowMovesButTopStays() {
        val g = List(4) { grid(it) }
        assertTrue(gridDiff(g[0], g[1]) > GRID_MOVED * 1.5f); assertTrue(gridDiff(g[1], g[2]) > GRID_MOVED * 1.5f)
        assertTrue(gridDiff(g[2], g[3]) < GRID_MOVED / 2)
    }
}
