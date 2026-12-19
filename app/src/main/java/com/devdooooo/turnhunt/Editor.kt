package com.devdooooo.turnhunt

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * 위치 편집: 묶음(입장·여관·구매·감지)별로 마커를 화면에 띄우고 끌어서 옮김.
 *  - 끌기 = 위치 이동 (저장)
 *  - 짧게 탭 = 켜기/끄기 (선택 단계만: 마나세트·인트세트·버프·구매)
 *  - 왼쪽 패널: 묶음 바꾸기, 기본값, 닫기 + 감지 묶음에서는 지금 판독값
 */
class Editor(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dp = ctx.resources.displayMetrics.density
    private val h = Handler(Looper.getMainLooper())

    private var group = Group.ENTER
    private val markers = mutableListOf<View>()
    private var panel: LinearLayout? = null
    private var info: TextView? = null
    private val tabs = HashMap<Group, TextView>()

    val isOpen get() = panel != null

    fun toggle() { if (isOpen) close() else open() }

    fun open() {
        if (!Util.isLandscape(ctx)) { Toast.makeText(ctx, "가로 화면(게임)에서 편집하세요", Toast.LENGTH_SHORT).show(); return }
        if (isOpen) return
        showPanel()
        showMarkers()
        h.post(liveTick)
    }

    fun close() {
        h.removeCallbacks(liveTick)
        clearMarkers()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null; info = null; tabs.clear()
        TapService.instance?.refreshPlay()
    }

    fun refresh() { if (isOpen) { if (Util.isLandscape(ctx)) showMarkers() else close() } }

    private fun color(g: Group) = when (g) {
        Group.ENTER -> 0xFF2EE66B.toInt()
        Group.TOWN -> 0xFF5BC0FF.toInt()
        Group.BUY -> 0xFFFFA94D.toInt()
        Group.SENSE -> 0xFFFF7EDB.toInt()
    }

    private fun params(w: Int, hgt: Int) = WindowManager.LayoutParams(
        w, hgt,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 28)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    // ---------- 마커 ----------
    private fun clearMarkers() {
        markers.forEach { runCatching { wm.removeView(it) } }
        markers.clear()
    }

    private fun showMarkers() {
        clearMarkers()
        val p = Prefs(ctx)
        val scr = Util.screenSize(ctx)
        for (s in Spot.values().filter { it.group == group }) {
            val mv = MarkerView(ctx, s.short, color(group))
            mv.on = p.isOn(s)
            mv.unset = !p.isSet(s)
            val w = mv.w; val hh = mv.h
            val lp = params(w, hh)
            lp.x = (p.px(s, scr.x) - w / 2f).toInt()
            lp.y = (p.py(s, scr.y) - mv.cy).toInt()
            attachDrag(mv, lp, s)
            wm.addView(mv, lp)
            markers += mv
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(mv: MarkerView, lp: WindowManager.LayoutParams, s: Spot) {
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
        mv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - dx) > 6 * dp || abs(e.rawY - dy) > 6 * dp) moved = true
                    if (moved) {
                        lp.x = sx + (e.rawX - dx).toInt(); lp.y = sy + (e.rawY - dy).toInt()
                        runCatching { wm.updateViewLayout(mv, lp) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val p = Prefs(ctx)
                    if (moved) {
                        val scr = Util.screenSize(ctx)
                        p.setPos(s, (lp.x + mv.w / 2f) / scr.x, (lp.y + mv.cy) / scr.y)
                        mv.unset = false; mv.invalidate()
                    } else if (s.optional) {
                        val on = !p.isOn(s)
                        p.setOn(s, on)
                        mv.on = on; mv.invalidate()
                        Toast.makeText(ctx, "${s.label} ${if (on) "켜짐" else "꺼짐"}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(ctx, s.label, Toast.LENGTH_SHORT).show()
                    }
                    updateInfo()
                }
            }
            true
        }
    }

    // ---------- 왼쪽 패널 ----------
    private fun showPanel() {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xEE222222.toInt()); cornerRadius = 12 * dp }
            setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
        }
        fun btn(label: String, c: Int = Color.WHITE, onClick: () -> Unit) = TextView(ctx).apply {
            text = label; textSize = 12f; setTextColor(c); gravity = Gravity.CENTER
            setPadding((6 * dp).toInt(), (7 * dp).toInt(), (6 * dp).toInt(), (7 * dp).toInt())
            setOnClickListener { onClick() }
        }.also { box.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }

        for (g in Group.values()) {
            tabs[g] = btn(g.label, color(g)) { group = g; markTabs(); showMarkers(); updateInfo() }
        }
        btn("이 묶음 기본값", 0xFFBDBDBD.toInt()) {
            val p = Prefs(ctx)
            Spot.values().filter { it.group == group }.forEach { p.resetPos(it) }
            showMarkers(); updateInfo()
        }
        btn("닫기", 0xFFFF6B6B.toInt()) { close() }
        info = TextView(ctx).apply {
            textSize = 10f; setTextColor(0xFFE0E0E0.toInt())
            setPadding((4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), 0)
        }
        box.addView(info, LinearLayout.LayoutParams((150 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))

        val lp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        lp.x = (4 * dp).toInt()
        lp.y = (TapService.instance?.barBottom() ?: 0) + (6 * dp).toInt()
        wm.addView(box, lp)
        panel = box
        markTabs(); updateInfo()
    }

    private fun markTabs() {
        tabs.forEach { (g, v) ->
            v.background = if (g == group) GradientDrawable().apply { setColor(0x44FFFFFF); cornerRadius = 8 * dp } else null
        }
    }

    private val liveTick = object : Runnable {
        override fun run() { updateInfo(); h.postDelayed(this, 500) }
    }

    private fun updateInfo() {
        val v = info ?: return
        val p = Prefs(ctx)
        val lines = mutableListOf("끌기 = 옮기기")
        if (Spot.values().any { it.group == group && it.optional }) lines += "탭 = 켜기/끄기 (흐린 것 = 꺼짐)"
        val unset = Spot.values().filter { it.group == group && p.isOn(it) && !p.isSet(it) }
        if (unset.isNotEmpty()) lines += "빨간 테두리 = 아직 안 옮김: " + unset.joinToString(", ") { it.short }
        when (group) {
            Group.ENTER -> lines += "순간이동·ATS는 퍼플 버튼, 북마크는 목록 첫 줄, 대화는 선택지 글자 위에"
            Group.TOWN -> lines += "열쇠·메디·세트·버프는 퍼플 버튼이나 게임 단축창 칸 위에"
            Group.BUY -> lines += "구매 1~5: 말섬 여관 도착 후 누를 곳을 순서대로 (여관 주인 → 선택지 → 수량 → 확인)"
            Group.SENSE -> {
                lines += "MP·HP바 양 끝, 존 글자, ATS 아이콘 위에 맞추기"
                lines += "지금: " + (CaptureService.reading?.text() ?: if (CaptureService.active) "읽는 중…" else "▶ 실행 전엔 화면 녹화가 꺼져 있어요")
            }
        }
        val t = lines.joinToString("\n")
        if (v.text.toString() != t) v.text = t
    }
}

