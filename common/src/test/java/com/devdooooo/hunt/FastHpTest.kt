package com.devdooooo.hunt

import org.junit.Test

class FastHpTest {
    private fun hp(value: Int) =
        Reading(Zone.COMBAT, 50, value, true, at = 1L)

    private fun town() =
        Reading(
            Zone.SAFE, 50, 90, false,
            at = 1L, place = Place.OREN,
            townCombat = true, zoneSeen = true
        )

    private fun guard() =
        HuntGuard(35, 2, DangerTele(65, 0, false, 120L), 120L) { true }

    @Test fun feedOrderAndDrain() {
        val f = HpFeed()
        f.add(100, 90)
        f.add(170, 80)
        f.add(240, 70)
        check(f.drain(170) == listOf(HpRead(170, 80), HpRead(240, 70)))
        check(f.drain(0).isEmpty())
        f.add(300, 60)
        f.clear()
        check(f.drain(0).isEmpty())
    }

    @Test fun feedLimit() {
        val f = HpFeed()
        repeat(100) { f.add(it.toLong(), it) }
        val values = f.drain(0)
        check(values.size == 64)
        check(values.first() == HpRead(36, 36))
        check(values.last() == HpRead(99, 99))
    }

    @Test fun homeIgnoresOneBadRead() {
        val g = guard()
        val r = hp(90)
        check(g.checkHp(100, 90, r, false) == null)
        check(g.checkHp(170, 30, r, false) == null)
        check(g.checkHp(240, 90, r, false) == null)
        check(g.checkHp(310, 30, r, false) == null)
        check(g.checkHp(380, 30, r, false) == null)
        val u = g.checkHp(450, 29, r, false)!!
        check(u.home && u.since == 310L)
    }

    @Test fun homeAtExactly120() {
        val g = guard()
        val r = hp(90)
        check(g.checkHp(100, 35, r, true) == null)
        check(g.checkHp(219, 35, r, true) == null)
        val u = g.checkHp(220, 35, r, true)!!
        check(u.home && u.since == 100L)
    }

    @Test fun sameReadingIsNotCountedTwice() {
        val g = guard()
        val r = hp(30)
        check(g.check(100, r, false) == null)
        check(g.check(300, r, false) == null)
        check(g.check(310, hp(30), false)!!.home)
    }

    @Test fun nearZeroNeeds500() {
        val g = guard()
        val r = hp(90)
        check(g.checkHp(100, 2, r, false) == null)
        check(g.checkHp(170, 2, r, false) == null)
        check(g.checkHp(240, 1, r, false) == null)
        check(g.checkHp(599, 2, r, false) == null)
        val u = g.checkHp(600, 3, r, false)!!
        check(u.home && u.since == 100L)
    }

    @Test fun zeroClearsHome() {
        val g = guard()
        val r = hp(90)
        check(g.checkHp(100, 30, r, false) == null)
        check(g.checkHp(170, 0, r, true) == null)
        check(g.checkHp(240, 30, r, false) == null)
        check(g.checkHp(360, 30, r, false)!!.home)
    }

    @Test fun teleNeeds120() {
        val d = DangerTele(65, 0, false, 120L)
        check(d.feed(100, 90, true, false) == null)
        check(d.feed(170, 60, true, false) == null)
        check(d.feed(240, 90, true, false) == null)
        check(d.feed(310, 60, true, false) == null)
        check(d.feed(380, 60, true, false) == null)
        check(d.feed(450, 60, true, false) == "HP 60% (기준 65%)")
        check(d.since == 310L)
        check(d.feed(600, 60, true, false) == null)
    }

    @Test fun dropIgnoresOneBadRead() {
        val d = DangerTele(0, 20, false, 120L)
        check(d.feed(100, 95, true, false) == null)
        check(d.feed(170, 50, true, false) == null)
        check(d.feed(240, 95, true, false) == null)
        check(d.feed(310, 70, true, false) == null)
        check(d.feed(380, 72, true, false) == null)
        check(d.feed(450, 73, true, false) == "1초 안에 HP 95% → 73%")
        check(d.since == 310L)
    }

    @Test fun dropPeakExpires() {
        val d = DangerTele(0, 20, false, 120L)
        check(d.feed(100, 95, true, false) == null)
        check(d.feed(500, 85, true, false) == null)
        check(d.feed(900, 85, true, false) == null)
        check(d.feed(1040, 70, true, false) == null)
        check(d.feed(1160, 70, true, false) == null)
    }

    @Test fun attackIsImmediate() {
        val g = HuntGuard(35, 2, DangerTele(65, 20, true, 120L), 120L) { true }
        val r = hp(90)
        check(g.checkHp(100, 90, r, false) == null)
        val u = g.checkAttack(r)!!
        check(!u.home && u.why == "공격 알림" && u.since == 0L)
    }

    @Test fun attackDoesNotCountHpAgain() {
        val g = guard()
        val r = hp(60)
        check(g.checkHp(100, 60, r, false) == null)
        check(g.checkAttack(r) == null)
        check(g.checkAttack(r) == null)
        check(g.checkHp(170, 60, r, false) == null)
        check(!g.checkHp(240, 60, r, false)!!.home)
    }

