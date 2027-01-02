package com.devdooooo.hunt

import org.junit.Test
import java.util.Calendar

class AttackReportTest {
    @Test fun sample() {
        val data = """
            094936 86 76 383
            095542 80 70 126
            095559 0 0 296
            095601 61 43 317
            095613 93 80 30
            095615 56 46 50
            095824 0 0 122
            102755 98 86 12
            103140 81 71 19
            103212 88 78 33
            103253 85 75 22
            103403 85 75 315
            103410 83 73 27
            103450 86 76 20
            103530 90 80 12
            103615 80 70 15
            103818 88 78 15
            104822 0 0 56
            105010 0 0 110
            110416 81 71 12
            110559 98 88 24
            110741 100 90 13
            110743 75 46 33
        """.trimIndent().lines().map { row ->
            val (time, before, hp, delay) = row.split(" ").map { it.toInt() }
            val at = Calendar.getInstance().apply {
                clear()
                set(2027, 0, 2, time / 10000, time / 100 % 100, time % 100)
            }.timeInMillis
            Attack(at, if (hp == 0) "공격 알림" else "HP 급감", before, hp, false, "가", false, delay * 100L)
        }
        val log = data.mapIndexed { i, a ->
            val watch = SoulWatch(a.hp, a.at + 3000)
            data.getOrNull(i + 1)?.let { watch.sample(it.at, it.hp) }
            val drop = SoulDrop(0, a.before) {}
            drop.update(a.elapsed, a.hp)
            a.copy(soul = possibleSoul(a, false, !drop.ended) && watch.safe)
        }
        val result = summarize(log, mapOf(9 to 599999L, 10 to 3600000L, 11 to 600000L))
        check(result.souls == 11 && result.total.tele == 12 && result.total.groups == 7) { result }
        check(result.hours.values.map { it.groups } == listOf(3, 3, 1))
        check(result.peak == 11)
    }

    @Test fun recovery() {
        // 실제 판단기: 소울 중 HP 기준 텔레포트는 소울 표시, 회복된 뒤의 감소는 표시 없음
        fun fire(vararg hp: Pair<Long, Int>): Urgent? {
            val guard = HuntGuard(35, 2, DangerTele(70, 50, false)) { true }
            guard.checkHpValue(0, 80, false) { true }
            guard.beginSoulDrop(100) {}
            return hp.firstNotNullOfOrNull { (t, v) -> guard.checkHpValue(t, v, false) { true } }
        }
        check(fire(1300L to 69, 1500L to 69)!!.let { it.soul && it.before == 80 && it.hp == 69 })
        check(!fire(1300L to 72, 2000L to 80, 2600L to 69, 2800L to 69)!!.soul)
        check(!fire(4200L to 80, 4300L to 69, 4500L to 69)!!.soul)
    }

    @Test fun boundaries() {
        val a = Attack(0, "HP 기준", 90, 71, false, "", false, 4000)
        check(possibleSoul(a, false, true) && !possibleSoul(a, true, true))
        check(!possibleSoul(a.copy(hp = 70), false, true) && !possibleSoul(a, false, false))
        val w = SoulWatch(71, 3000)
        w.soul()
        w.sample(1000, 61)
        check(w.safe)
        w.sample(3000, 56)
        check(!w.safe)
        val end = Calendar.getInstance().apply {
            clear()
            set(2027, 0, 2, 11, 0)
        }.timeInMillis
        val parts = mutableListOf<Long>()
        splitHours(end - 1234, end + 5678) { _, ms -> parts.add(ms) }
        check(parts == listOf(1234L, 5678L))
    }
}
