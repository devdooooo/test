package com.devdooooo.hunt

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 고른 칸: 퀵슬롯 탭 1~3, 칸 5~12 (null = 아직 모름), [off] = 안 씀 */
data class SlotPick(val tab: Int, val slot: Int?, val off: Boolean = false) {
    override fun toString() = if (off) "안 씀" else if (slot == null) "미설정" else "F$tab 탭 F$slot"
}

/**
 * [키설정]에서 하나씩 물어보는 물건·기능.
 * [spot] = 누르는 행동 (null = 누르지 않고 개수만 셈), [stock] = 개수를 세는 물건, [buy] = '안 씀'이면 같이 끌 구매, [pic] = assets/items 그림
 */
enum class KeyItem(val label: String, val spot: Spot?, val stock: Stock?, val buy: Spot?, val pic: String?, val help: String, val canOff: Boolean = true, val often: Boolean = false) {
    TELE("축순", Spot.TELEPORT, Stock.TELE, null, "TELE", "사냥터로 이동해요. 개수도 확인해요.", canOff = false),
    TALK("말하는 두루마리", Spot.TALK_SCROLL, null, null, "TALK", "마을과 상점으로 이동해요.", canOff = false),
    RET("귀환 주문서", null, Stock.RET, Spot.BUY_RET, "RET", "개수를 확인하고 자동으로 구매해요."),
    TP("순간이동", Spot.TELE, Stock.TP, Spot.BUY_TP, "TP", "사냥 중 자리를 옮겨요. 개수도 확인해요.", often = true),
    ARROW("화살", null, Stock.ARROW, null, "ARROW", "개수만 확인해요.", canOff = false, often = true),
    RED("체력 회복제", null, Stock.RED, Spot.BUY_RED, "RED", "개수를 확인하고 자동으로 구매해요. 누르지는 않아요."),
    HEAL("힐", Spot.HEAL, null, null, null, "HP가 줄면 써요.", often = true),
    WHET("숫돌", Spot.WHET, null, null, "WHET", "손상된 무기를 수리해요."),
    PARTY("파티 초대", Spot.PARTY, null, null, "PARTY", "출발 전 어스를 받을 때 써요."),
    SOUL("소울", Spot.SOUL, null, null, null, "MP를 회복해요. 없으면 [안 씀]을 골라 주세요."),
    GHEAL("익힐", Spot.GHEAL, null, null, null, "소울과 함께 쓰는 힐이에요. 없으면 [안 씀]을 골라 주세요."),
    DEBUFF("리무브", Spot.DEBUFF_FIX, null, null, null, "커스 같은 나쁜 마법을 풀어요. 없으면 [안 씀]을 골라 주세요.");

    /** 지금 저장된 칸 */
    fun saved(p: Prefs): SlotPick = when {
        spot != null -> p.key(spot).let { SlotPick(p.tab(spot), it.slot, it == Key.NONE) }
        else -> SlotPick(p.stTab(stock!!), p.stSlot(stock), buy != null && !p.isOn(buy))
    }

    fun save(p: Prefs, c: SlotPick) {
        val was = saved(p).off
        if (c.off) {
            if (!canOff) return
            if (spot != null) p.setKey(spot, Key.NONE)
            if (buy != null) p.setOn(buy, false)
            return
        }
        val slot = c.slot ?: return
        if (spot != null) p.setPlace(spot, c.tab, fKey(slot)) else p.setStPlace(stock!!, c.tab, slot)
        if (was && buy != null) p.setOn(buy, true)   // 안 쓰다가 다시 씀
    }

    /** 같은 칸을 이미 쓰는 다른 것의 이름 */
    fun clash(p: Prefs, c: SlotPick): String? = if (c.off || c.slot == null) null else
        values().firstOrNull { o -> o != this && o.saved(p).let { !it.off && it.tab == c.tab && it.slot == c.slot } }?.label
}

/**
 * 플로팅 바 [키설정] 팝업 (Doo 12/23): 물건·기능을 하나씩 큰 글씨로 물어보고 [저장]·[건너뛰기] → 다음, [종료] → 닫기.
 * 마지막에 전체 목록을 보여 주고, 줄을 누르면 그것만 다시 고침.
 * 게임 오른쪽 아래의 퀵슬롯을 보면서 고를 수 있게 왼쪽에 띄우고, 탭을 고르면 게임의 탭도 같이 열어 줌. 화면 녹화 중이면 칸 그림도 보여 줌.
 */
