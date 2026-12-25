package com.devdooooo.hunt

import android.app.KeyguardManager
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 화면 공유가 끊겼을 때: 귀환을 누르고 알리며 멈춤, 굳은 공유 정리, 끊긴 이유 구별 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class ShareLostTest {
    private class Game(svc: TapService, val works: (Spot) -> Boolean) : HunterBase(svc) {
        override suspend fun normalHome(n: Int) = false
        override fun outOfGame() = false
        val pressed = ArrayList<Spot>()
        /** 정해 둔 버튼이 없을 때 앱별 방법 (요정사냥 = 귀환 주문서) */
        var blind: String? = "귀환 주문서"; var blindN = 0
        override suspend fun pressHomeBlind(): String? { blindN++; return blind }
        override val homeWaitMs = 0L
        override suspend fun pressHome(s: Spot): Boolean { if (works(s)) pressed += s; return works(s) }
        override suspend fun pause(ms: Long) { SystemClock.sleep(ms) }
        override fun noteQty(failed: Boolean, msg: String) {}
        override fun noteBuy(msg: String) {}
        override fun noteFail(msg: String, crops: List<android.graphics.Bitmap>) {}
        override suspend fun openBiusTalk() = false
        override suspend fun tapTpl(name: String, timeout: Long, after: Long, double: Boolean) = false
        override suspend fun closeWindows() {}
        fun check(r: Reading?): Stop? = runBlocking { try { checkDeath(r); null } catch (e: Stop) { e } }
    }

    private lateinit var svc: TapService
    private val hunting = Reading(Zone.COMBAT, 50, 80, true)
    private val inn = Reading(Zone.SAFE, 50, 80, false)
    @Before fun setUp() { svc = Robolectric.buildService(App.service).create().get(); CaptureService.frameAt = 0L; CaptureService.active = true }
    @After fun clear() { CaptureService.active = false; CaptureService.broken = false }

    @Test fun workingShareKeepsGoing() {
        val g = Game(svc) { true }
        assertNull(g.check(hunting)); assertTrue(g.pressed.isEmpty())
    }

    /** 사냥터: 묶음마다 첫 버튼 하나씩만 누르고 다시 시도 없이 멈춤 */
    @Test fun brokenShareGoesHomeAndStops() {
        CaptureService.broken = true
        val g = Game(svc) { true }; val e = g.check(hunting)!!
        assertTrue(e.fatal); assertFalse(e.done)
        assertEquals(App.homeKeys.map { it.first() }, g.pressed); assertEquals(if (App.homeKeys.isEmpty()) 1 else 0, g.blindN)
        assertTrue(e.msg.contains("▶") && e.msg.contains("도착했는지는 못 봤으니"))
        // 화면을 한 번도 못 읽었어도 누름
        assertEquals(App.homeKeys.size, Game(svc) { true }.also { it.check(null) }.pressed.size)
    }

    /** 첫 버튼을 안 정했으면 다음 버튼 */
    @Test fun fallsBackToNextKey() {
        CaptureService.broken = true
        val first = App.homeKeys.firstOrNull()?.first()
        val g = Game(svc) { it != first }; g.check(hunting)
        assertEquals(App.homeKeys.mapNotNull { l -> l.firstOrNull { it != first } }, g.pressed)
    }

    @Test fun safePlaceIsNotLeft() {
        CaptureService.broken = true
        val g = Game(svc) { true }; assertNotNull(g.check(inn)); assertTrue(g.pressed.isEmpty())
    }

    @Test fun saysWhenItCouldNotGoHome() {
        CaptureService.broken = true
        assertTrue(Game(svc) { false }.also { it.blind = null }.check(hunting)!!.msg.contains("귀환을 못 눌렀어요"))
    }

    /** 멈춘 뒤 굳은 공유를 꺼서, 다음 ▶ 때 화면 공유 허용 창이 다시 뜸. 멀쩡한 공유는 그대로 */
    @Test fun brokenShareIsClosedAfterStop() {
        svc.onHuntEnded("시험", false); assertTrue(CaptureService.active)
        CaptureService.broken = true
        svc.onHuntEnded("시험", false); assertFalse(CaptureService.active); assertFalse(CaptureService.broken)
        assertEquals(CaptureService::class.java.name, shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).nextStoppedService.component!!.className)
    }

    @Test fun tellsWhyItEnded() {
        assertEquals(ShareLog.Why.APP, ShareLog.why("종료 누름", false, true))
        assertEquals(ShareLog.Why.LOCKED, ShareLog.why(null, false, true))
        assertEquals(ShareLog.Why.LOCKED, ShareLog.why(null, true, true))
        assertEquals(ShareLog.Why.SCREEN_OFF, ShareLog.why(null, false, false))
        assertEquals(ShareLog.Why.SYSTEM, ShareLog.why(null, true, false))
    }

    /** 실제 잠금·화면 상태를 읽어 이유를 정하고, 멈춤 알림에 붙임 */
    @Test fun stopMessageHasTheReason() {
        val power = shadowOf(svc.getSystemService(PowerManager::class.java)); val key = shadowOf(svc.getSystemService(KeyguardManager::class.java))
        power.turnScreenOn(false); key.setKeyguardLocked(true)
        CaptureService.active = false
        ShareLog.started(svc); ShareLog.ended(svc, "시험", null)
        assertEquals(ShareLog.Why.LOCKED, ShareLog.lastWhy)
        svc.onHuntEnded("화면 녹화가 꺼졌어요", false)
        assertTrue(Prefs(svc).lastStop.contains("화면이 잠긴 상태에서"))
        power.turnScreenOn(true); key.setKeyguardLocked(false)
        ShareLog.started(svc); assertNull(ShareLog.lastWhy)
        ShareLog.ended(svc, "시험", "종료 누름"); assertNull(ShareLog.lastWhy)
    }
}
