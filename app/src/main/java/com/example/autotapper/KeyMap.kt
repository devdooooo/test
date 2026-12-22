package com.example.autotapper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.widget.Toast
import org.json.JSONObject
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

/**
 * 퍼플 화면 버튼(단축키). tpl = assets/keys/ 글자 이미지 (없으면 아직 자동으로 못 찾음 — F4는 화면에 버튼이 없어서 이미지 없음)
 * danger = 잘못 누르면 곤란한 버튼(게임 종료). 위치는 찾아 두지만 사용자가 직접 고를 때만 씀 (고를 때 한 번 더 확인)
 */
enum class PKey(val label: String, val tpl: String?, val danger: Boolean = false) {
    F1("F1", "KEY_F1"), F2("F2", "KEY_F2"), F3("F3", "KEY_F3"), F4("F4", null),
    F5("F5", "KEY_F5"), F6("F6", "KEY_F6"), F7("F7", "KEY_F7"), F8("F8", "KEY_F8"),
    F9("F9", "KEY_F9"), F10("F10", "KEY_F10"), F11("F11", "KEY_F11"), F12("F12", "KEY_F12"),
    INVEN("인벤토리", "KEY_INVEN"), ATS("ATS", "KEY_ATS"), ALTG("Alt+G", "KEY_ALTG"), TAB("Tab", "KEY_TAB"),
    ESC("ESC", "KEY_ESC"), MAGIC("마법", "KEY_MAGIC"), PICKUP("줍기", "KEY_PICKUP"), CHAR("캐릭터정보", "KEY_CHAR"),
    SET("설정", "KEY_SET"), QUIT("게임종료", "KEY_QUIT", danger = true);

    companion object {
        fun of(name: String?): PKey? = values().firstOrNull { it.name == name }
        val FINDABLE = values().filter { it.tpl != null }
    }
}

/**
 * 키설정: 퍼플 버튼 위치를 화면에서 자동으로 찾아 저장하고, 기능들은 위치 대신 키를 골라 씀.
 *  찾기 = 턴사냥과 같은 방식 — 흑백 글자 이미지를 여러 배율로 맞춰 보고(F키 등으로 배율을 정한 뒤 버튼마다 0.8~1.1배 더),
 *  0.86 이상이면 찾음. 비슷한 글자(F1·F11)가 같은 버튼을 가리키면 점수 높은 쪽만.
 *  저장: cfg "keyMap" = {"F7":[x,y], …} (실제 화면 좌표)
 */
object KeyMap {
    private const val K = "keyMap"
    private const val K_AT = "keyMapAt"
    private const val CH = 1080

    /** [키 자동 찾기] 요청 시각 (0 = 없음). CaptureService 가 다음 화면에서 찾음 */
    @Volatile var requestAt = 0L
    @Volatile var busy = false

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun all(ctx: Context): Map<PKey, Pair<Int, Int>> = runCatching {
        val o = JSONObject(sp(ctx).getString(K, "{}") ?: "{}")
        o.keys().asSequence().mapNotNull { k ->
            val a = o.getJSONArray(k); PKey.of(k)?.let { it to (a.getInt(0) to a.getInt(1)) }
        }.toMap()
    }.getOrDefault(emptyMap())

    fun foundAt(ctx: Context): Long = sp(ctx).getLong(K_AT, 0L)

