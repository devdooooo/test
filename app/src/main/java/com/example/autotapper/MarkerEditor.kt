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
 *  A1..  오토클릭 위치 (위치별 간격)
 *  W1..  색 감시 지점 / C1.. 그 감시 지점이 바뀌면 터치할 곳 (W1↔C1 한 쌍)
 *  N1..  알림 키워드 규칙별 터치 위치
 *
 * 모드
 *  👁 VIEW  : 표시만 (터치 통과, 자동 터치 시 반짝)
 *  🎯 EDIT  : 끌어서 이동 · 길게 누르면 삭제 (W는 길게 = ON/OFF) · 패널에서 추가
 *  🗑 DELETE: 탭하면 삭제 (W/C 는 짝 같이 삭제)
 */
class MarkerEditor(private val ctx: Context) {

    /** 마커 색: 오토=초록, 감시(W)=파랑, 감시 터치(C)=하늘색, 알림=빨강 */
    enum class Kind(val prefix: String, val color: Int) {
        AUTO("A", 0x00E676), WATCH("W", 0x2F7BFF), COLOR("C", 0x5CB8FF), NOTI("N", 0xFF4D4D),
        // 6. 텍스트 검색: 캐릭터 중심 S (보라, 주변 타원이 검색 범위), 텔레포트 터치 T (주황)
        SEARCH("S", 0xB36BFF), TELE("T", 0xFF9F1C),
        // 7. 디버프 감지 시 터치할 곳 D1·D2·D3 (분홍)
        DEBUFF("D", 0xFF5FD2),
        // 7. 디버프 검색 영역 모서리: 위쪽 버프 줄 B1·B2, 오른쪽 줄 R1·R2 (연분홍)
        DAREA("", 0xFF9FE3)
    }
    enum class Mode { OFF, VIEW, EDIT, DELETE }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dp = ctx.resources.displayMetrics.density
    private val size = (53 * dp).toInt()   // 창(터치 영역) 크기 — 원 자체는 지름 26.5dp
    private val markers = mutableListOf<View>()
    private val centers = mutableListOf<Triple<MarkerView, Int, Int>>()
    private var panel: View? = null

    var mode = Mode.OFF
        private set
    var viewOn = Prefs(ctx).markersVisible
        private set
    var onChange: () -> Unit = {}

    private fun baseMode() = if (viewOn) Mode.VIEW else Mode.OFF
    private fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    fun toggleEdit() = setMode(if (mode == Mode.EDIT) baseMode() else Mode.EDIT)
    fun toggleDelete() = setMode(if (mode == Mode.DELETE) baseMode() else Mode.DELETE)
    fun toggleView() {
        viewOn = !viewOn
        Prefs(ctx).markersVisible = viewOn
        if (mode == Mode.OFF || mode == Mode.VIEW) setMode(baseMode()) else onChange()
    }
    fun endEditing() { if (mode != Mode.OFF && mode != Mode.VIEW) setMode(baseMode()) }
    fun restoreView() { if (viewOn && mode == Mode.OFF) setMode(Mode.VIEW) }
    fun close() = setMode(Mode.OFF)
    fun refresh() { if (mode != Mode.OFF) rebuild() }

    fun flash(x: Float, y: Float) {
        if (mode != Mode.VIEW) return
        val half = size / 2
        centers.forEach { (v, cx, cy) -> if (abs(cx - x) <= half && abs(cy - y) <= half) v.flash() }
    }

    private fun setMode(m: Mode) {
        clearMarkers()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        mode = m
        when (m) {
            Mode.EDIT -> { Controller.pause(ctx); showPanel(m); toast("끌어서 이동 · 길게 누르면 삭제 (W는 ON/OFF)") }
            Mode.DELETE -> { Controller.pause(ctx); showPanel(m); toast("지울 마커를 탭하세요") }
            else -> {}
        }
        if (m != Mode.OFF) rebuild()
        onChange()
    }

