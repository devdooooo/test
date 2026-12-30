package com.devdooooo.hunt

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

enum class ComboGoal(val label: String) {
    RECOVER("회복형"), KEEP("유지형"), DRAIN("소진형")
}

data class ComboStats(
    val maxHp: Int = 576, val maxMp: Int = 296,
    val soulHp: Int = 50, val soulMp: Int = 15,
    val healMp: Int = 4, val ghealMp: Int = 11, val tripleMp: Int = 15
)

data class ComboCfg(
    val gheal: Boolean, val triple: Boolean, val goal: ComboGoal, val stats: ComboStats,
    val tripleSec: Int, val soulMinHp: Int, val stuckHp: Int, val huntMs: Long
)

sealed class ComboTip {
    object Off : ComboTip()
    object Keep : ComboTip()
    data class Sec(val sec: Int) : ComboTip()
    data class Skip(val why: String) : ComboTip()
}

object Combo {
    const val TIP_MAX = 120

    fun allowed(triple: Boolean, goal: ComboGoal) = triple || goal != ComboGoal.DRAIN

    fun soulPct(s: ComboStats) =
        ((s.soulHp * 100L + s.maxHp - 1) / s.maxHp).toInt()

    fun soulMinHp(s: ComboStats, userMin: Int, teleHp: Int, hpReturn: Int): Int {
        val cost = soulPct(s)
        val tele = if (teleHp > 0) teleHp + cost + 2 else 0
        return maxOf(userMin, tele, hpReturn + cost + 5).coerceAtMost(101)
    }

    fun tripleSec(goal: ComboGoal, s: ComboStats, startMp: Int, huntSec: Int, healCost: Int = 0): Int? {
        if (goal != ComboGoal.DRAIN || s.tripleMp <= 0 || huntSec <= 0) return null
        val available = (startMp - 5) * s.maxMp.toLong() - healCost * 100L
        if (available <= 0) return null
        val budget = available / (100L * s.tripleMp)
        if (budget <= 0) return null
        val sec = huntSec / budget + 1
        return if (sec <= TIP_MAX) sec.toInt() else null
    }

    fun arrows(rate1000: Int, huntSec: Int, tripleSec: Int, arrowMin: Int): Int {
        val shots = if (tripleSec > 0) huntSec.toLong() / tripleSec + 1 else 0L
        val spare = maxOf(500L, arrowMin + 200L)
        val total = rate1000.toLong() * huntSec + (shots * 2 + spare) * 1000L
        return ((total + 4999) / 5000 * 5).toInt()
    }
}

