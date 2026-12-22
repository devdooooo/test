package com.devdooooo.turnhunt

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
object Vision {
    const val BASE_W = 2340

    /** 템플릿별 설정: 찾을 영역(2340 기준), 기준 일치율, 누를 곳(템플릿 안 좌표, null = 가운데), 맨 위 것 고르기 */
    private class Spec(val roi: IntArray?, val thr: Double, val tx: Int? = null, val ty: Int? = null, val topmost: Boolean = false)

    private val DIALOG = intArrayOf(430, 0, 1030, 720)     // 왼쪽 대화창·목록
    private val GAME = intArrayOf(440, 0, 1900, 850)       // 게임 화면
    private val SPECS = HashMap<String, Spec>().apply {
        put("BOOKMARK", Spec(DIALOG, 0.85))
        put("OPT_LAND", Spec(DIALOG, 0.85, topmost = true))   // 같은 줄이 2개 → 위의 것
        put("OPT_ABYSS", Spec(DIALOG, 0.92))                  // '버림받은 자들의 땅:심연' (땅 줄과 0.85 안팎으로 구분)
        put("OPT_STEP", Spec(DIALOG, 0.85))
        put("TALK_INN", Spec(DIALOG, 0.85, tx = 27, ty = 66)) // [말하는 섬] 묶음 → 그 아래 '여관'
        put("RENT", Spec(DIALOG, 0.85))
        put("ENTER_ROOM", Spec(DIALOG, 0.85))
        put("ALREADY", Spec(DIALOG, 0.85))
        // 축순 구매 (트리아 중앙 시장 상점 검색 → 개인 상점)
        put("TALK_TRIA", Spec(DIALOG, 0.88))                                   // 두루마리 목록 '[트리아] 중앙 시장'
        put("SHOP_SEARCH", Spec(DIALOG, 0.85))                                 // '사고 싶은 아이템을 입력하세요.'
        put("SUG_SCROLL", Spec(intArrayOf(430, 92, 800, 200), 0.88))           // 검색어 아래 목록의 '순간이동 주문서'
        put("FILT_BLESS", Spec(DIALOG, 0.88, tx = 97, ty = 16))                 // '축복전체 ▾' → 글자가 아니라 ▾ 화살표를 눌러야 펼쳐짐
        put("FILT_OPT", Spec(intArrayOf(430, 140, 800, 260), 0.90))            // 펼친 목록의 '축복'
        put("RES_ROW", Spec(intArrayOf(430, 130, 800, 660), 0.93, topmost = true))   // 검색 결과 첫 줄(축순 그림 + 이름, 가장 싼 것)
        put("YES_NO", Spec(intArrayOf(1100, 940, 1700, 1075), 0.88, tx = 36, ty = 12))  // 아래 채팅줄 'Yes/ No' → Yes
        put("SHOP_ROW", Spec(DIALOG, 0.93, tx = 67, ty = 28, topmost = true))  // 상점 창의 축순 줄: 그림 + '순간이동 주문서' (뒤 [수량] 숫자는 빼고)
        put("BUY_BTN", Spec(intArrayOf(430, 560, 1000, 700), 0.88, tx = 38, ty = 15)) // 'Buy'
        put("SCROLL_ICON", Spec(DIALOG, 0.90))
        // 장비 세트 아이콘 (오른쪽 아래 단축 칸) — 1 = 지능, 2 = 엠틱. 두 개 점수를 비교해서 높은 쪽
        put("EQUIP1", Spec(intArrayOf(1450, 820, 1900, 1080), 0.82))
        put("EQUIP2", Spec(intArrayOf(1450, 820, 1900, 1080), 0.82))                                // 축순 그림만 (한 번 더 확인)
        put("BUY_OK", Spec(intArrayOf(450, 900, 1700, 1080), 0.88))            // '개인 상점: 구매에 성공하였습니다.'
        put("QTY_OK", Spec(DIALOG, 0.80, tx = 30, ty = 16))  // 열쇠 개수 창 아래 OK·CANCEL 줄 → OK
        put("RENTED", Spec(DIALOG, 0.85))                     // '대여 기간은 4시간이며' (대여 완료)
        put("PORTAL", Spec(GAME, 0.72))
        put("PORTAL2", Spec(GAME, 0.72))
        put("TIME_OVER", Spec(intArrayOf(690, 870, 1600, 1078), 0.75))   // 채팅 '…던전 이용시간이 초과되었습니다' (12/21 화면에서 잘라냄)
        put("PORTAL_TITLE", Spec(DIALOG, 0.85))               // 대화창 제목 '공간의 일그러짐' (열렸는지 확인)
        put("INNKEEPER", Spec(GAME, 0.78))
        // 날빠 판매 (요정사냥과 같은 방식): 말하는 두루마리 '[오렌] 텔레포터' → 잡화상 비우스 → Sell
        put("TALK_TOWN", Spec(DIALOG, 0.88))                                   // 두루마리 즐겨찾기 '[오렌] 텔레포터'
        put("BIUS_NPC", Spec(intArrayOf(800, 150, 1500, 800), 0.75))           // 오렌 텔레포터 옆 잡화상 비우스
        put("BIUS_BUY", Spec(DIALOG, 0.85))                                    // 비우스 대화창 'Buy' (요정사냥과 같은 그림)
        put("ROW_TP", Spec(DIALOG, 0.90))                                      // 구매 목록 '순간이동 주문서' 줄
        put("ROW_CRET", Spec(DIALOG, 0.92))                                    // 구매 목록 '혈맹 귀환 주문서' 줄
        put("ROW_RET", Spec(DIALOG, 0.95))                                     // 구매 목록 '귀환 주문서' 줄 (혈맹 귀환과 구분)
        put("ARROW_BUY_OK", Spec(intArrayOf(700, 560, 1030, 700), 0.80))       // 구매 목록 아래 'Buy'
        put("BIUS_TITLE", Spec(intArrayOf(430, 0, 760, 120), 0.85))            // 대화창 제목 '비우스:'
        put("SELL_BTN", Spec(DIALOG, 0.85))                                    // 대화창 'Sell'
        put("SELL_ROW", Spec(DIALOG, 0.88))                                    // 판매 목록 '날이 빠진 무기' 줄
        put("SELL_ROW2", Spec(DIALOG, 0.88))                                   // 판매 목록 '마물의 기운' 줄
        put("SELL_OK", Spec(intArrayOf(700, 560, 1030, 700), 0.80))            // 판매 목록 아래 'Sell'
        // PC방 던전 안내인 '오라클' (말하는 섬 여관 앞)
        put("ORA_NPC", Spec(GAME, 0.85, tx = 103, ty = 62))   // 이름표 '[PC방 던전 안내인]' → 그 아래 캐릭터를 누름
        put("ORA_TITLE", Spec(DIALOG, 0.88))                  // 대화창 제목 '오라클:'
        put("ORA_LAND", Spec(DIALOG, 0.88))                   // '버림받은 자들의 땅 [Lv30~49]'
        put("ORA_ABYSS", Spec(DIALOG, 0.90))                  // '버림받은 자들의 땅:심연' (땅 줄과 0.80 정도라 구분됨)
        Key.BUTTONS.forEach { put(it.tpl!!, Spec(null, 0.90)) }
    }

