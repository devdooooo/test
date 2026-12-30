package com.devdooooo.hunt

// 공간의 일그러짐 입장에서 '지금 누를지'를 정하는 부분 (화면·폰 없이 시험할 수 있게 따로 둠)

/** 이름표가 흐려도 자리가 이만큼 넉넉하면(가림·가장자리에서 떨어진 거리, 눌리는 네모 중 보이는 비율) 두 장만 보고 누름 */
const val PORTAL_WIDE_FREE = 30f
const val PORTAL_WIDE_VIS = 0.5f

/** 이름표 글자가 이만큼 또렷하면(흐리게 해서 비교하지 않고) 한 장만 보고 바로 누름 */
const val PORTAL_CLEAR_LABEL = 0.6

/** 누른 뒤 이만큼 기다려도 대화창이 없으면 터치가 씹힌 것 → 다른 자리를 누름 (실측: 열릴 때는 0.38~0.63초) */
const val PORTAL_OPEN_MS = 700L

/**
 * 고른 자리를 지금 눌러도 되는지. [free] < [min] 이면 다 가려진 것 → 안 누름.
 * 이름표가 또렷하면([clear]) 바로. 흐리면 엉뚱한 곳일 수 있어 넉넉할 때나, 바로 앞 화면에서도 비어 있었을 때만([okBefore])
 */
fun portalTapNow(free: Float, vis: Float, min: Float, okBefore: Boolean, clear: Boolean = false): Boolean =
    free >= min && (clear || okBefore || (free >= PORTAL_WIDE_FREE && vis >= PORTAL_WIDE_VIS))

/** 먼저 누를 모서리 (포탈 가운데에서 좌우·위아래, 기준 화면 px). 눌리는 끝(좌우 105, 위 141, 아래 134)에서 40 넘게 안쪽 */
const val PORTAL_CORNER_X = 62
const val PORTAL_CORNER_Y = 90

/**
 * 누를 모서리 (가운데 기준 좌우·위아래). 비어 있고([open]) 아직 안 눌러 본([tried]) 곳이 없으면 null.
 * 하얀 몹은 색으로 못 가려내서 가운데를 고르면 몹을 침 (Doo 12/30) → 가운데를 피해 모서리부터.
 * 안 열렸으면 마지막에 누른 곳의 대각선 반대쪽, 아니면 몬스터 없는 원본 [clean]과 둘레 무늬가 가장 비슷한 곳.
 * [gray] = 포탈을 감싸는 [w]×[h] 밝기 그림. 밤낮 밝기 차이는 전체 차이의 중간값을 빼서 맞춤
 */
fun portalCorner(gray: ByteArray, clean: ByteArray?, w: Int, h: Int, tried: List<Pair<Float, Float>>, open: (Int, Int) -> Boolean): Pair<Int, Int>? {
    fun same(c: Pair<Int, Int>, t: Pair<Float, Float>) = Math.abs(c.first - t.first) <= 6 && Math.abs(c.second - t.second) <= 6
    val all = listOf(-PORTAL_CORNER_X to PORTAL_CORNER_Y, PORTAL_CORNER_X to PORTAL_CORNER_Y, -PORTAL_CORNER_X to -PORTAL_CORNER_Y, PORTAL_CORNER_X to -PORTAL_CORNER_Y)
    val left = all.filter { c -> open(w / 2 + c.first, h / 2 + c.second) && tried.none { same(c, it) } }
    val across = tried.lastOrNull()?.let { t -> left.firstOrNull { same(it, -t.first to -t.second) } }
    if (across != null || left.size < 2 || clean == null) return across ?: left.firstOrNull()
    val hist = IntArray(511)
    fun diff(i: Int) = (gray[i].toInt() and 255) - (clean[i].toInt() and 255)
    for (i in 0 until w * h) hist[diff(i) + 255]++
    var mid = 0; var acc = hist[0]
    while (acc < w * h / 2) acc += hist[++mid]
    val base = mid - 255
    return left.minByOrNull { (cx, cy) ->
        var sum = 0L; var cnt = 0
        for (y in maxOf(0, h / 2 + cy - PORTAL_CORNER_LOOK)..minOf(h - 1, h / 2 + cy + PORTAL_CORNER_LOOK))
            for (x in maxOf(0, w / 2 + cx - PORTAL_CORNER_LOOK)..minOf(w - 1, w / 2 + cx + PORTAL_CORNER_LOOK)) { sum += Math.abs(diff(y * w + x) - base); cnt++ }
        sum.toDouble() / cnt
    }
}
/** 모서리 둘레를 이만큼(반 너비) 원본과 비교 */
const val PORTAL_CORNER_LOOK = 30