/** 한 판 동안 읽은 값과 실제로 누른 키를 따로 기억해요. */
class ComboRun(
    val cfg: ComboCfg, private val startAt: Long, private val endAt: Long,
    startMp: Int, lastHealAt: Long = 0, previousActAt: Long = lastHealAt
) {
    enum class Act { NONE, SOUL, HEAL }

    private val s = cfg.stats
    private val initialMp = startMp
    private val healCost = if (cfg.gheal) s.ghealMp else s.healMp
    private val soulPct = Combo.soulPct(s)
    private val drain = cfg.goal == ComboGoal.DRAIN
    private val cap = if (cfg.goal == ComboGoal.RECOVER) 97.0 else
        (s.maxMp - s.soulMp) * 100.0 / s.maxMp
    private val duration = (endAt - startAt).coerceAtLeast(1L)
    private fun newSet() = SoulHeal(
        1000L, (cfg.soulMinHp - soulPct - 5).coerceAtLeast(10), if (cfg.gheal) 1 else 2
    )

    private var set = newSet()
    private var second = false
    val waiting get() = set.waiting || second
    var lastHealAt = lastHealAt
        private set
    var souls = 0; private set
    var sets = 0; private set
    var loneHeals = 0; private set
    var unknown = 0; private set
    var lastMp = startMp; private set
    var lastHp = 100; private set

    private var firstHp: Int? = null
    private var lastAct: Long? = previousActAt.takeIf { it > 0 }
    val lastActionAt get() = lastAct ?: 0L
    private var soulAt = 0L
    private var beforeHp = 0
    private var beforeMp = 0
    private var checking = false
    private var misses = 0
    private var restUntil = Long.MIN_VALUE
    private var afterTele = false
    private var candidate = Act.NONE
    internal val soulDelayMs get() = set.delayMs
    internal var setHeal = false
        private set
    private var startPair = false
    private var earned = 0.0
    private var blockedAt: Long? = null
    var stuck = false
        private set

    private var readAt: Long? = null
    private var emptyMs = 0L
    private var highMs = 0L
    private var emptyAt: Long? = null
    private var warned = false
    private val notes = java.util.ArrayDeque<String>()

    private fun amount(pct: Int) = pct * s.maxMp / 100.0

    /** 첫 발은 시작할 때 쏴요. 이미 쏜 발은 빼요. */
    private fun remainingShots(now: Long): Long {
        if (cfg.tripleSec <= 0 || now >= endAt) return 0L
        val interval = cfg.tripleSec * 1000L
        val total = (duration - 1L) / interval + 1L
        val fired = (now - startAt).coerceAtLeast(0L) / interval + 1L
        return (total - fired).coerceAtLeast(0L)
    }

    /** 한 세트를 더 쓰면 귀환할 때 MP가 10%를 넘는지 봐요. */
    private fun skipDrainSet(now: Long, mp: Int): Boolean {
        if (!drain || cfg.tripleSec <= 0) return false
        val gain = s.soulMp.toLong() - healCost.toLong() * (if (cfg.gheal) 1 else 2)
        val left = (mp - 10) * s.maxMp.toLong() +
            (gain - remainingShots(now) * s.tripleMp) * 100L
        return left > 0L
    }

    private fun target(now: Long): Double {
        val progress = ((now - startAt).toDouble() / duration).coerceIn(0.0, 1.0)
        return when (cfg.goal) {
            ComboGoal.KEEP -> initialMp.coerceIn(50, 90).toDouble()
            ComboGoal.RECOVER -> initialMp + (100 - initialMp) * minOf(1.0, progress / 0.8)
            ComboGoal.DRAIN -> initialMp + (5 - initialMp) * progress
        }
    }

    /** 다음 판독까지는 앞에서 읽은 값으로 시간을 세요. */
    private fun countTime(now: Long) {
        val prev = readAt ?: return
        if (lastMp <= 1) emptyMs += (now - prev).coerceAtLeast(0L)
        if (lastMp >= 95) highMs += (now - maxOf(prev, startAt + 120_000L)).coerceAtLeast(0L)
    }

    private fun observe(now: Long, hp: Int, mp: Int, canHeal: Boolean) {
        countTime(now)
        readAt = now
        if (firstHp == null) firstHp = hp
        lastHp = hp
        lastMp = mp
        val blocked = hp < cfg.soulMinHp && !canHeal && hp <= cfg.stuckHp
        blockedAt = if (blocked) blockedAt ?: now else null
        stuck = blockedAt?.let { now - it >= 10_000L } == true
        emptyAt = if (mp <= 1) emptyAt ?: now else null
        if (drain && !warned && now - startAt < duration * 0.8 &&
            emptyAt?.let { now - it >= 30_000L } == true) {
            warned = true
            val sec = if (cfg.tripleSec > 0) " ${ceil(cfg.tripleSec * 1.25).toInt()}초로" else " 더 길게"
            notes.add("MP가 일찍 떨어졌어요. 게임 ATS의 트리플을${sec} 늘려 주세요")
        }
    }

    private fun uncertain() {
        checking = false
        misses = 0
        unknown++
    }

    private fun verify(now: Long, hp: Int, mp: Int) {
        if (!checking || now - soulAt < 700L) return
        checking = false
        val loss = beforeHp - hp
        val gain = mp - beforeMp
        val expected = minOf(s.soulMp.toDouble(), amount(100 - beforeMp))
        when {
            abs(loss - soulPct) <= 3 && abs(gain - expected * 100 / s.maxMp) <= 2 -> {
                sets++
                earned += expected
                misses = 0
            }
            abs(loss) <= 1 && abs(gain) <= 1 -> {
                if (++misses >= 3) {
                    misses = 0
                    restUntil = now + 60_000L
                    notes.add("소울을 3번 눌러도 HP·MP가 그대로예요. 1분 쉬고 다시 해요 (키 확인)")
                }
            }
            else -> uncertain()
        }
    }

    private fun ready(now: Long, gap: Long) = lastAct?.let { now - it >= gap } ?: true

    private fun decide(now: Long, act: Act, gap: Long = 0L): Act {
        val same = candidate == act
        candidate = act
        return if (same && ready(now, gap)) act else Act.NONE
    }

    fun next(now: Long, hp: Int, mp: Int): Act {
        val canHeal = mp.toLong() * s.maxMp / 100 >= healCost
        observe(now, hp, mp, canHeal)
        verify(now, hp, mp)
        setHeal = false
        startPair = false
        if (afterTele && hp >= 90 || set.waiting && now - soulAt >= 5000L) {
            set = newSet()
            if (afterTele && hp >= 90) second = false
        }
        afterTele = false
        if (hp <= 3) return decide(now, Act.NONE)
        if (set.waiting) {
            candidate = Act.NONE
            if (!canHeal || !set.take(now, hp)) return Act.NONE
            setHeal = true
            return Act.HEAL
        }
        if (second) {
            candidate = Act.NONE
            if (hp < cfg.soulMinHp) {
                if (!ready(now, 1000L)) return Act.NONE
                second = false
                if (canHeal) return Act.HEAL
            } else second = false
        }
        fun heal(gap: Long) = decide(now, if (canHeal) Act.HEAL else Act.NONE, gap)
        if (hp < cfg.soulMinHp) {
            startPair = true
            return heal(15_000L)
        }
        if (mp > cap) return if (hp < 90) heal(30_000L) else decide(now, Act.NONE)
        val e = mp - target(now)
        val go = if (drain) -5 else -3
        if (now >= restUntil && !skipDrainSet(now, mp)) {
            if (e <= go - 5) return decide(now, Act.SOUL, 15_000L)
            if ((if (drain) e < -5 else e <= -3) ||
                (!drain && hp < 90 && e - healCost * 100.0 / s.maxMp < -5))
                return decide(now, Act.SOUL, 20_000L)
        }
        return when {
            hp < 80 -> heal(20_000L)
            hp < 90 -> heal(30_000L)
            else -> decide(now, Act.NONE)
        }
    }

    fun did(act: Act, now: Long) {
        if (act == Act.NONE) return
        lastAct = now
        candidate = Act.NONE
        when (act) {
            Act.SOUL -> {
                souls++
                beforeHp = lastHp
                beforeMp = lastMp
                checking = true
                soulAt = now
                set.souled(now)
            }
            Act.HEAL -> {
                lastHealAt = now
                if (checking) uncertain()
                if (setHeal) earned -= healCost else {
                    loneHeals++
                    second = startPair
                }
            }
            Act.NONE -> Unit
        }
    }

    fun teleported() { afterTele = true }

    fun note(): String? = notes.pollFirst()

    fun leftover(now: Long): Boolean {
        if (!drain || cfg.tripleSec <= 0) return false
        // 화면 알림이라 곧 나갈 한 발까지 넉넉히 세요. 출발하자마자 잘못 뜨지 않게 해요.
        val remaining = (endAt - now).coerceAtLeast(0L)
        val shots = if (remaining == 0L) 0L else
            (remaining - 1) / (cfg.tripleSec * 1000L) + 1
        return amount(lastMp) - shots * s.tripleMp > amount(10)
    }

    fun tip(now: Long): ComboTip {
        if (!drain) return if (cfg.triple) ComboTip.Off else ComboTip.Skip("트리플 없음")
        val elapsed = now - startAt
        if (elapsed < 600_000L) return ComboTip.Skip("사냥이 10분보다 짧아요")
        if (cfg.tripleSec <= 0) return ComboTip.Skip("트리플 초를 적어 주세요")
        if (souls > 0 && unknown * 10L >= souls) return ComboTip.Skip("소울 확인이 부족해요")
        val prev = readAt ?: now
        val empty = emptyMs + if (lastMp <= 1) (now - prev).coerceAtLeast(0L) else 0L
        val high = highMs + if (lastMp >= 95)
            (now - maxOf(prev, startAt + 120_000L)).coerceAtLeast(0L) else 0L
        if (empty * 10 >= elapsed) return ComboTip.Skip("MP가 오래 바닥났어요")
        if (high * 10 >= elapsed) return ComboTip.Skip("MP가 오래 가득 찼어요")
        val cost = loneHeals.toDouble() * healCost
        val used = amount(initialMp - lastMp) + earned - cost
        val need = amount(initialMp - 5) - cost
        if (need <= 0) return ComboTip.Off
        if (used <= 0) return ComboTip.Skip("소모를 못 잼")
        if (lastMp <= 10 && sets <= 10) return ComboTip.Keep
        val old = cfg.tripleSec
        val sec = (old * used / need).roundToInt().coerceIn(
            ceil(old * 0.75).toInt(), floor(old * 1.25).toInt()
        )
        if (sec > Combo.TIP_MAX) return ComboTip.Off
        return if (sec == old) ComboTip.Keep else ComboTip.Sec(sec)
    }

    fun summary(): String {
        val heal = if (cfg.gheal) "익힐 1번" else "힐 2번"
        return "${cfg.goal.label} · 소울 + $heal · MP $initialMp→$lastMp% · " +
            "HP ${firstHp ?: lastHp}→$lastHp% · 세트 ${sets}번 · 힐만 ${loneHeals}번"
    }
}
