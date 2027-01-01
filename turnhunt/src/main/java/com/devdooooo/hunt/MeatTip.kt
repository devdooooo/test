package com.devdooooo.hunt

/** 이름표의 노란 획만 남긴 뒤 첫 두 글자와 나머지 칸을 각각 검사한다. */
internal sealed class MeatTip {
    object None : MeatTip()
    object Other : MeatTip()
    data class Match(val count: Int) : MeatTip()

    companion object {
        fun read(g: PixelFont.Gray, center: Int, shape: ByteArray, font: PixelFont): MeatTip {
            if (shape.size != 49 * 26) return Other
            fun ink(x: Int, y: Int) = x in 0 until g.w && y in 0 until g.h && g.v[y * g.w + x] > 0
            val marks = shape.indices.filter { (shape[it].toInt() and 255) >= 112 }
            if (marks.isEmpty()) return Other
            var yellow = false
            for (y in 8..38) {
                val columns = IntArray(g.w)
                for (x in columns.indices) for (j in 3..22) if (ink(x, y + j)) columns[x]++
                if (columns.sum() < 65) continue
                yellow = true
                fun sum(a: Int, b: Int) = (maxOf(0, a)..minOf(g.w - 1, b)).sumOf { columns[it] }
                for (x in maxOf(0, center - 150)..minOf(center, g.w - 49)) {
                    if (sum(x + 3, x + 44) !in 95..390 || sum(x - 34, x + 1) > 6) continue
                    if (marks.count { ink(x + it % 49, y + it / 49) } < marks.size * 0.72) continue
                    if (sum(x + 46, x + 57) > 5) continue
                    if (sum(x + 46, x + 155) <= 5) return Match(1)
                    // 한 칸 띄고 (숫자). 괄호의 가운데 획은 바깥쪽으로 휜다.
                    fun bracket(a: Int, left: Boolean): Boolean {
                        fun mean(rows: IntRange): Double {
                            val xs = rows.flatMap { j -> (0..10).filter { ink(a + it, y + j) } }
                            return xs.average()
                        }
                        val spine = if (left) 2..4 else 7..9
                        if ((8..18).count { j -> spine.any { ink(a + it, y + j) } } < 7) return false
                        return listOf(mean(4..6), mean(19..22)).all { if (left) it >= 4 else it <= 8.5 }
                    }
                    val open = x + 58
                    if (!bracket(open, true)) continue
                    var n = 0
                    for (i in 1..6) {
                        val a = open + PixelFont.PITCH * i
                        if (a + 11 >= g.w) break
                        if (i > 1 && bracket(a.toInt(), false) && sum(a.toInt() + 11, a.toInt() + 59) <= 5)
                            return Match(n)
                        val d = font.tipDigit(g, a, y + 5f) ?: break
                        if (i == 1 && d == '0') break
                        n = n * 10 + (d - '0')
                    }
                }
            }
            return if (yellow) Other else None
        }
    }
}
