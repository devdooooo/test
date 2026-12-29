package com.devdooooo.hunt

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import kotlin.math.abs
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc

/**
 * 재접속할 캐릭터 이름. 이 기기에만 둔다.
 * 설정(cfg)에 넣지 않고 백업에서 빠지는 폴더에 저장한다. 로그, 알림, 프로필 공유에 쓰지 않는다.
 */
internal object RejoinName {
    const val MAX = 20
    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "rejoin_name")

    fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC).filterNot { it.isWhitespace() }

    fun get(ctx: Context): String = runCatching { norm(file(ctx).readText()) }.getOrDefault("")

    fun set(ctx: Context, name: String) {
        val v = norm(name).take(MAX)
        runCatching { if (v.isEmpty()) file(ctx).delete() else file(ctx).writeText(v) }
    }

    /** 이름 글자 그림. 검은 바탕에 흰 글자, cells는 글자마다 가로 범위 */
    class Ink(val w: Int, val h: Int, val v: ByteArray, val cells: List<IntRange>)

    /**
     * 퍼플 목록과 같은 모양으로 이름을 그린다: 기기 글꼴, 굵게, 16sp (12/29 태블릿 캡처와 글자마다 차이 0.01 이하).
     * 앱이 화면 글자를 직접 읽는 방법은 퍼플이 이름을 알려 주지 않아 쓰지 못한다.
     */
    fun inks(ctx: Context, name: String): List<Ink> {
        val m = ctx.resources.displayMetrics
        val bold = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 700, false) else Typeface.DEFAULT_BOLD
        // 글자 크기 설정을 따르지 않는 화면도 있어 두 크기를 본다
        return listOf(TypedValue.COMPLEX_UNIT_SP, TypedValue.COMPLEX_UNIT_DIP)
            .map { TypedValue.applyDimension(it, 16f, m) }.distinct().mapNotNull { ink(name, it, bold) }
    }

    fun ink(name: String, size: Float, face: Typeface): Ink? {
        if (name.isEmpty()) return null
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.WHITE; typeface = face }
        val left = size.toInt()
        val bmp = Bitmap.createBitmap(p.measureText(name).toInt() + left * 2, (size * 2).toInt(), Bitmap.Config.ARGB_8888)
        try {
            Canvas(bmp).apply { drawColor(Color.BLACK); drawText(name, left.toFloat(), (size * 1.4f).toInt().toFloat(), p) }
            val bw = bmp.width; val px = IntArray(bw * bmp.height)
            bmp.getPixels(px, 0, bw, 0, 0, bw, bmp.height)
            val on = px.indices.filter { px[it] and 255 > 40 }
            if (on.isEmpty()) return null
            val x0 = maxOf(0, on.minOf { it % bw } - 2); val x1 = minOf(bw, on.maxOf { it % bw } + 3)
            val y0 = maxOf(0, on.min() / bw - 2); val y1 = minOf(bmp.height, on.max() / bw + 3)
            val w = x1 - x0; val h = y1 - y0
            val v = ByteArray(w * h) { px[(y0 + it / w) * bw + x0 + it % w].toByte() }
            val widths = FloatArray(name.length); p.getTextWidths(name, widths)
            var x = left.toFloat()
            val cells = widths.toList().mapNotNull { n ->
                val from = maxOf(0, (x - x0).toInt()); val to = minOf(w, (x + n - x0 + 1).toInt()); x += n
                if (n > 0f && to > from) from until to else null
            }
            return Ink(w, h, v, cells)
        } finally { bmp.recycle() }
    }

    /** 맞는 이름은 0.01 이하, 한 글자만 다른 이름은 0.07 이상이었다 */
    const val SAME = 0.04

    /**
     * 화면 조각이 그린 이름과 얼마나 다른지 (가장 다른 글자 기준, 클수록 다름).
     * [part]는 이름 자리보다 좌우로 [side]만큼 넓다. 옆에 다른 글자가 붙어 있으면 더 긴 이름이므로 다른 것으로 본다.
     */
    fun difference(part: ByteArray, ink: Ink, side: Int): Double {
        val pw = ink.w + side * 2
        require(part.size == pw * ink.h)
        val inside = IntArray(ink.w * ink.h) { part[it / ink.w * pw + side + it % ink.w].toInt() and 255 }
        val back = inside.sorted()[inside.size / 10]; val top = inside.max()
        if (top - back < 60) return 9.0
        for (y in 0 until ink.h) for (x in 0 until side) {
            if ((part[y * pw + x].toInt() and 255) - back > 40 || (part[y * pw + pw - 1 - x].toInt() and 255) - back > 40) return 9.0
        }
        return ink.cells.maxOfOrNull { cell ->
            var off = 0.0; var sum = 0.0
            for (y in 0 until ink.h) for (x in cell) {
                val i = y * ink.w + x; val want = ink.v[i].toInt() and 255
                off += abs(((inside[i] - back) * 255.0 / (top - back)).coerceIn(0.0, 255.0) - want); sum += want
            }
            if (sum == 0.0) 0.0 else off / sum
        } ?: 9.0
    }

    /** 화면에서 이름이 있는 자리 (원래 크기 좌표) */
    fun spots(gray: Mat, inks: List<Ink>, side: Int): List<Rect> {
        val out = mutableListOf<Rect>()
        for (ink in inks) {
            if (ink.w + side * 2 > gray.cols() || ink.h > gray.rows()) continue
            Mat(ink.h, ink.w, CvType.CV_8UC1).releasing { tpl ->
                tpl.put(0, 0, ink.v)
                Mat().releasing { result ->
                    Imgproc.matchTemplate(gray, tpl, result, Imgproc.TM_CCOEFF_NORMED)
                    for (n in 0 until 12) {
                        val peak = Core.minMaxLoc(result)
                        if (peak.maxVal < 0.97) break
                        val x = peak.maxLoc.x.toInt(); val y = peak.maxLoc.y.toInt()
                        if (x >= side && x + ink.w + side <= gray.cols()) {
                            val part = gray.submat(y, y + ink.h, x - side, x + ink.w + side).releasing { area ->
                                area.clone().releasing { c -> ByteArray(c.rows() * c.cols()).also { c.get(0, 0, it) } }
                            }
                            val at = Rect(x, y, x + ink.w, y + ink.h)
                            if (difference(part, ink, side) <= SAME && out.none { Rect.intersects(it, at) }) out += at
                        }
                        val y1 = maxOf(0, y - ink.h / 2); val y2 = minOf(result.rows(), y + ink.h / 2 + 1)
                        val x1 = maxOf(0, x - ink.w / 2); val x2 = minOf(result.cols(), x + ink.w / 2 + 1)
                        result.submat(y1, y2, x1, x2).releasing { it.setTo(Scalar(-1.0)) }
                    }
                }
            }
        }
        return out
    }

    /**
     * 이름마다 카드 하나. 이름 바로 아래의 게임 화면에서 단축칸 그림도 맞을 때만 누를 곳을 준다.
     * 꺼져 있는 캐릭터에는 게임 화면이 없어 누를 곳도 없다. [pictures]와 결과의 x, y는 절반 크기 화면 기준.
     */
    fun cards(names: List<Rect>, pictures: List<RejoinCard>, density: Double, width: Int): List<RejoinCard> = names.map { n ->
        val x = n.left / 2; val y = n.centerY() / 2
        val under = pictures.filter { c ->
            val gap = (c.y - c.width * 0.375 - y) / (density / 2)
            c.score >= 0.85 && gap in 15.0..70.0 && abs(c.x - x) <= c.width * 0.75
        }.maxByOrNull { it.score }
        RejoinCard(1.0, x, y, width, under?.hit, named = true)
    }
}

/** 화면을 채운 퍼플 창들의 맨 위 노드. 그림 틀까지 보이도록 읽는 동안만 옵션을 켬 */
internal fun <T> TapService.purpleRoots(use: (List<AccessibilityNodeInfo>) -> T): T {
    val info = serviceInfo
    val all = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
    val had = info != null && info.flags and all != 0
    if (info != null && !had) { info.flags = info.flags or all; serviceInfo = info }
    try {
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val scr = Util.screenSize(this); val b = Rect()
        // 다른 화면 위에 작게 뜬 게임(PIP)은 빼고 화면을 채운 창만
        return use(windows.filter { it.getBoundsInScreen(b); b.width() >= scr.x * 0.9f && b.height() >= scr.y * 0.9f }
            .mapNotNull { it.root }.filter { it.packageName?.startsWith("com.ncsoft.") == true })
    } finally {
        if (info != null && !had) { info.flags = info.flags and all.inv(); serviceInfo = info }
    }
}
