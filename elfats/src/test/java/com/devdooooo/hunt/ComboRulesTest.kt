package com.devdooooo.hunt

import com.devdooooo.hunt.ComboGoal.DRAIN
import com.devdooooo.hunt.ComboGoal.KEEP
import com.devdooooo.hunt.ComboGoal.RECOVER
import com.devdooooo.hunt.ComboRun.Act
import org.junit.Test

class ComboRulesTest {
    private val stats = ComboStats()

    private fun cfg(
        goal: ComboGoal = KEEP, big: Boolean = false, sec: Int = 67,
        triple: Boolean = true, minHp: Int = 76, length: Long = 1_200_000L
    ) = ComboCfg(big, triple, goal, stats, sec, minHp, 50, length)

    private fun run(c: ComboCfg = cfg(), mp: Int = 90, last: Long = 0L) =
        ComboRun(c, 0L, c.huntMs, mp, last)

    private fun ComboRun.press(t: Long, hp: Int, mp: Int, expected: Act) {
        val actual = next(t, hp, mp)
        check(actual == expected) { "${t}ms · HP $hp MP $mp · $actual / $expected" }
        if (actual != Act.NONE) did(actual, t)
    }

    private fun ComboRun.soul(t: Long = 100L, hp: Int = 100, mp: Int = 80) {
        press(t - 1, hp, mp, Act.NONE)
        press(t, hp, mp, Act.SOUL)
    }

    @Test fun allowedGoals() {
        for (goal in ComboGoal.values()) {
            check(Combo.allowed(true, goal))
            check(Combo.allowed(false, goal) == (goal != DRAIN))
        }
    }

    @Test fun arrowCounts() {
        val cases = listOf(
            Triple(1537, 2345, 2385),
            Triple(1644, 2475, 2510),
            Triple(1779, 2635, 2675),
            Triple(1841, 2710, 2750)
        )
        for ((rate, normal, triple) in cases) {
            check(Combo.arrows(rate, 1200, 0, 300) == normal)
            check(Combo.arrows(rate, 1200, 67, 300) == triple)
        }
        check(Combo.arrows(1000, 100, 0, 400) == 700)
        check(Combo.arrows(1000, 100, 50, 400) == 710)
    }

    @Test fun tripleSettings() {
        check(Combo.tripleSec(DRAIN, stats, 100, 1200) == 67)
        check(Combo.tripleSec(DRAIN, stats, 100, 1200, 15) == 71)
        check(Combo.tripleSec(DRAIN, stats, 5, 1200) == null)
        check(Combo.tripleSec(DRAIN, stats, 10, 1200) == null)
        check(Combo.tripleSec(DRAIN, stats, 100, 1200, 300) == null)
        check(Combo.tripleSec(DRAIN, stats, 100, 2160) == null)
        check(Combo.tripleSec(DRAIN, stats, 100, 2159) == 120)
        check(Combo.tripleSec(KEEP, stats, 100, 1200) == null)
        check(Combo.tripleSec(RECOVER, stats, 100, 1200) == null)
    }

    @Test fun safeHp() {
        check(Combo.soulPct(stats) == 9)
        check(Combo.soulMinHp(stats, 60, 65, 35) == 76)
        check(Combo.soulMinHp(stats, 60, 0, 35) == 60)
        check(Combo.soulMinHp(stats, 0, 0, 35) == 49)
        check(Combo.soulMinHp(stats, 60, 89, 35) == 100)
        check(Combo.soulMinHp(stats, 60, 90, 35) == 101)
        check(Combo.soulMinHp(stats, 60, 0, 95) == 101)
        check(Combo.soulPct(stats.copy(maxHp = 500)) == 10)
    }

    @Test fun goalBoundaries() {
        // 목표선만 보려고 트리플 초는 비워요 (남는 MP 규칙은 drainSetEndMpBoundary에서 봐요)
        val d = run(cfg(DRAIN, sec = 0), 100)
        d.press(0, 100, 95, Act.NONE)
        d.press(0, 100, 95, Act.NONE)
        d.press(1, 100, 94, Act.NONE)
        d.press(2, 100, 94, Act.SOUL)

        val k = run()
        k.press(0, 100, 87, Act.NONE)
        k.press(1, 100, 88, Act.NONE)
        k.press(2, 100, 87, Act.NONE)
        k.press(3, 100, 87, Act.SOUL)

        val low = run(mp = 30)
        low.soul(mp = 47)
        val high = run(mp = 100)
        high.soul(mp = 87)
    }

