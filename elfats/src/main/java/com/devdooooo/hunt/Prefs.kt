package com.devdooooo.hunt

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
enum class Key(val label: String, val tpl: String?, val minScore: Double = 0.86) {
    NONE("안 씀", null),
    POS("위치 마커", null),
    // Alt+G·ATS 글자 버튼은 다른 키보다 그림 일치율이 낮게 나와(글자가 길고 '+'가 섞임) 더 느슨하게 찾음 (Doo 12/23)
    ALTG("Alt+G", "KEY_ALTG", 0.78),
    ATS("ATS", "KEY_ATS", 0.78),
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
    TELEPORT("축순", "축순", Group.ENTER, 2087, 446, key = Key.F11, required = true),
    BOOKMARK("축순 기억 목록 첫 줄", "기억목록", Group.ENTER, 542, 56, tpl = "BOOKMARK"),
    PORTAL("공간의 일그러짐", "일그러짐", Group.ENTER, 1250, 540, tpl = "PORTAL"),
    OPT_LAND("대화: 버림받은 자들의 땅", "땅선택", Group.ENTER, 590, 518, tpl = "OPT_LAND"),
    OPT_ABYSS("대화: 버림받은 자들의 땅:심연", "심연선택", Group.ENTER, 620, 544, tpl = "OPT_ABYSS"),
    OPT_STEP("대화: 발을 내딛는다", "발을내딛음", Group.ENTER, 559, 363, tpl = "OPT_STEP"),
    // 말하는 두루마리로 여관에 내리면 늘 같은 자리라 오라클도 늘 같은 곳에 보임 (폰·태블릿 기록 24번 + 접는 폰 캡처 12/24)
    ORACLE("PC방 오라클 (말하는 섬 여관에 도착한 자리)", "오라클", Group.ENTER, 1171, 779, tpl = "ORA_NPC"),
    ATS("ATS 켜기/끄기", "ATS", Group.ENTER, 2266, 626, key = Key.ALTG, required = true),
    TELE("텔레포트", "텔레포트", Group.ENTER, 2042, 874, key = Key.F11),
    // 요정: MP 관리 · 디버프
    SOUL("소울", "소울", Group.ENTER, 1620, 826, key = Key.NONE),
    HEAL("힐", "힐", Group.ENTER, 1690, 826, key = Key.F6),
    GHEAL("익힐", "익힐", Group.ENTER, 1690, 902, key = Key.NONE),
    DEBUFF_FIX("리무브", "리무브", Group.ENTER, 1760, 826, key = Key.NONE),
    INVEN("인벤토리 (Tab)", "인벤토리", Group.ENTER, 2120, 72, key = Key.TAB),
    WHET("숫돌", "숫돌", Group.ENTER, 2229, 902, key = Key.F12),

    // 여관 가기 (말하는 두루마리 → 말섬 여관 → 셀레나)
    // 퀵슬롯 탭 열기는 F1~F3 고정 (Doo 12/23). 예전에 탭 버튼을 위치 마커로 정해 둔 사람만 그 마커를 씀
    TALK_TAB("퀵슬롯 F2 탭", "F2탭", Group.INN, 1700, 826, key = Key.F2),
    TALK_SCROLL("말하는 두루마리", "말하는 두루마리", Group.INN, 1961, 641, key = Key.F9, required = true),
    TAB_RESET("퀵슬롯 F1 탭", "F1탭", Group.INN, 1620, 826, key = Key.F1),
    TAB3("퀵슬롯 F3 탭", "F3탭", Group.INN, 1780, 826, key = Key.F3),
    TALK_TOWN("말하는 두루마리 목록: [오렌] 텔레포터", "오렌", Group.INN, 570, 133, tpl = "TALK_TOWN"),
    TALK_KENT("말하는 두루마리 목록: [켄트] 잡화 상인", "켄트", Group.INN, 590, 161, tpl = "TALK_KENT"),
    PARTY("파티 초대", "파티초대", Group.TOWN, 1700, 902, key = Key.F5),
    PARTY_TARGET("어스 요정 (켄트)", "어스요정", Group.TOWN, 1438, 360, tpl = "PARTY_ELF"),
    TALK_INN("말하는 두루마리 목록: 말하는 섬 여관", "여관", Group.INN, 507, 316, tpl = "TALK_INN"),
    INNKEEPER("여관 주인 셀레나", "셀레나", Group.INN, 721, 476, tpl = "INNKEEPER"),
    RENT("대화: 방을 대여한다", "방대여", Group.INN, 569, 259, tpl = "RENT"),
    BUY1("대여 후 추가 터치 1", "추가1", Group.INN, 600, 420, optional = true),
    BUY2("대여 후 추가 터치 2", "추가2", Group.INN, 600, 480, optional = true),
    BUY3("대여 후 추가 터치 3", "추가3", Group.INN, 600, 540, optional = true),
    ENTER_ROOM("대화: 방 또는 홀로 들어간다", "방입장", Group.INN, 614, 336, tpl = "ENTER_ROOM"),
    SHOP_NPC("트리아 시장 상점 검색", "상점검색", Group.INN, 566, 147),

