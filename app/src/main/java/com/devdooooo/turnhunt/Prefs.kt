package com.devdooooo.turnhunt

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/** 위치 묶음 — 편집할 때 한 묶음씩만 화면에 띄움 */
enum class Group(val label: String) {
    ENTER("입장·사냥"),
    TOWN("여관·정비"),
    INN("여관 가기"),
    SENSE("감지")
}

/** 퍼플 화면 버튼 (이미지로 찾아서 누름). POS = 직접 정한 위치, NONE = 안 씀 */
enum class Key(val label: String, val tpl: String?) {
    NONE("안 씀", null),
    POS("위치 마커", null),
    ALTG("Alt+G", "KEY_ALTG"),
    ATS("ATS", "KEY_ATS"),
    ESC("ESC", "KEY_ESC"),
    F1("F1", "KEY_F1"), F2("F2", "KEY_F2"), F3("F3", "KEY_F3"),
    F5("F5", "KEY_F5"), F6("F6", "KEY_F6"), F7("F7", "KEY_F7"), F8("F8", "KEY_F8"),
    F9("F9", "KEY_F9"), F10("F10", "KEY_F10"), F11("F11", "KEY_F11"), F12("F12", "KEY_F12");

    companion object { val BUTTONS = values().filter { it.tpl != null } }
}

/**
 * 누를 곳.
 *  - key != null : 행동 (퍼플 버튼 키를 정해 두면 그 버튼을 이미지로 찾아 누름)
 *  - tpl != null : 화면에서 이미지(글자·NPC)를 찾아 누름. 못 찾으면 마커 위치
 *  - 둘 다 없음  : 마커 위치 (구매 추가 단계, 감지 위치)
 * 위치 기본값은 퍼플 가로 화면 녹화(2340x1080) 기준 비율.
 */
