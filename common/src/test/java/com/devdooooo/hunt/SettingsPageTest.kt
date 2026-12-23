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
        val t = every(a.window.decorView).filterIsInstance<TextView>().filter { it.text.toString() == title }.let { l -> l.firstOrNull { (it.parent as View).contentDescription?.startsWith("$title, ") == true } ?: l.first() }
        return t.parent.parent as ViewGroup
    }
    fun texts(v: View) = all(v).filterIsInstance<TextView>().map { it.text.toString() }
    fun tap(v: View, label: String) { all(v).first { it.contentDescription == label && it.hasOnClickListeners() }.performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    fun type(v: View, what: String, s: String) = (all(v).first { it.contentDescription == what } as TextView).setText(s)

    /** 아래쪽 탭을 골라 그 화면을 실제로 배치 */
    fun tab(i: Int) { val bar = (a.window.decorView.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup
        bar.getChildAt(i).performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }

    /** 제목을 눌러 접거나 펼침 */
    fun fold(v: View, name: String) { all(v).first { it.contentDescription?.startsWith("$name, ") == true }.performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    /** 나란히 놓인 큰 버튼의 글자가 모두 한 줄이고 잘리지 않는지 */
    fun oneLine(v: View) = all(v).filterIsInstance<TextView>().filter { it.maxLines == 1 && it.contentDescription != null && it.hasOnClickListeners() && it !is android.widget.EditText }.also { check(it.isNotEmpty()) }.forEach {
        check(it.lineCount == 1 && it.layout.getLineEnd(0) == it.text.length && it.layout.getLineWidth(0) <= it.width - it.paddingLeft - it.paddingRight + 1) { "${it.text}: ${it.lineCount}줄 ${it.layout.getLineWidth(0)} / ${it.width}" }
    }

    fun picture(v: View, name: String) { // TEMP
        v.viewTreeObserver.dispatchOnPreDraw() // TEMP
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(App.theme.bg) } // TEMP
        v.draw(android.graphics.Canvas(b)); val o = java.io.ByteArrayOutputStream() // TEMP
        android.graphics.Bitmap.createScaledBitmap(b, 576, v.height * 576 / v.width, true).compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, o) // TEMP
        java.util.Base64.getEncoder().encodeToString(o.toByteArray()).chunked(3000).forEach { println("IMG|$name|$it") } // TEMP
    } // TEMP
    fun every(v: View): List<View> = all(v) // TEMP
    fun openAll(v: View) { for (n in 1..3) all(v).filter { it.contentDescription?.endsWith(", 접힘") == true }.forEach { it.performClick() }; org.robolectric.shadows.ShadowLooper.idleMainLooper() } // TEMP
    fun pages() { for ((i, n) in listOf("1홈", "2버튼", "3사냥", "4기록", "5이미지").withIndex()) { tab(i); val v = card(listOf("상태", "퍼플 버튼", "사냥터", "문제 신고", "이미지 등록 상태")[i]).parent as View; picture(v, "${n}a"); openAll(v); picture(v, "${n}b") } } // TEMP
}
