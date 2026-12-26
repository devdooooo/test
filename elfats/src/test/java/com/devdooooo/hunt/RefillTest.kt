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

    @Test fun finishStaysOn() {
        val r = Refill(true, true, 100, 100, finish = true)
        check(r.next(90, 98) == Act.HEAL)
        check(r.next(100, 94) == Act.WAIT)
        check(r.next(100, 99) == Act.WAIT)
        check(r.next(89, 94) == Act.HEAL)
        check(r.next(100, 100) == Act.DONE)

        val normal = Refill(true, true, 100, 100)
        check(normal.next(90, 98) == Act.HEAL)
        check(normal.next(100, 94) == Act.SOUL)

        val below = Refill(true, true, 100, 100, finish = true)
        check(below.next(89, 98) == Act.HEAL)
        check(below.next(100, 94) == Act.SOUL)

        val lowMp = Refill(true, true, 100, 100, finish = true)
        check(lowMp.next(90, 97) == Act.SOUL)

        val noHeal = Refill(true, false, 100, 100, finish = true)
        check(noHeal.next(90, 98) == Act.WAIT)
        check(noHeal.next(100, 100) == Act.DONE)
    }

    /** HP와 MP가 서로 다른 때에 자연 회복돼요. */
    private fun finishSim(
        startHp: Int, startMp: Int, big: Boolean, hpAt: Int, mpAt: Int
    ) {
        val r = Refill(true, true, 100, 100, finish = true)
        var hp = startHp
        var mp = startMp
        var ms = 0
        var nextHp = hpAt
        var nextMp = mpAt
        var finishing = false
        val cost = if (big) 11 else 4
        val gain = if (big) 62 else 37

        fun step(time: Int) {
            ms += time
            while (ms >= nextHp) {
                hp = minOf(576, hp + 5)
                nextHp += 3000
            }
            while (ms >= nextMp) {
                mp = minOf(296, mp + 4)
                nextMp += 16_000
            }
        }

        step(0)
        while (ms <= 300_000) {
            val hpPct = hp * 100 / 576
            val mpPct = mp * 100 / 296
            if (hpPct >= 90 && mpPct >= 98) finishing = true
            when (r.next(hpPct, mpPct)) {
                Act.DONE -> {
                    check(hp == 576 && mp == 296)
                    return
                }
                Act.SOUL -> {
                    check(!finishing && hp > 50)
                    hp -= 50
                    mp = minOf(296, mp + 15)
                    step(1250)
                }
                Act.HEAL -> {
                    check(mp >= cost && hp < 576)
                    mp -= cost
                    hp = minOf(576, hp + gain)
                    step(750)
                }
                Act.WAIT -> step(1000)
            }
        }
        error("5분 안에 못 채웠어요. HP $startHp MP $startMp 익힐 $big 회복 $hpAt/$mpAt → $hp/$mp")
    }

    @Test fun finishWithinFiveMinutes() {
        for (big in listOf(false, true)) {
            for (hp in listOf(200, 400, 519, 576)) {
                for (mp in listOf(66, 150, 266, 291, 296)) {
                    for (hpAt in listOf(0, 1500, 3000)) {
                        for (mpAt in listOf(0, 8000, 16_000)) {
                            finishSim(hp, mp, big, hpAt, mpAt)
                        }
                    }
                }
            }
        }
    }

    /** 눌러도 MP가 안 오르면 5번 만에 그만둠 */
    @Test fun givesUp() { val s = Sim(576, 10, soulWorks = false); s.run(Refill(true, true)); check(s.acts.count { it == Act.SOUL } in 5..6) { s.acts.count { it == Act.SOUL } } }
}
