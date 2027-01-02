package com.devdooooo.hunt

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 채팅창에서 새로 올라온 획득 줄의 개수 */
data class Picked(val nalppa: Int = 0, val mamul: Int = 0) {
    val any get() = nalppa + mamul > 0
    operator fun plus(o: Picked) = Picked(nalppa + o.nalppa, mamul + o.mamul)
}

/**
 * 채팅창 아래 네 줄에서 '날이 빠진 무기 획득' · '마물의 기운 획득' 안내를 셈 (Doo 1/1).
 *  - 직전 화면의 줄과 비교해 새로 올라온 줄만 봄. 처음 본 화면의 줄은 이전 것이라 안 셈
 *  - 줄 맨 앞이 물건 이름이고, 뒤에 '획득'이 있고, 연노란 안내 글자일 때만 (혈맹·일반 채팅은 흰색·연두색)
 * 안드로이드 없이 돌아서 빌드 때 시험함. 들어오는 그림은 [W]×[H] RGBA (기준 화면 [X],[Y] 부터)
 */
class PickupReader(names: PixelFont.Gray, private val font: PixelFont) {
    private class Tpl(val w: Int, val v: FloatArray)
    private fun cut(g: PixelFont.Gray, n: Int, w: Int) = Tpl(w, normalized(FloatArray(w * TH) { g.v[(n * TH + it / w) * g.w + it % w] }))
    private val nalppa = cut(names, 0, 106)
    private val mamul = cut(names, 1, 78)
    private val mamulStart = cut(names, 3, 42)
    private val got = cut(names, 2, 47)

    private class Frame(val px: ByteArray) {
        val v = FloatArray(W * H) { maxOf(px[it * 4].toInt() and 255, px[it * 4 + 1].toInt() and 255, px[it * 4 + 2].toInt() and 255).toFloat() }
        /** 줄마다 밝은 글자 점 */
        val lines = Array(LINES) { k ->
            val bits = LongArray(ROW * WORDS)
            for (r in 0 until ROW) {
                val start = (top(k) - 3 + r) * W
                for (x in 0 until W) if (v[start + x] > 165f) {
                    val i = r * WORDS + x / 64
                    bits[i] = bits[i] or (1L shl (x % 64))
                }
            }
            bits
        }
        val empty = BooleanArray(LINES) { k -> lines[k].sumOf { it.countOneBits() } < 40 }
    }

    private var prev: Frame? = null
    /** 직전 화면과 하나도 안 이어진 화면. 잠깐 가려진 것일 수 있어 다음 화면까지 보고 정함 */
    private var odd: Frame? = null

    /** 이름은 맞는데 '획득'이 없는 줄을 봄 — 실제 문구가 다른지 기록으로 확인하려고 */
    var strange: String? = null

    fun reset() { prev = null; odd = null }

    fun feed(px: ByteArray): Picked {
        if (px.size != W * H * 4) return Picked()
        val cur = Frame(px)
        if (cur.empty.all { it }) return Picked()   // 화면 전환 중
        val before = prev ?: run { prev = cur; return Picked() }
        moved(before, cur)?.let { n -> prev = cur; odd = null; return count(cur, n) }
        val o = odd ?: run { odd = cur; return Picked() }
        prev = cur; odd = null
        return count(o, LINES) + count(cur, moved(o, cur) ?: LINES)
    }

    /** [a] 에서 [b] 로 몇 줄 올라갔는지. 이어진 줄이 없으면 null */
    private fun moved(a: Frame, b: Frame): Int? {
        val d = (0 until LINES).map { s ->
            val each = (0 until LINES - s).mapNotNull { k -> differ(a, k + s, b, k) }
            each.maxOrNull() ?: 1f
        }
        val best = d.minOrNull()!!
        if (best >= 0.55f) return null
        return d.indexOfFirst { it < 0.55f && it < best + 0.08f }
    }

    /** 두 줄의 글자가 다른 정도 0..1. 둘 다 빈 줄이면 null */
    private fun differ(a: Frame, ka: Int, b: Frame, kb: Int): Float? {
        if (a.empty[ka] && b.empty[kb]) return null
        val x = a.lines[ka]; val y = b.lines[kb]
        var best = 1f
        for (dy in -1..1) {
            var or = 0; var xor = 0
            for (i in 2 * WORDS until (ROW - 2) * WORDS) {
                val p = x[i + dy * WORDS]
                val q = y[i]
                or += (p or q).countOneBits()
                xor += (p xor q).countOneBits()
            }
            if (or > 0) best = minOf(best, xor.toFloat() / or)
        }
        return best
    }

    /** 아래 [n] 줄의 획득 개수 */
    private fun count(f: Frame, n: Int): Picked {
        var sum = Picked()
        for (k in LINES - n until LINES) if (!f.empty[k]) sum += line(f, k)
        return sum
    }

    private class At(val score: Float, val x: Int, val y: Int)

