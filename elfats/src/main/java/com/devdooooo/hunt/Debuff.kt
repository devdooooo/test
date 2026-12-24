package com.devdooooo.hunt

import android.content.Context

/**
 * 디버프 감지 — 두두 오토클릭커와 같은 아이콘(assets/debuff 폴더의 png)·기준값으로,
 * 화면 위쪽 버프 줄과 오른쪽 세로 줄에서 컬러 템플릿 매칭 (크기를 몰라서 60~110%로 비교, 찾은 크기는 기억).
 * 기준 일치율: 사일런스 0.70 · 커스 패럴라이즈 0.82 · 디케이 포션 0.70 (오토클릭커 실측값)
 */
object Debuff {
    private val TYPES = listOf(
        Triple("silence", "사일런스", 0.70),
        Triple("curse_paralyze", "커스 패럴라이즈", 0.82),
        Triple("decay_potion", "디케이 포션", 0.70)
    )
    private val SCALES = doubleArrayOf(0.6, 0.7, 0.8, 0.9, 1.0, 1.1)
    /** 찾을 영역 (기준 화면 2340×1080): 위쪽 버프 줄, 오른쪽 세로 줄 */
    private val AREAS = listOf(intArrayOf(538, 0, 2239, 108), intArrayOf(1918, 86, 2239, 896))
    private var tpl: Array<Array<org.opencv.core.Mat>>? = null
    /** 커스만 먼저 훑어볼 반 크기 그림 */
    private var half: Array<org.opencv.core.Mat>? = null
    private val bestScale = IntArray(TYPES.size) { -1 }
    @Volatile var last = ""

    @Synchronized private fun load(ctx: Context): Boolean {
        if (tpl != null) return true
        tpl = runCatching {
            Array(TYPES.size) { i ->
                val bmp = ctx.assets.open("debuff/${TYPES[i].first}.png").use { android.graphics.BitmapFactory.decodeStream(it) }
                val rgba = org.opencv.core.Mat(); org.opencv.android.Utils.bitmapToMat(bmp, rgba)
                val rgb = org.opencv.core.Mat(); org.opencv.imgproc.Imgproc.cvtColor(rgba, rgb, org.opencv.imgproc.Imgproc.COLOR_RGBA2RGB); rgba.release()
                Array(SCALES.size) { k ->
                    val t = org.opencv.core.Mat()
                    org.opencv.imgproc.Imgproc.resize(rgb, t, org.opencv.core.Size(rgb.cols() * SCALES[k], rgb.rows() * SCALES[k]), 0.0, 0.0, org.opencv.imgproc.Imgproc.INTER_AREA)
                    // 가장자리 15% = 배경은 잘라냄
                    val m = (minOf(t.rows(), t.cols()) * 0.15).toInt()
                    org.opencv.core.Mat(t, org.opencv.core.Rect(m, m, t.cols() - 2 * m, t.rows() - 2 * m)).clone().also { t.release() }
                }.also { rgb.release() }
            }
        }.getOrNull()
        return tpl != null
    }

    /**
     * 커스가 보일 것 같으면 true — 반 크기로 커스만 봐서 [detect]보다 훨씬 가벼움. true면 반드시 [detect]로 다시 확인.
     * 녹화 84장: 커스가 없는 화면 0.83 이하(대부분 0.80 아래), 커스를 붙인 화면 0.90 이상
     */
    @Synchronized fun curseLikely(ctx: Context): Boolean {
        if (!load(ctx)) return false
        val small = org.opencv.core.Size(); val f = org.opencv.imgproc.Imgproc.INTER_AREA
        val t = half ?: tpl!![CURSE].map { m -> org.opencv.core.Mat().also { org.opencv.imgproc.Imgproc.resize(m, it, small, 0.5, 0.5, f) } }.toTypedArray().also { half = it }
        val img = Vision.colorCanon(ctx) ?: return false
        val s = org.opencv.core.Mat(); val res = org.opencv.core.Mat()
        try {
            for (a in AREAS) {
                val x0 = a[0].coerceIn(0, img.cols() - 1); val y0 = a[1].coerceIn(0, img.rows() - 1)
                val x1 = a[2].coerceIn(x0 + 1, img.cols()); val y1 = a[3].coerceIn(y0 + 1, img.rows())
                org.opencv.imgproc.Imgproc.resize(org.opencv.core.Mat(img, org.opencv.core.Rect(x0, y0, x1 - x0, y1 - y0)), s, small, 0.5, 0.5, f)
                for (m in t) {
                    if (m.rows() > s.rows() || m.cols() > s.cols()) continue
                    org.opencv.imgproc.Imgproc.matchTemplate(s, m, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED)
                    if (org.opencv.core.Core.minMaxLoc(res).maxVal >= 0.80) return true
                }
            }
        } finally { s.release(); res.release(); img.release() }
        return false
    }
    private const val CURSE = 1

    /**
     * 리무브: 누르고 확인하기를 최대 3번. 풀렸으면 null, 아니면 아직 걸린 이름.
     * 텔레포트 직후 잠깐 어두운 화면을 '풀림'으로 보지 않게, 두 번 이어서 안 보여야 풀린 것.
     */
    suspend fun remove(press: suspend () -> Unit, seen: suspend () -> String?): String? {
        var d: String? = null
        repeat(3) { press(); d = seen() ?: seen() ?: return null }
        return d
    }

    /** 지금 화면에 디버프가 보이면 이름, 없으면 null */
    @Synchronized fun detect(ctx: Context): String? {
        if (!load(ctx)) return null
        val t = tpl ?: return null
        val img = Vision.colorCanon(ctx) ?: return null
        val res = org.opencv.core.Mat()
        val best = DoubleArray(TYPES.size) { -1.0 }
        try {
            for (a in AREAS) {
                val x0 = a[0].coerceIn(0, img.cols() - 1); val y0 = a[1].coerceIn(0, img.rows() - 1)
                val x1 = a[2].coerceIn(x0 + 1, img.cols()); val y1 = a[3].coerceIn(y0 + 1, img.rows())
                val strip = org.opencv.core.Mat(img, org.opencv.core.Rect(x0, y0, x1 - x0, y1 - y0))
                for (i in TYPES.indices) {
                    fun at(k: Int): Double {
                        val m = t[i][k]
                        if (m.rows() > strip.rows() || m.cols() > strip.cols()) return -1.0
                        org.opencv.imgproc.Imgproc.matchTemplate(strip, m, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED)
                        return org.opencv.core.Core.minMaxLoc(res).maxVal
                    }
                    val known = bestScale[i]
                    var v = if (known >= 0) at(known) else -1.0
                    if (v < 0.8) for (k in SCALES.indices) { val x = at(k); if (x > v) { v = x; if (x >= 0.8) bestScale[i] = k } }
                    if (v > best[i]) best[i] = v
                }
            }
        } finally { res.release(); img.release() }
        last = TYPES.indices.joinToString(" ") { "%s %.2f".format(TYPES[it].second, best[it]) }
        for (i in TYPES.indices) if (best[i] >= TYPES[i].third) return TYPES[i].second
        return null
    }
}
