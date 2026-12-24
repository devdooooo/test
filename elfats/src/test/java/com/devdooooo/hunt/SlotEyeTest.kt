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
    private val boards: List<List<Seen>> = run {
        val all = SlotEye.ppm(GZIPInputStream(file("test/resources/icons.ppm.gz").inputStream()).use { it.readBytes() })
        val n = SlotEye.W * SlotEye.H * 3
        assertEquals(want.size, all.h / SlotEye.H)
        want.indices.map { i -> eye.read(SlotEye.Rgb(SlotEye.W, SlotEye.H, all.px.copyOfRange(i * n, (i + 1) * n)), 1) }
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

    /** 재사용 대기로 어두운 것은 한 번 봐서는 빈 칸이라고 하지 않음 */
    @Test fun emptyTwice() {
        val a = Seen(null, emptyMap(), 1000)
        assertTrue(!a.surelyEmpty && !Seen(null, emptyMap(), 1300).after(a).surelyEmpty && Seen(null, emptyMap(), 2100).after(a).surelyEmpty)
        assertEquals(Fit.UNSURE, Want.of(KeyItem.HEAL).check(a))
    }
}
