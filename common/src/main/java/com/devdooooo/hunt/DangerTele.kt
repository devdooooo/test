package com.devdooooo.hunt

internal const val SOUL_REST_MS = 800L

internal class SoulDrop(private val start: Long, private val before: Int?, private val log: (String) -> Unit) {
    companion object { const val MAX_MS = 4000L; const val DROP_PCT = 20 }

    private var fell = false
    private var logged = false
    var ended = false
        private set

    fun update(t: Long, hp: Int) {
        if (t < start) return
        if (before != null && hp <= before - 5) fell = true
        ended = t - start >= MAX_MS || (before != null && fell && hp >= before - 3)
    }

    fun report(t: Long, top: Int, hp: Int) {
        if (logged) return
        logged = true
        log("소울 뒤 ${t - start}ms · HP $top% → $hp% · 급감 기준 20%로 봐줌")
    }
}

internal class SoulPass(
    private val startAt: Long,
    delayMs: Long,
    private val log: (String) -> Unit = {}
) {
    private val until = startAt + minOf(delayMs + 1000L, 3000L)
    private var healAt: Long? = null
    private var high = 0
    private var bottom = 101
    private var fell = false
    var ended = false
        private set

    fun heal(t: Long) {
        if (!ended && healAt == null && t >= startAt && t < until) healAt = t
    }

    fun active(t: Long, hp: Int, limit: Int): Boolean {
        if (ended || t < startAt) return false
        high = maxOf(high, hp)
        bottom = minOf(bottom, hp)
        if (high - hp >= 5) fell = true
        val heal = healAt
        val reason = when {
            t >= until -> "시간"
            fell && heal != null && t >= heal && hp >= bottom + 2 && hp > limit -> "회복"
            else -> return true
        }
        ended = true
        val elapsed = if (heal == null) "힐 전" else "힐 뒤 ${t - heal}ms"
        log("소울 뒤 ${t - startAt}ms · $elapsed · HP $high% → $bottom% → $hp% · $reason")
        return false
    }
}

/**
 * 사냥 중 위험하면 텔레포트할지 정함 (두 앱 공통, Doo 12/24).
 *  - HP 기준: HP가 [hpPct]% 이하로 두 번 이어서 읽히면 한 번. 1.5초 뒤에도 기준 이하에서 3%p 이상 감소가 이어지면 다시. 기존 10%p 재발동도 유지
 *  - HP 급감: 최근 1초 최고값보다 [dropPct]%p 이상 감소. 빠른 판독은 이어서 확인
 *  - 공격 알림: 퍼플의 '캐릭터가 공격받고 있습니다' 알림이 오면 한 번 (AttackNoti)
 * 0 = 그 조건은 안 씀. 시각은 부르는 쪽 시계(ms).
 */
