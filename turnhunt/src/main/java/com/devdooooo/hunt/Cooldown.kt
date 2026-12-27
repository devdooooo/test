package com.devdooooo.hunt

/** 1440×1080 게임 화면의 퀵슬롯 8칸. 중앙 숫자는 화살표 비교에서 제외한다. */
internal object TurnIcon {
    private val ring = "4221113456332322232357f422244268beefc0244bb110afe5034d301ad11014ba612115c2223ed12224812233eb3231d2c2356a4b364553558c0219dfe47ad601238ff89851122221c6011222322322022223332".map { it.digitToInt(16) }.toIntArray()

    fun read(gray: ByteArray): Boolean? {
        if (gray.size != 324 * 160) return null
        fun g(x: Int, y: Int) = gray[y * 324 + x].toInt() and 255
        var best = 0.68
        var cx = 0
        var cy = 0
        for (slot in 0..7) for (dy in -5..5) for (dx in -5..5) {
            val x = 45 + slot % 4 * 76 + dx
            val y = 38 + slot / 4 * 74 + dy
            var n = 0
            var a = 0.0
            var b = 0.0
            var aa = 0.0
            var bb = 0.0
            var ab = 0.0
            for (i in ring.indices) {
                val u = i % 13 * 4 - 24
                val v = i / 13 * 4 - 24
                if (kotlin.math.abs(u) <= 8 && kotlin.math.abs(v) <= 8) continue
                val p = x + u
                val q = y + v
                val t = ring[i]
                val value = g(p,q) + g(p+1,q) + g(p,q+1) + g(p+1,q+1)
                n++
                a += t; b += value; aa += t*t; bb += value*value; ab += t*value
            }
            val score = (ab - a*b/n) / kotlin.math.sqrt((aa - a*a/n)*(bb - b*b/n))
            if (score > best) {
                best = score
                cx = x
                cy = y
            }
        }
        if (cx == 0) return null
        var ink = 0
        for (y in cy-6 until cy+6) for (x in cx-6 until cx+6) if (g(x,y) > 120) ink++
        return when {
            ink >= 18 -> true
            ink <= 5 -> false
            else -> null
        }
    }
}

internal class CooldownRate {
    private var prior: Boolean? = null
    private var previous: Report.Exp? = null
    private var base: Report.Exp? = null
    private var last = -1001L
    private var tries = 0
    private var hit = 0
    private var miss = 0

    fun resetEdge() {
        prior = null
        previous = null
        base = null
    }

    fun observe(at: Long, active: Boolean?, exp: Report.Exp?) {
        if (at - last > 1000) resetEdge()
        if (active == null) return
        last = at
        if (active && prior == false) {
            tries++
            base = previous
        }
        val before = base
        if (before != null && exp != null) {
            val gain = Report.gain(before, exp)
            if (gain != null && gain > 0) {
                hit++
                base = null
            } else if (!active && gain == 0.0) miss++
        }
        if (!active) base = null
        prior = active
        previous = exp
    }

    fun total(end: Long) = if (tries == 0) null else Report.Undead(end, tries, hit, miss, hit, miss, cooldown = true)
}
