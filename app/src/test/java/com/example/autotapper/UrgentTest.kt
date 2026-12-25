package com.example.autotapper

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** 위험할 때 누르는 HP 이벤트가 다른 터치보다 먼저 (Doo 12/25) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class UrgentTest {
    private val ev = listOf(HpEv(80, "F7"), HpEv(35, "F12"))

    @Test fun lowerEventSkipsCooldown() {
        val g = HpGate()
        check(g.feed(5000, 78, ev, true, 1000)?.pct == 80)
        check(g.feed(5200, 30, ev, true, 1000)?.pct == 35)      // 0.2초 뒤라도 더 위험하면 바로
        check(g.feed(5400, 28, ev, true, 1000) == null)         // 한 번만
        check(g.feed(5600, 95, ev, true, 1000) == null)         // 회복 → 다시 준비
        check(g.feed(5800, 79, ev, true, 1000) == null)         // 덜 위험한 것은 재실행 대기를 지킴
        check(g.feed(6300, 79, ev, true, 1000)?.pct == 80)
    }

    @Test fun lowestOnly() {
        val g = HpGate()
        check(g.feed(5000, 30, ev, false, 1000) == null)        // 멈춰 있으면 안 누르고 준비도 그대로
        check(g.feed(5100, 30, ev, true, 1000)?.pct == 35)
        check(g.feed(9000, 30, ev, true, 1000) == null)         // 80% 이벤트도 같이 쓴 것으로 침
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun urgentTapIsNotCancelled() {
        val s = Robolectric.buildService(TapService::class.java).create().get()
        val sh = Shadows.shadowOf(s as android.accessibilityservice.AccessibilityService)
        fun xs() = sh.gesturesDispatched.map { val b = android.graphics.RectF(); it.description().getStroke(0).path.computeBounds(b, true); Math.round(b.left) }
        fun tick(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
        s.triggerUrgent(900f to 100f); s.triggerRepeat(200f, 100f, 1, 100)
        tick(60); println("[60ms] ${xs()}"); check(xs() == listOf(900))   // 50ms 터치가 끝나기 전에는 끼어들지 않음
        tick(200); println("[260ms] ${xs()}"); check(xs() == listOf(900, 200))
    }
}
