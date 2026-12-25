package com.devdooooo.hunt

sealed class LiveKind {
    object Toggle : LiveKind()

    data class Num(
        val min: Int,
        val max: Int,
        val step: Int = 1,
        val unit: String = "",
        val zeroOff: Boolean = false
    ) : LiveKind() {
        init {
            require(min <= max && step > 0)
        }
    }

    data class Pick(
        val names: List<String>,
        val allowed: (Prefs, Int) -> Boolean = { _, _ -> true }
    ) : LiveKind() {
        init {
            require(names.isNotEmpty())
        }
    }

    fun clamp(value: Int): Int = when (this) {
        Toggle -> value.coerceIn(0, 1)
        is Num -> value.coerceIn(min, max)
        is Pick -> value.coerceIn(0, names.lastIndex)
    }
}

data class LiveItem(
    val name: String,
    val now: Boolean,
    val kind: LiveKind,
    val get: (Prefs) -> Int,
    val set: (Prefs, Int) -> Unit
)

fun liveToggle(
    name: String,
    now: Boolean = true,
    get: (Prefs) -> Boolean,
    set: (Prefs, Boolean) -> Unit
) = LiveItem(
    name,
    now,
    LiveKind.Toggle,
    { if (get(it)) 1 else 0 },
    { p, v -> set(p, v != 0) }
)

fun liveNum(
    name: String,
    min: Int,
    max: Int,
    step: Int = 1,
    unit: String = "",
    zeroOff: Boolean = false,
    now: Boolean = true,
    get: (Prefs) -> Int,
    set: (Prefs, Int) -> Unit
) = LiveItem(
    name,
    now,
    LiveKind.Num(min, max, step, unit, zeroOff),
    get,
    set
)

fun commonLiveItems() = listOf(
    liveNum("귀환 HP", 0, 95, unit = "%",
        get = { it.hpReturn }, set = { p, v -> p.hpReturn = v }),
    liveToggle("HP 낮으면 텔레포트",
        get = { it.hpTele }, set = { p, v -> p.hpTele = v }),
    liveNum("텔레포트 HP", 1, 95, unit = "%",
        get = { it.hpTelePct }, set = { p, v -> p.hpTelePct = v }),
    liveNum("1초 HP 감소 텔레포트", 0, 100, unit = "%", zeroOff = true,
        get = { it.teleHpDrop }, set = { p, v -> p.teleHpDrop = v }),
    liveToggle("공격 알림 텔레포트",
        get = { it.attackTele }, set = { p, v -> p.attackTele = v })
)
