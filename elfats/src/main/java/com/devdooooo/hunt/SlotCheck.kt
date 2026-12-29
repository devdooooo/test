package com.devdooooo.hunt

internal fun canRestockTeleport(
    inAts: Boolean,
    teleOn: Boolean,
    tpMagic: Boolean,
    townOn: Boolean,
    buyOn: Boolean
): Boolean = inAts && teleOn && !tpMagic && townOn && buyOn

enum class SlotState { OK, EMPTY, UNSURE, WRONG }

/** 한 번 본 그림과 그때 읽은 개수예요. */
class SlotLook(val seen: Seen, val num: SlotNum)

val slotCheckItems = listOf(KeyItem.ARROW, KeyItem.RED, KeyItem.TP, KeyItem.TELE, KeyItem.RET)

/** 쓰는 물건만 시작 전에 확인해요. */
fun slotNeeded(
    item: KeyItem,
    townOn: Boolean,
    buyOn: Boolean,
    arrowMin: Int,
    arrowIdleSec: Int,
    pcRoom: Boolean
): Boolean = when (item) {
    KeyItem.ARROW -> (townOn && buyOn) || arrowMin > 0 || arrowIdleSec > 0
    KeyItem.RED -> townOn && buyOn
    KeyItem.TELE -> !pcRoom
    else -> true
}

/** 같은 다른 그림을 두 번 이상 알아봤는지 확인해요. */
private fun wrongIcon(want: Want, looks: List<SlotLook>): Icon? {
    val found = HashSet<Icon>()
    for (look in looks.asReversed()) {
        val s = look.seen
        val icon = s.icon ?: continue
        if (!s.empty && want.check(s) == Fit.WRONG && !found.add(icon)) return icon
    }
    return null
}

fun judgeSlot(item: KeyItem, looks: List<SlotLook>): SlotState {
    val last = looks.lastOrNull()?.seen ?: return SlotState.UNSURE
    val want = Want.of(item)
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

fun SlotState.shouldNotify(counted: Boolean): Boolean =
    this != SlotState.OK && !(this == SlotState.UNSURE && counted)

class SlotResult(
    val item: KeyItem,
    val pick: SlotPick,
    val looks: List<SlotLook>,
    val counted: Boolean = false
) {
    val state = judgeSlot(item, looks)
    val notify: Boolean = state.shouldNotify(counted)

    fun message(): String {
        val name = item.label
        val mark = if (withMark(name) == "과") "이" else "가"
        val slotMark = when (pick.slot) {
            5, 9 -> "가"
            else -> "이"
        }
        return when (state) {
            SlotState.OK -> ""
            SlotState.EMPTY -> "$pick $name 칸이 비어 있어요"
            SlotState.UNSURE -> "$pick$slotMark $name${mark} 맞는지 확인해 주세요"
            SlotState.WRONG -> {
                val other = wrongIcon(Want.of(item), looks)?.label
                "$pick${"에"} $name${mark} 없어요" +
                    if (other != null) ". '$other' 칸이에요" else ""
            }
        }
    }

    fun summary(): String {
        val seen = looks.lastOrNull()?.seen
        return "${item.label} $pick $state (${seen ?: "확인 못 함"})" +
            if (counted) " · 개수 읽힘" else ""
    }
}

fun slotMessage(results: List<SlotResult>): String {
    val issues = results.filter { it.notify }
    if (issues.isEmpty()) return ""
    val lines = issues.map { it.message() }.toMutableList()
    if (issues.any { it.state == SlotState.WRONG }) {
        lines += "[키설정]에서 칸을 확인하고 다시 시작해 주세요"
    }
    return lines.joinToString("\n")
}
