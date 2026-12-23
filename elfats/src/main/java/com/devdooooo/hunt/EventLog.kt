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
import java.util.concurrent.Executors

/**
 * 활동 기록 (사용자용): 무슨 일이 있었는지 한 줄씩.
 *   예) 👹 구울 발견 → 텔레포트 / 🩸 공격받음 → 텔레포트 / 🛒 화살 2000개 구매 / 🚪 재입장 / ❌ 실패
 * 디버그 기록(DLog, 관리자용)과 별개로 모든 사용자에게 보임.
 * 기록: files/events.jsonl — {t: 시각, k: 종류, m: 내용}. 최근 3000줄만 보관.
 */
object EventLog {
    enum class Kind(val icon: String, val label: String) {
        START("▶", "시작"), STOP("■", "정지"),
        AVOID("👹", "몬스터 회피"), HIT("🩸", "공격받음"),
        RETURN("🏠", "귀환"), ENTER("🚪", "입장"),
        BUY("🛒", "구매"), SELL("💰", "판매"),
        MP("💧", "MP 관리"), DEBUFF("🧪", "디버프"),
        FAIL("❌", "실패"), INFO("ℹ", "정보")
    }

    data class Ev(val t: Long, val k: Kind, val m: String)

    private const val MAX_LINES = 3000
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var file: File? = null
    private var count = 0

    private fun f(ctx: Context): File = file ?: File(ctx.applicationContext.filesDir, "events.jsonl").also { file = it }

    fun add(ctx: Context, k: Kind, m: String, crops: List<android.graphics.Bitmap> = emptyList()) {
        val line = JSONObject().put("t", System.currentTimeMillis()).put("k", k.name).put("m", m).toString() + "\n"
        val ff = f(ctx)
        DLog.i("📝 ${k.icon} $m")
        if (k == Kind.FAIL) LiveLog.fail(ctx, m, crops)   // [실시간 로그 전송]을 켠 관리자만
        io.execute {
            runCatching {
                ff.appendText(line)
                // 가끔 오래된 줄 정리
                if (++count % 200 == 0) {
                    val lines = ff.readLines()
                    if (lines.size > MAX_LINES) ff.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
                }
            }
        }
    }

    fun all(ctx: Context): List<Ev> = runCatching {
        f(ctx).readLines().mapNotNull { l ->
            runCatching {
                val j = JSONObject(l)
                Ev(j.getLong("t"), runCatching { Kind.valueOf(j.getString("k")) }.getOrDefault(Kind.INFO), j.getString("m"))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun clear(ctx: Context) { io.execute { f(ctx).delete() } }

    /** 오늘 0시 */
    fun today0(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** 기간 안 종류별 횟수 (리포트용) */
    fun counts(ctx: Context, from: Long): Map<Kind, Int> = all(ctx).filter { it.t >= from }.groupingBy { it.k }.eachCount()

    fun text(ctx: Context, filter: Set<Kind>? = null, limit: Int = 400): String {
        val list = all(ctx).let { l -> if (filter == null) l else l.filter { it.k in filter } }.takeLast(limit).asReversed()
        if (list.isEmpty()) return "아직 기록이 없어요.\n▶ 실행하면 회피·구매·입장·실패 등이 여기에 쌓여요."
        val df = SimpleDateFormat("M/d(E)", Locale.KOREA)
        val tf = SimpleDateFormat("HH:mm:ss", Locale.KOREA)
        val sb = StringBuilder()
        var day = ""
        for (e in list) {
            val d = df.format(Date(e.t))
            if (d != day) { if (day.isNotEmpty()) sb.append("\n"); sb.append("── $d ──\n"); day = d }
            sb.append(tf.format(Date(e.t))).append("  ").append(e.k.icon).append(' ').append(e.m).append('\n')
        }
        return sb.toString()
    }
}

/** 활동 기록 팝업 (게임 화면 위) */
class EventLogActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(16), px(18), px(12)) }
        root.addView(TextView(this).apply {
            text = "📝 활동 기록"; textSize = 19f; typeface = Typeface.DEFAULT_BOLD; setTextColor(0xFF1E8A4C.toInt())
        })
        // 보기 고르기: 전체 / 회피 / 구매·판매 / 실패
        val filters = listOf<Pair<String, Set<EventLog.Kind>?>>(
            "전체" to null,
            "회피" to setOf(EventLog.Kind.AVOID, EventLog.Kind.HIT),
            "구매·판매" to setOf(EventLog.Kind.BUY, EventLog.Kind.SELL),
            "입장·귀환" to setOf(EventLog.Kind.ENTER, EventLog.Kind.RETURN),
            "실패" to setOf(EventLog.Kind.FAIL, EventLog.Kind.STOP)
        )
        var cur: Set<EventLog.Kind>? = null
        val body = TextView(this).apply {
            textSize = 13f; setTextColor(0xFF374151.toInt()); typeface = Typeface.MONOSPACE
            setLineSpacing(0f, 1.1f); setPadding(0, px(8), 0, px(8)); setTextIsSelectable(true)
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(8), 0, 0) }
        val chipViews = ArrayList<TextView>()
        fun paint() {
            chipViews.forEachIndexed { i, v ->
                val on = filters[i].second == cur
                v.setTextColor(if (on) Color.WHITE else 0xFF374151.toInt())
                v.background = GradientDrawable().apply { setColor(if (on) 0xFF1E8A4C.toInt() else 0xFFF3F4F6.toInt()); cornerRadius = 14 * dp }
            }
            body.text = EventLog.text(this, cur)
        }
        filters.forEach { (label, set) ->
            chips.addView(TextView(this).apply {
                text = label; textSize = 12f; setPadding(px(10), px(5), px(10), px(5))
                setOnClickListener { cur = set; paint() }
            }.also { chipViews += it }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = px(6) })
        }
        root.addView(android.widget.HorizontalScrollView(this).apply { addView(chips) })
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
            else { EventLog.clear(this); body.postDelayed({ paint() }, 300); armed = false; clr.text = "기록 지우기" }
        }
        btn("닫기", 0xFF1E8A4C.toInt()) { finish() }
        root.addView(row)
        setContentView(root)
        paint()
        val m = resources.displayMetrics
        window.setLayout((m.widthPixels * if (m.widthPixels > m.heightPixels) 0.55 else 0.92).toInt(), (m.heightPixels * 0.88).toInt())
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 16 * dp })
    }
}
