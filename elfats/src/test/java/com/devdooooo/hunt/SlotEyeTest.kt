package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** 녹화·캡처에서 자른 퀵슬롯(F5~F12)으로: 맞는 칸을 틀렸다고 하지 않고, 틀린 칸을 맞다고 하지 않음 */
class SlotEyeTest {
    private fun file(p: String) = listOf(File("src/$p"), File("elfats/src/$p")).first { it.exists() }
    private val eye = file("main/assets/icons").let { d ->
        SlotEye(d.resolve("icons.ppm").readBytes(), d.resolve("icons.txt").readLines().filter { it.isNotBlank() }, d.resolve("scroll.pgm").readBytes())
    }
    private val want = file("test/resources/icons.txt").readLines().filter { it.isNotBlank() }.map { it.split(" ") }
    private val all = SlotEye.ppm(GZIPInputStream(file("test/resources/icons.ppm.gz").inputStream()).use { it.readBytes() })
    private fun frame(i: Int) = (SlotEye.W * SlotEye.H * 3).let { n -> all.px.copyOfRange(i * n, (i + 1) * n) }
    private val boards: List<List<Seen>> = run {
        assertEquals(want.size, all.h / SlotEye.H)
        want.indices.map { i -> eye.read(SlotEye.Rgb(SlotEye.W, SlotEye.H, frame(i)), 1) }
    }
    private fun each(f: (String, String, Seen) -> Unit) = want.forEachIndexed { i, r -> (0..7).forEach { k -> f("${r[0]} F${k + 5} ${r[k + 1]} → ${boards[i][k]}", r[k + 1], boards[i][k]) } }

    /** 이름을 말했으면 그 이름이 맞고, 빈 칸은 빈 칸일 때만 */
    @Test fun neverMisnamed() = each { at, w, s ->
        if (s.icon != null) assertEquals(at, w, s.icon!!.name)
        assertEquals(at, w == "-", s.empty)
    }

    @Test fun neverWronglyRed() = each { at, w, s ->
        val sure = if (s.empty) Seen(null, s.scores, 1, 5000) else s
        for (i in KeyItem.values()) {
            val q = Want.of(i); val fit = q.check(sure)
            if (q.fits.any { it.name == w }) assertTrue("$i $at $fit", fit != Fit.WRONG)
            else assertTrue("$i $at $fit", fit != Fit.OK)
            if (w == "-") assertEquals("$i $at", if (q.runsOut) Fit.UNSURE else Fit.WRONG, fit)
        }
    }

    /** 무늬가 같은 축순과 순간이동 주문서를 나눔 */
    @Test fun scrolls() = each { at, w, s -> 
        if (w == "TELE") assertEquals(at, 0f, s.scores[Icon.TP])
        if (w == "TP") assertEquals(at, 0f, s.scores[Icon.TELE])
    }

    /** 모양이 같고 물 색만 다른 물약: 빨간 물약 칸을 초록·파랑이 섞인 색으로 바꾸면 체력 회복제가 아님 */
    @Test fun potionColour() {
        val i = want.indexOfFirst { "RED" in it }; val k = want[i].indexOf("RED") - 1
        assertEquals(Icon.RED, boards[i][k].icon)
        val c = frame(i).copyOf()
        for (p in 0 until c.size / 3) { val r = c[p * 3]; val g = c[p * 3 + 1]; val b = c[p * 3 + 2]; if (r - maxOf(g, b) > 30) { c[p * 3 + 1] = b + (r - b) * 0.4f } }   // 빨강 → 주황
        assertEquals(Fit.UNSURE, Want.of(KeyItem.RED).check(eye.read(SlotEye.Rgb(SlotEye.W, SlotEye.H, c), 1)[k]))
    }

    /** 재사용 대기로 어두운 것은 한 번 봐서는 빈 칸이라고 하지 않음 */
    @Test fun emptyTwice() {
        val a = Seen(null, emptyMap(), 1000)
        assertTrue(!a.surelyEmpty && !Seen(null, emptyMap(), 1300).after(a).surelyEmpty && Seen(null, emptyMap(), 2100).after(a).surelyEmpty)
        assertEquals(Fit.UNSURE, Want.of(KeyItem.HEAL).check(a))
    }
}
