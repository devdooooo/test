package com.devdooooo.elfats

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
    SENSE("감지"),
    SHOP("상점")
}

/** 퍼플 화면 버튼 (이미지로 찾아서 누름). POS = 직접 정한 위치, NONE = 안 씀 */
enum class Key(val label: String, val tpl: String?) {
    NONE("안 씀", null),
    POS("위치 마커", null),
    ALTG("Alt+G", "KEY_ALTG"),
    ATS("ATS", "KEY_ATS"),
    ESC("ESC", "KEY_ESC"),
    TAB("Tab", "KEY_TAB"),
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
    TELEPORT("축순 (퀵슬롯 F2 탭의 F11)", "축순", Group.ENTER, 2087, 446, key = Key.F11, required = true),
    BOOKMARK("축순 기억 목록 첫 줄 (##버땅12시)", "기억목록", Group.ENTER, 542, 56, tpl = "BOOKMARK"),
    PORTAL("공간의 일그러짐", "일그러짐", Group.ENTER, 1250, 540, tpl = "PORTAL"),
    OPT_LAND("대화: 버림받은 자들의 땅 (노란 줄)", "버땅선택", Group.ENTER, 590, 518, tpl = "OPT_LAND"),
    OPT_ABYSS("대화: 버림받은 자들의 땅:심연", "심연선택", Group.ENTER, 620, 544, tpl = "OPT_ABYSS"),
    OPT_STEP("대화: 발을 내딛는다", "발을내딛음", Group.ENTER, 559, 363, tpl = "OPT_STEP"),
    ATS("ATS 켜기/끄기", "ATS", Group.ENTER, 2266, 626, key = Key.ALTG, required = true),
    TELE("텔레포트 (적 회피·적 찾기)", "텔포", Group.ENTER, 2042, 874, key = Key.F11),
    // 요정: MP 관리 · 디버프
    SOUL("소울 (HP → MP)", "소울", Group.ENTER, 1620, 826, key = Key.NONE),
    HEAL("힐 (F1 탭의 F6 — F1 → F6 → 0.1초 → F6 로 2번)", "힐", Group.ENTER, 1690, 826, key = Key.F6),
    GHEAL("익힐", "익힐", Group.ENTER, 1690, 902, key = Key.NONE),
    DEBUFF_FIX("디버프 해결 (리무브 커스 등)", "디버프해결", Group.ENTER, 1760, 826, key = Key.NONE),
    INVEN("인벤토리 열기 (Tab — 무기 손상도 확인·숫돌 수리)", "인벤", Group.ENTER, 2120, 72, key = Key.TAB),
    WHET("숫돌 (퀵슬롯 F2 탭의 F12 — F2 → F12 → 무기 누름)", "숫돌", Group.ENTER, 2229, 902, key = Key.F12),
    RESTART("죽었을 때 리스타트 버튼 (📷 등록하면 이미지로 찾음)", "리스타트", Group.ENTER, 1170, 600, tpl = "RESTART"),

    // 여관·정비
    INN_KEY("여관열쇠 (안 써도 됨)", "여관열쇠", Group.TOWN, 2229, 637, key = Key.NONE),

