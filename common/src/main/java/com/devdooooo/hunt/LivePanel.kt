package com.devdooooo.hunt

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class LivePanel(private val svc: TapService) {
    companion object {
        /** 두 앱의 설정 화면이 실시간 저장을 알아보는 횟수 */
        @Volatile
        var saveCount = 0L
            private set

        private const val LEFT = 450f
        private const val RIGHT = 1165f
        private const val TOP = 112f
        private const val BOTTOM = 690f
        private const val GAP = 50f

        /** 왼쪽, 위, 폭, 높이. 경계 안쪽으로 반올림 */
        fun area(m: Layout.M): IntArray = area(m, emptyList())

        /** 보호할 위치는 기준 화면 좌표 */
        fun area(
            m: Layout.M,
            protectedPoints: List<Pair<Float, Float>>
        ): IntArray {
            var bottom = BOTTOM
            for ((x, y) in protectedPoints) {
                if (!x.isFinite() || !y.isFinite()) continue
                if (x < LEFT - GAP || x > RIGHT + GAP) continue
                if (y < TOP - GAP || y >= BOTTOM) continue
                bottom = minOf(bottom, y - GAP)
            }
            val left = ceil(m.x(LEFT).toDouble()).toInt()
            val top = ceil(m.y(TOP).toDouble()).toInt()
            val right = floor(m.x(RIGHT).toDouble()).toInt()
            val end = floor(m.y(bottom).toDouble()).toInt()
            return intArrayOf(left, top, (right - left).coerceAtLeast(0),
                (end - top).coerceAtLeast(0))
        }
    }

    private val wm get() =
        svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val h get() = svc.h
    private val density get() = svc.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    @Volatile
    var version = 0L
        private set

    private var open = false
    /** 같은 자리에 번갈아 뜨는 실시간 리포트 (ATS 매니저만) */
    val report: ReportPanel? = if (App.liveReport) ReportPanel(svc) { screenArea(Prefs(svc)) } else null
    private var root: LinearLayout? = null
    private var rect = IntArray(4)
    private var items = emptyList<LiveItem>()
    private var draft: LiveDraft? = null
    private var hiddenUntil = 0L
    private var resizing = false
    private var session = 0L
    private var savedUntil = 0L
    private var savedView: TextView? = null
    private var cancelView: TextView? = null
    private var saveView: TextView? = null
    private var scroll: ScrollView? = null
    private var scrollY = 0
    private var expanded: LiveGroup? = LiveGroup.HUNT
    private var alignHeader = true
    private val headings = mutableMapOf<LiveGroup, View>()
    private val sections = mutableMapOf<LiveGroup, () -> Unit>()
    private val redraw = mutableMapOf<Int, () -> Unit>()
    private val conditions = mutableMapOf<Int, () -> Unit>()
    private var repeatTask: Runnable? = null

    private val resumeTask = Runnable { sync() }
    private val savedTask = Runnable { showSaved() }

    private fun main(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else h.post { block() }
    }

    private fun ready(): Boolean =
        ((svc.hunter.huntReady && svc.hunter.huntGuard != null) || svc.hunter.restReady) &&
            (CaptureService.reading?.hp ?: 0) > 3 &&
            !svc.liveHidden

    fun toggle() = main {
        if (open) {
            close()
        } else {
            report?.close()
            svc.reportChanged()
            open = true
            if (!ready()) {
                Notice.show(svc, App.liveWait)
            }
            sync()
        }
    }

    fun toggleReport() = main {
        val r = report ?: return@main
        if (r.open) r.close() else {
            open = false
            hide()
            r.show()
            if (svc.hunter.running && !ready()) Notice.show(svc, "리포트는 사냥 중에 열려요")
            sync()
        }
        svc.reportChanged()
    }

    /** 닫아도 같은 실행 중이면 편집값을 보존. 리포트는 숨기기만 하고 다음 사냥에 다시 보임 */
    fun close() = main {
        open = false
        hide()
        report?.hide()
    }

    private fun hide() {
        stopRepeat()
        root?.let {
            if (it.visibility != View.INVISIBLE) it.visibility = View.INVISIBLE
        }
    }

    fun sync() = main {
        val blocked = resizing || (!open && report?.open != true) || !ready() ||
            SystemClock.uptimeMillis() < hiddenUntil
        if (report?.open == true) {
            report.sync(!resizing && SystemClock.uptimeMillis() >= hiddenUntil && svc.reportAllowed &&
                (!svc.hunter.running || ready()))
        }
        if (!open || blocked) {
            if (root?.visibility == View.VISIBLE) hide()
            return@main
        }
        if (root == null) build()
        root?.let {
            if (it.visibility != View.VISIBLE) it.visibility = View.VISIBLE
        }
    }

    fun covers(x: Float, y: Float): Boolean {
        if (report?.covers(x, y) == true) return true
        if (root?.visibility != View.VISIBLE) return false
        return x >= rect[0] && x < rect[0] + rect[2] &&
            y >= rect[1] && y < rect[1] + rect[3]
    }

    /** 제스처가 창을 누르게 되는 경우에만 지연 */
    fun gesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        send: () -> Unit
    ) = main {
        if (!covers(x1, y1) && !covers(x2, y2)) {
            send()
            return@main
        }
        hide()
        report?.hide()
        hiddenUntil = SystemClock.uptimeMillis() + 900L
        h.removeCallbacks(resumeTask)
        h.postDelayed(resumeTask, 900L)
        val current = session
        h.postDelayed({
            if (current == session) send()
        }, 80L)
    }

    /** 화면 크기가 안정될 때까지 새 창을 만들지 않음 */
    fun beginResize() = main {
        resizing = true
        removeWindow()
        report?.remove()
    }

    fun endResize() = main {
        resizing = false
        sync()
    }

    fun clear() = main {
        session++
        open = false
        resizing = false
        hiddenUntil = 0L
        savedUntil = 0L
        h.removeCallbacks(resumeTask)
        h.removeCallbacks(savedTask)
        removeWindow()
        report?.clear()
        items = emptyList()
        draft = null
        scrollY = 0
        expanded = LiveGroup.HUNT
        alignHeader = true
    }

    private fun removeWindow() {
        stopRepeat()
        scrollY = scroll?.scrollY ?: scrollY
        root?.let { view ->
            view.visibility = View.INVISIBLE
            runCatching { wm.removeViewImmediate(view) }
                .onFailure { DLog.i("실시간 설정 창 지우기 실패: $it") }
        }
        root = null
        scroll = null
        savedView = null
        saveView = null
        cancelView = null
        redraw.clear()
        conditions.clear()
        headings.clear()
        sections.clear()
        rect = IntArray(4)
    }

    @Suppress("DEPRECATION")
    private fun screenArea(p: Prefs): IntArray {
        val size = Point()
        wm.defaultDisplay.getRealSize(size)
        val m = Layout.of(size.x, size.y)
        val points = listOf(
            Spot.HP_L, Spot.HP_R, Spot.MP_L, Spot.MP_R, Spot.ATS_ICON
        ).map { p.fx(it).toFloat() to p.fy(it).toFloat() }
        return area(m, points)
    }

    private fun makeDraft(p: Prefs) {
        items = App.liveItems(p)
        draft = LiveDraft(items.map { it.kind }, items.map { it.get(p) })
    }

    private fun background(color: Int, radius: Int = 7) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun label(value: String, size: Float = 13f) =
        TextView(svc).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL or Gravity.LEFT
            includeFontPadding = false
            setPadding(dp(2), 0, dp(2), 0)
        }

    private fun button(value: String, click: () -> Unit) =
        label(value).apply {
            gravity = Gravity.CENTER
            background = background(0xFF33465B.toInt())
            isFocusable = false
            setOnClickListener { click() }
        }

    private fun row() = LinearLayout(svc).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun fixed(width: Int) =
        LinearLayout.LayoutParams(dp(width), dp(36))

    private fun weighted(height: Int = dp(36)) =
        LinearLayout.LayoutParams(0, height, 1f)

    private fun headButton() =
        LinearLayout.LayoutParams(dp(58), dp(30)).apply { leftMargin = dp(4) }

    private fun alignAfterLayout(view: ScrollView, target: View?, position: Int) {
        val observer = view.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnPreDrawListener(this)
                }
                if (scroll === view && (target == null || headings[expanded] === target)) {
                    view.scrollTo(0, target?.top ?: position)
                }
                return true
            }
        })
        view.invalidate()
    }

    private fun addSection(body: LinearLayout, group: LiveGroup, indexes: List<Int>) {
        val header = row().apply {
            background = background(0xFF223044.toInt())
            setPadding(dp(4), 0, dp(3), 0)
        }
        val number = label("${group.ordinal + 1}", 12f).apply {
            background = background(App.barColor, 4)
            setTextColor(0xFF10222F.toInt())
            gravity = Gravity.CENTER
        }
        header.addView(number, LinearLayout.LayoutParams(dp(21), dp(21)))
        header.addView(label(group.title, 12f).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-2, dp(36)).apply {
            leftMargin = dp(3)
        })
        val summary = label("", 11f).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        header.addView(summary, weighted())
        val arrow = label("", 11f).apply { gravity = Gravity.CENTER }
        header.addView(arrow, fixed(20))
        body.addView(header, LinearLayout.LayoutParams(-1, dp(36)).apply {
            bottomMargin = dp(2)
        })
        headings[group] = header

        val content = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(content, LinearLayout.LayoutParams(-1, -2))
        sections[group] = {
            val active = expanded == group
            content.visibility = if (active) View.VISIBLE else View.GONE
            header.contentDescription = "${group.title}, ${if (active) "펼쳐짐" else "접힘"}"
            arrow.text = if (active) "▲" else "▼"
            draft?.let { d ->
                val value = items.liveSummary(indexes, d)
                if (summary.text != value) summary.text = value
                summary.setTextColor(
                    if (!active && indexes.any { d.changed(it) }) Color.YELLOW
                    else 0xFFB4C1D0.toInt()
                )
            }
            Unit
        }
        header.setOnClickListener {
            stopRepeat()
            expanded = if (expanded == group) null else group
            refreshConditions()
            if (expanded == group) {
                scroll?.let { alignAfterLayout(it, header, 0) }
            }
        }

        var lastTiming = ""
        for (i in indexes) {
            val item = items[i]
            val timing = item.timingLabel
            if (timing.isNotEmpty() && timing != lastTiming) {
                content.addView(label(timing, 11f).apply {
                    setTextColor(0xFFAFBDCC.toInt())
                    minimumHeight = dp(18)
                }, LinearLayout.LayoutParams(-1, -2))
            }
            lastTiming = timing

            val line = itemRow(i)
            content.addView(line, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(1)
            })
            val warning = label("", 11f).apply {
                setPadding(dp(4), 0, dp(2), dp(3))
                visibility = View.GONE
            }
            content.addView(warning, LinearLayout.LayoutParams(-1, -2))

            conditions[i] = {
                val d = draft
                if (d != null) {
                    val show = expanded == group && d.visible(items, i)
                    line.visibility = if (show) View.VISIBLE else View.GONE
                    val note = if (show) item.note(d) else null
                    val message = note ?: if (show) d.hint(items, i) else null
                    if (message != null) {
                        warning.setTextColor(
                            if (note != null) 0xFFAFBDCC.toInt() else 0xFFFF8787.toInt()
                        )
                        if (warning.text != message) warning.text = message
                        warning.visibility = View.VISIBLE
                    } else {
                        warning.visibility = View.GONE
                    }
                }
            }
        }
    }

    private fun build() {
        val p = Prefs(svc)
        val bounds = screenArea(p)
        //  제목·버튼과 편집 한 줄이 들어갈 때만 표시
        if (bounds[2] < dp(150) || bounds[3] < dp(80)) return
        if (draft == null) makeDraft(p)
        if (items.isEmpty()) return

        val panel = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(4))
            background = background(0xF7182230.toInt(), 12).apply {
                setStroke(dp(1).coerceAtLeast(1), App.barColor)
            }
            isClickable = true
            visibility = View.INVISIBLE
        }

        // 폰에서는 창이 낮아서 제목과 버튼을 한 줄에 둠
        val title = row()
        savedView = label("", 14f).also { title.addView(it, weighted(dp(32))) }
        cancelView = button("닫기") {
            draft = null
            items = emptyList()
            savedUntil = 0L
            h.removeCallbacks(savedTask)
            open = false
            removeWindow()
            scrollY = 0
            alignHeader = true
        }.also { title.addView(it, headButton()) }
        saveView = button("저장") { save() }.apply {
            background = background(App.barColor)
            setTextColor(0xFF10222F.toInt())
        }.also { title.addView(it, headButton()) }
        panel.addView(title, LinearLayout.LayoutParams(-1, dp(36)))

        val body = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
        }
        for (group in LiveGroup.values()) {
            val indexes = items.liveIndexes(group)
            if (indexes.isNotEmpty()) addSection(body, group, indexes)
        }

        scroll = ScrollView(svc).apply {
            isFillViewport = true
            addView(body, FrameLayout.LayoutParams(-1, -2))
        }.also { panel.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }

        val lp = WindowManager.LayoutParams(
            bounds[2], bounds[3],
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = bounds[0]
            y = bounds[1]
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        root = panel
        rect = bounds
        refresh()
        showSaved()
        runCatching {
            wm.addView(panel, lp)
            scroll?.let { view ->
                val target = if (alignHeader) expanded?.let { headings[it] } else null
                alignAfterLayout(view, target, scrollY)
                alignHeader = false
            }
        }.onFailure {
            DLog.i("실시간 설정 창 열기 실패: $it")
            removeWindow()
        }
    }

    private fun itemRow(index: Int): View {
        val item = items[index]
        val line: ViewGroup = if (item.kind is LiveKind.Num) WrapRow(svc) else row()
        val name = label(item.displayName, 12f).apply {
            if (item.lead != null) contentDescription = item.name
        }
        line.minimumHeight = dp(36)

        val value: TextView
        when (val kind = item.kind) {
            LiveKind.Toggle -> {
                line.addView(name, weighted(-2))
                value = button("") {
                    edit(index) { d -> d.put(index, 1 - d[index]) }
                }
                line.addView(value, fixed(62))
            }
            is LiveKind.Num -> {
                line.addView(name, ViewGroup.LayoutParams(-2, -2))
                val minus = button("−") {
                    edit(index) { it.step(index, -1) }
                }
                val plus = button("+") {
                    edit(index) { it.step(index, 1) }
                }
                // 빨라지기는 개수처럼 범위가 큰 값만. HP·MP %는 지나치기 쉬워 그대로
                val wide = (item.kind.max - item.kind.min) / item.kind.step > 150
                repeating(minus) { multiplier ->
                    edit(index) { it.step(index, -1, if (wide) multiplier else 1) }
                }
                repeating(plus) { multiplier ->
                    edit(index) { it.step(index, 1, if (wide) multiplier else 1) }
                }
                value = label("", 12f).apply { gravity = Gravity.CENTER }
                line.addView(minus, fixed(30))
                line.addView(value, fixed(52))
                line.addView(plus, fixed(30))
                item.tail?.let {
                    line.addView(label(it, 12f), ViewGroup.LayoutParams(-2, -2))
                }
            }
            is LiveKind.Pick -> {
                line.addView(name, fixed(48))
                line.addView(button("◀") { pick(index, -1, kind) }, fixed(30))
                value = label("", 12f).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(36)
                }
                line.addView(value, weighted(-2))
                line.addView(button("▶") { pick(index, 1, kind) }, fixed(30))
            }
        }

        redraw[index] = {
            val d = draft
            if (d != null) {
                val v = d[index]
                val color = if (d.changed(index)) Color.YELLOW else Color.WHITE
                name.setTextColor(color)
                value.setTextColor(color)
                when (val kind = item.kind) {
                    LiveKind.Toggle -> {
                        val enabled = v == 1
                        name.alpha = if (enabled) 1f else 0.55f
                        value.text = if (enabled) "켜짐" else "꺼짐"
                        value.background = background(
                            if (enabled) 0xFF146C50.toInt() else 0xFF202C3B.toInt(),
                            18
                        ).apply {
                            if (!enabled) {
                                setStroke(dp(1).coerceAtLeast(1), 0xFF66788D.toInt())
                            }
                        }
                    }
                    is LiveKind.Num -> {
                        value.text = kind.display(v)
                    }
                    is LiveKind.Pick -> value.text = kind.names[v]
                }
            }
        }
        return line
    }

    private fun edit(index: Int, change: (LiveDraft) -> Unit) {
        val d = draft ?: return
        val before = d[index]
        change(d)
        if (before == d[index]) return
        savedUntil = 0L
        showSaved()
        redraw[index]?.invoke()
        refreshConditions()
        refreshFooter()
    }

    private fun pick(index: Int, direction: Int, kind: LiveKind.Pick) {
        val p = Prefs(svc)
        edit(index) { d ->
            var next = d[index]
            for (n in kind.names.indices) {
                next = (next + direction + kind.names.size) % kind.names.size
                if (kind.allowed(p, next)) {
                    d.put(index, next)
                    break
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun repeating(view: View, change: (Int) -> Unit) {
        var repeated = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stopRepeat()
                    repeated = false
                    v.isPressed = true
                    val started = SystemClock.uptimeMillis()
                    val task = object : Runnable {
                        override fun run() {
                            if (repeatTask !== this || !v.isPressed ||
                                root?.visibility != View.VISIBLE || !v.isShown) return
                            repeated = true
                            val elapsed = SystemClock.uptimeMillis() - started
                            val multiplier = when {
                                elapsed >= 2000L -> 10
                                elapsed >= 1000L -> 3
                                else -> 1
                            }
                            change(multiplier)
                            if (repeatTask === this) h.postDelayed(this, 80L)
                        }
                    }
                    repeatTask = task
                    h.postDelayed(task, 400L)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.x < 0 || event.y < 0 ||
                        event.x >= v.width || event.y >= v.height) {
                        v.isPressed = false
                        stopRepeat()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val click = v.isPressed && !repeated && repeatTask != null
                    v.isPressed = false
                    stopRepeat()
                    if (click) v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    stopRepeat()
                }
            }
            true
        }
    }

    private fun stopRepeat() {
        repeatTask?.let { h.removeCallbacks(it) }
        repeatTask = null
    }

    private fun refreshConditions() {
        sections.values.forEach { it() }
        conditions.values.forEach { it() }
    }

    private fun refresh() {
        redraw.values.forEach { it() }
        refreshConditions()
        refreshFooter()
    }

    private fun refreshFooter() {
        val changed = draft?.dirty == true
        cancelView?.text = if (changed) "취소" else "닫기"
        saveView?.apply {
            isEnabled = changed
            alpha = if (changed) 1f else 0.38f
        }
    }

    private fun save() {
        val d = draft ?: return
        if (!d.dirty) return
        val p = Prefs(svc)
        val count = d.saveItems(
            items,
            allowed = { i, v ->
                val kind = items[i].kind
                kind !is LiveKind.Pick || kind.allowed(p, v)
            },
            write = { i, v -> items[i].set(p, v) }
        )
        if (count < 0) {
            Notice.show(svc, "선택할 수 없는 사냥터예요")
            return
        }
        if (count == 0) return
        version++
        saveCount++
        // 다른 곳에서 바뀐 설정도 다시 읽음
        draft = LiveDraft(items.map { it.kind }, items.map { it.get(p) })
        refresh()
        savedUntil = SystemClock.uptimeMillis() + 2000L
        showSaved()
    }

    private fun showSaved() {
        h.removeCallbacks(savedTask)
        val remaining = savedUntil - SystemClock.uptimeMillis()
        savedView?.apply {
            text = if (remaining > 0) "저장했어요" else "실시간 설정"
            setTextColor(if (remaining > 0) 0xFF8CE99A.toInt() else Color.WHITE)
        }
        if (remaining > 0) h.postDelayed(savedTask, remaining)
    }
}