    private fun saveAll(ctx: Context, m: Map<PKey, Pair<Int, Int>>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k.name, org.json.JSONArray().put(v.first).put(v.second)) }
        sp(ctx).edit().putString(K, o.toString()).putLong(K_AT, System.currentTimeMillis()).apply()
    }

    fun clear(ctx: Context) { sp(ctx).edit().remove(K).remove(K_AT).apply() }

    /** 키 이름 → 누를 위치. 저장된 게 없으면 null */
    fun pos(ctx: Context, key: String): Pair<Float, Float>? =
        PKey.of(key)?.let { all(ctx)[it] }?.let { it.first.toFloat() to it.second.toFloat() }

    private val warnedAt = HashMap<String, Long>()
    private val mainH = android.os.Handler(android.os.Looper.getMainLooper())

    /** 키 위치를 몰라 건너뜀 → 알림 (같은 키는 10초에 한 번) */
    fun warnMissing(ctx: Context, key: String, what: String) {
        val now = SystemClock.uptimeMillis()
        synchronized(warnedAt) {
            if (now - (warnedAt[key] ?: -100_000L) < 10_000) return
            warnedAt[key] = now
        }
        val label = PKey.of(key)?.label ?: "키 없음"
        ALog.i("⚠ $what: ${label} 버튼 위치를 몰라서 건너뜀")
        mainH.post {
            Toast.makeText(ctx.applicationContext,
                if (PKey.of(key) == null) "$what: 누를 키를 정해 주세요 (앱 설정)" else "$what: $label 버튼을 못 찾았어요 — 키설정에서 [키 자동 찾기]를 눌러 주세요",
                Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 기능이 누를 위치: key 가 있으면 저장된 키 위치, key 가 비어 있으면 예전 방식 위치(legacy).
     * 못 찾으면 알림 띄우고 null (그 기능만 건너뜀)
     */
    fun resolve(ctx: Context, key: String, legacyX: Int, legacyY: Int, what: String): Pair<Float, Float>? {
        if (key.isEmpty()) {
            if (legacyX < 0 || legacyY < 0) { warnMissing(ctx, key, what); return null }
            return legacyX.toFloat() to legacyY.toFloat()
        }
        return pos(ctx, key) ?: run { warnMissing(ctx, key, what); null }
    }

    // ---------- 자동 찾기 ----------
    @Volatile private var ready = false
    private val tpls = HashMap<PKey, Mat>()

    @Synchronized private fun init(ctx: Context): Boolean {
        if (ready) return true
        if (!OpenCVLoader.initLocal()) return false
        for (k in PKey.FINDABLE) {
            val m = runCatching {
                val bmp = ctx.assets.open("keys/${k.tpl}.png").use { BitmapFactory.decodeStream(it) }
                val rgba = Mat(); Utils.bitmapToMat(bmp, rgba)
                val g = Mat(); Imgproc.cvtColor(rgba, g, Imgproc.COLOR_RGBA2GRAY); rgba.release(); g
            }.getOrNull() ?: continue
            tpls[k] = m
        }
        ready = tpls.isNotEmpty()
        return ready
    }

    /** 화면 비트맵(실제 화면 w×h, 가로)에서 버튼을 모두 찾아 저장. 찾은 키 목록을 돌려줌 */
    fun locate(ctx: Context, bmp: Bitmap, w: Int, h: Int): Map<PKey, Pair<Int, Int>>? {
        if (!init(ctx)) return null
        // 게임 높이 기준 배율 (기준 = 높이 1080)
        val gh = if (w.toLong() * 3 >= h.toLong() * 4) h.toFloat() else w * 3f / 4f
        val s = gh / CH
        val crop = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createBitmap(bmp, 0, 0, w, h)
        val rgba = Mat(); Utils.bitmapToMat(crop, rgba)
        if (crop !== bmp) crop.recycle()
        val g0 = Mat(); Imgproc.cvtColor(rgba, g0, Imgproc.COLOR_RGBA2GRAY); rgba.release()
        val f: Mat
        if (abs(s - 1f) < 0.01f) f = g0
        else { f = Mat(); Imgproc.resize(g0, f, Size(w / s.toDouble(), h / s.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA); g0.release() }
        fun at(t: Mat, sc: Double): Pair<Double, Point>? {
            val tt = if (sc == 1.0) t else Mat().also { Imgproc.resize(t, it, Size(), sc, sc, if (sc < 1) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR) }
            if (tt.cols() > f.cols() || tt.rows() > f.rows() || tt.cols() < 8) { if (tt !== t) tt.release(); return null }
            val res = Mat()
            Imgproc.matchTemplate(f, tt, res, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(res); res.release()
            val c = Point(mm.maxLoc.x + tt.cols() / 2.0, mm.maxLoc.y + tt.rows() / 2.0)
            if (tt !== t) tt.release()
            return mm.maxVal to c
        }
        try {
            // 1) 배율 정하기: 여러 버튼으로 맞춰 보고 가장 잘 맞는 4개 평균이 높은 배율 (버튼 배치가 사람마다 달라서)
            val probe = listOf(PKey.F1, PKey.F5, PKey.F9, PKey.F11, PKey.ESC, PKey.ATS, PKey.ALTG, PKey.INVEN, PKey.MAGIC).mapNotNull { tpls[it] }
            var bestSc = 1.0; var bestAvg = -1.0
            fun tryScale(sc: Double) {
                val avg = probe.mapNotNull { at(it, sc)?.first }.sortedDescending().take(4).average()
                if (avg > bestAvg) { bestAvg = avg; bestSc = sc }
            }
            var sc = 0.3
            while (sc <= 1.4001) { tryScale(sc); sc += 0.1 }
            val c0 = bestSc
            for (d in doubleArrayOf(-0.05, 0.05)) tryScale(c0 + d)
            ALog.i("🔍 키 찾기 배율 %.2f (점수 %.2f)".format(bestSc, bestAvg))
            // 2) 버튼마다 조금 작게·크게 더 맞춰 보고 가장 잘 맞는 값
            val hits = tpls.mapNotNull { (k, t) ->
                var best: Pair<Double, Point>? = null
                for (r in doubleArrayOf(1.0, 0.95, 0.9, 0.85, 0.8, 1.05, 1.1)) {
                    val hit = at(t, bestSc * r) ?: continue
                    if (best == null || hit.first > best.first) best = hit
                }
                best?.let { Triple(k, it.first, it.second) }
            }.sortedByDescending { it.second }
            val out = LinkedHashMap<PKey, Pair<Int, Int>>()
            val near = 30 * bestSc * s
            for ((k, score, c) in hits) {
                ALog.i("🔍 ${k.label} %.2f".format(score))
                if (score < 0.86) continue
                val x = (c.x * s).toInt(); val y = (c.y * s).toInt()
                if (out.values.none { abs(it.first - x) < near && abs(it.second - y) < near }) out[k] = x to y
            }
            if (out.size >= 3) saveAll(ctx, out)   // 창이 버튼을 가린 화면 등에서 몇 개만 찾으면 저장 안 함
            return out
        } finally { f.release() }
    }
}
