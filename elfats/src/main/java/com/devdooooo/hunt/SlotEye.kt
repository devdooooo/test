package com.devdooooo.hunt

import android.content.Context
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 퀵슬롯에 들어 있는 것. [label] 이 null = 이름을 말하지 않음 (화면에는 '다른 물건') */
enum class Icon(val label: String?) {
    TELE("축순"), TP("순간이동 주문서"), RET("귀환 주문서"), TALK("말하는 두루마리"), ARROW("화살"), WHET("숫돌"), PARTY("파티 초대"), RED("체력 회복제"),
    HEAL("힐"), EXTRA("익스트라 힐"), GREATER("그레이터 힐"), SOUL("블러드 투 소울"), REMOVE("리무브 커스"), TELEPORT("텔레포트"), TURN("턴 언데드"), MEDI("메디테이션"),
    MIGHT("인챈트 마이티"), HASTE("헤이스트"), DEX("인챈트 덱스터리티"), BLESSW("블레스 웨폰"), HOLYWALK("홀리 워크"), TORNADO("토네이도"),
    ORANGE(null), GREEN(null), WAFER(null), IMP(null), FEATHER(null), PET(null), KEY(null), EQUIP(null)
}

/** 칸 하나를 본 것. [icon] = 확실히 알아본 것 (모르면 null), [scores] = 그림마다 닮은 정도, [emptyAt] = 비어 보이기 시작한 때 (안 비었으면 0), [emptyFor] = 그 뒤로 이어서 빈 시간 */
class Seen(val icon: Icon?, val scores: Map<Icon, Float>, val emptyAt: Long = 0, val emptyFor: Long = 0) {
    val empty get() = emptyAt > 0
    /** 재사용 대기로 잠깐 어두운 칸을 빈 칸으로 보지 않게, 시간을 두고 두 번 비어 있어야 확실함 */
    val surelyEmpty get() = empty && emptyFor >= 1000
    val top: Map.Entry<Icon, Float>? = scores.maxByOrNull { it.value }
    fun best(of: Set<Icon>) = of.maxOfOrNull { scores[it] ?: 0f } ?: 0f
    /** 앞서 본 [old] 에 이어서 */
    fun after(old: Seen?) = if (empty && old != null && old.empty) Seen(icon, scores, old.emptyAt, emptyAt - old.emptyAt) else this
    override fun toString() = if (empty) "빈칸" else top?.let { "${if (icon == null) "?" else ""}${it.key} ${"%.2f".format(it.value)}" } ?: "?"
}

/** 한 탭의 F5~F12. [slots] 순서대로 */
class Board(val tab: Int, val slots: List<Seen>) {
    operator fun get(slot: Int) = slots[slot - 5]
    fun after(old: Board?) = if (old == null) this else Board(tab, slots.mapIndexed { i, s -> s.after(old.slots[i]) })
    override fun toString() = "F$tab 탭 " + slots.mapIndexed { i, s -> "F${i + 5} $s" }.joinToString(" · ")
}

/**
 * 퀵슬롯 그림이 무엇인지 (Doo 12/24, 키설정에서 틀린 칸 표시).
 * 비교하는 그림은 리니지 클래식 공식 사전의 아이콘 (Doo 12/24). 녹화·캡처 519장(4,152칸, 휴대폰·태블릿·낮은 화질)으로 기준을 정함.
 *  - 사전에 없는 것(말하는 두루마리·파티 초대)과 키 항목이 아닌 다른 물건 몇 가지만 녹화에서 딴 그림
 *  - 체력 회복제는 사전의 빨간 물약과 그림이 같음. 축순은 사전의 순간이동 주문서 그림 + 종이 둘레 빛
 *  - 숫자·자물쇠·테두리를 뺀 위쪽만 절반 크기로 비교. 밝기·대비와 상관없음
 *  - 축순과 순간이동 주문서는 무늬가 같고 축순만 종이 둘레가 빛남 → 종이 오른쪽 둘레 밝기로 나눔 (icons.txt 에는 TP 하나)
 *  - ON 글자가 겹치는 물건([ON])은 왼쪽 위를 빼고, 바탕색에 속지 않게 색마다 따로 비교
 *  - 물약은 모양이 같고 색만 달라 물 색도 봄
 * 안드로이드 없이 돌아서 빌드 때 시험함.
 */
