package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurseSpotTest {
    @Test
    fun curseIconFitsInsideBuffTop() {
        val area = Cuts.BUFF_TOP
        val x = 450
        val y = 55
        val width = 54
        val height = 46

        assertTrue("아이콘 왼쪽이 잘림", area.x0 <= x)
        assertTrue("아이콘 위쪽이 잘림", area.y0 <= y)
        assertTrue("아이콘 오른쪽이 잘림", x + width <= area.x1)
        assertTrue("아이콘 아래쪽이 잘림", y + height <= area.y1)
    }

    @Test
    fun buffTopStartsAtGameLeftEdge() {
        assertEquals(Layout.CGX, Cuts.BUFF_TOP.x0)
    }
}
