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
 * [spot] = 누르는 행동 (null = 누르지 않고 개수만 셈), [stock] = 개수를 세는 물건, [buy] = '안 씀'이면 같이 끌 구매, [pic] = 그림 ([itemPic])
 */
enum class KeyItem(val label: String, val spot: Spot?, val stock: Stock?, val buy: Spot?, val pic: Icon, val help: String, val canOff: Boolean = true, val often: Boolean = false) {
    TELE("축순", Spot.TELEPORT, Stock.TELE, null, Icon.TELE, "사냥터로 이동해요. 개수도 확인해요.", canOff = false),
    TALK("말하는 두루마리", Spot.TALK_SCROLL, null, null, Icon.TALK, "마을과 상점으로 이동해요.", canOff = false),
    RET("귀환 주문서", null, Stock.RET, Spot.BUY_RET, Icon.RET, "개수를 확인하고 자동으로 구매해요."),
    TP("순간이동", Spot.TELE, Stock.TP, Spot.BUY_TP, Icon.TP, "사냥 중 자리를 옮겨요. 개수도 확인해요.", often = true),
    ARROW("화살", null, Stock.ARROW, null, Icon.ARROW, "개수만 확인해요.", canOff = false, often = true),
    RED("체력 회복제", null, Stock.RED, Spot.BUY_RED, Icon.RED, "개수를 확인하고 자동으로 구매해요. 누르지는 않아요."),
    HEAL("힐", Spot.HEAL, null, null, Icon.HEAL, "HP가 줄면 써요.", often = true),
    WHET("숫돌", Spot.WHET, null, null, Icon.WHET, "손상된 무기를 수리해요."),
    PARTY("파티 초대", Spot.PARTY, null, null, Icon.PARTY, "출발 전 어스를 받을 때 써요."),
    SOUL("소울", Spot.SOUL, null, null, Icon.SOUL, "MP를 회복해요. 없으면 [안 씀]을 골라 주세요."),
    GHEAL("익힐", Spot.GHEAL, null, null, Icon.EXTRA, "소울과 함께 쓰는 힐이에요. 없으면 [안 씀]을 골라 주세요."),
    DEBUFF("리무브", Spot.DEBUFF_FIX, null, null, Icon.REMOVE, "커스 같은 나쁜 마법을 풀어요. 없으면 [안 씀]을 골라 주세요.");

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

/** 물건·마법 그림 (assets/items). 공식 사전의 아이콘 그대로, 사전에 없는 축순·말하는 두루마리·파티 초대만 따로 만듦 (Doo 12/24) */
fun itemPic(ctx: android.content.Context, i: Icon): android.graphics.Bitmap? =
    runCatching { ctx.assets.open("items/$i.png").use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull()

/**
 * 플로팅 바 [키설정] 팝업 (Doo 12/23): 물건·기능을 하나씩 큰 글씨로 물어보고 [저장]·[건너뛰기] → 다음, [종료] → 닫기.
 * 마지막에 전체 목록을 보여 주고, 줄을 누르면 그것만 다시 고침.
 * 화면 녹화 중이면 먼저 F1~F3 탭을 열어 보고, 정한 칸에 다른 것이 들어 있으면 빨간색, 확실하지 않으면 노란색으로 보여 줌 (Doo 12/24, [SlotEye]).
 * 게임 오른쪽 아래의 퀵슬롯을 보면서 고를 수 있게 왼쪽에 띄우고, 탭을 고르면 게임의 탭도 같이 열어 줌. 화면 녹화 중이면 칸 그림도 보여 줌.
 */
class KeySetup(private val svc: TapService) {
    private val wm get() = svc.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
    private val dp = svc.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    /** 화면 높이가 작은 폰(360dp)에서도 한 화면에 다 보이게 버튼 높이를 줄임 */
    private fun fit(v: Int) = px(if (small) v - 8 else v)
    private val small get() = Util.screenSize(svc).y / dp < 400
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
    /** [고칠 것만 보기]로 볼 남은 항목 */
    private var todo = emptyList<Int>()
    /** 탭마다 들어 있는 것 (본 탭만) */
    private val boards = HashMap<Int, Board>()
    /** 지금 게임 화면의 퀵슬롯을 읽음 (시험에서 바꿔 넣음) */
    internal var look: () -> Board? = { Vision.board(svc) }
    internal var canLook: () -> Boolean = { CaptureService.active && !svc.front.hidesBar }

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
        done = ""; fixing = false; todo = emptyList(); boards.clear(); slotViews.clear()
        if (canLook()) scan() else go(0)
    }

    fun close() {
        val r = root ?: return
        root = null
        svc.h.removeCallbacks(shoot); scanning = 0; wantTab = 0; tabMsg = ""
        runCatching { wm.removeView(r) }
        svc.setBarHidden(false)
        if (!svc.hunter.running) openGameTab(1, r)   // 평소처럼 F1 탭으로
        DLog.i("[키설정] 닫기: " + KeyItem.values().joinToString(" · ") { "${it.label} ${it.saved(Prefs(svc))}" })
    }

    private fun go(n: Int) {
        at = n; warned = false; tabMsg = ""; wantTab = 0
        if (n >= KeyItem.values().size) { fixing = false; showList(); return }
        pick = KeyItem.values()[n].saved(Prefs(svc))
        showItem()
        root?.let { r -> r.post { if (root === r && !pick.off) openGameTab(pick.tab, r) } }
    }
    private fun next() {
        if (todo.isNotEmpty()) { val n = todo.first(); todo = todo.drop(1); go(n); return }
        go(if (fixing) KeyItem.values().size else at + 1)
    }

    // ---------- 정한 칸이 맞는지 ----------
    /** 표시: [bad] = 틀림(빨강), 아니면 확인 필요(노랑). [fix] = 그 물건이 실제로 있는 칸 */
    private data class Mark(val bad: Boolean, val why: String, val fix: SlotPick?)

    /** [c] 칸에 두는 것이 맞는지. 맞거나 볼 수 없으면 null */
    private fun mark(item: KeyItem, c: SlotPick): Mark? {
        val slot = c.slot
        if (c.off || slot == null) return null
        // 다른 단축키는 찾았는데 이것만 못 찾음 (한 번도 [키찾기]를 안 했으면 말하지 않음)
        val p = Prefs(svc)
        val noKey = if (item.spot != null && p.keyPos(fKey(slot)) == null && (5..12).any { p.keyPos(fKey(it)) != null })
            Mark(false, "F$slot 단축키를 퍼플 화면에서 못 찾았어요. [키찾기]를 눌러 주세요.", null) else null
        val seen = boards[c.tab]?.get(slot) ?: return noKey
        val fit = Want.of(item).check(seen)
        if (fit == Fit.OK) return noKey
        val fix = found(item)
        val at = fix?.let { "${item.label}${topicMark(item.label)} ${it}에 있어요." }
        val here = when {
            seen.empty -> if (fit == Fit.WRONG) "빈 칸이에요." else "빈 칸이에요. 다 썼는지 확인해 주세요."
            fit == Fit.UNSURE -> "${item.label}${subjectMark(item.label)} 맞는지 확인해 주세요."
            else -> seen.icon?.label.let { n -> if (n == null) "다른 물건이 있어요." else "'$n'${subjectMark(n)} 있어요." }
        }
        // 다른 칸에서 그 물건을 찾았으면 이 칸이 아닌 것이 분명함
        return Mark(fit == Fit.WRONG || (seen.empty && seen.surelyEmpty && fix != null), if (at != null) "F$slot: $here $at" else "F$slot: $here", fix)
    }

    /** 그 물건이 확실히 보이는 칸이 하나뿐이면 그 칸 (힐처럼 여러 가지가 맞으면 앞에 적은 것부터) */
    private fun found(item: KeyItem): SlotPick? = Want.of(item).fits.firstNotNullOfOrNull { w ->
        boards.values.flatMap { b -> (5..12).filter { b[it].icon == w }.map { SlotPick(b.tab, it) } }.singleOrNull()
    }

    /** [c] 를 쓰는 다른 항목이 없거나, 있어도 그 항목이 틀린 것이라 곧 고칠 칸 */
    private fun free(item: KeyItem, c: SlotPick): Boolean {
        val p = Prefs(svc)
        return KeyItem.values().none { o -> o != item && o.saved(p).let { !it.off && it.tab == c.tab && it.slot == c.slot && mark(o, it)?.bad != true } }
    }

    private fun marks(p: Prefs) = KeyItem.values().mapNotNull { i -> i.saved(p).let { c -> (if (i.clash(p, c) != null) Mark(true, "", null) else mark(i, c))?.let { m -> i to m } } }.toMap()

    /** 보고 있는 탭 (0 = 안 보는 중) */
    private var scanning = 0

    /** F1~F3 탭을 차례로 열어 들어 있는 것을 봄 → 전체 목록 */
    private fun scan() {
        refound = false
        val col = column()
        col.addView(text("지금 키가 맞는지 보고 있어요", 23f, Color.WHITE, bold = true))
        col.addView(text("퀵슬롯 F1~F3 탭을 차례로 열어 볼게요.", 16f, SOFT), gap(8))
        show(col, listOf(Btn("건너뛰기", GRAY_BG) { scanning = 0; go(0) }, Btn("종료", RED_BG) { close() }))
        scanTab(1)
    }
    private fun scanTab(t: Int) {
        scanning = t
        if (t > 3) { scanned(); return }
        pressTab(t, root)
        scanLook(t, 3, 700)
    }
    private fun scanLook(t: Int, tries: Int, wait: Long) {
        CaptureService.wantAt = SystemClock.uptimeMillis() + wait / 2
        svc.h.postDelayed({
            if (isOpen && scanning == t) read { b ->
                if (!isOpen || scanning != t) return@read
                if (b != null && b.tab == t) {
                    keep(b)
                    // 비어 보이는 칸을 쓰고 있으면 한 번 더 (재사용 대기로 어두운 것일 수 있음)
                    val p = Prefs(svc)
                    val again = KeyItem.values().any { i -> i.saved(p).let { c -> !c.off && c.tab == t && c.slot != null && boards[t]!![c.slot].let { it.empty && !it.surelyEmpty } } }
                    if (again && tries > 1) scanLook(t, tries - 1, 1100) else scanTab(t + 1)
                } else if (tries > 1) scanLook(t, tries - 1, 500)
                else if (b != null && !refound) { refound = true; refind { if (isOpen && scanning == t) scanTab(t) } }
                else { DLog.i("[키설정] F$t 탭을 못 봄 (보이는 탭 ${b?.tab ?: "모름"})"); scanTab(t + 1) }
            }
        }, wait)
    }
    private fun scanned() {
        scanning = 0
        boards.values.sortedBy { it.tab }.forEach { DLog.i("[키설정] $it") }
        val p = Prefs(svc)
        marks(p).forEach { (i, m) -> DLog.i("[키설정] ${if (m.bad) "틀림" else "확인 필요"} ${i.label} ${i.saved(p)} ${m.why}") }
        if (boards.isEmpty()) go(0) else { fixing = false; at = KeyItem.values().size; showList(first = true) }
    }

    private fun keep(b: Board) { boards[b.tab] = b.after(boards[b.tab]) }
    internal var background: (() -> Unit) -> Unit = { Thread(it).start() }
    /** 화면 읽기는 다른 스레드에서, [then] 은 화면 스레드에서 */
    private fun read(then: (Board?) -> Unit) = background { val b = runCatching(look).getOrNull(); svc.h.post { then(b) } }

    // ---------- 한 가지씩 묻기 ----------
    private val slotViews = LinkedHashMap<Int, ImageView>()

    private fun showItem() {
        val item = KeyItem.values()[at]; val p = Prefs(svc)
        val col = column()
        // 이름 · 순서
        val head = row()
        itemPic(svc, item.pic)?.let { b -> head.addView(ImageView(svc).apply { setImageBitmap(b) }, LinearLayout.LayoutParams(fit(52), fit(52)).apply { rightMargin = px(10) }) }
        head.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("${item.label}  (${at + 1} / ${KeyItem.values().size})", 23f, Color.WHITE, bold = true))
            addView(text(item.help, 15f, SOFT))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(head)
        // 안내 한 줄: 경고 > 방금 저장한 것 > 지금 저장된 칸
        val clash = item.clash(p, pick)
        val changed = pick != item.saved(p)
        val mark = mark(item, pick)?.takeIf { clash == null || (it.bad && it.fix != null) }
        val (msg, color) = when {
            warned && pick.slot == null && !pick.off -> "단축키를 골라 주세요." to WARN
            clash != null && mark == null -> "'$clash'${withMark(clash)} 겹치는 칸이에요. 다시 골라 주세요." to BAD
            mark != null -> mark.why to if (mark.bad) BAD else WARN
            tabMsg.isNotEmpty() -> tabMsg to WARN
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
            for (c in 0..3) { val k = 5 + r * 4 + c; line.addView(slotButton(k, !pick.off && pick.slot == k, if (pick.slot != k || pick.off) 0 else if (clash != null || mark?.bad == true) BAD else if (mark != null) WARN else 0), cell()) }
            col.addView(line, gap(3))
        }
        val fix = mark?.fix?.takeIf { !changed && free(item, it) }
        show(col, listOf(
            if (fix != null) Btn("${if (fix.tab == pick.tab) "" else "F${fix.tab} 탭 "}F${fix.slot}${toMark(fix.slot!!)} 바꾸기", GOOD_BG) { pick = fix; warned = true; save(item) }
            else Btn(if (clash != null && warned) "그대로 저장" else "저장", GOOD_BG) { save(item) },
            Btn("건너뛰기", GRAY_BG) { done = ""; next() },
            Btn("종료", RED_BG) { close() }))
        shown = mark?.toString()
        shootSoon(0)
    }
    /** 게임 탭을 못 열었을 때의 안내 (다시 고르거나 넘어가면 지움) */
    private var tabMsg = ""
    /** 화면에 보여 준 표시 (다시 읽어서 달라졌을 때만 새로 그림) */
    private var shown: String? = null

