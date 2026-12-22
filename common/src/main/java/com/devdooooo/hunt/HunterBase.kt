package com.devdooooo.hunt

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 사냥을 멈춰야 하는 상황 (msg = 사용자에게 보여줄 이유).
 * fatal = 다시 시도해도 소용없음 (사망·연결 끊김) → 바로 멈추고 알림
 */
class Stop(val msg: String, val done: Boolean = false, val fatal: Boolean = false) : Exception(msg)

/** 오렌 설벽에서 맞아서 피신해야 함 */
class Danger(val hp: Int) : Exception("HP $hp%")

/**
 * 두 앱의 사냥 진행이 같이 쓰는 부분: 화면 확인·기다리기, 상점(비우스) 개수 입력.
 * 사냥 순서는 앱 폴더의 Hunter.kt 에 있음.
 */
abstract class HunterBase(protected val svc: TapService) {
    /** 기다리기 (그동안 사망·끊김·피격을 확인하고, 퍼플을 벗어나 있으면 멈춤) */
    protected abstract suspend fun pause(ms: Long)
    /** 상점 개수 입력 결과를 기록 */
    protected abstract fun noteQty(failed: Boolean, msg: String)

    var turn = 0; protected set
    var status = "대기"; private set
    protected var keys: Map<Key, Hit> = emptyMap()
    protected val p get() = Prefs(svc)
    protected fun realNow() = SystemClock.uptimeMillis()

    /** 퍼플을 벗어나 있던 시간은 빼고 가는 시계 → 돌아왔을 때 기다리던 단계가 시간 초과로 실패하지 않음 */
    protected fun now() = realNow() - awayMs

    @Volatile protected var awayMs = 0L

    protected fun setStatus(s: String) {
        if (s != status && !s.contains("사냥 · MP") && !s.contains("MP 회복 ")) { DLog.i("▶ $s"); DLog.step(s) }
        status = s
        svc.onStatus()
    }

    // ---------- 도우미 ----------
    protected suspend fun read(): Reading {
        val end = now() + 3000
        while (now() < end) {
            CaptureService.reading?.let { return it }
            pause(200)
        }
        throw Stop("화면을 읽지 못했어요 — 퍼플 게임 화면(가로)에서 실행하세요")
    }

    protected suspend fun find(name: String): Hit? = withContext(Dispatchers.Default) { Vision.find(svc, name) }

    // ---------- 상점 개수 입력 (비우스) ----------
    protected val POLL = 150L

    /**
     * 행동 → 화면 확인. [timeout] 안에 [ok]가 맞으면 바로 true (기다리지 않고 진행).
     * 안 맞으면 행동을 다시 (최대 [tries]번). 그래도 안 되면 로그·화면 저장 후 false → 부른 쪽에서 건너뛰거나 멈춤
     */
    protected suspend fun actUntil(what: String, timeout: Long, tries: Int = 3, act: suspend (Int) -> Unit, ok: suspend () -> Boolean): Boolean {
        for (n in 1..tries) {
            act(n)
            val end = now() + timeout
            while (true) { if (ok()) return true; if (now() >= end) break; pause(POLL) }
            DLog.i("  $what — ${timeout}ms 안에 화면 확인 안 됨 ($n/$tries)")
        }
        DLog.shot("noconfirm")
        return false
    }

    /**
     * 개수 칸 '0'을 가운데로 누르면 커서가 0 앞에 가서 100 → 1000 → 999 가 됨 (Doo 확인).
     * 너무 오른쪽(기준 화면 +10px)을 누르면 ▲ 버튼이 눌려서 1이 되고 키보드가 안 뜸 (v0.30.3 녹화).
     * 그래서 먼저 물건 그림을 누름 (줄이 골라지고 '0' 뒤 커서로 키보드가 뜸 → 숫자만 + 엔터면 됨, Doo 확인).
     * 키보드가 안 뜨면 '0' 글자의 오른쪽 끝(+4px)을 눌러 봄.
     * 퍼플 입력창에 넣는 방식은 아래를 차례로 시도 (칸 숫자를 읽어서 맞을 때만 Buy):
     *  0: 백스페이스 + 숫자 + 엔터   1: 숫자만 + 엔터 (0100 = 100)
     *  2: 커서가 0 앞일 때 — 끝의 0 하나 빼고 입력 (10 + 칸의 0 = 100, 개수는 10 단위로 맞춤)
     *  3: 백스페이스 + 한 글자씩 + 엔터   4: 백스페이스 + 숫자 + 보내기 버튼
     */
    protected val QTY_MODES = listOf("백스페이스 + 숫자 + 엔터", "숫자만 + 엔터", "0 앞 커서: 끝 0 빼고 + 엔터", "백스페이스 + 한 글자씩 + 엔터", "백스페이스 + 숫자 + 보내기 버튼")

