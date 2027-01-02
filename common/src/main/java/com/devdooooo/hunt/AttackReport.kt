package com.devdooooo.hunt

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

internal data class Attack(
    val at: Long, val why: String, val before: Int, val hp: Int, val home: Boolean,
    val place: String, val pc: Boolean, val elapsed: Long, val soul: Boolean = false
) {
    val action get() = if (home) "귀환" else "텔레포트"
}

/** [soul] = 텔레포트 판단이 소울로 깎인 HP를 봐주던 중 (회복 전, 최대 4초). 기준은 [SoulDrop] 과 같이 씀 */
internal fun possibleSoul(a: Attack, pending: Boolean, soul: Boolean) =
    soul && !pending && !a.home && (a.why == "HP 급감" || a.why == "HP 기준") &&
        a.before - a.hp in 1 until SoulDrop.DROP_PCT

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

/**
 * 디버프 한 건 (감지부터 결과까지). 실제로 한 행동만 참. [names] = 함께 걸린 디버프 이름들
 * [stuck] = 안 풀린 것을 확인함, [gone] = 풀린 것을 확인함, 둘 다 아니면 결과 모름
 */
internal data class DebuffHit(
    val at: Long, val names: List<String>, val place: String, val pc: Boolean,
    val tele: Boolean = false, val remove: Boolean = false, val home: Boolean = false,
    val stuck: Boolean = false, val gone: Boolean = false
) {
    val action get() = listOfNotNull("텔레포트".takeIf { tele }, "리무브".takeIf { remove }, "귀환".takeIf { home }).joinToString(" → ")
    val result get() = when {
        gone -> if (home) "마을에서 풀림" else "풀림"
        stuck -> "안 풀림"
        else -> "결과 모름"
    }
}

/** 같은 디버프가 이어지는 동안은 한 건으로 묶어 [write]로 남김. 기록이 실패해도 사냥에는 영향 없음 */
internal class DebuffTrack(private val clock: () -> Long, private val write: (JSONObject) -> Unit) {
    private var key = 0L
    private var open = false
    private var lastSeen = 0L
    private val names = linkedSetOf<String>()
    private val done = mutableSetOf<String>()

    private fun put(fill: JSONObject.() -> Unit) = write(JSONObject().put("t", key).apply(fill))
    private fun list(values: Collection<String>) = JSONArray().apply { values.forEach { put(it) } }

    /** 사냥 중 감지. 결과 없이 끊긴 건의 디버프가 [SAME_MS] 안에 다시 보이면 같은 건 */
    fun seen(found: List<String>, place: String, pc: Boolean) {
        runCatching {
            if (found.isEmpty()) return
            val now = clock()
            if (open && now - lastSeen in 0..SAME_MS && found.any { it in names }) { still(found); return }
            key = maxOf(now, key + 1)
            lastSeen = now
            open = true
            names.clear(); names.addAll(found); done.clear()
            put { put("debuff", list(found)).put("place", place).put("pc", pc) }
        }
    }

    /** 처리하는 동안 아직 보이는 디버프. 새로 보인 이름은 같은 건에 더함 */
    fun still(found: List<String>) {
        runCatching {
            if (!open || found.isEmpty()) return
            lastSeen = clock()
            val more = found.filter { names.add(it) }
            if (more.isNotEmpty()) put { put("debuffMore", list(more)) }
        }
    }

    private fun mark(what: String) {
        runCatching { if (open && done.add(what)) put { put("debuffDid", what) } }
    }
    fun tele() = mark("tele")
    fun remove() = mark("remove")
    fun home() = mark("home")
    fun stuck() = mark("stuck")
    fun gone() { mark("gone"); open = false }
    /** 더 이어 볼 수 없음 → 지금까지 적은 것으로 끝 */
    fun end() { open = false }

    companion object { const val SAME_MS = 12_000L }
}

internal data class AttackCount(val groups: Int, val tele: Int, val home: Int, val low: Int?)
internal data class AttackSummary(
    val log: List<Attack>, val total: AttackCount, val souls: Int,
    val hours: Map<Int, AttackCount>, val places: Map<String, AttackCount>, val peak: Int?,
    val debuffs: List<DebuffHit> = emptyList()
) {
    /** 종류별·시간대별 횟수. 함께 걸린 것은 각각 셈 */
    val debuffCounts = debuffs.flatMap { it.names }.groupingBy { it }.eachCount()
    val debuffHours = debuffs.groupBy { hourOf(it.at) }.mapValues { (_, list) -> list.sumOf { it.names.size } }
}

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

internal fun summarize(log: List<Attack>, times: Map<Int, Long>, debuffs: List<DebuffHit> = emptyList()): AttackSummary {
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
    return AttackSummary(sorted.asReversed(), count(rows), sorted.size - hits.size, hours, places, peak,
        debuffs.sortedByDescending { it.at })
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

    fun debuff(ctx: Context, line: JSONObject) = append(ctx) { line }

    fun time(ctx: Context, start: Long, end: Long) {
        splitHours(start, end) { at, ms -> append(ctx) { JSONObject().put("t", at).put("ms", ms) } }
    }

    /** 아직 안 쓴 기록까지 지워지게 쓰기와 같은 차례로 */
    fun clear(ctx: Context) { runCatching { writer.execute { runCatching { file(ctx).delete() } } } }

    fun read(ctx: Context, from: Long): AttackSummary {
        val times = mutableMapOf<Int, Long>()
        val log = mutableListOf<Attack>()
        val soul = mutableSetOf<Long>()
        val debuffs = linkedMapOf<Long, DebuffHit>()
        fun names(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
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
                    j.has("debuff") -> debuffs[at] = DebuffHit(at, names(j.getJSONArray("debuff")), j.getString("place"), j.getBoolean("pc"))
                    // 시작 줄이 없으면(기록 지우기) 버림
                    j.has("debuffMore") -> debuffs[at]?.let { debuffs[at] = it.copy(names = (it.names + names(j.getJSONArray("debuffMore"))).distinct()) }
                    j.has("debuffDid") -> debuffs[at]?.let {
                        debuffs[at] = when (j.getString("debuffDid")) {
                            "tele" -> it.copy(tele = true)
                            "remove" -> it.copy(remove = true)
                            "home" -> it.copy(home = true)
                            "stuck" -> it.copy(stuck = true)
                            "gone" -> it.copy(gone = true)
                            else -> it
                        }
                    }
                    else -> log.add(Attack(at, j.getString("why"), j.getInt("before"), j.getInt("hp"),
                        j.getString("action") == "귀환", j.getString("place"), j.getBoolean("pc"), j.getLong("soulMs")))
                }
            }
        }
        return summarize(log.map { if (it.at in soul) it.copy(soul = true) else it }, times, debuffs.values.toList())
    }
}