class SlotEye(sheet: ByteArray, names: List<String>, scroll: ByteArray) {
    /** [px] = RGB. 기준 화면 ([X],[Y])부터 [W]×[H] */
    class Rgb(val w: Int, val h: Int, val px: FloatArray)

    private val icons = names.map { Icon.valueOf(it) }
    private val tpl: List<FloatArray>
    private val ref: FloatArray
    private val glow: List<Int>

    init {
        val s = ppm(sheet); val n = TW * TH * 3
        require(s.w == TW && s.h == TH * icons.size) { "icons.ppm 과 icons.txt 가 다름" }
        tpl = icons.indices.map { i -> s.px.copyOfRange(i * n, (i + 1) * n).also { if (icons[i] in ON) cutOn(it); norm(it) } }
        val g = PixelFont.pgm(scroll)
        ref = FloatArray(RW * RH) { g.v[(8 + it / RW) * CW + 14 + it % RW] }.also { norm(it) }
        glow = (0 until CW * CH).filter { g.v[CW * CH + it] > 128f }
    }

    fun read(c: Rgb, now: Long): List<Seen> {
        val hw = c.w / 2; val hh = c.h / 2
        val half = FloatArray(hw * hh * 3) { i ->
            val q = i % 3; val x = i / 3 % hw * 2; val y = i / 3 / hw * 2
            fun p(a: Int, b: Int) = c.px[(b * c.w + a) * 3 + q]
            (p(x, y) + p(x + 1, y) + p(x, y + 1) + p(x + 1, y + 1)) / 4
        }
        return (0..7).map { k -> slot(c, half, hw, k, now) }
    }

    private fun slot(c: Rgb, half: FloatArray, hw: Int, k: Int, now: Long): Seen {
        val x0 = 7 + 76 * (k % 4); val y0 = 8 + 74 * (k / 4)
        val s = FloatArray(tpl.size) { -1f }; val buf = FloatArray(TW * TH * 3); val cut = FloatArray(buf.size)
        for (dy in -2..2) for (dx in -2..2) {
            val x = (x0 + 1) / 2 + dx; val y = y0 / 2 + 1 + dy
            for (j in 0 until TH) System.arraycopy(half, ((y + j) * hw + x) * 3, buf, j * TW * 3, TW * 3)
            buf.copyInto(cut); cutOn(cut); norm(cut); norm(buf)
            for (i in tpl.indices) { var d = 0f; val t = tpl[i]; val b = if (icons[i] in ON) cut else buf; for (n in b.indices) d += b[n] * t[n]; if (d > s[i]) s[i] = d }
        }
        val score = LinkedHashMap<Icon, Float>()   // 같은 물건의 그림이 여럿이면 (ON·선택 바탕) 가장 닮은 것
        for (i in icons.indices) score[icons[i]] = max(score[icons[i]] ?: -1f, s[i])
        // 축순 ↔ 순간이동 주문서: 둘레 빛으로 한쪽만 남김. 애매하면 둘 다 남겨 '모름'
        var twins = false
        val both = score[Icon.TP]!!; score[Icon.TELE] = both
        if (both >= 0.7f) {
            val g = glowOf(c, x0, y0)
            score[Icon.TELE] = if (g <= DARK) 0f else both
            score[Icon.TP] = if (g >= LIT) 0f else both
            twins = g > DARK && g < LIT
        }
        // 빨간 물약 모양인데 물이 빨갛지 않으면 (주황·보라 물약) 다른 물약
        val red = score[Icon.RED]!!
        if (red >= 0.7f && !redLiquid(c, x0, y0)) { score[Icon.RED] = 0f; score[Icon.ORANGE] = max(red, score[Icon.ORANGE]!!) }
        val o = score.entries.sortedByDescending { it.value }
        // 빈 칸: 숫자 판독과 같은 기준 + 어떤 그림과도 안 닮음 (재사용 대기로 어두운 마법은 모양이 남음)
        val dark = PixelFont.Gray(EW, EH, FloatArray(EW * EH) { val p = ((y0 + it / EW) * c.w + x0 + it % EW) * 3; max(c.px[p], max(c.px[p + 1], c.px[p + 2])) })
        val empty = SlotFont.isEmpty(dark) && o.first { it.key != Icon.KEY }.value < 0.6f
        val sure = !empty && !twins && o[0].value >= SURE && o[0].value - o[1].value >= GAP
        return Seen(if (sure) o[0].key else null, score, if (empty) now else 0)
    }

