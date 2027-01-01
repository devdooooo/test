package com.devdooooo.hunt

internal fun Reading.atsField() = ats && !townCombat && place?.town != true &&
    (zone == Zone.COMBAT && (zoneSeen || atsTime) || zone == Zone.UNKNOWN && atsTime)

internal fun newTimeOver(base: List<Float>, lines: List<Float>) =
    lines.size > base.size || lines.any { y -> base.none { kotlin.math.abs(it - y) < 8 } }

internal class EntryTele(private val confirmed: Long) {
    private var last = Long.MIN_VALUE
    var retries = 0
        private set
    var sent = false
        private set

    fun waiting(now: Long) = !sent && now - confirmed <= 2000

    suspend fun tryFrame(r: Reading?, now: Long, home: Int, send: suspend () -> Boolean) {
        if (r == null || !waiting(now) || r.at <= last || r.at < confirmed) return
        last = r.at
        if (r.atsField() && r.hp > maxOf(3, home) && now - r.at in 0..500 && send()) sent = true
        else retries++
    }

    fun elapsed(at: Long) = "ATS 확인 → 텔 %.2f초".format(java.util.Locale.US, (at - confirmed) / 1000.0) +
        if (retries == 0) "" else " (재시도 ${retries}회)"
}
