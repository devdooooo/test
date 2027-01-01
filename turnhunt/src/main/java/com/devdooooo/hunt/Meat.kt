package com.devdooooo.hunt

internal const val MEAT_GAP = 850L
internal const val MEAT_COUNT = 19

internal class Meals {
    private var failures = 0
    fun enabled(on: Boolean) = on && failures < 2
    fun fail() { failures++ }
    fun finish(before: Int, after: Int?, success: Boolean) {
        if (success && after == before) failures = 2
        else if (!success || after == null) fail()
    }
}

internal fun hungry(a: Int?, b: Int?) = a != null && a == b && a in 0..99

internal class Bites {
    var previous: Int? = null
        private set
    private var unchanged = 0
    var taps = 0
        private set
    var reason = ""
        private set

    val full get() = taps >= MEAT_COUNT

    fun confirm(count: Int): Boolean {
        if (previous == count) unchanged++ else unchanged = 0
        if (unchanged >= 2) reason = "두 번 먹어도 개수가 그대로"
        else if (taps >= MEAT_COUNT) reason = "19회 도달"
        else if (count <= 0 || count > (previous ?: Int.MAX_VALUE)) reason = "개수 불일치"
        if (reason.isNotEmpty()) return false
        previous = count
        taps++
        return true
    }
}

internal object MeatPixels {
    fun yellow(v: Int): Boolean {
        val r = v shr 16 and 255
        val g = v shr 8 and 255
        val b = v and 255
        return r >= 190 && g >= 178 && r - b in 42..92 && g - b >= 32 && r - g in 2..27
    }

    fun hunger(font: PixelFont, pixel: (Int, Int) -> Int): Int? {
        val g = PixelFont.Gray(68, 28, FloatArray(68 * 28) { i ->
            val v = pixel(620 + i % 68, 961 + i / 68)
            minOf(v shr 16 and 255, v shr 8 and 255, v and 255).toFloat()
        })
        val filled = (621..686).count { x ->
            (965..968).count { y ->
                val v = pixel(x, y)
                (v shr 16 and 255) - (v and 255) > 55
            } >= 2
        }
        return font.hunger(g, filled * 100 / 66)
    }
}

/** 한 번 누르기와 먹기 모두 직전에 같은 자리에 그림이 있는지 확인한다. */
internal abstract class MeatBag {
    abstract suspend fun frame(): Boolean
    abstract suspend fun icons(): List<Hit>
    abstract suspend fun gone(hit: Hit): Boolean
    abstract suspend fun tip(hit: Hit): MeatTip
    abstract suspend fun scroll(): Boolean?
    abstract suspend fun inspect(hit: Hit): MeatTip
    abstract fun safe(): Boolean
    abstract suspend fun eat(hit: Hit, count: Int)

    private suspend fun present(hit: Hit) = icons().any {
        kotlin.math.abs(it.x - hit.x) < 6 && kotlin.math.abs(it.y - hit.y) < 6
    } && safe()

    suspend fun run(bites: Bites): String? {
        var rejected = false
        var last: Hit? = null
        for (step in 0..200) {
            if (!frame()) return "가방 확인 실패"
            val candidates = icons()
            var ate = false
            for (hit in candidates) {
                // 이름표가 계속 떠 있는 화면이면, 개수가 줄어든 것으로 새 이름표임을 안다.
                val shown = tip(hit)
                val dropped = shown is MeatTip.Match && shown.count < (bites.previous ?: 0)
                if (!dropped && !gone(hit)) return "이전 이름표가 남음"
                if (!present(hit)) continue
                val tip = inspect(hit)
                if (tip !is MeatTip.Match) {
                    rejected = true
                    continue
                }
                if (!frame() || !present(hit)) return "먹기 직전 그림 확인 실패"
                if (!bites.confirm(tip.count)) return bites.reason
                eat(hit, tip.count)
                last = hit
                ate = true
                break
            }
            if (ate) continue
            if (!frame()) return "새 화면 없음"
            if (candidates.isEmpty() && icons().isNotEmpty()) continue
            if (last != null && bites.previous != 1 && !gone(last)) return "이름표 사라짐 미확인"
            when (scroll()) {
                true -> continue
                false -> return when {
                    bites.taps == 0 -> "고기 없음 또는 이름 불일치"
                    rejected -> "이름 불일치"
                    else -> null
                }
                null -> return "스크롤 확인 실패"
            }
        }
        return "가방 끝 확인 실패"
    }
}
