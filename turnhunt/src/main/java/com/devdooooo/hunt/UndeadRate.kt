package com.devdooooo.hunt

/** 한 사냥 동안 턴 언데드의 빛과 경험치를 따로 셈 */
class UndeadRate {
    private companion object {
        const val WINDOW = 1700L
        const val EXP_MS = 1200L
        const val MIN_MS = 600L
        const val GLOW = 150
    }

    private class Attempt(
        val at: Long, val x: Float, val y: Float,
        val mp: Int, val exp: Report.Exp?, val glow: Int?
    ) {
        var dropped = false
        var lit = false
        var glowRead = false
        var raised = false
        var expSame = false
    }

    private var pending: Attempt? = null
    private var tries = 0
    private var hit = 0
    private var miss = 0
    private var up = 0
    private var same = 0

    fun tap(at: Long, x: Float, y: Float, mp: Int, exp: Report.Exp?, glow: Int?) {
        close(at)
        pending = Attempt(at, x, y, mp, exp, glow)
        tries++
    }

    fun waiting(at: Long): Pair<Float, Float>? {
        val a = pending ?: return null
        if (at - a.at !in 0L..WINDOW) return null
        return a.x to a.y
    }

    fun look(at: Long, mp: Int, exp: Report.Exp?, glow: Int?) {
        val a = pending ?: return
        val elapsed = at - a.at
        if (elapsed < 0) return
        if (elapsed > WINDOW) {
            close(at)
            return
        }

        if (a.mp > 0 && mp > 0 && a.mp - mp >= 2) a.dropped = true

        // 누르기 전부터 노랗거나 처음 값을 못 읽었으면 빛은 모름
        if (a.glow != null && a.glow < GLOW && glow != null) {
            if (glow >= GLOW) a.lit = true
            if (elapsed >= MIN_MS) a.glowRead = true
        }

        if (elapsed <= EXP_MS && a.exp != null && exp != null) {
            val gain = Report.gain(a.exp, exp)
            if (gain != null && gain > 0.0 && gain <= 5.0) a.raised = true
            if (gain == 0.0 && elapsed >= MIN_MS) a.expSame = true
        }
    }

    fun close(at: Long) {
        val a = pending ?: return
        pending = null
        if (a.lit) hit++
        else if (a.glowRead && a.dropped && at - a.at >= MIN_MS) miss++

        if (a.lit || a.dropped) {
            if (a.raised) up++
            else if (a.expSame) same++
        }
    }

    fun total(at: Long, end: Long): Report.Undead? {
        close(at)
        if (tries == 0) return null
        return Report.Undead(end, tries, hit, miss, up, same)
    }
}
