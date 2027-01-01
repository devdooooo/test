package com.devdooooo.hunt

/** 동작 중 버튼과 로그창 배치. 길이는 px */
object LogLayout {
    data class Plan(
        val narrow: Boolean,
        val btnW: Int,
        val rowW: Int,
        val logW: Int,
        val maxLogH: Int,
        /** 버튼 줄 수. 여백이 좁아 한 줄에 다 못 넣으면 2 */
        val lines: Int = 1
    )

    fun plan(w: Int, h: Int, dp: Float, slots: Int, keyBottom: Float = 0f): Plan {
        val m = Layout.ofScreen(w, h)
        val margin = m.gx.toInt()
        val pad = (6 * dp).toInt()
        val btnH = (36 * dp).toInt()
        val gap = (3 * dp).toInt()
        // 버튼이 5개면 태블릿에서 너무 좁아짐 → 게임 쪽으로 나가지 않고 두 줄로 (종료를 잘못 누르지 않게)
        val lines = if (slots > 4 && margin >= 86 * dp && (margin - pad) / slots < 28 * dp) 2 else 1
        val columns = (slots + lines - 1) / lines
        val available = (margin - pad) / columns
        val narrow = margin < 86 * dp || available < 26 * dp

        if (narrow) {
            val btnW = (40 * dp).toInt()
            return Plan(true, btnW, slots * btnW + pad, (120 * dp).toInt(),
                maxOf(btnH, m.gy.toInt()))
        }

        // 화면 아래 45% 안에서 퍼플 버튼 아래까지 비움
        val top = maxOf(h * 0.55f, keyBottom + 4 * dp)
        val maxLogH = (h - top - btnH * lines - gap).toInt().coerceAtLeast(0)
        // 게임 쪽으로는 조금도 안 들어감: 왼쪽 끝에 붙은 지역 이름으로 마을을 알아보므로 가리면 안 됨
        return Plan(false, minOf((44 * dp).toInt(), available), margin, margin, maxLogH, lines)
    }

    fun rows(maxLogH: Int, pad: Int, lineH: Int): Int =
        ((maxLogH - pad) / lineH.coerceAtLeast(1)).coerceIn(2, 40)
}
