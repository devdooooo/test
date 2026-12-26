package com.devdooooo.hunt

import kotlin.math.abs

/** 게임 글자 칸 수. 한글은 두 칸, 빈칸은 한 칸 */
private fun nameUnits(text: String) =
    text.fold(0) { n, c -> n + if (c in '가'..'힣') 2 else 1 }

enum class Ware(val label: String, val tpl: String, val units: Int = nameUnits(label)) {
    STRONG("강력 속도향상 물약", "WH_STRONG"),
    SPEED("속도향상 물약", "WH_SPEED"),
    GREEN2("강화 초록 물약", "WH_GREEN2"),
    GREEN("초록 물약", "WH_GREEN"),
    BRAVE("용기의 물약", "WH_BRAVE"),
    WAFER("엘븐 와퍼", "WH_WAFER"),
    DEVIL("악마의 피", "WH_DEVIL"),
    TELE("축순", "ROW_TP", nameUnits("순간이동 주문서"))
}

enum class WareSlot(val label: String, val items: List<Ware>) {
    FIRST("1단 가속", listOf(Ware.STRONG, Ware.SPEED, Ware.GREEN2, Ware.GREEN)),
    SECOND("2단 가속", listOf(Ware.BRAVE, Ware.WAFER, Ware.DEVIL))
}

object WareRules {
    const val NAME_X = 551f
    const val TOP_Y = 60
    const val BOTTOM_Y = 554
    const val STEP = 30

    /** 긴 이름 안에 들어 있는 짧은 이름은 제외 */
    fun nameOk(canonLeft: Float) = abs(canonLeft - NAME_X) <= 12f

    /**
     * 대화창에서 누를 '물건을 찾는다'의 번호. 자리는 모두 기준 화면의 왼쪽 위.
     * '개인 창고:'가 하나만 보이고 그 두 줄 아래(줄 간격 26) 같은 왼쪽에 하나만 있을 때만. 혈맹 창고 것이면 null
     */
    fun myFind(mine: List<Pair<Float, Float>>, clan: List<Pair<Float, Float>>, finds: List<Pair<Float, Float>>): Int? {
        val (mx, my) = mine.singleOrNull() ?: return null
        val ok = finds.indices.filter { i ->
            val (x, y) = finds[i]
            abs(x - mx) <= 10f && y - my in 44f..60f &&
                clan.none { (_, cy) -> cy > my - 10f && cy < y }
        }
        return ok.singleOrNull()
    }

    /** y가 null이면 처음. still은 이번 판독까지 연속으로 안 움직인 횟수 */
    fun nextY(y: Int?, moved: Boolean, still: Int): Int? = when {
        y == null || y < TOP_Y -> TOP_Y
        y >= BOTTOM_Y -> null
        !moved && still >= 3 -> BOTTOM_Y
        else -> minOf(y + STEP, BOTTOM_Y)
    }

    fun take(need: Int, stock: Int?) =
        if (stock == null) need else minOf(need, stock)

    /** 양수는 ▲, 음수는 ▼ */
    fun presses(cur: Int?, target: Int): Int? {
        if (cur == null) return null
        val diff = target.toLong() - cur
        return diff.takeIf { it in -200L..200L }?.toInt()
    }

    enum class After { OK, SAME, UNKNOWN }

    fun after(before: Int?, now: SlotNum.Range): After {
        if (now.empty) return After.SAME
        val n = now.exact ?: return After.UNKNOWN
        return if (n > (before ?: 0)) After.OK else After.SAME
    }
}
