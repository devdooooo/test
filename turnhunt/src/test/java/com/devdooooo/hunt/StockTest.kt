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
        val place = g.card("사냥터 설정"); g.picture(place, "1_사냥터")
        g.tap(place, "PC방 (말섬 NPC)"); check(p.pcRoom); g.tap(place, "일반 (축순이동)"); check(!p.pcRoom)
        val c = g.card("물건 개수 유지"); g.picture(c, "2_구매")
        check(g.texts(c).count { it.startsWith("예: ") } == 3 && g.texts(c).any { it == "예: 0개 남으면 100개를 사요." })
        g.type(c, "미만", "10"); check(p.scrollMin == 10 && g.texts(c).any { it == "예: 9개 남으면 91개를 사요." })
        g.type(c, "채울 개수", "5"); check(g.texts(c).any { it.contains("크거나 같게") })
        g.tap(c, "마법 (안 삼)"); check(p.tpMagic && g.texts(c).count { it == "개 미만이면" } == 2)
        g.tap(g.card("퍼플 버튼 (행동마다 누를 키)"), "F2"); check(p.slotTab == 2)
    }
}
