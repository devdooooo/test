package com.devdooooo.hunt

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 소울·힐·어스 받기 켜기/끄기 (Doo 12/24) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwitchTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /** 처음엔 모두 켜짐 = 예전 동작. 끄면 키가 있어도 안 씀 */
    @Test fun offMeansNotUsed() {
        val p = Prefs(app); p.setKey(Spot.SOUL, Key.F5); p.setKey(Spot.GHEAL, Key.F7)
        val all = listOf(Spot.SOUL, Spot.HEAL, Spot.GHEAL, Spot.PARTY)
        check(all.all { p.uses(it) })
        p.healOn = false; check(all.all { p.uses(it) } && !p.healNow(50, 95, 60_000))   // 소울 세트의 힐은 힐 옵션과 별개
        p.healOn = true; p.soulOn = false; check(!p.uses(Spot.SOUL) && p.uses(Spot.HEAL) && !p.uses(Spot.GHEAL))
        p.healOn = false; check(!p.uses(Spot.HEAL)); p.partyOn = false; check(!p.uses(Spot.PARTY) && p.uses(Spot.ATS))
        p.soulOn = true; p.setKey(Spot.SOUL, Key.NONE); check(!p.uses(Spot.SOUL))
    }

    /** 설정 화면에서 누르면 바로 저장되고 아래 칸의 한 줄 설명도 바뀜 */
    @Test fun switchesOnThePage() {
        val g = SettingsPage(); g.tab(2); val p = Prefs(app)
        g.openHunt("사냥 중")
        g.openHunt("사냥 준비")
        fun flip(t: String) {
            val sw = g.huntSwitch(g.card(t), t)
            val before = sw.isChecked
            sw.performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            check(sw.isChecked != before)
        }
        check(g.texts(g.card("소울 (MP 회복)")).any {
            it.startsWith("⚠ 소울 키 없음") && it.contains("눌러서 정하기")
        })
        flip("소울 (MP 회복)"); check(!p.soulOn && "꺼짐" in g.texts(g.card("소울 (MP 회복)")))
        flip("힐"); check(!p.healOn && "꺼짐" in g.texts(g.card("힐")))
        flip("어스 받기"); check(!p.partyOn && "꺼짐" in g.texts(g.card("어스 받기")))
        flip("힐"); check(p.healOn && "MP 80% 이상 · HP 80% 미만 · 20초 간격" in g.texts(g.card("힐")))
    }
}
