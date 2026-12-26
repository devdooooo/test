package com.devdooooo.hunt

/** 누르기 전부터 채팅에 남아 있던 PC방 안내 줄은 제외 */
class PcOnly(before: List<Float>) {
    private var count = before.size
    private var bottom = before.maxOrNull()

    fun isNew(tops: List<Float>): Boolean {
        val y = tops.maxOrNull() ?: return false
        val prev = bottom
        val fresh = prev == null || y > prev + 6f ||
            (tops.size > count && atBottom(tops))

        // 같은 자리에서 윗줄만 잠깐 안 읽히면 예전 줄 수를 유지
        count = if (prev != null && kotlin.math.abs(y - prev) <= 6f)
            maxOf(count, tops.size) else tops.size
        bottom = y
        return fresh
    }

    companion object {
        /** 채팅 맨 아래 자리에 안내 줄이 있는지 */
        fun atBottom(tops: List<Float>) = tops.any { it >= 1005f }
    }
}
