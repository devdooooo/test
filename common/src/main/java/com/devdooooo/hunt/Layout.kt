package com.devdooooo.hunt

import kotlin.math.max
import kotlin.math.min

/**
 * 화면 배치 맞추기. 퍼플 원격 화면은 게임(4:3)을 가운데에 꽉 차게 그림.
 * 기준 = 폰 녹화 2340×1080 (게임 x 450~1890). 템플릿·영역·기본 위치는 모두 이 기준 좌표.
 * 태블릿처럼 비율이 다르면 게임 위치·크기가 달라지므로 기준 ↔ 실제 화면을 이걸로 바꿈.
 */
object Layout {
    const val CW = 2340
    const val CH = 1080
    const val CGX = 450   // 기준 화면에서 게임 왼쪽

    /** gx, gy = 실제 화면의 게임 왼쪽 위, s = 실제 px / 기준 px */
    data class M(val gx: Float, val gy: Float, val s: Float) {
        fun x(cx: Float) = gx + (cx - CGX) * s
        fun y(cy: Float) = gy + cy * s
        fun cx(dx: Float) = (dx - gx) / s + CGX
        fun cy(dy: Float) = (dy - gy) / s
        /** 펼친 접는 폰처럼 4:3 보다 세로로 길어 게임 위아래가 남는 화면 (일반 폰·태블릿은 좌우가 남음) */
        val fold get() = gy >= 1f
    }

    fun of(w: Int, h: Int): M {
        val gw: Float; val gh: Float
        if (w.toLong() * 3 >= h.toLong() * 4) { gh = h.toFloat(); gw = gh * 4f / 3f } else { gw = w.toFloat(); gh = gw * 3f / 4f }
        return M((w - gw) / 2f, (h - gh) / 2f, gh / CH)
    }

    /** 가로 화면 기준 (긴 쪽 = 가로) */
    fun ofScreen(w: Int, h: Int) = of(max(w, h), min(w, h))
}
