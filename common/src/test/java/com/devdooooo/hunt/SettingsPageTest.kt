package com.devdooooo.hunt

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/** 시험이 실제 인증 서버(시트)에 접속하지 않게: 없는 주소를 넣고 6시간 동안 다시 받지 않음 */
fun offline() { RuntimeEnvironment.getApplication().getSharedPreferences("lic", 0).edit().putString("serverUrl", "https://x").putLong("urlAt", System.currentTimeMillis()).commit() }

/** 설정 화면을 열어 글자를 찾고 누르는 시험 도우미 */
class SettingsPage {
    val app get() = RuntimeEnvironment.getApplication()
    init { offline() }
    val a = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
    fun all(v: View): List<View> = if (v.visibility != View.VISIBLE) emptyList() else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    /** 사냥(턴) 설정 탭의 카드 */
    fun card(title: String): ViewGroup {
        fun every(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { every(v.getChildAt(it)) } else emptyList()
        val t = every(a.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == title }
        return t.parent.parent as ViewGroup
    }
    fun texts(v: View) = all(v).filterIsInstance<TextView>().map { it.text.toString() }
    fun tap(v: View, label: String) { all(v).first { it.contentDescription == label && it.hasOnClickListeners() }.performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    fun type(v: View, what: String, s: String) = (all(v).first { it.contentDescription == what } as TextView).setText(s)

    /** 아래쪽 탭을 골라 그 화면을 실제로 배치 */
    fun tab(i: Int) { val bar = (a.window.decorView.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup
        bar.getChildAt(i).performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
}
