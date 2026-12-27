package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarkRailTest {
    @Test fun onlyBookmark() {
        assertEquals(84, BookmarkRail.TOP)
        fun detect(bottom: Int, cap: Boolean) = BookmarkRail.find { x, y ->
            when {
                cap && x in 439..452 && (y in 48..55 || y in 574..582) -> 210
                x in 446..450 && y in 60..bottom -> 190
                else -> 45
            }
        }
        assertEquals(443, detect(570, true))
        assertEquals(null, detect(640, true))
        assertEquals(null, detect(570, false))
        assertEquals(null, BookmarkRail.find { _, _ -> 0 })
    }
}