    // 여관 가기 (여관열쇠가 안 될 때: 귀환 → 말하는 두루마리 → 말섬 여관 → 셀레나)
    RETURN("귀환 주문서", "귀환", Group.INN, 1620, 978, key = Key.NONE),
    TALK_TAB("퀵슬롯 F2 탭 열기 (두루마리·축순)", "F2탭", Group.INN, 1700, 826, key = Key.F2),
    TALK_SCROLL("말하는 두루마리 ② (퀵슬롯 F2 탭의 F9)", "말두", Group.INN, 1961, 641, key = Key.F9, required = true),
    TAB_RESET("퀵슬롯 F1 탭으로 되돌리기 (평소엔 늘 F1)", "탭초기화", Group.INN, 1620, 826, key = Key.F1),
    TAB3("퀵슬롯 F3 탭 열기", "F3탭", Group.INN, 1780, 826, key = Key.F3),
    TALK_TOWN("두루마리 목록: [오렌] 텔레포터 (보충 마을)", "보충마을", Group.INN, 570, 133, tpl = "TALK_TOWN"),
    TALK_KENT("두루마리 목록: [켄트] 잡화 상인 (어스 받는 곳)", "켄트", Group.INN, 590, 161, tpl = "TALK_KENT"),
    PARTY_TAB("파티 초대 ① 퀵슬롯 탭 바꾸기", "파티탭", Group.TOWN, 1700, 826, key = Key.F2),
    PARTY("파티 초대 ② 초대 키", "파티초대", Group.TOWN, 1700, 902, key = Key.F5),
    PARTY_TARGET("파티 초대 ③ 어스 요정 누르기 (켄트)", "어스요정", Group.TOWN, 1438, 360, tpl = "PARTY_ELF"),
    PARTY_BACK("파티 초대 ④ 퀵슬롯 탭 되돌리기", "탭복귀", Group.TOWN, 1620, 826, key = Key.F1),
    TALK_INN("두루마리 목록: 말하는 섬 여관", "말섬여관", Group.INN, 507, 316, tpl = "TALK_INN"),
    INNKEEPER("여관 주인 셀레나", "셀레나", Group.INN, 721, 476, tpl = "INNKEEPER"),
    RENT("대화: 방을 대여한다", "방대여", Group.INN, 569, 259, tpl = "RENT"),
    BUY1("대여 후 추가 터치 1", "추가1", Group.INN, 600, 420, optional = true),
    BUY2("대여 후 추가 터치 2", "추가2", Group.INN, 600, 480, optional = true),
    BUY3("대여 후 추가 터치 3", "추가3", Group.INN, 600, 540, optional = true),
    ENTER_ROOM("대화: 방 또는 홀로 들어간다", "방입장", Group.INN, 614, 336, tpl = "ENTER_ROOM"),
    SHOP_NPC("축순 구매: 트리아 시장에서 상점 검색 여는 곳", "상점검색", Group.INN, 566, 147),

    // 상점 (마을 정리) — 위치는 [위치] › 상점에서 맞춤. 켠 것만 실행
    SHOP_NPC_E("오렌 잡화상 비우스 (좌표로 누름 — 오렌 텔레포터 도착 자리가 늘 같음)", "비우스", Group.SHOP, 1753, 468),
    SHOP_SELL_TAB("상점 대화: Sell", "판매탭", Group.SHOP, 745, 464, tpl = "SELL_BTN"),
    SELL_NALPPA("판매: 날빠", "날빠판매", Group.SHOP, 620, 360, optional = true),
    SELL_MAMUL("판매: 마물의 기운", "마물판매", Group.SHOP, 620, 420, tpl = "SELL_ROW2", optional = true),
    SHOP_BUY_TAB("상점 대화: Buy", "구매탭", Group.SHOP, 595, 464),
    BUY_ARROW("구매: 화살 (하이네 시반, 이미지로 자동)", "화살구매", Group.SHOP, 620, 360, optional = true),
    BUY_TELE("구매: 축순", "축순구매", Group.SHOP, 620, 420, optional = true),
    BUY_WAFER("구매: 와퍼", "와퍼구매", Group.SHOP, 620, 480, optional = true),
    BUY_RED("구매: 뚱빨 (오렌 비우스, F5 개수 유지)", "뚱빨구매", Group.SHOP, 620, 540, optional = true),
    BUY_TP("구매: 순간이동 주문서 (오렌 비우스, F11 개수 유지)", "순간이동구매", Group.SHOP, 620, 600, optional = true),
    BUY_RET("구매: 귀환 주문서·혈맹 귀환 주문서 (오렌 비우스, F12 개수 유지)", "귀환구매", Group.SHOP, 620, 660, optional = true),
    SHOP_OK("상점 목록: Sell·Buy 확인 버튼", "상점확인", Group.SHOP, 782, 621, tpl = "SELL_OK"),

    // 감지 (화면 색을 읽는 곳)
    MP_L("MP바 왼쪽 끝", "MP◀", Group.SENSE, 1200, 880),
    MP_R("MP바 오른쪽 끝", "MP▶", Group.SENSE, 1500, 880),
    HP_L("HP바 왼쪽 끝", "HP◀", Group.SENSE, 765, 878),
    HP_R("HP바 오른쪽 끝", "HP▶", Group.SENSE, 1077, 878),
    ZONE("존 글자 (Safety zone)", "존", Group.SENSE, 1792, 826),
    ATS_ICON("ATS 빨간 아이콘", "ATS표시", Group.SENSE, 1140, 740),
    ARROW_CNT("화살 개수 숫자", "화살수", Group.SENSE, 1700, 980);

