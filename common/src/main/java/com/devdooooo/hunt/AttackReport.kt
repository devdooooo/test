package com.devdooooo.hunt

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

private const val SOUL_WINDOW = 4000L
private const val SOUL_DROP = 20

internal data class Attack(
    val at: Long, val why: String, val before: Int, val hp: Int, val home: Boolean,
    val place: String, val pc: Boolean, val elapsed: Long, val soul: Boolean = false
) {
    val action get() = if (home) "귀환" else "텔레포트"
}

internal fun possibleSoul(a: Attack, pending: Boolean) =
    !pending && !a.home && (a.why == "HP 급감" || a.why == "HP 기준") &&
        a.elapsed in 0..SOUL_WINDOW && a.before - a.hp in 1 until SOUL_DROP

// 소울 직전 수치까지 돌아오면 다음 감소는 공격으로 본다.
internal class SoulPeriod {
    private var at = -1L
    private var base = 0
    private var fell = false
    var recovered = false
        private set

    fun tap(time: Long, hp: Int) {
        at = time
        base = hp
        fell = false
        recovered = false
    }

    fun sample(time: Long, hp: Int) {
        if (at < 0 || time - at !in 0..SOUL_WINDOW || hp <= 0) return
        if (hp < base) fell = true
        if (fell && hp >= base) recovered = true
    }

    fun elapsed(time: Long) = if (at < 0) -1L else time - at
}

internal class SoulWatch(private var high: Int, val until: Long) {
    var safe = true
        private set
    private var skip = false
    fun soul() { skip = true }
    fun sample(at: Long, hp: Int) {
        if (at !in (until - 3000)..until || hp <= 0) return
        if (skip && hp < high) {
            high = hp
            skip = false
        }
        high = maxOf(high, hp)
        if (high - hp >= 5) safe = false
    }
}

internal data class AttackCount(val groups: Int, val tele: Int, val home: Int, val low: Int?)
internal data class AttackSummary(
    val log: List<Attack>, val total: AttackCount, val souls: Int,
    val hours: Map<Int, AttackCount>, val places: Map<String, AttackCount>, val peak: Int?
)

internal fun hourOf(at: Long) = Calendar.getInstance().apply { timeInMillis = at }.get(Calendar.HOUR_OF_DAY)

internal fun splitHours(start: Long, end: Long, part: (Long, Long) -> Unit) {
    var at = start
    while (at < end) {
        val next = Calendar.getInstance().apply {
            timeInMillis = at
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
        }.timeInMillis.coerceIn(at + 1, end)
        part(at, next - at)
        at = next
    }
}

internal fun summarize(log: List<Attack>, times: Map<Int, Long>): AttackSummary {
    val sorted = log.sortedBy { it.at }
    val hits = sorted.filterNot { it.soul }
    // 자정이나 정각을 넘긴 묶음은 첫 공격의 시간과 장소에 한 번만 반영
    val rows = hits.mapIndexed { i, a -> a to (i == 0 || a.at - hits[i - 1].at > 60000) }
    fun count(list: List<Pair<Attack, Boolean>>) = AttackCount(
        list.count { it.second }, list.count { !it.first.home }, list.count { it.first.home },
        list.minOfOrNull { it.first.hp }
    )
    val hours = rows.groupBy { hourOf(it.first.at) }.toSortedMap().mapValues { count(it.value) }
    val places = rows.groupBy { it.first.place + if (it.first.pc) " · PC방" else "" }.mapValues { count(it.value) }
    val peak = hours.keys.filter { times.getOrDefault(it, 0L) >= 600000 && hours.getValue(it).groups > 0 }
        .maxByOrNull { hours.getValue(it).groups.toDouble() / times.getValue(it) }
    return AttackSummary(sorted.asReversed(), count(rows), sorted.size - hits.size, hours, places, peak)
}

internal object AttackLog {
    private val writer = Executors.newSingleThreadExecutor()
    private const val KEEP = 30 * 86400000L
    private var cleaned = 0L

    private fun file(ctx: Context) = File(ctx.filesDir, "attacks.jsonl")
    private fun append(ctx: Context, make: () -> JSONObject) {
        runCatching {
            writer.execute {
                runCatching {
                    val f = file(ctx)
                    val now = System.currentTimeMillis()
                    if (now - cleaned >= 86400000L && f.exists()) {
                        val tmp = File(f.parentFile, "attacks.tmp")
                        tmp.bufferedWriter().use { out ->
                            f.forEachLine { line ->
                                if (runCatching { JSONObject(line).getLong("t") >= now - KEEP }.getOrDefault(false)) {
                                    out.appendLine(line)
                                }
                            }
                        }
                        if (tmp.renameTo(f)) cleaned = now
                    }
                    f.appendText(make().toString() + "\n")
                }
            }
        }
    }

    fun save(ctx: Context, a: Attack) = append(ctx) {
        JSONObject().put("t", a.at).put("why", a.why).put("before", a.before).put("hp", a.hp)
            .put("action", a.action).put("place", a.place).put("pc", a.pc).put("soulMs", a.elapsed)
    }

    fun confirm(ctx: Context, at: Long) = append(ctx) { JSONObject().put("t", at).put("soul", true) }

    fun time(ctx: Context, start: Long, end: Long) {
        splitHours(start, end) { at, ms -> append(ctx) { JSONObject().put("t", at).put("ms", ms) } }
    }

    fun read(ctx: Context, from: Long): AttackSummary {
        val times = mutableMapOf<Int, Long>()
        val log = mutableListOf<Attack>()
        val soul = mutableSetOf<Long>()
        val f = file(ctx)
        if (f.exists()) f.forEachLine { line ->
            runCatching {
                val j = JSONObject(line)
                val at = j.getLong("t")
                if (at < from) return@forEachLine
                when {
                    j.has("ms") -> {
                        val hour = hourOf(at)
                        times[hour] = (times[hour] ?: 0L) + j.getLong("ms")
                    }
                    j.optBoolean("soul") -> soul.add(at)
                    else -> log.add(Attack(at, j.getString("why"), j.getInt("before"), j.getInt("hp"),
                        j.getString("action") == "귀환", j.getString("place"), j.getBoolean("pc"), j.getLong("soulMs")))
                }
            }
        }
        return summarize(log.map { if (it.at in soul) it.copy(soul = true) else it }, times)
    }
}
