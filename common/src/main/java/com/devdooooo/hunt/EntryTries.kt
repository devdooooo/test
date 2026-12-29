package com.devdooooo.hunt

/** 사냥터 입장에 실패함 → 귀환한 뒤 [EntryTries] 규칙대로 */
class EntryFail(val msg: String) : Exception(msg)

internal suspend fun enterHunt(pcRoom: Boolean, moving: Boolean, pcGo: suspend () -> Boolean,
    teleport: suspend () -> Unit, enter: suspend () -> Unit) {
    if (pcRoom) {
        if (!pcGo()) throw EntryFail("PC방 사냥터에 도착하지 못했어요")
    } else {
        if (moving) teleport()
        enter()
    }
}

/** 입장에 실패하고 마을에 돌아온 뒤 할 일 */
enum class EntryNext { AGAIN, REST, STOP }

/** 입장 실패 규칙 (Doo 12/29): 5초 뒤 다시, 3번 실패하면 5분 쉬고 처음부터, 또 3번 실패하면 멈춤 */
class EntryTries {
    var fails = 0
        private set
    private var rested = false

    fun failed(): EntryNext {
        if (++fails < LIMIT) return EntryNext.AGAIN
        if (rested) return EntryNext.STOP
        rested = true
        fails = 0
        return EntryNext.REST
    }

    fun reset() {
        fails = 0
        rested = false
    }

    companion object {
        const val LIMIT = 3
        const val AGAIN_MS = 5_000L
        const val REST_MS = 300_000L
    }
}
