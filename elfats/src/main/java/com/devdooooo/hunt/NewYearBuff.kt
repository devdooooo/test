package com.devdooooo.hunt

/** RGB 배열에서 초록 효과에 해당하는 점의 비율을 구한다. */
internal fun greenShare(px: FloatArray): Float {
    val count = px.size / 3
    if (count == 0) return 0f
    var green = 0
    for (i in 0 until count) {
        val j = i * 3
        val g = px[j + 1]
        if (g - px[j] > 12f && g - px[j + 2] > 12f) green++
    }
    return green.toFloat() / count
}

/** 깃발을 최대 세 번 누르고 초록 효과나 새해 버프 아이콘을 확인한다. */
internal suspend fun tryNewYearBuff(
    findFlag: suspend () -> Pair<Float, Float>?,
    fallback: () -> Pair<Float, Float>?,
    tap: suspend (Float, Float) -> Unit,
    icon: suspend () -> Boolean,
    green: suspend (Float, Float) -> Float?,
    clock: () -> Long,
    waitMs: suspend (Long) -> Unit,
    attempt: suspend (Int) -> Unit = {}
): Boolean {
    var lastFlag: Pair<Float, Float>? = null

    for (n in 1..3) {
        attempt(n)
        val findEnd = clock() + if (n == 1) 1500L else 0L
        var flag = findFlag()
        while (flag == null && clock() < findEnd) {
            waitMs(150L)
            flag = findFlag()
        }

        // 초록 효과에 가리면 앞서 찾은 자리를 쓴다.
        if (flag != null) lastFlag = flag
        val target = flag ?: lastFlag ?: fallback()
        if (target == null) {
            if (n < 3) waitMs(250L)
            continue
        }

        // 다른 사람이 만든 초록 효과가 사라질 때까지 기다린다.
        val (x, y) = target
        val clearEnd = clock() + 3000L
        var before = green(x, y)
        while (before != null && before >= 0.03f) {
            val remaining = clearEnd - clock()
            if (remaining <= 0L) break
            waitMs(minOf(250L, remaining))
            before = green(x, y)
        }
        val useGreen = before != null && before < 0.03f

        // 기존 버프가 있으면 아이콘만으로 갱신 여부를 알 수 없다.
        val hadIcon = icon()
        tap(x, y)
        val end = clock() + 3000L
        var consecutive = 0
        while (clock() < end) {
            if (!hadIcon && icon()) return true
            if (useGreen) {
                val share = green(x, y)
                consecutive = if (share != null && share >= 0.06f) {
                    consecutive + 1
                } else {
                    0
                }
                if (consecutive >= 2) return true
            }
            val remaining = end - clock()
            if (remaining > 0L) waitMs(minOf(250L, remaining))
        }

        // 초록 효과를 못 봐도 기존 버프가 남아 있으면 더 누르지 않는다.
        if (hadIcon && icon()) return true
    }
    return false
}
