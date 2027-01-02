package com.devdooooo.hunt

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo

/**
 * 지금 화면에 떠 있는 앱이 퍼플(게임)인지 (12/22 Doo: 바는 퍼플에서만, 사냥 중 퍼플을 벗어나면 일시정지).
 *  - 알림창·키보드·플로팅 바는 앱 창이 아니라서 보지 않음 → 깜빡이지 않음
 *  - 확실히 다른 앱일 때만 OTHER. 앱 이름을 못 읽으면 게임으로 봄 (판별이 안 돼서 바나 사냥이 막히지 않게)
 *  - 우리 앱의 팝업(사냥 기록·인증·화면 녹화 허용)과 시스템 창은 직전 상태를 그대로 둠
 */
class Front(svc: TapService) : PurpleFront(svc) {
    companion object {
        private val verifier = java.util.concurrent.Executors.newSingleThreadExecutor()
        /** 우리 앱의 설정 화면(MainActivity)이 앞에 있음 */
        @Volatile var mainOpen = false
        /** 다른 앱이 이만큼 앞에 있으면 바를 숨김 */
        private const val AWAY_HIDE_MS = 500L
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
    private var home = false

    private val keyboard = KeyboardGuard()
    private var inputVisible: Boolean? = null
    private var gameOnTop = false

    private fun visibleInput(list: List<AccessibilityWindowInfo>?): Boolean? {
        if (list.isNullOrEmpty()) return null
        val size = Util.screenSize(svc)
        val rect = Rect()
        return list.any {
            it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && run {
                it.getBoundsInScreen(rect)
                !rect.isEmpty && rect.intersects(0, 0, size.x, size.y)
            }
        }
    }

    // 위험 입력은 평소 창 목록에서 키보드를 본 경우에만 재확인한다.
    private fun dismissInput(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!keyboard.due(now, false)) return false
        return keyboard.attempt(now, false, svc.hunter.running && !away && gameOnTop, {
            if (check(force = true) || !gameOnTop || !svc.canTapNow() || !svc.hunter.running) null
            else visibleInput(svc.windows)
        }, { DLog.i("키보드를 세 번 내렸지만 계속 보여요") }, {
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        })
    }

    override fun appTyping(on: Boolean) = keyboard.hold(SystemClock.uptimeMillis(), on)

    internal suspend fun beforeDanger() {
        if (!keyboard.due(SystemClock.uptimeMillis(), true) || !gameOnTop || away || !svc.hunter.running) return
        // 창 조회가 늦어도 뒤늦은 BACK을 보내지 않는다. 입력은 메인 스레드에서만 한다.
        val result = kotlinx.coroutines.CompletableDeferred<Boolean?>()
        runCatching {
            verifier.execute {
                result.complete(runCatching {
                    val list = svc.windows
                    val top = list.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    val pkg = top?.root?.packageName?.toString()
                    if (pkg != null && isGame(pkg)) visibleInput(list) else null
                }.getOrNull())
            }
        }.onFailure { return }
        val visible = kotlinx.coroutines.withTimeoutOrNull(80) { result.await() }
        val pressed = keyboard.attempt(SystemClock.uptimeMillis(), true,
            svc.hunter.running && !away && gameOnTop && !svc.checkingRejoin && !RecentExit.closed,
            { visible }, {}, {
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            })
        if (pressed) kotlinx.coroutines.delay(120)
    }

    private fun readPackages(): List<String?> {
        val scr = Util.screenSize(svc); val b = Rect()
        val list = runCatching { svc.windows }.getOrNull()
        inputVisible = if (svc.hunter.running) runCatching { visibleInput(list) }.getOrNull() else false
        val ws = list.orEmpty().filter {
            // 화면 절반을 넘는 창만 (홈 화면 위에 작게 뜬 퍼플(PIP)을 게임으로 보지 않게)
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                run { it.getBoundsInScreen(b); b.width().toLong() * b.height() * 2 > scr.x.toLong() * scr.y }
        }
        names.keys.retainAll(ws.map { it.id }.toSet())
        return ws.map { w -> names[w.id] ?: runCatching { w.root?.packageName?.toString() }.getOrNull()?.also { names[w.id] = it } }
    }

    /** 다시 봄 (0.15초 안에 봤으면 그대로). 다른 앱이 앞이면 true */
    fun check(force: Boolean = false): Boolean {
        val t = SystemClock.uptimeMillis()
        if (!force && t - checkedAt < 150) return away
        checkedAt = t
        val pk = packages()
        home = atHome(pk)
        val top = pk.firstOrNull()
        val now: Boolean? = when {
            home -> true
            !Prefs(svc).purpleOnly -> false
            pk.any { it != null && isGame(it) } -> { gameSeen = true; false }
            pk.isEmpty() || top in SYSTEM -> null
            top == null -> false
            top == svc.packageName -> if (mainOpen) true else null
            !gameSeen && CaptureService.reading?.let { it.zone != Zone.UNKNOWN && it.hp >= 10 } == true -> false
            else -> true
        }
        if (now != null && now != away) { away = now; if (now) awayAt = t }
        gameOnTop = top != null && isGame(top)
        keyboard.observe(t, inputVisible, svc.hunter.running && !away && gameOnTop)
        // 다른 앱 이름은 적지 않음 (신고 기록에 사용자가 쓴 앱이 보이지 않게)
        val s = when { away -> "다른 앱"; top == null -> "게임 (이름 못 읽음)"; top in SYSTEM -> "시스템 창"; top == svc.packageName -> "두두 앱"; else -> "게임" }
        if (s != logged) { logged = s; DLog.i("앞 화면: $s") }
        return away
    }

    // ---------- 플로팅 바·터치에 쓰는 값 ----------
    /** 퍼플이 아닌 앱이 앞에 있어서 바를 숨김 */
    override var hidesBar = false; private set
    /** [플로팅 바 다시 띄우기]를 누름 → 퍼플을 알아볼 때까지는 홈 화면만 빼고 어디서든 보임 */
    private var forceShow = false

    override fun blocksTap() = check()
    override fun blocksVolumeKey() = check()
    override fun blocksBack() = check()
    override val skipsRecording get() = away   // 다른 앱 화면은 녹화에 담지 않음

    private val update = Runnable { updateBar() }

    /** 앞 화면이 바뀜 → 바를 바로 숨기거나 보임 (0.7초마다도 확인) */
    override fun onEvent() {
        svc.h.removeCallbacks(update)
        svc.h.post(update); svc.h.postDelayed(update, AWAY_HIDE_MS + 100)
    }
    override fun onTick() {
        updateBar()
        dismissInput()
    }
    override fun onReset() { forceShow = true; hidesBar = false }

    /** 퍼플이 앞에 있을 때만 바를 보임. 다른 앱이 0.5초 넘게 앞에 있으면 숨기고, 돌아오면 바로 보임 */
    private fun updateBar() {
        val away = check(force = true)
        if (!away) forceShow = false
        val hide = away && (!forceShow || home) && SystemClock.uptimeMillis() - awayAt >= AWAY_HIDE_MS
        if (hide == hidesBar) return
        hidesBar = hide
        if (hide) svc.closePanels()
        svc.applyVisible()
    }
}
