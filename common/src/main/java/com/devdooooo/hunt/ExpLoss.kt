package com.devdooooo.hunt

/** 경험치 숫자가 줄었는지 (Doo 12/29: 손실이 확인되면 마을에서 알리고 종료) */
object ExpLoss {
    /** [to]가 [from]보다 적은지. 레벨업이나 레벨을 잘못 읽은 것으로 볼 수 있으면 false */
    fun below(from: Report.Exp, to: Report.Exp): Boolean {
        val up = if (from.level != null && to.level != null) to.level - from.level else null
        return when (up) {
            0 -> to.pct < from.pct
            null -> to.pct < from.pct && from.pct - to.pct <= 50
            -1 -> to.pct > from.pct && from.pct + 100 - to.pct <= 50
            else -> false
        }
    }

    /**
     * 손실로 볼지. 죽은 뒤에는 앞선 값 하나보다 적어도 손실.
     * 죽지 않았으면 판독 실수일 수 있어서 [last](지난번 귀환 뒤 값)와 [start](사냥 시작 값) 모두보다 적을 때만
     */
    fun lost(last: Report.Exp?, start: Report.Exp?, to: Report.Exp, died: Boolean): Boolean {
        val known = listOfNotNull(last, start)
        return if (died) known.any { below(it, to) } else known.size == 2 && known.all { below(it, to) }
    }
}
