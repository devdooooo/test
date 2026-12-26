package com.devdooooo.hunt

import android.content.Context
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import kotlin.math.abs
import kotlin.math.hypot

/**
 * '선택받지 못한 자' 알아보기 — 녹화로 학습한 모델 (턴 언데드 보조, Doo 12/24).
 *  - 모델: assets/model/undead.onnx. 입력 = 기준 화면의 게임 부분(1440×848)을 절반으로, 출력 = [아님, 맞음] 확률 지도
 *  - 배우지 않은 버땅 녹화 6개의 119마리 중 113마리를 찾음 (그림 비교는 같은 장면에서 26마리)
 *  - 모델을 못 읽거나 폰에서 너무 느리면 예전 그림 비교([Vision.undeadsByPicture])로 돌아감
 */
object UndeadEye {
    /** 게임 부분 안의 몸 가운데 (기준 좌표, 왼쪽 끝 = 0) */
    class Spot(val x: Float, val y: Float, val prob: Float)

    /** 내 캐릭터 가운데 (기준 좌표 2340×1080) */
    const val ME_X = 1170f
    const val ME_Y = 390f
    /** 내 캐릭터 한 칸 = 머리끝~발끝 키. 녹화에서 잰 값 106~113 */
    private const val UNIT = 108f
    /** 찾는 거리: 내 캐릭터 크기의 5배까지 (Doo 12/24, 전에는 520) */
    const val RANGE = UNIT * 5

    private const val MODEL = "model/undead.onnx"
    const val THR = 0.9f
    private const val SLOW = 700L   // 이보다 오래 걸리는 일이 이어지면 사냥 확인(HP 등)이 늦어짐
    private var net: Net? = null
    private var looks = 0
    private var slow = 0
    @Volatile private var broken = false

    /** 사냥을 새로 시작할 때: 꺼졌던 것도 다시 해 봄 */
    fun reset() { broken = false; looks = 0; slow = 0 }

    /** 보이는 것 전부, 모델을 쓸 수 없으면 null (→ 그림 비교) */
    @Synchronized fun look(ctx: Context): List<Spot>? {
        if (broken) return null
        return try { run(ctx) } catch (e: Throwable) {
            broken = true; DLog.i("  턴 언데드: 모델을 못 씀 → 그림 비교로 찾음: $e"); null
        }
    }

    private fun run(ctx: Context): List<Spot> {
        val rgb = Vision.colorAreas(ctx, Cuts.WORLD)?.first() ?: return emptyList()
        val t0 = android.os.SystemClock.uptimeMillis()
        val blob: Mat
        try {
            // 학습은 BGR → swapRB, 값은 -1~1
            blob = Dnn.blobFromImage(rgb, 1 / 127.5, Size(720.0, 424.0), Scalar(127.5, 127.5, 127.5), true, false)
        } finally { rgb.release() }
        val (p, cols) = blob.releasing {
            val n = net ?: MatOfByte(*ctx.assets.open(MODEL).use { it.readBytes() }).releasingTyped { bytes ->
                Dnn.readNetFromONNX(bytes)
            }.also { net = it }
            n.setInput(blob)
            n.forward().releasing { o ->
                val rows = o.size(2); val cols = o.size(3)
                o.reshape(1, 2).releasing { m ->
                    val p = FloatArray(rows * cols); m.get(1, 0, p)
                    p to cols
                }
            }
        }
        val took = android.os.SystemClock.uptimeMillis() - t0
        if (looks++ % 100 == 0) DLog.i("  턴 언데드 확인 ${took}ms")
        slow = if (took > SLOW && looks > 1) slow + 1 else 0   // 첫 번째는 모델을 읽느라 느림
        if (slow >= 3) { broken = true; DLog.i("  턴 언데드: 모델이 느림(${took}ms) → 그림 비교로 찾음") }
        return spots(p, cols)
    }

    /** 확률 지도 → 몸 자리들. 큰 것부터 고르고 가까운 칸은 하나로 봄. 내 캐릭터 자리는 뺌 */
    fun spots(p: FloatArray, cols: Int): List<Spot> {
        val out = ArrayList<Spot>()
        for (i in p.indices.filter { p[it] >= THR }.sortedByDescending { p[it] }) {
            val x = (i % cols) * 16f + 64f; val y = (i / cols) * 16f + 80f
            if (out.none { abs(it.x - x) < 70 && abs(it.y - y) < 90 }) out += Spot(x, y, p[i])
        }
        return out.filterNot { abs(it.x + Layout.CGX - ME_X) < 50 && abs(it.y - ME_Y) < 70 }
    }

    /** 다음에 걸 대상: [RANGE] 안에서 가장 가까운 것, 방금 건 자리([tried])는 뺌 */
    fun pick(all: List<Hit>, tried: List<Triple<Float, Float, Long>>): Hit? =
        all.filter { h -> tried.none { abs(it.first - h.left) < 80 && abs(it.second - h.top) < 80 } }
            .map { it to hypot(it.left - ME_X, it.top - ME_Y) }
            .filter { it.second <= RANGE }.minByOrNull { it.second }?.first
}
