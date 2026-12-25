package com.devdooooo.hunt

/** 판매 목록의 스크롤바 위치와 ▲ 누름 판단. 좌표는 기준 화면 기준 */
internal object SellScroll {
    const val BOTTOM_Y = 554
    const val TOP_Y = 60
    const val STEP = 40
    const val MAX_TRIES = 8
    const val LIST_TOP = 75
    const val ROW_HEIGHT = 77
    /** 맨 윗줄이 잘려 이름이 안 보일 때 그다음 줄의 이름 자리까지 */
    const val CUT = 18

    /**
     * 다음에 누를 스크롤바의 기준 화면 y. null이면 종료.
     * attempts는 맨 아래를 누른 뒤 위쪽을 누른 횟수.
     * pressed는 이번 화면에서 새로 ▲를 누른 줄 수.
     * topSellRowY는 가장 위에 보이는 판매 대상 이름 템플릿의 위쪽 y.
     */
    fun nextY(
        currentY: Int,
        attempts: Int,
        topSellRowY: Int?,
        moved: Boolean,
        pressed: Int = 0
    ): Int? {
        if (attempts >= MAX_TRIES || currentY <= TOP_Y) return null
        // 두 번 눌러도 그대로 = 더 올라갈 곳이 없는 짧은 목록
        if (!moved && attempts >= 2) return null
        val atTop = topSellRowY != null && topSellRowY in LIST_TOP until LIST_TOP + ROW_HEIGHT + CUT
        // 팔 줄 사이에 다른 물건이 끼어 있을 수 있어, 새로 누른 줄이 있으면 한 번 더 위를 봄
        if (!atTop && pressed == 0) return null

        // 목록이 움직이지 않으면 조금 더 위를 누름
        val distance = if (moved) STEP else STEP + STEP / 2
        return (currentY - distance).coerceAtLeast(TOP_Y)
    }

    /**
     * 맨 아래는 처음 처리하는 화면이므로 개수를 못 읽어도 누름.
     * 위쪽은 개수가 0으로 확인된 줄만 누름.
     */
    fun shouldPress(
        bottom: Boolean,
        firstQty: Int?,
        retryQty: Int?
    ): Boolean {
        val qty = firstQty ?: retryQty
        return if (qty == null) bottom else qty == 0
    }
}
