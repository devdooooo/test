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
    /** 태블릿(2800×1752) 화면 12/23 — 조이스틱 원이 레벨 앞 글자를 지남 */
    @Test fun expFromTablet() = each("exp_tab", 42, ::exp)
    /** Doo가 알려 준 값(Lv.39 20.9060 · 20.9767 · 21.0483) — 녹화의 글자를 옮겨 붙여 만든 화면 */
    @Test fun expGivenAnswers() = each("exp_made", 42, ::exp)
    @Test fun buyTotal() = each("total", 40) { font.total(it).toString() }
    @Test fun unitPrice() = each("price", 40) { font.price(it).toString() }
    @Test fun warehouseStock() = each("stock", 40) { font.stock(it).toString() }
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

    // ---------- 퀵슬롯 개수 ----------
    private val slot = SlotFont(PixelFont.pgm(file("main/assets/slotfont.pgm").readBytes()), SlotNet(file("main/assets/slotnet.bin").readBytes()))
    private fun parts(name: String, h: Int): List<PixelFont.Gray> =
        PixelFont.pgm(file("test/resources/$name.pgm").readBytes()).let { g -> (0 until g.h / h).map { i -> PixelFont.Gray(g.w, h, g.v.copyOfRange(i * h * g.w, (i + 1) * h * g.w)) } }
    private val slotWant = file("test/resources/slot.txt").readLines().filter { it.isNotBlank() }.map { it.split(" ") }

    /** 녹화·캡처에서 자른 F5~F12 칸 (1~4자리) */
    @Test fun slotFromRecordings() = assertEquals(slotWant.map { it[1] }, parts("slot", SlotFont.H).mapIndexed { i, g -> slot.read(g, slotWant[i][0].toInt()) })

    /** 같은 칸을 절반 아래 화질로 줄인 것: 못 읽은 자리는 있어도 틀린 숫자는 없어야 함 */
    @Test fun blurredSlotIsNeverWrong() = parts("slot_blur", SlotFont.H).forEachIndexed { i, g ->
        val want = slotWant[i][1]; val got = SlotNum(slot.read(g, slotWant[i][0].toInt()))
        assertTrue("$want → $got", want.toInt() in got.lo..got.hi)
        val t = got.text.trimStart('?')
        if (t.length == want.length) assertTrue("$want → $got", t.indices.all { t[it] == '*' || t[it] == want[it] })
    }

    /** MP바 (기준 화면 x 1185~, y 872~883): 선명한 것, 1.5px 밀리고 흐린 것 번갈아. 12/24: 뒤엣것은 전에 모두 100%로 읽혔음 */
    @Test fun mpBar() {
        val raw = file("test/resources/mp_bar.ppm").readBytes(); val h = 12; val off = raw.size - 330 * h * 18 * 3
        val got = (0 until 18).map { n ->
            fun px(x: Int, y: Int, c: Int) = raw[off + ((n * h + (y - 872).coerceIn(0, h - 1)) * 330 + x - 1185) * 3 + c].toInt() and 0xff
            Screen.mpPct(1200f, 1500f, 880f, 880f, 1f) { x, y ->
                val a = (0..2).map { c -> (-1..1).sumOf { dy -> (-1..1).sumOf { dx -> px(x + dx, y + dy, c) } } / 9 }
                (a[0] shl 16) or (a[1] shl 8) or a[2]
            }
        }
        listOf(100, 80, 61, 46, 36, 26, 15, 11, 5).forEachIndexed { i, w ->
            for (g in got.subList(i * 2, i * 2 + 2)) assertTrue("$w → $g · $got", g in w - 3..w + 3)
        }
    }

    /** MP바에 밝은 물결무늬가 흐를 때 (태블릿 2800×1752 화면의 x 1430~1949, y 1412~1431, MP:255/296 = 86%). 12/24: 전에는 물결에서 끊겨 66%로 읽음 */
    @Test fun mpBarWave() {
        val raw = file("test/resources/mp_wave.ppm").readBytes(); val w = 520; val h = 20; val off = raw.size - w * h * 3
        val l = Layout.of(2800, 1752)
        /** [cut] 오른쪽은 빈 칸으로 바꿈 */
        fun read(cut: Int) = Screen.mpPct(l.x(1200f), l.x(1500f), l.y(880f), l.y(880f), l.s) { x, y ->
            val a = (0..2).map { c -> (-1..1).sumOf { dy -> (-1..1).sumOf { dx ->
                if (x + dx > cut) intArrayOf(150, 140, 143)[c] else raw[off + ((y + dy - 1412).coerceIn(0, h - 1) * w + x + dx - 1430) * 3 + c].toInt() and 0xff
            } } / 9 }
            (a[0] shl 16) or (a[1] shl 8) or a[2]
        }
        assertTrue("86 → ${read(1949)}", read(1949) in 83..89)
        assertTrue("20 → ${read(1546)}", read(1546) in 15..23)
        assertEquals(0, read(1431))
    }

    /** 36칸 × 흐림 4단계. 모델을 만들 때 나온 결과와 같아야 함 (줄 = F번호 정답 결과 예전결과 흐림) */
    @Test fun blurredSlotWithNet() {
        val want = file("test/resources/slotnet.txt").readLines().filter { it.isNotBlank() }.map { it.split(" ") }
        val got = parts("slotnet", SlotFont.H).mapIndexed { i, g -> slot.read(g, want[i][0].toInt()).ifEmpty { "-" } }
        val diff = want.indices.filter { got[it] != want[it][2] }
        // 글꼴 비교와 어긋나 모름으로 둔 것만 다를 수 있음 (아주 흐린 그림 3개)
        assertTrue(diff.map { "${want[it]} → ${got[it]}" }.toString(), diff.size <= 3 && diff.all { got[it] == "-" })
    }
    @Test fun netAndFontMustAgree() {
        assertEquals("541", SlotFont.pick("541", "5*1")); assertEquals("", SlotFont.pick("511", "3*4"))
        assertEquals("5*1", SlotFont.pick("**1", "5*1")); assertEquals("541", SlotFont.pick("541", "?")); assertEquals("", SlotFont.pick("*48", "*8"))
        assertEquals("?5*1", SlotFont.joinNet(charArrayOf('1', '?', '5', '?', ' '))); assertEquals("", SlotFont.joinNet(CharArray(5) { ' ' }))
    }
    /** 일부만 읽은 화살 수는 맞는 수가 하나일 때만 채움 */
    @Test fun arrowDigitIsFilledOnlyWhenOne() {
        assertEquals(541, SlotNum("5*1").only(535, 543)); assertNull(SlotNum("5*1").only(500, 543))
        assertNull(SlotNum("***").only(543, 543)); assertNull(SlotNum("?41").only(500, 541))
        assertEquals(5403, ArrowTrack(5410, 0).feed(SlotNum("540*"), 500, 0) ?: 5403)
        assertEquals(9041, ArrowTrack(9100, 0).feed(SlotNum("90*1"), 9050, 0) ?: 9041)
        assertEquals(6950, ArrowTrack(7000, 0).feed(SlotNum("6*50"), 500, 0))
    }

    /** 다 쓴 칸(F번호만 보임)만 0개. 물건이 있거나 다른 화면이면 아님 */
    @Test fun emptySlot() {
        val want = file("test/resources/slot_box.txt").readLines().filter { it.isNotBlank() }
        assertEquals(want, parts("slot_box", SlotFont.FH).map { if (SlotFont.isEmpty(it)) "빈칸" else "물건" })
        assertTrue(!SlotFont.isEmpty(PixelFont.Gray(SlotFont.FW, SlotFont.FH, FloatArray(SlotFont.FW * SlotFont.FH))))
    }

    /** Doo: "**55 → 1055 이상, 1* → 10 이상" */
    @Test fun unreadDigitsUseMinimum() {
        fun r(t: String) = SlotNum(t).let { Triple(it.lo, it.hi, it.exact) }
        assertEquals(Triple(1055, 9955, null), r("**55"))
        assertEquals(Triple(10, 19, null), r("1*"))
        assertEquals(Triple(234, 234, 234), r("234"))
        assertEquals(Triple(34, 934, null), r("?34"))
        assertEquals(Triple(0, 9, null), r("*"))
        assertTrue(!SlotNum.NONE.known); assertNull(SlotNum.NONE.exact); assertEquals(0, SlotNum.ZERO.exact)
    }

    @Test fun slotIsReadAgainWhenUnsure() = runBlocking {
        suspend fun run(vararg v: String?): Pair<SlotNum.Range, Int> { var i = 0
            return settleSlot(4, 500, { ms -> assertEquals(500L, ms) }) { v[i++ % v.size]?.let { SlotNum(it) } ?: SlotNum.ZERO } to i }
        run("87", "87").let { assertEquals(87, it.first.exact); assertEquals(2, it.second) }
        run(null, null).let { assertTrue(it.first.empty) }
        run("", "87", "87").let { assertEquals(87, it.first.exact) }                 // 아직 안 그려진 칸
        run("*34", "2*4", "*34", "*3*").let { assertEquals(234, it.first.exact) }     // 서로 못 읽은 자리를 채움
        run("234", "**4", "294", "**4").let { assertEquals(204 to 294, it.first.lo to it.first.hi) }   // 서로 다르면 모름
        run("", "").let { assertTrue(!it.first.known) }
        run(null, "87", null, "8*").let { assertNull(it.first.exact); assertEquals(0 to 89, it.first.lo to it.first.hi) }
    }

    @Test fun buyOnlyWhenSure() {
        fun buy(t: String?, min: Int, keep: Int) = buyCount(SlotNum.merge(listOf(t?.let { SlotNum(it) } ?: SlotNum.ZERO)), min, keep)
        assertEquals(100, buy(null, 19, 100))       // 진짜 0개
        assertEquals(87, buy("13", 19, 100))
        assertEquals(81, buy("1*", 19, 100))        // 10~19 → 많아야 19개 있으니 81개
        assertEquals(0, buy("**55", 1000, 5000))
        assertEquals(null, buy("*4", 19, 100))      // 14 일 수도 94 일 수도 → 안 삼
        assertEquals(null, buy("", 19, 100))        // 못 읽음 ≠ 0개
        assertEquals(0, buy("20", 19, 100))
    }

    /** 12/22 22:34: 9122발을 100발로 읽어 바로 귀환했음 */
    @Test fun arrowDropIsChecked() {
        val t = ArrowTrack(9122, 0)
        assertNull(t.feed(SlotNum("100"), 500, 30_000)); assertTrue(t.doubt)
        assertEquals(9080, t.feed(SlotNum("9080"), 500, 33_000)); assertTrue(!t.doubt)
        assertNull(t.feed(SlotNum("9**0"), 500, 60_000)); assertTrue(!t.doubt)      // 맞는 범위 → 그대로
        assertNull(t.feed(SlotNum(""), 500, 63_000)); assertTrue(t.doubt)
        // 정말 줄었으면 세 번째에 받아들임
        assertNull(t.feed(SlotNum("300"), 500, 66_000)); assertNull(t.feed(SlotNum("290"), 500, 69_000)); assertEquals(280, t.feed(SlotNum("280"), 500, 72_000))
        // 천천히 줄어 기준에 닿으면 바로
        ArrowTrack(520, 0).let { assertEquals(490, it.feed(SlotNum("490"), 500, 3_000)); assertEquals(489, it.feed(SlotNum("4*9"), 500, 6_000)?.coerceAtMost(489)) }
        // 처음 개수를 모르면 두 번
        ArrowTrack(null, 0).let { assertNull(it.feed(SlotNum("300"), 500, 0)); assertEquals(300, it.feed(SlotNum("300"), 500, 3_000)) }
    }

    /** 12/22 22:35: 처음 개수를 10으로 잘못 읽어, 149 → 142 로 줄어드는데도 계속 다시 눌렀음 */
    @Test fun teleportIsNotPressedAgain() {
        assertEquals(Tele.OK, teleResult(149, 148, 0.9f))
        assertEquals(Tele.OK, teleResult(149, 149, 0.1f))        // 화면이 바뀜
        assertEquals(Tele.RETRY, teleResult(149, 149, 0.9f))
        assertEquals(Tele.UNKNOWN, teleResult(10, 148, 0.9f))
        assertEquals(Tele.UNKNOWN, teleResult(null, 148, 0.9f))
        assertEquals(1f, sameness(floatArrayOf(1f, 50f, 9f), floatArrayOf(11f, 60f, 19f)), 1e-4f)
        assertTrue(sameness(floatArrayOf(1f, 50f, 9f), floatArrayOf(60f, 5f, 40f)) < 0f)
    }

    /** 신고 기록에 사용자가 쓴 다른 앱 이름이 남지 않음 */
    @Test fun otherAppNamesAreHidden() = assertEquals("앞 화면: → 다른 앱\n퍼플을 벗어남 → 바 숨김",
        DLog.hideAppNames("앞 화면: [com.example.bank, null] → 다른 앱\n퍼플을 벗어남 (com.example.bank) → 바 숨김"))

    @Test fun qtyComesFromTotal() {
        fun q(total: Int?, price: Int?, cell: Int?) = qtyFromTotal(total, price, cell).let { it.n to it.byTotal }
        assertEquals(16 to true, q(640, 40, 15))        // 칸은 15로 잘못 읽혔지만 실제로는 16개
        assertEquals(0 to true, q(0, 40, 0))
        assertEquals(null to false, q(650, 40, 16))     // Total 이 한 개 값으로 안 나눠짐 → 모름
        assertEquals(null to false, q(2640, 132, 0))    // 이 줄 칸은 0 → 다른 줄에 들어감
        assertEquals(16 to false, q(null, 40, 16))      // Total 을 못 읽으면 칸 숫자
        assertEquals(null to false, q(640, null, null))
    }

    /** 개수가 맞을 때만 삼. 개인 상점은 파는 사람이 가진 만큼 */
    @Test fun wrongQtyIsNotBought() {
        assertTrue(qtyAccepted(81, 81, null, false))
        assertTrue(!qtyAccepted(81, 80, null, false)); assertTrue(!qtyAccepted(81, 80, 80, false)); assertTrue(!qtyAccepted(81, null, null, true))
        assertTrue(!qtyAccepted(100, 50, null, true)); assertTrue(qtyAccepted(100, 50, 50, true))       // 50개밖에 없는 상점
        assertTrue(!qtyAccepted(100, 999, 999, true)); assertTrue(!qtyAccepted(100, 0, 0, true)); assertTrue(!qtyAccepted(100, 10, 50, true))
    }
}
