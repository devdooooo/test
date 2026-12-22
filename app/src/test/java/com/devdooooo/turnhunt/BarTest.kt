package com.devdooooo.turnhunt
import android.os.Looper
import android.view.*
import android.widget.*
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * 플로팅 바가 상태마다 맞게 보이는지 (Doo 12/22):
 * 시작 전·멈춘 뒤 = 위쪽 바만 / 동작 중 = 왼쪽 아래 바 + 로그만 / 접으면 왼쪽 맨 아래에 종료·녹화(관리자)·작은 ▲만
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class BarTest {
    fun views(): List<View> {
        val g = Class.forName("android.view.WindowManagerGlobal"); val i = g.getMethod("getInstance").invoke(null)
        val f = g.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") return (f.get(i) as List<View>).toList()
    }
    fun labels(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is BarButton -> listOf((v.getChildAt(1) as TextView).let { if (it.visibility == View.VISIBLE) it.text.toString() else "▲" })
        v is ViewGroup -> (0 until v.childCount).flatMap { labels(v.getChildAt(it)) }
        else -> emptyList()
    }
    fun show(t: String): List<String> {
        val out = views().filter { it.visibility == View.VISIBLE }.map { v ->
            val lp = v.layoutParams as WindowManager.LayoutParams
            val kind = if (v is TextView) "로그" else if (lp.gravity and Gravity.BOTTOM == Gravity.BOTTOM) "왼쪽아래바" else "위쪽바"
            "$kind y=${lp.y} w=${lp.width} ${labels(v)}"
        }
        println("[$t] 창 ${out.size}개: " + out.joinToString(" | ")); return out
    }
    fun btn(l: String): View { fun f(v: View): View? = if (v is BarButton && labels(v) == listOf(l)) v else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { f(v.getChildAt(it)) } else null
        return views().firstNotNullOf { f(it) } }
    fun tick(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    fun setJob(h: Hunter, j: kotlinx.coroutines.Job?) { Hunter::class.java.getDeclaredField("job").apply { isAccessible = true }.set(h, j) }

    fun run(admin: Boolean) {
        println("==== 관리자 $admin")
        val c = Robolectric.buildService(TapService::class.java).create(); val s = c.get()
        if (admin) {
            s.getSharedPreferences("lic", 0).edit().putString("serverUrl", "https://x").putBoolean("sAdmin", true).putLong("sAt", System.currentTimeMillis()).commit()
            Prefs(s).admin = true
        }
        s.onServiceConnected0(); tick(50)
        check(show("시작 전").single().startsWith("위쪽바"))
        // 시작: 실제 사냥 대신 끝나지 않는 작업을 넣음 (게임 화면이 없어서)
        val j = kotlinx.coroutines.Job(); setJob(s.hunter, j); s.refreshPlay()
        var o = show("시작 직후 (바로)"); check(o.none { it.startsWith("위쪽바") } && o.size == 2)
        tick(3000); o = show("동작 중 3초 뒤"); check(o.none { it.startsWith("위쪽바") } && o.size == 2)
        btn("접기").performClick(); tick(10)
        o = show("접기"); check(o.size == 1 && o[0].contains("y=0 "))
        check(o[0].contains(if (admin) "[종료, 녹화, ▲]" else "[종료, ▲]"))
        s.setBarHidden(true); tick(10); show("경험치 읽는 동안"); s.setBarHidden(false); tick(10)
        check(show("경험치 읽은 뒤").size == 1)
        btn("▲").performClick(); tick(10); o = show("펼치기"); check(o.size == 2)
        btn("종료").performClick(); tick(10)
        check(show("종료 누름").single().startsWith("위쪽바"))
        // 오류로 스스로 멈춤
        val j2 = kotlinx.coroutines.Job(); setJob(s.hunter, j2); s.refreshPlay(); check(show("다시 시작").size == 2)
        s.onHuntEnded("시험 오류", false); j2.cancel(); tick(800)
        check(show("오류로 멈춘 뒤 0.8초").single().startsWith("위쪽바"))
        s.hideOverlay(); tick(10); check(show("끄기").isEmpty())
    }
    private fun TapService.onServiceConnected0() = TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(this)
    @Test fun admin() = run(true)
    @Test fun user() = run(false)

    private val P = "com.ncsoft.community"

    /** 퍼플에서만 보이기: 다른 앱·홈이면 숨고 돌아오면 보임, 알림창·키보드·팝업·모르는 창에는 그대로 */
    @Test fun onlyOnPurple() {
        println("==== 퍼플에서만")
        val s = Robolectric.buildService(TapService::class.java).create().get()
        var front: List<String?> = listOf(P)
        s.packages = { front }; s.frontEx = java.util.concurrent.Executor { it.run() }
        fun go(name: String, f: List<String?>, main: Boolean = false): Int { front = f; MainActivity.shown = main; s.onAccessibilityEvent(null); tick(1500); return show(name).size }
        s.onServiceConnected0(); tick(50)
        check(go("퍼플", listOf(P)) == 1)
        check(go("홈 화면", listOf("com.sec.android.app.launcher")) == 0)
        check(go("퍼플로 돌아옴", listOf(P)) == 1)
        check(go("알림창·잠금 (앱 창 없음)", emptyList()) == 1)
        check(go("우리 앱 팝업", listOf(s.packageName)) == 1)
        check(go("우리 앱 설정 화면", listOf(s.packageName), main = true) == 0)
        go("앱 이름을 못 읽음", listOf(null)); check(go("계속 못 읽음", listOf(null)) + go("계속 못 읽음", listOf(null)) >= 1)
        check(go("다른 앱", listOf("com.kakao.talk")) == 0)
        s.resetOverlay(); tick(1500); check(show("[다시 띄우기]").isEmpty())   // 퍼플을 열어야 보임
        go("퍼플", listOf(P))
        // 잠깐(0.3초) 다른 창이 끼어도 깜빡이지 않음
        front = listOf("com.kakao.talk"); s.onAccessibilityEvent(null); tick(300); check(show("0.3초 뒤").size == 1)
        go("퍼플", listOf(P))
        val j = kotlinx.coroutines.Job(); setJob(s.hunter, j); s.refreshPlay()
        check(go("동작 중 퍼플", listOf(P)) == 2); check(go("동작 중 다른 앱", listOf("com.kakao.talk")) == 0); check(go("동작 중 돌아옴", listOf(P)) == 2)
        j.cancel(); tick(800)
        s.hideOverlay(); go("홈", listOf("com.sec.android.app.launcher")); check(go("[끄기] 뒤 퍼플", listOf(P)) == 0)
    }

    /** 사냥 중 다른 앱으로 가면 멈추고, 돌아오면 이어서. 이름을 못 읽으면 안 멈춤 */
    @Test fun pauseWhileAway() {
        val s = Robolectric.buildService(TapService::class.java).create().get()
        var front: List<String?> = listOf(P)
        s.packages = { front }; s.frontEx = java.util.concurrent.Executor { it.run() }
        CaptureService.active = true
        s.onServiceConnected0()
        val now = Hunter::class.java.getDeclaredMethod("now").apply { isAccessible = true }
        fun clock() = now.invoke(s.hunter) as Long
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        fun hold(): BooleanArray { val d = booleanArrayOf(false); scope.launch { s.hunter.waitGame(); d[0] = true }; return d }
        tick(200); val a = hold(); tick(50); check(a[0]) { "퍼플인데 멈춤" }
        front = listOf(null); tick(200); val b = hold(); tick(50); check(b[0]) { "모르는 창인데 멈춤" }
        front = listOf("com.kakao.talk"); s.onAccessibilityEvent(null); tick(200)   // 앱이 바뀌면 시스템이 알려 줌
        val c0 = clock(); val c = hold(); tick(60_000)
        check(!c[0]) { "다른 앱인데 안 멈춤" }; println("[다른 앱 60초] ${s.hunter.status}")
        front = listOf(P); tick(3000); check(c[0]) { "돌아왔는데 안 이어짐" }
        val d = clock() - c0; println("[돌아옴] 사냥 시계는 ${d}ms 만 흐름"); check(d < 3000)
        CaptureService.active = false
    }

    /** 다른 앱이 보이는 순간부터 터치를 막음 (직전 게임 화면 판독이 남아 있어도) */
    @Test fun noTapRightAfterLeaving() {
        val s = Robolectric.buildService(TapService::class.java).create().get()
        var front: List<String?> = listOf(P)
        s.packages = { front }; s.frontEx = java.util.concurrent.Executor { it.run() }
        CaptureService.active = true
        s.onServiceConnected0(); tick(500); check(!s.leftGame)
        CaptureService.reading = Reading(Zone.COMBAT, 50, 80, true); CaptureService.frameAt = android.os.SystemClock.uptimeMillis()
        front = listOf("com.kakao.talk"); s.onAccessibilityEvent(null); tick(10)
        check(s.leftGame) { "다른 앱인데 터치가 막히지 않음" }
        CaptureService.active = false; CaptureService.reading = null
    }
}
