package com.devdooooo.hunt

import android.content.Context
import kotlin.math.sqrt

/**
 * 버프창의 파란물약(육각별) 켜짐·꺼짐 (Doo 12/24, 그림 확인받음).
 * 켜진 버프는 윗줄에 밝게, 꺼진 버프는 아랫줄에 어둡게 나오고 순서는 매번 바뀜 → 모양으로 자리를 찾고, 줄과 밝기로 켜짐·꺼짐을 정함.
 * 녹화 19개(폰·태블릿): 육각별 0.65 이상(가려지거나 눈밭이면 더 낮음), 다른 그림 0.55 이하. 선 밝기는 꺼짐 80 이하, 켜짐 220 이상.
 */
class BluePotion(private val tpl: PixelFont.Gray) {
    enum class State { ON, OFF, UNKNOWN }

    private val n = tpl.w * tpl.h
    private val mean = tpl.v.average().toFloat()
    private val norm = sqrt(tpl.v.sumOf { ((it - mean) * (it - mean)).toDouble() })
    /** 마지막 판독 (기록용) */
    @Volatile var last = ""; private set

    /** [g] = 기준 좌표 ([X],[Y])부터 [W]×[H] 의 max(R,G,B) 밝기. 창이 가렸거나 육각별이 없으면 UNKNOWN */
    fun read(g: PixelFont.Gray): State {
        var best = 0.0; var bx = 0; var by = 0
        for (y in ROWS) for (x in 0..g.w - tpl.w) {
            val s = score(g, x, y)
            if (s > best) { best = s; bx = x; by = y }
        }
        val a = FloatArray(n) { g.v[(by + it / tpl.w) * g.w + bx + it % tpl.w] }.also { it.sort() }
        val line = a[n * 9 / 10]
        val st = when {
            best < MIN -> State.UNKNOWN
            by in OFF_ROW && line < 100f -> State.OFF
            by in ON_ROW && line > 180f -> State.ON
            else -> State.UNKNOWN
        }
        last = "%.2f 밝기 %.0f @%d,%d %s".format(best, line, bx, by, st)
        return st
    }

    /** 밝기·대비와 상관없는 모양 일치율 (-1~1) */
    private fun score(g: PixelFont.Gray, x: Int, y: Int): Double {
        var sum = 0f; var sq = 0f; var dot = 0f
        for (j in 0 until tpl.h) {
            var o = (y + j) * g.w + x; var t = j * tpl.w
            repeat(tpl.w) { val v = g.v[o++]; sum += v; sq += v * v; dot += v * (tpl.v[t++] - mean) }
        }
        val dev = sq - sum * sum / n
        return if (dev < n) 0.0 else dot / (sqrt(dev.toDouble()) * norm)
    }

    companion object {
        const val X = 430f; const val Y = 0f; const val W = 820; const val H = 95
        /** 퀵슬롯 위 F1·F2·F3 탭 글자 자리 */
        const val TAB_X = 1590f; const val TAB_Y = 835f; const val TAB_W = 130; const val TAB_H = 35
        private const val MIN = 0.62
        private val ON_ROW = 1..8
        private val OFF_ROW = 51..58
        private val ROWS = ON_ROW + OFF_ROW
        private var one: BluePotion? = null

        @Synchronized fun of(ctx: Context) = one
            ?: BluePotion(PixelFont.pgm(ctx.assets.open("buff/blue_potion.pgm").use { it.readBytes() })).also { one = it }

        /** 지금 열린 퀵슬롯 탭 (1~3). 열린 탭 글자만 밝음 (녹화: 157 이상, 닫힌 탭 55 이하). 가려져 있으면 null */
        fun openTab(g: PixelFont.Gray): Int? {
            val v = listOf(16, 61, 106).map { c ->
                val a = FloatArray(21 * 13) { g.v[(13 + it / 21) * g.w + c - 10 + it % 21] }.also { it.sort() }
                a[a.size * 85 / 100]
            }
            val i = v.indices.maxByOrNull { v[it] }!!
            return if (v[i] >= 130f && v.indices.all { it == i || v[it] <= 100f }) i + 1 else null
        }
    }
}
