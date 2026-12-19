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
    BUY("열쇠 구매"),
    SENSE("감지")
}

/**
 * 터치 위치 / 감지 위치.
 * 기본값은 퍼플 가로 화면 녹화(2340x1080) 기준 비율 — 같은 비율 화면이면 그대로 맞음.
 * known=false 인 위치는 기본값을 알 수 없어서 직접 옮겨야(설정해야) 실행 가능.
 * optional=true 인 위치는 켜고 끌 수 있음 (꺼 두면 그 단계 건너뜀).
 */
enum class Spot(
    val label: String, val short: String, val group: Group,
    px: Int, py: Int,
    val known: Boolean = true, val optional: Boolean = false, val defaultOn: Boolean = true
) {
    // 입장·사냥
    TELEPORT("순간이동 (퍼플 F9 등)", "순간이동", Group.ENTER, 2176, 750),
    BOOKMARK("북마크 첫 줄 (##버땅12시)", "북마크", Group.ENTER, 545, 56),
    PORTAL("공간의 일그러짐", "일그러짐", Group.ENTER, 1250, 550),
    OPT_LAND("대화: 버림받은 자들의 땅", "버땅선택", Group.ENTER, 580, 484),
    OPT_STEP("대화: 발을 내딛는다", "발을내딛음", Group.ENTER, 560, 364),
    ATS("ATS 켜기/끄기 (퍼플 ATS)", "ATS", Group.ENTER, 2074, 280),

    // 여관·정비
    INN_KEY("여관열쇠 (F10)", "여관열쇠", Group.TOWN, 1836, 978, known = false),
    MANA_SET("마나회복 세트 (F7)", "마나세트", Group.TOWN, 1998, 728, optional = true),
    MEDITATE("메디테이션", "메디", Group.TOWN, 1760, 902, known = false),
    INT_SET("인트 세트", "인트세트", Group.TOWN, 2042, 874, optional = true, defaultOn = false),
    BUFF1("버프 1", "버프1", Group.TOWN, 1620, 902, optional = true, defaultOn = false),
    BUFF2("버프 2", "버프2", Group.TOWN, 1690, 902, optional = true, defaultOn = false),
    BUFF3("버프 3", "버프3", Group.TOWN, 1690, 978, optional = true, defaultOn = false),

    // 열쇠 구매 (열쇠가 없을 때만)
    RETURN("귀환 주문서", "귀환", Group.BUY, 1620, 978, known = false),
    TALK_SCROLL("말하는 두루마리 (F8)", "말두", Group.BUY, 1760, 978, known = false),
    BUY1("구매 1 (여관 주인)", "구매1", Group.BUY, 1170, 420, optional = true, defaultOn = false),
    BUY2("구매 2", "구매2", Group.BUY, 600, 300, optional = true, defaultOn = false),
    BUY3("구매 3", "구매3", Group.BUY, 600, 360, optional = true, defaultOn = false),
    BUY4("구매 4", "구매4", Group.BUY, 600, 420, optional = true, defaultOn = false),
    BUY5("구매 5", "구매5", Group.BUY, 600, 480, optional = true, defaultOn = false),

    // 감지 (화면 색을 읽는 곳)
    MP_L("MP바 왼쪽 끝", "MP◀", Group.SENSE, 1200, 880),
    MP_R("MP바 오른쪽 끝", "MP▶", Group.SENSE, 1500, 880),
    HP_L("HP바 왼쪽 끝", "HP◀", Group.SENSE, 765, 878),
    HP_R("HP바 오른쪽 끝", "HP▶", Group.SENSE, 1077, 878),
    ZONE("존 글자 (Safety zone)", "존", Group.SENSE, 1792, 826),
    ATS_ICON("ATS 빨간 아이콘", "ATS표시", Group.SENSE, 1140, 740);

    val fx = px / 2340f
    val fy = py / 1080f
    val buyStep get() = this == BUY1 || this == BUY2 || this == BUY3 || this == BUY4 || this == BUY5

    companion object {
        val BUYS = listOf(BUY1, BUY2, BUY3, BUY4, BUY5)
        val BUFFS = listOf(BUFF1, BUFF2, BUFF3)
    }
}

