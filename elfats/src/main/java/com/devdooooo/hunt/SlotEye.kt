package com.devdooooo.hunt

/** 고른 칸이 맞는지. 틀렸다고 확실할 때만 [WRONG] (Doo: 틀린 것만 빨간색) */
enum class Fit { OK, UNSURE, WRONG }

/** 물건·기능마다 맞는 그림. [near] = 틀렸다고 말하지 않을 비슷한 것, [runsOut] = 다 쓰면 칸이 비는 물건 */
class Want(val fits: Set<Icon>, val near: Set<Icon> = emptySet(), val runsOut: Boolean = false) {
    fun check(s: Seen): Fit = when {
        s.icon in fits -> Fit.OK
        s.empty -> if (runsOut || !s.surelyEmpty) Fit.UNSURE else Fit.WRONG
        // 재사용 대기·가림으로 조금 덜 닮았어도 가장 닮은 것이 맞는 그림
        s.top?.key in fits && s.top!!.value >= 0.72f && s.top.value - (s.scores.filterKeys { it !in fits }.values.maxOrNull() ?: 0f) >= 0.10f -> Fit.OK
        s.icon != null && s.icon !in near && s.top!!.value >= 0.88f && s.best(fits) <= 0.75f -> Fit.WRONG
        else -> Fit.UNSURE
    }

    companion object {
        private val ALL = mapOf(
            KeyItem.TELE to Want(setOf(Icon.TELE), runsOut = true),
            KeyItem.TALK to Want(setOf(Icon.TALK)),
            KeyItem.RET to Want(setOf(Icon.RET), runsOut = true),   // 혈맹 귀환 주문서도 그림이 같음 (공식 사전)
            KeyItem.TP to Want(setOf(Icon.TP, Icon.TELEPORT), runsOut = true),
            KeyItem.ARROW to Want(setOf(Icon.ARROW), runsOut = true),
            KeyItem.RED to Want(setOf(Icon.RED), near = setOf(Icon.ORANGE), runsOut = true),
            KeyItem.HEAL to Want(setOf(Icon.HEAL, Icon.EXTRA, Icon.GREATER)),
            KeyItem.WHET to Want(setOf(Icon.WHET), runsOut = true),
            KeyItem.PARTY to Want(setOf(Icon.PARTY)),
            KeyItem.SOUL to Want(setOf(Icon.SOUL)),
            KeyItem.GHEAL to Want(setOf(Icon.EXTRA, Icon.GREATER), near = setOf(Icon.HEAL)),
            KeyItem.DEBUFF to Want(setOf(Icon.REMOVE)))
        fun of(i: KeyItem) = ALL.getValue(i)
    }
}
