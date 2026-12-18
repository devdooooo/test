package com.example.autotapper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * 터치 위치(target) 마커 관리
 * - 👁 VIEW  : 마커만 표시 (터치는 통과 → 매크로 실행 중에도 표시 가능)
 * - 🎯 EDIT  : 끌어서 이동, 길게 누르면 삭제, 패널에서 추가
 * - 🗑 DELETE: 마커를 탭하면 삭제
 * 편집/삭제 중에는 매크로 자동 일시정지
 */
class MarkerEditor(private val ctx: Context) {

    enum class Kind(val prefix: String, val color: Int) {
        AUTO("A", 0xFF2EE66B.toInt()),      // 오토클릭 위치 (초록)
        WATCH("감시", 0xFFFFD43B.toInt()),   // 색 감시 지점 (노랑)
        COLOR("C", 0xFFFF5C5C.toInt()),     // 색 변화 시 터치 (빨강)
        NOTI("N", 0xFF4DA3FF.toInt())       // 알림 감지 시 터치 (파랑)
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dp = ctx.resources.displayMetrics.density
    private val size = (40 * dp).toInt()   // 창(터치 영역) 크기 — 원 자체는 지름 20dp
    private val markers = mutableListOf<View>()
    /** 표시 중인 마커와 그 중심 좌표 (자동 터치 하이라이트용) */
    private val centers = mutableListOf<Triple<MarkerView, Int, Int>>()
    private var panel: View? = null
    enum class Mode { OFF, VIEW, EDIT, DELETE }

    var mode = Mode.OFF
        private set
    /** 👁 표시 켜짐 여부 (편집/삭제 끝나면 이 상태로 돌아감) */
    var viewOn = Prefs(ctx).markersVisible
        private set
    /** 모드가 바뀔 때 플로팅 바 버튼 색 갱신용 */
    var onChange: () -> Unit = {}

    private fun baseMode() = if (viewOn) Mode.VIEW else Mode.OFF

    fun toggleEdit() = setMode(if (mode == Mode.EDIT) baseMode() else Mode.EDIT)
    fun toggleDelete() = setMode(if (mode == Mode.DELETE) baseMode() else Mode.DELETE)
    fun toggleView() {
        viewOn = !viewOn
        Prefs(ctx).markersVisible = viewOn
        if (mode == Mode.OFF || mode == Mode.VIEW) setMode(baseMode()) else onChange()
    }
    /** 편집/삭제 모드만 끝내기 (▶ 누를 때) */
    fun endEditing() { if (mode == Mode.EDIT || mode == Mode.DELETE) setMode(baseMode()) }
    /** 자동 터치가 일어난 위치의 마커를 잠깐 반짝이게 (👁 표시 중일 때만) */
    fun flash(x: Float, y: Float) {
        if (mode != Mode.VIEW) return
        val half = size / 2
        centers.forEach { (v, cx, cy) ->
            if (abs(cx - x) <= half && abs(cy - y) <= half) v.flash()
        }
    }

    /** 플로팅 바를 다시 띄울 때 👁 상태 복원 */
    fun restoreView() { if (viewOn && mode == Mode.OFF) setMode(Mode.VIEW) }
    /** 완전히 닫기 (✕ 종료) */
    fun close() = setMode(Mode.OFF)
    /** 표시 중이면 다시 그리기 (설정 화면에서 좌표를 바꿨을 때 등) */
    fun refresh() { if (mode != Mode.OFF) rebuild() }

    private fun setMode(m: Mode) {
        clearMarkers()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        watchBtn = null
        mode = m
        if (m == Mode.EDIT || m == Mode.DELETE) {
            Controller.pause(ctx)   // 편집 중에는 터치 실행 안 함
            showPanel(m)
            Toast.makeText(ctx,
                if (m == Mode.EDIT) "끌어서 이동 · 길게 누르면 삭제" else "지울 마커를 탭하세요",
                Toast.LENGTH_SHORT).show()
        }
        if (m != Mode.OFF) rebuild()
        onChange()
    }

    // ---------- 마커 ----------
    private fun rebuild() {
        clearMarkers()
        val p = Prefs(ctx)
        Util.parseTaps(p.autoTaps).forEachIndexed { i, pt -> addMarker(Kind.AUTO, i, pt) }
        Util.parsePoint(p.colorPoint)?.let { addMarker(Kind.WATCH, 0, it.x.toFloat() to it.y.toFloat()) }
        Util.parseTaps(p.colorTaps).forEachIndexed { i, pt -> addMarker(Kind.COLOR, i, pt) }
        Util.parseTaps(p.notiTaps).forEachIndexed { i, pt -> addMarker(Kind.NOTI, i, pt) }
    }

