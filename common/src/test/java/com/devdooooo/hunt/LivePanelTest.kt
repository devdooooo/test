package com.devdooooo.hunt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePanelTest {
    private val screens = listOf(
        2340 to 1080,
        2176 to 1812,
        2800 to 1752
    )

    private fun overlaps(
        area: IntArray,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): Boolean {
        return area[2] > 0 && area[3] > 0 &&
            area[0] < right && area[0] + area[2] > left &&
            area[1] < bottom && area[1] + area[3] > top
    }

    @Test
    fun referenceArea() {
        assertArrayEquals(
            intArrayOf(450, 112, 715, 578),
            LivePanel.area(Layout.of(2340, 1080))
        )
    }

    @Test
    fun areaAvoidsHpBuffAndAts() {
        for ((w, h) in screens) {
            val m = Layout.of(w, h)
            val a = LivePanel.area(m)
            val screen = "${w}x$h"

            assertTrue(screen, a[2] > 0 && a[3] > 0)
            assertTrue(screen, a[0] >= m.x(450f))
            assertTrue(screen, a[1] >= m.y(112f))
            assertTrue(screen, a[0] + a[2] <= m.x(1165f))
            assertTrue(screen, a[1] + a[3] <= m.y(690f))

            assertFalse("$screen HP바", overlaps(
                a, 0f, m.y(878f), w.toFloat(), m.y(879f)
            ))
            assertFalse("$screen 위쪽 버프 줄", overlaps(
                a, 0f, m.y(0f), w.toFloat(), m.y(108f)
            ))
            assertFalse("$screen ATS", overlaps(
                a, m.x(1030f), m.y(705f), m.x(1250f), m.y(792f)
            ))
        }
    }

    @Test
    fun movedReadingPositionsShortenArea() {
        for ((w, h) in screens) {
            val m = Layout.of(w, h)
            val a = LivePanel.area(m, listOf(
                600f to 620f,
                880f to 540f,
                1140f to 650f
            ))
            assertTrue(a[1] + a[3] <= m.y(490f))
            assertTrue(m.y(490f) - (a[1] + a[3]) < 1.01f)
            assertTrue(a[3] > 0)
        }
    }

    @Test
    fun defaultReadingPositionsKeepArea() {
        for ((w, h) in screens) {
            val m = Layout.of(w, h)
            assertArrayEquals(
                LivePanel.area(m),
                LivePanel.area(m, listOf(
                    600f to 878f,
                    950f to 878f,
                    1140f to 740f
                ))
            )
        }
    }

    @Test
    fun tooHighReadingPositionLeavesNoWindow() {
        val a = LivePanel.area(
            Layout.of(2340, 1080),
            listOf(800f to 140f)
        )
        assertEquals(0, a[3])
    }

    @Test
    fun onlyChangedValuesAreSaved() {
        val d = LiveDraft(
            listOf(
                LiveKind.Num(0, 95),
                LiveKind.Toggle,
                LiveKind.Num(1, 9999, 10)
            ),
            listOf(30, 0, 100)
        )
        val writes = mutableListOf<Pair<Int, Int>>()

        assertFalse(d.dirty)
        d.put(0, 40)
        d.put(1, 1)
        d.put(1, 0)
        d.step(2, 1)

        assertTrue(d.dirty)
        assertFalse(d.changed(1))
        assertEquals(2, d.save { i, v -> writes.add(i to v) })
        assertEquals(listOf(0 to 40, 2 to 110), writes)
        assertFalse(d.dirty)
        assertEquals(0, d.save { _, _ -> error("중복 저장") })
    }

    @Test
    fun valuesStayInRange() {
        val d = LiveDraft(
            listOf(
                LiveKind.Num(0, 95),
                LiveKind.Num(1, 99999, 10),
                LiveKind.Num(0, 99999, 50),
                LiveKind.Toggle,
                LiveKind.Pick(listOf("일반", "심연"))
            ),
            listOf(90, 5, 99990, 0, 0)
        )

        d.put(0, 120)
        assertEquals(95, d[0])
        d.put(0, -10)
        assertEquals(0, d[0])
        d.step(1, -1)
        assertEquals(1, d[1])
        d.step(2, 1)
        assertEquals(99999, d[2])
        d.put(3, 5)
        assertEquals(1, d[3])
        d.put(4, 10)
        assertEquals(1, d[4])

        d.save { i, v ->
            when (i) {
                0 -> assertTrue(v in 0..95)
                1 -> assertTrue(v in 1..99999)
                2 -> assertTrue(v in 0..99999)
                3, 4 -> assertTrue(v in 0..1)
            }
        }
        assertFalse(d.dirty)
    }

    @Test
    fun returningToOriginalValueDoesNotWrite() {
        val d = LiveDraft(listOf(LiveKind.Num(0, 95)), listOf(30))
        d.step(0, 1)
        d.step(0, -1)
        assertFalse(d.dirty)
        assertEquals(0, d.save { _, _ -> error("원래 값 저장") })
    }

    @Test
    fun cancelRestoresLastSavedValues() {
        val d = LiveDraft(
            listOf(LiveKind.Num(0, 95), LiveKind.Toggle),
            listOf(30, 0)
        )
        d.put(0, 45)
        d.save { _, _ -> }
        d.put(0, 70)
        d.put(1, 1)
        d.cancel()

        assertEquals(45, d[0])
        assertEquals(0, d[1])
        assertFalse(d.dirty)
    }

    private fun placeItems(): List<LiveItem> = listOf(
        LiveItem(
            "방식", false, LiveKind.Pick(listOf("첫째", "둘째")),
            { 0 }, { _, _ -> },
            group = LiveGroup.PLACE
        ),
        LiveItem(
            "첫째 장소", false, LiveKind.Pick(listOf("가", "나", "다")),
            { 0 }, { _, _ -> },
            group = LiveGroup.PLACE,
            visible = { it[0] == 0 },
            dependsOn = 0
        ),
        LiveItem(
            "둘째 장소", false, LiveKind.Pick(listOf("라", "마", "바")),
            { 0 }, { _, _ -> },
            group = LiveGroup.PLACE,
            visible = { it[0] == 1 },
            dependsOn = 0
        )
    )

    private fun buyItems(magic: Boolean = false): List<LiveItem> = buildList {
        add(liveNum("귀환 기준", 0, 99999,
            get = { 0 }, set = { _, _ -> }))
        addLiveBuy(
            name = "시험 물건",
            keepMax = 99999,
            getOn = { false },
            setOn = { _, _ -> },
            getLess = { 0 },
            setLess = { _, _ -> },
            getKeep = { 1 },
            setKeep = { _, _ -> },
            step = 100,
            magic = magic,
            floor = { it[0] + 1 }
        )
    }

    @Test
    fun switchingModePreservesBothChoices() {
        val items = placeItems()
        val d = LiveDraft(items.map { it.kind }, listOf(0, 0, 1))

        assertTrue(d.visible(items, 1))
        assertFalse(d.visible(items, 2))
        d.put(1, 2)
        d.put(0, 1)
        assertFalse(d.visible(items, 1))
        assertTrue(d.visible(items, 2))
        assertEquals(1, d[2])

        d.put(2, 0)
        d.put(0, 0)
        assertEquals(2, d[1])
        d.put(0, 1)
        assertEquals(0, d[2])

        val writes = mutableListOf<Pair<Int, Int>>()
        assertEquals(3, d.saveItems(items, { _, _ -> true }) { i, v ->
            writes.add(i to v)
        })
        assertEquals(listOf(0 to 1, 1 to 2, 2 to 0), writes)
        assertFalse(d.dirty)
    }

    @Test
    fun cancelRestoresBothChoicesAndMode() {
        val items = placeItems()
        val d = LiveDraft(items.map { it.kind }, listOf(0, 0, 1))
        d.put(1, 2)
        d.put(0, 1)
        d.put(2, 2)
        d.cancel()

        assertEquals(0, d[0])
        assertEquals(0, d[1])
        assertEquals(1, d[2])
        assertTrue(d.visible(items, 1))
        assertFalse(d.visible(items, 2))
        assertFalse(d.dirty)
    }

    @Test
    fun hiddenBlockedChoiceDoesNotPreventSave() {
        val items = placeItems()
        val d = LiveDraft(items.map { it.kind }, listOf(0, 0, 0))
        d.put(1, 2)
        d.put(0, 1)
        d.put(2, 1)

        val writes = mutableListOf<Pair<Int, Int>>()
        val count = d.saveItems(
            items,
            allowed = { i, v -> !(i == 1 && v == 2) },
            write = { i, v -> writes.add(i to v) }
        )
        assertEquals(2, count)
        assertEquals(listOf(0 to 1, 2 to 1), writes)
    }

    @Test
    fun newlyVisibleBlockedChoicePreventsPartialSave() {
        val items = placeItems()
        val d = LiveDraft(items.map { it.kind }, listOf(1, 2, 0))
        d.put(2, 1)
        d.put(0, 0)

        val count = d.saveItems(
            items,
            allowed = { i, v -> !(i == 1 && v == 2) },
            write = { _, _ -> error("차단된 사냥터와 함께 저장됨") }
        )
        assertEquals(-1, count)
        assertTrue(d.dirty)
    }

    @Test
    fun disabledBuyHidesNumbersAndKeepsEdits() {
        val items = buyItems()
        val d = LiveDraft(items.map { it.kind }, listOf(300, 0, 5001, 10000))

        assertTrue(d.visible(items, 1))
        assertFalse(d.visible(items, 2))
        assertFalse(d.visible(items, 3))

        d.put(1, 1)
        assertTrue(d.visible(items, 2))
        assertTrue(d.visible(items, 3))
        d.put(2, 5101)
        d.put(3, 4000)
        assertTrue(d.hint(items, 3) != null)

        d.put(1, 0)
        assertFalse(d.visible(items, 2))
        assertFalse(d.visible(items, 3))
        assertTrue(d.hint(items, 3) == null)

        d.put(1, 1)
        assertEquals(5101, d[2])
        assertEquals(4000, d[3])
        assertTrue(d.hint(items, 3) != null)
    }

    @Test
    fun magicHidesNumbersEvenWhenEnabled() {
        val items = buyItems(magic = true)
        val d = LiveDraft(items.map { it.kind }, listOf(300, 1, 5001, 1))

        assertTrue(d.visible(items, 1))
        assertFalse(d.visible(items, 2))
        assertFalse(d.visible(items, 3))
        assertTrue(d.hint(items, 3) == null)
        assertTrue(items[1].name.contains("마법"))
    }

    @Test
    fun warningUsesEditedFloorWithoutChangingNumbers() {
        val items = buyItems()
        val d = LiveDraft(items.map { it.kind }, listOf(300, 1, 100, 301))

        assertTrue(d.hint(items, 3) == null)
        d.put(0, 500)
        assertTrue(d.hint(items, 3)?.contains("501") == true)
        assertEquals(100, d[2])
        assertEquals(301, d[3])

        d.put(3, 501)
        assertTrue(d.hint(items, 3) == null)
        d.put(2, 600)
        assertTrue(d.hint(items, 3)?.contains("600") == true)

        assertTrue(liveBuyHint(0, 100) != null)
        assertTrue(liveBuyHint(10, 9) != null)
        assertTrue(liveBuyHint(10, 10) == null)
        assertTrue(liveBuyHint(0, 1, 1) == null)
    }

    @Test
    fun warningDoesNotBlockChangedValues() {
        val items = buyItems()
        val d = LiveDraft(items.map { it.kind }, listOf(300, 1, 5001, 10000))
        d.put(3, 4000)

        val writes = mutableListOf<Pair<Int, Int>>()
        assertTrue(d.hint(items, 3) != null)
        assertEquals(1, d.saveItems(items, { _, _ -> true }) { i, v ->
            writes.add(i to v)
        })
        assertEquals(listOf(3 to 4000), writes)
        assertEquals(5001, d[2])
    }

    @Test
    fun largeStepsReachBothEnds() {
        val d = LiveDraft(
            listOf(
                LiveKind.Num(0, 99999, 100),
                LiveKind.Num(1, 99999, 100),
                LiveKind.Num(1, 999, 5),
                LiveKind.Num(1, 9999, 5)
            ),
            listOf(5001, 5001, 997, 9997)
        )

        d.step(0, 1)
        assertEquals(5101, d[0])
        d.step(0, 1, 10)
        assertEquals(6101, d[0])
        repeat(110) { d.step(0, 1, 10) }
        assertEquals(99999, d[0])
        repeat(110) { d.step(0, -1, 10) }
        assertEquals(0, d[0])

        repeat(60) { d.step(1, -1) }
        assertEquals(1, d[1])
        d.put(1, 99998)
        d.step(1, 1)
        assertEquals(99999, d[1])

        d.step(2, 1)
        assertEquals(999, d[2])
        d.step(3, 1)
        assertEquals(9999, d[3])
        d.put(2, 3)
        d.step(2, -1)
        assertEquals(1, d[2])
        d.put(3, 4)
        d.step(3, -1, 10)
        assertEquals(1, d[3])
    }

    @Test
    fun blockedChoicePreventsPartialSave() {
        val d = LiveDraft(
            listOf(
                LiveKind.Num(0, 95),
                LiveKind.Pick(listOf("일반", "심연"))
            ),
            listOf(30, 0)
        )
        d.put(0, 45)
        d.put(1, 1)

        val count = d.save(
            allowed = { i, v -> !(i == 1 && v == 1) },
            write = { _, _ -> error("차단된 선택과 함께 저장됨") }
        )
        assertEquals(-1, count)
        assertTrue(d.dirty)
        assertEquals(45, d[0])
        assertEquals(1, d[1])
    }
}
