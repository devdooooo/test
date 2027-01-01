package com.devdooooo.hunt

import android.os.SystemClock
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * 한 번 들어온 화면에서 필요한 자리만 잘라 둠 (Doo 12/24: HP를 읽는 화면에서 디버프·화살도 같이 읽어 배터리 절약).
 * 예전에는 자리 하나를 보려고 화면 전체를 복사했음 ([CaptureService.wantAt]).
 *  - 읽는 쪽이 [need]로 자리를 말해 두면, 새 화면이 들어올 때마다 HP와 같은 화면에서 그 자리만 복사
 *  - 자른 것은 늘 마지막 화면 것만 씀. 없으면 null → 부르는 쪽은 예전처럼 화면 전체에서 읽음
 */
object Cuts {
    /** 기준 좌표(2340×1080)의 자리 */
    class Area(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val w get() = x1 - x0
        val h get() = y1 - y0
        @Volatile internal var until = 0L
        internal var px = ByteArray(0)
        internal var plan: Plan? = null
        internal var frame = -1L
    }

    /** 위쪽 버프 줄 · 오른쪽 세로 줄 · 퀵슬롯 F5~F12 */
    // 첫 줄이 차면 커스가 둘째 줄 맨 왼쪽에 뜸
    val BUFF_TOP = Area(Layout.CGX, 0, 2239, 108)
    val BUFF_SIDE = Area(1918, 86, 2239, 896)
    val SLOTS = Area(1572, 864, 1896, 1024)
    /** 몬스터를 찾는 게임 부분 · 리스타트 창을 찾는 부분 (쓰는 때가 달라 따로 둠) */
    val WORLD = Area(Layout.CGX, 0, Layout.CGX + 1440, 848)
    val MENU = Area(440, 0, 1900, 850)
    val EXP = Area(456, 850, 734, 912)
    /** 채팅 아래 네 줄의 앞부분 ([PickupReader]) */
    val CHAT = Area(PickupReader.X - 10, PickupReader.Y - 10, PickupReader.X + PickupReader.W + 10, PickupReader.Y + PickupReader.H + 10)
    private val ALL = listOf(BUFF_TOP, BUFF_SIDE, SLOTS, WORLD, MENU, EXP, CHAT)

    private const val KEEP = 10_000L
    private val lock = Any()
    /** 들어온 화면 수. 화면 전체를 복사하지 않아도 늘어남 */
    @Volatile var frames = 0L; private set

    /** [ms] 동안 새 화면마다 [a]를 잘라 둠 */
    fun need(a: Area, ms: Long = KEEP, t: Long = SystemClock.uptimeMillis()) { a.until = t + ms }
    fun done(a: Area) { a.until = 0L }
    /** 지금 자르는 자리가 있음 = 사냥이 화면을 보고 있음 */
    fun live(t: Long = SystemClock.uptimeMillis()) = ALL.any { t < it.until }

    /**
     * 실제 화면에서 복사할 자리 ([x]..[x]+[w]) 와, 그것을 기준 크기로 줄였을 때의 크기([cw]×[ch])·자리([cx],[cy] = [Area] 왼쪽 위에서).
     * 화면 전체를 줄인 것과 점이 어긋나지 않게, 기준 점과 실제 점의 경계가 맞는 곳까지 조금 넓혀 자름
     */
    internal class Plan(val imgW: Int, val imgH: Int, val x: Int, val y: Int, val w: Int, val h: Int, val cx: Int, val cy: Int, val cw: Int, val ch: Int)

    /** 화면 밖이면 null */
    internal fun plan(a: Area, imgW: Int, imgH: Int): Plan? {
        val m = Layout.of(imgW, imgH)
        class Span(val src: Int, val srcEnd: Int, val at: Int, val n: Int)
        // VisionBase.canon 과 같은 계산
        fun span(img: Int, off: Int, from: Int, to: Int): Span? {
            val n = Math.round(img / m.s).coerceAtLeast(1); val r = img.toDouble() / n
            val lo = (from - off).coerceAtLeast(0); val hi = (to - off).coerceAtMost(n)
            if (lo >= hi) return null
            fun gap(c: Int) = abs(c * r - Math.round(c * r)).let { if (it < 1e-6) 0.0 else it }
            val a0 = (lo downTo maxOf(0, lo - 15)).minByOrNull { gap(it) }!!
            val b0 = (hi..minOf(n, hi + 15)).minByOrNull { gap(it) }!!
            return Span(Math.round(a0 * r).toInt(), Math.round(b0 * r).toInt().coerceAtMost(img), a0 + off - from, b0 - a0)
        }
        val h = span(imgW, Math.round(Layout.CGX - m.gx / m.s), a.x0, a.x1) ?: return null
        val v = span(imgH, Math.round(-m.gy / m.s), a.y0, a.y1) ?: return null
        return Plan(imgW, imgH, h.src, v.src, h.srcEnd - h.src, v.srcEnd - v.src, h.at, v.at, h.n, v.n)
    }

