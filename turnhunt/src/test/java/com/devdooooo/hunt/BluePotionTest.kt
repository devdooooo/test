package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 버프창 파란물약(육각별) 켜짐·꺼짐과 열린 퀵슬롯 탭 — 녹화 화면으로 */
class BluePotionTest {
    private fun file(p: String) = listOf(File("../turnhunt/src/$p"), File("turnhunt/src/$p")).first { it.exists() }
    private val eye = BluePotion(PixelFont.pgm(file("main/assets/buff/blue_potion.pgm").readBytes()))
    private fun names(f: String) = file("test/resources/$f").readLines().filter { it.isNotBlank() }.map { it.split(" ") }
    /** 세로로 이어 붙인 그림을 [h]줄씩 */
    private fun images(f: String, h: Int): List<PixelFont.Gray> {
        val g = PixelFont.pgm(file("test/resources/$f").readBytes())
        return List(g.h / h) { i -> PixelFont.Gray(g.w, h, g.v.copyOfRange(i * h * g.w, (i + 1) * h * g.w)) }
    }

    /** 폰·태블릿, 여관·눈밭·밤, 창이 가린 화면, 육각별이 없는 화면, 요정 버프창 */
    @Test fun fromRecordings() {
        val want = names("buff.txt"); val im = images("buff.pgm", BluePotion.H)
        assertEquals(want.size, im.size)
        want.zip(im).forEach { (w, g) -> val s = eye.read(g); assertEquals("${w[1]} ${eye.last}", w[0], s.name) }
    }

    @Test fun emptyScreen() = assertEquals(BluePotion.State.UNKNOWN, eye.read(PixelFont.Gray(BluePotion.W, BluePotion.H, FloatArray(BluePotion.W * BluePotion.H))))

    @Test fun openTab() {
        val want = names("tab.txt"); val im = images("tab.pgm", BluePotion.TAB_H)
        assertEquals(want.size, im.size)
        want.zip(im).forEach { (w, g) -> assertEquals(w[1], w[0].toIntOrNull(), BluePotion.openTab(g)) }
    }
}
