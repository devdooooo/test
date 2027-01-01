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
    override val slotEdge = 4

    init {
        SPECS["ROW_MEAT"] = Spec(DIALOG, 0.88)
        SPECS["INV_CLOSE"] = Spec(intArrayOf(1430, 0, 1570, 60), 0.80)
        SPECS["INV_MEAT"] = Spec(intArrayOf(1540, 30, 1836, 614), 0.84)
        WIDE["INV_MEAT"] = Wide(0.86)
    }

    fun inventoryKey(ctx: Context, scale: Float) = extraKey(ctx, "KEY_TAB", scale.toDouble())

    /** 입장 대기 중에는 전체 화면 대신 채팅 영역만 변환한다. */
    @Synchronized
    fun timeOverLines(ctx: Context): List<Float> {
        if (!init(ctx)) return emptyList()
        val t = tpl(ctx, "TIME_OVER") ?: return emptyList()
        val roi = Rect(690, 870, 910, 208)
        val part = bitmapPiece { m ->
            intArrayOf(m.x(690f).toInt(), m.y(870f).toInt(), (910 * m.s).toInt(), (208 * m.s).toInt())
        } ?: return emptyList()
        return part.releasing { raw ->
            Mat().releasing { gray ->
                Imgproc.cvtColor(raw, gray, Imgproc.COLOR_RGBA2GRAY)
                Mat().releasing { area ->
                    Imgproc.resize(gray, area, roi.size(), 0.0, 0.0, Imgproc.INTER_AREA)
                    Mat().releasing { result ->
                        Imgproc.matchTemplate(area, t, result, Imgproc.TM_CCOEFF_NORMED)
                        peaks(result, t, roi, Layout.of(Layout.CW, Layout.CH), 0.75).first.map { it.y }
                    }
                }
            }
        }
    }

    private var digits: PixelFont? = null
    private fun meatDigits(ctx: Context) = digits ?: PixelFont.load(
        ctx.assets.open("pixelfont.pgm").use { it.readBytes() }
    ).also { digits = it }

    fun hunger(ctx: Context): Int? {
        val font = meatDigits(ctx)
        return synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val m = Layout.of(CaptureService.bmpW, b.height)
            MeatPixels.hunger(font) { x, y -> b.getPixel(m.x(x + .5f).toInt(), m.y(y + .5f).toInt()) }
        }
    }

    /** 가방의 현재 줄만 읽고 캡처 그림은 보관하지 않는다. */
    @Synchronized
    internal fun meatTip(ctx: Context, hit: Hit): MeatTip {
        val row = tpl(ctx, "ROW_MEAT") ?: return MeatTip.Other
        val shape = ByteArray(row.cols() * row.rows())
        row.get(0, 0, shape)
        val (x, y) = toCanon(hit.x, hit.y)
        val w = 490
        val h = 68
        val top = y.toInt() - 45
        val pixels = synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return MeatTip.Other
            val m = Layout.of(CaptureService.bmpW, b.height)
            FloatArray(w * h) { i ->
                val v = b.getPixel(m.x(1400.5f + i % w).toInt(), m.y(top + .5f + i / w).toInt())
                if (MeatPixels.yellow(v)) (v shr 8 and 255).toFloat() else 0f
            }
        }
        return MeatTip.read(PixelFont.Gray(w, h, pixels), x.toInt() - 1400, shape, meatDigits(ctx))
    }

    fun bagGrid(): IntArray? = synchronized(CaptureService.lock) {
        val b = CaptureService.bmp ?: return null
        val m = Layout.of(CaptureService.bmpW, b.height)
        IntArray(36 * 72) { i ->
            b.getPixel(m.x(1549f + i % 36 * 8).toInt(), m.y(40f + i / 36 * 8).toInt())
        }
    }

    @Synchronized
    internal fun atsFrame(ctx: Context): Pair<ByteArray, Layout.M>? {
        if (!init(ctx)) return null
        val (gray, map) = grab() ?: return null
        return Mat(gray, Rect(Layout.CGX, 0, 1440, 1080)).releasing { area ->
            val pixels = ByteArray(1440 * 1080)
            if (area.get(0, 0, pixels) != pixels.size) return null
            pixels to map
        }
    }

    @Synchronized
    fun oracleText(ctx: Context): Hit? {
        if (!init(ctx) || hasUser(ctx, "ORA_NPC")) return null
        val (gray, map) = grab() ?: return null
        val width = minOf(gray.cols(), GAME[2]) - GAME[0]
        val height = minOf(gray.rows(), GAME[3]) - GAME[1]
        if (width < 192 || height < 78) return null
        val pixels = ByteArray(width * height)
        Mat(gray, Rect(GAME[0], GAME[1], width, height)).releasing { area ->
            if (area.get(0, 0, pixels) != pixels.size) return null
        }
        val target = OracleLabel.find(pixels, width, height) ?: return null
        return Hit(map.x((GAME[0] + target.x).toFloat()), map.y((GAME[1] + target.y).toFloat()), target.score)
    }

    /** 버프창의 파란물약이 켜져 있는지 */
    fun bluePotion(ctx: Context): BluePotion.State =
        brightAt(ctx, BluePotion.X, BluePotion.Y, BluePotion.W, BluePotion.H)?.let { g -> BluePotion.of(ctx).let { b -> b.read(g).also { last["BLUE"] = b.last } } } ?: BluePotion.State.UNKNOWN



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
        val (img, lm) = rgbaCanon() ?: return emptyList()
        return withTempMats { temps ->
        temps.take(img)
        // 인벤토리 창이 열려 있으면(오른쪽 위가 어두운 창) 그 안의 보라색 아이템을 일그러짐으로 잘못 봄 (12/21 녹화)
        //  → 그 영역(기준 x 1494~)은 빼고 찾음
        invLeftX = null
        if (img.cols() >= 1870 && img.rows() >= 620) {
            val frac = Mat().releasing { gray ->
                Mat(img, Rect(1530, 60, 340, 560)).releasing {
                    Imgproc.cvtColor(it, gray, Imgproc.COLOR_RGBA2GRAY)
                }
                Mat().releasing { dark ->
                    Core.compare(gray, org.opencv.core.Scalar(60.0), dark, Core.CMP_LT)
                    Core.countNonZero(dark).toDouble() / (dark.rows() * dark.cols())
                }
            }
            if (frac >= 0.3) invLeftX = lm.x(1494f)
        }
        val r = temps.take(); val g = temps.take(); val bl = temps.take()
        withChannels(img) { ch ->
            temps.drop(img)
            ch[0].convertTo(r, CvType.CV_16S); ch[1].convertTo(g, CvType.CV_16S); ch[2].convertTo(bl, CvType.CV_16S)
        }
        val bg = temps.take(); Core.subtract(bl, g, bg)
        val rg = temps.take(); Core.subtract(r, g, rg)
        temps.drop(r); temps.drop(g)
        val m1 = temps.take(); Core.compare(bg, org.opencv.core.Scalar(25.0), m1, Core.CMP_GE)
        temps.drop(bg)
        val m2 = temps.take(); Core.compare(rg, org.opencv.core.Scalar(5.0), m2, Core.CMP_GE)
        temps.drop(rg)
        val m3 = temps.take(); Core.compare(bl, org.opencv.core.Scalar(120.0), m3, Core.CMP_GE)
        temps.drop(bl)
        val m = temps.take(); Core.bitwise_and(m1, m2, m); Core.bitwise_and(m, m3, m)
        temps.drop(m1); temps.drop(m2); temps.drop(m3)
        // 게임 화면만: 가로 440~1900, 세로 60~850 (위쪽 버프 줄·아래 UI 제외)
        Mat.zeros(m.size(), m.type()).releasing { keep ->
            val gx0 = 470; val gx1 = minOf(if (invLeftX != null) 1494 else 1870, m.cols()); val gy0 = 60; val gy1 = minOf(850, m.rows())
            if (gx1 > gx0 && gy1 > gy0) Mat(keep, Rect(gx0, gy0, gx1 - gx0, gy1 - gy0)).releasing { roi ->
                val filled = roi.setTo(org.opencv.core.Scalar(255.0))
                if (filled !== roi) filled.release()
            }
            Core.bitwise_and(m, keep, m)
        }
        Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(15.0, 15.0)).releasing { k ->
            Imgproc.morphologyEx(m, m, Imgproc.MORPH_CLOSE, k)
        }
        val lab = temps.take(); val st = temps.take(); val cen = temps.take()
        val n = Imgproc.connectedComponentsWithStats(m, lab, st, cen)
        temps.drop(m); temps.drop(lab)
        val out = ArrayList<Hit>()
        for (i in 1 until n) {
            val area = st.get(i, Imgproc.CC_STAT_AREA)[0]
            if (area < 250) continue
            val cx = cen.get(i, 0)[0]; val cy = cen.get(i, 1)[0]
            out += Hit(lm.x(cx.toFloat()), lm.y(cy.toFloat()), area * lm.s * lm.s)
        }
        temps.drop(st); temps.drop(cen)
        out.sortedByDescending { it.score }
        }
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

    /** 게임 화면 축소본 (장면이 바뀌었는지 비교용) */
    fun thumb(): Mat? {
        val (f, _) = grab() ?: return null
        return Mat(f, Rect(450, 0, 1440, 850)).releasing { g ->
            Mat().producing { t ->
                Imgproc.resize(g, t, Size(72.0, 42.0), 0.0, 0.0, Imgproc.INTER_AREA)
            }
        }
    }

    /** 게임 화면 가운데(가로 550~1790, 세로 60~640)에서 새까만 점의 비율 0~1. 화면이 없으면 null */
    fun blackRatio(): Double? {
        val (f, _) = grab() ?: return null
        return Mat().releasing { t ->
            Mat(f, Rect(550, 60, 1240, 580)).releasing { roi ->
                Imgproc.resize(roi, t, Size(124.0, 58.0), 0.0, 0.0, Imgproc.INTER_NEAREST)
            }
            Mat().releasing { m ->
                Core.inRange(t, Scalar(0.0), Scalar(12.0), m)
                Core.countNonZero(m) / (124.0 * 58.0)
            }
        }
    }

    fun sceneDiff(a: Mat, b: Mat): Double {
        return Mat().releasing { d ->
            Core.absdiff(a, b, d)
            Core.mean(d).`val`[0]
        }
    }
}
