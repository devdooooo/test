package com.devdooooo.hunt

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 사냥 중 실시간 리포트 창 (Doo 1/1). 실시간 설정 창([LivePanel])과 같은 자리·크기이고, 보이고 숨는 때도 같음.
 * [LivePanel]이 열고 닫을 때를 정해 주고 여기서는 내용만 그림. 한 번에 한 창만 보임
 */
class ReportPanel(private val svc: TapService, private val area: () -> IntArray) {
    enum class Tab(val title: String) { LIVE("실시간"), HOUR("시간당"), DAY("일간"), WEEK("주간") }

    private companion object {
        val PANEL = 0xF7182230.toInt(); val CARD = 0xFF223044.toInt(); val BUTTON = 0xFF33465B.toInt()
        val SUB = 0xFFB4C1D0.toInt(); val GAIN = 0xFF8CE99A.toInt(); val INK = 0xFF10222F.toInt()
        val TAG = 0xFF52697F.toInt(); val NOW_ROW = 0xFF254A6C.toInt(); val NOW_BAR = 0xFF2A5F8F.toInt(); val BAR = 0xFF2C4058.toInt()
        val reader = java.util.concurrent.Executors.newSingleThreadExecutor()
        const val REFRESH_MS = 1000L
        /** 공격·오류 탭은 기록 파일을 읽으므로 덜 자주 */
        const val FILE_MS = 5000L
        const val ROWS = 20
        val DEBUFF = 0xFFFFC46B.toInt()
        val DEBUFFS = listOf("커스 패럴라이즈", "사일런스", "디케이 포션")
    }