    // ---------- 마커 ----------
    private fun rebuild() {
        clearMarkers()
        Rules.auto(ctx).forEachIndexed { i, t -> addMarker(Kind.AUTO, i, t.x, t.y) }
        Rules.watch(ctx).forEachIndexed { i, r ->
            addMarker(Kind.WATCH, i, r.x, r.y, on = r.on)
            addMarker(Kind.COLOR, i, r.tx, r.ty, on = r.on)
        }
        Rules.noti(ctx).forEachIndexed { i, r -> addMarker(Kind.NOTI, i, r.x, r.y) }
        if (Prefs(ctx).searchEnabled) {
            val c = Search.cfg(ctx)
            addRegion(c)
            addMarker(Kind.SEARCH, 0, c.x1, c.y1)
            addMarker(Kind.TELE, 0, c.tx, c.ty)
        }
        if (Prefs(ctx).debuffEnabled) {
            Debuff.list(ctx).forEachIndexed { i, d -> addMarker(Kind.DEBUFF, i, d.x, d.y, on = d.on) }
            // 검색 영역은 편집 중에만 보여줌 (👁 표시 중에는 화면을 덜 가리게)
            if (mode == Mode.EDIT) Debuff.areas(ctx).forEachIndexed { a, r ->
                addArea(a, r)
                addMarker(Kind.DAREA, a * 2, r[0], r[1])
                addMarker(Kind.DAREA, a * 2 + 1, r[2], r[3])
            }
        }
    }

    // ---------- W 색 정보 칩 (편집 중) ----------
    private data class Chip(val view: ColorChip, val lp: WindowManager.LayoutParams, val index: Int)
    private val chips = mutableListOf<Chip>()
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val chipTick = object : Runnable {
        override fun run() {
            if (chips.isEmpty()) return
            chips.forEach { c -> c.view.set(CaptureService.latest[c.index]) }
            ui.postDelayed(this, 400)
        }
    }

    private fun chipPos(lp: WindowManager.LayoutParams, x: Int, y: Int) {
        lp.x = x + size / 2 - (6 * dp).toInt()
        lp.y = y - (14 * dp).toInt()
    }

