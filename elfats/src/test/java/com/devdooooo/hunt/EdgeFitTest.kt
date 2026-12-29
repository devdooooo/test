package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EdgeFitTest {
    private fun slotBox(w: Int, h: Int): IntArray {
        val lm = Layout.of(w, h)
        return intArrayOf(
            Math.round(lm.x(1580f)),
            Math.round(lm.y(868f)),
            Math.round(312 * lm.s),
            Math.round(152 * lm.s)
        )
    }

    @Test
    fun foldedPhonePadsThreePixelsOnRight() {
        val at = slotBox(2176, 1812)
        val fit = requireNotNull(edgeFit(at, 2176, 1812))
        assertEquals(1708, fit.x)
        assertEquals(468, fit.w)
        assertEquals(3, fit.right)
        assertEquals(0, fit.left)
        assertEquals(0, fit.top)
        assertEquals(0, fit.bottom)
        assertEquals(at[1], fit.y)
        assertEquals(471, fit.w + fit.left + fit.right)
        assertEquals(at[3], fit.h + fit.top + fit.bottom)
        assertEquals(2176, fit.x + fit.w)
    }

    @Test
    fun otherScreensNeedNoPadding() {
        for ((w, h) in listOf(
            2340 to 1080,
            3120 to 1440,
            2560 to 1600
        )) {
            val at = slotBox(w, h)
            assertEquals(
                EdgeFit(at[0], at[1], at[2], at[3], 0, 0, 0, 0),
                edgeFit(at, w, h)
            )
        }
    }

    @Test
    fun exactlyTwoPercentIsAllowed() {
        assertEquals(
            EdgeFit(0, 0, 98, 196, 2, 4, 0, 0),
            edgeFit(intArrayOf(-2, -4, 100, 200), 300, 300)
        )
        assertEquals(
            EdgeFit(202, 104, 98, 196, 0, 0, 2, 4),
            edgeFit(intArrayOf(202, 104, 100, 200), 300, 300)
        )
    }

    @Test
    fun moreThanTwoPercentIsRejected() {
        assertNull(edgeFit(intArrayOf(-3, 0, 100, 100), 300, 300))
        assertNull(edgeFit(intArrayOf(0, -3, 100, 100), 300, 300))
        assertNull(edgeFit(intArrayOf(203, 0, 100, 100), 300, 300))
        assertNull(edgeFit(intArrayOf(0, 203, 100, 100), 300, 300))
        assertNull(edgeFit(intArrayOf(1708, 868, 471, 230), 2100, 1812))
    }

    @Test
    fun bothEdgesShareTheLimit() {
        assertEquals(
            EdgeFit(0, 0, 98, 98, 1, 1, 1, 1),
            edgeFit(intArrayOf(-1, -1, 100, 100), 98, 98)
        )
        assertNull(edgeFit(intArrayOf(-1, 0, 100, 100), 97, 100))
        assertNull(edgeFit(intArrayOf(0, -1, 100, 100), 100, 97))
    }

    @Test
    fun invalidSizesAreRejected() {
        assertNull(edgeFit(intArrayOf(0, 0, 0, 100), 300, 300))
        assertNull(edgeFit(intArrayOf(0, 0, 100, -1), 300, 300))
        assertNull(edgeFit(intArrayOf(0, 0, 100, 100), 0, 300))
    }
}
