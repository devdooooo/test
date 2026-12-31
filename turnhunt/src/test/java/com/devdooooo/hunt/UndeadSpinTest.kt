package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Test

class UndeadSpinTest {
    private val spin = UndeadSpin()
    private var time = 0L
    private var gap = 300
    private val keys = mutableListOf<Long>()
    private var taps = 0

    private fun point(ring: Int) = spin.next(ring) { x, y -> Hit(x, y, 1.0) }!!
    private suspend fun step(active: Boolean? = false, key: Boolean = true,
                             tapped: Boolean = true, ready: () -> Boolean = { true }) {
        spin.cast({ time }, { gap }, active, ready, {
            keys.add(time)
            time += 60
            key
        }, { time += it }, {
            check(time == keys.last() + 100)
            taps++
            time += 60
            tapped
        })
    }

    @Test fun sequenceAndReset() = runBlocking {
        val inner = "0,-75 60,-32 108,0 60,32 0,75 -60,32 -108,0 -60,-32"
        val a = "0,-108 108,-54 216,0 108,54 0,108 -108,54 -216,0 -108,-54"
        val b = "54,-81 162,-27 162,27 54,81 -54,81 -162,27 -162,-27 -54,-81"
        for ((ring, path) in listOf(1 to "$inner $inner 0,-75", 2 to "$inner $a $inner $b 0,-75", 1 to "0,-75")) {
            for (expected in path.split(" ")) {
                val h = point(ring)
                check("${h.left.toInt() - 1170},${h.top.toInt() - 390}" == expected)
                step()
                time += spin.remaining(time, gap)
            }
        }
    }

    @Test fun coveredAndRejected() = runBlocking {
        check(spin.next(2) { _, _ -> null } == null)
        check(point(2).y == 315f)
        val h = spin.next(2) { x, y -> if (y == 315f) null else Hit(x, y, 1.0) }
        check(h?.x == 1230f)
        step(tapped = false)
        check(point(2) == h)
    }

    @Test fun periodsAndEmptyTargets() = runBlocking {
        val rate = CooldownRate()
        for (ms in listOf(300, 500, 1000, 300)) {
            gap = ms
            repeat(5) {
                val before = keys.lastOrNull()
                time += spin.remaining(time, gap)
                step()
                if (before != null) check(keys.last() - before == ms.toLong())
                rate.observe(time, false, null)
            }
        }
        check(taps == 20 && rate.total(time) == null)
    }

    @Test fun noBareTap() = runBlocking {
        step(active = true)
        check(keys.isEmpty())
        step(key = false)
        check(taps == 0)
        step(active = null)
        check(taps == 1)
    }

    @Test fun recheckAfterKey() = runBlocking {
        val field = Reading(Zone.COMBAT, 80, 95, true, true, at = 1)
        for (r in listOf(field.copy(zone = Zone.SAFE), field.copy(place = Place.INN),
            field.copy(place = Place.OREN), field.copy(hp = 0), field.copy(mp = 20),
            field.copy(ats = false), field.copy(hp = 30), field)) {
            val start = time
            step {
                val after = time > start
                UndeadSpin.field(if (after) r else field, 35, 20) && !huntLoopDue(r === field, 1, 1, 59951 + time - start)
            }
            time = start + 300
        }
        check(keys.size == 8 && taps == 0)
    }

    @Test fun urgentBeforeTarget() = runBlocking {
        for (home in listOf(false, true)) {
            val guard = HuntGuard(35, 2, DangerTele(0, 10, false), 120) { true }
            guard.checkHpValue(time, 90, false) { true }
            val start = time
            step {
                if (time > start) {
                    val hp = if (home) 25 else 70
                    val u = guard.checkHpValue(time, hp, false) { true }
                    if (home) check(guard.checkHpValue(time + 120, hp, false) { true }!!.home)
                    else check(u != null && !u.home)
                    false
                } else true
            }
            time = start + 300
        }
        check(taps == 0)
    }
}