    private fun clearMarkers() {
        markers.forEach { runCatching { wm.removeView(it) } }
        markers.clear()
        centers.clear()
    }

    private fun params(cx: Int, cy: Int) = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            // 표시 전용일 때는 터치가 마커를 통과해서 게임/매크로 터치를 막지 않음
            (if (mode == Mode.VIEW) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = cx - size / 2; y = cy - size / 2
        cutout()
    }

    private fun WindowManager.LayoutParams.cutout() {
        if (Build.VERSION.SDK_INT >= 30)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addMarker(kind: Kind, index: Int, pt: Pair<Float, Float>) {
        val watchOn = Prefs(ctx).colorEnabled
        val label = when {
            kind != Kind.WATCH -> "${kind.prefix}${index + 1}"
            watchOn -> "감시ON"
            else -> "감시OFF"
        }
        val v = MarkerView(ctx, label,
            deleting = mode == Mode.DELETE && kind != Kind.WATCH,
            dim = kind == Kind.WATCH && !watchOn)
        val lp = params(pt.first.toInt(), pt.second.toInt())
        centers += Triple(v, pt.first.toInt(), pt.second.toInt())

        if (mode == Mode.VIEW) { wm.addView(v, lp); markers += v; return }
        if (mode == Mode.DELETE) {
            v.setOnClickListener {
                if (kind == Kind.WATCH) toggleWatch() else delete(kind, index)
            }
            wm.addView(v, lp); markers += v; return
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var downT = 0L
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    downT = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - downX).toInt()
                    lp.y = startY + (e.rawY - downY).toInt()
                    wm.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(e.rawX - downX) + abs(e.rawY - downY)
                    val held = SystemClock.uptimeMillis() - downT
                    if (moved < 15 * dp && held > 700 && kind != Kind.WATCH) {
                        delete(kind, index)
                    } else if (moved < 15 * dp && held > 700 && kind == Kind.WATCH) {
                        toggleWatch()   // 감시 지점은 길게 누르면 ON/OFF
                    } else {
                        save(kind, index, lp.x + size / 2, lp.y + size / 2)
                    }
                }
            }
            true
        }
        wm.addView(v, lp)
        markers += v
    }

    // ---------- 저장 / 추가 / 삭제 ----------
    private fun current(kind: Kind) = Prefs(ctx).run {
        when (kind) { Kind.AUTO -> autoTaps; Kind.COLOR -> colorTaps; Kind.NOTI -> notiTaps; Kind.WATCH -> colorPoint }
    }

    private fun write(kind: Kind, pts: List<Pair<Float, Float>>) {
        val s = pts.joinToString(";") { "${it.first.toInt()},${it.second.toInt()}" }
        Prefs(ctx).apply {
            when (kind) { Kind.AUTO -> autoTaps = s; Kind.COLOR -> colorTaps = s; Kind.NOTI -> notiTaps = s; Kind.WATCH -> colorPoint = s }
        }
    }

    private fun save(kind: Kind, index: Int, x: Int, y: Int) {
        val pts = Util.parseTaps(current(kind)).toMutableList()
        if (index < pts.size) pts[index] = x.toFloat() to y.toFloat() else pts += x.toFloat() to y.toFloat()
        write(kind, pts)
    }

    private fun delete(kind: Kind, index: Int) {
        val pts = Util.parseTaps(current(kind)).toMutableList()
        if (index < pts.size) pts.removeAt(index)
        write(kind, pts)
        rebuild()
    }

    /** 색 감시 ON/OFF (2번 기능 사용 여부) */
    private var watchBtn: TextView? = null
    private fun toggleWatch() {
        val p = Prefs(ctx)
        p.colorEnabled = !p.colorEnabled
        Toast.makeText(ctx,
            if (p.colorEnabled) "색 감시 ON — ▶ 실행 시 화면 녹화 허용이 필요할 수 있어요" else "색 감시 OFF",
            Toast.LENGTH_SHORT).show()
        watchBtn?.text = watchLabel()
        rebuild()
    }
    private fun watchLabel() = if (Prefs(ctx).colorEnabled) "감시 ON" else "감시 OFF"

    /** 감시 지점을 뺀 모든 터치 위치 삭제 — 실수 방지로 2번 눌러야 실행 */
    private var clearArmedAt = 0L
    private fun clearAll() {
        val now = SystemClock.uptimeMillis()
        if (now - clearArmedAt > 2500) {
            clearArmedAt = now
            Toast.makeText(ctx, "한 번 더 누르면 모든 터치 위치가 삭제됩니다", Toast.LENGTH_SHORT).show()
            return
        }
        clearArmedAt = 0
        listOf(Kind.AUTO, Kind.COLOR, Kind.NOTI).forEach { write(it, emptyList()) }
        rebuild()
    }

    private fun add(kind: Kind) {
        val s = Util.screenSize(ctx)
        val pts = Util.parseTaps(current(kind)).toMutableList()
        // 화면 가운데 근처에 새 마커 (겹치지 않게 조금씩 비켜서)
        val off = (pts.size * 40 * dp)
        pts += (s.x / 2f + off) to (s.y / 2f + off)
        write(kind, pts)
        rebuild()
    }

    // ---------- 상단 패널 ----------
    private fun showPanel(m: Mode) {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xEE1E1E1E.toInt()); cornerRadius = 22 * dp }
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
        }
        fun btn(label: String, color: Int, onClick: () -> Unit) = TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(color); gravity = Gravity.CENTER
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            setOnClickListener { onClick() }
        }.also { bar.addView(it) }

        if (m == Mode.EDIT) {
            btn("+오토", Kind.AUTO.color) { add(Kind.AUTO) }
            btn("+색터치", Kind.COLOR.color) { add(Kind.COLOR) }
            btn("+알림터치", Kind.NOTI.color) { add(Kind.NOTI) }
        } else {
            btn("🗑 탭해서 삭제", 0xFFFF8A8A.toInt()) {}
            btn("전체삭제", 0xFFFF5C5C.toInt()) { clearAll() }
        }
        watchBtn = btn(watchLabel(), Kind.WATCH.color) { toggleWatch() }
        btn("완료", Color.WHITE) { setMode(baseMode()) }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (58 * dp).toInt()
            cutout()
        }
        wm.addView(bar, lp)
        panel = bar
    }
}

