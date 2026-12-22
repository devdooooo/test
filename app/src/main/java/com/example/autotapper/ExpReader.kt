package com.example.autotapper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

/**
 * 화면 왼쪽 아래 'LEV:56  45.2323%' 읽기 → 레벨 + 경험치 % (턴사냥과 같은 방식·같은 숫자 이미지).
 * 기준 = 폰 녹화 2340×1080, 게임(4:3)은 가운데 x 450~1890. 숫자 줄 y 868, 높이 28.
 *  경험치 x 560~705, 레벨 'LEV:' 뒤 x 480~540. 숫자는 assets/exp/EXP_0~9·DOT 와 비교.
 */
object ExpReader {
    private const val CH = 1080
    private const val CGX = 450
    @Volatile private var ready = false
    private val tpl = HashMap<Char, Mat>()

    @Synchronized private fun init(ctx: Context): Boolean {
        if (ready) return true
        if (!OpenCVLoader.initLocal()) return false
        for (c in "0123456789.") {
            val name = "EXP_" + if (c == '.') "DOT" else c.toString()
            val m = runCatching {
                val bmp = ctx.assets.open("exp/$name.png").use { BitmapFactory.decodeStream(it) }
                val rgba = Mat(); Utils.bitmapToMat(bmp, rgba)
                val g = Mat(); Imgproc.cvtColor(rgba, g, Imgproc.COLOR_RGBA2GRAY); rgba.release()
                val f = Mat(); g.convertTo(f, CvType.CV_32F); g.release(); f
            }.getOrNull() ?: continue
            tpl[c] = m
        }
        ready = tpl.size == 11
        return ready
    }

    /** 실제 화면에서 게임 왼쪽 위(gx, gy)와 배율 s (실제 px / 기준 px) */
    private class M(val gx: Float, val gy: Float, val s: Float) {
        fun x(cx: Float) = gx + (cx - CGX) * s
        fun y(cy: Float) = gy + cy * s
    }
    private fun layout(w: Int, h: Int): M {
        val gw: Float; val gh: Float
        if (w.toLong() * 3 >= h.toLong() * 4) { gh = h.toFloat(); gw = gh * 4f / 3f } else { gw = w.toFloat(); gh = gw * 3f / 4f }
        return M((w - gw) / 2f, (h - gh) / 2f, gh / CH)
    }

    /** 화면 비트맵(가로, 실제 화면 크기 w×h)에서 레벨·경험치 읽기. 못 읽으면 null */
    @Synchronized fun read(ctx: Context, bmp: Bitmap, w: Int, h: Int): Report.Exp? {
        if (!init(ctx)) return null
        val lm = layout(w, h)
        val txt = digits(bmp, lm, 560, 145) ?: return null
        val pct = Regex("(\\d{1,3})\\.(\\d{4})").find(txt)?.value?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 } ?: return null
        val lvTxt = digits(bmp, lm, 480, 60)
        val lv = lvTxt?.let { Regex("\\d{1,3}").find(it.replace(".", ""))?.value?.toIntOrNull() }?.takeIf { it in 1..120 }
        return Report.Exp(lv, pct)
    }

    /** 기준 좌표 (cx, 868) 부터 가로 cw, 세로 28 칸의 숫자·점 (왼쪽 → 오른쪽) */
    private fun digits(bmp: Bitmap, lm: M, cx: Int, cw: Int): String? {
        val x = lm.x(cx.toFloat()).toInt(); val y = lm.y(868f).toInt()
        val w = (cw * lm.s).toInt(); val h = (28 * lm.s).toInt()
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || x + w > bmp.width || y + h > bmp.height) return null
        val part = Bitmap.createBitmap(bmp, x, y, w, h)
        val rgba = Mat(); Utils.bitmapToMat(part, rgba); part.recycle()
        val small = Mat(); Imgproc.resize(rgba, small, Size(cw.toDouble(), 28.0), 0.0, 0.0, Imgproc.INTER_AREA); rgba.release()
        val ch = ArrayList<Mat>(); Core.split(small, ch); small.release()
        val mn = Mat(); Core.min(ch[0], ch[1], mn); Core.min(mn, ch[2], mn); ch.forEach { it.release() }
        val wf = Mat(); mn.convertTo(wf, CvType.CV_32F); mn.release()
        data class Cand(val sc: Float, val x: Int, val c: Char)
        val cands = ArrayList<Cand>()
        val res = Mat()
        for ((c, t) in tpl) {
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
}

/**
 * 실행(▶) 중 경험치 기록: 30초마다 읽고, 10분마다 한 구간을 리포트에 남김.
 * 일시정지·종료하면 남은 구간도 남김 (1분 미만은 버림).
 * 경험치가 줄었으면(사망·판독 실수) 그 구간은 버리고 지금 값부터 다시 셈.
 */
object ExpTracker {
    const val READ_EVERY = 30_000L
    private const val SEGMENT = 10 * 60_000L
    private var start: Report.Exp? = null
    private var startAt = 0L
    private var last: Report.Exp? = null
    private var lastAt = 0L

    @Synchronized fun onRead(ctx: Context, e: Report.Exp) {
        val now = System.currentTimeMillis()
        val s = start
        if (s == null) { start = e; startAt = now; last = e; lastAt = now; ALog.i("📈 경험치 시작 ${e.text()}"); return }
        if (Report.gain(s, e) == null) {
            ALog.i("📈 경험치가 줄었음 ${s.text()} → ${e.text()} — 이 구간은 버리고 다시 셈")
            start = e; startAt = now; last = e; lastAt = now; return
        }
        last = e; lastAt = now
        if (now - startAt >= SEGMENT) flush(ctx)
    }

    /** 지금까지 구간을 리포트에 남기고 마지막 값부터 다시 셈 */
    @Synchronized fun flush(ctx: Context) {
        val s = start ?: return; val l = last ?: return
        val ms = lastAt - startAt
        val g = Report.gain(s, l)
        if (g != null && ms >= 60_000L) {
            Report.add(ctx, Report.Turn(lastAt, ms, ms, g, s, l))
            ALog.i("📈 리포트 기록 ${s.text()} → ${l.text()} = ${Report.pct(g)} (${ms / 60_000}분)")
        }
        start = l; startAt = lastAt
    }

    /** 일시정지·종료: 남은 구간 남기고 초기화 */
    @Synchronized fun stop(ctx: Context) {
        flush(ctx)
        start = null; last = null
    }
}
