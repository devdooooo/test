package com.devdooooo.hunt

internal fun turnScrollStock(label: String): ScrollStock? = when (label) {
    "귀환", "귀환 주문서", "혈맹 귀환 주문서" -> ScrollStock(Icon.RET)
    "축순" -> ScrollStock(Icon.TELE)
    else -> null
}

// 보충에 실패해도 마지막 한 장으로 이동할 수 있다.
internal fun resumeNeed(name: String, have: SlotNum.Range, min: Int, keep: Int): Int? =
    if (have.exact == 1 && turnScrollStock(name) != null) 0 else buyCount(have, min - 1, keep)
