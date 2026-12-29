package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

class SlotCheckTest {
    @Test fun teleportRestockRequiresTownAndPurchase() {
        assertFalse(canRestockTeleport(true, true, false, townOn = false, buyOn = true))
        assertFalse(canRestockTeleport(true, true, false, townOn = true, buyOn = false))
        assertTrue(canRestockTeleport(true, true, false, townOn = true, buyOn = true))
    }

    private fun look(
        icon: Icon? = null,
        scores: Map<Icon, Float> = if (icon == null) emptyMap() else mapOf(icon to 0.95f),
        num: SlotNum = SlotNum.NONE
    ) = SlotLook(Seen(icon, scores), num)

    private fun empty(at: Long, duration: Long = 0L) =
        SlotLook(Seen(null, emptyMap(), at, duration), SlotNum.ZERO)

    private fun arrow(vararg looks: SlotLook) = judgeSlot(KeyItem.ARROW, looks.toList())

    @Test fun arrowNeededOnlyWhenUsed() {
        val item = KeyItem.ARROW
        org.junit.Assert.assertFalse(slotNeeded(item, false, false, 0, 0, false))
        org.junit.Assert.assertFalse(slotNeeded(item, false, true, 0, 0, false))
        org.junit.Assert.assertFalse(slotNeeded(item, true, false, 0, 0, false))
        org.junit.Assert.assertFalse(slotNeeded(item, false, false, -1, -1, false))
        org.junit.Assert.assertTrue(slotNeeded(item, true, true, 0, 0, false))
        org.junit.Assert.assertTrue(slotNeeded(item, false, false, 1, 0, false))
        org.junit.Assert.assertTrue(slotNeeded(item, false, false, 0, 1, false))
    }

    @Test fun redNeededOnlyWhenBuying() {
        val item = KeyItem.RED
        org.junit.Assert.assertFalse(slotNeeded(item, false, false, 0, 0, false))
        org.junit.Assert.assertFalse(slotNeeded(item, false, true, 0, 0, false))
        org.junit.Assert.assertFalse(slotNeeded(item, true, false, 1, 1, false))
        org.junit.Assert.assertTrue(slotNeeded(item, true, true, 0, 0, false))
    }

    @Test fun teleSkippedInPcRoom() {
        org.junit.Assert.assertFalse(slotNeeded(KeyItem.TELE, true, true, 1, 1, true))
        org.junit.Assert.assertTrue(slotNeeded(KeyItem.TELE, false, false, 0, 0, false))
    }

    @Test fun retAndTpAlwaysNeeded() {
        for (item in listOf(KeyItem.RET, KeyItem.TP)) {
            org.junit.Assert.assertTrue(slotNeeded(item, false, false, 0, 0, true))
            org.junit.Assert.assertTrue(slotNeeded(item, true, true, 1, 1, false))
        }
    }

    @Test fun noReading() {
        assertEquals(SlotState.UNSURE, arrow())
    }

    @Test fun oneMatchWins() {
        val right = look(Icon.ARROW)
        val wrong = look(Icon.SOUL)
        assertEquals(SlotState.OK, arrow(right, wrong, wrong))
        assertEquals(SlotState.OK, arrow(wrong, right, wrong))
        assertEquals(SlotState.OK, arrow(wrong, wrong, right))
        assertEquals(SlotState.OK, arrow(right, empty(1), empty(1, 1200)))
    }

    @Test fun matchWithoutSureIcon() {
        val s = look(scores = mapOf(Icon.ARROW to 0.76f, Icon.SOUL to 0.50f))
        assertEquals(SlotState.OK, arrow(s))
    }

    @Test fun onlyContinuouslyEmpty() {
        val a = empty(1000)
        val b = empty(1000, 600)
        val c = empty(1000, 1200)
        assertEquals(SlotState.UNSURE, arrow(a))
        assertEquals(SlotState.UNSURE, arrow(a, b))
        assertEquals(SlotState.EMPTY, arrow(a, b, c))
        assertEquals(SlotState.UNSURE, arrow(look(), b, c))
        assertEquals(SlotState.UNSURE, arrow(a, c, look()))
    }

