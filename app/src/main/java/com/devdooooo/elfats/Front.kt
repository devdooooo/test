package com.devdooooo.elfats

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo

/**
 * 지금 화면에 떠 있는 앱이 퍼플(게임)인지 (12/22 Doo: 바는 퍼플에서만, 사냥 중 퍼플을 벗어나면 일시정지).
 *  - 알림창·키보드·플로팅 바는 앱 창이 아니라서 보지 않음 → 깜빡이지 않음
 *  - 확실히 다른 앱일 때만 OTHER. 앱 이름을 못 읽으면 게임으로 봄 (판별이 안 돼서 바나 사냥이 막히지 않게)
 *  - 우리 앱의 팝업(사냥 기록·인증·화면 녹화 허용)과 시스템 창은 직전 상태를 그대로 둠
 */
class Front(private val svc: AccessibilityService) {
    companion object {
        /** 우리 앱의 설정 화면(MainActivity)이 앞에 있음 */
        @Volatile var mainOpen = false
        private val SYSTEM = setOf("android", "com.android.systemui", "com.android.permissioncontroller", "com.google.android.permissioncontroller")
        /** 퍼플 = com.ncsoft.community (게임 입력칸 id 로 확인, v0.40.0 리포트) */
        fun isGame(pkg: String) = pkg.startsWith("com.ncsoft.") || pkg.contains("purple")
    }

    /** 앱 창들의 패키지 (맨 앞부터, 못 읽으면 null). 시험에서 바꿔 끼움 */
    internal var packages: () -> List<String?> = ::readPackages
    private val names = HashMap<Int, String>()   // 창 번호 → 패키지 (창마다 한 번만 물어봄)
    private var checkedAt = 0L
    private var logged = ""
    /** 퍼플을 한 번이라도 알아봄. 그 전에는 게임 글자가 읽히면 게임으로 봄 (패키지 이름이 다른 기기 대비) */
    private var gameSeen = false

    /** 다른 앱(홈·설정 포함)이 앞에 있음 */
    @Volatile var away = false; private set
    /** 다른 앱으로 간 시각 (uptime) */
    var awayAt = 0L; private set

    private fun readPackages(): List<String?> {
        val ws = runCatching { svc.windows }.getOrNull().orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        names.keys.retainAll(ws.map { it.id }.toSet())
        return ws.map { w -> names[w.id] ?: runCatching { w.root?.packageName?.toString() }.getOrNull()?.also { names[w.id] = it } }
    }

    /** 다시 봄 (0.15초 안에 봤으면 그대로). 다른 앱이 앞이면 true */
    fun check(force: Boolean = false): Boolean {
        val t = SystemClock.uptimeMillis()
        if (!force && t - checkedAt < 150) return away
        checkedAt = t
        if (!Prefs(svc).purpleOnly) { away = false; return false }
        val pk = packages()
        val top = pk.firstOrNull()
        val now: Boolean? = when {
            pk.any { it != null && isGame(it) } -> { gameSeen = true; false }
            pk.isEmpty() || top in SYSTEM -> null
            top == null -> false
            top == svc.packageName -> if (mainOpen) true else null
            !gameSeen && CaptureService.reading?.let { it.zone != Zone.UNKNOWN && it.hp >= 10 } == true -> false
            else -> true
        }
        if (now != null && now != away) { away = now; if (now) awayAt = t }
        val s = "$pk → ${if (away) "다른 앱" else "게임"}"
        if (s != logged) { logged = s; DLog.i("앞 화면: $s") }
        return away
    }
}
