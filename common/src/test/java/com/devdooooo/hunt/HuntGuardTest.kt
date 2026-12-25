package com.devdooooo.hunt

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 위험할 때 귀환·텔레포트가 다른 일보다 먼저 (Doo 12/25) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HuntGuardTest {
    private fun hp(v: Int) = Reading(Zone.COMBAT, 50, v, true, true)

    @Test fun homeBeforeTele() {
        val g = HuntGuard(35, 1, DangerTele(65, 10, true)) { true }
        check(g.check(0, hp(90), false) == null)
        val u = g.check(250, hp(35), true)!!   // 공격 알림·급감이 같이 와도 귀환
        check(u.home && u.why == "HP 위험 35%")
    }

    @Test fun twoReadingsForTurn() {
        val g = HuntGuard(35, 2, DangerTele(65, 0, true)) { true }
        val r = hp(30)
        check(g.check(0, r, true) == null); check(g.check(100, r, true) == null)   // 같은 판독은 한 번으로 침, 귀환 기준 이하면 텔레포트 안 함
        check(g.check(250, hp(60), false) == null); check(g.check(500, hp(30), false) == null)   // 이어지지 않으면 다시 셈
        check(g.check(750, hp(29), false)!!.home)
    }

    @Test fun nearZero() {
        val g = HuntGuard(35, 1, DangerTele(65, 0, false)) { true }
        repeat(20) { check(g.check(it * 250L, hp(0), true) == null) }   // 0 은 사망 감시가 맡음
        check(g.check(6000, hp(2), false) == null); check(g.check(6250, hp(2), false) == null); check(g.check(6500, hp(1), false)!!.home)
    }

    @Test fun teleOnlyWhenAllowed() {
        var can = false
        val g = HuntGuard(35, 1, DangerTele(65, 0, true)) { can }
        check(g.check(0, hp(90), true) == null)
        can = true
        val u = g.check(250, hp(90), true)!!; check(!u.home && u.why == "공격 알림")
        check(g.check(500, hp(60), false) == null); check(!g.check(750, hp(60), false)!!.home)
    }
}
