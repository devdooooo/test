package com.example.autotapper

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import org.json.JSONArray
import org.json.JSONObject

/** 오토클릭 1개 — 누를 키(key, 비우면 예전 위치 x,y)와 반복 간격 */
data class AutoT(var x: Int, var y: Int, var ms: Long, var key: String = "")

/** HP 이벤트 1개: HP가 pct% 이하로 떨어지면 key 를 한 번 누름. pct+10% 넘게 회복하면 다시 준비 */
data class HpEv(var pct: Int, var key: String, var on: Boolean = true)

/**
 * 지금 누를 HP 이벤트 고르기. 한꺼번에 여러 개에 걸리면 가장 낮은 % 하나만, 높은 것은 같이 쓴 것으로 침.
 * 방금 누른 것보다 더 낮은 %(= 더 위험)면 재실행 대기를 기다리지 않고 바로 (Doo 12/25: 위험할 때 텔레포트·귀환 먼저)
 */
class HpGate {
    /** 이벤트 % → 준비됨. 없으면 준비됨 */
    private val armed = HashMap<Int, Boolean>()
    private var lastAt = 0L
    private var lastPct = 0

    fun feed(t: Long, hp: Int, events: List<HpEv>, running: Boolean, cooldown: Long): HpEv? {
        for (e in events) if (hp > e.pct + 10) armed[e.pct] = true
        val due = events.filter { hp <= it.pct && armed[it.pct] != false }.minByOrNull { it.pct } ?: return null
        if (!running || (t - lastAt < cooldown && due.pct >= lastPct)) return null
        lastAt = t; lastPct = due.pct
        events.filter { hp <= it.pct }.forEach { armed[it.pct] = false }
        return due
    }
}

/**
 * 색 감시 규칙 1개: 감시 지점 W(x,y) 의 색이 바뀌면 C(tx,ty) 터치
 *  ref == null  → 빨강 → 회색 판정 (HP바용)
 *  ref != null  → 스포이드로 저장한 기준색(0xRRGGBB)에서 벗어나면 터치
 */
data class WatchR(var x: Int, var y: Int, var tx: Int, var ty: Int, var on: Boolean = true, var ref: Int? = null)

/** 알림 규칙 1개: 키워드가 들어간 알림이 오면 key(비우면 예전 위치 x,y) 를 times 번, delayMs 간격으로 터치 (키워드 비우면 모든 알림) */
data class NotiR(var kw: String, var x: Int, var y: Int, var times: Int = 1, var delayMs: Long = 300, var key: String = "")

object Rules {
    private const val K_AUTO = "autoList"
    private const val K_WATCH = "watchList"
    private const val K_NOTI = "notiList"

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    // ---------- 오토클릭 ----------
    fun auto(ctx: Context): MutableList<AutoT> {
        val js = sp(ctx).getString(K_AUTO, null)
        if (js == null) {   // 처음 설치: 위치 없음 (아주 예전 설정이 있을 때만 옮겨오기)
            if (!sp(ctx).contains("autoTaps")) return mutableListOf()
            val p = Prefs(ctx)
            return Util.parseTaps(p.autoTaps).map { AutoT(it.first.toInt(), it.second.toInt(), p.autoInterval) }.toMutableList()
        }
        val a = JSONArray(js)
        return MutableList(a.length()) { i -> a.getJSONObject(i).run { AutoT(optInt("x"), optInt("y"), getLong("ms"), optString("key")) } }
    }

