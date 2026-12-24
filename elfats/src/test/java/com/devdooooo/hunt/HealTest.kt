package com.devdooooo.hunt

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 힐 기본 80%, 켜고 끄기 (Doo 12/24) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HealTest {
    @Test fun defaults() {
        val app = RuntimeEnvironment.getApplication(); val sp = app.getSharedPreferences("cfg", 0); val p = Prefs(app)
        check(p.healHp == 80 && p.healHpOn)
        sp.edit().putInt("healHp", 60).commit(); check(p.healHp == 80)   // 예전 기본값
        sp.edit().putInt("healHp", 45).commit(); check(p.healHp == 45)   // 직접 바꾼 값
        p.healHp = 60; check(p.healHp == 60)
    }

    /** MP 80% 이상이고 HP 80% 미만일 때만, 20초 간격 (Doo 12/24) */
    @Test fun healRule() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        check(p.healNow(79, 80, 20_000) && !p.healNow(80, 80, 20_000) && !p.healNow(50, 79, 60_000) && !p.healNow(50, 95, 19_900))
        p.healSec = 5; p.healMp = 50; check(p.healNow(70, 50, 5000))
        p.healHpOn = false; check(!p.healNow(50, 95, 60_000))
        p.soulGhealSec = 3; check(p.soulHealSec == 1 && p.soulGhealSec == 3)
    }
}
