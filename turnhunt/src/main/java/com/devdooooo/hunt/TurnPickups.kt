package com.devdooooo.hunt

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 사냥 판단은 판독을 기다리지 않는다. 판이 끝나면 이미 읽던 결과만 기록에 반영한다. */
internal class TurnPickups(private val ctx: Context) {
    private var job: Job? = null
    private var next = 0L
    private var warned = false
    private var generation = Report.cleared
    private var total = Picked()
    @Volatile private var active = false
    @Volatile private var fresh = true

    fun begin() {
        active = true
        Cuts.need(Cuts.CHAT)
    }

    fun end() {
        active = false
        Cuts.done(Cuts.CHAT)
    }

    fun tick(scope: CoroutineScope, now: Long, field: Boolean, read: (Boolean) -> Pair<Picked, String?> = ::readChat) {
        if (!active) return
        if (!field) {
            fresh = true
            return
        }
        if (now < next || job?.isCompleted == false) return
        next = now + 400
        val epoch = Report.cleared
        val reset = fresh || generation != epoch
        if (generation != epoch) {
            generation = epoch
            total = Picked()
        }
        fresh = false
        job = scope.launch(Dispatchers.Default) {
            try {
                if (!active || fresh) return@launch
                val (got, strange) = read(reset)
                if (got.any) synchronized(HuntStats) {
                    if (epoch != Report.cleared) return@launch
                    HuntStats.addPicked(ctx, got)
                    total += got
                    DLog.i("  획득: 날빠 ${got.nalppa} 마물 ${got.mamul} · 이번 사냥 날빠 ${total.nalppa} 마물 ${total.mamul}")
                }
                if (strange != null && !warned) {
                    warned = true
                    DLog.i("  채팅: $strange 이름 줄에 '획득'이 없음 → 안 셈")
                }
            } catch (e: Exception) {
                fresh = true
                DLog.i("  획득 판독 실패: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun readChat(reset: Boolean): Pair<Picked, String?> {
        val reader = Vision.pickupReader(ctx) ?: run {
            fresh = true
            return Picked() to null
        }
        return synchronized(reader) {
            if (reset) reader.reset()
            reader.strange = null
            val got = Vision.chatNow(ctx)?.let { reader.feed(it) } ?: Picked()
            got to reader.strange
        }
    }

    suspend fun save(turn: Report.Turn) {
        val got = result()
        Report.add(ctx, turn.copy(nalppa = got.nalppa, mamul = got.mamul))
    }

    suspend fun result(): Picked {
        job?.join()
        return if (generation == Report.cleared) total else Picked()
    }
}