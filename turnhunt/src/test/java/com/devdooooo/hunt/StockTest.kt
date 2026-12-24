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
        val place = g.card("사냥터")
        g.tap(place, "PC방 · 오라클"); check(p.pcRoom); g.tap(place, "일반 · 축순"); check(!p.pcRoom)
        val c = g.card("자동 구매")
        check(g.texts(c).contains("축순 100 · 순간이동 100 · 귀환 20")) { "${g.texts(c)}" }
        g.fold(c, "자동 구매"); for (n in listOf("축순", "순간이동", "귀환")) g.fold(c, n)
        check(g.texts(c).count { it.endsWith("개 구매") } == 3 && g.texts(c).any { it == "0개 남으면 100개 구매" })
        g.type(c, "구매 기준", "10"); check(p.scrollMin == 10 && g.texts(c).any { it == "9개 남으면 91개 구매" })
        g.type(c, "채울 개수", "5"); check(g.texts(c).any { it.contains("이상으로") })
        g.tap(c, "마법"); check(p.tpMagic && g.texts(c).count { it == "개 미만" } == 2)
        // 퍼플 버튼: 접기 없이 바로 고르기 (Doo 12/24)
        g.tab(1); val k = g.card("퍼플 버튼")
        fun key(s: Spot) = g.all(k).first { it.contentDescription == "키 ${s.name}" }
        g.tap(k, "F2"); check(p.slotTab == 2 && g.texts(k).none { it.contains("접기") })
        check(g.texts(key(Spot.ATS)).contains("✓ Alt+G") && g.texts(key(Spot.INN_KEY)).contains("✓ F10") && g.texts(key(Spot.BUFF1)).contains("✓ 안 씀"))
        g.tap(key(Spot.BER), "F8"); g.tap(key(Spot.RETURN), "안 씀"); check(p.key(Spot.BER) == Key.F8 && p.key(Spot.RETURN) == Key.NONE && p.key(Spot.TALK_SCROLL) == Key.F8)
    }

    /** 좁은 폰 + 글자를 크게 키운 폰에서도 버튼은 한 줄 */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    @Test fun buttonsStayOneLine() {
        RuntimeEnvironment.setFontScale(1.5f)
        val g = SettingsPage(); g.tab(2); val c = g.card("사냥터"); g.oneLine(c)
        val s = g.card("자동 구매"); g.fold(s, "자동 구매"); g.fold(s, "귀환"); g.fold(s, "순간이동"); g.oneLine(s)
        g.tab(1); g.oneLine(g.card("퍼플 버튼"))
    }

    /** 펼친 상태를 기억하고, 접히면 지금 값이 보임 */
    @Test fun foldsAreRemembered() {
        val g = SettingsPage(); g.tab(2); val c = g.card("턴 언데드")
        check(g.texts(c).contains("펼치기 ▼") && g.texts(c).contains("꺼짐"))
        g.fold(c, "턴 언데드"); check(g.texts(c).contains("접기 ▲") && !g.texts(c).contains("꺼짐"))
        val g2 = SettingsPage(); g2.tab(2); check(g2.texts(g2.card("턴 언데드")).contains("접기 ▲"))
        val place = g2.card("사냥터"); g2.fold(place, "사냥터"); check(g2.texts(place).contains("일반 · 축순 · 버림받은 자들의 땅"))
        val g3 = SettingsPage(); g3.tab(2); check(g3.texts(g3.card("사냥터")).contains("펼치기 ▼"))
    }
}
