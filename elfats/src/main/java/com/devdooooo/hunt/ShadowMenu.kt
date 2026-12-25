package com.devdooooo.hunt

import kotlin.math.abs

/**
 * 공간의 일그러짐 대화창 맨 아래의 그림자 신전 묶음 읽기.
 *   그림자 신전        ← 흰 제목
 *   그림자 신전 1층 / 그림자 신전 2층 / 그림자 신전:심연   ← 고를 수 있으면 노랑, 없으면 흰색
 * 노란 줄만 위에서부터 세면, 한 줄이 흰색일 때 대화창 아래 금색 테두리를 심연으로 잘못 골랐음 (12/25 접는 폰 리포트).
 * 그래서 색과 상관없이 글자 줄을 모두 찾고, 맨 아래에서부터 줄 간격이 맞는 네 줄(제목 + 세 줄)만 인정함
 */
object ShadowMenu {
    /** 글자 줄 하나 (받은 그림 안의 px). [yellow] = 밝은 점 중 노란 점 비율 */
    class Line(val top: Int, val bottom: Int, val left: Int, val right: Int, val yellow: Double) {
        val y get() = (top + bottom) / 2f
        val on get() = yellow >= YELLOW
    }

    const val YELLOW = 0.3
    /** 글자가 나오는 곳의 아래 끝과 줄 간격 (기준 화면). 그 아래 640 부근은 금색 테두리 */
    const val TEXT_BOTTOM = 610f
    const val PITCH = 26f

    /** 그림([px] = ARGB, [w]×[h])의 글자 줄들 (위→아래). [sc] = 기준 화면 대비 배율 */
    fun lines(px: IntArray, w: Int, h: Int, sc: Float): List<Line> {
        // (일그러짐 대화의 노란 글씨는 연한 노랑 ≈ RGB(190,190,155) — 예전 기준 R-B≥60은 너무 빡빡했음, v0.33.0 녹화)
        val bright = IntArray(h); val yel = IntArray(h); val lx = IntArray(h) { Int.MAX_VALUE }; val rx = IntArray(h) { -1 }
        for (y in 0 until h) {
            var x = 0
            while (x < w) {
                val c = px[y * w + x]
                val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val bl = c and 0xff
                if (r >= 140 && g >= 130) {
                    bright[y]++
                    if (x < lx[y]) lx[y] = x; if (x > rx[y]) rx[y] = x
                    if ((r + g) / 2 - bl >= 30 && abs(r - g) <= 45) yel[y]++
                }
                x += 2
            }
        }
        val out = ArrayList<Line>()
        var y = 0
        while (y < h) {
            if (bright[y] < 3) { y++; continue }
            var e = y; var gap = 0; var bt = 0; var yt = 0; var l = Int.MAX_VALUE; var rr = -1
            while (e < h && gap <= 2) { if (bright[e] >= 3) { gap = 0; bt += bright[e]; yt += yel[e]; l = minOf(l, lx[e]); rr = maxOf(rr, rx[e]) } else gap++; e++ }
            val bot = e - gap
            if (bot - y >= 8 * sc && bot - y <= 34 * sc && rr - l >= 60 * sc && bt >= 20) out += Line(y, bot, l, rr, yt.toDouble() / bt)
            y = e
        }
        return out
    }

    /** 맨 아래에서부터 [흰 제목, 1층, 2층, 심연] 네 줄. 간격이 안 맞거나 바로 아래에 줄이 더 있으면 null (→ 누르지 않고 다시 읽음) */
    fun rows(ls: List<Line>, sc: Float): List<Line>? {
        fun step(a: Line, b: Line) = abs(b.y - a.y - PITCH * sc) <= 5 * sc
        for (i in ls.size - 4 downTo 0) {
            val g = ls.subList(i, i + 4)
            if (g[0].on || !(0..2).all { step(g[it], g[it + 1]) }) continue
            // 제목 위는 한 줄 비어 있음. 이어진 글(설명)의 일부면 아님
            if (i > 0 && step(ls[i - 1], g[0])) continue
            if (i + 4 < ls.size && step(g[3], ls[i + 4])) continue
            return g
        }
        return null
    }
}