    @Test fun changingGap() {
        val r = run(last = 1000)
        r.press(15_999, 100, 87, Act.NONE)
        r.press(16_000, 100, 82, Act.SOUL)

        val slow = run(last = 1000)
        slow.press(20_998, 100, 87, Act.NONE)
        slow.press(20_999, 100, 87, Act.NONE)
        slow.press(21_000, 100, 87, Act.SOUL)

        val fresh = run(last = 1000)
        fresh.press(30_999, 85, 90, Act.NONE)
        fresh.press(31_000, 85, 90, Act.HEAL)
        check(!fresh.setHeal)
        fresh.press(50_999, 79, 90, Act.NONE)
        fresh.press(51_000, 79, 90, Act.HEAL)
    }

    @Test fun capAndHealCost() {
        val full = run()
        full.press(0, 100, 95, Act.NONE)
        full.press(1, 100, 95, Act.NONE)
        full.press(2, 85, 95, Act.NONE)
        full.press(3, 85, 95, Act.HEAL)

        val big = run(cfg(big = true))
        big.soul(hp = 85, mp = 88)
        val small = run()
        small.press(0, 85, 88, Act.NONE)
        small.press(1, 85, 88, Act.HEAL)

        val rec = run(cfg(RECOVER), 50)
        rec.press(960_000, 100, 98, Act.NONE)
        rec.press(960_001, 100, 98, Act.NONE)
        rec.press(960_002, 100, 97, Act.NONE)
        rec.press(960_003, 100, 97, Act.SOUL)
    }

    @Test fun setShotsAndTiming() {
        for (big in listOf(false, true)) {
            val r = run(cfg(big = big))
            r.soul()
            check(r.waiting && r.souls == 1)
            r.press(799, 91, 85, Act.NONE)
            check(r.sets == 0)
            r.press(800, 91, 85, Act.NONE)
            check(r.sets == 1)
            r.press(1099, 91, 85, Act.NONE)
            check(r.soulDelayMs == 1000L)
            r.press(1100, 91, 85, Act.HEAL)
            check(r.setHeal)
            check(r.waiting == !big)
            if (!big) {
                r.press(2099, 97, 83, Act.NONE)
                r.press(2100, 97, 83, Act.HEAL)
            }
            check(!r.waiting && r.loneHeals == 0)
            check(r.lastHealAt == if (big) 1100L else 2100L)
            val next = r.lastHealAt + 15_000L
            r.press(next - 1, 100, 80, Act.NONE)
            r.press(next, 100, 80, Act.SOUL)
        }
    }

    @Test fun urgentAndUnknown() {
        val r = run()
        r.soul(hp = 76)
        r.press(200, 62, 85, Act.HEAL)
        check(r.unknown == 1 && r.sets == 0)
        r.press(1199, 60, 83, Act.NONE)
        r.press(1200, 60, 83, Act.HEAL)
        check(r.unknown == 1)

        val other = run()
        other.soul()
        other.press(800, 70, 81, Act.NONE)
        check(other.unknown == 1 && other.sets == 0)
        other.press(1100, 70, 81, Act.HEAL)
        check(other.unknown == 1)
    }

    @Test fun expiresAndWaitsForMp() {
        val r = run()
        r.soul()
        r.press(1100, 91, 1, Act.NONE)
        r.press(5099, 91, 1, Act.NONE)
        check(r.waiting)
        r.press(5100, 91, 85, Act.NONE)
        check(!r.waiting && r.lastHealAt == 0L)

        val delayed = run(cfg(big = true))
        delayed.soul()
        delayed.press(1100, 91, 3, Act.NONE)
        delayed.press(2000, 91, 4, Act.HEAL)
        check(!delayed.waiting)
    }

    @Test fun teleport() {
        for (hp in listOf(89, 90, 100)) {
            val r = run()
            r.soul()
            r.teleported()
            r.press(1100, hp, 85, if (hp >= 90) Act.NONE else Act.HEAL)
            check(r.waiting == (hp < 90))
        }
        val lone = run()
        lone.press(0, 60, 80, Act.NONE)
        lone.press(1, 60, 80, Act.HEAL)
        lone.teleported()
        lone.press(1001, 90, 80, Act.NONE)
        check(!lone.waiting)
    }

