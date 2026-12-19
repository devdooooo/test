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
        put("OPT_STEP", Spec(DIALOG, 0.85))
        put("TALK_INN", Spec(DIALOG, 0.85, tx = 27, ty = 66)) // [말하는 섬] 묶음 → 그 아래 '여관'
        put("RENT", Spec(DIALOG, 0.85))
        put("ENTER_ROOM", Spec(DIALOG, 0.85))
        put("ALREADY", Spec(DIALOG, 0.85))
        put("PORTAL", Spec(GAME, 0.72))
        put("INNKEEPER", Spec(GAME, 0.78))
        Key.BUTTONS.forEach { put(it.tpl!!, Spec(null, 0.90)) }
    }

    data class Hit(val x: Float, val y: Float, val score: Double)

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

    // ---------- 화면 프레임 (2340 기준 흑백) ----------
    private var frameSeq = -1L
    private var frame: Mat? = null
    private var frameScale = 1f

    /** 최근 화면을 2340 기준 흑백으로. scale = 실제 화면 px / 2340 기준 px */
    @Synchronized private fun grab(): Pair<Mat, Float>? {
        val rgba: Mat
        val w: Int
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val cur = frame
            if (CaptureService.seq == frameSeq && cur != null) return cur to frameScale
            frameSeq = CaptureService.seq
            w = CaptureService.bmpW
            rgba = Mat()
            Utils.bitmapToMat(b, rgba)
        }
        val crop = Mat(rgba, Rect(0, 0, minOf(w, rgba.cols()), rgba.rows()))
        val g = Mat(); Imgproc.cvtColor(crop, g, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        val scale = crop.cols() / BASE_W.toFloat()
        val out = Mat()
        Imgproc.resize(g, out, Size(BASE_W.toDouble(), (g.rows() / scale).toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        g.release()
        frame?.release()
        frame = out; frameScale = scale
        return out to scale
    }

    /** 이름의 이미지를 최근 화면에서 찾음 (기준 일치율 이상일 때만). 좌표는 실제 화면 px */
    fun find(ctx: Context, name: String): Hit? {
        if (!init(ctx)) return null
        val spec = SPECS[name] ?: Spec(null, 0.85)
        val t = tpl(ctx, name) ?: return null
        val (f, scale) = grab() ?: return null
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
        if (best < spec.thr) return null
        val tx = spec.tx?.takeIf { !hasUser(ctx, name) } ?: (t.cols() / 2)
        val ty = spec.ty?.takeIf { !hasUser(ctx, name) } ?: (t.rows() / 2)
        val bx = roi.x + lx + tx; val by = roi.y + ly + ty
        return Hit((bx * scale).toFloat(), (by * scale).toFloat(), best)
    }

    /**
     * 퍼플 버튼 위치 찾기. 비슷한 글자(F1·F11 등)가 같은 버튼을 가리키면 점수가 높은 쪽만 인정.
     */
    fun locateKeys(ctx: Context): Map<Key, Hit> {
        if (!init(ctx)) return emptyMap()
        val all = Key.BUTTONS.mapNotNull { k ->
            val t = tpl(ctx, k.tpl!!) ?: return@mapNotNull null
            val (f, scale) = grab() ?: return@mapNotNull null
            if (t.cols() > f.cols() || t.rows() > f.rows()) return@mapNotNull null
            val res = Mat()
            Imgproc.matchTemplate(f, t, res, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(res); res.release()
            val cx = mm.maxLoc.x + t.cols() / 2.0; val cy = mm.maxLoc.y + t.rows() / 2.0
            Triple(k, mm.maxVal, Hit((cx * scale).toFloat(), (cy * scale).toFloat(), mm.maxVal))
        }.sortedByDescending { it.second }
        val out = LinkedHashMap<Key, Hit>()
        for ((k, s, h) in all) {
            if (s < 0.90) continue
            val near = out.values.any { abs(it.x - h.x) < 30 && abs(it.y - h.y) < 30 }
            if (!near) out[k] = h
        }
        return out
    }

    /** 위치 편집 '이미지 등록': 마커 위치를 가운데로 기본 템플릿과 같은 크기만큼 잘라 저장 */
    fun saveUser(ctx: Context, s: Spot): Boolean {
        if (!init(ctx) || s.tpl == null) return false
        val (f, _) = grab() ?: return false
        val (tw, th) = tplSize(ctx, s.tpl)
        val p = Prefs(ctx)
        val cx = (p.fx(s) * f.cols()).toInt(); val cy = (p.fy(s) * f.rows()).toInt()
        val x0 = (cx - tw / 2).coerceIn(0, f.cols() - tw); val y0 = (cy - th / 2).coerceIn(0, f.rows() - th)
        val crop = Mat(f, Rect(x0, y0, tw, th)).clone()
        val ok = Imgcodecs.imwrite(userFile(ctx, s.tpl).absolutePath, crop)
        crop.release()
        synchronized(this) { tpls.remove(s.tpl)?.release() }
        return ok
    }
}