    /** 마지막 찾기 결과 (디버그 기록용): 이름 → "최고 일치율 @ 위치" */
    val last = java.util.concurrent.ConcurrentHashMap<String, String>()

    data class Hit(val x: Float, val y: Float, val score: Double,
                   val left: Float = x, val top: Float = y, val w: Float = 0f, val h: Float = 0f)

    @Volatile private var ready = false
    private val tpls = HashMap<String, Mat>()

    @Synchronized fun init(ctx: Context): Boolean {
        if (ready) return true
        if (!OpenCVLoader.initLocal()) return false
        ready = true
        return true
    }

    private fun userFile(ctx: Context, name: String) = File(File(ctx.filesDir, "tpl").apply { mkdirs() }, "$name.png")
    fun hasUser(ctx: Context, name: String) = userFile(ctx, name).exists()
    @Synchronized fun clearUser(ctx: Context, name: String) { userFile(ctx, name).delete(); tpls.remove(name)?.release() }

    @Synchronized private fun tpl(ctx: Context, name: String): Mat? {
        tpls[name]?.let { return it }
        val uf = userFile(ctx, name)
        val m: Mat? = if (uf.exists()) Imgcodecs.imread(uf.absolutePath, Imgcodecs.IMREAD_GRAYSCALE).takeIf { !it.empty() }
        else runCatching {
            val bmp = ctx.assets.open("tpl/$name.png").use { BitmapFactory.decodeStream(it) }
            val rgba = Mat(); Utils.bitmapToMat(bmp, rgba)
            val g = Mat(); Imgproc.cvtColor(rgba, g, Imgproc.COLOR_RGBA2GRAY); rgba.release(); g
        }.getOrNull()
        if (m != null) tpls[name] = m
        return m
    }

