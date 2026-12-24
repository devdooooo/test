package com.devdooooo.hunt

import org.junit.Test

/** 소울 1번 → n초 뒤 힐 한 번 (Doo 12/24) */
class SoulHealTest {
    @Test fun healsOnceAfterDelay() {
        val s = SoulHeal(3000, 45)
        check(!s.waiting && !s.take(10_000, 30))              // 소울을 안 썼으면 HP가 낮아도 여기서는 안 씀
        s.souled(10_000); check(s.waiting && !s.take(12_900, 70) && s.waiting)
        check(s.take(13_000, 70) && !s.waiting && !s.take(13_500, 70))
    }
    /** 기다리다 HP가 크게 떨어지면 바로 */
    @Test fun healsEarlyWhenHurt() { val s = SoulHeal(10_000, 45); s.souled(1000); check(!s.take(1500, 46) && s.take(2000, 45) && !s.waiting) }
    @Test fun zeroMeansRightAway() { val s = SoulHeal(0, 45); s.souled(1000); check(s.take(1000, 90)) }
    /** 일반 힐은 1초 간격으로 2번. 두 번째는 HP가 낮아도 간격을 지킴 */
    @Test fun plainHealTwice() {
        val s = SoulHeal(2000, 45, 2); s.souled(1000)
        check(!s.take(2900, 70) && s.take(3000, 70) && s.waiting && !s.take(3900, 30) && s.wait(3900, 500) == 100L && s.take(4000, 70))
        check(!s.waiting && !s.take(9000, 70) && s.wait(9000, 500) == 500L)
    }
}
