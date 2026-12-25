package com.devdooooo.hunt

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Rect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

class RejoinPlan {
    data class Hit(val x: Float, val y: Float)

    data class Look(
        val game: Boolean = false,
        val pip: Boolean = false,
        val popup: Hit? = null,
        val use: Hit? = null,
        val card: Hit? = null,
        val list: Boolean = false
    )

    enum class Act { BIG, OK, USE, CARD, SCROLL, WAIT, DONE, FAIL }

    private val last = mutableMapOf<Act, Long>()
    private var gameSince = -1L
    private var gameCount = 0
    private var emptySince = -1L
    private var cardUntil = -1L

    var scrollCount = 0
        private set

    fun interrupted() {
        gameSince = -1L
        gameCount = 0
        emptySince = -1L
    }

    private fun press(act: Act, t: Long): Act {
        val previous = last[act]
        if (previous != null && t - previous < 3_000L) return Act.WAIT
        last[act] = t
        if (act == Act.CARD) cardUntil = t + 8_000L
        return act
    }

    // t는 퍼플을 벗어난 시간을 뺀 경과 시간
    fun next(look: Look, t: Long): Act {
        if (t >= 150_000L) return Act.FAIL

        val game = look.game && !look.pip && look.popup == null &&
            look.use == null && look.card == null && !look.list

        if (game) {
            if (gameSince < 0L) gameSince = t
            gameCount++
            emptySince = -1L
            if (gameCount >= 3 && t - gameSince >= 2_000L) return Act.DONE
        } else {
            gameSince = -1L
            gameCount = 0
        }

        if (look.pip || look.popup != null || look.use != null || look.card != null) {
            emptySince = -1L
        }

        if (t < 60_000L) {
            return if (look.pip) press(Act.BIG, t) else Act.WAIT
        }

        if (t < cardUntil) {
            return if (!look.pip && look.popup != null) press(Act.OK, t) else Act.WAIT
        }

        if (look.pip) return press(Act.BIG, t)
        if (look.popup != null) return press(Act.OK, t)
        if (look.use != null) return press(Act.USE, t)
        if (look.card != null) return press(Act.CARD, t)
        if (game) return Act.WAIT

        if (!look.list) {
            emptySince = -1L
            return Act.WAIT
        }

        if (emptySince < 0L) emptySince = t
        if (scrollCount >= 6 || t - emptySince < 5_000L) return Act.WAIT

        emptySince = t
        scrollCount++
        return Act.SCROLL
    }
}

class RejoinLimit {
    private val attempts = java.util.ArrayDeque<Long>()

    @Synchronized
    fun take(t: Long): Boolean {
        while (attempts.isNotEmpty() && t - attempts.first >= 1_800_000L) {
            attempts.removeFirst()
        }
        if (attempts.size >= 5) return false
        attempts.addLast(t)
        return true
    }
}

object RejoinEye {
    private const val MIN_SCORE = 0.85
    private val scales = doubleArrayOf(1.0, 0.9, 0.95, 1.05, 1.1)
    private val baseScale = doubleArrayOf(1.0)

    private data class Match(
        val score: Double,
        val x: Double,
        val y: Double,
        val w: Int,
        val h: Int
    ) {
        fun hit(divisor: Double, dx: Int = 0, dy: Int = 0) =
            RejoinPlan.Hit(
                ((x + w / 2.0) / divisor + dx).toFloat(),
                ((y + h / 2.0) / divisor + dy).toFloat()
            )
    }

    private data class Card(
        val score: Double,
        val x: Double,
        val y: Double,
        val w: Int,
        val h: Int,
        val preview: Double
    )

    private inline fun <T> Mat.releasing(block: (Mat) -> T): T {
        try {
            return block(this)
        } finally {
            release()
        }
    }

