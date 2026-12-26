package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScheduledStopTest {
    @Test fun expiredRestartSkipsHunt() = runBlocking {
        var ended = false
        runWithStopTimer({ 50L }, { 55L }, { error("기한 뒤 사냥 시작") }, { ended = it == 50L })
        check(ended)
    }

    @Test fun stopWaitsForHuntCleanup() = runBlocking {
        val order = mutableListOf<String>()
        var now = 0L
        runWithStopTimer({ 10L }, { now }, {
            try {
                order += "사냥"
                now = 10L
                kotlinx.coroutines.awaitCancellation()
            } finally {
                order += "입력 정리"
            }
        }, { order += "귀환" })
        check(order == listOf("사냥", "입력 정리", "귀환"))
    }

    @Test fun normalEndDoesNotForceReturn() = runBlocking {
        runWithStopTimer({ 0L }, { 55L }, {}, { error("예약 꺼짐") })
    }

    @Test fun restartAndEdit() {
        val app = RuntimeEnvironment.getApplication()
        val p = Prefs(app)
        check(p.stopAt == 0L && p.stopMinutes == 60)
        p.changeStopMinutes(15)
        check(p.stopMinutes == 60)
        p.changeStopMinutes(30)
        p.scheduleStop(true, 1000)
        val again = Prefs(app)
        again.scheduleStop(true, 5000)
        again.changeStopMinutes(30, 6000)
        check(again.stopAt == 1_801_000L)
        again.changeStopMinutes(10, 7000)
        check(p.stopAt == 607_000L)
        p.scheduleStop(false)
        check(again.stopAt == 0L && again.stopMinutes == 10)
    }

    @Test fun onlyFreshSafeTownCounts() {
        val town = Reading(Zone.SAFE, 90, 100, false, at = 30, place = Place.OREN)
        check(town.confirmedTownAfter(29))
        check(!town.confirmedTownAfter(30))
        check(!town.copy(place = null).confirmedTownAfter(29))
        check(!town.copy(zoneSeen = false).confirmedTownAfter(29))
        check(!town.copy(townCombat = true).confirmedTownAfter(29))
        check(!town.copy(zone = Zone.COMBAT).confirmedTownAfter(29))
    }

    @Test fun fiveAttemptsThreeSecondsApart() = runBlocking {
        var time = 0L
        val calls = mutableListOf<Long>()
        val ok = returnForStop({ time }, { time += it }, { calls += time; time += 500; true }, { false })
        check(!ok && time == 15_000L)
        check(calls == listOf(0L, 3000L, 6000L, 9000L, 12000L))
    }

    @Test fun successfulReturnEndsRetries() = runBlocking {
        var time = 0L
        var calls = 0
        val ok = returnForStop({ time }, { time += it }, { ++calls == 2 }, { true })
        check(ok && calls == 2)
    }

    @Test fun quickSettings() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        val items = App.liveItems(p)
        val draft = LiveDraft(items.map { it.kind }, items.map { it.get(p) })
        val i = items.indexOfFirst { it.name == "예약 종료" }
        check(!draft.visible(items, i + 1))
        draft.put(i, 1)
        draft.step(i + 1, 1)
        check(draft[i + 1] == 70 && draft.visible(items, i + 1))
        check(draft.hint(items, i + 1)!!.contains("기기 시각"))
    }
}
