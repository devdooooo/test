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
        val place = g.openHunt("사냥터 선택")
        g.tap(place, "PC방 · 오라클"); check(p.pcRoom); g.tap(place, "일반 · 축순"); check(!p.pcRoom)
        g.openHunt("사냥 준비")
        val c = g.card("자동 구매")
        check(g.texts(c).contains("축순 100 · 순간이동 100 · 귀환 20")) { "${g.texts(c)}" }
        g.fold(c, "자동 구매"); for (n in listOf("축순", "순간이동", "귀환")) g.fold(c, n)
        check(g.texts(c).count { it.endsWith("개 구매") } == 3 && g.texts(c).any { it == "0개 남으면 100개 구매" })
        g.type(c, "구매 기준", "10"); check(p.scrollMin == 10 && g.texts(c).any { it == "9개 남으면 91개 구매" })
        g.type(c, "채울 개수", "5"); check(g.texts(c).any { it.contains("이상으로") })
        g.tap(c, "마법"); check(p.tpMagic && g.texts(c).count { it == "개 미만" } == 2)
        g.tab(1)
        val purple = g.card("퍼플 버튼")
        if (g.all(purple).any { it.contentDescription == "퍼플 버튼, 접힘" }) {
            g.fold(purple, "퍼플 버튼")
        }
        g.tap(purple, "F2"); check(p.slotTab == 2)
    }

    /** 일반과 PC방은 사냥터 5곳을 각각 보여 주고 선택한 장소도 따로 기억함 */
    @Test fun huntingPlaceCard() {
        val p = Prefs(app)
        p.lastLevel = 49
        val g = SettingsPage(); g.tab(2); val c = g.openHunt("사냥터 선택")
        fun rows() = g.all(c).filterIsInstance<android.widget.RadioButton>().filter {
            it.text.toString() !in listOf("PC방 · 오라클", "일반 · 축순") && it.isShown
        }
        fun places() = rows().also { r ->
            check(r.size == 5) { "${r.map { it.text }}" }
            check(r.all { it.isEnabled })
            check(r.count { it.isChecked } == 1)
        }
        g.tap(c, "일반 · 축순"); check(!p.pcRoom)
        val normal = places()[1].text.toString()
        places()[1].performClick()
        check(places().single { it.isChecked }.text.toString() == normal)
        g.tap(c, "PC방 · 오라클"); check(p.pcRoom)
        val pc = places()[2].text.toString()
        places()[2].performClick()
        check(places().single { it.isChecked }.text.toString() == pc)
        g.tap(c, "일반 · 축순"); check(!p.pcRoom)
        check(places().single { it.isChecked }.text.toString() == normal)
        g.tap(c, "PC방 · 오라클"); check(p.pcRoom)
        check(places().single { it.isChecked }.text.toString() == pc)
    }

    /** 50레벨부터 일반의 버림받은 자들의 땅만 막히고 PC방은 들어갈 수 있음 */
    @Test fun huntingPlaceBlockedFrom50() {
        val p = Prefs(app)
        p.lastLevel = 50
        val land = "버림받은 자들의 땅"
        val blocked = "버림받은 자들의 땅 (50레벨부터 못 들어가요)"
        val g = SettingsPage(); g.tab(2); val c = g.openHunt("사냥터 선택")
        fun rows() = g.all(c).filterIsInstance<android.widget.RadioButton>().filter {
            it.text.toString() !in listOf("PC방 · 오라클", "일반 · 축순") && it.isShown
        }
        g.tap(c, "일반 · 축순"); check(!p.pcRoom)
        val normal = rows()
        check(normal.size == 5) { "${normal.map { it.text }}" }
        check(normal.single { !it.isEnabled }.text.toString() == blocked)
        check(normal.none { it.text.toString() == land })
        g.tap(c, "PC방 · 오라클"); check(p.pcRoom)
        val pc = rows()
        check(pc.size == 5) { "${pc.map { it.text }}" }
        check(pc.all { it.isEnabled })
        check(pc.none { it.text.toString() == blocked })
        pc.single { it.text.toString() == land }.performClick()
        check(rows().single { it.isChecked }.text.toString() == land)
        g.tap(c, "일반 · 축순")
        check(rows().single { !it.isEnabled }.text.toString() == blocked)
    }

    /** 좁은 폰 + 글자를 크게 키운 폰에서도 버튼은 한 줄 */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    @Test fun buttonsStayOneLine() {
        RuntimeEnvironment.setFontScale(1.5f)
        val g = SettingsPage(); g.tab(2); val c = g.openHunt("사냥터 선택"); g.oneLine(c)
        g.openHunt("사냥 준비")
        val s = g.openHunt("자동 구매"); g.fold(s, "귀환"); g.fold(s, "순간이동"); g.oneLine(s)
    }

    /** 펼친 상태를 기억하고, 접히면 지금 값이 보임 */
    @Test fun foldsAreRemembered() {
        val g = SettingsPage(); g.tab(2)
        g.openHunt("사냥 중")
        val c = g.card("턴 언데드")
        check(!g.huntOpen("턴 언데드") && "꺼짐" in g.texts(c))
        check("▼" in g.texts(c))
        g.fold(c, "턴 언데드")
        check(g.huntOpen("턴 언데드") && "▲" in g.texts(c))
        check("꺼짐" in g.texts(c))
        check("켜면 자세한 값을 정할 수 있어요." in g.texts(c))
        check(Prefs(app).isOpen("hs_turn_undead", false))
        val g2 = SettingsPage(); g2.tab(2)
        check(g2.huntOpen("사냥 중") && g2.huntOpen("턴 언데드"))
        check("켜면 자세한 값을 정할 수 있어요." in g2.texts(g2.card("턴 언데드")))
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

    /** 파란물약 카드: 기본 꺼짐, 켜면 탭과 단축키가 보임. '퍼플 버튼' 카드에는 따로 안 나옴 */
    @Test fun bluePotionCard() {
        val g = SettingsPage(); g.tab(2); val p = Prefs(app)
        g.openHunt("사냥 준비")
        val c = g.card("파란물약")
        val sw = g.huntSwitch(c, "파란물약")
        check(!p.potionOn && !sw.isChecked && "꺼짐" in g.texts(c))
        g.openHunt("파란물약")
        check("켜면 자세한 값을 정할 수 있어요." in g.texts(c))
        check("퀵슬롯 탭" !in g.texts(c) && "F10" !in g.texts(c))
        sw.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        check(p.potionOn && sw.isChecked)
        check("퀵슬롯 탭" in g.texts(c) && "F10" in g.texts(c))
        g.tap(c, "F2"); check(p.potionTab == 2 && p.slotTab == 1)
        g.fold(c, "파란물약")
        check("F2 탭 · F10" in g.texts(c)) { "${g.texts(c)}" }
        g.tab(1)
        val purple = g.card("퍼플 버튼")
        check(huntViews(purple).filterIsInstance<android.widget.TextView>()
            .none { it.text.toString() == "파란물약" })
    }
}
