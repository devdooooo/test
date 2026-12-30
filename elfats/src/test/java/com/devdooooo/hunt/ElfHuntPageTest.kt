package com.devdooooo.hunt

import android.widget.EditText
import android.widget.Switch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class ElfHuntPageTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun advancedSeconds() {
        val g = SettingsPage()
        g.tab(2)
        g.checkSeconds("상점 터치 간격", 300..10000) { Prefs(app).shopGap }
        g.checkSeconds("말하는 두루마리 이동 대기", 500..20000) { Prefs(app).talkWait }
        g.fold(g.card("고급"), "고급")
        check("상점 터치 1.234초 · 이동 대기 1.234초" in g.texts(g.card("고급")))
    }

    @Test fun soulFieldsFollowSwitch() {
        val p = Prefs(app)
        p.comboOn = false
        p.soulOn = false
        p.setKey(Spot.SOUL, Key.F5)
        val g = SettingsPage()
        g.tab(2)
        g.checkOffFields("소울 (MP 회복)", "MP 부족 기준") { Prefs(app).soulOn }
    }

    @Test fun soulWarningOpensKeysAndClears() {
        val p = Prefs(app)
        p.comboOn = false
        p.soulOn = false
        p.setKey(Spot.SOUL, Key.NONE)
        val g = SettingsPage()
        g.tab(2)
        g.checkMissingKey("소울 (MP 회복)", "소울", Spot.SOUL, Key.F5)
    }

    @Test fun oldSettingsArePresent() {
        val g = SettingsPage()
        g.tab(2)
        g.openHunt("사냥 준비")
        val stock = g.openHunt("자동 구매")
        g.tap(stock, "물건 TELE")
        val ware = g.card("창고에서 꺼내기")
        val master = g.huntSwitch(ware, "창고에서 꺼내기")
        if (!master.isChecked) master.performClick()
        ShadowLooper.idleMainLooper()
        g.openHunt("창고에서 꺼내기")
        g.checkHuntFields(
            numbers = listOf(
                "출발 HP", "회복 최대 대기", "와퍼 구매 개수", "어스 최대 대기",
                "꺼내기 기준", "MP 부족 기준", "MP 부족할 때 간격",
                "MP 여유 기준", "MP 여유 있을 때 간격", "MP 보통일 때 간격",
                "소울 사용 HP", "소울 뒤 익힐 대기", "소울 뒤 일반 힐 대기",
                "힐 MP 기준", "힐 HP 기준", "힐 간격",
                "화살이 안 줄 때 대기", "디버프 마을 최대 대기",
                "무기 확인 간격", "수리할 손상도", "귀환 화살",
                "종료까지", "사냥 최대 시간", "최대 사이클", "상점 터치 간격"
            ),
            switches = listOf(
                "출발 전 회복", "마을 정리", "자동 구매", "창고에서 꺼내기",
                "꺼내기", "어스 받기", "새해 버프", "자동 조합",
                "소울 (MP 회복)", "힐", "디버프", "무기 수리", "예약 종료"
            )
        )
        val warehouseFields = huntViews(ware).filterIsInstance<EditText>()
            .map { it.contentDescription?.toString() }
        check(warehouseFields.containsAll(listOf("꺼내기 기준", "채울 개수")))
        for (item in Stock.values()) {
            if (item != Stock.TELE || !Prefs(app).isOpen("hs_stock_TELE", false)) {
                g.tap(stock, "물건 ${item.name}")
            }
            check(Prefs(app).isOpen("hs_stock_${item.name}", false))
            val views = g.all(stock)
            val fields = views.filterIsInstance<EditText>()
                .map { it.contentDescription?.toString() }
            check(fields.containsAll(listOf("구매 기준", "채울 개수"))) { item.name }
            check(views.filterIsInstance<Switch>().any {
                it.contentDescription == "자동 구매"
            }) { item.name }
        }
    }

    @Test fun warehouseMasterRestoresChosenSlots() {
        val g = SettingsPage()
        g.tab(2)
        g.openHunt("사냥 준비")
        val c = g.card("창고에서 꺼내기")
        val master = g.huntSwitch(c, "창고에서 꺼내기")
        val first = WareSlot.FIRST
        val second = WareSlot.SECOND
        fun enabled() = WareSlot.values().filter { Prefs(app).wareOn(it) }.toSet()
        fun flip() {
            master.performClick()
            ShadowLooper.idleMainLooper()
            check(master.isChecked == Prefs(app).wareAny)
        }
        check(!master.isChecked && enabled().isEmpty())
        flip()
        check(master.isChecked && enabled() == setOf(first))
        check(first.label == "1단 가속")
        g.openHunt("창고에서 꺼내기")
        fun box(s: WareSlot) = g.all(c).single {
            it.contentDescription == "창고 ${s.name}"
        }
        g.tap(box(first), "초록 물약")
        g.tap(box(first), "F3")
        g.tap(box(first), "F8")
        g.type(box(first), "꺼내기 기준", "7")
        g.type(box(first), "채울 개수", "30")
        g.huntSwitch(box(second), "꺼내기").performClick()
        ShadowLooper.idleMainLooper()
        g.tap(box(second), "엘븐 와퍼")
        g.tap(box(second), "F3")
        g.tap(box(second), "F12")
        check(enabled() == setOf(first, second))
        flip()
        check(!master.isChecked && enabled().isEmpty())
        check("켜면 자세한 값을 정할 수 있어요." in g.texts(c))
        check(g.all(c).none { it.contentDescription == "꺼내기 기준" })
        flip()
        check(master.isChecked && enabled() == setOf(first, second))
        val p = Prefs(app)
        check(first.items[p.wareItem(first)] == Ware.GREEN)
        check(second.items[p.wareItem(second)] == Ware.WAFER)
        check(p.wareTab(first) == 3 && p.wareSlot(first) == 8)
        check(p.wareTab(second) == 3 && p.wareSlot(second) == 12)
        check(p.wareLess(first) == 7 && p.wareKeep(first) == 30)
        check(p.wareActive(first) && p.wareActive(second))
        check(g.huntSwitch(box(first), "꺼내기").isChecked)
        check(g.huntSwitch(box(second), "꺼내기").isChecked)

        // 두 번째만 사용하던 경우에도 첫 번째가 임의로 켜지지 않는다.
        g.huntSwitch(box(first), "꺼내기").performClick()
        ShadowLooper.idleMainLooper()
        check(enabled() == setOf(second))
        flip()
        check(enabled().isEmpty())
        val again = SettingsPage()
        again.tab(2)
        again.openHunt("사냥 준비")
        val restored = again.card("창고에서 꺼내기")
        val sw = again.huntSwitch(restored, "창고에서 꺼내기")
        check(!sw.isChecked)
        sw.performClick()
        ShadowLooper.idleMainLooper()
        check(sw.isChecked && enabled() == setOf(second))
    }

    @Test fun oldEventTabOpensHuntSettings() {
        val cfg = app.getSharedPreferences("cfg", 0)
        check(cfg.edit().putInt("lastTab", 5).commit())
        val g = SettingsPage()
        ShadowLooper.idleMainLooper()
        val bar = g.huntTabBar()
        check(bar.childCount == 5)
        check(g.texts(bar).none { it == "이벤트" })
        check(g.all(bar).none { it.contentDescription == "이벤트" })
        // 직접 탭을 누르기 전에 복원된 화면을 확인한다.
        check(g.card("사냥터 선택").isShown)
        check(g.card("사냥 준비").isShown)
        check(!g.card("퍼플 버튼").isShown)
        g.openHunt("사냥 준비")
        val event = g.openHunt("이벤트")
        check(g.huntSwitch(event, "새해 버프").isShown)
    }
}
