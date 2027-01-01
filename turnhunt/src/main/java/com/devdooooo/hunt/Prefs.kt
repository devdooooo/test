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
    SENSE("감지")
}

/** 퍼플 화면 버튼 (이미지로 찾아서 누름). POS = 직접 정한 위치, NONE = 안 씀 */
enum class Key(val label: String, val tpl: String?, val minScore: Double = 0.86) {
    NONE("안 씀", null),
    POS("위치 마커", null),
    // Alt+G·ATS 글자 버튼은 다른 키보다 그림 일치율이 낮게 나와(글자가 길고 '+'가 섞임) 더 느슨하게 찾음 (Doo 12/23)
    ALTG("Alt+G", "KEY_ALTG", 0.78),
    ATS("ATS", "KEY_ATS", 0.78),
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
    TELEPORT("축순", "축순", Group.ENTER, 2087, 446, key = Key.F6, required = true),
    BOOKMARK("축순 기억 목록 첫 줄", "기억목록", Group.ENTER, 542, 56, tpl = "BOOKMARK"),
    PORTAL("공간의 일그러짐", "일그러짐", Group.ENTER, 1250, 540, tpl = "PORTAL"),
    OPT_LAND("대화: 버림받은 자들의 땅", "땅선택", Group.ENTER, 590, 518, tpl = "OPT_LAND"),
    OPT_ABYSS("대화: 버림받은 자들의 땅:심연", "심연선택", Group.ENTER, 620, 544, tpl = "OPT_ABYSS"),
    OPT_STEP("대화: 발을 내딛는다", "발을내딛음", Group.ENTER, 559, 363, tpl = "OPT_STEP"),
    ATS("ATS 켜기/끄기", "ATS", Group.ENTER, 2266, 626, key = Key.ALTG, required = true),
    TELE("텔레포트", "텔레포트", Group.ENTER, 2042, 874, key = Key.F11),
    TURN_UNDEAD("턴 언데드", "턴언데드", Group.ENTER, 1985, 446, key = Key.F5),
    BER("긴급 귀환 (오렌 설벽)", "긴급귀환", Group.ENTER, 2160, 874, key = Key.F12),

    // 여관·정비
    INN_KEY("여관열쇠", "여관열쇠", Group.TOWN, 2229, 637, key = Key.F10, required = true),
    MANA_SET("MP 회복 세트", "MP세트", Group.TOWN, 2089, 638, key = Key.F9),
    MEDITATE("메디테이션", "메디", Group.TOWN, 1760, 902, key = Key.F7, required = true),
    INT_SET("지능 세트", "지능세트", Group.TOWN, 2089, 638, key = Key.F9),
    BUFF1("버프 1", "버프1", Group.TOWN, 1620, 902, key = Key.NONE),
    BUFF2("버프 2", "버프2", Group.TOWN, 1690, 902, key = Key.NONE),
    BUFF3("버프 3", "버프3", Group.TOWN, 1690, 978, key = Key.NONE),
    BLUE_POTION("파란물약", "파란물약", Group.TOWN, 1690, 902, key = Key.F10),

    // 여관 가기 (여관열쇠가 안 될 때: 귀환 → 말하는 두루마리 → 말섬 여관 → 셀레나)
    RETURN("귀환 주문서", "귀환", Group.INN, 1620, 978, key = Key.F12),
    TALK_SCROLL("말하는 두루마리", "말하는 두루마리", Group.INN, 1961, 641, key = Key.F8),
    TALK_INN("말하는 두루마리 목록: 말하는 섬 여관", "여관", Group.INN, 507, 316, tpl = "TALK_INN"),
    INNKEEPER("여관 주인 셀레나", "셀레나", Group.INN, 721, 476, tpl = "INNKEEPER"),
    RENT("대화: 방을 대여한다", "방대여", Group.INN, 569, 259, tpl = "RENT"),
    BUY1("대여 후 추가 터치 1", "추가1", Group.INN, 600, 420, optional = true),
    BUY2("대여 후 추가 터치 2", "추가2", Group.INN, 600, 480, optional = true),
    BUY3("대여 후 추가 터치 3", "추가3", Group.INN, 600, 540, optional = true),
    ENTER_ROOM("대화: 방 또는 홀로 들어간다", "방입장", Group.INN, 614, 336, tpl = "ENTER_ROOM"),
    SHOP_NPC("트리아 시장 상점 검색", "상점검색", Group.INN, 566, 147),
    BIUS("오렌 잡화상 비우스", "비우스", Group.INN, 1753, 468),

