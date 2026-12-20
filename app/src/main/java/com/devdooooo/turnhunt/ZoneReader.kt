package com.devdooooo.turnhunt

import android.content.Context
import android.media.Image
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/**
 * 존 글자(Safety / Normal / Combat zone)를 글자 모양 + 색으로 읽음.
 * 색만 보면 눈밭·얼음 배경에서 틀려서(얼음 = 청록 → '안전존'으로 오인) 이미지 맞추기로 바꿈.
 * 존 글자 둘레(기준 좌표 가로 260 × 세로 60)를 반 크기(130×30)로 줄여서
 * 흑백 모양 일치 + (빨강−파랑) 색 일치를 더한 점수가 가장 높은 것. 애매하면 null.
 */
object ZoneReader {
    private class T(val gray: Mat, val rb: Mat)
    private var tpl: Map<Zone, T>? = null

    @Synchronized private fun load(ctx: Context): Map<Zone, T>? {
        tpl?.let { return it }
        if (!Vision.init(ctx)) return null
        val m = HashMap<Zone, T>()
        for ((z, n) in listOf(Zone.SAFE to "ZONE_SAFE", Zone.NORMAL to "ZONE_NORMAL", Zone.COMBAT to "ZONE_COMBAT")) {
            val bytes = runCatching { ctx.assets.open("tpl/$n.png").use { it.readBytes() } }.getOrNull() ?: return null
            val bgr = Imgcodecs.imdecode(MatOfByte(*bytes), Imgcodecs.IMREAD_COLOR)
            m[z] = chans(bgr, bgrOrder = true)
            bgr.release()
        }
        tpl = m
        return m
    }

    /** 흑백(float) + 빨강−파랑(float) */
    private fun chans(src: Mat, bgrOrder: Boolean): T {
        val g = Mat()
        Imgproc.cvtColor(src, g, if (bgrOrder) Imgproc.COLOR_BGR2GRAY else Imgproc.COLOR_RGBA2GRAY)
        val gf = Mat(); g.convertTo(gf, CvType.CV_32F); g.release()
        val ch = ArrayList<Mat>(); Core.split(src, ch)
        val r = Mat(); val b = Mat()
        ch[if (bgrOrder) 2 else 0].convertTo(r, CvType.CV_32F)
        ch[if (bgrOrder) 0 else 2].convertTo(b, CvType.CV_32F)
        ch.forEach { it.release() }
        val rb = Mat(); Core.subtract(r, b, rb); r.release(); b.release()
        return T(gf, rb)
    }

    var last = ""; private set

    /** 캡처 프레임에서 존 읽기. 애매하거나 실패하면 null */
    fun read(ctx: Context, img: Image, p: Prefs): Zone? = runCatching {
        val t = load(ctx) ?: return null
        val w = img.width; val h = img.height
        val lm = Layout.of(w, h)
        // 존 글자 마커(기본 1792,826) 기준: 왼쪽 132, 오른쪽 128, 위아래 30 (기준 좌표)
        val zx = p.fx(Spot.ZONE) * w; val zy = p.fy(Spot.ZONE) * h
        val x0 = (zx - 132 * lm.s).toInt().coerceIn(0, w - 2); val x1 = (zx + 128 * lm.s).toInt().coerceIn(x0 + 1, w)
        val y0 = (zy - 30 * lm.s).toInt().coerceIn(0, h - 2); val y1 = (zy + 30 * lm.s).toInt().coerceIn(y0 + 1, h)
        val cw = x1 - x0; val chh = y1 - y0
        val plane = img.planes[0]; val buf = plane.buffer.duplicate(); val rs = plane.rowStride; val ps = plane.pixelStride
        val row = ByteArray(cw * 4)
        val rgba = Mat(chh, cw, CvType.CV_8UC4)
        for (yy in 0 until chh) {
            val base = (y0 + yy) * rs + x0 * ps
            if (ps == 4) { buf.position(base); buf.get(row, 0, cw * 4) }
            else for (xx in 0 until cw) for (k in 0 until 4) row[xx * 4 + k] = buf.get(base + xx * ps + k)
            rgba.put(yy, 0, row)
        }
        buf.rewind()
        val small = Mat(); Imgproc.resize(rgba, small, Size(130.0, 30.0), 0.0, 0.0, Imgproc.INTER_AREA); rgba.release()
        val c = chans(small, bgrOrder = false); small.release()
        val sc = HashMap<Zone, Double>()
        val res = Mat()
        for ((z, tt) in t) {
            Imgproc.matchTemplate(c.gray, tt.gray, res, Imgproc.TM_CCOEFF_NORMED); val a = Core.minMaxLoc(res).maxVal
            Imgproc.matchTemplate(c.rb, tt.rb, res, Imgproc.TM_CCOEFF_NORMED); val b = Core.minMaxLoc(res).maxVal
            sc[z] = a + b
        }
        res.release(); c.gray.release(); c.rb.release()
        val o = sc.entries.sortedByDescending { it.value }
        last = o.joinToString(" ") { "%s%.2f".format(it.key.label, it.value) }
        if (o[0].value >= 0.9 && o[0].value - o[1].value >= 0.15) o[0].key else null
    }.getOrNull()
}
