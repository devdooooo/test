package com.devdooooo.hunt

/**
 * 출발 전 회복 (Doo 12/24): 소울(HP → MP)과 힐(MP → HP)을 번갈아 써서 HP·MP를 채움.
 * 녹화 215525 (HP 576 · MP 296): 소울 = HP -50 · MP +15 (약 1.2초), 힐 = MP -11 · HP 약 +63 (약 0.7초) → 한 번씩 주고받으면 MP가 조금씩 남음.
 *  - 녹화에서는 HP가 6까지 내려가 'HP 부족'으로 6초 멈췄음 → 소울은 HP [SOUL_HP]% 이상일 때만
 *  - 힐만 쓰면 목표에 닿을 만큼 모였으면 HP를 끝까지 채움, 아니면 HP를 [HEAL_TO]% 까지만 채우고 다시 소울 (넘쳐서 버리지 않게)
 * [soul]·[heal] = 쓸 수 있는지. 힐 없이 소울만 쓰면 HP가 낮은 채로 남으므로 그때는 둘 다 자연 회복을 기다림
 */
class Refill(
    private var soul: Boolean, private var heal: Boolean,
    private val hpGoal: Int = 100, private val mpGoal: Int = 90,
    private val finish: Boolean = false
) {
    private var finishing = false
    enum class Act { DONE, SOUL, HEAL, WAIT }

    private var healing = true
    private var last: Act? = null
    private var beforeHp = 0; private var beforeMp = 0
    private var soulMiss = 0; private var healMiss = 0
    /** 눌러도 [MISS]번 이어서 변화가 없어 그만 쓰기로 한 것 (기록용) */
    var gaveUp: Act? = null; private set

    fun full(hp: Int, mp: Int) = hp >= hpGoal && mp >= mpGoal

    /** 새로 읽은 HP·MP(%)로 다음에 할 일 */
    fun next(hp: Int, mp: Int): Act {
        gaveUp = null
        when (last) {
            Act.SOUL -> { soulMiss = if (mp > beforeMp || mp >= 98) 0 else soulMiss + 1; if (soulMiss >= MISS) { soul = false; gaveUp = Act.SOUL } }
            Act.HEAL -> { healMiss = if (hp > beforeHp || hp >= 98) 0 else healMiss + 1; if (healMiss >= MISS) { heal = false; gaveUp = Act.HEAL } }
            else -> {}
        }
        val a = pick(hp, mp)
        last = a; beforeHp = hp; beforeMp = mp
        return a
    }

    private fun pick(hp: Int, mp: Int): Act {
        if (finish && hp >= 90 && mp >= 98) finishing = true
        if (full(hp, mp)) return Act.DONE
        if (!heal) return Act.WAIT
        val canHeal = mp >= HEAL_MP && hp < hpGoal
        // 마무리에 들어가면 소울을 더 쓰지 않아요.
        if (finishing) return if (canHeal) Act.HEAL else Act.WAIT
        if (!soul || mpGoal <= 0) return if (canHeal) Act.HEAL else Act.WAIT
        // 남은 HP를 힐로 채우고도 MP가 목표만큼 남는지 (HP 1%를 채우는 데 MP 약 0.34%)
        val enough = mp - (hpGoal - hp).coerceAtLeast(0) * MP_PER_HP >= mpGoal + 1
        val canSoul = hp >= SOUL_HP && mp < 98
        if (enough) return if (canHeal) Act.HEAL else Act.WAIT
        if (healing && (hp >= minOf(HEAL_TO, hpGoal) || !canHeal)) healing = false
        else if (!healing && !canSoul) healing = true
        return when {
            healing && canHeal -> Act.HEAL
            canSoul -> Act.SOUL
            canHeal -> Act.HEAL
            else -> Act.WAIT
        }
    }

    companion object {
        const val SOUL_HP = 40
        const val HEAL_TO = 90
        const val HEAL_MP = 6
        const val MP_PER_HP = 0.34f
        const val MISS = 5
    }
}
