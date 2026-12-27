package com.devdooooo.hunt

import kotlin.math.roundToLong

/** 잠깐 어두워진 화살 칸은 0개로 보지 않아요. */
class EmptyArrow {
    private var firstAt = 0L
    private var lastAt = 0L
    private var count = 0
    private var confirmed = false

    val pending: Boolean get() = count > 0 && !confirmed
    val started: Boolean get() = count == 1 && !confirmed

    fun feed(raw: SlotNum, now: Long): SlotNum {
        if (!raw.empty) {
            count = 0
            confirmed = false
            return raw
        }
        if (count == 0 || now < lastAt || now - lastAt > 10000L) {
            firstAt = now
            count = 0
            confirmed = false
        }
        lastAt = now
        count++
        if (count >= 3 && now - firstAt >= 8000L) confirmed = true
        return if (confirmed) SlotNum.ZERO else SlotNum.NONE
    }
}

/** 쏘는 중에는 두 번 사이에 3발까지 줄어도 마지막 개수를 믿음 */
suspend fun settleArrow(tries: Int, gapMs: Long, wait: suspend (Long) -> Unit, read: suspend () -> SlotNum): SlotNum.Range {
    val seen = ArrayList<SlotNum>()
    for (i in 0 until tries) {
        if (i > 0) wait(gapMs)
        val cur = read()
        seen += cur
        if (i == 0) continue
        val prev = seen[i - 1]
        if (prev.empty && cur.empty) return SlotNum.Range(0, 0, cur.toString())
        val a = prev.exact
        val b = cur.exact
        if (!prev.empty && !cur.empty && a != null && b != null && a - b in 0..3) {
            return SlotNum.Range(b, b, cur.toString())
        }
    }
    val r = SlotNum.merge(seen)
    // 빈 칸 한 번과 못 읽은 값만으로는 0개로 보지 않음
    return if (r.empty && seen.any { it.empty }) SlotNum.merge(listOf(SlotNum.NONE)) else r
}

private val arrowPattern = Regex("""\?*[0-9*]+""")

/** 같은 자릿수에서 못 읽은 숫자는 살려서 ArrowTrack에 넘김 */
fun arrowNum(r: SlotNum.Range): SlotNum = when {
    r.empty -> SlotNum.ZERO
    r.exact != null -> SlotNum(r.exact.toString())
    r.known && arrowPattern.matches(r.text) -> SlotNum(r.text)
    else -> SlotNum.NONE
}

/** 사냥 중 화살이 줄어드는 속도로 다음 탭 확인 시각을 정함 */
class ArrowPace {
    private var first = -1
    private var firstAt = 0L
    private var last = -1
    private var lastAt = 0L
    private var speed = 2.0
    private var idle = false

    /** [n]이 null이면 마지막으로 믿은 개수에서 지금 개수를 예상함 */
    fun next(n: Int?, now: Long, min: Int): Long {
        if (n != null) {
            if (last < 0 || n > last) {
                first = n
                firstAt = now
                speed = 2.0
                idle = false
            } else {
                idle = n == last
                if (now > lastAt && now > firstAt) {
                    val recent = (last - n) * 1000.0 / (now - lastAt)
                    val average = (first - n) * 1000.0 / (now - firstAt)
                    speed = maxOf(recent, average).coerceIn(1.0, 10.0)
                }
            }
            last = n
            lastAt = now
        }
        if (last < 0) return 30_000L
        val elapsed = (now - lastAt).coerceAtLeast(0L) / 1000.0
        val estimate = last - elapsed * speed
        val gap = ((estimate - min) / speed * 1000.0 + 1000.0).roundToLong()
        return gap.coerceIn(if (idle) 10_000L else 5000L, 30_000L)
    }
}