    // 감지 (화면 색을 읽는 곳)
    MP_L("MP바 왼쪽 끝", "MP◀", Group.SENSE, 1200, 880),
    MP_R("MP바 오른쪽 끝", "MP▶", Group.SENSE, 1500, 880),
    HP_L("HP바 왼쪽 끝", "HP◀", Group.SENSE, 765, 878),
    HP_R("HP바 오른쪽 끝", "HP▶", Group.SENSE, 1077, 878),
    ZONE("존 표시 (Safety zone)", "존", Group.SENSE, 1792, 826),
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

class Prefs(ctx: Context) : PrefsBase(ctx) {
    override val huntLoopDefault get() = false
    override val deathWaitDefault get() = 10
    /** 단축키를 모두 넣어 둔 퀵슬롯 탭 (1~3 = F1~F3). 기능마다 이 탭을 먼저 누름 (Doo 12/23: 잘못 터치해 다른 탭이 열려 있어도 동작하게) */
    var slotTab: Int get() = i("slotTab", 1).coerceIn(1, 3); set(v) = pi("slotTab", v.coerceIn(1, 3))

    internal override fun boughtPlace(label: String): String? {
        val slot = when (label) {
            "순간이동 주문서" -> key(Spot.TELE).slot ?: 11
            "귀환 주문서", "혈맹 귀환 주문서" -> key(Spot.BER).slot ?: key(Spot.RETURN).slot ?: 12
            "축순" -> key(Spot.TELEPORT).slot ?: return null
            else -> return null
        }
        return "F$slotTab 탭 F$slot"
    }

    // ---- 여관에서 파란물약 먹기 (Doo 12/24): 버프창에서 꺼져 있으면 [potionTab] 탭 → 단축키 → [slotTab] 탭으로 ----
    var potionOn: Boolean get() = b("potionOn", false); set(v) = pb("potionOn", v)
    /** 파란물약을 넣어 둔 퀵슬롯 탭 (1~3 = F1~F3) */
    var potionTab: Int get() = i("potionTab", 3).coerceIn(1, 3); set(v) = pi("potionTab", v.coerceIn(1, 3))

