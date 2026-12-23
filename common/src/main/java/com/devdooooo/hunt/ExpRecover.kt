package com.devdooooo.hunt

import android.content.Context

/**
 * 경험치 복구 표시 감지 (Doo 12/23) — 죽은 뒤 버프창에 뜨는 빨간 표시(assets/exp/exp_recover.png).
 * 디버프 감지와 같은 자리(위쪽 버프 줄·오른쪽 세로 줄)에서 컬러로 찾음. 버튼 크기를 몰라 60~110%로 비교, 찾은 크기는 기억.
 * 이 표시가 보이면 경험치 복구가 필요한 상태 → 마을에서 멈춤 (아덴 성당 복구는 나중 기능).
 * 실제 전체 화면 캡처로 기준값(THR)을 더 맞출 수 있음.
 */
object ExpRecover {
    private val SCALES = doubleArrayOf(0.6, 0.7, 0.8, 0.9, 1.0, 1.1)
    /** 찾을 영역 (기준 화면 2340×1080): 위쪽 버프 줄, 오른쪽 세로 줄 — 디버프 감지와 같은 자리 */
    private val AREAS = listOf(intArrayOf(538, 0, 2239, 108), intArrayOf(1918, 86, 2239, 896))
    // 잘못 멈추면 사냥을 아예 못 하므로 기준을 넉넉히 높게 둠(놓치면 그냥 계속 사냥 = 지금과 같음).
    // 실제 그 표시가 뜬 전체 화면 캡처를 받으면 더 정확히 맞출 수 있음.
    private const val THR = 0.78
    private var tpls: Array<org.opencv.core.Mat>? = null
    private var bestScale = -1
    @Volatile var last = ""

    @Synchronized private fun load(ctx: Context): Boolean {
        if (tpls != null) return true
        tpls = runCatching {
            val bmp = ctx.assets.open("exp/exp_recover.png").use { android.graphics.BitmapFactory.decodeStream(it) }
            val rgba = org.opencv.core.Mat(); org.opencv.android.Utils.bitmapToMat(bmp, rgba)
            val rgb = org.opencv.core.Mat(); org.opencv.imgproc.Imgproc.cvtColor(rgba, rgb, org.opencv.imgproc.Imgproc.COLOR_RGBA2RGB); rgba.release()
            Array(SCALES.size) { k ->
                val t = org.opencv.core.Mat()
                org.opencv.imgproc.Imgproc.resize(rgb, t, org.opencv.core.Size(rgb.cols() * SCALES[k], rgb.rows() * SCALES[k]), 0.0, 0.0, org.opencv.imgproc.Imgproc.INTER_AREA)
                // 가장자리 15% = 배경은 잘라냄 (디버프 감지와 같게)
                val m = (minOf(t.rows(), t.cols()) * 0.15).toInt()
                org.opencv.core.Mat(t, org.opencv.core.Rect(m, m, t.cols() - 2 * m, t.rows() - 2 * m)).clone().also { t.release() }
            }.also { rgb.release() }
        }.getOrNull()
        return tpls != null
    }

    /** 지금 화면 버프창에 경험치 복구 표시가 보이면 true */
    @Synchronized fun detect(ctx: Context): Boolean {
        if (!load(ctx)) return false
        val t = tpls ?: return false
        val img = Vision.colorCanon(ctx) ?: return false
        val res = org.opencv.core.Mat()
        var best = -1.0
        try {
            for (a in AREAS) {
                val x0 = a[0].coerceIn(0, img.cols() - 1); val y0 = a[1].coerceIn(0, img.rows() - 1)
                val x1 = a[2].coerceIn(x0 + 1, img.cols()); val y1 = a[3].coerceIn(y0 + 1, img.rows())
                val strip = org.opencv.core.Mat(img, org.opencv.core.Rect(x0, y0, x1 - x0, y1 - y0))
                fun at(k: Int): Double {
                    val m = t[k]
                    if (m.rows() > strip.rows() || m.cols() > strip.cols()) return -1.0
                    org.opencv.imgproc.Imgproc.matchTemplate(strip, m, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED)
                    return org.opencv.core.Core.minMaxLoc(res).maxVal
                }
                var v = if (bestScale >= 0) at(bestScale) else -1.0
                if (v < 0.8) for (k in SCALES.indices) { val x = at(k); if (x > v) { v = x; if (x >= 0.8) bestScale = k } }
                if (v > best) best = v
            }
        } finally { res.release(); img.release() }
        last = "%.2f".format(best)
        return best >= THR
    }
}
