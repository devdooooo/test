package com.devdooooo.hunt

import kotlin.math.abs
import kotlin.math.sqrt

internal class EmptyTeleport {
    private var last = 0L
    private var pending = false

    fun feed(at: Long, empty: Boolean): Boolean {
        if (!empty || at <= 0L) pending = false
        if (at <= last) return false
        last = at
        val confirmed = pending && empty
        pending = empty
        return confirmed
    }
}

/**
 * 퀵슬롯 개수 한 번 읽은 것. 못 읽은 자리를 빼고 이어 붙이지 않음 (예전: 9122 → 100, 234 → 34 로 틀림. 12/23 신고 기록).
 *  - text: 읽은 글. '*' = 숫자는 있는데 무슨 숫자인지 모름, 맨 앞 '?' = 숫자일 수도 아이콘 무늬일 수도 있음
 *  - lo..hi: 개수가 있을 수 있는 범위 (Doo: "**55 → 1055 이상, 1* → 10 이상")
 *  - empty: 칸이 통째로 비어 F번호만 보임 = 물건을 다 써서 진짜 0개
 */
data class SlotNum(val text: String, val empty: Boolean = false) {
    private val sure = text.trimStart('?')
    /** 숫자가 하나라도 보임 */
    val known get() = empty || sure.isNotEmpty()
    val lo: Int = if (sure.isEmpty()) 0 else sure.mapIndexed { i, c -> if (c != '*') c else if (i == 0 && sure.length > 1) '1' else '0' }.joinToString("").toInt()
    val hi: Int = when { empty -> 0; sure.isEmpty() -> MAX; else -> text.map { if (it.isDigit()) it else '9' }.joinToString("").toInt() }
    /** 확실한 개수 (모르면 null) */
    val exact: Int? get() = if (known && lo == hi) lo else null

    /** [from]..[to] 에서 읽은 모양과 맞는 수가 딱 하나면 그 수 ('5*1' + 직전 543 → 541). 사냥 중 화살에만 씀, 구매에는 쓰지 않음 */
    fun only(from: Int, to: Int): Int? {
        if (sure.none { it.isDigit() } || text.length != sure.length) return null
        return (maxOf(from, lo)..minOf(to, hi)).filter { n -> n.toString().let { s -> s.length == sure.length && s.indices.all { sure[it] == '*' || sure[it] == s[it] } } }.singleOrNull()
    }

    override fun toString() = if (empty) "0(빈칸)" else text.ifEmpty { "숫자 없음" }

    companion object {
        const val MAX = 99_999
        val NONE = SlotNum("")
        val ZERO = SlotNum("", empty = true)

        /** 여러 번 읽은 것을 합침: 자릿수가 같으면 서로 못 읽은 자리를 채우고, 다르면 모두 품는 범위 */
        fun merge(all: List<SlotNum>): Range {
            val r = all.filter { it.known }
            if (r.isEmpty()) return Range(0, MAX, NONE.toString())
            val len = r[0].sure.length
            if (r.none { it.empty } && r.all { it.sure.length == len }) {
                val t = (0 until len).map { i -> r.map { it.sure[i] }.filter { it != '*' }.distinct().singleOrNull() ?: '*' }.joinToString("")
                // 맨 앞 '?' 는 늘 보였을 때만 남김
                val q = r.minOf { it.text.length - len }
                return SlotNum("?".repeat(q) + t).let { Range(it.lo, it.hi, it.toString()) }
            }
            return Range(r.minOf { it.lo }, r.maxOf { it.hi }, r.map { it.toString() }.distinct().joinToString("/"))
        }
    }

    /** 끝까지 읽은 결과: 개수가 [lo]..[hi] 사이 */
    data class Range(val lo: Int, val hi: Int, val text: String, val known: Boolean = hi < MAX) {
        val exact: Int? get() = if (known && lo == hi) lo else null
        val empty get() = known && hi == 0
        override fun toString() = exact?.toString() ?: if (known) "$text($lo~$hi)" else "못 읽음"
    }
}

/** 퀵슬롯 숫자 글꼴. 오른쪽 정렬 · 한 글자 10.85px (기준 화면) → 자리마다 한 글자씩 비교함. 안드로이드 없이 돌아서 빌드 때 시험함 */
class SlotFont(sheet: PixelFont.Gray, private val net: SlotNet? = null) {
    private val glyphs = (0..9).map { d -> FloatArray(GW * GH) { i -> sheet.v[(i / GW) * sheet.w + d * GW + i % GW] }.also { norm(it) } }

