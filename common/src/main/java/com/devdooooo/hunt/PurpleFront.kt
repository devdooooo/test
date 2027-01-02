package com.devdooooo.hunt

import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * 퍼플(게임)이 앞에 있는지 판별. 판별 방법은 앱마다 달라 앱 폴더의 Front.kt 에 있고, 공통 코드는 이 값만 봄.
 * 콜백은 모두 메인 스레드에서 불림.
 */
abstract class PurpleFront(protected val svc: TapService) {
    // ---------- 홈 화면 (Doo 12/24: 홈 화면에서는 떠 있는 창을 모두 닫음. '퍼플에서만 표시'를 꺼도 똑같음) ----------
    /** 홈 화면 앱들. 설정 앱도 홈으로 등록돼 있어서 뺌. 시험에서 바꿔 끼움 */
    internal var homePkgs: Set<String> = runCatching {
        svc.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet() - "com.android.settings"
    }.getOrDefault(emptySet())
    /** 시스템이 마지막으로 알려 준 앞 화면이 홈 (창 이름을 못 읽는 기기에서만 씀) */
    @Volatile private var homeEvent = false

    /** 앞 화면이 바뀌었다는 알림에서 홈으로 갔는지·나왔는지 기억. 토스트·키보드·알림창은 앞 화면이 아니라서 넘김 */
    fun noteEvent(e: AccessibilityEvent?) {
        if (e?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val cls = e.className?.toString().orEmpty()
        when {
            pkg in homePkgs -> homeEvent = true
            cls.startsWith("android.widget.Toast") || pkg == "com.android.systemui" || pkg == "android" -> {}
            pkg.startsWith("com.ncsoft.") || !cls.startsWith("android.") -> homeEvent = false
        }
    }

    /** 앞에 있는 앱 창들 [pkgs] (못 읽으면 null) 로 보아 홈 화면인지. 퍼플이 보이면 홈이 아님 */
    protected fun atHome(pkgs: List<String?>) = pkgs.none { it?.startsWith("com.ncsoft.") == true } &&
        (pkgs.any { it in homePkgs } || (homeEvent && pkgs.all { it == null }))

    /** 다른 앱이 앞에 있어 바를 숨김 */
    abstract val hidesBar: Boolean
    /** 지금 터치하면 다른 앱을 누를 수 있음 */
    abstract fun blocksTap(): Boolean
    /** 볼륨 다운으로 정지하지 않음 (다른 앱에서 소리를 줄이는 중) */
    abstract fun blocksVolumeKey(): Boolean
    /** 뒤로 키를 누르지 않음 */
    open fun blocksBack(): Boolean = false
    /** 앱이 직접 입력칸을 쓰기 시작함 / 끝냄 (그동안 키보드를 저절로 내리지 않음) */
    open fun appTyping(on: Boolean) {}
    /** 녹화에 지금 화면을 담지 않음 */
    open val skipsRecording: Boolean get() = false

    /** 서비스가 켜짐 / 꺼짐 */
    open fun start() {}
    open fun pauseChecks() {}
    open fun stop() {}
    /** 앞 화면이 바뀌었다고 시스템이 알려 줌 */
    abstract fun onEvent()
    /** 상태 글을 새로 고칠 때마다 (0.7초) */
    open fun onTick() {}
    /** [플로팅 바 다시 띄우기]를 누름 */
    open fun onReset() {}
}
