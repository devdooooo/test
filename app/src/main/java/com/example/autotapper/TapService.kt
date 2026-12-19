package com.example.autotapper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
 * - 실제 화면 터치 수행 + 오토클릭 루프
 * - 화면 최상단 플로팅 바 (▶ 실행 / ■ 일시정지 / ⚙ 설정 / ✕ 종료)
 * - 볼륨 다운 = 일시정지
 */
class TapService : AccessibilityService() {

    companion object {
        @Volatile var instance: TapService? = null
    }

    private val h = Handler(Looper.getMainLooper())
    private var autoRunning = false
    private var autoPausedUntil = 0L
    private var lastTap = 0L
    private val nextDue = HashMap<Int, Long>()

    override fun onServiceConnected() {
        instance = this
        showOverlay()
        hs.post(searchLoop)
    }

    /** 화면 회전(퍼플 스트리밍 가로 전환 등) 시 마커를 새 화면 크기에 맞게 다시 그림 */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        h.postDelayed({ if (bar != null) editor.refresh() }, 300)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hideOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hs.removeCallbacksAndMessages(null)
        hideOverlay()
        instance = null
        stopAuto()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (Prefs(this).running && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            Controller.pause(this)
            Toast.makeText(this, "두두 오토클릭커 일시정지", Toast.LENGTH_SHORT).show()
            return true
        }
        return false
    }

    // ---------- 터치 ----------
    private fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        dispatchGesture(g, null, null)
        lastTap = SystemClock.uptimeMillis()
        editor.flash(x, y)   // 👁 표시 중이면 해당 마커 반짝
    }

    private fun runSequence(points: List<Pair<Float, Float>>) {
        val gap = Prefs(this).tapGap
        points.forEachIndexed { i, (x, y) -> h.postDelayed({ tap(x, y) }, i * gap) }
    }

    /** 이벤트(색 변화/알림)로 인한 터치: 오토클릭보다 우선 */
    fun triggerTaps(points: List<Pair<Float, Float>>) {
        if (points.isEmpty()) return
        val gap = Prefs(this).tapGap
        autoPausedUntil = SystemClock.uptimeMillis() + points.size * gap + 500
        Feedback.fire(this)   // 진동/소리
        h.post { runSequence(points) }
    }

    /** 같은 위치를 times 번, delayMs 간격으로 반복 터치 (알림 감지용). 그동안 오토클릭은 잠시 멈춤 */
    fun triggerRepeat(x: Float, y: Float, times: Int, delayMs: Long) {
        val n = times.coerceIn(1, 50)
        val d = delayMs.coerceAtLeast(100)
        autoPausedUntil = SystemClock.uptimeMillis() + n * d + 500
        Feedback.fire(this)
        repeat(n) { i -> h.postDelayed({ tap(x, y) }, i * d) }
    }

    // ---------- 6. 텍스트 검색 스와이프 ----------
    /** 검색 전용 핸들러 (오토클릭 정지 시 지워지지 않게 분리) */
    private val hs = Handler(Looper.getMainLooper())
    private var searchRow = 0
    private var nextSweep = 0L
    private var searchGestureUntil = 0L

    /** 다른 기능이 쓰지 않는 틈에만 한 줄씩 스와이프 */
    private val searchLoop = object : Runnable {
        override fun run() {
            try { searchStep() } catch (_: Exception) {}
            hs.postDelayed(this, 80)
        }
    }

    private fun searchStep() {
        val p = Prefs(this)
        val now = SystemClock.uptimeMillis()
        val test = Search.testActive(now)
        if (!test && !(p.running && p.searchEnabled)) return
        if (!CaptureService.active) return                       // 화면 녹화 없으면 글자를 못 읽음
        if (!Search.isLandscape(this)) return                    // 가로 화면(게임 중)일 때만
        if (editor.mode == MarkerEditor.Mode.EDIT || editor.mode == MarkerEditor.Mode.DELETE) return
        if (now < nextSweep || now < searchGestureUntil) return
        if (now < autoPausedUntil) return                        // 알림·색감지 터치 중
        if (now - Search.lastTele < p.searchCooldownMs) return   // 텔레포트 직후
        val swipe = p.searchSwipeMs.coerceIn(80, 2000)
        if (now - lastTap < p.tapGap) return                     // 방금 다른 터치가 있었음
        // 오토클릭이 곧 눌러야 하면 양보
        if (autoRunning) {
            val list = Rules.auto(this)
            val soonest = list.indices.minOfOrNull { nextDue[it] ?: 0L } ?: Long.MAX_VALUE
            if (soonest - now < swipe + p.tapGap) return
        }

        // 캐릭터(S) 중심으로 안쪽 → 바깥 원을 한 바퀴씩 (빙글빙글)
        val rings = p.searchRows.toInt().coerceIn(1, 15)
        val c = Search.cfg(this)
        val (mrx, mry) = Search.radii(this, c, p)
        // 원 반지름을 가운데부터 고르게: (i+0.5)/rings → 가장 안쪽 원이 중심 근처까지 덮고,
        // 타원 안 어느 점이든 가장 가까운 원과의 거리가 '원 간격의 절반' 이하 (안쪽도 꽉 차게)
        val k = (searchRow + 0.5f) / rings
        val rx = mrx * k; val ry = mry * k
        val oval = android.graphics.RectF(c.x1 - rx, c.y1 - ry, c.x1 + rx, c.y1 + ry)
        val path = Path().apply {
            addOval(oval, if (searchRow % 2 == 0) Path.Direction.CW else Path.Direction.CCW)
        }
        val dur = (swipe * k).toLong().coerceAtLeast(120)   // 커서 속도 일정: 둘레에 비례 (가장 큰 원 = 설정 시간)
        dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build(),
            null, null
        )
        val swipeUsed = dur
        searchGestureUntil = now + swipeUsed + 30
        Search.ocrUntil = now + swipeUsed + 500
        searchRow++
        if (searchRow >= rings) {
            searchRow = 0
            nextSweep = now + swipeUsed + p.searchIntervalMs.coerceAtLeast(0)
        }
    }

    /** 키워드 발견 → T 터치 (다른 터치보다 우선) */
    fun teleport(x: Int, y: Int) {
        Search.lastTele = SystemClock.uptimeMillis()
        searchRow = 0
        triggerRepeat(x.toFloat(), y.toFloat(), 1, 100)
    }

    /** 5초 뒤 검색 1회 테스트: 텔레포트하지 않고 인식된 글자를 보여줌 */
    fun startSearchTest(delaySec: Int = 5) {
        val p = Prefs(this)
        val rows = p.searchRows.toInt().coerceIn(1, 15)
        val dur = rows * (p.searchSwipeMs + p.tapGap + 100) + 1500
        hs.postDelayed({
            if (!Search.isLandscape(this))
                Toast.makeText(this, "검색은 가로 화면(게임 화면)에서만 동작해요", Toast.LENGTH_SHORT).show()
            searchRow = 0; nextSweep = 0; Search.lastTele = 0
            Search.testUntil = SystemClock.uptimeMillis() + dur
        }, delaySec * 1000L)
    }

    // ---------- 1. 오토클릭 ----------
    /** 위치마다 각자 간격으로 터치. 동시에 몰리면 '연속 터치 간격'만큼 띄워서 하나씩 */
    private val autoLoop = object : Runnable {
        override fun run() {
            if (!autoRunning) return
            val p = Prefs(this@TapService)
            val now = SystemClock.uptimeMillis()
            if (now >= autoPausedUntil && now - lastTap >= p.tapGap) {
                val list = Rules.auto(this@TapService)
                for ((i, t) in list.withIndex()) {
                    if (now >= (nextDue[i] ?: 0L)) {
                        tap(t.x.toFloat(), t.y.toFloat())
                        nextDue[i] = now + t.ms.coerceAtLeast(100)
                        break   // 한 번에 하나만
                    }
                }
            }
            h.postDelayed(this, 50)
        }
    }

    fun startAuto() {
        if (autoRunning) return
        autoRunning = true
        nextDue.clear()
        h.post(autoLoop)
    }

    fun stopAuto() {
        autoRunning = false
        h.removeCallbacksAndMessages(null)
    }

    // ---------- 화면 최상단 플로팅 바 ----------
    private var bar: LinearLayout? = null
    private val editor by lazy { MarkerEditor(this).also { it.onChange = { refreshOverlay() } } }
    private var playBtn: TextView? = null
    private var editBtn: TextView? = null
    private var delBtn: TextView? = null
    private var viewBtn: TextView? = null

    val overlayShown get() = bar != null

    /** 플로팅 바 표시 — 실패하면 오류 내용을 저장해서 앱 화면에 보여줌 */
    fun showOverlay() {
        if (bar != null) return
        try {
            buildOverlay()
            Prefs(this).overlayError = ""
        } catch (e: Throwable) {
            bar = null
            val msg = "${e.javaClass.simpleName}: ${e.message}"
            Prefs(this).overlayError = msg
            Toast.makeText(this, "플로팅 바 오류: $msg", Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Prefs(this)
        val dp = resources.displayMetrics.density

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(0xDD2A2A2A.toInt()); cornerRadius = 26 * dp
            }
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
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
            // 화면 위쪽 가운데 기준 (x = 가운데에서 좌우로 얼마나 떨어졌는지)
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            val half = Util.screenSize(this@TapService).x / 2
            x = p.overlayX.coerceIn(-half, half); y = p.overlayY
            if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        fun btn(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
            text = label; textSize = 20f; setTextColor(color); gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), (46 * dp).toInt())
            setOnClickListener { onClick() }
        }.also { layout.addView(it) }

        // ⠿ 손잡이: 끌어서 위치 이동
        val handle = btn("⠿", Color.GRAY) {}
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    val half = Util.screenSize(this@TapService).x / 2
                    lp.x = (startX + (e.rawX - downX).toInt()).coerceIn(-half, half)
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceAtLeast(0)
                    wm.updateViewLayout(layout, lp)
                }
                MotionEvent.ACTION_UP -> { p.overlayX = lp.x; p.overlayY = lp.y }
            }
            true
        }
        playBtn = btn("▶", Color.WHITE) {
            editor.endEditing()
            if (Controller.start(this)) Toast.makeText(this, "실행", Toast.LENGTH_SHORT).show()
        }
        btn("■", Color.WHITE) { Controller.pause(this) }
        val gear = btn("⚙", Color.WHITE) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        editBtn = btn("🎯", Color.WHITE) { editor.toggleEdit() }     // 위치 편집 (끌어서 이동/추가)
        delBtn = btn("🗑", Color.WHITE) { editor.toggleDelete() }    // 위치 삭제 (탭해서 삭제)
        viewBtn = btn("👁", Color.WHITE) { editor.toggleView() }     // 위치 표시/숨김
        val close = btn("✕", 0xFFFF6B6B.toInt()) { Controller.exit(this) }

        // 접기/펼치기: 접으면 ⠿ ▶ ■ › 만 남김
        val extras = listOf(gear, editBtn!!, delBtn!!, viewBtn!!, close)
        lateinit var fold: TextView
        fun applyFold() {
            val c = p.barCollapsed
            extras.forEach { it.visibility = if (c) View.GONE else View.VISIBLE }
            fold.text = if (c) "›" else "‹"
        }
        fold = btn("‹", Color.GRAY) {
            p.barCollapsed = !p.barCollapsed
            applyFold()
        }
        applyFold()

        wm.addView(layout, lp)
        bar = layout
        editor.restoreView()   // 👁 켜 둔 상태였으면 마커 다시 표시
        refreshOverlay()
    }

    /** 위치를 화면 위쪽 가운데로 초기화하고 다시 띄우기 */
    fun resetOverlay() {
        Prefs(this).apply { overlayX = 0; overlayY = 0 }
        hideOverlay()
        showOverlay()
    }

    fun hideOverlay() {
        editor.close()
        bar?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        bar = null; playBtn = null; editBtn = null; delBtn = null; viewBtn = null
    }

    /** 실행 중이면 ▶ 를 초록색으로 */
    fun refreshOverlay() {
        playBtn?.setTextColor(if (Prefs(this).running) 0xFF2EE66B.toInt() else Color.WHITE)
        // 켜진 모드 버튼은 노란 배경으로 강조
        fun mark(v: TextView?, on: Boolean) {
            v?.background = if (on) GradientDrawable().apply {
                setColor(0x66FFD43B); cornerRadius = 14 * resources.displayMetrics.density
            } else null
        }
        if (bar != null) {
            mark(editBtn, editor.mode == MarkerEditor.Mode.EDIT)
            mark(delBtn, editor.mode == MarkerEditor.Mode.DELETE)
            mark(viewBtn, editor.viewOn)
        }
    }

    /** 앱 설정 화면에서 좌표가 바뀌면 표시 중인 마커 갱신 */
    fun refreshMarkers() { if (bar != null) editor.refresh() }
}

