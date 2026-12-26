package com.devdooooo.hunt

/** 방식별로 실제 입력할 개수. null이면 이번에는 쓸 수 없는 방식 */
fun qtyTarget(
    want: Int,
    mode: Int,
    max: Int = BIUS_MAX,
    partial: Boolean = false
): Int? {
    if (want <= 0 || max <= 0 || mode !in 0..4) return null
    val n = minOf(want, max)
    if (mode != 2) return n
    val down = n / 10 * 10
    val up = down.toLong() + 10L
    return when {
        partial || n == down || up > max -> down.takeIf { it > 0 }
        else -> up.toInt()
    }
}

/** 숫자만 보냈는데 원래 칸의 0이 뒤에 붙은 경우 */
fun qtyTenfold(mode: Int, want: Int, got: Int?): Boolean =
    mode == 1 && want > 0 && got != null && got.toLong() == want.toLong() * 10L

/** 이미 틀린 방식은 빼고, 0 앞 커서가 확인되면 방식 2를 먼저 시도 */
fun qtyOrder(
    saved: Int,
    want: Int,
    max: Int = BIUS_MAX,
    partial: Boolean = false,
    tenfold: Boolean = false,
    tried: Set<Int> = emptySet()
): List<Int> {
    val allowTwo = saved == 2 || tenfold || want % 10 == 0
    val order = buildList {
        if (tenfold) add(2)
        add(saved)
        add(1)
        if (allowTwo) add(2)
        add(0)
        add(3)
        add(4)
    }
    return order.distinct().filter { mode ->
        mode !in tried && (mode != 2 || allowTwo) &&
            qtyTarget(want, mode, max, partial) != null
    }
}

/** 개수 입력부터 구매 목록을 닫을 때까지 노멀존 판정만 보류 */
class BuyNormalGuard(
    private val clock: () -> Long,
    private val resetNormal: () -> Unit
) {
    private var started: Long? = null

    fun begin() {
        if (started != null) return
        started = clock()
        resetNormal()
    }

    fun active(): Boolean {
        val start = started ?: return false
        return clock() - start < 30_000L
    }

    fun end() {
        if (started == null) return
        started = null
        resetNormal()
    }

    suspend fun <T> during(block: suspend () -> T): T {
        try {
            return block()
        } finally {
            end()
        }
    }
}

/** 같은 물건의 구매 실패만 이어서 셈 */
class BiusFailures {
    private val counts = mutableMapOf<String, Int>()

    fun failed(label: String): String? {
        val n = (counts[label] ?: 0) + 1
        counts[label] = n
        if (n < 3) return null
        val last = label.lastOrNull()
        val particle = if (last != null && last in '가'..'힣' &&
            (last.code - '가'.code) % 28 != 0
        ) "을" else "를"
        return "$label$particle 3번 연속 못 샀어요. 직접 사 두고 다시 시작해 주세요"
    }

    fun success(label: String) {
        counts.remove(label)
    }
}