class KeySetup(private val svc: TapService) {
    private val wm get() = svc.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
    private val dp = svc.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    /** 화면 높이가 작은 폰(360dp)에서도 한 화면에 다 보이게 버튼 높이를 줄임 */
    private fun fit(v: Int) = px(if (Util.screenSize(svc).y / dp < 400) v - 8 else v)
    private var root: FrameLayout? = null
    val isOpen get() = root != null

    /** 지금 묻는 순서. KeyItem 개수와 같으면 마지막 목록 */
    private var at = 0
    /** 목록에서 고치러 들어옴 → 끝나면 목록으로 */
    private var fixing = false
    private var pick = SlotPick(1, null)
    /** 같은 칸 경고를 보고 한 번 더 누르면 저장 */
    private var warned = false
    private var done = ""

    fun toggle() { if (isOpen) close() else open() }

    fun open() {
        if (isOpen) return
        if (!Util.isLandscape(svc)) { Notice.show(svc, "퍼플 게임 화면(가로)에서 눌러 주세요"); return }
        val scr = Util.screenSize(svc)
        val box = FrameLayout(svc).apply { background = GradientDrawable().apply { setColor(0xF7182230.toInt()); cornerRadius = 16 * dp; setStroke(px(2), App.barColor) } }
        // 오른쪽 퀵슬롯을 가리지 않는 폭 (기준 화면에서 퀵슬롯은 x 1585 부터)
        val w = minOf(px(620), (Layout.of(scr.x, scr.y).x(1540f)).toInt() - px(8))
        val lp = WindowManager.LayoutParams(w, scr.y - px(8), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT; x = px(4); y = px(4)
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (runCatching { wm.addView(box, lp) }.isFailure) return
        root = box
        svc.setBarHidden(true)
        DLog.i("[키설정] 열기")
        done = ""; fixing = false
        go(0)
    }

    fun close() {
        val r = root ?: return
        root = null
        svc.h.removeCallbacks(shoot)
        runCatching { wm.removeView(r) }
        svc.setBarHidden(false)
        if (!svc.hunter.running) openGameTab(1, r)   // 평소처럼 F1 탭으로
        DLog.i("[키설정] 닫기: " + KeyItem.values().joinToString(" · ") { "${it.label} ${it.saved(Prefs(svc))}" })
    }

    private fun go(n: Int) {
        at = n; warned = false
        if (n >= KeyItem.values().size) { fixing = false; showList(); return }
        pick = KeyItem.values()[n].saved(Prefs(svc))
        showItem()
        root?.let { r -> r.post { if (root === r && !pick.off) openGameTab(pick.tab, r) } }
    }
    private fun next() = go(if (fixing) KeyItem.values().size else at + 1)

    // ---------- 한 가지씩 묻기 ----------
    private val slotViews = LinkedHashMap<Int, ImageView>()

    private fun showItem() {
        val item = KeyItem.values()[at]; val p = Prefs(svc)
        val col = column()
        // 이름 · 순서
        val head = row()
        item.pic?.let { n -> runCatching { svc.assets.open("items/$n.png").use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull() }
            ?.let { b -> head.addView(ImageView(svc).apply { setImageBitmap(b) }, LinearLayout.LayoutParams(fit(52), fit(52)).apply { rightMargin = px(10) }) }
        head.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("${item.label}  (${at + 1} / ${KeyItem.values().size})", 23f, Color.WHITE, bold = true))
            addView(text(item.help, 15f, SOFT))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(head)
        // 안내 한 줄: 경고 > 방금 저장한 것 > 지금 저장된 칸
        val clash = item.clash(p, pick)
        val changed = pick != item.saved(p)
        val (msg, color) = when {
            warned && pick.slot == null && !pick.off -> "단축키를 골라 주세요." to WARN
            clash != null -> "'$clash'${withMark(clash)} 겹치는 칸이에요. 다시 골라 주세요." to WARN
            !changed && done.isNotEmpty() -> "✓ $done" to GOOD
            changed && item.often && !pick.off && pick.tab != 1 -> "자주 쓰니 F1 탭에 두면 더 빨라요." to TIP
            item.spot != null && p.key(item.spot).let { it != Key.NONE && it.slot == null } -> "현재 설정: ${p.key(item.spot).label}" to SOFT
            else -> "현재 설정: ${item.saved(p)}" to SOFT
        }
        col.addView(text(msg, 16f, color, bold = color != SOFT), gap(4))
        // ① 탭
        col.addView(text("① ${item.label}${objectMark(item.label)} 넣어 둔 퀵슬롯 탭을 골라 주세요", 16f, Color.WHITE), gap(6))
        val tabs = row()
        for (t in 1..3) tabs.addView(choice("F$t", !pick.off && pick.tab == t) { choose(SlotPick(t, pick.slot)); openGameTab(t, root) }, cell())
        if (item.canOff) tabs.addView(choice("안 씀", pick.off) { choose(pick.copy(off = true)) }, cell())
        col.addView(tabs, gap(3))
        // ② 칸 — 게임 퀵슬롯과 같은 모양 (위 F5~F8, 아래 F9~F12)
        col.addView(text("② 단축키를 골라 주세요 (게임 퀵슬롯과 같은 자리)", 16f, Color.WHITE), gap(6))
        slotViews.clear()
        for (r in 0..1) {
            val line = row()
            for (c in 0..3) { val k = 5 + r * 4 + c; line.addView(slotButton(k, !pick.off && pick.slot == k), cell()) }
            col.addView(line, gap(3))
        }
        show(col, listOf(
            Btn(if (clash != null && warned) "그대로 저장" else "저장", GOOD_BG) { save(item) },
            Btn("건너뛰기", GRAY_BG) { done = ""; next() },
            Btn("종료", RED_BG) { close() }))
        shootSoon(0)
    }

    private fun choose(c: SlotPick) { pick = c; warned = false; done = ""; showItem() }

    private fun save(item: KeyItem) {
        val p = Prefs(svc)
        if (!pick.off && pick.slot == null) { warned = true; showItem(); return }
        if (item.clash(p, pick) != null && !warned) { warned = true; showItem(); return }
        item.save(p, pick)
        DLog.i("[키설정] ${item.label} = $pick")
        done = "저장 완료: ${item.label} $pick"
        if (item == KeyItem.DEBUFF && !pick.off) showCurse() else next()
    }

    /** 리무브 키를 저장하면 이어서: 커스에 걸렸을 때 할 일 (설정 [디버프]와 같은 값 — Doo 12/24). 누르면 바로 저장 → 다음 */
    private fun showCurse() {
        val p = Prefs(svc)
        slotViews.clear()
        val col = column()
        col.addView(text("커스에 걸리면 어떻게 할까요?", 23f, Color.WHITE, bold = true))
        col.addView(text("✓ $done", 16f, GOOD, bold = true), gap(6))
        if (!p.debuffOn) col.addView(text("지금은 디버프 감지가 꺼져 있어요. 설정 [디버프]에서 켜 주세요.", 16f, WARN, bold = true), gap(6))
        for ((mode, label, help) in listOf(
            Triple(1, "텔레포트 후 리무브", "자리를 옮겨 리무브를 쓰고 계속 사냥해요. 안 풀리면 귀환해요."),
            Triple(0, "귀환", "바로 마을로 가요. 리무브는 쓰지 않아요."))) {
            col.addView(choice(label, p.debuffMode == mode) {
                p.debuffMode = mode
                DLog.i("[키설정] 커스에 걸리면 = $label")
                done = "저장 완료: 커스에 걸리면 $label"
                next()
            }, gap(12))
            col.addView(text(help, 15f, SOFT), gap(4))
        }
        show(col, listOf(Btn("건너뛰기", GRAY_BG) { done = ""; next() }, Btn("종료", RED_BG) { close() }))
    }

    // ---------- 전체 목록 ----------
    private fun showList() {
        val p = Prefs(svc)
        val col = column()
        col.addView(text("설정 완료! 고칠 항목을 눌러 주세요", 21f, Color.WHITE, bold = true))
        for (pair in KeyItem.values().toList().chunked(3)) {
            val line = row()
            for (item in pair) line.addView(LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                background = round(0xFF2B3647.toInt()); setPadding(px(10), px(3), px(10), px(3))
                addView(text(item.label, 15f, SOFT))
                val c = item.saved(p)
                val other = item.spot?.let { p.key(it) }?.takeIf { it != Key.NONE && it.slot == null }
                addView(text(other?.label ?: "$c", 18f, if (item.clash(p, c) != null) WARN else Color.WHITE, bold = true))
                contentDescription = "고치기 ${item.label}"
                setOnClickListener { fixing = true; done = ""; go(item.ordinal) }
            }, cell())
            col.addView(line, gap(5))
        }
        if (KeyItem.values().any { it.clash(p, it.saved(p)) != null })
            col.addView(text("노란색은 칸이 겹친 항목이에요.", 15f, WARN), gap(4))
        show(col, listOf(Btn("처음부터 다시", GRAY_BG) { done = ""; go(0) }, Btn("완료", GOOD_BG) { close() }))
    }

