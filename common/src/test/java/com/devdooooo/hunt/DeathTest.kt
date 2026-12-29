package com.devdooooo.hunt

import android.os.SystemClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 사망은 HP 0과 리스타트 창으로 확인. 창이 없으면 안전존 밖에서 귀환 시도 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class DeathTest {
    /** [hp] = 지금 HP, [open] = 리스타트 창이 열려 있음, [closesAfter] = Restart 를 몇 번 눌러야 창이 닫히는지 */
    private class Game(svc: TapService, var hp: Int, var open: Boolean, val closesAfter: Int = 1, val mp: Int = 50) : HunterBase(svc) {
        override suspend fun normalHome(n: Int) = false
        override fun outOfGame() = false
        val taps = ArrayList<String>()
        var zone = Zone.NORMAL
        var homeTaps = 0
        var homeAvailable = true
        override val homeWaitMs = 0L
        var safeWait = 0L
        override val safeZeroMs get() = safeWait
        var onRecheck: Game.() -> Unit = {}

        override suspend fun recheckDelay(ms: Long) {
            SystemClock.sleep(ms)
            onRecheck()
            show()
        }

        override suspend fun pressHome(s: Spot): Boolean {
            assertTrue(dying)
            if (!homeAvailable) return false
            homeTaps++
            return true
        }

        override suspend fun pressHomeBlind(): String {
            assertTrue(dying)
            homeTaps++
            return "시험 귀환"
        }

        fun watchingDeath() = dying

        var toTown = false
        override val deathToTown get() = toTown
        var chats = 0
        var slots: (Int) -> String = { "" }
        override fun tapChat() { chats++ }
        override suspend fun readSlotOnce(k: Int) = SlotNum(slots(k))
        fun counts(vararg asks: Pair<Int, String>) = runBlocking { show(); readSlotRanges(asks.toList()) }
        var exp: Report.Exp? = null
        public override var expHunt: Report.Exp? = null
        override suspend fun readExpStable() = exp
        fun loss(died: Boolean) = runBlocking { try { checkExpLoss(exp!!, died); null } catch (e: Stop) { e } }
        fun entry(home: () -> Unit = {}) = runBlocking {
            show()
            try { entryNext("시험") { home(); show() }.name } catch (e: Stop) { e.msg }
        }
        fun departs() = runBlocking { show(); departHpNow() }

        /** 채팅창이 커서 HP 바가 다른 자리에 있음 */
        var moved = false
        override suspend fun hpBarShown() = moved
        override suspend fun pause(ms: Long) { SystemClock.sleep(ms); show() }
        fun show() { CaptureService.reading = Reading(zone, mp, hp, false) }
        override fun noteQty(failed: Boolean, msg: String) {}
        override fun noteBuy(msg: String) {}
        override fun noteFail(msg: String, crops: List<android.graphics.Bitmap>) {}
        override suspend fun openBiusTalk() = false
        override suspend fun tapTpl(name: String, timeout: Long, after: Long, double: Boolean) = false
        override suspend fun closeWindows() {}
        override suspend fun findMenu() = if (open) Menu(Hit(1697f, 152f, 1.0), Hit(1700f, 269f, 1.0)) else null
        override fun tapHit(h: Hit) {
            if (h.y < 200f) { taps += "Restart"; if (taps.size >= closesAfter) { open = false; hp = 100 } } else { taps += "Cancel"; open = false }
        }
        /** [sec]초 동안 감시. 결과 = 사망 / 멈춤 / 계속 */
        fun watch(sec: Int) = runBlocking {
            hpSeen = true
            try { repeat(sec * 4) { pause(250); checkDeath(CaptureService.reading) }; "계속" } catch (e: Died) { "사망" } catch (e: Stop) { "멈춤" }
        }
        fun restart() = runBlocking { show(); pressRestart() }
        fun die() = runBlocking { show(); afterDeath("💀 시험") }
    }
    private fun game(hp: Int, open: Boolean, closesAfter: Int = 1, mp: Int = 50) = Game(Robolectric.buildService(App.service).create().get(), hp, open, closesAfter, mp)
    @Before fun fresh() { CaptureService.frameAt = 0L }
    @After fun clear() { CaptureService.reading = null; CaptureService.active = false }

    @Test fun deadNeedsBoth() {
        game(0, true).let { assertEquals("사망", it.watch(5)); assertTrue(it.taps.isEmpty()) }
        // 창이 없으면 10초까지 다시 확인하고 귀환 시도 (MP도 0이면 15초)
        game(0, false).let { assertEquals("계속", it.watch(9)); assertEquals("멈춤", it.watch(3)); assertTrue(it.taps.isEmpty()) }
        game(0, false, mp = 0).let { assertEquals("계속", it.watch(14)); assertEquals("멈춤", it.watch(3)) }
    }
    @Test fun noWindowPressesHomeOnce() {
        for (zone in listOf(Zone.NORMAL, Zone.COMBAT)) {
            val g = game(0, false)
            g.zone = zone
            assertEquals("계속", g.watch(9))
            assertEquals(0, g.homeTaps)
            assertEquals("멈춤", g.watch(3))
            assertEquals(1, g.homeTaps)
            assertTrue(g.taps.isEmpty())
            assertEquals(false, g.watchingDeath())
        }
    }

    @Test fun noWindowSkipsHomeInSafeZone() {
        val g = game(0, false)
        g.zone = Zone.SAFE
        assertEquals("멈춤", g.watch(12))
        assertEquals(0, g.homeTaps)
        assertTrue(g.taps.isEmpty())
    }

    @Test fun safeZeroRecoversAfterTwelveSeconds() {
        val g = game(0, false, mp = 100)
        g.zone = Zone.SAFE
        g.safeWait = 30_000L
        CaptureService.active = true
        val start = SystemClock.uptimeMillis()
        val oldStatus = g.status
        g.onRecheck = {
            if (SystemClock.uptimeMillis() - start >= 12_000L) hp = 100
        }
        assertEquals("계속", g.watch(12))
        assertEquals(100, g.hp)
        assertEquals(oldStatus, g.status)
        assertEquals(0, g.homeTaps)
        assertTrue(g.taps.isEmpty())
    }

    @Test fun safeZeroStopsAfterFortySeconds() {
        val g = game(0, false, mp = 100)
        g.zone = Zone.SAFE
        g.safeWait = 30_000L
        CaptureService.active = true
        val start = SystemClock.uptimeMillis()
        assertEquals("멈춤", g.watch(12))
        assertTrue(SystemClock.uptimeMillis() - start in 40_000L..42_000L)
        assertEquals(0, g.homeTaps)
        assertTrue(g.taps.isEmpty())
    }

    @Test fun safeZeroFindsRestartDuringRecheck() {
        val g = game(0, false, mp = 100)
        g.zone = Zone.SAFE
        g.safeWait = 30_000L
        CaptureService.active = true
        val start = SystemClock.uptimeMillis()
        g.onRecheck = {
            if (SystemClock.uptimeMillis() - start >= 12_000L) open = true
        }
        assertEquals("사망", g.watch(12))
        assertTrue(SystemClock.uptimeMillis() - start in 12_500L..14_000L)
        assertEquals(0, g.homeTaps)
        assertTrue(g.taps.isEmpty())
    }

    @Test fun normalZeroIgnoresSafeWait() {
        val g = game(0, false, mp = 100)
        g.zone = Zone.NORMAL
        g.safeWait = 30_000L
        CaptureService.active = true
        val start = SystemClock.uptimeMillis()
        assertEquals("계속", g.watch(9))
        assertEquals(0, g.homeTaps)
        assertEquals("멈춤", g.watch(3))
        assertTrue(SystemClock.uptimeMillis() - start in 10_000L..12_000L)
        assertEquals(1, g.homeTaps)
        assertTrue(g.taps.isEmpty())
    }

    @Test fun noWindowUsesFallbackOnce() {
        val g = game(0, false)
        g.homeAvailable = false
        assertEquals("멈춤", g.watch(12))
        assertEquals(1, g.homeTaps)
        assertEquals(false, g.watchingDeath())
    }

    @Test fun movedBarDoesNotPressHome() {
        val g = game(0, true)
        g.moved = true
        assertEquals("멈춤", g.watch(12))
        assertEquals(0, g.homeTaps)
        assertTrue(g.taps.isEmpty())
    }

    @Test fun aliveOnlyClosesWindow() {
        game(100, true).let { assertEquals("계속", it.watch(10)); assertEquals(listOf("Cancel"), it.taps) }
        game(100, false).let { assertEquals("계속", it.watch(30)); assertTrue(it.taps.isEmpty()) }
        // 1~3%는 살아 있는지 확실하지 않음 → 아무것도 누르지 않음
        game(2, true).let { assertEquals("계속", it.watch(20)); assertTrue(it.taps.isEmpty()) }
    }
    /** 채팅창이 커지면 HP 바가 올라가 0 으로 읽힘 → 창이 열려 있어도 누르지 않고 멈춤 */
    @Test fun movedBarIsNotDeath() {
        game(0, true).let { it.moved = true; assertEquals("계속", it.watch(9)); assertEquals("멈춤", it.watch(3)); assertTrue(it.taps.isEmpty()) }
        // Doo 캡처의 HP 바 부분 (기준 좌표 760,736 에서 120x60)
        val raw = listOf("../common/src/test/resources/hp_moved.ppm", "common/src/test/resources/hp_moved.ppm").map { java.io.File(it) }.first { it.exists() }.readBytes(); val img = raw.copyOfRange(raw.size - 120 * 60 * 3, raw.size)
        val real = { x: Int, y: Int -> val cx = x - 760; val cy = y - 736
            if (cx !in 0 until 120 || cy !in 0 until 60) 0x404048 else { val o = (cy * 120 + cx) * 3; ((img[o].toInt() and 0xff) shl 16) or ((img[o + 1].toInt() and 0xff) shl 8) or (img[o + 2].toInt() and 0xff) } }
        assertTrue(redBarAt(real)!! in 755..770)
        assertEquals(null, redBarAt { _, _ -> 0x404048 })
        // 빨간 바닥처럼 넓은 것은 바가 아님
        assertEquals(null, redBarAt { _, y -> if (y in 660..740) 0xA02010 else 0x404048 })
    }
    @Test fun oneGlimpseIsNotDeath() {
        val d = DeathWatch()
        assertEquals(DeathWatch.Act.NONE, d.feed(1000, 0, 50, true, true))
        assertEquals(DeathWatch.Act.NONE, d.feed(1600, 0, 50, false, true))
        assertEquals(DeathWatch.Act.NONE, d.feed(2200, 0, 50, true, true))
        assertEquals(DeathWatch.Act.DEAD, d.feed(2800, 0, 50, true, true))
    }
    @Test fun restartUpToThreeTimes() {
        game(0, true).let { assertTrue(it.restart()); assertEquals(1, it.taps.size) }
        game(0, true, 3).let { assertTrue(it.restart()); assertEquals(3, it.taps.size) }
        game(0, true, 9).let { assertEquals(false, it.restart()); assertEquals(List(3) { "Restart" }, it.taps) }
        // 그 사이 HP가 돌아왔으면 누르지 않음
        game(100, true).let { assertTrue(it.restart()); assertTrue(it.taps.isEmpty()) }
    }
    /** 재개를 끈 ATS 매니저: Restart → 안전존 확인 → 종료 */
    @Test fun stopsInTownAfterRestart() {
        val g = game(0, true)
        g.toTown = true
        Prefs(Robolectric.buildService(App.service).create().get()).deathResume = false
        CaptureService.active = true
        g.zone = Zone.SAFE
        assertEquals(false, g.die())
        assertEquals(listOf("Restart"), g.taps)
        assertTrue(Prefs(Robolectric.buildService(App.service).create().get()).lastStop.contains("마을로 돌아온 뒤 멈췄어요"))
        assertEquals(false, g.watchingDeath())
    }
    @Test fun stopsWithWarningWhenTownIsNotSeen() {
        val g = game(0, true)
        g.toTown = true
        Prefs(Robolectric.buildService(App.service).create().get()).deathResume = false
        CaptureService.active = true
        assertEquals(false, g.die())
        assertTrue(Prefs(Robolectric.buildService(App.service).create().get()).lastStop.contains("확인하지 못했으니"))
    }
    @Test fun hiddenSlotIsReadAgainAfterMovingCursor() {
        val g = game(100, false)
        g.slots = { k -> if (k == 6 && g.chats == 0) "?" else "22" }
        val r = g.counts(5 to "축순", 6 to "귀환")
        assertEquals(listOf(22, 22), r.map { it.exact })
        assertEquals(1, g.chats)
    }
    @Test fun readableSlotsDoNotTouchChat() {
        val g = game(100, false)
        g.slots = { "22" }
        assertEquals(listOf(22), g.counts(6 to "귀환").map { it.exact })
        assertEquals(0, g.chats)
    }
    @Test fun stillHiddenSlotTouchesChatOnlyOnce() {
        val g = game(100, false)
        g.slots = { "?" }
        assertEquals(false, g.counts(6 to "귀환").single().known)
        assertEquals(1, g.chats)
    }
    @Test fun lowerExpAfterDeathStops() {
        val g = game(100, false)
        g.expHunt = Report.Exp(45, 50.0)
        g.exp = Report.Exp(45, 45.0)
        assertTrue(g.loss(true)!!.fatal)
        g.exp = Report.Exp(45, 51.0)
        assertEquals(null, g.loss(true))
    }
    @Test fun entryStopsAfterTwoRounds() {
        val g = game(100, false)
        g.zone = Zone.SAFE
        assertEquals(listOf("AGAIN", "AGAIN", "REST", "AGAIN", "AGAIN"), List(5) { g.entry() })
        assertTrue(g.entry().contains("또 3번 실패"))
    }
    @Test fun entryFailGoesHomeAgainUntilTownIsSeen() {
        val g = game(100, false)
        g.zone = Zone.COMBAT
        var homes = 0
        assertEquals("AGAIN", g.entry { homes++; g.zone = Zone.SAFE })
        assertEquals(1, homes)
        g.zone = Zone.COMBAT
        assertTrue(g.entry().contains("마을을 확인하지 못해"))
    }
    @Test fun departureNeedsHpAgain() {
        assertEquals(true, game(95, false).departs())
        assertEquals(false, game(80, false).departs())
    }
    @Test fun deathResumeOffStopsAtFirstWithoutRestartOrWait() {
        val g = game(0, true)
        val p = Prefs(Robolectric.buildService(App.service).create().get())
        p.deathResume = false
        p.deathWaitMin = 1
        CaptureService.active = true
        val start = SystemClock.uptimeMillis()
        assertEquals(false, g.die())
        assertTrue(g.taps.isEmpty())
        assertTrue(SystemClock.uptimeMillis() - start < 1000L)
    }
    @Test fun startsOverThenStopsAtThird() {
        val g = game(0, true)
        val p = Prefs(Robolectric.buildService(App.service).create().get())
        p.deathResume = true
        p.deathWaitMin = 0
        CaptureService.active = true
        assertTrue(g.die()); assertEquals(listOf("Restart"), g.taps)
        g.hp = 0; g.open = true; assertTrue(g.die())
        g.hp = 0; g.open = true; val n = g.taps.size
        assertEquals(false, g.die()); assertEquals(n, g.taps.size)
    }
}