    @Test fun twoLoneHeals() {
        val r = run()
        r.press(0, 60, 80, Act.NONE)
        r.press(1, 60, 80, Act.HEAL)
        check(r.waiting)
        r.press(1000, 65, 78, Act.NONE)
        r.press(1001, 65, 78, Act.HEAL)
        check(!r.waiting && r.loneHeals == 2)
        r.press(2001, 65, 76, Act.NONE)
        r.press(16_000, 65, 76, Act.NONE)
        r.press(16_001, 65, 76, Act.HEAL)
        r.press(17_001, 76, 75, Act.NONE)
        check(!r.waiting && r.loneHeals == 3)

        val poor = run()
        poor.press(0, 50, 1, Act.NONE)
        poor.press(1, 50, 1, Act.NONE)
        poor.press(2, 50, 2, Act.NONE)
        poor.press(3, 50, 2, Act.HEAL)
        poor.press(1003, 50, 0, Act.NONE)
        check(poor.loneHeals == 1)

        val danger = run()
        danger.press(0, 3, 100, Act.NONE)
        danger.press(1, 3, 100, Act.NONE)
        danger.press(2, 4, 100, Act.NONE)
        danger.press(3, 4, 100, Act.HEAL)
    }

    @Test fun soulRest() {
        val r = run(cfg(big = true))
        for (t in listOf(100L, 17_100L, 34_100L)) {
            r.soul(t)
            r.press(t + 700, 100, 80, Act.NONE)
            r.press(t + 1000, 100, 80, Act.HEAL)
        }
        check(r.souls == 3 && r.sets == 0 && r.unknown == 0)
        check(r.note() == "소울을 3번 눌러도 HP·MP가 그대로예요. 1분 쉬고 다시 해요 (키 확인)")
        check(r.note() == null)
        r.press(55_099, 79, 80, Act.NONE)
        r.press(55_100, 79, 80, Act.HEAL)
        r.press(94_798, 100, 80, Act.NONE)
        r.press(94_799, 100, 80, Act.NONE)
        r.press(94_800, 100, 80, Act.NONE)
        r.press(94_801, 100, 80, Act.SOUL)
    }

    @Test fun stuckAndReset() {
        val r = run()
        r.next(0, 50, 1)
        r.next(9999, 50, 1)
        check(!r.stuck)
        r.next(10_000, 50, 1)
        check(r.stuck)
        r.next(10_001, 51, 1)
        check(!r.stuck)
        r.next(11_000, 40, 1)
        r.next(20_000, 40, 2)
        check(!r.stuck)
        r.next(21_000, 40, 0)
        r.next(30_999, 40, 0)
        check(!r.stuck)
        r.next(31_000, 40, 0)
        check(r.stuck)
        r.next(31_001, 76, 0)
        check(!r.stuck)
    }

    @Test fun earlyEmpty() {
        for (sec in listOf(0, 67)) {
            val r = run(cfg(DRAIN, sec = sec), 100)
            r.next(0, 40, 1)
            r.next(29_999, 40, 1)
            check(r.note() == null)
            r.next(30_000, 40, 1)
            val note = checkNotNull(r.note())
            check(note.contains("MP가 일찍 떨어졌어요"))
            check(note.contains("84초") == (sec > 0))
            r.next(31_000, 40, 10)
            r.next(32_000, 40, 0)
            r.next(62_000, 40, 0)
            check(r.note() == null)
        }
        val late = run(cfg(DRAIN))
        late.next(930_000, 40, 0)
        late.next(960_000, 40, 0)
        check(late.note() == null)
        val keep = run()
        keep.next(0, 40, 0)
        keep.next(30_000, 40, 0)
        check(keep.note() == null)
    }

    @Test fun leftoverAndSummary() {
        val r = run(cfg(DRAIN), 100)
        check(!r.leftover(0))
        r.next(1_190_000, 100, 20)
        check(r.leftover(1_190_000))
        r.next(1_200_000, 100, 10)
        check(!r.leftover(1_200_000))
        check(!run(cfg(DRAIN, sec = 0)).leftover(1_200_000))
        check(!run().leftover(1_200_000))

        val k = run()
        k.press(0, 100, 90, Act.NONE)
        k.press(1, 95, 88, Act.NONE)
        check(k.summary() == "유지형 · 소울 + 힐 2번 · MP 90→88% · HP 100→95% · 세트 0번 · 힐만 0번")
        check(run(cfg(big = true)).summary().contains("익힐 1번"))
    }

