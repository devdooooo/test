package com.devdooooo.hunt

import org.junit.Test

class KeyboardGuardTest {
    private val guard = KeyboardGuard()
    private var clicks = 0
    private var logs = 0
    private fun tryAt(at: Long, visible: Boolean? = true, active: Boolean = true, urgent: Boolean = false) =
        guard.attempt(at, urgent, active, { visible }, { logs++ }, { clicks++ })

    @Test fun timing() {
        guard.observe(0, true, true)
        check(!tryAt(2900) && tryAt(3001))
        check(!tryAt(3010, urgent = true))
        check(tryAt(6002) && tryAt(9003))
        check(!tryAt(12004) && !tryAt(15005) && logs == 1 && clicks == 3)
        check(tryAt(15006, urgent = true))
        guard.observe(16000, false, true)
        guard.observe(17000, true, true)
        check(tryAt(20001))
    }

    @Test fun noBlindBack() {
        for (visible in listOf(null, false)) {
            guard.observe(0, visible, true)
            check(!tryAt(4000))
            guard.observe(5000, true, true)
            check(!tryAt(8100, visible))
        }
        guard.observe(10000, true, true)
        check(!tryAt(14000, active = false))
        check(!guard.attempt(15000, false, true, { error("목록 없음") }, {}, { clicks++ }))
        check(clicks == 0)
    }

    @Test fun danger() {
        guard.observe(0, true, true)
        check(!tryAt(100, active = false, urgent = true))
        check(guard.attempt(100, true, true, { true }, {}, { clicks++; error("실패") }))
        check(clicks == 1)
    }
}