    /** 개수 칸에서 누를 자리: 칸 가운데('0')에서 오른쪽으로 기준 화면 [off]px (▲ 버튼은 22px 오른쪽, +10은 ▲가 눌림) */
    protected fun qtyTapX(cx: Float, rowH: Float, tplH: Float, off: Float = 4f) = cx + off * (rowH / tplH)

    /** 이번에 시도할 순서: 마지막으로 맞게 들어간 방식부터 */
    protected fun qtyModeOrder(): List<Int> = (listOf(p.qtyMode) + QTY_MODES.indices).filter { it in QTY_MODES.indices }.distinct()

    /** 방식 2(끝 0 빼고)는 10 단위만 됨 → 실제로 칸에 들어갈 개수 */
    protected fun qtyFor(want: Int, mode: Int) = if (mode == 2) ((want + 5) / 10 * 10).coerceIn(10, 990) else want

    /**
     * 개수 칸을 눌러서 퍼플 키보드(입력칸)를 엶. '0' 오른쪽 끝을 누르고, 안 열리면 조금씩 왼쪽을 다시 누름.
     * ▲가 눌려 칸이 1 이 되면 false (부른 쪽에서 취소하고 다시)
     */
    protected suspend fun openQty(cx: Float, cy: Float, rowH: Float, tplH: Float): Boolean {
        val k = rowH / tplH
        // 1순위: 그 줄의 물건 그림을 누름 → 줄이 골라지고 커서가 '0' 뒤로 가면서 키보드가 뜸 (Doo 녹화 152921)
        //        그림 가운데 = 개수 칸에서 왼쪽 302px, 위로 21px (기준 화면)
        for (off in listOf(Float.NaN, 4f, 1f, -2f)) {
            if (off.isNaN()) svc.tap(cx - 302f * k, cy - 21f * k) else svc.tap(qtyTapX(cx, rowH, tplH, off), cy)
            val end = now() + 1800
            while (now() < end) { if (svc.editField() != null) { pause(200); return true }; pause(150) }
            CaptureService.wantAt = realNow(); pause(400)
            val got = withContext(Dispatchers.Default) { Vision.readShopQty(svc, cx, cy) }
            DLog.i("  ${if (off.isNaN()) "물건 그림" else "개수 칸 +${off}px"} 눌렀는데 키보드 안 뜸 (칸 ${got ?: "못 읽음"})")
            if (got != null && got != 0) { DLog.shot("qty_up", force = true); return false }   // ▲ 눌림
        }
        return false
    }

    protected suspend fun typeWith(text: String, mode: Int): Boolean {
        val end = now() + 3000
        while (svc.editField() == null) { if (now() > end) { DLog.i("  입력칸이 안 열림"); return false }; pause(150) }
        pause(200)
        DLog.i("  개수 입력 방식 $mode (${QTY_MODES[mode]})")
        // 백스페이스 = 글자 '\b' (게임 칸의 '0'을 지움)
        val full = when (mode) {
            1 -> text
            2 -> text.dropLast(1)
            else -> "\b" + text
        }
        if (mode == 3) {
            for (k in 1..full.length) { if (!svc.inputText(full.take(k))) return false; pause(180) }
        } else if (!svc.inputText(full)) return false
        pause(300)   // 글자가 입력칸에 반영되는 시간 (확인 기준 없음)
        if (mode == 4) { if (!svc.submitByButton()) svc.submitText() } else svc.submitText()
        keyboardGone()
        return true
    }

    /** 마지막 개수 입력 실패 이유: true = 칸에 틀린 숫자가 들어감(입력 방식 문제), false = 입력칸이 안 열리는 등 (방식과 상관없음) */
    protected var qtyWrongValue = false

    /** 비우스 구매 목록에서 개수 칸 가운데가 이 높이(기준 화면)보다 아래면 목록 끝에 잘려서 안 보임 */
    protected val BIUS_QTY_MAX_Y = 590f

