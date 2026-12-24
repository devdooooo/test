package com.devdooooo.hunt

/**
 * 사냥 중 위험하면 텔레포트할지 정함 (두 앱 공통, Doo 12/24).
 *  - HP 기준: HP가 [hpPct]% 이하로 두 번 이어서 읽히면 한 번. 그 뒤에는 기준보다 10% 넘게 회복했거나, 누른 때보다 10% 더 떨어졌을 때만 다시
 *  - HP 급감: 1초 안에 [dropPct]% 이상 줄면 바로
 *  - 공격 알림: 퍼플의 '캐릭터가 공격받고 있습니다' 알림이 오면 한 번 (AttackNoti)
 * 0 = 그 조건은 안 씀. 시각은 부르는 쪽 시계(ms).
 */
class DangerTele(private val hpPct: Int, private val dropPct: Int, private val noti: Boolean) {
    private val hist = ArrayDeque<Pair<Long, Int>>()   // 최근 1초 HP
    private var low = 0
    private var firedHp = -1   // HP 기준으로 누른 때의 HP (-1 = 다시 누를 수 있음)

    /** 텔레포트할 까닭, 없으면 null. [can] = 지금 눌러도 되는지 (ATS 사냥 중 · 마지막 텔레포트 후 1.5초), [attack] = 새 공격 알림이 왔는지 */
    fun feed(t: Long, hp: Int, can: Boolean, attack: Boolean): String? {
        if (hp <= 0) return null
        hist.addLast(t to hp)
        while (t - hist.first().first > 1000) hist.removeFirst()
        if (firedHp >= 0 && (hp > minOf(hpPct + REARM, 99) || hp <= firedHp - REARM)) firedHp = -1
        low = if (hpPct > 0 && hp <= hpPct) low + 1 else 0
        if (!can) return null
        val top = hist.maxOf { it.second }
        val why = when {
            noti && attack -> "공격 알림"
            dropPct > 0 && top - hp >= dropPct -> "1초 안에 HP $top% → $hp%"
            low >= 2 && firedHp < 0 -> "HP $hp% (기준 $hpPct%)"
            else -> return null
        }
        hist.clear()
        if (hpPct > 0 && hp <= hpPct) firedHp = hp
        return why
    }

    companion object {
        private const val REARM = 10

        /** 사냥을 시작할 때: 설정대로 만들고, 그 전에 온 공격 알림은 잊음 */
        fun start(svc: android.content.Context, p: Prefs): DangerTele {
            AttackNoti.reset()
            DLog.i("  위험 텔포: HP ${if (p.hpTele) "${p.hpTelePct}% 이하" else "꺼짐"} · 1초에 ${p.teleHpDrop}% · 공격 알림 ${if (!p.attackTele) "꺼짐" else if (AttackNoti.allowed(svc)) "켜짐" else "권한 없음"}")
            return DangerTele(if (p.hpTele) p.hpTelePct else 0, p.teleHpDrop.coerceIn(0, 100), p.attackTele)
        }
    }
}
