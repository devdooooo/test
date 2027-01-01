package com.devdooooo.hunt

/**
 * 게임 작은 글자(고정폭: 한 글자 11.25px, 기준 화면) 읽기 — 경험치·레벨, 상점 값·Total.
 *
 * 글자 자리가 늘 같은 간격이라, 줄 전체를 조금씩 옮겨 보며 가장 잘 맞는 자리를 찾은 뒤 칸마다 한 글자씩 비교함.
 * (예전: 줄 안 아무 데서나 비슷한 숫자를 찾아 이어 붙임 → 옆 칸에 걸친 자리가 잡혀 9→4·0, 6→4·5, 1→3 으로 틀림. 12/22 턴사냥 기록)
 * 입력은 min(R,G,B) 밝기 (흰 글자만 밝고, 주황 막대·파란 줄·금색 동전은 어두움). 안드로이드 없이 돌아서 빌드 때 시험함.
 */
class PixelFont(private val glyphs: Map<Char, FloatArray>) {
    /** 기준 화면 크기로 맞춘 밝기 그림 */
    class Gray(val w: Int, val h: Int, val v: FloatArray)
    data class Cell(val c: Char, val score: Float, val margin: Float, val contrast: Float) {
        val blank get() = contrast < 18f || score < 0.5f
    }

    private fun sample(g: Gray, x: Float, y: Float, out: FloatArray): Float {
        val x0 = kotlin.math.floor(x).toInt(); val y0 = kotlin.math.floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        var sum = 0f
        for (j in 0 until H) for (i in 0 until W) {
            fun p(a: Int, b: Int) = g.v[b.coerceIn(0, g.h - 1) * g.w + a.coerceIn(0, g.w - 1)]
            val xx = x0 + i; val yy = y0 + j
            val t = (p(xx, yy) * (1 - fx) + p(xx + 1, yy) * fx) * (1 - fy) + (p(xx, yy + 1) * (1 - fx) + p(xx + 1, yy + 1) * fx) * fy
            out[j * W + i] = t; sum += t
        }
        return normalize(out, sum)
    }

    /** [x],[y] 가 왼쪽 위인 칸에서 [allowed] 중 가장 비슷한 글자 */
    private fun cell(g: Gray, x: Float, y: Float, allowed: String, buf: FloatArray): Cell {
        val sd = sample(g, x, y, buf)
        var bc = '?'; var b1 = -1f; var b2 = -1f
        for (c in allowed) {
            val t = glyphs[c] ?: continue
            var s = 0f
            for (i in buf.indices) s += buf[i] * t[i]
            if (s > b1) { b2 = b1; b1 = s; bc = c } else if (s > b2) b2 = s
        }
        return Cell(bc, b1, if (allowed.length > 1) b1 - b2 else 1f, sd)
    }

    /** 칸들의 점수 합이 가장 큰 이동량 */
    private fun align(g: Gray, xs: List<Pair<Float, String>>, y: Float, r: Float = 3.5f, cx: Float = 0f, cy: Float = 0f): Pair<Float, Float> {
        val buf = FloatArray(W * H)
        var best = -9f; var bx = cx; var by = cy
        val n = (r * 2).toInt()
        for (i in -n..n) for (j in -n..n) {
            val dx = cx + i / 2f; val dy = cy + j / 2f
            var s = 0f
            for ((x, a) in xs) s += cell(g, x + dx, y + dy, a, buf).score
            if (s > best) { best = s; bx = dx; by = dy }
        }
        return bx to by
    }

