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
        /** HP 터치(50ms)가 끝날 때까지 다른 터치를 미루는 시간 */
        private const val URGENT_MS = 120L
    }

    private val h = Handler(Looper.getMainLooper())          // 오토클릭 반복
    private val he = Handler(Looper.getMainLooper())         // 이벤트 터치 (알림·색감지·디버프) — 오토클릭 정지와 무관
    private var autoRunning = false
    private var autoPausedUntil = 0L
    private var lastTap = 0L
    private val nextDue = HashMap<Int, Long>()

    override fun onServiceConnected() {
        ALog.init(this)
        instance = this
        showOverlay()
    }

    /** 화면 회전(퍼플 스트리밍 가로 전환 등) 시 마커를 새 화면 크기에 맞게 다시 그림 */
    /**
     * 화면 회전 시
     *  - 세로 화면: 마커 표시·편집(🎯🗑👁▣)을 끄고 해당 버튼을 숨김
     *  - 가로 화면: 👁 켜 둔 상태였으면 다시 표시
     *  - 플로팅 바는 상단 가운데로 다시 정렬
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        h.postDelayed({ onRotate() }, 300)
    }

    private fun onRotate() {
        if (bar == null) return
        if (Util.isLandscape(this) && !atHome) editor.restoreView() else editor.close()
        barLayout()
        clampBarSoon()
        barLp?.let { lp ->
            lp.x = 0; lp.y = 0
            Prefs(this).apply { overlayX = 0; overlayY = 0 }
            runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(bar, lp) }
        }
        refreshOverlay()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hideOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        he.removeCallbacksAndMessages(null)
        hideOverlay()
        instance = null
        stopAuto()
        super.onDestroy()
    }

    /** 홈 화면(런처) 패키지 — 홈 버튼으로 나가면 일시정지할 때 판별용 */
    private val homePkgs: Set<String> by lazy {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName }.toSet()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString().orEmpty()
        // 홈으로 가면 떠 있는 창을 모두 숨기고, 다른 앱이 앞에 오면 다시 보임 (Doo 12/24).
        // 토스트·키보드·알림창은 앞 화면이 아니라서 넘김. 설정 앱도 홈으로 등록돼 있어서 뺌
        when {
            pkg in homePkgs && pkg != "com.android.settings" -> setHome(true)
            cls.startsWith("android.widget.Toast") || pkg == "com.android.systemui" || pkg == "android" -> {}
            pkg.startsWith("com.ncsoft.") || !cls.startsWith("android.") -> setHome(false)
        }
        if (pkg in homePkgs && Prefs(this).running) {
            Controller.pause(this)
            Toast.makeText(this, "홈 화면 — 일시정지", Toast.LENGTH_SHORT).show()
        }
    }
    override fun onInterrupt() {}

    /** 홈 화면이 앞에 있음 */
    private var atHome = false
    private fun setHome(on: Boolean) {
        if (on == atHome) return
        atHome = on
        if (on) editor.close()   // 영역 설정 중이던 표시도 닫음
        bar?.visibility = if (on) View.GONE else View.VISIBLE
        if (!on) clampBarSoon()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (Prefs(this).running && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            Controller.pause(this)
            Toast.makeText(this, "두두 오토클릭커 일시정지", Toast.LENGTH_SHORT).show()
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

    /** 이 시각까지는 HP 터치가 눌리는 중 → 다른 터치가 끼어들면 앞 터치가 취소되므로 잠깐 미룸 */
    private var urgentUntil = 0L

    /** HP 이벤트: 다른 터치보다 먼저 바로 누름 (텔레포트·귀환이 다른 터치에 취소되지 않게, Doo 12/25) */
    fun triggerUrgent(at: Pair<Float, Float>) {
        autoPausedUntil = maxOf(autoPausedUntil, SystemClock.uptimeMillis() + Prefs(this).tapGap + 500)
        he.postAtFrontOfQueue {
            urgentUntil = 0L
            tap(at.first, at.second)
            urgentUntil = SystemClock.uptimeMillis() + URGENT_MS
        }
        Feedback.fire(this)
    }

    private fun tap(x: Float, y: Float) {
        val left = urgentUntil - SystemClock.uptimeMillis()
        if (left > 0) { he.postDelayed({ tap(x, y) }, left); return }
        if (!canTapNow()) return   // 홈 화면·다른 앱(세로)·꺼진 화면·잠금화면에서는 누르지 않음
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
        points.forEachIndexed { i, (x, y) -> he.postDelayed({ tap(x, y) }, i * gap) }
    }

    /** 이벤트(색 변화/알림)로 인한 터치: 오토클릭보다 우선 */
    fun triggerTaps(points: List<Pair<Float, Float>>) {
        if (points.isEmpty()) return
        val gap = Prefs(this).tapGap
        autoPausedUntil = SystemClock.uptimeMillis() + points.size * gap + 500
        Feedback.fire(this)   // 진동/소리
        he.post { runSequence(points) }
    }

    /** 같은 위치를 times 번, delayMs 간격으로 반복 터치 (알림 감지용). 그동안 오토클릭은 잠시 멈춤 */
    fun triggerRepeat(x: Float, y: Float, times: Int, delayMs: Long) {
        val n = times.coerceIn(1, 50)
        val d = delayMs.coerceAtLeast(100)
        autoPausedUntil = SystemClock.uptimeMillis() + n * d + 500
        Feedback.fire(this)
        repeat(n) { i -> he.postDelayed({ tap(x, y) }, i * d) }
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
                        nextDue[i] = now + t.ms.coerceAtLeast(100)
                        // 키 위치를 모르면 알림만 띄우고 그 위치는 건너뜀
                        val xy = KeyMap.resolve(this@TapService, t.key, t.x, t.y, "오토클릭 A${i + 1}") ?: continue
                        tap(xy.first, xy.second)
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

    /** 오토클릭만 멈춤 (진행 중인 이벤트 반복 터치는 그대로) */
    fun stopAuto() {
        autoRunning = false
        h.removeCallbacksAndMessages(null)
    }

    /** 진행 중인 이벤트 반복 터치 취소 (■ 정지·편집 시작·종료 때) */
    fun stopEvents() {
        he.removeCallbacksAndMessages(null)
        autoPausedUntil = 0
    }

    // ---------- 화면 최상단 플로팅 바 ----------
    private var bar: LinearLayout? = null
    private val editor by lazy { MarkerEditor(this).also { it.onChange = { refreshOverlay() } } }
    private var playBtn: BarButton? = null
    private var areaBtn: BarButton? = null
    private var barLp: WindowManager.LayoutParams? = null
    /** 접기 상태·화면 방향에 맞게 바 버튼 보이기/숨기기 */
    private var barLayout: () -> Unit = {}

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
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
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

        fun btn(icon: BarIcon, label: String, color: Int, onClick: () -> Unit) = BarButton(this, icon, label, color).apply {
            setOnClickListener { onClick() }
        }.also { layout.addView(it) }

        // 손잡이: 끌어서 위치 이동
        val handle = btn(BarIcon.GRIP, "이동", Color.GRAY) {}
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    val maxX = barMaxX(layout)
                    lp.x = (startX + (e.rawX - downX).toInt()).coerceIn(-maxX, maxX)
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceAtLeast(0)
                    wm.updateViewLayout(layout, lp)
                }
                MotionEvent.ACTION_UP -> { p.overlayX = lp.x; p.overlayY = lp.y }
            }
            true
        }
        playBtn = btn(BarIcon.PLAY, "실행", Color.WHITE) {
            editor.endEditing()
            if (Controller.start(this)) Toast.makeText(this, "실행", Toast.LENGTH_SHORT).show()
        }
        btn(BarIcon.PAUSE, "정지", Color.WHITE) { Controller.pause(this) }
        val gear = btn(BarIcon.SETTINGS, "설정", Color.WHITE) {
            if (p.running) Controller.pause(this)   // 설정 열 때는 실행 중지
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        // 위치 편집(🎯)·삭제(🗑)·보기(👁)는 없앰 — 기능마다 키설정의 퍼플 버튼을 골라 누름
        if (p.markersVisible) p.markersVisible = false
        areaBtn = btn(BarIcon.AREA, "영역", 0xFFFF9FE3.toInt()) { editor.toggleArea() }    // 디버프 검색 영역 설정
        val close = btn(BarIcon.CLOSE, "종료", 0xFFFF6B6B.toInt()) { Controller.exit(this) }

        // 접기/펼치기: 접으면 ⠿ ▶ ■ › 만 남김. 세로 화면에서는 ▣ 숨김
        val extras = listOf(gear, areaBtn!!, close)
        val landOnly = setOf(areaBtn!!)
        lateinit var fold: BarButton
        barLayout = {
            val c = p.barCollapsed
            val land = Util.isLandscape(this)
            // 영역 버튼은 디버프 감지가 켜져 있을 때만
            fun featureOk(v: View) = if (v === areaBtn) p.debuffEnabled else true
            extras.forEach { it.visibility = if (!c && (it !in landOnly || land) && featureOk(it)) View.VISIBLE else View.GONE }
            if (c) fold.set(BarIcon.CHEVRON_R, "펼치기") else fold.set(BarIcon.CHEVRON_L, "접기")
        }
        fold = btn(BarIcon.CHEVRON_L, "접기", Color.GRAY) {
            p.barCollapsed = !p.barCollapsed
            barLayout()
            clampBarSoon()   // 펼치면 넓어지므로 화면 밖으로 나가지 않게 다시 맞춤
        }
        barLayout()

        if (atHome) layout.visibility = View.GONE
        wm.addView(layout, lp)
        bar = layout
        barLp = lp
        clampBarSoon()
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
        bar = null; playBtn = null; areaBtn = null; barLp = null
    }

    /**
     * 실행하면 바를 접고(이동·실행·정지·펼치기만), 정지하면 다시 펼침.
     * 접힌 바가 디버프 검색 영역을 가리면 화면 녹화에 바가 찍혀 아이콘을 못 찾으므로 왼쪽 끝으로 비켜 줌.
     */
    fun onRunStateChanged(running: Boolean) {
        if (bar == null) return
        val p = Prefs(this)
        if (p.barCollapsed != running) { p.barCollapsed = running; barLayout() }
        clampBarSoon()
        if (running) bar?.postDelayed({ avoidDebuffAreas() }, 150)
    }

    private fun avoidDebuffAreas() {
        val v = bar ?: return; val lp = barLp ?: return
        val p = Prefs(this)
        if (!p.debuffEnabled || !Util.isLandscape(this)) return
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        val barRect = android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
        val hit = Debuff.areas(this).withIndex().any { (i, a) -> p.debuffAreaOn(i) && android.graphics.Rect.intersects(barRect, Debuff.rectOf(a)) }
        if (!hit) return
        lp.x = -barMaxX(v)   // 왼쪽 끝 (퍼플 왼쪽 여백)
        p.overlayX = lp.x
        runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) }
        Toast.makeText(this, "플로팅 바가 디버프 검색 영역을 가려서 왼쪽으로 옮겼어요", Toast.LENGTH_SHORT).show()
    }

    /** 바 전체가 화면 안에 들어오는 최대 x (가운데 기준 좌우 이동 거리) */
    private fun barMaxX(v: View): Int {
        val sw = Util.screenSize(this).x
        val bw = if (v.width > 0) v.width else { v.measure(0, 0); v.measuredWidth }
        return ((sw - bw) / 2).coerceAtLeast(0)
    }

    /** 바 크기가 바뀐 뒤(접기·펼치기, 회전) 화면 밖으로 잘리지 않게 위치를 다시 맞춤 */
    private fun clampBarSoon() {
        val v = bar ?: return
        v.post {
            val lp = barLp ?: return@post
            val maxX = barMaxX(v)
            val nx = lp.x.coerceIn(-maxX, maxX)
            if (nx != lp.x) {
                lp.x = nx
                Prefs(this).overlayX = nx
                runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp) }
            }
        }
    }

    /** 실행 중이면 ▶ 를 초록색으로 */
    fun refreshOverlay() {
        playBtn?.tint = if (Prefs(this).running) 0xFF2EE66B.toInt() else Color.WHITE
        // 켜진 모드 버튼은 노란 배경으로 강조
        fun mark(v: View?, on: Boolean) {
            v?.background = if (on) GradientDrawable().apply {
                setColor(0x66FFD43B); cornerRadius = 14 * resources.displayMetrics.density
            } else null
        }
        if (bar != null) {
            mark(areaBtn, editor.mode == MarkerEditor.Mode.AREA)
        }
    }

    /** 앱 설정 화면에서 좌표가 바뀌면 표시 중인 마커 갱신 */
    fun refreshMarkers() {
        if (bar == null) return
        val p = Prefs(this)
        val anyOn = p.autoEnabled || p.notiEnabled || p.colorEnabled || p.debuffEnabled
        // 기능을 끄면 그 버튼의 모드도 닫기
        if ((editor.mode == MarkerEditor.Mode.AREA && !p.debuffEnabled) || (!anyOn && editor.mode != MarkerEditor.Mode.OFF)) editor.endEditing()
        if (!anyOn && editor.viewOn) editor.toggleView()
        editor.refresh()
        barLayout(); clampBarSoon(); refreshOverlay()
    }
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
        ALog.init(ctx)
        ALog.i("▶ 실행 (오토 ${p.autoEnabled} · 알림 ${p.notiEnabled} · 색 ${p.colorEnabled} · 디버프 ${p.debuffEnabled} · 경험치기록 ${p.expRecord})")
        if (p.autoEnabled) svc.startAuto() else svc.stopAuto()
        // 색 감지·디버프·경험치 기록을 쓰는데 화면 캡처가 아직 없으면 녹화 허용 창 띄우기 (종료 전까지 한 번만)
        if ((p.colorEnabled || p.debuffEnabled || p.expRecord) && !CaptureService.active) {
            ctx.startActivity(Intent(ctx, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        svc.refreshOverlay()
        svc.onRunStateChanged(true)
        return true
    }

    /** 일시정지: 터치는 멈추고 화면 캡처는 유지 (다시 ▶ 누를 때 녹화 허용 안 물어봄) */
    fun pause(ctx: Context) {
        val wasRunning = Prefs(ctx).running
        Prefs(ctx).running = false
        if (wasRunning) {
            ALog.init(ctx); ALog.i("■ 일시정지")
            Thread { ExpTracker.stop(ctx.applicationContext) }.start()
        }
        TapService.instance?.stopAuto()
        TapService.instance?.stopEvents()
        TapService.instance?.refreshOverlay()
        if (wasRunning) TapService.instance?.onRunStateChanged(false)
    }

    /** 완전 종료: 캡처 끄고 플로팅 바도 닫기 (⚙ 앱에서 '플로팅 바 표시'로 다시 띄움) */
    fun exit(ctx: Context) {
        pause(ctx)
        ctx.stopService(Intent(ctx, CaptureService::class.java))
        TapService.instance?.hideOverlay()
    }
}