    // 상점 (마을 정리) — 위치는 [위치] › 상점에서 맞춤. 켠 것만 실행
    SHOP_NPC_E("오렌 잡화상 비우스", "비우스", Group.SHOP, 1753, 468),
    WARE_NPC("오렌 창고지기 히림", "히림", Group.SHOP, 1173, 727),
    SHOP_SELL_TAB("상점 대화: Sell", "판매탭", Group.SHOP, 745, 464, tpl = "SELL_BTN"),
    SELL_NALPPA("판매: 날빠", "날빠판매", Group.SHOP, 620, 360, optional = true),
    SELL_MAMUL("판매: 마물의 기운", "마물판매", Group.SHOP, 620, 420, tpl = "SELL_ROW2", optional = true),
    SHOP_BUY_TAB("상점 대화: Buy", "구매탭", Group.SHOP, 595, 464),
    BUY_ARROW("구매: 화살", "화살구매", Group.SHOP, 620, 360, optional = true),
    BUY_TELE("구매: 축순", "축순구매", Group.SHOP, 620, 420, optional = true),
    BUY_WAFER("구매: 와퍼", "와퍼구매", Group.SHOP, 620, 480, optional = true),
    BUY_RED("구매: 체력 회복제", "회복제구매", Group.SHOP, 620, 540, optional = true),
    BUY_TP("구매: 순간이동 주문서", "순간이동구매", Group.SHOP, 620, 600, optional = true),
    BUY_RET("구매: 귀환 주문서", "귀환구매", Group.SHOP, 620, 660, optional = true),
    SHOP_OK("상점 확인 버튼 (Sell·Buy)", "상점확인", Group.SHOP, 782, 621, tpl = "SELL_OK"),

    // 감지 (화면 색을 읽는 곳)
    MP_L("MP바 왼쪽 끝", "MP◀", Group.SENSE, 1200, 880),
    MP_R("MP바 오른쪽 끝", "MP▶", Group.SENSE, 1500, 880),
    HP_L("HP바 왼쪽 끝", "HP◀", Group.SENSE, 765, 878),
    HP_R("HP바 오른쪽 끝", "HP▶", Group.SENSE, 1077, 878),
    ZONE("존 표시 (Safety zone)", "존", Group.SENSE, 1792, 826),
    ATS_ICON("ATS 빨간 아이콘", "ATS표시", Group.SENSE, 1140, 740),
    ARROW_CNT("화살 개수 숫자", "화살수", Group.SENSE, 1700, 980);

    val fx = px / 2340f
    val fy = py / 1080f
    val isAction get() = key != null

    companion object {
        val EXTRAS = listOf(BUY1, BUY2, BUY3)
        /** 퀵슬롯 탭 여는 버튼 (F1, F2, F3 순서) */
        val TABS = listOf(TAB_RESET, TALK_TAB, TAB3)
        /** 퀵슬롯에 넣어 쓰는 행동 → 처음 탭. 나머지 행동(ATS·인벤토리)은 퀵슬롯이 아니라 탭을 누르지 않음 */
        val SLOT_TAB = mapOf(TELEPORT to 2, TALK_SCROLL to 2, WHET to 2, PARTY to 2, TELE to 1, HEAL to 1, SOUL to 1, GHEAL to 1, DEBUFF_FIX to 1)
        val SELLS = listOf(SELL_NALPPA, SELL_MAMUL)
        val BUYS = listOf(BUY_ARROW, BUY_TELE, BUY_WAFER, BUY_RED, BUY_TP, BUY_RET)
    }
}

/** 모든 설정값 저장소 */

/**
 * 사는 물건 (모두 같은 방식): 퀵슬롯 [탭]의 [칸] 개수를 읽고 → F1 탭으로 돌아옴 →
 * [defLess]개 '미만'이면 [defKeep]개까지 모자란 만큼만 삼 (축순은 트리아 시장 최저가). [buy] = 구매 켜기
 */
enum class Stock(val label: String, val defTab: Int, val defSlot: Int, val defKeep: Int, val defLess: Int, val buy: Spot) {
    ARROW("화살", 1, 7, 10000, 5001, Spot.BUY_ARROW),
    RED("체력 회복제", 1, 5, 100, 100, Spot.BUY_RED),
    TELE("축순", 2, 11, 100, 11, Spot.BUY_TELE),
    TP("순간이동 주문서", 1, 11, 100, 20, Spot.BUY_TP),
    RET("귀환 주문서", 1, 12, 20, 20, Spot.BUY_RET)
}

/** 물건 이름의 마지막 한글에 받침이 있으면 을, 없으면 를 */
internal fun objectParticle(label: String): String {
    val c = label.trimEnd().lastOrNull() ?: return "를"
    return if (c in '가'..'힣' && (c.code - '가'.code) % 28 != 0) "을" else "를"
}

