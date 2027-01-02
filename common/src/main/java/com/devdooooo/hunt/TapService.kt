package com.devdooooo.hunt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 접근성 서비스
 *  - 실제 화면 터치
 *  - 화면 위 플로팅 바 (이동 · 실행 · 정지 · 위치 · 설정 · 종료) + 진행 상태 한 줄
 *  - 사냥 진행([Hunter], 앱마다 다름)
 *  - 볼륨 다운 = 정지
 *
 * 매니페스트에 등록하는 것은 앱마다 있는 하위 클래스 (com.devdooooo.<앱>.TapService).
 */
abstract class TapService : AccessibilityService() {
    companion object {
        @Volatile var instance: TapService? = null
        val ALERT_CH = "${App.id}_alert"
        /** 화면에 띄운 바·로그 창 전부 — 바를 바꿀 때 하나도 안 남기고 지우려고 (예전 서비스가 띄운 것까지) */
        private val barViews = ArrayList<View>()
        /** 로그 글자 크기를 맞추는 기준 글 */
        private const val LOG_SAMPLE = "00:00:00 MP100 HP100 화살9999 ATS OFF"
    }

    internal val h = Handler(Looper.getMainLooper())
    val live by lazy { LivePanel(this) }
    val hunter by lazy { Hunter(this) }
    val editor by lazy { Editor(this) }
    /** 퍼플이 앞에 있는지 (앱마다 다름) */
    val front by lazy { Front(this) }
    /** 다른 두두 앱과 바가 겹치지 않게 */
    val other by lazy { OtherBar(this) }
    /** [퍼플 키 초기화] */
    val purpleKeys by lazy { PurpleKeyRunner(this) }

    // ---------- 앱마다 다른 부분 ----------
    /** 정지 상태 바의 상태 글 너비 (dp) */
    protected abstract val statusMinDp: Int
    protected abstract val statusMaxDp: Int
    /** 정지 상태 바의 [키찾기] 뒤에 넣을 앱 전용 버튼 */
    protected open fun addAppButtons(add: (BarIcon, String, Int, () -> Unit) -> BarButton) {}
    /** 바 오른쪽 끝 ('사냥 기록' 다음)에 붙이는 앱 전용 버튼 */
    protected open fun addEndButtons(add: (BarIcon, String, Int, () -> Unit) -> BarButton) {}
    /** 바를 지움 → 앱 전용 버튼 참조도 버리기 */
    protected open fun onBarRemoved() {}
    /** 게임 위에 띄운 편집 창 닫기 */
    internal open fun closePanels() { editor.close() }
    /** [키찾기]에서 못 찾으면 알려 줄 행동인지 */
    protected open fun needsKey(s: Spot) = true
    protected open fun missingKeysText(miss: List<Key>) = "\n못 찾음: " + miss.joinToString(" ") { it.label }

    override fun onServiceConnected() {
        instance = this
        DLog.init(this); LiveLog.resume(this)
        val killed = ShareLog.checkKilled(this)
        ScreenShape.log(this, "앱 켜짐")
        // 사냥 중에 앱이 통째로 꺼졌으면 다시 켜졌을 때라도 이유를 알려 줌
        if (Prefs(this).running) stopAlert("앱이 갑자기 꺼져서 사냥이 멈췄어요 (이유: ${killed ?: "확인 못 함"})")
        Prefs(this).running = false
        RecentExit.restore(this)
        if (!RecentExit.closed) resumeOverlay()
    }

    internal fun suspendOverlay() {
        purpleKeys.stop()
        clearFound()
        front.pauseChecks()
        other.stop()
        Recorder.onChange = null
        recWasOn = false
        recSaving = false
        h.removeCallbacks(statusTick)
        h.removeCallbacks(resizeOverlay)
        h.removeCallbacks(recTick)
    }

    internal fun resumeOverlay() {
        showOverlay()
        h.post(statusTick)
        front.start()
        other.start()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (Prefs(this).running) stopAlert("접근성이 꺼져서 사냥이 멈췄어요")
        hunter.stop()
        hideOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        live.clear()
        h.removeCallbacksAndMessages(null)
        purpleKeys.stop()
        hunter.stop()
        hideOverlay()
        front.stop()
        other.stop()
        instance = null
        super.onDestroy()
    }

    private var liveResizingBar = false

    private val resizeOverlay = Runnable {
        try {
            editor.refresh()
            val v = bar; val lp = barLp
            if (v != null && lp != null) {
                if (compact) {
                    if (builtFor != screenKey()) {
                        liveResizingBar = true
                        try {
                            removeBar()
                            showOverlay()
                        } finally {
                            liveResizingBar = false
                        }
                    }
                } else {
                    lp.x = 0; lp.y = 0
                    Prefs(this).apply { overlayX = 0; overlayY = 0 }
                    runCatching {
                        (getSystemService(WINDOW_SERVICE) as WindowManager)
                            .updateViewLayout(v, lp)
                    }
                }
            }
        } finally {
            live.endResize()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        ScreenShape.log(this, "바뀜", onlyChange = true)
        live.beginResize()
        h.removeCallbacks(resizeOverlay)
        h.postDelayed(resizeOverlay, 300)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (RecentExit.closed) return
        front.noteEvent(event)
        front.onEvent()
    }
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (purpleKeys.running && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            purpleKeys.stop(); Notice.show(this, "퍼플 키 초기화를 멈췄어요"); return true
        }
        if (hunter.running && !front.blocksVolumeKey() && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            Controller.pause(this)
            Notice.ended(this, "${App.title} 정지")
            return true
        }
        return false
    }

    // ---------- 터치 ----------
    /** 터치해도 되는 상태: 퍼플이 떠 있고, 가로 화면이고, 화면이 켜져 있고, 잠금이 풀려 있음 */
    /** 다시 접속한 캐릭터를 확인할 때까지 게임 입력을 막음. 사냥이 끝나면 풀림 */
    @Volatile internal var checkingRejoin = false

    internal fun canTapNow(): Boolean = !checkingRejoin && Util.isLandscape(this) && canTapPurple()

    internal fun canTapPurple(): Boolean {
        if (RecentExit.closed) return false
        if (front.blocksTap()) return false
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (!pm.isInteractive) return false
        val km = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
        return !km.isKeyguardLocked
    }

