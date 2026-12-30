package com.devdooooo.hunt

internal fun canRestockTeleport(
    inAts: Boolean,
    teleOn: Boolean,
    tpMagic: Boolean,
    townOn: Boolean,
    buyOn: Boolean
): Boolean = inAts && teleOn && !tpMagic && townOn && buyOn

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

fun judgeSlot(item: KeyItem, looks: List<SlotLook>): SlotState =
    judge(Want.of(item), looks)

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
