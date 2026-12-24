package com.devdooooo.hunt

import android.content.Context
import android.graphics.BitmapFactory
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.abs

/**
 * 이미지로 찾기 (OpenCV 템플릿 매칭, 흑백).
 * 화면을 가로 2340 기준으로 줄여서 비교 → 퍼플 화면 비율이 같으면 글자·버튼 크기가 템플릿과 같음.
 * 기본 템플릿은 실제 퍼플 녹화에서 잘라 assets/tpl 에 넣었고,
 * 위치 편집의 '이미지 등록'으로 내 화면에서 새로 잘라 저장하면 그걸 먼저 씀 (files/tpl).
 */
object Vision : VisionBase() {
    /** 버프창의 파란물약이 켜져 있는지 */
    fun bluePotion(ctx: Context): BluePotion.State =
        brightAt(ctx, BluePotion.X, BluePotion.Y, BluePotion.W, BluePotion.H)?.let { g -> BluePotion.of(ctx).let { b -> b.read(g).also { last["BLUE"] = b.last } } } ?: BluePotion.State.UNKNOWN

    /** 지금 열려 있는 퀵슬롯 탭 (1~3), 모르면 null */
    fun slotTab(ctx: Context): Int? = brightAt(ctx, BluePotion.TAB_X, BluePotion.TAB_Y, BluePotion.TAB_W, BluePotion.TAB_H)?.let { BluePotion.openTab(it) }


    init {
        SPECS.apply {
            put("TIME_OVER", Spec(intArrayOf(690, 870, 1600, 1078), 0.75))   // 채팅 '…던전 이용시간이 초과되었습니다' (12/21 화면에서 잘라냄)
            put("BIUS_NPC", Spec(intArrayOf(800, 150, 1500, 800), 0.75))           // 오렌 텔레포터 옆 잡화상 비우스
            put("BIUS_TITLE", Spec(intArrayOf(430, 0, 760, 120), 0.85))            // 대화창 제목 '비우스:'
        }
    }

    /**
     * 공간의 일그러짐 가운데 보라색 소용돌이 덩어리 찾기 (색: B-G ≥ 25, R-G ≥ 5, B ≥ 120).
     * 실측: 일그러짐 = 넓이 380~800 (2340 기준), 눈밭·나무는 거의 0. 위쪽 버프 아이콘 줄·화면 밖 여백은 제외.
     * score = 넓이(px)
     */
    /** 마지막 portalBlobs 때 인벤토리 창이 열려 있었으면 그 창 왼쪽 끝 (실제 화면 x), 아니면 null */
    @Volatile var invLeftX: Float? = null

