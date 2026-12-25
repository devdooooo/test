package com.devdooooo.hunt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HpGreyTest {
    private fun read(avg: (Int, Int) -> Int): Int? =
        Screen.greyHpPct(765f, 1077f, 878f, 878f, 1f, avg)

    private fun band(img: ByteArray, index: Int): Int? = read { x, y ->
        var r = 0
        var g = 0
        var b = 0
        for (dy in -1..1) for (dx in -1..1) {
            val xx = x - 760 + dx
            val yy = y - 864 + dy + index * 28
            val o = (yy * 324 + xx) * 3
            r += img[o].toInt() and 0xff
            g += img[o + 1].toInt() and 0xff
            b += img[o + 2].toInt() and 0xff
        }
        ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
    }

    @Test fun capturedBars() {
        val file = listOf(
            File("../common/src/test/resources/hp_grey.ppm"),
            File("common/src/test/resources/hp_grey.ppm")
        ).first { it.isFile }
        val raw = file.readBytes()
        assertEquals("P6", String(raw, 0, 2, Charsets.US_ASCII))
        val img = raw.copyOfRange(raw.size - 324 * 28 * 4 * 3, raw.size)
        val grey = band(img, 0)
        assertTrue("회색 HP 판독값 $grey", grey != null && grey in 46..52)
        assertNull(band(img, 1))
        assertNull(band(img, 2))
        assertEquals(0, band(img, 3))

        // 빈 바가 어두워져도 살아 있는 것으로 읽지 않아야 함
        for (percent in 30..90) {
            val dark = ByteArray(img.size) { i ->
                ((img[i].toInt() and 0xff) * percent / 100).toByte()
            }
            val hp = band(dark, 3)
            assertTrue("빈 바 밝기 ${percent}%에서 HP $hp", hp == null || hp == 0)
        }
    }

    private fun tabletBand(img: ByteArray, index: Int): Int? {
        val s = 1752f / 1080f
        val x0 = 232f + (765 - 450) * s
        val x1 = 232f + (1077 - 450) * s
        val y0 = 878f * s
        return Screen.greyHpPct(x0, x1, y0, y0, s) { x, y ->
            var r = 0
            var g = 0
            var b = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = (x - 734 + dx).coerceIn(0, 525)
                val yy = (y - 1401 + dy).coerceIn(0, 45) + index * 46
                val o = (yy * 526 + xx) * 3
                r += img[o].toInt() and 0xff
                g += img[o + 1].toInt() and 0xff
                b += img[o + 2].toInt() and 0xff
            }
            ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
        }
    }

    @Test fun capturedTabletBars() {
        val file = listOf(
            File("../common/src/test/resources/hp_grey_tab.ppm"),
            File("common/src/test/resources/hp_grey_tab.ppm")
        ).first { it.isFile }
        val raw = file.readBytes()
        assertEquals("P6", String(raw, 0, 2, Charsets.US_ASCII))
        val img = raw.copyOfRange(raw.size - 526 * 46 * 3 * 3, raw.size)
        for (index in 0..1) {
            val hp = tabletBand(img, index)
            assertTrue("태블릿 회색 HP ${index}번 판독값 $hp", hp != null && hp in 45..53)
        }
        assertNull(tabletBand(img, 2))
    }

    /** 다른 기기 접속 창이 떠서 어두워진 화면의 빨간 바를 회색 바로 읽지 않아야 함 */
    @Test fun dimmedTabletBar() {
        val file = listOf(
            File("../common/src/test/resources/hp_dim_tab.ppm"),
            File("common/src/test/resources/hp_dim_tab.ppm")
        ).first { it.isFile }
        val raw = file.readBytes()
        assertEquals("P6", String(raw, 0, 2, Charsets.US_ASCII))
        val hp = tabletBand(raw.copyOfRange(raw.size - 526 * 46 * 3, raw.size), 0)
        assertTrue("어두운 화면 HP $hp", hp == null || hp <= 3)
    }

    @Test fun rejectOtherScreens() {
        assertNull(read { _, _ -> 0 })
        assertNull(read { _, _ -> 0x404040 })
        assertNull(read { _, _ -> 0xC8C0C2 })
        assertNull(read { _, _ -> 0xFFFFFF })
        assertNull(read { x, y ->
            val a = 22 + ((x / 7 * 13 + y / 4 * 17) % 48)
            (a shl 16) or ((a + 3) shl 8) or (a - 4)
        })
    }

    private fun bar(y: Int, filled: Boolean): Int {
        val a = if (filled) {
            when (y) {
                875 -> 56
                878 -> 68
                881 -> 42
                else -> 25
            }
        } else {
            when (y) {
                875 -> 195
                878 -> 139
                881 -> 76
                else -> 45
            }
        }
        return if (filled) {
            ((a + 4) shl 16) or ((a + 1) shl 8) or (a - 6)
        } else {
            a * 0x010101
        }
    }

    @Test fun filledColourLimit() {
        assertNull(read { _, y ->
            if (y == 878) 0x484544 else bar(y, true)
        })
        assertEquals(100, read { _, y ->
            if (y == 878) 0x484542 else bar(y, true)
        })
        assertEquals(100, read { x, y ->
            if (y != 878) bar(y, true)
            else if (x < 921) 0x484544 else 0x484540
        })
        assertNull(read { x, y ->
            if (y != 878) bar(y, true)
            else if (x < 921) 0x484544 else 0x484541
        })
    }

    @Test fun shapeAndUnknownLimit() {
        assertEquals(50, read { x, y -> bar(y, x >= 921) })
        assertEquals(100, read { _, y -> bar(y, true) })
        assertEquals(0, read { _, y -> bar(y, false) })
        assertNull(read { x, y -> bar(y, x < 921) })
        assertNull(read { x, y -> bar(y, x in 850..970) })
        assertNull(read { x, y ->
            if (x in 850..900) 0 else bar(y, x >= 921)
        })
        val fewUnknown = read { x, y ->
            if (x in 913..929) 0 else bar(y, x >= 921)
        }
        assertTrue(fewUnknown != null && fewUnknown in 46..52)
    }

    @Test fun trailShowsChangesAndGaps() {
        val trail = HpTrail()
        assertEquals("기록 없음", trail.text(10000L))
        trail.add(4900L, 100, false)
        trail.add(5100L, 93, false)
        trail.add(5200L, 93, false)
        trail.add(5300L, 49, true)
        trail.add(5500L, 49, true)
        trail.add(5600L, 49, false)
        trail.add(10000L, 0, false)
        trail.add(10100L, 88, false)

        val text = trail.text(10000L)
        assertEquals(
            "-4.9초 93% → -4.7초 49%(회색) → -4.4초 49% → 0.0초 0%" +
                " · 판독 6회 · 가장 긴 간격 4400ms",
            text
        )
        assertFalse(text.contains("\n"))
        assertFalse(text.contains("100%"))
        assertFalse(text.contains("88%"))
    }

    @Test fun trailKeepsLastFortyChanges() {
        val trail = HpTrail()
        repeat(50) { trail.add(it * 100L, it, false) }
        val text = trail.text(4900L)
        assertTrue(text.startsWith("앞부분 생략"))
        assertTrue(text.contains("-3.9초 10%"))
        assertTrue(text.contains("0.0초 49%"))
        assertTrue(text.contains("판독 50회"))
        assertTrue(text.contains("가장 긴 간격 100ms"))
        assertEquals(40, text.count { it == '%' })
        assertEquals("기록 없음", trail.text(10000L))
    }
}