/** 예: F11에 순간이동 주문서를 등록하세요 */
internal fun emptyBoughtText(label: String, place: String): String {
    val slot = place.substringAfterLast(' ')
    val tab = place.substringBeforeLast(' ', "")
    val where = if (tab.isEmpty()) "" else "$tab, "
    return "${slot}에 $label${objectParticle(label)} 등록하세요 (${where}산 뒤에도 칸이 비어 있어 더 사지 않아요)"
}

class Prefs(ctx: Context) : PrefsBase(ctx) {
    override fun onByDefault(s: Spot) = s == Spot.BUY_ARROW || s == Spot.SELL_NALPPA || s == Spot.SELL_MAMUL || s == Spot.BUY_RED || s == Spot.BUY_TELE || s == Spot.BUY_TP || s == Spot.BUY_RET

    /** 산 뒤에도 비어 있던 칸. SharedPreferences가 돌려준 집합은 직접 고치지 않음 */
    var emptyBought: Set<String>
        get() = sp.getStringSet("emptyBought", emptySet()).orEmpty().toSet()
        set(value) {
            sp.edit().putStringSet("emptyBought", value.toSet()).apply()
        }

    /** 구매 기록에 쓰는 이름과 실제로 개수를 읽는 칸을 연결 */
    internal fun boughtPlace(label: String): String? = when (label) {
        "숫돌" -> placeText(Spot.WHET)
        "혈맹 귀환 주문서" -> stPlace(Stock.RET)
        else -> Stock.values().firstOrNull { it.label == label }?.let { stPlace(it) }
    }

    /** 현재 칸과 일치하는 재구매 금지만 복원 */
    internal fun emptyBoughtLabels(): Set<String> =
        emptyBought.mapNotNullTo(HashSet<String>()) { entry ->
            val label = entry.substringBeforeLast('@', "")
            val place = boughtPlace(label)
            if (place != null && entry == "$label@$place") label else null
        }

    /** 같은 이름의 이전 칸 기록도 함께 정리 */
    internal fun setEmptyBought(label: String, blocked: Boolean) {
        val place = boughtPlace(label) ?: return
        val old = emptyBought
        val next = old.filterNotTo(HashSet<String>()) {
            it.substringBeforeLast('@', "") == label
        }
        if (blocked) next += "$label@$place"
        if (next != old) emptyBought = next
    }

    /** 칸 설정이 달라진 기록은 시작할 때 정리 */
    internal fun restoreEmptyBought(): Set<String> {
        val labels = emptyBoughtLabels()
        val current = labels.mapNotNullTo(HashSet<String>()) { label ->
            boughtPlace(label)?.let { place -> "$label@$place" }
        }
        if (current != emptyBought) emptyBought = current
        return labels
    }
    // 이번 [키찾기]에서 못 찾아도 전에 저장한 위치는 지우지 않음 (Alt+G를 한 번 놓쳐 멈추던 문제, Doo 12/23)
    override val forgetMissingKeys get() = false

    // 창고에서 꺼낼 물건과 개수를 확인할 칸
    fun wareOn(s: WareSlot) = b("ware_on_${s.name}", false)
    fun setWareOn(s: WareSlot, v: Boolean) {
        sp.edit().putBoolean("ware_on_${s.name}", v).apply()
    }

    /** 켜면 꺼낼 물건: 지금 켠 것, 없으면 끄기 전에 쓰던 것, 그것도 없으면 1단 가속 */
    fun wareUse(): List<WareSlot> {
        val slots = WareSlot.values()
        val last = sp.getStringSet("ware_last", emptySet()).orEmpty()
        return slots.filter { wareOn(it) }.ifEmpty { slots.filter { it.name in last } }.ifEmpty { listOf(WareSlot.FIRST) }
    }

    /** 전체를 끄기 전에 쓰던 물건을 기억해요. */
    var wareAny: Boolean
        get() = WareSlot.values().any { wareOn(it) }
        set(value) {
            val slots = WareSlot.values()
            val enabled = slots.filter { wareOn(it) }.map { it.name }.toSet()
            if (value == enabled.isNotEmpty()) return
            val edit = sp.edit()
            if (value) {
                val restore = wareUse()
                slots.forEach { edit.putBoolean("ware_on_${it.name}", it in restore) }
            } else {
                edit.putStringSet("ware_last", enabled)
                slots.forEach { edit.putBoolean("ware_on_${it.name}", false) }
            }
            edit.apply()
        }

