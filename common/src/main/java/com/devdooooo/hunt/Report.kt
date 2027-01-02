package com.devdooooo.hunt

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * ATS 리포트: 한 바퀴마다 경험치를 기록하고 1회당 · 시간당 · 일간 · 주간 (· 월간)으로 정리.
 * 기록: files/report.jsonl — 한 줄에 한 바퀴
 *   {end, turnMs, huntMs, gain, lv0, exp0, lv1, exp1}
 *   lv = 레벨(못 읽으면 없음), exp = 그 레벨 안의 % (소수 4자리), gain = 얻은 경험치 %
 * 실제 경험치 값은 화면에 없어서 %로만 계산: 레벨이 오르면 (100 - 시작%) + (오른 레벨 - 1) × 100 + 끝%
 *   예) 45레벨 90.9555% → 46레벨 10.9555% = 9.0445 + 10.9555 = +20.0000%
 * 표시 형식: 'Lv.56 45.2323%' / 얻은 양 '+20.0000%'
 */
object Report {
    /** 화면에서 읽은 경험치: 레벨(못 읽으면 null) + 그 레벨 안의 % */
    data class Exp(val level: Int?, val pct: Double) {
        fun text() = (if (level != null) "Lv.$level " else "") + "%.4f%%".format(pct)
    }

    data class Turn(val end: Long, val turnMs: Long, val huntMs: Long, val gain: Double, val from: Exp? = null, val to: Exp? = null,
        /** 하루 합계로 줄인 줄이면 합친 판 수, 자세한 줄이면 0 */
        val days: Int = 0,
        /** 이번 사냥의 날빠·마물 획득 개수 (채팅에서 셈) */
        val nalppa: Int = 0, val mamul: Int = 0) {
        val n get() = days.coerceAtLeast(1)
    }

