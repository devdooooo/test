package com.devdooooo.elfats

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

/**
 * ATS 리포트: 턴마다 경험치(%)를 기록하고 1회당 · 시간당 · 일간 · 주간 · 월간으로 정리.
 * 기록: files/report.jsonl — 한 줄에 한 턴 {end: 끝난 시각, turnMs: 턴 전체(회복 포함), huntMs: 사냥 시간, gain: 경험치 %}
 * 경험치는 화면 왼쪽 아래 '73.5405%'를 읽은 값의 차이. 레벨업하면 (100 - 전) + 후.
 */
object Report {
    data class Turn(val end: Long, val turnMs: Long, val huntMs: Long, val gain: Double)

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "report.jsonl")

    fun add(ctx: Context, t: Turn) {
        runCatching {
            file(ctx).appendText(JSONObject().put("end", t.end).put("turnMs", t.turnMs).put("huntMs", t.huntMs).put("gain", t.gain).toString() + "\n")
        }
    }

    fun all(ctx: Context): List<Turn> = runCatching {
        file(ctx).readLines().mapNotNull { l ->
            runCatching { JSONObject(l).let { Turn(it.getLong("end"), it.getLong("turnMs"), it.getLong("huntMs"), it.getDouble("gain")) } }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun clear(ctx: Context) { file(ctx).delete() }

    /** 경험치 차이 (레벨업 고려) */
    fun gain(before: Double, after: Double): Double = if (after + 50 < before) (100 - before) + after else after - before

    private fun dayStart(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dur(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) "${m / 60}시간 ${m % 60}분" else if (m > 0) "${m}분 ${ms / 1000 % 60}초" else "${ms / 1000}초"
    }

    private fun pct(v: Double) = "%+.4f%%".format(v)

    /** 시간당 (턴 전체 시간 기준) */
    private fun perHour(list: List<Turn>): Double {
        val ms = list.sumOf { it.turnMs }
        return if (ms <= 0) 0.0 else list.sumOf { it.gain } * 3_600_000.0 / ms
    }

    fun summary(ctx: Context): String {
        val list = all(ctx)
        if (list.isEmpty()) return "아직 기록이 없어요.\n사냥을 한 번 돌고 여관에 돌아오면 기록돼요.\n(경험치는 화면 왼쪽 아래 % 숫자를 읽어요)"
        val now = System.currentTimeMillis()
        val today0 = dayStart(now)
        val week0 = today0 - 6 * 86_400_000L
        val today = list.filter { it.end >= today0 }
        val week = list.filter { it.end >= week0 }
        val last = list.last()
        val df = SimpleDateFormat("M/d(E)", Locale.KOREA)
        val sb = StringBuilder()

        sb.append("■ 1회당\n")
        val base = if (today.isNotEmpty()) today else week
        sb.append("  평균 ${pct(base.sumOf { it.gain } / base.size)}  (${if (today.isNotEmpty()) "오늘" else "7일"} ${base.size}회)\n")
        sb.append("  최근 ${pct(last.gain)} · 사냥 ${dur(last.huntMs)} + 회복 ${dur((last.turnMs - last.huntMs).coerceAtLeast(0))}\n")
        sb.append("  평균 사냥 ${dur(base.sumOf { it.huntMs } / base.size)} · 사이클 전체 ${dur(base.sumOf { it.turnMs } / base.size)}\n\n")

        sb.append("■ 시간당 (회복 시간 포함)\n")
        if (today.isNotEmpty()) sb.append("  오늘 ${pct(perHour(today))}\n")
        sb.append("  7일 ${pct(perHour(week))}\n")
        val huntMs = week.sumOf { it.huntMs }
        if (huntMs > 0) sb.append("  (사냥 시간만 ${pct(week.sumOf { it.gain } * 3_600_000.0 / huntMs)})\n")
        sb.append("\n")

        sb.append("■ 일간 (오늘 ${df.format(Date(now))})\n")
        sb.append("  ${pct(today.sumOf { it.gain })} · ${today.size}회 · ${dur(today.sumOf { it.turnMs })}\n\n")

        sb.append("■ 주간 (최근 7일)\n")
        sb.append("  합계 ${pct(week.sumOf { it.gain })} · ${week.size}회 · ${dur(week.sumOf { it.turnMs })}\n")
        for (d in 0..6) {
            val s = today0 - d * 86_400_000L
            val e = s + 86_400_000L
            val dl = list.filter { it.end in s until e }
            if (dl.isEmpty()) continue
            sb.append("  ${df.format(Date(s))}  ${pct(dl.sumOf { it.gain })} · ${dl.size}회 · ${dur(dl.sumOf { it.turnMs })}\n")
        }
        // 월간: 이번 달 + 최근 30일 (주 단위)
        val month0 = Calendar.getInstance().apply { timeInMillis = today0; set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        val month = list.filter { it.end >= month0 }
        val mf = SimpleDateFormat("M월", Locale.KOREA)
        sb.append("\n■ 월간 (${mf.format(Date(now))})\n")
        sb.append("  합계 ${pct(month.sumOf { it.gain })} · ${month.size}회 · ${dur(month.sumOf { it.turnMs })}\n")
        if (month.isNotEmpty()) sb.append("  시간당 ${pct(perHour(month))} · 하루 평균 ${pct(month.sumOf { it.gain } / (((today0 - month0) / 86_400_000L) + 1))}\n")
        for (w in 0..3) {
            val e = today0 + 86_400_000L - w * 7 * 86_400_000L
            val s0 = e - 7 * 86_400_000L
            val wl = list.filter { it.end in s0 until e }
            if (wl.isEmpty()) continue
            sb.append("  ${df.format(Date(s0))}~${df.format(Date(e - 1))}  ${pct(wl.sumOf { it.gain })} · ${wl.size}회\n")
        }

        // 활동 횟수 (활동 기록에서)
        fun cnt(from: Long): String {
            val c = EventLog.counts(ctx, from)
            fun n(vararg k: EventLog.Kind) = k.sumOf { c[it] ?: 0 }
            return "회피 ${n(EventLog.Kind.AVOID)} · 맞고 텔포 ${n(EventLog.Kind.HIT)} · 구매 ${n(EventLog.Kind.BUY)} · 판매 ${n(EventLog.Kind.SELL)} · 실패 ${n(EventLog.Kind.FAIL)}"
        }
        sb.append("\n■ 활동 횟수\n  오늘  ${cnt(today0)}\n  7일  ${cnt(week0)}\n  이번 달  ${cnt(month0)}\n")
        sb.append("\n경험치는 레벨 대비 % (화면 왼쪽 아래 숫자)")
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
            text = "📊 ATS 리포트"; textSize = 19f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF1E8A4C.toInt())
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
        btn("🎥 최근 녹화 보내기", 0xFF2563EB.toInt()) {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) android.widget.Toast.makeText(this, "저장된 녹화가 없어요 — 플로팅 바 [녹화]를 켜고 ▶ 실행하면 한 사이클을 녹화해요", android.widget.Toast.LENGTH_LONG).show()
            else Recorder.share(this, f)
        }
        btn("닫기", 0xFF1E8A4C.toInt()) { finish() }
        root.addView(row)
        setContentView(root)
        window.setLayout((resources.displayMetrics.widthPixels * if (resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels) 0.5 else 0.9).toInt(),
            (resources.displayMetrics.heightPixels * 0.85).toInt())
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 16 * dp })
    }
}
