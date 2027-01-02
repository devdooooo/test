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

data class Hit(val x: Float, val y: Float, val score: Double,
               val left: Float = x, val top: Float = y, val w: Float = 0f, val h: Float = 0f)

// ---------- 일그러짐 누를 자리 고르기 (몬스터·캐릭터에 가린 곳 빼고) ----------
/** 누를 자리 (실제 화면 좌표). free = 가장자리·가림에서 떨어진 거리(기준 px), vis = 눌리는 네모 중 보이는 비율 */
data class PortalPick(val x: Float, val y: Float, val free: Float, val vis: Float, val cx: Float, val cy: Float)

/**
 * 이미지로 찾기 (OpenCV 템플릿 매칭, 흑백).
 * 화면을 가로 2340 기준으로 줄여서 비교 → 퍼플 화면 비율이 같으면 글자·버튼 크기가 템플릿과 같음.
 * 기본 템플릿은 실제 퍼플 녹화에서 잘라 assets/tpl 에 넣었고,
 * 위치 편집의 '이미지 등록'으로 내 화면에서 새로 잘라 저장하면 그걸 먼저 씀 (files/tpl).
 * 두 앱이 같이 쓰는 부분. 앱 전용 이미지·판독은 앱 폴더의 Vision.kt 에 있음.
 */
abstract class VisionBase {
    protected val BASE_W = 2340

    /** 빈 칸을 판정할 때 네 변에서 제외할 픽셀 수 */
    protected open val slotEdge = 0

    /** 템플릿별 설정: 찾을 영역(2340 기준), 기준 일치율, 누를 곳(템플릿 안 좌표, null = 가운데), 맨 위 것 고르기 */
    protected class Spec(val roi: IntArray?, val thr: Double, val tx: Int? = null, val ty: Int? = null, val topmost: Boolean = false,
        /** 사냥 중에 이 자리만 잘라 둔 것이 있으면 그것에서 찾음 ([roi]와 같은 자리) */
        val cut: Cuts.Area? = null)

    protected val DIALOG = intArrayOf(430, 0, 1030, 720)     // 왼쪽 대화창·목록
    protected val GAME = intArrayOf(440, 0, 1900, 850)       // 게임 화면

    /** 두 앱이 같이 쓰는 이미지. 앱 전용 이미지는 앱 Vision 의 init 에서 더함 */
    protected val SPECS = HashMap<String, Spec>().apply {
        put("ROW_MEAT", Spec(DIALOG, 0.88))                            // 비우스 구매 목록 '고기' 줄
        put("INV_MEAT", Spec(intArrayOf(1540, 30, 1836, 614), 0.84))   // 가방 안 고기 그림
        put("BOOKMARK", Spec(DIALOG, 0.85))
        put("OPT_LAND", Spec(DIALOG, 0.85, topmost = true))   // 같은 줄이 2개 → 위의 것
        put("OPT_ABYSS", Spec(DIALOG, 0.92))                  // '버림받은 자들의 땅:심연' (땅 줄과 0.85 안팎으로 구분)
        put("OPT_STEP", Spec(DIALOG, 0.85))
        put("TALK_INN", Spec(DIALOG, 0.85, tx = 27, ty = 66)) // [말하는 섬] 묶음 → 그 아래 '여관'
        put("RENT", Spec(DIALOG, 0.85))
        put("ENTER_ROOM", Spec(DIALOG, 0.85))
        put("ALREADY", Spec(DIALOG, 0.85))
        // 축순 구매 (트리아 중앙 시장 상점 검색 → 개인 상점)
        put("TALK_TRIA", Spec(DIALOG, 0.88))                                   // 두루마리 목록 '[트리아] 중앙 시장'
        put("SHOP_SEARCH", Spec(DIALOG, 0.85))                                 // '사고 싶은 아이템을 입력하세요.'
        put("SUG_SCROLL", Spec(intArrayOf(430, 92, 800, 200), 0.88))           // 검색어 아래 목록의 '순간이동 주문서'
        put("FILT_BLESS", Spec(DIALOG, 0.88, tx = 97, ty = 16))                 // '축복전체 ▾' → 글자가 아니라 ▾ 화살표를 눌러야 펼쳐짐
        put("FILT_OPT", Spec(intArrayOf(430, 140, 800, 260), 0.90))            // 펼친 목록의 '축복'
        put("RES_ROW", Spec(intArrayOf(430, 130, 800, 660), 0.93, topmost = true))   // 검색 결과 첫 줄(축순 그림 + 이름, 가장 싼 것)
        put("YES_NO", Spec(intArrayOf(1100, 940, 1700, 1075), 0.88, tx = 36, ty = 12))  // 아래 채팅줄 'Yes/ No' → Yes
        put("SHOP_ROW", Spec(DIALOG, 0.93, tx = 67, ty = 28, topmost = true))  // 상점 창의 축순 줄: 그림 + '순간이동 주문서' (뒤 [수량] 숫자는 빼고)
        put("BUY_BTN", Spec(intArrayOf(430, 560, 1000, 700), 0.88, tx = 38, ty = 15)) // 'Buy'
        put("SCROLL_ICON", Spec(DIALOG, 0.90))
        // 장비 세트 아이콘 (오른쪽 아래 단축 칸) — 1 = 지능, 2 = 엠틱. 두 개 점수를 비교해서 높은 쪽
        put("EQUIP1", Spec(intArrayOf(1450, 820, 1900, 1080), 0.82))
        put("EQUIP2", Spec(intArrayOf(1450, 820, 1900, 1080), 0.82))                                // 축순 그림만 (한 번 더 확인)
        put("BUY_OK", Spec(intArrayOf(450, 900, 1700, 1080), 0.88))            // '개인 상점: 구매에 성공하였습니다.'
        put("QTY_OK", Spec(DIALOG, 0.80, tx = 30, ty = 16))  // 열쇠 개수 창 아래 OK·CANCEL 줄 → OK
        put("RENTED", Spec(DIALOG, 0.85))                     // '대여 기간은 4시간이며' (대여 완료)
        put("PORTAL", Spec(GAME, 0.72))
        put("PORTAL2", Spec(GAME, 0.72))
        put("PORTAL_TITLE", Spec(DIALOG, 0.85))               // 대화창 제목 '공간의 일그러짐' (열렸는지 확인)
        put("INNKEEPER", Spec(GAME, 0.78))
        // 날빠 판매 : 말하는 두루마리 '[오렌] 텔레포터' → 잡화상 비우스 → Sell
        put("TALK_TOWN", Spec(DIALOG, 0.88))                                   // 두루마리 즐겨찾기 '[오렌] 텔레포터'
        put("BIUS_BUY", Spec(DIALOG, 0.85))                                    // 비우스 대화창 'Buy'
        put("ROW_TP", Spec(DIALOG, 0.90))                                      // 구매 목록 '순간이동 주문서' 줄
        put("ROW_CRET", Spec(DIALOG, 0.92))                                    // 구매 목록 '혈맹 귀환 주문서' 줄
        put("ROW_RET", Spec(DIALOG, 0.95))                                     // 구매 목록 '귀환 주문서' 줄 (혈맹 귀환과 구분)
        put("ARROW_BUY_OK", Spec(intArrayOf(700, 560, 1030, 700), 0.80))       // 구매 목록 아래 'Buy'
        put("SELL_BTN", Spec(DIALOG, 0.85))                                    // 대화창 'Sell'
        put("SELL_ROW", Spec(DIALOG, 0.88))                                    // 판매 목록 '날이 빠진 무기' 줄
        put("SELL_ROW2", Spec(DIALOG, 0.88))                                   // 판매 목록 '마물의 기운' 줄
        put("SELL_OK", Spec(intArrayOf(700, 560, 1030, 700), 0.80))            // 판매 목록 아래 'Sell'
        // PC방 던전 안내인 '오라클' (말하는 섬 여관 앞)
        put("ORA_NPC", Spec(GAME, 0.85, tx = 103, ty = 62))   // 이름표 '[PC방 던전 안내인]' → 그 아래 캐릭터를 누름
        put("ORA_TITLE", Spec(DIALOG, 0.88))                  // 대화창 제목 '오라클:'
        put("ORA_LAND", Spec(DIALOG, 0.88))                   // '버림받은 자들의 땅 [Lv30~49]'
        put("ORA_ABYSS", Spec(DIALOG, 0.90))                  // '버림받은 자들의 땅:심연' (땅 줄과 0.80 정도라 구분됨)
        put("ORA_SHADOW", Spec(DIALOG, 0.90))                 // '그림자 신전 [Lv40~59]'
        put("ORA_SHADOW_ABYSS", Spec(DIALOG, 0.90))           // '그림자 신전:심연'
        put("ORA_FLOOR_ASK", Spec(DIALOG, 0.80))              // 층 선택 창 '이동할 층을 선택해 주세요.' (목록 창에선 0.55 이하)
        put("ORA_FLOOR_ROW", Spec(DIALOG, 0.82))              // 층 줄의 '그림자 신전' (1층·2층 두 줄 다 맞음)
        put("ORA_FL1", Spec(DIALOG, 0.60))                    // 줄 끝 '1층' / '2층' — 서로 0.84 까지 맞으므로 같은 줄에서 둘을 비교만 함
        put("ORA_FL2", Spec(DIALOG, 0.60))
        // 안내는 왼쪽(x 704)부터 시작. '이름: '이 붙는 사람 채팅은 다 들어오지 않게 폭을 좁힘
        put("PC_ONLY", Spec(intArrayOf(690, 870, 992, 1078), 0.70))
        put("SHADOW_HDR", Spec(DIALOG, 0.72))                 // 일그러짐 대화의 흰 제목 '그림자 신전' (오라클 글자에서 잘라냄)
        // 리스타트 창 (죽었을 때, 살아서 게임 종료를 눌러도 같은 창). 예전 녹화 23개에서 최고 0.53, Restart·Quit·Cancel 서로 0.47 이하
        put("MENU_RESTART", Spec(GAME, 0.80, cut = Cuts.MENU))
        put("MENU_CANCEL", Spec(GAME, 0.80, cut = Cuts.MENU))
        Key.BUTTONS.forEach { put(it.tpl!!, Spec(null, 0.90)) }
    }

