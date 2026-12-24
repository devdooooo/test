package com.devdooooo.hunt

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.abs

/** 한 화면에서 필요한 자리만 자르기: 화면 전체를 복사한 것과 같은 점인지, 언제 자르는지 */
class CutsTest {
    private val areas = listOf(Cuts.BUFF_TOP, Cuts.BUFF_SIDE, Cuts.SLOTS, Cuts.WORLD, Cuts.MENU)
    @After fun clear() = areas.forEach { Cuts.done(it) }

    /** 점마다 값이 다른 화면. 줄 끝에 여백이 있음 */
    private fun screen(w: Int, h: Int, pad: Int, salt: Int = 0): ByteBuffer {
        val b = ByteBuffer.allocate((w + pad) * 4 * h)
        for (y in 0 until h) for (x in 0 until w) { val o = (y * (w + pad) + x) * 4; b.put(o, x.toByte()); b.put(o + 1, y.toByte()); b.put(o + 2, (x / 256 * 16 + y / 256 + salt).toByte()); b.put(o + 3, -1) }
        return b
    }

    @Test fun 자른_점이_화면의_그_자리와_같다() {
        for ((w, h) in listOf(2340 to 1080, 3120 to 1440, 2560 to 1600, 1168 to 720)) {
            val pad = 12; val s = screen(w, h, pad)
            areas.forEach { Cuts.need(it, 1000, 0) }
            Cuts.feed(s, (w + pad) * 4, 4, w, h, 500)
            for (a in areas) {
                val p = a.plan ?: continue
                assertEquals(Cuts.frames, a.frame)
                for (y in 0 until p.h step 7) for (x in 0 until p.w) for (k in 0..3)
                    assertEquals("$w×$h", s.get(((p.y + y) * (w + pad) + p.x + x) * 4 + k), a.px[(y * p.w + x) * 4 + k])
            }
        }
    }

    @Test fun 기준_자리를_다_덮고_줄였을_때_점이_안_어긋난다() {
        for ((w, h) in listOf(2340 to 1080, 3120 to 1440, 2560 to 1600, 2800 to 1752, 1168 to 720)) for (a in areas) {
            val p = Cuts.plan(a, w, h) ?: continue
            val m = Layout.of(w, h)
            val n = Math.round(w / m.s); val off = Math.round(Layout.CGX - m.gx / m.s)
            assertTrue(p.cx <= 0 || p.cx == off - a.x0)               // 왼쪽을 덮거나 화면 왼쪽 끝부터
            assertTrue(p.cx + p.cw >= a.w || p.cx + p.cw == off + n - a.x0)
            // 기준 점 하나가 가리키는 실제 자리가 화면 전체를 줄일 때와 반 점보다 덜 다름
            for (c in 0 until p.cw step 5) {
                val whole = (c + p.cx + a.x0 - off) * (w.toDouble() / n); val cut = p.x + c * (p.w.toDouble() / p.cw)
                assertTrue("$w×$h $c: $whole $cut", abs(whole - cut) < 0.5)
            }
        }
    }

    @Test fun 필요하다고_한_동안만_자르고_마지막_화면_것만_쓴다() {
        val s = screen(2340, 1080, 0)
        Cuts.need(Cuts.SLOTS, 1000, 0)
        assertTrue(Cuts.live(999)); assertFalse(Cuts.live(1000))
        Cuts.feed(s, 2340 * 4, 4, 2340, 1080, 500); assertEquals(Cuts.frames, Cuts.SLOTS.frame)
        Cuts.feed(s, 2340 * 4, 4, 2340, 1080, 1500); assertTrue(Cuts.SLOTS.frame < Cuts.frames)
        assertTrue(Cuts.MENU.frame < Cuts.frames)
    }

    /** 사냥 중 판독 간격(0.5~0.65초)에서 리스타트 창을 보기 전에 늘 새 화면이 들어올 틈이 있음 */
    @Test fun 창을_보기_전에_자리를_잘라_둔다() {
        for (gap in 500L..650L step 10) {
            val d = DeathWatch(); d.feed(1000, 80, 50, false, true)
            var t = 1000L; var asked = 0L
            while (!d.due(t, 80)) { if (asked == 0L && d.left(t, 80) <= DeathWatch.LEAD_MS) asked = t; t += gap }
            assertTrue("$gap", asked > 0 && t - asked >= 250 && t - asked <= 2 * DeathWatch.LEAD_MS)
        }
    }
}
