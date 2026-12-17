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
 * 🎯 위치 편집 모드
 * - 모든 터치 위치를 화면에 동그란 표시(마커)로 보여줌
 * - 마커를 끌어서 옮기면 바로 저장
 * - 마커를 길게(0.7초) 누르면 삭제 (감시 지점 제외)
 * - 상단 패널에서 터치 위치 추가 / 완료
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
    private val size = (64 * dp).toInt()
    private val markers = mutableListOf<View>()
    private var panel: View? = null
    var active = false
        private set

    fun toggle() = if (active) close() else open()

    fun open() {
        if (active) return
        active = true
        Controller.pause(ctx)   // 편집 중에는 터치 실행 안 함
        showPanel()
        rebuild()
        Toast.makeText(ctx, "끌어서 이동 · 길게 누르면 삭제", Toast.LENGTH_SHORT).show()
    }

    fun close() {
        if (!active) return
        active = false
        clearMarkers()
        panel?.let { wm.removeView(it) }
        panel = null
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
    }

    private fun params(cx: Int, cy: Int) = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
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
        val label = if (kind == Kind.WATCH) kind.prefix else "${kind.prefix}${index + 1}"
        val v = MarkerView(ctx, label, kind.color)
        val lp = params(pt.first.toInt(), pt.second.toInt())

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
    private fun showPanel() {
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

        btn("+오토", Kind.AUTO.color) { add(Kind.AUTO) }
        btn("+색터치", Kind.COLOR.color) { add(Kind.COLOR) }
        btn("+알림터치", Kind.NOTI.color) { add(Kind.NOTI) }
        btn("완료", Color.WHITE) { close() }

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

/** 마커 모양: 테두리 원 + 가운데 십자선 (가운데 점이 실제 터치/감시 위치) + 이름표 */
class MarkerView(ctx: Context, private val label: String, private val color: Int) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp; this.color = color }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = (color and 0x00FFFFFF) or 0x33000000 }
    private val cross = Paint().apply { strokeWidth = 1.5f * dp; this.color = color }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE; textSize = 11 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = width / 2f - 3 * dp
        c.drawCircle(cx, cy, r, fill)
        c.drawCircle(cx, cy, r, ring)
        val gap = 4 * dp   // 가운데는 비워서 실제 픽셀이 보이게
        c.drawLine(cx - r, cy, cx - gap, cy, cross); c.drawLine(cx + gap, cy, cx + r, cy, cross)
        c.drawLine(cx, cy - r, cx, cy - gap, cross); c.drawLine(cx, cy + gap, cx, cy + r, cross)
        c.drawText(label, cx, cy - r * 0.45f, text)
    }
}
