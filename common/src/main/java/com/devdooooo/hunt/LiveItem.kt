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

enum class LiveGroup(val title: String, val timing: String) {
    ASSIST("턴사냥 보조", "바로"),
    PLACE("사냥터", "다음 이동부터"),
    HUNT("사냥 시간", "바로"),
    BUY("구매", "다음 구매부터"),
    DANGER("위험", "바로"),
    HEAL("회복", "바로"),
    ETC("기타", "바로")
}

data class LiveItem(
    val name: String,
    val now: Boolean,
    val kind: LiveKind,
    val get: (Prefs) -> Int,
    val set: (Prefs, Int) -> Unit,
    val group: LiveGroup = LiveGroup.ETC,
    val visible: (LiveDraft) -> Boolean = { true },
    val hint: (LiveDraft) -> String? = { null },
    val timing: String = "",
    val dependsOn: Int? = null
) {
    val displayName: String
        get() = if (timing.isEmpty()) name else "$name ($timing)"
}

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

/** 구매 기준 안내. 숫자는 자동으로 고치지 않음 */
fun liveBuyHint(less: Int, keep: Int, floor: Int = 0): String? {
    val limit = maxOf(less, floor)
    return when {
        limit <= 0 -> "구매 기준이 0이면 구매하지 않아요."
        keep < limit -> "${limit}개 이상 채우도록 정해 주세요."
        else -> null
    }
}

/** 한 물건의 자동 구매, 미만, 까지 순서 */
fun MutableList<LiveItem>.addLiveBuy(
    name: String,
    keepMax: Int,
    getOn: (Prefs) -> Boolean,
    setOn: (Prefs, Boolean) -> Unit,
    getLess: (Prefs) -> Int,
    setLess: (Prefs, Int) -> Unit,
    getKeep: (Prefs) -> Int,
    setKeep: (Prefs, Int) -> Unit,
    step: Int = 5,
    magic: Boolean = false,
    floor: (LiveDraft) -> Int = { 0 }
) {
    val onIndex = size
    val lessIndex = onIndex + 1
    val keepIndex = onIndex + 2
    val showNumbers: (LiveDraft) -> Boolean = { d ->
        !magic && d[onIndex] == 1
    }
    val title = if (magic) "$name (마법)" else name

    add(liveToggle("$title 자동 구매", now = false,
        get = getOn, set = setOn
    ).copy(group = LiveGroup.BUY))

    add(liveNum("$name 미만", 0, 99999, step = step, now = false,
        get = getLess, set = setLess
    ).copy(
        group = LiveGroup.BUY,
        visible = showNumbers
    ))

    add(liveNum("$name 까지", 1, keepMax, step = step, now = false,
        get = getKeep, set = setKeep
    ).copy(
        group = LiveGroup.BUY,
        visible = showNumbers,
        hint = { d ->
            if (showNumbers(d)) {
                liveBuyHint(d[lessIndex], d[keepIndex], floor(d))
            } else null
        }
    ))
}

fun MutableList<LiveItem>.huntTimeItems() {
    val onIndex = size

    add(liveToggle("시간마다 귀환", now = true,
        get = { it.huntLoopOn },
        set = { p, v -> p.huntLoopOn = v }
    ).copy(group = LiveGroup.HUNT))

    add(liveNum("사냥 시간", 1, 600, step = 1, unit = "분", now = true,
        get = { it.huntLoopMin },
        set = { p, v -> p.huntLoopMin = v }
    ).copy(
        group = LiveGroup.HUNT,
        visible = { d -> d[onIndex] == 1 }
    ))
}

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
).map { it.copy(group = LiveGroup.DANGER) }