class DangerTele(
    private val hpPct: Int,
    private val dropPct: Int,
    private val noti: Boolean,
    private val minMs: Long = 0
) {
    private val hist = ArrayDeque<Pair<Long, Int>>()
    internal var before = 0
        private set
    /** 마지막으로 위험하다고 본 때가 소울로 깎인 HP를 봐주는 동안이었음 (공격 리포트용) */
    internal var atSoul = false
        private set
    private var lowBefore = 0
    private var low = 0
    private var lowAt = 0L
    private var dropHits = 0
    private var dropAt = 0L
    private var previous: HpRead? = null
    private var firedHp = -1
    private var firedAt: Long? = null
    private val fall = ArrayDeque<Pair<Long, Int>>()
    private var fallHits = 0
    private var fallAt = 0L
    private var dropRestUntil = Long.MIN_VALUE

    private var originalAt: Long? = null
    internal var soulDrop: SoulDrop? = null
        set(value) {
            if (field === value) return
            field = value
            clearDrop()
        }

    internal fun cancelSoul() {
        soulDrop = null
        soulPass = null
        dropRestUntil = Long.MIN_VALUE
    }

    internal var soulPass: SoulPass? = null
    var since = 0L
        private set

    /** 소울 직후 급감 비교만 쉼. HP 기준의 연속 횟수와 재발동 상태는 유지 */
    internal fun restDropUntil(until: Long) {
        if (until <= dropRestUntil) return
        dropRestUntil = until
        clearDrop()
        clearFall()
    }

    private fun clearFall() {
        fall.clear()
        fallHits = 0
        fallAt = 0L
    }

    private fun fired(hp: Int, at: Long?) {
        clearDrop()
        clearFall()
        if (hpPct > 0 && hp <= hpPct) {
            firedHp = hp
            firedAt = at
        }
    }

    private fun clearDrop() {
        originalAt = null
        hist.clear()
        dropHits = 0
        dropAt = 0L
    }

    /** 연속 판독만 끊음. 이미 누른 HP 기준은 유지 */
    fun resetSamples() {
        clearDrop()
        clearFall()
        low = 0
        lowAt = 0L
        previous = null
        since = 0L
    }

    /** 같은 화면에서 공격 알림만 확인할 때 HP 횟수는 늘리지 않음 */
    fun attackOnly(hp: Int, can: Boolean): String? {
        if (!noti || !can || hp <= 3) return null
        since = 0L
        fired(hp, previous?.at)
        return "공격 알림"
    }

    fun feed(t: Long, hp: Int, can: Boolean, attack: Boolean): String? {
        since = 0L
        if (hp <= 0 || (minMs > 0 && hp <= 3)) {
            resetSamples()
            return null
        }

        val prev = previous
        if (prev != null && t < prev.at) resetSamples()
        val gap = if (prev == null) 0L else t - prev.at
        val resting = t < dropRestUntil
        // 끊김 뒤 감소도 소울 휴식이 끝난 뒤의 두 판독 사이에서만 비교
        soulDrop?.update(t, hp)
        val ended = soulDrop?.ended == true
        if (ended) soulDrop = null
        val relaxed = soulDrop
        val afterGap = !ended && !resting && minMs > 0 && prev != null &&
            prev.at >= dropRestUntil &&
            gap > 500L && gap <= 5000L && prev.hp - hp > 10

        // 화면이 뜸하게 와도 서로 다른 화면 두 장이 모두 낮으면 위험으로 봄. 5초 넘은 값은 이어진 것으로 보지 않음
        if (minMs > 0 && gap > 500L) {
            originalAt = null
            dropHits = 0
            fallHits = 0
        }
        if (gap > 5000L) {
            clearFall()
            if (minMs > 0) low = 0
        }
        previous = HpRead(t, hp)

        // 쉬는 동안의 HP는 급감 기록에 넣지 않음. 종료 뒤 첫 HP가 새 기준
        val top = if (resting) {
            clearDrop()
            hp
        } else {
            hist.addLast(t to hp)
            while (hist.isNotEmpty() && t - hist.first().first > 1000L) hist.removeFirst()
            hist.maxOf { it.second }
        }

        if (firedHp >= 0 && (hp > minOf(hpPct + REARM, 99) || hp <= firedHp - REARM)) {
            firedHp = -1
            firedAt = null
        }

        val below = hpPct > 0 && hp <= hpPct
        if (firedHp >= 0 && firedAt == null) firedAt = t
        val elapsed = firedAt?.let { t - it } ?: 0L

        val fallTop = if (firedHp < 0 || !below || resting) {
            clearFall()
            hp
        } else if (elapsed >= 500L) {
            // 이동 전에 맞은 값은 비교에서 제외
            val window = if (can) 3000L else 1000L
            fall.addLast(t to hp)
            while (fall.isNotEmpty() && t - fall.first().first > window) fall.removeFirst()
            fall.maxOf { it.second }
        } else hp

        val falling = fallTop - hp >= FALL
        if (falling) {
            if (fallHits == 0) fallAt = t
            fallHits++
        } else fallHits = 0

        // 재발동은 원래 기준으로 판단하고, 첫 텔의 연속 판독만 완화한다.
        val pass = soulPass
        val active = pass?.active(t, hp, hpPct) == true
        val limit = if (active) hpPct - 10 else hpPct
        val lowHp = hpPct > 0 && hp <= limit
        // 세트 중이나 만료 경계를 건너뛴 판독도 두 번 확인한다.
        val oldGap = afterGap && pass == null
        val gapTrigger = oldGap && (relaxed == null || prev!!.hp - hp >= SoulDrop.DROP_PCT)
        if (pass?.ended == true) soulPass = null
        if (lowHp) {
            if (low == 0) {
                lowAt = t
                lowBefore = maxOf(top, prev?.hp ?: hp)
            }
            low++
        } else low = 0

        val oldDrop = !resting && dropPct > 0 && top - hp >= dropPct
        // 기록용으로 기존 조건의 연속 판독 시간도 따로 센다.
        val first = originalAt
        originalAt = if (relaxed != null && oldDrop) first ?: t else null
        val dropped = oldDrop && (relaxed == null || top - hp >= SoulDrop.DROP_PCT)
        if (dropped) {
            if (dropHits == 0) dropAt = t
            dropHits++
        } else dropHits = 0

        if (!can) return null
        val why = when {
            noti && attack -> "공격 알림"
            dropped && (minMs <= 0 || (dropHits >= 2 && t - dropAt >= minMs)) -> {
                since = dropAt
                "1초 안에 HP $top% → $hp%"
            }
            lowHp && firedHp < 0 && (gapTrigger || (low >= 2 && t - lowAt >= minMs)) -> {
                since = if (gapTrigger) t else lowAt
                "HP $hp% (기준 $limit%)"
            }
            falling && fallHits >= 2 && t - fallAt >= minMs && elapsed >= AGAIN_MS -> {
                since = fallAt
                "HP $hp% (기준 $hpPct%) · 텔레포트 뒤에도 $fallTop% → $hp%"
            }
            else -> {
                if (oldDrop && (minMs <= 0 || (first != null && t - first >= minMs))) {
                    relaxed?.report(t, top, hp)
                } else if (oldGap && lowHp && firedHp < 0) {
                    relaxed?.report(t, prev!!.hp, hp)
                }
                return null
            }
        }
        atSoul = relaxed != null
        before = when {
            why.startsWith("1초") -> top
            why.contains("뒤에도") -> fallTop
            why.startsWith("HP") -> lowBefore
            else -> top
        }
        fired(hp, t)
        return why
    }

    companion object {
        private const val REARM = 10
        private const val FALL = 3
        private const val AGAIN_MS = 1500L

        /** 사냥을 시작할 때: 설정대로 만들고, 그 전에 온 공격 알림은 잊음 */
        fun start(svc: android.content.Context, p: Prefs): DangerTele {
            AttackNoti.reset()
            DLog.i("  위험 텔포: HP ${if (p.hpTele) "${p.hpTelePct}% 이하" else "꺼짐"} · 1초에 ${p.teleHpDrop}% · 공격 알림 ${if (!p.attackTele) "꺼짐" else if (AttackNoti.allowed(svc)) "켜짐" else "권한 없음"}")
            return of(p)
        }

        /** 설정을 다시 읽어도 대기 중인 공격 알림은 유지 */
        fun of(p: Prefs): DangerTele {
            return DangerTele(
                if (p.hpTele) p.hpTelePct else 0,
                p.teleHpDrop.coerceIn(0, 100),
                p.attackTele,
                minMs = 120L
            )
        }
    }
}