    /** 기본 템플릿 크기 (이미지 등록 때 같은 크기로 자름) */
    fun tplSize(ctx: Context, name: String?): Pair<Int, Int> {
        if (name == null) return 120 to 34
        return runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open("tpl/$name.png").use { BitmapFactory.decodeStream(it, null, o) }
            o.outWidth to o.outHeight
        }.getOrDefault(120 to 34)
    }

    // ---------- 화면 프레임 (기준 좌표 흑백) ----------
    private var frameSeq = -1L
    private var frame: Mat? = null
    private var frameMap = Layout.M(Layout.CGX.toFloat(), 0f, 1f)

    /** 실제 화면 Mat → 기준 좌표(게임 x 450~1890, 높이 1080) Mat. 게임 밖(퍼플 버튼 등)도 같은 배율로 옆에 둠 */
    fun canon(src: Mat, m: Layout.M): Mat {
        val sw = Math.round(src.cols() / m.s).coerceAtLeast(1); val sh = Math.round(src.rows() / m.s).coerceAtLeast(1)
        val sc: Mat
        if (sw == src.cols() && sh == src.rows()) sc = src
        else { sc = Mat(); Imgproc.resize(src, sc, Size(sw.toDouble(), sh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA) }
        val ox = Math.round(Layout.CGX - m.gx / m.s); val oy = Math.round(-m.gy / m.s)
        val W = maxOf(Layout.CW, ox + sw); val H = maxOf(Layout.CH, oy + sh)
        val out = Mat.zeros(H, W, src.type())
        val sx0 = maxOf(0, -ox); val sy0 = maxOf(0, -oy)
        val dx0 = maxOf(0, ox); val dy0 = maxOf(0, oy)
        val cw = minOf(sw - sx0, W - dx0); val ch = minOf(sh - sy0, H - dy0)
        if (cw > 0 && ch > 0) Mat(sc, Rect(sx0, sy0, cw, ch)).copyTo(Mat(out, Rect(dx0, dy0, cw, ch)))
        if (sc !== src) sc.release()
        return out
    }

    /** 최근 화면을 기준 좌표 컬러(RGB)로 (디버프 아이콘처럼 색이 중요한 것). 다 쓰면 release */
    fun colorCanon(ctx: Context): Mat? {
        if (!init(ctx)) return null
        val rgba = Mat(); val w: Int
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            w = CaptureService.bmpW
            Utils.bitmapToMat(b, rgba)
        }
        val crop = Mat(rgba, Rect(0, 0, minOf(w, rgba.cols()), rgba.rows()))
        val img = canon(crop, Layout.of(crop.cols(), crop.rows()))
        rgba.release()
        val rgb = Mat(); Imgproc.cvtColor(img, rgb, Imgproc.COLOR_RGBA2RGB); img.release()
        return rgb
    }

    /** 기준 좌표 → 실제 화면 좌표 (끌기 등) */
    fun toDev(cx: Float, cy: Float): Pair<Float, Float> = frameMap.let { it.x(cx) to it.y(cy) }

    /** 최근 화면을 기준 좌표 흑백으로 + 기준→실제 변환 */
    @Synchronized private fun grab(): Pair<Mat, Layout.M>? {
        val rgba: Mat
        val w: Int
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val cur = frame
            if (CaptureService.seq == frameSeq && cur != null) return cur to frameMap
            frameSeq = CaptureService.seq
            w = CaptureService.bmpW
            rgba = Mat()
            Utils.bitmapToMat(b, rgba)
        }
        val crop = Mat(rgba, Rect(0, 0, minOf(w, rgba.cols()), rgba.rows()))
        val g = Mat(); Imgproc.cvtColor(crop, g, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        val m = Layout.of(g.cols(), g.rows())
        val out = canon(g, m)
        g.release()
        frame?.release()
        frame = out; frameMap = m
        return out to m
    }

    /**
     * 장비 세트 아이콘 읽기 — 1 = 지능, 2 = 엠틱. null = 못 읽음.
     * 아이콘 전체(장비 글자·화살표)는 1·2가 거의 같아서 점수 차이가 안 남(실측 0.82 vs 0.80)
     * → 아이콘 자리를 먼저 찾고, 그 안에서 가운데 숫자 부분만 따로 비교 (실측 0.90 vs 0.68).
     */
    @Synchronized fun readEquip(ctx: Context): Triple<Int?, Double, Double>? {
        if (!init(ctx)) return null
        val t1 = tpl(ctx, "EQUIP1") ?: return null
        val t2 = tpl(ctx, "EQUIP2") ?: return null
        val (f, _) = grab() ?: return null
        val r = SPECS["EQUIP1"]?.roi ?: intArrayOf(1450, 820, 1900, 1080)
        val x0 = r[0].coerceIn(0, f.cols() - 1); val y0 = r[1].coerceIn(0, f.rows() - 1)
        val roi = Rect(x0, y0, (r[2] - x0).coerceAtMost(f.cols() - x0), (r[3] - y0).coerceAtMost(f.rows() - y0))
        if (t1.cols() > roi.width || t1.rows() > roi.height || t2.cols() > roi.width || t2.rows() > roi.height) return null
        val area = Mat(f, roi)
        fun best(t: Mat, img: Mat): Core.MinMaxLocResult {
            val res = Mat(); Imgproc.matchTemplate(img, t, res, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(res); res.release(); return mm
        }
        val m1 = best(t1, area); val m2 = best(t2, area)
        val icon = if (m1.maxVal >= m2.maxVal) m1 else m2
        val tw = maxOf(t1.cols(), t2.cols()); val th = maxOf(t1.rows(), t2.rows())
        last["EQUIP"] = "아이콘 %.2f".format(icon.maxVal)
        if (icon.maxVal < 0.65) return Triple(null, 0.0, 0.0)
        // 찾은 아이콘 자리 (여유 4px)
        val ix = (icon.maxLoc.x.toInt() - 4).coerceAtLeast(0); val iy = (icon.maxLoc.y.toInt() - 4).coerceAtLeast(0)
        val box = Mat(area, Rect(ix, iy, minOf(tw + 8, area.cols() - ix), minOf(th + 8, area.rows() - iy)))
        fun digit(t: Mat) = Mat(t, Rect(t.cols() * 14 / 64, t.rows() * 24 / 64, t.cols() * 36 / 64, t.rows() * 36 / 64))
        val d1 = digit(t1); val d2 = digit(t2)
        val a = if (d1.cols() <= box.cols() && d1.rows() <= box.rows()) best(d1, box).maxVal else 0.0
        val b = if (d2.cols() <= box.cols() && d2.rows() <= box.rows()) best(d2, box).maxVal else 0.0
        last["EQUIP"] = "아이콘 %.2f · 숫자1 %.2f 숫자2 %.2f".format(icon.maxVal, a, b)
        val res = when {
            maxOf(a, b) < 0.70 -> null
            a - b >= 0.10 -> 1
            b - a >= 0.10 -> 2
            else -> null
        }
        return Triple(res, a, b)
    }

    /** 이름의 이미지를 최근 화면에서 찾음 (기준 일치율 이상일 때만). 좌표는 실제 화면 px */
    fun find(ctx: Context, name: String): Hit? {
        if (!init(ctx)) return null
        val spec = SPECS[name] ?: Spec(null, 0.85)
        val t = tpl(ctx, name) ?: return null
        val (f, m) = grab() ?: return null
        val roi = spec.roi?.let { r ->
            val x0 = r[0].coerceIn(0, f.cols() - 1); val y0 = r[1].coerceIn(0, f.rows() - 1)
            Rect(x0, y0, (r[2] - x0).coerceAtMost(f.cols() - x0), (r[3] - y0).coerceAtMost(f.rows() - y0))
        } ?: Rect(0, 0, f.cols(), f.rows())
        if (t.cols() > roi.width || t.rows() > roi.height) return null
        val area = Mat(f, roi)
        val res = Mat()
        Imgproc.matchTemplate(area, t, res, Imgproc.TM_CCOEFF_NORMED)
        val mm = Core.minMaxLoc(res)
        var best = mm.maxVal
        var lx = mm.maxLoc.x; var ly = mm.maxLoc.y
        if (best >= spec.thr && spec.topmost) {
            val bin = Mat(); Imgproc.threshold(res, bin, spec.thr, 255.0, Imgproc.THRESH_BINARY)
            val b8 = Mat(); bin.convertTo(b8, CvType.CV_8U)
            val pts = MatOfPoint(); Core.findNonZero(b8, pts)
            pts.toArray().minByOrNull { it.y }?.let { top ->
                // 맨 위 줄 근처에서 가장 높은 점
                val near = pts.toArray().filter { abs(it.y - top.y) <= 6 }
                val pick = near.maxByOrNull { res.get(it.y.toInt(), it.x.toInt())[0] } ?: top
                lx = pick.x; ly = pick.y; best = res.get(pick.y.toInt(), pick.x.toInt())[0]
            }
            bin.release(); b8.release(); pts.release()
        }
        res.release()
        last[name] = "%.2f@(%d,%d)/기준%.2f".format(best, (roi.x + lx).toInt(), (roi.y + ly).toInt(), spec.thr)
        if (best < spec.thr) return null
        val tx = spec.tx?.takeIf { !hasUser(ctx, name) } ?: (t.cols() / 2)
        val ty = spec.ty?.takeIf { !hasUser(ctx, name) } ?: (t.rows() / 2)
        val bx = roi.x + lx + tx; val by = roi.y + ly + ty
        return Hit(m.x(bx.toFloat()), m.y(by.toFloat()), best)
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

    /**
     * 일그러짐 이름표 '공간의 일그러짐' 글자로 찾기 (밤에도 보임).
     * '공간' 조각과 '그러짐' 조각이 정해진 간격(오른쪽 96)으로 같이 있어야 인정 (캐릭터가 '의 일' 부분을 가려도 됨).
     * 낮/밤 두 벌 템플릿. 대화창 제목(왼쪽 위)은 제외.
     * 돌려주는 좌표 = 이름표 아래 일그러짐 몸통 (이름표 왼쪽위 + (86, 163), 2340 기준) — 실측 낮·밤 모두 타원 안
     */
    fun portalLabels(ctx: Context, wide: Boolean = false): List<Hit> {
        if (!init(ctx)) return emptyList()
        val (f, m) = grab() ?: return emptyList()
        val out = ArrayList<Hit>()
        for ((an, bn) in listOf("LBL_A" to "LBL_B", "LBL_A2" to "LBL_B2")) {
            val ta = tpl(ctx, an) ?: continue
            val tb = tpl(ctx, bn) ?: continue
            val gx0 = 440; val gx1 = minOf(1900, f.cols()); val gy1 = minOf(860, f.rows())
            val area0 = Mat(f, Rect(gx0, 0, gx1 - gx0, gy1))
            // 화질이 나쁘면(퍼플 화면 압축·흐림) 글자 모양이 뭉개짐 → 화면과 템플릿을 같이 살짝 흐리게 해서 비교
            val area = if (wide) Mat().also { Imgproc.GaussianBlur(area0, it, Size(5.0, 5.0), 0.0) } else area0
            val taB = if (wide) Mat().also { Imgproc.GaussianBlur(ta, it, Size(5.0, 5.0), 0.0) } else ta
            val ra = Mat()
            Imgproc.matchTemplate(area, taB, ra, Imgproc.TM_CCOEFF_NORMED)
            repeat(if (wide) 10 else 6) {
                val mm = Core.minMaxLoc(ra)
                if (mm.maxVal < (if (wide) 0.42 else 0.5)) return@repeat
                val ax = gx0 + mm.maxLoc.x.toInt(); val ay = mm.maxLoc.y.toInt()
                // 지운 뒤 다음
                val x0 = (mm.maxLoc.x.toInt() - 20).coerceAtLeast(0); val y0 = (ay - 10).coerceAtLeast(0)
                Mat(ra, Rect(x0, y0, minOf(40, ra.cols() - x0), minOf(20, ra.rows() - y0))).setTo(org.opencv.core.Scalar(-1.0))
                if (ay < 80 && ax < 1030) return@repeat          // 대화창 제목
                val bx = ax + 96 - 12; val by = ay - 8
                if (bx < 0 || by < 0 || bx + tb.cols() + 24 > f.cols() || by + tb.rows() + 16 > f.rows()) return@repeat
                val rb = Mat()
                val bArea = Mat(f, Rect(bx, by, tb.cols() + 24, tb.rows() + 16))
                if (wide) {
                    val b2 = Mat(); Imgproc.GaussianBlur(bArea, b2, Size(5.0, 5.0), 0.0)
                    val t2 = Mat(); Imgproc.GaussianBlur(tb, t2, Size(5.0, 5.0), 0.0)
                    Imgproc.matchTemplate(b2, t2, rb, Imgproc.TM_CCOEFF_NORMED); b2.release(); t2.release()
                } else Imgproc.matchTemplate(bArea, tb, rb, Imgproc.TM_CCOEFF_NORMED)
                val sb = Core.minMaxLoc(rb).maxVal; rb.release()
                val sc = (mm.maxVal + sb) / 2
                if (sc >= (if (wide) 0.5 else 0.6)) out += Hit(m.x(ax + 86f), m.y(ay + 163f), sc, m.x(ax.toFloat()), m.y(ay.toFloat()), 170 * m.s, 26 * m.s)
            }
            ra.release()
            if (wide) { area.release(); taB.release() }
        }
        last["LABEL"] = out.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }.ifEmpty { "없음" }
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

    /**
     * '선택받지 못한 자'(검은 날개 서큐버스형) 찾기 — 게임 화면을 절반 크기로 줄여 녹화에서 딴 6개 모습과 비교.
     * 눈밭 빈 곳 오탐을 막으려 점수와 무늬 진하기(표준편차)를 같이 봄 (낮: 0.62·25, 밤: 0.66·8). 찾으면 그 몸 가운데(실제 좌표)
     */
    fun findUndead(ctx: Context): Hit? = findUndeads(ctx).maxByOrNull { it.score }

    /** 보이는 '선택받지 못한 자' 전부. Hit.left/top = 기준 좌표(2340×1080) 몸 가운데 */
    fun findUndeads(ctx: Context): List<Hit> {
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

    // ---------- 일그러짐 누를 자리 고르기 (몬스터·캐릭터에 가린 곳 빼고) ----------
    /** 누를 자리 (실제 화면 좌표). free = 가장자리·가림에서 떨어진 거리(기준 px), vis = 타원 중 보이는 비율 */
    data class PortalPick(val x: Float, val y: Float, val free: Float, val vis: Float, val cx: Float, val cy: Float)

    /** 실제 화면 좌표 → 기준 좌표 */
    fun toCanon(dx: Float, dy: Float): Pair<Float, Float> = frameMap.let { it.cx(dx) to it.cy(dy) }

    // 기준값 (2340 기준, 녹화 실측 낮·밤 같음 — 요정사냥 d176b43과 같은 값)
    const val PT_OFF_X = 75f        // 이름표 왼쪽 위 → 타원 가운데
    const val PT_OFF_Y = 185f
    const val PT_RX = 68.0          // 타원 반지름 (실측 80×105 의 85%, 가장자리 빼고)
    const val PT_RY = 89.0
    const val PT_DARK = 45          // 타원 안 밝기 중간값보다 이만큼 어두우면 가림
    const val PT_SAT = 90           // 채도(HSV S)가 이보다 크면 가림 (보라 소용돌이는 제외)
    const val PT_MOVE = 35          // 두 화면 밝기 차이가 이보다 크면 움직이는 것 (몬스터·캐릭터)
    const val PT_GROW = 25.0        // 가린 곳을 이만큼(지름) 넓혀서 뺌
    const val PT_MIN_FREE = 14f     // 누를 자리가 가림·가장자리에서 이만큼도 안 떨어지면 '다 가려짐'

    /**
     * 이름표 기준 일그러짐 타원 안에서 가려지지 않은 가장 안쪽 자리.
     * a, b = 0.15초 이상 간격의 컬러(RGB) 기준 화면 (colorCanon), la, lb = 각 화면의 이름표 왼쪽 위(기준 좌표).
     * 가림 = (밤낮 상관없이) 타원 밝기 중간값보다 많이 어두움 | 채도 높음 (보라색은 제외) | 두 화면 사이 움직임.
     * 남은 곳에서 거리 변환이 가장 큰 점 = 몬스터·가장자리에서 가장 먼 점.
     */
    fun portalPick(a: Mat, la: Pair<Float, Float>, b: Mat, lb: Pair<Float, Float>): PortalPick? {
        val pad = 22
        val hw = (PT_RX / 0.85).toInt() + pad / 2; val hh = (PT_RY / 0.85).toInt() + pad / 2
        fun rect(img: Mat, l: Pair<Float, Float>): Rect? {
            val cx = Math.round(l.first + PT_OFF_X); val cy = Math.round(l.second + PT_OFF_Y)
            val x0 = cx - hw; val y0 = cy - hh
            if (x0 < 0 || y0 < 0 || x0 + 2 * hw > img.cols() || y0 + 2 * hh > img.rows()) return null
            return Rect(x0, y0, 2 * hw, 2 * hh)
        }
        val rb = rect(b, lb) ?: return null
        val ra = rect(a, la)
        val w = rb.width; val h = rb.height; val n = w * h
        val cb = Mat(); Mat(b, rb).copyTo(cb)
        val gb = Mat(); Imgproc.cvtColor(cb, gb, Imgproc.COLOR_RGB2GRAY)
        val hsv = Mat(); Imgproc.cvtColor(cb, hsv, Imgproc.COLOR_RGB2HSV)
        val pix = ByteArray(n * 3); cb.get(0, 0, pix)
        val gB = ByteArray(n); gb.get(0, 0, gB)
        val hs = ByteArray(n * 3); hsv.get(0, 0, hs)
        val gA = if (ra != null) { val ca = Mat(); Mat(a, ra).copyTo(ca); val g = Mat(); Imgproc.cvtColor(ca, g, Imgproc.COLOR_RGB2GRAY)
            ByteArray(n).also { g.get(0, 0, it); ca.release(); g.release() } } else null
        listOf(cb, gb, hsv).forEach { it.release() }
        val ell = Mat.zeros(h, w, CvType.CV_8U)
        Imgproc.ellipse(ell, org.opencv.core.Point(w / 2.0, h / 2.0), Size(PT_RX, PT_RY), 0.0, 0.0, 360.0, org.opencv.core.Scalar(255.0), -1)
        val eB = ByteArray(n); ell.get(0, 0, eB)
        // 타원 안 밝기 중간값 (밤이면 낮아짐)
        val hist = IntArray(256); var cnt = 0
        for (i in 0 until n) if (eB[i].toInt() != 0) { hist[gB[i].toInt() and 255]++; cnt++ }
        if (cnt == 0) { ell.release(); return null }
        var med = 0; var acc = 0
        while (med < 255 && acc + hist[med] < cnt / 2) { acc += hist[med]; med++ }
        val occ = ByteArray(n)
        for (i in 0 until n) {
            val g = gB[i].toInt() and 255
            val mov = gA != null && abs((gA[i].toInt() and 255) - g) > PT_MOVE
            val r = pix[i * 3].toInt() and 255; val gg = pix[i * 3 + 1].toInt() and 255; val bl = pix[i * 3 + 2].toInt() and 255
            val purple = bl - gg >= 12 && r - gg >= 3
            val bad = (g < med - PT_DARK || (hs[i * 3 + 1].toInt() and 255) > PT_SAT) && !purple
            if (mov || bad) occ[i] = 255.toByte()
        }
        val om = Mat(h, w, CvType.CV_8U); om.put(0, 0, occ)
        Imgproc.morphologyEx(om, om, Imgproc.MORPH_OPEN, Mat.ones(3, 3, CvType.CV_8U))
        Imgproc.dilate(om, om, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(PT_GROW, PT_GROW)))
        val free = Mat(); Core.bitwise_not(om, om); Core.bitwise_and(ell, om, free)
        val vis = Core.countNonZero(free).toFloat() / cnt
        val d = Mat(); Imgproc.distanceTransform(free, d, Imgproc.DIST_L2, 5)
        val mm = Core.minMaxLoc(d)
        listOf(ell, om, free, d).forEach { it.release() }
        val px = rb.x + mm.maxLoc.x.toFloat(); val py = rb.y + mm.maxLoc.y.toFloat()
        last["PICK"] = "(%.0f,%.0f) 여유 %.0f 보임 %.0f%% 밝기 %d%s".format(px, py, mm.maxVal, vis * 100, med, if (gA == null) " 움직임X" else "")
        return PortalPick(frameMap.x(px), frameMap.y(py), mm.maxVal.toFloat(), vis, px, py)
    }

    // ---------- 퀵슬롯 개수 · 상점 개수 칸 읽기 (요정사냥에서 가져옴) ----------
    private val qsTpl = LinkedHashMap<Char, Mat>()
    private val sqTpl = LinkedHashMap<Char, Mat>()

    fun readShopQty(ctx: Context, devX: Float, devY: Float, thr: Double = 0.75): Int? {
        if (!init(ctx)) return null
        val W = 120; val H = 30
        val part: android.graphics.Bitmap
        val cx: Int; val cy: Int
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val lm = Layout.of(CaptureService.bmpW, b.height)
            cx = Math.round(lm.cx(devX)); cy = Math.round(lm.cy(devY))
            val x = lm.x((cx - W / 2).toFloat()).toInt(); val y = lm.y((cy - H / 2).toFloat()).toInt()
            val w = (W * lm.s).toInt(); val h = (H * lm.s).toInt()
            if (x < 0 || y < 0 || w < 8 || h < 8 || x + w > CaptureService.bmpW.coerceAtMost(b.width) || y + h > b.height) return null
            part = android.graphics.Bitmap.createBitmap(b, x, y, w, h)
        }
        val rgba = Mat(); Utils.bitmapToMat(part, rgba); part.recycle()
        val small = Mat(); Imgproc.resize(rgba, small, Size(W.toDouble(), H.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA); rgba.release()
        val ch = ArrayList<Mat>(); Core.split(small, ch); small.release()
        val mn = Mat(); Core.min(ch[0], ch[1], mn); Core.min(mn, ch[2], mn); ch.forEach { it.release() }
        val px = ByteArray(W * H); mn.get(0, 0, px)
        // 입력 커서 '|' 열 지우기: 숫자(높이 16)보다 세로로 길게(19 이상) 밝은 열은 커서.
        // 커서가 숫자에 붙으면("16|") 덩어리 높이가 18을 넘어서 그 숫자가 통째로 빠지던 문제 (v0.30.5 녹화)
        for (cx0 in 0 until W) {
            // 끊김 없이 이어진 밝은 길이 (커서는 한 줄로 이어짐, 숫자 위아래 다른 글자는 끊겨 있음)
            var run = 0; var best = 0
            for (yy in 0 until H) { if ((px[yy * W + cx0].toInt() and 0xff) > 140) { run++; if (run > best) best = run } else run = 0 }
            if (best >= 19) for (yy in 0 until H) px[yy * W + cx0] = 0
        }
        mn.put(0, 0, px)
        fun v(x: Int, y: Int) = px[y * W + x].toInt() and 0xff
        // 세로로 밝은 점이 있는 열 → 덩어리(글자). 높이 9 이상만 숫자 (▼▲ 는 4~5)
        data class Seg(val x0: Int, val x1: Int, val y0: Int, val y1: Int)
        val segs = ArrayList<Seg>()
        var x = 0
        while (x < W) {
            if ((0 until H).any { v(x, it) > 140 }) {
                var e = x; while (e < W && (0 until H).any { v(e, it) > 140 }) e++
                val ys = (0 until H).filter { yy -> (x until e).any { v(it, yy) > 140 } }
                segs += Seg(x, e, ys.first(), ys.last())
                x = e
            } else x++
        }
        // 높이 9~18 · 너비 4 이상 = 숫자 (▼▲ 는 높이 4~5, 입력 커서 | 는 너비 1~2·높이 20 넘음)
        val tall = segs.filter { val h = it.y1 - it.y0 + 1; h in 9..18 && it.x1 - it.x0 >= 4 }
        // 붙어 있는(간격 5 이하) 숫자끼리 묶고, 누른 자리(가운데)에 가장 가까운 묶음
        val groups = ArrayList<MutableList<Seg>>()
        for (sg in tall) { val g = groups.lastOrNull(); if (g != null && sg.x0 - g.last().x1 <= 5) g += sg else groups += mutableListOf(sg) }
        val mid = W / 2
        val grp = groups.minByOrNull { g -> val a = g.first().x0; val b = g.last().x1; if (mid in a..b) 0 else minOf(kotlin.math.abs(mid - a), kotlin.math.abs(mid - b)) }
        if (grp == null) { mn.release(); last["QTY"] = "숫자 없음"; return null }
        synchronized(sqTpl) {
            if (sqTpl.isEmpty()) for (c in "0123456789") {
                val m = tpl(ctx, "SQ_$c") ?: continue
                val f = Mat(); m.convertTo(f, CvType.CV_32F); sqTpl[c] = f
            }
        }
        val wf = Mat(); mn.convertTo(wf, CvType.CV_32F); mn.release()
        val res = Mat()
        val sb = StringBuilder(); var worst = 1.0
        for (sg in grp) {
            val rx = (sg.x0 - 3).coerceAtLeast(0); val ry = (sg.y0 - 3).coerceAtLeast(0)
            val rw = (sg.x1 + 3).coerceAtMost(W) - rx; val rh = (sg.y1 + 4).coerceAtMost(H) - ry
            val area = Mat(wf, Rect(rx, ry, rw, rh))
            var bc = '?'; var bs = -1.0
            for ((c, t) in sqTpl) {
                if (t.cols() > area.cols() || t.rows() > area.rows()) continue
                Imgproc.matchTemplate(area, t, res, Imgproc.TM_CCOEFF_NORMED)
                val m = Core.minMaxLoc(res).maxVal
                if (m > bs) { bs = m; bc = c }
            }
            if (bs < worst) worst = bs
            sb.append(if (bs >= thr) bc else '?')
        }
        res.release(); wf.release()
        val txt = sb.toString()
        last["QTY"] = "%s (최저 %.2f)".format(txt, worst)
        return txt.takeIf { '?' !in it && it.length in 1..4 }?.toIntOrNull()
    }

    /** 퀵슬롯 F5..F12 칸의 개수 숫자 자리 (위 줄 F5~F8, 아래 줄 F9~F12) */
    fun slotBox(k: Int): IntArray {
        val i = (k - 5).coerceIn(0, 7); val col = i % 4; val row = i / 4
        val x0 = 1589 + 76 * col; val y0 = 912 + 74 * row
        return intArrayOf(x0, y0, x0 + 65, y0 + 28)
    }

    /**
     * 퀵슬롯 아이콘 오른쪽 아래 개수 숫자 읽기 (흰 숫자, 템플릿 QS_0..9 — 실제 녹화에서 자름).
     * box = 기준 좌표 [x0, y0, x1, y1]. 못 읽으면 null
     */
    fun readSlotCount(ctx: Context, box: IntArray): Int? {
        if (!init(ctx)) return null
        val part: android.graphics.Bitmap
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val lm = Layout.of(CaptureService.bmpW, b.height)
            val x = lm.x(box[0].toFloat()).toInt(); val y = lm.y(box[1].toFloat()).toInt()
            val w = (bw * lm.s).toInt(); val h = (bh * lm.s).toInt()
            if (x < 0 || y < 0 || w < 8 || h < 8 || x + w > CaptureService.bmpW.coerceAtMost(b.width) || y + h > b.height) return null
            part = android.graphics.Bitmap.createBitmap(b, x, y, w, h)
        }
        val rgba = Mat(); Utils.bitmapToMat(part, rgba); part.recycle()
        val small = Mat(); Imgproc.resize(rgba, small, Size(bw.toDouble(), bh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA); rgba.release()
        val ch = ArrayList<Mat>(); Core.split(small, ch); small.release()
        val mn = Mat(); Core.min(ch[0], ch[1], mn); Core.min(mn, ch[2], mn); ch.forEach { it.release() }
        val wf = Mat(); mn.convertTo(wf, CvType.CV_32F); mn.release()
        synchronized(qsTpl) {
            if (qsTpl.isEmpty()) for (c in "0123456789") {
                val m = tpl(ctx, "QS_$c") ?: continue
                val f = Mat(); m.convertTo(f, CvType.CV_32F); qsTpl[c] = f
            }
        }
        data class Cand(val sc: Float, val x: Int, val c: Char)
        val cands = ArrayList<Cand>()
        val res = Mat()
        for ((c, t) in qsTpl) {
            if (t.cols() > wf.cols() || t.rows() > wf.rows()) continue
            Imgproc.matchTemplate(wf, t, res, Imgproc.TM_CCOEFF_NORMED)
            val arr = FloatArray(res.rows() * res.cols()); res.get(0, 0, arr)
            for (i in arr.indices) if (arr[i] >= 0.82f) cands += Cand(arr[i], i % res.cols(), c)
        }
        res.release(); wf.release()
        val pick = ArrayList<Cand>()
        for (c in cands.sortedByDescending { it.sc }) if (pick.none { abs(it.x - c.x) < 6 }) pick += c
        val txt = pick.sortedBy { it.x }.joinToString("") { it.c.toString() }
        last["SLOT"] = txt
        return txt.takeIf { it.isNotEmpty() && it.length <= 6 }?.toIntOrNull()
    }

    // ---------- 경험치 % 읽기 (LEV 칸 오른쪽 '73.5405%') ----------
    private val expTpl = HashMap<Char, Mat>()

    /**
     * 화면 왼쪽 아래 경험치 % 숫자 읽기. 퍼플 녹화로 만든 숫자 템플릿(0~9, .)을 흰색 정도(min(R,G,B)) 이미지에서 찾아
     * x 순서로 이어 붙인 뒤 '숫자.숫자4개' 를 찾음. 못 읽으면 null
     */
    /**
     * 화면 왼쪽 아래 'LEV:56  45.2323%' 읽기 → 레벨 + 경험치 %.
     * 레벨을 못 읽으면 level = null (경험치 %만으로 계산)
     */
    fun readExp(ctx: Context): Report.Exp? {
        if (!init(ctx)) return null
        val txt = readDigits(ctx, 560, 145) ?: return null
        val m = Regex("(\\d{1,3})\\.(\\d{4})").find(txt)
        last["EXP"] = txt
        val pct = m?.value?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 } ?: return null
        // 레벨 숫자: 'LEV:' 바로 뒤 (기준 x 480~540)
        val lvTxt = readDigits(ctx, 480, 60)
        val lv = lvTxt?.let { Regex("\\d{1,3}").find(it.replace(".", ""))?.value?.toIntOrNull() }?.takeIf { it in 1..120 }
        last["LEV"] = lvTxt ?: "?"
        return Report.Exp(lv, pct)
    }

    /** 기준 좌표 (cx, 868) 부터 가로 cw, 세로 28 칸에서 숫자·점 글자 읽기 (왼쪽 → 오른쪽) */
    private fun readDigits(ctx: Context, cx: Int, cw: Int): String? {
        val part: android.graphics.Bitmap
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val lm = Layout.of(CaptureService.bmpW, b.height)
            val x = lm.x(cx.toFloat()).toInt(); val y = lm.y(868f).toInt()
            val w = (cw * lm.s).toInt(); val h = (28 * lm.s).toInt()
            if (x < 0 || x + w > b.width || y + h > b.height) return null
            part = android.graphics.Bitmap.createBitmap(b, x, y, w, h)
        }
        val rgba = Mat(); Utils.bitmapToMat(part, rgba); part.recycle()
        val small = Mat(); Imgproc.resize(rgba, small, Size(cw.toDouble(), 28.0), 0.0, 0.0, Imgproc.INTER_AREA); rgba.release()
        val ch = ArrayList<Mat>(); Core.split(small, ch); small.release()
        val mn = Mat(); Core.min(ch[0], ch[1], mn); Core.min(mn, ch[2], mn); ch.forEach { it.release() }
        val wf = Mat(); mn.convertTo(wf, CvType.CV_32F); mn.release()
        synchronized(expTpl) {
            if (expTpl.isEmpty()) for (c in "0123456789.") {
                val m = tpl(ctx, "EXP_" + if (c == '.') "DOT" else c.toString()) ?: continue
                val f = Mat(); m.convertTo(f, CvType.CV_32F); expTpl[c] = f
            }
        }
        data class Cand(val sc: Float, val x: Int, val c: Char)
        val cands = ArrayList<Cand>()
        val res = Mat()
        for ((c, t) in expTpl) {
            if (t.cols() > wf.cols() || t.rows() > wf.rows()) continue
            Imgproc.matchTemplate(wf, t, res, Imgproc.TM_CCOEFF_NORMED)
            val arr = FloatArray(res.rows() * res.cols()); res.get(0, 0, arr)
            for (i in arr.indices) if (arr[i] >= 0.6f) cands += Cand(arr[i], i % res.cols(), c)
        }
        res.release(); wf.release()
        val pick = ArrayList<Cand>()
        for (c in cands.sortedByDescending { it.sc }) if (pick.none { abs(it.x - c.x) < 7 }) pick += c
        return pick.sortedBy { it.x }.joinToString("") { it.c.toString() }
    }

    /** 기준 이상으로 맞는 곳을 모두 (위에서 아래 순서). 같은 줄이 여러 개인 대화 선택지용 */
    fun findAll(ctx: Context, name: String, thr: Double? = null): List<Hit> {
        if (!init(ctx)) return emptyList()
        val spec = SPECS[name] ?: Spec(null, 0.85)
        val th = thr ?: spec.thr
        val t = tpl(ctx, name) ?: return emptyList()
        val (f, m) = grab() ?: return emptyList()
        val roi = spec.roi?.let { r ->
            val x0 = r[0].coerceIn(0, f.cols() - 1); val y0 = r[1].coerceIn(0, f.rows() - 1)
            Rect(x0, y0, (r[2] - x0).coerceAtMost(f.cols() - x0), (r[3] - y0).coerceAtMost(f.rows() - y0))
        } ?: Rect(0, 0, f.cols(), f.rows())
        if (t.cols() > roi.width || t.rows() > roi.height) return emptyList()
        val res = Mat()
        Imgproc.matchTemplate(Mat(f, roi), t, res, Imgproc.TM_CCOEFF_NORMED)
        val out = ArrayList<Hit>()
        repeat(8) {
            val mm = Core.minMaxLoc(res)
            if (mm.maxVal < th) return@repeat
            val lx = mm.maxLoc.x.toInt(); val ly = mm.maxLoc.y.toInt()
            val bx = roi.x + lx; val by = roi.y + ly
            out += Hit(m.x(bx + t.cols() / 2f), m.y(by + t.rows() / 2f), mm.maxVal,
                m.x(bx.toFloat()), m.y(by.toFloat()), t.cols() * m.s, t.rows() * m.s)
            // 찾은 자리 주변은 지우고 다음 것
            val x0 = (lx - t.cols() / 2).coerceAtLeast(0); val y0 = (ly - t.rows() / 2).coerceAtLeast(0)
            val x1 = (lx + t.cols() / 2).coerceAtMost(res.cols() - 1); val y1 = (ly + t.rows() / 2).coerceAtMost(res.rows() - 1)
            Mat(res, Rect(x0, y0, x1 - x0 + 1, y1 - y0 + 1)).setTo(org.opencv.core.Scalar(-1.0))
        }
        res.release()
        last[name] = if (out.isEmpty()) "없음(기준%.2f)".format(th) else out.sortedBy { it.y }.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }
        return out.sortedBy { it.y }
    }

    /**
     * 글자가 노란색인지 (선택할 수 있는 대화 선택지 = 노랑, 못 고르는 줄 = 흰색).
     * 밝은 글자 픽셀의 R-B 평균이 18 이상이면 노랑 (실측: 흰 글자 ≈0, 노란 글자 ≈38)
     */
    fun isYellow(h: Hit): Boolean {
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return false
            var r = 0L; var bl = 0L; var n = 0
            val x0 = h.left.toInt().coerceIn(0, b.width - 1); val x1 = (h.left + h.w).toInt().coerceIn(0, b.width - 1)
            val y0 = h.top.toInt().coerceIn(0, b.height - 1); val y1 = (h.top + h.h).toInt().coerceIn(0, b.height - 1)
            var y = y0
            while (y <= y1) {
                var x = x0
                while (x <= x1) {
                    val c = b.getPixel(x, y)
                    val rr = c shr 16 and 0xff; val gg = c shr 8 and 0xff; val bb = c and 0xff
                    if ((rr + gg + bb) / 3 > 130) { r += rr; bl += bb; n++ }
                    x += 2
                }
                y += 2
            }
            if (n < 20) return false
            return (r - bl) / n >= 18
        }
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
            if (s < 0.86) continue
            if (out.values.none { abs(it.x - h.x) < near && abs(it.y - h.y) < near }) out[k] = h
        }
        return out
    }

    /** 위치 편집 '이미지 등록': 마커 위치를 가운데로 기본 템플릿과 같은 크기만큼 잘라 저장 */
    fun saveUser(ctx: Context, s: Spot): Boolean {
        if (!init(ctx) || s.tpl == null) return false
        val (f, m) = grab() ?: return false
        val (tw, th) = tplSize(ctx, s.tpl)
        val p = Prefs(ctx)
        val dw = CaptureService.bmpW.toFloat(); val dh = (m.gy * 2 + Layout.CH * m.s)
        val cx = m.cx(p.fx(s) * dw).toInt(); val cy = m.cy(p.fy(s) * dh).toInt()
        val x0 = (cx - tw / 2).coerceIn(0, f.cols() - tw); val y0 = (cy - th / 2).coerceIn(0, f.rows() - th)
        val crop = Mat(f, Rect(x0, y0, tw, th)).clone()
        val ok = Imgcodecs.imwrite(userFile(ctx, s.tpl).absolutePath, crop)
        crop.release()
        synchronized(this) { tpls.remove(s.tpl)?.release() }
        return ok
    }
}