    /** 새 화면이 들어올 때마다 한 번 (화면 읽는 스레드) */
    fun feed(buf: ByteBuffer, rowStride: Int, pixelStride: Int, imgW: Int, imgH: Int, t: Long = SystemClock.uptimeMillis()) = synchronized(lock) {
        frames++
        for (a in ALL) {
            if (t >= a.until) continue
            val p = a.plan?.takeIf { it.imgW == imgW && it.imgH == imgH } ?: plan(a, imgW, imgH).also { a.plan = it } ?: continue
            val row = p.w * 4
            if (a.px.size != row * p.h) a.px = ByteArray(row * p.h)
            val b = buf.duplicate(); var whole = true
            for (y in 0 until p.h) {
                val o = (p.y + y) * rowStride + p.x * pixelStride
                if (o + (p.w - 1) * pixelStride + 4 > b.capacity()) { whole = false; break }
                if (pixelStride == 4) { b.position(o); b.get(a.px, y * row, row) }
                else for (x in 0 until p.w) for (k in 0..3) a.px[y * row + x * 4 + k] = b.get(o + x * pixelStride + k)
            }
            if (whole) a.frame = frames
        }
    }

    /** 마지막 화면에서 자른 것 (실제 화면 크기 RGBA) */
    private fun raw(a: Area): Pair<Mat, Plan>? = synchronized(lock) {
        val p = a.plan ?: return null
        if (a.frame != frames) return null
        Mat(p.h, p.w, CvType.CV_8UC4).producing { it.put(0, 0, a.px) } to p
    }

    /** [a]를 기준 크기로 ([code] = 색 바꾸기). 화면 밖은 검정. 다 쓰면 release */
    private fun canon(a: Area, code: Int, grayFirst: Boolean): Mat? {
        val (rgba, p) = raw(a) ?: return null
        val two = rgba.releasing {
            val size = Size(p.cw.toDouble(), p.ch.toDouble())
            Mat().releasing { one ->
                Mat().producing { result ->
                    // 화면 전체로 하던 순서 그대로: 흑백은 색부터, 컬러는 크기부터
                    if (grayFirst) {
                        Imgproc.cvtColor(rgba, one, code)
                        Imgproc.resize(one, result, size, 0.0, 0.0, Imgproc.INTER_AREA)
                    } else {
                        Imgproc.resize(rgba, one, size, 0.0, 0.0, Imgproc.INTER_AREA)
                        Imgproc.cvtColor(one, result, code)
                    }
                }
            }
        }
        return two.releasing {
            Mat.zeros(a.h, a.w, two.type()).producing { out ->
                val sx = maxOf(0, -p.cx); val sy = maxOf(0, -p.cy); val dx = maxOf(0, p.cx); val dy = maxOf(0, p.cy)
                val w = minOf(p.cw - sx, a.w - dx); val h = minOf(p.ch - sy, a.h - dy)
                two.submat(Rect(sx, sy, w, h)).releasing { from ->
                    out.submat(Rect(dx, dy, w, h)).releasing { to -> from.copyTo(to) }
                }
            }
        }
    }
    fun color(a: Area) = canon(a, Imgproc.COLOR_RGBA2RGB, false)
    fun gray(a: Area) = canon(a, Imgproc.COLOR_RGBA2GRAY, true)
    /** [a]를 자른 화면의 배치 */
    fun layout(a: Area): Layout.M? = synchronized(lock) { a.plan?.let { Layout.of(it.imgW, it.imgH) } }

    /** 실제 화면의 한 조각 (RGBA). [at] = 배치 → 왼쪽, 위, 폭, 높이. [a] 밖이거나 마지막 화면 것이 없으면 null */
    fun piece(a: Area, at: (Layout.M) -> IntArray): Mat? = synchronized(lock) {
        val p = a.plan ?: return null
        if (a.frame != frames) return null
        val (x, y, w, h) = at(Layout.of(p.imgW, p.imgH))
        if (w < 8 || h < 8 || x < p.x || y < p.y || x + w > p.x + p.w || y + h > p.y + p.h) return null
        Mat(h, w, CvType.CV_8UC4).producing { m ->
            val row = ByteArray(w * 4)
            for (j in 0 until h) { System.arraycopy(a.px, ((y - p.y + j) * p.w + x - p.x) * 4, row, 0, row.size); m.put(j, 0, row) }
        }
    }
}
