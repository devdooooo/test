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

/** 사망 = HP 0 + 리스타트 창 두 번. 살아 있으면 창만 닫음. 창이 없으면 누르지 않고 멈춤 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class DeathTest {
    /** [hp] = 지금 HP, [open] = 리스타트 창이 열려 있음, [closesAfter] = Restart 를 몇 번 눌러야 창이 닫히는지 */
    private class Game(svc: TapService, var hp: Int, var open: Boolean, val closesAfter: Int = 1, val mp: Int = 50) : HunterBase(svc) {
        override suspend fun normalHome(n: Int) = false
        override fun outOfGame() = false
        val taps = ArrayList<String>()
        /** 채팅창이 커서 HP 바가 다른 자리에 있음 */
        var moved = false
        override suspend fun hpBarShown() = moved
        override suspend fun pause(ms: Long) { SystemClock.sleep(ms); show() }
        fun show() { CaptureService.reading = Reading(Zone.NORMAL, mp, hp, false) }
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
        // 창이 없으면 10초까지는 다시 확인, 그 뒤 누르지 않고 멈춤 (MP도 0이면 15초)
        game(0, false).let { assertEquals("계속", it.watch(9)); assertEquals("멈춤", it.watch(3)); assertTrue(it.taps.isEmpty()) }
        game(0, false, mp = 0).let { assertEquals("계속", it.watch(14)); assertEquals("멈춤", it.watch(3)) }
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
    @Test fun startsOverThenStopsAtThird() {
        val g = game(0, true); Prefs(Robolectric.buildService(App.service).create().get()).deathWaitMin = 0
        CaptureService.active = true
        assertTrue(g.die()); assertEquals(listOf("Restart"), g.taps)
        g.hp = 0; g.open = true; assertTrue(g.die())
        g.hp = 0; g.open = true; val n = g.taps.size
        assertEquals(false, g.die()); assertEquals(n, g.taps.size)
    }
}
