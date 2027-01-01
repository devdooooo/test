package com.devdooooo.hunt

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 실시간 리포트에 쌓는 것 (Doo 1/1). 기록: files/hunt_stats.json
 *  - 사냥터마다 레벨별 경험치·시간 합계 → 시간당 순위
 *  - 날짜마다 날빠·마물 획득 개수. 사냥이 중간에 끊겨도 남게 획득할 때마다 저장
 */
object HuntStats {
    /** [ms] = 사냥 + 회복 시간 (이동·구매 제외) */
    data class Ground(val place: String, val pc: Boolean, val level: Int, val n: Int, val gain: Double, val ms: Long, val huntMs: Long) {
        val perHour get() = if (ms <= 0) 0.0 else gain * 3_600_000.0 / ms
        val averageHunt get() = if (n <= 0) 0L else huntMs / n
    }

    private const val KEEP_DAYS = 40
    private class Data(val grounds: List<Ground>, val days: Map<Long, Picked>)
    private var cache: Data? = null
    private var cacheOf = ""
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "hunt_stats.json")

    private fun load(ctx: Context): Data {
        cache?.takeIf { cacheOf == file(ctx).path }?.let { return it }
        val read = runCatching {
            val o = JSONObject(file(ctx).readText())
            val g = o.getJSONArray("grounds"); val d = o.getJSONObject("days")
            Data((0 until g.length()).map { i ->
                g.getJSONObject(i).let { Ground(it.getString("place"), it.getBoolean("pc"), it.getInt("level"), it.getInt("n"), it.getDouble("gain"), it.getLong("ms"), it.getLong("huntMs")) }
            }, d.keys().asSequence().associate { k -> k.toLong() to d.getJSONArray(k).let { Picked(it.getInt(0), it.getInt(1)) } })
        }.getOrElse { Data(emptyList(), emptyMap()) }
        return read.also { cache = it; cacheOf = file(ctx).path }
    }

    private fun save(ctx: Context, data: Data) {
        cache = data; cacheOf = file(ctx).path
        runCatching {
            val g = JSONArray()
            data.grounds.forEach { g.put(JSONObject().put("place", it.place).put("pc", it.pc).put("level", it.level).put("n", it.n).put("gain", it.gain).put("ms", it.ms).put("huntMs", it.huntMs)) }
            val d = JSONObject()
            data.days.forEach { (k, v) -> d.put("$k", JSONArray().put(v.nalppa).put(v.mamul)) }
            val f = file(ctx); val tmp = File(f.path + ".tmp")
            tmp.writeText(JSONObject().put("grounds", g).put("days", d).toString())
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { DLog.i("  리포트 기록 저장 실패: $it") }
    }

    @Synchronized fun addHunt(ctx: Context, place: String, pc: Boolean, level: Int, gain: Double, huntMs: Long, restMs: Long) {
        if (level <= 0 || huntMs <= 0) return
        val data = load(ctx)
        val old = data.grounds.firstOrNull { it.place == place && it.pc == pc && it.level == level }
        val next = Ground(place, pc, level, (old?.n ?: 0) + 1, (old?.gain ?: 0.0) + gain,
            (old?.ms ?: 0L) + huntMs + restMs.coerceAtLeast(0), (old?.huntMs ?: 0L) + huntMs)
        save(ctx, Data(data.grounds.filter { it !== old } + next, data.days))
    }

    @Synchronized fun addPicked(ctx: Context, picked: Picked, at: Long = System.currentTimeMillis()) {
        if (!picked.any) return
        val data = load(ctx); val day = Report.dayStart(at)
        val days = (data.days + (day to ((data.days[day] ?: Picked()) + picked))).toSortedMap()
        while (days.size > KEEP_DAYS) days.remove(days.firstKey())
        save(ctx, Data(data.grounds, days))
    }

    /** [level] 기록만, 시간당 경험치가 높은 것부터 */
    @Synchronized fun ranking(ctx: Context, level: Int): List<Ground> =
        load(ctx).grounds.filter { it.level == level }.sortedByDescending { it.perHour }

    /** 마지막으로 기록한 레벨 (지금 레벨을 아직 못 읽었을 때) */
    @Synchronized fun lastLevel(ctx: Context): Int? = load(ctx).grounds.lastOrNull()?.level

    /** [from] 부터 [to] 전까지의 획득 개수 */
    @Synchronized fun picked(ctx: Context, from: Long, to: Long = Long.MAX_VALUE): Picked =
        load(ctx).days.entries.filter { it.key in from until to }.fold(Picked()) { a, e -> a + e.value }

    @Synchronized fun clear(ctx: Context) { cache = null; file(ctx).delete() }
}

/** 지금 하는 사냥 한 번 (화면 스레드에서만 고침) */
class HuntLive {
    /** 사냥터를 모르면 null (사냥터 안에서 시작한 경우). 순위에는 안 들어감 */
    var place: String? = null; private set
    var pc = false; private set
    var active = false; private set
    var start: Report.Exp? = null; private set
    var exp: Report.Exp? = null; private set
    var gain = 0.0; private set
    /** 사냥한 시간 */
    var ms = 0L; private set
    var picked = Picked(); private set
    /** 경험치를 처음 읽은 때까지 지난 시간. 시간당은 그 뒤부터 셈 */
    private var baseMs = 0L
    private var doubt: Report.Exp? = null
    /** (지난 시간, 얻은 %) — 그래프용 */
    val points = ArrayList<Pair<Long, Double>>()

    fun begin(place: String?, pc: Boolean) {
        this.place = place; this.pc = pc; active = true
        start = null; exp = null; gain = 0.0; ms = 0L; picked = Picked(); baseMs = 0L; doubt = null; step = 5_000L; points.clear()
    }
    fun end() { active = false }
    fun time(now: Long) { if (now > ms) ms = now }
    fun pick(p: Picked) { picked += p }

    /** 사냥 시작 경험치 (여러 번 읽어 정한 값) */
    fun base(e: Report.Exp?) { start = e; exp = e; gain = 0.0; baseMs = ms; doubt = null; points.clear(); if (e != null) points += ms to 0.0 }

    /** 한 번 읽은 값. 크게 튀거나 줄어든 값은 다음에도 비슷할 때만 받음 */
    fun read(e: Report.Exp) {
        val s = start ?: return base(e)
        val g = Report.gain(s, e) ?: return
        val near = g >= gain && g - gain <= 1.0
        if (!near) {
            val d = doubt
            val again = d != null && Report.gain(d, e)?.let { it <= 0.5 } == true
            doubt = e
            if (!again) return
        }
        doubt = null
        exp = Report.Exp(e.level ?: exp?.level, e.pct); gain = g
        val last = points.lastOrNull()
        if (last == null || ms - last.first >= step) points += ms to g
        if (points.size > 240) { val thin = points.filterIndexed { i, _ -> i % 2 == 0 }; points.clear(); points += thin; step *= 2 }
    }
    private var step = 5_000L

    /** 1분이 안 됐으면 아직 모름 */
    val perHour: Double? get() = (ms - baseMs).takeIf { start != null && it >= 60_000L }?.let { gain * 3_600_000.0 / it }
}
