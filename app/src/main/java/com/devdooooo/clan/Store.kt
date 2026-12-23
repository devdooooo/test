package com.devdooooo.clan

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 앱 이름과 색 */
object App {
    const val TITLE = "혈원관리"
    const val ID = "clan"           // ⚠ 기기코드·릴리즈 주소에 쓰임. 바꾸면 인증과 업데이트가 끊김
    const val APK = "ClanManager"
    const val ACCENT = 0xFF9C2F3C.toInt()
    const val DARK = 0xFF5A1A23.toInt()
    const val SOFT = 0xFFF8E8EA.toInt()
    const val BG = 0xFFF7F3F3.toInt()
    const val TEXT = 0xFF2A1A1C.toInt()
    const val SUB = 0xFF75666A.toInt()
    const val LINE = 0xFFECE1E3.toInt()
    const val OK = 0xFF1E8A4C.toInt()
    const val BAD = 0xFFD93636.toInt()
}

/** 지급할 수 있는 달 (분배 시트의 월별 탭) */
data class Month(val tab: String, val people: Int, val sum: Long, val noName: Int)

/** 저장된 설정 */
class Store(ctx: Context) : Journal {
    val app: Context = ctx.applicationContext
    private val sp = app.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    companion object {
        const val OK = "허용"
        /** 서버에서 아직 못 받았을 때 쓰는 문구 (server/clan-server.gs 의 WORDS 와 같음) */
        private val BASE = mapOf("paid" to "{대상자}님 {월} 고생 많으셨습니다", "kaoga" to "{대상자}님 카오개 {개수}개 드렸습니다",
            "already" to "{대상자}님은 이미 분배금을 받으셨습니다", "extra" to "", "none" to "", "give" to "당신에게, 주었습니다")
    }

    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun s(k: String, d: String) = sp.getString(k, d) ?: d
    private fun set(k: String, v: Any) = sp.edit().apply {
        when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v); else -> putString(k, v.toString()) }
    }.apply()

    // ---- 서버·인증 ----
    /** 관리 시트의 상태. '허용'일 때만 앱이 열림 */
    var state: String get() = s("state", ""); set(v) = set("state", v)
    val allowed get() = state == OK
    var expiry: String get() = s("expiry", ""); set(v) = set("expiry", v)
    var role: String get() = s("role", ""); set(v) = set("role", v)
    /** 이 기기의 혈맹. 바뀌면 고른 달과 지급을 모두 꺼서 다른 혈맹 설정으로 주지 않게 함 */
    var clan: String get() = s("clan", ""); set(v) {
        if (v != clan) { months = emptyList(); picked = emptySet(); payOn = false; kaogaOn = false }
        set("clan", v)
    }
    var months: List<Month>
        get() = runCatching { JSONArray(s("months", "[]")).let { a -> List(a.length()) { a.getJSONObject(it).run { Month(getString("tab"), getInt("people"), getLong("sum"), getInt("noName")) } } } }.getOrDefault(emptyList())
        set(v) = set("months", JSONArray(v.map { JSONObject().put("tab", it.tab).put("people", it.people).put("sum", it.sum).put("noName", it.noName) }))

    // ---- 분배금·카오개 ----
    var payOn: Boolean get() = b("payOn", false); set(v) = set("payOn", v)
    var picked: Set<String> get() = sp.getStringSet("picked", emptySet())!!.toSet(); set(v) { sp.edit().putStringSet("picked", v).apply() }
    var maxOnce: Long get() = sp.getLong("maxOnce", 3_000_000); set(v) = set("maxOnce", v)
    var maxDay: Long get() = sp.getLong("maxDay", 20_000_000); set(v) = set("maxDay", v)
    var kaogaOn: Boolean get() = b("kaogaOn", false); set(v) = set("kaogaOn", v)
    var kaogaPer: Int get() = sp.getInt("kaogaPer", 1); set(v) = set("kaogaPer", v)
    /** 지금 실제로 분배금을 줄 상태인지 */
    val paying get() = payOn && allowed && picked.isNotEmpty()

    // ---- 메시지 (서버에서 받은 것. 같은 혈맹이 함께 씀) ----
    var wordJson: String get() = s("words", "{}"); set(v) = set("words", v)
    /** 앱에서 고친 문구 */
    var ownWords: Set<String> get() = sp.getStringSet("ownWords", emptySet())!!.toSet(); set(v) { sp.edit().putStringSet("ownWords", v).apply() }
    fun word(k: String): String = BASE.getValue(k).let { d -> runCatching { JSONObject(wordJson).optString(k, d) }.getOrDefault(d) }
    fun words() = Words(word("paid"), word("kaoga"),
        word("already"), word("extra"), word("none"))

    // ---- 알림 ----
    var alertsOn: Boolean get() = b("alertsOn", false); set(v) = set("alertsOn", v)
    var alerts: List<Alert>
        get() = runCatching { JSONArray(s("alerts", "[]")).let { a -> List(a.length()) { a.getJSONObject(it).run {
            Alert(getString("id"), getBoolean("on"), getString("text"), getBoolean("daily"), getInt("hour"), getInt("min"), getInt("every")) } } } }.getOrDefault(emptyList())
        set(v) = set("alerts", JSONArray(v.map { JSONObject().put("id", it.id).put("on", it.on).put("text", it.text).put("daily", it.daily).put("hour", it.hour).put("min", it.min).put("every", it.every) }))
    fun sentAt(id: String): Long? = sp.getLong("sent_$id", 0).takeIf { it > 0 }
    fun setSent(id: String, t: Long) = set("sent_$id", t)

    // ---- 후원 ----
    var giveOn: Boolean get() = b("giveOn", false); set(v) = set("giveOn", v)
    fun giveList() = word("give").split(',').map { it.trim() }.filter { it.isNotEmpty() }

    var guide: Int get() = sp.getInt("guide", 1); set(v) = set("guide", v)
    var barX: Int get() = sp.getInt("barX", 0); set(v) = set("barX", v)
    var barY: Int get() = sp.getInt("barY", 0); set(v) = set("barY", v)

    // ---- 끝나지 않은 지급 (바로 디스크에 씀) ----
    override fun put(id: String, name: String, kind: String) { sp.edit().putString("job", JSONObject().put("id", id).put("name", name).put("kind", kind).put("armed", false).toString()).commit() }
    override fun armed() { val j = JSONObject(s("job", "{}")).put("armed", true); check(sp.edit().putString("job", j.toString()).commit()) { "저장 실패" } }
    override fun clear() { sp.edit().remove("job").commit() }
    fun unfinished(): JSONObject? = s("job", "").takeIf { it.isNotEmpty() }?.let { runCatching { JSONObject(it) }.getOrNull() }
}

