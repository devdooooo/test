package com.devdooooo.hunt

import android.content.Context
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import java.util.concurrent.Executors

/**
 * 방해 몬스터 알아보기 (두 앱 공통, Doo 12/24). 지금은 에틴만 씀.
 *  - 모델: assets/model/monster.onnx — 유튜브 녹화 6개로 학습, HP바는 지우고 생김새만.
 *    입력 = 기준 화면의 게임 부분(1440×848)을 절반으로, 출력 = [없음, 에틴, 구울, 다이어울프, 해골돌격병] 확률 지도
 *  - 구울·다이어울프·해골돌격병은 시험에서 잘 구분하지 못해 쓰지 않음
 * 판독은 따로 도는 스레드에서 하고 결과만 가져감 → 사냥 판독(HP 등)이 늦어지지 않음
 */
object MonsterEye {
    /** 한 번 본 결과. [at] = 화면을 가져온 시각(부르는 쪽 시계), [prob] = 에틴일 확률 */
    class Seen(val at: Long, val prob: Float, val tookMs: Long)

    private const val MODEL = "model/monster.onnx"
    private const val ETTIN = 1
    private const val GAP = 800L   // 보는 간격 (ms)
    private val pool = Executors.newSingleThreadExecutor { Thread(it, "monster-eye").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private var net: Net? = null
    @Volatile private var broken = false
    @Volatile private var busy = false
    @Volatile private var out: Seen? = null
    private var startedAt = 0L
    private var seq = -1L

    /** 새로 나온 결과(없으면 null). 쉬고 있고 새 화면이 있으면 다음 판독을 시작함 */
    fun poll(ctx: Context, t: Long): Seen? {
        val r = out; if (r != null) out = null
        if (!broken && !busy && (t - startedAt >= GAP || t < startedAt) && Cuts.frames != seq) {
            busy = true; startedAt = t; seq = Cuts.frames
            pool.execute {
                try { out = look(ctx, t) }
                catch (e: Throwable) { broken = true; DLog.i("  에틴 알아보기 실패 → 끔: $e") }
                finally { busy = false }
            }
        }
        return r
    }

    /** 사냥을 새로 시작할 때: 지난 결과를 버리고, 실패로 꺼졌던 것도 다시 해 봄 */
    fun reset() { out = null; broken = false; startedAt = 0L; seq = -1L }

    private fun look(ctx: Context, t: Long): Seen? {
        val rgb = Vision.colorAreas(ctx, Cuts.WORLD)?.first() ?: return null
        val t0 = android.os.SystemClock.uptimeMillis()
        val n: Net
        val blob: Mat
        try {
            n = net ?: MatOfByte(*ctx.assets.open(MODEL).use { it.readBytes() }).releasingTyped {
                Dnn.readNetFromONNX(it)
            }.also { net = it }
            // 학습은 BGR → swapRB, 값은 -1~1
            blob = Dnn.blobFromImage(rgb, 1 / 127.5, Size(720.0, 424.0), Scalar(127.5, 127.5, 127.5), true, false)
        } finally { rgb.release() }
        val p = blob.releasing {
            n.setInput(blob)
            n.forward().releasing { o ->
                o.reshape(1, o.size(1)).releasing { m ->
                    m.row(ETTIN).releasing { row -> Core.minMaxLoc(row).maxVal.toFloat() }
                }
            }
        }
        return Seen(t, p, android.os.SystemClock.uptimeMillis() - t0)
    }
}

/**
 * 에틴이 보이면 텔레포트할지 정함: [THR] 이상으로 연속 두 번 보여야 한 번.
 * 텔레포트하기 전에 본 것은 버림. 30초 안에 5번이면 잘못 알아보는 것으로 보고 1분 쉼 (주문서만 계속 쓰지 않게).
 */
class EttinWatch {
    private var hits = 0
    private var restUntil = 0L
    private val fired = ArrayDeque<Long>()
    /** 이번에 쉬기 시작했는지 (기록용) */
    var resting = false; private set

    /** [at] = 본 시각, [lastTele] = 마지막 텔레포트, [can] = 지금 눌러도 되는지 */
    fun feed(at: Long, prob: Float, lastTele: Long, can: Boolean): Boolean {
        resting = false
        if (at < lastTele + SETTLE) { hits = 0; return false }
        hits = if (prob >= THR) hits + 1 else 0
        if (hits < 2 || !can || at < restUntil) return false
        hits = 0
        fired.addLast(at)
        while (at - fired.first() > 30_000) fired.removeFirst()
        if (fired.size >= 5) { restUntil = at + 60_000; fired.clear(); resting = true }
        return true
    }

    companion object {
        /** 에틴 없는 녹화 1,000초를 1초마다 보았을 때 연속 두 번이 한 번도 없던 값 (0.9에서는 10번) */
        const val THR = 0.95f
        private const val SETTLE = 700L   // 텔레포트 뒤 화면이 바뀔 시간
    }
}

/** 사냥 한 번 동안의 에틴 회피. 관리자가 켰을 때만 동작 (실제 폰에서 확인하는 동안) */
class EttinTele(private val ctx: Context, p: Prefs) {
    private val on = p.ettinTele && p.admin
    private val w = EttinWatch()
    private var looks = 0
    init { if (on) { MonsterEye.reset(); DLog.i("  에틴 회피 켜짐") } }

    /** 텔레포트할 까닭, 없으면 null. [hunting] = ATS 사냥 중이라 볼 필요가 있는지, [can] = 지금 눌러도 되는지 */
    fun check(t: Long, lastTele: Long, hunting: Boolean, can: Boolean): String? {
        if (!on || !hunting) return null
        val s = MonsterEye.poll(ctx, t) ?: return null
        if (looks++ % 60 == 0 || s.prob >= 0.5f) DLog.i("  에틴 확인 %.2f · %dms".format(s.prob, s.tookMs))
        if (s.prob >= 0.5f) CaptureService.wantAt = android.os.SystemClock.uptimeMillis()   // 텔레포트할 때 남기는 그림이 옛 화면이 아니게
        if (!w.feed(s.at, s.prob, lastTele, can)) return null
        DLog.shot("ettin")
        if (w.resting) DLog.i("  에틴 회피: 30초에 5번 → 1분 쉼")
        return "에틴 발견"
    }
}
