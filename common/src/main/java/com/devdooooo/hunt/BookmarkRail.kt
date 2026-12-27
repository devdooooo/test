package com.devdooooo.hunt

/** 1440×1080 게임 기준. 기억 목록은 일반 NPC 창보다 스크롤바가 짧고 아래에 개수 줄이 있다. */
internal object BookmarkRail {
    // 게임 높이 1080 기준, 위쪽 원형 장식 바로 아래의 스크롤 홈 중심.
    const val TOP = 84

    fun find(gray: (Int, Int) -> Int): Int? {
        for (x in 424..464) {
            fun rail(y: Int) = gray(x, y) >= 135 && gray(x, y) - gray(x - 4, y) >= 55 &&
                gray(x - 24, y) < 100
            if ((100..535 step 15).count { rail(it) } < 22) continue
            if ((606..633 step 3).count { rail(it) } > 2) continue
            fun cap(top: Int) = (top..top + 36).any { y ->
                gray(x - 4, y) >= 148 && gray(x - 7, y) >= 130 && gray(x, y) >= 130
            }
            if (cap(34) && cap(554)) return x - 3
        }
        return null
    }
}