object Util {
    fun screenSize(ctx: Context): Point {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { Point(it.width(), it.height()) }
        else { val m = DisplayMetrics(); @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m); Point(m.widthPixels, m.heightPixels) }
    }
    fun landscape(ctx: Context) = screenSize(ctx).let { it.x > it.y }

    @Suppress("HardwareIds")
    private fun hash(ctx: Context, salt: String): ByteArray {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "none"
        return MessageDigest.getInstance("SHA-256").digest("$salt:$id".toByteArray())
    }

    /** 기기코드 CLAN-XXXX-XXXX. 다시 설치해도 같음 */
    fun code(ctx: Context): String {
        val h = hash(ctx, "clan-code"); val abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        var bits = 0L; for (i in 0 until 5) bits = (bits shl 8) or (h[i].toLong() and 0xff)
        val c = (7 downTo 0).map { abc[((bits shr (it * 5)) and 31).toInt()] }.joinToString("")
        return "CLAN-${c.take(4)}-${c.drop(4)}"
    }
    /** 기기코드만 아는 사람이 시트에 쓰지 못하게 같이 보내는 값 */
    fun key(ctx: Context) = hash(ctx, "clan-key").joinToString("") { "%02x".format(it) }
}

/** 게임 화면 기준(2340×1080, 게임 x 450~1890) ↔ 실제 화면 */
object Layout {
    class M(val gx: Float, val gy: Float, val s: Float) { fun x(cx: Float) = gx + (cx - 450) * s; fun y(cy: Float) = gy + cy * s }
    fun of(p: Point): M {
        val w = maxOf(p.x, p.y).toFloat(); val h = minOf(p.x, p.y).toFloat()
        val gh = minOf(h, w * 3 / 4); val gw = gh * 4 / 3
        return M((w - gw) / 2, (h - gh) / 2, gh / 1080)
    }
    /** 채팅 입력줄 가운데, 채팅 글 영역 */
    const val CHAT_X = 1100f; const val CHAT_Y = 1064f
    const val CHAT_L = 704f; const val CHAT_T = 932f; const val CHAT_R = 1530f; const val CHAT_B = 1048f
}

/** 화면에 보여 주는 최근 기록 (자세한 것은 시트 로그 탭) */
object Recent {
    private val rows = ArrayDeque<String>()
    @Volatile var onChange: (() -> Unit)? = null
    fun add(s: String) {
        synchronized(rows) { rows.addFirst(SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date()) + " " + s.replace('\n', ' ')); while (rows.size > 60) rows.removeLast() }
        onChange?.invoke()
    }
    fun list() = synchronized(rows) { rows.toList() }
}