/**
 * 흐린 이름표 아래에 진짜 일그러짐 몸통이 있는지. [rgb] = 이름표 기준 타원을 감싸는 [w]×[h] 그림 (한 점에 3바이트).
 * 흐리게 비교하면 글자가 없는 화면에서도 0.5를 넘는 곳이 늘 하나쯤 나옴 (녹화 1초 2장: 이름표 없는 장면 대부분에서 0.50~0.61) →
 * 접는 폰에서 그 자리를 포탈로 알고 눌렀음 (12/25 리포트: 밝기 28~35인 바닥). 진짜는 타원 안의 10% 이상이 보라색, 가짜는 0~1%
 */
fun portalBody(rgb: ByteArray, w: Int, h: Int): Boolean {
    val rx = w * 74.0 / 188; val ry = h * 114.0 / 228; val t = Math.toRadians(-22.0); val c = Math.cos(t); val s = Math.sin(t)
    var all = 0; var purple = 0; var sum = 0L
    for (y in 0 until h) for (x in 0 until w) {
        val dx = x + 0.5 - w / 2.0; val dy = y + 0.5 - h / 2.0
        val u = (dx * c + dy * s) / rx; val v = (dy * c - dx * s) / ry
        if (u * u + v * v > 1) continue
        val i = (y * w + x) * 3
        val r = rgb[i].toInt() and 255; val g = rgb[i + 1].toInt() and 255; val b = rgb[i + 2].toInt() and 255
        all++; sum += r + g + b
        if (b - g >= 12 && r - g >= 3) purple++
    }
    return all > 0 && purple >= all * PORTAL_PURPLE && sum >= all * 3L * PORTAL_BRIGHT
}
/** 타원 안의 보라색 비율과 평균 밝기의 최소 */
const val PORTAL_PURPLE = 0.04
const val PORTAL_BRIGHT = 60

/** 보라색 덩어리가 일그러짐만큼 큰지 ([area] = 실제 화면 px, [sc] = 배율). 12/25 접는 폰: 열린 것 10030~18870, 떠 있는 아이콘 3000 */
fun portalBlobBig(area: Double, sc: Float) = area >= 3500.0 * sc * sc
/** 두 화면의 보라색이 같은 자리인지 */
fun portalBlobSame(a: Hit, b: Hit, sc: Float) = Math.abs(a.x - b.x) <= 30 * sc && Math.abs(a.y - b.y) <= 30 * sc
/** 보라색 가운데를 눌러 안 열리면 몹에 가린 것 → 그다음에 누를 곳 (기준 화면 px) */
val PORTAL_BLOB_OFF = listOf(0f to 0f, 30f to -45f, -30f to 45f)

/** 포탈 앞에서 걸린 시간 (로그용). 도착한 때부터 셈 */
class PortalClock {
    private var from = 0L; private var tap = 0L; private var open = 0L
    fun arrived(now: Long) { from = now; tap = 0; open = 0 }
    fun tapped(now: Long) { if (tap == 0L) tap = now }
    fun opened(now: Long) { open = now }
    /** 도착을 못 봤으면(포탈 앞에서 바로 시작) null */
    fun text(now: Long): String? {
        if (from == 0L || tap == 0L || open == 0L) return null
        fun s(t: Long) = "%.2f".format(java.util.Locale.US, (t - from) / 1000f)
        return "포탈 시간: 도착 → 누름 ${s(tap)} · 대화창 ${s(open)} · 내딛음 ${s(now)}초".also { from = 0 }
    }
}

/**
 * '발을 내딛는다'를 누른 뒤: 대화창이 닫혔으면 GONE, 그대로면 [RETAP]ms 뒤 한 번 더 누름(AGAIN), 그래도 그대로면 STUCK.
 * 터치가 씹힌 것을 5초 동안 모르고 포탈 앞에 서 있거나 '이용 시간 끝'으로 잘못 보지 않게 함
 */
class StepWatch(private var tapAt: Long) {
    enum class Act { WAIT, AGAIN, GONE, STUCK }
    private var taps = 1

    fun feed(now: Long, shown: Boolean): Act = when {
        !shown -> Act.GONE
        now - tapAt < RETAP -> Act.WAIT
        taps >= MAX_TAPS -> Act.STUCK
        else -> { taps++; tapAt = now; Act.AGAIN }
    }

    /** 이동 직전에 ATS 를 누르면 씹힘 → 마지막으로 누른 뒤 [min]ms 가 되려면 더 기다릴 시간 */
    fun left(now: Long, min: Long) = (min - (now - tapAt)).coerceAtLeast(0)

    companion object { const val RETAP = 700L; const val MAX_TAPS = 2 }
}
