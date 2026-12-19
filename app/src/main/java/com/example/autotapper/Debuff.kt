package com.example.autotapper

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** 디버프 1개: 아이콘이 버프 줄에 보이면 (x,y) 를 times 번, delayMs 간격으로 터치 */
data class DebuffR(val key: String, val name: String, var on: Boolean, var x: Int, var y: Int,
                   var times: Int = 1, var delayMs: Long = 300)

/**
 * 7. 디버프 감지
 *  화면 맨 위 버프 줄(화면 높이의 N%)에서 디버프 아이콘을 이미지로 찾음 (OpenCV 템플릿 매칭, 컬러)
 *  아이콘은 모양·크기가 고정이라 정확도가 높음. 실제 크기를 모르므로 60~110% 크기로 비교하고,
 *  한 번 찾은 크기는 기억해서 다음부터 빠르게 비교.
 */
object Debuff {
    val TYPES = listOf(
        "silence" to "사일런스",
        "curse_paralyze" to "커스 패럴라이즈",
        "decay_potion" to "디케이 포션"
    )
    private const val K = "debuffList"
    private val SCALES = doubleArrayOf(0.6, 0.7, 0.8, 0.9, 1.0, 1.1)

    @Volatile var testUntil = 0L
    fun testActive(now: Long) = now < testUntil

    // ---------- 설정 ----------
    fun list(ctx: Context): MutableList<DebuffR> {
        val sp = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val s = Util.screenSize(ctx)
        val w = maxOf(s.x, s.y); val h = minOf(s.x, s.y)
        val saved = sp.getString(K, null)?.let { JSONArray(it) }
        return TYPES.mapIndexed { i, (key, name) ->
            val o = (0 until (saved?.length() ?: 0)).map { saved!!.getJSONObject(it) }.firstOrNull { it.optString("key") == key }
            if (o != null) DebuffR(key, name, o.optBoolean("on", true), o.getInt("x"), o.getInt("y"),
                o.optInt("times", 1), o.optLong("delay", 300))
            else DebuffR(key, name, true, (w * 0.80).toInt(), (h * (0.45 + 0.08 * i)).toInt())
        }.toMutableList()
    }

    fun save(ctx: Context, list: List<DebuffR>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("key", it.key).put("on", it.on).put("x", it.x).put("y", it.y)
                .put("times", it.times).put("delay", it.delayMs))
        }
        ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString(K, a.toString()).apply()
    }

    // ---------- 이미지 비교 ----------
    @Volatile private var ready = false
    /** [디버프][크기] 미리 줄여 둔 아이콘 (가장자리 15% = 배경은 잘라냄) */
    private var tpl: Array<Array<Mat>>? = null
    private val bestScale = IntArray(TYPES.size) { -1 }

    @Synchronized fun init(ctx: Context): Boolean {
        if (ready) return true
        if (!OpenCVLoader.initLocal()) return false
        tpl = Array(TYPES.size) { i ->
            val bmp = ctx.assets.open("debuff/${TYPES[i].first}.png").use { BitmapFactory.decodeStream(it) }
            val rgba = Mat(); Utils.bitmapToMat(bmp, rgba)
            val rgb = Mat(); Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Array(SCALES.size) { k ->
                val t = Mat()
                Imgproc.resize(rgb, t, Size(rgb.cols() * SCALES[k], rgb.rows() * SCALES[k]), 0.0, 0.0, Imgproc.INTER_AREA)
                val m = (minOf(t.rows(), t.cols()) * 0.15).toInt()
                Mat(t, Rect(m, m, t.cols() - 2 * m, t.rows() - 2 * m)).clone()
            }
        }
        ready = true
        return true
    }

    /** 버프 줄 이미지(RGB)에서 디버프별 최고 일치율 (0~1) */
    fun scores(strip: Mat): DoubleArray {
        val t = tpl ?: return DoubleArray(TYPES.size)
        val res = Mat()
        return DoubleArray(TYPES.size) { i ->
            fun at(k: Int): Double {
                val m = t[i][k]
                if (m.rows() > strip.rows() || m.cols() > strip.cols()) return -1.0
                Imgproc.matchTemplate(strip, m, res, Imgproc.TM_CCOEFF_NORMED)
                return Core.minMaxLoc(res).maxVal
            }
            // 기억해 둔 크기로 먼저 비교 → 높게 나오면 바로 결정, 아니면 모든 크기
            val known = bestScale[i]
            if (known >= 0) { val v = at(known); if (v >= 0.8) return@DoubleArray v }
            var best = -1.0
            for (k in SCALES.indices) { val v = at(k); if (v > best) { best = v; if (v >= 0.8) bestScale[i] = k } }
            best
        }.also { res.release() }
    }
}
