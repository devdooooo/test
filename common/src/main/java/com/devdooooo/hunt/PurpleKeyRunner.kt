package com.devdooooo.hunt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.devdooooo.hunt.PurpleKeys.box
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * [퍼플 키 초기화]의 화면 쪽: 퍼플 버튼을 이름으로 읽고(접근성), 확인 창을 띄우고, 누르고 끔.
 * 순서와 자리는 [PurpleKeys]. 시작하기 전에 반드시 확인 창에서 놓일 자리를 보여 줌
 */
class PurpleKeyRunner(private val svc: TapService) : PurpleKeys.Ui {
    companion object {
        /** 설정의 [퍼플 키 초기화]를 누른 시각 → 게임 화면이 보이면 확인 창 */
        @Volatile var askedAt = 0L
        private const val ASK_MS = 10 * 60_000L
        fun ask() { askedAt = SystemClock.uptimeMillis().coerceAtLeast(1) }
    }

    private val dp = svc.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val wm get() = svc.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    val running get() = job?.isCompleted == false
    private val shown = ArrayList<View>()
    val isOpen get() = shown.isNotEmpty()
    private var progress: TextView? = null
    private var checking = false
    private var ticks = 0

    /** 0.7초마다. 설정에서 눌렀거나, 퍼플 버튼을 한 번도 찾은 적이 없으면 게임 화면에서 확인 창을 띄움 */
    fun onTick() {
        progress?.visibility = if (svc.front.hidesBar) View.GONE else View.VISIBLE   // 정리 중 홈으로 나가면 진행 글도 숨김
        if (running || checking) return
        if (isOpen) { if (svc.front.hidesBar || svc.hunter.running) close(); return }
        val wanted = askedAt != 0L && SystemClock.uptimeMillis() - askedAt < ASK_MS
        val p = Prefs(svc)
        val first = !p.purpleKeyAsked && Key.BUTTONS.none { p.keyPos(it) != null }
        if (!wanted && !first) return
        if (++ticks % 2 != 0 || !svc.idleOnGame()) return
        checking = true
        scope.launch {
            try {
                val v = read() ?: return@launch
                if (v.mode != PurpleKeys.Mode.GAME || running || isOpen || !svc.idleOnGame()) return@launch
                if (!wanted) {
                    if (v.buttons.isEmpty()) return@launch   // 스트리밍 연결 중
                    if (PurpleKeys.ready(v)) { p.purpleKeyAsked = true; save(v); Notice.show(svc, "퍼플 버튼 자리를 저장했어요"); return@launch }
                }
                askedAt = 0L
                confirm(v, first && !wanted)
            } finally { checking = false }
        }
    }

    fun close() {
        shown.forEach { runCatching { wm.removeView(it) } }
        shown.clear(); progress = null
    }

    /** 볼륨 다운 · 서비스 꺼짐 */
    fun stop() { job?.cancel(); close() }