    private fun addChip(index: Int, x: Int, y: Int) {
        val v = ColorChip(ctx)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; cutout() }
        chipPos(lp, x, y)
        wm.addView(v, lp)
        chips += Chip(v, lp, index)
        if (chips.size == 1) { ui.removeCallbacks(chipTick); ui.post(chipTick) }
    }

    private fun moveChip(index: Int, x: Int, y: Int) {
        chips.firstOrNull { it.index == index }?.let { chipPos(it.lp, x, y); runCatching { wm.updateViewLayout(it.view, it.lp) } }
    }

    // ---------- 검색 범위 타원 (S 중심, 터치 통과) ----------
    private var region: View? = null
    private var regionLp: WindowManager.LayoutParams? = null

    private fun addRegion(c: SearchCfg) {
        val v = object : View(ctx) {
            val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = 0xCCB36BFF.toInt()
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(10 * dp, 6 * dp), 0f)
            }
            val fill = Paint().apply { color = 0x14B36BFF }
            override fun onDraw(cv: Canvas) {
                cv.drawOval(0f, 0f, width.toFloat(), height.toFloat(), fill)
                cv.drawOval(dp, dp, width - dp, height - dp, pnt)
            }
        }
        val r = Search.rect(ctx, c, Prefs(ctx))
        val lp = WindowManager.LayoutParams(
            r.width().coerceAtLeast(1), r.height().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = r.left; y = r.top; cutout() }
        wm.addView(v, lp)
        region = v; regionLp = lp
    }

    /** S 마커를 끄는 동안 타원도 따라 움직임 */
    private fun moveRegion(@Suppress("UNUSED_PARAMETER") idx: Int, x: Int, y: Int) {
        val v = region ?: return; val lp = regionLp ?: return
        val c = Search.cfg(ctx)
        c.x1 = x; c.y1 = y
        val r = Search.rect(ctx, c, Prefs(ctx))
        lp.x = r.left; lp.y = r.top; lp.width = r.width().coerceAtLeast(1); lp.height = r.height().coerceAtLeast(1)
        runCatching { wm.updateViewLayout(v, lp) }
    }

    // ---------- 디버프 검색 영역 사각형 (편집 중, 터치 통과) ----------
    private val areaViews = HashMap<Int, Pair<View, WindowManager.LayoutParams>>()

    private fun addArea(a: Int, r0: IntArray) {
        val v = object : View(ctx) {
            val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = 0xCCFF5FD2.toInt()
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(8 * dp, 5 * dp), 0f)
            }
            val fill = Paint().apply { color = 0x14FF5FD2 }
            override fun onDraw(cv: Canvas) {
                cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
                cv.drawRect(dp, dp, width - dp, height - dp, pnt)
            }
        }
        val r = Debuff.rectOf(r0)
        val lp = WindowManager.LayoutParams(
            r.width().coerceAtLeast(1), r.height().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = r.left; y = r.top; cutout() }
        wm.addView(v, lp)
        areaViews[a] = v to lp
    }

    /** B·R 모서리 마커를 끄는 동안 사각형도 따라 바뀜 */
    private fun moveArea(idx: Int, x: Int, y: Int) {
        val a = idx / 2
        val (v, lp) = areaViews[a] ?: return
        val r0 = Debuff.areas(ctx)[a].clone()
        if (idx % 2 == 0) { r0[0] = x; r0[1] = y } else { r0[2] = x; r0[3] = y }
        val r = Debuff.rectOf(r0)
        lp.x = r.left; lp.y = r.top; lp.width = r.width().coerceAtLeast(1); lp.height = r.height().coerceAtLeast(1)
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun clearMarkers() {
        areaViews.values.forEach { runCatching { wm.removeView(it.first) } }
        areaViews.clear()
        region?.let { runCatching { wm.removeView(it) } }
        region = null; regionLp = null
        ui.removeCallbacks(chipTick)
        chips.forEach { runCatching { wm.removeView(it.view) } }
        chips.clear()
        markers.forEach { runCatching { wm.removeView(it) } }
        markers.clear(); centers.clear()
    }

    private fun WindowManager.LayoutParams.cutout() {
        if (Build.VERSION.SDK_INT >= 30)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private fun params(cx: Int, cy: Int) = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (mode == Mode.VIEW) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = cx - size / 2; y = cy - size / 2
        cutout()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addMarker(kind: Kind, index: Int, rawX: Int, rawY: Int, on: Boolean = true) {
        // 화면 밖 좌표(예: 세로 화면에서 정한 위치가 가로 화면에서는 밖)는 화면 가장자리에 붙여서 보여줌
        val scr = Util.screenSize(ctx)
        val m = size / 2
        val out = rawX !in 0 until scr.x || rawY !in 0 until scr.y
        val x = rawX.coerceIn(m, scr.x - m)
        val y = rawY.coerceIn(m, scr.y - m)
        val label = buildString {
            if (kind == Kind.DAREA) append(if (index < 2) "B" else "R").append(index % 2 + 1)
            else {
                append(kind.prefix)
                if (kind != Kind.SEARCH && kind != Kind.TELE) append(index + 1)
            }
            if (out) append(" 밖!")
            else if (!on && (kind == Kind.WATCH || kind == Kind.COLOR || kind == Kind.DEBUFF)) append(" OFF")
        }
        val v = MarkerView(ctx, label, deleting = mode == Mode.DELETE, dim = !on || out, base = kind.color)
        val lp = params(x, y)
        centers += Triple(v, x, y)

        when (mode) {
            Mode.VIEW -> {}
            Mode.DELETE -> v.setOnClickListener { delete(kind, index) }
            else -> {   // EDIT: 끌기 / 길게 누르기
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
                            if (kind == Kind.WATCH) moveChip(index, lp.x + size / 2, lp.y + size / 2)
                            if (kind == Kind.SEARCH) moveRegion(index, lp.x + size / 2, lp.y + size / 2)
                            if (kind == Kind.DAREA) moveArea(index, lp.x + size / 2, lp.y + size / 2)
                        }
                        MotionEvent.ACTION_UP -> {
                            val moved = abs(e.rawX - downX) + abs(e.rawY - downY)
                            val held = SystemClock.uptimeMillis() - downT
                            when {
                                moved < 15 * dp && held > 700 && kind == Kind.WATCH -> toggleWatch(index)
                                moved < 15 * dp && held > 700 -> delete(kind, index)
                                else -> save(kind, index, lp.x + size / 2, lp.y + size / 2)
                            }
                        }
                    }
                    true
                }
            }
        }
        wm.addView(v, lp)
        markers += v
        if (kind == Kind.WATCH && mode == Mode.EDIT) addChip(index, x, y)
    }

    // ---------- 저장 / 추가 / 삭제 ----------
    private fun save(kind: Kind, i: Int, x: Int, y: Int) {
        when (kind) {
            Kind.AUTO -> Rules.auto(ctx).also { if (i < it.size) { it[i].x = x; it[i].y = y; Rules.saveAuto(ctx, it) } }
            Kind.WATCH -> Rules.watch(ctx).also { if (i < it.size) { it[i].x = x; it[i].y = y; Rules.saveWatch(ctx, it) } }
            Kind.COLOR -> Rules.watch(ctx).also { if (i < it.size) { it[i].tx = x; it[i].ty = y; Rules.saveWatch(ctx, it) } }
            Kind.NOTI -> Rules.noti(ctx).also { if (i < it.size) { it[i].x = x; it[i].y = y; Rules.saveNoti(ctx, it) } }
            Kind.SEARCH -> Search.cfg(ctx).also { it.x1 = x; it.y1 = y; Search.save(ctx, it) }
            Kind.TELE -> Search.cfg(ctx).also { it.tx = x; it.ty = y; Search.save(ctx, it) }
            Kind.DEBUFF -> Debuff.list(ctx).also { if (i < it.size) { it[i].x = x; it[i].y = y; Debuff.save(ctx, it) } }
            Kind.DAREA -> Debuff.areas(ctx).also { l ->
                val r = l[i / 2]; if (i % 2 == 0) { r[0] = x; r[1] = y } else { r[2] = x; r[3] = y }; Debuff.saveAreas(ctx, l)
            }
        }
    }

    private fun delete(kind: Kind, i: Int) {
        when (kind) {
            Kind.AUTO -> Rules.auto(ctx).also { if (i < it.size) { it.removeAt(i); Rules.saveAuto(ctx, it) } }
            Kind.WATCH, Kind.COLOR -> Rules.watch(ctx).also {
                if (i < it.size) { it.removeAt(i); Rules.saveWatch(ctx, it); toast("W${i + 1}·C${i + 1} 한 쌍 삭제") }
            }
            Kind.NOTI -> Rules.noti(ctx).also { if (i < it.size) { it.removeAt(i); Rules.saveNoti(ctx, it) } }
            Kind.SEARCH, Kind.TELE -> { toast("S·T는 지울 수 없어요 — 6번 텍스트 검색을 끄면 숨겨져요"); return }
            Kind.DEBUFF -> { toast("D는 지울 수 없어요 — 7번 디버프 감지에서 끄세요"); return }
            Kind.DAREA -> { toast("검색 영역은 지울 수 없어요 — 모서리를 끌어서 조절하세요"); return }
        }
        rebuild()
    }

    private fun toggleWatch(i: Int) {
        val list = Rules.watch(ctx)
        if (i >= list.size) return
        list[i].on = !list[i].on
        Rules.saveWatch(ctx, list)
        toast("W${i + 1} 감시 ${if (list[i].on) "ON" else "OFF"}")
        rebuild()
    }

    private fun center(n: Int): Pair<Int, Int> {
        val s = Util.screenSize(ctx)
        val off = ((n % 6) * 36 * dp).toInt()
        return (s.x / 2 + off) to (s.y / 2 + off)
    }

    private fun add(kind: Kind) {
        when (kind) {
            Kind.AUTO -> Rules.auto(ctx).also {
                val (x, y) = center(it.size); it += AutoT(x, y, Prefs(ctx).autoInterval); Rules.saveAuto(ctx, it)
            }
            Kind.WATCH, Kind.COLOR -> Rules.watch(ctx).also {
                val (x, y) = center(it.size); it += WatchR(x, y, x + (60 * dp).toInt(), y); Rules.saveWatch(ctx, it)
            }
            Kind.NOTI -> Rules.noti(ctx).also {
                val (x, y) = center(it.size); it += NotiR(if (it.isEmpty()) "캐릭터가 공격받고 있습니다" else "", x, y); Rules.saveNoti(ctx, it)
                if (it.size > 1) toast("N${it.size} 추가 — 키워드는 설정 화면 2번에서 입력")
            }
            Kind.SEARCH, Kind.TELE, Kind.DEBUFF, Kind.DAREA -> {}
        }
        rebuild()
    }

    /** 화면 밖에 있는 위치를 모두 지금 화면 안(가장자리)으로 옮겨 저장 */
    private fun gather() {
        val scr = Util.screenSize(ctx)
        val m = size / 2
        fun cx(v: Int) = v.coerceIn(m, scr.x - m)
        fun cy(v: Int) = v.coerceIn(m, scr.y - m)
        var moved = 0
        Rules.auto(ctx).also { l -> l.forEach { if (it.x != cx(it.x) || it.y != cy(it.y)) { it.x = cx(it.x); it.y = cy(it.y); moved++ } }; Rules.saveAuto(ctx, l) }
        Rules.watch(ctx).also { l -> l.forEach {
            if (it.x != cx(it.x) || it.y != cy(it.y)) { it.x = cx(it.x); it.y = cy(it.y); moved++ }
            if (it.tx != cx(it.tx) || it.ty != cy(it.ty)) { it.tx = cx(it.tx); it.ty = cy(it.ty); moved++ }
        }; Rules.saveWatch(ctx, l) }
        Rules.noti(ctx).also { l -> l.forEach { if (it.x != cx(it.x) || it.y != cy(it.y)) { it.x = cx(it.x); it.y = cy(it.y); moved++ } }; Rules.saveNoti(ctx, l) }
        Debuff.list(ctx).also { l -> l.forEach { if (it.x != cx(it.x) || it.y != cy(it.y)) { it.x = cx(it.x); it.y = cy(it.y); moved++ } }; Debuff.save(ctx, l) }
        Search.cfg(ctx).also { c ->
            val b = listOf(c.x1, c.y1, c.x2, c.y2, c.tx, c.ty)
            c.x1 = cx(c.x1); c.y1 = cy(c.y1); c.tx = cx(c.tx); c.ty = cy(c.ty)
            if (b != listOf(c.x1, c.y1, c.x2, c.y2, c.tx, c.ty)) { moved++; Search.save(ctx, c) }
        }
        toast(if (moved == 0) "화면 밖 위치가 없어요" else "화면 밖 위치 ${moved}개를 안으로 옮겼어요 — 끌어서 맞춰 주세요")
        rebuild()
    }

    private var clearArmedAt = 0L
    private fun clearAll() {
        val now = SystemClock.uptimeMillis()
        if (now - clearArmedAt > 2500) { clearArmedAt = now; toast("한 번 더 누르면 모든 위치가 삭제됩니다"); return }
        clearArmedAt = 0
        Rules.saveAuto(ctx, emptyList()); Rules.saveWatch(ctx, emptyList()); Rules.saveNoti(ctx, emptyList())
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
        fun btn(label: String, color: Int = Color.WHITE, onClick: () -> Unit) = TextView(ctx).apply {
            text = label; textSize = 13.5f; setTextColor(color); gravity = Gravity.CENTER
            setPadding((9 * dp).toInt(), (8 * dp).toInt(), (9 * dp).toInt(), (8 * dp).toInt())
            setOnClickListener { onClick() }
        }.also { bar.addView(it) }
        val G = 0xFF5BE38C.toInt()

        when (m) {
            Mode.EDIT -> {
                btn("+오토", G) { add(Kind.AUTO) }
                btn("+감시", G) { add(Kind.WATCH) }
                btn("+알림", G) { add(Kind.NOTI) }
                btn("모으기", 0xFFFFD43B.toInt()) { gather() }
            }
            Mode.DELETE -> {
                btn("🗑 탭해서 삭제", 0xFFFF8A8A.toInt()) {}
                btn("전체삭제", 0xFFFF5C5C.toInt()) { clearAll() }
            }
            else -> {}
        }
        btn("완료") { setMode(baseMode()) }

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
    private val dim: Boolean = false,     // 꺼진 감시 지점: 회색으로 흐리게
    base: Int = 0x00E676                  // 종류별 색 (0xRRGGBB)
) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private val green = if (dim) 0x9E9E9E else base
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = 0xAA000000.toInt() or green }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3D000000 or green }
    private val cross = Paint().apply { strokeWidth = 1f * dp; color = 0xCC000000.toInt() or green }
    // 하이라이트용
    private val flashFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() or green }
    private val flashRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp; color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 10.6f * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true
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
        // 원은 지름 26.5dp, 이름표는 원 위쪽
        val cx = width / 2f; val cy = height / 2f; val r = 13.25f * dp   // 원 중심 = 실제 좌표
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