    /** 마지막 찾기 결과 (디버그 기록용): 이름 → "최고 일치율 @ 위치" */
    val last = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile protected var ready = false
    protected val tpls = HashMap<String, Mat>()

    @Synchronized fun init(ctx: Context): Boolean {
        if (ready) return true
        if (!OpenCVLoader.initLocal()) return false
        ready = true
        return true
    }

    protected fun userFile(ctx: Context, name: String) = File(File(ctx.filesDir, "tpl").apply { mkdirs() }, "$name.png")
    fun hasUser(ctx: Context, name: String) = userFile(ctx, name).exists()
    @Synchronized fun clearUser(ctx: Context, name: String) { userFile(ctx, name).delete(); tpls.remove(name)?.release() }

    @Synchronized protected fun tpl(ctx: Context, name: String): Mat? {
        tpls[name]?.let { return it }
        val uf = userFile(ctx, name)
        val m: Mat? = if (uf.exists()) {
            Imgcodecs.imread(uf.absolutePath, Imgcodecs.IMREAD_GRAYSCALE).let {
                if (it.empty()) { it.release(); null } else it
            }
        } else runCatching {
            decodedMat(ctx, "tpl/$name.png", Imgproc.COLOR_RGBA2GRAY)
        }.getOrNull()
        if (m != null) tpls[name] = m
        return m
    }

    @Volatile
    var keyScale = 0.0
        private set

    private val keyRatios = doubleArrayOf(1.0, 0.95, 0.9, 0.85, 0.8, 1.05, 1.1)

    /** 다른 스레드가 다음 화면을 잡아도 쓸 수 있는 복사본 */
    @Synchronized
    private fun grabCopy(): Pair<Mat, Layout.M>? {
        val (f, m) = grab() ?: return null
        return f.clone() to m
    }

    /** 찾는 동안 등록 이미지가 바뀌어도 안전하게 사용 */
    @Synchronized
    private fun keyTplCopy(ctx: Context, k: Key): Mat? =
        k.tpl?.let { tpl(ctx, it)?.clone() }

    private data class KeyMatch(
        val score: Double,
        val x: Double,
        val y: Double,
        val scale: Double
    )