    @Test fun tipBasicBranches() {
        for (goal in listOf(KEEP, RECOVER)) {
            check(run(cfg(goal)).tip(0) == ComboTip.Off)
            check(run(cfg(goal, triple = false)).tip(0) == ComboTip.Skip("트리플 없음"))
        }
        check(run(cfg(DRAIN)).tip(599_999) is ComboTip.Skip)
        check(run(cfg(DRAIN, sec = 0)).tip(600_000) is ComboTip.Skip)

        fun finish(start: Int, end: Int, sec: Int = 67): ComboTip {
            val r = run(cfg(DRAIN, sec = sec), start)
            r.next(600_000, 100, end)
            return r.tip(600_000)
        }
        check(finish(5, 0) == ComboTip.Off)
        check(finish(90, 90) == ComboTip.Skip("소모를 못 잼"))
        check(finish(90, 95) == ComboTip.Skip("소모를 못 잼"))
        check(finish(100, 10) == ComboTip.Keep)
        check(finish(100, 5) == ComboTip.Keep)
        check(finish(100, 20) == ComboTip.Sec(56))
        check(finish(100, 80) == ComboTip.Sec(51))
        check(finish(100, 11, 1) == ComboTip.Keep)
    }

    @Test fun tipTimeBranches() {
        fun timed(mp: Int, from: Long, to: Long): ComboTip {
            val r = run(cfg(DRAIN), 100)
            r.next(0, 100, 80)
            r.next(from, 100, mp)
            r.next(to, 100, 20)
            return r.tip(600_000)
        }
        check(timed(1, 100_000, 160_000) is ComboTip.Skip)
        check(timed(1, 100_000, 159_999) == ComboTip.Sec(56))
        check(timed(95, 0, 180_000) is ComboTip.Skip)
        check(timed(95, 0, 179_999) == ComboTip.Sec(56))
        check(timed(100, 0, 120_000) == ComboTip.Sec(56))

        val r = run(cfg(DRAIN), 100)
        r.next(540_000, 100, 0)
        check(r.tip(600_000) is ComboTip.Skip)
        check(r.tip(600_000) == r.tip(600_000))
    }

    /** 판독 성공과 실패를 섞어서 추천을 확인해요. */
    private fun measured(count: Int, errors: Int = 0, sec: Int = 67): ComboRun {
        val r = run(cfg(DRAIN, sec = sec), 100)
        repeat(count) { i ->
            val t = 100L + i * 20_000L
            r.soul(t, 100, 20)
            r.press(t + 1000, if (i < errors) 75 else 91, 25, Act.HEAL)
            r.press(t + 2000, 97, 23, Act.HEAL)
        }
        return r
    }

    @Test fun tipSetBranches() {
        val bad = measured(10, 1)
        bad.next(600_000, 100, 20)
        check(bad.unknown == 1 && bad.tip(600_000) is ComboTip.Skip)

        val good = measured(11, 1)
        good.next(600_000, 100, 20)
        check(good.tip(600_000) is ComboTip.Sec)

        val ten = measured(10)
        ten.next(600_000, 100, 10)
        check(ten.tip(600_000) == ComboTip.Keep)

        val eleven = measured(11)
        eleven.next(600_000, 100, 10)
        check(eleven.tip(600_000) == ComboTip.Sec(82))

        val upper = measured(20)
        upper.next(600_000, 100, 10)
        check(upper.tip(600_000) == ComboTip.Sec(83))

        val off = measured(20, sec = 120)
        off.next(600_000, 100, 10)
        check(off.tip(600_000) == ComboTip.Off)
    }

    @Test fun tipActualCosts() {
        val r = run(cfg(DRAIN), 100)
        r.soul(mp = 80)
        r.press(1100, 91, 85, Act.HEAL)
        r.teleported()
        r.press(2100, 95, 83, Act.NONE)
        r.press(20_000, 60, 80, Act.NONE)
        r.press(20_001, 60, 80, Act.HEAL)
        r.press(21_001, 90, 78, Act.NONE)
        r.next(600_000, 100, 20)
        check(r.loneHeals == 1 && r.sets == 1)
        check(r.tip(600_000) == ComboTip.Sec(59))
    }

    @Test fun switchingKeepsHealAndActionTimesSeparate() {
        val c = cfg(KEEP, false, triple = false).copy(soulMinHp = 60)
        val r = ComboRun(c, 30_000L, 1_200_000L, 90, 10_000L, 29_000L)
        check(r.lastHealAt == 10_000L)
        check(r.lastActionAt == 29_000L)
        check(r.next(30_000L, 50, 90) == Act.NONE)
        check(r.next(43_999L, 50, 90) == Act.NONE)
        check(r.next(44_000L, 50, 90) == Act.HEAL)
    }