    fun wareItem(s: WareSlot): Int {
        val def = if (s == WareSlot.FIRST) Ware.GREEN2 else Ware.BRAVE
        return i("ware_item_${s.name}", s.items.indexOf(def)).coerceIn(s.items.indices)
    }
    fun setWareItem(s: WareSlot, v: Int) = pi("ware_item_${s.name}", v.coerceIn(s.items.indices))
    fun wareTab(s: WareSlot) = i("ware_tab_${s.name}", 1).coerceIn(1, 3)
    fun setWareTab(s: WareSlot, v: Int) = pi("ware_tab_${s.name}", v.coerceIn(1, 3))
    fun wareSlot(s: WareSlot) = i("ware_slot_${s.name}", 0).takeIf { it in 5..12 } ?: 0
    fun setWareSlot(s: WareSlot, v: Int) = pi("ware_slot_${s.name}", v.takeIf { it in 5..12 } ?: 0)
    fun wareLess(s: WareSlot) = i("ware_less_${s.name}", 5).coerceIn(1, 9999)
    fun setWareLess(s: WareSlot, v: Int) = pi("ware_less_${s.name}", v.coerceIn(1, 9999))
    fun wareKeep(s: WareSlot) = i("ware_keep_${s.name}", 20).coerceIn(1, 9999)
    fun setWareKeep(s: WareSlot, v: Int) = pi("ware_keep_${s.name}", v.coerceIn(1, 9999))
    fun wareActive(s: WareSlot) = wareOn(s) && wareSlot(s) != 0

    var teleWare: Boolean
        get() = b("teleWare", false)
        set(v) {
            sp.edit().putBoolean("teleWare", v).apply()
        }

    fun stTab(s: Stock) = i("st_tab_${s.name}", s.defTab).coerceIn(1, 3)
    fun setStTab(s: Stock, v: Int) = pi("st_tab_${s.name}", v.coerceIn(1, 3))
    fun stSlot(s: Stock) = i("st_slot_${s.name}", s.defSlot).coerceIn(5, 12)
    fun setStSlot(s: Stock, v: Int) = pi("st_slot_${s.name}", v.coerceIn(5, 12))
    /** 개수를 읽는 칸 */
    fun stPlace(s: Stock) = "F${stTab(s)} 탭 F${stSlot(s)}"
    /** 개수를 읽는 칸 정하기. 같은 물건을 쓰는 행동(축순·순간이동)의 칸도 같이 바꿈 */
    fun setStPlace(s: Stock, tab: Int, slot: Int) {
        setStTab(s, tab); setStSlot(s, slot)
        val spot = STOCK_SPOT[s] ?: return
        if (key(spot) != Key.NONE) { pi("tab_${spot.name}", tab); setKey(spot, fKey(slot)) }
    }

    // ---- 행동마다 [퀵슬롯 탭 + 단축키] (Doo 12/23) ----
    /** 그 행동이 들어 있는 퀵슬롯 탭 (1~3) */
    fun tab(s: Spot) = i("tab_${s.name}", if (s == Spot.TELEPORT) stTab(Stock.TELE) else Spot.SLOT_TAB[s] ?: 1).coerceIn(1, 3)
    /** 행동의 칸 정하기. 같은 물건의 개수를 읽는 칸(축순·순간이동)도 같이 바꿈 */
    fun setPlace(s: Spot, tab: Int, k: Key) {
        pi("tab_${s.name}", tab.coerceIn(1, 3)); setKey(s, k)
        val st = STOCK_SPOT.entries.firstOrNull { it.value == s }?.key
        val slot = k.slot
        if (st != null && slot != null) { setStTab(st, tab); setStSlot(st, slot) }
    }
    /** 화면에 보일 글: F2 탭 F11 */
    fun placeText(s: Spot): String = key(s).let { k -> if (s in Spot.SLOT_TAB && k.slot != null) "F${tab(s)} 탭 ${k.label}" else k.label }

    init { if (!b("tabsFixed", false)) fixTabs(); dropField(); if (!b("placesOne", false)) onePlace(); debuffOnce() }

    /** 업데이트 뒤 한 번만 디버프 감지를 켬 */
    private fun debuffOnce() = synchronized(Prefs::class.java) {
        if (sp.contains("debuffForced")) return@synchronized
        val e = sp.edit()
        val changed = !b("debuffOn", true)
        if (changed) e.putBoolean("debuffOn", true)
        e.putBoolean("debuffForced", true).apply()
        if (changed) DLog.i("설정: 디버프 감지 끔 → 켬 (업데이트 뒤 한 번)")
    }

    /** 처음 한 번 (Doo 12/24): 누르는 칸과 개수를 세는 칸이 달랐으면 누르는 칸으로 맞춤. 이제 [퍼플 버튼]에서 한 번만 정함 */
    private fun onePlace() {
        for (s in STOCK_SPOT.values) if (key(s).slot != null) setPlace(s, tab(s), key(s))
        pb("placesOne", true)
    }

    /** '필드' 사냥을 뺌 (Doo 12/23): 골라 둔 사람은 일반 + 전에 고른 ATS 장소로. 축순 첫 줄도 바꿔야 해서 한 번 안내함 */
    private fun dropField() {
        if (sp.contains("generalField")) sp.edit().remove("generalField").apply()
        if (i("huntMode", 0) == 1) sp.edit().putInt("huntMode", 0).putBoolean("fieldNotice", true).apply()
    }
    /** 필드가 없어졌다는 안내를 아직 안 봄 */
    var fieldNotice: Boolean get() = b("fieldNotice", false); set(v) = pb("fieldNotice", v)

