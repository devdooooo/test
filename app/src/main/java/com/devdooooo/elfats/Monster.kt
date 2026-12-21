package com.devdooooo.elfats

import android.content.Context

/**
 * 적 몬스터 감지 (구울·에틴·다이어울프·해골 돌격병) — 이미지 학습 방식.
 * 지금은 자리만: [학습]으로 모은 사진으로 모델(assets/model/monster.tflite)을 만들어 넣으면 동작.
 * 모델이 없으면 detect() 는 늘 null → 회피 기능은 꺼진 것과 같음 (맞으면 텔레포트는 따로 동작).
 */
object MonsterEye {
    private const val MODEL = "model/monster.tflite"
    @Volatile private var checked: Boolean? = null

    fun ready(ctx: Context): Boolean = checked ?: runCatching {
        ctx.assets.open(MODEL).close(); true
    }.getOrDefault(false).also { checked = it }

    fun statusText(ctx: Context): String =
        if (ready(ctx)) "✓ 몬스터 학습 모델 있음" else "학습 모델 아직 없음 — [학습]으로 사진을 모아 보내 주세요 (그 전엔 맞으면 텔레포트만 동작)"

    /** 지금 화면에 적 몬스터가 보이면 이름, 없으면 null */
    fun detect(ctx: Context): String? {
        if (!ready(ctx)) return null
        // TODO: 학습 모델 들어오면 여기서 화면을 잘라 판별 (구울·에틴·다이어울프·해골 돌격병, 공격·이동·정지 모두)
        return null
    }
}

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