    /** 오른쪽 끝 %를 기준으로 거꾸로 읽는다. 막대로 숫자를 추정하지 않는다. */
    fun hunger(g: Gray, bar: Int): Int? {
        val buf = FloatArray(W * H)
        fun x(i: Int) = 52f - PITCH * i
        val (dx, dy) = align(g, listOf(x(0) to "%", x(1) to DIGITS), 6f)
        fun digit(i: Int, chars: String) = cell(g, x(i) + dx, 6f + dy, chars, buf)
        if (digit(0, "%").score < 0.74f) return null
        var n = 0
        for (i in 1..3) {
            val d = digit(i, DIGITS)
            if (i > 1 && d.contrast < 22f) break
            if (d.score < 0.71f || d.margin < 0.045f) return null
            n += (d.c - '0') * when (i) { 1 -> 1; 2 -> 10; else -> 100 }
        }
        return n.takeIf { it in 0..100 && kotlin.math.abs(it - bar) <= 7 }
    }

    internal fun tipDigit(g: Gray, x: Float, y: Float): Char? {
        val buf = FloatArray(W * H)
        val (dx, dy) = align(g, listOf(x to DIGITS), y, 1.5f)
        val d = cell(g, x + dx, y + dy, DIGITS, buf)
        return d.c.takeIf { d.score >= 0.72f && d.margin >= 0.035f }
    }

    /** 경험치 줄 (기준 화면 470,860 에서 250×42). 못 읽으면 null. [note] 에 읽은 과정 */
    fun exp(g: Gray, note: (String) -> Unit = {}): Report.Exp? {
        val buf = FloatArray(W * H)
        // 오른쪽 정렬: 십 · 일 · '.' · 소수 4자리 · '%'
        val xs = EXP_X.mapIndexed { i, x -> x to when (i) { 2 -> "."; 7 -> "%"; else -> DIGITS } }
        val (dx, dy) = align(g, xs.drop(1), EXP_Y)
        val cs = xs.map { (x, a) -> cell(g, x + dx, EXP_Y + dy, a, buf) }
        val txt = (if (cs[0].blank) "" else cs[0].c.toString()) + cs.subList(1, 7).joinToString("") { it.c.toString() }
        // 레벨: 'LEV:' 뒤 왼쪽 정렬 두 자리. 태블릿에선 퍼플 조이스틱 원이 앞 숫자를 지나감 → 칸 전체 모양으로 비교하면 선 하나는 견딤
        val (lx, ly) = align(g, LEV_X.map { it to DIGITS }, EXP_Y, 0.5f, dx, dy)
        val lv = LEV_X.map { cell(g, it + lx, EXP_Y + ly, DIGITS, buf) }
        note("%s (최저 %.2f · 차이 %.2f) 레벨 %s (%.2f · %.2f)".format(txt, cs.drop(1).minOf { it.score }, cs.drop(1).minOf { it.margin },
            lv.joinToString("") { if (it.blank) "_" else it.c.toString() }, lv.minOf { it.score }, lv.minOf { it.margin }))
        val used = if (cs[0].blank) cs.drop(1) else cs
        if (used.any { it.score < 0.6f || it.margin < 0.015f }) return null
        val pct = txt.toDoubleOrNull() ?: return null
        val lt = lv.takeWhile { !it.blank }
        val level = if (lt.isEmpty() || lt.any { it.margin < 0.015f }) null else lt.joinToString("") { it.c.toString() }.toInt().takeIf { it in 1..99 }
        return Report.Exp(level, pct)
    }

    /** 구매 목록 아래 'Total : 1,045/2,296,447' 의 앞 숫자 (기준 화면 530,600 에서 170×40) */
    fun total(g: Gray): Int? {
        val buf = FloatArray(W * H)
        val a = "$DIGITS,/"
        val (dx, dy) = align(g, (0 until 3).map { TOTAL_X + it * PITCH to a }, TOTAL_Y)
        val sb = StringBuilder()
        for (i in 0 until 12) {
            val c = cell(g, TOTAL_X + i * PITCH + dx, TOTAL_Y + dy, a, buf)
            if (c.score < 0.6f || c.contrast < 18f) return null
            if (c.c == '/') return sb.toString().replace(",", "").toIntOrNull()
            sb.append(c.c)
        }
        return null
    }

