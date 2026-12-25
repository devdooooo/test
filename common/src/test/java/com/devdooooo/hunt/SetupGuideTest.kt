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

/** '처음 설정 (한 번만)' 안내: 1번 → 2번 → 3번(접근성 다시) → 4번 알림 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class SetupGuideTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    @Test fun oneByOne() {
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        nm.setNotificationsEnabled(false); shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        offline()
        val c = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        val a = c.get()
        fun guide() = all(a.window.decorView).first { it is SetupGuide } as SetupGuide
        fun texts() = all(guide()).filterIsInstance<TextView>().map { it.text.toString() }
        fun now(n: Int) = check(texts().filter { it.contains("◀ 지금 하기") }.let { it.size == 1 && it[0].startsWith("${n}번") }) { "${n}번 차례가 아님: ${texts()}" }
        fun press(b: String): String? {
            all(guide()).filterIsInstance<TextView>().first { it.text.toString() == b }.performClick()
            val act = shadowOf(a).nextStartedActivity?.action
            c.pause().resume(); return act
        }
        now(1); check(texts().any { it.startsWith("설치된 앱에서 ${App.titleObj} 꼭 한 번 눌러 주세요.") })
        check(press("1번 접근성 설정 열기") == Settings.ACTION_ACCESSIBILITY_SETTINGS); now(2)
        // 1번을 다시 눌러도 2번을 건너뛰지 않음
        press("1번 접근성 설정 열기"); now(2)
        check(press("2번 앱 정보 열기") == Settings.ACTION_APPLICATION_DETAILS_SETTINGS); now(3)
        check(press("3번 접근성 켜기") == Settings.ACTION_ACCESSIBILITY_SETTINGS); now(3)
        // 접근성이 켜져도 1~3번은 한 줄씩 남고, 알림이 남아 있으면 4번이 지금 할 일
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(app, App.service).flattenToString())
        c.pause().resume(); now(4); check(texts().containsAll(listOf("1번 접근성 설정 열기", "2번 앱 정보 열기", "3번 접근성 켜기"))) { "${texts()}" }
        nm.setNotificationsEnabled(true); c.pause().resume()
        check(texts() == listOf("✓ 처음 설정 완료", "1번 접근성 설정 열기", "✓ 완료", "2번 앱 정보 열기", "넘어가도 돼요",
            "3번 접근성 켜기", "✓ 완료", "4번 알림 허용", "✓ 완료")) { "${texts()}" }
        // 나중에 접근성만 꺼지면 다시 켜기(3번)부터
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        c.pause().resume(); now(3)
    }

    /** 권한 상태는 카드를 접어도 보이고, 누르면 그 설정 화면이 열림 (Doo 12/24) */
    @Test fun permissionStates() {
        val s = SettingsPage(); val a = s.a
        fun list() = s.all(a.window.decorView).first { it is PermissionList } as PermissionList
        fun row(name: String) = s.all(list()).first { it.contentDescription?.startsWith("$name, ") == true }
        fun state(name: String) = row(name).contentDescription.toString().substringAfter(", ")
        fun opened(name: String): String? { row(name).performClick(); return shadowOf(a).nextStartedActivity?.action }
        s.tab(0); s.card("처음 설정").let { c -> if (s.all(c).any { it is SetupGuide }) s.fold(c, "처음 설정") }
        check(s.all(a.window.decorView).none { it is SetupGuide }) { "카드가 안 접힘" }
        for (t in listOf(1, 0)) { s.tab(t); check(s.all(a.window.decorView).count { it.contentDescription == "플로팅 바 띄우기" && it.hasOnClickListeners() } == 1) { "플로팅 바 버튼이 안 보임" } }
        while (shadowOf(a).nextStartedActivity != null) Unit
        check(state("접근성") == "✗ 꺼짐" && state("제한된 설정 허용") == "직접 확인" && state("알림 접근") == "✗ 꺼짐")   // 공격 알림 텔레포트가 처음부터 켜져 있어 필요한 권한
        check(opened("접근성") == Settings.ACTION_ACCESSIBILITY_SETTINGS)
        check(opened("제한된 설정 허용") == Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        check(opened("알림 접근") == Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        check(opened("앱 설치 허용") == Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
        // 켜고 돌아오면 바로 바뀜
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(app, App.service).flattenToString())
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ComponentName(app, AttackNoti::class.java).flattenToString())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        SettingsActivity::class.java.getDeclaredMethod("onResume").apply { isAccessible = true }.invoke(a)
        check(state("접근성") == "✓ 켜짐" && state("알림 접근") == "✓ 켜짐" && state("제한된 설정 허용") == "직접 확인")
        // 공격 알림 텔레포트를 쓰는데 꺼져 있으면 필요한 것으로 표시
        check(PermissionList.state(on = false, need = true) == PermissionList.State.OFF)
    }

    /** 1번에서 바로 켜지면 2·3번 없이 4번으로, 안드로이드 12 이하는 2번 없이 3번으로 */
    @Test fun skips() {
        check(SetupGuide.step(a11y = true, noti = false, saved = 2) == 4 && SetupGuide.step(true, true, 1) == 0)
        check(SetupGuide.after(1, 1, 33) == 2 && SetupGuide.after(1, 1, 31) == 3 && SetupGuide.after(3, 1, 34) == 3)
    }
}