    /** 0.5는 초마다 HP가 0.5씩 줄어드는 경우예요. */
    private fun simulate(goal: ComboGoal, big: Boolean, damage: Double): Int {
        val start = if (goal == RECOVER) 50 else if (goal == KEEP) 90 else 100
        val c = cfg(goal, big, triple = goal == DRAIN)
        val r = run(c, start)
        var hp = stats.maxHp.toDouble()
        var mp = stats.maxMp * start / 100.0
        var nextTriple = 0L
        var reached = false
        for (t in 0L..c.huntMs step 250L) {
            if (t > 0) hp = (hp - damage / 4).coerceAtLeast(0.0)
            if (c.triple && t >= nextTriple) {
                if (mp >= stats.tripleMp) mp -= stats.tripleMp
                nextTriple += c.tripleSec * 1000L
            }
            val hpPct = (hp * 100 / stats.maxHp).toInt()
            val mpPct = (mp * 100 / stats.maxMp).toInt()
            if (mpPct >= 95) reached = true
            val act = r.next(t, hpPct, mpPct)
            when (act) {
                Act.SOUL -> {
                    check(hpPct >= c.soulMinHp)
                    hp -= stats.soulHp
                    mp = minOf(stats.maxMp.toDouble(), mp + stats.soulMp)
                }
                Act.HEAL -> {
                    val cost = if (big) stats.ghealMp else stats.healMp
                    check(mp >= cost)
                    mp -= cost
                    hp = minOf(stats.maxHp.toDouble(), hp + if (big) 62 else 37)
                }
                Act.NONE -> Unit
            }
            if (act != Act.NONE) r.did(act, t)
            check(hp > 0 && mp >= 0) { "$goal · $big · $damage · $t" }
        }
        if (goal == RECOVER) check(reached) { r.summary() }
        return (mp * 100 / stats.maxMp).toInt()
    }

    @Test fun drainSetEndMpBoundary() {
        val c = cfg(DRAIN, false, triple = true).copy(
            stats = ComboStats(maxMp = 100),
            tripleSec = 67,
            soulMinHp = 60,
            huntMs = 120_000L
        )

        fun action(mp: Int, hp: Int = 100, big: Boolean = false): Act {
            val r = ComboRun(c.copy(gheal = big), 0L, c.huntMs, 100)
            check(r.next(0L, hp, mp) == Act.NONE)
            return r.next(250L, hp, mp)
        }

        // 한 발이 남아요. 일반 힐은 세트마다 MP가 7 늘어요.
        check(action(18) == Act.SOUL)
        check(action(19) == Act.NONE)
        check(action(19, hp = 79) == Act.HEAL)

        // 익힐은 세트마다 MP가 4 늘어요.
        check(action(21, big = true) == Act.SOUL)
        check(action(22, big = true) == Act.NONE)

        // 두 번째 발을 쏜 뒤에는 남은 발이 없어요.
        val r = ComboRun(c, 0L, c.huntMs, 100)
        check(r.next(67_000L, 100, 4) == Act.NONE)
        check(r.next(67_250L, 100, 4) == Act.NONE)
        check(r.next(67_500L, 100, 3) == Act.NONE)
        check(r.next(67_750L, 100, 3) == Act.SOUL)
    }

    @Test fun drainWithoutDamageNeedsNoSet() {
        val c = cfg(DRAIN, false, triple = true).copy(
            stats = ComboStats(),
            tripleSec = 67,
            huntMs = 1_200_000L
        )
        val r = ComboRun(c, 0L, c.huntMs, 100)
        for (t in 0L..c.huntMs step 250L) {
            val shots = t / 67_000L + 1L
            val mp = ((296L - shots * 15L) * 100L / 296L).toInt()
            check(r.next(t, 100, mp) == Act.NONE) { "${t}ms · MP $mp%" }
        }
        check(r.lastMp == 8)
    }

    @Test fun twentyMinutes() {
        for (damage in listOf(0.0, 0.5)) for (big in listOf(false, true)) {
            val keep = simulate(KEEP, big, damage)
            check(keep in 85..95) { "유지형 · 익힐 $big · 피해 $damage · MP $keep" }
            val drain = simulate(DRAIN, big, damage)
            check(drain in 0..10) { "소진형 · 익힐 $big · 피해 $damage · MP $drain" }
            simulate(RECOVER, big, damage)
        }
    }
}
