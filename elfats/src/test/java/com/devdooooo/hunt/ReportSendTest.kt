package com.devdooooo.hunt

import org.junit.Test

class ReportSendTest {
    @Test fun once() {
        val state = ReportSend()
        var calls = 0
        lateinit var finish: (Boolean) -> Unit
        repeat(2) { state.submit { calls++; finish = it } }
        check(calls == 1 && state.label == "보내는 중")
        finish(false)
        check(state.label == "다시 보내기")
        state.submit { throw IllegalStateException() }
        check(state.label == "다시 보내기")
        state.submit { it(true); it(false) }
        state.submit { calls++ }
        check(calls == 1 && state.label == "보냈어요")
    }
}