    /**
     * [num] = 칸 숫자 자리 ([W]×[H], min(R,G,B) 밝기), [k] = F번호(5~12).
     * 기준값은 녹화 23개(폰 2340·녹화 1168)와 캡처 5장으로 정함: 숫자 0.88 이상(절반 화질로 줄여도 0.78 이상), 아이콘 무늬 0.80 이하
     */
    fun read(num: PixelFont.Gray, k: Int): String = inspect(num, k).text

    internal data class Digits(val text: String, val blank: Boolean = false)

    internal fun inspect(num: PixelFont.Gray, k: Int): Digits {
        val cell = CharArray(DIGITS); val score = FloatArray(DIGITS)
        for (i in 0 until DIGITS) {
            val x = cellX(k, i)
            var b1 = -1f; var b2 = -1f; var best = 0
            for (d in 0..9) {
                var s = -1f
                for (yy in 5..9) for (xx in maxOf(0, x - 2)..x + 2) s = maxOf(s, match(num, xx, yy, glyphs[d]))
                if (s > b1) { b2 = b1; b1 = s; best = d } else if (s > b2) b2 = s
            }
            var mn = 999f; var mx = -1f
            for (yy in 8 until 22) for (xx in maxOf(0, x) until minOf(num.w, x + GW)) { val v = num.v[yy * num.w + xx]; mn = minOf(mn, v); mx = maxOf(mx, v) }
            score[i] = b1
            cell[i] = when {
                mx - mn < 55 || b1 < 0.68f -> ' '
                (b1 >= 0.86f && b1 - b2 >= 0.03f) || (b1 >= 0.78f && b1 - b2 >= 0.08f) -> '0' + best
                b1 >= 0.81f -> '*'
                else -> '?'
            }
        }
        val plain = join(cell, score)
        val n = net ?: return Digits(plain)
        val model = CharArray(DIGITS) { i -> n.cell(num, cellX(k, i)) }
        // 합치면서 사라지는 물음표와 판독 충돌은 빈 자리로 인정하지 않는다.
        val blank = cell.all { it == ' ' } && model.all { it == ' ' } && n.blank(num, cellX(k, 0))
        return Digits(pick(plain, joinNet(model)), blank)
    }

    private fun join(cell: CharArray, score: FloatArray): String {
        // 확실한 숫자 중 맨 왼쪽까지가 숫자 → 그 사이의 못 읽은 자리는 '*' (중간이 비어 보이면 가려진 것)
        val last = (0 until DIGITS).lastOrNull { j -> (cell[j].isDigit() || cell[j] == '*') && (j == 0 || score[j] >= 0.86f || cell[j - 1] != ' ') } ?: -1
        val sb = StringBuilder()
        for (j in 0 until DIGITS) {
            if (j <= last) sb.append(if (cell[j].isDigit()) cell[j] else '*')
            else if (cell[j] == '?') sb.append('?') else break
        }
        return sb.reverse().toString()
    }

    private val buf = FloatArray(GW * GH)
    private fun match(g: PixelFont.Gray, x: Int, y: Int, t: FloatArray): Float {
        if (x + GW > g.w || y + GH > g.h) return -1f
        for (j in 0 until GH) for (i in 0 until GW) buf[j * GW + i] = g.v[(y + j) * g.w + x + i]
        if (!norm(buf)) return -1f
        var s = 0f
        for (i in buf.indices) s += buf[i] * t[i]
        return s
    }

    /** 평균 0 · 크기 1 로 (한 가지 색이면 false) */
    private fun norm(a: FloatArray): Boolean {
        val m = a.average().toFloat()
        var q = 0f
        for (i in a.indices) { a[i] -= m; q += a[i] * a[i] }
        if (q < 1f) return false
        val r = sqrt(q)
        for (i in a.indices) a[i] /= r
        return true
    }

