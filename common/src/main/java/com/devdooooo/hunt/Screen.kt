package com.devdooooo.hunt

import android.media.Image
import android.os.SystemClock

/** 우하단 존 글자 색: Safety(청록) / Normal(흰색) / Combat(분홍) */
enum class Zone(val label: String) { SAFE("안전존"), NORMAL("노멀존"), COMBAT("전투존"), UNKNOWN("존?") }

/** 한 프레임에서 읽은 값 */
data class Reading(
    val zone: Zone,
    val mp: Int,          // 0..100 (%)
    val hp: Int,          // 0..100 (%)
    val ats: Boolean,     // 하단 가운데 빨간 ATS 아이콘
    val atsTime: Boolean = false,   // ATS 아이콘 아래 '남은시간: n시간 n분' (ATS 사냥터에서 ATS를 켜면 잠깐 뜸)
    val at: Long = SystemClock.uptimeMillis(),
    val place: Place? = null,       // 왼쪽 아래 지역 이름 (못 읽으면 null)
    val townCombat: Boolean = false, // 마을 안 전투존. zone 은 안전존으로 다룸
    val zoneSeen: Boolean = true,   // 이번 화면에서 존을 실제로 읽음
    val otherPlace: Boolean = false // 설벽·마을과 다른 또렷한 이름
) {
    /** 기록에 남길 곳: '안전존 (오렌 마을)' */
    fun where() = (if (townCombat) "마을 안 전투존" else zone.label) + (place?.let { " (${it.label})" } ?: "")
    fun text() = "${where()} · MP ${mp}% · HP ${hp}% · ATS ${if (ats) "ON" else "OFF"}${if (atsTime) " · ATS시간" else ""}"
}

/**
 * 화면 판독. 기준값은 퍼플 녹화 실측:
 *  - MP바: 찬 칸 ≈ (65,64,75) 파란기 있는 어두운 회색, 빈 칸 ≈ (100,90,93) 밝은 회색. 오른쪽부터 비워짐
 *  - HP바: 찬 칸 빨강, 빈 칸 회색. 왼쪽부터 비워짐
 *  - 존 글자: Safety ≈ 청록(0,150,230대), Normal 흰색, Combat 분홍(230,180,190)
 *  - ATS 아이콘: 진한 빨강 원
 */
object Screen {
    private const val SAMPLES = 60

    @Volatile
    var greyHp: Boolean = false
        internal set

    private fun greyLight(c: Int): Int {
        val r = c shr 16 and 0xff
        val g = c shr 8 and 0xff
        val b = c and 0xff
        if (maxOf(r, g, b) - minOf(r, g, b) > 24) return -1
        return (r + g + b) / 3
    }

    /** 왼쪽은 비고 오른쪽은 찬 회색 HP 바 */
    internal fun greyHpPct(
        x0: Float, x1: Float, y0: Float, y1: Float,
        s: Float, avg: (Int, Int) -> Int
    ): Int? {
        if (x1 <= x0 || s <= 0f) return null
        var empty = 0
        var filled = 0
        var filledGb = 0
        var filledBc = 0
        var filledCd = 0
        var unknown = 0
        for (i in 0 until SAMPLES) {
            val t = (i + 0.5f) / SAMPLES
            val x = (x0 + (x1 - x0) * t).toInt()
            val y = y0 + (y1 - y0) * t
            val a = greyLight(avg(x, (y - 3f * s).toInt()))
            val mid = avg(x, y.toInt())
            val b = greyLight(mid)
            val c = greyLight(avg(x, (y + 3f * s).toInt()))
            val d = greyLight(avg(x, (y + 6f * s).toInt()))

            when {
                a in 140..235 && b in 100..185 &&
                    c in 55..110 && d in 28..70 &&
                    a - b >= 10 && b - c >= 30 -> {
                    if (filled > 0) return null
                    empty++
                }
                // 찬 칸은 밝기 범위로 판정하고 줄 차례는 전체 평균으로 확인
                a in 15..100 && b in 36..105 &&
                    c in 22..65 && d in 12..45 -> {
                    filled++
                    filledBc += b - c
                    filledCd += c - d
                    filledGb += (mid shr 8 and 0xff) - (mid and 0xff)
                }
                else -> {
                    unknown++
                    if (unknown > SAMPLES / 10) return null
                }
            }
        }
        if (filled == 0) return 0
        if (filledBc < filled * 12 || filledCd < filled * 6) return null
        // 어두워진 빈 바는 찬 칸과 밝기가 겹쳐도 초록과 파랑의 차이가 작음
        if (filledGb < filled * 3) return null
        return filled * 100 / (empty + filled)
    }

