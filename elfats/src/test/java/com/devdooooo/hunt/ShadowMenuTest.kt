package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 일그러짐 목록 맨 아래의 그림자 신전 묶음 (폰 없이). 그림 = Doo 12/25 캡처의 아래쪽 (기준 화면 크기, 아래 금색 테두리 포함) */
class ShadowMenuTest {
    private class Img(val w: Int, val h: Int, val px: IntArray)
    private val img: Img = run {
        val f = listOf(File("src/test/resources/shadow_menu.ppm"), File("elfats/src/test/resources/shadow_menu.ppm")).first { it.exists() }.readBytes()
        val head = String(f, 0, 15, Charsets.US_ASCII).split("\n"); val (w, h) = head[1].split(" ").map { it.toInt() }
        val off = f.size - w * h * 3
        Img(w, h, IntArray(w * h) { i -> (0..2).fold(0) { a, c -> (a shl 8) or (f[off + i * 3 + c].toInt() and 0xff) } })
    }

    /** [k]배로 늘린 화면 (사이는 부드럽게) */
    private fun Img.scaled(k: Float): Img {
        val nw = (w * k).toInt(); val nh = (h * k).toInt()
        return Img(nw, nh, IntArray(nw * nh) { i ->
            val fx = ((i % nw + 0.5f) / k - 0.5f).coerceIn(0f, w - 1.001f); val fy = ((i / nw + 0.5f) / k - 0.5f).coerceIn(0f, h - 1.001f)
            val a = fx.toInt(); val b = fy.toInt(); val u = fx - a; val v = fy - b
            fun c(s: Int): Int { fun q(x: Int, y: Int) = (px[y * w + x] shr s and 0xff).toFloat()
                return ((q(a, b) * (1 - u) + q(a + 1, b) * u) * (1 - v) + (q(a, b + 1) * (1 - u) + q(a + 1, b + 1) * u) * v + 0.5f).toInt() }
            (c(16) shl 16) or (c(8) shl 8) or c(0)
        })
    }
    /** [y0]~[y1] 줄의 글자를 흰색으로 (고를 수 없는 줄) */
    private fun Img.white(y0: Int, y1: Int) = Img(w, h, IntArray(w * h) { i ->
        val c = px[i]; if (i / w in y0..y1) maxOf(c shr 16 and 0xff, c shr 8 and 0xff).let { (it shl 16) or (it shl 8) or it } else c })
    private fun Img.rows(sc: Float) = ShadowMenu.rows(ShadowMenu.lines(px, w, h, sc), sc)

    /** 일반 폰 1.0, 폰 3120×1440 1.333, 접는 폰 1.511, 태블릿 1.622 */
    @Test fun threeRowsFromBottomOnEveryScreen() {
        val base = img.rows(1f)!!
        for (sc in floatArrayOf(1f, 1.333f, 1.511f, 1.622f)) {
            val g = img.scaled(sc).rows(sc)
            assertNotNull("배율 $sc", g)
            assertEquals(listOf(false, true, true, true), g!!.map { it.on })
            for (i in 0..3) assertEquals("배율 $sc 줄 $i", base[i].y, g[i].y / sc, 2f)
        }
    }

    /** 12/25 접는 폰: 한 줄이 흰색이어도 나머지 줄의 차례가 밀리지 않고, 심연 자리에 테두리가 오지 않음 */
    @Test fun whiteRowDoesNotShiftOthers() {
        val base = img.rows(1f)!!
        for (n in 1..3) {
            val g = img.white(base[n].top - 2, base[n].bottom + 2).scaled(1.511f).rows(1.511f)!!
            for (i in 0..3) assertEquals(base[i].y, g[i].y / 1.511f, 2f)
            assertEquals((0..3).map { it != 0 && it != n }, g.map { it.on })
        }
    }