    @Test fun boardKeepsFirstEmptyTime() {
        fun board(at: Long) = Board(1, List(8) { Seen(null, emptyMap(), at) })
        val a = board(1000)
        val b = board(1600).after(a)
        val c = board(2200).after(b)
        assertFalse(b[11].surelyEmpty)
        assertTrue(c[11].surelyEmpty)
        assertEquals(SlotState.EMPTY, arrow(
            SlotLook(a[11], SlotNum.ZERO),
            SlotLook(b[11], SlotNum.ZERO),
            SlotLook(c[11], SlotNum.ZERO)
        ))
    }

    @Test fun sameWrongIconTwice() {
        val soul = look(Icon.SOUL, num = SlotNum("12"))
        val heal = look(Icon.HEAL, num = SlotNum("12"))
        assertEquals(SlotState.UNSURE, arrow(soul))
        assertEquals(SlotState.UNSURE, arrow(soul, heal))
        assertEquals(SlotState.WRONG, arrow(soul, heal, soul))
        assertEquals(SlotState.WRONG, arrow(soul, empty(1000), soul))
    }

    @Test fun noNumberAndVeryDifferent() {
        val far = look(scores = mapOf(Icon.ARROW to 0.60f, Icon.SOUL to 0.70f))
        val close = look(scores = mapOf(Icon.ARROW to 0.601f))
        val digit = look(scores = mapOf(Icon.ARROW to 0.50f), num = SlotNum("*"))
        assertEquals(SlotState.UNSURE, arrow(far, far))
        assertEquals(SlotState.WRONG, arrow(far, far, far))
        assertEquals(SlotState.UNSURE, arrow(far, close, far))
        assertEquals(SlotState.UNSURE, arrow(far, digit, far))
        assertEquals(SlotState.UNSURE, arrow(far, empty(1), far))
        assertEquals(SlotState.UNSURE, arrow(far, far, far, digit))
    }

    @Test fun orangeIsNearRed() {
        val orange = look(Icon.ORANGE)
        val unsureOrange = look(scores = mapOf(Icon.ORANGE to 0.75f, Icon.RED to 0.20f))
        assertEquals(SlotState.UNSURE, judgeSlot(KeyItem.RED, List(3) { orange }))
        assertEquals(SlotState.UNSURE, judgeSlot(KeyItem.RED, List(3) { unsureOrange }))
        assertEquals(SlotState.UNSURE, judgeSlot(KeyItem.RED, listOf(look(), orange, look())))
        assertEquals(SlotState.WRONG, judgeSlot(KeyItem.ARROW, List(3) { orange }))
    }

    @Test fun messageNamesOnlyRecognizedIcon() {
        val pick = SlotPick(1, 11)
        val soul = look(Icon.SOUL)
        val wrong = SlotResult(KeyItem.ARROW, pick, listOf(soul, soul))
        val unknown = SlotResult(KeyItem.ARROW, pick, List(3) { look() })
        val unnamed = SlotResult(KeyItem.ARROW, pick, List(2) { look(Icon.GREEN) })
        val end = "[키설정]에서 칸을 확인하고 다시 시작해 주세요"
        assertEquals("F1 탭 F11에 화살이 없어요. '블러드 투 소울' 칸이에요\n$end",
            slotMessage(listOf(wrong)))
        assertEquals("F1 탭 F11에 화살이 없어요\n$end", slotMessage(listOf(unknown)))
        assertEquals("F1 탭 F11에 화살이 없어요\n$end", slotMessage(listOf(unnamed)))
    }

    @Test fun messagesTogether() {
        val arrow = SlotResult(KeyItem.ARROW, SlotPick(1, 11), listOf(empty(1, 1200)))
        val red = SlotResult(KeyItem.RED, SlotPick(2, 5), listOf(look()))
        val tp = SlotResult(KeyItem.TP, SlotPick(3, 10), listOf(look(Icon.TP)))
        assertEquals("F1 탭 F11 화살 칸이 비어 있어요\nF2 탭 F5가 체력 회복제가 맞는지 확인해 주세요",
            slotMessage(listOf(arrow, red, tp)))
        assertEquals("", slotMessage(listOf(tp)))
        assertEquals("F1 탭 F11이 화살이 맞는지 확인해 주세요",
            SlotResult(KeyItem.ARROW, SlotPick(1, 11), emptyList()).message())
    }