    // ---------- 게임의 퀵슬롯 ----------
    /** 게임의 퀵슬롯 탭을 열어 줌 (버튼 자리를 모르거나 팝업이 가리면 안 누름) */
    private fun openGameTab(t: Int, over: View?) {
        val (fx, fy) = Prefs(svc).keyPos(fKey(t)) ?: return
        val scr = Util.screenSize(svc); val x = fx * scr.x; val y = fy * scr.y
        if (root != null && over != null) {
            val at = IntArray(2); over.getLocationOnScreen(at)
            if (Rect(at[0], at[1], at[0] + over.width, at[1] + over.height).contains(x.toInt(), y.toInt())) return
        }
        svc.tap(x, y)
        shootSoon(600)
    }

    private val shoot = Runnable {
        if (!isOpen || !CaptureService.active || svc.front.hidesBar) return@Runnable
        for ((k, v) in slotViews) Vision.cropSlot(k)?.let { v.setImageBitmap(it); v.visibility = View.VISIBLE }
    }
    private fun shootSoon(ms: Long) {
        CaptureService.wantAt = SystemClock.uptimeMillis() + ms / 2
        svc.h.removeCallbacks(shoot); svc.h.postDelayed(shoot, ms)
    }

    // ---------- 모양 ----------
    private class Btn(val label: String, val color: Int, val run: () -> Unit)

