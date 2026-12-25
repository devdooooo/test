package com.devdooooo.hunt

import android.content.Context
import android.media.Image
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * 화면 왼쪽 아래(레벨 칸 바로 위)에 나오는 지역 이름.
 * [w1] = 앞 단어까지의 폭, [w] = 전체 폭 (기준 화면 px). [town] = 마을 → 컴뱃존이어도 사냥터가 아님 (Doo 12/24: 마을 안에도 컴뱃존이 있음)
 * 순서는 assets/place.pgm 의 순서와 같아야 함.
 */
enum class Place(val label: String, val town: Boolean, internal val w1: Int, internal val w: Int) {
    OREN("오렌 마을", true, 50, 112),
    TALK("말하는 섬 마을", true, 104, 166),
    TRIA("트리아 마을", true, 72, 132),
    KENT("켄트 마을", true, 50, 112),
    HEINE("하이네 마을", true, 72, 132),
    GIRAN("기란 마을", true, 50, 112),
    SILVER("은기사 마을", true, 72, 132),
    WALL("오렌 설벽", false, 50, 112),
    /** 여관방 안. 글자 뒤의 빈 자리까지 봐서 다른 긴 이름의 앞부분과 헷갈리지 않게 함 */
    INN("여관", false, 50, 100),
    LAND("버림받은 자들의 땅", false, 212, 212),
    SHADOW("그림자 신전", false, 188, 188);
}

/**
 * 지역 이름 읽기 (OpenCV 없이 계산만 → 빌드 시험에서 그대로 확인).
 *  - 어느 곳인지는 글자 모양: 글자 획이 둘레보다 밝은 정도만 남겨 비교. 눈밭·흙길·밤에도 같음
 *  - 색은 존 확인용: 파랑 = 안전, 하양 = 노멀, 빨강 = 전투 (Doo 12/24)
 * 못 읽으면 null → 부르는 쪽은 예전 방식(존 글자)으로 판단.
 */
class PlaceReader(sheet: PixelFont.Gray) {
    /** [zone] = 이름 글자 색으로 본 존 (애매하면 null) */
    data class Found(val place: Place, val zone: Zone?, val score: Float)

    var other = false
        private set

    private class Tpl(val place: Place, val all: Part, val first: Part, val rest: Part?, val color: Part)
    /** 평균을 빼고 길이를 1로 맞춘 그림 조각. [dx] = 이름 왼쪽 끝에서 떨어진 거리 */
    private class Part(val dx: Int, val w: Int, val v: FloatArray)

    private val tpls = Place.values().map { p ->
        fun part(row: Int, x0: Int, x1: Int): Part {
            val w = x1 - x0
            val v = FloatArray(w * TH) { sheet.v[(row * TH + it / w) * sheet.w + x0 + it % w] }
            val m = v.average().toFloat(); var n = 0f
            for (i in v.indices) { v[i] -= m; n += v[i] * v[i] }
            n = sqrt(n); for (i in v.indices) v[i] /= n
            return Part(x0, w, v)
        }
        val r = p.ordinal * 2
        Tpl(p, part(r, 0, p.w), part(r, 0, p.w1), if (p.w1 < p.w && p != Place.INN) part(r, p.w1, p.w) else null, part(r + 1, 0, p.w))
    }

    /** 닮은 정도 -1..1 */
    private fun ncc(img: FloatArray, x: Int, y: Int, t: Part): Float {
        var s = 0f; var ss = 0f; var st = 0f
        for (j in 0 until TH) {
            var o = (y + j) * W + x + t.dx; var k = j * t.w
            repeat(t.w) { val a = img[o++]; s += a; ss += a * a; st += a * t.v[k++] }
        }
        val n = t.w * TH; val d = ss - s * s / n
        return if (d < n * 0.5f) 0f else st / sqrt(d)
    }

