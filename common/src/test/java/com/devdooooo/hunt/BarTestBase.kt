package com.devdooooo.hunt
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
abstract class BarTestBase {
    /** 매니페스트에 등록된 앱의 서비스 */
    fun service(): TapService = Robolectric.buildService(App.service).create().get()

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
        val s = service()
        if (admin) {
            s.getSharedPreferences("lic", 0).edit().putString("serverUrl", "https://x").putBoolean("sAdmin", true).putLong("sAt", System.currentTimeMillis()).commit()
            Prefs(s).admin = true
        }
        s.onServiceConnected0(); tick(50)
        // 사냥 기록·활동은 오른쪽 끝 (Doo 12/24)
        show("시작 전").single().let { check(it.startsWith("위쪽바") && it.contains(if (App.liveReport) "[이동, 시작, 리포트, 키찾기, " else "[이동, 시작, 키찾기, ") && Regex("설정, 끄기, 사냥 기록(, 활동)?, 접기").containsMatchIn(it)) { it } }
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
    fun TapService.onServiceConnected0() = TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(this)
    @Test fun admin() = run(true)
    @Test fun user() = run(false)

    /** 턴사냥·요정사냥이 둘 다 켜져 있어도 바는 하나 (Doo 12/22) */
    @Test fun oneBarForTwoApps() {
        val s = service()
        Prefs(s).purpleOnly = false
        s.onServiceConnected0(); OtherBar.use(s); tick(50)
        val now = System.currentTimeMillis()
        fun news(open: Boolean, running: Boolean, usedAt: Long) { s.other.onNews(open, running, usedAt); tick(10) }
        news(true, false, now - 60_000); check(show("둘 다 멈춤, 이 앱을 나중에 씀").size == 1)
        news(true, false, now + 60_000); check(show("둘 다 멈춤, 다른 앱을 나중에 씀").isEmpty())
        news(true, true, now - 60_000); check(show("다른 앱이 동작 중").isEmpty())
        tick(3000); check(show("3초 뒤에도").isEmpty())
        news(false, false, now + 60_000); check(show("다른 앱 바를 끔").size == 1)
        news(true, true, now); check(show("다른 앱이 다시 동작").isEmpty())
        tick(8000); check(show("다른 앱 소식이 끊김").size == 1)
        news(true, false, now + 60_000); check(show("다시 숨김").isEmpty())
        val j = kotlinx.coroutines.Job(); setJob(s.hunter, j); s.refreshPlay(); tick(10)
        check(show("이 앱이 동작 중").size == 2)
        news(true, false, now + 60_000); check(show("동작 중에는 계속 보임").size == 2)
        j.cancel()
        // 이 앱의 상태를 다른 앱에 알림 (같은 서명 권한으로만)
        val sent = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).broadcastIntents.last { it.action == OtherBar.ACTION }
        check(sent.`package` == "com.devdooooo.${App.otherId}" && sent.getBooleanExtra("running", false) && sent.getBooleanExtra("open", false))
    }

    /** 홈 화면에서는 바·로그·이름표가 하나도 안 남음 — '퍼플에서만 표시'를 꺼도, 바를 다시 띄워도, 앱 이름을 못 읽어도 (Doo 12/24) */
    @Test fun nothingOnHome() {
        val home = "com.sec.android.app.launcher"
        for (only in listOf(true, false)) for (running in listOf(false, true)) {
            println("==== 퍼플에서만 $only · 동작 중 $running")
            val s = service(); Prefs(s).purpleOnly = only
            var front: List<String?> = listOf(P)
            s.front.homePkgs = setOf(home); s.front.packages = { front }; inlineFront(s)
            fun event(pkg: String, cls: String) {
                val e = android.view.accessibility.AccessibilityEvent.obtain(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                e.packageName = pkg; e.className = cls; s.onAccessibilityEvent(e)
            }
            fun go(name: String, f: List<String?>, pkg: String, cls: String = "$pkg.Main"): Int { front = f; event(pkg, cls); tick(1500); return show(name).size }
            s.onServiceConnected0(); tick(50)
            val j = kotlinx.coroutines.Job(); if (running) { setJob(s.hunter, j); s.refreshPlay() }
            val on = if (running) 2 else 1
            check(go("퍼플", listOf(P), P) == on)
            s.showFound(mapOf(Key.F1 to Hit(500f, 500f, 1.0))); check(show("이름표").size == on + 1)
            check(go("홈", listOf(home), home) == 0); check(s.front.blocksTap())
            check(go("홈에서 알림창", emptyList(), "com.android.systemui") == 0)
            check(go("퍼플로 돌아옴", listOf(P), P) == on); check(!s.front.blocksTap())
            check(go("홈 + 시스템 창", listOf("com.android.systemui", home), home) == 0)
            check(go("퍼플로 돌아옴", listOf(P), P) == on)
            check(go("홈인데 이름을 못 읽음", listOf(null), home) == 0)
            check(go("홈에서 토스트", listOf(null), s.packageName, "android.widget.Toast\$TN") == 0); tick(5000)
            check(show("5초 뒤에도").isEmpty())
            check(go("퍼플로 돌아옴 (이름 못 읽음)", listOf(null), P).let { tick(4000); show("4초 뒤").size } == on)
            go("퍼플", listOf(P), P); front = listOf(home); event(home, home)
            s.resetOverlay(); tick(1500); check(show("홈에서 다시 띄우기").isEmpty())
            check(go("퍼플로 돌아옴", listOf(P), P) == on)
            j.cancel(); s.hideOverlay(); tick(10)
        }
    }
    /** 앞 화면을 따로 도는 스레드에서 읽는 앱은 시험에서 바로 읽게 */
    protected open fun inlineFront(s: TapService) {}

    @Test fun recentRemovalClosesBarAndCancelsHunt() {
        val svc = service()
        inlineFront(svc)
        svc.onServiceConnected0()
        val job = kotlinx.coroutines.Job()
        setJob(svc.hunter, job)
        CaptureService.active = true
        check(svc.overlayShown)
        RecentExit.remove(svc)
        check(job.isCancelled && !svc.hunter.running && !CaptureService.active)
        svc.showOverlay()
        tick(1500)
        check(!svc.overlayShown && !svc.canTapPurple())
        RecentExit.open(svc)
        check(svc.overlayShown && !svc.hunter.running)
    }

    /** 화면에 맞는 줄 수, 최신순, 마지막 줄 표시 확인 */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)   // 글자 폭을 실제로 잼
    @Test fun logTenRows() {
        val s = service(); s.onServiceConnected0()
        val j = kotlinx.coroutines.Job(); setJob(s.hunter, j); s.refreshPlay(); tick(50)
        val v = views().first { it is TextView } as TextView
        for (i in 1..60) s.logRow("기록 $i")
        val rows = v.text.toString().split("\n")
        val lp = v.layoutParams as WindowManager.LayoutParams
        v.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, lp.width, lp.height)
        val need = v.layout.height + v.paddingTop + v.paddingBottom
        val lineH = v.layout.getLineTop(1)
        val firstH = v.layout.getLineBottom(v.lineCount - 1) - v.layout.getLineTop(v.lineCount - 1)
        val fits = 1 + (lp.height - v.paddingTop - v.paddingBottom - firstH) / lineH
        println("[로그창] 줄 ${v.lineCount} · 글 높이 $need / 창 ${lp.height} · 글자 ${v.textSize}px · 폭 ${lp.width}")
        check(v.lineCount >= 10 && v.lineCount == fits && rows.size == v.lineCount)
        check(rows.withIndex().all { (i, row) -> row.endsWith("기록 ${60 - i}") })
        check(need <= lp.height && lp.height - need < lineH)
        check(DLog.recentSteps().size == 60)
        j.cancel()
    }

    /** 안내는 로그창 한 줄로만, 토스트는 끝났을 때만 */
    @Test fun noToastWhileRunning() {
        val s = service(); s.onServiceConnected0()
        fun toasts() = org.robolectric.shadows.ShadowToast.shownToastCount()
        Notice.show(s, "멈춤 안내"); tick(50)
        check(toasts() == 0 && DLog.recentSteps().first().endsWith("멈춤 안내"))
        val j = kotlinx.coroutines.Job(); setJob(s.hunter, j); s.refreshPlay()
        Notice.show(s, "동작 안내", long = true); tick(50)
        check(toasts() == 0 && DLog.recentSteps().first().endsWith("동작 안내"))
        j.cancel()
        Notice.ended(s, "정지"); check(toasts() == 1)   // 토스트는 끝났을 때만
    }

    /** [실시간 로그 전송]은 처음엔 꺼져 있고, 관리자 기기가 아니면 켜도 동작하지 않음 */
    @Test fun liveLogIsAdminOnly() {
        val s = service()
        check(!Prefs(s).liveLog && !LiveLog.on(s))
        Prefs(s).liveLog = true
        check(!LiveLog.on(s))
        LiveLog.fail(s, "시험"); check(java.io.File(s.filesDir, "live").list().isNullOrEmpty())
    }

    /** [run] 동안 화면에 보낸 터치 자리 (화면 폭의 %). 버튼은 setPos 로 정한 위치 마커를 씀 */
    protected fun taps(s: TapService, run: suspend () -> Unit): List<Int> {
        s.front.packages = { listOf(P) }
        CaptureService.active = true; tick(1000)
        val sh = org.robolectric.Shadows.shadowOf(s as android.accessibilityservice.AccessibilityService)
        val from = sh.gesturesDispatched.size
        var end = false
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { run(); end = true }
        repeat(800) { if (!end) tick(25) }
        CaptureService.active = false
        check(end) { "안 끝남" }
        val w = Util.screenSize(s).x
        return sh.gesturesDispatched.drop(from).map { g ->
            val b = android.graphics.RectF(); g.description().getStroke(0).path.computeBounds(b, true); Math.round(b.left * 100 / w)
        }
    }

    protected val P = "com.ncsoft.community"
}