/** 동그라미 + 이름표 마커 */
class MarkerView(ctx: Context, private val label: String, private val base: Int) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    val w = (84 * dp).toInt()
    val h = (44 * dp).toInt()
    val cy = 13 * dp
    var on = true
    var unset = false
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() }

    override fun onDraw(c: Canvas) {
        val cx = w / 2f
        val col = if (on) base else 0xFF8A8A8A.toInt()
        fill.color = (col and 0x00FFFFFF) or 0x55000000
        c.drawCircle(cx, cy, 10 * dp, fill)
        ring.color = if (unset) Color.RED else col
        c.drawCircle(cx, cy, 10 * dp, ring)
        ring.color = Color.WHITE; ring.strokeWidth = 1.2f * dp
        c.drawLine(cx - 5 * dp, cy, cx + 5 * dp, cy, ring); c.drawLine(cx, cy - 5 * dp, cx, cy + 5 * dp, ring)
        ring.strokeWidth = 2.5f * dp
        val tw = txt.measureText(label) + 8 * dp
        c.drawRoundRect(cx - tw / 2, cy + 13 * dp, cx + tw / 2, cy + 28 * dp, 4 * dp, 4 * dp, bg)
        txt.color = if (on) Color.WHITE else 0xFFAAAAAA.toInt()
        c.drawText(label, cx, cy + 24.5f * dp, txt)
    }
}
