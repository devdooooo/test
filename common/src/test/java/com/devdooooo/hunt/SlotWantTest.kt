package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotWantTest {
    private val arrow = Want.of("화살")!!

    private fun empty(duration: Long) =
        SlotLook(Seen(null, emptyMap(), 1000L, duration), SlotNum.ZERO)

    private fun icon(icon: Icon, count: String? = null) =
        SlotLook(Seen(icon, mapOf(icon to 0.96f)), count?.let { SlotNum(it) } ?: SlotNum.NONE)

    private fun result(
        looks: List<SlotLook>,
        have: Int? = 0,
        attempts: Int = BOUGHT_LOOKS
    ) = judgeBought(arrow, have, looks, attempts)

    @Test fun knownConsumablesOnly() {
        assertEquals(setOf(Icon.ARROW), arrow.fits)
        assertEquals(setOf(Icon.RED), Want.of("체력 회복제")!!.fits)
        assertEquals(setOf(Icon.ORANGE), Want.of("체력 회복제")!!.near)
        assertEquals(setOf(Icon.TP, Icon.TELEPORT), Want.of("순간이동 주문서")!!.fits)
        assertEquals(setOf(Icon.RET), Want.of("귀환 주문서")!!.fits)
        assertEquals(Want.of("귀환 주문서"), Want.of("혈맹 귀환 주문서"))
        assertEquals(setOf(Icon.TELE), Want.of("축순")!!.fits)
        assertNull(Want.of("숫돌"))
        assertNull(Want.of("힐"))
        assertNull(Want.of("모르는 물건"))
    }

    @Test fun firstFrameSucceedsWithPictureAndIncrease() {
        val frames = listOf(icon(Icon.ARROW, "101"))
        assertEquals(SlotState.OK, result(frames, 100, 1))
        assertEquals(101, increasedStock(arrow, 100, frames))
    }

    @Test fun lateIconSucceeds() {
        val frames = List(5) { empty(it * 700L) } + icon(Icon.ARROW, "100")
        assertEquals(SlotState.OK, result(frames))
        assertEquals(100, increasedStock(arrow, 0, frames))
    }

    @Test fun waitsBeforeDeclaringEmpty() {
        val frames = List(6) { empty(it * 700L) }
        for (n in 1..5) assertEquals(SlotState.UNSURE, result(frames.take(n), 0, n))
        assertEquals(SlotState.EMPTY, result(frames))
        assertEquals(SlotState.EMPTY, result(frames, 12))
    }

    @Test fun continuousEmptyTail() {
        val frames = listOf(icon(Icon.ARROW, "12"), empty(0), empty(700), empty(1400))
        assertEquals(SlotState.EMPTY, result(frames, 12))
        assertEquals(SlotState.UNSURE, result(frames.dropLast(1), 12))
    }

    @Test fun wrongItemWaitsUntilLastAttempt() {
        val frames = List(6) { icon(Icon.WHET, "30") }
        assertEquals(SlotState.UNSURE, result(frames.take(5), 0, 5))
        assertEquals(SlotState.WRONG, result(frames))
        assertEquals(SlotState.WRONG, result(frames, 15))
        assertEquals(Icon.WHET, wrongIcon(arrow, frames))
    }

    @Test fun wrongItemThenCorrectItem() {
        val frames = List(5) { icon(Icon.WHET, "30") } + icon(Icon.ARROW, "20")
        assertEquals(SlotState.OK, result(frames, 10))
    }

    @Test fun shortDarknessIsUncertain() {
        assertEquals(SlotState.UNSURE, result(listOf(empty(0), empty(700))))
    }

    @Test fun blurredPictureIsUncertain() {
        val blur = SlotLook(Seen(null, mapOf(Icon.ARROW to 0.68f, Icon.WHET to 0.70f)), SlotNum.NONE)
        assertEquals(SlotState.UNSURE, result(List(6) { blur }))
    }

    @Test fun emptyThenVisibleIsNotEmpty() {
        val frames = listOf(empty(0), empty(1400), icon(Icon.ARROW))
        assertEquals(SlotState.UNSURE, result(frames))
        assertFalse(result(frames) == SlotState.EMPTY)
    }

    @Test fun numberAloneDoesNotConfirm() {
        val blur = SlotLook(Seen(null, mapOf(Icon.ARROW to 0.68f)), SlotNum("100"))
        assertEquals(SlotState.UNSURE, result(List(6) { blur }))
    }

    @Test fun pictureAloneDoesNotConfirm() {
        assertEquals(SlotState.UNSURE, result(List(6) { icon(Icon.ARROW) }))
        assertEquals(SlotState.UNSURE, result(List(6) { icon(Icon.ARROW, "12") }, 12))
    }

    /** 산 전 개수를 몰라도 맞는 그림에 개수가 보이면 됨 */
    @Test fun unknownBeforeNeedsPictureAndCount() {
        assertEquals(SlotState.OK, result(listOf(icon(Icon.ARROW, "12")), null, 1))
        assertEquals(SlotState.UNSURE, result(List(6) { icon(Icon.ARROW) }, null))
        assertEquals(SlotState.WRONG, result(List(6) { icon(Icon.WHET, "12") }, null))
    }

    @Test fun differentFramesCannotBeCombined() {
        val frames = listOf(icon(Icon.ARROW), icon(Icon.WHET, "100"))
        assertEquals(SlotState.UNSURE, result(frames))
        assertNull(increasedStock(arrow, 0, frames))
    }

    @Test fun missingBoardIsNotEvidence() {
        assertEquals(SlotState.UNSURE, result(emptyList()))
    }

    @Test fun emptyTimeRestartsAfterVisibleItem() {
        val first = Seen(null, emptyMap(), 1000L)
        val item = Seen(Icon.ARROW, mapOf(Icon.ARROW to 0.96f)).after(first)
        val next = Seen(null, emptyMap(), 3000L).after(item)
        assertFalse(next.surelyEmpty)
        assertTrue(Seen(null, emptyMap(), 4100L).after(next).surelyEmpty)
    }

    @Test fun alertsNameItemAndPlace() {
        val place = "F1 탭 F5"
        val msg = boughtSlotText("화살", place, "[키설정]", true, SlotState.WRONG, "숫돌")
        assertTrue(msg.contains("화살을 샀는데 F1 탭 F5에 다른 아이템('숫돌')"))
        assertFalse(msg.contains("아데나"))
        assertTrue(boughtSlotText("축순", place, "[단축키] 설정", false, SlotState.EMPTY, null).contains("아데나"))
        assertTrue(missingBoughtText("화살", place, "[키설정]").contains("지난번에 산 화살이 F1 탭 F5에 아직 없어요"))
        assertTrue(missingBoughtText("체력 회복제", place, "[키설정]").contains("체력 회복제가"))
    }
}
