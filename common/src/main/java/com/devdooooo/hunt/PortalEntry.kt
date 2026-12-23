package com.devdooooo.hunt

// 공간의 일그러짐 입장에서 '지금 누를지'를 정하는 부분 (화면·폰 없이 시험할 수 있게 따로 둠)

/** 자리가 이만큼 넉넉하면(가림·가장자리에서 떨어진 거리, 타원 중 보이는 비율) 한 번만 보고 바로 누름 */
const val PORTAL_WIDE_FREE = 30f
const val PORTAL_WIDE_VIS = 0.5f

/**
 * 고른 자리를 지금 눌러도 되는지. [free] < [min] 이면 다 가려진 것 → 안 누름.
 * 넉넉하면 바로, 좁으면 바로 앞 화면에서도 비어 있었을 때만([okBefore]) — 지나가는 몹을 누르지 않게
 */
fun portalTapNow(free: Float, vis: Float, min: Float, okBefore: Boolean): Boolean =
    free >= min && (okBefore || (free >= PORTAL_WIDE_FREE && vis >= PORTAL_WIDE_VIS))

/**
 * '발을 내딛는다'를 누른 뒤: 대화창이 닫혔으면 GONE, 그대로면 [RETAP]ms 뒤 한 번 더 누름(AGAIN), 그래도 그대로면 STUCK.
 * 터치가 씹힌 것을 5초 동안 모르고 포탈 앞에 서 있거나 '이용 시간 끝'으로 잘못 보지 않게 함
 */
class StepWatch(private var tapAt: Long) {
    enum class Act { WAIT, AGAIN, GONE, STUCK }
    private var taps = 1

    fun feed(now: Long, shown: Boolean): Act = when {
        !shown -> Act.GONE
        now - tapAt < RETAP -> Act.WAIT
        taps >= MAX_TAPS -> Act.STUCK
        else -> { taps++; tapAt = now; Act.AGAIN }
    }

    /** 이동 직전에 ATS 를 누르면 씹힘 → 마지막으로 누른 뒤 [min]ms 가 되려면 더 기다릴 시간 */
    fun left(now: Long, min: Long) = (min - (now - tapAt)).coerceAtLeast(0)

    companion object { const val RETAP = 700L; const val MAX_TAPS = 2 }
}
