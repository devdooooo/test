package com.devdooooo.hunt

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TurnScrollStockTest {
    private val blank = SlotFont.Digits("", true)
    private val labels = mapOf("귀환" to Icon.RET, "귀환 주문서" to Icon.RET,
        "혈맹 귀환 주문서" to Icon.RET, "축순" to Icon.TELE)

    @Test fun purchaseAndDeparture() = runBlocking {
        for ((label, icon) in labels) {
            suspend fun check(digits: SlotFont.Digits, picture: Icon?, expected: Int?, empty: Boolean = false) {
                val stock = turnScrollStock(label)!!
                var seq = 0L
                val seen = Seen(picture, emptyMap(), if (empty) 1L else 0L)
                val have = settleSlots(1, 4, 0, {}) { stock.feed(++seq, digits, seen, empty) }.single()
                assertEquals(label, expected, have.exact)
                assertEquals(label, expected?.let { 20 - it }, buyCount(have, 9, 20))
                assertEquals(label, expected?.let { if (it == 1) 0 else 20 - it }, resumeNeed(label, have, 10, 20))
                assertEquals(label, empty, have.empty)
            }
            check(SlotFont.Digits("7"), icon, 7)
            check(blank, icon, 1)
            check(blank, Icon.TP, null)
            check(blank, null, null)
            check(SlotFont.Digits(""), icon, null)
            check(SlotFont.Digits("?"), icon, null)
            check(SlotFont.Digits("*"), icon, null)
            check(SlotFont.Digits("1"), icon, null)
            check(blank, null, 0, true)
        }
    }

    @Test fun boughtThenUsed() {
        for ((label, icon) in labels.filterKeys { it != "귀환" }) {
            val stock = turnScrollStock(label)!!
            val seen = Seen(icon, mapOf(icon to 1f))
            val first = stock.feed(11, blank, seen, false)
            assertNull(first.exact)
            assertNull(stock.feed(11, blank, seen, false).exact)
            val one = stock.feed(12, blank, seen, false)
            val looks = listOf(SlotLook(seen, first), SlotLook(seen, one))
            val want = Want.of(label)!!
            assertEquals(1, increasedStock(want, 0, looks))
            assertNull(increasedStock(want, 1, looks))
            assertEquals(SlotNum.ZERO, stock.feed(13, blank, Seen(null, emptyMap(), 13), true))
            assertNull(stock.feed(14, blank, seen, false).exact)
        }
    }

    @Test fun digitEvidence() {
        val root = listOf(File("../common/src"), File("common/src")).first { it.exists() }
        fun bytes(path: String) = root.resolve(path).readBytes()
        val font = SlotFont(PixelFont.pgm(bytes("main/assets/slotfont.pgm")), SlotNet(bytes("main/assets/slotnet.bin")))
        val clear = PixelFont.Gray(80, 28, FloatArray(80 * 28) { 24f })
        assertTrue(font.inspect(clear, 12).blank)
        for (file in listOf("slot", "slot_blur", "slotnet")) {
            val name = file.removeSuffix("_blur")
            val keys = root.resolve("test/resources/$name.txt").readLines().filter { it.isNotBlank() }
            val sheet = PixelFont.pgm(bytes("test/resources/$file.pgm"))
            val size = sheet.w * SlotFont.H
            keys.forEachIndexed { i, row ->
                val g = PixelFont.Gray(sheet.w, SlotFont.H, sheet.v.copyOfRange(i * size, (i + 1) * size))
                assertFalse("$file $row", font.inspect(g, row.substringBefore(" ").toInt()).blank)
            }
        }
    }
}
