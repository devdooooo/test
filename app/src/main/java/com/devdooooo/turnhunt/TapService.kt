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
        instance = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        h.postDelayed({
            editor.refresh()
            // 화면 크기가 바뀌면 왼쪽 여백 폭도 바뀜 → 바를 다시 만듦
            if (bar != null && builtFor != screenKey()) { removeBar(); showOverlay() }
        }, 300)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (hunter.running && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            Controller.pause(this)
            Toast.makeText(this, "두두 턴사냥 정지", Toast.LENGTH_SHORT).show()
            return true
        }
        return false
    }

    // ---------- 터치 ----------
    /** 터치해도 되는 상태: 가로 화면(게임 중)이고, 화면이 켜져 있고, 잠금이 풀려 있음 */
    private fun canTapNow(): Boolean {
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
        if (!canTapNow()) { DLog.i("  터치 안 함(가로·화면켜짐·잠금해제 아님) (%.0f,%.0f)".format(x, y)); return }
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
    // 12/22 Doo: 왼쪽 검은 여백에 세로로. 위 = 버튼(시작·종료 한 버튼, 녹화, 접기 + 정지 상태에서만 나머지), 아래 = 로그.
    // 로그는 터치가 통과하는 별도 창 (게임 화면에 조금 걸쳐도 자동 터치를 막지 않게). 접기 = 로그 숨김.
    private var foldBtn: BarButton? = null

    private fun applyFold() {
        val f = Prefs(this).barFolded
        logBox?.visibility = if (f || barHidden) View.GONE else View.VISIBLE
        foldBtn?.set(if (f) BarIcon.CHEVRON_R else BarIcon.CHEVRON_L, if (f) "펼치기" else "접기")
    }

    private var bar: LinearLayout? = null
    private var barLp: WindowManager.LayoutParams? = null
    private var logBox: View? = null
    private var playBtn: BarButton? = null
    private var editBtn: BarButton? = null
    private var recBtn: BarButton? = null
    private var statusView: TextView? = null
    private var fixedStatus: String? = null
    /** 버튼 순서 전부 / 실행 중에는 숨기는 버튼 */
    private var allBtns: List<View> = emptyList()
    private var runHide: List<View> = emptyList()
    private var barCols = 3
    private var compact = false
    @Volatile private var barHidden = false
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

    /** 로그 칸: 맨 위 = 지금 단계·화면 판독값, 그 아래 = 지나간 단계 (새것부터, 넘치면 오래된 것이 아래에서 잘림) */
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
        val text = (listOf(now) + DLog.recentSteps()).joinToString("\n")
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

    private fun overlayLp(touch: Boolean) = WindowManager.LayoutParams(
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

    /** 보이는 버튼만 줄 맞춰 다시 배치 — 동작 중엔 여백에 들어가는 [barCols]개씩, 정지 상태엔 3개씩 */
    private fun layoutButtons() {
        val v = bar ?: return
        allBtns.forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        v.removeAllViews()
        val cols = if (compact) barCols else 3
        val dp = resources.displayMetrics.density
        barLp?.let { lp ->
            lp.width = maxOf(if (barCols * 46 * dp <= leftMargin()) leftMargin() else 0, ((cols * 46 + 8) * dp).toInt())
            if (v.isAttachedToWindow) runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) }
        }
        var row: LinearLayout? = null; var n = 0
        allBtns.filter { it.visibility != View.GONE }.forEach { b ->
            if (row == null || n == cols) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                v.addView(row); n = 0
            }
            row!!.addView(b); n++
        }
    }

    private fun buildOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Prefs(this)
        val dp = resources.displayMetrics.density
        val scr = Util.screenSize(this)
        val margin = leftMargin()
        val btnW = (46 * dp).toInt()
        val pad = (8 * dp).toInt()
        builtFor = screenKey()
        // 버튼 한 칸도 안 들어가는 기기(태블릿 등): 대화창을 가리지 않게 맨 아래에 버튼 한 줄 + 오른쪽에 두 줄 로그
        val narrow = margin < btnW + pad
        barCols = if (narrow) 3 else ((margin - pad) / btnW).coerceIn(1, 3)

        // 아래: 로그 (화면 높이의 40%). 게임 쪽으로는 4dp 만 — 더 들어가면 상점 목록·대화창 왼쪽 끝을 가려 이미지 찾기가 틀어짐
        val logH = if (narrow) (34 * dp).toInt() else (minOf(scr.x, scr.y) * 0.40f).toInt()
        val logW = if (narrow) (120 * dp).toInt() else margin + (4 * dp).toInt()
        statusView = TextView(this).apply {
            textSize = 9f; setTextColor(Color.WHITE)
            gravity = Gravity.TOP or Gravity.LEFT
            includeFontPadding = false
            setLineSpacing(0f, 1.05f)
            setPadding((5 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (4 * dp).toInt())
            background = GradientDrawable().apply { setColor(0xB3141414.toInt()); cornerRadius = 8 * dp }
        }
        val logLp = overlayLp(touch = false).apply { width = logW; height = logH; if (narrow) x = 3 * btnW + pad }
        wm.addView(statusView, logLp)
        logBox = statusView

        // 위: 버튼 (로그 바로 위)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply { setColor(0xDD2A2A2A.toInt()); cornerRadius = 12 * dp }
            setPadding((4 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
        }
        val lp = overlayLp(touch = true).apply { y = if (narrow) 0 else logH + (4 * dp).toInt() }

        fun btn(icon: BarIcon, label: String, color: Int, onClick: () -> Unit) = BarButton(this, icon, label, color).apply {
            setOnClickListener { onClick() }
        }
        // 시작/종료 한 버튼
        playBtn = btn(BarIcon.PLAY, "시작", Color.WHITE) {
            if (hunter.running) Controller.pause(this) else Controller.start(this)
        }
        // 녹화 (관리자만) — 실행 중에도 보임
        recBtn = btn(BarIcon.REC, "녹화", 0xFFFF5252.toInt()) { toggleRec() }.apply {
            visibility = if (p.admin) View.VISIBLE else View.GONE
        }
        Recorder.onChange = { h.post { refreshRec() } }
        foldBtn = btn(BarIcon.CHEVRON_L, "접기", 0xFFB0B0B0.toInt()) { p.barFolded = !p.barFolded; applyFold() }
        val scanBtn = btn(BarIcon.EYE, "키찾기", 0xFF9BE7FF.toInt()) { scanKeys() }
        val reportBtn = btn(BarIcon.AREA, "리포트", 0xFFFFD43B.toInt()) {
            startActivity(Intent(this, ReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        editBtn = btn(BarIcon.TARGET, "위치", Color.WHITE) {
            if (hunter.running) Controller.pause(this)
            editor.toggle()
            refreshPlay()
        }
        val gear = btn(BarIcon.SETTINGS, "설정", Color.WHITE) {
            if (hunter.running) Controller.pause(this)
            editor.close()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        val close = btn(BarIcon.CLOSE, "끄기", 0xFFFF6B6B.toInt()) { Controller.exit(this) }
        allBtns = listOf(playBtn!!, recBtn!!, foldBtn!!, scanBtn, reportBtn, editBtn!!, gear, close)
        runHide = listOf(scanBtn, reportBtn, editBtn!!, gear, close)

        wm.addView(layout, lp)
        bar = layout
        barLp = lp
        compact = false   // 실행 중이면 바로 아래 refreshPlay 가 줄이고 화면 켜짐 유지도 켬
        layoutButtons()
        applyFold()
        refreshPlay()
        updateStatusText()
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
                Toast.makeText(this, if (g) "🎥 녹화를 갤러리에 저장했어요 (동영상 › TurnHunt)" else "갤러리에 저장하지 못했어요 — 설정 › 리포트 탭에서 보내기를 써 주세요",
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
        bar?.let { runCatching { wm.removeView(it) } }
        logBox?.let { runCatching { wm.removeView(it) } }
        bar = null; barLp = null; logBox = null; playBtn = null; editBtn = null; recBtn = null; statusView = null; foldBtn = null
    }

    fun resetOverlay() {
        Prefs(this).apply { overlayX = 0; overlayY = 0 }
        hideOverlay(); showOverlay()
    }

    /** 플로팅 바·로그 잠깐 숨기기/보이기 — 왼쪽 아래 무게 게이지·경험치 숫자를 읽을 때 가리지 않게 (로그가 게임 화면에 조금 걸침) */
    fun setBarHidden(hide: Boolean) {
        barHidden = hide
        h.post {
            bar?.visibility = if (hide) View.INVISIBLE else View.VISIBLE
            applyFold()
        }
    }

    /** 실행 중이면 시작 → 종료, 위치 편집 중이면 노란 배경 */

    fun refreshPlay() {
        val run = hunter.running
        val recVis = if (Prefs(this).admin || Recorder.on) View.VISIBLE else View.GONE
        if (recBtn != null && recBtn?.visibility != recVis) { recBtn?.visibility = recVis; layoutButtons() }
        val v = bar; val lp = barLp
        if (v != null && lp != null && run != compact) {
            compact = run
            runHide.forEach { it.visibility = if (run) View.GONE else View.VISIBLE }
            // 실행 중엔 폰 화면이 꺼지지 않게 (자동 터치는 '사용자 조작'으로 안 쳐서 화면 꺼짐 시간이 지나면 꺼짐 → 캡처가 검게 멈춤, 12/22)
            lp.flags = if (run) lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                else lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
            layoutButtons()
            runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) }
        }
        playBtn?.let { b ->
            if (run) { b.set(BarIcon.STOP, "종료"); b.tint = 0xFFFF6B6B.toInt() }
            else { b.set(BarIcon.PLAY, "시작"); b.tint = 0xFF2EE66B.toInt() }
        }
        editBtn?.background = if (editor.isOpen) GradientDrawable().apply {
            setColor(0x66FFD43B); cornerRadius = 14 * resources.displayMetrics.density
        } else null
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
