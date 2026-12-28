package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ElfLiveItemsTest {
    private fun prefs() = Prefs(RuntimeEnvironment.getApplication())

    private fun draft(items: List<LiveItem>, p: Prefs) =
        LiveDraft(items.map { it.kind }, items.map { it.get(p) })

    private fun save(items: List<LiveItem>, d: LiveDraft, p: Prefs): Int =
        d.saveItems(
            items,
            allowed = { i, v ->
                val kind = items[i].kind
                kind !is LiveKind.Pick || kind.allowed(p, v)
            },
            write = { i, v -> items[i].set(p, v) }
        )

    @Test
    fun huntTimeDefaultsAndBounds() {
        val p = prefs()
        assertTrue(p.huntLoopOn)
        assertEquals(20, p.huntLoopMin)

        p.huntLoopMin = 0
        assertEquals(1, p.huntLoopMin)
        p.huntLoopMin = 601
        assertEquals(600, p.huntLoopMin)

        p.huntLoopOn = false
        p.huntLoopMin = 35
        val saved = prefs()
        assertFalse(saved.huntLoopOn)
        assertEquals(35, saved.huntLoopMin)
    }

    @Test
    fun huntTimeVisibilityAndSave() {
        val p = prefs()
        val items = App.liveItems(p)
        val d = draft(items, p)
        val on = items.indexOfFirst { it.name == "시간마다 귀환" }
        val minutes = items.indexOfFirst { it.name == "사냥 시간" }

        assertTrue(on >= 0)
        assertEquals(on + 1, minutes)
        assertEquals(listOf("시간마다 귀환", "사냥 시간", "예약 종료", "종료까지"),
            items.filter { it.group == LiveGroup.HUNT }.map { it.name })
        assertEquals(LiveGroup.HUNT, items[on].group)
        assertEquals(LiveGroup.HUNT, items[minutes].group)

        val kind = items[minutes].kind as LiveKind.Num
        assertEquals(1, kind.min)
        assertEquals(600, kind.max)
        assertEquals(1, kind.step)

        assertEquals(1, d[on])
        assertEquals(20, d[minutes])
        assertTrue(d.visible(items, on))
        assertTrue(d.visible(items, minutes))

        d.put(on, 0)
        assertFalse(d.visible(items, minutes))
        assertTrue(p.huntLoopOn)
        d.cancel()
        assertTrue(d.visible(items, minutes))
        assertFalse(d.dirty)

        d.put(minutes, 35)
        assertEquals(1, save(items, d, p))
        assertEquals(35, p.huntLoopMin)

        d.put(on, 0)
        assertEquals(1, save(items, d, p))
        assertFalse(p.huntLoopOn)
        assertEquals(35, p.huntLoopMin)

        val reopened = draft(items, p)
        assertFalse(reopened.visible(items, minutes))
        reopened.put(on, 1)
        assertTrue(reopened.visible(items, minutes))
        assertEquals(35, reopened[minutes])
        assertEquals(1, save(items, reopened, p))
        assertTrue(p.huntLoopOn)
    }

    @Test
    fun bothPlaceListsExistRegardlessOfInitialMode() {
        val p = prefs()
        for (pc in listOf(false, true)) {
            p.pcRoom = pc
            val items = App.liveItems(p)
            val d = draft(items, p)
            val mode = items.indexOfFirst { it.name == "던전" }
            val places = items.indices.filter { items[it].name == "사냥터" }

            assertTrue(mode >= 0)
            assertEquals(2, places.size)
            assertEquals(mode + 1, places[0])
            assertEquals(mode + 2, places[1])
            assertEquals(
                Prefs.PC_DUNGEONS.map { it.name },
                (items[places[0]].kind as LiveKind.Pick).names
            )
            assertEquals(
                Prefs.PORTAL_DUNGEONS.toList(),
                (items[places[1]].kind as LiveKind.Pick).names
            )

            assertEquals(pc, d.visible(items, places[0]))
            assertEquals(!pc, d.visible(items, places[1]))
            d.put(mode, if (pc) 0 else 1)
            assertEquals(!pc, d.visible(items, places[0]))
            assertEquals(pc, d.visible(items, places[1]))
            assertEquals(pc, p.pcRoom)
            d.cancel()
            assertEquals(pc, d.visible(items, places[0]))
            assertFalse(d.dirty)
        }
    }

    @Test
    fun savingBothPlacesKeepsPcValueAndAbyssRule() {
        val p = prefs()
        p.pcRoom = false
        p.pcDungeon = 0
        p.portalDungeon = 0
        p.huntAbyss = false

        val items = App.liveItems(p)
        val d = draft(items, p)
        val mode = items.indexOfFirst { it.name == "던전" }
        val pc = mode + 1
        val portal = mode + 2
        val pcKind = items[pc].kind as LiveKind.Pick
        val portalKind = items[portal].kind as LiveKind.Pick
        assertTrue(pcKind.names.size >= 2)
        assertTrue(portalKind.names.size >= 2)

        d.put(portal, 1)
        d.put(mode, 1)
        d.put(pc, 1)

        assertFalse(p.pcRoom)
        assertEquals(0, p.pcDungeon)
        assertEquals(0, p.portalDungeon)
        assertFalse(p.huntAbyss)

        //  저장 순서와 실제 setter의 연동을 시험함
        val writes = mutableListOf<Int>()
        val count = d.saveItems(
            items,
            allowed = { _, _ -> true },
            write = { i, v ->
                writes.add(i)
                items[i].set(p, v)
            }
        )
        assertEquals(3, count)
        assertEquals(listOf(mode, pc, portal), writes)
        assertTrue(p.pcRoom)
        assertEquals(1, p.pcDungeon)
        assertEquals(1, p.portalDungeon)
        assertTrue(p.huntAbyss)

        d.put(portal, 0)
        assertEquals(1, d.saveItems(items, { _, _ -> true }) { i, v ->
            items[i].set(p, v)
        })
        assertEquals(1, p.pcDungeon)
        assertEquals(0, p.portalDungeon)
        assertFalse(p.huntAbyss)
    }

    @Test
    fun onlyNormalPlacesUseLevelRestriction() {
        val p = prefs()
        val items = App.liveItems(p)
        val places = items.filter { it.name == "사냥터" }
        val pc = places[0].kind as LiveKind.Pick
        val portal = places[1].kind as LiveKind.Pick

        for (i in pc.names.indices) {
            assertTrue(pc.allowed(p, i))
        }
        for (i in portal.names.indices) {
            assertEquals(
                !Prefs.placeBlocked(i, p.lastLevel),
                portal.allowed(p, i)
            )
        }
    }

    @Test
    fun magicSkipsTeleportStockOnly() {
        val p = prefs()
        p.setBuyOn(Stock.TP, true)
        p.setBuyOn(Stock.RET, true)
        p.tpMagic = true
        assertFalse(p.buyOn(Stock.TP))
        assertTrue(p.buyOn(Stock.RET))
        val items = App.liveItems(p)
        val on = items.indexOfFirst { it.name == "순간이동 (마법) 자동 구매" }
        assertTrue(on >= 0)
        val d = draft(items, p)
        assertFalse(d.visible(items, on + 1))
        assertFalse(d.visible(items, on + 2))
        p.tpMagic = false
        assertTrue(p.buyOn(Stock.TP))
    }

    @Test
    fun allStockCanBeEnabledFromOff() {
        val p = prefs()
        for (s in Stock.values()) {
            p.setBuyOn(s, false)
        }

        val items = App.liveItems(p)
        val d = draft(items, p)
        val buys = items.filter { it.group == LiveGroup.BUY }
        assertEquals(Stock.values().size * 3, buys.size)

        for (s in Stock.values()) {
            val label = if (s == Stock.TP) "순간이동" else s.label
            val on = items.indexOfFirst { it.name == "$label 자동 구매" }
            assertTrue(on >= 0)
            assertTrue(d.visible(items, on))
            assertFalse(d.visible(items, on + 1))
            assertFalse(d.visible(items, on + 2))

            val less = items[on + 1].kind as LiveKind.Num
            val keep = items[on + 2].kind as LiveKind.Num
            val step = if (s == Stock.ARROW) 100 else 5
            assertEquals(0, less.min)
            assertEquals(99999, less.max)
            assertEquals(1, keep.min)
            assertEquals(if (s == Stock.ARROW) 99999 else BIUS_MAX, keep.max)
            assertEquals(step, less.step)
            assertEquals(step, keep.step)

            d.put(on, 1)
            assertTrue(d.visible(items, on + 1))
            assertTrue(d.visible(items, on + 2))
            assertFalse(p.buyOn(s))
        }

        assertEquals(Stock.values().size, save(items, d, p))
        for (s in Stock.values()) assertTrue(p.buyOn(s))
        assertTrue(p.autoBuy)
    }

    @Test
    fun arrowWarningUsesEditedReturnValue() {
        val p = prefs()
        p.arrowMin = 300
        p.setBuyOn(Stock.ARROW, true)
        p.setStLess(Stock.ARROW, 100)
        p.setStKeep(Stock.ARROW, 301)

        val items = App.liveItems(p)
        val d = draft(items, p)
        val arrow = items.indexOfFirst { it.name == "귀환 화살" }
        val keep = items.indexOfFirst { it.name == "화살 까지" }
        val less = items.indexOfFirst { it.name == "화살 미만" }

        assertTrue(d.hint(items, keep) == null)
        d.put(arrow, 500)
        assertTrue(d.hint(items, keep)?.contains("501") == true)
        assertEquals(300, p.arrowMin)
        assertEquals(100, d[less])
        assertEquals(301, d[keep])

        d.put(keep, 501)
        assertTrue(d.hint(items, keep) == null)
        assertEquals(2, save(items, d, p))
        assertEquals(500, p.arrowMin)
        assertEquals(100, p.stLess(Stock.ARROW))
        assertEquals(501, p.stKeep(Stock.ARROW))
        assertEquals(501, p.buyLess(Stock.ARROW))
    }

    @Test
    fun unrelatedSaveDoesNotRewriteOldStockValues() {
        val p = prefs()
        p.setStKeep(Stock.RED, 2000)
        p.hpReturn = 30

        val items = App.liveItems(p)
        val d = draft(items, p)
        val hp = items.indexOfFirst { it.name == "귀환 HP" }
        d.put(hp, 35)

        assertEquals(1, save(items, d, p))
        assertEquals(35, p.hpReturn)
        assertEquals(2000, p.stKeep(Stock.RED))
    }
}