    /**
     * 처음 한 번: 예전 설정(탭 여는 키를 따로 고르던 방식)을 행동마다의 탭 번호로 옮김 — 쓰던 사람은 누르는 순서가 그대로임.
     * 탭 여는 키를 다른 F키로 바꿔 뒀으면 그 번호로, '안 씀'이면 F1 탭으로. 위치 마커로 정한 것은 그대로 둠
     */
    private fun fixTabs() = synchronized(Prefs::class.java) {
        if (b("tabsFixed", false)) return@synchronized
        val e = sp.edit()
        fun old(name: String, n: Int): Int = when (val v = sp.getString("key_$name", null)) {
            "F1", "F2", "F3" -> v.drop(1).toInt()
            "NONE" -> 1
            else -> n
        }
        val f2 = old("TALK_TAB", 2); val f3 = old("TAB3", 3)
        fun move(t: Int) = when (t) { 2 -> f2; 3 -> f3; else -> t }
        for (st in Stock.values()) if (move(stTab(st)) != stTab(st)) e.putInt("st_tab_${st.name}", move(stTab(st)))
        if (f2 != 2) for (x in listOf(Spot.TALK_SCROLL, Spot.WHET)) e.putInt("tab_${x.name}", f2)
        if (old("PARTY_TAB", 2) != 2) e.putInt("tab_${Spot.PARTY.name}", old("PARTY_TAB", 2))
        for (n in listOf("TALK_TAB", "TAB3", "TAB_RESET")) if (sp.getString("key_$n", null).let { it != null && it != "POS" }) e.remove("key_$n")
        e.putBoolean("tabsFixed", true).apply()
    }

    fun stKeep(s: Stock) = i("st_keep_${s.name}", when (s) { Stock.RED -> i("redKeep", s.defKeep); Stock.TELE -> i("buyCount", s.defKeep); else -> s.defKeep })
    fun setStKeep(s: Stock, v: Int) = pi("st_keep_${s.name}", v.coerceIn(1, 99999))
    /** 이 개수 미만이면 삼. v0.44 까지는 '이하'(st_min)로 저장했음 → 1을 더해 이어받으면 사는 때가 같음 */
    fun stLess(s: Stock) = i("st_less_${s.name}", i("st_min_${s.name}", s.defLess - 1) + 1)
    fun setStLess(s: Stock, v: Int) = pi("st_less_${s.name}", v.coerceIn(0, 99999))
    /** 실제로 사는 기준 — 화살은 사냥 중 귀환 기준(arrowMin)보다 낮지 않게 (귀환해 놓고 안 사는 일 없게) */
    fun buyLess(s: Stock) = if (s == Stock.ARROW) maxOf(stLess(s), arrowMin + 1) else stLess(s)

    fun townBuyLess(s: Stock): Int {
        if (s != Stock.ARROW) return buyLess(s)
        comboArrows()?.let { return it }
        if (!loopOnNow) return buyLess(s)
        return arrowBuyBelow(stLess(s), arrowMin, stKeep(s), loopMinNow)
    }
    var tpMagic: Boolean get() = b("tpMagic", false); set(v) = pb("tpMagic", v)

    /** 자동 구매 켜짐. 축순은 예전의 '축순이 없으면 자동 구매' 스위치도 같이 봄 */
    fun buyOn(s: Stock) = isOn(s.buy) && (s != Stock.TELE || autoBuy) && (s != Stock.TP || !tpMagic)
    fun setBuyOn(s: Stock, v: Boolean) { setOn(s.buy, v); if (s == Stock.TELE) autoBuy = v }

    companion object {
        val COMBO_KINDS = listOf("소울 + 힐 2번", "소울 + 익힐", "소울 + 힐 2번 + 트리플", "소울 + 익힐 + 트리플")
        val COMBO_POLYS = listOf("안 고름", "샤르나", "불타는 궁수", "다크 엘프", "다크레인저", "직접")

        /** 개수도 세고 누르기도 하는 물건 → 누르는 행동 */
        val STOCK_SPOT = mapOf(Stock.TELE to Spot.TELEPORT, Stock.TP to Spot.TELE)
        // 사냥터 목록은 두 앱 공통 (HuntPlaces)
        const val LAND_MAX_LEVEL = HuntPlaces.LAND_MAX_LEVEL
        fun placeBlocked(place: Int, level: Int) = HuntPlaces.blocked(place, level)
        val PORTAL_DUNGEONS = HuntPlaces.PORTAL
        val PC_DUNGEONS = HuntPlaces.PC
    }

    // ---- 턴 설정 ----
    /** HP가 이 % 이하면 바로 귀환. 기본 35 (Doo 12/25), 직접 바꾼 값은 그대로 */
    override val deathKey get() = "deathResume2"
    override val deathDefault get() = false
    var hpReturn: Int get() = i("hpReturn2", 35).coerceAtMost(80); set(v) = pi("hpReturn2", v.coerceAtMost(80))
    /** 말하는 두루마리로 여관 도착까지 대기(ms) */
    var talkWait: Int get() = i("talkWait", 1500); set(v) = pi("talkWait", v)

