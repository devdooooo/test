package com.devdooooo.hunt

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** 퍼플에서만 바를 보이고, 사냥 중 다른 앱으로 가면 일시정지 (12/22 Doo). 알 수 없을 때는 지금 상태를 그대로 둠 */
class Front(svc: TapService) : PurpleFront(svc) {
    private companion object {
        /** 퍼플(com.ncsoft.community)과 엔씨 앱 */
        const val GAME_PKG = "com.ncsoft."
    }

    private enum class State { GAME, OTHER, KEEP, UNREADABLE }

    private val thread = Executors.newSingleThreadExecutor()
    // 시험(BarTest)에서 바꿔 끼움
    internal var executor: Executor = thread
    internal var packages: () -> List<String?> = ::bigPackages
    /** 퍼플을 이름으로 한 번이라도 알아봄 */
    @Volatile private var gameSeen = false
    @Volatile private var busy = false
    private var otherSince = 0L
    private var unreadSince = 0L
    /** 다른 앱이 화면에 있음 (잠깐 스친 게 아니라 확실할 때) */
    @Volatile var away = false; private set
    /** 다른 앱이 보이기 시작함 (확정 전 포함) — 이때부터 터치하지 않음 */
    @Volatile var leftGame = false; private set

    override val hidesBar get() = away
    override fun blocksTap() = leftGame
    override fun blocksVolumeKey() = away

    private val tick = object : Runnable {
        override fun run() { check(); svc.h.postDelayed(this, 400) }
    }

    override fun start() { svc.h.post(tick) }
    override fun pauseChecks() { svc.h.removeCallbacks(tick) }
    override fun stop() { thread.shutdownNow() }
    override fun onEvent() = check()

    /** 앱 창 정보는 그 앱이 답할 때까지 기다리므로 따로 도는 스레드에서 읽음 */
    private fun check() {
        if (busy) return
        busy = true
        runCatching {
            executor.execute {
                val (f, pkg) = runCatching { if (Prefs(svc).purpleOnly) read() else if (atHome(packages())) State.OTHER to "홈" else State.GAME to "" }.getOrDefault(State.KEEP to "")
                svc.h.post { busy = false; set(f, pkg) }
            }
        }.onFailure { busy = false }
    }

    /** 화면 절반을 넘는 앱 창들의 패키지 (못 읽으면 null). 알림창·키보드·플로팅 바는 앱 창이 아니고, PIP 같은 작은 창은 뺌 */
    private fun bigPackages(): List<String?> {
        val scr = Util.screenSize(svc)
        val b = Rect()
        return svc.windows.filter {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                run { it.getBoundsInScreen(b); b.width().toLong() * b.height() * 2 > scr.x.toLong() * scr.y }
        }.map { it.root?.packageName?.toString() }
    }

    private fun read(): Pair<State, String> {
        val pkgs = packages()
        if (atHome(pkgs)) return State.OTHER to "홈"
        if (pkgs.isEmpty()) return State.KEEP to ""   // 알림창이 화면을 덮음 · 화면 꺼짐
        if (pkgs.any { it?.startsWith(GAME_PKG) == true }) { gameSeen = true; return State.GAME to "" }
        // 퍼플 이름이 다른 기기: 이름을 한 번도 못 알아봤으면 캡처에 게임 화면이 읽힐 때 게임으로 봄.
        // 알아본 뒤에는 쓰지 않음 — 존 판독이 2초쯤 남아서, 다른 앱으로 간 직후 그 앱을 누를 수 있음
        val r = CaptureService.reading
        if (!gameSeen && CaptureService.active && SystemClock.uptimeMillis() - CaptureService.frameAt < 1000 &&
            r != null && r.hp > 0 && r.zone != Zone.UNKNOWN) return State.GAME to ""
        if (pkgs.any { it == null }) return State.UNREADABLE to ""
        // 퍼플 위에 뜨는 창: 화면 녹화 허용 창(시스템), 우리 앱의 팝업(사냥 기록·인증)
        if (pkgs.any { it == "com.android.systemui" || it == "android" || (it == svc.packageName && !MainActivity.shown) }) return State.KEEP to ""
        return State.OTHER to pkgs.joinToString(" ")
    }

    private fun set(f: State, pkg: String) {
        val t = SystemClock.uptimeMillis()
        if (f != State.OTHER) otherSince = 0L
        if (f != State.UNREADABLE) unreadSince = 0L
        val was = away
        when (f) {
            State.GAME -> { away = false; leftGame = false }
            State.OTHER -> {
                leftGame = true
                if (otherSince == 0L) otherSince = t
                else if (t - otherSince >= 350) away = true
            }
            State.KEEP -> leftGame = away
            // 어떤 앱인지 계속 못 읽는 기기에서는 바가 사라진 채로 있거나 사냥이 멈춰 있지 않게 게임으로 봄
            State.UNREADABLE -> {
                if (unreadSince == 0L) unreadSince = t
                if (t - unreadSince > 3000) away = false
                leftGame = away
            }
        }
        if (was == away) return
        DLog.i(if (away) "퍼플을 벗어남 → 바 숨김" else "퍼플로 돌아옴 → 바 보임")
        if (away) {
            svc.closePanels()
            if (svc.hunter.running) svc.logRow("⏸ 일시정지 · 퍼플로 돌아오면 이어서 해요")
        }
        svc.applyVisible()
    }
}