/** 마커 모양: 투명한 초록 원 + 가운데 십자선 (가운데 점이 실제 터치/감시 위치) + 이름표
 *  자동 터치되면 0.3초 동안 밝게 반짝임 */
class MarkerView(
    ctx: Context, private val label: String,
    private val deleting: Boolean = false,
    private val dim: Boolean = false      // 꺼진 감시 지점: 회색 점선 느낌으로 흐리게
) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private val green = if (dim) 0x9E9E9E else 0x00E676
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = 0xAA000000.toInt() or green }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3D000000 or green }
    private val cross = Paint().apply { strokeWidth = 1f * dp; color = 0xCC000000.toInt() or green }
    // 하이라이트용
    private val flashFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() or green }
    private val flashRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp; color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 8 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
    }
    private var lit = false

    fun flash() {
        lit = true; invalidate()
        removeCallbacks(unlight)
        postDelayed(unlight, 300)
    }
    private val unlight = Runnable { lit = false; invalidate() }

    override fun onDraw(c: Canvas) {
        // 원은 지름 20dp (예전 64dp의 약 30%), 이름표는 원 위쪽
        val cx = width / 2f; val cy = height / 2f; val r = 10 * dp   // 원 중심 = 실제 좌표
        c.drawCircle(cx, cy, r, if (lit) flashFill else fill)
        c.drawCircle(cx, cy, r, if (lit) flashRing else ring)
        val gap = 2.5f * dp   // 가운데는 비워서 실제 픽셀이 보이게
        c.drawLine(cx - r, cy, cx - gap, cy, cross); c.drawLine(cx + gap, cy, cx + r, cy, cross)
        c.drawLine(cx, cy - r, cx, cy - gap, cross); c.drawLine(cx, cy + gap, cx, cy + r, cross)
        c.drawText(label, cx, cy - r - 2 * dp, text)
        if (deleting) {   // 삭제 모드: 빨간 X
            val x = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF3B3B.toInt(); strokeWidth = 2.5f * dp }
            val d = r * 0.6f
            c.drawLine(cx - d, cy - d, cx + d, cy + d, x); c.drawLine(cx + d, cy - d, cx - d, cy + d, x)
        }
    }
}
