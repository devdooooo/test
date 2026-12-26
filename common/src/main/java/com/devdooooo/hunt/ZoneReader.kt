package com.devdooooo.hunt

import android.content.Context
import android.media.Image
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/**
 * 존 글자(Safety / Normal / Combat zone)를 글자 모양 + 색으로 읽음.
 * 존 글자 둘레(기준 좌표 가로 260 × 세로 60)를 반 크기(130×30)로 줄이고 (빨강−파랑) 값만 남긴 뒤 글자 모양을 맞춤:
 * Safety = 파란 글자(값이 낮음), Combat = 빨간 글자(값이 높음)라 배경이 눈밭·흙길·밤이어도 서로 반대로 나옴.
 * 12/22: 예전엔 흑백 모양 점수도 더했는데, 밝은 배경(눈밭)에선 글자가 배경보다 어두워 뒤집혀서 두 점수가 비슷해져 '존?'이 됐음.
 * 녹화에서 예전에 못 읽던 화면 대부분을 맞게 읽음. 애매하면 null.
 */
object ZoneReader {
    private var tpl: Map<Zone, Mat>? = null

    /** 점수 기준: 1등이 이 이상, 2등과 차이가 GAP 이상, 글자 자리의 색 변화(표준편차)가 MIN_STD 이상 (어두운 설정 창의 줄무늬 제외) */
    private const val MIN = 0.55
    /** 아주 흰 점이 많으면(노멀존 흰 글자일 수 있음) 더 엄격하게 */
    private const val MIN_WHITE = 0.65
    private const val GAP = 0.12
    private const val MIN_STD = 5.0

    @Synchronized private fun load(ctx: Context): Map<Zone, Mat>? {
        tpl?.let { return it }
        if (!Vision.init(ctx)) return null
        val m = HashMap<Zone, Mat>()
        try {
            for ((z, n) in listOf(Zone.SAFE to "ZONE_SAFE", Zone.COMBAT to "ZONE_COMBAT_C")) {
                val bytes = runCatching { ctx.assets.open("tpl/$n.png").use { it.readBytes() } }.getOrNull() ?: return null
                val bgr = MatOfByte(*bytes).releasingTyped { Imgcodecs.imdecode(it, Imgcodecs.IMREAD_COLOR) }
                m[z] = bgr.releasing { redBlue(it, 2, 0) }
            }
            tpl = m
            return m
        } finally {
            if (tpl !== m) m.values.forEach { it.release() }
        }
    }

    /** 빨강−파랑(float). [ri], [bi] = 빨강·파랑 채널 번호 */
    private fun redBlue(src: Mat, ri: Int, bi: Int): Mat {
        return Mat().releasing { r ->
            Mat().releasing { b ->
                withChannels(src) { ch ->
                    ch[ri].convertTo(r, CvType.CV_32F)
                    ch[bi].convertTo(b, CvType.CV_32F)
                }
                Mat().producing { Core.subtract(r, b, it) }
            }
        }
    }

    /** [t] 모양이 가장 잘 맞는 자리의 점수와 그 자리의 색 변화(표준편차) */
    private fun score(rb: Mat, t: Mat): Pair<Double, Double> {
        val mm = Mat().releasing { res ->
            Imgproc.matchTemplate(rb, t, res, Imgproc.TM_CCOEFF_NORMED)
            Core.minMaxLoc(res)
        }
        val s = rb.submat(Rect(mm.maxLoc.x.toInt(), mm.maxLoc.y.toInt(), t.cols(), t.rows())).releasing { roi ->
            MatOfDouble().releasingTyped { mean ->
                MatOfDouble().releasingTyped { sd ->
                    Core.meanStdDev(roi, mean, sd)
                    sd.get(0, 0)[0]
                }
            }
        }
        return mm.maxVal to s
    }

    /** 마지막 판독 점수 (기록용) */
    @Volatile var last = ""; private set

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
        withTempMats { temps ->
        val rgba = temps.take(Mat(chh, cw, CvType.CV_8UC4))
        for (yy in 0 until chh) {
            val base = (y0 + yy) * rs + x0 * ps
            if (ps == 4) { buf.position(base); buf.get(row, 0, cw * 4) }
            else for (xx in 0 until cw) for (k in 0 until 4) row[xx * 4 + k] = buf.get(base + xx * ps + k)
            rgba.put(yy, 0, row)
        }
        buf.rewind()
        // 흰 글자(Normal) 확인용: 존 글자 칸(±94 × ±17)에서 아주 흰 점 비율 + 분홍 점 비율
        val bw = (94 * lm.s).toInt(); val bh = (17 * lm.s).toInt()
        val bx0 = (zx - x0 - bw).toInt().coerceIn(0, cw - 1); val bx1 = (zx - x0 + bw).toInt().coerceIn(bx0 + 1, cw)
        val by0 = (zy - y0 - bh).toInt().coerceIn(0, chh - 1); val by1 = (zy - y0 + bh).toInt().coerceIn(by0 + 1, chh)
        var white = 0; var pink = 0; var n = 0
        val px = ByteArray(4)
        var yy2 = by0
        while (yy2 < by1) {
            var xx2 = bx0
            while (xx2 < bx1) {
                rgba.get(yy2, xx2, px)
                val r = px[0].toInt() and 0xff; val g = px[1].toInt() and 0xff; val b = px[2].toInt() and 0xff
                if (minOf(r, g, b) >= 225) white++
                if (r - g >= 25 && r - b >= 8 && r >= 150 && g <= 215) pink++
                n++; xx2 += 2
            }
            yy2 += 2
        }
        val wf = white.toFloat() / maxOf(n, 1); val pf = pink.toFloat() / maxOf(n, 1)
        // 1) Safety(파랑) / Combat(빨강): 빨강−파랑 이미지에서 글자 모양 맞추기
        val small = temps.take(); Imgproc.resize(rgba, small, Size(130.0, 30.0), 0.0, 0.0, Imgproc.INTER_AREA); temps.drop(rgba)
        val rb = temps.take(redBlue(small, 0, 2)); temps.drop(small)
        val (sS, dS) = score(rb, t.getValue(Zone.SAFE)); val (sC, dC) = score(rb, t.getValue(Zone.COMBAT))
        temps.drop(rb)
        val min = if (wf >= 0.035f) MIN_WHITE else MIN
        val z = when {
            sS >= min && sS - sC >= GAP && dS >= MIN_STD -> Zone.SAFE
            sC >= min && sC - sS >= GAP && dC >= MIN_STD -> Zone.COMBAT
            // 2) 둘 다 아니고 아주 흰 글자가 있으면 Normal
            wf >= 0.035f && pf < 0.02f -> Zone.NORMAL
            else -> null
        }
        last = "안전%.2f(±%.0f) 전투%.2f(±%.0f) 흰%.3f 분홍%.3f → %s".format(sS, dS, sC, dC, wf, pf, z?.label ?: "존?")
        z
        }
    }.getOrNull()
}
