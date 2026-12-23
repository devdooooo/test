package com.devdooooo.hunt

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 홈: 정식 인증은 맨 아래, 필요할 때만 맨 위 한 줄. 인증키 입력는 접혀 있음 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class LicensePageTest {
    @Test fun homeOrder() {
        val g = SettingsPage(); g.tab(0)
        val lic = g.card("인증"); val home = lic.parent as ViewGroup
        check(home.getChildAt(home.childCount - 1) === lic)
        val top = g.all(home).filterIsInstance<android.widget.TextView>().first { it.text.contains("인증하러 가기") }
        check(home.indexOfChild(top) == 0)
        // 접혀 있다가 맨 위 한 줄을 누르면 펼쳐짐
        check(g.texts(lic).none { it.startsWith("🔑") }); top.performClick(); check(g.texts(lic).any { it.startsWith("🔑") })
        // 인증된 기기는 한 줄이 안 보임
        g.app.getSharedPreferences("lic", 0).edit().putString("serverUrl", "https://x").putLong("sAt", System.currentTimeMillis()).putString("sExpiry", "20991231").commit()
        check(License.isLicensed(g.app))
        val g2 = SettingsPage(); g2.tab(0)
        check(g2.texts(g2.card("인증").parent as ViewGroup).none { it.contains("인증하러 가기") })
    }

    @Test fun keyIsFolded() {
        val g = SettingsPage()
        val a = Robolectric.buildActivity(LicenseActivity::class.java).create().start().resume().visible().get()
        val v = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ScrollView
        fun btn(s: String) = g.all(v).filterIsInstance<android.widget.TextView>().firstOrNull { it.text.startsWith(s) }
        check(g.all(v).none { it is EditText } && btn("등록") == null)
        btn("인증키 입력")!!.performClick()
        check(g.all(v).any { it is EditText } && btn("등록") != null)
        btn("인증키 입력")!!.performClick(); check(btn("등록") == null)
    }
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) @Test fun tempPages() = SettingsPage().pages() // TEMP
}