    fun saveAuto(ctx: Context, list: List<AutoT>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("x", it.x).put("y", it.y).put("ms", it.ms).put("key", it.key)) }
        sp(ctx).edit().putString(K_AUTO, a.toString()).apply()
    }

    // ---------- 색 감시 ----------
    fun watch(ctx: Context): MutableList<WatchR> {
        val js = sp(ctx).getString(K_WATCH, null)
        if (js == null) {
            if (!sp(ctx).contains("colorPoint")) return mutableListOf()
            val p = Prefs(ctx)
            val w = Util.parsePoint(p.colorPoint) ?: return mutableListOf()
            val t = Util.parseTaps(p.colorTaps).firstOrNull() ?: (w.x.toFloat() to w.y.toFloat())
            return mutableListOf(WatchR(w.x, w.y, t.first.toInt(), t.second.toInt()))
        }
        val a = JSONArray(js)
        return MutableList(a.length()) { i ->
            a.getJSONObject(i).run {
                WatchR(getInt("x"), getInt("y"), getInt("tx"), getInt("ty"),
                    optBoolean("on", true), if (has("ref")) getInt("ref") else null)
            }
        }
    }

    fun saveWatch(ctx: Context, list: List<WatchR>) {
        val a = JSONArray()
        list.forEach {
            val o = JSONObject().put("x", it.x).put("y", it.y).put("tx", it.tx).put("ty", it.ty).put("on", it.on)
            if (it.ref != null) o.put("ref", it.ref)
            a.put(o)
        }
        sp(ctx).edit().putString(K_WATCH, a.toString()).apply()
    }

    // ---------- 알림 ----------
    fun noti(ctx: Context): MutableList<NotiR> {
        val js = sp(ctx).getString(K_NOTI, null)
        if (js == null) {
            if (!sp(ctx).contains("notiTaps")) return mutableListOf()
            val p = Prefs(ctx)
            val t = Util.parseTaps(p.notiTaps).firstOrNull() ?: return mutableListOf()
            val kw = p.notiKeywords.split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "캐릭터가 공격받고 있습니다"
            return mutableListOf(NotiR(kw, t.first.toInt(), t.second.toInt()))
        }
        val a = JSONArray(js)
        return MutableList(a.length()) { i ->
            a.getJSONObject(i).run { NotiR(optString("kw"), optInt("x"), optInt("y"), optInt("times", 1), optLong("delay", 300), optString("key")) }
        }
    }

    fun saveNoti(ctx: Context, list: List<NotiR>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("kw", it.kw).put("x", it.x).put("y", it.y).put("times", it.times).put("delay", it.delayMs).put("key", it.key))
        }
        sp(ctx).edit().putString(K_NOTI, a.toString()).apply()
    }

    // ---------- HP 이벤트 ----------
    private const val K_HP = "hpEvents"

    /** HP 이벤트 목록 (pct 높은 순으로 보여줌) */
    fun hpEvents(ctx: Context): MutableList<HpEv> {
        val js = sp(ctx).getString(K_HP, null)
            // 예전 '물약 C + 기준%' 설정이 있으면 그 %로 이벤트 1개 (키는 새로 골라야 함)
            ?: return if (watch(ctx).isNotEmpty()) mutableListOf(HpEv(Prefs(ctx).hpThreshold, "")) else mutableListOf()
        val a = JSONArray(js)
        return MutableList(a.length()) { i -> a.getJSONObject(i).run { HpEv(optInt("pct", 50), optString("key"), optBoolean("on", true)) } }
    }

    fun saveHp(ctx: Context, list: List<HpEv>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("pct", it.pct).put("key", it.key).put("on", it.on)) }
        sp(ctx).edit().putString(K_HP, a.toString()).apply()
    }

    fun rgb(c: Int) = "RGB(${(c shr 16) and 0xff},${(c shr 8) and 0xff},${c and 0xff})"
}

/** 설정 프로필: 현재 설정 전체를 이름 붙여 저장 / 불러오기 */
object Profiles {
    /** 프로필에 넣지 않는 값 (실행 상태, 진단용 기록) */
    private val SKIP = setOf("running", "lastColor", "lastNoti", "overlayError", "profileName", "admin")

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    private fun cfg(ctx: Context) = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun names(ctx: Context): List<String> = store(ctx).all.keys.sorted()

    fun save(ctx: Context, name: String) {
        val o = JSONObject()
        cfg(ctx).all.forEach { (k, v) ->
            if (k in SKIP || v == null) return@forEach
            val t = when (v) { is Boolean -> "b"; is Long -> "l"; is Int -> "i"; is Float -> "f"; else -> "s" }
            o.put(k, JSONObject().put("t", t).put("v", v))
        }
        store(ctx).edit().putString(name, o.toString()).apply()
        Prefs(ctx).profileName = name
    }

    fun load(ctx: Context, name: String): Boolean {
        val js = store(ctx).getString(name, null) ?: return false
        val o = JSONObject(js)
        val e = cfg(ctx).edit()
        o.keys().forEach { k ->
            if (k in SKIP) return@forEach
            val it = o.getJSONObject(k)
            when (it.getString("t")) {
                "b" -> e.putBoolean(k, it.getBoolean("v"))
                "l" -> e.putLong(k, it.getLong("v"))
                "i" -> e.putInt(k, it.getInt("v"))
                "f" -> e.putFloat(k, it.getDouble("v").toFloat())
                else -> e.putString(k, it.getString("v"))
            }
        }
        e.putString("profileName", name)
        e.commit()
        return true
    }

    fun delete(ctx: Context, name: String) {
        store(ctx).edit().remove(name).apply()
        if (Prefs(ctx).profileName == name) Prefs(ctx).profileName = ""
    }
}

/** 감지되어 터치할 때 진동 / 소리 */
object Feedback {
    private var tone: ToneGenerator? = null

    fun fire(ctx: Context) {
        val p = Prefs(ctx)
        if (p.vibrate) runCatching {
            val v = if (Build.VERSION.SDK_INT >= 31)
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(250)
        }
        if (p.sound) runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
        }
    }
}
