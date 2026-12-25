package com.devdooooo.hunt

import java.util.Locale

/** 사냥 감시를 초기화해도 남겨 두는 HP 판독 기록 */
class HpTrail {
    private data class Entry(val at: Long, val hp: Int, val grey: Boolean)

    private val items = ArrayDeque<Entry>()

    @Synchronized
    fun add(at: Long, hp: Int, grey: Boolean) {
        if (items.isNotEmpty() && at < items.last().at) items.clear()
        items.addLast(Entry(at, hp, grey))
        while (items.isNotEmpty() && items.first().at < at - 30000L) {
            items.removeFirst()
        }
    }

    @Synchronized
    private fun window(until: Long): List<Entry> =
        items.filter { it.at in (until - 5000L)..until }

    fun text(until: Long): String {
        val readings = window(until)
        if (readings.isEmpty()) return "기록 없음"

        val changes = ArrayDeque<Entry>()
        var previous: Entry? = null
        var longest = 0L
        var shortened = false
        for (item in readings) {
            val prev = previous
            if (prev != null) longest = maxOf(longest, item.at - prev.at)
            if (prev == null || prev.hp != item.hp || prev.grey != item.grey) {
                if (changes.size == 40) {
                    changes.removeFirst()
                    shortened = true
                }
                changes.addLast(item)
            }
            previous = item
        }

        return buildString {
            if (shortened) append("앞부분 생략 · ")
            append(changes.joinToString(" → ") {
                val sec = String.format(Locale.US, "%.1f", (it.at - until) / 1000.0)
                "${sec}초 ${it.hp}%${if (it.grey) "(회색)" else ""}"
            })
            append(" · 판독 ${readings.size}회 · 가장 긴 간격 ${longest}ms")
        }
    }
}
