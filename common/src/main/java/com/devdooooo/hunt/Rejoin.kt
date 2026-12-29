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
        val list: Boolean = false,
        val page: RejoinPage? = null
    )

    enum class Act { BIG, OK, USE, CARD, SCROLL, WAIT, DONE, FAIL }

    private val last = mutableMapOf<Act, Long>()
    private var gameSince = -1L
    private var gameCount = 0
    private var scan = RejoinScan()
    val direction get() = scan.direction
    var chosen: Hit? = null
        private set
    private var cardUntil = -1L
    private var rescans = 0

    var scrollCount = 0
        private set

    fun interrupted() {
        gameSince = -1L
        gameCount = 0
        scan = RejoinScan()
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
            look.use == null && !look.list

        if (game) {
            if (gameSince < 0L) gameSince = t
            gameCount++
            scan = RejoinScan()
            if (gameCount >= 3 && t - gameSince >= 2_000L) return Act.DONE
        } else {
            gameSince = -1L
            gameCount = 0
        }

        if (look.pip || look.popup != null || look.use != null) {
            scan = RejoinScan()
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
        if (game) return Act.WAIT

        val page = look.page ?: return Act.WAIT
        val card = try {
            scan.visit(page)
        } catch (e: Stop) {
            DLog.i("재접속 후보 ${scan.count}개 최고 ${scan.score} · ${e.msg}")
            // 카드 그림이 늦게 바뀌는 중일 수 있어 처음부터 다시 센다. 전체 제한 시간은 그대로다.
            if (e.msg !in RejoinCheck.RETRY || ++rescans > 3) throw e
            scan = RejoinScan()
            scan.visit(page)
        }
        if (card == null) {
            scrollCount++
            return Act.SCROLL
        }
        DLog.i("재접속 후보 ${scan.count}개 선택 점수 ${card.score}")
        chosen = card.hit
        scan = RejoinScan()
        return press(Act.CARD, t)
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


    private inline fun <T> frame(ctx: Context, read: (Mat) -> T): T? {
        if (!Vision.init(ctx)) return null
        return Mat().releasing { rgba ->
            val width = synchronized(CaptureService.lock) {
                val bmp = CaptureService.bmp ?: return null
                val width = CaptureService.bmpW
                if (bmp.isRecycled || width <= 0 || width > bmp.width) return null
                Utils.bitmapToMat(bmp, rgba)
                width
            }
            rgba.submat(0, rgba.rows(), 0, width).releasing { read(it) }
        }
    }

    private fun gray(ctx: Context): Mat? = frame(ctx) { rgba ->
        Mat().producing { Imgproc.cvtColor(rgba, it, Imgproc.COLOR_RGBA2GRAY) }
    }

    // 안내창, 글자와 단축칸을 같은 캡처에서 판독한다.
    fun character(ctx: Context, reference: Mat? = null): Pair<Report.Exp, Double?>? = frame(ctx) { rgba ->
        val exp = Vision.rejoinExp(ctx, rgba) ?: return@frame null
        Mat().releasing { gray ->
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            val dialog = resized(gray, gray.cols() / 2, gray.rows() / 2) { popup(ctx, it, true) }
            if (dialog != null) return@frame null
            exp to reference?.let { similarity(gray, it) }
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
        return frame.releasing { cropSlots(it) }
    }

    private fun cropSlots(it: Mat): Mat? {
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
        return it.submat(y1, y2, x1, x2).releasing { part -> part.clone() }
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

    private fun similarity(gray: Mat, slots: Mat): Double? {
        val current = cropSlots(gray) ?: return null
        return current.releasing { part ->
            resized(part, slots.cols(), slots.rows()) { large ->
                Mat().releasing { result ->
                    Imgproc.matchTemplate(large, slots, result, Imgproc.TM_CCOEFF_NORMED)
                    Core.minMaxLoc(result).maxVal
                }
            }
        }
    }

    private suspend fun page(ctx: Context, full: Mat, screen: Mat, slots: Mat, name: String): RejoinPage {
        val density = Util.densityDpi(ctx) / 160.0
        val cards = mutableListOf<RejoinCard>()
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
                    while (true) {
                        coroutine.ensureActive()
                        val peak = Core.minMaxLoc(result)
                        // 0.70 미만은 합격점과 항상 0.15 이상 차이 난다.
                        if (peak.maxVal < 0.70) break
                        val x = peak.maxLoc.x.toInt()
                        val y = peak.maxLoc.y.toInt()
                        val card = RejoinCard(peak.maxVal,
                            (x - 0.292 * preview).roundToInt(),
                            (y - 0.296 * preview * 0.75).roundToInt(), preview.roundToInt())
                        val i = cards.indexOfFirst { it.same(card) }
                        if (i < 0) cards.add(card)
                        else if (cards[i].score < card.score) cards[i] = card
                        val y1 = maxOf(0, y - h / 2)
                        val y2 = minOf(result.rows(), y + h / 2 + 1)
                        val x1 = maxOf(0, x - w / 2)
                        val x2 = minOf(result.cols(), x + w / 2 + 1)
                        result.submat(y1, y2, x1, x2).releasing { it.setTo(Scalar(-1.0)) }
                    }
                }
            }
        }
        if (name.isEmpty()) return RejoinPage(rows(screen), cards, screen.cols(), screen.rows())
        coroutine.ensureActive()
        val names = RejoinName.spots(full, RejoinName.inks(ctx, name), (7 * density).roundToInt())
        return RejoinPage(rows(screen), RejoinName.cards(names, cards, density, screen.rows() / 2),
            screen.cols(), screen.rows(), named = true)
    }

    private fun rows(screen: Mat): ByteArray {
        val top = screen.rows() / 6
        val bottom = screen.rows() * 9 / 10
        val left = screen.cols() / 12
        val right = screen.cols() * 11 / 12
        return screen.submat(top, bottom, left, right).releasing { area ->
            resized(area, RejoinPage.WIDTH, area.rows()) { small ->
                ByteArray(small.rows() * small.cols()).also { small.get(0, 0, it) }
            }
        }
    }

    suspend fun look(
        ctx: Context,
        slots: Mat?,
        searchList: Boolean,
        listExpected: Boolean,
        name: String = ""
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

                if (slots == null) return RejoinPlan.Look()
                val page = page(ctx, it, half, slots, name)
                if (!listExpected && page.cards.isEmpty()) return RejoinPlan.Look()
                return RejoinPlan.Look(list = true, page = page)
            }
        }
    }
}
