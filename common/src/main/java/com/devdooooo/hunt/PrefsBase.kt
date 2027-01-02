package com.devdooooo.hunt

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

@Volatile private var cache: Triple<Int, Int, Layout.M>? = null

/** 퀵슬롯 칸 단축키면 칸 번호 (F5~F12 → 5~12), 아니면 null */
val Key.slot: Int? get() = name.removePrefix("F").toIntOrNull()?.takeIf { it in 5..12 }
/** 퀵슬롯 탭·칸 번호 → 키 (F1~F3 탭, F5~F12 칸) */
fun fKey(n: Int): Key = Key.valueOf("F$n")

/** 저장된 설정 중 두 앱이 같이 쓰는 것. 저장 이름(키)을 바꾸면 쓰던 사람의 설정이 처음 값으로 돌아감 */
abstract class PrefsBase(ctx: Context) {
    protected val app = ctx.applicationContext
    protected val sp = app.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** 구매가 확인되고 그림까지 계속 비어 있던 칸만 저장해요. */
    var emptyBought: Set<String>
        get() = sp.getStringSet("boughtEmpty", emptySet()).orEmpty().toSet()
        set(value) {
            sp.edit().putStringSet("boughtEmpty", value.toSet()).apply()
        }

    internal open fun boughtPlace(label: String): String? = null

    internal fun emptyBoughtLabels(): Set<String> =
        emptyBought.mapNotNullTo(HashSet<String>()) { entry ->
            val label = entry.substringBeforeLast('@', "")
            val place = boughtPlace(label)
            if (place != null && entry == "$label@$place") label else null
        }

    internal fun setEmptyBought(label: String, blocked: Boolean) {
        val place = boughtPlace(label)
        if (blocked && place == null) return
        val old = emptyBought
        val next = old.filterNotTo(HashSet<String>()) {
            it.substringBeforeLast('@', "") == label
        }
        if (blocked) next += "$label@$place"
        if (next != old) emptyBought = next
    }

    internal fun restoreEmptyBought(): Set<String> {
        val labels = emptyBoughtLabels()
        val current = labels.mapNotNullTo(HashSet<String>()) { label ->
            boughtPlace(label)?.let { place -> "$label@$place" }
        }
        if (current != emptyBought) emptyBought = current
        return labels
    }

    /** 기본 위치(폰 2340×1080 기준)를 이 화면 비율에 맞춘 값 (태블릿 등) */
    protected fun defFx(s: Spot): Float { val (w, h, m) = lay(); return (m.x(s.px.toFloat()) / w).coerceIn(0f, 1f) }

    protected fun defFy(s: Spot): Float { val (_, h, m) = lay(); return (m.y(s.py.toFloat()) / h).coerceIn(0f, 1f) }

    protected fun lay(): Triple<Int, Int, Layout.M> {
        val p = Util.screenSize(app)
        val w = maxOf(p.x, p.y); val h = minOf(p.x, p.y)
        cache?.let { if (it.first == w && it.second == h) return it }   // 접는 폰은 접고 펼 때 화면 크기가 바뀜
        return Triple(w, h, Layout.of(w, h)).also { cache = it }
    }

