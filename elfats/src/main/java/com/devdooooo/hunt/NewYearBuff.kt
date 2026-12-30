package com.devdooooo.hunt

/** 깃발을 최대 세 번 누르고 새 버프 메시지를 확인한다. */
internal suspend fun tryNewYearBuff(
    findFlag: suspend () -> Pair<Float, Float>?,
    fallback: () -> Pair<Float, Float>?,
    tap: suspend (Float, Float) -> Unit,
    received: suspend () -> Boolean,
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

        tap(target.first, target.second)
        val end = clock() + 3000L
        while (clock() < end) {
            if (received()) return true
            val remaining = end - clock()
            if (remaining > 0L) waitMs(minOf(250L, remaining))
        }
    }
    return false
}
