package com.devdooooo.hunt

/** 창 목록을 읽지 못한 경우(null)는 키보드가 사라졌다는 증거로 쓰지 않는다. */
internal class KeyboardGuard {
    private var since: Long? = null
    private var attempts = 0
    private var last: Long? = null
    private var logged = false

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
        return urgent || (now - start >= 3000 && !logged)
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
