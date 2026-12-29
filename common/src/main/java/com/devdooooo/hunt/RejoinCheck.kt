package com.devdooooo.hunt

import kotlin.math.abs

internal object RejoinCheck {
    const val UNKNOWN = "같은 캐릭터인지 확인하지 못해 멈췄어요"
    const val INCOMPLETE = "목록 전체를 확인하지 못해 멈췄어요."
    const val MISSING = "일치하는 캐릭터를 찾지 못해 멈췄어요."
    const val NO_NAME = "적어 둔 이름의 캐릭터가 목록에 없어 멈췄어요. 설정의 이름을 확인해 주세요."
    const val UNREADABLE = "퍼플 목록에서 이름을 읽지 못해 멈췄어요. 이름 칸을 비우면 그림으로 찾아요."
    val RETRY = setOf(INCOMPLETE, MISSING, NO_NAME, UNREADABLE)
    const val DIFFERENT = "다른 캐릭터로 접속되어 멈췄어요. 화면을 확인해 주세요"

    // 기술 재사용 대기로 칸이 어두우면 같은 캐릭터도 0.84까지 내려간다. 다른 캐릭터는 0.4 정도였다.
    private const val SLOT_SCORE = 0.75

    fun baseline(value: Report.Exp?): Report.Exp =
        value?.takeIf { it.level != null }
            ?: throw Stop("접속이 끊기기 전 레벨과 경험치를 읽지 못해 다시 접속하지 않았어요.", fatal = true)

    fun compare(before: Report.Exp, now: Report.Exp?, score: Double?): Boolean? {
        val level = now?.level ?: return null
        if (score == null || !score.isFinite()) return null
        // 레벨 경계도 연속으로 계산. 짧은 사냥은 +2%p, 사망 한 번은 -5%p까지 허용.
        val delta = (level - requireNotNull(before.level)) * 100 + now.pct - before.pct
        return delta in -5.00001..2.00001 && score >= SLOT_SCORE
    }

    fun requireMatch(match: Boolean?) {
        if (match != true) throw Stop(if (match == false) DIFFERENT else UNKNOWN, fatal = true)
    }
}

// named: 적어 둔 이름으로 찾은 카드. x, y는 이름 자리이고 누를 곳은 press (잘려 보이면 null)
data class RejoinCard(val score: Double, val x: Int, val y: Int, val width: Int,
    val press: RejoinPlan.Hit? = null, val named: Boolean = false) {
    val hit get() = if (named) press else RejoinPlan.Hit(x * 2f, y * 2f)

    fun same(other: RejoinCard): Boolean {
        val radius = minOf(width, other.width) / 5
        return abs(x - other.x) <= radius && abs(y - other.y) <= radius
    }
}

// 축소 화면의 중앙부에서 세로 이동량을 찾는다. 겹친 부분이 부족하거나
// 반복 무늬 때문에 두 위치가 비슷하면 목록을 건너뛰었을 수 있다.
class RejoinPage(val rows: ByteArray, val cards: List<RejoinCard>, val width: Int, val height: Int,
    val named: Boolean = false, val readable: Boolean = true) {
    companion object { const val WIDTH = 80 }

    fun shift(next: RejoinPage, direction: Int): Int? {
        if (rows.size != next.rows.size || rows.isEmpty()) return null
        val height = rows.size / WIDTH
        val errors = DoubleArray(height / 2 + 1) { d ->
            var sum = 0L
            val start = if (direction > 0) d else 0
            val end = start + height - d
            for (y in start until end step 3) {
                val i = y * WIDTH
                val j = (y - direction * d) * WIDTH
                for (x in 0 until WIDTH) {
                    sum += abs((rows[i + x].toInt() and 255) - (next.rows[j + x].toInt() and 255))
                }
            }
            sum.toDouble() / (((height - d + 2) / 3) * WIDTH)
        }
        val best = errors.indices.minBy { errors[it] }
        if (errors[best] > 8 || errors.indices.any {
                abs(it - best) > 4 && errors[it] <= errors[best] * 1.2 + 0.4
            }) return null
        return direction * best
    }
}

class RejoinScan {
    private enum class Phase { TOP, DOWN, RETURN }
    private var phase = Phase.TOP
    private var previous: RejoinPage? = null
    private var offset = 0
    private val found = mutableListOf<RejoinCard>()
    val direction get() = if (phase == Phase.DOWN) 1 else -1
    val count get() = found.size
    val score get() = found.maxOfOrNull { it.score }

    private fun incomplete(): Nothing =
        throw Stop(RejoinCheck.INCOMPLETE, fatal = true)

    // null이면 direction 방향으로 한 번 더 넘긴다.
    fun visit(page: RejoinPage): RejoinCard? {
        val old = previous
        previous = page
        if (old == null) return null
        val shift = old.shift(page, direction) ?: incomplete()
        val atTop = phase == Phase.TOP
        if (atTop) {
            if (shift != 0) return null
            phase = Phase.DOWN
        } else offset += shift

        val visible = page.cards.map { it.copy(y = it.y + offset) }
        if (phase == Phase.DOWN) {
            for (card in visible) {
                val i = found.indexOfFirst { it.same(card) }
                if (i < 0) found.add(card)
                else if (found[i].score < card.score) found[i] = card
            }
            if (shift != 0 || atTop) {
                return null
            }
            found.sortByDescending { it.score }
            val best = found.firstOrNull()
            if (best == null || best.score < 0.85)
                throw Stop(when {
                    !page.named -> RejoinCheck.MISSING
                    page.readable -> RejoinCheck.NO_NAME
                    else -> RejoinCheck.UNREADABLE
                }, fatal = true)
            if (found.drop(1).any { it.score >= 0.85 || best.score - it.score < 0.15 - 1e-9 })
                throw Stop("비슷한 캐릭터가 여러 개라 멈췄어요. 화면을 확인해 주세요.", fatal = true)
            phase = Phase.RETURN
        }
        val best = found.first()
        val hit = page.cards.singleOrNull { it.copy(y = it.y + offset).same(best) && it.score >= 0.85 }
        // 이름으로 찾은 카드는 잘리지 않았을 때만 누를 곳이 있다. 맨 위 카드도 누른다
        if (hit?.hit != null && hit.x in 1 until page.width &&
            (hit.named || hit.y in page.height / 7 until page.height * 9 / 10) &&
            page.cards.none { it !== hit && hit.score - it.score < 0.15 - 1e-9 }) return hit
        if (offset <= 0 || shift == 0 && returning) incomplete()
        returning = true
        return null
    }

    private var returning = false
}