/** W 옆에 붙는 작은 색 정보: [■ 115,30,10]  빨강 ✓ */
class ColorChip(ctx: Context) : LinearLayout(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private val sw = View(ctx).apply {
        layoutParams = LayoutParams((9 * dp).toInt(), (9 * dp).toInt()).apply { rightMargin = (4 * dp).toInt() }
    }
    private val tx = TextView(ctx).apply { textSize = 8.5f; setTextColor(Color.WHITE) }

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(0xDD111111.toInt()); cornerRadius = 6 * dp }
        setPadding((5 * dp).toInt(), (3 * dp).toInt(), (6 * dp).toInt(), (3 * dp).toInt())
        addView(sw); addView(tx)
        set(null)
    }

    /** now: 지금 감지된 색 (0xRRGGBB) */
    fun set(now: Int?) {
        sw.background = GradientDrawable().apply {
            setColor(if (now == null) 0x00000000 else (0xFF000000.toInt() or now))
            setStroke((1 * dp).toInt(), Color.WHITE)
        }
        if (now == null) { tx.text = "화면 녹화 꺼짐"; return }
        val r = (now shr 16) and 0xff; val g = (now shr 8) and 0xff; val b = now and 0xff
        val red = r >= 70 && r - maxOf(g, b) >= 50
        tx.text = "$r,$g,$b  ${if (red) "빨강 ✓" else "빨강 아님"}"
    }
}