    val fx = px / 2340f
    val fy = py / 1080f
    val isAction get() = key != null

    companion object {
        val EXTRAS = listOf(BUY1, BUY2, BUY3)
        val SELLS = listOf(SELL_NALPPA, SELL_MAMUL)
        val BUYS = listOf(BUY_ARROW, BUY_TELE, BUY_WAFER, BUY_RED, BUY_TP, BUY_RET)
    }
}

/** 모든 설정값 저장소 */
@Volatile private var cache: Triple<Int, Int, Layout.M>? = null

/**
 * 사는 물건 (모두 같은 방식): 퀵슬롯 [탭]의 [칸] 개수를 읽고 → F1 탭으로 돌아옴 →
 * '이 개수 이하'면 '유지 개수'까지 모자란 만큼만 삼 (축순은 트리아 시장 최저가)
 */
enum class Stock(val label: String, val defTab: Int, val defSlot: Int, val defKeep: Int, val defMin: Int) {
    ARROW("화살", 1, 7, 10000, 5000),
    RED("뚱빨 (체력 회복제)", 1, 5, 100, 99),
    TELE("축순", 2, 11, 100, 10),
    TP("순간이동 주문서", 1, 11, 100, 19),
    RET("귀환 주문서 (또는 혈맹 귀환)", 1, 12, 20, 19)
}

class Prefs(ctx: Context) {
    fun stTab(s: Stock) = i("st_tab_${s.name}", s.defTab).coerceIn(1, 3)
    fun setStTab(s: Stock, v: Int) = pi("st_tab_${s.name}", v.coerceIn(1, 3))
    fun stSlot(s: Stock) = i("st_slot_${s.name}", s.defSlot).coerceIn(5, 12)
    fun setStSlot(s: Stock, v: Int) = pi("st_slot_${s.name}", v.coerceIn(5, 12))
    fun stKeep(s: Stock) = i("st_keep_${s.name}", when (s) { Stock.RED -> i("redKeep", s.defKeep); Stock.TELE -> i("buyCount", s.defKeep); else -> s.defKeep })
    fun setStKeep(s: Stock, v: Int) = pi("st_keep_${s.name}", v.coerceIn(1, 99999))
    fun stMin(s: Stock) = i("st_min_${s.name}", s.defMin)
    fun setStMin(s: Stock, v: Int) = pi("st_min_${s.name}", v.coerceIn(0, 99999))