    companion object {
        const val GW = 10; const val GH = 16
        /** F[k] 칸에서 오른쪽부터 [i]번째 글자의 x */
        private fun cellX(k: Int, i: Int) = Math.round(LAST_X[k - 5] - i * PITCH) + PAD

        /** [SlotNet] 칸들(오른쪽부터)을 글로: 맨 왼쪽 숫자까지는 못 읽은 자리도 '*', 그 왼쪽은 이어진 '?'만 */
        internal fun joinNet(cell: CharArray): String {
            val last = cell.indexOfLast { it.isDigit() || it == '*' }
            val head = cell.take(last + 1).map { if (it.isDigit()) it else '*' }
            return (head + cell.drop(last + 1).takeWhile { it == '?' }).joinToString("").reversed()
        }

        /** 글꼴 비교([plain])와 모델([net])이 가리키는 범위가 어긋나면 모름(""). 글꼴 비교로 다 못 읽었으면 모델 것 */
        internal fun pick(plain: String, net: String): String {
            if (net.none { it.isDigit() }) return if (plain.isNotEmpty() && plain.all { it.isDigit() }) plain else net
            val a = SlotNum(plain); val b = SlotNum(net)
            return when {
                a.known && (a.lo > b.hi || b.lo > a.hi) -> ""      // 12/24: 148 을 글꼴은 '*48', 모델은 '*8' 로 읽음
                a.exact != null -> plain
                else -> net
            }
        }

        /** 숫자 자리 그림: 칸 왼쪽 위에서 [PAD]만큼 왼쪽부터 */
        const val W = 80; const val H = 28; const val PAD = 12
        /** 칸 전체 그림 크기 */
        const val FW = 62; const val FH = 60
        private const val DIGITS = 5
        private const val PITCH = 10.85f
        /** F5~F12 마지막 숫자의 x (녹화에서 잰 값) */
        private val LAST_X = floatArrayOf(50f, 47.6f, 46f, 44.3f, 50f, 47f, 46.2f, 44.2f)

        /** 칸이 비어 F번호 글자(어두움)만 보임. [full] = 칸 전체의 max(R,G,B). 빈 칸은 밝은 점 0~1%, 물건이 있으면 9% 이상. 한 가지 색뿐이면(새까만 화면·앱 설정 화면 1~2, 빈 칸 22 이상) 빈 칸이 아님 */
        fun isEmpty(full: PixelFont.Gray, edge: Int = 0): Boolean {
            val v = if (edge == 0) {
                full.v.sorted()
            } else {
                // 옆 칸의 노란 선택 테두리가 걸리지 않도록 네 변을 제외
                if (edge < 0 || edge >= (FW + 1) / 2 || edge >= (FH + 1) / 2) return false
                if (full.v.size != FW * FH) return false
                val inner = FloatArray((FW - edge * 2) * (FH - edge * 2))
                var i = 0
                for (y in edge until FH - edge) {
                    for (x in edge until FW - edge) {
                        inner[i++] = full.v[y * FW + x]
                    }
                }
                inner.sorted()
            }
            return v[v.size * 97 / 100] <= 110f && v[v.size * 90 / 100] - v[v.size * 10 / 100] >= 10f
        }
    }
}

/**
 * [gapMs] 간격으로 최대 [tries]번 읽음. 확실한 개수(빈 칸 포함)가 두 번 이어서 같으면 바로 끝, 아니면 읽은 것을 합친 범위
 */
suspend fun settleSlot(tries: Int, gapMs: Long, wait: suspend (Long) -> Unit, read: suspend () -> SlotNum): SlotNum.Range {
    val seen = ArrayList<SlotNum>()
    for (i in 0 until tries) {
        if (i > 0) wait(gapMs)
        seen += read()
        val n = seen[i].exact
        if (i > 0 && n != null && seen[i] == seen[i - 1]) return SlotNum.Range(n, n, seen[i].toString())
    }
    return SlotNum.merge(seen)
}

/**
 * 같은 탭의 여러 칸을 한 번에: 한 번 기다릴 때마다 아직 확정 안 된 칸을 모두 읽음. 칸마다 규칙은 [settleSlot] 과 같음 (두 번 이어서 같아야 확정)
 */
suspend fun settleSlots(n: Int, tries: Int, gapMs: Long, wait: suspend (Long) -> Unit, read: suspend (Int) -> SlotNum): List<SlotNum.Range> {
    val seen = List(n) { ArrayList<SlotNum>() }
    val done = arrayOfNulls<SlotNum.Range>(n)
    for (i in 0 until tries) {
        if (done.all { it != null }) break
        if (i > 0) wait(gapMs)
        for (k in 0 until n) {
            if (done[k] != null) continue
            seen[k] += read(k)
            val e = seen[k][i].exact
            if (i > 0 && e != null && seen[k][i] == seen[k][i - 1]) done[k] = SlotNum.Range(e, e, seen[k][i].toString())
        }
    }
    return List(n) { k -> done[k] ?: SlotNum.merge(seen[k]) }
}

