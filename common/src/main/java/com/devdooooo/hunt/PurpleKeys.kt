package com.devdooooo.hunt

import android.graphics.Rect
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * [퍼플 키 초기화] (Doo 12/24): F1~F12·Alt+G·Tab·ESC·ATS 를 게임 오른쪽 검은 곳에 놓고, 안 쓰는 버튼은 왼쪽 위에 모음.
 * 퍼플의 [초기화]는 누르지 않음 (사용자가 만든 버튼이 지워짐) → 있는 버튼은 옮기고, 없는 키만 추가. 지우는 것은 없음.
 * 여기는 순서와 자리 계산만 (폰 없이 시험). 화면을 읽고 누르는 것은 [PurpleKeyRunner].
 */
object PurpleKeys {
    /** 쓰는 버튼 (놓는 순서) */
    val USED = listOf("ESC", "TAB", "ALT+G", "ATS") + (1..12).map { "F$it" }

    /** 퍼플 [추가] 자판에서 누를 키. ATS 는 퍼플 기본 버튼이라 자판에 없음 */
    fun keysOf(name: String): List<String>? = if (name == "ATS") null else name.split("+")

    /** '게임\n종료' → '게임종료', 'Alt + G' → 'ALT+G' */
    fun norm(s: String) = s.filterNot { it.isWhitespace() }.uppercase()

    enum class Mode { GAME, MENU, EDIT, PICK }

