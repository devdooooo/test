package com.devdooooo.hunt

import com.devdooooo.hunt.Refill.Act
import org.junit.Test

/** 출발 전 회복: 녹화 215525에서 잰 값으로 흉내 낸 캐릭터가 HP 100% · MP 90%에 닿는지 */
class RefillTest {
    private class Sim(var hp: Int, var mp: Int, val maxHp: Int = 576, val maxMp: Int = 296, val healHp: Int = 63, val soulWorks: Boolean = true) {
        var ms = 0; var minHp = hp; val acts = ArrayList<Act>()
        private var regen = 0
        fun run(r: Refill, limitMs: Int = 180_000): Boolean {
            while (ms < limitMs) {
                val a = r.next(hp * 100 / maxHp, mp * 100 / maxMp); acts += a
                when (a) {
                    Act.DONE -> return true
                    Act.SOUL -> { check(hp > 50) { "HP 부족" }; if (soulWorks) { hp -= 50; mp = minOf(maxMp, mp + 15) }; step(1250); minHp = minOf(minHp, hp) }
                    Act.HEAL -> { check(mp >= 11) { "MP 부족" }; mp -= 11; hp = minOf(maxHp, hp + healHp); step(750) }
                    Act.WAIT -> step(1000)
                }
            }
            return false
        }
        private fun step(t: Int) { ms += t; regen += t; while (regen >= 8000) { regen -= 8000; hp = minOf(maxHp, hp + 5); mp = minOf(maxMp, mp + 2) } }
    }

    @Test fun reachesTheGoal() {
        for (hp in listOf(75, 200, 400, 576)) for (mp in listOf(12, 66, 150, 266, 296)) for (heal in listOf(50, 63, 80)) {
            val s = Sim(hp, mp, healHp = heal)
            check(s.run(Refill(true, true), if (heal == 50) 400_000 else 180_000)) { "HP $hp MP $mp 힐 $heal → ${s.hp}/${s.mp}" }
            check(s.hp == 576 && s.mp * 100 / 296 >= 90)
            println("회복 HP $hp MP $mp 힐 $heal → ${s.ms / 1000}초")
        }
    }

    /** 녹화처럼 HP를 바닥까지 쓰지 않음 */
    @Test fun keepsHp() { val s = Sim(576, 30); check(s.run(Refill(true, true)) && s.minHp * 100 / 576 >= 30) { s.minHp } }

    /** 소울이 꺼져 있으면 힐만, 힐이 꺼져 있으면 소울도 안 씀 */
    @Test fun switches() {
        val a = Sim(200, 250); a.run(Refill(false, true)); check(Act.SOUL !in a.acts && Act.HEAL in a.acts && a.hp == 576)
        val b = Sim(400, 100); b.run(Refill(true, false)); check(b.acts.all { it == Act.WAIT })
        check(Refill(true, true).next(100, 90) == Act.DONE && Refill(false, false).next(100, 90) == Act.DONE)
    }

    /** 눌러도 MP가 안 오르면 5번 만에 그만둠 */
    @Test fun givesUp() { val s = Sim(576, 10, soulWorks = false); s.run(Refill(true, true)); check(s.acts.count { it == Act.SOUL } in 5..6) { s.acts.count { it == Act.SOUL } } }
}
