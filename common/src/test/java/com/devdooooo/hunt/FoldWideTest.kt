package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 흐린 글자도 찾기는 펼친 접는 폰에서만, 같은 자리에서 두 번 보일 때만 */
class FoldWideTest {
    @Test fun onlyUnfoldedPhone() {
        for ((w, h) in listOf(2176 to 1812, 2208 to 1768, 2160 to 1856)) assertTrue("${w}x$h", Layout.of(w, h).fold)
        // 일반 폰, 태블릿, 4:3 태블릿, 접은 접는 폰
        for ((w, h) in listOf(2340 to 1080, 3120 to 1440, 2800 to 1752, 2417 to 1512, 2048 to 1536, 2376 to 968)) assertFalse("${w}x$h", Layout.of(w, h).fold)
    }

    @Test fun needsTwoLooksAtSamePlace() {
        val t = TwiceSeen(); val a = 484f to 37f
        assertFalse(t.ok("A", a, 1000)); assertFalse("너무 바로", t.ok("A", a, 1050)); assertTrue(t.ok("A", a, 1200)); assertTrue(t.ok("A", a, 1210))
        assertFalse("다른 자리", t.ok("A", 484f to 63f, 1400)); assertTrue(t.ok("A", 485f to 64f, 1600))
        assertFalse(t.ok("A", null, 1700)); assertFalse("사라졌다 다시", t.ok("A", a, 1800))
        assertFalse("오래됨", t.ok("A", a, 1800 + TwiceSeen.KEEP_MS + 1))
        assertFalse("그림마다 따로", t.ok("B", a, 3400))
        assertEquals(1500L, TwiceSeen.KEEP_MS)
    }
}
