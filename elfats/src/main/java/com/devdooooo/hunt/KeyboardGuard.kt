package com.devdooooo.hunt

/** 창 목록을 읽지 못한 경우(null)는 키보드가 사라졌다는 증거로 쓰지 않는다. */
internal class KeyboardGuard {
    private var since: Long? = null
    private var attempts = 0
    private var last: Long? = null
    private var logged = false
    private var holds = 0

    /** 앱이 직접 입력하는 동안은 3초 자동 내리기만 쉼 (겹쳐 불러도 됨). 끝난 때부터 3초를 새로 셈 */
    fun hold(now: Long, on: Boolean) {
        holds = (holds + if (on) 1 else -1).coerceAtLeast(0)
        if (holds == 0 && since != null) since = now
    }

    fun observe(now: Long, visible: Boolean?, active: Boolean) {
        if (visible == false) {
            attempts = 0
            logged = false
            last = null
        }
        since = if (active && visible == true) since ?: now else null
    }

    fun due(now: Long, urgent: Boolean): Boolean {
        val start = since ?: return false
        if (last?.let { now - it < 500 } == true) return false
        return urgent || (holds == 0 && now - start >= 3000 && !logged)
    }

    fun attempt(now: Long, urgent: Boolean, active: Boolean, verify: () -> Boolean?,
                failed: () -> Unit, back: () -> Unit): Boolean {
        if (!active || !due(now, urgent)) return false
        val present = runCatching(verify).getOrNull()
        observe(now, present, active)
        if (present != true) return false
        if (!urgent && attempts >= 3) {
            logged = true
            failed()
            return false
        }
        if (!urgent) attempts++
        since = now
        last = now
        runCatching(back)
        return true
    }
}
