package com.devdooooo.hunt

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/** 설정 화면을 열어 글자를 찾고 누르는 시험 도우미 */
class SettingsPage {
    val app get() = RuntimeEnvironment.getApplication()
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

    fun picture(v: View, name: String) {
        val w = (384 * app.resources.displayMetrics.density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, w, v.measuredHeight)
        v.viewTreeObserver.dispatchOnPreDraw()   // 가운데 정렬 입력칸의 글자 자리를 맞춤
        val b = android.graphics.Bitmap.createBitmap(w, v.height, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(App.theme.bg) }
        v.draw(android.graphics.Canvas(b))
        java.io.ByteArrayOutputStream().also { o -> android.graphics.Bitmap.createScaledBitmap(b, w / 2, v.height / 2, true).compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, o) } // TEMP
            .toByteArray().let { java.util.Base64.getEncoder().encodeToString(it) }.chunked(3000).forEach { println("IMG|$name|$it") } // TEMP
    }
}