    // ---------- 확인 창 ----------
    private fun lp(w: Int, h: Int, touch: Boolean) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE), PixelFormat.TRANSLUCENT).apply {
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private fun put(v: View, l: WindowManager.LayoutParams) { if (runCatching { wm.addView(v, l) }.isSuccess) shown += v }

    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(svc).apply {
        text = s; textSize = size; setTextColor(color); setLineSpacing(0f, 1.15f)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun panel() = LinearLayout(svc).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(0xF7182230.toInt()); cornerRadius = 16 * dp; setStroke(px(2), App.barColor) }
        setPadding(px(20), px(14), px(20), px(14))
    }

    private fun choice(s: String, color: Int, onClick: () -> Unit) = text(s, 17f, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = px(48)
        background = GradientDrawable().apply { setColor(color); cornerRadius = 12 * dp }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(4); rightMargin = px(4) }
    }

    internal fun confirm(v: PurpleKeys.View, first: Boolean) {
        close()
        val plan = PurpleKeys.plan(v)
        val col = panel()
        col.addView(text("퍼플 키 초기화", 21f, bold = true))
        if (plan == null) {
            col.addView(text(PurpleKeys.NO_ROOM, 16f))
        } else {
            for ((name, p) in plan.used) put(MarkerView(svc, name, 0xFF9BE7FF.toInt()).also { it.tag = "자리" }, at(p))
            val need = PurpleKeys.missing(v)
            col.addView(text("표시한 자리에 쓰는 버튼을 놓고, 안 쓰는 버튼은 " + (if (plan.bands) "위쪽 검은 부분에" else "왼쪽 위로") + " 모아요." +
                (if (plan.bands) "\n검은 부분이 얇아서 버튼이 게임에 조금 걸쳐요." else "") + "\n버튼은 지우지 않아요." +
                (if (need.isEmpty()) "" else "\n없는 버튼 추가: " + need.filter { PurpleKeys.keysOf(it) != null }.joinToString(" ")) +
                "\n1분쯤 걸려요. 그동안 화면을 만지지 말아 주세요.", 16f))
        }
        val row = LinearLayout(svc).apply { setPadding(0, px(12), 0, 0) }
        row.addView(choice(if (plan == null) "닫기" else if (first) "나중에" else "취소", 0xFF55606B.toInt()) {
            Prefs(svc).purpleKeyAsked = true; close()
            if (first && plan != null) Notice.show(svc, "설정 › 퍼플 버튼 탭의 [퍼플 키 초기화]에서 다시 할 수 있어요", long = true)
        })
        if (plan != null) row.addView(choice("시작", App.barColor) { Prefs(svc).purpleKeyAsked = true; close(); start() })
        col.addView(row)
        val scr = Util.screenSize(svc)
        put(col, lp(minOf(px(440), (Layout.of(scr.x, scr.y).s * 1400).toInt()), WindowManager.LayoutParams.WRAP_CONTENT, true).apply { gravity = Gravity.CENTER })
        DLog.i("[퍼플 키 초기화] 확인 창 · 지금 버튼 ${v.buttons.size}개 · 없는 버튼 ${PurpleKeys.missing(v)}")
    }

    private fun at(p: PurpleKeys.Pos) = MarkerView(svc, "", 0).let { m ->
        lp(m.w, m.h, false).apply { gravity = Gravity.TOP or Gravity.LEFT; x = (p.x - m.w / 2f).toInt(); y = (p.y - m.cy).toInt() }
    }

    // ---------- 실행 ----------
    private fun start() {
        if (running) return
        if (!svc.idleOnGame()) { Notice.show(svc, "퍼플 게임 화면에서 다시 눌러 주세요"); return }
        svc.closePanels(); svc.setBarHidden(true)
        // 터치가 통과하는 진행 글
        progress = text("퍼플 버튼 정리 중…", 16f, bold = true).also {
            it.gravity = Gravity.CENTER
            it.background = GradientDrawable().apply { setColor(0xF0182230.toInt()); cornerRadius = 12 * dp }
            it.setPadding(px(16), px(6), px(16), px(6))
            put(it, lp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, false).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                // 위쪽 검은 띠에 놓는 화면에서는 버튼 줄 아래에
                y = px(4) + Util.screenSize(svc).let { Layout.of(it.x, it.y).gy }.let { if (it > 0) px(56) else 0 } })
        }
        DLog.i("[퍼플 키 초기화] 시작")
        job = scope.launch {
            var found: Map<Key, Hit> = emptyMap()
            val msg = try {
                delay(400)
                val d = PurpleKeys.Job(this@PurpleKeyRunner).run()
                found = save(d.view)
                val none = PurpleKeys.missing(d.view)
                if (none.isEmpty()) "퍼플 버튼을 모두 놓고 자리도 저장했어요 ✓"
                else "퍼플 버튼을 놓았어요. 못 넣은 버튼: ${none.joinToString(" ")}\n퍼플에서 직접 추가해 주세요"
            } catch (e: PurpleKeys.Stop) {
                "퍼플 키 초기화를 멈췄어요. ${e.message}"
            } finally {
                close(); svc.setBarHidden(false)
                DLog.i("[퍼플 키 초기화] 끝")
            }
            Notice.show(svc, msg, long = true)
            svc.showFound(found)
        }
    }

    private fun hits(v: PurpleKeys.View): Map<Key, Hit> {
        val out = LinkedHashMap<Key, Hit>()
        for (k in Key.BUTTONS) v.buttons.lastOrNull { it.name == PurpleKeys.norm(k.label) }?.let { out[k] = Hit(it.box.cx, it.box.cy, 1.0) }
        return out
    }

    /**
     * 퍼플이 이름으로 알려 준 지금 버튼 자리 (못 읽으면 빈 것). 그림으로 찾은 것보다 정확함:
     * 위쪽 검은 띠의 버튼은 그림으로 못 찾고, F8 을 F3 으로 잘못 본 적도 있음 (12/24)
     */
    suspend fun named(): Map<Key, Hit> = withTimeoutOrNull(3000) { read() }?.takeIf { it.mode == PurpleKeys.Mode.GAME }?.let { hits(it) }.orEmpty()

    /** [키찾기] 대신: 퍼플이 알려 준 버튼 이름으로 자리를 바로 저장 */
    private fun save(v: PurpleKeys.View): Map<Key, Hit> {
        val out = hits(v)
        Prefs(svc).saveKeyPos(out.mapValues { (_, hh) -> hh.x / v.w to hh.y / v.h })
        DLog.i("[퍼플 키 초기화] 자리 저장: " + out.entries.joinToString(" ") { (k, hh) -> "%s@(%.0f,%.0f)".format(k.label, hh.x, hh.y) })
        return out
    }

    // ---------- 화면 읽기 ----------
    /** 퍼플 창들의 맨 위 노드. 그림 틀까지 보이도록 읽는 동안만 옵션을 켬 */
    private fun <T> roots(use: (List<AccessibilityNodeInfo>) -> T): T {
        val info = svc.serviceInfo
        val all = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        val had = info != null && info.flags and all != 0
        if (info != null && !had) { info.flags = info.flags or all; svc.serviceInfo = info }
        try {
            if (Build.VERSION.SDK_INT >= 33) svc.clearCache()
            val scr = Util.screenSize(svc); val b = Rect()
            // 다른 화면 위에 작게 뜬 게임(PIP)은 빼고 화면을 채운 창만
            return use(svc.windows.filter { it.getBoundsInScreen(b); b.width() >= scr.x * 0.9f && b.height() >= scr.y * 0.9f }
                .mapNotNull { it.root }.filter { it.packageName?.startsWith("com.ncsoft.") == true })
        } finally {
            if (info != null && !had) { info.flags = info.flags and all.inv(); svc.serviceInfo = info }
        }
    }

    private fun kids(n: AccessibilityNodeInfo) = (0 until n.childCount).mapNotNull { n.getChild(it) }
    private fun id(n: AccessibilityNodeInfo) = n.viewIdResourceName?.substringAfter('/').orEmpty()
    private fun bounds(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }.box()
    /** [n]과 그 아래 전부. [into] 가 false 인 것은 아래로 안 내려감 */
    private fun walk(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo> = ArrayList(), into: (AccessibilityNodeInfo) -> Boolean = { true }): List<AccessibilityNodeInfo> {
        if (!n.isVisibleToUser) return out
        out += n
        if (into(n)) for (c in kids(n)) walk(c, out, into)
        return out
    }

    override suspend fun read(): PurpleKeys.View? = withContext(Dispatchers.Default) { runCatching { roots { parse(it) } }.onFailure { DLog.i("퍼플 화면 읽기 실패: $it") }.getOrNull() }

    private fun parse(rs: List<AccessibilityNodeInfo>): PurpleKeys.View? {
        val scr = Util.screenSize(svc)
        if (scr.x <= scr.y) return null
        // 자판 안은 고른 키를 읽을 때 필요 없음
        val all = rs.map { r -> walk(r) { id(it) != "virtual_keyboard_view" } }
        val ns = all.flatten()
        fun one(i: String) = ns.firstOrNull { id(it) == i }
        val buttons = one("custom_buttons")?.let { kids(it) }.orEmpty().filter { it.isVisibleToUser }.map { b ->
            PurpleKeys.Btn(walk(b).firstNotNullOfOrNull { t -> t.text?.toString()?.takeIf { it.isNotBlank() } }?.let { PurpleKeys.norm(it) }.orEmpty(), bounds(b))
        }
        val menu = all.firstOrNull { w -> w.any { it.text?.toString() == "스트리밍 종료" } }
        val icon = one("floating_yeti")?.let { f -> walk(f).firstOrNull { it != f } }?.let { bounds(it) }
        val mode = when {
            one(PurpleKeys.PICK_OK) != null -> PurpleKeys.Mode.PICK
            one(PurpleKeys.SAVE) != null -> PurpleKeys.Mode.EDIT
            menu != null -> PurpleKeys.Mode.MENU
            icon != null -> PurpleKeys.Mode.GAME
            else -> return null
        }
        return PurpleKeys.View(mode, scr.x, scr.y, buttons, icon, one("ll_viewer_count")?.let { bounds(it) },
            listOfNotNull(one(PurpleKeys.ADD), one(PurpleKeys.SAVE), one("btn_setting_reset")).map { bounds(it) },
            menu.orEmpty().filter { it.className == "android.widget.Button" }.map { bounds(it) }.filter { it.cy < scr.y * 0.15f && it.cx > scr.x * 0.6f }.sortedBy { it.cx },
            one("txt_customizing_key")?.text?.let { PurpleKeys.norm(it.toString()) }.orEmpty(), 52 * dp)
    }

    // ---------- 누르기 ----------
    /** 찾은 노드를 바로 누름. 안 되면 가운데를 터치 */
    private suspend fun press(find: (List<AccessibilityNodeInfo>) -> AccessibilityNodeInfo?): Boolean {
        val b = withContext(Dispatchers.Default) { runCatching { roots { rs -> find(rs.flatMap { walk(it) })?.let { bounds(it) } } }.getOrNull() } ?: return false
        tap(b.cx, b.cy); return true
    }

    override suspend fun click(id: String) = press { ns -> ns.firstOrNull { id(it) == id } }
    override suspend fun key(name: String) = press { ns -> ns.firstOrNull { id(it) == "txt_key_name" && it.text?.let { t -> PurpleKeys.norm(t.toString()) } == name } }
    override suspend fun tap(x: Float, y: Float) = stroke(Path().apply { moveTo(x, y) }, 60)
    override suspend fun drag(from: PurpleKeys.Pos, to: PurpleKeys.Pos) = stroke(Path().apply { moveTo(from.x, from.y); lineTo(to.x, to.y) }, 350)

    private suspend fun stroke(path: Path, ms: Long) {
        if (!svc.canTapNow()) throw PurpleKeys.Stop("퍼플 화면을 벗어났어요")
        withTimeoutOrNull(ms + 1500) {
            suspendCancellableCoroutine<Unit> { c ->
                val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
                val ok = svc.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(Unit) }
                    override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(Unit) }
                }, null)
                if (!ok && c.isActive) c.resume(Unit)
            }
        }
    }

    override suspend fun pause(ms: Long) = delay(ms)
    override fun progress(done: Int, total: Int) { progress?.text = "퍼플 버튼 정리 중 $done / $total · 화면을 만지지 말아 주세요\n멈추려면 볼륨 다운" }
}
