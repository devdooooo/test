package com.example.autotapper

import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * HP바 판독 (화면 아래쪽 HP 바를 직접 읽음 — 감지 지점을 찍지 않음)
 *  - 빨강(HP 남은 부분) + 회색(빈칸)이 이어진 가로 줄을 찾아 바로 인식
 *  - HP는 오른쪽부터 줄고 빈칸은 왼쪽부터 회색이 됨 → HP% = 빨강 픽셀 / 바 전체 픽셀
 *  - 한 번 찾으면 그 줄만 계속 확인 (빠름). 바를 잃으면 1.5초마다 다시 찾음
 */
object HpBarReader {
    private class Bar(val y: Int, val x0: Int, val x1: Int)
    @Volatile private var bar: Bar? = null
    private var lastScanAt = 0L

    private class Run(val x0: Int, val x1: Int, val red: Int, val tot: Int)

    private fun isGrey(r: Int, g: Int, b: Int): Boolean {
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val avg = (r + g + b) / 3
        return mx - mn <= 20 && avg in 70..170   // 빈칸 회색 ≈ (116,107,112)
    }

    /** 한 줄에서 가장 긴 빨강+회색 구간 (중간 끊김 최대 8px 허용) */
    private fun row(buf: ByteBuffer, rowStride: Int, pixelStride: Int, y: Int, xFrom: Int, xTo: Int, step: Int): Run? {
        var best: Run? = null
        var cx0 = -1; var last = -1; var red = 0; var tot = 0; var gap = 0
        fun close() {
            if (cx0 >= 0) {
                val cand = Run(cx0, last, red, tot)
                if (best == null || cand.x1 - cand.x0 > best!!.x1 - best!!.x0) best = cand
            }
            cx0 = -1
        }
        var x = xFrom
        while (x <= xTo) {
            val off = y * rowStride + x * pixelStride
            val r = buf.get(off).toInt() and 0xff
            val g = buf.get(off + 1).toInt() and 0xff
            val b = buf.get(off + 2).toInt() and 0xff
            val isR = Util.isRed(r, g, b)
            if (isR || isGrey(r, g, b)) {
                if (cx0 < 0) { cx0 = x; red = 0; tot = 0 }
                last = x; gap = 0; tot++
                if (isR) red++
            } else if (cx0 >= 0 && ++gap * step > 8) close()
            x += step
        }
        close()
        return best
    }

    /** HP% (0~100) 또는 바를 못 찾으면 null */
    @Synchronized fun read(buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pixelStride: Int, nowMs: Long): Int? {
        val b = bar
        if (b != null) {
            val run = row(buf, rowStride, pixelStride, b.y, max(0, b.x0 - 12), min(w - 1, b.x1 + 12), 1)
            if (run != null && run.tot > 0 && run.x1 - run.x0 >= (b.x1 - b.x0) * 0.85) {
                return run.red * 100 / run.tot
            }
            bar = null   // 화면이 바뀜 → 다시 찾기
        }
        if (nowMs - lastScanAt < 1500) return null
        lastScanAt = nowMs
        // 화면 아래쪽 절반에서 가장 긴 바 줄 찾기 (촘촘한 줄만)
        var bestY = -1; var best: Run? = null
        for (y in h / 2 until h step 3) {
            val run = row(buf, rowStride, pixelStride, y, 0, w - 1, 3) ?: continue
            if (run.red == 0 || run.tot * 3 < (run.x1 - run.x0) * 0.7) continue
            if (run.x1 - run.x0 < w * 0.06) continue
            if (best == null || run.x1 - run.x0 > best!!.x1 - best!!.x0) { best = run; bestY = y }
        }
        val f = best ?: return null
        bar = Bar(bestY, f.x0, f.x1)
        val again = row(buf, rowStride, pixelStride, bestY, f.x0, f.x1, 1) ?: return null
        return if (again.tot > 0) again.red * 100 / again.tot else null
    }

    fun reset() { bar = null }
}
