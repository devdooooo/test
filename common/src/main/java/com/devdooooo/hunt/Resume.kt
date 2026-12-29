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

/** 사냥터로 떠나거나 돌아가려면 HP가 이만큼(%)은 차 있어야 함 (Doo 12/29) */
const val DEPART_HP = 90

fun resumeHpGoal(hpReturn: Int) = maxOf(DEPART_HP, hpReturn + 10).coerceAtMost(95)

/** HP가 [goal]% 이상인 판독이 두 번 이어졌는지. 화면이 그대로면 새 판독이 안 와서 1초 지난 같은 판독도 셈 */
class DepartHp(private val goal: Int = DEPART_HP) {
    private var last: Reading? = null
    private var lastAt = 0L
    private var count = 0

    fun feed(r: Reading?, t: Long): Boolean {
        if (r == null || r.hp < goal) {
            count = 0
            last = null
            return false
        }
        if (r === last && t - lastAt < 1000) return false
        last = r
        lastAt = t
        return ++count >= 2
    }
}
