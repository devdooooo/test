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
        assertEquals(listOf("시간마다 귀환", "사냥 시간", "귀환 HP", "귀환 화살"),
            items.liveIndexes(LiveGroup.RETURN).map { items[it].name })
        assertEquals(listOf("예약 종료", "종료까지", "이 시간이 지나면 멈춤",
            "최대 사이클", "진동", "알림음"),
            items.liveIndexes(LiveGroup.FINISH).map { items[it].name })
        assertEquals(LiveGroup.RETURN, items[on].group)
        assertEquals(LiveGroup.RETURN, items[minutes].group)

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
        val buys = items.filter {
            it.group == LiveGroup.PREPARE && it.timing == "다음 구매"
        }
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
    fun oldItemsAndDisplayOrderRemainAvailable() {
        val p = prefs()
        p.tpMagic = false
        val items = App.liveItems(p)
        val names = items.map { it.name }
        val old = listOf(
            "귀환 HP", "HP 낮으면 텔레포트", "텔레포트 HP",
            "1초 HP 감소 텔레포트", "공격 알림 텔레포트",
            "시간마다 귀환", "사냥 시간", "예약 종료", "종료까지",
            "자동 조합", "조합", "목표", "힐", "힐 HP", "힐 MP", "힐 간격",
            "소울", "디버프 감지", "무기 손상 확인", "귀환 화살",
            "화살 멈추면 텔레포트", "던전", "사냥터", "출발 전 회복", "어스 받기"
        )
        assertTrue(names.containsAll(old))
        assertEquals(2, names.count { it == "사냥터" })
        for (s in Stock.values()) {
            val name = if (s == Stock.TP) "순간이동" else s.label
            assertTrue(names.containsAll(listOf("$name 자동 구매", "$name 미만", "$name 까지")))
        }
        assertEquals(LiveGroup.values().toSet(), items.map { it.group }.toSet())
        assertEquals(listOf(
            "자동 조합", "조합", "목표", "소울", "소울 낮은 MP", "낮은 MP 소울 간격",
            "소울 높은 MP", "높은 MP 소울 간격", "힐", "힐 HP", "힐 MP", "힐 간격",
            "HP 낮으면 텔레포트", "텔레포트 HP", "1초 HP 감소 텔레포트",
            "공격 알림 텔레포트", "화살 멈추면 텔레포트", "디버프 감지", "무기 손상 확인"
        ), items.liveIndexes(LiveGroup.HUNT).map { items[it].name })
        assertTrue(names.indexOf("힐") < names.indexOf("소울"))
    }

    @Test
    fun comboHidesNumbersWithoutLosingDraft() {
        val p = prefs()
        p.comboOn = false
        p.soulOn = true
        p.healOn = true
        p.soulLowMp = 40
        val items = App.liveItems(p)
        val d = draft(items, p)
        fun index(name: String) = items.indexOfFirst { it.name == name }.also {
            assertTrue(name, it >= 0)
        }
        val combo = index("자동 조합")
        val soul = index("소울")
        val heal = index("힐")
        val low = index("소울 낮은 MP")
        val numbers = listOf("소울 낮은 MP", "낮은 MP 소울 간격",
            "소울 높은 MP", "높은 MP 소울 간격", "힐 HP", "힐 MP", "힐 간격")
        assertTrue(d.visible(items, index("조합")))
        assertFalse(d.visible(items, index("목표")))
        for (name in numbers) assertTrue(d.visible(items, index(name)))
        d.put(low, 55)
        d.put(combo, 1)
        assertTrue(d.visible(items, index("목표")))
        assertTrue(d.visible(items, index("조합")))
        for (name in numbers) assertFalse(d.visible(items, index(name)))
        for (i in listOf(soul, heal)) {
            assertTrue(d.visible(items, i))
            assertEquals("자동 조합이 켜져 있어 쉬는 중", items[i].note(d))
            assertTrue(d.hint(items, i) == null)
        }
        d.put(combo, 0)
        assertEquals(55, d[low])
        assertTrue(d.visible(items, low))
        d.put(soul, 0)
        assertFalse(d.visible(items, low))
        assertTrue(d.visible(items, index("힐 HP")))
        assertEquals(40, p.soulLowMp)
        assertEquals(2, save(items, d, p))
        assertEquals(55, p.soulLowMp)
        assertFalse(p.soulOn)
    }

    @Test
    fun newElfValuesSaveInListOrder() {
        val p = prefs()
        p.townOn = false
        p.newYearOn = false
        p.soulLowMp = 40
        p.soulHighMp = 80
        p.soulLowSec = 10
        p.soulHighSec = 20
        p.huntMaxMin = 0
        p.maxTurns = 0
        val items = App.liveItems(p)
        val d = draft(items, p)
        val changes = mapOf(
            "마을 정리" to 1, "새해 버프" to 1,
            "소울 낮은 MP" to 45, "소울 높은 MP" to 85,
            "낮은 MP 소울 간격" to 15, "높은 MP 소울 간격" to 25,
            "이 시간이 지나면 멈춤" to 60, "최대 사이클" to 3
        )
        for ((name, value) in changes) {
            val i = items.indexOfFirst { it.name == name }
            assertTrue(name, i >= 0)
            d.put(i, value)
        }
        assertFalse(p.townOn)
        assertFalse(p.newYearOn)
        assertEquals(0, p.huntMaxMin)
        val writes = mutableListOf<Int>()
        assertEquals(changes.size, d.saveItems(items, { _, _ -> true }) { i, v ->
            writes.add(i)
            items[i].set(p, v)
        })
        assertEquals(writes.sorted(), writes)
        val saved = prefs()
        for ((name, value) in changes) {
            assertEquals(name, value, items.single { it.name == name }.get(saved))
        }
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
