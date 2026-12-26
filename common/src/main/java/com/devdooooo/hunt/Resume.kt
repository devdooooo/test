package com.devdooooo.hunt

/** 문제로 귀환한 뒤 다시 사냥한 시각. 10분 안에 2번까지 */
class ResumeLimit {
    private val times = ArrayDeque<Long>()

    fun full(t: Long): Boolean {
        while (times.isNotEmpty() && t - times.first() >= 600_000L) {
            times.removeFirst()
        }
        return times.size >= 2
    }

    fun add(t: Long) {
        times.addLast(t)
    }

    fun clear() = times.clear()
}

/** 사냥을 끊은 문제. 귀환과 점검은 run()이 이어서 */
class Trouble(val why: String, val urgent: Boolean = false, val at: Long = 0L) : Exception(why)

/** 시간이 다 됐을 때 회복된 것으로 볼지. 가득 차도 바 끝이 몇 % 낮게 읽히는 화면이 있어 5%까지 봐줌 */
fun refillEnough(hp: Int, mp: Int, hpGoal: Int, mpGoal: Int) = hp >= hpGoal - 5 && mp >= mpGoal - 5

fun resumeHpGoal(hpReturn: Int) = maxOf(80, hpReturn + 10).coerceAtMost(95)