    /** [px] = 기준 크기로 맞춘 이름 자리 ([W]×[H], 0xRRGGBB) */
    fun read(px: IntArray): Found? {
        other = false
        var wallTop = -1f
        var townMatch = false
        val light = strokes(px)
        val color = FloatArray(px.size) { ((px[it] shr 16 and 0xff) - (px[it] and 0xff)).toFloat() }
        var best: Found? = null; var second = -1f
        for (t in tpls) {
            var top = -1f; var bx = 0; var by = 0
            for (y in 0..2 * SHIFT) for (x in 0..2 * SHIFT) { val s = ncc(light, MX + x, MY + y, t.all); if (s > top) { top = s; bx = MX + x; by = MY + y } }
            if (t.place == Place.WALL) wallTop = top
            if (t.place.town && top >= MIN) townMatch = true
            if (top < MIN) { second = maxOf(second, minOf(top, MIN)); continue }
            var s = minOf(top, ncc(light, bx, by, t.first))
            t.rest?.let { s = minOf(s, ncc(light, bx, by, it)) }
            if (s <= (best?.score ?: -1f)) { second = maxOf(second, s); continue }
            second = maxOf(second, best?.score ?: -1f)
            val c = ncc(color, bx, by, t.color)
            best = Found(t.place, when {
                t.place == Place.WALL -> Zone.NORMAL
                c >= COLOR -> Zone.COMBAT
                c <= -COLOR -> Zone.SAFE
                else -> null
            }, s)
        }
        // 글자 모양이나 색이 애매하면 모르는 것으로
        val found = best?.takeUnless {
            it.score < MIN || it.score - second < GAP || it.zone == null
        }
        if (wallTop < 0.35f && !townMatch && (found == null || found.zone == Zone.NORMAL)) {
            var count = 0
            loop@ for (y in 8..39) for (x in 8 until W) {
                if (light[y * W + x] > 40f && ++count >= 150) {
                    other = true
                    break@loop
                }
            }
        }
        return found
    }

    companion object {
        /** 이름 자리 (기준 화면): 왼쪽 위 (446, 802), 이름은 (454, 810)에서 시작 */
        const val X = 446; const val Y = 802; const val W = 228; const val H = 48
        private const val TH = 32
        private const val SHIFT = 2                       // 상하좌우로 이만큼 밀린 것까지 봄
        private const val MX = 8 - SHIFT; private const val MY = 8 - SHIFT
        private const val MIN = 0.5f
        private const val GAP = 0.12f
        private const val COLOR = 0.5f

        /** 세 색 중 가장 어두운 값에서, 7×7보다 가는 밝은 획만 남김 (모폴로지 top-hat) → 살짝 흐림 */
        private fun strokes(px: IntArray): FloatArray {
            val m = IntArray(px.size) { val c = px[it]; minOf(c shr 16 and 0xff, c shr 8 and 0xff, c and 0xff) }
            fun slide(a: IntArray, min: Boolean): IntArray {
                fun pass(a: IntArray, step: Int, n: Int, at: (Int) -> Int) = IntArray(a.size) { i ->
                    val c = at(i); var v = a[i]
                    for (k in -3..3) if (c + k in 0 until n) { val q = a[i + k * step]; v = if (min) minOf(v, q) else maxOf(v, q) }
                    v
                }
                return pass(pass(a, 1, W) { it % W }, W, H) { it / W }
            }
            val open = slide(slide(m, true), false)
            val t = IntArray(px.size) { m[it] - open[it] }
            fun at(x: Int, y: Int) = t[y.coerceIn(0, H - 1) * W + x.coerceIn(0, W - 1)]
            return FloatArray(px.size) { i ->
                val x = i % W; val y = i / W
                (at(x - 1, y - 1) + at(x + 1, y - 1) + at(x - 1, y + 1) + at(x + 1, y + 1) +
                    2 * (at(x - 1, y) + at(x + 1, y) + at(x, y - 1) + at(x, y + 1)) + 4 * at(x, y)) / 16f
            }
        }

        /** 실제 화면([w]×[h], [px] = 0xRRGGBB)에서 이름 자리를 기준 크기로 줄여(늘려) 가져옴. 넓이 평균 */
        fun crop(w: Int, h: Int, px: (Int, Int) -> Int): IntArray {
            val lm = Layout.of(w, h)
            fun spans(n: Int, from: Float, size: Int) = Array(n) { i ->
                val a = from + i * lm.s; val b = a + lm.s
                val lo = floor(a + 0.001f).toInt(); val hi = maxOf(lo, ceil(b - 0.001f).toInt() - 1)
                IntArray(hi - lo + 1) { (lo + it).coerceIn(0, size - 1) } to
                    FloatArray(hi - lo + 1) { (minOf(b, lo + it + 1f) - maxOf(a, (lo + it).toFloat())).coerceAtLeast(0.001f) }
            }
            val xs = spans(W, lm.x(X.toFloat()), w); val ys = spans(H, lm.y(Y.toFloat()), h)
            return IntArray(W * H) { i ->
                val (xi, xw) = xs[i % W]; val (yi, yw) = ys[i / W]
                var r = 0f; var g = 0f; var b = 0f; var n = 0f
                for (j in yi.indices) for (k in xi.indices) {
                    val c = px(xi[k], yi[j]); val q = xw[k] * yw[j]
                    r += (c shr 16 and 0xff) * q; g += (c shr 8 and 0xff) * q; b += (c and 0xff) * q; n += q
                }
                ((r / n + 0.5f).toInt() shl 16) or ((g / n + 0.5f).toInt() shl 8) or (b / n + 0.5f).toInt()
            }
        }

        private var font: PlaceReader? = null

        @Volatile var otherName = false
            private set

        /** 캡처 프레임에서 지역 이름 읽기. 못 읽으면 null */
        fun read(ctx: Context, img: Image): Found? {
            otherName = false
            return runCatching {
                val f = font ?: PlaceReader(PixelFont.pgm(ctx.assets.open("place.pgm").use { it.readBytes() })).also { font = it }
                val plane = img.planes[0]; val buf = plane.buffer; val rs = plane.rowStride; val ps = plane.pixelStride
                val found = f.read(crop(img.width, img.height) { x, y ->
                    val o = y * rs + x * ps
                    ((buf.get(o).toInt() and 0xff) shl 16) or ((buf.get(o + 1).toInt() and 0xff) shl 8) or (buf.get(o + 2).toInt() and 0xff)
                })
                otherName = f.other
                found
            }.getOrNull()
        }
    }
}

