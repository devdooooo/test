package com.devdooooo.hunt

internal class UndeadSpin {
    companion object {
        private val inner = listOf(0 to -75, 60 to -32, 108 to 0, 60 to 32,
            0 to 75, -60 to 32, -108 to 0, -60 to -32)
        private val outerA = listOf(0 to -108, 108 to -54, 216 to 0, 108 to 54,
            0 to 108, -108 to 54, -216 to 0, -108 to -54)
        private val outerB = listOf(54 to -81, 162 to -27, 162 to 27, 54 to 81,
            -54 to 81, -162 to 27, -162 to -27, -54 to -81)
        private val both = inner + outerA + inner + outerB

        fun field(r: Reading?, hpLimit: Int, mpLimit: Int) =
            r != null && r.ats && r.hp > maxOf(3, hpLimit) && r.mp > mpLimit &&
                !r.townCombat && r.place?.town != true && r.place != Place.INN &&
                (r.zone == Zone.COMBAT || r.zone == Zone.UNKNOWN || (r.zone == Zone.NORMAL && r.atsTime))
    }

    private var ring = 0
    private var index = 0
    private var lastKey: Long? = null

    fun remaining(now: Long, gap: Int) = lastKey?.let { (it + gap - now).coerceAtLeast(0L) } ?: 0L

    fun next(range: Int, visible: (Float, Float) -> Hit?): Hit? {
        if (ring != range) {
            ring = range
            index = 0
        }
        val path = if (ring == 2) both else inner
        repeat(path.size) {
            val (dx, dy) = path[index]
            visible(1170f + dx, 390f + dy)?.let { return it }
            advance()
        }
        return null
    }

    private fun advance() {
        index = (index + 1) % (if (ring == 2) both.size else inner.size)
    }

    suspend fun cast(clock: () -> Long, gap: () -> Int, cooldown: Boolean?,
                     ready: () -> Boolean, press: suspend () -> Boolean,
                     pause: suspend (Long) -> Unit, tap: suspend () -> Boolean) {
        if (cooldown == true || !ready()) return
        val start = clock()
        if (remaining(start, gap()) > 0 || !press()) return
        lastKey = start
        pause((100L - (clock() - start)).coerceAtLeast(0))
        if (clock() - start <= 400 && ready() && tap()) advance()
    }
}