    /** 창고 물건 이름 뒤의 괄호 안 개수. 괄호가 없으면 한 개 */
    fun stock(g: Gray): Int? {
        val buf = FloatArray(W * H)
        fun x(i: Int) = 8f + PITCH * (1 + i)
        val (dx, dy) = align(g, listOf(x(0) to DIGITS), 12f)
        val first = cell(g, x(0) + dx, 12f + dy, DIGITS, buf)
        if (first.blank) {
            // 숫자를 못 읽은 것과 괄호 자체가 없는 것을 구분
            var bright = 0
            for (y in 9 until minOf(31, g.h)) {
                for (xx in 6 until minOf(20, g.w)) {
                    if (g.v[y * g.w + xx] >= 145f) bright++
                }
            }
            return if (bright < 3) 1 else null
        }
        if (first.score < 0.8f || first.contrast < 18f) return null
        var value = 0
        // 숫자는 0.95 이상, 닫는 괄호는 '1'과 0.60 까지 비슷함 (실측 14줄)
        for (i in 0 until 5) {
            val c = cell(g, x(i) + dx, 12f + dy, DIGITS, buf)
            if (c.score < 0.8f || c.contrast < 18f) break
            value = value * 10 + (c.c - '0')
        }
        return value.takeIf { it > 0 }
    }

    /** 물건 한 개 값: 개수 칸 가운데가 (130, 20) 에 오는 150×40 그림에서 ▼ 왼쪽에 오른쪽 정렬된 숫자 */
    fun price(g: Gray): Int? {
        val buf = FloatArray(W * H)
        fun x(i: Int) = 130f - PRICE_DX - i * PITCH
        val (dx, dy) = align(g, (0 until 2).map { x(it) to DIGITS }, 12f)
        var s = ""
        for (i in 0 until 7) {
            val c = cell(g, x(i) + dx, 12f + dy, "$DIGITS,", buf)
            if (c.score < 0.6f || c.contrast < 18f) break
            s = c.c + s
        }
        return s.replace(",", "").toIntOrNull()
    }

    companion object {
        const val W = 11
        const val H = 16
        const val PITCH = 11.25f
        const val ORDER = "0123456789.%,/"
        private const val DIGITS = "0123456789"
        private const val EXP_Y = 13f
        private val EXP_X = List(8) { 124.6f + it * PITCH }
        private val LEV_X = listOf(29f, 40.25f)
        private const val TOTAL_X = 3.75f
        private const val TOTAL_Y = 15f
        private const val PRICE_DX = 51.1f

        /** 평균 0 · 길이 1 로 맞춤. 돌려주는 값 = 원래 표준편차(대비) */
        private fun normalize(a: FloatArray, sum: Float): Float {
            val m = sum / a.size
            var q = 0f
            for (i in a.indices) { a[i] -= m; q += a[i] * a[i] }
            val l = kotlin.math.sqrt(q)
            if (l > 1e-3f) for (i in a.indices) a[i] /= l
            return l / kotlin.math.sqrt(a.size.toFloat())
        }

        /** 8비트 PGM(P5) */
        fun pgm(b: ByteArray): Gray {
            var p = 0
            fun tok(): String {
                while (b[p].toInt().toChar().isWhitespace()) p++
                val s = p; while (!b[p].toInt().toChar().isWhitespace()) p++
                return String(b, s, p - s, Charsets.US_ASCII)
            }
            require(tok() == "P5"); val w = tok().toInt(); val h = tok().toInt(); tok(); p++
            return Gray(w, h, FloatArray(w * h) { (b[p + it].toInt() and 255).toFloat() })
        }

        /** 글자 그림(pixelfont.pgm): [ORDER] 순서로 11×16 칸이 옆으로 이어짐 — 퍼플 녹화 30개에서 평균 냄 */
        fun load(b: ByteArray): PixelFont {
            val g = pgm(b)
            return PixelFont(ORDER.indices.associate { k ->
                val a = FloatArray(W * H) { i -> g.v[(i / W) * g.w + k * W + i % W] }
                normalize(a, a.sum()); ORDER[k] to a
            })
        }
    }
}
