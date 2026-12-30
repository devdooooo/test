package com.devdooooo.hunt

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmptySlotTest {
    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun oldRecordIsIgnoredAndPreserved() {
        val cfg = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val old = setOf("순간이동 주문서@F1 탭 F11")
        cfg.edit().putStringSet("emptyBought", old).commit()
        val p = Prefs(ctx)
        p.setStTab(Stock.TP, 1)
        p.setStSlot(Stock.TP, 11)
        assertTrue(p.restoreEmptyBought().isEmpty())
        assertTrue(p.emptyBought.isEmpty())
        p.setEmptyBought("순간이동 주문서", true)
        assertEquals(old, cfg.getStringSet("emptyBought", emptySet()))
        assertEquals(old, cfg.getStringSet("boughtEmpty", emptySet()))
    }

    @Test
    fun purchaseLabelsPointToStockSlots() {
        val p = Prefs(ctx)
        assertEquals(p.stPlace(Stock.ARROW), p.boughtPlace("화살"))
        assertEquals(p.stPlace(Stock.RED), p.boughtPlace("체력 회복제"))
        assertEquals(p.stPlace(Stock.TP), p.boughtPlace("순간이동 주문서"))
        assertEquals(p.stPlace(Stock.RET), p.boughtPlace("귀환 주문서"))
        assertEquals(p.stPlace(Stock.RET), p.boughtPlace("혈맹 귀환 주문서"))
        assertEquals(p.stPlace(Stock.TELE), p.boughtPlace("축순"))
    }

    @Test
    fun emptyBoughtSurvivesNewPrefs() {
        val p = Prefs(ctx)
        val label = Stock.TP.label
        p.setStTab(Stock.TP, 1)
        p.setStSlot(Stock.TP, 11)
        p.setEmptyBought(label, true)

        val next = Prefs(ctx)
        assertEquals(setOf("$label@F1 탭 F11"), next.emptyBought)
        assertTrue(label in next.emptyBoughtLabels())
        assertTrue(label in next.restoreEmptyBought())
        assertTrue(label in Prefs(ctx).emptyBoughtLabels())
    }

    @Test
    fun changingSlotReleasesBlock() {
        val p = Prefs(ctx)
        val label = Stock.TP.label
        p.setStTab(Stock.TP, 1)
        p.setStSlot(Stock.TP, 11)
        p.setEmptyBought(label, true)
        assertTrue(label in p.emptyBoughtLabels())

        p.setStSlot(Stock.TP, 10)

        val next = Prefs(ctx)
        assertFalse(label in next.emptyBoughtLabels())
        assertFalse(label in next.restoreEmptyBought())
        assertTrue(next.emptyBought.isEmpty())

        next.setStSlot(Stock.TP, 11)
        assertFalse(label in Prefs(ctx).emptyBoughtLabels())
    }

    @Test
    fun changingTabReleasesBlock() {
        val p = Prefs(ctx)
        val label = Stock.TP.label
        p.setStTab(Stock.TP, 1)
        p.setStSlot(Stock.TP, 11)
        p.setEmptyBought(label, true)

        p.setStTab(Stock.TP, 2)

        assertFalse(label in Prefs(ctx).emptyBoughtLabels())
    }

    @Test
    fun removingOneBlockKeepsOtherItems() {
        val p = Prefs(ctx)
        val tp = Stock.TP.label
        val tele = Stock.TELE.label
        p.setEmptyBought(tp, true)
        p.setEmptyBought(tele, true)

        p.setEmptyBought(tp, false)

        val next = Prefs(ctx)
        assertFalse(tp in next.emptyBoughtLabels())
        assertTrue(tele in next.emptyBoughtLabels())
        assertEquals(setOf("$tele@${next.stPlace(Stock.TELE)}"), next.emptyBought)
    }

    @Test
    fun whetUsesActionPlace() {
        val p = Prefs(ctx)
        val label = "숫돌"
        p.setEmptyBought(label, true)

        val next = Prefs(ctx)
        assertEquals(setOf("$label@${next.placeText(Spot.WHET)}"), next.emptyBought)
        assertTrue(label in next.emptyBoughtLabels())
    }

    @Test
    fun repeatedSaveDoesNotDuplicate() {
        val p = Prefs(ctx)
        val label = Stock.TELE.label
        p.setEmptyBought(label, true)
        p.setEmptyBought(label, true)

        assertEquals(1, Prefs(ctx).emptyBought.size)
    }

    @Test
    fun emptySlotMessageUsesCorrectParticle() {
        assertEquals("을", objectParticle("축순"))
        assertEquals("을", objectParticle("화살"))
        assertEquals("를", objectParticle("순간이동 주문서"))
        assertEquals("를", objectParticle("체력 회복제"))

        assertEquals(
            "F11에 순간이동 주문서를 등록하세요 (F1 탭, 산 뒤에도 칸이 비어 있어 더 사지 않아요)",
            emptyBoughtText("순간이동 주문서", "F1 탭 F11")
        )
        assertEquals(
            "F11에 축순을 등록하세요 (F2 탭, 산 뒤에도 칸이 비어 있어 더 사지 않아요)",
            emptyBoughtText("축순", "F2 탭 F11")
        )
        assertEquals(
            "F7에 화살을 등록하세요 (F1 탭, 산 뒤에도 칸이 비어 있어 더 사지 않아요)",
            emptyBoughtText("화살", "F1 탭 F7")
        )
        assertEquals(
            "F5에 체력 회복제를 등록하세요 (F1 탭, 산 뒤에도 칸이 비어 있어 더 사지 않아요)",
            emptyBoughtText("체력 회복제", "F1 탭 F5")
        )
    }

    /** 12/25 13:05 녹화의 F1 탭 F5~F12: 옆 F12 의 노란 선택 테두리가 걸린 F11 만 빈 칸, 물건이 있는 칸은 아님 */
    @Test
    fun yellowBorderOfNextSlotIsIgnored() {
        val g = PixelFont.pgm(java.io.File("src/test/resources/slot_border.pgm").readBytes())
        val n = SlotFont.FW * SlotFont.FH
        val cells = List(g.v.size / n) { k -> PixelFont.Gray(SlotFont.FW, SlotFont.FH, g.v.copyOfRange(k * n, (k + 1) * n)) }
        assertEquals(listOf(11), cells.indices.filter { SlotFont.isEmpty(cells[it], 4) }.map { it + 5 })
        assertFalse(SlotFont.isEmpty(cells[6]))   // 예전 방식은 못 알아봄
    }
}