/** 실행 / 일시정지 / 종료 — 앱 화면, 플로팅 바, 볼륨키, 알림에서 공통으로 사용 */
object Controller {

    fun start(ctx: Context): Boolean {
        val svc = TapService.instance
        if (svc == null) {
            Toast.makeText(ctx, "먼저 접근성에서 두두 오토클릭커를 켜 주세요", Toast.LENGTH_SHORT).show()
            return false
        }
        val p = Prefs(ctx)
        p.running = true
        if (p.autoEnabled) svc.startAuto() else svc.stopAuto()
        // 색 감지를 쓰는데 화면 캡처가 아직 없으면 녹화 허용 창 띄우기 (종료 전까지 한 번만)
        if ((p.colorEnabled || p.searchEnabled || p.debuffEnabled) && !CaptureService.active) {
            ctx.startActivity(Intent(ctx, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        svc.refreshOverlay()
        return true
    }

    /** 일시정지: 터치는 멈추고 화면 캡처는 유지 (다시 ▶ 누를 때 녹화 허용 안 물어봄) */
    fun pause(ctx: Context) {
        Prefs(ctx).running = false
        TapService.instance?.stopAuto()
        TapService.instance?.refreshOverlay()
    }

    /** 완전 종료: 캡처 끄고 플로팅 바도 닫기 (⚙ 앱에서 '플로팅 바 표시'로 다시 띄움) */
    fun exit(ctx: Context) {
        pause(ctx)
        ctx.stopService(Intent(ctx, CaptureService::class.java))
        TapService.instance?.hideOverlay()
    }
}