    private fun choose(c: SlotPick) { pick = c; warned = false; done = ""; tabMsg = ""; showItem() }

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
    private fun showList(first: Boolean = false) {
        val p = Prefs(svc)
        val col = column()
        slotViews.clear()
        val marks = marks(p); val bad = marks.values.count { it.bad }
        col.addView(text(when {
            bad > 0 -> "빨간 칸 ${bad}개를 고쳐 주세요"
            marks.isNotEmpty() -> "노란 칸 ${marks.size}개를 확인해 주세요"
            first -> if (boards.size == 3) "키가 모두 맞아요!" else "본 칸은 모두 맞아요!"
            else -> "설정 완료! 고칠 항목을 눌러 주세요"
        }, 21f, if (bad > 0) BAD else if (marks.isNotEmpty()) WARN else Color.WHITE, bold = true))
        for (pair in KeyItem.values().toList().chunked(3)) {
            val line = row()
            for (item in pair) line.addView(LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                val m = marks[item]
                background = round(0xFF2B3647.toInt(), if (m == null) 0 else if (m.bad) BAD else WARN); (if (small) 6 else 10).let { setPadding(px(it), px(3), px(it), px(3)) }
                itemPic(svc, item.pic)?.let { b -> addView(ImageView(svc).apply { setImageBitmap(b) }, LinearLayout.LayoutParams(fit(32), fit(32)).apply { rightMargin = px(if (small) 5 else 8) }) }
                val words = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; addView(text(item.label, 15f, SOFT)) }
                addView(words)
                val c = item.saved(p)
                val other = item.spot?.let { p.key(it) }?.takeIf { it != Key.NONE && it.slot == null }
                words.addView(text(other?.label ?: "$c", 18f, if (m == null) Color.WHITE else if (m.bad) BAD else WARN, bold = true))
                contentDescription = "고치기 ${item.label}"
                setOnClickListener { fixing = true; done = ""; todo = emptyList(); go(item.ordinal) }
            }, cell())
            col.addView(line, gap(5))
        }
        val notes = listOfNotNull(if (bad > 0) "빨간색: 틀렸거나 겹친 칸" else null, if (marks.size > bad) "노란색: 확인이 필요한 칸" else null)
        if (notes.isNotEmpty() && !small) col.addView(text(notes.joinToString("  ·  "), 15f, SOFT), gap(4))
        val rest = Btn(if (first) "하나씩 보기" else "처음부터 다시", GRAY_BG) { done = ""; todo = emptyList(); go(0) }
        // 틀린 것부터, 그다음 확인이 필요한 것
        val list = marks.entries.sortedBy { !it.value.bad }.map { it.key.ordinal }
        show(col, if (list.isEmpty()) listOf(rest, Btn("완료", GOOD_BG) { close() })
            else listOf(Btn("고칠 것만 보기", GOOD_BG) { done = ""; fixing = true; todo = list; next() }, rest, Btn("완료", GRAY_BG) { close() }))
    }

    // ---------- 게임의 퀵슬롯 ----------
    /** 지금 열려고 하는 게임 탭 (0 = 없음). 그 사이 다른 탭을 고르면 앞의 확인은 그만둠 */
    private var wantTab = 0
    /** 탭을 차례로 보는 동안 버튼 자리를 이미 한 번 다시 찾음 */
    private var refound = false
    /** 퍼플 버튼 자리를 지금 화면에서 다시 읽음 (시험에서 바꿔 넣음) */
    internal var locate: () -> Map<Key, Hit> = { svc.locateTabButtons() }

    /** 저장된 자리의 F[t] 버튼을 누름. 자리를 모르거나 팝업이 가리면 안 누르고 false */
    private fun pressTab(t: Int, over: View?): Boolean {
        val (fx, fy) = Prefs(svc).keyPos(fKey(t)) ?: return false
        val scr = Util.screenSize(svc); val x = fx * scr.x; val y = fy * scr.y
        if (root != null && over != null && inside(over, x, y)) return false
        svc.tap(x, y)
        shootSoon(600)
        return true
    }
    private fun inside(v: View, x: Float, y: Float): Boolean {
        val at = IntArray(2); v.getLocationOnScreen(at)
        return Rect(at[0], at[1], at[0] + v.width, at[1] + v.height).contains(x.toInt(), y.toInt())
    }

    /**
     * 게임의 퀵슬롯 탭을 열고, 화면이 보이면 정말 열렸는지 확인함.
     * 안 열렸으면 버튼 자리를 다시 찾아 한 번 더 누르고, 그래도 안 되면 알려 줌 (F1~F3 을 골라도 게임 탭이 그대로 — Doo 12/29)
     */
    private fun openGameTab(t: Int, over: View?) {
        val pressed = pressTab(t, over)
        if (over == null || root !== over) return   // 닫는 중에는 누르기만
        wantTab = t
        if (pressed) checkTab(t, over, 2) { again(t, over) } else again(t, over)
    }
    private fun again(t: Int, over: View) = refind {
        if (root !== over || wantTab != t) return@refind
        if (pressTab(t, over)) checkTab(t, over, 2) { tabFailed(t, "게임의 F$t 탭이 안 열렸어요. 퍼플의 F$t 버튼을 직접 눌러 주세요.") }
        else if (Prefs(svc).keyPos(fKey(t)) == null) tabFailed(t, "퍼플의 F$t 버튼을 못 찾았어요. [종료] 후 [키찾기]를 눌러 주세요.")
        else tabFailed(t, "이 창이 퍼플의 F$t 버튼을 가려서 못 눌렀어요.")
    }
    /** F[t] 탭이 열렸는지 봄. 다른 탭이 분명히 보일 때만 [fail] (화면을 못 읽으면 넘어감) */
    private fun checkTab(t: Int, over: View, tries: Int, fail: () -> Unit) {
        if (!canLook()) return
        CaptureService.wantAt = SystemClock.uptimeMillis() + 350
        svc.h.postDelayed({
            if (root === over && wantTab == t && canLook()) read { b ->
                if (root !== over || wantTab != t) return@read
                if (b == null || b.tab == t) wantTab = 0
                else if (tries > 1) checkTab(t, over, tries - 1, fail)
                else fail()
            }
        }, 700)
    }
    private fun tabFailed(t: Int, msg: String) {
        DLog.i("[키설정] F$t 탭 못 엶: $msg")
        wantTab = 0
        if (at < KeyItem.values().size && slotViews.isNotEmpty()) { tabMsg = msg; showItem() }
    }
    /** 퍼플 버튼 자리를 다시 읽어 저장. 이 창 안에서 찾은 것(창의 F1~F12 글자)은 버림 */
    private fun refind(then: () -> Unit) = background {
        val found = runCatching(locate).getOrDefault(emptyMap())
        svc.h.post {
            val r = root ?: return@post
            val scr = Util.screenSize(svc)
            val good = found.filterValues { !inside(r, it.x, it.y) }
            if (good.isNotEmpty()) Prefs(svc).saveKeyPos(good.mapValues { (_, hh) -> hh.x / scr.x to hh.y / scr.y })
            DLog.i("[키설정] 퍼플 버튼 자리 다시 찾음: " + good.entries.joinToString(" ") { (k, hh) -> "%s@(%.0f,%.0f)".format(k.label, hh.x, hh.y) })
            then()
        }
    }

    private val shoot = Runnable {
        if (!isOpen || !canLook()) return@Runnable
        for ((k, v) in slotViews) if (!drawn(k, v)) Vision.cropSlot(k)?.let { v.setImageBitmap(it); v.visibility = View.VISIBLE }
        // 보는 동안 게임에서 물건을 옮겼을 수 있음 → 다시 읽고, 표시가 달라졌을 때만 새로 그림
        if (slotViews.isNotEmpty() && boards.isNotEmpty()) read { b ->
            if (!isOpen || b == null) return@read
            keep(b)
            val item = KeyItem.values().getOrNull(at) ?: return@read
            if (slotViews.isEmpty() || b.tab != pick.tab) return@read
            for ((k, v) in slotViews) drawn(k, v)
            if (mark(item, pick)?.takeIf { item.clash(Prefs(svc), pick) == null || (it.bad && it.fix != null) }?.toString() != shown) showItem()
            else if (pick.slot?.let { boards[b.tab]!![it] }?.let { it.empty && !it.surelyEmpty } == true) shootSoon(1100)
        }
    }
    /** 알아본 물건이면 공식 사전 그림으로 보여 줌. 모르는 물건만 게임 화면 그대로 */
    private fun drawn(k: Int, v: ImageView): Boolean {
        val b = boards[pick.tab]?.get(k)?.icon?.let { itemPic(svc, it) } ?: return false
        v.setImageBitmap(b); v.visibility = View.VISIBLE
        return true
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

    private fun slotButton(k: Int, on: Boolean, line: Int) = row().apply {
        gravity = Gravity.CENTER; minimumHeight = fit(50)
        background = round(if (on) ON_BG else 0xFF2B3647.toInt(), if (line != 0) line else if (on) Color.WHITE else 0)
        val pic = ImageView(svc).apply { visibility = View.GONE }
        slotViews[k] = pic; drawn(k, pic)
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
    private fun closed(s: String) = s.last().let { it in '가'..'힣' && (it - '가') % 28 != 0 }
    private fun subjectMark(s: String) = if (closed(s)) "이" else "가"
    private fun topicMark(s: String) = if (closed(s)) "은" else "는"
    /** 숫자 뒤 으로/로 (육·십만 '으로') */
    private fun toMark(n: Int) = if (n == 6 || n == 10) "으로" else "로"

    private companion object {
        val SOFT = 0xFFC9D3E0.toInt(); val WARN = 0xFFFFD43B.toInt(); val BAD = 0xFFFF6B6B.toInt(); val GOOD = 0xFF69DB7C.toInt(); val TIP = 0xFF74C0FC.toInt()
        val ON_BG = App.theme.accent; val GOOD_BG = App.theme.accent; val GRAY_BG = 0xFF495057.toInt(); val RED_BG = 0xFFC92A2A.toInt()
    }
}

/** 와/과 (앞말의 받침으로) */
fun withMark(s: String?): String = s?.lastOrNull().let { if (it != null && it in '가'..'힣' && (it - '가') % 28 != 0) "과" else "와" }