    /**
     * 상점 개수 칸에 [want] 입력 ([mode] 방식) → Buy 누르기 전에 칸 숫자를 읽어서 확인.
     * 맞으면 그 방식을 기억하고 true. 다르거나(예: 100 → 999) 못 읽으면 false → 부른 쪽에서 취소하고 다음 방식으로
     */
    protected suspend fun typeQty(x: Float, y: Float, want: Int, what: String, mode: Int): Boolean {
        qtyWrongValue = false
        if (!typeWith(want.toString(), mode)) { DLog.i("  개수 입력 실패"); if (svc.editField() != null) { svc.hideKeyboard(); pause(500) }; return false }
        // 입력 뒤 칸에 게임 커서 '|'가 깜빡이며 숫자 바로 옆에 붙음 ("16|") → 커서가 보일 때 읽으면 틀림 (v0.30.5 녹화).
        // 그래서 깜빡임 한 주기 넘게 여러 번 읽고, 한 번이라도 입력한 개수로 읽히면 맞음.
        var got: Int? = null
        val seen = ArrayList<String>()
        for (i in 0 until 6) {
            CaptureService.wantAt = realNow(); pause(if (i == 0) 500 else 260)
            val g = withContext(Dispatchers.Default) { Vision.readShopQty(svc, x, y) }
            seen += (g?.toString() ?: "?")
            if (g != null) got = g
            if (g == want) break
        }
        DLog.i("  $what 개수 칸 확인: 입력 $want → 칸 ${got ?: "못 읽음"} (읽은 값 ${seen.joinToString(",")} · ${Vision.last["QTY"]}) · 방식 $mode")
        if (got == want) {
            if (p.qtyMode != mode) { p.qtyMode = mode; noteQty(false, "개수 입력은 '${QTY_MODES[mode]}' 방식이 맞음 → 앞으로 이 방식") }
            return true
        }
        qtyWrongValue = got != null   // 못 읽은 것은 입력 방식 탓이 아님 → 방식은 그대로 두고 다시
        DLog.shot("qty_wrong", force = true)
        noteQty(true, "$what 개수 칸이 ${got?.let { "${it}개" } ?: "안 읽힘"} (입력 ${want}개, '${QTY_MODES[mode]}')")
        return false
    }

    /** 보낸 뒤 키보드(입력칸)가 닫힐 때까지 (예전 0.7초 고정). 2.5초 안에 안 닫히면 직접 닫고 닫혔는지 확인 */
    protected suspend fun keyboardGone() {
        val end = now() + 2500
        while (now() < end) { if (svc.editField() == null) return; pause(POLL) }
        repeat(2) {
            svc.hideKeyboard()
            val e2 = now() + 1500
            while (now() < e2) { if (svc.editField() == null) return; pause(POLL) }
        }
        DLog.i("  키보드가 안 닫힘")
    }

    /**
     * 개수 칸을 ▲/▼로 [want]에 맞춤 (차이가 25 이하일 때만). 못 맞추면 ▼로 0까지 내림. 마지막으로 읽은 값.
     * ▲ = 칸 가운데에서 오른쪽 22px, ▼ = 왼쪽 22px (기준 화면)
     */
    protected suspend fun nudgeQty(tx: Float, ty: Float, rowH: Float, want: Int): Int? {
        suspend fun rd(): Int? { CaptureService.wantAt = realNow(); pause(350); return withContext(Dispatchers.Default) { Vision.readShopQty(svc, tx, ty) } }
        suspend fun step(up: Boolean, n: Int) { repeat(n) { svc.tap(qtyTapX(tx, rowH, 29f, if (up) 22f else -22f), ty); pause(140) } }
        if (svc.editField() != null) { svc.hideKeyboard(); pause(400) }
        var g = rd() ?: return null
        if (g == want || g == 0) return g
        for (target in listOf(want, 0)) {
            repeat(3) {
                val d = target - g
                if (d == 0) return g
                if (kotlin.math.abs(d) > 25) return@repeat
                step(d > 0, kotlin.math.abs(d))
                g = rd() ?: return null
            }
            if (g == target) return g
        }
        DLog.i("  ▲/▼로 못 맞춤 (칸 $g, 원하는 값 $want)")
        return g
    }

    /** 비우스에서 살 물건 한 줄: 기록에 쓸 목표 글 · 줄 이미지 · 개수 칸 위치 비율 · 이름 · 지금 개수 · 살 개수 */
    protected class BiusItem(val goal: String?, val tpl: String, val qx: Float, val qy: Float, val label: String, val have: Int?, val need: Int) {
        var modeIdx = 0
    }

    /** OK = 맞게 들어감, NOROW = 목록에 그 줄이 없음, BAD = 못 넣었거나 칸이 틀림·안 읽힘 (사면 안 됨) */
    protected enum class RowRes { OK, NOROW, BAD }

