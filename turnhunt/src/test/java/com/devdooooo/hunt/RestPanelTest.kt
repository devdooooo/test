package com.devdooooo.hunt

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w780dp-h360dp-land-xxhdpi")
class RestPanelTest {
    private fun tick(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun windows(): List<View> {
        val g = Class.forName("android.view.WindowManagerGlobal")
        val i = g.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        return (g.getDeclaredField("mViews").apply { isAccessible = true }.get(i) as List<View>).toList()
    }

    private fun all(v: View): List<View> = listOf(v) +
        if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun panel() = windows().lastOrNull { w ->
        all(w).any { it is TextView && (it.text == "실시간 설정" || it.text == "저장했어요") }
    }

    private fun shown() = panel()?.visibility == View.VISIBLE

    private fun bar() = windows().flatMap { all(it) }.first { v ->
        v is BarButton && all(v).any { it is TextView && it.text == "설정" }
    }

    private fun restReady(s: TapService, value: Boolean) {
        HunterBase::class.java.getDeclaredField("restReady").apply { isAccessible = true }.set(s.hunter, value)
        s.live.sync()
        tick(50)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun panelFollowsRestWithoutHuntGuard() {
        val s = Robolectric.buildService(App.service).create().get()
        s.front.packages = { listOf("com.ncsoft.lineageclassic") }
        TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s)
        tick(50)
        Hunter::class.java.getDeclaredField("job").apply { isAccessible = true }.set(s.hunter, kotlinx.coroutines.Job())
        s.refreshPlay()
        tick(50)
        try {
            CaptureService.reading = Reading(Zone.SAFE, 50, 80, true)
            check(s.hunter.huntGuard == null)
            check(!s.hunter.huntReady)
            check(!s.hunter.restReady)
            bar().performClick()
            tick(50)
            check(!shown()) { "회복 전인데 설정 창이 보여요" }

            restReady(s, true)
            check(s.hunter.huntGuard == null)
            check(shown()) { "MP 회복 중인데 설정 창이 안 보여요" }

            CaptureService.reading = Reading(Zone.SAFE, 50, 0, true)
            s.live.sync()
            tick(50)
            check(!shown()) { "HP를 못 읽었는데 설정 창이 보여요" }

            CaptureService.reading = Reading(Zone.SAFE, 50, 80, true)
            s.live.sync()
            tick(50)
            check(shown()) { "HP가 정상인데 설정 창이 안 보여요" }

            restReady(s, false)
            check(!shown()) { "MP 회복이 끝났는데 설정 창이 남아 있어요" }
        } finally {
            restReady(s, false)
            s.onHuntEnded("시험", true)
            tick(50)
            CaptureService.reading = null
        }
    }
}