    private fun column() = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14), px(8), px(14), px(4)) }
    private fun row() = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun cell() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = px(3); rightMargin = px(3) }
    private fun gap(v: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(v) }
    private fun round(color: Int, stroke: Int = 0) = GradientDrawable().apply { setColor(color); cornerRadius = 10 * dp; if (stroke != 0) setStroke(px(3), stroke) }
    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(svc).apply { text = s; textSize = size; setTextColor(color); includeFontPadding = false; if (bold) typeface = Typeface.DEFAULT_BOLD }

    private fun choice(label: String, on: Boolean, run: () -> Unit) = text(if (on) "✓ $label" else label, 20f, Color.WHITE, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = fit(46)
        background = round(if (on) ON_BG else 0xFF2B3647.toInt(), if (on) Color.WHITE else 0)
        contentDescription = label
        setOnClickListener { run() }
    }

    private fun slotButton(k: Int, on: Boolean) = row().apply {
        gravity = Gravity.CENTER; minimumHeight = fit(50)
        background = round(if (on) ON_BG else 0xFF2B3647.toInt(), if (on) Color.WHITE else 0)
        val pic = ImageView(svc).apply { visibility = View.GONE }
        slotViews[k] = pic
        addView(pic, LinearLayout.LayoutParams(px(38), px(38)).apply { rightMargin = px(6) })
        addView(text(if (on) "✓ F$k" else "F$k", 19f, Color.WHITE, bold = true))
        contentDescription = "F$k"
        setOnClickListener { choose(SlotPick(pick.tab, k)) }
    }

    /** 가운데는 화면이 작으면 넘겨 보고, 아래 버튼은 늘 보이게 */
    @SuppressLint("SetTextI18n")
    private fun show(body: LinearLayout, buttons: List<Btn>) {
        val r = root ?: return
        val all = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        all.addView(ScrollView(svc).apply { addView(body); isFillViewport = false }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val bar = row().apply { setPadding(px(11), px(4), px(11), px(8)) }
        for (b in buttons) bar.addView(text(b.label, 21f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER; minHeight = fit(52); background = round(b.color); contentDescription = b.label
            setOnClickListener { b.run() }
        }, cell())
        all.addView(bar)
        r.removeAllViews(); r.addView(all)
    }

    /** 을/를 (괄호는 빼고 앞말의 받침으로) */
    private fun objectMark(s: String): String {
        val c = s.substringBefore(" (").last()
        return if (c in '가'..'힣' && (c - '가') % 28 != 0) "을" else "를"
    }

    private companion object {
        val SOFT = 0xFFC9D3E0.toInt(); val WARN = 0xFFFFD43B.toInt(); val GOOD = 0xFF69DB7C.toInt(); val TIP = 0xFF74C0FC.toInt()
        val ON_BG = App.theme.accent; val GOOD_BG = App.theme.accent; val GRAY_BG = 0xFF495057.toInt(); val RED_BG = 0xFFC92A2A.toInt()
    }
}

/** 와/과 (앞말의 받침으로) */
fun withMark(s: String?): String = s?.lastOrNull().let { if (it != null && it in '가'..'힣' && (it - '가') % 28 != 0) "과" else "와" }