enum class Spot(
    val label: String, val short: String, val group: Group,
    val px: Int, val py: Int,
    val key: Key? = null,
    val tpl: String? = null,
    val required: Boolean = false,
    val optional: Boolean = false
) {
    // 입장·사냥
    TELEPORT("축순 (축복받은 순간이동 주문서)", "축순", Group.ENTER, 2087, 446, key = Key.F6, required = true),
    BOOKMARK("축순 기억 목록 첫 줄 (##버땅12시)", "기억목록", Group.ENTER, 542, 56, tpl = "BOOKMARK"),
    PORTAL("공간의 일그러짐", "일그러짐", Group.ENTER, 1250, 540, tpl = "PORTAL"),
    OPT_LAND("대화: 버림받은 자들의 땅 (노란 줄)", "버땅선택", Group.ENTER, 590, 518, tpl = "OPT_LAND"),
    OPT_ABYSS("대화: 버림받은 자들의 땅:심연", "심연선택", Group.ENTER, 620, 544, tpl = "OPT_ABYSS"),
    OPT_STEP("대화: 발을 내딛는다", "발을내딛음", Group.ENTER, 559, 363, tpl = "OPT_STEP"),
    ATS("ATS 켜기/끄기", "ATS", Group.ENTER, 2266, 626, key = Key.ALTG, required = true),
    TELE("텔레포트 (적 찾기)", "텔포", Group.ENTER, 2042, 874, key = Key.F11),
    TURN_UNDEAD("턴 언데드 (선택받지 못한 자)", "턴언데드", Group.ENTER, 1985, 446, key = Key.F5),
    BER("오렌 대기 중 맞으면 바로 누를 키 (베르)", "베르", Group.ENTER, 2160, 874, key = Key.F12),

    // 여관·정비
    INN_KEY("여관열쇠", "여관열쇠", Group.TOWN, 2229, 637, key = Key.F10, required = true),
    MANA_SET("장비 → 마나회복 세트 (여관 도착 즉시)", "마나세트", Group.TOWN, 2089, 638, key = Key.F9),
    MEDITATE("메디테이션", "메디", Group.TOWN, 1760, 902, key = Key.F7, required = true),
    INT_SET("장비 → 지능 세트 (ATS 켤 때)", "지능세트", Group.TOWN, 2089, 638, key = Key.F9),
    BUFF1("버프 1", "버프1", Group.TOWN, 1620, 902, key = Key.NONE),
    BUFF2("버프 2", "버프2", Group.TOWN, 1690, 902, key = Key.NONE),
    BUFF3("버프 3", "버프3", Group.TOWN, 1690, 978, key = Key.NONE),

    // 여관 가기 (여관열쇠가 안 될 때: 귀환 → 말하는 두루마리 → 말섬 여관 → 셀레나)
    RETURN("귀환 주문서", "귀환", Group.INN, 1620, 978, key = Key.NONE),
    TALK_SCROLL("말하는 두루마리", "말두", Group.INN, 1961, 641, key = Key.F8),
    TALK_INN("두루마리 목록: 말하는 섬 여관", "말섬여관", Group.INN, 507, 316, tpl = "TALK_INN"),
    INNKEEPER("여관 주인 셀레나", "셀레나", Group.INN, 721, 476, tpl = "INNKEEPER"),
    RENT("대화: 방을 대여한다", "방대여", Group.INN, 569, 259, tpl = "RENT"),
    BUY1("대여 후 추가 터치 1", "추가1", Group.INN, 600, 420, optional = true),
    BUY2("대여 후 추가 터치 2", "추가2", Group.INN, 600, 480, optional = true),
    BUY3("대여 후 추가 터치 3", "추가3", Group.INN, 600, 540, optional = true),
    ENTER_ROOM("대화: 방 또는 홀로 들어간다", "방입장", Group.INN, 614, 336, tpl = "ENTER_ROOM"),
    SHOP_NPC("축순 구매: 트리아 시장에서 상점 검색 여는 곳", "상점검색", Group.INN, 566, 147),
    BIUS("날빠 판매: 오렌 잡화상 비우스 (좌표로 누름)", "비우스", Group.INN, 1753, 468),

    // 감지 (화면 색을 읽는 곳)
    MP_L("MP바 왼쪽 끝", "MP◀", Group.SENSE, 1200, 880),
    MP_R("MP바 오른쪽 끝", "MP▶", Group.SENSE, 1500, 880),
    HP_L("HP바 왼쪽 끝", "HP◀", Group.SENSE, 765, 878),
    HP_R("HP바 오른쪽 끝", "HP▶", Group.SENSE, 1077, 878),
    ZONE("존 글자 (Safety zone)", "존", Group.SENSE, 1792, 826),
    ATS_ICON("ATS 빨간 아이콘", "ATS표시", Group.SENSE, 1140, 740);

    val fx = px / 2340f
    val fy = py / 1080f
    val isAction get() = key != null

    companion object {
        val EXTRAS = listOf(BUY1, BUY2, BUY3)
        val BUFFS = listOf(BUFF1, BUFF2, BUFF3)
    }
}

/** 모든 설정값 저장소 */
@Volatile private var cache: Triple<Int, Int, Layout.M>? = null