    @Test fun wrongMessagesEndOnce() {
        val soul = look(Icon.SOUL)
        val a = SlotResult(KeyItem.ARROW, SlotPick(1, 11), listOf(soul, soul))
        val b = SlotResult(KeyItem.RED, SlotPick(2, 9), listOf(soul, soul))
        assertEquals(
            "F1 탭 F11에 화살이 없어요. '블러드 투 소울' 칸이에요\n" +
                "F2 탭 F9에 체력 회복제가 없어요. '블러드 투 소울' 칸이에요\n" +
                "[키설정]에서 칸을 확인하고 다시 시작해 주세요",
            slotMessage(listOf(a, b))
        )
    }

    @org.junit.Test
    fun countedUnsureDoesNotNotify() {
        org.junit.Assert.assertFalse(SlotState.UNSURE.shouldNotify(true))
        org.junit.Assert.assertTrue(SlotState.UNSURE.shouldNotify(false))
    }

    @org.junit.Test
    fun countedDoesNotHideWrongOrEmpty() {
        for (counted in listOf(false, true)) {
            org.junit.Assert.assertTrue(SlotState.WRONG.shouldNotify(counted))
            org.junit.Assert.assertTrue(SlotState.EMPTY.shouldNotify(counted))
            org.junit.Assert.assertFalse(SlotState.OK.shouldNotify(counted))
        }
    }

    @org.junit.Test
    fun missingBoardStaysUnsure() {
        val state = judgeSlot(KeyItem.ARROW, emptyList())
        org.junit.Assert.assertEquals(SlotState.UNSURE, state)
        org.junit.Assert.assertFalse(state.shouldNotify(true))
        org.junit.Assert.assertTrue(state.shouldNotify(false))
    }

    private fun file(path: String) =
        listOf(File("src/$path"), File("elfats/src/$path")).first { it.exists() }

    /** 녹화한 칸을 세 번씩 보고 숫자가 없을 때도 확인해요. */
    @Test fun recordedSlots() {
        val dir = file("main/assets/icons")
        val eye = SlotEye(
            dir.resolve("icons.ppm").readBytes(),
            dir.resolve("icons.txt").readLines().filter { it.isNotBlank() },
            dir.resolve("scroll.pgm").readBytes()
        )
        val names = file("test/resources/icons.txt").readLines()
            .filter { it.isNotBlank() }.map { it.split(" ") }
        val all = SlotEye.ppm(
            GZIPInputStream(file("test/resources/icons.ppm.gz").inputStream()).use { it.readBytes() }
        )
        assertEquals(SlotEye.W, all.w)
        assertEquals(names.size * SlotEye.H, all.h)
        val size = SlotEye.W * SlotEye.H * 3
        val covered = HashSet<KeyItem>()
        var others = 0
        names.forEachIndexed { i, row ->
            val rgb = SlotEye.Rgb(SlotEye.W, SlotEye.H,
                all.px.copyOfRange(i * size, (i + 1) * size))
            val slots = eye.read(rgb, 1000L)
            slots.forEachIndexed { k, seen ->
                val expected = row[k + 1]
                val at = "${row[0]} F${k + 5} $expected → $seen"
                val looks = List(3) { SlotLook(seen, SlotNum.NONE) }
                for (item in slotCheckItems) {
                    if (Want.of(item).fits.any { it.name == expected }) {
                        covered += item
                        assertTrue("$item $at", judgeSlot(item, looks) != SlotState.WRONG)
                    }
                }
                if (expected != "-" && expected != Icon.ARROW.name) {
                    others++
                    assertTrue(at, judgeSlot(KeyItem.ARROW, looks) != SlotState.OK)
                }
            }
        }
        assertEquals(slotCheckItems.toSet(), covered)
        assertTrue(others > 0)
    }
}
