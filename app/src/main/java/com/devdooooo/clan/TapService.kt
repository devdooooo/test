package com.devdooooo.clan

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/** 접근성 서비스: 화면 누르기, 글 입력, 게임 위의 작은 바. ⚠ 이름을 바꾸면 켜 둔 접근성이 꺼짐 */
class TapService : AccessibilityService() {
    companion object { @Volatile var instance: TapService? = null; private const val PURPLE = "com.ncsoft." }

    val h = Handler(Looper.getMainLooper())
    val runner by lazy { Runner(this) }
    private val st by lazy { Store(this) }
    @Volatile private var front = false
    @Volatile private var watching = false

    override fun onServiceConnected() {
        instance = this
        watching = true
        Recent.onChange = { h.post { refresh() } }
        // 앱 창 정보는 그 앱이 답할 때까지 기다리므로 따로 도는 스레드에서 읽음
        thread(isDaemon = true) {
            while (watching) {
                val f = runCatching { purpleInFront() }.getOrDefault(front)
                if (f != front) { front = f; h.post { place() } }
                Thread.sleep(400)
            }
        }
        showBar()
    }

    override fun onUnbind(intent: Intent?): Boolean { end(); return super.onUnbind(intent) }
    override fun onDestroy() { end(); super.onDestroy() }
    private fun end() { watching = false; runner.stop(); hideBar(); Recent.onChange = null; instance = null }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); h.postDelayed({ if (bar != null) { hideBar(); showBar() } }, 300) }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (runner.running && front && e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) { if (e.action == KeyEvent.ACTION_DOWN) stop(null); return true }
        return false
    }

    private fun purpleInFront(): Boolean {
        val scr = Util.screenSize(this); val b = Rect()
        val big = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && run { it.getBoundsInScreen(b); b.width().toLong() * b.height() * 2 > scr.x.toLong() * scr.y } }
        if (big.isEmpty()) return front
        return big.any { it.root?.packageName?.startsWith(PURPLE) == true }
    }

    /** 눌러도 되는 상태: 퍼플이 앞, 가로, 화면 켜짐, 잠금 풀림 */
    fun inGame(): Boolean = front && Util.landscape(this) && (getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive &&
        !(getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked

    // ---------- 누르기·입력 ----------
    fun tap(x: Float, y: Float) {
        if (!inGame()) return
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 60)).build(), null, null)
    }
    fun back() { if (inGame()) performGlobalAction(GLOBAL_ACTION_BACK) }

    /** 퍼플이 띄운 입력칸 */
    fun field(): AccessibilityNodeInfo? {
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable && ofPurple(it) }?.let { return it }
        for (r in runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList())) if (ofPurple(r)) editable(r)?.let { return it }
        return null
    }
    private fun ofPurple(n: AccessibilityNodeInfo) = n.packageName?.startsWith(PURPLE) == true
    private fun editable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) editable(n.getChild(i))?.let { return it }
        return null
    }
    fun type(text: String) = field()?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }) == true

    /** 키보드 엔터 → 안 되면 입력줄 오른쪽 보내기 버튼 */
    fun submit() {
        val n = field() ?: return
        if (Build.VERSION.SDK_INT >= 30 && n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return
        val eb = Rect(); n.getBoundsInScreen(eb)
        var best: AccessibilityNodeInfo? = null; var bestX = Int.MAX_VALUE
        fun walk(x: AccessibilityNodeInfo?) {
            if (x == null) return
            val b = Rect(); x.getBoundsInScreen(b)
            if (x.isClickable && x.isVisibleToUser && b.left >= eb.right - 4 && b.centerY() in eb.top..eb.bottom && b.left < bestX) { best = x; bestX = b.left }
            for (i in 0 until x.childCount) walk(x.getChild(i))
        }
        var root = n; while (true) root = root.parent ?: break
        walk(root)
        best?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    // ---------- 시작·정지 ----------
    private var starting = false

    fun start() {
        if (runner.running || starting) return
        if (!runner.anyOn()) { say("켜진 기능이 없어요. 설정에서 켜 주세요"); return }
        starting = true
        say("인증 확인 중…")
        thread {
            val err = Server(this).check()
            h.post {
                starting = false
                when {
                    err != null -> say(err)
                    !st.allowed -> { hideBar(); startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    !runner.anyOn() -> say("지급할 달을 먼저 골라 주세요")
                    runner.needsScreen() && !CaptureService.active -> startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    else -> { runner.start(); Recent.add("시작"); if (st.paying || st.kaogaOn) { if (!TradeScreen.READY) Recent.add("교환 지급은 준비 중이에요") }; showBar(); rebuild() }
                }
            }
        }
    }

    /** why = null 이면 직접 정지 */
    fun stop(why: String?) {
        if (!runner.running) return
        runner.stop()
        Recent.add(if (why == null) "정지" else "멈춤 · $why")
        rebuild()
        if (why != null) alert(why)
    }

    private fun alert(msg: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("alert", "멈춤 알림", NotificationManager.IMPORTANCE_HIGH))
        runCatching { nm.notify(7, Notification.Builder(this, "alert").setSmallIcon(android.R.drawable.ic_dialog_alert).setContentTitle("${App.TITLE} 멈춤").setContentText(msg)
            .setContentIntent(PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build()) }
    }
    private fun say(s: String) = Recent.add(s)

    // ---------- 바: 정지 = 끌어서 옮기는 가로 바, 동작 중 = 왼쪽 아래 여백에 [종료]와 기록 ----------
    private var bar: LinearLayout? = null
    private var text: TextView? = null
    private var built = false
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    fun rebuild() { if (bar != null && built != runner.running) { hideBar(); showBar() } else refresh() }
    fun hideBar() { bar?.let { b -> runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(b) } }; bar = null; text = null }
    private fun place() { bar?.visibility = if (front) View.VISIBLE else View.GONE; refresh() }

    fun refresh() {
        val v = text ?: return
        val r = Recent.list()
        v.text = if (built) (listOf(runner.status) + r).take(7).joinToString("\n") else r.firstOrNull() ?: "시작을 눌러 주세요"
    }

    private fun button(s: String, c: Int, f: () -> Unit) = TextView(this).apply {
        text = s; textSize = 13f; setTextColor(c); gravity = Gravity.CENTER; setPadding(px(10), px(9), px(10), px(9)); setOnClickListener { f() }
    }

    @SuppressLint("ClickableViewAccessibility")
    /** 인증된 기기에서만 바가 보임 */
    fun showBar() {
        if (!st.allowed) return
        if (bar != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        built = runner.running
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        val box = LinearLayout(this).apply { background = GradientDrawable().apply { setColor(0xDD2A2023.toInt()); cornerRadius = 14 * dp }; gravity = Gravity.CENTER_VERTICAL }
        val t = TextView(this).apply { setTextColor(Color.WHITE); ellipsize = TextUtils.TruncateAt.END }
        if (built) {
            box.orientation = LinearLayout.VERTICAL
            box.addView(button("■ 종료", 0xFFFF8A8A.toInt()) { stop(null) })
            val s = Util.screenSize(this); val margin = Layout.of(s).gx.toInt()
            box.addView(t.apply { textSize = 9f; setLines(7); setPadding(px(6), 0, px(4), px(5)) }, LinearLayout.LayoutParams(maxOf(margin, px(120)), LinearLayout.LayoutParams.WRAP_CONTENT))
            lp.gravity = Gravity.BOTTOM or Gravity.LEFT
        } else {
            val grip = button("⠿ ${App.TITLE}", 0xFFF2C4CA.toInt()) {}
            var dx = 0f; var dy = 0f; var sx = 0; var sy = 0
            grip.setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y }
                    MotionEvent.ACTION_MOVE -> { lp.x = sx + (e.rawX - dx).toInt(); lp.y = (sy + (e.rawY - dy).toInt()).coerceAtLeast(0); wm.updateViewLayout(box, lp) }
                    MotionEvent.ACTION_UP -> { st.barX = lp.x; st.barY = lp.y }
                }
                true
            }
            box.addView(grip)
            box.addView(button("▶ 시작", Color.WHITE) { start() })
            box.addView(button("설정", Color.WHITE) { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
            box.addView(button("끄기", 0xFFFF8A8A.toInt()) { stopService(Intent(this, CaptureService::class.java)); hideBar() })
            box.addView(t.apply { textSize = 10f; maxLines = 2; maxWidth = px(170); setPadding(0, 0, px(12), 0) })
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.x = st.barX; lp.y = st.barY
        }
        text = t
        if (runCatching { wm.addView(box, lp) }.isSuccess) bar = box
        place()
    }
}
