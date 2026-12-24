package com.devdooooo.hunt

/** 퀵슬롯 위 F1·F2·F3 탭 글자로 지금 열린 탭 읽기 */
object SlotTab {
    /** 글자 자리 (기준 화면) */
    const val X = 1590f; const val Y = 835f; const val W = 130; const val H = 35

    /** 지금 열린 퀵슬롯 탭 (1~3). 열린 탭 글자만 밝음 (녹화: 157 이상, 닫힌 탭 55 이하). 가려져 있으면 null */
    fun read(g: PixelFont.Gray): Int? {
        val v = listOf(16, 61, 106).map { c ->
            val a = FloatArray(21 * 13) { g.v[(13 + it / 21) * g.w + c - 10 + it % 21] }.also { it.sort() }
            a[a.size * 85 / 100]
        }
        val i = v.indices.maxByOrNull { v[it] }!!
        return if (v[i] >= 130f && v.indices.all { it == i || v[it] <= 100f }) i + 1 else null
    }
}
