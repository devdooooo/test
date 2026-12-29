package com.devdooooo.hunt

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val MAX_STOP_MINUTES = 1440
internal fun validStopMinutes(n: Int) = n in 10..MAX_STOP_MINUTES && n % 10 == 0
internal const val RETURN_TRIES = 5
internal const val RETURN_INTERVAL = 3000L

internal fun stopTimeLabel(at: Long): String = if (at <= 0L) "예약을 켜면 설정한 시간 뒤 귀환하고 자동사냥을 멈춰요."
    else "종료 예정 " + SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA).format(Date(at)) + " · 기기 시각"

internal fun Reading.confirmedTownAfter(sent: Long) =
    at > sent && zoneSeen && zone == Zone.SAFE && !townCombat && place?.town == true

/** 시간이 다 돼서 멈출 때 갈 곳 */
internal enum class StopMove { STAY, OREN, HOME }

/** 이미 마을이면 그대로, ATS가 켜져 있으면 말하는 두루마리로 오렌, 그 밖은 귀환 주문서 */
internal fun stopMove(r: Reading?, after: Long): StopMove = when {
    r == null || r.at <= after -> StopMove.HOME
    r.confirmedTownAfter(after) -> StopMove.STAY
    r.ats -> StopMove.OREN
    else -> StopMove.HOME
}

/** 예약이 이미 지났다면 새 사냥 입력 없이 바로 귀환한다. */
internal suspend fun runWithStopTimer(
    deadline: () -> Long,
    clock: () -> Long = System::currentTimeMillis,
    hunt: suspend () -> Unit,
    finish: suspend (Long) -> Unit
) = coroutineScope {
    val at = deadline()
    if (at > 0 && at <= clock()) {
        finish(at)
        return@coroutineScope
    }
    val session = launch { hunt() }
    while (session.isActive) {
        val target = deadline()
        val left = target - clock()
        if (target > 0 && left <= 0) {
            session.cancelAndJoin()
            finish(target)
            return@coroutineScope
        }
        withTimeoutOrNull(if (target > 0) minOf(500L, left) else 500L) { session.join() }
    }
}

/** 시도마다 3초 안에 버튼을 누르고 다음 시도 직전까지 새 화면을 확인한다. */
internal suspend fun returnForStop(
    clock: () -> Long,
    wait: suspend (Long) -> Unit,
    send: suspend (Int) -> Boolean,
    arrived: (Long) -> Boolean
): Boolean {
    var sent: Long? = null
    repeat(RETURN_TRIES) { i ->
        if (sent?.let(arrived) == true) return true
        val end = clock() + RETURN_INTERVAL
        try {
            if (withTimeoutOrNull(2000) { send(i + 1) } == true) sent = clock()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DLog.i("예약 종료 귀환 시도 실패: ${e.message}")
        }
        while (true) {
            if (sent?.let(arrived) == true) return true
            val left = end - clock()
            if (left <= 0) break
            wait(minOf(left, 150L))
        }
    }
    return false
}