    // ---- 자동 조합 ----
    var comboOn: Boolean
        get() = b("comboOn", false)
        set(v) {
            if (comboOn != v) sp.edit().putBoolean("comboOn", v).remove("comboNext").apply()
        }

    var comboKind: Int
        get() = i("comboKind", 0).coerceIn(0, 3)
        set(v) {
            val n = v.coerceIn(0, 3)
            if (comboKind != n) sp.edit().putInt("comboKind", n).remove("comboNext").apply()
        }

    var comboGoal: Int
        get() {
            val n = i("comboGoal", 1).coerceIn(0, 2)
            return if (Combo.allowed(comboTriple, ComboGoal.values()[n])) n else 1
        }
        set(v) {
            val n = v.coerceIn(0, 2)
            if (i("comboGoal", 1) != n) sp.edit().putInt("comboGoal", n).remove("comboNext").apply()
        }

    var comboTripleSec: Int
        get() = i("comboTripleSec", 0).coerceIn(0, 600)
        set(v) = pi("comboTripleSec", v.coerceIn(0, 600))
    var comboNext: Int
        get() = if (sp.getString("comboNextFor", "") == comboNextFor()) i("comboNext", 0).coerceAtLeast(-2) else 0
        set(v) = sp.edit().putInt("comboNext", v.coerceAtLeast(-2)).putString("comboNextFor", comboNextFor()).apply()

    /** 다음 추천은 조합·목표·사냥 시간·캐릭터 수치가 그대로일 때만 써요 */
    private fun comboNextFor() = "$comboKind/$comboGoal/$loopMinNow/${comboStats()}"

    var comboPoly: Int
        get() = i("comboPoly", 0).coerceIn(0, 5)
        set(v) = pi("comboPoly", v.coerceIn(0, 5))
    var comboRate: Int
        get() = i("comboRate", 1700).coerceIn(500, 5000)
        set(v) = pi("comboRate", v.coerceIn(500, 5000))

    var comboMaxHp: Int
        get() = i("comboMaxHp", 576).coerceAtLeast(1)
        set(v) = pi("comboMaxHp", v.coerceAtLeast(1))
    var comboMaxMp: Int
        get() = i("comboMaxMp", 296).coerceAtLeast(1)
        set(v) = pi("comboMaxMp", v.coerceAtLeast(1))
    var comboSoulHp: Int
        get() = i("comboSoulHp", 50).coerceAtLeast(1)
        set(v) = pi("comboSoulHp", v.coerceAtLeast(1))
    var comboSoulMp: Int
        get() = i("comboSoulMp", 15).coerceAtLeast(1)
        set(v) = pi("comboSoulMp", v.coerceAtLeast(1))
    var comboHealMp: Int
        get() = i("comboHealMp", 4).coerceAtLeast(1)
        set(v) = pi("comboHealMp", v.coerceAtLeast(1))
    var comboGhealMp: Int
        get() = i("comboGhealMp", 11).coerceAtLeast(1)
        set(v) = pi("comboGhealMp", v.coerceAtLeast(1))
    var comboTripleMp: Int
        get() = i("comboTripleMp", 15).coerceAtLeast(1)
        set(v) = pi("comboTripleMp", v.coerceAtLeast(1))

    val comboGheal get() = comboKind % 2 == 1
    val comboTriple get() = comboKind >= 2
    val comboDrain get() = comboOn && comboGoal == ComboGoal.DRAIN.ordinal

    fun comboStats() = ComboStats(
        comboMaxHp, comboMaxMp, comboSoulHp, comboSoulMp,
        comboHealMp, comboGhealMp, comboTripleMp
    )

    fun comboCfg(): ComboCfg {
        val s = comboStats()
        return ComboCfg(
            comboGheal, comboTriple, ComboGoal.values()[comboGoal], s,
            comboTripleSec,
            Combo.soulMinHp(s, soulMinHp, if (hpTele) hpTelePct else 0, hpReturn),
            hpReturn + 15, loopMinNow * 60_000L
        )
    }

    fun comboTip(): Int? {
        if (!comboTriple) return null
        return when (val next = comboNext) {
            -2 -> comboTripleSec
            -1 -> null
            0 -> Combo.tripleSec(ComboGoal.values()[comboGoal], comboStats(), 100, loopMinNow * 60)
            else -> next
        }
    }

    fun comboMissing(): List<String> = listOf(
        Spot.SOUL, if (comboGheal) Spot.GHEAL else Spot.HEAL
    ).filter { key(it) == Key.NONE }.map { it.label }

    fun comboSummary() = if (!comboOn) "꺼짐"
        else "${ComboGoal.values()[comboGoal].label} · ${COMBO_KINDS[comboKind]}"

