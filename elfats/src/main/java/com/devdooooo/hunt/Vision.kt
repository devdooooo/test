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
    /** 지금 열린 퀵슬롯 탭과 F5~F12 에 든 것. 퀵슬롯이 안 보이거나 가려졌으면 null */
    fun board(ctx: Context): Board? {
        val tab = slotTab(ctx) ?: return null
        val px = colorAt(ctx, SlotEye.X, SlotEye.Y, SlotEye.W, SlotEye.H) ?: return null
        return Board(tab, SlotEye.of(ctx).read(SlotEye.Rgb(SlotEye.W, SlotEye.H, px), android.os.SystemClock.uptimeMillis()))
    }

    init {
        SPECS.apply {
            put("SHOP_NPC", Spec(intArrayOf(800, 150, 1500, 800), 0.75))           // 오렌 텔레포터 옆 잡화상
            put("SHOP_TITLE", Spec(intArrayOf(430, 0, 760, 120), 0.85))            // 대화창 제목 '비우스:'
            put("TALK_ARROW", Spec(DIALOG, 0.88))                                  // 말하는 두루마리 즐겨찾기 '[하이네] 무기 방어구 상인'
            put("ARROW_NPC", Spec(intArrayOf(700, 60, 1600, 700), 0.75, tx = 30, ty = 80))   // 이름표 '시반 [무기 방어구 상인]' + 몸 → 몸을 누름
            put("ARROW_TITLE", Spec(intArrayOf(430, 0, 760, 120), 0.85))           // 대화창 제목 '시반:'
            put("ARROW_BUY_BTN", Spec(DIALOG, 0.85))                               // 대화창 'Buy'
            put("ROW_ARROW", Spec(DIALOG, 0.90))                                   // 구매 목록 '+0 화살 [10]'
            put("ROW_SILVER", Spec(DIALOG, 0.90))                                  // 구매 목록 '+0 은 화살 [5]'
            put("TALK_KENT", Spec(DIALOG, 0.88))                                   // 말하는 두루마리 즐겨찾기 '[켄트] 잡화 상인'
            put("PARTY_ELF", Spec(intArrayOf(700, 60, 1700, 700), 0.75))           // 켄트의 어스 요정(몽환) 모습
            put("PARTY_JOIN", Spec(intArrayOf(560, 920, 1600, 1070), 0.85))        // '파티에 들어왔습니다'
            put("PARTY_EARTH", Spec(intArrayOf(560, 920, 1600, 1070), 0.85))       // '블레스 오브 어스:'
            put("PARTY_LEFT", Spec(intArrayOf(560, 920, 1600, 1070), 0.85))        // '파티를 떠났습니다.'
            put("PARTY_END", Spec(intArrayOf(560, 920, 1600, 1070), 0.88))         // '파티를 해산했습니다.'
            put("ROW_RED", Spec(DIALOG, 0.90))                                     // 구매 목록 '체력 회복제'(뚱빨) 줄: 빨간 물약 그림 + 이름
            put("ORA_SHADOW", Spec(DIALOG, 0.90))                 // '그림자 신전 [Lv40~59]'
            put("ORA_SHADOW_ABYSS", Spec(DIALOG, 0.90))           // '그림자 신전:심연'
            put("ORA_FLOOR_ASK", Spec(DIALOG, 0.80))              // 층 선택 창 '이동할 층을 선택해 주세요.' (목록 창에선 0.55 이하)
            put("ORA_FLOOR_ROW", Spec(DIALOG, 0.82))              // 층 줄의 '그림자 신전' (1층·2층 두 줄 다 맞음)
            put("ORA_FL1", Spec(DIALOG, 0.60))                    // 줄 끝 '1층' / '2층' — 서로 0.84 까지 맞으므로 같은 줄에서 둘을 비교만 함
            put("ORA_FL2", Spec(DIALOG, 0.60))
            put("SHADOW_HDR", Spec(DIALOG, 0.72))                 // 일그러짐 대화의 흰 제목 '그림자 신전' (오라클 글자에서 잘라냄)
            put("ROW_WHET", Spec(DIALOG, 0.88))                   // 비우스 구매 목록 '숫돌' 줄
            put("INV_CLOSE", Spec(intArrayOf(1430, 0, 1570, 60), 0.80))   // 인벤토리 창 왼쪽 위 'Close'
            put("INV_WHET", Spec(intArrayOf(1530, 30, 1900, 720), 0.80))  // 인벤토리 안 숫돌 그림
            put("DMG_LBL", Spec(intArrayOf(1530, 60, 1900, 720), 0.75))   // 무기 설명 '손상도:'
        }
    }

    /**
     * 공간의 일그러짐 가운데 보라색 소용돌이 덩어리 찾기 (색: B-G ≥ 25, R-G ≥ 5, B ≥ 120).
     * 실측: 일그러짐 = 넓이 380~800 (2340 기준), 눈밭·나무는 거의 0. 위쪽 버프 아이콘 줄·화면 밖 여백은 제외.
     * score = 넓이(px)
     */
    fun portalBlobs(ctx: Context, wide: Boolean = false): List<Hit> {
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
        val ch = ArrayList<Mat>(); Core.split(img, ch); img.release()
        val r = Mat(); val g = Mat(); val bl = Mat()
        ch[0].convertTo(r, CvType.CV_16S); ch[1].convertTo(g, CvType.CV_16S); ch[2].convertTo(bl, CvType.CV_16S)
        val bg = Mat(); Core.subtract(bl, g, bg)
        val rg = Mat(); Core.subtract(r, g, rg)
        // wide = 넓게 찾기: 밤·눈밭에서 연보라로 흐리게 보이는 일그러짐 타원도 잡게 기준을 낮춤
        val m1 = Mat(); Core.compare(bg, org.opencv.core.Scalar(if (wide) 14.0 else 25.0), m1, Core.CMP_GE)
        val m2 = Mat(); Core.compare(rg, org.opencv.core.Scalar(if (wide) 2.0 else 5.0), m2, Core.CMP_GE)
        val m3 = Mat(); Core.compare(bl, org.opencv.core.Scalar(if (wide) 95.0 else 120.0), m3, Core.CMP_GE)
        val m = Mat(); Core.bitwise_and(m1, m2, m); Core.bitwise_and(m, m3, m)
        // 게임 화면만: 가로 440~1900, 세로 60~850 (위쪽 버프 줄·아래 UI 제외)
        val keep = Mat.zeros(m.size(), m.type())
        val gx0 = 470; val gx1 = minOf(1870, m.cols()); val gy0 = 60; val gy1 = minOf(850, m.rows())
        if (gx1 > gx0 && gy1 > gy0) Mat(keep, Rect(gx0, gy0, gx1 - gx0, gy1 - gy0)).setTo(org.opencv.core.Scalar(255.0))
        Core.bitwise_and(m, keep, m)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(15.0, 15.0))
        Imgproc.morphologyEx(m, m, Imgproc.MORPH_CLOSE, k)
        val lab = Mat(); val st = Mat(); val cen = Mat()
        val n = Imgproc.connectedComponentsWithStats(m, lab, st, cen)
        val out = ArrayList<Hit>()
        for (i in 1 until n) {
            val area = st.get(i, Imgproc.CC_STAT_AREA)[0]
            if (area < (if (wide) 400 else 250)) continue
            // 넓게 찾을 땐 가로로 긴 타원 모양만 (눈·빛 번짐 제외): 가로 ≥ 세로
            if (wide && st.get(i, Imgproc.CC_STAT_WIDTH)[0] < st.get(i, Imgproc.CC_STAT_HEIGHT)[0] * 0.8) continue
            val cx = cen.get(i, 0)[0]; val cy = cen.get(i, 1)[0]
            out += Hit(lm.x(cx.toFloat()), lm.y(cy.toFloat()), area * lm.s * lm.s)
        }
        listOf(r, g, bl, bg, rg, m1, m2, m3, m, keep, lab, st, cen).forEach { it.release() }
        ch.forEach { it.release() }
        return out.sortedByDescending { it.score }
    }

    /**
     * 상점 구매 목록의 개수 칸 숫자 읽기 (흰 숫자, 템플릿 SQ_0..9 — 하이네 시반 목록 녹화에서 자름).
     * (devX, devY) = 개수 칸을 누른 자리(실제 화면 px). 그 둘레에서 숫자 덩어리를 찾아
     * 누른 자리에 가장 가까운 덩어리(가격·▼▲ 제외)를 읽음. 못 읽으면 null
     */
    /**
     * 인벤토리 무기 설명에서 '손상도: N' 읽기. '손상도:' 글자를 찾고 그 오른쪽 64px(기준 화면) 숫자를 상점 숫자 템플릿으로 읽음.
     * 글자가 안 보이면 null. 녹화 020707: 손상도 14 → 1·4 일치율 0.95 이상
     */
    fun readDamage(ctx: Context): Int? {
        val h = find(ctx, "DMG_LBL") ?: run { last["DMG"] = "글자 없음 ${last["DMG_LBL"]}"; return null }
        // 무기 설명 글씨는 상점 숫자와 모양이 조금 달라 '5'가 0.74로 나옴 (03:45 녹화) → 기준 0.6 (0~9 중 가장 닮은 것)
        val n = readShopQty(ctx, h.x + 64f * frameMap.s, h.y, 0.6)
        last["DMG"] = "${n ?: "?"} (${last["QTY"]})"
        return n
    }

    /** 퀵슬롯 개수 칸 (기준 2340×1080, 퀵슬롯 F1 탭일 때): F5 = 뚱빨, F7 = 화살 */
    val SLOT_F5 = intArrayOf(1614, 912, 1658, 940)
    val SLOT_F7 = intArrayOf(1741, 912, 1806, 940)

    private val arrTpl = LinkedHashMap<Char, Mat>()

    /**
     * 화살 개수 읽기: 화면의 (x, y) (실제 px, 위치 › 감지 › '화살 개수' 마커) 둘레 기준 160×34 칸에서 흰 숫자를 찾음.
     * 숫자 그림은 ARR_0..9 (화살 칸 숫자를 캡처해서 넣을 예정) → 없으면 경험치 숫자(EXP_0..9)로 시도.
     */
    fun readArrows(ctx: Context, x: Float, y: Float): Int? {
        if (!init(ctx)) return null
        val part: android.graphics.Bitmap
        val bw = 160; val bh = 34
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val lm = Layout.of(CaptureService.bmpW, b.height)
            val w = (bw * lm.s).toInt(); val h = (bh * lm.s).toInt()
            val x0 = (x - w / 2).toInt().coerceIn(0, (CaptureService.bmpW - w).coerceAtLeast(0))
            val y0 = (y - h / 2).toInt().coerceIn(0, (b.height - h).coerceAtLeast(0))
            if (w < 8 || h < 8 || x0 + w > b.width || y0 + h > b.height) return null
            part = android.graphics.Bitmap.createBitmap(b, x0, y0, w, h)
        }
        val rgba = Mat(); Utils.bitmapToMat(part, rgba); part.recycle()
        val small = Mat(); Imgproc.resize(rgba, small, Size(bw.toDouble(), bh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA); rgba.release()
        val ch = ArrayList<Mat>(); Core.split(small, ch); small.release()
        val mn = Mat(); Core.min(ch[0], ch[1], mn); Core.min(mn, ch[2], mn); ch.forEach { it.release() }
        val wf = Mat(); mn.convertTo(wf, CvType.CV_32F); mn.release()
        synchronized(arrTpl) {
            if (arrTpl.isEmpty()) for (c in "0123456789") {
                val m = tpl(ctx, "ARR_$c") ?: tpl(ctx, "EXP_$c") ?: continue
                val f = Mat(); m.convertTo(f, CvType.CV_32F); arrTpl[c] = f
            }
        }
        data class Cand(val sc: Float, val x: Int, val c: Char)
        val cands = ArrayList<Cand>()
        val res = Mat()
        for ((c, t) in arrTpl) {
            if (t.cols() > wf.cols() || t.rows() > wf.rows()) continue
            Imgproc.matchTemplate(wf, t, res, Imgproc.TM_CCOEFF_NORMED)
            val arr = FloatArray(res.rows() * res.cols()); res.get(0, 0, arr)
            for (i in arr.indices) if (arr[i] >= 0.65f) cands += Cand(arr[i], i % res.cols(), c)
        }
        res.release(); wf.release()
        val pick = ArrayList<Cand>()
        for (c in cands.sortedByDescending { it.sc }) if (pick.none { abs(it.x - c.x) < 7 }) pick += c
        val txt = pick.sortedBy { it.x }.joinToString("") { it.c.toString() }
        last["ARROW"] = txt
        return Regex("\\d{1,5}").find(txt)?.value?.toIntOrNull()
    }

    /**
     * 글자가 노란색인지 (선택할 수 있는 대화 선택지 = 노랑, 못 고르는 줄 = 흰색).
     * 밝은 글자 픽셀의 R-B 평균이 18 이상이면 노랑 (실측: 흰 글자 ≈0, 노란 글자 ≈38)
     */
    /**
     * 왼쪽 대화창 안 노란 글씨 줄들 (위→아래). 일그러짐 대화에서 고를 수 있는 사냥터 줄 = 노란 줄.
     * 색만 보니 글자 모양·화질과 상관없이 빠름.
     */
    fun yellowLines(): List<Hit> {
        val (ax, ay) = toDev(DIALOG[0].toFloat(), DIALOG[1].toFloat())
        val (bx, by) = toDev(DIALOG[2].toFloat(), DIALOG[3].toFloat())
        val px: IntArray; val x0: Int; val y0: Int; val w: Int; val h: Int
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return emptyList()
            x0 = ax.toInt().coerceIn(0, b.width - 1); y0 = ay.toInt().coerceIn(0, b.height - 1)
            w = (bx.toInt().coerceIn(0, b.width) - x0).coerceAtLeast(1); h = (by.toInt().coerceIn(0, b.height) - y0).coerceAtLeast(1)
            px = IntArray(w * h); b.getPixels(px, 0, w, x0, y0, w, h)
        }
        // 대화창 오른쪽 금색 스크롤바·테두리는 빼고 글자 부분만 (영역 왼쪽 72%)
        val xEnd = (w * 0.72f).toInt()
        // 글자(밝은 점) 줄을 먼저 찾고, 그 줄의 밝은 점 중 노란 점 비율로 노란 줄/흰 줄을 가림
        // (일그러짐 대화의 노란 글씨는 연한 노랑 ≈ RGB(190,190,155) — 예전 기준 R-B≥60은 너무 빡빡했음, v0.33.0 녹화)
        val bright = IntArray(h); val yel = IntArray(h); val lx = IntArray(h) { Int.MAX_VALUE }; val rx = IntArray(h) { -1 }
        for (y in 0 until h) {
            var x = 0
            while (x < xEnd) {
                val c = px[y * w + x]
                val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val bl = c and 0xff
                if (r >= 140 && g >= 130) {
                    bright[y]++
                    if (x < lx[y]) lx[y] = x; if (x > rx[y]) rx[y] = x
                    if ((r + g) / 2 - bl >= 30 && kotlin.math.abs(r - g) <= 45) yel[y]++
                }
                x += 2
            }
        }
        val out = ArrayList<Hit>()
        val sc = h / 720f   // 기준 화면 대비 배율
        var y = 0
        while (y < h) {
            if (bright[y] < 3) { y++; continue }
            var e = y; var gap = 0; var bt = 0; var yt = 0; var l = Int.MAX_VALUE; var rr = -1
            while (e < h && gap <= 2) { if (bright[e] >= 3) { gap = 0; bt += bright[e]; yt += yel[e]; l = minOf(l, lx[e]); rr = maxOf(rr, rx[e]) } else gap++; e++ }
            val top = y; val bot = e - gap
            val hh = bot - top
            if (hh >= 8 * sc && hh <= 34 * sc && rr - l >= 60 * sc && bt >= 20 && yt >= bt * 0.3f) {
                // 누를 곳: 글자 시작에서 조금 안쪽 (가운데를 누르면 글자 끝을 지나 빈 곳이 눌릴 수 있음)
                val tx = x0 + l + minOf((rr - l) * 0.3f, 50f * sc)
                out += Hit(tx, y0 + (top + bot) / 2f, yt.toDouble() / bt, (x0 + l).toFloat(), (y0 + top).toFloat(), (rr - l).toFloat(), hh.toFloat())
            }
            y = e
        }
        return out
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
        // 버튼이 작게 보이면 F키로 잡은 한 배율로는 아래쪽 키(F10~F12 등)가 덜 맞아 놓쳤음(Doo 12/23).
        // 턴사냥처럼 버튼마다 그 배율 둘레(-20%~+10%)를 더 맞춰 보고 가장 잘 맞는 값을 씀.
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