/** 모든 설정값 저장소 */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun i(k: String, d: Int) = sp.getInt(k, d)
    private fun pb(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun pi(k: String, v: Int) = sp.edit().putInt(k, v).apply()

    // ---- 위치 (화면 비율 0..1 로 저장 → 해상도가 달라도 같은 자리) ----
    fun fx(s: Spot) = sp.getFloat("x_${s.name}", s.fx)
    fun fy(s: Spot) = sp.getFloat("y_${s.name}", s.fy)
    fun setPos(s: Spot, fx: Float, fy: Float) {
        sp.edit().putFloat("x_${s.name}", fx.coerceIn(0f, 1f)).putFloat("y_${s.name}", fy.coerceIn(0f, 1f))
            .putBoolean("set_${s.name}", true).apply()
    }
    /** 직접 옮긴 적 있는지 (기본값을 모르는 위치는 이게 true 여야 실행 가능) */
    fun isSet(s: Spot) = s.known || b("set_${s.name}", false)
    fun isOn(s: Spot) = !s.optional || b("on_${s.name}", s.defaultOn)
    fun setOn(s: Spot, v: Boolean) = pb("on_${s.name}", v)
    fun resetPos(s: Spot) { sp.edit().remove("x_${s.name}").remove("y_${s.name}").remove("set_${s.name}").apply() }

    /** 화면 좌표(px) */
    fun px(s: Spot, w: Int) = fx(s) * w
    fun py(s: Spot, h: Int) = fy(s) * h

    // ---- 턴 설정 ----
    /** MP가 이 % 이하이면 귀환 */
    var mpReturn: Int get() = i("mpReturn", 5); set(v) = pi("mpReturn", v)
    /** HP가 이 % 이하이면 위험 귀환 */
    var hpReturn: Int get() = i("hpReturn", 35); set(v) = pi("hpReturn", v)
    /** MP가 이 % 이상이면 '가득' */
    var mpFull: Int get() = i("mpFull", 97); set(v) = pi("mpFull", v)
    /** 북마크 줄 탭 횟수 (한 번 누르면 바로 이동이면 1, 두 번 눌러야 하면 2) */
    var bookmarkTaps: Int get() = i("bookmarkTaps", 1); set(v) = pi("bookmarkTaps", v)
    /** MP 회복 최대 대기(분) — 넘으면 정지 */
    var restMaxMin: Int get() = i("restMaxMin", 15); set(v) = pi("restMaxMin", v)
    /** 구매 단계 사이 간격(ms) */
    var buyGap: Int get() = i("buyGap", 1500); set(v) = pi("buyGap", v)
    /** 말하는 두루마리 사용 후 도착 대기(ms) */
    var talkWait: Int get() = i("talkWait", 4000); set(v) = pi("talkWait", v)
    /** 버프·세트 사이 간격(ms) */
    var buffGap: Int get() = i("buffGap", 1500); set(v) = pi("buffGap", v)
    /** 최대 턴 수 (0 = 무제한) */
    var maxTurns: Int get() = i("maxTurns", 0); set(v) = pi("maxTurns", v)
    /** 여관열쇠 쓰기 전에 ATS 끄기 */
    var atsOffBeforeReturn: Boolean get() = b("atsOff", true); set(v) = pb("atsOff", v)
    var vibrate: Boolean get() = b("vibrate", true); set(v) = pb("vibrate", v)

    // ---- 상태 ----
    var running: Boolean get() = b("running", false); set(v) = pb("running", v)
    var overlayX: Int get() = i("overlayX", 0); set(v) = pi("overlayX", v)
    var overlayY: Int get() = i("overlayY", 0); set(v) = pi("overlayY", v)
    var lastStop: String get() = sp.getString("lastStop", "") ?: ""; set(v) = sp.edit().putString("lastStop", v).apply()

    /** 실행 전에 꼭 정해야 하는데 아직 안 정한 위치 */
    fun missingSpots(): List<Spot> = Spot.values().filter { s ->
        if (!isOn(s) || isSet(s)) false
        else when (s.group) {
            Group.BUY -> anyBuyOn()      // 구매를 안 쓰면 귀환·말두 위치도 필요 없음
            else -> true
        }
    }
    fun anyBuyOn() = Spot.BUYS.any { isOn(it) }
}

object Util {
    /** 현재 화면의 실제 해상도 (회전 반영) */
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

    /** 가로 화면(게임 중)인지 */
    fun isLandscape(ctx: Context): Boolean = screenSize(ctx).let { it.x > it.y }
}
