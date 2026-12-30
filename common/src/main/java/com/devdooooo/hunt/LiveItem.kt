package com.devdooooo.hunt

sealed class LiveKind {
    object Toggle : LiveKind()

    data class Num(
        val min: Int,
        val max: Int,
        val step: Int = 1,
        val unit: String = "",
        val zeroOff: Boolean = false,
        val show: ((Int) -> String)? = null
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

enum class LiveGroup(val title: String) {
    PLACE("사냥터 선택"),
    PREPARE("사냥 준비"),
    HUNT("사냥 중"),
    RETURN("귀환 조건"),
    TROUBLE("문제 생겼을 때"),
    FINISH("종료 · 알림")
}

data class LiveItem(
    val name: String,
    val now: Boolean,
    val kind: LiveKind,
    val get: (Prefs) -> Int,
    val set: (Prefs, Int) -> Unit,
    val group: LiveGroup = LiveGroup.HUNT,
    val visible: (LiveDraft) -> Boolean = { true },
    val hint: (LiveDraft) -> String? = { null },
    val timing: String = "",
    val dependsOn: Int? = null,
    val order: Int = 0,
    val lead: String? = null,
    val tail: String? = null,
    val brief: ((LiveDraft) -> String?)? = null,
    val note: (LiveDraft) -> String? = { null }
) {
    val displayName: String
        get() = lead ?: name

    val timingLabel: String
        get() = when {
            now -> ""
            timing.endsWith("부터") -> timing
            timing.isNotEmpty() -> "${timing}부터"
            group == LiveGroup.PLACE -> "다음 이동부터"
            else -> "다음 출발부터"
        }
}

/** 화면 순서만 정하고 저장 목록의 인덱스는 유지한다. */
fun List<LiveItem>.liveIndexes(group: LiveGroup): List<Int> =
    indices.filter { this[it].group == group }.sortedBy { this[it].order }

fun List<LiveItem>.liveSummary(indexes: List<Int>, d: LiveDraft): String =
    indexes.mapNotNull { i ->
        val item = this[i]
        if (!d.visible(this, i)) return@mapNotNull null
        val brief = item.brief
        when {
            brief != null -> brief(d)
            item.kind == LiveKind.Toggle && d[i] == 1 -> item.name
            item.group == LiveGroup.PLACE && item.dependsOn != null ->
                (item.kind as? LiveKind.Pick)?.names?.getOrNull(d[i])
            else -> null
        }
    }.filter { it.isNotBlank() }.distinct().joinToString(" · ").ifEmpty { "꺼짐" }

fun LiveKind.Num.display(value: Int): String =
    show?.invoke(value) ?: if (zeroOff && value == 0) "끔" else "$value$unit"

fun liveKeyHint(p: Prefs, name: String, vararg spots: Spot): String? =
    if (spots.any { p.key(it) == Key.NONE })
        "⚠ $name 키 없음 · 퍼플 버튼에서 정해 주세요"
    else null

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
    ).copy(
        group = LiveGroup.PREPARE,
        order = 30,
        timing = "다음 구매",
        brief = { d -> if (d[onIndex] == 1 && !magic) "구매" else null }
    ))

    add(liveNum("$name 미만", 0, 99999, step = step, now = false,
        get = getLess, set = setLess
    ).copy(
        group = LiveGroup.PREPARE,
        order = 30,
        timing = "다음 구매",
        visible = showNumbers
    ))

    add(liveNum("$name 까지", 1, keepMax, step = step, now = false,
        get = getKeep, set = setKeep
    ).copy(
        group = LiveGroup.PREPARE,
        order = 30,
        timing = "다음 구매",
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
    ).copy(
        group = LiveGroup.RETURN,
        order = 10,
        brief = { null }
    ))

    add(liveNum("사냥 시간", 1, 600, step = 1, unit = "분", now = true,
        get = { it.huntLoopMin },
        set = { p, v -> p.huntLoopMin = v }
    ).copy(
        group = LiveGroup.RETURN,
        order = 10,
        visible = { d -> d[onIndex] == 1 },
        brief = { d -> "${d[onIndex + 1]}분" }
    ))
}

