package com.devdooooo.hunt

import android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.util.concurrent.TimeUnit

/** 실제 접근성 창 목록으로: 사냥 중 키보드가 3초 넘게 보일 때만 뒤로 키를 한 번 누름 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land-420dpi")
class KeyboardFrontTest {
    private val s = Robolectric.buildService(App.service).create().get()
    private val size = Util.screenSize(s)
    private fun window(id: Int, type: Int, rect: Rect, pkg: String? = null) = AccessibilityWindowInfo.obtain().also {
        val w = shadowOf(it)
        w.setId(id); w.setType(type); w.setBoundsInScreen(rect)
        if (pkg != null) w.setRoot(AccessibilityNodeInfo.obtain().apply { packageName = pkg })
    }
    private fun show(keyboard: Boolean, game: String = "com.ncsoft.community") = shadowOf(s).setWindows(listOfNotNull(
        if (keyboard) window(2, AccessibilityWindowInfo.TYPE_INPUT_METHOD, Rect(0, size.y / 2, size.x, size.y)) else null,
        window(if (game.startsWith("com.nc")) 1 else 3, AccessibilityWindowInfo.TYPE_APPLICATION, Rect(0, 0, size.x, size.y), game)))
    private fun pass(ms: Long) { ShadowSystemClock.advanceBy(ms, TimeUnit.MILLISECONDS); s.front.onTick() }
    private fun backs() = shadowOf(s).globalActionsPerformed.count { it == GLOBAL_ACTION_BACK }
    private fun running(on: Boolean) = Hunter::class.java.getDeclaredField("job").apply { isAccessible = true }
        .set(s.hunter, if (on) kotlinx.coroutines.Job() else null)
    @After fun end() = running(false)

    @Test fun afterThreeSeconds() {
        running(true); show(true)
        pass(1000); pass(2900); check(backs() == 0)
        pass(200); check(backs() == 1) { backs() }
        show(false); repeat(8) { pass(700) }; check(backs() == 1)
    }

    @Test fun leavesOthersAlone() {
        show(true); repeat(8) { pass(700) }; check(backs() == 0)            // 정지 중
        running(true); show(false); repeat(8) { pass(700) }; check(backs() == 0)   // 키보드 없음
        show(true, "com.other.app"); repeat(8) { pass(700) }; check(backs() == 0)  // 다른 앱이 앞
        shadowOf(s).setWindows(emptyList()); repeat(8) { pass(700) }; check(backs() == 0)  // 목록을 못 읽음
    }

    @Test fun restsWhileAppTypes() = runBlocking {
        running(true); show(true); pass(1000)
        s.hunter.typing { repeat(10) { pass(700) }; s.hunter.typing { pass(700) }; repeat(6) { pass(700) } }
        check(backs() == 0)
        pass(2900); check(backs() == 0)
        pass(200); check(backs() == 1) { backs() }
    }

    @Test fun typingEndsOnFailure() = runBlocking {
        running(true); show(true); pass(1000)
        runCatching { s.hunter.typing { error("입력 실패") } }
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).run {
            launch { s.hunter.typing { kotlinx.coroutines.awaitCancellation() } }
        }
        pass(4000); check(backs() == 0)
        job.cancel(); job.join()
        pass(3100); check(backs() == 1) { backs() }
    }

    @Test fun dangerWhileAppTypes() = runBlocking {
        running(true); show(true); pass(1000)
        s.hunter.typing { s.front.beforeDanger() }
        check(backs() == 1) { backs() }
    }

    @Test fun dangerIsImmediate() = runBlocking {
        running(true); show(false); pass(1000)
        s.front.beforeDanger(); check(backs() == 0)
        show(true); pass(1000)
        s.front.beforeDanger(); check(backs() == 1) { backs() }
        // 확인하는 사이 사라졌으면 안 누름
        show(false); pass(1000); show(true); pass(1000); show(false)
        s.front.beforeDanger(); check(backs() == 1) { backs() }
    }
}