/**
 * 존 글자와 지역 이름을 합쳐 최종 존을 정함.
 *  - 존 글자를 못 읽었거나 '노멀'인데 이름 색이 파랑·빨강이면 이름 색을 따름
 *  - 이름이 마을이면 전투존이어도 사냥터가 아님 → 안전존으로 다룸 ([Result.townCombat] = true)
 *  - 한두 장 못 읽은 건 [HOLD]ms 동안 직전 값으로 (깜빡임 방지)
 */
class ZoneMemory {
    data class Result(val zone: Zone, val townCombat: Boolean)
    private var last = Result(Zone.UNKNOWN, false); private var lastAt = 0L
    private var townAt = 0L
    /** 이번 화면에서 존을 실제로 읽었는지 (false = 직전 값을 이어 씀) */
    var seen = false
        private set

    fun feed(z: Zone?, name: PlaceReader.Found?, t: Long): Result {
        val seen = name?.zone.let { c -> if (c != null && (z == null || (z == Zone.NORMAL && c != Zone.NORMAL))) c else z }
        this.seen = seen != null && seen != Zone.UNKNOWN
        if (name != null) townAt = if (name.place.town) t else 0L
        val town = townAt != 0L && t - townAt < HOLD
        if (seen != null) {
            last = if (seen == Zone.COMBAT && town) {
                Result(Zone.SAFE, name?.zone != Zone.SAFE)
            } else Result(seen, false)
            lastAt = t
        }
        return if (lastAt != 0L && t - lastAt < HOLD) last else Result(Zone.UNKNOWN, false)
    }
    private companion object { const val HOLD = 2000L }
}

/**
 * [target] 마을에 도착했는지. 판독을 계속 [feed]로 넣음.
 *  - 이름이 보이면 이름으로: 0.4초 이어서 보이면 [How.NAME]. 다른 마을 이름이면 아직 안 간 것
 *  - 이름을 못 읽으면 예전처럼 안전존으로: 2.5초 이어지면 [How.ZONE]
 *  - 떠나기 전부터 [target]에 있었으면([from]) 이름으로는 이동을 알 수 없음 → 안전존으로 [How.ZONE]
 */
class Arrival(private val target: Place, private val from: Place?) {
    enum class How { NAME, ZONE }
    private var nameAt = -1L; private var zoneAt = -1L

    fun feed(r: Reading?, t: Long): How? {
        val here = r?.place
        val same = from == target
        if (here == target && !same) { if (nameAt < 0) nameAt = t } else nameAt = -1
        val blind = r?.zone == Zone.SAFE && (here == null || (same && here == target))
        if (blind) { if (zoneAt < 0) zoneAt = t } else zoneAt = -1
        return when {
            nameAt >= 0 && t - nameAt >= 400 -> How.NAME
            zoneAt >= 0 && t - zoneAt >= (if (same) 400 else 2500) -> How.ZONE
            else -> null
        }
    }
}
