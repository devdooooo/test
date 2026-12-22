package com.devdooooo.elfats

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
    /** 이미지 등록 모드: 마커를 탭하면 그 자리 화면을 잘라 찾기용 이미지로 저장 */
    private var capture = false
    private var capBtn: TextView? = null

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
        panel = null; info = null; tabs.clear(); capBtn = null; capture = false
        TapService.instance?.refreshPlay()
    }

    fun refresh() { if (isOpen) { if (Util.isLandscape(ctx)) showMarkers() else close() } }

    private fun color(g: Group) = when (g) {
        Group.ENTER -> 0xFF2EE66B.toInt()
        Group.TOWN -> 0xFF5BC0FF.toInt()
        Group.INN -> 0xFFFFA94D.toInt()
        Group.SENSE -> 0xFFFF7EDB.toInt()
        Group.SHOP -> 0xFFFFD43B.toInt()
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
            // 퍼플 버튼 키를 쓰는 행동은 이미지로 찾으므로 마커 없음 (키 = '위치 마커'일 때만)
            if (s.isAction && p.key(s) != Key.POS) continue
            val label = s.short + if (s.tpl != null && Vision.hasUser(ctx, s.tpl)) " ★" else ""
            val mv = MarkerView(ctx, label, color(group))
            mv.on = p.isOn(s)
            mv.unset = s.isAction && !p.isSet(s)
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
                    } else if (capture && s.tpl != null) {
                        grabImage(s)
                    } else if (s.optional) {
                        val on = !p.isOn(s)
                        p.setOn(s, on)
                        mv.on = on; mv.invalidate()
                        Toast.makeText(ctx, "${s.label} ${if (on) "켜짐" else "꺼짐"}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(ctx, s.label + if (s.tpl != null) " — 화면에서 이미지로 찾고, 못 찾으면 이 위치" else "", Toast.LENGTH_SHORT).show()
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
        capBtn = btn("📷 이미지 등록: 끔", 0xFFFFD43B.toInt()) {
            capture = !capture
            if (capture && !CaptureService.active) {
                CaptureService.startAfterReady = false
                ctx.startActivity(android.content.Intent(ctx, ProjectionActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            capBtn?.text = "📷 이미지 등록: " + if (capture) "켬" else "끔"
            updateInfo()
        }
        btn("이 묶음 기본값", 0xFFBDBDBD.toInt()) {
            val p = Prefs(ctx)
            Spot.values().filter { it.group == group }.forEach { s ->
                p.resetPos(s)
                s.tpl?.let { Vision.clearUser(ctx, it) }
            }
            showMarkers(); updateInfo()
            Toast.makeText(ctx, "위치·등록 이미지를 기본값으로 되돌렸어요", Toast.LENGTH_SHORT).show()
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

    /** 마커·패널을 잠깐 숨기고 (화면 녹화에 찍히지 않게) 그 자리 화면을 잘라 저장 */
    private fun grabImage(s: Spot) {
        if (!CaptureService.active) { Toast.makeText(ctx, "화면 녹화를 먼저 허용해 주세요", Toast.LENGTH_SHORT).show(); return }
        markers.forEach { it.visibility = View.INVISIBLE }
        panel?.visibility = View.INVISIBLE
        h.postDelayed({
            Thread {
                val ok = runCatching { Vision.saveUser(ctx, s) }.getOrDefault(false)
                h.post {
                    markers.forEach { it.visibility = View.VISIBLE }
                    panel?.visibility = View.VISIBLE
                    Toast.makeText(ctx, if (ok) "${s.label} 이미지 등록 ★" else "이미지 등록 실패", Toast.LENGTH_SHORT).show()
                    showMarkers()
                }
            }.start()
        }, 700)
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
        val lines = mutableListOf(if (capture) "📷 켬: 대상이 화면에 보일 때 마커를 그 위에 두고 탭 → 그 자리 이미지 저장(★)" else "끌기 = 옮기기")
        if (Spot.values().any { it.group == group && it.optional }) lines += "탭 = 켜기/끄기 (흐린 것 = 꺼짐)"
        lines += "글자·NPC는 이미지로 자동으로 찾아 누르고, 마커는 못 찾았을 때만 씀. 퍼플 버튼은 설정에서 키(F1~F12 등)를 고르면 자동"
        when (group) {
            Group.ENTER -> lines += "기억 목록 이름이 ##버땅12시와 다르면: 축순으로 목록을 열고 📷 켜고 기억목록 마커를 그 줄에 두고 탭"
            Group.TOWN -> lines += "여기 마커는 설정에서 키를 '위치 마커'로 고른 것만 보여요"
            Group.INN -> lines += "추가 1~3: 방을 대여할 때 확인 창 등이 더 뜨면 누를 곳 (탭해서 켜기)"
            Group.SHOP -> lines += "마을 정리(판매·구매): 상점 NPC → 판매/구매 탭 → 물건 줄 → 확인 순서로 눌러요. 물건 줄은 탭해서 켜기 (켠 것만 사고 팔아요)"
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
