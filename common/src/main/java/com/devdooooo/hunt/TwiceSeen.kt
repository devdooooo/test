package com.devdooooo.hunt

import kotlin.math.abs

/** 흐린 글자를 믿어도 되는지: 같은 자리(기준 좌표)에서 0.1초 넘게 떨어져 두 번 이어서 보였을 때만 */
class TwiceSeen {
    private class S(val x: Float, val y: Float, val first: Long, var last: Long)
    private val seen = HashMap<String, S>()

    /** [at] = 이번에 보인 자리 (안 보였으면 null) */
    @Synchronized fun ok(name: String, at: Pair<Float, Float>?, now: Long): Boolean {
        if (at == null) { seen.remove(name); return false }
        val p = seen[name]
        if (p == null || now - p.last > KEEP_MS || abs(p.x - at.first) > NEAR || abs(p.y - at.second) > NEAR) {
            seen[name] = S(at.first, at.second, now, now); return false
        }
        p.last = now
        return now - p.first >= GAP_MS
    }

    companion object { const val GAP_MS = 100L; const val KEEP_MS = 1500L; const val NEAR = 6f }
}