    protected fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    protected fun i(k: String, d: Int) = sp.getInt(k, d)
    protected fun pb(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    protected fun pi(k: String, v: Int) = sp.edit().putInt(k, v).apply()

    // ---- 설정 화면에서 펼쳐 둔 칸 ----
    fun isOpen(key: String, d: Boolean) = b("open_$key", d)
    fun setOpen(key: String, v: Boolean) = pb("open_$key", v)

    // ---- 위치 (화면 비율 0..1 로 저장 → 해상도가 달라도 같은 자리) ----
    fun fx(s: Spot) = if (sp.contains("x_${s.name}")) sp.getFloat("x_${s.name}", s.fx) else defFx(s)

    fun fy(s: Spot) = if (sp.contains("y_${s.name}")) sp.getFloat("y_${s.name}", s.fy) else defFy(s)

    fun setPos(s: Spot, fx: Float, fy: Float) {
        sp.edit().putFloat("x_${s.name}", fx.coerceIn(0f, 1f)).putFloat("y_${s.name}", fy.coerceIn(0f, 1f))
            .putBoolean("set_${s.name}", true).apply()
    }

    fun isSet(s: Spot) = b("set_${s.name}", false)
    fun resetPos(s: Spot) { sp.edit().remove("x_${s.name}").remove("y_${s.name}").remove("set_${s.name}").apply() }
    fun px(s: Spot, w: Int) = fx(s) * w
    fun py(s: Spot, h: Int) = fy(s) * h

    /** 행동에 쓸 퍼플 버튼 */
    fun key(s: Spot): Key = s.key?.let { d -> runCatching { Key.valueOf(sp.getString("key_${s.name}", d.name)!!) }.getOrDefault(d) } ?: Key.NONE

    fun setKey(s: Spot, k: Key) = sp.edit().putString("key_${s.name}", k.name).apply()

    /** 처음부터 켜 두는 추가 터치 */
    protected open fun onByDefault(s: Spot) = false
    /** [키찾기]에서 이번에 못 찾은 버튼의 옛 위치를 지움 */
    protected open val forgetMissingKeys get() = false

    /** 켜짐: 행동은 키가 '안 씀'이 아니면, 추가 터치는 스위치 */
    fun isOn(s: Spot) = when {
        s.isAction -> key(s) != Key.NONE
        s.optional -> b("on_${s.name}", onByDefault(s))
        else -> true
    }

    fun setOn(s: Spot, v: Boolean) = pb("on_${s.name}", v)

    /** 처음 퍼플을 열었을 때의 [퍼플 키 초기화] 안내에 답함 */
    var purpleKeyAsked: Boolean get() = b("purpleKeyAsked", false); set(v) = pb("purpleKeyAsked", v)

    /** 배고픔이 100%가 아니면 출발 전에 고기 19개를 사서 먹기 (두 앱 공통) */
    var eatMeat: Boolean get() = b("eatMeat", false); set(v) = pb("eatMeat", v)

    // ---- 퍼플 버튼 위치 (키 찾기로 저장, 화면 비율) ----
    var keyScale: Float
        get() = sp.getFloat("keyScale", 0f)
        set(value) { sp.edit().putFloat("keyScale", value).apply() }

    var keyScreen: String
        get() = sp.getString("keyScreen", "") ?: ""
        set(value) { sp.edit().putString("keyScreen", value).apply() }

    fun keyPos(k: Key): Pair<Float, Float>? {
        val x = sp.getFloat("kx_${k.name}", -1f); val y = sp.getFloat("ky_${k.name}", -1f)
        return if (x < 0 || y < 0) null else x to y
    }

    fun saveKeyPos(found: Map<Key, Pair<Float, Float>>) {
        val e = sp.edit()
        if (forgetMissingKeys) Key.BUTTONS.forEach { e.remove("kx_${it.name}").remove("ky_${it.name}") }
        // 이번에 못 찾은 버튼은 전에 찾은 위치를 그대로 둠 (앱이 지우기로 한 경우 빼고)
        found.forEach { (k, p) -> e.putFloat("kx_${k.name}", p.first).putFloat("ky_${k.name}", p.second) }
        e.apply()
    }

    /** 오렌 설벽(사냥터 밖)에서 포탈 찾는 중 HP가 이 % 이하면 여관열쇠로 피신 */
    var escapeHp: Int get() = i("escapeHp", 50); set(v) = pi("escapeHp", v)

    // ---- 위험할 때 텔레포트 (DangerTele · AttackNoti, 두 앱 공통) ----
    /** ATS 사냥 중 HP가 hpTelePct % 이하면 텔레포트 */
    var hpTele: Boolean get() = b("hpTele", true); set(v) = pb("hpTele", v)
    var hpTelePct: Int get() = i("hpTelePct", 65); set(v) = pi("hpTelePct", v)
    /** 1초 안에 HP가 이 % 이상 줄면 hpTelePct 까지 기다리지 않고 텔레포트 (0 = 끔). 기본 10 (Doo 12/25), 직접 바꾼 값은 그대로 */
    var teleHpDrop: Int get() = i("teleHpDrop2", i("teleHpDrop", 10)); set(v) = pi("teleHpDrop2", v)
    /** 퍼플의 공격 알림이 오면 텔레포트 (처음부터 켜짐, Doo 12/25). '알림 접근' 권한이 없으면 홈의 권한 상태에 빨갛게 보임 */
    /** 디버프를 보는 앱인데 감지를 꺼 둠 (공격 리포트 안내용) */
    open val debuffOff: Boolean get() = false
    var attackTele: Boolean get() = b("attackTele", true); set(v) = pb("attackTele", v)
    /** 에틴이 보이면 텔레포트 (EttinTele). 실제 폰에서 확인하기 전이라 처음에는 꺼짐, 관리자만 */
    var ettinTele: Boolean get() = b("ettinTele", false); set(v) = pb("ettinTele", v)
    /** 공격 알림이 이 시간(초) 동안 안 와야 다음 알림에 다시 텔레포트 */
    var attackQuietSec: Int get() = i("attackQuietSec", 60); set(v) = pi("attackQuietSec", v)

    protected open val huntLoopDefault get() = true
    protected open val deathWaitDefault get() = 15
    /** 앱마다 사망 후 재개를 저장하는 이름과 처음 값 */
    protected open val deathKey get() = "deathResume"
    protected open val deathDefault get() = true

    /** 사냥 시간이 지나면 귀환하고 마을 준비부터 다시 시작 */
    var huntLoopOn: Boolean
        get() = b("huntLoopOn", huntLoopDefault)
        set(v) {
            val old = huntLoopOn
            if (old == v) return
            val min = huntLoopMin
            pb("huntLoopOn", v)
            val before = if (old) "${min}분" else "끔"
            val after = if (v) "${min}분" else "끔"
            DLog.i("설정: 시간마다 귀환 $before → $after")
        }

    var debugRun: Boolean get() = b("debugRun", false); set(v) = pb("debugRun", v)
    val debugNow get() = admin && debugRun
    val loopOnNow get() = debugNow || huntLoopOn
    val loopMinNow get() = if (debugNow) 5 else huntLoopMin

    var huntLoopMin: Int
        get() = i("huntLoopMin", 20).coerceIn(1, 600)
        set(v) {
            val old = huntLoopMin
            val next = v.coerceIn(1, 600)
            if (old == next) return
            pi("huntLoopMin", next)
            DLog.i("설정: 시간마다 귀환 ${old}분 → ${next}분")
        }

    var mpFull: Int get() = i("mpFull", 97); set(v) = pi("mpFull", v)
    var bookmarkTaps: Int get() = i("bookmarkTaps", 1); set(v) = pi("bookmarkTaps", v)
    var restMaxMin: Int get() = i("restMaxMin", 10); set(v) = pi("restMaxMin", v)
    var buyGap: Int get() = i("buyGap", 1500); set(v) = pi("buyGap", v)
    var deathResume: Boolean get() = b(deathKey, deathDefault); set(v) = pb(deathKey, v)
    /** 죽으면 리스타트 후 기다리는 분 */
    var deathWaitMin: Int get() = i("deathWaitMin", deathWaitDefault); set(v) = pi("deathWaitMin", v)
    var rejoinOn: Boolean get() = b("rejoinOn", false); set(v) = pb("rejoinOn", v)
    var urgentResume: Boolean get() = b("urgentResume", true); set(v) = pb("urgentResume", v)
    var troubleResume: Boolean get() = b("troubleResume", false); set(v) = pb("troubleResume", v)
    var maxTurns: Int get() = i("maxTurns", 0); set(v) = pi("maxTurns", v)

    /** F12(베르) 귀환: false = 귀환 주문서, true = 혈맹 귀환 주문서 */
    var retClan: Boolean get() = b("retClan", false); set(v) = pb("retClan", v)

    /** 상점 개수 입력 방식 (마지막으로 칸에 맞게 들어간 것, HunterBase.QTY_MODES) */
    var qtyMode: Int get() = i("qtyMode4", 1); set(v) = pi("qtyMode4", v)

    var huntAbyss: Boolean get() = b("huntAbyss", false); set(v) = pb("huntAbyss", v)

    /** 디버그 기록 (로그 + 실패 화면) */
    var debugLog: Boolean get() = b("debugLog", true); set(v) = pb("debugLog", v)

    /** [실시간 로그 전송] (관리자만, 기본 꺼짐) · 오늘 보낸 이미지 수 · 마지막 결과 */
    var liveLog: Boolean get() = b("liveLog", false); set(v) = pb("liveLog", v)
    var liveDay: Int get() = i("liveDay", 0); set(v) = pi("liveDay", v)
    var liveImages: Int get() = i("liveImages", 0); set(v) = pi("liveImages", v)
    var liveLast: String get() = sp.getString("liveLast", "") ?: ""; set(v) = sp.edit().putString("liveLast", v).apply()

    /** 관리자 모드. 켜 둔 값만으로는 안 되고 서버(시트 '관리자' 체크)가 허락한 기기여야 함 — 모든 관리자 기능이 이 값을 씀 */
    var admin: Boolean get() = b("admin", false) && License.isAdmin(app); set(v) = pb("admin", v)

    /** 동작 중 로그 숨김 (버튼은 그대로) */
    var runLogHidden: Boolean get() = b("runLogHidden", false); set(v) = pb("runLogHidden", v)

    /** 플로팅 바는 퍼플 화면에서만, 벗어나면 사냥 일시정지 */
    var purpleOnly: Boolean get() = b("purpleOnly", true); set(v) = pb("purpleOnly", v)

    /** 이 앱을 마지막으로 쓴 시각 (두 앱 중 어느 바를 보일지) */
    var lastUsedAt: Long get() = sp.getLong("lastUsedAt", 0L); set(v) = sp.edit().putLong("lastUsedAt", v).apply()

    /** 정지 상태 플로팅 바 접힘 (이동 손잡이 + 펼치기만) */
    var barFolded: Boolean get() = b("barFolded", false); set(v) = pb("barFolded", v)

    var vibrate: Boolean get() = b("vibrate", true); set(v) = pb("vibrate", v)
    var sound: Boolean get() = b("sound", true); set(v) = pb("sound", v)

    /** 축순이 없으면 자동 구매 */
    var autoBuy: Boolean get() = b("autoBuy", true); set(v) = pb("autoBuy", v)

    var buyCount: Int get() = i("buyCount", 100); set(v) = pi("buyCount", v)

    // ---- 상태 ----
    var running: Boolean get() = b("running", false); set(v) = pb("running", v)

    var overlayX: Int get() = i("overlayX", 0); set(v) = pi("overlayX", v)
    var overlayY: Int get() = i("overlayY", 0); set(v) = pi("overlayY", v)
    /** 처음 설정에서 할 차례 (1~3, SetupGuide) */
    var setupStep: Int get() = i("setupStep", 1); set(v) = pi("setupStep", v)
    var lastTab: Int get() = i("lastTab", 0); set(v) = pi("lastTab", v)
    var lastStop: String get() = sp.getString("lastStop", "") ?: ""; set(v) = sp.edit().putString("lastStop", v).apply()

    /** 실행 전에 꼭 정해야 하는데 안 된 것 */
    fun missing(): List<String> = Spot.values().filter { s ->
        s.isAction && ((s.required && key(s) == Key.NONE) || (key(s) == Key.POS && !isSet(s)))
    }.map { if (key(it) == Key.POS) "${it.short}(위치)" else "${it.short}(버튼)" }
}

object Util {
    @Suppress("DEPRECATION")
    fun screenSize(ctx: Context): Point {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            Point(b.width(), b.height())
        } else {
            val m = DisplayMetrics(); wm.defaultDisplay.getRealMetrics(m); Point(m.widthPixels, m.heightPixels)
        }
    }

    fun densityDpi(ctx: Context) = ctx.resources.displayMetrics.densityDpi

    fun isLandscape(ctx: Context): Boolean = screenSize(ctx).let { it.x > it.y }
}