    /**
     * 지금 화면에서 그 줄. 이름이 목록의 이름 자리에 있는 것만 (= 거기서 잰 개수 칸이 늘 기준 화면 x 812).
     *  - 물건을 누르면 바로 아래 줄을 덮는 설명창에도 같은 이름이 나옴: 70px 왼쪽 · 77px 아래 → '줄이 움직임'으로 잘못 봄 (12/22 턴사냥 기록 652→777)
     *  - '귀환 주문서'가 '혈맹 귀환 주문서' 안에서도 잡힘: 56px 오른쪽
     */
    protected suspend fun biusRow(it: BiusItem): Hit? = withContext(Dispatchers.Default) { Vision.findAll(svc, it.tpl) }
        .filter { h -> kotlin.math.abs(Vision.toCanon(h.left + it.qx * h.w, h.top).first - BIUS_QTY_X) <= 15f }.maxByOrNull { h -> h.score }

    /** 구매 목록 개수 칸 가운데 x (기준 화면) */
    private val BIUS_QTY_X = 812f

    /**
     * Buy 전에 목록 아래 Total 이 한 개 값 × 개수인지 (목록을 새로 열어 한 물건만 넣으므로 딱 맞아야 함).
     * true = 맞음, false = 다름(다른 줄에 들어갔거나 개수가 틀림), null = 값이나 Total 을 못 읽음
     */
    protected suspend fun totalOk(price: Int?, q: Int, what: String): Boolean? {
        if (price == null || price <= 0) { DLog.i("  $what 한 개 값을 못 읽음 → Total 확인 못 함"); return null }
        var got: Int? = null
        for (i in 0 until 4) {
            CaptureService.wantAt = realNow(); pause(if (i == 0) 200 else 300)
            withContext(Dispatchers.Default) { Vision.readBuyTotal(svc) }?.let { t -> got = t }
            if (got == price * q) break
        }
        DLog.i("  $what Total 확인: $price × $q = ${price * q} → 화면 ${got ?: "못 읽음"}")
        return got?.let { it == price * q }
    }

    /** 경험치를 여러 번 읽어 같은 값이 두 번 나온 것 (최대 6번). 없으면 null */
    protected suspend fun readExpVoted(): Report.Exp? {
        val v = ArrayList<Report.Exp>()
        CaptureService.wantAt = realNow(); pause(250)   // [시간 필요] 새 화면 캡처가 들어올 간격
        for (i in 0 until 6) {
            withContext(Dispatchers.Default) { Vision.readExp(svc) }?.let { v += it }
            Report.vote(v)?.let { return it }
            pause(150)
        }
        DLog.i("  경험치 못 읽음 (${v.joinToString(", ") { it.text() }.ifEmpty { "읽은 값 없음" }} · ${Vision.last["EXP"]})")
        return null
    }

    /**
     * 그 줄의 개수 칸까지 목록 안에 다 보이는지. 목록 맨 아래(기준 화면 602)에 걸친 줄은 이름만 보이고 개수 칸이 잘려서
     * 숫자를 못 읽고, 누르면 게임이 목록을 저절로 넘겨 줄이 움직임 (v0.40.0 리포트: 순간이동 주문서 칸이 606~608)
     */
    protected fun qtyVisible(it: BiusItem, row: Hit) = Vision.toCanon(row.left, row.top + it.qy * row.h).second <= BIUS_QTY_MAX_Y

    protected suspend fun waitTpl(name: String, timeout: Long): Boolean {
        val end = now() + timeout
        while (now() < end) { if (find(name) != null) return true; pause(200) }
        return false
    }

    protected suspend fun waitHit(name: String, ms: Long): Hit? {
        val end = now() + ms
        while (true) {
            find(name)?.let { return it }
            if (now() >= end) return null
            pause(150)
        }
    }

    protected suspend fun seen(name: String) = find(name) != null

    protected suspend fun waitImage(name: String, ms: Long): Boolean {
        val end = now() + ms
        while (now() < end) { if (seen(name)) return true; pause(150) }
        return false
    }

    /** 대화창 닫기 (ESC) */
    protected suspend fun closeDialog() {
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400) }   // [시간 필요] 키 입력 간격
    }
}

/** [read] 를 [gapMs] 간격으로 읽어 두 번 이어서 같은 값(null 포함)이면 확정. [tries]번 안에 안 되면 sure = false */
class Settled<T>(val sure: Boolean, val value: T?, val seen: List<T?>)

suspend fun <T> readTwiceSame(tries: Int, gapMs: Long, wait: suspend (Long) -> Unit, read: suspend () -> T?): Settled<T> {
    val seen = ArrayList<T?>()
    for (i in 0 until tries) {
        if (i > 0) wait(gapMs)
        seen += read()
        if (i > 0 && seen[i] == seen[i - 1]) return Settled(true, seen[i], seen)
    }
    return Settled(false, null, seen)
}
