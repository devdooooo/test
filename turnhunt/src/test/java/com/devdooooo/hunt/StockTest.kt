package com.devdooooo.hunt

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 물건 개수 유지 · 사냥터 버튼, 예전 설정이 그대로 이어지는지 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class StockTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun oldSwitchIsKept() {
        Prefs(app).let { check(it.tpOn && it.retOn && it.scrollMin == 1 && it.tpMin == 20 && it.retMin == 5) }
        app.getSharedPreferences("cfg", 0).edit().putBoolean("supplyOn", false).commit()
        Prefs(app).let { check(!it.tpOn && !it.retOn); it.retOn = true; check(it.retOn && !it.tpOn) }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun cards() {
        val g = SettingsPage(); g.tab(2); val p = Prefs(app)
        val place = g.card("사냥터 설정")
        g.tap(place, "PC방 (말섬 NPC)"); check(p.pcRoom); g.tap(place, "일반 (축순이동)"); check(!p.pcRoom)
        g.picture(place.parent as android.view.ViewGroup, "1_접힘") // TEMP
        val c = g.card("물건 개수 유지")
        check(g.texts(c).contains("축순 1 미만 → 100 · 순간이동 20 미만 → 100 · 귀환 5 미만 → 20")) { "${g.texts(c)}" }
        g.fold(c, "물건 개수 유지"); for (n in listOf("축순", "순간이동", "귀환")) g.fold(c, n)
        g.picture(place.parent as android.view.ViewGroup, "2_펼침") // TEMP
        check(g.texts(c).count { it.startsWith("예: ") } == 3 && g.texts(c).any { it == "예: 0개 남으면 100개를 사요." })
        g.type(c, "미만", "10"); check(p.scrollMin == 10 && g.texts(c).any { it == "예: 9개 남으면 91개를 사요." })
        g.type(c, "채울 개수", "5"); check(g.texts(c).any { it.contains("크거나 같게") })
        g.tap(c, "마법 (안 삼)"); check(p.tpMagic && g.texts(c).count { it == "개 미만이면" } == 2)
        g.tap(g.card("퍼플 버튼 (행동마다 누를 키)"), "F2"); check(p.slotTab == 2)
    }

    /** 좁은 폰 + 글자를 크게 키운 폰에서도 버튼은 한 줄 */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    @Test fun buttonsStayOneLine() {
        RuntimeEnvironment.setFontScale(1.5f)
        val g = SettingsPage(); g.tab(2); val c = g.card("사냥터 설정"); g.oneLine(c)
        g.picture(c, "9_좁은폰") // TEMP
        val s = g.card("물건 개수 유지"); g.fold(s, "물건 개수 유지"); g.fold(s, "귀환"); g.fold(s, "순간이동"); g.oneLine(s)
    }

    /** 펼친 상태를 기억하고, 접히면 지금 값이 보임 */
    @Test fun foldsAreRemembered() {
        val g = SettingsPage(); g.tab(2); val c = g.card("턴 언데드 보조")
        check(g.texts(c).contains("펼치기 ▼") && g.texts(c).contains("꺼짐"))
        g.fold(c, "턴 언데드 보조"); check(g.texts(c).contains("접기 ▲") && !g.texts(c).contains("꺼짐"))
        val g2 = SettingsPage(); g2.tab(2); check(g2.texts(g2.card("턴 언데드 보조")).contains("접기 ▲"))
        val place = g2.card("사냥터 설정"); g2.fold(place, "사냥터 설정"); check(g2.texts(place).contains("일반 (축순이동) · 버림받은 자들의 땅"))
        val g3 = SettingsPage(); g3.tab(2); check(g3.texts(g3.card("사냥터 설정")).contains("펼치기 ▼"))
    }
}
