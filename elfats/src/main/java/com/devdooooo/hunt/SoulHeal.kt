package com.devdooooo.hunt

/**
 * 사냥 중 소울 세트 (Doo 12/24): 소울 1번 → [delayMs] 뒤 힐 [shots]번 ([GAP_MS] 간격). 익힐은 1번, 일반 힐은 2번. 힐 옵션과 별개.
 * 기다리는 동안 사냥 감시(귀환·텔레포트)는 계속 돌고, HP가 [urgentHp]% 이하로 떨어지면 첫 힐은 기다리지 않고 바로
 */
class SoulHeal(private val delayMs: Long, private val urgentHp: Int, private val shots: Int = 1) {
    private var due = 0L
    private var left = 0
    /** 세트의 힐이 아직 남아 있음 */
    val waiting get() = left > 0

    fun souled(at: Long) { due = at + delayMs; left = shots }

    /** 다음 힐까지 남은 시간 (기다리는 중이 아니면 [other]) */
    fun wait(now: Long, other: Long) = if (waiting) (due - now).coerceIn(50, other) else other

    /** 지금 세트의 힐을 쓸 차례면 true */
    fun take(now: Long, hp: Int): Boolean {
        if (!waiting || (now < due && (left < shots || hp > urgentHp))) return false
        left--; due = now + GAP_MS
        return true
    }

    companion object { const val GAP_MS = 1000L }
}
