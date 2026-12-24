package com.devdooooo.hunt

/** 캐릭터 사망 (HP 0 + 리스타트 창) → 리스타트 후 기다렸다가 처음부터 */
class Died(val msg: String) : Exception(msg)

/**
 * 사망 판단 (Doo 12/23): HP 0 과 리스타트 창(Restart·Quit·Cancel)을 같이 봄. 살아 있을 때도 같은 창이 열림.
 *   HP 0 + 창 있음 → 두 번 이어서 맞으면 사망
 *   HP 0 + 창 없음 → 잘못 읽었을 수 있음 → 다시 확인. 계속 그러면 누르지 않고 멈춤
 *   HP 있음 + 창 있음 → 사망 아님. 두 번 이어서 맞으면 창만 닫음
 */
class DeathWatch {
    enum class Act { NONE, DEAD, CLOSE, NO_WINDOW }

    private var dead = 0
    private var alive = 0
    private var zeroSince = 0L
    private var lookedAt = 0L

    fun reset() { dead = 0; alive = 0; zeroSince = 0L; lookedAt = 0L }

    /** 지금 창을 찾아볼 때인지: HP 0 이거나 방금 창을 봤으면 0.6초, 평소에는 3초마다 */
    fun due(t: Long, hp: Int) = left(t, hp) <= 0
    /** 창을 찾아볼 때까지 남은 시간 */
    fun left(t: Long, hp: Int) = if (lookedAt == 0L) 0L else lookedAt + (if (hp == 0 || alive > 0) FAST_MS else SLOW_MS) - t

    /** [window] = 리스타트 창이 보임, [game] = 게임 화면이 맞음 (존 글자 보임, 화면이 멈춰 있지 않음) */
    fun feed(t: Long, hp: Int, mp: Int, window: Boolean, game: Boolean): Act {
        lookedAt = t
        if (hp == 0 && window) {
            alive = 0; zeroSince = 0L
            return if (++dead >= 2) { reset(); Act.DEAD } else Act.NONE
        }
        dead = 0
        if (hp == 0) {
            alive = 0
            if (!game) { zeroSince = 0L; return Act.NONE }
            if (zeroSince == 0L) zeroSince = t
            // HP·MP가 둘 다 0이면 바가 안 읽히는 화면(던전 시간 끝나 튕김·로딩·창 가림)일 때가 많음 → 더 지켜봄 (턴사냥 fb 4/5)
            return if (t - zeroSince > if (mp > 0) 10_000L else 15_000L) { reset(); Act.NO_WINDOW } else Act.NONE
        }
        zeroSince = 0L
        // HP 1~3%는 빈 바를 잘못 읽은 것일 수도 있어 누르지도 닫지도 않음
        if (!window || hp <= 3) { alive = 0; return Act.NONE }
        return if (++alive >= 2) { alive = 0; Act.CLOSE } else Act.NONE
    }

    companion object {
        /** 창을 찾아보기 이만큼 전부터 그 자리를 잘라 둠 (사냥 중 판독 간격 0.5초보다 길게) */
        const val LEAD_MS = 700L
        const val FAST_MS = 600L
        const val SLOW_MS = 3000L
    }
}

/**
 * HP 바(빨간 띠)가 화면에 보이는지. 채팅창을 키우면 HP 바가 위로 올라가(기준 878 → 762) 살아 있어도 HP 0 으로 읽힘 (Doo 캡처 12/23)
 * → HP 0 인데 이 띠가 있으면 사망이 아니라 자리가 달라진 것.
 * 띠 = 왼쪽 끝(765)부터 이어진 빨강이 같은 길이로 16~36줄. 예전 녹화의 사냥·마을 장면에서는 원래 자리 말고는 나온 적 없음
 * [px] = 기준 좌표의 색 (0xRRGGBB)
 */
fun redBarAt(px: (Int, Int) -> Int): Int? {
    fun red(x: Int, y: Int): Boolean {
        var r = 0; var g = 0; var b = 0
        for (dy in -1..1) for (dx in -1..1) { val c = px(x + dx, y + dy); r += c shr 16 and 0xff; g += c shr 8 and 0xff; b += c and 0xff }
        return Screen.isRed(((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9))
    }
    var top = 0; var lo = 0; var hi = 0; var rows = 0
    for (y in 640..960) {
        var n = 0
        if (y < 960) while (n < 20 && red((765 + 312 * (n + 0.5f) / 60).toInt(), y)) n++
        if (rows > 0 && n >= 4 && maxOf(hi, n) - minOf(lo, n) <= 2) { rows++; lo = minOf(lo, n); hi = maxOf(hi, n); continue }
        if (rows in 16..36) return top + rows / 2
        if (n >= 4) { top = y; lo = n; hi = n; rows = 1 } else rows = 0
    }
    return null
}