    /** 전체 판독과 HP 단독 판독이 같은 계산을 씀 */
    private fun hpPct(w: Int, h: Int, p: Prefs, avg: (Int, Int) -> Int): Int {
        val hx0 = p.fx(Spot.HP_L) * w; val hx1 = p.fx(Spot.HP_R) * w
        val hy0 = p.fy(Spot.HP_L) * h; val hy1 = p.fy(Spot.HP_R) * h
        var red = 0
        for (i in 0 until SAMPLES) {
            val t = (i + 0.5f) / SAMPLES
            val c = avg((hx0 + (hx1 - hx0) * t).toInt(), (hy0 + (hy1 - hy0) * t).toInt())
            if (isRed(c)) red++
        }
        if (red != 0) {
            greyHp = false
            return red * 100 / SAMPLES
        }
        val grey = greyHpPct(hx0, hx1, hy0, hy1, Layout.of(w, h).s.toFloat(), avg)
        greyHp = grey != null && grey > 0
        return grey ?: 0
    }

    fun hp(img: Image, p: Prefs): Int {
        val w = img.width; val h = img.height
        val plane = img.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride; val ps = plane.pixelStride

        fun avg(x: Int, y: Int): Int {
            var r = 0; var g = 0; var b = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = (x + dx).coerceIn(0, w - 1)
                val yy = (y + dy).coerceIn(0, h - 1)
                val o = yy * rs + xx * ps
                r += buf.get(o).toInt() and 0xff
                g += buf.get(o + 1).toInt() and 0xff
                b += buf.get(o + 2).toInt() and 0xff
            }
            return ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
        }
        return hpPct(w, h, p, ::avg)
    }

    fun read(img: Image, p: Prefs): Reading = read(img, p, null)

    fun read(img: Image, p: Prefs, knownHp: Int?): Reading {
        val w = img.width; val h = img.height
        val plane = img.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride; val ps = plane.pixelStride

        fun px(x: Int, y: Int): Int {
            val xx = x.coerceIn(0, w - 1); val yy = y.coerceIn(0, h - 1)
            val o = yy * rs + xx * ps
            return ((buf.get(o).toInt() and 0xff) shl 16) or ((buf.get(o + 1).toInt() and 0xff) shl 8) or (buf.get(o + 2).toInt() and 0xff)
        }
        /** 3x3 평균 색 */
        fun avg(x: Int, y: Int): Int {
            var r = 0; var g = 0; var b = 0
            for (dy in -1..1) for (dx in -1..1) {
                val c = px(x + dx, y + dy); r += c shr 16 and 0xff; g += c shr 8 and 0xff; b += c and 0xff
            }
            return ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
        }

        // ---- MP: 왼쪽부터 찬 칸 개수 ----
        val mx0 = p.fx(Spot.MP_L) * w; val mx1 = p.fx(Spot.MP_R) * w
        val my0 = p.fy(Spot.MP_L) * h; val my1 = p.fy(Spot.MP_R) * h
        val mp = mpPct(mx0, mx1, my0, my1, Layout.of(w, h).s, ::avg)

        // ---- HP: 빨간 칸 비율 ----
        val hp = knownHp ?: Screen.hp(img, p)

        // ---- 존 글자 색 (가운데 ±4% 폭, ±1.5% 높이) ----
        val zx = (p.fx(Spot.ZONE) * w).toInt(); val zy = (p.fy(Spot.ZONE) * h).toInt()
        val ls = Layout.of(w, h).s
        val zw = (94 * ls).toInt(); val zh = (17 * ls).toInt()
        var cyan = 0; var pink = 0; var white = 0; var n = 0
        var y = zy - zh
        while (y <= zy + zh) {
            var x = zx - zw
            while (x <= zx + zw) {
                val c = px(x, y); n++
                when (zoneColor(c)) { 1 -> cyan++; 2 -> pink++; 3 -> white++ }
                x += 2
            }
            y += 2
        }
        val need = (n * 0.025f).toInt().coerceAtLeast(8)
        val zone = when {
            cyan >= need && cyan >= pink -> Zone.SAFE
            pink >= need -> Zone.COMBAT
            white >= need -> Zone.NORMAL
            else -> Zone.UNKNOWN
        }

        // ---- ATS 아이콘 (가운데 ±1.5% 폭, ±3.2% 높이) ----
        val ax = (p.fx(Spot.ATS_ICON) * w).toInt(); val ay = (p.fy(Spot.ATS_ICON) * h).toInt()
        val aw = (35 * ls).toInt(); val ah = (35 * ls).toInt()
        var ared = 0; var an = 0
        y = ay - ah
        while (y <= ay + ah) {
            var x = ax - aw
            while (x <= ax + aw) {
                val c = px(x, y); an++
                val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
                if (r >= 150 && r - maxOf(g, b) >= 70) ared++
                x += 2
            }
            y += 2
        }
        val ats = ared >= (an * 0.03f).toInt().coerceAtLeast(6)

        // ---- ATS 남은시간 글자 (아이콘 아래 연한 주황빛 글자: 가로 ±110, 아래 28~52) ----
        val tx0 = ax - (110 * ls).toInt(); val tx1 = ax + (110 * ls).toInt()
        val ty0 = ay + (28 * ls).toInt(); val ty1 = ay + (52 * ls).toInt()
        var sal = 0; var tn = 0
        y = ty0
        while (y <= ty1) {
            var x = tx0
            while (x <= tx1) {
                val c = px(x, y); tn++
                val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
                if (r >= 150 && r - g >= 35 && r - b >= 40) sal++   // 밤에도 잡히게 (마을·설벽엔 이 색이 없음)
                x += 2
            }
            y += 2
        }
        val atsTime = sal >= (tn * 0.03f).toInt().coerceAtLeast(8)

        return Reading(zone, mp, hp, ats, atsTime)
    }

    /**
     * MP바가 찬 정도 (%). [avg] = (x, y) 둘레 3x3 평균 색.
     * 바 안의 'MP:19/405' 글자 테두리는 어두워서, 화면이 조금 흐리거나 한 줄만 밀려도 찬 칸처럼 보임 (글자 끝 = 33~40%. 12/24: MP 3%를 36%로 읽음)
     *  → 바 가운데보다 1~5px 위 다섯 줄 중 세 줄 이상이 찬 색이어야 찬 칸, 왼쪽부터 이어진 곳까지만 셈 (찬 부분의 밝은 글자 때문에 생기는 틈 6칸까지는 이어진 것)
     * 찬 부분에 흐르는 밝은 물결무늬는 틈이 6칸보다 길어서 거기서 끊겼음 (12/24: MP 86%를 66%, 90%를 43%로 읽음)
     *  → 글자가 없는 오른쪽 절반에 찬 칸이 있고, 거기까지 거의 다(90%) 조금이라도 찬 색이면 그 칸까지 찬 것 (빈 칸은 한 줄도 찬 색이 아님)
     */
    internal fun mpPct(x0: Float, x1: Float, y0: Float, y1: Float, s: Float, avg: (Int, Int) -> Int): Int {
        val rows = IntArray(SAMPLES) { i ->
            val t = (i + 0.5f) / SAMPLES
            val x = (x0 + (x1 - x0) * t).toInt(); val y = y0 + (y1 - y0) * t
            (1..5).count { mpFilled(avg(x, (y - it * s).toInt())) }
        }
        var end = 0
        for (i in 0 until SAMPLES) {
            if (i - end > MP_GAP) break
            if (rows[i] >= 3) end = i + 1
        }
        val far = (SAMPLES - 1 downTo SAMPLES / 2).firstOrNull { rows[it] >= 2 }?.plus(1) ?: 0
        if (far > end && (0 until far).count { rows[it] >= 1 } >= far * 0.9f) end = far
        return end * 100 / SAMPLES
    }
    private const val MP_GAP = 6

    /** MP바 찬 칸: 파란기(B-R ≥ 4) 이거나 어두움 */
    fun mpFilled(c: Int): Boolean {
        val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
        val a = (r + g + b) / 3
        return a in 25..95 && (b - r >= 4 || a < 80)
    }

    fun isRed(c: Int): Boolean {
        val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
        return r >= 50 && r - maxOf(g, b) >= 30
    }

    /** 1 = 청록(Safety), 2 = 분홍(Combat), 3 = 흰색(Normal), 0 = 기타 */
    fun zoneColor(c: Int): Int {
        val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
        if (b >= 150 && b - r >= 60 && g >= 100) return 1
        if (r >= 170 && r - g >= 45 && r - b >= 25) return 2
        if (minOf(r, g, b) >= 225) return 3
        return 0
    }
}
