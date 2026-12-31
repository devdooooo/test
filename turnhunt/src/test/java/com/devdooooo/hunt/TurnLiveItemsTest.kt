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
class TurnLiveItemsTest {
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
        assertFalse(p.huntLoopOn)
        assertEquals(20, p.huntLoopMin)

        p.huntLoopMin = -1
        assertEquals(1, p.huntLoopMin)
        p.huntLoopMin = 999
        assertEquals(600, p.huntLoopMin)

        p.huntLoopOn = true
        p.huntLoopMin = 45
        val saved = prefs()
        assertTrue(saved.huntLoopOn)
        assertEquals(45, saved.huntLoopMin)
    }

    @Test
    fun huntTimeVisibilityAndSave() {
        val p = prefs()
        p.huntLoopOn = false
        val items = App.liveItems(p)
        val d = draft(items, p)
        val on = items.indexOfFirst { it.name == "시간마다 귀환" }
        val minutes = items.indexOfFirst { it.name == "사냥 시간" }

        assertTrue(on >= 0)
        assertEquals(on + 1, minutes)
        assertEquals(listOf("시간마다 귀환", "사냥 시간", "귀환 MP", "귀환 HP"),
            items.liveIndexes(LiveGroup.RETURN).map { items[it].name })
        assertEquals(LiveGroup.RETURN, items[on].group)
        assertEquals(LiveGroup.RETURN, items[minutes].group)

        val kind = items[minutes].kind as LiveKind.Num
        assertEquals(1, kind.min)
        assertEquals(600, kind.max)
        assertEquals(1, kind.step)

        assertEquals(0, d[on])
        assertEquals(20, d[minutes])
        assertTrue(d.visible(items, on))
        assertFalse(d.visible(items, minutes))

        d.put(on, 1)
        assertTrue(d.visible(items, minutes))
        assertFalse(p.huntLoopOn)
        d.put(minutes, 45)
        assertEquals(2, save(items, d, p))
        assertTrue(p.huntLoopOn)
        assertEquals(45, p.huntLoopMin)

        d.put(on, 0)
        assertFalse(d.visible(items, minutes))
        d.cancel()
        assertTrue(d.visible(items, minutes))
        assertFalse(d.dirty)

        d.put(on, 0)
        assertEquals(1, save(items, d, p))
        assertFalse(p.huntLoopOn)
        assertEquals(45, p.huntLoopMin)

        val reopened = draft(items, p)
        assertFalse(reopened.visible(items, minutes))
        reopened.put(on, 1)
        assertTrue(reopened.visible(items, minutes))
        assertEquals(45, reopened[minutes])
    }

    @Test
    fun eachModeKeepsItsOwnPlace() {
        val p = prefs()
        p.pcRoom = false
        p.huntAbyss = false
        assertEquals(0, p.portalDungeon)
        assertEquals(0, p.pcDungeon)
        val items = App.liveItems(p)
        val d = draft(items, p)
        val mode = items.indexOfFirst { it.name == "던전" }
        val pc = mode + 1
        val portal = mode + 2
        assertTrue(mode >= 0)
        assertEquals(2, items.count { it.name == "사냥터" })
        assertEquals("사냥터", items[pc].name)
        assertEquals("사냥터", items[portal].name)
        assertEquals(mode, items[pc].dependsOn)
        assertEquals(mode, items[portal].dependsOn)
        assertEquals(listOf("일반 · 축순", "PC방 · 오라클"), (items[mode].kind as LiveKind.Pick).names)
        val pcPick = items[pc].kind as LiveKind.Pick
        val portalPick = items[portal].kind as LiveKind.Pick
        assertEquals(5, pcPick.names.size)
        assertEquals(5, portalPick.names.size)
        assertEquals(HuntPlaces.PC.map { it.name }, pcPick.names)
        assertEquals(HuntPlaces.PORTAL, portalPick.names)
        assertTrue(d.visible(items, portal))
        assertFalse(d.visible(items, pc))
        d.put(portal, 3)
        assertEquals(1, save(items, d, p))
        assertEquals(3, p.portalDungeon)
        assertEquals(0, p.pcDungeon)

        val next = draft(items, p)
        next.put(mode, 1)
        assertTrue(next.visible(items, pc))
        assertFalse(next.visible(items, portal))
        next.put(pc, 4)
        assertEquals(2, save(items, next, p))
        assertTrue(p.pcRoom)
        assertEquals(4, prefs().pcDungeon)
        assertEquals(3, prefs().portalDungeon)
        assertFalse(p.huntAbyss)

        val back = draft(items, p)
        back.put(mode, 0)
        assertEquals(3, back[portal])
        assertEquals(4, back[pc])
        assertTrue(back.visible(items, portal))
        assertFalse(back.visible(items, pc))
        assertEquals(1, save(items, back, p))
        assertFalse(p.pcRoom)
        assertEquals(4, p.pcDungeon)
    }

    @Test
    fun oldAbyssAppliesToBothPlaces() {
        val p = prefs()
        p.huntAbyss = true
        assertEquals(1, prefs().portalDungeon)
        assertEquals(1, prefs().pcDungeon)
        p.portalDungeon = 2
        assertEquals(1, prefs().pcDungeon)
        assertTrue(p.huntAbyss)
        p.pcDungeon = 3
        assertEquals(2, prefs().portalDungeon)
        assertEquals(3, prefs().pcDungeon)
        assertTrue(p.huntAbyss)
    }

    @Test
    fun dungeonBoundsAndLevelLimit() {
        val p = prefs()
        assertEquals(0, p.lastLevel)
        p.portalDungeon = -1
        p.pcDungeon = 5
        assertEquals(0, prefs().portalDungeon)
        assertEquals(4, prefs().pcDungeon)
        val items = App.liveItems(p)
        val mode = items.indexOfFirst { it.name == "던전" }
        val pc = items[mode + 1].kind as LiveKind.Pick
        val portal = items[mode + 2].kind as LiveKind.Pick
        p.lastLevel = 49
        assertTrue(portal.allowed(p, 0))
        p.lastLevel = 50
        assertEquals(50, prefs().lastLevel)
        assertFalse(portal.allowed(p, 0))
        assertTrue(pc.allowed(p, 0))
        assertTrue(portal.allowed(p, 1))
    }

    @Test
    fun turnUndeadIsInHuntGroup() {
        val item = App.liveItems(prefs()).single { it.name == "턴 언데드" }
        assertEquals(LiveGroup.HUNT, LiveGroup.values()[2])
        assertEquals(LiveGroup.HUNT, item.group)
        assertEquals("사냥 중", item.group.title)
        assertTrue(item.now)
    }

    @Test
    fun turnGapShowsSecondsAndSavesMilliseconds() {
        val p = prefs()
        p.turnUndead = false
        p.undeadSpinMs = 500
        p.maxTurns = 0
        val items = App.liveItems(p)
        val d = draft(items, p)
        val on = items.indexOfFirst { it.name == "턴 언데드" }
        val ring = items.indexOfFirst { it.name == "턴 언데드 범위" }
        assertFalse(d.visible(items, ring))
        val gap = items.indexOfFirst { it.name == "턴 언데드 간격" }
        val turns = items.indexOfFirst { it.name == "최대 턴" }
        assertTrue(on >= 0 && gap >= 0 && turns >= 0)
        val kind = items[gap].kind as LiveKind.Num
        assertEquals(300, kind.min)
        assertEquals(1000, kind.max)
        assertEquals(100, kind.step)
        assertFalse(d.visible(items, gap))
        d.put(on, 1)
        assertTrue(d.visible(items, gap))
        assertTrue(d.visible(items, ring))
        d.put(ring, 1)
        d.step(gap, 1)
        assertEquals(600, d[gap])
        assertEquals("${msToSec(600)}초", kind.display(d[gap]))
        d.put(on, 0)
        assertFalse(d.visible(items, gap))
        d.put(on, 1)
        assertEquals(600, d[gap])
        assertEquals("무제한", (items[turns].kind as LiveKind.Num).display(0))
        d.put(turns, 4)
        assertFalse(p.turnUndead)
        assertEquals(500, p.undeadSpinMs)
        assertEquals(0, p.maxTurns)
        assertEquals(4, save(items, d, p))
        assertEquals(2, p.undeadRing)
        assertTrue(p.turnUndead)
        assertEquals(600, p.undeadSpinMs)
        assertEquals(4, p.maxTurns)
    }

    @Test
    fun oldItemsAndSectionOrderRemainAvailable() {
        val p = prefs()
        p.tpMagic = false
        val items = App.liveItems(p)
        val names = items.map { it.name }
        assertTrue(names.containsAll(listOf(
            "귀환 HP", "HP 낮으면 텔레포트", "텔레포트 HP",
            "1초 HP 감소 텔레포트", "공격 알림 텔레포트",
            "시간마다 귀환", "사냥 시간", "귀환 MP", "MP 안 줄면 텔레포트",
            "텔레포트 최대 간격", "턴 언데드", "던전", "사냥터",
            "출발 MP", "파란물약", "날빠 판매"
        )))
        assertEquals(2, names.count { it == "사냥터" })
        for (name in listOf("축순", "순간이동", "귀환 주문서")) {
            assertTrue(names.containsAll(listOf("$name 자동 구매", "$name 미만", "$name 까지")))
        }
        assertEquals(LiveGroup.values().toSet(), items.map { it.group }.toSet())
        assertEquals(listOf(
            "HP 낮으면 텔레포트", "텔레포트 HP", "1초 HP 감소 텔레포트",
            "공격 알림 텔레포트", "MP 안 줄면 텔레포트", "텔레포트 최대 간격",
            "턴 언데드", "턴 언데드 범위", "턴 언데드 간격"
        ), items.liveIndexes(LiveGroup.HUNT).map { items[it].name })
        assertEquals(listOf(
            "사망 후 재개", "사망 후 대기", "비상 귀환 후 재개",
            "문제 생기면 귀환 후 재개", "다시 접속"
        ), items.liveIndexes(LiveGroup.TROUBLE).map { items[it].name })
        assertEquals(listOf("최대 턴", "진동", "알림음"),
            items.liveIndexes(LiveGroup.FINISH).map { items[it].name })
    }

    @Test
    fun deathResumeDefaultsToTrue() {
        assertEquals(true, prefs().deathResume)
    }

    @Test
    fun deathWaitDefaultsToTenAndKeepsSavedValue() {
        val p = prefs()
        assertEquals(10, p.deathWaitMin)
        p.deathWaitMin = 15
        assertEquals(15, prefs().deathWaitMin)
    }

    @Test
    fun allPurchasesCanBeEnabledAndSaved() {
        val p = prefs()
        p.autoBuy = false
        p.tpOn = false
        p.tpMagic = false
        p.retOn = false
        p.scrollMin = 1
        p.buyCount = 100
        p.tpMin = 20
        p.tpKeep = 100
        p.retMin = 5
        p.retKeep = 20

        val items = App.liveItems(p)
        val d = draft(items, p)
        val names = listOf("축순", "순간이동", "귀환 주문서")
        assertEquals(9, items.count {
            it.group == LiveGroup.PREPARE && it.timing == "다음 구매"
        })

        for (name in names) {
            val on = items.indexOfFirst { it.name == "$name 자동 구매" }
            assertTrue(on >= 0)
            assertTrue(d.visible(items, on))
            assertFalse(d.visible(items, on + 1))
            assertFalse(d.visible(items, on + 2))

            val less = items[on + 1].kind as LiveKind.Num
            val keep = items[on + 2].kind as LiveKind.Num
            assertEquals(0, less.min)
            assertEquals(99999, less.max)
            assertEquals(1, keep.min)
            assertEquals(if (name == "축순") 9999 else BIUS_MAX, keep.max)
            assertEquals(5, less.step)
            assertEquals(5, keep.step)

            d.put(on, 1)
            assertTrue(d.visible(items, on + 1))
            assertTrue(d.visible(items, on + 2))
            d.put(on + 1, 31)
            d.put(on + 2, 126)
        }

        assertFalse(p.autoBuy)
        assertFalse(p.tpOn)
        assertFalse(p.retOn)
        assertEquals(9, save(items, d, p))

        assertTrue(p.autoBuy)
        assertTrue(p.tpOn)
        assertTrue(p.retOn)
        assertEquals(31, p.scrollMin)
        assertEquals(126, p.buyCount)
        assertEquals(31, p.tpMin)
        assertEquals(126, p.tpKeep)
        assertEquals(31, p.retMin)
        assertEquals(126, p.retKeep)
    }

    @Test
    fun teleportMagicKeepsNumbersHidden() {
        val p = prefs()
        p.tpMagic = true
        p.tpOn = true
        p.tpMin = 35
        p.tpKeep = 120

        val items = App.liveItems(p)
        val d = draft(items, p)
        val on = items.indexOfFirst { it.name == "순간이동 (마법) 자동 구매" }

        assertTrue(on >= 0)
        assertTrue(d.visible(items, on))
        assertFalse(d.visible(items, on + 1))
        assertFalse(d.visible(items, on + 2))
        assertTrue(d.hint(items, on + 2) == null)

        d.put(on, 0)
        assertFalse(d.visible(items, on + 1))
        assertFalse(d.visible(items, on + 2))
        assertEquals(1, save(items, d, p))
        assertFalse(p.tpOn)
        assertTrue(p.tpMagic)
        assertEquals(35, p.tpMin)
        assertEquals(120, p.tpKeep)

        d.put(on, 1)
        assertFalse(d.visible(items, on + 1))
        assertFalse(d.visible(items, on + 2))
    }

    @Test
    fun invalidKeepShowsWarningWithoutChangingLess() {
        val p = prefs()
        p.retOn = true
        p.retMin = 25
        p.retKeep = 100

        val items = App.liveItems(p)
        val d = draft(items, p)
        val less = items.indexOfFirst { it.name == "귀환 주문서 미만" }
        val keep = items.indexOfFirst { it.name == "귀환 주문서 까지" }

        d.put(keep, 20)
        assertTrue(d.hint(items, keep)?.contains("25") == true)
        assertEquals(25, d[less])
        assertEquals(20, d[keep])
        assertEquals(100, p.retKeep)

        d.put(keep, 25)
        assertTrue(d.hint(items, keep) == null)
        d.put(less, 0)
        assertTrue(d.hint(items, keep)?.contains("0") == true)
    }

    @Test
    fun unrelatedSavePreservesHiddenPurchaseValues() {
        val p = prefs()
        p.tpMagic = true
        p.tpKeep = 1500
        p.hpReturn = 30

        val items = App.liveItems(p)
        val d = draft(items, p)
        val hp = items.indexOfFirst { it.name == "귀환 HP" }
        d.put(hp, 40)

        assertEquals(1, save(items, d, p))
        assertEquals(40, p.hpReturn)
        assertEquals(1500, p.tpKeep)
    }
}