/** 상점 목록이 움직였는지: 밝기가 크게 바뀐 점의 비율. 녹화에서 그대로면 0.8% 이하, 넘어가면 9% 이상. 못 읽었으면 움직인 것으로 봄 */
fun listMoved(a: FloatArray?, b: FloatArray?): Boolean {
    if (a == null || b == null || a.size != b.size || a.isEmpty()) return true
    return a.indices.count { abs(a[it] - b[it]) > 40f } > a.size * 0.03f
}

/** 살 개수: [min]개 이하면 [keep]개까지 (범위면 가장 많을 때 기준으로 모자란 만큼). 0 = 안 사도 됨, null = 기준보다 많은지 적은지 모름 → 사지 않음 */
fun buyCount(have: SlotNum.Range, min: Int, keep: Int): Int? = when {
    !have.known -> null
    have.lo > min -> 0
    have.hi > min -> null
    else -> (keep - have.hi).coerceIn(0, 9999)
}

/**
 * 사냥 중 화살 개수. 조금씩만 줄어드니 갑자기 크게 바뀐 값은 바로 믿지 않고, 세 번 이어서 그대로일 때만 받아들임
 * (12/22: 9122발을 100발로 읽어 바로 귀환)
 */
class ArrowTrack(private var last: Int?, private var at: Long) {
    private var pend: Int? = null
    private var pendN = 0
    /** 값이 이상해서 곧 다시 읽어야 함 */
    var doubt = false; private set

    /** [min] 이하인지가 중요함 → 정확히 몰라도 가장 많을 때 [min] 이하면 그 값으로 봄. 결과 = 믿을 수 있는 개수 (null = 이번엔 모름) */
    fun feed(r: SlotNum, min: Int, now: Long): Int? {
        val l = last
        val low = if (l == null) 0 else l - (100 + (now - at) / 100).toInt()   // 1초에 10발까지
        val v = r.exact ?: (if (l != null) r.only(low, l) else null)
            ?: if (r.known && r.hi <= min) (if (l != null && r.lo <= l) minOf(r.hi, l) else r.hi) else null
        if (v == null) {
            // 몇 자리를 못 읽었지만 지금까지와 맞으면 그대로 둠
            doubt = !(l != null && r.known && r.lo <= l && r.hi >= low)
            if (doubt) { pend = null; pendN = 0 }
            return null
        }
        if (l != null && v in low..l) { accept(v, now); return v }
        val q = pend
        pendN = if (q != null && v <= q && q - v <= 100) pendN + 1 else 1
        pend = v
        if (pendN >= (if (l == null) 2 else 3)) { accept(v, now); return v }
        doubt = true
        return null
    }

    private fun accept(v: Int, now: Long) { last = v; at = now; pend = null; pendN = 0; doubt = false }
}

enum class Tele { OK, RETRY, UNKNOWN }

/**
 * 텔레포트가 됐는지. [same] = 누르기 전후 화면이 비슷한 정도 (같은 자리 0.7 이상, 텔레포트하면 0.35 아래. 녹화 12개).
 * 다시 누르는 건 주문서 개수도 화면도 그대로일 때만 (12/22: 처음 개수를 10으로 잘못 읽어, 149 → 142 로 줄어드는데도 8번 누름)
 */
fun teleResult(before: Int?, after: Int?, same: Float?): Tele = when {
    same != null && same < 0.35f -> Tele.OK
    before != null && after != null && after in before - 3 until before -> Tele.OK
    before != null && before == after -> Tele.RETRY
    else -> Tele.UNKNOWN
}

/** 두 화면이 비슷한 정도 (-1~1) */
fun sameness(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size || a.isEmpty()) return 1f
    val ma = a.average().toFloat(); val mb = b.average().toFloat()
    var ab = 0f; var aa = 0f; var bb = 0f
    for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; ab += x * y; aa += x * x; bb += y * y }
    val d = sqrt(aa) * sqrt(bb)
    return if (d < 1f) (if (abs(ma - mb) < 5) 1f else 0f) else ab / d
}
