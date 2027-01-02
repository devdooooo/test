package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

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

    // 게임 좌표로 배치하고 앱의 chatNow와 같은 사각형을 잘라 기준 크기로 되돌린다.
    private class Screen(val w: Int = 2340, h: Int = 1080) {
        private val layout = Layout.of(w, h)
        private val pixels = IntArray(w * h) { 0x3c3c3c }

        fun put(x: Int, y: Int, r: Int, g: Int, b: Int) {
            val left = layout.x(450f + x).roundToInt()
            val right = layout.x(451f + x).roundToInt()
            val top = layout.y(y.toFloat()).roundToInt()
            val bottom = layout.y(y + 1f).roundToInt()
            for (j in top until bottom) for (i in left until right) {
                pixels[j * w + i] = r or (g shl 8) or (b shl 16)
            }
        }

        fun chat(): ByteArray {
            val (x, y, width, height) = PickupReader.chatRect(layout)
            val out = ByteArray(460 * 120 * 4)
            for (j in 0 until 120) for (i in 0 until 460) {
                val dx = x + ((i + 0.5) * width / 460).toInt()
                val dy = y + ((j + 0.5) * height / 120).toInt()
                val color = pixels[dy * w + dx]
                for (c in 0..2) out[(j * 460 + i) * 4 + c] = (color shr (8 * c)).toByte()
            }
            return out
        }
    }

    // pc_real의 게임 x 220..719, y 900..1069. 원본과 획득 줄을 넣은 화면.
    private fun real(key: String, w: Int, h: Int): ByteArray {
        val data = GZIPInputStream(file("test/resources/pc_real_$key.bgr.gz").inputStream()).use { it.readBytes() }
        val frame = Screen(w, h)
        fun channel(i: Int) = data[i].toInt() and 255
        for (j in 0 until 170) for (i in 0 until 500) {
            val p = (j * 500 + i) * 3
            frame.put(220 + i, 900 + j, channel(p + 2), channel(p + 1), channel(p))
        }
        return frame.chat()
    }

    @Test fun realChatAtBothSizes() {
        for ((w, h) in listOf(2340 to 1080, 2800 to 1752)) {
            val before = real("0", w, h)
            val n = real("n", w, h)
            val m = real("m", w, h)
            assertEquals("$w 날빠", Picked(1, 0), run(before, n, n))
            assertEquals("$w 마물", Picked(0, 1), run(before, m, m))
        }
    }

    /** 줄 번호로 채팅 화면을 만듦. [edit] = 점 색 바꾸기 (줄, r, g, b) */
    private fun screen(vararg rows: Int, edit: (Int, Int, Int, Int) -> Triple<Int, Int, Int> = { _, r, g, b -> Triple(r, g, b) }): ByteArray {
        val out = Screen()
        rows.forEachIndexed { k, n ->
            if (n != blank) for (y in 0 until 27) for (x in 0 until 460) {
                val at = ((n * 27 + y) * 460 + x) * 3
                val (r, g, b) = edit(k, rgb[at].toInt() and 255, rgb[at + 1].toInt() and 255, rgb[at + 2].toInt() and 255)
                out.put(245 + x, 938 + k * 27 + y, r, g, b)
            }
        }
        return out.chat()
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

    /** '의 기운'만 같고 앞 두 글자가 다른 안내. 획득 유무와 관계없이 진단도 남기지 않는다. */
    @Test fun differentNameWithSameSuffix() {
        for (hasGot in listOf(false, true)) {
            val reader = PickupReader(names, font)
            reader.feed(screen(4, 6, 0, 1))
            var x = 0
            val other = screen(6, 0, 1, 8) { k, r, g, b ->
                val col = x % 460
                val row = x++ / 460 % 27
                when {
                    k != 3 -> Triple(r, g, b)
                    col < 54 -> {
                        val i = ((4 * 27 + row) * 460 + col) * 3
                        Triple(rgb[i].toInt() and 255, rgb[i + 1].toInt() and 255, rgb[i + 2].toInt() and 255)
                    }
                    !hasGot && col >= 132 -> Triple(60, 60, 60)
                    else -> Triple(r, g, b)
                }
            }
            assertEquals(Picked(), reader.feed(other))
            assertEquals(null, reader.strange)
        }
    }

    @Test fun noticeAndInputAloneDoNotReplaceChat() {
        val edges = Screen()
        for (y in (915..936) + (1046..1067)) for (x in 258..650) edges.put(x, y, 255, 240, 120)
        val chat = screen(6, 0, 1, 2)
        assertEquals(Picked(1, 0), run(screen(4, 6, 0, 1), chat, edges.chat(), edges.chat(), chat, chat))
    }
}