    /** 한 배율에서 가장 잘 맞는 자리 */
    private fun matchKey(f: Mat, t: Mat, sc: Double, alive: () -> Boolean): KeyMatch? {
        if (!alive() || !sc.isFinite() || sc <= 0.0) return null
        if (t.cols() * sc < 1.0 || t.rows() * sc < 1.0) return null
        val tt = if (sc == 1.0) t else Mat()
        val res = Mat()
        try {
            if (tt !== t) {
                Imgproc.resize(t, tt, org.opencv.core.Size(), sc, sc,
                    if (sc < 1.0) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
            }
            if (tt.cols() > f.cols() || tt.rows() > f.rows() || !alive()) return null
            Imgproc.matchTemplate(f, tt, res, Imgproc.TM_CCOEFF_NORMED)
            if (!alive()) return null
            val mm = org.opencv.core.Core.minMaxLoc(res)
            return KeyMatch(
                mm.maxVal,
                mm.maxLoc.x + tt.cols() / 2.0,
                mm.maxLoc.y + tt.rows() / 2.0,
                sc
            )
        } finally {
            res.release()
            if (tt !== t) tt.release()
        }
    }

    private fun bestKey(f: Mat, t: Mat, scale: Double, alive: () -> Boolean): KeyMatch? {
        var best: KeyMatch? = null
        for (ratio in keyRatios) {
            if (!alive()) return null
            val hit = matchKey(f, t, scale * ratio, alive) ?: continue
            if (best == null || hit.score > best.score) best = hit
        }
        return best
    }

    /** 이미 찾은 퍼플 배율에서 가방처럼 필요할 때만 쓰는 키 하나를 찾는다. */
    @Synchronized
    protected fun extraKey(ctx: Context, name: String, scale: Double): Hit? {
        if (!init(ctx)) return null
        val t = tpl(ctx, name) ?: return null
        val (f, m) = grab() ?: return null
        val found = bestKey(f, t, scale.takeIf { it > 0 } ?: 1.0) { true } ?: return null
        if (found.score < 0.86) return null
        return Hit(m.x(found.x.toFloat()), m.y(found.y.toFloat()), found.score)
    }

    /** 퍼플 버튼 전체 찾기 */
    fun locateKeys(ctx: Context, alive: () -> Boolean = { true }): Map<Key, Hit> {
        keyScale = 0.0
        if (!alive() || !init(ctx)) return emptyMap()
        val (f, m) = grabCopy() ?: return emptyMap()
        val templates = LinkedHashMap<Key, Mat>()
        try {
            for (k in Key.BUTTONS) {
                if (!alive()) return emptyMap()
                keyTplCopy(ctx, k)?.let { templates[k] = it }
            }
            val probe = listOf(Key.F1, Key.F5, Key.F9, Key.F11).mapNotNull { templates[it] }
            var bestSc = 1.0
            var bestAvg = -1.0

            fun tryScale(sc: Double) {
                var sum = 0.0
                var count = 0
                for (t in probe) {
                    if (!alive()) return
                    val hit = matchKey(f, t, sc, alive) ?: continue
                    sum += hit.score
                    count++
                }
                if (count == 0) return
                val avg = sum / count
                if (avg > bestAvg) {
                    bestAvg = avg
                    bestSc = sc
                }
            }

            var sc = 0.3
            while (sc <= 1.4001) {
                if (!alive()) return emptyMap()
                tryScale(sc)
                sc += 0.1
            }
            val c0 = bestSc
            for (d in doubleArrayOf(-0.05, 0.05)) {
                if (!alive()) return emptyMap()
                tryScale(c0 + d)
            }
            if (!alive()) return emptyMap()
            last["KEYSCALE"] = "%.2f (%.2f)".format(bestSc, bestAvg)

            val all = ArrayList<Pair<Key, Hit>>()
            for ((k, t) in templates) {
                if (!alive()) return emptyMap()
                val best = bestKey(f, t, bestSc, alive) ?: continue
                k.tpl?.let { last[it] = "%.2f".format(best.score) }
                if (best.score < k.minScore) continue
                all.add(k to Hit(m.x(best.x.toFloat()), m.y(best.y.toFloat()), best.score))
            }

            val out = LinkedHashMap<Key, Hit>()
            val near = 30 * bestSc * m.s
            for ((k, h) in all.sortedByDescending { it.second.score }) {
                if (!alive()) return emptyMap()
                if (out.values.none {
                    kotlin.math.abs(it.x - h.x) < near && kotlin.math.abs(it.y - h.y) < near
                }) out[k] = h
            }
            if (!alive()) return emptyMap()
            keyScale = if (bestAvg >= 0.0) bestSc else 0.0
            return out
        } finally {
            templates.values.forEach { it.release() }
            f.release()
        }
    }

    /** 저장된 화면 좌표 둘레만 확인 */
    fun checkKeys(
        ctx: Context,
        saved: Map<Key, Pair<Float, Float>>,
        scale: Double,
        alive: () -> Boolean = { true }
    ): Map<Key, Hit> {
        if (saved.isEmpty() || !scale.isFinite() || scale <= 0.0) return emptyMap()
        if (!alive() || !init(ctx)) return emptyMap()
        val (f, m) = grabCopy() ?: return emptyMap()
        val templates = LinkedHashMap<Key, Mat>()
        try {
            for (k in Key.BUTTONS) {
                if (!alive()) return emptyMap()
                keyTplCopy(ctx, k)?.let { templates[k] = it }
            }
            val out = LinkedHashMap<Key, Hit>()
            for ((k, pos) in saved) {
                if (!alive()) return emptyMap()
                val t = templates[k] ?: continue
                val cx = m.cx(pos.first).toDouble()
                val cy = m.cy(pos.second).toDouble()
                val dx = t.cols() * scale * 1.1 / 2.0 + 12.0
                val dy = t.rows() * scale * 1.1 / 2.0 + 12.0
                val x0 = kotlin.math.floor(cx - dx).toInt().coerceIn(0, f.cols())
                val y0 = kotlin.math.floor(cy - dy).toInt().coerceIn(0, f.rows())
                val x1 = kotlin.math.ceil(cx + dx).toInt().coerceIn(0, f.cols())
                val y1 = kotlin.math.ceil(cy + dy).toInt().coerceIn(0, f.rows())
                if (x1 <= x0 || y1 <= y0) continue

                Mat(f, Rect(x0, y0, x1 - x0, y1 - y0)).releasing { roi ->
                    val best = bestKey(roi, t, scale, alive) ?: return@releasing
                    k.tpl?.let { last[it] = "%.2f".format(best.score) }
                    if (best.score < k.minScore) return@releasing

                    // F1과 F11처럼 비슷한 버튼 구별
                    var otherWins = false
                    for ((other, ot) in templates) {
                        if (!alive()) return emptyMap()
                        if (other == k) continue
                        val rival = matchKey(roi, ot, best.scale, alive) ?: continue
                        if (rival.score > best.score + 0.02) {
                            otherWins = true
                            break
                        }
                    }
                    if (!otherWins) {
                        out[k] = Hit(
                            m.x((x0 + best.x).toFloat()),
                            m.y((y0 + best.y).toFloat()),
                            best.score
                        )
                    }
                }
            }
            return if (alive()) out else emptyMap()
        } finally {
            templates.values.forEach { it.release() }
            f.release()
        }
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

    // ---------- 화면 프레임 (기준 좌표 흑백) ----------
    protected var frameSeq = -1L

    protected var frame: Mat? = null
    protected var frameMap = Layout.M(Layout.CGX.toFloat(), 0f, 1f)

    /** 실제 화면 Mat → 기준 좌표(게임 x 450~1890, 높이 1080) Mat. 게임 밖(퍼플 버튼 등)도 같은 배율로 옆에 둠 */
    fun canon(src: Mat, m: Layout.M): Mat {
        val sw = Math.round(src.cols() / m.s).coerceAtLeast(1); val sh = Math.round(src.rows() / m.s).coerceAtLeast(1)
        val sc = if (sw == src.cols() && sh == src.rows()) src else Mat()
        try {
            if (sc !== src) Imgproc.resize(src, sc, Size(sw.toDouble(), sh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            val ox = Math.round(Layout.CGX - m.gx / m.s); val oy = Math.round(-m.gy / m.s)
            val W = maxOf(Layout.CW, ox + sw); val H = maxOf(Layout.CH, oy + sh)
            return Mat.zeros(H, W, src.type()).producing { out ->
                val sx0 = maxOf(0, -ox); val sy0 = maxOf(0, -oy)
                val dx0 = maxOf(0, ox); val dy0 = maxOf(0, oy)
                val cw = minOf(sw - sx0, W - dx0); val ch = minOf(sh - sy0, H - dy0)
                if (cw > 0 && ch > 0) Mat(sc, Rect(sx0, sy0, cw, ch)).releasing { from ->
                    Mat(out, Rect(dx0, dy0, cw, ch)).releasing { to -> from.copyTo(to) }
                }
            }
        } finally {
            if (sc !== src) sc.release()
        }
    }

    /** 최근 화면을 기준 좌표 컬러(RGB)로 (디버프 아이콘처럼 색이 중요한 것). 다 쓰면 release */
    fun colorCanon(ctx: Context): Mat? {
        if (!init(ctx)) return null
        val (img, _) = rgbaCanon() ?: return null
        return img.releasing {
            Mat().producing { rgb -> Imgproc.cvtColor(it, rgb, Imgproc.COLOR_RGBA2RGB) }
        }
    }

    /** 최근 화면을 기준 좌표 RGBA로 + 기준→실제 변환. 다 쓰면 release */
    protected fun rgbaCanon(): Pair<Mat, Layout.M>? {
        return Mat().releasing { rgba ->
            CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
            val w = synchronized(CaptureService.lock) {
                val b = CaptureService.bmp ?: return null
                val width = CaptureService.bmpW
                Utils.bitmapToMat(b, rgba)
                width
            }
            Mat(rgba, Rect(0, 0, minOf(w, rgba.cols()), rgba.rows())).releasing { crop ->
                val lm = Layout.of(crop.cols(), crop.rows())
                canon(crop, lm) to lm
            }
        }
    }

    /**
     * 기준 좌표의 자리들만 컬러(RGB)로. 다 쓰면 release.
     * 한 번 부르면 그 뒤 10초 동안은 새 화면마다 그 자리만 잘라 두므로([Cuts]) 화면 전체를 복사하지 않음
     */
    fun colorAreas(ctx: Context, vararg areas: Cuts.Area): List<Mat>? {
        if (!init(ctx)) return null
        areas.forEach { Cuts.need(it) }
        val cuts = buildingMats { made ->
            areas.map { a -> Cuts.color(a)?.also { made.add(it) } }
        }
        if (null !in cuts) return cuts.filterNotNull()
        cuts.forEach { it?.release() }
        val img = colorCanon(ctx) ?: return null
        return img.releasing {
            buildingMats { made ->
                areas.map { a ->
                    Mat(img, Rect(a.x0, a.y0, a.w, a.h)).releasing { roi ->
                        roi.clone().also { made.add(it) }
                    }
                }
            }
        }
    }

    /** HP 바가 보이는 높이 (기준 좌표). 채팅창 크기에 따라 자리가 달라짐 */
    fun findHpBar(ctx: Context): Int? {
        val m = colorCanon(ctx) ?: return null
        val x0 = 760; val y0 = 636; val w = 120; val h = 330
        val buf = m.releasing {
            val bytes = ByteArray(w * h * 3)
            Mat(m, Rect(x0, y0, w, h)).releasing { roi ->
                roi.clone().releasing { cut -> cut.get(0, 0, bytes) }
            }
            bytes
        }
        return redBarAt { x, y ->
            val o = ((y - y0) * w + (x - x0)) * 3
            ((buf[o].toInt() and 0xff) shl 16) or ((buf[o + 1].toInt() and 0xff) shl 8) or (buf[o + 2].toInt() and 0xff)
        }
    }

    @Synchronized fun bookmarkTop(ctx: Context): Pair<Float, Float>? {
        if (!init(ctx)) return null
        val (frame, map) = grab() ?: return null
        val left = Layout.CGX + 400
        val pixels = ByteArray(66 * 640)
        frame.submat(Rect(left, 0, 66, 640)).releasing { it.get(0, 0, pixels) }
        val x = BookmarkRail.find { col, row -> pixels[row * 66 + col - 400].toInt() and 255 } ?: return null
        return map.x((Layout.CGX + x).toFloat()) to map.y(BookmarkRail.TOP.toFloat())
    }

    /** 기준 좌표 → 실제 화면 좌표 (끌기 등) */
    fun toDev(cx: Float, cy: Float): Pair<Float, Float> = frameMap.let { it.x(cx) to it.y(cy) }

    /** 최근 화면을 기준 좌표 흑백으로 + 기준→실제 변환 */
    @Synchronized protected fun grab(): Pair<Mat, Layout.M>? {
        val rgba: Mat
        val w: Int
        val seq: Long
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val cur = frame
            if (CaptureService.seq == frameSeq && cur != null) return cur to frameMap
            seq = CaptureService.seq
            w = CaptureService.bmpW
            rgba = Mat().producing { Utils.bitmapToMat(b, it) }
        }
        val g = rgba.releasing {
            Mat(rgba, Rect(0, 0, minOf(w, rgba.cols()), rgba.rows())).releasing { crop ->
                Mat().producing { Imgproc.cvtColor(crop, it, Imgproc.COLOR_RGBA2GRAY) }
            }
        }
        return g.releasing {
            val m = Layout.of(g.cols(), g.rows())
            val out = canon(g, m)
            frame?.release()
            frame = out; frameMap = m; frameSeq = seq
            out to m
        }
    }

    /**
     * 장비 세트 아이콘 읽기 — 1 = 지능, 2 = 엠틱. null = 못 읽음.
     * 아이콘 전체(장비 글자·화살표)는 1·2가 거의 같아서 점수 차이가 안 남(실측 0.82 vs 0.80)
     * → 아이콘 자리를 먼저 찾고, 그 안에서 가운데 숫자 부분만 따로 비교 (실측 0.90 vs 0.68).
     */
    @Synchronized fun readEquip(ctx: Context): Triple<Int?, Double, Double>? {
        if (!init(ctx)) return null
        val t1 = tpl(ctx, "EQUIP1") ?: return null
        val t2 = tpl(ctx, "EQUIP2") ?: return null
        val (f, _) = grab() ?: return null
        val r = SPECS["EQUIP1"]?.roi ?: intArrayOf(1450, 820, 1900, 1080)
        val x0 = r[0].coerceIn(0, f.cols() - 1); val y0 = r[1].coerceIn(0, f.rows() - 1)
        val roi = Rect(x0, y0, (r[2] - x0).coerceAtMost(f.cols() - x0), (r[3] - y0).coerceAtMost(f.rows() - y0))
        if (t1.cols() > roi.width || t1.rows() > roi.height || t2.cols() > roi.width || t2.rows() > roi.height) return null
        fun best(t: Mat, img: Mat): Core.MinMaxLocResult = Mat().releasing { res ->
            Imgproc.matchTemplate(img, t, res, Imgproc.TM_CCOEFF_NORMED)
            Core.minMaxLoc(res)
        }
        Mat(f, roi).releasing { area ->
        val m1 = best(t1, area); val m2 = best(t2, area)
        val icon = if (m1.maxVal >= m2.maxVal) m1 else m2
        val tw = maxOf(t1.cols(), t2.cols()); val th = maxOf(t1.rows(), t2.rows())
        last["EQUIP"] = "아이콘 %.2f".format(icon.maxVal)
        if (icon.maxVal < 0.65) return Triple(null, 0.0, 0.0)
        // 찾은 아이콘 자리 (여유 4px)
        val ix = (icon.maxLoc.x.toInt() - 4).coerceAtLeast(0); val iy = (icon.maxLoc.y.toInt() - 4).coerceAtLeast(0)
        val (a, b) = Mat(area, Rect(ix, iy, minOf(tw + 8, area.cols() - ix), minOf(th + 8, area.rows() - iy))).releasing { box ->
            fun digit(t: Mat) = Mat(t, Rect(t.cols() * 14 / 64, t.rows() * 24 / 64, t.cols() * 36 / 64, t.rows() * 36 / 64)).releasing { d ->
                if (d.cols() <= box.cols() && d.rows() <= box.rows()) best(d, box).maxVal else 0.0
            }
            digit(t1) to digit(t2)
        }
        last["EQUIP"] = "아이콘 %.2f · 숫자1 %.2f 숫자2 %.2f".format(icon.maxVal, a, b)
        val res = when {
            maxOf(a, b) < 0.70 -> null
            a - b >= 0.10 -> 1
            b - a >= 0.10 -> 2
            else -> null
        }
        return Triple(res, a, b)
        }
    }

    /** 이름의 이미지를 최근 화면에서 찾음 (기준 일치율 이상일 때만). 좌표는 실제 화면 px */
    fun find(ctx: Context, name: String): Hit? {
        if (!init(ctx)) return null
        val spec = SPECS[name] ?: Spec(null, 0.85)
        val t = tpl(ctx, name) ?: return null
        val cut = spec.cut?.let { Cuts.gray(it) }
        if (cut != null) return cut.releasing { area ->
            val roi = Rect(spec.cut.x0, spec.cut.y0, area.cols(), area.rows())
            val m = Cuts.layout(spec.cut) ?: frameMap
            findIn(ctx, name, spec, t, area, roi, m, true)
        }
        val (f, m) = grab() ?: return null
        val roi = spec.roi?.let { r ->
            val x0 = r[0].coerceIn(0, f.cols() - 1); val y0 = r[1].coerceIn(0, f.rows() - 1)
            Rect(x0, y0, (r[2] - x0).coerceAtMost(f.cols() - x0), (r[3] - y0).coerceAtMost(f.rows() - y0))
        } ?: Rect(0, 0, f.cols(), f.rows())
        if (t.cols() > roi.width || t.rows() > roi.height) return null
        return Mat(f, roi).releasing { area ->
            findIn(ctx, name, spec, t, area, roi, m, false)
        }
    }

    private fun findIn(ctx: Context, name: String, spec: Spec, t: Mat, area: Mat,
                       roi: Rect, m: Layout.M, fromCut: Boolean): Hit? {
        val (best, lx, ly) = Mat().releasing { res ->
            Imgproc.matchTemplate(area, t, res, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(res)
            var best = mm.maxVal
            var lx = mm.maxLoc.x; var ly = mm.maxLoc.y
            if (best >= spec.thr && spec.topmost) {
                Mat().releasing { bin ->
                    Imgproc.threshold(res, bin, spec.thr, 255.0, Imgproc.THRESH_BINARY)
                    Mat().releasing { b8 ->
                        bin.convertTo(b8, CvType.CV_8U)
                        MatOfPoint().releasingTyped { pts ->
                            Core.findNonZero(b8, pts)
                            pts.toArray().minByOrNull { it.y }?.let { top ->
                                // 맨 위 줄 근처에서 가장 높은 점
                                val near = pts.toArray().filter { abs(it.y - top.y) <= 6 }
                                val pick = near.maxByOrNull { res.get(it.y.toInt(), it.x.toInt())[0] } ?: top
                                lx = pick.x; ly = pick.y; best = res.get(pick.y.toInt(), pick.x.toInt())[0]
                            }
                        }
                    }
                }
            }
            Triple(best, lx, ly)
        }
        last[name] = "%.2f@(%d,%d)/기준%.2f".format(best, (roi.x + lx).toInt(), (roi.y + ly).toInt(), spec.thr)
        if (best < spec.thr) return if (!fromCut) wideHits(ctx, name, area, t, roi, m).maxByOrNull { it.score } else null
        val tx = spec.tx?.takeIf { !hasUser(ctx, name) } ?: (t.cols() / 2)
        val ty = spec.ty?.takeIf { !hasUser(ctx, name) } ?: (t.rows() / 2)
        val bx = roi.x + lx + tx; val by = roi.y + ly + ty
        return Hit(m.x(bx.toFloat()), m.y(by.toFloat()), best)
    }

    /**
     * 일그러짐 이름표 '공간의 일그러짐' 글자로 찾기 (밤에도 보임).
     * '공간' 조각과 '그러짐' 조각이 정해진 간격(오른쪽 96)으로 같이 있어야 인정 (캐릭터가 '의 일' 부분을 가려도 됨).
     * 낮/밤 두 벌 템플릿. 대화창 제목(왼쪽 위)은 제외.
     * 돌려주는 좌표 = 이름표 아래 일그러짐 몸통 (이름표 왼쪽위 + (86, 163), 2340 기준) — 실측 낮·밤 모두 타원 안
     */
    fun portalLabels(ctx: Context, wide: Boolean = false): List<Hit> {
        if (!init(ctx)) return emptyList()
        val (f, m) = grab() ?: return emptyList()
        val out = ArrayList<Hit>()
        for ((an, bn) in listOf("LBL_A" to "LBL_B", "LBL_A2" to "LBL_B2")) {
            val ta = tpl(ctx, an) ?: continue
            val tb = tpl(ctx, bn) ?: continue
            val gx0 = 440; val gx1 = minOf(1900, f.cols()); val gy1 = minOf(860, f.rows())
            Mat().releasing { ra ->
            // 화질이 나쁘면(퍼플 화면 압축·흐림) 글자 모양이 뭉개짐 → 화면과 템플릿을 같이 살짝 흐리게 해서 비교
            Mat(f, Rect(gx0, 0, gx1 - gx0, gy1)).releasing { area0 ->
                if (wide) {
                    Mat().releasing { area ->
                        Imgproc.GaussianBlur(area0, area, Size(5.0, 5.0), 0.0)
                        Mat().releasing { taB ->
                            Imgproc.GaussianBlur(ta, taB, Size(5.0, 5.0), 0.0)
                            Imgproc.matchTemplate(area, taB, ra, Imgproc.TM_CCOEFF_NORMED)
                        }
                    }
                } else Imgproc.matchTemplate(area0, ta, ra, Imgproc.TM_CCOEFF_NORMED)
            }
            repeat(if (wide) 10 else 6) {
                val mm = Core.minMaxLoc(ra)
                if (mm.maxVal < (if (wide) 0.42 else 0.5)) return@repeat
                val ax = gx0 + mm.maxLoc.x.toInt(); val ay = mm.maxLoc.y.toInt()
                // 지운 뒤 다음
                val x0 = (mm.maxLoc.x.toInt() - 20).coerceAtLeast(0); val y0 = (ay - 10).coerceAtLeast(0)
                Mat(ra, Rect(x0, y0, minOf(40, ra.cols() - x0), minOf(20, ra.rows() - y0))).releasing { roi ->
                    val filled = roi.setTo(org.opencv.core.Scalar(-1.0))
                    if (filled !== roi) filled.release()
                }
                if (ay < 80 && ax < 1030) return@repeat          // 대화창 제목
                val bx = ax + 96 - 12; val by = ay - 8
                if (bx < 0 || by < 0 || bx + tb.cols() + 24 > f.cols() || by + tb.rows() + 16 > f.rows()) return@repeat
                val sb = Mat().releasing { rb ->
                    Mat(f, Rect(bx, by, tb.cols() + 24, tb.rows() + 16)).releasing { bArea ->
                        if (wide) {
                            Mat().releasing { b2 ->
                                Imgproc.GaussianBlur(bArea, b2, Size(5.0, 5.0), 0.0)
                                Mat().releasing { t2 ->
                                    Imgproc.GaussianBlur(tb, t2, Size(5.0, 5.0), 0.0)
                                    Imgproc.matchTemplate(b2, t2, rb, Imgproc.TM_CCOEFF_NORMED)
                                }
                            }
                        } else Imgproc.matchTemplate(bArea, tb, rb, Imgproc.TM_CCOEFF_NORMED)
                    }
                    Core.minMaxLoc(rb).maxVal
                }
                val sc = (mm.maxVal + sb) / 2
                if (sc >= (if (wide) 0.5 else 0.6)) out += Hit(m.x(ax + 86f), m.y(ay + 163f), sc, m.x(ax.toFloat()), m.y(ay.toFloat()), 170 * m.s, 26 * m.s)
            }
            }
        }
        last["LABEL"] = out.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }.ifEmpty { "없음" }
        return out.sortedByDescending { it.score }
    }

    /** 실제 화면 좌표 → 기준 좌표 */
    fun toCanon(dx: Float, dy: Float): Pair<Float, Float> = frameMap.let { it.cx(dx) to it.cy(dy) }

    // 기준값 (2340 기준, 녹화 실측 낮·밤 같음 — 요정사냥 d176b43과 같은 값)
    protected val PT_OFF_X = 81f        // 이름표 왼쪽 위 → 타원 가운데

    protected val PT_OFF_Y = 188f
    // 보이는 원 (밝기 기준을 재는 데만 씀). 포탈은 오른쪽 아래로 기울어져 있음 (낮·밤 녹화 4개 실측)
    protected val PT_RX = 74.0          // 타원 반지름
    protected val PT_RY = 114.0
    protected val PT_TILT = -22.0       // 기울기 (도, OpenCV 방향)
    // 실제로 눌리는 곳 = 원이 아니라 원을 감싸는 네모 (Doo 12/24 PC 검증 영상: 원 밖 모서리에서도 열림, 71번 중 45번이 원 밖).
    // 잰 끝 = 좌우 105~108, 위 141, 아래 134 → 이름표가 위아래로 10쯤 흔들려서 끝에서 10쯤 남김
    protected val PT_BW = 94            // 누를 네모의 반 너비·반 높이
    protected val PT_BH = 122
    protected val PT_HW = PT_BW + 4     // 잘라 볼 자리 (네모보다 조금 커야 네모 끝까지의 거리가 재짐)
    protected val PT_HH = PT_BH + 4
    protected val PT_DARK = 45          // 타원 안 밝기 중간값보다 이만큼 어두우면 가림
    protected val PT_SAT = 90           // 채도(HSV S)가 이보다 크면 가림 (보라 소용돌이는 제외)
    protected val PT_MOVE = 35          // 두 화면 밝기 차이가 이보다 크면 움직이는 것 (몬스터·캐릭터)
    protected val PT_GROW = 25.0        // 가린 곳을 이만큼(지름) 넓혀서 뺌
    protected val PT_AVOID = 24         // 눌렀는데 안 열린 자리 둘레로 이만큼(반지름) 뺌
    val PT_MIN_FREE = 10f     // 누를 자리가 가림(넓힌 것)·네모 끝에서 이만큼도 안 떨어지면 '다 가려짐'

    /** 몬스터가 없는 포탈 원본 (밝기만, PT_HW×2 × PT_HH×2). 못 읽으면 null → 원본과 비교하지 않고 모서리를 고름 */
    private var cleanPortal: ByteArray? = null
    private var cleanLoaded = false
    private fun portalClean(ctx: Context): ByteArray? {
        if (!cleanLoaded) {
            cleanPortal = runCatching { ctx.assets.open("portal_clean.gray").use { it.readBytes() } }.getOrNull()?.takeIf { it.size == 4 * PT_HW * PT_HH }
            cleanLoaded = true
        }
        return cleanPortal
    }

    /**
     * 이름표 기준 일그러짐이 눌리는 네모(원 밖 모서리 포함) 안에서 가려지지 않은 가장 안쪽 자리.
     * b = 지금 컬러(RGB) 기준 화면 (colorCanon), lb = 그 화면의 이름표 왼쪽 위(기준 좌표).
     * a, la = 0.15초 이상 앞선 화면 (있으면 움직임도 봄, 없으면 null — 한 장만으로 고름).
     * 가림 = (밤낮 상관없이) 타원 밝기 중간값보다 많이 어두움 | 채도 높음 (보라색은 제외) | 두 화면 사이 움직임.
     * 남은 곳에서 거리 변환이 가장 큰 점 = 몬스터·가장자리에서 가장 먼 점.
     * avoid = 눌렀는데 대화창이 안 열린 자리들 (이름표 기준) — 색으로 못 알아본 몹이 덮고 있었을 수 있어 빼고 고름
     * tried = 이미 눌러 본 자리들 (이름표 기준) — 그 모서리는 다시 안 고름
     * 가운데의 하얀 몹은 색으로 못 가려냄 → 비어 있는 모서리(portalCorner)를 먼저, 네 곳이 다 막히거나 눌러 봤으면 위의 가장 안쪽 자리
     */
    fun portalPick(ctx: Context, a: Mat?, la: Pair<Float, Float>?, b: Mat, lb: Pair<Float, Float>,
                   avoid: List<Pair<Float, Float>> = emptyList(), tried: List<Pair<Float, Float>> = avoid): PortalPick? {
        val hw = PT_HW; val hh = PT_HH
        fun rect(img: Mat, l: Pair<Float, Float>): Rect? {
            val cx = Math.round(l.first + PT_OFF_X); val cy = Math.round(l.second + PT_OFF_Y)
            val x0 = cx - hw; val y0 = cy - hh
            if (x0 < 0 || y0 < 0 || x0 + 2 * hw > img.cols() || y0 + 2 * hh > img.rows()) return null
            return Rect(x0, y0, 2 * hw, 2 * hh)
        }
        val rb = rect(b, lb) ?: return null
        val ra = if (a != null && la != null) rect(a, la) else null
        val w = rb.width; val h = rb.height; val n = w * h
        val pix = ByteArray(n * 3)
        val gB = ByteArray(n)
        val hs = ByteArray(n * 3)
        Mat().releasing { cb ->
            Mat(b, rb).releasing { it.copyTo(cb) }
            Mat().releasing { gb ->
                Imgproc.cvtColor(cb, gb, Imgproc.COLOR_RGB2GRAY)
                Mat().releasing { hsv ->
                    Imgproc.cvtColor(cb, hsv, Imgproc.COLOR_RGB2HSV)
                    cb.get(0, 0, pix)
                    gb.get(0, 0, gB)
                    hsv.get(0, 0, hs)
                }
            }
        }
        val gA = if (a != null && ra != null) Mat().releasing { ca ->
            Mat(a, ra).releasing { it.copyTo(ca) }
            Mat().releasing { g ->
                Imgproc.cvtColor(ca, g, Imgproc.COLOR_RGB2GRAY)
                ByteArray(n).also { g.get(0, 0, it) }
            }
        } else null
        return withTempMats { temps ->
        val ell = temps.take(Mat.zeros(h, w, CvType.CV_8U))
        Imgproc.ellipse(ell, org.opencv.core.Point(w / 2.0, h / 2.0), Size(PT_RX, PT_RY), PT_TILT, 0.0, 360.0, org.opencv.core.Scalar(255.0), -1)
        val box = temps.take(Mat.zeros(h, w, CvType.CV_8U))
        Imgproc.rectangle(box, org.opencv.core.Point((w / 2 - PT_BW).toDouble(), (h / 2 - PT_BH).toDouble()),
            org.opencv.core.Point((w / 2 + PT_BW - 1).toDouble(), (h / 2 + PT_BH - 1).toDouble()), org.opencv.core.Scalar(255.0), -1)
        val eB = ByteArray(n); ell.get(0, 0, eB)
        temps.drop(ell)
        // 타원 안 밝기 중간값 (밤이면 낮아짐)
        val hist = IntArray(256); var cnt = 0
        for (i in 0 until n) if (eB[i].toInt() != 0) { hist[gB[i].toInt() and 255]++; cnt++ }
        if (cnt == 0) return null
        var med = 0; var acc = 0
        while (med < 255 && acc + hist[med] < cnt / 2) { acc += hist[med]; med++ }
        val occ = ByteArray(n)
        for (i in 0 until n) {
            val g = gB[i].toInt() and 255
            val mov = gA != null && abs((gA[i].toInt() and 255) - g) > PT_MOVE
            val r = pix[i * 3].toInt() and 255; val gg = pix[i * 3 + 1].toInt() and 255; val bl = pix[i * 3 + 2].toInt() and 255
            val purple = bl - gg >= 12 && r - gg >= 3
            val bad = (g < med - PT_DARK || (hs[i * 3 + 1].toInt() and 255) > PT_SAT) && !purple
            if (mov || bad) occ[i] = 255.toByte()
        }
        val om = temps.take(Mat(h, w, CvType.CV_8U)); om.put(0, 0, occ)
        Mat.ones(3, 3, CvType.CV_8U).releasing {
            Imgproc.morphologyEx(om, om, Imgproc.MORPH_OPEN, it)
        }
        Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(PT_GROW, PT_GROW)).releasing {
            Imgproc.dilate(om, om, it)
        }
        for ((ox, oy) in avoid) Imgproc.circle(om, org.opencv.core.Point((lb.first + ox - rb.x).toDouble(), (lb.second + oy - rb.y).toDouble()), PT_AVOID, org.opencv.core.Scalar(255.0), -1)
        val free = temps.take(); Core.bitwise_not(om, om); Core.bitwise_and(box, om, free)
        temps.drop(box); temps.drop(om)
        val vis = Core.countNonZero(free).toFloat() / (4 * PT_BW * PT_BH)
        val dist = FloatArray(n)
        val mm = Mat().releasing { d ->
            Imgproc.distanceTransform(free, d, Imgproc.DIST_L2, 5)
            temps.drop(free)
            d.get(0, 0, dist)
            Core.minMaxLoc(d)
        }
        val used = tried.map { (ox, oy) -> lb.first + ox - rb.x - w / 2 to lb.second + oy - rb.y - h / 2 }
        val corner = portalCorner(gB, portalClean(ctx), w, h, used) { x, y -> dist[y * w + x] >= PT_MIN_FREE }
        val qx = corner?.let { w / 2 + it.first } ?: mm.maxLoc.x.toInt(); val qy = corner?.let { h / 2 + it.second } ?: mm.maxLoc.y.toInt()
        val room = dist[qy * w + qx]
        val px = rb.x + qx.toFloat(); val py = rb.y + qy.toFloat()
        last["PICK"] = "(%.0f,%.0f) %s여유 %.0f 보임 %.0f%% 밝기 %d%s".format(px, py, if (corner != null) "모서리 " else "", room, vis * 100, med, if (gA == null) " 움직임X" else "")
        PortalPick(frameMap.x(px), frameMap.y(py), room, vis, px, py)
        }
    }

    // ---------- 퀵슬롯 개수 · 상점 개수 칸 읽기 (요정사냥에서 가져옴) ----------
    protected val sqTpl = LinkedHashMap<Char, Mat>()

    fun readShopQty(ctx: Context, devX: Float, devY: Float, thr: Double = 0.75): Int? {
        if (!init(ctx)) return null
        val W = 120; val H = 30
        val part: android.graphics.Bitmap
        val cx: Int; val cy: Int
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val lm = Layout.of(CaptureService.bmpW, b.height)
            cx = Math.round(lm.cx(devX)); cy = Math.round(lm.cy(devY))
            val x = lm.x((cx - W / 2).toFloat()).toInt(); val y = lm.y((cy - H / 2).toFloat()).toInt()
            val w = (W * lm.s).toInt(); val h = (H * lm.s).toInt()
            if (x < 0 || y < 0 || w < 8 || h < 8 || x + w > CaptureService.bmpW.coerceAtMost(b.width) || y + h > b.height) return null
            part = android.graphics.Bitmap.createBitmap(b, x, y, w, h)
        }
        return withTempMats { temps ->
        val mn = temps.take(minChannels(part, W, H))
        val px = ByteArray(W * H); mn.get(0, 0, px)
        // 입력 커서 '|' 열 지우기: 숫자(높이 16)보다 세로로 길게(19 이상) 밝은 열은 커서.
        // 커서가 숫자에 붙으면("16|") 덩어리 높이가 18을 넘어서 그 숫자가 통째로 빠지던 문제 (v0.30.5 녹화)
        for (cx0 in 0 until W) {
            // 끊김 없이 이어진 밝은 길이 (커서는 한 줄로 이어짐, 숫자 위아래 다른 글자는 끊겨 있음)
            var run = 0; var best = 0
            for (yy in 0 until H) { if ((px[yy * W + cx0].toInt() and 0xff) > 140) { run++; if (run > best) best = run } else run = 0 }
            if (best >= 19) for (yy in 0 until H) px[yy * W + cx0] = 0
        }
        mn.put(0, 0, px)
        fun v(x: Int, y: Int) = px[y * W + x].toInt() and 0xff
        // 세로로 밝은 점이 있는 열 → 덩어리(글자). 높이 9 이상만 숫자 (▼▲ 는 4~5)
        data class Seg(val x0: Int, val x1: Int, val y0: Int, val y1: Int)
        val segs = ArrayList<Seg>()
        var x = 0
        while (x < W) {
            if ((0 until H).any { v(x, it) > 140 }) {
                var e = x; while (e < W && (0 until H).any { v(e, it) > 140 }) e++
                val ys = (0 until H).filter { yy -> (x until e).any { v(it, yy) > 140 } }
                segs += Seg(x, e, ys.first(), ys.last())
                x = e
            } else x++
        }
        // 높이 9~18 · 너비 4 이상 = 숫자 (▼▲ 는 높이 4~5, 입력 커서 | 는 너비 1~2·높이 20 넘음)
        val tall = segs.filter { val h = it.y1 - it.y0 + 1; h in 9..18 && it.x1 - it.x0 >= 4 }
        // 붙어 있는(간격 5 이하) 숫자끼리 묶고, 누른 자리(가운데)에 가장 가까운 묶음
        val groups = ArrayList<MutableList<Seg>>()
        for (sg in tall) { val g = groups.lastOrNull(); if (g != null && sg.x0 - g.last().x1 <= 5) g += sg else groups += mutableListOf(sg) }
        val mid = W / 2
        val grp = groups.minByOrNull { g -> val a = g.first().x0; val b = g.last().x1; if (mid in a..b) 0 else minOf(kotlin.math.abs(mid - a), kotlin.math.abs(mid - b)) }
        if (grp == null) { last["QTY"] = "숫자 없음"; return null }
        synchronized(sqTpl) {
            if (sqTpl.isEmpty()) for (c in "0123456789") {
                val m = tpl(ctx, "SQ_$c") ?: continue
                sqTpl[c] = Mat().producing { m.convertTo(it, CvType.CV_32F) }
            }
        }
        val wf = temps.take(); mn.convertTo(wf, CvType.CV_32F); temps.drop(mn)
        val res = temps.take()
        val sb = StringBuilder(); var worst = 1.0
        for (sg in grp) {
            val rx = (sg.x0 - 3).coerceAtLeast(0); val ry = (sg.y0 - 3).coerceAtLeast(0)
            val rw = (sg.x1 + 3).coerceAtMost(W) - rx; val rh = (sg.y1 + 4).coerceAtMost(H) - ry
            var bc = '?'; var bs = -1.0
            Mat(wf, Rect(rx, ry, rw, rh)).releasing { area ->
                for ((c, t) in sqTpl) {
                    if (t.cols() > area.cols() || t.rows() > area.rows()) continue
                    Imgproc.matchTemplate(area, t, res, Imgproc.TM_CCOEFF_NORMED)
                    val m = Core.minMaxLoc(res).maxVal
                    if (m > bs) { bs = m; bc = c }
                }
            }
            if (bs < worst) worst = bs
            sb.append(if (bs >= thr) bc else '?')
        }
        temps.drop(res); temps.drop(wf)
        val txt = sb.toString()
        last["QTY"] = "%s (최저 %.2f)".format(txt, worst)
        txt.takeIf { '?' !in it && it.length in 1..4 }?.toIntOrNull()
        }
    }

    /** 퀵슬롯 F5..F12 칸의 개수 숫자 자리 (위 줄 F5~F8, 아래 줄 F9~F12) */
    fun slotBox(k: Int): IntArray {
        val i = (k - 5).coerceIn(0, 7); val col = i % 4; val row = i / 4
        val x0 = 1589 + 76 * col; val y0 = 912 + 74 * row
        return intArrayOf(x0, y0, x0 + 65, y0 + 28)
    }

    private var slotFont: SlotFont? = null
    @Synchronized private fun slotFont(ctx: Context): SlotFont =
        slotFont ?: SlotFont(PixelFont.pgm(ctx.assets.open("slotfont.pgm").use { it.readBytes() }), SlotNet(ctx.assets.open("slotnet.bin").use { it.readBytes() })).also { slotFont = it }

    /** 퀵슬롯 F[k] 칸의 개수 (읽는 방법은 [SlotFont]) */
    fun teleportStock(ctx: Context, k: Int): SlotNum {
        val count = readSlot(ctx, k)
        if (k !in 5..12 || count.known && !count.empty) return count
        val px = colorAt(ctx, SlotEye.X, SlotEye.Y, SlotEye.W, SlotEye.H) ?: return SlotNum.NONE
        val seen = SlotEye.of(ctx).read(SlotEye.Rgb(SlotEye.W, SlotEye.H, px), android.os.SystemClock.uptimeMillis())[k - 5]
        return teleportCount(count, seen)
    }

    internal fun scrollStock(ctx: Context, k: Int, stock: ScrollStock): SlotNum {
        if (k !in 5..12 || !init(ctx)) return SlotNum.NONE
        val b = slotBox(k)
        // 숫자와 그림은 같은 전체 화면 복사본에서만 짝짓는다.
        val seq = CaptureService.seq
        val num = grayAt(b[0] - SlotFont.PAD.toFloat(), b[1].toFloat(), SlotFont.W, SlotFont.H,
            bitmapOnly = true) ?: return SlotNum.NONE
        val digits = slotFont(ctx).inspect(num, k)
        if (digits.text.isNotEmpty()) return stock.feed(seq, digits, null, false)
        val full = grayAt(b[0] - 2f, b[1] - 36f, SlotFont.FW, SlotFont.FH, max = true,
            bitmapOnly = true) ?: return SlotNum.NONE
        val px = colorAt(ctx, SlotEye.X, SlotEye.Y, SlotEye.W, SlotEye.H) ?: return SlotNum.NONE
        if (seq != CaptureService.seq) return SlotNum.NONE
        val seen = SlotEye.of(ctx).read(SlotEye.Rgb(SlotEye.W, SlotEye.H, px), seq)[k - 5]
        return stock.feed(seq, digits, seen, SlotFont.isEmpty(full, slotEdge))
    }

    fun readSlot(ctx: Context, k: Int): SlotNum {
        if (!init(ctx)) return SlotNum.NONE
        Cuts.need(Cuts.SLOTS)
        val b = slotBox(k)
        val num = grayAt(b[0] - SlotFont.PAD.toFloat(), b[1].toFloat(), SlotFont.W, SlotFont.H) ?: return SlotNum.NONE
        val t = slotFont(ctx).read(num, k)
        val r = if (t.trimStart('?').isNotEmpty()) SlotNum(t)
            else if (grayAt(b[0] - 2f, b[1] - 36f, SlotFont.FW, SlotFont.FH, max = true)?.let { SlotFont.isEmpty(it, slotEdge) } == true) SlotNum.ZERO
            else SlotNum(t)
        last["SLOT"] = r.toString()
        return r
    }

    /** 기준 좌표 영역을 원본 화질 그대로 잘라 냄 (숫자를 못 읽었을 때 보내는 그림) */
    fun crop(x0: Float, y0: Float, x1: Float, y1: Float): android.graphics.Bitmap? = Cuts.piece(Cuts.SLOTS) { m ->
        val l = m.x(x0).toInt(); val t = m.y(y0).toInt()
        intArrayOf(l, t, m.x(x1).toInt() - l, m.y(y1).toInt() - t)
    }?.releasing { p ->
        val result = android.graphics.Bitmap.createBitmap(p.cols(), p.rows(), android.graphics.Bitmap.Config.ARGB_8888)
        try {
            Utils.matToBitmap(p, result)
            result
        } catch (e: Throwable) {
            result.recycle()
            throw e
        }
    } ?: synchronized(CaptureService.lock) {
        val b = CaptureService.bmp ?: return null
        val lm = Layout.of(CaptureService.bmpW, b.height)
        val l = lm.x(x0).toInt().coerceAtLeast(0); val t = lm.y(y0).toInt().coerceAtLeast(0)
        val r = lm.x(x1).toInt().coerceAtMost(minOf(CaptureService.bmpW, b.width)); val bt = lm.y(y1).toInt().coerceAtMost(b.height)
        if (r - l < 8 || bt - t < 8) null else android.graphics.Bitmap.createBitmap(b, l, t, r - l, bt - t)
    }

    /** 퀵슬롯 F[k] 칸 그림 */
    fun cropSlot(k: Int) = slotBox(k).let { b -> crop(b[0] - 2f, b[1] - 36f, b[0] + 70f, b[1] + 34f) }

    /** 지금 열려 있는 퀵슬롯 탭 (1~3), 모르면 null */
    fun slotTab(ctx: Context): Int? = brightAt(ctx, SlotTab.X, SlotTab.Y, SlotTab.W, SlotTab.H)?.let { SlotTab.read(it) }

    /** 탭과 F5~F12 그림. 화면을 못 읽으면 null */
    fun board(ctx: Context): Board? {
        val tab = slotTab(ctx) ?: return null
        val px = colorAt(ctx, SlotEye.X, SlotEye.Y, SlotEye.W, SlotEye.H) ?: return null
        return Board(tab, SlotEye.of(ctx).read(SlotEye.Rgb(SlotEye.W, SlotEye.H, px), android.os.SystemClock.uptimeMillis()))
    }

    /** 퀵슬롯 전체 (F5~F12) 원본 화질 */
    fun cropSlots() = crop(1580f, 868f, 1892f, 1020f)

    /** 게임 화면 밝기를 44×24 로 줄인 것 — 텔레포트로 화면이 통째로 바뀌었는지 비교용 */
    fun scene(): FloatArray? = grayAt(510f, 100f, 44, 24, srcW = 1320, srcH = 680)?.v

    /** 기준 좌표의 한 조각을 max(R,G,B) 밝기로 (버프 아이콘·퀵슬롯 탭 글자처럼 밝기로 켜짐을 보는 것) */
    protected fun brightAt(ctx: Context, x: Float, y: Float, w: Int, h: Int) = if (init(ctx)) grayAt(x, y, w, h, max = true) else null

    // ---------- 고정폭 작은 글자 읽기 (경험치·레벨, 구매 목록 값·Total) ----------
    private var font: PixelFont? = null

    @Synchronized private fun font(ctx: Context): PixelFont =
        font ?: PixelFont.load(ctx.assets.open("pixelfont.pgm").use { it.readBytes() }).also { font = it }

    /** 지금 화면에서 기준 좌표 ([cx],[cy]) 부터 [srcW]×[srcH] 를 [cw]×[ch] 크기의 min(R,G,B) 밝기로 ([max] = max(R,G,B)) */
    private fun grayAt(cx: Float, cy: Float, cw: Int, ch: Int, srcW: Int = cw, srcH: Int = ch, max: Boolean = false, bitmapOnly: Boolean = false): PixelFont.Gray? {
        fun box(lm: Layout.M) = intArrayOf(Math.round(lm.x(cx)), Math.round(lm.y(cy)), Math.round(srcW * lm.s), Math.round(srcH * lm.s))
        // 퀵슬롯은 HP와 같은 화면에서 잘라 둔 것이 있으면 그것으로
        val cut = if (bitmapOnly) null else Cuts.piece(Cuts.SLOTS, ::box)
        val px = rgba(cut ?: bitmapPiece(::box) ?: return null, cw, ch)
        return pixelGray(px, cw, ch, max)
    }

    private fun pixelGray(px: ByteArray, cw: Int, ch: Int, max: Boolean = false): PixelFont.Gray {
        return PixelFont.Gray(cw, ch, FloatArray(cw * ch) { i ->
            val r = px[i * 4].toInt() and 255; val g = px[i * 4 + 1].toInt() and 255; val b = px[i * 4 + 2].toInt() and 255
            (if (max) maxOf(r, g, b) else minOf(r, g, b)).toFloat()
        })
    }

    /** 조각을 [cw]×[ch] 로 맞춘 RGBA. [piece] 는 여기서 놓아 줌 */
    private fun rgba(piece: Mat, cw: Int, ch: Int): ByteArray {
        val small = piece.releasing {
            val how = if (piece.cols() >= cw) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR
            Mat().producing { Imgproc.resize(piece, it, Size(cw.toDouble(), ch.toDouble()), 0.0, 0.0, how) }
        }
        return small.releasing {
            ByteArray(cw * ch * 4).also { bytes -> small.get(0, 0, bytes) }
        }
    }

    /** 복사해 둔 화면에서 기준 좌표 ([cx],[cy]) 부터 [w]×[h] 의 색 (R, G, B 순서) */
    protected fun colorAt(ctx: Context, cx: Float, cy: Float, w: Int, h: Int): FloatArray? {
        if (!init(ctx)) return null
        val piece = colorPiece { lm ->
            intArrayOf(
                Math.round(lm.x(cx)), Math.round(lm.y(cy)),
                Math.round(w * lm.s), Math.round(h * lm.s)
            )
        } ?: return null
        val px = rgba(piece, w, h)
        return FloatArray(w * h * 3) { (px[it / 3 * 4 + it % 3].toInt() and 255).toFloat() }
    }

    /** 화면 밖으로 조금 넘으면 가장자리 색을 복사해 크기를 맞춰요. */
    private fun colorPiece(box: (Layout.M) -> IntArray): Mat? {
        val part: android.graphics.Bitmap
        val fit: EdgeFit
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val at = box(Layout.of(CaptureService.bmpW, b.height))
            if (at[2] < 8 || at[3] < 8) return null
            fit = edgeFit(at, CaptureService.bmpW.coerceAtMost(b.width), b.height)
                ?: return null
            part = android.graphics.Bitmap.createBitmap(b, fit.x, fit.y, fit.w, fit.h)
        }
        val piece = bitmapMat(part) ?: return null
        if (fit.left == 0 && fit.top == 0 && fit.right == 0 && fit.bottom == 0) {
            return piece
        }
        return piece.releasing { src ->
            Mat().producing { dst ->
                Core.copyMakeBorder(
                    src, dst, fit.top, fit.bottom, fit.left, fit.right,
                    Core.BORDER_REPLICATE
                )
            }
        }
    }