    private fun gray(ctx: Context): Mat? {
        Vision.init(ctx)
        return Mat().releasing { rgba ->
            synchronized(CaptureService.lock) {
                val bmp = CaptureService.bmp ?: return null
                val width = CaptureService.bmpW
                if (bmp.isRecycled || width <= 0 || width > bmp.width) return null
                Utils.bitmapToMat(bmp, rgba)
                val result = Mat()
                try {
                    rgba.submat(0, rgba.rows(), 0, width).releasing {
                        Imgproc.cvtColor(it, result, Imgproc.COLOR_RGBA2GRAY)
                    }
                    result
                } catch (e: Throwable) {
                    result.release()
                    throw e
                }
            }
        }
    }

    private fun template(ctx: Context, name: String): Mat? {
        val bmp = ctx.assets.open("tpl/$name.png").use {
            BitmapFactory.decodeStream(it)
        } ?: return null
        try {
            return Mat().releasing { rgba ->
                Utils.bitmapToMat(bmp, rgba)
                val result = Mat()
                try {
                    Imgproc.cvtColor(rgba, result, Imgproc.COLOR_RGBA2GRAY)
                    result
                } catch (e: Throwable) {
                    result.release()
                    throw e
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    private inline fun <T> resized(
        source: Mat,
        width: Int,
        height: Int,
        block: (Mat) -> T
    ): T = Mat().releasing { dst ->
        val method = if (width < source.cols()) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR
        Imgproc.resize(source, dst, Size(width.toDouble(), height.toDouble()), 0.0, 0.0, method)
        block(dst)
    }

    private fun find(
        ctx: Context,
        screen: Mat,
        name: String,
        divisor: Double,
        full: Boolean = true
    ): Match? {
        val original = template(ctx, name) ?: return null
        return original.releasing { tpl ->
            val base = Util.densityDpi(ctx) / 320.0 * divisor
            var best: Match? = null
            Mat().releasing { result ->
                for (scale in (if (full) scales else baseScale)) {
                    val w = (tpl.cols() * base * scale).roundToInt()
                    val h = (tpl.rows() * base * scale).roundToInt()
                    if (w !in 2..screen.cols() || h !in 2..screen.rows()) continue
                    resized(tpl, w, h) { target ->
                        Imgproc.matchTemplate(screen, target, result, Imgproc.TM_CCOEFF_NORMED)
                        val peak = Core.minMaxLoc(result)
                        if (peak.maxVal >= MIN_SCORE && peak.maxVal > (best?.score ?: -1.0)) {
                            best = Match(peak.maxVal, peak.maxLoc.x, peak.maxLoc.y, w, h)
                        }
                    }
                }
            }
            best
        }
    }

    private fun popup(ctx: Context, screen: Mat, full: Boolean): RejoinPlan.Hit? {
        val text = find(ctx, screen, "DEV_TXT", 0.5, full) ?: return null
        val ok = find(ctx, screen, "DEV_OK", 0.5, full) ?: return null
        if (ok.y + ok.h / 2.0 <= text.y + text.h / 2.0) return null
        return ok.hit(0.5)
    }

    fun popup(ctx: Context, full: Boolean): RejoinPlan.Hit? {
        val frame = gray(ctx) ?: return null
        return frame.releasing {
            resized(it, it.cols() / 2, it.rows() / 2) { half ->
                popup(ctx, half, full)
            }
        }
    }

    fun slots(ctx: Context): Mat? {
        val frame = gray(ctx) ?: return null
        return frame.releasing {
            if (it.cols() <= it.rows()) return null
            val m = Layout.of(it.cols(), it.rows())
            val gw = 1440.0 * m.s
            val gh = 1080.0 * m.s
            val x1 = (m.gx + gw * 0.792).roundToInt()
            val x2 = (m.gx + gw * 0.986).roundToInt()
            val y1 = (m.gy + gh * 0.796).roundToInt()
            val y2 = (m.gy + gh * 0.944).roundToInt()
            if (x1 < 0 || y1 < 0 || x2 > it.cols() || y2 > it.rows()) return null
            if (x2 <= x1 || y2 <= y1) return null
            it.submat(y1, y2, x1, x2).releasing { part -> part.clone() }
        }
    }

    fun big(ctx: Context, box: Rect): RejoinPlan.Hit? {
        val frame = gray(ctx) ?: return null
        return frame.releasing {
            val area = Rect(box)
            if (!area.intersect(0, 0, it.cols(), it.rows())) return null
            it.submat(area.top, area.bottom, area.left, area.right).releasing { part ->
                find(ctx, part, "PIP_BIG", 1.0)?.hit(1.0, area.left, area.top)
            }
        }
    }

    private suspend fun bestCard(
        ctx: Context,
        screen: Mat,
        slots: Mat,
        exclude: Card?
    ): Card? {
        val density = Util.densityDpi(ctx) / 160.0
        var best: Card? = null
        val coroutine = currentCoroutineContext()
        Mat().releasing { result ->
            for (dp in 220..400 step 4) {
                coroutine.ensureActive()
                val preview = dp * density / 2.0
                val w = (preview * 0.194).roundToInt()
                val h = (preview * 0.75 * 0.148).roundToInt()
                if (w !in 2..screen.cols() || h !in 2..screen.rows()) continue
                resized(slots, w, h) { target ->
                    Imgproc.matchTemplate(screen, target, result, Imgproc.TM_CCOEFF_NORMED)
                    if (exclude != null) {
                        // 모든 배율에서 같은 단축칸을 제외
                        val cx = exclude.x + (exclude.w - w) / 2.0
                        val cy = exclude.y + (exclude.h - h) / 2.0
                        val x1 = (cx - exclude.w / 2.0).roundToInt().coerceIn(0, result.cols())
                        val x2 = ((cx + exclude.w / 2.0).roundToInt() + 1).coerceIn(0, result.cols())
                        val y1 = (cy - exclude.h / 2.0).roundToInt().coerceIn(0, result.rows())
                        val y2 = ((cy + exclude.h / 2.0).roundToInt() + 1).coerceIn(0, result.rows())
                        if (x2 > x1 && y2 > y1) {
                            result.submat(y1, y2, x1, x2).releasing {
                                it.setTo(Scalar(-1.0))
                            }
                        }
                    }
                    val peak = Core.minMaxLoc(result)
                    if (peak.maxVal > (best?.score ?: -1.0)) {
                        best = Card(peak.maxVal, peak.maxLoc.x, peak.maxLoc.y, w, h, preview)
                    }
                }
            }
        }
        return best
    }

    private suspend fun card(ctx: Context, screen: Mat, slots: Mat): RejoinPlan.Hit? {
        val best = bestCard(ctx, screen, slots, null) ?: return null
        if (best.score < MIN_SCORE) return null
        val second = bestCard(ctx, screen, slots, best)
        if (second != null && best.score - second.score < 0.15) return null

        val x = best.x - (0.792 - 0.5) * best.preview
        val y = best.y - (0.796 - 0.5) * best.preview * 0.75
        if (x < 0.0 || y < 0.0 || x >= screen.cols() || y >= screen.rows()) return null
        return RejoinPlan.Hit((x * 2).toFloat(), (y * 2).toFloat())
    }

    suspend fun look(
        ctx: Context,
        slots: Mat?,
        searchList: Boolean,
        listExpected: Boolean
    ): RejoinPlan.Look {
        val frame = gray(ctx) ?: return RejoinPlan.Look()
        return frame.releasing {
            resized(it, it.cols() / 2, it.rows() / 2) { half ->
                val ok = popup(ctx, half, full = true)
                if (ok != null) return RejoinPlan.Look(popup = ok)

                val reading = CaptureService.reading
                val game = reading != null && reading.zone != Zone.UNKNOWN &&
                    reading.hp > 3 && CaptureService.idleMs() <= 3_000L &&
                    it.cols() > it.rows()

                if (!searchList) return RejoinPlan.Look(game = game)

                currentCoroutineContext().ensureActive()
                val use = find(ctx, half, "DEV_USE", 0.5)?.hit(0.5)
                if (use != null) return RejoinPlan.Look(use = use)
                if (game) return RejoinPlan.Look(game = true)

                val hit = slots?.let { part -> card(ctx, half, part) }
                RejoinPlan.Look(card = hit, list = listExpected || hit != null)
            }
        }
    }
}
