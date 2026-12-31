package com.devdooooo.hunt

import android.widget.EditText
import android.widget.Switch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class TurnHuntPageTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun advancedSeconds() {
        val g = SettingsPage()
        g.tab(2)
        g.checkSeconds("세트·버프 간격", 300..10000) { Prefs(app).buffGap }
        g.checkSeconds("방 대여 후 터치 간격", 300..10000) { Prefs(app).buyGap }
        g.checkSeconds("말하는 두루마리 이동 대기", 1000..20000) { Prefs(app).talkWait }
        g.fold(g.card("고급"), "고급")
        check("세트·버프 1.234초 · 방 대여 1.234초 · 이동 대기 1.234초" in
            g.texts(g.card("고급")))
    }

    @Test fun undeadFieldsFollowSwitch() {
        val p = Prefs(app)
        p.turnUndead = false
        p.setKey(Spot.TURN_UNDEAD, Key.F5)
        val g = SettingsPage()
        g.tab(2)
        g.checkOffFields("턴 언데드", "턴 언데드 사용 간격") {
            Prefs(app).turnUndead
        }
    }

    @Test fun undeadWarningOpensKeysAndClears() {
        val p = Prefs(app)
        p.turnUndead = false
        p.setKey(Spot.TURN_UNDEAD, Key.NONE)
        val g = SettingsPage()
        g.tab(2)
        g.checkMissingKey("턴 언데드", "턴 언데드", Spot.TURN_UNDEAD, Key.F5)
    }

    @Test fun oldSettingsArePresent() {
        val g = SettingsPage()
        g.tab(2)
        g.openHunt("사냥 준비")
        val stock = g.openHunt("자동 구매")
        g.checkHuntFields(
            numbers = listOf(
                "MP·HP 회복 제한 시간", "MP가 줄지 않을 때", "텔레포트 최대 간격",
                "턴 언데드 사용 간격", "귀환 MP", "오렌 설벽 귀환 HP",
                "최대 턴", "세트·버프 간격", "방 대여 후 터치 간격"
            ),
            switches = listOf(
                "자동 판매", "마물의 기운도 판매", "파란물약", "턴 언데드"
            )
        )
        val views = huntViews(stock)
        val fields = views.filterIsInstance<EditText>()
        check(fields.count { it.contentDescription == "구매 기준" } == 3)
        check(fields.count { it.contentDescription == "채울 개수" } == 3)
        val purchaseSwitches = views.filterIsInstance<Switch>().filter {
            it.contentDescription == "자동 구매" || it.text.toString() == "자동 구매"
        }
        check(purchaseSwitches.size == 3) { "자동 구매 스위치 ${purchaseSwitches.size}개" }
        for (name in listOf("축순", "순간이동", "귀환")) {
            g.fold(stock, name)
        }
        check(g.all(stock).filterIsInstance<EditText>()
            .count { it.contentDescription == "구매 기준" } == 3)
    }

    @Test fun undeadSecondsAndSummary() {
        val p = Prefs(app)
        p.turnUndead = true
        p.setKey(Spot.TURN_UNDEAD, Key.F5)
        val g = SettingsPage()
        g.tab(2)
        g.openHunt("사냥 중")
        val c = g.openHunt("턴 언데드")
        fun enter(raw: String, expected: Int) {
            g.type(c, "턴 언데드 사용 간격", raw)
            check(Prefs(app).undeadSpinMs == expected)
        }
        enter("0.6", 600)
        check("1범위 · 0.6초" in g.texts(c))
        enter("", 600)
        enter("0.1", 300)
        check("1범위 · 0.3초" in g.texts(c))
        enter("15", 1000)
        g.fold(c, "턴 언데드")
        check("1범위 · 1초" in g.texts(c))
    }

    @Test fun spinProfile() {
        app.getSharedPreferences("cfg", 0).edit().clear()
            .putInt("tuGapMs", 1000).putInt("undeadRange", 3).putBoolean("turnUndead", true).commit()
        val p = Prefs(app)
        check(p.turnUndead && p.undeadRing == 1 && p.undeadSpinMs == 500)
        p.undeadRing = 2
        p.undeadSpinMs = 300
        val shared = Profile.shared(p)
        check(!shared.has("tuGapMs") && !shared.has("undeadRange"))
        check(shared.getInt("undeadRing") == 2 && shared.getInt("undeadSpinMs") == 300)
        p.undeadRing = 1
        p.undeadSpinMs = 500
        check(Profile.apply(app, shared, null))
        val old = org.json.JSONObject().put("tuGapMs", 1000).put("undeadRange", 1)
        check(Profile.apply(app, old, null))
        check(Profile.apply(app, old.put("undeadRing", 3).put("undeadSpinMs", 299), null))
        check(p.undeadRing == 2 && p.undeadSpinMs == 300)
    }
}
