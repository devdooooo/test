package com.devdooooo.hunt

enum class Fit { OK, UNSURE, WRONG }

class Want(val fits: Set<Icon>, val near: Set<Icon> = emptySet(), val runsOut: Boolean = false) {
    fun check(s: Seen): Fit = when {
        s.icon in fits -> Fit.OK
        s.empty -> if (runsOut || !s.surelyEmpty) Fit.UNSURE else Fit.WRONG
        s.top?.key in fits && s.top!!.value >= 0.72f &&
            s.top.value - (s.scores.filterKeys { it !in fits }.values.maxOrNull() ?: 0f) >= 0.10f -> Fit.OK
        s.icon != null && s.icon !in near && s.top!!.value >= 0.88f && s.best(fits) <= 0.75f -> Fit.WRONG
        else -> Fit.UNSURE
    }

    companion object {
        private val arrow = Want(setOf(Icon.ARROW), runsOut = true)
        private val red = Want(setOf(Icon.RED), near = setOf(Icon.ORANGE), runsOut = true)
        private val tp = Want(setOf(Icon.TP, Icon.TELEPORT), runsOut = true)
        private val ret = Want(setOf(Icon.RET), runsOut = true)
        private val tele = Want(setOf(Icon.TELE), runsOut = true)

        fun of(label: String): Want? = when (label) {
            "화살" -> arrow
            "체력 회복제" -> red
            "순간이동 주문서" -> tp
            "귀환 주문서", "혈맹 귀환 주문서" -> ret
            "축순" -> tele
            else -> null
        }
    }
}

enum class SlotState { OK, EMPTY, UNSURE, WRONG }

class SlotLook(val seen: Seen, val num: SlotNum)

/** 같은 다른 그림을 두 번 이상 알아봤는지 확인해요. */
fun wrongIcon(want: Want, looks: List<SlotLook>): Icon? {
    val found = HashSet<Icon>()
    for (look in looks.asReversed()) {
        val s = look.seen
        val icon = s.icon ?: continue
        if (!s.empty && want.check(s) == Fit.WRONG && !found.add(icon)) return icon
    }
    return null
}

fun judge(want: Want, looks: List<SlotLook>): SlotState {
    val last = looks.lastOrNull()?.seen ?: return SlotState.UNSURE
    if (looks.asReversed().any { want.check(it.seen) == Fit.OK }) return SlotState.OK
    if (last.surelyEmpty && looks.all { it.seen.empty }) return SlotState.EMPTY
    if (wrongIcon(want, looks) != null) return SlotState.WRONG

    // 숫자도 없고 그림도 계속 다를 때만 잘못된 칸으로 봐요.
    if (looks.size >= 3 && looks.all {
            !it.seen.empty && !it.num.known &&
                it.seen.best(want.fits) <= 0.60f &&
                it.seen.top?.key !in want.near
        }) return SlotState.WRONG
    return SlotState.UNSURE
}

const val BOUGHT_LOOKS = 6

/** 같은 장에서 그림과 개수 증가를 함께 확인해요. 산 전 개수를 모르면 맞는 그림에 개수가 보이는 것으로 충분해요. */
fun increasedStock(want: Want, have: Int?, looks: List<SlotLook>): Int? {
    for (look in looks.asReversed()) {
        val count = look.num.exact ?: continue
        if (count > (have ?: 0) && want.check(look.seen) == Fit.OK) return count
    }
    return null
}

/** 마지막 시도까지 기다려야 빈 칸이나 다른 물건으로 확정해요. */
fun judgeBought(
    want: Want,
    have: Int?,
    looks: List<SlotLook>,
    attempts: Int
): SlotState {
    if (increasedStock(want, have, looks) != null) return SlotState.OK
    if (attempts < BOUGHT_LOOKS) return SlotState.UNSURE
    val last = looks.lastOrNull()?.seen ?: return SlotState.UNSURE
    if (last.surelyEmpty) return SlotState.EMPTY
    return if (judge(want, looks) == SlotState.WRONG) SlotState.WRONG else SlotState.UNSURE
}

internal fun stockObject(label: String): String {
    val c = label.lastOrNull() ?: return "를"
    return if (c in '가'..'힣' && (c.code - '가'.code) % 28 != 0) "을" else "를"
}

internal fun missingBoughtText(label: String, place: String, settings: String): String {
    val obj = stockObject(label)
    val subject = if (obj == "을") "이" else "가"
    return "지난번에 산 $label$subject ${place}에 아직 없어요. " +
        "칸에 $label$obj 올리거나 ${settings}에서 칸을 바꾼 뒤 다시 시작해 주세요"
}

internal fun boughtSlotText(
    label: String,
    place: String,
    settings: String,
    paid: Boolean,
    state: SlotState,
    other: String?
): String {
    val obj = stockObject(label)
    val action = if (paid) "$label$obj 샀는데" else "$label 구매를 눌렀는데"
    val problem = if (state == SlotState.WRONG) {
        "다른 아이템" + (other?.let { "('$it')" } ?: "") + "이 있어요"
    } else "안 보여요"
    val money = if (paid) "" else " 아데나도 확인해 주세요."
    return "$action ${place}에 $problem. 칸에 $label$obj 올리거나 ${settings}에서 칸을 확인해 주세요.$money"
}