    /** 물약의 물 색. 사전·녹화의 빨강은 파랑-초록 = 3~12, 주황 -24, 보라 67 */
    private fun redLiquid(c: Rgb, x0: Int, y0: Int): Boolean {
        val m = FloatArray(3)
        for (y in y0 + 30 until y0 + 46) for (x in x0 + 22 until x0 + 46) for (q in 0..2) m[q] += c.px[(y * c.w + x) * 3 + q] / (16 * 24)
        return m[0] - m[2] >= 35 && m[2] - m[1] in -10f..35f
    }

    /** 종이 오른쪽 둘레가 얼마나 밝은지 (종이 밝기 = 1). 빨간 선택 바탕에 속지 않게 min(R,G,B) 로 */
    private fun glowOf(c: Rgb, x0: Int, y0: Int): Float {
        fun p(x: Int, y: Int): Float { val i = (y.coerceIn(0, c.h - 1) * c.w + x.coerceIn(0, c.w - 1)) * 3; return min(c.px[i], min(c.px[i + 1], c.px[i + 2])) }
        val buf = FloatArray(RW * RH); var best = -2f; var bx = 0; var by = 0
        for (dy in -4..4) for (dx in -4..4) {
            for (i in buf.indices) buf[i] = p(x0 + dx + 14 + i % RW, y0 + dy + 8 + i / RW)
            norm(buf)
            var d = 0f; for (i in buf.indices) d += buf[i] * ref[i]
            if (d > best) { best = d; bx = dx; by = dy }
        }
        val paper = FloatArray(RW * RH) { p(x0 + bx + 14 + it % RW, y0 + by + 8 + it / RW) }.also { it.sort() }.let { it[((it.size - 1) * 0.8f).roundToInt()] }
        return glow.map { p(x0 + bx + it % CW, y0 + by + it / CW) }.average().toFloat() / max(paper, 1f)
    }