    data class Undead(val end: Long, val tries: Int, val hit: Int, val miss: Int, val up: Int, val same: Int, val cooldown: Boolean = false, val day: Boolean = false)

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "report.jsonl")

    /** 한 판씩 자세히 남기는 개수. 더 오래된 판은 하루 합계 한 줄로 줄임 → 일간·주간·월간 합계는 그대로 */
    internal const val KEEP = 100

    private fun <T> compact(list: List<T>, rolled: (T) -> Boolean, key: (T) -> Any, merge: (T, T) -> T, mark: (T) -> T): List<T> {
        var extra = list.count { !rolled(it) } - KEEP
        if (extra <= 0) return list
        val days = LinkedHashMap<Any, T>(); val recent = ArrayList<T>()
        for (row in list) {
            if (!rolled(row) && extra <= 0) { recent += row; continue }
            if (!rolled(row)) extra--
            val k = key(row); val next = if (rolled(row)) row else mark(row)
            days[k] = days[k]?.let { merge(it, next) } ?: next
        }
        return days.values + recent
    }

    internal fun compactTurns(list: List<Turn>) = compact(list.sortedBy { it.end }, { it.days > 0 }, { dayStart(it.end) }, { a, b ->
        Turn(b.end, a.turnMs + b.turnMs, a.huntMs + b.huntMs, a.gain + b.gain, a.from, b.to, a.n + b.n, a.nalppa + b.nalppa, a.mamul + b.mamul)
    }, { it.copy(days = 1) }).sortedBy { it.end }

    internal fun compactUndeads(list: List<Undead>) = compact(list.sortedBy { it.end }, { it.day }, { dayStart(it.end) to it.cooldown }, { a, b ->
        Undead(maxOf(a.end, b.end), a.tries + b.tries, a.hit + b.hit, a.miss + b.miss, a.up + b.up, a.same + b.same, a.cooldown, true)
    }, { it.copy(day = true) }).sortedBy { it.end }

    private fun line(u: Undead) = JSONObject().put("undead", 1).put("end", u.end).put("tries", u.tries).put("cooldown", u.cooldown)
        .put("hit", u.hit).put("miss", u.miss).put("up", u.up).put("same", u.same).apply { if (u.day) put("day", true) }.toString()

    private fun line(t: Turn) = JSONObject().put("end", t.end).put("turnMs", t.turnMs).put("huntMs", t.huntMs).put("gain", t.gain).apply {
        t.from?.let { e -> e.level?.let { put("lv0", it) }; put("exp0", e.pct) }
        t.to?.let { e -> e.level?.let { put("lv1", it) }; put("exp1", e.pct) }
        if (t.days > 0) put("days", t.days)
        if (t.nalppa > 0) put("nalppa", t.nalppa)
        if (t.mamul > 0) put("mamul", t.mamul)
    }.toString()

    /** 줄일 것이 있을 때만 새 파일에 다 쓴 뒤 바꿈 (쓰다가 꺼져도 옛 기록이 남음) */
    private fun trim(ctx: Context) {
        val turns = all(ctx); val undeads = undeads(ctx)
        val t2 = compactTurns(turns); val u2 = compactUndeads(undeads)
        if (t2.size == turns.size && u2.size == undeads.size && turns.count { it.days == 0 } <= KEEP && undeads.count { !it.day } <= KEEP) return
        val f = file(ctx); val tmp = File(f.path + ".tmp")
        tmp.writeText((t2.map { it.end to line(it) } + u2.map { it.end to line(it) }).sortedBy { it.first }.joinToString("") { it.second + "\n" })
        java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    fun addUndead(ctx: Context, u: Undead) {
        runCatching {
            file(ctx).appendText(line(u) + "\n")
            trim(ctx)
        }
    }

    fun undeads(ctx: Context): List<Undead> = runCatching {
        file(ctx).readLines().mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                if (o.optInt("undead") != 1) null
                else Undead(o.getLong("end"), o.getInt("tries"), o.getInt("hit"),
                    o.getInt("miss"), o.getInt("up"), o.getInt("same"), o.optBoolean("cooldown", false), o.optBoolean("day", false))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    internal fun undeadText(list: List<Undead>, today0: Long, week0: Long): String {
        val week = list.filter { it.end >= week0 }
        if (week.sumOf { it.tries } == 0) return ""
        val sb = StringBuilder("■ 턴 언데드\n")
        fun row(name: String, items: List<Undead>) {
            val tries = items.sumOf { it.tries }
            if (tries == 0) return
            val hit = items.sumOf { it.hit }
            val miss = items.sumOf { it.miss }
            val up = items.sumOf { it.up }
            val same = items.sumOf { it.same }
            val light = if (hit + miss == 0) "성공 확인 중"
                else "성공 ${(100.0 * hit / (hit + miss)).roundToInt()}%"
            val exp = if (up + same == 0) "경험치 확인 중"
                else "경험치 오름 ${(100.0 * up / (up + same)).roundToInt()}%"
            sb.append("  $name  ${tries}회 · $light · $exp\n")
        }
        row("오늘", week.filter { it.end >= today0 })
        row("7일", week)
        sb.append("  (성공은 맞은 빛으로 본 추정이에요. 경험치는 ATS가 잡은 것도 섞여요)\n\n")
        return sb.toString()
    }

    fun add(ctx: Context, t: Turn) {
        runCatching {
            file(ctx).appendText(line(t) + "\n")
            trim(ctx)
        }
    }

    private fun exp(o: JSONObject, lv: String, ex: String): Exp? =
        if (!o.has(ex)) null else Exp(if (o.has(lv)) o.getInt(lv) else null, o.getDouble(ex))

    fun all(ctx: Context): List<Turn> = runCatching {
        file(ctx).readLines().mapNotNull { l ->
            runCatching { JSONObject(l).let { Turn(it.getLong("end"), it.getLong("turnMs"), it.getLong("huntMs"), it.getDouble("gain"), exp(it, "lv0", "exp0"), exp(it, "lv1", "exp1"), it.optInt("days", 0), it.optInt("nalppa", 0), it.optInt("mamul", 0)) } }.getOrNull()
        }
    }.getOrDefault(emptyList())

    @Volatile internal var cleared = 0L
        private set

    fun clear(ctx: Context) = synchronized(HuntStats) {
        cleared++
        file(ctx).delete()
        HuntStats.clear(ctx)
        AttackLog.clear(ctx)
    }

    /**
     * 얻은 경험치 % (레벨업 고려). 줄었으면(판독 실수) null.
     * 레벨이 올랐고 %가 줄었으면 레벨로 계산. 레벨만 이상하면(한 번에 3 넘게 오름·내려감·%는 늘었는데 레벨도 오름)
     * 레벨을 잘못 읽은 것으로 보고 %만으로: 50 넘게 떨어졌으면 레벨업 1번 (12/22: Lv.39 가 13·30 으로 읽힘)
     */
    fun gain(a: Exp, b: Exp): Double? {
        val up = if (a.level != null && b.level != null) b.level - a.level else 0
        val g = if (up in 1..3 && b.pct < a.pct) (100 - a.pct) + (up - 1) * 100.0 + b.pct
            else if (b.pct + 50 < a.pct) (100 - a.pct) + b.pct else b.pct - a.pct
        return if (g < 0) null else g
    }

    /** 여러 번 읽은 값 중 %가 같은 것이 두 번 있으면 그 값. 레벨도 두 번 같아야 인정, 아니면 레벨 없음 */
    fun vote(v: List<Exp>): Exp? {
        val same = v.groupBy { it.pct }.values.maxByOrNull { it.size }?.takeIf { it.size >= 2 } ?: return null
        val lv = same.mapNotNull { it.level }.groupingBy { it }.eachCount().filter { it.value >= 2 }.maxByOrNull { it.value }?.key
        return Exp(lv, same[0].pct)
    }

    /** 기록 한 줄. 값에 '%'가 들어가므로 다시 format 에 넣지 말 것 ("Conversion = '→'" 오류로 턴이 멈췄음, 12/22) */
    fun logLine(a: Exp, b: Exp, gain: Double, unit: String, turnMs: Long, huntMs: Long) =
        "리포트: 경험치 ${a.text()} → ${b.text()} (${pct(gain)}) $unit ${turnMs / 1000}초 사냥 ${huntMs / 1000}초"

    internal fun dayStart(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    internal fun dur(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) "${m / 60}시간 ${m % 60}분" else if (m > 0) "${m}분 ${ms / 1000 % 60}초" else "${ms / 1000}초"
    }

    fun pct(v: Double) = "%+.4f%%".format(v)

    /** ' (Lv.45 90.9555% → Lv.46 10.9555%)' — 둘 다 있을 때만 */
    internal fun span(a: Exp?, b: Exp?): String = if (a == null || b == null) "" else "${a.text()} → ${b.text()}"

    /** 시간당 (한 바퀴 전체 시간 기준) */
    internal fun perHour(list: List<Turn>): Double {
        val ms = list.sumOf { it.turnMs }
        return if (ms <= 0) 0.0 else list.sumOf { it.gain } * 3_600_000.0 / ms
    }

    internal fun cooldownText(rows: List<Undead>, start: Long, end: Long): String {
        val items = rows.filter { it.cooldown && it.end in start..end }
        val tries = items.sumOf { it.tries }
        val hit = items.sumOf { it.hit }
        val miss = items.sumOf { it.miss }
        val rate = if (hit + miss == 0) "판정 자료 없음" else "${(100.0 * hit / (hit + miss)).roundToInt()}%"
        val detail = if (tries > 0) " (시행 $tries · 성공 $hit · 실패 $miss · 미판정 ${tries-hit-miss})" else ""
        return "  턴성공률 : $rate$detail\n"
    }

    fun summary(ctx: Context): String {
        val list = all(ctx)
        val now = System.currentTimeMillis()
        val today0 = dayStart(now)
        val week0 = today0 - 6 * 86_400_000L
        val rows = undeads(ctx)
        val cooldown = rows.filter { it.cooldown }
        val undead = if (cooldown.isEmpty()) undeadText(rows, today0, week0)
            else "■ 턴 언데드\n" + cooldownText(cooldown, today0, now) + "  쿨타임 중 경험치 상승을 성공으로 집계합니다. 미판정과 예전 기록은 제외합니다.\n\n"
        fun rate(start: Long, end: Long = now) =
            if (App.unit == "턴") cooldownText(cooldown, start, end) else ""
        // 중단한 판도 포함하도록 기간 합계는 획득 당시의 기록만 쓴다.
        val showItems = App.id == "turnhunt"
        fun items(p: Picked) = "날빠 ${p.nalppa} · 마물 ${p.mamul}\n"
        val weekly = if (showItems) HuntStats.picked(ctx, week0) else Picked()
        if (list.isEmpty() && !weekly.any) {
            val empty = "아직 기록이 없어요.\n${App.emptyReportHunt}을 한 번 돌고 여관에 돌아오면 기록돼요.\n(경험치는 화면 왼쪽 아래 % 숫자를 읽어요)"
            return if (undead.isEmpty()) empty else "$empty\n\n$undead"
        }
        val today = list.filter { it.end >= today0 }
        val week = list.filter { it.end >= week0 }
        val last = list.lastOrNull()
        val df = SimpleDateFormat("M/d(E)", Locale.KOREA)
        val sb = StringBuilder()

        if (last != null) {
            // 지금 경험치 (마지막 기록 끝)
            last.to?.let { sb.append("■ 지금  ${it.text()}\n\n") }
            sb.append("■ 1회당\n").append(rate(last.end - last.turnMs, last.end))
            if (showItems && last.days == 0) sb.append("  이번 판 ").append(items(Picked(last.nalppa, last.mamul)))
            val base = if (today.isNotEmpty()) today else week
            if (base.isNotEmpty()) sb.append("  평균 ${pct(base.sumOf { it.gain } / base.sumOf { it.n })}  (${if (today.isNotEmpty()) "오늘" else "7일"} ${base.sumOf { it.n }}회)\n")
            sb.append("  최근 ${pct(last.gain)}${span(last.from, last.to).let { if (it.isEmpty()) "" else " ($it)" }} · 사냥 ${dur(last.huntMs)} + 회복 ${dur((last.turnMs - last.huntMs).coerceAtLeast(0))}\n")
            if (base.isNotEmpty()) sb.append("  평균 사냥 ${dur(base.sumOf { it.huntMs } / base.sumOf { it.n })} · ${App.unit} 전체 ${dur(base.sumOf { it.turnMs } / base.sumOf { it.n })}\n\n")
        }

        sb.append("■ 시간당 (회복 시간 포함)\n").append(rate(now - 3600000L))
        if (today.isNotEmpty()) sb.append("  오늘 ${pct(perHour(today))}\n")
        sb.append("  7일 ${pct(perHour(week))}\n")
        val huntMs = week.sumOf { it.huntMs }
        if (huntMs > 0) sb.append("  (사냥 시간만 ${pct(week.sumOf { it.gain } * 3_600_000.0 / huntMs)})\n")
        sb.append("\n")

        if (cooldown.isEmpty() && undead.isNotEmpty()) sb.append("이전 방식 기록\n").append(undead)
        sb.append("■ 일간 (오늘 ${df.format(Date(now))})\n").append(rate(today0))
        if (showItems) sb.append("  ").append(items(HuntStats.picked(ctx, today0)))
        sb.append("  ${pct(today.sumOf { it.gain })} · ${today.sumOf { it.n }}회 · ${dur(today.sumOf { it.turnMs })}\n")
        if (today.isNotEmpty()) span(today.first().from, today.last().to).takeIf { it.isNotEmpty() }?.let { sb.append("  $it\n") }
        sb.append("\n")

        sb.append("■ 주간 (최근 7일)\n").append(rate(week0))
        if (showItems) sb.append("  ").append(items(weekly))
        sb.append("  합계 ${pct(week.sumOf { it.gain })} · ${week.sumOf { it.n }}회 · ${dur(week.sumOf { it.turnMs })}\n")
        for (d in 0..6) {
            val s = today0 - d * 86_400_000L
            val e = s + 86_400_000L
            val dl = list.filter { it.end in s until e }
            val daily = if (showItems) HuntStats.picked(ctx, s, e) else Picked()
            if (dl.isEmpty() && !daily.any) continue
            sb.append("  ${df.format(Date(s))}  ${pct(dl.sumOf { it.gain })} · ${dl.sumOf { it.n }}회 · ${dur(dl.sumOf { it.turnMs })}\n")
            if (showItems) sb.append("      ").append(items(daily))
            if (dl.isNotEmpty()) span(dl.first().from, dl.last().to).takeIf { it.isNotEmpty() }?.let { sb.append("      $it\n") }
        }
        if (App.monthlyReport) {
            // 월간: 이번 달 + 최근 30일 (주 단위)
            val month0 = Calendar.getInstance().apply { timeInMillis = today0; set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
            val month = list.filter { it.end >= month0 }
            val mf = SimpleDateFormat("M월", Locale.KOREA)
            sb.append("\n■ 월간 (${mf.format(Date(now))})\n")
            sb.append("  합계 ${pct(month.sumOf { it.gain })} · ${month.sumOf { it.n }}회 · ${dur(month.sumOf { it.turnMs })}\n")
            if (month.isNotEmpty()) sb.append("  시간당 ${pct(perHour(month))} · 하루 평균 ${pct(month.sumOf { it.gain } / (((today0 - month0) / 86_400_000L) + 1))}\n")
            for (w in 0..3) {
                val e = today0 + 86_400_000L - w * 7 * 86_400_000L
                val s0 = e - 7 * 86_400_000L
                val wl = list.filter { it.end in s0 until e }
                if (wl.isEmpty()) continue
                sb.append("  ${df.format(Date(s0))}~${df.format(Date(e - 1))}  ${pct(wl.sumOf { it.gain })} · ${wl.sumOf { it.n }}회\n")
            }
            App.activityCounts(ctx, today0)?.let { t ->
                sb.append("\n■ 활동 횟수\n  오늘  $t\n  7일  ${App.activityCounts(ctx, week0)}\n  이번 달  ${App.activityCounts(ctx, month0)}\n")
            }
        }
        sb.append("\n경험치는 화면 왼쪽 아래 레벨·% 숫자로 계산해요 (실제 경험치 값은 화면에 없어서 %로만).\n레벨이 오르면 (100 - 시작%) + 끝%  예) Lv.45 90.9555% → Lv.46 10.9555% = +20.0000%")
        if (cooldown.isNotEmpty()) sb.append("\n턴성공률은 퀵슬롯의 쿨타임 중 경험치가 오른 비율입니다. 미판정과 이전 방식 기록은 제외해요. 시간당은 최근 60분입니다.")
        return sb.toString()
    }
}

/** ATS 리포트 팝업 (게임 화면 위에 대화상자로) */
class ReportActivity : Activity() {
    companion object {
        /** 리포트 창이 떠 있음 → 게임 화면이 가려져 HP를 0으로 읽음. 사망·연결 끊김 감시를 쉼 */
        @Volatile var openAt = 0L
        /** 리포트가 떠 있거나 닫은 지 3초 안 */
        fun covering(): Boolean = openAt == -1L || (openAt > 0 && android.os.SystemClock.uptimeMillis() - openAt < 3000)
    }
    override fun onStart() { super.onStart(); openAt = -1L }
    override fun onStop() { super.onStop(); openAt = android.os.SystemClock.uptimeMillis() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(16), px(18), px(12))
        }
        root.addView(TextView(this).apply {
            text = "📊 사냥 기록"; textSize = 19f; typeface = Typeface.DEFAULT_BOLD; setTextColor(App.theme.accent)
        })
        val body = TextView(this).apply {
            text = Report.summary(this@ReportActivity); textSize = 14f; setTextColor(0xFF374151.toInt())
            setLineSpacing(0f, 1.15f); setPadding(0, px(10), 0, px(10))
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        fun btn(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
            text = label; textSize = 14f; setTextColor(color); gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xFFF3F4F6.toInt()); cornerRadius = 8 * dp }
            setPadding(px(14), px(8), px(14), px(8))
            setOnClickListener { onClick() }
        }.also { row.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(8) }) }
        var armed = false
        lateinit var clr: TextView
        clr = btn("기록 지우기", 0xFFDC2626.toInt()) {
            if (!armed) { armed = true; clr.text = "한 번 더 누르면 지움" }
            else { Report.clear(this); body.text = Report.summary(this); armed = false; clr.text = "기록 지우기" }
        }
        if (App.reportSendsVideo && Prefs(this).admin) btn("🎥 최근 녹화 보내기", 0xFF2563EB.toInt()) {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요. 플로팅 바 [녹화]를 켜고 ▶ 실행하면 한 ${App.unit}을 녹화해요", long = true)
            else Recorder.share(this, f)
        }
        btn("닫기", App.theme.accent) { finish() }
        root.addView(row)
        setContentView(root)
        window.setLayout((resources.displayMetrics.widthPixels * if (resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels) 0.5 else 0.9).toInt(),
            (resources.displayMetrics.heightPixels * 0.85).toInt())
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 16 * dp })
    }
}
