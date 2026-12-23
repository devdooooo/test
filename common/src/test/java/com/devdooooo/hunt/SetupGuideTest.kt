package com.devdooooo.hunt

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** '처음 설정 (한 번만)' 안내: 1번 → 2번 → 3번(접근성 다시) → 4번 알림 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class SetupGuideTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun oneByOne() {
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        nm.setNotificationsEnabled(false); shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val c = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        val a = c.get()
        fun guide() = all(a.window.decorView).first { it is SetupGuide } as SetupGuide
        fun texts() = all(guide()).filterIsInstance<TextView>().map { it.text.toString() }
        fun now(n: Int) = check(texts().filter { it.contains("지금 할 차례") }.let { it.size == 1 && it[0].startsWith("${n}번") }) { "${n}번 차례가 아님: ${texts()}" }
        fun press(b: String): String? {
            all(guide()).filterIsInstance<TextView>().first { it.text.toString() == b }.performClick()
            val act = shadowOf(a).nextStartedActivity?.action
            c.pause().resume(); return act
        }
        now(1); check(texts().any { it.startsWith("설치된 앱 → ${App.title}을 반드시 한 번 눌러 주세요.") }); picture(guide(), "1")
        check(press("1번 접근성 설정 열기") == Settings.ACTION_ACCESSIBILITY_SETTINGS); now(2); picture(guide(), "2")
        // 1번을 다시 눌러도 2번을 건너뛰지 않음
        press("1번 접근성 설정 열기"); now(2)
        check(press("2번 앱 정보 열기") == Settings.ACTION_APPLICATION_DETAILS_SETTINGS); now(3); picture(guide(), "3")
        check(press("3번 접근성 설정 다시 열기") == Settings.ACTION_ACCESSIBILITY_SETTINGS); now(3)
        // 접근성이 켜지면 1~3번은 한 줄로, 알림이 남아 있으면 4번은 계속 보임
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(app, App.service).flattenToString())
        c.pause().resume(); now(4); check(texts().none { it.contains("다시 열기") }); picture(guide(), "4")
        nm.setNotificationsEnabled(true); c.pause().resume()
        check(texts() == listOf("✓ 처음 설정이 모두 끝났어요")) { "${texts()}" }
        // 나중에 접근성만 꺼지면 다시 켜기(3번)부터
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        c.pause().resume(); now(3)
    }

    /** 1번에서 바로 켜지면 2·3번 없이 4번으로, 안드로이드 12 이하는 2번 없이 3번으로 */
    @Test fun skips() {
        check(SetupGuide.step(a11y = true, noti = false, saved = 2) == 4 && SetupGuide.step(true, true, 1) == 0)
        check(SetupGuide.after(1, 1, 33) == 2 && SetupGuide.after(1, 1, 31) == 3 && SetupGuide.after(3, 1, 34) == 3)
    }

    private fun picture(v: View, name: String) {
        val w = (330 * app.resources.displayMetrics.density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, w, v.measuredHeight)
        val b = android.graphics.Bitmap.createBitmap(w, v.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        v.draw(android.graphics.Canvas(b))
        java.io.ByteArrayOutputStream().also { o -> android.graphics.Bitmap.createScaledBitmap(b, w / 2, v.height / 2, true).compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, o) } // TEMP
            .toByteArray().let { java.util.Base64.getEncoder().encodeToString(it) }.chunked(3000).forEach { println("IMG|$name|$it") } // TEMP
    }
}