    // ---- 턴 설정 ----
    var mpReturn: Int get() = i("mpReturn", 5); set(v) = pi("mpReturn", v)
    /** HP가 이 % 이하면 귀환. 기본 35 (Doo 12/25, 요정사냥과 같음), 직접 바꾼 값은 그대로 */
    var hpReturn: Int get() = i("hpReturn2", i("hpReturn", 35)).coerceAtMost(80); set(v) = pi("hpReturn2", v.coerceAtMost(80))
    /** 오렌 설벽(이동·입장 중)에서 HP가 이 % 이하로 떨어지면 베르 */
    var berHp: Int get() = i("berHp", 80); set(v) = pi("berHp", v)
    /** 말하는 두루마리로 여관 도착까지 대기(ms) */
    var talkWait: Int get() = i("talkWait", 3000); set(v) = pi("talkWait", v)
    var buffGap: Int get() = i("buffGap", 1500); set(v) = pi("buffGap", v)
    /** ATS 중 이 초 동안 MP가 안 줄면(= 싸우는 중 아님) 텔레포트 */
    var teleIdleSec: Int get() = i("teleIdleSec5", 5); set(v) = pi("teleIdleSec5", v)   // 기본 5초 (예전 3초 설정은 새 키로 초기화)
    /** 마지막 텔레포트 후 이 초가 지나면 싸우는 중이어도 무조건 텔레포트 (0 = 끔) */
    var teleMaxSec: Int get() = i("teleMaxSec", 0); set(v) = pi("teleMaxSec", v)
    var lastLevel: Int get() = i("lastLevel", 0); set(v) = pi("lastLevel", v)
    var portalDungeon: Int get() = i("portalDungeon", if (huntAbyss) 1 else 0).coerceIn(0, 4); set(v) = pi("portalDungeon", v)
    var pcDungeon: Int get() = i("pcDungeon", if (huntAbyss) 1 else 0).coerceIn(0, 4); set(v) = pi("pcDungeon", v)
    /** 장비 세트 번호: false = 지능 1번·엠틱 2번 (기본), true = 지능 2번·엠틱 1번 */
    var intSetIs2: Boolean get() = b("intSetIs2", false); set(v) = pb("intSetIs2", v)
    // ---- 물건 개수 유지 (여관 회복 뒤 · 축순 이동 전): …Min 개 미만이면 …Keep 개까지 (축순은 [scrollMin] · [buyCount]) ----
    /** 예전에는 순간이동·귀환을 스위치 하나(supplyOn)로 켜고 껐음 → 그 값을 이어받음 */
    var tpOn: Boolean get() = b("tpOn", b("supplyOn", true)); set(v) = pb("tpOn", v)
    var eatMeat: Boolean get() = b("eatMeat", false); set(v) = pb("eatMeat", v)
    var retOn: Boolean get() = b("retOn", b("supplyOn", true)); set(v) = pb("retOn", v)
    /** 축순: 기본 1 = 다 떨어졌을 때만 */
    var scrollMin: Int get() = i("scrollMin", 1); set(v) = pi("scrollMin", v)
    /** F11 텔레포트: true = 순간이동 마법 (주문서 확인·구매 안 함), false = 순간이동 주문서 */
    var tpMagic: Boolean get() = b("tpMagic", false); set(v) = pb("tpMagic", v)
    var tpMin: Int get() = i("tpMin", 20); set(v) = pi("tpMin", v)
    var tpKeep: Int get() = i("tpKeep", 100); set(v) = pi("tpKeep", v)
    var retMin: Int get() = i("retMin", 5); set(v) = pi("retMin", v)
    var retKeep: Int get() = i("retKeep", 20); set(v) = pi("retKeep", v)
    /** PC방: 축순 대신 말하는 섬 여관 앞 '오라클(PC방 던전 안내인)'으로 바로 이동 */
    var pcRoom: Boolean get() = b("pcRoom", false); set(v) = pb("pcRoom", v)
    var turnUndead: Boolean get() = b("turnUndead", false); set(v) = pb("turnUndead", v)
    var undeadRing: Int get() = i("undeadRing", 1); set(v) = pi("undeadRing", v)
    var undeadSpinMs: Int get() = i("undeadSpinMs", 500); set(v) = pi("undeadSpinMs", v)
    /** ATS 끝나고 귀환할 때 무게가 50% 이상이면 오렌 잡화상(비우스)에서 날빠 판매 후 여관으로 */
    var sellNalppa: Boolean get() = b("sellNalppa", false); set(v) = pb("sellNalppa", v)
    /** 날빠 팔 때 '마물의 기운'도 같이 판매 */
    var sellMamul: Boolean get() = b("sellMamul", true); set(v) = pb("sellMamul", v)
    var fbOn: Boolean get() = b("fbOn", false); set(v) = pb("fbOn", v)
    /** 예전에 저장했던 GitHub 토큰은 더 쓰지 않음 (녹화를 공개 GitHub에 올리던 기능 제거). 남아 있으면 지움 */
    fun clearFbToken() { if (sp.contains("fbToken")) sp.edit().remove("fbToken").apply() }
    var fbSent: Int get() = i("fbSent", 0); set(v) = pi("fbSent", v)
    /** 남은 녹화 판 수 (켤 때 5로) */
    var fbLeft: Int get() = i("fbLeft", 0); set(v) = pi("fbLeft", v)
}