/** 사냥 중 위험함 → 하던 일(손상도 확인·힐·개수 읽기 등)을 그 자리에서 그만두고 바로 귀환([home]) 또는 텔레포트 */
class Urgent(val why: String, val home: Boolean, val since: Long = 0,
    val before: Int = 0, val hp: Int = 0, val pending: Boolean = false,
    val soul: Boolean = false) : Exception(why)

/**
 * 사냥하는 동안 새 판독마다 위험한지 봄 (두 앱 공통, Doo 12/25: 위험할 때 텔레포트·귀환이 모든 조건보다 먼저).
 * Hunter 의 pause() 가 부르므로 다른 일을 하는 중에도 바로 걸림. 귀환이 텔레포트보다 먼저.
 *  - HP가 [homePct]% 이하로 [homeHits]번 이어서 읽히면 귀환. 1~3%는 잘못 읽은 것일 수 있어 [NEAR_HITS]번
 *  - HP 0은 사망 감시(HunterBase.checkDeath)가 맡음 → 여기서는 아무것도 안 함
 *  - 그 밖은 [tele] 의 조건. [canTele] = 지금 텔레포트해도 되는지 (ATS 사냥 중 · 마지막 텔레포트 후 1.5초)
 */
class HuntGuard(
    private val homePct: Int,
    private val homeHits: Int,
    private val tele: DangerTele,
    private val minMs: Long = 0,
    private val canTele: (Reading) -> Boolean
) {
    internal fun beginSoulDrop(t: Long, log: (String) -> Unit): SoulDrop {
        val before = lastHp.takeIf { it in 4..100 && (lastAt ?: Long.MAX_VALUE) <= t }
        return SoulDrop(t, before, log).also { tele.soulDrop = it }
    }

    internal fun restoreSoulDrop(drop: SoulDrop?) {
        tele.soulDrop = drop?.takeUnless { it.ended }
    }

    internal fun cancelSoul() = tele.cancelSoul()

    internal fun setSoulPass(pass: SoulPass?) {
        tele.soulPass = pass
    }

    private var last: Reading? = null
    private var low = 0
    private var lowAt = 0L
    private var near = 0
    private var nearAt = 0L
    private var lastAt: Long? = null
    private var homeBefore = 0
    private var lastHp = 0

    internal fun restDropUntil(until: Long) {
        tele.restDropUntil(until)
    }

    fun resetSamples() {
        last = null
        low = 0
        near = 0
        lastAt = null
        lastHp = 0
        tele.resetSamples()
    }

    /** 전체 화면보다 나중에 온 HP 전용 판독도 첫 텔 직전에 반영한다. */
    internal fun blocksEntryTele() = lastAt != null && lastHp <= maxOf(3, homePct)

    /** 같은 전체 판독은 두 번 세지 않음 */
    fun check(t: Long, r: Reading?, attack: Boolean): Urgent? {
        if (r == null || r === last) return null
        last = r
        return checkHp(t, r.hp, r, attack)
    }

    /** HP 판독 없이 새 공격 알림만 확인 */
    fun checkAttack(r: Reading): Urgent? {
        val hp = if (lastAt != null) lastHp else r.hp
        if (hp <= 3 || hp <= homePct) return null
        return tele.attackOnly(hp, canTele(r))?.let { Urgent(it, false, before = hp, hp = hp, pending = true) }
    }

    fun checkHp(t: Long, hp: Int, r: Reading, attack: Boolean): Urgent? {
        return checkHpValue(t, hp, attack) { canTele(r) }
    }

    /** HP 위험 판단. 전체 화면 판독 없이도 같은 판단을 단위 시험할 수 있음 */
    internal fun checkHpValue(
        t: Long,
        hp: Int,
        attack: Boolean,
        canTeleport: () -> Boolean
    ): Urgent? {
        val prev = lastAt
        if (prev != null && (t < prev || (minMs > 0 && t - prev > 5000L))) low = 0
        if (prev != null && (t < prev || (minMs > 0 && t - prev > 500L))) near = 0
        if (low == 0 && near == 0) homeBefore = maxOf(lastHp, hp)
        lastAt = t
        lastHp = hp

        if (hp <= 0) {
            low = 0
            near = 0
            tele.resetSamples()
            return null
        }
        if (hp <= 3) {
            low = 0
            tele.resetSamples()
            if (near == 0) nearAt = t
            near++
            return if (near >= NEAR_HITS && (minMs <= 0 || t - nearAt >= 500L)) {
                Urgent("HP 위험 $hp%", true, nearAt, homeBefore, hp, attack)
            } else null
        }

        near = 0
        val danger = hp <= homePct
        if (danger) {
            if (low == 0) lowAt = t
            low++
        } else low = 0

        if (danger && low >= homeHits && t - lowAt >= minMs) {
            return Urgent("HP 위험 $hp%", true, lowAt, homeBefore, hp, attack)
        }
        return tele.feed(t, hp, !danger && canTeleport(), attack)?.let {
            Urgent(it, false, tele.since, tele.before, hp, attack, tele.atSoul)
        }
    }

    companion object { const val NEAR_HITS = 3 }
}
