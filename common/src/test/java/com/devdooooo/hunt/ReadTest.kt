package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 숫자 판독과 리포트 계산 (폰 없이). 그림은 common/src/test/resources — 퍼플 녹화에서 자른 것 */
class ReadTest {
    private fun file(p: String) = listOf(File("../common/src/$p"), File("common/src/$p")).first { it.exists() }
    private val font = PixelFont.load(file("main/assets/pixelfont.pgm").readBytes())

    /** 세로로 이어 붙인 그림을 [h] 줄씩 잘라 정답과 비교 */
    private fun each(name: String, h: Int, read: (PixelFont.Gray) -> String) {
        val g = PixelFont.pgm(file("test/resources/$name.pgm").readBytes())
        val want = file("test/resources/$name.txt").readLines().filter { it.isNotBlank() }
        assertEquals(want.size, g.h / h)
        val got = want.indices.map { i -> read(PixelFont.Gray(g.w, h, g.v.copyOfRange(i * h * g.w, (i + 1) * h * g.w))) }
        assertEquals(want, got)
    }
    private fun exp(g: PixelFont.Gray) = font.exp(g)?.let { "${it.level} ${"%.4f".format(it.pct)}" } ?: "못 읽음"

    /** 녹화 30개(폰·태블릿, 조이스틱 원이 레벨을 지나는 것 포함)의 서로 다른 경험치 */
    @Test fun expFromRecordings() = each("exp_real", 42, ::exp)
    /** Doo가 알려 준 값(Lv.39 20.9060 · 20.9767 · 21.0483) — 녹화의 글자를 옮겨 붙여 만든 화면 */
    @Test fun expGivenAnswers() = each("exp_made", 42, ::exp)
    @Test fun buyTotal() = each("total", 40) { font.total(it).toString() }
    @Test fun unitPrice() = each("price", 40) { font.price(it).toString() }
    @Test fun emptyScreenIsNotRead() {
        assertNull(font.exp(PixelFont.Gray(250, 42, FloatArray(250 * 42) { 30f })))
        assertNull(font.total(PixelFont.Gray(170, 40, FloatArray(170 * 40) { 30f })))
    }

    /** 경험치가 늘었을 때 기록 한 줄 ("Conversion = '→'" 오류가 나던 경우) */
    @Test fun reportLineWhenExpGrows() {
        val a = Report.Exp(39, 20.9060); val b = Report.Exp(39, 20.9767)
        val g = Report.gain(a, b)!!
        assertEquals(0.0707, g, 1e-9)
        assertEquals("리포트: 경험치 Lv.39 20.9060% → Lv.39 20.9767% (+0.0707%) 턴 754초 사냥 432초", Report.logLine(a, b, g, "턴", 754_321, 432_100))
        assertEquals(0.0716, Report.gain(b, Report.Exp(39, 21.0483))!!, 1e-9)
    }
    @Test fun gainCases() {
        fun g(l0: Int?, p0: Double, l1: Int?, p1: Double) = Report.gain(Report.Exp(l0, p0), Report.Exp(l1, p1))
        assertEquals(20.0, g(45, 90.9555, 46, 10.9555)!!, 1e-9)      // 레벨업
        assertEquals(120.0, g(45, 90.0, 47, 10.0)!!, 1e-9)            // 두 레벨
        assertEquals(20.0, g(null, 90.0, null, 10.0)!!, 1e-9)
        assertNull(g(39, 21.0, 39, 20.9))                             // 줄어 보임
        assertEquals(0.0707, g(39, 20.9060, 13, 20.9767)!!, 1e-9)     // 레벨 오독은 무시
        assertEquals(0.0707, g(30, 20.9060, 39, 20.9767)!!, 1e-9)
    }
    @Test fun voteNeedsTwoSame() {
        val a = Report.Exp(39, 20.9060); val b = Report.Exp(39, 20.4060)
        assertNull(Report.vote(listOf(a, b)))
        assertEquals(a, Report.vote(listOf(a, b, a)))
        assertEquals(Report.Exp(null, 20.9060), Report.vote(listOf(a, Report.Exp(30, 20.9060))))
    }

    /** 퀵슬롯: 여관 이동 직후 '숫자 없음' 한 번은 0장으로 보지 않음 */
    @Test fun slotCountNeedsTwoSame() = runBlocking {
        suspend fun run(vararg v: Int?): Settled<Int> { var i = 0; return readTwiceSame(8, 500, { ms -> assertEquals(500L, ms) }) { v[i++ % v.size] } }
        run(null, 87, 87).let { assertTrue(it.sure); assertEquals(87, it.value) }
        run(null, null).let { assertTrue(it.sure); assertNull(it.value) }
        run(8, 87, null, 87, 87).let { assertTrue(it.sure); assertEquals(87, it.value) }
        run(1, 2).let { assertTrue(!it.sure) }
    }

    @Test fun qtyComesFromTotal() {
        fun q(total: Int?, price: Int?, cell: Int?) = qtyFromTotal(total, price, cell).let { it.n to it.byTotal }
        assertEquals(16 to true, q(640, 40, 15))        // 칸은 15로 잘못 읽혔지만 실제로는 16개
        assertEquals(0 to true, q(0, 40, 0))
        assertEquals(null to false, q(650, 40, 16))     // Total 이 한 개 값으로 안 나눠짐 → 모름
        assertEquals(null to false, q(2640, 132, 0))    // 이 줄 칸은 0 → 다른 줄에 들어감
        assertEquals(16 to false, q(null, 40, 16))      // Total 을 못 읽으면 칸 숫자
        assertEquals(null to false, q(640, null, null))
    }

    /** 가짜 구매 창: [typed] = 입력할 때마다 칸에 들어가는 수, [lose] = 빠지는 ▲▼ 터치 수 */
    private class FakeShop(private val typed: List<Int?>, private var lose: Int = 0) {
        var n = 0; var types = 0
        fun settle(want: Int) = runBlocking {
            settleQty(want, 3, type = { typed.getOrNull(types++).let { v -> if (v != null) n += v; QtyRead(if (v == null) null else n, true) } },
                step = { d -> val k = Math.abs(d) - lose.coerceAtMost(Math.abs(d)); lose = 0; n = (n + if (d > 0) k else -k).coerceAtLeast(0) },
                read = { QtyRead(n, true) })?.n
        }
    }
    @Test fun wrongQtyIsFixedInPlace() {
        FakeShop(listOf(16)).let { assertEquals(16, it.settle(16)); assertEquals(1, it.types) }
        FakeShop(listOf(0)).let { assertEquals(16, it.settle(16)); assertEquals(1, it.types) }              // 안 들어감 → ▲ 16번
        FakeShop(listOf(2), lose = 1).let { assertEquals(20, it.settle(20)); assertEquals(1, it.types) }     // ▲ 하나가 빠져도 다시 맞춤 (19 → 20)
        FakeShop(listOf(18)).let { assertEquals(16, it.settle(16)) }                                         // ▼
        FakeShop(listOf(10, 100)).let { assertEquals(100, it.settle(100)); assertEquals(2, it.types) }       // 멀면 0으로 내리고 다시 입력
    }
    @Test fun unsureQtyIsNotBought() {
        assertNull(FakeShop(listOf(999)).settle(100))        // ▼로 못 내리는 큰 수
        assertNull(FakeShop(listOf(null)).settle(16))        // 못 읽음
        assertNull(FakeShop(listOf(1, 1, 1)).settle(100))    // 세 번 다 틀림
    }
}