    /** 복사해 둔 화면 전체에서 한 조각 (RGBA) */
    fun inventoryKey(ctx: Context, scale: Float) = extraKey(ctx, "KEY_TAB", scale.toDouble())

    // ---------- 배고픔 · 가방 속 고기 (두 앱 공통) ----------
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

    protected fun bitmapPiece(box: (Layout.M) -> IntArray): Mat? {
        val part: android.graphics.Bitmap
        CaptureService.wantAt = android.os.SystemClock.uptimeMillis()
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return null
            val (x, y, w, h) = box(Layout.of(CaptureService.bmpW, b.height))
            if (x < 0 || y < 0 || w < 8 || h < 8 || x + w > CaptureService.bmpW.coerceAtMost(b.width) || y + h > b.height) return null
            part = android.graphics.Bitmap.createBitmap(b, x, y, w, h)
        }
        return bitmapMat(part)
    }

    /** 화면 왼쪽 아래 'LEV:56  45.2323%' 읽기 → 레벨 + 경험치 %. 레벨만 못 읽으면 level = null */
    internal fun rejoinExp(ctx: Context, frame: Mat): Report.Exp? {
        val lm = Layout.of(frame.cols(), frame.rows())
        val x = Math.round(lm.x(470f))
        val y = Math.round(lm.y(860f))
        val w = Math.round(250 * lm.s)
        val h = Math.round(42 * lm.s)
        if (x < 0 || y < 0 || w < 8 || h < 8 || x + w > frame.cols() || y + h > frame.rows()) return null
        val px = frame.submat(y, y + h, x, x + w).releasing { rgba(it, 250, 42) }
        return rejoinDigits(font(ctx), pixelGray(px, 250, 42))
    }

    internal fun rejoinDigits(font: PixelFont, g: PixelFont.Gray): Report.Exp? {
        // 어두운 안내창에서도 정규화한 글자 모양은 같을 수 있다.
        if (g.v.count { it >= 180f } < 12) return null
        return font.exp(g)?.takeIf { it.level != null }
    }

    fun readExp(ctx: Context): Report.Exp? {
        if (!init(ctx)) return null
        val g = grayAt(470f, 860f, 250, 42) ?: return null
        return font(ctx).exp(g) { last["EXP"] = it }
    }

    /** 마지막 화면에서 잘라 둔 경험치만 읽음 */
    fun readExpNow(ctx: Context): Report.Exp? {
        Cuts.need(Cuts.EXP)
        if (!init(ctx)) return null
        val part = Cuts.piece(Cuts.EXP) { lm ->
            intArrayOf(Math.round(lm.x(470f)), Math.round(lm.y(860f)),
                Math.round(250 * lm.s), Math.round(42 * lm.s))
        } ?: return null
        val g = pixelGray(rgba(part, 250, 42), 250, 42)
        return font(ctx).exp(g) { }
    }

    private var pickups: PickupReader? = null
    /** 채팅에서 날빠·마물 획득 줄을 세는 것 */
    @Synchronized fun pickupReader(ctx: Context): PickupReader? {
        if (!init(ctx)) return null
        return pickups ?: PickupReader(PixelFont.pgm(ctx.assets.open("pickup.pgm").use { it.readBytes() }), font(ctx)).also { pickups = it }
    }

    /** 마지막 화면에서 잘라 둔 채팅 부분 (RGBA). 아직 없으면 null */
    fun chatNow(ctx: Context): ByteArray? {
        Cuts.need(Cuts.CHAT)
        if (!init(ctx)) return null
        val part = Cuts.piece(Cuts.CHAT, PickupReader::chatRect) ?: return null
        return rgba(part, PickupReader.W, PickupReader.H)
    }

    /** 구매 목록 아래 'Total : 1,045/2,296,447' 의 앞 숫자. 못 읽으면 null */
    fun readBuyTotal(ctx: Context): Int? {
        if (!init(ctx)) return null
        return grayAt(530f, 600f, 170, 40)?.let { font(ctx).total(it) }
    }

    /** 상점 목록(판매·구매)의 줄이 있는 자리를 작게 줄인 밝기 (끌었을 때 목록이 움직였는지 비교용, [listMoved]) */
    fun shopList(): FloatArray? = grayAt(485f, 75f, 180, 255, srcW = 360, srcH = 510)?.v

    /** 창고 이름 뒤 괄호 안 개수. units는 이름의 글자 칸 수 */
    fun readStockCount(ctx: Context, h: Hit, units: Int): Int? {
        if (!init(ctx)) return null
        val (left, top) = toCanon(h.left, h.top)
        val x = left + 1.88f + (units + 1) * PixelFont.PITCH - 8f
        return grayAt(x, top - 8f, 100, 40)?.let { font(ctx).stock(it) }
    }

    /** 구매 목록에서 개수 칸 가운데가 실제 화면 ([devX],[devY]) 인 줄의 한 개 값. 못 읽으면 null */
    fun readUnitPrice(ctx: Context, devX: Float, devY: Float): Int? {
        if (!init(ctx)) return null
        val (cx, cy) = toCanon(devX, devY)
        return grayAt(cx - 130f, cy - 20f, 150, 40)?.let { font(ctx).price(it) }
    }

    /** 기준 이상으로 맞는 곳을 모두 (위에서 아래 순서). 같은 줄이 여러 개인 대화 선택지용 */
    fun findAll(ctx: Context, name: String, thr: Double? = null): List<Hit> {
        if (!init(ctx)) return emptyList()
        val spec = SPECS[name] ?: Spec(null, 0.85)
        val th = thr ?: spec.thr
        val t = tpl(ctx, name) ?: return emptyList()
        val (f, m) = grab() ?: return emptyList()
        val roi = spec.roi?.let { r ->
            val x0 = r[0].coerceIn(0, f.cols() - 1); val y0 = r[1].coerceIn(0, f.rows() - 1)
            Rect(x0, y0, (r[2] - x0).coerceAtMost(f.cols() - x0), (r[3] - y0).coerceAtMost(f.rows() - y0))
        } ?: Rect(0, 0, f.cols(), f.rows())
        if (t.cols() > roi.width || t.rows() > roi.height) return emptyList()
        Mat(f, roi).releasing { area ->
        val (out, best) = Mat().releasing { res ->
            Imgproc.matchTemplate(area, t, res, Imgproc.TM_CCOEFF_NORMED)
            peaks(res, t, roi, m, th)
        }
        last[name] = if (out.isEmpty()) "없음(최고 %.2f, 기준%.2f)".format(best, th) else out.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }
        if (out.size < (WIDE[name]?.rows ?: 0)) wideHits(ctx, name, area, t, roi, m).let { if (it.size > out.size) return it }
        return out
        }
    }

    /** 일치율 [th] 이상인 자리들 (위에서 아래 순서, 최대 8곳)과 가장 높은 일치율. [res]는 지워짐 */
    protected fun peaks(res: Mat, t: Mat, roi: Rect, m: Layout.M, th: Double): Pair<List<Hit>, Double> {
        val best = Core.minMaxLoc(res).maxVal
        val out = ArrayList<Hit>()
        repeat(8) {
            val mm = Core.minMaxLoc(res)
            if (mm.maxVal < th) return@repeat
            val lx = mm.maxLoc.x.toInt(); val ly = mm.maxLoc.y.toInt()
            val bx = roi.x + lx; val by = roi.y + ly
            out += Hit(m.x(bx + t.cols() / 2f), m.y(by + t.rows() / 2f), mm.maxVal,
                m.x(bx.toFloat()), m.y(by.toFloat()), t.cols() * m.s, t.rows() * m.s)
            // 찾은 자리 주변은 지우고 다음 것
            val x0 = (lx - t.cols() / 2).coerceAtLeast(0); val y0 = (ly - t.rows() / 2).coerceAtLeast(0)
            val x1 = (lx + t.cols() / 2).coerceAtMost(res.cols() - 1); val y1 = (ly + t.rows() / 2).coerceAtMost(res.rows() - 1)
            Mat(res, Rect(x0, y0, x1 - x0 + 1, y1 - y0 + 1)).releasing { roi ->
                val filled = roi.setTo(org.opencv.core.Scalar(-1.0))
                if (filled !== roi) filled.release()
            }
        }
        return out.sortedBy { it.y } to best
    }

    // ---------- 접는 폰: 흐린 글자도 찾기 ----------
    /**
     * 접는 폰(펼친 화면)에서 화질이 떨어지면 글자 자리는 그대로인데 일치율만 내려감 (12/24 WP6M: '비우스:' 0.98 → 0.82, 기준 0.85).
     * 기준을 낮추면 다른 줄과 헷갈리므로, 같은 만큼 흐리게 한 그림과 한 번 더 비교함.
     * 녹화를 그만큼 흐리게 해서 잰 값: 맞는 글자 0.87~0.98, 다른 글자는 아래 기준보다 모두 낮음.
     * [scales] = 조금 작거나 큰 글자도 봄, [twice] = 같은 자리에서 두 번 이어서 보여야 인정,
     * [rivals] = 같은 자리에서 이 그림들보다 확실히 더 비슷해야 인정, [rows] = 보여야 하는 줄 수
     */
    protected class Wide(val thr: Double, val scales: Boolean = false, val twice: Boolean = false, val rivals: List<String> = emptyList(), val rows: Int = 1)

    protected val WIDE = HashMap<String, Wide>().apply {
        put("INV_MEAT", Wide(0.86))
        for (n in listOf("SHOP_TITLE", "BIUS_TITLE", "ARROW_TITLE")) put(n, Wide(0.86, scales = true, twice = true))
        put("ORA_TITLE", Wide(0.88, scales = true, twice = true))
        val ora = listOf("ORA_LAND", "ORA_ABYSS", "ORA_SHADOW", "ORA_SHADOW_ABYSS")
        for (n in ora) put(n, Wide(0.88, scales = true, twice = true, rivals = ora - n))
        put("ORA_FLOOR_ASK", Wide(0.80, twice = true))
        put("ORA_FLOOR_ROW", Wide(0.82, rows = 2))
        for (n in listOf("BIUS_BUY", "SELL_BTN", "ARROW_BUY_BTN")) put(n, Wide(0.85))
        for (n in listOf("ARROW_BUY_OK", "SELL_OK")) put(n, Wide(0.84))
        // 구매 목록 줄: 산 물건은 값·개수로 한 번 더 확인함. 판매 줄(SELL_ROW)은 잘못 팔면 되돌릴 수 없어 넣지 않음
        for (n in listOf("ROW_TP", "ROW_CRET", "ROW_SILVER")) put(n, Wide(0.90))
        for (n in listOf("ROW_RED", "ROW_RET", "ROW_WHET")) put(n, Wide(0.93))
    }
    private val WIDE_GAP = 0.08
    private val twice = TwiceSeen()

    private fun soft(t: Mat, k: Double): Mat {
        return Mat().producing { s ->
            if (k == 1.0) t.copyTo(s) else Imgproc.resize(t, s, Size(), k, k, if (k < 1) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
            Imgproc.GaussianBlur(s, s, Size(0.0, 0.0), 1.2)
        }
    }

    /** 접는 폰에서만: 흐리게 한 그림으로 다시 찾은 자리들. 다른 화면이거나 확실하지 않으면 빈 목록 */
    private fun wideHits(ctx: Context, name: String, area: Mat, t: Mat, roi: Rect, m: Layout.M): List<Hit> {
        val w = WIDE[name] ?: return emptyList()
        if (!m.fold) return emptyList()
        var hits = emptyList<Hit>(); var best = -1.0
        for (k in if (w.scales) doubleArrayOf(1.0, 0.97, 1.03) else doubleArrayOf(1.0)) {
            soft(t, k).releasing { s ->
                if (s.cols() <= area.cols() && s.rows() <= area.rows()) {
                    val (h, b) = Mat().releasing { res ->
                        Imgproc.matchTemplate(area, s, res, Imgproc.TM_CCOEFF_NORMED)
                        peaks(res, s, roi, m, w.thr)
                    }
                    if (b > best) { best = b; hits = h }
                }
            }
        }
        val rival = w.rivals.mapNotNull { r -> hits.maxByOrNull { it.score }?.let { r to scoreAt(ctx, r, area, roi, m, it) } }.maxByOrNull { it.second }
        last[name] = "${last[name] ?: ""} · 흐린 글자 %.2f/기준%.2f".format(best, w.thr) + (rival?.let { " (${it.first} %.2f)".format(it.second) } ?: "")
        if (rival != null && best - rival.second < WIDE_GAP) hits = emptyList()
        if (!w.twice) return hits
        val h = hits.maxByOrNull { it.score }
        val ok = twice.ok(name, h?.let { m.cx(it.x) to m.cy(it.y) }, android.os.SystemClock.uptimeMillis())
        return if (ok && h != null) listOf(h) else emptyList()
    }

    /** [h] 자리(왼쪽 위 둘레)에서 그림 [name]의 흐린 일치율 */
    private fun scoreAt(ctx: Context, name: String, area: Mat, roi: Rect, m: Layout.M, h: Hit): Double {
        val t = tpl(ctx, name) ?: return 0.0
        val x0 = (m.cx(h.left).toInt() - roi.x - 12).coerceAtLeast(0); val y0 = (m.cy(h.top).toInt() - roi.y - 6).coerceAtLeast(0)
        val r = Rect(x0, y0, (t.cols() + 24).coerceAtMost(area.cols() - x0), (t.rows() + 12).coerceAtMost(area.rows() - y0))
        if (r.width < t.cols() || r.height < t.rows()) return 0.0
        return soft(t, 1.0).releasing { s ->
            Mat().releasing { res ->
                Mat(area, r).releasing { Imgproc.matchTemplate(it, s, res, Imgproc.TM_CCOEFF_NORMED) }
                Core.minMaxLoc(res).maxVal
            }
        }
    }

    /**
     * 글자가 노란색인지 (선택할 수 있는 대화 선택지 = 노랑, 못 고르는 줄 = 흰색).
     * 밝은 글자 픽셀의 R-B 평균이 [min] 이상이면 노랑 (실측: 흰 글자 ≈0, 노란 글자 ≈38)
     */
    fun isYellow(h: Hit, min: Int = 18): Boolean {
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return false
            var r = 0L; var bl = 0L; var n = 0
            val x0 = h.left.toInt().coerceIn(0, b.width - 1); val x1 = (h.left + h.w).toInt().coerceIn(0, b.width - 1)
            val y0 = h.top.toInt().coerceIn(0, b.height - 1); val y1 = (h.top + h.h).toInt().coerceIn(0, b.height - 1)
            var y = y0
            while (y <= y1) {
                var x = x0
                while (x <= x1) {
                    val c = b.getPixel(x, y)
                    val rr = c shr 16 and 0xff; val gg = c shr 8 and 0xff; val bb = c and 0xff
                    if ((rr + gg + bb) / 3 > 130) { r += rr; bl += bb; n++ }
                    x += 2
                }
                y += 2
            }
            if (n < 20) return false
            return (r - bl) / n >= min
        }
    }

    /** 위치 편집 '이미지 등록': 마커 위치를 가운데로 기본 템플릿과 같은 크기만큼 잘라 저장 */
    fun saveUser(ctx: Context, s: Spot): Boolean {
        if (!init(ctx) || s.tpl == null) return false
        val (f, m) = grab() ?: return false
        val (tw, th) = tplSize(ctx, s.tpl)
        val p = Prefs(ctx)
        val dw = CaptureService.bmpW.toFloat(); val dh = (m.gy * 2 + Layout.CH * m.s)
        val cx = m.cx(p.fx(s) * dw).toInt(); val cy = m.cy(p.fy(s) * dh).toInt()
        val x0 = (cx - tw / 2).coerceIn(0, f.cols() - tw); val y0 = (cy - th / 2).coerceIn(0, f.rows() - th)
        val crop = Mat(f, Rect(x0, y0, tw, th)).releasing { it.clone() }
        val ok = crop.releasing { Imgcodecs.imwrite(userFile(ctx, s.tpl).absolutePath, it) }
        synchronized(this) { tpls.remove(s.tpl)?.release() }
        return ok
    }

    // ---------- 그림자 신전 목록 ----------
    /** '그림자 신전' 글자 줄 [hit] 자리의 글자가 흰색인지 (고를 수 없는 줄). [y] = 실제 화면 높이 */
    fun rowWhite(hit: Hit, y: Float): Boolean {
        val hw = hit.w * 0.45f; val hh = 9 * scale
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return false
            val x0 = (hit.x - hw).toInt().coerceIn(0, b.width - 1); val y0 = (y - hh).toInt().coerceIn(0, b.height - 1)
            val w = (hw * 2).toInt().coerceIn(1, b.width - x0); val h = (hh * 2).toInt().coerceIn(1, b.height - y0)
            val px = IntArray(w * h); b.getPixels(px, 0, w, x0, y0, w, h)
            return ShadowMenu.white(px)
        }
    }

    /** 왼쪽 대화창의 글자 줄들 (위→아래, 실제 화면 좌표). score = 노란 점 비율. 오른쪽 스크롤바와 아래 테두리는 뺌 */
    fun dialogLines(): Pair<List<ShadowMenu.Line>, Pair<Int, Int>> {
        val (ax, ay) = toDev(DIALOG[0].toFloat(), DIALOG[1].toFloat())
        val (bx, by) = toDev(DIALOG[0] + (DIALOG[2] - DIALOG[0]) * 0.72f, ShadowMenu.TEXT_BOTTOM)
        val px: IntArray; val x0: Int; val y0: Int; val w: Int; val h: Int
        synchronized(CaptureService.lock) {
            val b = CaptureService.bmp ?: return emptyList<ShadowMenu.Line>() to (0 to 0)
            x0 = ax.toInt().coerceIn(0, b.width - 1); y0 = ay.toInt().coerceIn(0, b.height - 1)
            w = (bx.toInt().coerceIn(0, b.width) - x0).coerceAtLeast(1); h = (by.toInt().coerceIn(0, b.height) - y0).coerceAtLeast(1)
            px = IntArray(w * h); b.getPixels(px, 0, w, x0, y0, w, h)
        }
        return ShadowMenu.lines(px, w, h, frameMap.s) to (x0 to y0)
    }

    /** 지금 화면 배율 (실제 px / 기준 px) */
    val scale get() = frameMap.s
    val fold get() = frameMap.fold
}
