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
    /** 반 크기로 훑을 때 이 이상이면 원래 크기로 확인 ([likely]) */
    private val HALF = doubleArrayOf(0.58, 0.80, 0.65)
    private var tpl: Array<Array<org.opencv.core.Mat>>? = null
    /** 먼저 훑어볼 반 크기 그림 */
    private var half: Array<Array<org.opencv.core.Mat>>? = null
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

    /** 직전에 본 버프 자리 (반 크기) · 마지막으로 훑은 시각 */
    private var before: List<org.opencv.core.Mat>? = null
    private var curseAt = 0L
    private var allAt = 0L

    /** 사냥을 새로 시작할 때 */
    @Synchronized fun reset() { before?.forEach { it.release() }; before = null; curseAt = 0L; allAt = 0L }

    /**
     * 보일 것 같은 디버프 번호들 — 반 크기로 봐서 [detect]보다 훨씬 가벼움. 있으면 반드시 [detect]로 다시 확인.
     * 판독마다(약 0.5초) 부르면: 평소 커스는 1초, 나머지는 2초에 한 번만 비교하고, 버프 자리에 뭔가 생겼으면([changed]) 커스를 바로 비교 (Doo 12/24).
     * 녹화 139장: 아이콘이 없는 화면은 사일런스 0.54·커스 0.82·디케이 0.68 이하, 아이콘을 붙여 [detect]가 찾은 409장은 모두 0.73·0.83·0.70 이상
     */
    @Synchronized fun likely(ctx: Context, t: Long): Set<Int> {
        if (!load(ctx)) return emptySet()
        val zero = org.opencv.core.Size(); val f = org.opencv.imgproc.Imgproc.INTER_AREA
        fun small(m: org.opencv.core.Mat) = org.opencv.core.Mat().also { org.opencv.imgproc.Imgproc.resize(m, it, zero, 0.5, 0.5, f) }
        val tp = half ?: tpl!!.map { k -> k.map { small(it) }.toTypedArray() }.toTypedArray().also { half = it }
        val strips = Vision.colorAreas(ctx, Cuts.BUFF_TOP, Cuts.BUFF_SIDE) ?: return emptySet()
        val now = strips.map { m -> small(m).also { m.release() } }
        val old = before; before = now
        val new = old == null || old.indices.any { changed(old[it], now[it]) }
        old?.forEach { it.release() }
        // 판독 간격(0.5초)이 조금 흔들려도 한 박자 늦지 않게 0.1초 당겨 봄
        val all = t - allAt >= 1900
        if (!all && !new && t - curseAt < 900) return emptySet()
        curseAt = t; if (all) allAt = t
        val out = HashSet<Int>()
        val res = org.opencv.core.Mat()
        for (s in now) for (i in if (all) TYPES.indices else CURSE..CURSE) {
            if (i !in out && tp[i].any { m ->
                    m.rows() <= s.rows() && m.cols() <= s.cols() && run {
                        org.opencv.imgproc.Imgproc.matchTemplate(s, m, res, org.opencv.imgproc.Imgproc.TM_CCOEFF_NORMED)
                        org.opencv.core.Core.minMaxLoc(res).maxVal >= HALF[i]
                    }
                }) out += i
        }
        res.release()
        return out
    }

    /**
     * 아이콘 크기만 한 곳이 크게 달라졌는지. 녹화에서 0.25초 사이 아이콘이 생기면 58 이상.
     * 놓쳐도 다음 정기 확인(커스 1초)에서 봄
     */
    private fun changed(a: org.opencv.core.Mat, b: org.opencv.core.Mat): Boolean {
        if (a.size() != b.size()) return true
        val d = org.opencv.core.Mat(); org.opencv.core.Core.absdiff(a, b, d)
        val ch = ArrayList<org.opencv.core.Mat>(); org.opencv.core.Core.split(d, ch)
        org.opencv.core.Core.max(ch[0], ch[1], d); org.opencv.core.Core.max(d, ch[2], d)
        org.opencv.imgproc.Imgproc.blur(d, d, org.opencv.core.Size(18.0, 18.0))
        val v = org.opencv.core.Core.minMaxLoc(d).maxVal
        d.release(); ch.forEach { it.release() }
        return v >= CHANGED
    }
    private const val CHANGED = 50.0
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

    /** 지금 화면에 디버프가 보이면 이름, 없으면 null. [only] = 볼 디버프 번호 (null = 전부) */
    @Synchronized fun detect(ctx: Context, only: Set<Int>? = null): String? {
        if (!load(ctx)) return null
        val t = tpl ?: return null
        val strips = Vision.colorAreas(ctx, Cuts.BUFF_TOP, Cuts.BUFF_SIDE) ?: return null
        val res = org.opencv.core.Mat()
        val best = DoubleArray(TYPES.size) { -1.0 }
        try {
            for (strip in strips) {
                for (i in TYPES.indices) {
                    if (only != null && i !in only) continue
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
        } finally { res.release(); strips.forEach { it.release() } }
        last = TYPES.indices.joinToString(" ") { "%s %.2f".format(TYPES[it].second, best[it]) }
        for (i in TYPES.indices) if (best[i] >= TYPES[i].third) return TYPES[i].second
        return null
    }
}