    internal fun pipBox(): android.graphics.Rect? = runCatching {
        if (Build.VERSION.SDK_INT < 26) return@runCatching null
        for (window in windows) {
            if (!window.isInPictureInPictureMode) continue
            val pkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            if (pkg?.startsWith("com.ncsoft.") != true) continue
            val box = android.graphics.Rect()
            window.getBoundsInScreen(box)
            if (!box.isEmpty) return@runCatching box
        }
        null
    }.getOrNull()

    internal fun tapPurple(x: Float, y: Float) {
        purpleGesture(x, y, x, y, 60L)
    }

    internal suspend fun swipePurple(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val result = kotlinx.coroutines.CompletableDeferred<Boolean>()
        try {
            purpleGesture(x1, y1, x2, y2, 1_200L, result)
            return kotlinx.coroutines.withTimeoutOrNull(2_500L) { result.await() } == true
        } finally {
            result.cancel()
        }
    }

    private fun purpleGesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long,
        result: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    ) {
        if (!canTapPurple()) return
        live.gesture(x1, y1, x2, y2) {
            if (!canTapPurple() || result?.isActive == false) return@gesture
            val path = Path().apply {
                moveTo(x1, y1)
                if (x1 != x2 || y1 != y2) lineTo(x2, y2)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, ms))
                .build()
            val callback = if (result == null) null else object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription) { result.complete(true) }
                override fun onCancelled(g: GestureDescription) { result.complete(false) }
            }
            if (!dispatchGesture(gesture, callback, null)) result?.complete(false)
        }
    }

    /** 멈춰 있고 퍼플 게임 화면에 이 앱의 바가 보임 (위치 편집 중 아님) */
    internal fun idleOnGame() = bar != null && !hunter.running && !hideNow && !editor.isOpen && canTapNow()

    // 메인 스레드에서 현재 보이는 플로팅 창만 확인한다.
    internal fun barCovers(x: Float, y: Float): Boolean = barViews.any { view ->
        if (!view.isShown) return@any false
        val pos = IntArray(2)
        view.getLocationOnScreen(pos)
        x >= pos[0] && x < pos[0] + view.width && y >= pos[1] && y < pos[1] + view.height
    }
    fun tapSpot(s: Spot) {
        val scr = Util.screenSize(this)
        val p = Prefs(this)
        tap(p.px(s, scr.x), p.py(s, scr.y))
    }

    // Buy에만 사용한다. OS 제스처 완료와 게임 결제 성공은 별도로 확인한다.
    internal suspend fun buyTap(x: Float, y: Float): String {
        if (!canTapNow()) return "차단"
        val result = kotlinx.coroutines.CompletableDeferred<String>()
        try {
            live.gesture(x, y, x, y) {
                if (!result.isActive) return@gesture
                if (!canTapNow()) {
                    result.complete("차단")
                    return@gesture
                }
                val path = Path().apply { moveTo(x, y) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription) { result.complete("완료") }
                    override fun onCancelled(g: GestureDescription) { result.complete("취소") }
                }
                if (!dispatchGesture(gesture, callback, null)) result.complete("거절")
            }
            return kotlinx.coroutines.withTimeoutOrNull(600L) { result.await() } ?: "응답 없음"
        } finally {
            result.cancel()
        }
    }

    fun tap(x: Float, y: Float) {
        if (!canTapNow()) {
            DLog.i("  터치 안 함(퍼플·가로·화면켜짐·잠금해제 아님) (%.0f,%.0f)".format(x, y))
            return
        }
        live.gesture(x, y, x, y) {
            if (!canTapNow()) return@gesture
            DLog.i("  터치 (%.0f,%.0f)".format(x, y))
            val path = Path().apply { moveTo(x, y) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build()
            dispatchGesture(g, null, null)
        }
    }

    // ---------- 글자 입력 (화면 키보드를 누르지 않고 입력칸에 바로 넣기) ----------
    /** 지금 글자를 받을 입력칸 (퍼플이 띄운 입력줄). 없으면 null */
    fun editField(): android.view.accessibility.AccessibilityNodeInfo? {
        runCatching { findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.takeIf { it.isEditable }?.let { return it }
        val roots = runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList()) + listOfNotNull(rootInActiveWindow)
        for (r in roots) findEditable(r, true)?.let { return it }
        for (r in roots) findEditable(r, false)?.let { return it }
        return null
    }

    private fun findEditable(n: android.view.accessibility.AccessibilityNodeInfo?, focused: Boolean): android.view.accessibility.AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable && n.isVisibleToUser && (!focused || n.isFocused || n.isAccessibilityFocused)) return n
        for (i in 0 until n.childCount) findEditable(n.getChild(i), focused)?.let { return it }
        return null
    }

    /** 입력칸에 글자 넣기 (키보드 종류와 상관없음) */
    fun inputText(text: String): Boolean {
        val n = editField() ?: run { DLog.i("  입력칸을 못 찾음"); return false }
        val args = android.os.Bundle().apply {
            putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        DLog.i("  글자 입력 '$text' → ${if (ok) "됨" else "실패"} (${n.viewIdResourceName ?: n.className})")
        return ok
    }

    /** 입력 보내기: 키보드 '보내기/엔터' 동작 → 안 되면 입력줄 오른쪽 보내기 버튼 누름 */
    fun submitText(): Boolean {
        val n = editField() ?: return false
        if (Build.VERSION.SDK_INT >= 30 &&
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
            DLog.i("  입력 보내기 (엔터)"); return true
        }
        return submitByButton()
    }

    /** 입력줄 오른쪽 보내기 버튼(▷)을 눌러서 보내기 */
    fun submitByButton(): Boolean {
        val n = editField() ?: return false
        // 같은 줄에서 입력칸 오른쪽에 있는 누를 수 있는 것 (보내기 ▷)
        val eb = android.graphics.Rect(); n.getBoundsInScreen(eb)
        var best: android.view.accessibility.AccessibilityNodeInfo? = null; var bestX = Int.MAX_VALUE
        fun walk(x: android.view.accessibility.AccessibilityNodeInfo?) {
            if (x == null) return
            val b = android.graphics.Rect(); x.getBoundsInScreen(b)
            if (x.isClickable && x.isVisibleToUser && b.left >= eb.right - 4 && b.centerY() in eb.top..eb.bottom && b.left < bestX) { best = x; bestX = b.left }
            for (i in 0 until x.childCount) walk(x.getChild(i))
        }
        var root: android.view.accessibility.AccessibilityNodeInfo? = n
        while (root?.parent != null) root = root.parent
        walk(root)
        val ok = best?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
        DLog.i("  입력 보내기 (보내기 버튼) → ${if (ok) "됨" else "실패"}")
        return ok
    }

    /**
     * 끌고 나서 손을 떼기 전에 [holdMs] 동안 그 자리에 멈춰 있음 → 목록이 관성으로 더 미끄러지지 않음.
     * (그냥 끌면 손을 뗄 때 속도가 남아 목록이 계속 흘러서, 찾은 줄이 화면 밖으로 지나가 버림 — v0.32.3 녹화)
     */
    fun swipeHold(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 450, holdMs: Long = 200) {
        if (!canTapNow()) return
        live.gesture(x1, y1, x2, y2) {
            if (!canTapNow()) return@gesture
            DLog.i("  끌고 멈춤 (%.0f,%.0f)→(%.0f,%.0f) %dms+%dms".format(x1, y1, x2, y2, ms, holdMs))
            val move = GestureDescription.StrokeDescription(
                Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, ms, true
            )
            val ok = dispatchGesture(
                GestureDescription.Builder().addStroke(move).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) {
                        if (!canTapNow()) return
                        val hold = move.continueStroke(
                            Path().apply { moveTo(x2, y2); lineTo(x2, y2 + 0.5f) },
                            0, holdMs, false
                        )
                        dispatchGesture(
                            GestureDescription.Builder().addStroke(hold).build(),
                            null, null
                        )
                    }
                }, null
            )
            if (!ok) swipe(x1, y1, x2, y2, ms)
        }
    }

    /** 키보드 닫기 (뒤로) */
    fun hideKeyboard() { if (!checkingRejoin && !front.blocksBack()) performGlobalAction(GLOBAL_ACTION_BACK) }

    /** 끌기 (목록 넘기기) */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 450) {
        if (!canTapNow()) return
        live.gesture(x1, y1, x2, y2) {
            if (!canTapNow()) return@gesture
            DLog.i("  끌기 (%.0f,%.0f)→(%.0f,%.0f)".format(x1, y1, x2, y2))
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, ms))
                    .build(),
                null, null
            )
        }
    }

    /** 더블 터치: 한 동작 안에 두 번 (50ms 누름, 140ms 뒤 다시) */
    fun doubleTap(x: Float, y: Float) {
        if (!canTapNow()) {
            DLog.i("  더블터치 안 함 (%.0f,%.0f)".format(x, y))
            return
        }
        live.gesture(x, y, x, y) {
            if (!canTapNow()) return@gesture
            DLog.i("  더블터치 (%.0f,%.0f)".format(x, y))
            val path = Path().apply { moveTo(x, y) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
                .addStroke(GestureDescription.StrokeDescription(path, 140, 50))
                .build()
            dispatchGesture(g, null, null)
        }
    }

    /** 마커 위치 (실제 화면 px) */
    fun spotXY(s: Spot): Pair<Float, Float> {
        val scr = Util.screenSize(this); val p = Prefs(this)
        return p.px(s, scr.x) to p.py(s, scr.y)
    }

    fun doubleTapSpot(s: Spot) {
        val scr = Util.screenSize(this)
        val p = Prefs(this)
        doubleTap(p.px(s, scr.x), p.py(s, scr.y))
    }

    // ---------- 사냥 상태 ----------
    fun onStatus() {
        if (!hunter.running) fixedStatus = hunter.status
        updateStatusText()
    }

    /** 사냥이 멈춤 (오류 또는 목표 완료) → 알림 + 진동 */
    open fun onHuntEnded(msg: String, done: Boolean) {
        live.clear()
        if (App.liveReport) errorReportPending = !done
        ShareLog.huntEnded()
        // 화면 공유가 끊겨서 멈췄으면 어떤 상태에서 끊겼는지도 알려 줌
        @Suppress("NAME_SHADOWING")
        val msg = msg + (ShareLog.lastWhy?.takeIf { !done && !CaptureService.active }?.let { "\n${it.text}" } ?: "")
        Recorder.stop()   // 오류·완료로 끝나면 녹화도 멈춤
        DLog.i("■ ${if (done) "완료" else "정지"}: $msg · 판독 ${CaptureService.reading?.text()} · 이미지 ${Vision.last}")
        DLog.shot("stop", force = true)
        val p = Prefs(this)
        p.running = false
        p.lastStop = msg
        RoundLog.stop(this, msg, done)
        if (!done && !msg.startsWith("🔑")) LiveLog.fail(this, "멈춤: $msg")
        refreshPlay()
        updateStatusText("${if (done) "완료" else "정지"}: $msg")
        if (done) alert("${App.hunt} 완료", msg) else alert("${App.hunt} 정지 · ${StopWhy.of(msg).title}", StopWhy.notice(msg))
        if (msg.startsWith("🔑")) startActivity(Intent(this, LicenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // 굳은 공유를 남겨 두면 ▶ 를 다시 눌러도 굳은 화면을 봄 → 끄고, 다음 ▶ 때 허용 창을 다시 띄움
        if (CaptureService.broken) CaptureService.end(this, "굳은 공유 정리")
    }

    /** 사냥 코드가 알릴 틈 없이 멈춘 경우 (앱이 꺼짐, 접근성 꺼짐) */
    private fun stopAlert(msg: String) {
        val p = Prefs(this)
        p.running = false; p.lastStop = msg
        DLog.i("■ 정지: $msg")
        RoundLog.stop(this, msg, false)
        runCatching { alert("${App.hunt} 정지 · ${StopWhy.of(msg).title}", StopWhy.notice(msg)) }
    }

    fun alert(title: String, msg: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ALERT_CH, "${App.hunt} 정지 알림", NotificationManager.IMPORTANCE_HIGH))
        val openPi = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, ALERT_CH)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(msg)
            .setStyle(Notification.BigTextStyle().bigText(msg))
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(7, n) }
        // 알림 소리 (무음 채널이어도 들리게 직접 재생)
        if (Prefs(this).sound) runCatching {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            android.media.RingtoneManager.getRingtone(this, uri)?.play()
        }
        if (Prefs(this).vibrate) runCatching {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 800), -1))
        }
    }

    // ---------- 플로팅 바 ----------
    // 정지 상태 = 끌어서 옮기는 가로 바, 동작 중 = 왼쪽 아래 검은 여백에 작은 버튼 줄 + 로그. 시작·종료할 때 서로 바뀜 (12/22 Doo)
    private var foldBtn: BarButton? = null
    private var scrollView: View? = null

    /** 접기 — 정지 상태: 버튼 줄·상태 숨김 (이동 + 펼치기만 남음) / 동작 중: 로그 숨기고 종료·녹화·작은 ▲만 왼쪽 맨 아래로 */
    private fun applyFold() {
        val f = Prefs(this).let { if (compact) it.runLogHidden else it.barFolded }
        liveBtn?.visibility = if (f && compact) View.GONE else View.VISIBLE
        reportBtn?.visibility = if (f && compact) View.GONE else View.VISIBLE
        secondLine?.visibility = if (f && compact) View.GONE else View.VISIBLE
        if (compact) {
            logBox?.visibility = if (f || hideNow) View.GONE else View.VISIBLE
            // 접으면 버튼 줄이 로그 자리(왼쪽 맨 아래)로 내려가고, 펼치면 로그 위로
            // 접었을 땐 종료·녹화 버튼 + 아주 작은 펼치기(▲)만
            val b = bar; val lp = barLp
            val y = if (f) 0 else runBarY
            val w = if (f) WindowManager.LayoutParams.WRAP_CONTENT else runBarW
            foldBtn?.let { fb ->
                fb.set(if (f) BarIcon.CHEVRON_U else BarIcon.CHEVRON_D, if (f) "" else "접기")
                fb.layoutParams = fb.layoutParams.apply { width = if (f) (20 * resources.displayMetrics.density).toInt() else runBtnW }
            }
            if (b != null && lp != null && (lp.y != y || lp.width != w)) {
                lp.y = y; lp.width = w
                runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(b, lp) }
            }
        } else {
            scrollView?.visibility = if (f) View.GONE else View.VISIBLE
            statusView?.visibility = if (f) View.GONE else View.VISIBLE
            foldBtn?.set(if (f) BarIcon.CHEVRON_R else BarIcon.CHEVRON_L, if (f) "펼치기" else "접기")
        }
    }

    private var bar: LinearLayout? = null
    private var barLp: WindowManager.LayoutParams? = null
    private var logBox: View? = null
    /** 동작 중 바가 로그 위에 있을 때 높이 (화면 아래에서 px) */
    private var runBarY = 0
    /** 펼친 동작 중 바의 너비와 버튼 하나 너비 (px) */
    private var runBarW = 0
    private var runBtnW = 0
    private var playBtn: BarButton? = null
    private var editBtn: BarButton? = null
    private var recBtn: BarButton? = null
    private var liveBtn: BarButton? = null
    private var reportBtn: BarButton? = null
    /** 여백이 좁아 버튼을 두 줄로 놓았을 때 아랫줄 */
    private var secondLine: View? = null
    /** 리포트 창을 열어 두면 버튼을 밝게 */
    internal fun reportChanged() {
        val dp = resources.displayMetrics.density
        reportBtn?.background = if (live.report?.open == true) GradientDrawable().apply { setColor(0x594DABF7); cornerRadius = 7 * dp } else null
    }
    private var statusView: TextView? = null
    private var fixedStatus: String? = null
    /** 지금 떠 있는 바가 동작 중 모양인지 */
    private var compact = false
    @Volatile private var barHidden = false
    /** 화면을 읽느라 잠깐 숨김, 퍼플이 아님, 다른 두두 앱의 바가 보임. [끄기]로 닫은 바는 아예 없으므로 여기서 다시 뜨지 않음 */
    private val hideNow get() = barHidden || front.hidesBar || other.hidesBar
    internal var errorReportPending = false
    internal val reportAllowed get() = bar != null && !hideNow && !front.blocksTap() &&
        !editor.isOpen && !Prefs(this).let { if (compact) it.runLogHidden else it.barFolded }
    internal val liveHidden get() = hideNow || !compact || bar == null
    /** 지금 바가 맞춰진 (왼쪽 여백, 화면 짧은 쪽) — 바뀌면 다시 만듦 */
    private var builtFor = 0 to 0

    val overlayShown get() = bar != null

    private val statusTick = object : Runnable {
        override fun run() {
            front.onTick()
            other.onTick()
            purpleKeys.onTick()
            updateStatusText()
            refreshPlay()
            live.sync()
            h.postDelayed(this, 700)
        }
    }

    /** 로그창 줄 수 · 글이 들어가는 폭 (px) */
    private var logRows = 2
    private var logTextW = 0f
    private var logWrap = false

    /** 로그창 맨 위에 한 줄 추가 */
    fun logRow(msg: String) { DLog.i("  안내: ${msg.replace('\n', ' ')}"); DLog.step(msg); updateStatusText() }

    /** 안내 한 줄: 동작 중이면 로그창, 멈춰 있으면 상태 글에 [ms] 동안 */
    fun notice(msg: String, ms: Long) {
        noticeText = msg; noticeUntil = android.os.SystemClock.uptimeMillis() + ms
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) logRow(msg) else h.post { logRow(msg) }
    }
    private var noticeText = ""
    private var noticeUntil = 0L

    /** 폭 [w]에 안 들어가면 끝을 …로 줄임 */
    private fun oneLine(t: String, paint: android.graphics.Paint, w: Float) =
        if (paint.measureText(t) <= w) t
        else t.take(paint.breakText(t, true, (w - paint.measureText("…")).coerceAtLeast(0f), null)).trimEnd() + "…"

    /** 동작 중에는 새 기록부터 창에 들어가는 줄까지만 표시 */
    private fun updateStatusText(fixed: String? = null) {
        if (fixed != null) fixedStatus = fixed
        val v = statusView ?: return
        if (compact) {
            val lines = ArrayList<String>(logRows)
            for (t in DLog.recentSteps()) {
                if (lines.size >= logRows) break
                if (logWrap && v.paint.measureText(t) > logTextW) {
                    val n = v.paint.breakText(t, true, logTextW, null)
                    lines.add(t.take(n).trimEnd())
                    if (lines.size < logRows) {
                        lines.add(oneLine("  " + t.drop(n).trimStart(), v.paint, logTextW))
                    }
                } else {
                    lines.add(oneLine(t, v.paint, logTextW))
                }
            }
            val rows = lines.joinToString("\n")
            if (v.text.toString() != rows) v.text = rows
            return
        }
        val r = CaptureService.reading
        val now = when {
            android.os.SystemClock.uptimeMillis() < noticeUntil -> noticeText
            hunter.running -> "${hunter.status}\n${r?.text() ?: "화면 읽는 중…"}"
            fixedStatus != null -> "$fixedStatus\n${r?.text() ?: "▶ 를 누르면 시작"}"
            CaptureService.active -> r?.text() ?: "화면 읽는 중…"
            else -> "▶ 시작 (화면 녹화 허용 필요)"
        }
        if (v.text.toString() != now) v.text = now
    }

    fun showOverlay() {
        if (RecentExit.closed) return
        if (bar != null) return
        try { buildOverlay() } catch (e: Throwable) {
            removeBar()
            Notice.show(this, "플로팅 바 오류: ${e.message}", long = true)
        }
    }

    /** 게임(4:3) 왼쪽 검은 여백 폭 (px). 여백이 없는 기기는 0 */
    private fun leftMargin(): Int {
        val s = Util.screenSize(this)
        val w = maxOf(s.x, s.y); val hh = minOf(s.x, s.y)
        return ((w - hh * 4f / 3f) / 2f).toInt().coerceAtLeast(0)
    }

    private fun screenKey() = leftMargin() to Util.screenSize(this).let { minOf(it.x, it.y) }

    private fun cornerLp(touch: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.LEFT
        x = 0; y = 0
        if (Build.VERSION.SDK_INT >= 28)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    /** 시작 ↔ 종료 한 버튼 */
    private fun togglePlay() { if (hunter.running) Controller.pause(this) else Controller.start(this) }

    /** 지금 상태(정지 / 동작 중)에 맞는 바를 띄움 */
    private fun buildOverlay() {
        compact = hunter.running
        builtFor = screenKey()
        if (compact) buildRunBar() else buildIdleBar()
        refreshRec()
        applyVisible()
        refreshPlay()
        updateStatusText()
    }

    /** 정지 상태 바: 끌어서 옮기는 가로 바 (이동 · 버튼 줄 스크롤 · 접기 · 상태) */
    @SuppressLint("ClickableViewAccessibility")
    private fun buildIdleBar() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Prefs(this)
        val dp = resources.displayMetrics.density

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xDD2A2A2A.toInt()); cornerRadius = 26 * dp }
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt())
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = p.overlayX; y = p.overlayY
            if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        // 버튼 줄: 짧게(버튼 5개 폭) + 옆으로 스크롤. 이동 손잡이·접기 버튼·상태 줄은 밖에 고정
        val maxW = (5 * 54 * dp).toInt()
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val scroller = object : android.widget.HorizontalScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST), heightMeasureSpec)
            }
        }.apply {
            isHorizontalScrollBarEnabled = true
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((18 * dp).toInt())
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(strip)
        }
        fun btn(icon: BarIcon, label: String, color: Int, onClick: () -> Unit) = BarButton(this, icon, label, color).apply {
            setOnClickListener { onClick() }
        }.also { strip.addView(it) }

        val handle = BarButton(this, BarIcon.GRIP, "이동", App.barColor).also { layout.addView(it) }
        layout.addView(scroller)
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - downX).toInt()
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceAtLeast(0)
                    wm.updateViewLayout(layout, lp)
                }
                MotionEvent.ACTION_UP -> { p.overlayX = lp.x; p.overlayY = lp.y }
            }
            true
        }
        playBtn = btn(BarIcon.PLAY, "시작", App.barColor) { togglePlay() }
        if (App.liveReport) {
            reportBtn = btn(BarIcon.REPORT, "리포트", App.barColor) { live.toggleReport() }
        }
        btn(BarIcon.EYE, "키찾기", App.barColor) { scanKeys() }
        addAppButtons(::btn)
        // 녹화 (관리자만, refreshPlay 에서 보임·숨김) — 실행 중에도 보임
        recBtn = btn(BarIcon.REC, "녹화", 0xFFFF5252.toInt()) { toggleRec() }
        Recorder.onChange = { h.post { refreshRec() } }
        editBtn = btn(BarIcon.TARGET, "위치", App.barColor) {
            if (hunter.running) Controller.pause(this)
            editor.toggle()
            refreshPlay()
        }
        btn(BarIcon.SETTINGS, "설정", App.barColor) {
            if (hunter.running) Controller.pause(this)
            editor.close()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        btn(BarIcon.CLOSE, "끄기", 0xFFFF6B6B.toInt()) { Controller.exit(this) }
        // 기록 보기는 오른쪽 끝 (Doo 12/24)
        btn(BarIcon.AREA, "사냥 기록", App.barColor) {
            startActivity(Intent(this, ReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        addEndButtons(::btn)

        // 접기/펼치기 (접으면 이동 손잡이 + 펼치기만)
        foldBtn = BarButton(this, BarIcon.CHEVRON_L, "접기", App.barColor).apply {
            setOnClickListener { p.barFolded = !p.barFolded; applyFold() }
        }.also { layout.addView(it) }
        scrollView = scroller

        statusView = TextView(this).apply {
            textSize = 10f; setTextColor(Color.WHITE); maxLines = 2
            setPadding((6 * dp).toInt(), 0, 0, 0)
            minWidth = (statusMinDp * dp).toInt(); maxWidth = (statusMaxDp * dp).toInt()
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        layout.addView(statusView)

        wm.addView(layout, lp); barViews += layout
        bar = layout
        barLp = lp
    }

    /**
     * 동작 중 바: 왼쪽 아래 검은 여백에 위 = 작은 버튼 줄(종료·녹화·접기), 아래 = 넓은 로그.
     * 로그는 터치가 통과하는 별도 창. 게임 쪽으로는 안 들어감 — 지역 이름·상점 목록·대화창 왼쪽 끝을 가리면 이미지 찾기가 틀어짐
     */
    private fun buildRunBar() {
        if (App.liveReport) errorReportPending = false
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Prefs(this)
        val dp = resources.displayMetrics.density
        val screen = Util.screenSize(this)
        val w = maxOf(screen.x, screen.y)
        val hh = minOf(screen.x, screen.y)
        val slots = (if (p.admin || Recorder.on) 4 else 3) + (if (App.liveReport) 1 else 0)   // 녹화 버튼은 관리자만
        // 앱이 누르는 퍼플 버튼이 왼쪽 여백에 있으면 그 아래부터 (그림 찾기를 가리지 않게)
        val keyBottom = Spot.values().filter { it.isAction && needsKey(it) }
            .mapNotNull { if (p.key(it) == Key.POS) (if (p.isSet(it)) p.fx(it) to p.fy(it) else null) else p.keyPos(p.key(it)) }
            .filter { it.first * w < leftMargin() }.maxOfOrNull { it.second * hh + 26 * dp } ?: 0f
        val plan = LogLayout.plan(w, hh, dp, slots, keyBottom)
        val narrow = plan.narrow
        val btnW = plan.btnW
        val btnH = (36 * dp).toInt()
        val rowW = plan.rowW
        val logW = plan.logW

        statusView = TextView(this).apply {
            textSize = 9f; setTextColor(Color.WHITE)
            gravity = Gravity.TOP or Gravity.LEFT
            includeFontPadding = false
            setLineSpacing(0f, 1.05f)
            if (Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = false   // 한글·그림글자가 섞여도 줄 높이가 같게
            setHorizontallyScrolling(true)   // 한 기록이 두 줄로 넘어가지 않게
            setPadding((5 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (4 * dp).toInt())
            background = GradientDrawable().apply { setColor(0xB3141414.toInt()); cornerRadius = 8 * dp }
        }
        // 글자 크기를 정한 뒤 실제 줄 높이로 줄 수를 계산
        val logH = statusView!!.run {
            layoutParams = android.view.ViewGroup.LayoutParams(logW, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            logTextW = (logW - paddingLeft - paddingRight - 1).toFloat()
            val need = paint.measureText(LOG_SAMPLE)
            val minSize = 7 * resources.displayMetrics.scaledDensity
            if (need > logTextW) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                maxOf(textSize * logTextW / need, minSize))

            val widthSpec = View.MeasureSpec.makeMeasureSpec(logW, View.MeasureSpec.EXACTLY)
            fun measureRows(count: Int): Int {
                text = List(count) { LOG_SAMPLE }.joinToString("\n")
                measure(widthSpec, View.MeasureSpec.UNSPECIFIED)
                return measuredHeight
            }
            fun fitRows(): Int {
                val twoH = measureRows(2)
                val lineH = layout.getLineTop(1)
                // 마지막 줄에는 추가 줄 간격이 없음
                val padH = twoH - 2 * lineH
                return LogLayout.rows(plan.maxLogH, padH, lineH)
            }

            logWrap = false
            if (paint.measureText(LOG_SAMPLE) > logTextW) {
                textSize = 7f
                if (paint.measureText(LOG_SAMPLE) > logTextW) {
                    textSize = 8f
                    logWrap = fitRows() >= 6
                    if (!logWrap) textSize = 7f
                }
            }
            logRows = fitRows()
            val height = measureRows(logRows)
            text = ""
            height
        }
        wm.addView(statusView, cornerLp(touch = false).apply { width = logW; height = logH; if (narrow) x = rowW })
        logBox = statusView?.also { barViews += it }

        val layout = LinearLayout(this).apply {
            orientation = if (plan.lines > 1) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xDD2A2A2A.toInt()); cornerRadius = 10 * dp }
        }
        // 두 줄: 위 = 종료·녹화·접기 (접어도 남는 것), 아래 = 설정·리포트
        fun line() = if (plan.lines == 1) layout else LinearLayout(this).apply { gravity = Gravity.CENTER }
            .also { layout.addView(it, LinearLayout.LayoutParams(-2, btnH)) }
        val main = line(); val second = if (plan.lines == 1) layout else line().also { secondLine = it }
        fun btn(icon: BarIcon, label: String, color: Int, to: LinearLayout = main, onClick: () -> Unit) =
            BarButton(this, icon, label, color, small = true).apply { setOnClickListener { onClick() } }
                .also { to.addView(it, LinearLayout.LayoutParams(btnW, btnH)) }
        playBtn = btn(BarIcon.STOP, "종료", 0xFFFF6B6B.toInt()) { togglePlay() }
        liveBtn = btn(BarIcon.SETTINGS, "설정", App.barColor, second) { live.toggle() }   // 사냥은 계속하고 실시간 설정 창만 열고 닫음
        if (App.liveReport) { reportBtn = btn(BarIcon.REPORT, "리포트", App.barColor, second) { live.toggleReport() }; reportChanged() }
        recBtn = btn(BarIcon.REC, "녹화", 0xFFFF5252.toInt()) { toggleRec() }
        Recorder.onChange = { h.post { refreshRec() } }
        foldBtn = btn(BarIcon.CHEVRON_L, "접기", App.barColor) { p.runLogHidden = !p.runLogHidden; applyFold() }

        val lp = cornerLp(touch = true).apply {
            runBarY = if (narrow) 0 else logH + (3 * dp).toInt()
            runBarW = rowW; runBtnW = btnW
            width = rowW; y = runBarY
            // 실행 중엔 폰 화면이 꺼지지 않게 (자동 터치는 '사용자 조작'으로 안 쳐서 화면 꺼짐 시간이 지나면 꺼짐 → 캡처가 검게 멈춤, 12/22)
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }
        wm.addView(layout, lp); barViews += layout
        bar = layout
        barLp = lp
    }

    /**
     * [키찾기]: 지금 화면에서 퍼플 버튼(F1~F12·Alt+G·ATS·ESC)을 한 번에 찾아 위치를 저장하고,
     * 찾은 자리에 3초간 이름표를 띄워 보여줌. 퍼플 버튼 배치를 바꾼 뒤 누르면 됨.
     */
    fun scanKeys() {
        if (!Util.isLandscape(this)) { Notice.show(this, "퍼플 게임 화면(가로)에서 눌러 주세요"); return }
        CaptureService.endIfBroken(this)
        if (!CaptureService.active) {
            CaptureService.startAfterReady = false
            startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Notice.show(this, "화면 녹화를 허용한 뒤 [키찾기]를 다시 눌러 주세요", long = true)
            return
        }
        setBarHidden(true)   // 바·로그가 버튼을 가리지 않게 잠깐 숨김
        h.postDelayed({
            Thread {
                val visual = runCatching { Vision.locateKeys(this) }.getOrDefault(emptyMap())
                val scale = Vision.keyScale.toFloat()
                val found = visual +
                    runCatching { kotlinx.coroutines.runBlocking { purpleKeys.named() } }.getOrDefault(emptyMap())
                h.post {
                    setBarHidden(false)
                    val scr = Util.screenSize(this)
                    if (found.isNotEmpty()) {
                        val pr = Prefs(this)
                        pr.saveKeyPos(found.mapValues { (_, hh) -> hh.x / scr.x to hh.y / scr.y })
                        pr.keyScale = scale
                        pr.keyScreen = "${scr.x}x${scr.y}"
                    }
                    DLog.i("키찾기 배율 ${Vision.last["KEYSCALE"]} · 일치 " + Key.BUTTONS.joinToString(" ") { "${it.label}=${Vision.last[it.tpl]}" })
                    DLog.i("키찾기: " + found.entries.joinToString(" ") { (k, hh) -> "%s=%.2f@(%.0f,%.0f)".format(k.label, hh.score, hh.x, hh.y) })
                    val p = Prefs(this)
                    val need = Spot.values().filter { it.isAction && needsKey(it) }.map { p.key(it) }.filter { it.tpl != null }.toSet()
                    val miss = need.filter { it !in found }
                    Notice.show(this, "퍼플 버튼 ${found.size}개 찾음: " + found.keys.joinToString(" ") { it.label } +
                        if (miss.isEmpty()) "\n쓰는 버튼 모두 찾음 ✓" else missingKeysText(miss), long = true)
                    showFound(found)
                }
            }.start()
        }, 500)
    }

    /**
     * 지금 화면의 퍼플 버튼 자리 (화면 스레드에서 부르지 않음). 퍼플이 이름으로 알려 준 자리가 먼저이고,
     * F1~F3 을 이름으로 못 읽었을 때만 그 셋을 그림으로 찾음
     */
    internal fun locateTabButtons(): Map<Key, Hit> {
        val named = runCatching { kotlinx.coroutines.runBlocking { purpleKeys.named() } }.getOrDefault(emptyMap())
        val tabs = (1..3).map { fKey(it) }
        if (tabs.all { it in named } || !CaptureService.active) return named
        return runCatching { Vision.locateKeys(this) }.getOrDefault(emptyMap()).filterKeys { it in tabs } + named
    }

    // ---------- 녹화 (관리자) ----------
    private var recWasOn = false
    private var recSaving = false
    private val recTick = object : Runnable {
        override fun run() { refreshRec(); if (Recorder.on) h.postDelayed(this, 1000) }
    }

    /** [녹화]: 켜 두면 ▶ 실행부터 한 사이클(여관 복귀)까지 자동 녹화. 녹화 중에 누르면 바로 멈춤 */
    private fun toggleRec() {
        if (Recorder.on) { Recorder.armed = false; Recorder.stop(); return }
        if (!Prefs(this).admin) return   // 관리자만
        Recorder.armed = !Recorder.armed
        if (Recorder.armed && hunter.running) Recorder.start(this)   // 이미 실행 중이면 지금부터 이번 사이클 끝까지
        Notice.show(this, if (!Recorder.armed) "녹화 꺼짐"
            else if (Recorder.on) "녹화 시작 · 이번 사이클이 끝나면 자동으로 멈춰요"
            else "녹화 켜짐 · ▶ 실행하면 처음부터 한 사이클 끝날 때까지 녹화해요", long = true)
        refreshRec()
    }

    protected fun refreshRec() {
        val b = recBtn ?: return
        if (Recorder.on) {
            val t = Recorder.elapsedSec
            b.set(BarIcon.REC_STOP, "%d:%02d".format(t / 60, t % 60))
            if (!recWasOn) { recWasOn = true; h.removeCallbacks(recTick); h.postDelayed(recTick, 1000) }
        } else {
            val shortLabel = compact && runBtnW > 0 && runBtnW < 34 * resources.displayMetrics.density
            b.set(BarIcon.REC, if (!Recorder.armed) "녹화" else if (shortLabel) "대기" else "녹화대기")
            b.tint = if (Recorder.armed) 0xFFFFD43B.toInt() else 0xFFFF5252.toInt()
            if (recWasOn) { recWasOn = false; recSaving = true }
            val g = Recorder.galleryOk
            if (recSaving && g != null) {
                recSaving = false
                Notice.show(this, if (g) "🎥 녹화를 갤러리에 저장했어요 (동영상 › ${App.folder})" else "갤러리에 저장하지 못했어요. 설정 › 기록 탭에서 보내기를 써 주세요", long = true)
            }
        }
    }

    private val foundViews = ArrayList<View>()
    private fun clearFound() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        foundViews.forEach { runCatching { wm.removeView(it) } }
        foundViews.clear()
    }

    /** 찾은 버튼 자리에 3초간 이름표 */
    internal fun showFound(found: Map<Key, Hit>) {
        clearFound()
        if (front.hidesBar) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        foundViews += found.map { (k, hit) ->
            val mv = MarkerView(this, k.label, 0xFF9BE7FF.toInt())
            val lp = WindowManager.LayoutParams(mv.w, mv.h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = (hit.x - mv.w / 2f).toInt(); y = (hit.y - mv.cy).toInt()
                if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            runCatching { wm.addView(mv, lp) }
            mv
        }
        val mine = foundViews.toList()
        h.postDelayed({ if (foundViews.toList() == mine) clearFound() }, 3000)
    }

    fun hideOverlay() {
        closePanels()
        removeBar()
    }

    private fun removeBar() {
        if (!liveResizingBar) live.clear()
        liveBtn = null; reportBtn = null; secondLine = null
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        // 바로 지움 (removeView 는 다음 차례로 미뤄져서 새 바와 잠깐 겹침). 실패하면 안 보이게라도 하고 기록
        for (v in barViews) runCatching { wm.removeViewImmediate(v) }.onFailure { e ->
            if (v.isAttachedToWindow) { DLog.i("플로팅 바 지우기 실패: $e"); v.visibility = View.GONE }
        }
        barViews.clear()
        bar = null; barLp = null; logBox = null; playBtn = null; editBtn = null; recBtn = null; statusView = null; foldBtn = null; scrollView = null
        onBarRemoved()
    }

    /** 다른 두두 앱이 [OtherBar] 가 없는 예전 버전이면 그 앱의 바가 위에 남음 → 알려 줌 (다른 앱의 창은 여기서 못 닫음) */
    fun warnOtherBar() {
        val on = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains("com.devdooooo.${App.otherId}/") == true
        DLog.i("플로팅 바: ${App.hunt} 창 ${barViews.size}개 (동작 중 $compact) · ${App.otherHunt} 접근성 ${if (on) "켜짐" else "꺼짐"}")
        if (on && !other.otherSupports()) Notice.show(this, "위에 바가 남아 있으면 ${App.otherHunt} 앱의 바예요. ${App.otherHunt} 앱도 업데이트하면 하나만 보여요", long = true)
    }

    fun resetOverlay() {
        Prefs(this).apply { overlayX = 0; overlayY = 0 }
        front.onReset()
        hideOverlay(); showOverlay()
    }

    /** 플로팅 바·로그 잠깐 숨기기/보이기 — 왼쪽 아래 무게 게이지·경험치 숫자를 읽을 때 가리지 않게 (로그가 게임 화면에 조금 걸침) */
    fun setBarHidden(hide: Boolean) {
        barHidden = hide
        h.post { applyVisible() }
    }

    /** 숨길지 보일지 다시 정함 (접힘 상태 포함) */
    internal fun applyVisible() {
        bar?.visibility = if (hideNow) View.INVISIBLE else View.VISIBLE
        if (front.hidesBar) clearFound()
        applyFold()
        live.sync()
    }

    /** 상태에 맞는 바로 바꾸고, 위치 편집 중이면 노란 배경 */
    open fun refreshPlay() {
        val run = hunter.running
        other.onTick()
        // 시작 → 왼쪽 아래 작은 바, 종료·스스로 멈춤 → 예전 바가 원래 자리로
        if (bar != null && run != compact) { removeBar(); showOverlay(); return }
        recBtn?.visibility = if (Prefs(this).admin || Recorder.on) View.VISIBLE else View.GONE
        editBtn?.background = if (editor.isOpen) GradientDrawable().apply {
            setColor(0x66FFD43B); cornerRadius = 14 * resources.displayMetrics.density
        } else null
    }

    /** 바가 지금 화면에서 차지하는 영역 (위치 편집 패널이 피하려고 씀) */
    fun barBottom(): Int {
        val v = bar ?: return 0
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        return loc[1] + v.height
    }
}

/** 실행 / 정지 / 종료 — 앱 화면, 플로팅 바, 볼륨키, 알림에서 공통으로 사용 */
object Controller {
    @Volatile private var checkedAt = 0L

    fun start(ctx: Context): Boolean {
        if (RecentExit.closed) return false
        // 인증 서버 확인 (네트워크라 백그라운드에서 → 끝나면 다시 start). 1분 안에 확인했으면 건너뜀
        if (android.os.SystemClock.uptimeMillis() - checkedAt > 60_000) {
            Notice.show(ctx, "인증 확인 중…")
            Thread {
                License.checkOnline(ctx, force = true)
                checkedAt = android.os.SystemClock.uptimeMillis()
                android.os.Handler(android.os.Looper.getMainLooper()).post { start(ctx) }
            }.start()
            return false
        }
        val svc = TapService.instance
        if (svc?.purpleKeys?.running == true) return false
        if (svc == null) {
            Notice.show(ctx, "먼저 접근성에서 ${App.titleObj} 켜 주세요")
            return false
        }
        val p = Prefs(ctx)
        if (!License.canRun(ctx)) {
            Notice.show(ctx, License.statusText(ctx), long = true)
            ctx.startActivity(Intent(ctx, LicenseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val miss = p.missing()
        if (miss.isNotEmpty()) {
            Notice.show(ctx, "먼저 정해 주세요: " + miss.joinToString(", "), long = true)
            return false
        }
        ScreenShape.log(ctx, "사냥 시작")
        if (!Util.isLandscape(ctx)) {
            Notice.show(ctx, "퍼플 게임 화면(가로)에서 실행해 주세요")
            return false
        }
        // 와이파이는 선택 (Doo 12/29): 묻지 않고 바로 시작하고, 나중에 원인을 찾을 수 있게 기록만 남김
        DLog.i("📶 와이파이 ${if (Net.onWifi(ctx)) "연결됨" else "아님"}")
        CaptureService.endIfBroken(ctx)
        // 화면 캡처가 없으면 녹화 허용 창 → 허용되면 자동 시작
        if (!CaptureService.active) {
            CaptureService.startAfterReady = true
            ctx.startActivity(Intent(ctx, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        svc.editor.close()
        Notice.clear()   // 떠 있는 종료 토스트가 ATS 아이콘을 가린 채로 시작하지 않게
        p.running = true
        svc.hunter.start()
        svc.refreshPlay()
        OtherBar.use(ctx)
        svc.showOverlay()   // [끄기]로 바를 닫아 둔 채 앱에서 시작해도 왼쪽 아래 바가 열리게
        svc.warnOtherBar()
        Notice.show(ctx, "${App.hunt} 시작")
        return true
    }

    /** 정지: 사냥 진행만 멈춤 (화면 캡처는 유지 → 다시 ▶ 누를 때 녹화 허용 안 물어봄) */
    fun pause(ctx: Context) {
        Prefs(ctx).running = false
        TapService.instance?.hunter?.stop()
        TapService.instance?.refreshPlay()
    }

    /** 완전 종료: 캡처 끄고 플로팅 바도 닫기 */
    fun exit(ctx: Context) {
        pause(ctx)
        CaptureService.end(ctx, "종료 누름")
        TapService.instance?.hideOverlay()
    }
}
