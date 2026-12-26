package com.devdooooo.hunt

/** 마을 구매 전용. 19분 약 1,950발의 상한(+5%)만 올림하고 귀환분을 더한다. */
internal fun arrowBuyBelow(manual: Int, reserve: Int, keep: Int, minutes: Int): Int {
    val floor = maxOf(manual, reserve + 1)
    if (minutes <= 0) return floor
    val denominator = 19 * 100
    val expected = (1950L * minutes * 105 + denominator - 1) / denominator
    return maxOf(floor, minOf(keep.toLong(), reserve + expected).toInt())
}

/** 회복제 판독에 실패한 경우만 다시 읽는다. 실패한 값을 0개로 바꾸지 않는다. */
internal suspend fun retryPotion(
    counts: List<SlotNum.Range>,
    index: Int,
    reread: suspend () -> SlotNum.Range
): List<SlotNum.Range> {
    val first = counts.getOrNull(index) ?: return counts
    if (first.exact != null) return counts
    val next = reread()
    if (next.exact == null) return counts
    return counts.toMutableList().apply { this[index] = next }
}
