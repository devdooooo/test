package com.devdooooo.turnhunt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 접근성 서비스
 *  - 실제 화면 터치
 *  - 화면 위 플로팅 바 (이동 · 실행 · 정지 · 위치 · 설정 · 종료) + 진행 상태 한 줄
 *  - 턴사냥 진행([Hunter])
 *  - 볼륨 다운 = 정지
 */
class TapService : AccessibilityService() {

    companion object {
        @Volatile var instance: TapService? = null
        const val ALERT_CH = "turnhunt_alert"
        /** 화면에 띄운 바·로그 창 전부 — 바를 바꿀 때 하나도 안 남기고 지우려고 (예전 서비스가 띄운 것까지) */
        private val barViews = ArrayList<View>()
        private const val ELF_PKG = "com.devdooooo.elfats"
        /** 퍼플(com.ncsoft.community)과 엔씨 앱 */
        private const val GAME_PKG = "com.ncsoft."
    }

    private val h = Handler(Looper.getMainLooper())
    val hunter by lazy { Hunter(this) }
    val editor by lazy { Editor(this) }

    override fun onServiceConnected() {
        instance = this
        DLog.init(this)
        Prefs(this).running = false
        showOverlay()
        h.post(statusTick)
        h.post(frontTick)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hunter.stop()
        hideOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        hunter.stop()
        hideOverlay()
        frontThread.shutdownNow()
        instance = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        h.postDelayed({
            editor.refresh()
            val v = bar; val lp = barLp
            if (v != null && lp != null) {
                if (compact) { if (builtFor != screenKey()) { removeBar(); showOverlay() } }   // 왼쪽 여백 폭이 바뀜
                else {
                    lp.x = 0; lp.y = 0
                    Prefs(this).apply { overlayX = 0; overlayY = 0 }
                    runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) }
                }
            }
        }, 300)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { checkFront() }
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (hunter.running && !away && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            Controller.pause(this)
            Toast.makeText(this, "두두 턴사냥 정지", Toast.LENGTH_SHORT).show()
            return true
        }
        return false
    }

    // ---------- 퍼플이 화면에 있는지 ----------
    // 퍼플에서만 바를 보이고, 사냥 중 다른 앱으로 가면 일시정지 (12/22 Doo). 알 수 없을 때는 지금 상태를 그대로 둠
    private enum class Front { GAME, OTHER, KEEP, UNREADABLE }

    private val frontThread = java.util.concurrent.Executors.newSingleThreadExecutor()
    // 시험(BarTest)에서 바꿔 끼움
    internal var frontEx: java.util.concurrent.Executor = frontThread
    internal var packages: () -> List<String?> = ::bigPackages
    /** 퍼플을 이름으로 한 번이라도 알아봄 */
    @Volatile private var gameSeen = false
    @Volatile private var frontBusy = false
    private var otherSince = 0L
    private var unreadSince = 0L
    /** 다른 앱이 화면에 있음 (잠깐 스친 게 아니라 확실할 때) */
    @Volatile var away = false; private set
    /** 다른 앱이 보이기 시작함 (확정 전 포함) — 이때부터 터치하지 않음 */
    @Volatile var leftGame = false; private set

    private val frontTick = object : Runnable {
        override fun run() { checkFront(); h.postDelayed(this, 400) }
    }

    /** 앱 창 정보는 그 앱이 답할 때까지 기다리므로 따로 도는 스레드에서 읽음 */
    private fun checkFront() {
        if (frontBusy) return
        if (!Prefs(this).purpleOnly) { setFront(Front.GAME, ""); return }
        frontBusy = true
        runCatching {
            frontEx.execute {
                val (f, pkg) = runCatching { readFront() }.getOrDefault(Front.KEEP to "")
                h.post { frontBusy = false; setFront(f, pkg) }
            }
        }.onFailure { frontBusy = false }
    }

    /** 화면 절반을 넘는 앱 창들의 패키지 (못 읽으면 null). 알림창·키보드·플로팅 바는 앱 창이 아니고, PIP 같은 작은 창은 뺌 */
    private fun bigPackages(): List<String?> {
        val scr = Util.screenSize(this)
        val b = android.graphics.Rect()
        return windows.filter {
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                run { it.getBoundsInScreen(b); b.width().toLong() * b.height() * 2 > scr.x.toLong() * scr.y }
        }.map { it.root?.packageName?.toString() }
    }

    private fun readFront(): Pair<Front, String> {
        val pkgs = packages()
        if (pkgs.isEmpty()) return Front.KEEP to ""   // 알림창이 화면을 덮음 · 화면 꺼짐
        if (pkgs.any { it?.startsWith(GAME_PKG) == true }) { gameSeen = true; return Front.GAME to "" }
        // 퍼플 이름이 다른 기기: 이름을 한 번도 못 알아봤으면 캡처에 게임 화면이 읽힐 때 게임으로 봄.
        // 알아본 뒤에는 쓰지 않음 — 존 판독이 2초쯤 남아서, 다른 앱으로 간 직후 그 앱을 누를 수 있음
        val r = CaptureService.reading
        if (!gameSeen && CaptureService.active && android.os.SystemClock.uptimeMillis() - CaptureService.frameAt < 1000 &&
            r != null && r.hp > 0 && r.zone != Zone.UNKNOWN) return Front.GAME to ""
        if (pkgs.any { it == null }) return Front.UNREADABLE to ""
        // 퍼플 위에 뜨는 창: 화면 녹화 허용 창(시스템), 우리 앱의 팝업(사냥 기록·인증)
        if (pkgs.any { it == "com.android.systemui" || it == "android" || (it == packageName && !MainActivity.shown) }) return Front.KEEP to ""
        return Front.OTHER to pkgs.joinToString(" ")
    }

    private fun setFront(f: Front, pkg: String) {
        val t = android.os.SystemClock.uptimeMillis()
        if (f != Front.OTHER) otherSince = 0L
        if (f != Front.UNREADABLE) unreadSince = 0L
        val was = away
        when (f) {
            Front.GAME -> { away = false; leftGame = false }
            Front.OTHER -> {
                leftGame = true
                if (otherSince == 0L) otherSince = t
                else if (t - otherSince >= 350) away = true
            }
            Front.KEEP -> leftGame = away
            // 어떤 앱인지 계속 못 읽는 기기에서는 바가 사라진 채로 있거나 사냥이 멈춰 있지 않게 게임으로 봄
            Front.UNREADABLE -> {
                if (unreadSince == 0L) unreadSince = t
                if (t - unreadSince > 3000) away = false
                leftGame = away
            }
        }
        if (was == away) return
        DLog.i(if (away) "퍼플을 벗어남 ($pkg) → 바 숨김" else "퍼플로 돌아옴 → 바 보임")
        if (away) {
            editor.close()
            if (hunter.running) Toast.makeText(this, "⏸ 턴사냥 일시정지 — 퍼플로 돌아오면 이어서 해요", Toast.LENGTH_LONG).show()
        }
        applyHidden()
    }

    // ---------- 터치 ----------
    /** 터치해도 되는 상태: 퍼플이 떠 있고, 가로 화면이고, 화면이 켜져 있고, 잠금이 풀려 있음 */
    private fun canTapNow(): Boolean {
        if (leftGame) return false
        if (!Util.isLandscape(this)) return false
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (!pm.isInteractive) return false
        val km = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
        return !km.isKeyguardLocked
    }

    fun tapSpot(s: Spot) {
        val scr = Util.screenSize(this)
        val p = Prefs(this)
        tap(p.px(s, scr.x), p.py(s, scr.y))
    }

    fun tap(x: Float, y: Float) {
        if (!canTapNow()) { DLog.i("  터치 안 함(퍼플·가로·화면켜짐·잠금해제 아님) (%.0f,%.0f)".format(x, y)); return }
        DLog.i("  터치 (%.0f,%.0f)".format(x, y))
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(g, null, null)
    }

    // ---------- 글자 입력 (화면 키보드를 누르지 않고 입력칸에 바로 넣기) ----------
    /** 지금 글자를 받을 입력칸 (퍼플이 띄운 입력줄). 없으면 null */
    fun editField(): android.view.accessibility.AccessibilityNodeInfo? {
        runCatching { findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isEditable }?.let { return it }
        val roots = runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList()) + listOfNotNull(rootInActiveWindow)
        for (r in roots) findEditable(r, true)?.let { return it }
        for (r in roots) findEditable(r, false)?.let { return it }
        return null
    }

    private fun findEditable(n: android.view.accessibility.AccessibilityNodeInfo?, focused: Boolean): android.view.accessibility.AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable && n.isVisibleToUser && (!focused || n.isFocused || n.isAccessibilityFocused)) return n
        for (i in 0 until n.childCount) findEditable(n.getChild(i), focused)?.let { return it }
        return null
    }

    /** 입력칸에 글자 넣기 (키보드 종류와 상관없음) */
    fun inputText(text: String): Boolean {
        val n = editField() ?: run { DLog.i("  입력칸을 못 찾음"); return false }
        val args = android.os.Bundle().apply {
            putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        DLog.i("  글자 입력 '$text' → ${if (ok) "됨" else "실패"} (${n.viewIdResourceName ?: n.className})")
        return ok
    }

    /** 입력 보내기: 키보드 '보내기/엔터' 동작 → 안 되면 입력줄 오른쪽 보내기 버튼 누름 */
    fun submitText(): Boolean {
        val n = editField() ?: return false
        if (Build.VERSION.SDK_INT >= 30 &&
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
            DLog.i("  입력 보내기 (엔터)"); return true
        }
        // 같은 줄에서 입력칸 오른쪽에 있는 누를 수 있는 것 (보내기 ▷)
        val eb = android.graphics.Rect(); n.getBoundsInScreen(eb)
        var best: android.view.accessibility.AccessibilityNodeInfo? = null; var bestX = Int.MAX_VALUE
        fun walk(x: android.view.accessibility.AccessibilityNodeInfo?) {
            if (x == null) return
            val b = android.graphics.Rect(); x.getBoundsInScreen(b)
            if (x.isClickable && x.isVisibleToUser && b.left >= eb.right - 4 && b.centerY() in eb.top..eb.bottom && b.left < bestX) { best = x; bestX = b.left }
            for (i in 0 until x.childCount) walk(x.getChild(i))
        }
        var root: android.view.accessibility.AccessibilityNodeInfo? = n
        while (root?.parent != null) root = root.parent
        walk(root)
        val ok = best?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
        DLog.i("  입력 보내기 (보내기 버튼) → ${if (ok) "됨" else "실패"}")
        return ok
    }

    /** 입력줄 오른쪽 보내기 버튼(▷)을 눌러서 보내기 */
    fun submitByButton(): Boolean {
        val n = editField() ?: return false
        // 같은 줄에서 입력칸 오른쪽에 있는 누를 수 있는 것 (보내기 ▷)
        val eb = android.graphics.Rect(); n.getBoundsInScreen(eb)
        var best: android.view.accessibility.AccessibilityNodeInfo? = null; var bestX = Int.MAX_VALUE
        fun walk(x: android.view.accessibility.AccessibilityNodeInfo?) {
            if (x == null) return
            val b = android.graphics.Rect(); x.getBoundsInScreen(b)
            if (x.isClickable && x.isVisibleToUser && b.left >= eb.right - 4 && b.centerY() in eb.top..eb.bottom && b.left < bestX) { best = x; bestX = b.left }
            for (i in 0 until x.childCount) walk(x.getChild(i))
        }
        var root: android.view.accessibility.AccessibilityNodeInfo? = n
        while (root?.parent != null) root = root.parent
        walk(root)
        val ok = best?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
        DLog.i("  입력 보내기 (보내기 버튼) → ${if (ok) "됨" else "실패"}")
        return ok
    }

    /**
     * 끌고 나서 손을 떼기 전에 [holdMs] 동안 그 자리에 멈춰 있음 → 목록이 관성으로 더 미끄러지지 않음.
     * (그냥 끌면 손을 뗄 때 속도가 남아 목록이 계속 흘러서, 찾은 줄이 화면 밖으로 지나가 버림 — v0.32.3 녹화)
     */
    fun swipeHold(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 450, holdMs: Long = 200) {
        if (!canTapNow()) return
        DLog.i("  끌고 멈춤 (%.0f,%.0f)→(%.0f,%.0f) %dms+%dms".format(x1, y1, x2, y2, ms, holdMs))
        val move = GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, ms, true)
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(move).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                // 같은 손가락으로 끝 자리에 머물렀다가 뗌
                val hold = move.continueStroke(Path().apply { moveTo(x2, y2); lineTo(x2, y2 + 0.5f) }, 0, holdMs, false)
                dispatchGesture(GestureDescription.Builder().addStroke(hold).build(), null, null)
            }
        }, null)
        if (!ok) swipe(x1, y1, x2, y2, ms)
    }

    /** 키보드 닫기 (뒤로) */
    fun hideKeyboard() { performGlobalAction(GLOBAL_ACTION_BACK) }

    /** 끌기 (목록 넘기기) */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 450) {
        if (!canTapNow()) return
        DLog.i("  끌기 (%.0f,%.0f)→(%.0f,%.0f)".format(x1, y1, x2, y2))
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null)
    }

    /** 더블 터치: 한 동작 안에 두 번 (50ms 누름, 140ms 뒤 다시) */
    fun doubleTap(x: Float, y: Float) {
        if (!canTapNow()) { DLog.i("  더블터치 안 함 (%.0f,%.0f)".format(x, y)); return }
        DLog.i("  더블터치 (%.0f,%.0f)".format(x, y))
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .addStroke(GestureDescription.StrokeDescription(path, 140, 50))
            .build()
        dispatchGesture(g, null, null)
    }

    fun doubleTapSpot(s: Spot) {
        val scr = Util.screenSize(this)
        val p = Prefs(this)
        doubleTap(p.px(s, scr.x), p.py(s, scr.y))
    }

    // ---------- 턴사냥 상태 ----------
    fun onStatus() {
        if (!hunter.running) fixedStatus = hunter.status
        updateStatusText()
    }

    /** 턴이 멈춤 (오류 또는 목표 완료) → 알림 + 진동 */
    fun onHuntEnded(msg: String, done: Boolean) {
        Recorder.stop()   // 오류·완료로 끝나면 녹화도 멈춤
        DLog.i("■ ${if (done) "완료" else "정지"}: $msg · 판독 ${CaptureService.reading?.text()} · 이미지 ${Vision.last}")
        DLog.shot("stop", force = true)
        val p = Prefs(this)
        p.running = false
        p.lastStop = msg
        refreshPlay()
        updateStatusText("${if (done) "완료" else "정지"}: $msg")
        alert(if (done) "턴사냥 완료" else "턴사냥 정지", msg)
        if (msg.startsWith("🔑")) startActivity(Intent(this, LicenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun alert(title: String, msg: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ALERT_CH, "턴사냥 정지 알림", NotificationManager.IMPORTANCE_HIGH))
        val openPi = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, ALERT_CH)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(msg)
            .setStyle(Notification.BigTextStyle().bigText(msg))
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(7, n) }
        // 알림 소리 (무음 채널이어도 들리게 직접 재생)
        if (Prefs(this).sound) runCatching {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            android.media.RingtoneManager.getRingtone(this, uri)?.play()
        }
        if (Prefs(this).vibrate) runCatching {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 800), -1))
        }
    }

    // ---------- 플로팅 바 ----------
    // 정지 상태 = 끌어서 옮기는 가로 바, 동작 중 = 왼쪽 아래 검은 여백에 작은 버튼 줄 + 로그. 시작·종료할 때 서로 바뀜 (12/22 Doo)
    private var foldBtn: BarButton? = null
    private var scrollView: View? = null

    /** 접기 — 정지 상태: 버튼 줄·상태 숨김 (이동 + 펼치기만 남음) / 동작 중: 로그 숨기고 종료·녹화·작은 ▲만 왼쪽 맨 아래로 */
    private fun applyFold() {
        val f = Prefs(this).let { if (compact) it.runLogHidden else it.barFolded }
        if (compact) {
            logBox?.visibility = if (f || hideNow) View.GONE else View.VISIBLE
            // 접으면 버튼 줄이 로그 자리(왼쪽 맨 아래)로 내려가고, 펼치면 로그 위로
            // 접었을 땐 종료·녹화 버튼 + 아주 작은 펼치기(▲)만
            val b = bar; val lp = barLp
            val y = if (f) 0 else runBarY
            val w = if (f) WindowManager.LayoutParams.WRAP_CONTENT else runBarW
            foldBtn?.let { fb ->
                fb.set(if (f) BarIcon.CHEVRON_U else BarIcon.CHEVRON_D, if (f) "" else "접기")
                fb.layoutParams = fb.layoutParams.apply { width = if (f) (20 * resources.displayMetrics.density).toInt() else runBtnW }
            }
            if (b != null && lp != null && (lp.y != y || lp.width != w)) {
                lp.y = y; lp.width = w
                runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(b, lp) }
            }
        } else {
            scrollView?.visibility = if (f) View.GONE else View.VISIBLE
            statusView?.visibility = if (f) View.GONE else View.VISIBLE
            foldBtn?.set(if (f) BarIcon.CHEVRON_R else BarIcon.CHEVRON_L, if (f) "펼치기" else "접기")
        }
    }

    private var bar: LinearLayout? = null
    private var barLp: WindowManager.LayoutParams? = null
    private var logBox: View? = null
    /** 동작 중 바가 로그 위에 있을 때 높이 (화면 아래에서 px) */
    private var runBarY = 0
    /** 펼친 동작 중 바의 너비와 버튼 하나 너비 (px) */
    private var runBarW = 0
    private var runBtnW = 0
    private var playBtn: BarButton? = null
    private var editBtn: BarButton? = null
    private var recBtn: BarButton? = null
    private var statusView: TextView? = null
    private var fixedStatus: String? = null
    /** 지금 떠 있는 바가 동작 중 모양인지 */
    private var compact = false
    @Volatile private var barHidden = false
    /** 화면을 읽느라 잠깐 숨김 또는 퍼플이 아님. [끄기]로 닫은 바는 아예 없으므로 여기서 다시 뜨지 않음 */
    private val hideNow get() = barHidden || away
    /** 지금 바가 맞춰진 (왼쪽 여백, 화면 짧은 쪽) — 바뀌면 다시 만듦 */
    private var builtFor = 0 to 0

    val overlayShown get() = bar != null

    private val statusTick = object : Runnable {
        override fun run() {
            updateStatusText()
            refreshPlay()
            h.postDelayed(this, 700)
        }
    }

    /** 상태 글. 동작 중 로그 칸은 맨 위 = 지금 단계·화면 판독값, 그 아래 = 지나간 단계 (새것부터, 넘치면 오래된 것이 아래에서 잘림) */
    private fun updateStatusText(fixed: String? = null) {
        if (fixed != null) fixedStatus = fixed
        val v = statusView ?: return
        val r = CaptureService.reading
        val now = when {
            hunter.running -> "${hunter.status}\n${r?.text() ?: "화면 읽는 중…"}"
            fixedStatus != null -> "$fixedStatus\n${r?.text() ?: "▶ 를 누르면 시작"}"
            CaptureService.active -> r?.text() ?: "화면 읽는 중…"
            else -> "▶ 시작 (화면 녹화 허용 필요)"
        }
        val text = if (compact) (listOf(now) + DLog.recentSteps()).joinToString("\n") else now
        if (v.text.toString() != text) v.text = text
    }

    fun showOverlay() {
        if (bar != null) return
        try { buildOverlay() } catch (e: Throwable) {
            removeBar()
            Toast.makeText(this, "플로팅 바 오류: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** 게임(4:3) 왼쪽 검은 여백 폭 (px). 여백이 없는 기기는 0 */
    private fun leftMargin(): Int {
        val s = Util.screenSize(this)
        val w = maxOf(s.x, s.y); val hh = minOf(s.x, s.y)
        return ((w - hh * 4f / 3f) / 2f).toInt().coerceAtLeast(0)
    }

    private fun screenKey() = leftMargin() to Util.screenSize(this).let { minOf(it.x, it.y) }

    private fun cornerLp(touch: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.LEFT
        x = 0; y = 0
        if (Build.VERSION.SDK_INT >= 28)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    /** 시작 ↔ 종료 한 버튼 */
    private fun togglePlay() { if (hunter.running) Controller.pause(this) else Controller.start(this) }

    /** 지금 상태(정지 / 동작 중)에 맞는 바를 띄움 */
    private fun buildOverlay() {
        compact = hunter.running
        builtFor = screenKey()
        if (compact) buildRunBar() else buildIdleBar()
        refreshRec()
        applyFold()
        bar?.visibility = if (hideNow) View.INVISIBLE else View.VISIBLE
        refreshPlay()
        updateStatusText()
    }

    /** 정지 상태 바: 끌어서 옮기는 가로 바 (이동 · 버튼 줄 스크롤 · 접기 · 상태) */
    @SuppressLint("ClickableViewAccessibility")
    private fun buildIdleBar() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Prefs(this)
        val dp = resources.displayMetrics.density

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xDD2A2A2A.toInt()); cornerRadius = 26 * dp }
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt())
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = p.overlayX; y = p.overlayY
            if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // 버튼 줄: 짧게(버튼 5개 폭) + 옆으로 스크롤. 이동 손잡이·접기 버튼·상태 줄은 밖에 고정 (요정사냥과 같음)
        val maxW = (5 * 54 * dp).toInt()
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val scroller = object : android.widget.HorizontalScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST), heightMeasureSpec)
            }
        }.apply {
            isHorizontalScrollBarEnabled = true
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((18 * dp).toInt())
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(strip)
        }
        fun btn(icon: BarIcon, label: String, color: Int, onClick: () -> Unit) = BarButton(this, icon, label, color).apply {
            setOnClickListener { onClick() }
        }.also { strip.addView(it) }

        val handle = BarButton(this, BarIcon.GRIP, "이동", Color.GRAY).also { layout.addView(it) }
        layout.addView(scroller)
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - downX).toInt()
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceAtLeast(0)
                    wm.updateViewLayout(layout, lp)
                }
                MotionEvent.ACTION_UP -> { p.overlayX = lp.x; p.overlayY = lp.y }
            }
            true
        }
        playBtn = btn(BarIcon.PLAY, "시작", Color.WHITE) { togglePlay() }
        btn(BarIcon.EYE, "키찾기", 0xFF9BE7FF.toInt()) { scanKeys() }
        btn(BarIcon.AREA, "사냥 기록", 0xFFFFD43B.toInt()) {
            startActivity(Intent(this, ReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        // 녹화 (관리자만) — 실행 중에도 보임
        recBtn = btn(BarIcon.REC, "녹화", 0xFFFF5252.toInt()) { toggleRec() }.apply {
            visibility = if (p.admin) View.VISIBLE else View.GONE
        }
        Recorder.onChange = { h.post { refreshRec() } }
        editBtn = btn(BarIcon.TARGET, "위치", Color.WHITE) {
            if (hunter.running) Controller.pause(this)
            editor.toggle()
            refreshPlay()
        }
        btn(BarIcon.SETTINGS, "설정", Color.WHITE) {
            if (hunter.running) Controller.pause(this)
            editor.close()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        btn(BarIcon.CLOSE, "끄기", 0xFFFF6B6B.toInt()) { Controller.exit(this) }

        // 접기/펼치기 (접으면 이동 손잡이 + 펼치기만)
        foldBtn = BarButton(this, BarIcon.CHEVRON_L, "접기", 0xFFB0B0B0.toInt()).apply {
            setOnClickListener { p.barFolded = !p.barFolded; applyFold() }
        }.also { layout.addView(it) }
        scrollView = scroller

        statusView = TextView(this).apply {
            textSize = 10f; setTextColor(Color.WHITE); maxLines = 2
            setPadding((6 * dp).toInt(), 0, 0, 0)
            minWidth = (120 * dp).toInt(); maxWidth = (400 * dp).toInt()
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        layout.addView(statusView)

        wm.addView(layout, lp); barViews += layout
        bar = layout
        barLp = lp
    }

    /**
     * 동작 중 바: 왼쪽 아래 검은 여백에 위 = 작은 버튼 줄(종료·녹화·접기), 아래 = 넓은 로그.
     * 로그는 터치가 통과하는 별도 창. 게임 쪽으로는 4dp 만 — 더 들어가면 상점 목록·대화창 왼쪽 끝을 가려 이미지 찾기가 틀어짐
     */
    private fun buildRunBar() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Prefs(this)
        val dp = resources.displayMetrics.density
        val margin = leftMargin()
        val pad = (6 * dp).toInt()
        // 여백이 거의 없는 기기(태블릿 등): 대화창을 가리지 않게 맨 아래에 버튼 한 줄 + 오른쪽에 두 줄 로그
        val narrow = margin < 3 * 30 * dp + pad
        val btnW = if (narrow) (40 * dp).toInt() else minOf((44 * dp).toInt(), (margin - pad) / 3)
        val btnH = (36 * dp).toInt()
        val rowW = if (narrow) 3 * btnW + pad else margin
        val logH = if (narrow) (34 * dp).toInt() else (Util.screenSize(this).let { minOf(it.x, it.y) } * 0.5f).toInt()
        val logW = if (narrow) (120 * dp).toInt() else margin + (4 * dp).toInt()

        statusView = TextView(this).apply {
            textSize = 9f; setTextColor(Color.WHITE)
            gravity = Gravity.TOP or Gravity.LEFT
            includeFontPadding = false
            setLineSpacing(0f, 1.05f)
            setPadding((5 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (4 * dp).toInt())
            background = GradientDrawable().apply { setColor(0xB3141414.toInt()); cornerRadius = 8 * dp }
        }
        wm.addView(statusView, cornerLp(touch = false).apply { width = logW; height = logH; if (narrow) x = rowW })
        logBox = statusView?.also { barViews += it }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xDD2A2A2A.toInt()); cornerRadius = 10 * dp }
        }
        fun btn(icon: BarIcon, label: String, color: Int, onClick: () -> Unit) =
            BarButton(this, icon, label, color, small = true).apply { setOnClickListener { onClick() } }
                .also { layout.addView(it, LinearLayout.LayoutParams(btnW, btnH)) }
        playBtn = btn(BarIcon.STOP, "종료", 0xFFFF6B6B.toInt()) { togglePlay() }
        recBtn = btn(BarIcon.REC, "녹화", 0xFFFF5252.toInt()) { toggleRec() }
        Recorder.onChange = { h.post { refreshRec() } }
        foldBtn = btn(BarIcon.CHEVRON_L, "접기", 0xFFB0B0B0.toInt()) { p.runLogHidden = !p.runLogHidden; applyFold() }

        val lp = cornerLp(touch = true).apply {
            runBarY = if (narrow) 0 else logH + (3 * dp).toInt()
            runBarW = rowW; runBtnW = btnW
            width = rowW; y = runBarY
            // 실행 중엔 폰 화면이 꺼지지 않게 (자동 터치는 '사용자 조작'으로 안 쳐서 화면 꺼짐 시간이 지나면 꺼짐 → 캡처가 검게 멈춤, 12/22)
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }
        wm.addView(layout, lp); barViews += layout
        bar = layout
        barLp = lp
    }

    /**
     * [키찾기]: 지금 화면에서 퍼플 버튼(F1~F12·Alt+G·ATS·ESC)을 한 번에 찾아 위치를 저장하고,
     * 찾은 자리에 3초간 이름표를 띄워 보여줌. 퍼플 버튼 배치를 바꾼 뒤 누르면 됨.
     */
    fun scanKeys() {
        if (!Util.isLandscape(this)) { Toast.makeText(this, "퍼플 게임 화면(가로)에서 눌러 주세요", Toast.LENGTH_SHORT).show(); return }
        if (!CaptureService.active) {
            CaptureService.startAfterReady = false
            startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Toast.makeText(this, "화면 녹화를 허용한 뒤 [키찾기]를 다시 눌러 주세요", Toast.LENGTH_LONG).show()
            return
        }
        setBarHidden(true)   // 바·로그가 버튼을 가리지 않게 잠깐 숨김
        h.postDelayed({
            Thread {
                val found = runCatching { Vision.locateKeys(this) }.getOrDefault(emptyMap())
                h.post {
                    setBarHidden(false)
                    val scr = Util.screenSize(this)
                    if (found.isNotEmpty()) Prefs(this).saveKeyPos(found.mapValues { (_, hh) -> hh.x / scr.x to hh.y / scr.y })
                    DLog.i("키찾기 배율 ${Vision.last["KEYSCALE"]} · 일치 " + Key.BUTTONS.joinToString(" ") { "${it.label}=${Vision.last[it.tpl]}" })
                    DLog.i("키찾기: " + found.entries.joinToString(" ") { (k, hh) -> "%s=%.2f@(%.0f,%.0f)".format(k.label, hh.score, hh.x, hh.y) })
                    val p = Prefs(this)
                    val need = Spot.values().filter { it.isAction }.map { p.key(it) }.filter { it.tpl != null }.toSet()
                    val miss = need.filter { it !in found }
                    Toast.makeText(this, "퍼플 버튼 ${found.size}개 찾음: " + found.keys.joinToString(" ") { it.label } +
                        if (miss.isEmpty()) "\n쓰는 버튼 모두 찾음 ✓" else "\n못 찾음: " + miss.joinToString(" ") { "${it.label}(일치 ${Vision.last[it.tpl] ?: "?"})" } +
                        "\n퍼플 버튼 배치에 있는지 확인하거나, 설정에서 그 행동을 '위치 마커'로 바꿔 직접 위치를 정해 주세요", Toast.LENGTH_LONG).show()
                    showFound(found)
                }
            }.start()
        }, 500)
    }

    // ---------- 녹화 (관리자) ----------
    private var recWasOn = false
    private var recSaving = false
    private val recTick = object : Runnable {
        override fun run() { refreshRec(); if (Recorder.on) h.postDelayed(this, 1000) }
    }

    /** [녹화]: 켜 두면 ▶ 실행부터 한 사이클(여관 복귀)까지 자동 녹화. 녹화 중에 누르면 바로 멈춤 */
    private fun toggleRec() {
        if (Recorder.on) { Recorder.armed = false; Recorder.stop(); return }
        if (!Prefs(this).admin) return   // 관리자만
        Recorder.armed = !Recorder.armed
        if (Recorder.armed && hunter.running) Recorder.start(this)   // 이미 실행 중이면 지금부터 이번 사이클 끝까지
        Toast.makeText(this, if (!Recorder.armed) "녹화 꺼짐"
            else if (Recorder.on) "녹화 시작 — 이번 사이클이 끝나면 자동으로 멈춰요"
            else "녹화 켜짐 — ▶ 실행하면 처음부터 한 사이클 끝날 때까지 녹화해요", Toast.LENGTH_LONG).show()
        refreshRec()
    }

    private fun refreshRec() {
        val b = recBtn ?: return
        if (Recorder.on) {
            val t = Recorder.elapsedSec
            b.set(BarIcon.REC_STOP, "%d:%02d".format(t / 60, t % 60))
            if (!recWasOn) { recWasOn = true; h.removeCallbacks(recTick); h.postDelayed(recTick, 1000) }
        } else {
            b.set(BarIcon.REC, if (Recorder.armed) "녹화대기" else "녹화")
            b.tint = if (Recorder.armed) 0xFFFFD43B.toInt() else 0xFFFF5252.toInt()
            if (recWasOn) { recWasOn = false; recSaving = true }
            val g = Recorder.galleryOk
            if (recSaving && g != null) {
                recSaving = false
                Toast.makeText(this, if (g) "🎥 녹화를 갤러리에 저장했어요 (동영상 › TurnHunt)" else "갤러리에 저장하지 못했어요 — 설정 › 기록 탭에서 보내기를 써 주세요",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    /** 찾은 버튼 자리에 3초간 이름표 */
    private fun showFound(found: Map<Key, Vision.Hit>) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val views = found.map { (k, hit) ->
            val mv = MarkerView(this, k.label, 0xFF9BE7FF.toInt())
            val lp = WindowManager.LayoutParams(mv.w, mv.h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = (hit.x - mv.w / 2f).toInt(); y = (hit.y - mv.cy).toInt()
                if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            runCatching { wm.addView(mv, lp) }
            mv
        }
        h.postDelayed({ views.forEach { runCatching { wm.removeView(it) } } }, 3000)
    }

    fun hideOverlay() {
        editor.close()
        removeBar()
    }

    private fun removeBar() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        // 바로 지움 (removeView 는 다음 차례로 미뤄져서 새 바와 잠깐 겹침). 실패하면 안 보이게라도 하고 기록
        for (v in barViews) runCatching { wm.removeViewImmediate(v) }.onFailure { e ->
            if (v.isAttachedToWindow) { DLog.i("플로팅 바 지우기 실패: $e"); v.visibility = View.GONE }
        }
        barViews.clear()
        bar = null; barLp = null; logBox = null; playBtn = null; editBtn = null; recBtn = null; statusView = null; foldBtn = null; scrollView = null
    }

    /** 요정사냥 앱도 접근성이 켜져 있으면 그 앱의 바(모양이 같음)가 위에 남아 바가 두 개로 보임 → 알려 줌 (다른 앱의 창은 여기서 못 닫음) */
    fun warnElfBar() {
        val on = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains("$ELF_PKG/") == true
        DLog.i("플로팅 바: 턴사냥 창 ${barViews.size}개 (동작 중 $compact) · 요정사냥 접근성 ${if (on) "켜짐" else "꺼짐"}")
        if (on) Toast.makeText(this, "위에 바가 남아 있으면 요정사냥 앱의 바예요 — 그 바에서 [끄기]를 눌러 주세요", Toast.LENGTH_LONG).show()
    }

    fun resetOverlay() {
        Prefs(this).apply { overlayX = 0; overlayY = 0 }
        hideOverlay(); showOverlay()
    }

    /** 플로팅 바·로그 잠깐 숨기기/보이기 — 왼쪽 아래 무게 게이지·경험치 숫자를 읽을 때 가리지 않게 (로그가 게임 화면에 조금 걸침) */
    fun setBarHidden(hide: Boolean) {
        barHidden = hide
        h.post { applyHidden() }
    }

    private fun applyHidden() {
        bar?.visibility = if (hideNow) View.INVISIBLE else View.VISIBLE
        applyFold()
    }

    /** 상태에 맞는 바로 바꾸고, 위치 편집 중이면 노란 배경 */
    fun refreshPlay() {
        val run = hunter.running
        // 시작 → 왼쪽 아래 작은 바, 종료·스스로 멈춤 → 예전 바가 원래 자리로
        if (bar != null && run != compact) { removeBar(); showOverlay(); return }
        recBtn?.visibility = if (Prefs(this).admin || Recorder.on) View.VISIBLE else View.GONE
        editBtn?.background = if (editor.isOpen) GradientDrawable().apply {
            setColor(0x66FFD43B); cornerRadius = 14 * resources.displayMetrics.density
        } else null
    }

    /** 바가 지금 화면에서 차지하는 영역 (위치 편집 패널이 피하려고 씀) */
    fun barBottom(): Int {
        val v = bar ?: return 0
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        return loc[1] + v.height
    }
}

/** 실행 / 정지 / 종료 — 앱 화면, 플로팅 바, 볼륨키, 알림에서 공통으로 사용 */
object Controller {

    @Volatile private var checkedAt = 0L

    fun start(ctx: Context): Boolean {
        // 인증 서버 확인 (네트워크라 백그라운드에서 → 끝나면 다시 start). 1분 안에 확인했으면 건너뜀
        if (android.os.SystemClock.uptimeMillis() - checkedAt > 60_000) {
            Toast.makeText(ctx, "인증 확인 중…", Toast.LENGTH_SHORT).show()
            Thread {
                License.checkOnline(ctx, force = true)
                checkedAt = android.os.SystemClock.uptimeMillis()
                android.os.Handler(android.os.Looper.getMainLooper()).post { start(ctx) }
            }.start()
            return false
        }
        val svc = TapService.instance
        if (svc == null) {
            Toast.makeText(ctx, "먼저 접근성에서 두두 턴사냥을 켜 주세요", Toast.LENGTH_SHORT).show()
            return false
        }
        val p = Prefs(ctx)
        if (!License.canRun(ctx)) {
            Toast.makeText(ctx, License.statusText(ctx), Toast.LENGTH_LONG).show()
            ctx.startActivity(Intent(ctx, LicenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val miss = p.missing()
        if (miss.isNotEmpty()) {
            Toast.makeText(ctx, "먼저 정해 주세요: " + miss.joinToString(", "), Toast.LENGTH_LONG).show()
            return false
        }
        if (!Util.isLandscape(ctx)) {
            Toast.makeText(ctx, "퍼플 게임 화면(가로)에서 실행해 주세요", Toast.LENGTH_SHORT).show()
            return false
        }
        // 화면 캡처가 없으면 녹화 허용 창 → 허용되면 자동 시작
        if (!CaptureService.active) {
            CaptureService.startAfterReady = true
            ctx.startActivity(Intent(ctx, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        svc.editor.close()
        p.running = true
        svc.hunter.start()
        svc.refreshPlay()
        svc.showOverlay()   // [끄기]로 바를 닫아 둔 채 앱에서 시작해도 왼쪽 아래 바가 열리게
        svc.warnElfBar()
        Toast.makeText(ctx, "턴사냥 시작", Toast.LENGTH_SHORT).show()
        return true
    }

    /** 정지: 턴 진행만 멈춤 (화면 캡처는 유지 → 다시 ▶ 누를 때 녹화 허용 안 물어봄) */
    fun pause(ctx: Context) {
        Prefs(ctx).running = false
        TapService.instance?.hunter?.stop()
        TapService.instance?.refreshPlay()
    }

    /** 완전 종료: 캡처 끄고 플로팅 바도 닫기 */
    fun exit(ctx: Context) {
        pause(ctx)
        ctx.stopService(Intent(ctx, CaptureService::class.java))
        TapService.instance?.hideOverlay()
    }
}
