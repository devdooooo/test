package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * 채팅 획득 줄 세기. chat.ppm = 퍼플 화면에서 자른 줄 (27px 씩):
 * 0·3 메디테이션, 1 던전 시간, 2 날이 빠진 무기 획득, 4~7 마법 주문서 (3) 획득,
 * 8·9 마물의 기운 [(3)] 획득 — 실제 캡처가 없어서 앱의 '마물의 기운' 글자로 만든 줄
 */
class PickupReaderTest {
    private fun file(p: String) = listOf(File("../common/src/$p"), File("common/src/$p")).first { it.exists() }
    private val font = PixelFont.load(file("main/assets/pixelfont.pgm").readBytes())
    private val names = PixelFont.pgm(file("main/assets/pickup.pgm").readBytes())
    private val rgb = file("test/resources/chat.ppm").readBytes().let { it.copyOfRange(it.size - 460 * 270 * 3, it.size) }
    private val blank = -1

    /** 줄 번호로 채팅 화면을 만듦. [edit] = 점 색 바꾸기 (줄, r, g, b) */
    private fun screen(vararg rows: Int, edit: (Int, Int, Int, Int) -> Triple<Int, Int, Int> = { _, r, g, b -> Triple(r, g, b) }): ByteArray {
        val out = ByteArray(460 * 120 * 4) { 60 }
        rows.forEachIndexed { k, n ->
            if (n != blank) for (y in 0 until 27) for (x in 0 until 460) {
                val to = ((11 + Math.round(k * 80 / 3f) - 4 + y) * 460 + x) * 4
                if (to >= out.size) continue
                val at = ((n * 27 + y) * 460 + x) * 3
                val (r, g, b) = edit(k, rgb[at].toInt() and 255, rgb[at + 1].toInt() and 255, rgb[at + 2].toInt() and 255)
                out[to] = r.toByte(); out[to + 1] = g.toByte(); out[to + 2] = b.toByte()
            }
        }
        return out
    }
    private fun run(vararg s: ByteArray): Picked { val r = PickupReader(names, font); return s.fold(Picked()) { a, x -> a + r.feed(x) } }

    @Test fun newLineIsCountedOnce() = assertEquals(Picked(1, 0),
        run(screen(4, 6, 0, 1), screen(6, 0, 1, 2), screen(6, 0, 1, 2), screen(0, 1, 2, 3), screen(1, 2, 3, 4), screen(2, 3, 4, 6), screen(3, 4, 6, 0)))
    @Test fun lineBeforeTheHuntIsNotCounted() = assertEquals(Picked(), run(screen(0, 1, 2, 3), screen(0, 1, 2, 3), screen(1, 2, 3, 4)))
    @Test fun twoInOneStep() = assertEquals(Picked(2, 0), run(screen(4, 6, 0, 1), screen(0, 1, 2, 2)))
    @Test fun sameLineAgain() = assertEquals(Picked(3, 0), run(screen(4, 6, 0, 1), screen(6, 0, 1, 2), screen(0, 1, 2, 2), screen(1, 2, 2, 2)))
    @Test fun mamulWithAndWithoutNumber() = assertEquals(Picked(0, 4), run(screen(4, 6, 0, 1), screen(6, 0, 1, 8), screen(0, 1, 8, 9)))
    @Test fun otherItemsAreNotCounted() = assertEquals(Picked(), run(screen(0, 1, 3, 0), screen(3, 0, 4, 5), screen(4, 5, 6, 1)))

    /** 네 줄이 한꺼번에 바뀜: 한 화면 더 보고 셈 */
    @Test fun wholeChatReplaced() = assertEquals(Picked(1, 0), run(screen(4, 5, 6, 1), screen(0, 2, 3, 0), screen(0, 2, 3, 0)))
    /** 잠깐 가려지거나 빈 화면이 끼어도 다시 세지 않음 */
    @Test fun flashDoesNotCountAgain() = assertEquals(Picked(1, 0),
        run(screen(4, 6, 0, 1), screen(6, 0, 1, 2), screen(blank, blank, blank, blank), screen(6, 0, 1, 2), screen(4, 5, 4, 5), screen(6, 0, 1, 2)))

    /** 흰색(일반)·연두색(혈맹) 채팅은 같은 글자여도 안 셈 */
    @Test fun chatIsNotCounted() {
        val white = screen(6, 0, 1, 2) { k, r, g, b -> if (k == 3) maxOf(r, g, b).let { Triple(it, it, it) } else Triple(r, g, b) }
        val green = screen(6, 0, 1, 2) { k, r, g, b -> if (k == 3) Triple(r * 7 / 10, g, b * 7 / 10) else Triple(r, g, b) }
        assertEquals(Picked(), run(screen(4, 6, 0, 1), white))
        assertEquals(Picked(), run(screen(4, 6, 0, 1), green))
    }
    /** 퍼플 조이스틱 원이 줄 앞부분을 어둡게 가려도 */
    @Test fun dimmedStart() {
        fun dim(a: ByteArray) = a.also { for (i in it.indices) if (i % 4 != 3 && i / 4 % 460 < 58) it[i] = ((it[i].toInt() and 255) * 3 / 10).toByte() }
        assertEquals(Picked(1, 0), run(dim(screen(4, 6, 0, 1)), dim(screen(6, 0, 1, 2)), dim(screen(0, 1, 2, 3))))
    }
}
