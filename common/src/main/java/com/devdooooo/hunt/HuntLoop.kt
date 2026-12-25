package com.devdooooo.hunt

private const val HUNT_MINUTE_MS = 60_000L

/** 이번 사냥 시작부터 설정한 시간이 지났는지 확인 */
fun huntLoopDue(on: Boolean, min: Int, startAt: Long, now: Long): Boolean {
    if (!on || min !in 1..600) return false
    if (startAt <= 0L || now < startAt) return false
    return now - startAt >= min * HUNT_MINUTE_MS
}

/** 시간 귀환으로 이어진 사냥 시간을 합쳐서 멈춤 시각 확인 */
fun huntStopDue(
    min: Int,
    carryMs: Long,
    startAt: Long,
    now: Long
): Boolean {
    if (min !in 1..600) return false
    if (startAt <= 0L || now < startAt) return false

    val limitMs = min * HUNT_MINUTE_MS
    val remainingMs = limitMs - carryMs.coerceAtLeast(0L)
    return remainingMs <= 0L || now - startAt >= remainingMs
}

/** 시간 귀환만 사냥 시간을 이어서 세고 다른 귀환이면 새로 시작 */
fun nextHuntCarryMs(
    loopBack: Boolean,
    carryMs: Long,
    startAt: Long,
    endAt: Long
): Long {
    if (!loopBack || startAt <= 0L || endAt < startAt) return 0L

    val elapsedMs = endAt - startAt
    val previousMs = carryMs.coerceAtLeast(0L)
    return if (previousMs > Long.MAX_VALUE - elapsedMs) {
        Long.MAX_VALUE
    } else {
        previousMs + elapsedMs
    }
}