    private val wm get() = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density get() = svc.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).roundToInt()
    private val live get() = svc.hunter.huntLive

    /** 사용자가 열어 둠 (마을에서는 열려 있어도 안 보임) */
    var open = false
        private set
    private var tab = Tab.LIVE
    private var root: LinearLayout? = null
    private var rect = IntArray(4)
    private var wide = false
    private var body: LinearLayout? = null
    private var scroll: ScrollView? = null
    private val tabs = HashMap<Tab, TextView>()
    private var drawnAt = 0L
    private var drawn: Any? = null
    private var liveCard: LiveCard? = null

    private enum class Page(val title: String) { EXP("경험치 분석"), ATTACK("공격 리포트"), ERROR("오류 분석") }
    private var page = Page.EXP
    private var week = false
    private var limit = 30
    private val expanded = mutableSetOf<String>()
    private val sends = mutableMapOf<Pair<String, Long>, ReportSend>()
    internal var send: (String, (Boolean) -> Unit) -> Unit = { note, done -> uploadReport(svc, note, done) }
    private var loading = false
    private var generation = 0
    private var top: LinearLayout? = null
    private var sub: LinearLayout? = null
    private val positions = mutableMapOf<Pair<Page, Boolean>, Int>()

    fun show() {
        open = true
        body?.removeAllViews()
        page = if (svc.errorReportPending) Page.ERROR else Page.EXP
        svc.errorReportPending = false
        drawn = null
        drawnAt = 0
        generation++
        headers()
    }
    fun close() { open = false; generation++; hide() }
    fun hide() { root?.let { if (it.visibility != View.INVISIBLE) it.visibility = View.INVISIBLE } }

    /** [allowed] = 지금 사냥 중이라 창을 보여도 됨 */
    fun sync(allowed: Boolean) {
        if (!open || !allowed) { hide(); return }
        if (root == null) build()
        val view = root ?: return
        if (view.visibility != View.VISIBLE) { drawn = null; drawnAt = 0L; view.visibility = View.VISIBLE }
        val t = SystemClock.uptimeMillis()
        if (drawnAt != 0L && t - drawnAt < (if (page == Page.EXP) REFRESH_MS else FILE_MS)) return
        drawnAt = t
        draw()
    }

    fun covers(x: Float, y: Float) = root?.visibility == View.VISIBLE &&
        x >= rect[0] && x < rect[0] + rect[2] && y >= rect[1] && y < rect[1] + rect[3]

    fun remove() {
        root?.let { v ->
            v.visibility = View.INVISIBLE
            runCatching { wm.removeViewImmediate(v) }.onFailure { DLog.i("실시간 리포트 창 지우기 실패: $it") }
        }
        generation++
        top = null; sub = null
        root = null; body = null; scroll = null; liveCard = null; drawn = null; tabs.clear(); rect = IntArray(4)
    }

    fun clear() { positions.clear(); expanded.clear(); week = false; limit = 30; open = false; tab = Tab.LIVE; remove() }

    // ---------- 그리는 조각 ----------
    private fun round(color: Int, radius: Int = 7) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun label(value: String, size: Float = 12f, color: Int = Color.WHITE, bold: Boolean = false) = TextView(svc).apply {
        text = value; textSize = size; setTextColor(color); includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setSingleLine(true); ellipsize = TextUtils.TruncateAt.END
    }
    private fun row() = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun card() = LinearLayout(svc).apply {
        orientation = LinearLayout.VERTICAL; background = round(CARD); setPadding(dp(9), dp(7), dp(9), dp(8))
    }
    private val grow get() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun lineParams(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun gap(left: Int) = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(left) }

    private fun tag(text: String, color: Int, ink: Int) = label(text, 9.5f, ink, bold = true).apply {
        background = round(color, 4); setPadding(dp(4), dp(1), dp(4), dp(2))
    }

    /** 왼쪽 글 · 오른쪽 글 */
    private fun pair(left: TextView, right: TextView) = row().apply { addView(left, grow); addView(right, gap(6)) }

    private fun heading(left: String, right: String) = pair(label(left, 12f, bold = true), label(right, 11f, SUB)).apply {
        setPadding(dp(3), dp(8), dp(3), dp(4))
    }

    private fun note(vararg lines: String) = LinearLayout(svc).apply {
        orientation = LinearLayout.VERTICAL; background = round(CARD); setPadding(dp(9), dp(9), dp(9), dp(9))
        lines.forEachIndexed { i, t -> addView(label(t, if (i == 0) 12.5f else 11f, if (i == 0) Color.WHITE else SUB).apply { setSingleLine(false) }, lineParams(if (i == 0) 0 else 3)) }
    }

    /** 배경에 길이 막대가 있는 한 줄 */
    private fun barRow(fraction: Double, now: Boolean) = row().apply {
        background = BarBack(fraction.coerceIn(0.0, 1.0).toFloat(), if (now) NOW_ROW else CARD, if (now) NOW_BAR else BAR, dp(6).toFloat())
        setPadding(dp(8), 0, dp(8), 0)
        minimumHeight = dp(if (wide) 36 else 30)
    }
    private fun LinearLayout.add(v: View, top: Int = 0) = addView(v, lineParams(top))

    // ---------- 창 ----------
    private fun build() {
        val bounds = area()
        if (bounds[2] < dp(200) || bounds[3] < dp(120)) return
        rect = bounds
        wide = bounds[2] >= dp(480)
        val panel = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(4))
            background = round(PANEL, 12).apply { setStroke(dp(1).coerceAtLeast(1), App.barColor) }
            isClickable = true
            visibility = View.INVISIBLE
        }
        top = row().also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(if (wide) 36 else 29))) }
        sub = row().also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(if (wide) 31 else 24))) }
        headers()

        val content = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        body = content
        scroll = ScrollView(svc).apply { isFillViewport = true; addView(content, FrameLayout.LayoutParams(-1, -2)) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val lp = WindowManager.LayoutParams(bounds[2], bounds[3], WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = bounds[0]; y = bounds[1]
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        root = panel
        showTabs()
        runCatching { wm.addView(panel, lp) }.onFailure { DLog.i("실시간 리포트 창 열기 실패: $it"); remove() }
    }

    private data class Data(val attacks: AttackSummary?, val disabled: Boolean, val cards: List<ErrorCard>, val debuffOff: Boolean = false)

    private fun load(box: LinearLayout) {
        if (loading) return
        val id = generation
        val current = page
        val seven = week
        loading = true
        reader.execute {
            val result = runCatching {
                val today = Report.dayStart(System.currentTimeMillis())
                val from = if (seven) today - 6 * 86400000L else today
                if (current == Page.ATTACK) Data(AttackLog.read(svc, from),
                    !Prefs(svc).attackTele || !AttackNoti.allowed(svc), emptyList(), Prefs(svc).debuffOff)
                else Data(null, false, errors(App.failures(svc, from), today))
            }
            svc.h.post {
                loading = false
                if (id != generation) {
                    if (open && root?.visibility == View.VISIBLE) draw()
                } else result.onSuccess {
                    if (drawn != it) render(box, it)
                }.onFailure {
                    if (drawn == null && box.childCount == 0) box.addView(note("기록을 읽지 못했어요"))
                }
            }
        }
    }

    private fun render(box: LinearLayout, data: Data) {
        if (drawn != null) positions[page to week] = scroll?.scrollY ?: 0
        drawn = data
        box.removeAllViews()
        if (data.attacks != null) attackRows(box, data.attacks, data.disabled, data)
        else errorRows(box, data)
        restore()
    }

    private fun action(text: String) = label(text, if (wide) 13f else 11f).apply {
        gravity = Gravity.CENTER
        background = round(BUTTON, 5)
        setPadding(dp(7), dp(5), dp(7), dp(5))
    }

    private fun line(text: String, color: Int = Color.WHITE) = label(text, if (wide) 13f else 11f, color).apply {
        setSingleLine(false)
        ellipsize = null
    }

    private fun errorRows(box: LinearLayout, data: Data) {
        fun report(card: ErrorCard?): TextView {
            val button = action("문제 신고")
            val key = (card?.key ?: "") to (card?.last?.at ?: data.cards.firstOrNull()?.last?.at ?: 0L)
            sends.getOrPut(key) { ReportSend() }.bind(button) { done -> send(card?.note ?: GENERAL_NOTE, done) }
            return button
        }
        if (data.cards.isEmpty()) box.addView(note("기록된 오류가 없어요"), lineParams(4))
        for (item in data.cards) {
            val g = item.guide
            val open = item.key in expanded
            val view = card()
            val title = label((if (open) "▾ " else "▸ ") + g.task, 12f, App.barColor, true)
            title.setOnClickListener { view.performClick() }
            view.addView(pair(title,
                label("${stamp(item.last.at)} · ${item.rows.size}회", 10f, SUB)))
            view.addView(line(g.reason), lineParams(3))
            view.addView(line(g.fix, GAIN), lineParams(2))
            if (item.today >= 3) view.addView(line("계속되면 문제 신고로 보내 주세요", SUB), lineParams(2))
            if (open) for (row in item.rows.take(ROWS)) view.addView(line("${stamp(row.at)}  ${row.raw}", SUB), lineParams(4))
            if (open && item.rows.size > ROWS) view.addView(line("이전 기록 ${item.rows.size - ROWS}건 더 있어요", SUB), lineParams(4))
            view.setOnClickListener {
                if (!expanded.add(item.key)) expanded.remove(item.key)
                render(box, data)
            }
            view.addView(report(item), lineParams(5))
            box.addView(view, lineParams(4))
        }
        box.addView(report(null), lineParams(7))
    }

    private fun attackRows(box: LinearLayout, a: AttackSummary, disabled: Boolean, data: Data) {
        if (disabled) box.addView(line("공격 알림이 꺼져 있어 HP로만 판단해요", SUB), lineParams(3))
        if (data.debuffOff) box.addView(line("디버프 감지가 꺼져 있어요", SUB), lineParams(3))
        if (a.log.isEmpty() && a.debuffs.isEmpty()) {
            box.addView(note("아직 공격·디버프 기록이 없어요", "이 버전부터 기록해요"), lineParams(4))
            return
        }
        fun low(n: AttackCount) = n.low?.let { "$it%" } ?: "–"
        val n = a.total
        box.addView(note("공격 ${n.groups}회   텔레포트 ${n.tele}회", "위험 귀환 ${n.home}회   최저 HP ${low(n)}",
            "소울로 보이는 텔레포트 ${a.souls}번"), lineParams(4))
        // 칸 너비 비율. 디버프 칸은 시간 표에만
        val five = listOf(1.6f, 1f, 1.6f, 1f, 1.45f)
        val six = listOf(1.1f, 1f, 1.55f, 1f, 1.3f, 1.45f)
        fun rowOf(values: List<String>, header: Boolean, weights: List<Float>) = row().apply {
            background = round(if (header) BUTTON else CARD, 4)
            for ((index, text) in values.withIndex()) {
                addView(label(text, if (wide) 13f else 10f, if (header) SUB else Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    setSingleLine(false)
                    setPadding(0, dp(4), 0, dp(4))
                }, LinearLayout.LayoutParams(0, -2, weights[index]))
            }
        }
        if (a.debuffs.isNotEmpty()) {
            val kinds = DEBUFFS + (a.debuffCounts.keys - DEBUFFS.toSet())
            box.addView(rowOf(listOf("디버프") + kinds.map(::shortDebuff), true, listOf(1.2f) + kinds.map { 1.2f }), lineParams(5))
            box.addView(rowOf(listOf("횟수") + kinds.map { "${a.debuffCounts[it] ?: 0}" }, false, listOf(1.2f) + kinds.map { 1.2f }), lineParams(1))
        }
        a.peak?.let { box.addView(heading("가장 위험한 시간대", "${it}시 ~ ${(it + 1) % 24}시")) }
        fun cells(v: AttackCount) = listOf(v.groups.toString(), v.tele.toString(), v.home.toString(), low(v))
        val hours = (a.hours.keys + a.debuffHours.keys).sorted()
        if (hours.isNotEmpty()) box.addView(rowOf(listOf("시간", "공격", "텔레포트", "귀환", "디버프", "최저 HP"), true, six), lineParams(5))
        for (hour in hours) {
            val v = cells(a.hours[hour] ?: AttackCount(0, 0, 0, null))
            box.addView(rowOf(listOf("${hour}시") + v.take(3) + "${a.debuffHours[hour] ?: 0}" + v.last(), false, six), lineParams(1))
        }
        if (a.places.isNotEmpty()) box.addView(rowOf(listOf("사냥터", "공격", "텔레포트", "귀환", "최저 HP"), true, five), lineParams(5))
        for ((place, v) in a.places) box.addView(rowOf(listOf(place) + cells(v), false, five), lineParams(1))
        val count = listOfNotNull("공격 ${a.log.size}건".takeIf { a.log.isNotEmpty() }, "디버프 ${a.debuffs.size}건".takeIf { a.debuffs.isNotEmpty() })
        box.addView(heading("로그", count.joinToString(" · ")))
        // 공격과 디버프를 최근 것부터 한 줄로
        val merged = (a.log.map { it.at to it } + a.debuffs.map { it.at to it }).sortedByDescending { it.first }
        for ((_, hit) in merged.take(limit)) {
            if (hit is DebuffHit) {
                val at = stamp(hit.at).let { if (week) it else it.takeLast(8) }
                val name = hit.names.joinToString("·", transform = ::shortDebuff)
                box.addView(line("$at  $name  " + listOf(hit.action, hit.result).filter { it.isNotEmpty() }.joinToString(" · "), DEBUFF), lineParams(4))
                box.addView(line(hit.place + if (hit.pc) " · PC방" else "", SUB), lineParams(1))
                continue
            }
            hit as Attack
            val hp = if (hit.before == hit.hp) "${hit.hp}%" else "${hit.before}→${hit.hp}%"
            val date = stamp(hit.at).let { if (week) it else it.takeLast(8) }
            val hint = if (hit.soul) " · 소울 추정" else ""
            box.addView(line("$date  ${hit.why}  $hp  ${hit.action}$hint", if (hit.soul) SUB else Color.WHITE), lineParams(4))
        }
        if (merged.size > limit) box.addView(action("더 보기").apply {
            setOnClickListener { limit += 30; render(box, data) }
        }, lineParams(5))
    }

    private fun shortDebuff(name: String) = name.removeSuffix(" 패럴라이즈")

    private fun headers() {
        val first = top ?: return
        val second = sub ?: return
        first.removeAllViews()
        second.removeAllViews()
        tabs.clear()
        fun add(row: LinearLayout, text: String, selected: Boolean, weight: Float, click: () -> Unit): TextView {
            val size = if (wide) 14f else if (row === first) 11.5f else 10.5f
            val v = label(text, size, if (selected) INK else Color.WHITE, selected).apply {
                gravity = Gravity.CENTER
                background = round(if (selected) App.barColor else BUTTON, 5)
                isFocusable = false
                setOnClickListener { click() }
                ellipsize = null
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    if (width > 0) {
                        val measured = paint.measureText(text.toString()) / textScaleX
                        textScaleX = minOf(1f, (width - dp(3)) / measured)
                    }
                }
            }
            row.addView(v, LinearLayout.LayoutParams(0, -1, weight).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) })
            return v
        }
        for (p in Page.values()) add(first, p.title, page == p, if (p == Page.ERROR) 5f else 6f) {
            if (page != p) switch(p, week)
        }
        add(first, "닫기", false, 3f) { close(); svc.reportChanged() }
        if (page == Page.EXP) {
            for (t in Tab.values()) tabs[t] = add(second, t.title, t == tab, 1f) { pick(t) }
        } else {
            for (seven in listOf(false, true)) add(second, if (seven) "7일" else "오늘", seven == week, 1f) {
                if (week != seven) switch(page, seven)
            }
        }
    }

    private fun switch(next: Page, seven: Boolean) {
        positions[page to week] = scroll?.scrollY ?: 0
        page = next
        week = seven
        generation++
        drawn = null
        body?.removeAllViews()
        headers()
        draw()
        if (page == Page.EXP) restore()
    }

    private fun restore() {
        val y = positions[page to week] ?: 0
        val id = generation
        scroll?.post { if (id == generation) scroll?.scrollTo(0, y) }
    }

    private fun pick(t: Tab) {
        if (tab == t) return
        tab = t
        showTabs()
        scroll?.scrollTo(0, 0)
        draw()
    }

    private fun showTabs() = tabs.forEach { (t, v) ->
        val on = t == tab
        v.background = round(if (on) App.barColor else BUTTON)
        v.setTextColor(if (on) INK else Color.WHITE)
        v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /** 바뀐 것이 있을 때만 다시 그림 (실시간 카드의 숫자는 매초) */
    private fun draw() {
        val box = body ?: return
        runCatching {
            if (page != Page.EXP) {
                load(box)
                return
            }
            if (tab == Tab.LIVE) {
                val level = live.exp?.level ?: live.start?.level ?: HuntStats.lastLevel(svc)
                val rank = if (level == null) emptyList() else HuntStats.ranking(svc, level)
                val key = listOf(tab, level, rank, live.place, live.pc)
                if (key != drawn) {
                    drawn = key
                    box.removeAllViews()
                    liveCard = LiveCard().also { box.addView(it.view) }
                    ranking(box, level, rank)
                }
                liveCard?.update()
            } else {
                val today = Report.dayStart(System.currentTimeMillis())
                val key = listOf(tab, today, live.picked, svc.hunter.turnsDone)
                if (key == drawn) return
                drawn = key; liveCard = null
                box.removeAllViews()
                when (tab) {
                    Tab.HOUR -> hour(box, today)
                    Tab.DAY -> day(box, today)
                    else -> week(box, today)
                }
            }
        }.onFailure { DLog.i("실시간 리포트 그리기 실패: $it") }
    }

    // ---------- 실시간 ----------
    private inner class LiveCard {
        private val time = label("", 11.5f, SUB)
        private val gain = label("", if (wide) 30f else 23f, GAIN, bold = true)
        private val hour = label("", if (wide) 17f else 14f, bold = true)
        private val span = label("", 13f, SUB)
        private val got = label("", if (wide) 14f else 12f)
        private val chart = if (wide) Chart(svc) else null
        val view = card().apply {
            add(row().apply {
                addView(label(live.place ?: "사냥터 확인 안 됨", if (wide) 15f else 13f, bold = true), LinearLayout.LayoutParams(-2, -2, 0f))
                if (live.pc) addView(tag("PC방", TAG, Color.WHITE), gap(5))
                addView(View(svc), LinearLayout.LayoutParams(0, 1, 1f))
                addView(time, gap(6))
            })
            add(pair(gain, hour), 4)
            if (wide) add(span, 4)
            add(got, 5)
            chart?.let {
                add(label("이번 사냥 경험치", 11f, SUB), 8)
                addView(it, LinearLayout.LayoutParams(-1, dp(90)).apply { topMargin = dp(3) })
            }
        }
        fun update() {
            fun TextView.put(v: String) { if (text.toString() != v) text = v }
            time.put("사냥 ${Report.dur(live.ms)}")
            val from = live.start; val to = live.exp
            gain.put(if (from == null) "경험치 읽는 중" else Report.pct(live.gain))
            hour.put(live.perHour?.let { "시간당 ${two(it)}" } ?: "시간당 계산 중")
            span.put(if (from != null && to != null) "${from.text()} → ${to.text()}" else "")
            got.put("획득  ${picks(live.picked)}")
            chart?.set(live.points, live.ms, live.gain)
        }
    }

    private fun ranking(box: LinearLayout, level: Int?, rank: List<HuntStats.Ground>) {
        box.add(heading("사냥터 시간당 순위", if (level == null) "" else "Lv.$level 기록"))
        if (rank.isEmpty()) {
            box.add(note("아직 순위가 없어요", "이번 사냥이 끝나면 첫 기록이 들어가요"))
            return
        }
        if (wide) box.add(row().apply {
            setPadding(dp(8), 0, dp(8), dp(3))
            addView(label("사냥터", 11f, SUB), grow)
            for ((t, w) in listOf("평균 사냥" to 90, "횟수" to 60, "시간당" to 90)) addView(label(t, 11f, SUB).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(w), -2))
        })
        val best = rank.first().perHour
        rank.forEachIndexed { i, g ->
            val now = live.active && g.place == live.place && g.pc == live.pc
            box.add(barRow(if (best > 0) g.perHour / best else 0.0, now).apply {
                addView(label("${i + 1}", 12f, if (now) Color.WHITE else if (i == 0) App.barColor else SUB, bold = true), LinearLayout.LayoutParams(dp(15), -2))
                // 이름이 길면 이름만 줄이고 표시는 남김
                addView(row().apply {
                    addView(label(g.place, if (wide) 13.5f else 12f, bold = i == 0), LinearLayout.LayoutParams(-2, -2, 1f).apply { width = 0; weight = 1f })
                    if (g.pc) addView(tag("PC방", TAG, Color.WHITE), gap(4))
                    if (now) addView(tag("사냥 중", App.barColor, INK), gap(4))
                }, grow)
                if (wide) addView(label(Report.dur(g.averageHunt), 12f, SUB).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(90), -2))
                addView(label("${g.n}회", if (wide) 12f else 11f, SUB).apply { gravity = Gravity.END }, if (wide) LinearLayout.LayoutParams(dp(60), -2) else gap(6))
                addView(label(two(g.perHour), if (wide) 14f else 12.5f, GAIN, bold = true).apply { gravity = Gravity.END }, if (wide) LinearLayout.LayoutParams(dp(90), -2) else gap(6))
            }, 3)
        }
        box.add(label("사냥 + 회복 시간 기준 (이동·구매 제외)", 10.5f, SUB).apply { setPadding(dp(3), dp(6), 0, dp(4)) })
    }

    // ---------- 시간당 · 일간 · 주간 ----------
    private fun figures(vararg rows: Pair<String, String>) = card().apply {
        rows.forEachIndexed { i, (k, v) ->
            add(pair(label(k, 12.5f, if (i == 0) Color.WHITE else SUB), label(v, if (i == 0) 19f else 13.5f, if (i == 0) GAIN else Color.WHITE, bold = true)), if (i == 0) 0 else 5)
        }
    }
    private fun line(k: String, v: String) = row().apply {
        background = round(CARD, 6); setPadding(dp(8), 0, dp(8), 0); minimumHeight = dp(if (wide) 34 else 29)
        addView(label(k, 12f, SUB), grow); addView(label(v, 12.5f, bold = true), gap(6))
    }
    private fun none(box: LinearLayout) = box.add(note("아직 기록이 없어요", "한 사이클이 끝나면 여기에 나와요"))

    private fun hour(box: LinearLayout, today: Long) {
        val all = Report.all(svc)
        val week = all.filter { it.end >= today - 6 * DAY }
        val now = week.filter { it.end >= today }
        if (week.isEmpty()) return none(box)
        val hunt = week.sumOf { it.huntMs }
        box.add(figures(
            "오늘 시간당" to if (now.isEmpty()) "기록 없음" else Report.pct(Report.perHour(now)),
            "7일 전체" to Report.pct(Report.perHour(week)),
            "7일 사냥만" to if (hunt > 0) Report.pct(week.sumOf { it.gain } * 3_600_000.0 / hunt) else "-"
        ))
        val base = now.ifEmpty { week }; val n = base.sumOf { it.n }; val last = week.last()
        box.add(heading("1회당", "${if (now.isEmpty()) "7일" else "오늘"} ${n}회"))
        box.add(line("평균", Report.pct(base.sumOf { it.gain } / n)))
        val span = Report.span(last.from, last.to)
        box.add(line("최근", (if (wide && span.isNotEmpty()) "$span   " else "") + Report.pct(last.gain)), 3)
        box.add(line("평균 사냥", Report.dur(base.sumOf { it.huntMs } / n)), 3)
        box.add(line("평균 ${App.unit}", Report.dur(base.sumOf { it.turnMs } / n)), 3)
        box.add(label("시간당은 마을 시간까지 넣은 값이에요", 10.5f, SUB).apply { setPadding(dp(3), dp(6), 0, dp(4)) })
    }

    private fun total(title: String, list: List<Report.Turn>, got: Picked, span: String) = card().apply {
        add(pair(label(title, 12.5f, bold = true), label(Report.pct(list.sumOf { it.gain }), 19f, GAIN, bold = true)))
        if (wide && span.isNotEmpty()) add(label(span, 12f, SUB), 3)
        add(pair(label("사냥", 12f, SUB), label("${list.sumOf { it.n }}회 · ${Report.dur(list.sumOf { it.turnMs })}", 12.5f)), 4)
        add(pair(label("획득", 12f, SUB), label(picks(got), 12.5f)), 4)
    }

    private fun day(box: LinearLayout, today: Long) {
        val list = Report.all(svc).filter { it.end >= today }
        val got = HuntStats.picked(svc, today)
        box.add(total("오늘 ${date(today)}", list, got, if (list.isEmpty()) "" else Report.span(list.first().from, list.last().to)))
        if (list.isEmpty()) { box.add(heading("오늘 사냥", "")); return none(box) }
        box.add(heading("오늘 사냥", "최근 것부터"))
        val clock = SimpleDateFormat("HH:mm", Locale.KOREA)
        val best = list.maxOf { it.gain }
        for (t in list.asReversed()) box.add(barRow(if (wide && best > 0 && t.days == 0) t.gain / best else 0.0, false).apply {
            // 오래된 판은 하루 한 줄로 줄어 있음 (Report.KEEP)
            addView(label(if (t.days > 0) "이전 ${t.days}회" else clock.format(Date(t.end)), 12f, SUB), LinearLayout.LayoutParams(dp(if (t.days > 0) 66 else 40), -2))
            addView(label(short(Picked(t.nalppa, t.mamul)), 11.5f), grow)
            if (wide) addView(label(Report.dur(t.huntMs), 12f, SUB), gap(8))
            addView(label(Report.pct(t.gain), 12.5f, GAIN, bold = true), gap(8))
        }, 3)
    }

    private fun week(box: LinearLayout, today: Long) {
        val list = Report.all(svc).filter { it.end >= today - 6 * DAY }
        box.add(total("최근 7일", list, HuntStats.picked(svc, today - 6 * DAY), ""))
        box.add(heading("날짜별", ""))
        class D(val from: Long, val turns: List<Report.Turn>, val got: Picked)
        val days = (0..6).map { n ->
            val from = today - n * DAY
            D(from, list.filter { it.end >= from && it.end < from + DAY }, HuntStats.picked(svc, from, from + DAY))
        }.filter { it.turns.isNotEmpty() || it.got.any }
        if (days.isEmpty()) return none(box)
        val best = days.maxOf { d -> d.turns.sumOf { it.gain } }
        for (d in days) {
            val sum = d.turns.sumOf { it.gain }
            box.add(barRow(if (wide && best > 0) sum / best else 0.0, d.from == today).apply {
                addView(label(date(d.from), 12f, if (d.from == today) Color.WHITE else SUB, bold = d.from == today), LinearLayout.LayoutParams(dp(61), -2))
                addView(label(short(d.got), 11.5f), grow)
                if (wide) addView(label("${d.turns.sumOf { it.n }}회 · ${Report.dur(d.turns.sumOf { it.turnMs })}", 12f, SUB), gap(8))
                addView(label(Report.pct(sum), 12.5f, GAIN, bold = true), gap(8))
            }, 3)
        }
    }

    private val DAY = 86_400_000L
    private fun date(t: Long) = SimpleDateFormat("M/d(E)", Locale.KOREA).format(Date(t))
    private fun two(v: Double) = "%+.2f%%".format(v)
    private fun picks(p: Picked) = "날빠 ${p.nalppa}개 · 마물 ${p.mamul}개"
    private fun short(p: Picked) = "날빠 ${p.nalppa} · 마물 ${p.mamul}"

    private class BarBack(val part: Float, base: Int, bar: Int, val r: Float) : Drawable() {
        private val a = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = base }
        private val b = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bar }
        private val box = RectF(); private val clip = Path()
        override fun draw(c: Canvas) {
            box.set(bounds)
            c.drawRoundRect(box, r, r, a)
            if (part <= 0f) return
            val n = c.save()
            clip.reset(); clip.addRoundRect(box, r, r, Path.Direction.CW)
            c.clipPath(clip)
            c.drawRect(box.left, box.top, box.left + box.width() * part, box.bottom, b)
            c.restoreToCount(n)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** 이번 사냥: 지난 분 → 얻은 % */
    private class Chart(ctx: Context) : View(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private var pts = emptyList<Pair<Long, Double>>(); private var end = 1L; private var top = 0.0
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GAIN; style = Paint.Style.STROKE; strokeWidth = 2 * dp; strokeJoin = Paint.Join.ROUND }
        private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BUTTON; strokeWidth = dp }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SUB; textSize = 10 * ctx.resources.displayMetrics.scaledDensity }
        fun set(p: List<Pair<Long, Double>>, ms: Long, gain: Double) {
            pts = p + (ms to gain); end = ms.coerceAtLeast(1L); top = gain; invalidate()
        }
        override fun onDraw(c: Canvas) {
            val left = 2 * dp; val right = width - 2 * dp; val y0 = height - 14 * dp; val y1 = 14 * dp
            c.drawLine(left, y0, right, y0, axis)
            val t = "${end / 60_000}분"
            c.drawText("0분", left, height - 2 * dp, ink)
            c.drawText(t, right - ink.measureText(t), height - 2 * dp, ink)
            if (pts.size < 2 || top <= 0.0) return
            val path = Path()
            pts.forEachIndexed { i, (ms, g) ->
                val x = left + (right - left) * (ms.toFloat() / end).coerceIn(0f, 1f)
                val y = y0 - (y0 - y1) * (g / top).toFloat().coerceIn(0f, 1f)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            c.drawPath(path, line)
            val g = Report.pct(top)
            c.drawText(g, right - ink.measureText(g), y1 - 4 * dp, ink)
        }
    }
}
