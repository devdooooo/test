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
    private fun old(vararg kv: Pair<String, Any>) = app.getSharedPreferences("cfg", 0).edit().apply {
        for ((k, v) in kv) when (v) { is Int -> putInt(k, v); is Boolean -> putBoolean(k, v); else -> putString(k, v as String) }
    }.commit()

    /** '이하' → '미만': 사는 때가 같음 */
    @Test fun sameMomentAsBefore() {
        val want = mapOf(Stock.ARROW to 5001, Stock.RED to 100, Stock.TELE to 11, Stock.TP to 20, Stock.RET to 20)
        check(Stock.values().associateWith { Prefs(app).buyLess(it) } == want)
        old("st_min_TELE" to 30, "arrowMin" to 6000, "buyCount" to 70, "autoBuy" to false, "on_BUY_RED" to false)
        val p = Prefs(app)
        check(p.stLess(Stock.TELE) == 31 && p.stKeep(Stock.TELE) == 70 && p.buyLess(Stock.ARROW) == 6001 && p.stLess(Stock.ARROW) == 5001)
        check(!p.buyOn(Stock.TELE) && !p.buyOn(Stock.RED) && p.buyOn(Stock.TP))
        p.setBuyOn(Stock.TELE, true); p.setStLess(Stock.TELE, 5); check(p.buyOn(Stock.TELE) && Prefs(app).stLess(Stock.TELE) == 5)
    }

    @Test fun fieldBecomesGeneral() {
        old("huntMode" to 1, "portalDungeon" to 3)
        val p = Prefs(app); check(!p.pcRoom && p.portalDungeon == 3 && p.fieldNotice)
        p.fieldNotice = false; check(!Prefs(app).fieldNotice)
        old("huntMode" to 2, "generalField" to true); check(Prefs(app).let { it.pcRoom && !it.fieldNotice })
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun cards() {
        val g = SettingsPage(); g.tab(2); val p = Prefs(app)
        val place = g.card("사냥터 설정")
        check(g.texts(place).containsAll(listOf("✓ 일반 (축순이동)", "PC방 (말섬 NPC)")) && g.texts(place).none { it.contains("필드") })
        g.tap(place, "PC방 (말섬 NPC)"); check(p.pcRoom && g.texts(place).contains("✓ PC방 (말섬 NPC)"))
        val c = g.card("물건 개수 유지")
        check(g.texts(c).contains("화살 5001 미만 → 10000 · 뚱빨 100 미만 → 100 · 축순 11 미만 → 100 · 순간이동 20 미만 → 100 · 귀환 20 미만 → 20")) { "${g.texts(c)}" }
        g.picture(place.parent as android.view.ViewGroup, "1_접힘") // TEMP
        g.fold(c, "물건 개수 유지")
        check(g.texts(c).any { it.contains("F1 탭 F7 · 5001 미만 → 10000") })
        g.picture(place.parent as android.view.ViewGroup, "2_펼침") // TEMP
        g.tap(c, "물건 TP"); check(g.texts(c).any { it.contains("19개 남으면 81개") })
        g.type(c, "미만", "50"); g.type(c, "채울 개수", "200"); check(p.stLess(Stock.TP) == 50 && p.stKeep(Stock.TP) == 200 && g.texts(c).any { it.contains("49개 남으면 151개") })
        g.tap(c, "F3"); g.tap(c, "F6"); check(p.stPlace(Stock.TP) == "F3 탭 F6" && p.placeText(Spot.TELE) == "F3 탭 F6")
        // 다른 물건이 쓰는 칸은 바로 저장하지 않음
        g.tap(c, "F2"); g.tap(c, "F11"); check(p.stPlace(Stock.TP) == "F2 탭 F6" && g.texts(c).any { it.contains("이미 '축순'") })
        g.tap(c, "F8"); check(p.stPlace(Stock.TP) == "F2 탭 F8" && g.texts(c).none { it.contains("이미 '") })
        g.tap(c, "물건 RET"); g.tap(c, "혈맹 귀환"); check(p.retClan)
    }

    /** 좁은 폰 + 글자를 크게 키운 폰에서도 버튼은 한 줄 */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    @Test fun buttonsStayOneLine() {
        RuntimeEnvironment.setFontScale(1.5f)
        val g = SettingsPage(); g.tab(2); val c = g.card("사냥터 설정"); g.oneLine(c)
        g.picture(c, "9_좁은폰") // TEMP
        val s = g.card("물건 개수 유지"); g.fold(s, "물건 개수 유지"); g.tap(s, "물건 RET"); g.oneLine(s)
    }

    /** 펼친 상태를 기억하고, 접히면 지금 값이 보임 */
    @Test fun foldsAreRemembered() {
        val g = SettingsPage(); g.tab(2); val c = g.card("힐")
        check(g.texts(c).contains("펼치기 ▼") && g.texts(c).contains("HP 60% 이하 · MP 넉넉할 때 켜짐"))
        g.fold(c, "힐"); check(g.texts(c).contains("접기 ▲") && !g.texts(c).contains("HP 60% 이하 · MP 넉넉할 때 켜짐"))
        val g2 = SettingsPage(); g2.tab(2); check(g2.texts(g2.card("힐")).contains("접기 ▲"))
        val place = g2.card("사냥터 설정"); g2.fold(place, "사냥터 설정"); check(g2.texts(place).contains("일반 (축순이동) · 버림받은 자들의 땅"))
        val g3 = SettingsPage(); g3.tab(2); check(g3.texts(g3.card("사냥터 설정")).contains("펼치기 ▼"))
    }
}
