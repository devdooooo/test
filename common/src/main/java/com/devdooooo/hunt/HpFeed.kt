package com.devdooooo.hunt

data class HpRead(val at: Long, val hp: Int, val grey: Boolean = false)

/** 캡처 스레드에서 넣고 사냥 쪽에서 한 번씩 꺼냄 */
class HpFeed {
    private val items = ArrayDeque<HpRead>()

    @Synchronized
    fun add(at: Long, hp: Int, grey: Boolean = false) {
        if (items.size >= 64) items.removeFirst()
        items.addLast(HpRead(at, hp, grey))
    }

    @Synchronized
    fun drain(sinceAt: Long): List<HpRead> {
        if (items.isEmpty()) return emptyList()
        val result = items.filter { it.at >= sinceAt }
        items.clear()
        return result
    }

    @Synchronized
    fun clear() {
        items.clear()
    }
}

/** 실제로 들어온 HP 판독 간격 */
class HpMeter {
    private var start: Long? = null
    private var last: Long? = null
    private var count = 0
    private var total = 0L
    private var gaps = 0
    private var longest = 0L

    fun sample(at: Long): String? {
        val prev = last
        if (prev != null && at < prev) reset()
        val first = start ?: at.also { start = it }
        last?.let {
            val gap = at - it
            total += gap
            gaps++
            longest = maxOf(longest, gap)
        }
        last = at
        count++
        if (at - first < 60_000L) return null
        val avg = if (gaps == 0) 0L else total / gaps
        val text = "HP 확인 ${count}번 · 평균 $avg ms · 가장 긴 간격 $longest ms"
        start = at
        count = 0
        total = 0L
        gaps = 0
        longest = 0L
        return text
    }

    fun reset() {
        start = null
        last = null
        count = 0
        total = 0L
        gaps = 0
        longest = 0L
    }
}