    private fun line(f: Frame, k: Int): Picked {
        val a = search(f, nalppa, NAL_X - 8..NAL_X + 8, top(k) - 6..top(k) + 6)
        val b = search(f, mamul, MAM_X - 8..MAM_X + 8, top(k) - 6..top(k) + 6)
        val m = if (a.score >= b.score) a else b
        val t = if (m === a) nalppa else mamul
        if (m.score < 0.72f || !yellow(f, m, t.w)) return Picked()
        // '의 기운' 앞의 '마물'도 확인해야 회복 안내를 기록하지 않는다.
        if (m === b && search(f, mamulStart, m.x - 44..m.x - 40, m.y - 1..m.y + 1).score < 0.72f) return Picked()
        val end = m.x + t.w
        val g = search(f, got, end..minOf(end + 110, W - got.w), m.y - 2..m.y + 2)
        if (g.score < 0.72f) { strange = if (m === a) "날빠" else "마물"; return Picked() }
        if (m === a) return Picked(nalppa = quantity(f, end, g.x, m.y))
        return Picked(mamul = quantity(f, end, g.x, m.y))
    }

    /** '이름 (3) 획득' 의 3. 괄호가 없거나 못 읽으면 1 */
    private fun quantity(f: Frame, end: Int, gotX: Int, y: Int): Int {
        if (gotX - end < 34) return 1
        // PixelFont.stock: 여는 괄호 칸이 (8, 12) 에서 시작하는 그림
        val x0 = gotX - PixelFont.PITCH   // '획득' 앞 빈칸
        var best = 1; var seen = 0
        for (digits in 1..2) {
            val left = (x0 - (digits + 2) * PixelFont.PITCH - 8f).roundToInt()
            val g = PixelFont.Gray(100, 40, FloatArray(4000) { i ->
                val x = left + i % 100; val yy = y - 10 + i / 100
                // 괄호 앞 이름과 뒤 '획득'은 가림
                if (x < end + 3 || x >= gotX - 3 || yy !in 0 until H) 60f else f.v[yy * W + x]
            })
            val n = font.stock(g) ?: continue
            if (n in 2..99 && n.toString().length == digits) { best = n; seen++ }
        }
        return if (seen == 1) best else 1
    }

    private fun yellow(f: Frame, m: At, w: Int): Boolean {
        var n = 0; var r = 0; var g = 0; var b = 0
        for (y in m.y until m.y + TH) for (x in m.x until m.x + w) {
            val i = y * W + x
            if (f.v[i] < 165f) continue
            n++; r += f.px[i * 4].toInt() and 255; g += f.px[i * 4 + 1].toInt() and 255; b += f.px[i * 4 + 2].toInt() and 255
        }
        return n >= 30 && r - b > 22 * n && r >= g - 3 * n
    }

    private fun search(f: Frame, t: Tpl, xs: IntRange, ys: IntRange): At {
        var best = At(-1f, 0, 0)
        for (y in ys) for (x in xs) {
            if (x < 0 || y < 0 || x + t.w > W || y + TH > H) continue
            // 넓어진 탐색 범위에서는 일부 점으로 후보를 먼저 걸러낸다.
            if (xs.last - xs.first >= 16) {
                var dot = 0f
                var energy = 0f
                for (j in 0 until TH step 4) {
                    val p = (y + j) * W + x
                    for (i in 0 until t.w step 4) {
                        val v = f.v[p + i] - 100f
                        dot += v * t.v[j * t.w + i]
                        energy += v * v
                    }
                }
                if (dot < 0f || dot * dot < 0.005f * energy) continue
            }
            var s = 0f; var q = 0f; var c = 0f
            for (j in 0 until TH) {
                val p = (y + j) * W + x; val o = j * t.w
                for (i in 0 until t.w) { val v = f.v[p + i]; s += v; q += v * v; c += v * t.v[o + i] }
            }
            val n = t.w * TH
            val sd = sqrt(max(q - s * s / n, 1f))
            if (c / sd > best.score) best = At(c / sd, x, y)
        }
        return best
    }

    companion object {
        fun chatRect(lm: Layout.M) = intArrayOf(
            lm.x(X.toFloat()).roundToInt(), lm.y(Y.toFloat()).roundToInt(),
            (W * lm.s).roundToInt(), (H * lm.s).roundToInt()
        )

        /** 기준 화면에서 읽는 자리 */
        const val X = 695; const val Y = 931; const val W = 460; const val H = 120
        private const val LINES = 4
        private const val WORDS = (W + 63) / 64
        private const val ROW = 24
        private const val TH = 22
        private const val NAL_X = 62
        private const val MAM_X = 54
        /** [k]번째 줄의 글자 위쪽 (게임 글자 줄 20px × 4/3) */
        private fun top(k: Int) = 10 + (k * 80 / 3f).roundToInt()

        private fun normalized(a: FloatArray): FloatArray {
            val m = a.sum() / a.size
            var q = 0f
            for (i in a.indices) { a[i] -= m; q += a[i] * a[i] }
            val sd = sqrt(q)
            for (i in a.indices) a[i] /= sd
            return a
        }
    }
}