    @Test fun afterGapOneTele() {
        val g = guard()
        val r = hp(90)
        check(g.checkHp(100, 90, r, false) == null)
        val u = g.checkHp(601, 60, r, false)!!
        check(!u.home && u.since == 601L)
    }

    @Test fun afterGapHomeStillNeedsTwo() {
        val g = guard()
        val r = hp(90)
        check(g.checkHp(100, 90, r, false) == null)
        check(g.checkHp(800, 30, r, false) == null)
        check(g.checkHp(870, 30, r, false) == null)
        val u = g.checkHp(940, 29, r, false)!!
        check(u.home && u.since == 800L)
    }

    /** 화면이 0.7초에 한 장 와도 두 장이 다 낮으면 귀환. 5초보다 오래된 값과는 잇지 않음 */
    @Test fun slowScreenStillGoesHome() {
        val r = hp(90)
        val g = guard()
        check(g.checkHp(100, 34, r, false) == null)
        check(g.checkHp(800, 20, r, false)!!.home)
        val old = guard()
        check(old.checkHp(100, 34, r, false) == null)
        check(old.checkHp(5200, 20, r, false) == null)
    }

    @Test fun zeroOrNearBetweenNeedsTwo() {
        for (bad in 0..3) {
            val g = guard()
            val r = hp(90)
            check(g.checkHp(100, 90, r, false) == null)
            check(g.checkHp(350, bad, r, false) == null)
            check(g.checkHp(1000, 60, r, false) == null)
            val u = g.checkHp(1120, 60, r, false)!!
            check(!u.home && u.since == 1000L)
        }
    }

    @Test fun gapBoundaries() {
        fun first(gap: Long, old: Int, current: Int): String? {
            val d = DangerTele(65, 0, false, 120L)
            check(d.feed(100, old, true, false) == null)
            return d.feed(100 + gap, current, true, false)
        }
        check(first(500, 90, 60) == null)
        check(first(501, 90, 60) != null)
        check(first(5000, 90, 60) != null)
        check(first(5001, 90, 60) == null)
        check(first(600, 70, 60) == null)
        check(first(600, 71, 60) != null)
    }

    @Test fun legacyDropIsImmediate() {
        val d = DangerTele(0, 20, false)
        check(d.feed(100, 90, true, false) == null)
        check(d.feed(170, 60, true, false) != null)
    }

    @Test fun meterMinuteAndReset() {
        val m = HpMeter()
        check(m.sample(0) == null)
        check(m.sample(100) == null)
        check(m.sample(300) == null)
        check(m.sample(60_000) == "HP 확인 4번 · 평균 20000 ms · 가장 긴 간격 59700 ms")
        check(m.sample(60_100) == null)
        m.reset()
        check(m.sample(200_000) == null)
        check(m.sample(260_000) == "HP 확인 2번 · 평균 60000 ms · 가장 긴 간격 60000 ms")
    }

    @Test fun townFightNeedsNameAndSeen() {
        val r = town()
        check(townFight(r))
        check(!townFight(null))
        check(!townFight(r.copy(zoneSeen = false)))
        check(!townFight(r.copy(place = null)))
        check(!townFight(r.copy(townCombat = false)))
    }

    @Test fun townFightStayAndReset() {
        val f = TownFight()
        val r = town()
        check(!f.feed(r, 100))
        check(!f.feed(r, 1099))
        check(!f.feed(r.copy(zoneSeen = false), 1100))
        check(f.feed(r, 1200))
        check(!f.feed(r.copy(townCombat = false), 1300))
        check(!f.feed(r, 2000))
        check(!f.feed(r, 2999))
        check(f.feed(r, 3000))
        f.reset()
        check(!f.feed(r, 4000))
        check(!f.feed(null, 5000))
        check(!f.feed(r, 5100))
    }

    @Test fun zoneMemoryConflictingTownColour() {
        val m = ZoneMemory()
        val blue = PlaceReader.Found(Place.OREN, Zone.SAFE, 1f)
        val red = PlaceReader.Found(Place.OREN, Zone.COMBAT, 1f)
        check(m.feed(Zone.COMBAT, blue, 100) == ZoneMemory.Result(Zone.SAFE, false))
        check(m.seen)
        check(m.feed(Zone.COMBAT, red, 200) == ZoneMemory.Result(Zone.SAFE, true))
        check(m.feed(Zone.COMBAT, null, 300) == ZoneMemory.Result(Zone.SAFE, true))
        check(m.feed(Zone.COMBAT, null, 2300) == ZoneMemory.Result(Zone.COMBAT, false))
    }

    @Test fun teleGateTownName() {
        val gate = TeleGate()
        val r = town().copy(zone = Zone.UNKNOWN, townCombat = false, zoneSeen = false)
        check(!gate.allow(r, 100))
        check(!gate.allow(r.copy(zone = Zone.COMBAT), 200))
        check(!gate.allow(r.copy(zone = Zone.NORMAL), 300))
        check(gate.allow(r.copy(place = null), 400))
        check(gate.allow(null, 500))
        gate.home(1000)
        check(!gate.allow(null, 2000))
        check(!gate.allow(r, 15_000))
        check(gate.allow(null, 15_000))
    }
}