    fun comboGuide(): String {
        if (!comboTriple) return "게임 ATS의 트리플을 꺼 주세요."
        if (comboGoal != ComboGoal.DRAIN.ordinal)
            return "이 목표는 트리플을 빼는 게 화살을 더 쏴요."
        val sec = comboTip()
        return if (sec != null && sec > 0) "게임 ATS의 트리플을 ${sec}초로 넣어 주세요."
            else "게임 ATS의 트리플을 꺼 주세요."
    }

    fun comboSpeed(): Int? = when (comboPoly) {
        1 -> 1537
        2 -> 1644
        3 -> 1779
        4 -> 1841
        5 -> comboRate
        else -> null
    }

    fun comboArrowSec(): Int {
        if (!comboTriple) return 0
        return comboTripleSec.takeIf { it > 0 } ?: comboTip() ?: 0
    }

    fun comboArrows(): Int? {
        if (!comboOn || !(loopOnNow || comboDrain)) return null
        val speed = comboSpeed() ?: return null
        return Combo.arrows(speed, loopMinNow * 60, comboArrowSec(), arrowMin)
    }

    fun lessNow(s: Stock): Int =
        if (s == Stock.ARROW) comboArrows() ?: buyLess(s) else buyLess(s)

    fun keepNow(s: Stock): Int =
        if (s == Stock.ARROW) comboArrows()?.let { it + arrowPerUnit } ?: stKeep(s)
        else stKeep(s)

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
    /** 소울을 쓰고 이 초가 지나면 익힐 / 일반 힐 (Doo 12/24, 조합마다 따로) */
    var soulGhealSec: Int get() = i("soulGhealSec", 1).coerceIn(0, 30); set(v) = pi("soulGhealSec", v)
    var soulHealSec: Int get() = i("soulHealSec", 1).coerceIn(0, 30); set(v) = pi("soulHealSec", v)
    /** 소울 세트(소울 + 뒤의 힐)와 힐 옵션 켜기/끄기 (Doo 12/24). 서로 별개 — 힐을 꺼도 소울 세트의 힐은 나감 */
    var soulOn: Boolean get() = b("soulOn", true); set(v) = pb("soulOn", v)
    var healOn: Boolean get() = b("healOn", b("healHpOn", true)); set(v) = pb("healOn", v)
    /** 지금 설정으로 이 키를 쓰는 곳이 있는지: 스위치가 켜져 있고 키도 있음. 힐 키는 힐 옵션과 소울 세트가 같이 씀 */
    fun uses(s: Spot): Boolean = isOn(s) && when (s) {
        Spot.SOUL -> comboOn || soulOn
        Spot.HEAL -> comboOn || healOn || uses(Spot.SOUL)
        Spot.GHEAL -> if (comboOn) comboGheal || !isOn(Spot.HEAL) else uses(Spot.SOUL)
        Spot.PARTY -> partyOn
        else -> true
    }
    /** 출발 전 회복 (Doo 12/24): 마을에서 세이프티존 확인 → HP·MP를 이만큼 채운 뒤 준비 시작. [refillMin]분이 지나면 HP [DEPART_HP]%만 채우고 진행 */
    var refillOn: Boolean get() = b("refillOn", true); set(v) = pb("refillOn", v)
    var refillHp: Int get() = i("refillHp", 100).coerceIn(DEPART_HP, 100); set(v) = pi("refillHp", v)
    var refillMp: Int get() = i("refillMp", 90); set(v) = pi("refillMp", v)
    var refillMin: Int get() = i("refillMin", 3); set(v) = pi("refillMin", v)
    /** 사냥 중 힐 (Doo 12/24): MP가 [healMp]% 이상이고 HP가 [healHp]%보다 낮으면 힐, 다음 힐까지 [healSec]초 */
    /** 기본 80 (Doo 12/24). 예전 기본값 60이 저장돼 있으면 80으로, 직접 바꾼 값은 그대로 */
    var healHp: Int get() = i("healHp2", i("healHp", 60).let { if (it == 60) 80 else it }); set(v) = pi("healHp2", v)
    var healMp: Int get() = i("healMp", 80); set(v) = pi("healMp", v)
    var healSec: Int get() = i("healSec", 20).coerceIn(1, 600); set(v) = pi("healSec", v)
    /** 지금 힐을 쓸 때인지. [since] = 마지막 힐 뒤 지난 시간(ms) */
    fun healNow(hp: Int, mp: Int, since: Long) = healOn && mp >= healMp && hp < healHp && since >= healSec * 1000L
    /** 디버프 아이콘(사일런스·커스 패럴라이즈·디케이 포션) 감시 */
    var debuffOn: Boolean get() = b("debuffOn", true); set(v) = pb("debuffOn", v)
    /** 사냥 중 무기(인벤토리 첫 칸) 손상도 확인 → 손상되면 귀환 → 비우스 숫돌 구매 → 수리 */
    var dmgOn: Boolean get() = b("dmgOn", true); set(v) = pb("dmgOn", v)
    /** 몇 초에 한 번 확인할지. 30초보다 자주는 안 함 (Doo 12/22) — 예전에 15초로 저장된 값도 30초가 됨 */
    var dmgSec: Int get() = i("dmgSec", 30).coerceIn(30, 600); set(v) = pi("dmgSec", v)
    /** 손상도가 이 값 이상이면 수리하러 감 */
    var dmgMin: Int get() = i("dmgMin", 1); set(v) = pi("dmgMin", v)
    /** 디버프 걸리면: 0 = 바로 귀환 → 풀릴 때까지 기다렸다가 마을 준비부터, 1 = 텔레포트 → 리무브 → 안 풀리면 귀환 */
    var debuffMode: Int get() = i("debuffMode", 0); set(v) = pi("debuffMode", v)
    /** 귀환 후 디버프가 풀리기를 기다리는 최대 분 */
    var debuffWaitMin: Int get() = i("debuffWaitMin", 5); set(v) = pi("debuffWaitMin", v)
    /** 화살 구매: 개수 1 = 화살 몇 발, 한 번에 살 수 있는 최대 개수 */
    var arrowPerUnit: Int get() = i("arrowPerUnit", 5); set(v) = pi("arrowPerUnit", v)
    var arrowMaxUnits: Int get() = i("arrowMaxUnits", 999); set(v) = pi("arrowMaxUnits", v)
    /** 사냥 N분이 지나면 말하는 섬 여관으로 가서 멈추고 'ATS 시간 확인' 알림 (0 = 끔) */
    var huntMaxMin: Int get() = i("huntMaxMin", 0); set(v) = pi("huntMaxMin", v)