fun commonLiveItems(): List<LiveItem> = buildList {
    val hp = size
    add(liveNum("귀환 HP", 0, 80, unit = "%",
        get = { it.hpReturn }, set = { p, v -> p.hpReturn = v }
    ).copy(
        group = LiveGroup.RETURN,
        order = 30,
        brief = { d -> if (d[hp] > 0) "HP ${d[hp]}%" else null }
    ))

    val tele = size
    add(liveToggle("HP 낮으면 텔레포트",
        get = { it.hpTele }, set = { p, v -> p.hpTele = v }
    ).copy(
        group = LiveGroup.HUNT,
        order = 40,
        brief = { d -> if (d[tele] == 1) "텔레포트" else null }
    ))
    add(liveNum("텔레포트 HP", 1, 95, unit = "%",
        get = { it.hpTelePct }, set = { p, v -> p.hpTelePct = v }
    ).copy(
        group = LiveGroup.HUNT,
        order = 40,
        visible = { d -> d[tele] == 1 },
        tail = "이하일 때"
    ))

    val drop = size
    add(liveNum("1초 HP 감소 텔레포트", 0, 100, unit = "%", zeroOff = true,
        get = { it.teleHpDrop }, set = { p, v -> p.teleHpDrop = v }
    ).copy(
        group = LiveGroup.HUNT,
        order = 40,
        brief = { d -> if (d[drop] > 0) "텔레포트" else null }
    ))

    val attack = size
    add(liveToggle("공격 알림 텔레포트",
        get = { it.attackTele }, set = { p, v -> p.attackTele = v }
    ).copy(
        group = LiveGroup.HUNT,
        order = 40,
        brief = { d -> if (d[attack] == 1) "텔레포트" else null }
    ))
}

fun MutableList<LiveItem>.addLiveTrouble() {
    val death = size
    add(liveToggle("사망 후 재개",
        get = { it.deathResume }, set = { p, v -> p.deathResume = v }
    ).copy(group = LiveGroup.TROUBLE))
    add(liveNum("사망 후 대기", 0, 120, unit = "분",
        get = { it.deathWaitMin }, set = { p, v -> p.deathWaitMin = v }
    ).copy(
        group = LiveGroup.TROUBLE,
        lead = "대기",
        visible = { d -> d[death] == 1 }
    ))
    add(liveToggle("비상 귀환 후 재개",
        get = { it.urgentResume }, set = { p, v -> p.urgentResume = v }
    ).copy(group = LiveGroup.TROUBLE))
    add(liveToggle("문제 생기면 귀환 후 재개",
        get = { it.troubleResume }, set = { p, v -> p.troubleResume = v }
    ).copy(group = LiveGroup.TROUBLE))
    add(liveToggle("다시 접속",
        get = { it.rejoinOn }, set = { p, v -> p.rejoinOn = v }
    ).copy(group = LiveGroup.TROUBLE))
}

fun MutableList<LiveItem>.addLiveFinish(unit: String) {
    val turns = size
    add(LiveItem(
        "최대 $unit", true,
        LiveKind.Num(0, 999, show = { if (it == 0) "무제한" else "$it" }),
        { it.maxTurns }, { p, v -> p.maxTurns = v },
        group = LiveGroup.FINISH,
        order = 30,
        brief = { d -> if (d[turns] == 0) "무제한" else "${d[turns]}$unit" }
    ))
    add(liveToggle("진동",
        get = { it.vibrate }, set = { p, v -> p.vibrate = v }
    ).copy(group = LiveGroup.FINISH, order = 40))
    add(liveToggle("알림음",
        get = { it.sound }, set = { p, v -> p.sound = v }
    ).copy(group = LiveGroup.FINISH, order = 50))
}