    companion object {
        /** 기준 화면에서 F5~F12 가 있는 자리 */
        const val X = 1580f; const val Y = 868f; const val W = 312; const val H = 152
        private const val TW = 28; private const val TH = 20
        private const val CW = 70; private const val CH = 44; private const val RW = 32; private const val RH = 36
        private const val EW = 62; private const val EH = 60
        /** 확실히 알아봤다고 하는 기준. 사전의 나머지 마법 그림은 가장 비슷한 것이 0.81 */
        private const val SURE = 0.85f; private const val GAP = 0.10f
        /** 둘레 빛: 순간이동 0.19 이하, 축순 0.51 이상 (녹화) */
        private const val DARK = 0.28f; private const val LIT = 0.40f

        /** 왼쪽 위에 ON 글자가 뜨는 물건 */
        private val ON = setOf(Icon.ARROW)

        /** 색마다 평균을 빼고 ON 글자 자리는 0 으로 → 비교에서 빠짐 */
        private fun cutOn(v: FloatArray) {
            fun on(i: Int) = i / 3 / TW < 9 && i / 3 % TW < 16
            val m = FloatArray(3); for (i in v.indices) if (!on(i)) m[i % 3] += v[i]
            for (q in 0..2) m[q] /= (TW * TH - 9 * 16).toFloat()
            for (i in v.indices) v[i] = if (on(i)) 0f else v[i] - m[i % 3]
        }

        /** 평균 0, 길이 1 */
        private fun norm(v: FloatArray) {
            var m = 0f; for (a in v) m += a; m /= v.size
            var s = 0f; for (i in v.indices) { v[i] -= m; s += v[i] * v[i] }
            val l = sqrt(s) + 1e-3f; for (i in v.indices) v[i] /= l
        }

        /** 이진 PPM(P6, 255) */
        fun ppm(b: ByteArray): Rgb {
            var at = 0
            fun word(): String { while (b[at].toInt().toChar().isWhitespace()) at++; val s = at; while (!b[at].toInt().toChar().isWhitespace()) at++; return String(b, s, at - s) }
            require(word() == "P6"); val w = word().toInt(); val h = word().toInt(); word(); at++
            return Rgb(w, h, FloatArray(w * h * 3) { (b[at + it].toInt() and 255).toFloat() })
        }

        private var one: SlotEye? = null
        @Synchronized fun of(ctx: Context): SlotEye = one ?: run {
            fun f(n: String) = ctx.assets.open("icons/$n").use { it.readBytes() }
            SlotEye(f("icons.ppm"), String(f("icons.txt")).split("\n").filter { it.isNotBlank() }, f("scroll.pgm"))
        }.also { one = it }
    }
}

/** 고른 칸이 맞는지. 틀렸다고 확실할 때만 [WRONG] (Doo: 틀린 것만 빨간색) */
enum class Fit { OK, UNSURE, WRONG }

/** 물건·기능마다 맞는 그림. [near] = 틀렸다고 말하지 않을 비슷한 것, [runsOut] = 다 쓰면 칸이 비는 물건 */
class Want(val fits: Set<Icon>, val near: Set<Icon> = emptySet(), val runsOut: Boolean = false) {
    fun check(s: Seen): Fit = when {
        s.icon in fits -> Fit.OK
        s.empty -> if (runsOut || !s.surelyEmpty) Fit.UNSURE else Fit.WRONG
        // 재사용 대기·가림으로 조금 덜 닮았어도 가장 닮은 것이 맞는 그림
        s.top?.key in fits && s.top!!.value >= 0.72f && s.top.value - (s.scores.filterKeys { it !in fits }.values.maxOrNull() ?: 0f) >= 0.10f -> Fit.OK
        s.icon != null && s.icon !in near && s.top!!.value >= 0.88f && s.best(fits) <= 0.75f -> Fit.WRONG
        else -> Fit.UNSURE
    }

    companion object {
        private val ALL = mapOf(
            KeyItem.TELE to Want(setOf(Icon.TELE), runsOut = true),
            KeyItem.TALK to Want(setOf(Icon.TALK)),
            KeyItem.RET to Want(setOf(Icon.RET), runsOut = true),   // 혈맹 귀환 주문서도 그림이 같음 (공식 사전)
            KeyItem.TP to Want(setOf(Icon.TP, Icon.TELEPORT), runsOut = true),
            KeyItem.ARROW to Want(setOf(Icon.ARROW), runsOut = true),
            KeyItem.RED to Want(setOf(Icon.RED), near = setOf(Icon.ORANGE), runsOut = true),
            KeyItem.HEAL to Want(setOf(Icon.HEAL, Icon.EXTRA, Icon.GREATER)),
            KeyItem.WHET to Want(setOf(Icon.WHET), runsOut = true),
            KeyItem.PARTY to Want(setOf(Icon.PARTY)),
            KeyItem.SOUL to Want(setOf(Icon.SOUL)),
            KeyItem.GHEAL to Want(setOf(Icon.EXTRA, Icon.GREATER), near = setOf(Icon.HEAL)),
            KeyItem.DEBUFF to Want(setOf(Icon.REMOVE)))
        fun of(i: KeyItem) = ALL.getValue(i)
    }
}
