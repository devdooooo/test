package com.example.autotapper

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/** 모든 설정값 저장소 */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    private fun s(k: String, d: String) = sp.getString(k, d) ?: d
    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun l(k: String, d: Long) = sp.getLong(k, d)

    var running: Boolean get() = b("running", false); set(v) = sp.edit().putBoolean("running", v).apply()

    // 1. 오토클릭
    var autoEnabled: Boolean get() = b("autoEnabled", false); set(v) = sp.edit().putBoolean("autoEnabled", v).apply()
    var autoTaps: String get() = s("autoTaps", "540,1200"); set(v) = sp.edit().putString("autoTaps", v).apply()
    var autoInterval: Long get() = l("autoInterval", 1000); set(v) = sp.edit().putLong("autoInterval", v).apply()

    // 2. 색 감지 (빨강 -> 회색)
    var colorEnabled: Boolean get() = b("colorEnabled", false); set(v) = sp.edit().putBoolean("colorEnabled", v).apply()
    var colorPoint: String get() = s("colorPoint", "1014,968"); set(v) = sp.edit().putString("colorPoint", v).apply()
    var colorTaps: String get() = s("colorTaps", "2200,802"); set(v) = sp.edit().putString("colorTaps", v).apply()
    var colorInterval: Long get() = l("colorInterval", 200); set(v) = sp.edit().putLong("colorInterval", v).apply()
    var colorCooldown: Long get() = l("colorCooldown", 1000); set(v) = sp.edit().putLong("colorCooldown", v).apply()
    var hpThreshold: Int get() = l("hpThreshold", 70L).toInt(); set(v) = sp.edit().putLong("hpThreshold", v.toLong()).apply()
    var lastColor: String get() = s("lastColor", "-"); set(v) = sp.edit().putString("lastColor", v).apply()

    // 3. 푸시 알림 감지
    var notiEnabled: Boolean get() = b("notiEnabled", false); set(v) = sp.edit().putBoolean("notiEnabled", v).apply()
    var notiPackage: String get() = s("notiPackage", ""); set(v) = sp.edit().putString("notiPackage", v).apply()
    var notiKeywords: String get() = s("notiKeywords", "캐릭터가 공격받고 있습니다"); set(v) = sp.edit().putString("notiKeywords", v).apply()
    var notiTaps: String get() = s("notiTaps", "900,1800"); set(v) = sp.edit().putString("notiTaps", v).apply()
    var notiCooldown: Long get() = l("notiCooldown", 3000); set(v) = sp.edit().putLong("notiCooldown", v).apply()
    /** 알림이 이 시간(초) 동안 안 와야 다음 알림에 다시 실행 — 계속 오는 알림에 무한 실행 방지 */
    var notiQuietSec: Long get() = l("notiQuietSec", 60); set(v) = sp.edit().putLong("notiQuietSec", v).apply()
    /** 처리한 알림(키워드 맞은 알림)을 알림창에서 자동으로 지우기 */
    var notiDismiss: Boolean get() = b("notiDismiss", true); set(v) = sp.edit().putBoolean("notiDismiss", v).apply()
    // 7. 디버프 감지
    var debuffEnabled: Boolean get() = b("debuffEnabled", false); set(v) = sp.edit().putBoolean("debuffEnabled", v).apply()
    /** 디버프 검색 영역 켜기/끄기: 위쪽 버프 줄, 오른쪽 줄 */
    var debuffAreaTop: Boolean get() = b("debuffAreaTop", true); set(v) = sp.edit().putBoolean("debuffAreaTop", v).apply()
    var debuffAreaRight: Boolean get() = b("debuffAreaRight", true); set(v) = sp.edit().putBoolean("debuffAreaRight", v).apply()
    fun debuffAreaOn(a: Int) = if (a == 0) debuffAreaTop else debuffAreaRight
    var debuffInterval: Long get() = l("debuffInterval", 300); set(v) = sp.edit().putLong("debuffInterval", v).apply()
    var debuffCooldown: Long get() = l("debuffCooldown", 3000); set(v) = sp.edit().putLong("debuffCooldown", v).apply()
    var debuffStripPct: Long get() = l("debuffStripPct", 10); set(v) = sp.edit().putLong("debuffStripPct", v).apply()

    var lastNoti: String get() = s("lastNoti", "-"); set(v) = sp.edit().putString("lastNoti", v).apply()

    // 플로팅 바 위치
    var overlayX: Int get() = sp.getInt("overlayX2", 0); set(v) = sp.edit().putInt("overlayX2", v).apply()
    var overlayY: Int get() = sp.getInt("overlayY", 0); set(v) = sp.edit().putInt("overlayY", v).apply()

    var markersVisible: Boolean get() = b("markersVisible", false); set(v) = sp.edit().putBoolean("markersVisible", v).apply()
    // 알림 효과 / 프로필 / 플로팅 바 접기 / 스포이드 허용 오차
    var vibrate: Boolean get() = b("vibrate", true); set(v) = sp.edit().putBoolean("vibrate", v).apply()
    var sound: Boolean get() = b("sound", false); set(v) = sp.edit().putBoolean("sound", v).apply()
    var profileName: String get() = s("profileName", ""); set(v) = sp.edit().putString("profileName", v).apply()
    var barCollapsed: Boolean get() = b("barCollapsed", false); set(v) = sp.edit().putBoolean("barCollapsed", v).apply()
    var colorTolerance: Long get() = l("colorTolerance", 40); set(v) = sp.edit().putLong("colorTolerance", v).apply()

    var overlayError: String get() = s("overlayError", ""); set(v) = sp.edit().putString("overlayError", v).apply()

    // 공통: 연속 터치 사이 간격
    var tapGap: Long get() = l("tapGap", 150); set(v) = sp.edit().putLong("tapGap", v).apply()

    // 리포트 (세 앱 공통 권한: 사용자 = 나의 리포트 · 버그 리포트 보내기 / 관리자 = 모든 리포트)
    /** 관리자 모드 (앱 제목 7번 연속 탭) */
    var admin: Boolean get() = b("admin", false); set(v) = sp.edit().putBoolean("admin", v).apply()
    /** 실행 중 화면 왼쪽 아래 레벨·경험치 %를 읽어 리포트에 기록 (화면 녹화 필요) */
    var expRecord: Boolean get() = b("expRecord", true); set(v) = sp.edit().putBoolean("expRecord", v).apply()
    /** 마지막으로 읽은 경험치 (화면 표시용) */
    var lastExp: String get() = s("lastExp", "-"); set(v) = sp.edit().putString("lastExp", v).apply()
}