    /** 아직 덜 내려가서 심연이 안 보이면 누르지 않음 */
    @Test fun cutListIsNotRead() {
        val base = img.rows(1f)!!
        for (n in 1..3) { val h = base[n].top - 2; assertNull(Img(img.w, h, img.px.copyOf(img.w * h)).rows(1f)) }
    }

    private fun line(y: Int, yellow: Double) = ShadowMenu.Line(y - 10, y + 10, 0, 200, yellow)
    /** 줄 하나를 통째로 못 읽었으면 (간격이 빔) 다시 읽음 */
    @Test fun missingRowIsNotGuessed() {
        val all = listOf(389 to 0.0, 415 to 1.0, 441 to 1.0, 493 to 0.0, 519 to 1.0, 545 to 1.0, 571 to 1.0)
        assertNotNull(ShadowMenu.rows(all.map { line(it.first, it.second) }, 1f))
        for (n in 3..6) assertNull("$n", ShadowMenu.rows(all.filterIndexed { i, _ -> i != n }.map { line(it.first, it.second) } + line(640, 0.58), 1f))
    }

    /** 리포트의 화면 고정 아이콘은 빼고, 진짜 포탈 후보는 남김 */
    @Test fun screenIconIsNotPortal() {
        val icon = Hit(2082f, 1142f, 3076.0)
        for ((x, y, s) in listOf(Triple(2083f, 1142f, 3023.0), Triple(2082f, 1142f, 3019.0), Triple(2083f, 1143f, 2982.0))) assertTrue(sameIcon(icon, Hit(x, y, s)))
        for ((x, y, s) in listOf(Triple(1074f, 818f, 18245.0), Triple(1133f, 927f, 10134.0), Triple(2082f, 1142f, 9000.0))) assertFalse(sameIcon(icon, Hit(x, y, s)))
    }

    /** 12/25 v0.58.0 리포트의 실제 값: 글자 줄은 2층·심연만 읽혔지만 '그림자 신전' 그림은 네 줄 모두 맞음 */
    @Test fun rowsFromTextWhenLinesAreMissing() {
        val sc = 1.511f
        val seen = listOf(97 to 0.51, 287 to 0.18, 523 to 0.19, 635 to 0.06, 874 to 0.93, 915 to 0.94).map { line(it.first, it.second) }
        assertNull(ShadowMenu.rows(seen, sc))
        val hy = listOf(796f, 835f, 873f, 912f)
        assertEquals(hy, ShadowMenu.rowsByText(hy.shuffled(), listOf(912f), sc))
        assertEquals(hy, ShadowMenu.rowsByText(hy, emptyList(), sc))
        // 한 줄이 가려져도 맨 아래가 '그림자 신전:심연'이면 나머지 자리는 그대로
        for (n in 0..2) ShadowMenu.rowsByText(hy.filterIndexed { i, _ -> i != n }, listOf(912f), sc)!!.forEachIndexed { i, y -> assertEquals(hy[i], y, 4f) }
    }

    /** 내리기 전(제목만 보임)·덜 내린 목록·심연이 다른 줄에 있을 때는 고르지 않음 */
    @Test fun textRowsNeedTheWholeGroup() {
        val sc = 1.511f
        assertNull(ShadowMenu.rowsByText(emptyList(), emptyList(), sc))
        assertNull(ShadowMenu.rowsByText(listOf(991f), emptyList(), sc))
        assertNull(ShadowMenu.rowsByText(listOf(874f, 915f), listOf(915f), sc))
        assertNull(ShadowMenu.rowsByText(listOf(835f, 874f, 912f), emptyList(), sc))
        assertNull(ShadowMenu.rowsByText(listOf(796f, 835f, 873f, 912f), listOf(873f), sc))
        assertNull(ShadowMenu.rowsByText(listOf(757f, 796f, 835f, 873f, 912f), listOf(912f), sc))
    }

