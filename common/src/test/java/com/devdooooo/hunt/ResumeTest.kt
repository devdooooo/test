package com.devdooooo.hunt

import android.os.SystemClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class ResumeTest {
    private class Game(svc: TapService) : HunterBase(svc) {
        override suspend fun normalHome(n: Int) = false
        override fun outOfGame() = false
        override suspend fun pressHome(s: Spot) = false
        override suspend fun pressHomeBlind() = "시험 귀환"
        override suspend fun hpBarShown() = false
        override suspend fun recheckDelay(ms: Long) { SystemClock.sleep(ms) }
        override fun noteQty(failed: Boolean, msg: String) {}
        override fun noteBuy(msg: String) {}
        override fun noteFail(msg: String, crops: List<android.graphics.Bitmap>) {}
        override suspend fun openBiusTalk() = false
        override suspend fun tapTpl(name: String, timeout: Long, after: Long, double: Boolean) = false
        override suspend fun closeWindows() {}
        override suspend fun findMenu(): Menu? = null
        override fun tapHit(h: Hit) {}

        var waited = 0L
        var searches = 0
        var onPause: Game.() -> Unit = {}
        var onLocate: Game.() -> Unit = {}

        override suspend fun pause(ms: Long) {
            waited += ms
            SystemClock.sleep(ms)
            onPause()
        }

        fun show(zone: Zone) {
            CaptureService.reading = Reading(zone, 90, 90, false)
        }

        fun problem(why: String = "시험 문제", urgent: Boolean = false) =
            noteTrouble(why, urgent)

        fun pending() = trouble
        fun clearProblem() = clearTrouble()
        fun resetAll() = resetResume()
        fun full() = resumeLimit.full(realNow())
        fun done() = resumeDone()
        fun town() = inTown()

        fun buttons(saved: Set<Key>, seen: Set<Key>) {
            keys = saved.associateWith { Hit(10f, 20f, 0.0) }
            keysSeen = seen
        }

        fun remember() = noteStartKeys()
        fun lost(need: Set<Key>) = lostKeys(need)

        suspend fun begin(need: Set<Key> = emptySet()) {
            resumeStart(need) {
                searches++
                onLocate()
            }
        }

        suspend fun checking(block: suspend () -> Unit) = resumeCheck(block)
    }

    private lateinit var svc: TapService
    private lateinit var game: Game
    private val prefs get() = Prefs(svc)

    @Before fun fresh() {
        svc = Robolectric.buildService(App.service).create().get()
        game = Game(svc)
        CaptureService.frameAt = 0L
        CaptureService.active = true
        game.show(Zone.SAFE)
    }

    @After fun clear() {
        CaptureService.reading = null
        CaptureService.active = false
    }

    private suspend fun stopped(block: suspend () -> Unit): Stop {
        try {
            block()
        } catch (e: Stop) {
            return e
        }
        throw AssertionError("Stop이 발생해야 해요")
    }

    @Test fun limitAllowsTwo() {
        val limit = ResumeLimit()
        assertFalse(limit.full(1000L))
        limit.add(1000L)
        assertFalse(limit.full(2000L))
        limit.add(2000L)
        assertTrue(limit.full(3000L))
        assertTrue(limit.full(600_999L))
        assertFalse(limit.full(601_000L))
        limit.add(601_000L)
        assertTrue(limit.full(601_001L))
        assertFalse(limit.full(602_000L))
    }

    @Test fun limitClear() {
        val limit = ResumeLimit()
        limit.add(0L)
        limit.add(1L)
        assertTrue(limit.full(2L))
        limit.clear()
        assertFalse(limit.full(2L))
    }

    @Test fun departNeedsTwoReadingsOf90() {
        fun r(hp: Int) = Reading(Zone.SAFE, 100, hp, false)
        val d = DepartHp()
        assertFalse(d.feed(null, 0))
        assertFalse(d.feed(r(89), 100))
        assertFalse(d.feed(r(90), 200))
        assertFalse(d.feed(r(0), 300))
        val same = r(90)
        assertFalse(d.feed(same, 400))
        assertFalse(d.feed(same, 900))
        assertTrue(d.feed(same, 1400))
        val e = DepartHp()
        assertFalse(e.feed(r(95), 0))
        assertTrue(e.feed(r(90), 200))
    }

    @Test fun refillAllowsBarError() {
        assertTrue(refillEnough(95, 85, 100, 90))
        assertFalse(refillEnough(94, 90, 100, 90))
        assertFalse(refillEnough(100, 84, 100, 90))
    }

    @Test fun hpGoal() {
        assertEquals(90, resumeHpGoal(0))
        assertEquals(90, resumeHpGoal(70))
        assertEquals(91, resumeHpGoal(81))
        assertEquals(90, resumeHpGoal(80))
        assertEquals(95, resumeHpGoal(85))
        assertEquals(95, resumeHpGoal(95))
    }

    @Test fun defaultsAndSave() {
        assertTrue(prefs.urgentResume)
        assertFalse(prefs.troubleResume)
        prefs.urgentResume = false
        prefs.troubleResume = true
        val saved = Prefs(svc)
        assertFalse(saved.urgentResume)
        assertTrue(saved.troubleResume)
        saved.urgentResume = true
        saved.troubleResume = false
        assertTrue(prefs.urgentResume)
        assertFalse(prefs.troubleResume)
    }

    @Test fun profileSwitches() {
        val items = commonProfileItems(1000)
        fun hasText(item: Any, text: String): Boolean {
            var type: Class<*>? = item.javaClass
            while (type != null && type != Any::class.java) {
                for (field in type.declaredFields) {
                    if (field.type != String::class.java) continue
                    field.isAccessible = true
                    if (field.get(item) == text) return true
                }
                type = type.superclass
            }
            return false
        }
        val i = items.indexOfFirst { hasText(it, "다른 기기 접속 후 재접속") }
        assertTrue(i >= 0)
        assertTrue(hasText(items[i + 1], "비상 귀환 후 사냥 재개"))
        assertTrue(hasText(items[i + 2], "문제 생기면 귀환 후 재개"))
        assertEquals(items[i].javaClass, items[i + 1].javaClass)
        assertEquals(items[i].javaClass, items[i + 2].javaClass)
    }

    @Test fun urgentDisabledStopsAtTown() = runBlocking {
        prefs.urgentResume = false
        game.problem("HP 위험", urgent = true)
        val e = stopped { game.begin() }
        assertTrue(e.fatal)
        assertTrue(e.msg.contains("비상 귀환 후 사냥 재개"))
        assertEquals(0, game.searches)
        assertFalse(game.full())
    }

    @Test fun urgentEnabledStopsOnThirdProblem() = runBlocking {
        prefs.urgentResume = true
        repeat(2) {
            game.problem("HP 위험", urgent = true)
            game.checking {
                game.begin()
                game.done()
            }
            assertNull(game.pending())
        }
        assertTrue(game.full())
        assertEquals(2, game.searches)
        assertEquals("점검 끝 → 사냥 재개", game.status)
        game.problem("세 번째 문제")
        val e = stopped { game.begin() }
        assertTrue(e.fatal)
        assertTrue(e.msg.contains("10분 안에 2번"))
        assertTrue(e.msg.contains("마지막 문제: 세 번째 문제"))
        assertEquals(2, game.searches)
    }

    @Test fun limitUsesProblemTime() = runBlocking {
        game.problem()
        game.begin()
        game.done()
        SystemClock.sleep(1000L)
        game.problem()
        game.begin()
        game.done()
        SystemClock.sleep(598_900L)
        game.problem("귀환 직전")
        SystemClock.sleep(2000L)
        val e = stopped { game.begin() }
        assertTrue(e.fatal)
        assertTrue(e.msg.contains("귀환 직전"))
    }

    @Test fun exactlyTenMinutesAllowsResume() = runBlocking {
        repeat(2) {
            game.problem()
            game.begin()
            game.done()
        }
        SystemClock.sleep(600_000L)
        game.problem()
        game.begin()
        game.done()
        assertNull(game.pending())
        assertFalse(game.full())
    }

    @Test fun deathClearsProblemOnly() = runBlocking {
        repeat(2) {
            game.problem()
            game.begin()
            game.done()
        }
        game.problem()
        game.clearProblem()
        assertNull(game.pending())
        assertTrue(game.full())
        game.resetAll()
        assertNull(game.pending())
        assertFalse(game.full())
    }

    @Test fun outsideTownCanRetry() = runBlocking {
        game.show(Zone.COMBAT)
        game.problem()
        val e = stopped { game.checking { game.begin() } }
        assertFalse(e.fatal)
        assertEquals("마을에 도착한 것을 확인하지 못했어요", e.msg)
        assertEquals(5000L, game.waited)
        assertEquals(0, game.searches)
        assertTrue(game.pending() != null)
    }

    @Test fun townBeforeUrgentSetting() = runBlocking {
        prefs.urgentResume = false
        game.show(Zone.NORMAL)
        game.problem(urgent = true)
        val e = stopped { game.checking { game.begin() } }
        assertFalse(e.fatal)
        game.show(Zone.SAFE)
        val townStop = stopped { game.begin() }
        assertTrue(townStop.fatal)
    }

    @Test fun waitsForTown() = runBlocking {
        game.show(Zone.NORMAL)
        game.problem()
        game.onPause = { if (waited >= 600L) show(Zone.SAFE) }
        game.begin()
        assertEquals(600L, game.waited)
        assertEquals(1, game.searches)
    }

    @Test fun nullReadingIsNotTown() {
        CaptureService.reading = null
        assertFalse(game.town())
    }

    @Test fun visibleButtonDisappears() = runBlocking {
        val need = setOf(Key.ESC)
        game.buttons(need, need)
        game.remember()
        game.problem()
        game.onLocate = { buttons(need, emptySet()) }
        val e = stopped { game.begin(need) }
        assertFalse(e.fatal)
        assertTrue(e.msg.contains(Key.ESC.label))
        assertEquals(2, game.searches)
        assertEquals(1000L, game.waited)
    }

    @Test fun savedOnlyButtonIsAllowed() = runBlocking {
        val need = setOf(Key.ESC)
        game.buttons(need, emptySet())
        game.remember()
        game.problem()
        game.begin(need)
        assertEquals(1, game.searches)
        assertEquals(0L, game.waited)
    }

    @Test fun missingPositionStillStops() = runBlocking {
        val need = setOf(Key.ESC)
        game.buttons(need, emptySet())
        game.remember()
        game.problem()
        game.buttons(emptySet(), emptySet())
        assertEquals(listOf(Key.ESC), game.lost(need))
        val e = stopped { game.checking { game.begin(need) } }
        assertTrue(e.fatal)
        assertEquals(2, game.searches)
    }

    @Test fun secondSearchFindsButton() = runBlocking {
        val need = setOf(Key.ESC)
        game.buttons(need, need)
        game.remember()
        game.problem()
        game.onLocate = {
            buttons(need, if (searches == 1) emptySet() else need)
        }
        game.begin(need)
        assertEquals(2, game.searches)
        assertEquals(1000L, game.waited)
    }

    @Test fun retryKeepsOriginalButtons() = runBlocking {
        val need = setOf(Key.ESC)
        game.buttons(need, need)
        game.remember()
        game.problem()
        game.buttons(need, emptySet())
        game.remember()
        val e = stopped { game.begin(need) }
        assertTrue(e.msg.contains(Key.ESC.label))
    }

    @Test fun checkMakesTownFailureFatal() = runBlocking {
        game.problem()
        val e = stopped { game.checking { throw Stop("물품 부족") } }
        assertTrue(e.fatal)
        assertEquals("재개 전 점검에서 멈췄어요. 물품 부족", e.msg)
        assertTrue(game.pending() != null)
        assertFalse(game.full())
    }

    @Test fun checkPreservesSpecialStops() = runBlocking {
        game.problem()
        for (original in listOf(
            Stop("🔑 인증 필요"),
            Stop("완료", done = true),
            Stop("중단", fatal = true)
        )) {
            val e = stopped { game.checking { throw original } }
            assertSame(original, e)
        }
        CaptureService.active = false
        val original = Stop("화면 녹화 꺼짐")
        assertSame(original, stopped { game.checking { throw original } })
    }

    @Test fun checkPreservesFieldFailure() = runBlocking {
        game.problem()
        game.show(Zone.COMBAT)
        val original = Stop("귀환 실패")
        val e = stopped { game.checking { throw original } }
        assertSame(original, e)
        assertFalse(e.fatal)
    }

    @Test fun noProblemDoesNothing() = runBlocking {
        game.show(Zone.COMBAT)
        var ran = 0
        game.checking {
            game.begin(setOf(Key.ESC))
            ran++
            game.done()
        }
        assertEquals(1, ran)
        assertEquals(0, game.searches)
        assertEquals(0L, game.waited)
        assertNull(game.pending())
        assertFalse(game.full())
        assertEquals("대기", game.status)
        game.show(Zone.SAFE)
        val original = Stop("기존 오류")
        assertSame(original, stopped { game.checking { throw original } })
    }
}
