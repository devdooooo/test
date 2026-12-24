package com.devdooooo.hunt

/**
 * 사냥 중 소울 1번 → [delayMs] 뒤 힐(또는 익힐) (Doo 12/24).
 * 기다리는 동안 사냥 감시(귀환·텔레포트)는 계속 돌고, HP가 [urgentHp]% 이하로 떨어지면 기다리지 않고 바로 힐
 */
class SoulHeal(private val delayMs: Long, private val urgentHp: Int) {
    private var due = 0L
    /** 소울을 쓰고 힐을 기다리는 중 */
    val waiting get() = due > 0

    fun souled(at: Long) { due = at + delayMs }

    /** 지금 힐을 쓸 차례면 true (한 번만) */
    fun take(now: Long, hp: Int): Boolean {
        if (!waiting || (now < due && hp > urgentHp)) return false
        due = 0L
        return true
    }
}