    data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
        val cx get() = (l + r) / 2f
        val cy get() = (t + b) / 2f
        val w get() = r - l
        fun has(x: Float, y: Float) = x >= l && x < r && y >= t && y < b
        fun hits(x: Float, y: Float, half: Float) = x + half > l && x - half < r && y + half > t && y - half < b
    }
    fun Rect.box() = Box(left, top, right, bottom)

    /** 퍼플 버튼 하나. [name] = [norm] 한 이름 (그림 버튼은 "") */
    data class Btn(val name: String, val box: Box)

    /** 지금 화면. 버튼은 아래에 깔린 것부터 */
    data class View(
        val mode: Mode, val w: Int, val h: Int, val buttons: List<Btn> = emptyList(),
        /** 퍼플 메뉴를 여는 떠 있는 아이콘 */
        val icon: Box? = null,
        /** 왼쪽 위 시청자 수 */
        val viewers: Box? = null,
        /** 편집 화면의 [추가]·[확인]·[초기화] */
        val panel: List<Box> = emptyList(),
        /** 메뉴 오른쪽 위 그림 버튼 (왼쪽부터) */
        val menu: List<Box> = emptyList(),
        /** [추가]에서 고른 키 */
        val picked: String = "",
        /** 버튼이 하나도 안 보일 때 쓸 버튼 크기 */
        val unit: Float = 104f
    )

    data class Pos(val x: Float, val y: Float)
    /** 버튼 자리: 쓰는 버튼 이름 → 자리, 안 쓰는 버튼 칸들 */
    data class Plan(val used: Map<String, Pos>, val rest: List<Pos>, val size: Float, /** 옆이 아니라 위아래 검은 곳에 놓음 */ val bands: Boolean = false)

    /** 버튼은 테두리(여백 포함)의 44/52 만큼만 보임 */
    private const val SEEN = 0.44f

    /**
     * 게임(4:3) 양옆 검은 곳에 자리를 정함. 자리가 모자라면 null.
     * 버튼 크기는 기기마다 달라서 지금 떠 있는 버튼 크기([View.buttons])로 맞춤
     */
    fun plan(v: View, icon: Box? = v.icon): Plan? {
        val size = v.buttons.map { it.box.w }.filter { it > 0 }.sorted().let { if (it.isEmpty()) v.unit else it[it.size / 2].toFloat() }
        val gx = Layout.of(v.w, v.h).gx
        val n = v.buttons.size - USED.count { u -> v.buttons.any { it.name == u } }
        if (gx < SEEN * size) return bands(v, icon, size, n)
        // 아이콘 자리를 모르면(편집 화면에서 시작) 처음 자리인 오른쪽 아래를 비워 둠
        val avoid = listOfNotNull(icon ?: Box((v.w - size * 1.4f).toInt(), (v.h - size * 1.5f).toInt(), v.w, v.h), v.viewers)
        val right = cells(v.w - gx + SEEN * size, v.w - size / 2, v.h.toFloat(), size, USED.size, avoid, true, 1.2f) ?: return null
        // 안 쓰는 버튼: 왼쪽 위에 촘촘히. 아래쪽은 동작 중 로그 자리라 모자랄 때만 씀
        val left = listOf(0.55f, 0.8f, 1f).firstNotNullOfOrNull { cells(size / 2, gx - SEEN * size, v.h * it, size, n, avoid, false, 1f) } ?: return null
        return Plan(USED.zip(right).toMap(), left, size)
    }

    /** 동작 중 왼쪽 아래에 뜨는 버튼·로그의 폭 (여백이 없는 기기: 3×40 + 6 + 120dp, TapService.buildRunBar). 퍼플 버튼은 52dp */
    private const val LOG_W = 246f / 52f

    /**
     * 옆에 검은 곳이 없는 화면 (폴드 안쪽, Doo 12/24): 위아래 검은 띠에 놓음. 띠가 버튼보다 얇아 게임에 조금 걸침.
     *  - 아래: F1~F12. 왼쪽 로그 자리는 비움. [키찾기]·시작할 때의 그림 찾기는 위쪽 띠를 못 보므로 F키는 꼭 아래에 둠
     *  - 위: 오른쪽 끝부터 나머지 쓰는 버튼, 그 왼쪽에 안 쓰는 버튼. 버프 그림이 왼쪽부터 차서 오른쪽을 먼저 씀
     * 버튼 가운데가 게임 안에 들어갈 만큼 띠가 얇으면 null
     */
    private fun bands(v: View, icon: Box?, size: Float, n: Int): Plan? {
        val m = Layout.of(v.w, v.h)
        if (m.gy < 0.6f * size) return null
        val avoid = listOfNotNull(icon, v.viewers)
        /** 오른쪽 끝부터 왼쪽으로 */
        fun row(y: Float, lo: Float, k: Float) = generateSequence(v.w - size / 2) { it - size * k }.takeWhile { it >= lo - 0.5f }
            .map { Pos(it, y) }.filter { p -> avoid.none { it.hits(p.x, p.y, SEEN * size) } }.toList()
        val (fs, others) = USED.partition { it.length > 1 && it[0] == 'F' && it[1].isDigit() }
        val logEnd = LOG_W * v.unit + SEEN * size
        val low = generateSequence(1f) { it - 0.02f }.takeWhile { it >= 0.87f }.map { row(v.h - size / 2, logEnd, it) }.let { all -> all.firstOrNull { it.size >= fs.size } ?: all.last() }
            .take(fs.size).reversed()
        // 인벤토리 'Close' 를 누르는 자리(기준 x 1430~1570)는 되도록 비움
        val (shut, top) = row(size / 2, size / 2, 0.88f).partition { it.x + size / 2 > m.x(1430f) && it.x - SEEN * size < m.x(1570f) }
        val up = others + fs.drop(low.size)
        if (top.size < up.size) return null
        val under = row(v.h - size / 2, size / 2, 0.88f).filter { p -> low.none { abs(it.x - p.x) < 0.87f * size } }
        val rest = top.drop(up.size) + shut + under   // 뒤의 둘은 안 쓰는 버튼이 아주 많을 때만
        if (rest.size < n) return null
        return Plan(fs.zip(low).toMap() + up.zip(top.take(up.size).reversed()), rest, size, true)
    }

    /** 가운데가 x [lo]~[hi], 위에서 [bottom] 까지인 칸 [n]개 이상. 넓게([loose]) 시작해서 들어갈 때까지 좁힘 */
    private fun cells(lo: Float, hi: Float, bottom: Float, size: Float, n: Int, avoid: List<Box>, fromRight: Boolean, loose: Float): List<Pos>? {
        if (hi < lo) return null
        var k = loose
        while (k >= 0.87f) {
            val p = size * k
            val cols = floor((hi - lo) / p).toInt() + 1
            val rows = floor((bottom - size) / p).toInt() + 1
            val out = ArrayList<Pos>()
            for (r in 0 until rows) for (c in 0 until cols) {
                val x = if (fromRight) hi - (cols - 1 - c) * p else lo + c * p
                val y = size / 2 + r * p
                if (avoid.none { it.hits(x, y, SEEN * size) }) out += Pos(x, y)
            }
            if (out.size >= n) return out
            k -= 0.02f
        }
        return null
    }

    private fun near(b: Btn, p: Pos, size: Float) = max(4f, size * 0.06f).let { d -> abs(b.box.cx - p.x) <= d && abs(b.box.cy - p.y) <= d }

    /** 버튼마다 갈 자리. 같은 키가 둘이면 자리에 가까운 하나만 쓰고 나머지는 안 쓰는 버튼으로 모음 */
    fun assign(bs: List<Btn>, plan: Plan): List<Pos> {
        val to = arrayOfNulls<Pos>(bs.size)
        for ((name, p) in plan.used) bs.indices.filter { bs[it].name == name }
            .minByOrNull { abs(bs[it].box.cx - p.x) + abs(bs[it].box.cy - p.y) }?.let { to[it] = p }
        val free = plan.rest.toMutableList()
        // 이미 칸에 들어가 있는 버튼은 그대로 둠
        for (i in bs.indices) if (to[i] == null) free.firstOrNull { near(bs[i], it, plan.size) }?.let { to[i] = it; free -= it }
        for (i in bs.indices) if (to[i] == null) to[i] = free.removeAt(0)
        return to.map { it!! }
    }

    fun missing(v: View) = USED.filter { n -> v.buttons.none { it.name == n } }

    /** 모두 있고 게임 화면을 가리지 않음 → 처음 안내를 띄울 필요 없음 */
    fun ready(v: View): Boolean {
        val m = Layout.of(v.w, v.h)
        return missing(v).isEmpty() && v.buttons.filter { it.name in USED }.all { b ->
            b.box.cx < m.gx || b.box.cx > v.w - m.gx || b.box.cy < m.gy || b.box.cy > v.h - m.gy }
    }

    private val GRAB = listOf(0f, -0.2f, 0.2f, -0.35f, 0.35f)
    /** 버튼 오른쪽 위 ✕ 칸의 크기 (버튼 크기 대비, 넉넉하게) */
    private const val DEL = 0.42f

    /** 끌기 한 번 */
    data class Move(val from: Pos, val to: Pos, val name: String)

    /**
     * 다음에 끌 것 하나 (null = 모두 제자리). 버튼이 겹쳐 있으면 위에 있는 것이 끌리므로,
     * 가려지지 않은 버튼을 빈자리로 먼저 옮기고, 서로 자리를 막고 있으면 하나를 게임 화면 빈 곳에 잠깐 비켜 둠
     */
    fun next(v: View, plan: Plan): Move? {
        val bs = v.buttons; val s = plan.size
        val to = assign(bs, plan)
        val wait = bs.indices.filter { !near(bs[it], to[it], s) }
        if (wait.isEmpty()) return null
        /** 잡을 곳. [level] 0 = 다른 버튼이 전혀 없는 곳, 1 = 위에 놓인 버튼이 없는 곳, 2 = 어디든. ✕(지우기) 자리는 늘 피함 */
        fun grab(i: Int, level: Int): Pos? {
            val b = bs[i].box
            for (dy in GRAB) for (dx in GRAB) {
                val p = Pos(b.cx + dx * s, b.cy + dy * s)
                if (v.panel.any { it.has(p.x, p.y) } || bs.any { o -> p.x > o.box.r - DEL * s && p.x < o.box.r && p.y >= o.box.t && p.y < o.box.t + DEL * s }) continue
                val over = bs.indices.filter { it != i && bs[it].box.has(p.x, p.y) }
                if (level == 2 || over.isEmpty() || (level == 1 && over.all { it < i })) return p
            }
            return null
        }
        fun move(i: Int, g: Pos, t: Pos) = Move(g, Pos(t.x + g.x - bs[i].box.cx, t.y + g.y - bs[i].box.cy), bs[i].name)
        for (level in 0..1) for (i in wait) {
            val g = grab(i, level) ?: continue
            if (wait.none { it != i && bs[it].box.hits(to[i].x, to[i].y, SEEN * s) }) return move(i, g, to[i])
        }
        // 비켜 두기. 화면에 보이는 위아래 순서가 읽은 순서와 다를 때가 있어(12/24 태블릿), 덮여 보여도 끌어 봄 —
        // 어느 쪽이 끌리든 겹침이 풀리고, 옮긴 뒤 다시 읽어서 이어 감
        val m = Layout.of(v.w, v.h)
        for (level in 0..2) for (i in wait.reversed()) {
            val g = grab(i, level) ?: continue
            var y = v.h * 0.12f
            while (y < v.h * 0.5f) {
                var x = m.gx + s
                while (x < v.w - m.gx - s) {
                    if (bs.none { it.box.hits(x, y, s / 2) }) return move(i, g, Pos(x, y))
                    x += s
                }
                y += s
            }
        }
        throw Stop("겹친 버튼을 옮기지 못했어요")
    }

    class Stop(msg: String) : Exception(msg)

    /** 화면을 읽고 누르는 쪽 */
    interface Ui {
        suspend fun read(): View?
        /** 편집 화면의 버튼 (id 끝 이름) */
        suspend fun click(id: String): Boolean
        /** [추가] 자판의 키 */
        suspend fun key(name: String): Boolean
        suspend fun tap(x: Float, y: Float)
        suspend fun drag(from: Pos, to: Pos)
        suspend fun pause(ms: Long)
        fun progress(done: Int, total: Int)
    }

    const val ADD = "btn_setting_customizing"
    const val SAVE = "btn_setting_close"
    const val PICK_OK = "btn_customizing_add"
    const val PICK_CANCEL = "btn_customizing_cancel"

    /** 끝난 뒤 화면과 못 만든 키 */
    class Done(val view: View, val failed: List<String>)

    class Job(private val ui: Ui) {
        private var icon: Box? = null

        /** [ok] 가 될 때까지 기다림 */
        private suspend fun until(ms: Long = 3000, ok: (View) -> Boolean): View? {
            var t = 0L
            while (true) {
                ui.read()?.let { if (ok(it)) return it }
                if (t >= ms) return null
                ui.pause(200); t += 200
            }
        }

        private suspend fun openEditor(): View {
            repeat(4) {
                val v = until { true } ?: throw Stop("퍼플 게임 화면을 찾지 못했어요. 게임 화면을 연 뒤 다시 눌러 주세요")
                when (v.mode) {
                    Mode.EDIT -> return v
                    Mode.PICK -> { ui.click(PICK_CANCEL); until { it.mode != Mode.PICK } }
                    Mode.GAME -> {
                        icon = v.icon ?: throw Stop("퍼플 메뉴 아이콘이 안 보여요")
                        ui.tap(icon!!.cx, icon!!.cy); until { it.mode != Mode.GAME }
                    }
                    Mode.MENU -> {
                        // 오른쪽 위 그림 버튼 셋: 버튼 편집 · 작은 창 · 닫기
                        if (v.menu.size != 3) { v.menu.lastOrNull()?.let { ui.tap(it.cx, it.cy) }; throw Stop(BY_HAND) }
                        ui.tap(v.menu[0].cx, v.menu[0].cy); until { it.mode == Mode.EDIT }
                    }
                }
            }
            throw Stop(BY_HAND)
        }

        private suspend fun arrange(plan: Plan, total: Int, left: Int) {
            var last: Move? = null; var same = 0
            repeat(120) {
                val v = until { it.mode == Mode.EDIT } ?: throw Stop("퍼플 버튼 편집 화면이 닫혔어요")
                val m = next(v, plan) ?: return
                val to = assign(v.buttons, plan)
                ui.progress(v.buttons.indices.count { near(v.buttons[it], to[it], plan.size) }.coerceAtMost(total - left), total)
                same = if (m == last) same + 1 else 0
                if (same >= 3) throw Stop("'${m.name}' 버튼이 옮겨지지 않아요")
                last = m
                ui.drag(m.from, m.to); ui.pause(250)
            }
            throw Stop("버튼을 다 옮기지 못했어요")
        }

        /** 키 하나 만들기. 고른 키가 맞는지 확인한 뒤에만 [완료] */
        private suspend fun add(name: String): Boolean {
            val keys = keysOf(name) ?: return false
            repeat(2) {
                val n = until { it.mode == Mode.EDIT }?.buttons?.size ?: return false
                ui.click(ADD)
                if (until { it.mode == Mode.PICK } == null) return@repeat
                for (k in keys) { ui.key(k); ui.pause(250) }
                if (until(1500) { it.picked == name } != null) {
                    ui.click(PICK_OK)
                    if (until { it.mode == Mode.EDIT && it.buttons.size > n && it.buttons.any { b -> b.name == name } } != null) return true
                }
                if (ui.read()?.mode == Mode.PICK) { ui.click(PICK_CANCEL); until { it.mode == Mode.EDIT } }
            }
            return false
        }

        suspend fun run(): Done {
            val v = openEditor()
            val plan = plan(v, icon) ?: throw Stop(NO_ROOM)
            val need = missing(v); val total = v.buttons.size + need.count { keysOf(it) != null }
            val failed = ArrayList<String>()
            try {
                arrange(plan, total, 0)
                for ((i, k) in need.withIndex()) {
                    if (!add(k)) { failed += k; continue }
                    arrange(plan, total, need.size - i - 1)
                }
            } catch (e: Exception) {
                // 멈춤 · 볼륨 다운: 여기까지 옮긴 것은 저장하고 편집 화면을 닫음 (다시 누르면 이어서 함)
                withContext(NonCancellable) {
                    runCatching {
                        if (ui.read()?.mode == Mode.PICK) { ui.click(PICK_CANCEL); until { it.mode == Mode.EDIT } }
                        if (ui.read()?.mode == Mode.EDIT) ui.click(SAVE)
                    }
                }
                throw e
            }
            ui.progress(total, total)
            ui.click(SAVE)
            val end = until(5000) { it.mode == Mode.GAME } ?: throw Stop("버튼은 옮겼는데 저장됐는지 확인하지 못했어요")
            return Done(end, failed)
        }
    }

    const val NO_ROOM = "게임 옆 검은 곳이 좁아서 버튼을 다 놓을 수 없어요"
    private const val BY_HAND = "퍼플 버튼 편집 화면을 열지 못했어요. 퍼플에서 직접 연 뒤 다시 눌러 주세요"
}
