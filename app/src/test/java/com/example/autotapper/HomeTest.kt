package com.example.autotapper

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** 홈 화면에서는 바·영역 표시가 하나도 안 남고, 돌아오면 바가 다시 보임 (Doo 12/24) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class HomeTest {
    private val home = "com.sec.android.app.launcher"
    private val game = "com.ncsoft.community"

    private fun shown(): Int {
        val g = Class.forName("android.view.WindowManagerGlobal"); val i = g.getMethod("getInstance").invoke(null)
        val f = g.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") return (f.get(i) as List<View>).count { it.visibility == View.VISIBLE }
    }
    private fun tick(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun TapService.go(pkg: String, cls: String = "$pkg.Main"): Int {
        @Suppress("DEPRECATION") val e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        e.packageName = pkg; e.className = cls; onAccessibilityEvent(e); tick(500)
        return shown().also { println("[$pkg $cls] 창 $it") }
    }

    @Test fun nothingOnHome() {
        val pm = Shadows.shadowOf(RuntimeEnvironment.getApplication().packageManager)
        for (p in listOf(home, "com.android.settings")) ComponentName(p, "$p.Home").let {
            pm.addActivityIfNotPresent(it)
            pm.addIntentFilterForActivity(it, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) })
        }
        val s = Robolectric.buildService(TapService::class.java).create().get()
        val p = Prefs(s); p.debuffEnabled = true
        TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s); tick(500)
        check(s.go(game) == 1)
        // 영역 설정을 열어 둔 채 홈으로
        val bar = TapService::class.java.getDeclaredField("bar").apply { isAccessible = true }.get(s) as ViewGroup
        (TapService::class.java.getDeclaredField("areaBtn").apply { isAccessible = true }.get(s) as View).performClick(); tick(100)
        check(shown() > 1) { "영역 표시가 안 열림" }
        check(s.go(home) == 0)
        // 홈에서 뜨는 토스트·키보드·알림창에는 다시 안 나옴
        check(s.go(s.packageName, "android.widget.Toast\$TN") == 0)
        check(s.go("com.samsung.android.honeyboard", "android.inputmethodservice.SoftInputWindow") == 0)
        check(s.go("com.android.systemui", "com.android.systemui.Shade") == 0)
        s.resetOverlay(); tick(500); check(shown() == 0) { "홈에서 다시 띄우기" }
        check(s.go(game) == 1)
        check(bar !== TapService::class.java.getDeclaredField("bar").apply { isAccessible = true }.get(s))
        // 실행 중 홈 → 일시정지 + 숨김, 돌아오면 바만 보임 (▶ 는 직접)
        p.running = true
        check(s.go(home) == 0 && !p.running)
        check(s.go(game, "android.app.Dialog") == 1)
        check(s.go("com.android.settings") == 1)
        s.hideOverlay(); s.go(home); check(s.go(game) == 0) { "[종료]로 닫은 바가 다시 나옴" }
    }
}