    // 시작·재시작 및 프로필 전환으로 예약 시각을 다시 계산하지 않는다.
    internal val stopAt get() = sp.getLong("scheduledStopAt", 0L)
    internal val stopMinutes get() = i("scheduledMinutes", 60).takeIf(::validStopMinutes) ?: 60
    internal fun changeStopMinutes(minutes: Int, now: Long = System.currentTimeMillis()) {
        if (!validStopMinutes(minutes) || minutes == stopMinutes) return
        val edit = sp.edit().putInt("scheduledMinutes", minutes)
        if (stopAt > 0L) edit.putLong("scheduledStopAt", now + minutes * 60_000L)
        edit.apply()
    }
    internal fun scheduleStop(on: Boolean, now: Long = System.currentTimeMillis()) {
        if (on == (stopAt > 0L)) return
        sp.edit().putLong("scheduledStopAt", if (on) now + stopMinutes * 60_000L else 0L).apply()
    }
    /** 출발 전 켄트에서 어스 요정 파티 → 어스 받고 강퇴되면 출발 */
    var partyOn: Boolean get() = b("partyOn", true); set(v) = pb("partyOn", v)
    /** 마을 준비 때 기란에서 새해 버프 받기 */
    var newYearOn: Boolean get() = b("newYearOn", false); set(v) = pb("newYearOn", v)
    /** 파티 들어온 뒤 어스·강퇴를 기다리는 최대 초 */
    var partyWaitSec: Int get() = i("partyWaitSec", 30); set(v) = pi("partyWaitSec", v)
    // ---- 마을 정리 (판매·구매) — 기능만, 좌표는 추후 고도화 ----
    var townOn: Boolean get() = b("townOn", true); set(v) = pb("townOn", v)
    var buyArrowCnt: Int get() = i("buyArrowCnt", 999); set(v) = pi("buyArrowCnt", v)
    var buyWaferCnt: Int get() = i("buyWaferCnt", 10); set(v) = pi("buyWaferCnt", v)
    var buyRedCnt: Int get() = i("buyRedCnt", 50); set(v) = pi("buyRedCnt", v)
    var redKeep: Int get() = i("redKeep", 100); set(v) = pi("redKeep", v)
    var shopGap: Int get() = i("shopGap", 1200); set(v) = pi("shopGap", v)
    fun buyCnt(s: Spot): Int = when (s) {
        Spot.BUY_ARROW -> buyArrowCnt
        Spot.BUY_WAFER -> buyWaferCnt; Spot.BUY_RED -> buyRedCnt; else -> 1
    }
    /** 마지막으로 읽은 캐릭터 레벨 (0 = 아직 모름) */
    var lastLevel: Int get() = i("lastLevel", 0); set(v) = pi("lastLevel", v)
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
    /** 사냥터: 0 = 일반(축순 → 일그러짐), 2 = PC방(말하는 섬 여관 앞 오라클). 1 은 없어진 '필드' */
    private var huntMode: Int get() = i("huntMode", if (b("pcRoom", false)) 2 else 0); set(v) = pi("huntMode", v)
    var pcRoom: Boolean get() = huntMode == 2; set(v) { huntMode = if (v) 2 else 0 }
    /** 화살이 이 개수 이하면 보충하러 감 (0 = 개수 안 봄) */
    var arrowMin: Int get() = i("arrowMin", 300); set(v) = pi("arrowMin", v)
    /** 사냥 중 화살이 이 초 동안 안 줄면 텔레포트 (0 = 안 함) */
    var arrowIdleSec: Int get() = i("arrowIdleSec", 5); set(v) = pi("arrowIdleSec", v)
}