    @Test fun whiteTextIsNotSelectable() {
        val base = img.rows(1f)!!
        fun part(im: Img, l: ShadowMenu.Line): IntArray { val y0 = l.y.toInt() - 9; val x0 = l.left; return IntArray(120 * 18) { im.px[(y0 + it / 120) * im.w + x0 + it % 120] } }
        assertTrue(ShadowMenu.white(part(img, base[0])))
        for (n in 1..3) { assertFalse(ShadowMenu.white(part(img, base[n]))); assertTrue(ShadowMenu.white(part(img.white(base[n].top - 2, base[n].bottom + 2), base[n]))) }
        assertFalse(ShadowMenu.white(IntArray(2000) { 0xffffff }))   // 밝은 배경만 있으면 흰 글자라고 하지 않음
    }

    /** 흐린 이름표 아래: 녹화의 진짜 일그러짐은 인정, 밝은 바닥·어두운 바닥은 아님 (반으로 줄인 그림) */
    @Test fun blurredLabelNeedsPortalBody() {
        fun ppm(n: String): ByteArray = listOf(File("src/test/resources/$n.ppm"), File("elfats/src/test/resources/$n.ppm")).first { it.exists() }.readBytes().let { it.copyOfRange(it.size - 94 * 114 * 3, it.size) }
        assertTrue(portalBody(ppm("portal_body"), 94, 114))
        assertFalse(portalBody(ppm("portal_floor"), 94, 114))
        assertFalse(portalBody(ByteArray(94 * 114 * 3) { if (it % 3 == 1) 25 else 45 }, 94, 114))   // 보랏빛이라도 어두운 바닥
    }

    /** 접는 폰의 실제 좌표 변환으로 스크롤바와 심연 줄 위치 확인 */
    @Test fun endOfListPosition() {
        val m = Layout.of(2176, 1812)
        assertTrue(kotlin.math.abs(m.x(ShadowMenu.BAR_X) - 648f) <= 2f)
        assertTrue(kotlin.math.abs(m.y(ShadowMenu.BAR_Y) - 948f) <= 2f)
        assertTrue(ShadowMenu.atEnd(m.cy(912f))); assertTrue(ShadowMenu.atEnd(m.cy(915f)))
        assertFalse(ShadowMenu.atEnd(m.cy(873f))); assertFalse(ShadowMenu.atEnd(m.cy(991f)))
        assertTrue(ShadowMenu.BAR_Y < 586 - 10)   // 동그라미(화살표)는 누르지 않음
    }

    @Test fun shadowRowsStill() {
        val m = Layout.of(2176, 1812)
        // 맨 아래가 아니면 서로 다른 두 화면에서 같은 자리일 때만
        assertFalse(ShadowMenu.still(m.cy(991f), 991f, 991f, false, m.s))
        assertTrue(ShadowMenu.still(m.cy(991f), 991f, 991f, true, m.s))
        assertFalse(ShadowMenu.still(m.cy(991f), 991f, 980f, true, m.s))
        assertFalse(ShadowMenu.still(m.cy(991f), 991f, Float.NaN, true, m.s))
        // 맨 아래는 이전 위치나 화면 갱신 여부와 무관하게 바로 인정
        assertTrue(ShadowMenu.still(m.cy(912f), 912f, Float.NaN, false, m.s))
        assertTrue(ShadowMenu.still(m.cy(912f), 912f, 991f, true, m.s))
    }

    @Test fun bigPurpleOnly() {
        val sc = 1.511f
        for (a in listOf(10030.0, 10850.0, 11068.0, 14566.0, 18870.0)) assertTrue(portalBlobBig(a, sc))
        for (a in listOf(973.0, 1288.0, 3076.0)) assertFalse(portalBlobBig(a, sc))
        assertTrue(portalBlobSame(Hit(1078f, 872f, 1.0), Hit(1090f, 860f, 1.0), sc))
        assertFalse(portalBlobSame(Hit(1078f, 872f, 1.0), Hit(1013f, 951f, 1.0), sc))
    }
}
