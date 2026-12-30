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
    @Test fun townThresholdOnlyForTimedArrows() {
        val p = Prefs(app)
        p.huntLoopOn = true
        p.huntLoopMin = 19
        p.arrowMin = 300
        p.setStLess(Stock.ARROW, 301)
        p.setStKeep(Stock.ARROW, 4300)
        check(p.townBuyLess(Stock.ARROW) == 2348)
        check(p.buyLess(Stock.ARROW) == 301 && p.arrowMin == 300)
        for (s in Stock.values().filter { it != Stock.ARROW }) {
            check(p.townBuyLess(s) == p.buyLess(s))
        }
        p.huntLoopOn = false
        check(p.townBuyLess(Stock.ARROW) == 301)
    }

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
        val place = g.openHunt("사냥터 선택")
        check(g.texts(place).containsAll(listOf("✓ 일반 · 축순", "PC방 · 오라클")) && g.texts(place).none { it.contains("필드") })
        g.tap(place, "PC방 · 오라클"); check(p.pcRoom && g.texts(place).contains("✓ PC방 · 오라클"))
        g.openHunt("사냥 준비")
        val c = g.card("자동 구매")
        check(g.texts(c).contains("화살 10000 · 회복제 100 · 축순 100 · 순간이동 100 · 귀환 20")) { "${g.texts(c)}" }
        g.fold(c, "자동 구매")
        check(g.texts(c).any { it == "5001 미만 → 10000" })
        g.tap(c, "물건 TP"); check(g.texts(c).any { it.contains("19개 남으면 81개") })
        g.type(c, "구매 기준", "50"); g.type(c, "채울 개수", "200"); check(p.stLess(Stock.TP) == 50 && p.stKeep(Stock.TP) == 200 && g.texts(c).any { it.contains("49개 남으면 151개") })
        // 칸은 [퍼플 버튼] 탭에서만 정함 (Doo 12/24)
        check(g.texts(c).none { it == "퀵슬롯 탭" || it == "단축키" })
        g.tap(c, "물건 RET"); g.tap(c, "혈맹 귀환"); check(p.retClan)
    }

    /** 누르는 칸과 개수 칸이 달랐던 사람은 누르는 칸으로. 한 번만, 다른 물건은 그대로 */
    @Test fun oldPlacesBecomeOne() {
        old("key_TELE" to "F9", "st_slot_TP" to 11, "st_slot_ARROW" to 8, "st_slot_RET" to 10)
        val p = Prefs(app); check(p.stPlace(Stock.TP) == "F1 탭 F9" && p.stPlace(Stock.ARROW) == "F1 탭 F8" && p.stPlace(Stock.RET) == "F1 탭 F10" && p.stPlace(Stock.TELE) == "F2 탭 F11")
    }

    /** 퍼플 버튼: 항목마다 접고 펼치고, 팝업 없이 바로 골라 저장. 저장된 키는 그대로 (Doo 12/24) */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun keysArePickedInPlace() {
        old("key_HEAL" to "F6", "key_SOUL" to "ESC")
        val g = SettingsPage(); g.tab(1); val p = Prefs(app); val c = g.card("퍼플 버튼")
        /** 항목을 펼쳐서 돌려줌 (이미 펼쳐져 있으면 그대로) */
        fun open(id: String): android.view.View {
            val v = g.all(c).first { it.contentDescription == "키 $id" }
            g.all(v).firstOrNull { it.contentDescription?.endsWith(", 접힘") == true }?.performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper(); return v
        }
        fun key(s: Spot) = open(s.name)
        // 처음엔 모두 접혀 이름과 지금 키만. 하나를 펼치면 먼저 펼친 것은 접힘
        check(g.texts(c).none { it == "단축키" } && g.texts(c).containsAll(listOf("축순 *", "F2 탭 F11", "귀환 주문서 (베르)", "F1 탭 F12")))
        key(Spot.HEAL); check(g.texts(c).count { it == "단축키" } == 1); key(Spot.WHET); check(g.texts(c).count { it == "단축키" } == 1 && g.texts(c).contains("F2 탭 F12"))
        g.fold(c, "숫돌 키"); check(g.texts(c).none { it == "단축키" })
        check(g.texts(key(Spot.TELEPORT)).containsAll(listOf("F2 탭 F11", "✓ F2", "✓ F11")) && g.texts(key(Spot.ATS)).contains("✓ Alt+G") && g.texts(key(Spot.INVEN)).contains("✓ Tab"))
        check(g.texts(key(Spot.SOUL)).contains("✓ ESC") && p.key(Spot.SOUL) == Key.ESC)      // 목록에 없던 키도 보이고 그대로
        check(g.texts(key(Spot.ATS)).none { it == "퀵슬롯 탭" } && "Alt+G" !in g.texts(key(Spot.HEAL)))
        g.tap(key(Spot.HEAL), "F3"); g.tap(key(Spot.HEAL), "F9"); check(p.placeText(Spot.HEAL) == "F3 탭 F9" && g.texts(key(Spot.HEAL)).contains("✓ F9"))
        g.tap(key(Spot.HEAL), "안 씀"); check(p.key(Spot.HEAL) == Key.NONE && g.texts(key(Spot.HEAL)).contains("✓ 안 씀"))
        g.tap(key(Spot.ATS), "ATS"); check(p.key(Spot.ATS) == Key.ATS)
        // 다른 것이 쓰는 칸은 바로 저장하지 않음
        g.tap(key(Spot.WHET), "F11"); check(p.key(Spot.WHET) == Key.F12 && g.texts(key(Spot.WHET)).any { it.contains("'축순'과 겹치는") })
        g.tap(key(Spot.WHET), "그대로 저장"); check(p.key(Spot.WHET) == Key.F11)
        // 누르는 칸 = 개수를 세는 칸
        g.tap(key(Spot.TELEPORT), "F5"); g.tap(key(Spot.TELEPORT), "그대로 저장"); check(p.stPlace(Stock.TELE) == "F2 탭 F5")
        // 귀환(베르)·화살·체력 회복제도 여기서. '안 씀'은 없음 (구매를 끄는 건 자동 구매에서)
        fun stock(s: Stock) = open(s.name)
        check(g.texts(stock(Stock.RET)).containsAll(listOf("귀환 주문서 (베르)", "✓ F12")) && g.texts(stock(Stock.RET)).none { it.contains("안 씀") })
        g.tap(stock(Stock.RET), "F3"); g.tap(stock(Stock.RET), "F8"); check(p.stPlace(Stock.RET) == "F3 탭 F8")
        g.tap(stock(Stock.ARROW), "F5"); check(p.stPlace(Stock.ARROW) == "F1 탭 F7" && g.texts(stock(Stock.ARROW)).any { it.contains("'체력 회복제'와 겹치는") })
        g.tap(stock(Stock.ARROW), "F10"); check(p.stPlace(Stock.ARROW) == "F1 탭 F10")
    }

    /** 50레벨부터는 일반 '버림받은 자들의 땅'만 막힘. 레벨을 모르면(0) 막지 않음 (Doo 12/23) */
    @Test fun landBlockedFrom50() {
        check(!Prefs.placeBlocked(0, 0) && !Prefs.placeBlocked(0, 49) && Prefs.placeBlocked(0, 50) && Prefs.placeBlocked(0, 55))
        check((1 until Prefs.PORTAL_DUNGEONS.size).none { Prefs.placeBlocked(it, 55) })
        val p = Prefs(app); p.portalDungeon = 1; p.lastLevel = 55
        val label = "버림받은 자들의 땅 (50레벨부터 못 들어가요)"
        val g = SettingsPage(); g.tab(2); val c = g.openHunt("사냥터 선택")
        fun row(s: SettingsPage, v: android.view.View, t: String) = s.all(v).filterIsInstance<android.widget.RadioButton>().first { it.text.toString() == t }
        check(!row(g, c, label).isEnabled && row(g, c, "버림받은 자들의 땅:심연").let { it.isEnabled && it.isChecked })
        p.lastLevel = 49
        val g2 = SettingsPage(); g2.tab(2); val c2 = g2.openHunt("사냥터 선택")
        row(g2, c2, "버림받은 자들의 땅").let { check(it.isEnabled); it.performClick() }; check(p.portalDungeon == 0)
    }

    /** 좁은 폰 + 글자를 크게 키운 폰에서도 버튼은 한 줄 */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    @Test fun buttonsStayOneLine() {
        RuntimeEnvironment.setFontScale(1.5f)
        val g = SettingsPage(); g.tab(2); val c = g.openHunt("사냥터 선택"); g.oneLine(c)
        g.openHunt("사냥 준비")
        val s = g.openHunt("자동 구매"); g.tap(s, "물건 RET"); g.oneLine(s)
        g.tab(1); val k = g.card("퍼플 버튼"); g.fold(k, "ATS 켜기/끄기 * 키"); g.oneLine(k); g.fold(k, "축순 * 키"); g.oneLine(k)
    }

    /** 펼친 상태를 기억하고, 접히면 지금 값이 보임 */
    @Test fun foldsAreRemembered() {
        val g = SettingsPage(); g.tab(2)
        g.openHunt("사냥 중")
        val c = g.card("힐")
        val summary = "MP 80% 이상 · HP 80% 미만 · 20초 간격"
        check(!g.huntOpen("힐") && summary in g.texts(c))
        check(g.texts(c).contains("▼"))
        g.fold(c, "힐")
        check(g.huntOpen("힐") && "▲" in g.texts(c))
        check(summary in g.texts(c))
        check(g.all(c).any { it.contentDescription == "힐 간격" })
        check(Prefs(app).isOpen("hs_heal", false))
        val g2 = SettingsPage(); g2.tab(2)
        check(g2.huntOpen("사냥 중") && g2.huntOpen("힐"))
        check(g2.all(g2.card("힐")).any { it.contentDescription == "힐 간격" })
        val place = g2.openHunt("사냥터 선택")
        check(Prefs(app).isOpen("hs_place", false))
        g2.fold(place, "사냥터 선택")
        check(!g2.huntOpen("사냥터 선택"))
        check("일반 · 축순 · 버림받은 자들의 땅" in g2.texts(place))
        check(!Prefs(app).isOpen("hs_place", true))
        val g3 = SettingsPage(); g3.tab(2)
        check(!g3.huntOpen("사냥터 선택"))
        check("펼치기 ▼" in g3.texts(g3.card("사냥터 선택")))
    }
}
