package com.devdooooo.hunt

import android.widget.CompoundButton
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class WarehouseTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun namesAndUnits() {
        check(Ware.BRAVE.units == 11)
        check(Ware.GREEN.units == 9)
        check(Ware.WAFER.units == 9)
        check(Ware.TELE.units == 15)
        check(Ware.GREEN2.units == 14)
        check(Ware.STRONG.units == 18)
        check(Ware.SPEED.units == 13)
        check(Ware.DEVIL.units == 9)
        check(Ware.TELE.tpl == "ROW_TP")
        check(WareSlot.FIRST.items == listOf(Ware.STRONG, Ware.SPEED, Ware.GREEN2, Ware.GREEN))
        check(WareSlot.SECOND.items == listOf(Ware.BRAVE, Ware.WAFER, Ware.DEVIL))
        check(WareRules.nameOk(551f))
        check(WareRules.nameOk(539f))
        check(WareRules.nameOk(563f))
        check(!WareRules.nameOk(538.9f))
        check(!WareRules.nameOk(563.1f))
        check(!WareRules.nameOk(551f + 5 * 11.25f))
    }

    /** Doo가 보낸 히림 대화창 12/26 에서 잰 자리 */
    @Test fun onlyMyWarehouse() {
        val mine = listOf(53f to 221f)
        val clan = listOf(53f to 325f, 53f to 404f)
        val finds = listOf(53f to 378f, 53f to 273f)
        check(WareRules.myFind(mine, clan, finds) == 1)
        check(WareRules.myFind(mine, emptyList(), listOf(53f to 273f)) == 0)
        // 혈맹 창고 줄만 보이거나, 어느 쪽인지 모르면 누르지 않음
        check(WareRules.myFind(mine, clan, listOf(53f to 378f)) == null)
        check(WareRules.myFind(emptyList(), clan, finds) == null)
        check(WareRules.myFind(mine + clan, clan, finds) == null)
        check(WareRules.myFind(listOf(53f to 325f), listOf(53f to 325f), finds) == null)
        check(WareRules.myFind(mine, clan, emptyList()) == null)
    }

    @Test fun scrollFromTopToBottom() {
        val ys = ArrayList<Int>()
        var y: Int? = null
        while (true) {
            val next = WareRules.nextY(y, true, 0) ?: break
            ys += next
            y = next
            check(ys.size <= 20)
        }
        check(ys == (60..540 step 30).toList() + 554)
        check(WareRules.nextY(554, true, 0) == null)
        check(WareRules.nextY(554, false, 3) == null)
        check(WareRules.nextY(540, true, 0) == 554)
    }

    @Test fun shortList() {
        check(WareRules.nextY(null, false, 0) == 60)
        check(WareRules.nextY(60, false, 1) == 90)
        check(WareRules.nextY(90, false, 2) == 120)
        check(WareRules.nextY(120, false, 3) == 554)
        check(WareRules.nextY(120, true, 0) == 150)
        check(WareRules.nextY(554, false, 4) == null)
    }

    @Test fun takeAndPresses() {
        check(WareRules.take(15, null) == 15)
        check(WareRules.take(15, 20) == 15)
        check(WareRules.take(15, 7) == 7)
        check(WareRules.take(15, 0) == 0)
        check(WareRules.take(0, 5) == 0)
        check(WareRules.presses(null, 15) == null)
        check(WareRules.presses(5, 15) == 10)
        check(WareRules.presses(20, 15) == -5)
        check(WareRules.presses(15, 15) == 0)
        check(WareRules.presses(0, 200) == 200)
        check(WareRules.presses(200, 0) == -200)
        check(WareRules.presses(0, 201) == null)
        check(WareRules.presses(201, 0) == null)
    }

    @Test fun afterWithdraw() {
        fun exact(n: Int) = SlotNum.Range(n, n, "$n")
        val unknown = SlotNum.Range(0, 0, "?", known = false)
        val unclear = SlotNum.Range(10, 19, "1*")
        check(WareRules.after(5, exact(20)) == WareRules.After.OK)
        check(WareRules.after(5, exact(5)) == WareRules.After.SAME)
        check(WareRules.after(5, exact(4)) == WareRules.After.SAME)
        check(WareRules.after(5, exact(0)) == WareRules.After.SAME)
        check(WareRules.after(0, exact(1)) == WareRules.After.OK)
        check(WareRules.after(null, exact(1)) == WareRules.After.OK)
        check(WareRules.after(null, exact(0)) == WareRules.After.SAME)
        check(WareRules.after(null, unknown) == WareRules.After.UNKNOWN)
        check(WareRules.after(5, unclear) == WareRules.After.UNKNOWN)
        check(WareRules.after(5, unknown) == WareRules.After.UNKNOWN)
    }

    @Test fun defaultsAndSave() {
        val p = Prefs(app)
        check(!p.teleWare)
        for (s in WareSlot.values()) {
            check(!p.wareOn(s))
            check(!p.wareActive(s))
            check(p.wareTab(s) == 1)
            check(p.wareSlot(s) == 0)
            check(p.wareLess(s) == 5)
            check(p.wareKeep(s) == 20)
            p.setWareOn(s, true)
            check(!p.wareActive(s))
        }
        check(WareSlot.FIRST.items[p.wareItem(WareSlot.FIRST)] == Ware.GREEN2)
        check(WareSlot.SECOND.items[p.wareItem(WareSlot.SECOND)] == Ware.BRAVE)
        val s = WareSlot.FIRST
        p.setWareItem(s, 1)
        p.setWareTab(s, 3)
        p.setWareSlot(s, 12)
        p.setWareLess(s, 8)
        p.setWareKeep(s, 35)
        p.teleWare = true
        val saved = Prefs(app)
        check(saved.wareActive(s))
        check(saved.wareItem(s) == 1)
        check(saved.wareTab(s) == 3)
        check(saved.wareSlot(s) == 12)
        check(saved.wareLess(s) == 8)
        check(saved.wareKeep(s) == 35)
        check(saved.teleWare)
        check(saved.wareSlot(WareSlot.SECOND) == 0)
        check(!saved.wareActive(WareSlot.SECOND))
        saved.setWareSlot(s, 0)
        check(!Prefs(app).wareActive(s))
        saved.setWareSlot(s, 4)
        check(saved.wareSlot(s) == 0)
        saved.setWareTab(s, 9)
        check(saved.wareTab(s) == 3)
        saved.setWareLess(s, 0)
        saved.setWareKeep(s, 10000)
        check(saved.wareLess(s) == 1)
        check(saved.wareKeep(s) == 9999)
        saved.setWareSlot(s, 5)
        saved.setWareOn(s, false)
        check(!saved.wareActive(s))
    }

    @Test fun profile() {
        val p = Prefs(app)
        val items = wareProfileItems()
        val byId = items.associateBy { it.id }
        check(byId.size == 9)
        val buttons = wareProfileButtons()
        check(buttons.size == 4)
        for (s in WareSlot.values()) {
            check(buttons["ware_tab_${s.name}"] == 1..3)
            check(buttons["ware_slot_${s.name}"] == 5..12)
            val on = byId.getValue("ware_on_${s.name}")
            val item = byId.getValue("ware_item_${s.name}")
            val less = byId.getValue("ware_less_${s.name}")
            val keep = byId.getValue("ware_keep_${s.name}")
            check(on.get(p) == 0)
            check(item.range == s.items.indices)
            check(less.range == 1..9999 && keep.range == 1..9999)
            on.set(p, 1)
            item.set(p, 1)
            less.set(p, 7)
            keep.set(p, 35)
            check(p.wareOn(s))
            check(p.wareItem(s) == 1)
            check(item.show(1) == s.items[1].label)
            check(p.wareLess(s) == 7 && p.wareKeep(s) == 35)
        }
        val tele = byId.getValue("teleWare")
        check(tele.get(p) == 0)
        tele.set(p, 1)
        check(Prefs(app).teleWare)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun settingsCard() {
        val g = SettingsPage()
        g.tab(2)
        val p = Prefs(app)
        g.openHunt("사냥 준비")
        val c = g.card("창고에서 꺼내기")
        check("꺼짐" in g.texts(c))
        val master = g.huntSwitch(c, "창고에서 꺼내기")
        check(!master.isChecked && !p.wareAny)
        master.performClick()
        ShadowLooper.idleMainLooper()
        check(master.isChecked && p.wareAny)
        check(g.texts(c).any { it.startsWith("⚠ 1단 가속 칸 없음") })
        g.openHunt("창고에서 꺼내기")
        fun box(s: WareSlot) = g.all(c).first { it.contentDescription == "창고 ${s.name}" }
        fun enable(s: WareSlot) {
            val b = box(s)
            val toggle = g.all(b).filterIsInstance<CompoundButton>().firstOrNull()
            if (toggle != null) toggle.performClick()
            else g.all(b).first { it.hasOnClickListeners() }.performClick()
            ShadowLooper.idleMainLooper()
            check(p.wareOn(s))
        }
        val first = WareSlot.FIRST
        val second = WareSlot.SECOND
        check(p.wareOn(first) && !p.wareOn(second))
        check(g.huntSwitch(box(first), "꺼내기").isChecked)
        check(!p.wareActive(first))
        check("1단 가속 칸을 골라 주세요" in g.texts(c))
        g.tap(box(first), "초록 물약")
        check(first.items[p.wareItem(first)] == Ware.GREEN)
        g.tap(box(first), "F2")
        g.tap(box(first), "F11")
        check(p.wareActive(first))
        check(p.wareTab(first) == 2 && p.wareSlot(first) == 11)
        check("'축순' 칸과 겹쳐요" in g.texts(c))
        g.tap(box(first), "F3")
        g.tap(box(first), "F8")
        check(p.wareTab(first) == 3 && p.wareSlot(first) == 8)
        check("'축순' 칸과 겹쳐요" !in g.texts(c))
        g.type(box(first), "꺼내기 기준", "7")
        g.type(box(first), "채울 개수", "30")
        check(p.wareLess(first) == 7 && p.wareKeep(first) == 30)
        enable(second)
        g.tap(box(second), "엘븐 와퍼")
        g.tap(box(second), "F3")
        g.tap(box(second), "F12")
        check(second.items[p.wareItem(second)] == Ware.WAFER)
        check(p.wareActive(second))
        check(p.wareTab(second) == 3 && p.wareSlot(second) == 12)
        val stock = g.openHunt("자동 구매")
        g.tap(stock, "물건 TELE")
        check("사는 곳" in g.texts(stock))
        check("트리아 시장 최저가로 구매해요." in g.texts(stock))
        g.tap(stock, "창고")
        check(p.teleWare && Prefs(app).teleWare)
        check("오렌 창고에서 꺼내요." in g.texts(stock))
        check(g.texts(c).any { it.contains("축순 ${p.stKeep(Stock.TELE)}") })
        g.tap(stock, "경매장")
        check(!p.teleWare && !Prefs(app).teleWare)
        check("트리아 시장 최저가로 구매해요." in g.texts(stock))
        check(g.texts(c).none { it.contains("축순 ${p.stKeep(Stock.TELE)}") })
    }
}