    fun portalBlobs(ctx: Context): List<Hit> {
        if (!init(ctx)) return emptyList()
        val rgba = Mat(); val w: Int
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return emptyList()
            w = CaptureService.bmpW
            Utils.bitmapToMat(b, rgba)
        }
        val crop = Mat(rgba, Rect(0, 0, minOf(w, rgba.cols()), rgba.rows()))
        val lm = Layout.of(crop.cols(), crop.rows())
        val img = canon(crop, lm)
        rgba.release()
        // 인벤토리 창이 열려 있으면(오른쪽 위가 어두운 창) 그 안의 보라색 아이템을 일그러짐으로 잘못 봄 (12/21 녹화)
        //  → 그 영역(기준 x 1494~)은 빼고 찾음
        invLeftX = null
        if (img.cols() >= 1870 && img.rows() >= 620) {
            val gray = Mat(); Imgproc.cvtColor(Mat(img, Rect(1530, 60, 340, 560)), gray, Imgproc.COLOR_RGBA2GRAY)
            val dark = Mat(); Core.compare(gray, org.opencv.core.Scalar(60.0), dark, Core.CMP_LT)
            val frac = Core.countNonZero(dark).toDouble() / (dark.rows() * dark.cols())
            gray.release(); dark.release()
            if (frac >= 0.3) invLeftX = lm.x(1494f)
        }
        val ch = ArrayList<Mat>(); Core.split(img, ch); img.release()
        val r = Mat(); val g = Mat(); val bl = Mat()
        ch[0].convertTo(r, CvType.CV_16S); ch[1].convertTo(g, CvType.CV_16S); ch[2].convertTo(bl, CvType.CV_16S)
        val bg = Mat(); Core.subtract(bl, g, bg)
        val rg = Mat(); Core.subtract(r, g, rg)
        val m1 = Mat(); Core.compare(bg, org.opencv.core.Scalar(25.0), m1, Core.CMP_GE)
        val m2 = Mat(); Core.compare(rg, org.opencv.core.Scalar(5.0), m2, Core.CMP_GE)
        val m3 = Mat(); Core.compare(bl, org.opencv.core.Scalar(120.0), m3, Core.CMP_GE)
        val m = Mat(); Core.bitwise_and(m1, m2, m); Core.bitwise_and(m, m3, m)
        // 게임 화면만: 가로 440~1900, 세로 60~850 (위쪽 버프 줄·아래 UI 제외)
        val keep = Mat.zeros(m.size(), m.type())
        val gx0 = 470; val gx1 = minOf(if (invLeftX != null) 1494 else 1870, m.cols()); val gy0 = 60; val gy1 = minOf(850, m.rows())
        if (gx1 > gx0 && gy1 > gy0) Mat(keep, Rect(gx0, gy0, gx1 - gx0, gy1 - gy0)).setTo(org.opencv.core.Scalar(255.0))
        Core.bitwise_and(m, keep, m)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(15.0, 15.0))
        Imgproc.morphologyEx(m, m, Imgproc.MORPH_CLOSE, k)
        val lab = Mat(); val st = Mat(); val cen = Mat()
        val n = Imgproc.connectedComponentsWithStats(m, lab, st, cen)
        val out = ArrayList<Hit>()
        for (i in 1 until n) {
            val area = st.get(i, Imgproc.CC_STAT_AREA)[0]
            if (area < 250) continue
            val cx = cen.get(i, 0)[0]; val cy = cen.get(i, 1)[0]
            out += Hit(lm.x(cx.toFloat()), lm.y(cy.toFloat()), area * lm.s * lm.s)
        }
        listOf(r, g, bl, bg, rg, m1, m2, m3, m, keep, lab, st, cen).forEach { it.release() }
        ch.forEach { it.release() }
        return out.sortedByDescending { it.score }
    }

    // ---------- 무게 % 읽기 (왼쪽 아래 가방 칸의 회색 막대) ----------
    /** 가방(무게) 칸 막대가 왼쪽부터 얼마나 찼는지 % (글자 위 줄 y 965~967, 안쪽 x 498~563). 못 읽으면 null */
    fun readWeight(): Int? {
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val lm = Layout.of(CaptureService.bmpW, b.height)
            var filled = 0
            for (cx in 498..563) {
                var sum = 0; var n = 0
                for (cy in 965..967) {
                    val x = lm.x(cx.toFloat()).toInt(); val y = lm.y(cy.toFloat()).toInt()
                    if (x !in 0 until b.width || y !in 0 until b.height) return null
                    val c = b.getPixel(x, y)
                    sum += minOf((c shr 16) and 255, (c shr 8) and 255, c and 255); n++
                }
                if (sum / n >= 85) filled = cx - 497 else if (cx - 497 - filled > 3) break   // 왼쪽부터 이어진 밝은 칸까지
            }
            last["WEIGHT"] = "$filled/66"
            return (filled * 100 / 66).coerceIn(0, 100)
        }
    }

    /** 보이는 '선택받지 못한 자' 전부. Hit.left/top = 기준 좌표(2340×1080) 몸 가운데. 학습한 모델로 찾고, 못 쓰면 그림 비교 */
    fun findUndeads(ctx: Context): List<Hit> {
        val e = UndeadEye.look(ctx) ?: return undeadsByPicture(ctx)
        last["UNDEAD"] = "${e.size}개"
        return e.map { val cx = Layout.CGX + it.x; val (x, y) = toDev(cx, it.y); Hit(x, y, it.prob.toDouble(), cx, it.y) }
    }

    /**
     * (예전 방식, 모델을 못 쓸 때만) '선택받지 못한 자'(검은 날개 서큐버스형) 찾기 — 게임 화면을 절반 크기로 줄여 녹화에서 딴 6개 모습과 비교.
     * 눈밭 빈 곳 오탐을 막으려 점수와 무늬 진하기(표준편차)를 같이 봄 (낮: 0.62·25, 밤: 0.66·8). 찾으면 그 몸 가운데(실제 좌표)
     */
    private fun undeadsByPicture(ctx: Context): List<Hit> {
        if (!init(ctx)) return emptyList()
        val (f, m) = grab() ?: return emptyList()
        val g = Mat(f, Rect(450, 0, 1440, 850)); val half = Mat()
        Imgproc.resize(g, half, Size(720.0, 425.0), 0.0, 0.0, Imgproc.INTER_AREA); g.release()
        val out = ArrayList<Hit>()
        val res = Mat()
        // 모습 12개 (fb 2/5: 태블릿 녹화에서 6개 추가). 기준 0.66 — 눕거나 다른 몬스터는 0.64 이하였음
        for (i in 0 until 12) {
            val t = tpl(ctx, "UD_$i") ?: continue
            Imgproc.matchTemplate(half, t, res, Imgproc.TM_CCOEFF_NORMED)
            repeat(4) {
                val mm = Core.minMaxLoc(res)
                if (mm.maxVal < 0.66) return@repeat
                val lx = mm.maxLoc.x.toInt(); val ly = mm.maxLoc.y.toInt()
                val sub = Mat(half, Rect(lx, ly, t.cols(), t.rows()))
                val mean = org.opencv.core.MatOfDouble(); val sd = org.opencv.core.MatOfDouble()
                Core.meanStdDev(sub, mean, sd); val s = sd.toArray()[0]; sub.release()
                val cx = 450f + (lx + t.cols() / 2f) * 2f; val cy = (ly + t.rows() / 2f) * 2f
                val me = abs(cx - 1170f) < 50 && abs(cy - 390f) < 70   // 내 캐릭터 자리는 빼기
                if (s >= 8 && !me) {
                    if (out.none { abs(it.left - cx) < 70 && abs(it.top - cy) < 70 }) out += Hit(m.x(cx), m.y(cy), mm.maxVal, cx, cy)
                }
                // 이 자리 주변은 지우고 다음 후보
                Imgproc.rectangle(res, org.opencv.core.Point(lx - 30.0, ly - 30.0), org.opencv.core.Point(lx + 30.0, ly + 30.0), org.opencv.core.Scalar(-1.0), -1)
            }
        }
        res.release(); half.release()
        last["UNDEAD"] = "${out.size}개"
        return out
    }

    /** 게임 화면 축소본 (장면이 바뀌었는지 비교용) */
    fun thumb(): Mat? {
        val (f, _) = grab() ?: return null
        val g = Mat(f, Rect(450, 0, 1440, 850)); val t = Mat()
        Imgproc.resize(g, t, Size(72.0, 42.0), 0.0, 0.0, Imgproc.INTER_AREA)
        g.release()   // f는 캐시된 화면이라 놓지 않음
        return t
    }

    /** 게임 화면 가운데(가로 550~1790, 세로 60~640)에서 새까만 점의 비율 0~1. 화면이 없으면 null */
    fun blackRatio(): Double? {
        val (f, _) = grab() ?: return null
        val t = Mat(); Imgproc.resize(Mat(f, Rect(550, 60, 1240, 580)), t, Size(124.0, 58.0), 0.0, 0.0, Imgproc.INTER_NEAREST)
        val m = Mat(); Core.inRange(t, Scalar(0.0), Scalar(12.0), m)
        val r = Core.countNonZero(m) / (124.0 * 58.0)
        t.release(); m.release()
        return r
    }

    fun sceneDiff(a: Mat, b: Mat): Double {
        val d = Mat(); Core.absdiff(a, b, d); val m = Core.mean(d).`val`[0]; d.release(); return m
    }

    /**
     * 퍼플 버튼 위치 찾기. 비슷한 글자(F1·F11 등)가 같은 버튼을 가리키면 점수가 높은 쪽만 인정.
     */
    fun locateKeys(ctx: Context): Map<Key, Hit> {
        if (!init(ctx)) return emptyMap()
        val (f, m) = grab() ?: return emptyMap()
        // 퍼플 버튼 크기는 기기마다 달라서(태블릿은 작게 보임) 여러 배율로 맞춰 보고 가장 잘 맞는 배율을 씀
        fun at(t: Mat, sc: Double): Pair<Double, org.opencv.core.Point>? {
            val tt = if (sc == 1.0) t else Mat().also { Imgproc.resize(t, it, Size(), sc, sc, if (sc < 1) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR) }
            if (tt.cols() > f.cols() || tt.rows() > f.rows()) { if (tt !== t) tt.release(); return null }
            val res = Mat()
            Imgproc.matchTemplate(f, tt, res, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(res); res.release()
            val c = org.opencv.core.Point(mm.maxLoc.x + tt.cols() / 2.0, mm.maxLoc.y + tt.rows() / 2.0)
            if (tt !== t) tt.release()
            return mm.maxVal to c
        }
        val probe = listOf(Key.F1, Key.F5, Key.F9, Key.F11).mapNotNull { k -> k.tpl?.let { tpl(ctx, it) } }
        var bestSc = 1.0; var bestAvg = -1.0
        fun tryScale(sc: Double) {
            val avg = probe.mapNotNull { at(it, sc)?.first }.average()
            if (avg > bestAvg) { bestAvg = avg; bestSc = sc }
        }
        var sc = 0.3
        while (sc <= 1.4001) { tryScale(sc); sc += 0.1 }          // 거칠게 (태블릿 ≈0.45, 폰 ≈1.0)
        val c0 = bestSc
        for (d in doubleArrayOf(-0.05, 0.05)) tryScale(c0 + d)     // 가까이서 한 번 더
        last["KEYSCALE"] = "%.2f (%.2f)".format(bestSc, bestAvg)
        // 글자가 긴 버튼(Alt+G 등)은 퍼플이 글씨를 줄여 버튼에 맞추기도 해서, F키로 잡은 배율에서
        // 버튼마다 조금 작게·크게(-20%~+10%) 더 맞춰 보고 가장 잘 맞는 값을 씀
        val all = Key.BUTTONS.mapNotNull { k ->
            val t = tpl(ctx, k.tpl!!) ?: return@mapNotNull null
            var best: Pair<Double, org.opencv.core.Point>? = null
            for (r in doubleArrayOf(1.0, 0.95, 0.9, 0.85, 0.8, 1.05, 1.1)) {
                val hit = at(t, bestSc * r) ?: continue
                if (best == null || hit.first > best.first) best = hit
            }
            val (score, c) = best ?: return@mapNotNull null
            last[k.tpl] = "%.2f".format(score)
            Triple(k, score, Hit(m.x(c.x.toFloat()), m.y(c.y.toFloat()), score))
        }.sortedByDescending { it.second }
        val out = LinkedHashMap<Key, Hit>()
        val near = 30 * bestSc * m.s
        for ((k, s, h) in all) {
            if (s < k.minScore) continue
            if (out.values.none { abs(it.x - h.x) < near && abs(it.y - h.y) < near }) out[k] = h
        }
        return out
    }
}
