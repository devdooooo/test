package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Test

class EntryTeleTest {
    private fun frame(t: Long, hp: Int = 90, z: Zone = Zone.COMBAT) = Reading(z, 80, hp, true, at = t)

    @Test fun townAndNormal() = runBlocking {
        val first = EntryTele(0)
        for (z in listOf(Zone.SAFE, Zone.NORMAL, Zone.UNKNOWN))
            first.tryFrame(frame(z.ordinal.toLong(), z = z), 50, 35) { error("텔 금지") }
        check(!first.sent)
    }

    @Test fun hpRecoveryBeforeGear() = runBlocking {
        val first = EntryTele(10)
        val events = mutableListOf<String>()
        for (r in listOf(frame(10, 0), frame(100), frame(200))) {
            first.tryFrame(r, r.at + 70, 35) { events.add("텔") }
        }
        events.add("장비")
        check(events == listOf("텔", "장비") && first.retries == 1)
    }

    @Test fun dangerAndTimeout() = runBlocking {
        val first = EntryTele(0)
        first.tryFrame(frame(0, 20), 80, 35) { error("귀환 우선") }
        first.tryFrame(frame(2010), 2100, 35) { error("시간 초과") }
    }

    @Test fun expiredChat() {
        check(!newTimeOver(listOf(900f), listOf(903f)))
        check(newTimeOver(listOf(900f), listOf(930f)))
    }

    @Test fun unknownZoneNeedsTimer() {
        val r = frame(0, z = Zone.UNKNOWN)
        check(!r.atsField() && r.copy(atsTime = true).atsField())
        check(!frame(0).copy(zoneSeen = false).atsField())
    }
}
