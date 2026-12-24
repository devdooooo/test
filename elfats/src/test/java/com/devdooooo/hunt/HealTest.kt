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
}