/**
 * 리니지 클래식(퍼플 원격 플레이) HP바 기준값 — 2576x1189 스크린샷 기준, 대략값.
 * HP바는 x=841(왼쪽 끝) ~ 1188(오른쪽 끝, 가운데 장식 쪽), y=968 줄을 감시.
 * HP가 줄면 왼쪽부터 회색이 차오름 → 특정 x 지점이 빨강→회색이 되면 "HP가 그 % 아래로 떨어짐".
 *   빨강(HP 있음)  ≈ RGB(112~120, 24~37, 2~17)  어두운 빨강
 *   회색(HP 빈칸)  ≈ RGB(116, 107, 112)
 */
object HpBar {
    const val LEFT = 841
    const val RIGHT = 1188
    const val Y = 968
    /** HP pct% 지점 좌표 (이 점이 회색이 되면 HP < pct%) */
    fun point(pct: Int): String = "${RIGHT - (RIGHT - LEFT) * pct / 100},$Y"
    fun xy(pct: Int): Pair<Int, Int> = (RIGHT - (RIGHT - LEFT) * pct / 100) to Y
}

object Util {
    /** "x,y;x,y" 형식을 좌표 목록으로 */
    fun parseTaps(s: String): List<Pair<Float, Float>> =
        s.split(';', '\n').mapNotNull { part ->
            val xy = part.trim().split(',').map { it.trim() }
            if (xy.size != 2) return@mapNotNull null
            val x = xy[0].toFloatOrNull(); val y = xy[1].toFloatOrNull()
            if (x == null || y == null) null else x to y
        }

    fun parsePoint(s: String): Point? = parseTaps(s).firstOrNull()?.let { Point(it.first.toInt(), it.second.toInt()) }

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

    /**
     * 빨강 계열 판정 (넓게): R이 50 이상이고 G·B 중 큰 값보다 30 이상 크면 빨강.
     * 예전 기준(R≥70, 차이≥50)보다 어둡거나 덜 진한 빨강도 포함. 회색 빈칸(≈116,107,112, 차이 4)은 여전히 빨강 아님.
     */
    fun isRed(r: Int, g: Int, b: Int) = r >= 50 && r - maxOf(g, b) >= 30

    /** 가로 화면(게임 중)인지 */
    fun isLandscape(ctx: Context): Boolean = screenSize(ctx).let { it.x > it.y }
}