    companion object {
        /** 공간의 일그러짐 대화 › 고를 줄. 그림자 신전은 '그림자 신전' 흰 제목 아래 노란 줄 순서(1·2·3번째)로 고름 */
        val PORTAL_DUNGEONS = listOf(
            "버림받은 자들의 땅",
            "버림받은 자들의 땅:심연",
            "그림자 신전 1층",
            "그림자 신전 2층",
            "그림자 신전:심연"
        )
        /** PC방 오라클에서 갈 곳: 이름, 목록 줄 이미지, 그다음 층 선택 창에서 누를 층 (0 = 층 창이 없는 곳) */
        class PcPlace(val name: String, val tpl: String, val floor: Int = 0)
        /** PC방 오라클 'ATS 가능 사냥터' (노란 글씨) */
        val PC_DUNGEONS = listOf(
            PcPlace("버림받은 자들의 땅", "ORA_LAND"),
            PcPlace("버림받은 자들의 땅:심연", "ORA_ABYSS"),
            PcPlace("그림자 신전 1층", "ORA_SHADOW", 1),
            PcPlace("그림자 신전 2층", "ORA_SHADOW", 2),
            PcPlace("그림자 신전:심연", "ORA_SHADOW_ABYSS")
        )
    }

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
        s.optional -> b("on_${s.name}", s == Spot.BUY_ARROW || s == Spot.SELL_NALPPA || s == Spot.SELL_MAMUL || s == Spot.BUY_RED || s == Spot.BUY_TELE || s == Spot.BUY_TP || s == Spot.BUY_RET)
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
        Key.BUTTONS.forEach { e.remove("kx_${it.name}").remove("ky_${it.name}") }
        found.forEach { (k, p) -> e.putFloat("kx_${k.name}", p.first).putFloat("ky_${k.name}", p.second) }
        e.apply()
    }

    // ---- 턴 설정 ----
    /** HP가 이 % 이하면 바로 귀환 */
    var hpReturn: Int get() = i("hpReturn2", 30); set(v) = pi("hpReturn2", v)
    /** 오렌 설벽(사냥터 밖)에서 포탈 찾는 중 HP가 이 % 이하면 여관열쇠로 피신 */
    var escapeHp: Int get() = i("escapeHp", 50); set(v) = pi("escapeHp", v)
    var mpFull: Int get() = i("mpFull", 97); set(v) = pi("mpFull", v)
    var bookmarkTaps: Int get() = i("bookmarkTaps", 1); set(v) = pi("bookmarkTaps", v)
    var restMaxMin: Int get() = i("restMaxMin", 15); set(v) = pi("restMaxMin", v)
    var buyGap: Int get() = i("buyGap", 1500); set(v) = pi("buyGap", v)
    /** 말하는 두루마리로 여관 도착까지 대기(ms) */
    var talkWait: Int get() = i("talkWait", 1500); set(v) = pi("talkWait", v)

    // ---- 요정: MP 관리 (소울 + 힐) — 기능만, 수치는 추후 고도화 ----
    /** MP가 이 % 이하이고 HP가 soulMinHp % 이상이면 소울 (HP → MP) */
    var soulMp: Int get() = i("soulMp", 30); set(v) = pi("soulMp", v)
    /** 소울 조합: 0 = 소울 1번 + 힐 2번, 1 = 소울 1번 + 익힐 1번 */
    var mpCombo: Int get() = i("mpCombo", 0); set(v) = pi("mpCombo", v)
    /** 소울 조합 간격(초), MP가 soulLowMp % 미만이면 soulLowSec 초 */
    /** 소울 조합 간격(초): MP ≤ soulLowMp → soulLowSec, MP ≥ soulHighMp → soulHighSec, 그 사이 → soulSec */
    var soulSec: Int get() = i("soulSec2", 40); set(v) = pi("soulSec2", v)
    var soulLowMp: Int get() = i("soulLowMp2", 50); set(v) = pi("soulLowMp2", v)
    var soulLowSec: Int get() = i("soulLowSec2", 30); set(v) = pi("soulLowSec2", v)
    var soulHighMp: Int get() = i("soulHighMp", 80); set(v) = pi("soulHighMp", v)
    var soulHighSec: Int get() = i("soulHighSec", 50); set(v) = pi("soulHighSec", v)
    var soulMinHp: Int get() = i("soulMinHp", 60); set(v) = pi("soulMinHp", v)
    /** HP가 이 % 이하면 힐 */
    var healHp: Int get() = i("healHp", 60); set(v) = pi("healHp", v)
    /** MP가 healTimerMp % 이상이면 healTimerSec 초에 한 번 힐 (F1 → F6 → 0.1초 → F6) */
    var healTimerOn: Boolean get() = b("healTimerOn2", true); set(v) = pb("healTimerOn2", v)
    var healTimerMp: Int get() = i("healTimerMp2", 80); set(v) = pi("healTimerMp2", v)
    var healTimerSec: Int get() = i("healTimerSec", 10); set(v) = pi("healTimerSec", v)
    /** 몬스터(구울·에틴·다이어울프 등) 보이면 텔레포트 — 학습 모델이 들어가야 동작 */
    var avoidOn: Boolean get() = b("avoidOn", true); set(v) = pb("avoidOn", v)
    /** 디버프 아이콘(사일런스·커스 패럴라이즈·디케이 포션) 감시 */
    var debuffOn: Boolean get() = b("debuffOn", true); set(v) = pb("debuffOn", v)
    /** 사냥 중 무기(인벤토리 첫 칸) 손상도 확인 → 손상되면 귀환 → 비우스 숫돌 구매 → 수리 */
    var dmgOn: Boolean get() = b("dmgOn", true); set(v) = pb("dmgOn", v)
    var dmgSec: Int get() = i("dmgSec", 15); set(v) = pi("dmgSec", v)
    /** 손상도가 이 값 이상이면 수리하러 감 */
    var dmgMin: Int get() = i("dmgMin", 1); set(v) = pi("dmgMin", v)
    /** 디버프 걸리면: 0 = 바로 귀환 → 풀릴 때까지 기다렸다가 마을 준비부터, 1 = 텔레포트 → 해결 키 → 안 풀리면 귀환 */
    var debuffMode: Int get() = i("debuffMode", 0); set(v) = pi("debuffMode", v)
    /** 귀환 후 디버프가 풀리기를 기다리는 최대 분 */
    var debuffWaitMin: Int get() = i("debuffWaitMin", 5); set(v) = pi("debuffWaitMin", v)
    /** 죽으면 리스타트 후 기다리는 분 */
    var deathWaitMin: Int get() = i("deathWaitMin", 15); set(v) = pi("deathWaitMin", v)
    /** 화살 구매: 개수 1 = 화살 몇 발, 한 번에 살 수 있는 최대 개수 */
    var arrowPerUnit: Int get() = i("arrowPerUnit", 5); set(v) = pi("arrowPerUnit", v)
    var arrowMaxUnits: Int get() = i("arrowMaxUnits", 999); set(v) = pi("arrowMaxUnits", v)
    /** 사냥 N분이 지나면 말하는 섬 여관으로 가서 멈추고 'ATS 시간 확인' 알림 (0 = 끔) */
    var huntMaxMin: Int get() = i("huntMaxMin", 0); set(v) = pi("huntMaxMin", v)
    /** 출발 전 켄트에서 어스 요정 파티 → 어스 받고 강퇴되면 출발 */
    var partyOn: Boolean get() = b("partyOn", true); set(v) = pb("partyOn", v)
    /** 파티 들어온 뒤 어스·강퇴를 기다리는 최대 초 */
    var partyWaitSec: Int get() = i("partyWaitSec", 30); set(v) = pi("partyWaitSec", v)
    // ---- 마을 정리 (판매·구매) — 기능만, 좌표는 추후 고도화 ----
    var townOn: Boolean get() = b("townOn", true); set(v) = pb("townOn", v)
    var buyArrowCnt: Int get() = i("buyArrowCnt", 999); set(v) = pi("buyArrowCnt", v)
    /** 은 화살 (끄면 그냥 화살) */
    var silverArrow: Boolean get() = b("silverArrow", true); set(v) = pb("silverArrow", v)
    var buyTeleCnt: Int get() = i("buyTeleCnt", 50); set(v) = pi("buyTeleCnt", v)
    var buyWaferCnt: Int get() = i("buyWaferCnt", 10); set(v) = pi("buyWaferCnt", v)
    var buyRedCnt: Int get() = i("buyRedCnt", 50); set(v) = pi("buyRedCnt", v)
    /** 뚱빨(체력 회복제) 유지 개수 — 퀵슬롯 F5 개수를 읽어 모자란 만큼 삼 */
    /** 상점 개수 입력 방식 (마지막으로 칸에 맞게 들어간 것, Hunter.QTY_MODES) */
    var qtyMode: Int get() = i("qtyMode4", 1); set(v) = pi("qtyMode4", v)
    /** 귀환 칸(F12)에 둔 주문서: false = 귀환 주문서, true = 혈맹 귀환 주문서 */
    var retClan: Boolean get() = b("retClan", false); set(v) = pb("retClan", v)
    var redKeep: Int get() = i("redKeep", 100); set(v) = pi("redKeep", v)
    var shopGap: Int get() = i("shopGap", 1200); set(v) = pi("shopGap", v)
    fun buyCnt(s: Spot): Int = when (s) {
        Spot.BUY_ARROW -> buyArrowCnt; Spot.BUY_TELE -> buyTeleCnt
        Spot.BUY_WAFER -> buyWaferCnt; Spot.BUY_RED -> buyRedCnt; else -> 1
    }
    var maxTurns: Int get() = i("maxTurns", 0); set(v) = pi("maxTurns", v)
    /** 입장할 사냥터: false = 버림받은 자들의 땅, true = 버림받은 자들의 땅:심연 */
    var huntAbyss: Boolean get() = b("huntAbyss", false); set(v) = pb("huntAbyss", v)
    /** 일그러짐에서 고를 사냥터 (0..4, PORTAL_DUNGEONS). 예전 '심연' 켜기를 이어받음 */
    var portalDungeon: Int get() = i("portalDungeon", if (huntAbyss) 1 else 0); set(v) = pi("portalDungeon", v)
    /**
     * PC방 오라클에서 갈 ATS 던전 (PC_DUNGEONS 순서). v0.40.0 에서 그림자 신전이 1층·2층으로 나뉘어 새 이름(pcPlace)으로 저장하고,
     * 아직 없으면 예전 번호(0 땅, 1 심연, 2 그림자 신전, 3 그림자 신전:심연)를 옮겨 읽음 — 그림자 신전은 1층으로.
     * v0.40.0 에만 있던 5·6번(오염된·타락한 축복의 땅)이 저장돼 있으면 그 전에 고른 장소로 돌아감
     */
    var pcDungeon: Int
        get() = i("pcPlace", -1).takeIf { it in PC_DUNGEONS.indices }
            ?: i("pcDungeon", if (huntAbyss) 1 else 0).let { if (it == 3) 4 else it }
        set(v) = pi("pcPlace", v)
    /** PC방: 축순 대신 말하는 섬 여관 앞 '오라클(PC방 던전 안내인)'으로 바로 이동 */
    /** 사냥 장소: 0 = ATS 던전(축순 → 일그러짐), 1 = 필드(축순 기억 위치에서 바로 ATS), 2 = PC방 던전(오라클) */
    var huntMode: Int get() = i("huntMode", if (b("pcRoom", false)) 2 else 0); set(v) = pi("huntMode", v)
    /** PC방으로 바꾸기 전 일반에서 '필드'를 골라 뒀는지 — 일반으로 돌아오면 되살림 */
    var generalField: Boolean get() = b("generalField", false); set(v) = pb("generalField", v)
    val pcRoom: Boolean get() = huntMode == 2
    val field: Boolean get() = huntMode == 1
    /** 화살이 이 개수 이하면 보충하러 감 (0 = 개수 안 봄) */
    var arrowMin: Int get() = i("arrowMin", 300); set(v) = pi("arrowMin", v)
    /** 사냥 중 화살이 이 초 동안 안 줄면 텔레포트 (0 = 안 함) */
    var arrowIdleSec: Int get() = i("arrowIdleSec", 5); set(v) = pi("arrowIdleSec", v)
    var atsOffBeforeReturn: Boolean get() = b("atsOff", true); set(v) = pb("atsOff", v)
    /** 디버그 기록 (로그 + 실패 화면) */
    var debugLog: Boolean get() = b("debugLog", true); set(v) = pb("debugLog", v)
    /** 관리자 모드 (제목 7번 탭). 저장된 값만으로는 안 열리고 서버가 관리자라고 한 기기여야 함 — 녹화·학습·전체 기록·디버그가 모두 이 값을 봄 */
    var admin: Boolean get() = b("admin", false) && License.isAdmin(app); set(v) = pb("admin", v)
    /** 퍼플이 앞에 있을 때만 바를 보이고, 사냥 중 벗어나면 일시정지 */
    var purpleOnly: Boolean get() = b("purpleOnly", true); set(v) = pb("purpleOnly", v)
    var vibrate: Boolean get() = b("vibrate", true); set(v) = pb("vibrate", v)
    var sound: Boolean get() = b("sound", true); set(v) = pb("sound", v)
    /** 축순이 없으면 자동 구매 */
    var autoBuy: Boolean get() = b("autoBuy", true); set(v) = pb("autoBuy", v)
    var buyCount: Int get() = i("buyCount", 100); set(v) = pi("buyCount", v)

    // ---- 상태 ----
    var running: Boolean get() = b("running", false); set(v) = pb("running", v)
    var overlayX: Int get() = i("overlayX", 0); set(v) = pi("overlayX", v)
    var overlayY: Int get() = i("overlayY", 0); set(v) = pi("overlayY", v)
    /** 동작 중 로그 숨김 (버튼은 그대로) */
    var runLogHidden: Boolean get() = b("runLogHidden", false); set(v) = pb("runLogHidden", v)
    /** 정지 상태 플로팅 바 접힘 (이동 손잡이 + 펼치기만) */
    var barFolded: Boolean get() = b("barFolded", false); set(v) = pb("barFolded", v)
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