class Prefs(ctx: Context) {
    private val app = ctx.applicationContext
    private val sp = app.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** 기본 위치(폰 2340×1080 기준)를 이 화면 비율에 맞춘 값 (태블릿 등) */
    private fun defFx(s: Spot): Float { val (w, h, m) = lay(); return (m.x(s.px.toFloat()) / w).coerceIn(0f, 1f) }
    private fun defFy(s: Spot): Float { val (_, h, m) = lay(); return (m.y(s.py.toFloat()) / h).coerceIn(0f, 1f) }
    private fun lay(): Triple<Int, Int, Layout.M> {
        val c = cache
        if (c != null) return c
        val p = Util.screenSize(app)
        val w = maxOf(p.x, p.y); val h = minOf(p.x, p.y)
        return Triple(w, h, Layout.of(w, h)).also { cache = it }
    }

    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun i(k: String, d: Int) = sp.getInt(k, d)
    private fun pb(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun pi(k: String, v: Int) = sp.edit().putInt(k, v).apply()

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

    /** 켜짐: 행동은 키가 '안 씀'이 아니면, 추가 터치는 스위치 */
    fun isOn(s: Spot) = when {
        s.isAction -> key(s) != Key.NONE
        s.optional -> b("on_${s.name}", false)
        else -> true
    }
    fun setOn(s: Spot, v: Boolean) = pb("on_${s.name}", v)

    // ---- 퍼플 버튼 위치 (키 찾기로 저장, 화면 비율) ----
    fun keyPos(k: Key): Pair<Float, Float>? {
        val x = sp.getFloat("kx_${k.name}", -1f); val y = sp.getFloat("ky_${k.name}", -1f)
        return if (x < 0 || y < 0) null else x to y
    }
    fun saveKeyPos(found: Map<Key, Pair<Float, Float>>) {
        val e = sp.edit()
        // 이번에 못 찾은 버튼은 전에 찾은 위치를 그대로 둠 (한 번 못 찾았다고 지우지 않음)
        found.forEach { (k, p) -> e.putFloat("kx_${k.name}", p.first).putFloat("ky_${k.name}", p.second) }
        e.apply()
    }

    // ---- 턴 설정 ----
    var mpReturn: Int get() = i("mpReturn", 5); set(v) = pi("mpReturn", v)
    var hpReturn: Int get() = i("hpReturn", 35); set(v) = pi("hpReturn", v)
    /** 오렌 설벽(이동·입장 중)에서 HP가 이 % 이하로 떨어지면 베르 */
    var berHp: Int get() = i("berHp", 80); set(v) = pi("berHp", v)
    /** 오렌 설벽(사냥터 밖)에서 포탈 찾는 중 HP가 이 % 이하면 여관열쇠로 피신 */
    var escapeHp: Int get() = i("escapeHp", 50); set(v) = pi("escapeHp", v)
    var mpFull: Int get() = i("mpFull", 97); set(v) = pi("mpFull", v)
    var bookmarkTaps: Int get() = i("bookmarkTaps", 1); set(v) = pi("bookmarkTaps", v)
    var restMaxMin: Int get() = i("restMaxMin", 15); set(v) = pi("restMaxMin", v)
    var buyGap: Int get() = i("buyGap", 1500); set(v) = pi("buyGap", v)
    /** 말하는 두루마리로 여관 도착까지 대기(ms) */
    var talkWait: Int get() = i("talkWait", 3000); set(v) = pi("talkWait", v)
    var buffGap: Int get() = i("buffGap", 1500); set(v) = pi("buffGap", v)
    /** ATS 중 이 초 동안 MP가 안 줄면(= 싸우는 중 아님) 텔레포트 */
    var teleIdleSec: Int get() = i("teleIdleSec5", 5); set(v) = pi("teleIdleSec5", v)   // 기본 5초 (예전 3초 설정은 새 키로 초기화)
    /** ATS 중 1초 안에 HP가 이 % 이상 깎이면 바로 텔레포트 (0 = 끔) */
    var teleHpDrop: Int get() = i("teleHpDrop", 10); set(v) = pi("teleHpDrop", v)
    /** 마지막 텔레포트 후 이 초가 지나면 싸우는 중이어도 무조건 텔레포트 (0 = 끔) */
    var teleMaxSec: Int get() = i("teleMaxSec", 15); set(v) = pi("teleMaxSec", v)
    var maxTurns: Int get() = i("maxTurns", 0); set(v) = pi("maxTurns", v)
    /** 입장할 사냥터: false = 버림받은 자들의 땅, true = 버림받은 자들의 땅:심연 */
    /** 장비 세트 번호: false = 지능 1번·엠틱 2번 (기본), true = 지능 2번·엠틱 1번 */
    var intSetIs2: Boolean get() = b("intSetIs2", false); set(v) = pb("intSetIs2", v)
    // ---- 순간이동·귀환 주문서 자동 구매 (오렌 비우스, 여관 회복 뒤 · 축순 이동 전) ----
    var supplyOn: Boolean get() = b("supplyOn", true); set(v) = pb("supplyOn", v)
    /** F11 텔레포트: true = 순간이동 마법 (주문서 확인·구매 안 함), false = 순간이동 주문서 */
    var tpMagic: Boolean get() = b("tpMagic", false); set(v) = pb("tpMagic", v)
    var tpMin: Int get() = i("tpMin", 20); set(v) = pi("tpMin", v)
    var tpKeep: Int get() = i("tpKeep", 100); set(v) = pi("tpKeep", v)
    /** F12(베르) 귀환: false = 귀환 주문서, true = 혈맹 귀환 주문서 */
    var retClan: Boolean get() = b("retClan", false); set(v) = pb("retClan", v)
    var retMin: Int get() = i("retMin", 5); set(v) = pi("retMin", v)
    var retKeep: Int get() = i("retKeep", 20); set(v) = pi("retKeep", v)
    /** 상점 개수 입력 방식 (마지막으로 칸에 맞게 들어간 것, 요정사냥과 같은 방식 번호) */
    var qtyMode: Int get() = i("qtyMode4", 1); set(v) = pi("qtyMode4", v)
    var huntAbyss: Boolean get() = b("huntAbyss", false); set(v) = pb("huntAbyss", v)
    /** PC방: 축순 대신 말하는 섬 여관 앞 '오라클(PC방 던전 안내인)'으로 바로 이동 */
    var pcRoom: Boolean get() = b("pcRoom", false); set(v) = pb("pcRoom", v)
    /** ATS 끝나고 귀환할 때 무게가 50% 이상이면 오렌 잡화상(비우스)에서 날빠 판매 후 여관으로 */
    /** ATS 사냥 중 '선택받지 못한 자'가 보이면 턴 언데드(F5) → 그 몬스터 터치 */
    var turnUndead: Boolean get() = b("turnUndead", false); set(v) = pb("turnUndead", v)
    var tuGapMs: Int get() = i("tuGapMs", 1000); set(v) = pi("tuGapMs", v)
    var sellNalppa: Boolean get() = b("sellNalppa", false); set(v) = pb("sellNalppa", v)
    /** 날빠 팔 때 '마물의 기운'도 같이 판매 */
    var sellMamul: Boolean get() = b("sellMamul", true); set(v) = pb("sellMamul", v)
    var atsOffBeforeReturn: Boolean get() = b("atsOff", true); set(v) = pb("atsOff", v)
    /** 디버그 기록 (로그 + 실패 화면) */
    var debugLog: Boolean get() = b("debugLog", true); set(v) = pb("debugLog", v)
    /** 관리자 모드 (제목 7번 탭) — 디버그 기록은 관리자만 */
    /** 관리자 모드. 켜 둔 값만으로는 안 되고 서버(시트 '관리자' 체크)가 허락한 기기여야 함 — 모든 관리자 기능이 이 값을 씀 */
    var admin: Boolean get() = b("admin", false) && License.isAdmin(app); set(v) = pb("admin", v)
    /** 개선용 자동 보내기 (관리자): 10턴마다 한 턴 녹화 → GitHub에 올림 */
    /** 동작 중 로그 숨김 (버튼은 그대로) */
    var runLogHidden: Boolean get() = b("runLogHidden", false); set(v) = pb("runLogHidden", v)
    /** 플로팅 바는 퍼플 화면에서만, 벗어나면 사냥 일시정지 */
    var purpleOnly: Boolean get() = b("purpleOnly", true); set(v) = pb("purpleOnly", v)
    /** 정지 상태 플로팅 바 접힘 (이동 손잡이 + 펼치기만) */
    var barFolded: Boolean get() = b("barFolded", false); set(v) = pb("barFolded", v)
    var fbOn: Boolean get() = b("fbOn", false); set(v) = pb("fbOn", v)
    var fbToken: String get() = sp.getString("fbToken", "") ?: ""; set(v) = sp.edit().putString("fbToken", v).apply()
    var fbSent: Int get() = i("fbSent", 0); set(v) = pi("fbSent", v)
    /** 남은 녹화 판 수 (켤 때 5로) */
    var fbLeft: Int get() = i("fbLeft", 0); set(v) = pi("fbLeft", v)
    var vibrate: Boolean get() = b("vibrate", true); set(v) = pb("vibrate", v)
    var sound: Boolean get() = b("sound", true); set(v) = pb("sound", v)
    /** 축순이 없으면 자동 구매 */
    var autoBuy: Boolean get() = b("autoBuy", true); set(v) = pb("autoBuy", v)
    var buyCount: Int get() = i("buyCount", 100); set(v) = pi("buyCount", v)

    // ---- 상태 ----
    var running: Boolean get() = b("running", false); set(v) = pb("running", v)
    var overlayX: Int get() = i("overlayX", 0); set(v) = pi("overlayX", v)
    var overlayY: Int get() = i("overlayY", 0); set(v) = pi("overlayY", v)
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
