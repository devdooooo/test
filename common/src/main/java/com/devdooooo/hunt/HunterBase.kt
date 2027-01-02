package com.devdooooo.hunt

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 사냥을 멈춰야 하는 상황 (msg = 사용자에게 보여줄 이유).
 * fatal = 다시 시도해도 소용없음 (사망·연결 끊김) → 바로 멈추고 알림
 */
class Stop(val msg: String, val done: Boolean = false, val fatal: Boolean = false) : Exception(msg)

/** 누르면 커서만 옮겨지는 채팅 기록 자리 (기준 좌표). PC판의 채팅 자리와 같은 곳 */
internal const val CHAT_X = 1393f
internal const val CHAT_Y = 1005f

/** 오렌 설벽에서 맞아서 피신해야 함 */
class Danger(val hp: Int, val before: Int = hp) : Exception("HP $hp%")

/**
 * 두 앱의 사냥 진행이 같이 쓰는 부분: 화면 확인·기다리기, 상점(비우스) 개수 입력.
 * 사냥 순서는 앱 폴더의 Hunter.kt 에 있음.
 */
abstract class HunterBase(protected val svc: TapService) {
    /** 기다리기 (그동안 사망·끊김·피격을 확인하고, 퍼플을 벗어나 있으면 멈춤) */
    protected abstract suspend fun pause(ms: Long)
    /** 상점 개수 입력 결과를 기록 */
    protected abstract fun noteQty(failed: Boolean, msg: String)
    /** 비우스에서 산 것을 기록 */
    protected abstract fun noteBuy(msg: String)
    /** 실패를 기록. [crops] = 못 읽은 숫자 부분 (실시간 로그 전송에 같이 보냄) */
    protected abstract fun noteFail(msg: String, crops: List<android.graphics.Bitmap> = emptyList())
    /** 비우스 대화창(Buy·Sell)을 엶 */
    protected abstract suspend fun openBiusTalk(): Boolean
    /** 이미지가 나올 때까지 기다렸다가 누름 */
    protected abstract suspend fun tapTpl(name: String, timeout: Long, after: Long = 600, double: Boolean = false): Boolean
    protected abstract suspend fun closeWindows()

    var turn = 0; protected set
    var status = "대기"; private set
    protected var keys: Map<Key, Hit> = emptyMap()
    protected val p get() = Prefs(svc)
    protected fun realNow() = SystemClock.uptimeMillis()

    protected val normalStay = NormalStay()
    protected val buyNormalGuard = BuyNormalGuard(
        clock = { SystemClock.elapsedRealtime() },
        resetNormal = {
            normalStay.reset()
            strayNormal.reset()
        }
    )
    protected open val stopOnBiusFailures = false
    private val biusFailures = BiusFailures()
    private var townReturn: LeftNormal? = null
    protected val check = RoundCheck()
    private var debugActive = false
    private var debugRecording = false
    private var debugRecordAt = 0L
    private var debugRecordStartedAt = 0L
    private var debugRecordDetail = ""
    private var debugHuntAt: Long? = null
    private var debugHuntDone = 0L
    private var debugTele: Pair<Boolean?, String>? = null
    private var debugTeleAt = 0L
    private var debugTeleCompare: (() -> Boolean?)? = null
    private val debugSouls = mutableListOf<Pair<Long, Int>>()

    protected fun mark(func: Func, ok: Boolean?, detail: String = "") {
        if (!debugActive || !p.debugNow) return
        check.note(func, ok, detail)
        val label = when (ok) {
            true -> Mark.OK.label
            false -> Mark.FAIL.label
            null -> Mark.UNSURE.label
        }
        val suffix = if (detail.isBlank()) "" else " · $detail"
        DLog.i("  [점검] ${func.label} $label$suffix")
    }

    protected suspend fun debugRoundStart() {
        if (debugActive || !p.debugNow) return
        check.reset()
        debugActive = true
        debugRecording = false
        debugRecordAt = 0L
        debugRecordStartedAt = 0L
        debugRecordDetail = ""
        debugTeleCompare = null
        debugHuntAt = null
        debugHuntDone = 0L
        debugTele = null
        debugSouls.clear()
        try {
            if (Recorder.armed) {
                debugRecordDetail = "사용자 녹화 유지"
                return
            }
            val until = realNow() + 3000L
            while (Recorder.on && !Recorder.armed && realNow() < until) {
                delay(minOf(100L, (until - realNow()).coerceAtLeast(1L)))
            }
            currentCoroutineContext().ensureActive()
            when {
                Recorder.armed -> debugRecordDetail = "사용자 녹화 유지"
                Recorder.on -> debugRecordDetail = "이전 녹화 종료 대기 초과"
                svc.filesDir.usableSpace < 3L * 1024 * 1024 * 1024 ->
                    debugRecordDetail = "저장 공간 3GB 미만 · 녹화 건너뜀"
                !p.debugNow -> debugRecordDetail = "디버그 모드 꺼짐"
                else -> {
                    debugRecordAt = System.currentTimeMillis()
                    Recorder.start(svc)
                    debugRecordStartedAt = Recorder.startedAt
                    debugRecording = true
                    DLog.i("  [점검] ${turn + 1}판 녹화 시작")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            debugRecordDetail = "녹화 시작 실패 · ${e.message.orEmpty()}"
        } finally {
            if (debugRecordDetail.isNotBlank()) {
                DLog.i("  [점검] $debugRecordDetail")
            }
        }
    }

    protected fun debugHuntStart() {
        if (debugActive && debugHuntAt == null) debugHuntAt = realNow()
    }

    protected fun debugHuntEnd() {
        debugTelePendingEnd()
        val start = debugHuntAt ?: return
        debugHuntDone += (realNow() - start).coerceAtLeast(0L)
        debugHuntAt = null
        debugSoulRead(null, finish = true)
        debugTeleEnd()
    }

    protected fun debugSoulPressed(mp: Int, at: Long) {
        if (!debugActive || !p.debugNow) return
        debugSouls.add(at to mp)
    }

    protected fun debugSoulRead(mp: Int?, finish: Boolean = false) {
        if (debugSouls.isEmpty()) return
        val time = realNow()
        val iter = debugSouls.iterator()
        while (iter.hasNext()) {
            val (at, before) = iter.next()
            val elapsed = time - at
            if (elapsed in 0L..6000L && before in 0..100 &&
                mp != null && mp in 0..100 && mp >= before + 5
            ) {
                mark(Func.SOUL, true, "MP $before% → $mp%")
                iter.remove()
            } else if (finish || elapsed > 6000L) {
                mark(Func.SOUL, null, "MP $before% · 6초 안에 증가 확인 못 함")
                iter.remove()
            }
        }
    }

    protected suspend fun debugPressTele(act: suspend () -> Boolean): Boolean {
        if (!p.debugNow || !debugActive) return act()
        val before = Vision.scene()
        if (!act()) return false
        debugTelePendingEnd()
        debugTeleAt = realNow()
        debugTeleCompare = {
            val after = Vision.scene()
            if (before == null || after == null) {
                null
            } else {
                val same = sameness(before, after)
                when {
                    same < 0.35f -> true
                    same >= 0.7f -> false
                    else -> null
                }
            }
        }
        return true
    }

    protected fun debugTeleSeen() {
        val compare = debugTeleCompare ?: return
        if (!p.debugNow || !debugActive) {
            debugTeleCompare = null
            return
        }
        if (realNow() - debugTeleAt < 1200L) return
        debugTeleCompare = null
        mark(Func.TELE, compare(), "텔레포트 전후 화면 비교")
    }

    private fun debugTelePendingEnd() {
        if (debugTeleCompare == null) return
        debugTeleCompare = null
        mark(Func.TELE, null, "텔레포트 후 화면 확인 못 함")
    }

    protected fun debugTeleEnd() {
        val result = debugTele ?: return
        debugTele = null
        mark(Func.TELE, result.first, result.second)
    }

    protected suspend fun debugHome(action: suspend () -> Unit) {
        try {
            action()
        } catch (e: Stop) {
            if (!e.done) mark(Func.HOME, false, e.msg)
            throw e
        }
        if (!debugActive || !p.debugNow) return
        val safe = CaptureService.reading?.zone == Zone.SAFE
        mark(Func.HOME, if (safe) true else null, if (safe) "안전존" else "안전존 확인 못 함")
    }

    protected fun debugRoundEnd(turn: Int, huntMs: Long) {
        finishDebugRound(turn, huntMs, false)
    }

    protected fun debugRoundInterrupted() {
        if (!debugActive) return
        debugHuntEnd()
        finishDebugRound(turn + 1, debugHuntDone, true)
    }

    private fun finishDebugRound(number: Int, huntMs: Long, interrupted: Boolean) {
        if (!debugActive) return
        debugHuntEnd()
        debugActive = false
        try {
            if (interrupted && !check.hasMarks) return
            val round = check.result(number)
            val detail = listOfNotNull(
                "중간에 멈춤".takeIf { interrupted },
                debugRecordDetail.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            val recording = if (debugRecording) {
                val name = if (Recorder.on && Recorder.startedAt == debugRecordStartedAt) {
                    Recorder.currentName
                } else {
                    Recorder.lastFile?.takeIf { it.lastModified() > debugRecordAt }?.name
                }
                name ?: "파일 이름 확인 못 함"
            } else ""
            DebugRuns.add(svc, round, huntMs, recording, detail)
            DLog.i("  [점검] ${number}판 $detail\n${round.table()}")
            setStatus(round.short())
        } catch (e: Exception) {
            DLog.i("  [점검] 결과 처리 실패 · ${e.message.orEmpty()}")
        } finally {
            check.reset()
            debugSouls.clear()
            debugTele = null
            if (debugRecording && !Recorder.armed && Recorder.on &&
                Recorder.startedAt == debugRecordStartedAt
            ) {
                runCatching { Recorder.stop() }.onFailure {
                    DLog.i("  [점검] 녹화 종료 실패 · ${it.message.orEmpty()}")
                }
            }
            debugRecording = false
        }
    }

    protected val strayNormal = StrayNormal()
    protected val teleGate = TeleGate()
    protected var homing = false
    protected var searching = false
    private var normalBusy = false
    private var normalRetryAt = 0L
    private var normalMissingLogged = false
    private val townStay = TownFight()
    private var townHomeAt = -60_000L
    private var errorWait = false
    protected var normalUsedInn = false

    private val rejoinLimit = RejoinLimit()
    private var deviceSuspected = false
    private var deviceCheckedAt = -1L
    private var deviceCheckCount = 0
    private var pipRetryAt = 0L

    internal var rejoinPip: () -> android.graphics.Rect? = { svc.pipBox() }
    internal var rejoinPopup: (Boolean) -> RejoinPlan.Hit? = { RejoinEye.popup(svc, it) }
    internal var rejoinSlots: () -> org.opencv.core.Mat? = { RejoinEye.slots(svc) }
    internal var rejoinBig: (android.graphics.Rect) -> RejoinPlan.Hit? = {
        RejoinEye.big(svc, it)
    }
    internal var rejoinLook:
        suspend (org.opencv.core.Mat?, Boolean, Boolean) -> RejoinPlan.Look =
        { slots, searchList, listExpected ->
            RejoinEye.look(svc, slots, searchList, listExpected, RejoinName.get(svc))
        }
    internal var rejoinTap: (Float, Float) -> Unit = { x, y -> svc.tapPurple(x, y) }
    internal var rejoinSwipe: suspend (Float, Float, Float, Float) -> Boolean =
        { x1, y1, x2, y2 -> svc.swipePurple(x1, y1, x2, y2) }

    protected open fun afterRejoin() {}

    private fun rejoinBlocked() =
        outOfGame() || ReportActivity.covering() || !svc.canTapPurple()

    private fun requireRejoinCapture() {
        if (!CaptureService.active) {
            throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요", fatal = true)
        }
    }

    private suspend fun pressRejoin(hit: RejoinPlan.Hit): Boolean {
        currentCoroutineContext().ensureActive()
        requireRejoinCapture()
        if (rejoinBlocked()) return false
        rejoinTap(hit.x, hit.y)
        return true
    }

    private suspend fun expandPurple(): Boolean {
        if (realNow() < pipRetryAt) return false
        repeat(3) { attempt ->
            currentCoroutineContext().ensureActive()
            requireRejoinCapture()
            if (rejoinBlocked()) return false
            val box = rejoinPip() ?: return true
            val started = realNow()
            CaptureService.wantAt = started
            if (!pressRejoin(RejoinPlan.Hit(box.exactCenterX(), box.exactCenterY()))) return false
            delay(600L)
            requireRejoinCapture()
            if (rejoinBlocked()) return false
            val current = rejoinPip()
            if (current == null) {
                DLog.i("  작은 창 → 크게")
                return true
            }
            CaptureService.wantAt = realNow()
            val big = withContext(Dispatchers.Default) { rejoinBig(current) }
            if (big != null && rejoinPip() == current && pressRejoin(big)) {
                delay(600L)
                requireRejoinCapture()
                if (rejoinBlocked()) return false
                if (rejoinPip() == null) {
                    DLog.i("  작은 창 → 크게")
                    return true
                }
            }
            if (attempt < 2) delay((2_000L - (realNow() - started)).coerceAtLeast(0L))
        }
        pipRetryAt = realNow() + 10_000L
        return false
    }

    private var rejoinBefore: Report.Exp? = null
    private var sampleAt = Long.MIN_VALUE

    private suspend fun rememberCharacter() {
        val at = realNow()
        if (at < sampleAt) return
        sampleAt = at + 1_000L
        if (!p.rejoinOn || CaptureService.bmp == null) return
        sampleAt = at + if (rejoinBefore == null) 1_000L else 10_000L
        CaptureService.wantAt = at
        val value = withContext(Dispatchers.Default) {
            RejoinEye.character(svc)?.first
        }
        if (value != null && !rejoinBlocked() && rejoinPip() == null) {
            if (rejoinBefore == null) DLog.i("재접속 기준 레벨·경험치 판독 완료")
            rejoinBefore = value
        }
    }

    private suspend fun verifyCharacter(before: Report.Exp, slots: org.opencv.core.Mat?, until: Long) {
        var seq = CaptureService.seq
        var different = false
        while (realNow() < until) {
            requireRejoinCapture()
            CaptureService.wantAt = realNow()
            if (!rejoinBlocked() && rejoinPip() == null && seq != CaptureService.seq && slots != null) {
                seq = CaptureService.seq
                val match = withContext(Dispatchers.Default) {
                    val (exp, score) = RejoinEye.character(svc, slots) ?: return@withContext null
                    val same = RejoinCheck.compare(before, exp, score)
                    DLog.i("재접속 레벨·경험치 ${before.level}/${before.pct} → ${exp.level}/${exp.pct} 단축칸 $score 일치 $same")
                    same
                }
                if (match != null && realNow() < until && !rejoinBlocked() && rejoinPip() == null) {
                    if (match) return
                    // 접속 직후에는 화면이 흐릴 수 있어 제한 시간까지 다시 비교한다.
                    different = true
                }
            }
            delay(100L)
        }
        DLog.i("재접속 비교 시간 끝 · 다른 값 읽음 $different")
        RejoinCheck.requireMatch(if (different) false else null)
    }

    protected suspend fun checkOtherDevice() {
        if (outOfGame() || ReportActivity.covering()) {
            deviceSuspected = false
            return
        }
        val reading = CaptureService.reading
        val suspect = reading == null || reading.hp <= 3 ||
            (CaptureService.frameAt > 0L && CaptureService.idleMs() > 3_000L)
        if (!suspect) {
            rememberCharacter()
            deviceSuspected = false
            return
        }

        val at = realNow()
        CaptureService.wantAt = at
        if (deviceSuspected && at - deviceCheckedAt < 1_000L) return
        if (!deviceSuspected) deviceCheckCount = 0
        deviceSuspected = true
        deviceCheckedAt = at
        requireRejoinCapture()
        if (rejoinBlocked()) return

        if (rejoinPip() != null) {
            if (!expandPurple()) return
            delay(500L)
            if (rejoinBlocked() || rejoinPip() != null) return
        }

        if (CaptureService.bmp == null) return
        deviceCheckCount = (deviceCheckCount + 1) % 5
        val full = deviceCheckCount == 0
        val popup = withContext(Dispatchers.Default) { rejoinPopup(full) }
        if (popup == null || rejoinBlocked() || rejoinPip() != null) return
        if (!p.rejoinOn) {
            throw Stop(
                "📱 다른 기기에서 퍼플온을 쓰고 있어서 멈췄어요. 다시 접속하려면 설정에서 재접속을 켜 주세요.",
                fatal = true
            )
        }
        svc.checkingRejoin = true
        val before = RejoinCheck.baseline(rejoinBefore)
        if (!rejoinLimit.take(realNow())) {
            throw Stop("📱 30분 안에 5번 다시 접속해서 멈췄어요.", fatal = true)
        }
        runRejoin(before)
        svc.checkingRejoin = false
    }

    private suspend fun runRejoin(before: Report.Exp) {
        val started = realNow()
        val original = status
        val plan = RejoinPlan()
        var slots: org.opencv.core.Mat? = null
        var elapsed = 0L
        var previous = started
        var blockedBefore = false
        var lastSecond = -1L
        var listExpected = false
        var cardAt = -10_000L

        try {
            noteFail("📱 다른 기기에서 퍼플온 이용 중. 1분 뒤 다시 접속합니다.")

            while (true) {
                currentCoroutineContext().ensureActive()
                requireRejoinCapture()
                val tick = realNow()
                val blocked = rejoinBlocked()
                if (!blocked && !blockedBefore) elapsed += tick - previous
                previous = tick
                blockedBefore = blocked

                if (blocked) {
                    plan.interrupted()
                    delay(500L)
                    continue
                }

                CaptureService.wantAt = tick
                val second = elapsed / 1_000L
                if (second != lastSecond) {
                    lastSecond = second
                    if (elapsed < 60_000L) {
                        setStatus("📱 다시 접속까지 ${60L - second}초")
                    } else {
                        setStatus("📱 다시 접속 중 ${maxOf(0L, 150L - second)}초 남음")
                    }
                }

                val pip = rejoinPip()
                var look = if (pip != null) {
                    RejoinPlan.Look(pip = true)
                } else {
                    withContext(Dispatchers.Default) {
                        rejoinLook(slots, elapsed >= 60_000L, listExpected)
                    }
                }

                if (rejoinBlocked()) {
                    blockedBefore = true
                    plan.interrupted()
                    delay(500L)
                    continue
                }

                if (look.popup != null && slots == null && rejoinPip() == null) {
                    val part = withContext(Dispatchers.Default) { rejoinSlots() }
                    if (rejoinPip() == null && !rejoinBlocked()) {
                        slots = part
                    } else {
                        part?.release()
                        delay(500L)
                        continue
                    }
                }

                val t = elapsed + (realNow() - tick)
                // 카드 선택 후에는 사망 화면도 게임으로 인정
                if (cardAt >= 0L && t - cardAt >= 5_000L &&
                    look.popup == null && look.use == null &&
                    look.page?.cards.isNullOrEmpty() && !look.pip
                ) {
                    val reading = CaptureService.reading
                    if (reading != null && reading.zone != Zone.UNKNOWN && reading.zoneSeen) {
                        look = look.copy(game = true, list = false)
                    }
                }
                val act = plan.next(look, t)
                currentCoroutineContext().ensureActive()
                requireRejoinCapture()

                when (act) {
                    RejoinPlan.Act.BIG -> expandPurple()
                    RejoinPlan.Act.OK -> {
                        if (slots == null) {
                            throw Stop("📱 단축칸을 읽지 못해 다시 접속하지 못했어요.", fatal = true)
                        }
                        if (rejoinPip() == null && pressRejoin(requireNotNull(look.popup))) {
                            listExpected = true
                        }
                    }
                    RejoinPlan.Act.USE -> {
                        if (rejoinPip() == null && pressRejoin(requireNotNull(look.use))) {
                            listExpected = true
                        }
                    }
                    RejoinPlan.Act.CARD -> {
                        if (rejoinPip() == null && pressRejoin(requireNotNull(plan.chosen))) {
                            cardAt = t
                            listExpected = false
                        }
                    }
                    RejoinPlan.Act.SCROLL -> {
                        if (!rejoinBlocked() && rejoinPip() == null) {
                            val screen = Util.screenSize(svc)
                            val x = screen.x * 0.5f
                            val dy = screen.y * 0.115f * plan.direction
                            val mid = screen.y * 0.54f
                            if (!rejoinSwipe(x, mid + dy, x, mid - dy)) {
                                throw Stop("목록을 넘기지 못해 멈췄어요.", fatal = true)
                            }
                            delay(350L)
                            // 목록 끝에서는 화면이 그대로라 새 캡처가 없을 수 있다. 남은 시간을 다시 써서 새 캡처를 받는다.
                            val seq = CaptureService.seq
                            val until = realNow() + 700L
                            CaptureService.wantAt = realNow()
                            val left = 150L - (elapsed + realNow() - tick) / 1_000L
                            setStatus("📱 다시 접속 중 ${maxOf(0L, left)}초 남음")
                            while (seq == CaptureService.seq && realNow() < until) delay(50L)
                        } else plan.interrupted()
                    }
                    RejoinPlan.Act.WAIT -> {
                        if (cardAt >= 0L && t - cardAt >= 8_000L && !look.game) {
                            listExpected = true
                        }
                    }
                    RejoinPlan.Act.DONE -> {
                        if (rejoinBlocked() || rejoinPip() != null) {
                            plan.interrupted()
                            delay(500L)
                            continue
                        }
                        verifyCharacter(before, slots, realNow() + 10_000L)
                        DLog.i("  📱 퍼플온 다시 접속 완료")
                        setStatus(original)
                        resetHp()
                        death.reset()
                        val old = CaptureService.reading
                        val until = realNow() + 1_500L
                        while (realNow() < until) {
                            requireRejoinCapture()
                            CaptureService.wantAt = realNow()
                            val fresh = CaptureService.reading
                            if (fresh != null && fresh !== old) break
                            delay(100L)
                        }
                        awayMs += realNow() - started
                        deviceSuspected = false
                        afterRejoin()
                        return
                    }
                    RejoinPlan.Act.FAIL -> {
                        throw Stop("📱 퍼플온에 다시 접속하지 못했어요. 화면을 확인해 주세요.", fatal = true)
                    }
                }
                delay((500L - (realNow() - tick)).coerceAtLeast(1L))
            }
        } finally {
            slots?.release()
        }
    }

    /** 귀환 직후에도 마을 안 전투존이면 한 번만 더 */
    protected suspend fun leaveTownCombat(press: suspend () -> Boolean) {
        if (now() - townHomeAt < 30_000L) return
        if (outOfGame() || ReportActivity.covering() || dying) return
        if (!townFight(CaptureService.reading)) return
        val before = normalBusy
        normalBusy = true
        try {
            pause(300)
            if (outOfGame() || ReportActivity.covering() || dying) return
            if (!townFight(CaptureService.reading)) return
            if (now() - townHomeAt < 30_000L) return
            DLog.i("  마을 안 컴뱃존 → 귀환 한 번 더")
            if (press()) {
                townHomeAt = now()
                reachedSafe()
            }
        } finally {
            townStay.reset()
            normalBusy = before
        }
    }

    /** 노멀존 귀환: 정해 둔 귀환 버튼을 저장된 자리로라도 누름 ([n]번째 시도). 자리를 모르면 false */
    protected abstract suspend fun normalHome(n: Int): Boolean
    /** 다른 앱이 앞에 있음 */
    protected abstract fun outOfGame(): Boolean
    /** 전체를 찾아도 안 보인 버튼은 저장된 자리를 씀 */
    protected open val keepSavedKeys = true

    /** 포탈 대화창. 보이는 동안은 노멀존 3초를 세지 않음 */
    protected open val dialogTpls = listOf("PORTAL_TITLE", "OPT_STEP")

    /** 노멀존에 오래 있으면 정해 둔 버튼으로 귀환 */
    protected suspend fun checkNormal(): LeftNormal? {
        if (homing || normalBusy || dying || ReportActivity.covering() || outOfGame()) {
            normalStay.reset()
            strayNormal.reset()
            townStay.reset()
            return null
        }
        val t = now()
        if (huntGuard == null && !errorWait) {
            townStay.reset()
        } else if (townStay.feed(CaptureService.reading, t) && t - townHomeAt >= 30_000L) {
            normalStay.reset()
            strayNormal.reset()
            normalBusy = true
            try {
                currentCoroutineContext().ensureActive()
                if (outOfGame() || ReportActivity.covering() || dying) return null
                if (!townFight(CaptureService.reading)) return null
                normalUsedInn = false
                if (!normalHome(0)) return null
                townHomeAt = now()
                return LeftNormal(reachedSafe(), "마을 안 컴뱃존이라 귀환을 한 번 더 눌렀어요").also {
                    townReturn = it
                }
            } finally {
                townStay.reset()
                normalBusy = false
            }
        }
        // 마을 안 전투존은 위에서 계속 확인함
        if (buyNormalGuard.active()) return null
        if (t < normalRetryAt) return null
        val reading = CaptureService.reading
        var stray = strayNormal.feed(reading, t)
        val stayed = normalStay.feed(reading, t)
        if (!stray && !stayed) return null

        for (name in dialogTpls) {
            if (find(name) != null) {
                normalStay.reset()
                strayNormal.reset()
                return null
            }
        }

        // 이미지 확인 중 존이 바뀌었을 수 있음
        if (outOfGame() || ReportActivity.covering() || dying) {
            strayNormal.reset()
            return null
        }
        val latest = CaptureService.reading
        val checkedAt = now()
        stray = strayNormal.feed(latest, checkedAt)
        val stillNormal = normalStay.feed(latest, checkedAt)
        if (!stray && !stillNormal) return null

        fun result(safe: Boolean): LeftNormal {
            if (!stray) return LeftNormal(safe)
            val why = if (safe) {
                "오렌 설벽이 아닌 노멀존이라 귀환하고 멈췄어요"
            } else {
                "오렌 설벽이 아닌 노멀존이라 귀환을 눌렀는데 도착을 확인하지 못했어요. 캐릭터 위치를 확인해 주세요"
            }
            return LeftNormal(safe, why, stop = true)
        }

        normalBusy = true
        var keepSince = false
        var pressed = false
        try {
            setStatus(if (stray) "오렌 설벽이 아닌 노멀존 → 귀환" else "노멀존 3초 → 귀환")
            repeat(2) { n ->
                currentCoroutineContext().ensureActive()
                if (outOfGame() || ReportActivity.covering() || dying) {
                    return if (stray && pressed) result(false) else null
                }
                if (CaptureService.reading?.zone == Zone.SAFE) return result(true)
                if (stray && n == 0) DLog.shot("other_normal", force = true)
                normalUsedInn = false
                if (!normalHome(n)) {
                    if (stray && pressed) return result(false)
                    if (!normalMissingLogged) {
                        DLog.i("  귀환 버튼 자리를 모름 → 0.5초 뒤 다시 확인")
                        normalMissingLogged = true
                    }
                    normalRetryAt = now() + 500
                    keepSince = true
                    return null
                }
                pressed = true
                normalMissingLogged = false
                normalRetryAt = 0L
                if (reachedSafe()) {
                    if (!normalUsedInn) leaveTownCombat { normalHome(n) }
                    return result(true)
                }
            }
            return result(false)
        } finally {
            normalBusy = false
            if (!keepSince) {
                normalStay.reset()
                strayNormal.reset()
            }
        }
    }

    /** 일반 대기 중에도 노멀존 확인 */
    protected suspend fun calmDelay(ms: Long) {
        val end = now() + ms.coerceAtLeast(0L)
        while (true) {
            val left = end - now()
            if (left <= 0L) return
            delay(minOf(250L, left))
            if (outOfGame()) normalStay.reset() else checkNormal()?.let { throw it }
        }
    }

    /** 오류 뒤 대기 중에는 귀환해도 원래 재시도 흐름을 유지 */
    protected suspend fun guardedDelay(ms: Long): Boolean {
        val end = realNow() + ms.coerceAtLeast(0L)
        val before = errorWait
        errorWait = true
        try {
            while (true) {
                val leftNormal = try {
                    if (outOfGame()) {
                        normalStay.reset()
                        strayNormal.reset()
                        townStay.reset()
                        null
                    } else checkNormal()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: LeftNormal) {
                    e
                } catch (e: Exception) {
                    DLog.i("  오류 대기 중 노멀존 확인 실패: $e")
                    null
                }
                if (leftNormal?.stop == true) {
                    svc.onHuntEnded(leftNormal.message.orEmpty(), false)
                    return true
                }
                val left = end - realNow()
                if (left <= 0L) return false
                delay(minOf(100L, left))
            }
        } finally {
            errorWait = before
            townStay.reset()
        }
    }

    /** 귀환 절차가 다른 귀환으로 끊기지 않게 함 */
    protected suspend fun <T> goingHome(block: suspend () -> T): T {
        val before = homing
        homing = true
        try {
            return block()
        } finally {
            homing = before
            normalStay.reset()
        }
    }

    /** 접근성 → 저장 자리 확인 → 필요한 경우에만 전체 찾기 */
    protected suspend fun findKeys(need: Set<Key>, optional: Set<Key>, full: Boolean) {
        if (searching) throw Stop("퍼플 버튼을 찾는 중이에요")
        searching = true
        val started = realNow()
        try {
            setStatus("퍼플 버튼 찾는 중…")
            val pr = p
            val scr = Util.screenSize(svc)
            val screen = "${scr.x}x${scr.y}"
            val saved = Key.BUTTONS.mapNotNull { k ->
                pr.keyPos(k)?.let { (fx, fy) ->
                    k to Hit(fx * scr.x, fy * scr.y, 0.0)
                }
            }.toMap()
            if (keys.isEmpty()) keys = saved

            coroutineScope {
                val task = async {
                    val named = withTimeoutOrNull(3000L) {
                        svc.purpleKeys.named()
                    }.orEmpty()
                    currentCoroutineContext().ensureActive()
                    keys = keys + named

                    if (!full) {
                        val wanted = keysToFind(need, optional, saved.keys)
                        val scale = pr.keyScale.toDouble()
                        val canCheck = pr.keyScreen == screen && scale > 0.0
                        val checked = if (canCheck) {
                            val positions = saved.filterKeys { it !in named }
                                .mapValues { (_, h) -> h.x to h.y }
                            withContext(Dispatchers.Default) {
                                val ctx = currentCoroutineContext()
                                Vision.checkKeys(svc, positions, scale) { ctx.isActive }
                            }
                        } else emptyMap()
                        currentCoroutineContext().ensureActive()
                        val verified = checked + named
                        if (wanted.all { it in verified }) {
                            keys = verified
                            keysSeen = verified.keys
                            DLog.i("  저장된 자리 그대로 → 바로 시작")
                            return@async
                        }
                    }

                    val (visual, scale) = withContext(Dispatchers.Default) {
                        val ctx = currentCoroutineContext()
                        val found = Vision.locateKeys(svc) { ctx.isActive }
                        ctx.ensureActive()
                        found to Vision.keyScale.toFloat()
                    }
                    currentCoroutineContext().ensureActive()
                    val found = visual + named
                    keysSeen = found.keys
                    if (found.isNotEmpty()) {
                        pr.saveKeyPos(found.mapValues { (_, h) ->
                            h.x / scr.x to h.y / scr.y
                        })
                        pr.keyScale = scale
                        pr.keyScreen = screen
                    } else {
                        DLog.i("  퍼플 버튼 못 찾음 → 저장된 위치 ${saved.size}개 사용")
                    }
                    keys = if (keepSavedKeys || found.isEmpty()) saved + found else found
                }

                while (!task.isCompleted) {
                    if (outOfGame()) {
                        normalStay.reset()
                        strayNormal.reset()
                    } else {
                        val e = checkNormal()
                        if (e?.stop == true) throw e
                    }
                    if (!task.isCompleted) delay(100L)
                }
                task.await()
            }
            DLog.i("  퍼플 버튼: " + keys.entries.joinToString(" ") { (k, h) ->
                "%s=%.2f@(%.0f,%.0f)".format(k.label, h.score, h.x, h.y)
            })
            DLog.i("  퍼플 버튼 찾기 ${realNow() - started}ms")
        } finally {
            searching = false
        }
    }

    /** 퍼플을 벗어나 있던 시간은 빼고 가는 시계 → 돌아왔을 때 기다리던 단계가 시간 초과로 실패하지 않음 */
    protected fun now() = realNow() - awayMs

    @Volatile protected var awayMs = 0L

    // 실시간 설정으로 HuntGuard를 다시 만들어도 소울 직후의 급감 제외 시간은 유지
    private var soulRestUntil = Long.MIN_VALUE

    private var soulDrop: SoulDrop? = null
    private var soulPass: SoulPass? = null

    protected fun noteSoulHeal() {
        soulPass?.heal(now())
    }

    protected fun cancelSoulPass() {
        soulPass = null
        soulDrop = null
        soulRestUntil = Long.MIN_VALUE
        huntGuard?.cancelSoul()
    }

    protected fun noteSoulTap(delayMs: Long? = null) {
        val t = now()
        soulDrop = huntGuard?.beginSoulDrop(t) { DLog.i(it) }
        soulPass = delayMs?.let { SoulPass(t, it) { msg -> DLog.i(msg) } }
        huntGuard?.setSoulPass(soulPass)
        soulRestUntil = t + SOUL_REST_MS
        huntGuard?.restDropUntil(soulRestUntil)
    }

    /** 상태가 바뀔 때마다 로그창 맨 위에 새 줄. [row] = 로그창에 쓸 짧은 글 (사냥 중 상태는 [liveRow]) */
    protected fun setStatus(s: String, row: String = s) {
        if (s != status) {
            // 계속 바뀌는 상태(MP·HP)는 디버그 기록에는 안 남김
            if (!s.contains("사냥 · MP") && !s.contains("MP 회복 ")) DLog.i("▶ $s")
            DLog.step(row)
        }
        status = s
        svc.onStatus()
    }

    /** 사냥 중 상태 한 줄 — 좁은 로그창에 다 보이게 짧게 */
    protected fun liveRow(r: Reading, extra: String = "") = "MP${r.mp} HP${r.hp}$extra ATS ${if (r.ats) "ON" else "OFF"}"

    // ---------- 위험하면 바로 (Doo 12/25) ----------
    /** 사냥하는 동안만 있음. pause() 가 기다리는 내내 확인해서 위험하면 [Urgent] */
    @Volatile
    var huntReady = false
        protected set

    @Volatile
    var restReady = false
        protected set

    /** 지금 사냥의 경험치·획득 개수 (실시간 리포트) */
    val huntLive = HuntLive()
    /** 이번 실행에서 끝낸 바퀴 수 (리포트를 다시 그릴 때를 알려고) */
    open val turnsDone get() = 0

    private val hpMeter = HpMeter()
    private var previousHp: Int? = null
    private var zeroAt: Long? = null
    private var zeroTrail: String? = null
    private var lastZeroShotAt: Long? = null
    private var lastGreyShotAt: Long? = null
    private var pendingHpShot: String? = null
    private var pendingHpSeq = 0L
    private var greyActive = false

    private fun requestHpShot(tag: String, at: Long) {
        val last = if (tag == "hp0") lastZeroShotAt else lastGreyShotAt
        if (last != null && at - last < 30000L) return
        pendingHpShot = tag
        pendingHpSeq = CaptureService.seq
        CaptureService.wantAt = realNow()
    }

    protected open fun reportHp(at: Long, hp: Int) {}

    private fun noteHpRead(at: Long, hp: Int, grey: Boolean?) {
        if (App.liveReport) reportHp(at, hp)
        val tag = pendingHpShot
        if (tag != null && CaptureService.seq != pendingHpSeq) {
            pendingHpShot = null
            if (tag == "hp0") lastZeroShotAt = at else lastGreyShotAt = at
            DLog.shot(tag, force = true, always = tag == "hp0")
        }

        if (grey != null && grey != greyActive) {
            greyActive = grey
            if (grey) {
                DLog.i("  HP 바가 회색으로 보임 → 회색으로 HP ${hp}% 읽음")
                requestHpShot("hpgrey", at)
            } else {
                DLog.i("  HP 바 회색 판독 끝 → HP ${hp}% 읽음")
            }
        }

        if (hp > 0) {
            zeroAt = null
            zeroTrail = null
        } else if (zeroAt == null) {
            zeroAt = at
            zeroTrail = CaptureService.hpTrail.text(at)
            if ((previousHp ?: 0) > 0) {
                DLog.i("  HP 0% 직전 5초: $zeroTrail")
                requestHpShot("hp0", at)
            }
        }
        previousHp = hp
    }

    private fun logDeathHp(reason: String, at: Long) {
        val trail = zeroTrail ?: CaptureService.hpTrail.text(zeroAt ?: at)
        DLog.i("  $reason · HP 0% 직전 5초: $trail")
    }

    private var lastFeedAt: Long? = null
    private var lastCheckAt: Long? = null
    private var lastFeedFrame = 0L
    private var countedAt = -1L
    private var fallbackReading: Reading? = null
    private var hpPaused = false
    protected var dangerSince = 0L

    protected fun resetHp() {
        CaptureService.hpFeed.clear()
        hpMeter.reset()
        lastFeedAt = null
        lastCheckAt = null
        lastFeedFrame = 0L
        countedAt = -1L
        fallbackReading = null
        huntGuard?.resetSamples()
        townStay.reset()
    }

    protected fun noteDangerTap() {
        val since = dangerSince
        if (since == 0L) return
        dangerSince = 0L
        DLog.i("  위험 → 누름: ${(now() - since).coerceAtLeast(0L)} ms")
    }

    internal var huntGuard: HuntGuard? = null
        set(value) {
            val starting = field == null && value != null
            if (starting) {
                resetHp()
                hpPaused = false
                dangerSince = 0L
            }
            value?.restDropUntil(soulRestUntil)
            value?.restoreSoulDrop(soulDrop)
            value?.setSoulPass(soulPass?.takeUnless { it.ended })
            field = value
            CaptureService.hpFast = value != null
            if (value == null) {
                resetHp()
                hpPaused = false
                svc.live.sync()
            }
        }

    protected var guardMaker: (() -> HuntGuard)? = null
    private var guardVersion = 0L

    protected fun startGuard(initial: HuntGuard, maker: () -> HuntGuard) {
        guardVersion = svc.live.version
        guardMaker = maker
        huntGuard = initial
    }

    protected fun endGuard() {
        cancelSoulPass()
        huntReady = false
        guardMaker = null
        huntGuard = null
        svc.live.sync()
    }

    protected fun checkUrgent() {
        val live = svc.live
        val version = live.version
        if (huntGuard != null && guardVersion != version) {
            guardMaker?.let { make ->
                huntGuard = make()
                guardVersion = version
            }
        }

        val guard = huntGuard
        val urgent = if (guard != null) checkHpFeed(guard) else null
        if (urgent != null) {
            dangerSince = urgent.since
            if (urgent.since != 0L) {
                DLog.i("  위험 확인: 처음 읽고 ${(now() - urgent.since).coerceAtLeast(0L)} ms")
            }
            // 귀환할 때만 닫음. 텔레포트는 사냥이 이어짐
            if (urgent.home) live.close()
            throw urgent
        }
        live.sync()
    }

    private fun seconds(ms: Long) =
        String.format(java.util.Locale.US, "%.1f", ms / 1000.0)

    private fun checkHpFeed(guard: HuntGuard): Urgent? {
        if (outOfGame() || ReportActivity.covering()) {
            resetHp()
            hpPaused = true
            return null
        }
        if (hpPaused) {
            resetHp()
            hpPaused = false
            // 가려지기 전 전체 판독을 다시 세지 않음
            fallbackReading = CaptureService.reading
            countedAt = fallbackReading?.at ?: -1L
        }

        val real = realNow()
        val previousCheck = lastCheckAt
        lastCheckAt = real
        val samples = CaptureService.hpFeed.drain(real - 1500L)
        val attack = AttackNoti.waiting(real)

        if (previousCheck != null && real - previousCheck > 1000L &&
            samples.any { it.at > previousCheck }) {
            DLog.i("⚠ 위험 확인이 ${seconds(real - previousCheck)}초 밀림 ($status)")
        }

        for (s in samples) {
            val prev = lastFeedAt
            if (prev != null && s.at <= prev) continue
            if (prev != null && s.at - prev > 1000L) {
                val screen = if (CaptureService.frameAt > lastFeedFrame) "새로 옴" else "안 옴"
                DLog.i("⚠ HP 확인이 ${seconds(s.at - prev)}초 끊김 (화면 $screen, $status)")
            }
            lastFeedAt = s.at
            lastFeedFrame = CaptureService.frameAt
            hpMeter.sample(s.at)?.let { DLog.i("  $it") }

            if (s.at > countedAt) noteHpRead(s.at, s.hp, s.grey)
            val r = CaptureService.reading ?: continue
            // 전체 판독으로 이미 센 그림은 다시 세지 않음
            if (s.at <= countedAt) continue
            countedAt = s.at
            val urgent = guard.checkHp(s.at - awayMs, s.hp, r, attack)
            if (urgent != null) return urgent
        }

        val r = CaptureService.reading ?: return null
        val last = lastFeedAt
        if (last == null || real - last > 1000L) {
            // 피드가 없는 시험과 캡처 지연 때만 전체 판독을 대신 사용
            if (r !== fallbackReading && (last == null || r.at > countedAt)) {
                fallbackReading = r
                if (r.at > countedAt) noteHpRead(r.at, r.hp, null)
                countedAt = maxOf(countedAt, r.at)
                return guard.check(now(), r, attack)
            }
        }
        // 공격 알림 때문에 같은 HP를 한 번 더 세지 않음
        return if (attack) guard.checkAttack(r) else null
    }

    /**
     * 급하게 귀환을 누른 뒤 안전존에 왔는지. [stuckMs] 가 지나도 사냥터 그대로면 기다리지 않고 false → 바로 다음 방법
     * (화면이 바뀌는 중이라 존을 못 읽으면 [ms] 까지 기다림: 이미 이동 중인데 또 누르지 않게)
     */
    protected suspend fun reachedSafe(ms: Long = 6000, stuckMs: Long = 3000): Boolean {
        CaptureService.fastUntil = realNow() + ms
        try {
            val t0 = now(); var since = 0L
            while (now() - t0 < ms) {
                val z = CaptureService.reading?.zone; val t = now()
                if (z == Zone.SAFE) { if (since == 0L) since = t; if (t - since >= 300) return true }
                else { since = 0L; if (t - t0 >= stuckMs && (z == Zone.COMBAT || z == Zone.NORMAL)) return false }
                pause(80)
            }
            return false
        } finally { CaptureService.fastUntil = 0L }
    }

    /** 마을(또는 여관방)이 1초 동안 이어서 보이는지. [ms] 안에 확인 못 하면 false */
    protected suspend fun townSeen(ms: Long = 5000): Boolean {
        val end = now() + ms
        var since = -1L
        while (now() < end) {
            CaptureService.wantAt = realNow()
            pause(200)
            if (!inTown()) since = -1L
            else if (since < 0) since = now()
            else if (now() - since >= 1000) return true
        }
        return false
    }

    // ---------- 입장 실패 ----------
    protected val entryTries = EntryTries()

    /** 입장에 실패하고 귀환한 뒤: 마을을 확인하고(안 보이면 [home]을 한 번 더) 다음에 할 일을 정함 */
    protected suspend fun entryNext(why: String, home: suspend () -> Unit): EntryNext {
        if (!townSeen()) {
            DLog.i("  입장 실패 뒤 마을이 안 보임 → 귀환 다시")
            home()
            if (!townSeen()) throw Stop("입장에 실패해서 귀환했는데 마을을 확인하지 못해 멈췄어요. 캐릭터 위치를 확인해 주세요 ($why)", fatal = true)
        }
        val next = entryTries.failed()
        if (next == EntryNext.STOP) throw Stop("입장에 3번 실패해 5분 쉬고 다시 했는데 또 3번 실패해서 마을에서 멈췄어요. $why", fatal = true)
        if (next == EntryNext.REST) noteFail("입장 3번 실패 → 마을에서 5분 쉬고 다시 시작 ($why)")
        return next
    }

    protected suspend fun waitInTown(ms: Long, what: String) {
        val end = realNow() + ms
        while (true) {
            val left = end - realNow()
            if (left <= 0) return
            val sec = (left + 999) / 1000
            setStatus("$what · " + (if (sec >= 60) "${sec / 60}분 " else "") + "${sec % 60}초 남음")
            pause(minOf(left, 1000L))
        }
    }

    // ---------- 문제로 귀환한 뒤 재개 ----------
    protected val resumeLimit = ResumeLimit()
    protected var trouble: Trouble? = null
        private set
    protected var keysSeen: Set<Key> = emptySet()
    protected var keysAtStart: Set<Key> = emptySet()
        private set

    protected fun noteTrouble(why: String, urgent: Boolean = false) {
        trouble = Trouble(why, urgent, realNow())
        DLog.i("  귀환 후 점검 예정 · $why")
    }

    protected fun clearTrouble() {
        trouble = null
    }

    protected fun resetResume() {
        rejoinBefore = null
        sampleAt = Long.MIN_VALUE
        svc.checkingRejoin = false
        clearTrouble()
        resumeLimit.clear()
    }

    protected fun inTown(r: Reading? = CaptureService.reading) =
        r != null && !townFight(r) &&
            (r.zone == Zone.SAFE || r.place?.town == true || r.place == Place.INN)

    protected fun noteStartKeys() {
        if (trouble == null) keysAtStart = keysSeen
    }

    protected fun lostKeys(need: Set<Key>) =
        need.filter { it !in keys || (it in keysAtStart && it !in keysSeen) }

    protected suspend fun resumeStart(need: Set<Key>, locate: suspend () -> Unit) {
        val t = trouble ?: return
        val end = now() + 5000
        while (!inTown() && now() < end) pause(200)
        if (!inTown()) throw Stop("마을에 도착한 것을 확인하지 못했어요")
        if (t.urgent && !p.urgentResume) {
            throw Stop("HP 위험으로 귀환하고 마을에서 멈췄어요. 다시 사냥하려면 설정에서 '비상 귀환 후 사냥 재개'를 켜 주세요", fatal = true)
        }
        // 귀환에 걸린 시간으로 제한이 풀리지 않게
        if (resumeLimit.full(t.at)) {
            throw Stop("10분 안에 2번 재개했는데 또 문제가 생겨 마을에서 멈췄어요.\n마지막 문제: ${t.why}", fatal = true)
        }
        setStatus("재개 전 점검 · 퍼플 버튼")
        locate()
        if (lostKeys(need).isNotEmpty()) {
            pause(1000)
            locate()
            val lost = lostKeys(need)
            if (lost.isNotEmpty()) throw Stop("퍼플 버튼이 안 보여요: ${lost.joinToString(", ") { it.label }}")
        }
    }

    protected suspend fun resumeCheck(block: suspend () -> Unit) {
        if (trouble == null) {
            block()
            return
        }
        try {
            block()
        } catch (e: Stop) {
            if (e.done || e.fatal || e.msg.startsWith("🔑") || !CaptureService.active || !inTown()) throw e
            throw Stop("재개 전 점검에서 멈췄어요. ${e.msg}", fatal = true)
        }
    }

    protected fun resumeDone() {
        val t = trouble ?: return
        resumeLimit.add(realNow())
        trouble = null
        DLog.i("  점검 끝 → 사냥 재개 (${t.why})")
        setStatus("점검 끝 → 사냥 재개")
    }

    /** HP가 [goal]% 이상이 될 때까지 기다림. [minutes]분이 지나면 출발하지 않고 멈춤 */
    protected suspend fun waitDepartHp(minutes: Int, goal: Int = DEPART_HP) {
        val end = now() + minutes * 60_000L
        val ready = DepartHp(goal)
        while (now() < end) {
            CaptureService.wantAt = realNow()
            val r = CaptureService.reading
            if (ready.feed(r, now())) return
            setStatus("출발 전 HP 회복 ${r?.hp ?: "?"}% / $goal%")
            pause(300)
        }
        throw Stop("HP가 ${minutes}분 안에 $goal%까지 차지 않아 출발하지 않고 멈췄어요 (HP ${CaptureService.reading?.hp ?: "?"}%)", fatal = true)
    }

    /** 지금 HP가 [goal]% 이상인지 새 화면 두 장으로 확인. 모자라거나 [ms] 안에 확인 못 하면 false */
    protected suspend fun departHpNow(goal: Int = DEPART_HP, ms: Long = 3000): Boolean {
        val ready = DepartHp(goal)
        var last: Reading? = null
        var low = 0
        val end = now() + ms
        while (now() < end) {
            CaptureService.wantAt = realNow()
            pause(150)
            val r = CaptureService.reading
            if (ready.feed(r, now())) return true
            if (r != null && r !== last && r.hp in 1 until goal && ++low >= 2) return false
            last = r
        }
        return false
    }

    // ---------- 도우미 ----------
    protected suspend fun read(): Reading {
        val end = now() + 3000
        while (now() < end) {
            CaptureService.reading?.let { return it }
            pause(200)
        }
        throw Stop("화면을 읽지 못했어요. 퍼플 게임 화면(가로)에서 실행해 주세요")
    }

    /** 지금 있는 곳의 이름 (이동을 누르기 전에 받아 두었다가 [arriveAt]에 넘김) */
    protected fun placeNow() = CaptureService.reading?.place

    /** [target] 마을에 도착할 때까지. [from] = 이동을 누르기 전의 이름. 다른 마을에 그대로면 null */
    protected suspend fun arriveAt(target: Place, from: Place?, ms: Long = 10_000): Arrival.How? {
        val a = Arrival(target, from); val end = now() + ms
        while (now() < end) {
            a.feed(CaptureService.reading, now())?.let { how ->
                if (how == Arrival.How.NAME) setStatus("${target.label} 도착") else DLog.i("  ${target.label} 도착 (이름 대신 안전존으로 확인)")
                return how
            }
            pause(150)
        }
        DLog.i("  ${target.label}에 도착하지 않음 — ${CaptureService.reading?.text()}")
        return null
    }

    /** 이름이 보이는데 [target]이 아님 → 그 마을에서만 맞는 자리를 누르면 안 됨 */
    protected fun elsewhere(target: Place) = placeNow().let { it != null && it != target }

    /** 채팅의 연노란 PC방 안내 줄 위쪽 y (기준 좌표) */
    protected suspend fun pcOnlyTops(): List<Float> = withContext(Dispatchers.Default) {
        Vision.findAll(svc, "PC_ONLY")
            .filter { Vision.isYellow(it, min = 8) }
            .map { Vision.toCanon(it.left, it.top).second }
    }

    protected suspend fun stopPcOnly(dName: String): Nothing {
        val msg = "🚫 '${dName}'은 PC방 전용 콘텐츠라서 들어갈 수 없어 멈췄어요. PC방 혜택을 확인하거나 사냥터를 '일반 · 축순'으로 바꿔 주세요"
        DLog.i(msg)
        DLog.shot("pc_only", force = true)
        throw Stop(msg, fatal = true)
    }

    /** 화면에서 그림 찾기 (시험에서 바꿔 끼움) */
    internal var seeTpl: suspend (String) -> Hit? = { name -> withContext(Dispatchers.Default) { Vision.find(svc, name) } }
    protected suspend fun find(name: String): Hit? {
        val hit = seeTpl(name)
        if (huntGuard != null) checkUrgent()
        return hit
    }

    /** 퀵슬롯 탭(F1~F3)을 누른 뒤 칸을 누르기까지 — 탭이 이미 열려 있을 때. 터치 한 번이 60ms 라 그보다 길어야 함 */
    protected val TAB_GAP = 120L

    // ---------- 퀵슬롯 개수 ----------
    internal suspend fun teleportGone(track: EmptyTeleport, r: Reading, tab: Int, slot: Int?): Boolean {
        if (slot == null || r.hp <= p.hpReturn) return track.feed(r.at, false)
        checkUrgent()
        val empty = withContext(Dispatchers.Default) {
            CaptureService.reading === r && Vision.slotTab(svc) == tab &&
                Vision.teleportStock(svc, slot).empty && CaptureService.reading === r &&
                CaptureService.frameAt == r.at
        }
        checkUrgent()
        return track.feed(r.at, empty)
    }

    internal open fun scrollStock(label: String): ScrollStock? = null

    private suspend fun readStockOnce(k: Int, stock: ScrollStock?): SlotNum {
        if (stock == null) return readSlotOnce(k)
        val result = withContext(Dispatchers.Default) { Vision.scrollStock(svc, k, stock) }
        if (huntGuard != null) checkUrgent()
        return result
    }

    protected open suspend fun readSlotOnce(k: Int): SlotNum {
        val result = withContext(Dispatchers.Default) { Vision.readSlot(svc, k) }
        if (huntGuard != null) checkUrgent()
        return result
    }

    /** 커서가 퀵슬롯 위에 있으면 물건 설명이 칸을 가림 → 채팅창을 눌러 커서를 치움 (Doo 12/29) */
    protected suspend fun clearCursor(what: String) {
        DLog.i("  $what 못 읽음 → 채팅창을 눌러 커서를 치우고 다시 확인")
        tapChat()
        CaptureService.wantAt = realNow()
        pause(400)
    }

    protected open fun tapChat() {
        val (x, y) = Vision.toDev(CHAT_X, CHAT_Y)
        svc.tap(x, y)
    }

    /** 퀵슬롯 F[k] 개수: 확실한 값이 두 번 이어서 같으면 바로, 아니면 0.5초 간격으로 4번까지 읽고 범위로 */
    protected suspend fun readSlotRange(k: Int, what: String): SlotNum.Range {
        val r = readSlotRangeOnce(k, what)
        if (r.known) return r
        clearCursor("$what 개수")
        return readSlotRangeOnce(k, what)
    }

    private suspend fun readSlotRangeOnce(k: Int, what: String): SlotNum.Range {
        // 게임 화면(HP)이 안 보이면 칸도 안 그려져 있음 (여관열쇠로 막 옮긴 직후 등, 12/22)
        val end = now() + 5000
        while ((CaptureService.reading?.hp ?: 0) <= 0 && now() < end) pause(250)
        CaptureService.wantAt = realNow(); pause(300)
        val seen = ArrayList<String>()
        val stock = scrollStock(what)
        val r = settleSlot(4, 500, { ms -> CaptureService.wantAt = realNow(); pause(ms) }) { readStockOnce(k, stock).also { seen += it.toString() } }
        DLog.i("  $what 개수 (F$k): $r (읽은 값 ${seen.joinToString(", ")})")
        return r
    }

    /** 지금 열린 탭의 여러 칸을 한 번에 읽음 ([slots] = F번호 → 이름). 칸마다 [readSlotRange] 와 같은 규칙. [first] = 처음 읽기 전에 새 화면을 기다리는 시간 */
    protected suspend fun readSlotRanges(slots: List<Pair<Int, String>>, first: Long = 300): List<SlotNum.Range> {
        if (slots.isEmpty()) return emptyList()
        val r = readSlotRangesOnce(slots, first)
        val lost = r.indices.filter { !r[it].known }
        if (lost.isEmpty()) return r
        clearCursor(lost.joinToString(", ") { slots[it].second } + " 개수")
        // 이미 읽은 칸은 그대로 두고 못 읽은 칸만 다시
        val again = readSlotRangesOnce(lost.map { slots[it] }, first)
        return r.mapIndexed { i, old -> lost.indexOf(i).let { n -> if (n >= 0) again[n] else old } }
    }

    private suspend fun readSlotRangesOnce(slots: List<Pair<Int, String>>, first: Long): List<SlotNum.Range> {
        val end = now() + 5000
        while ((CaptureService.reading?.hp ?: 0) <= 0 && now() < end) pause(250)
        CaptureService.wantAt = realNow(); pause(first)
        val stocks = slots.map { scrollStock(it.second) }
        val seen = List(slots.size) { ArrayList<SlotNum>() }
        val r = settleSlots(slots.size, 4, 500, { ms -> CaptureService.wantAt = realNow(); pause(ms) }) { i ->
            val (key, label) = slots[i]
            val value = if (label == "순간이동" || label.startsWith(Goods.TP.label)) {
                withContext(Dispatchers.Default) { Vision.teleportStock(svc, key) }.also { if (huntGuard != null) checkUrgent() }
            } else readStockOnce(key, stocks[i])
            seen[i] += value
            value
        }.mapIndexed { i, range ->
            val label = slots[i].second
            if ((label == "순간이동" || label.startsWith(Goods.TP.label)) && range.hi <= 1 &&
                seen[i].count { it.exact == range.hi } < 2
            ) SlotNum.merge(emptyList()) else range
        }
        for (i in slots.indices) DLog.i("  ${slots[i].second} 개수 (F${slots[i].first}): ${r[i]} (읽은 값 ${seen[i].joinToString(", ")})")
        return r
    }

    /** 퀵슬롯 탭 [tab]을 열고 그 탭의 칸들을 한 번에 읽음 (앱마다 탭 여는 법이 다름) */
    protected open suspend fun readTab(tab: Int, slots: List<Pair<Int, String>>): List<SlotNum.Range> = readSlotRanges(slots)

    /** 끝까지 못 읽어서 사지 않음 */
    protected fun noteUnread(what: String, r: SlotNum.Range) =
        noteFail("$what 개수를 못 읽어 이번 구매 건너뜀 ($r)", listOfNotNull(Vision.cropSlots()))

    // ---------- 텔레포트 확인 ----------
    /** [act] 로 텔레포트를 누르고 됐는지 봄. [k] = 순간이동 주문서 칸, [before] = 누르기 전 개수. 결과 = (됐는지, 지금 개수) */
    protected suspend fun teleOnce(k: Int, before: Int?, counted: Boolean, act: suspend () -> Unit): Pair<Tele, Int?> {
        val a = withContext(Dispatchers.Default) { Vision.scene() }
        act()
        CaptureService.wantAt = realNow(); pause(300)
        val b = withContext(Dispatchers.Default) { Vision.scene() }
        val same = if (a != null && b != null) sameness(a, b) else null
        var n = if (counted) readSlotOnce(k).exact else null
        // 개수가 말이 안 되면 한 번 더 읽음
        if (before != null && (n == null || n !in before - 3..before)) { CaptureService.wantAt = realNow(); pause(300); n = readSlotOnce(k).exact }
        val r = teleResult(before, n, same)
        if (debugActive && p.debugNow) {
            val ok = when (r) {
                Tele.OK -> true
                Tele.RETRY -> false
                Tele.UNKNOWN -> null
            }
            debugTele = ok to "주문서 ${before ?: "?"} → ${n ?: "?"}"
            if (r != Tele.RETRY) debugTeleEnd()
        }
        DLog.i("  텔포 확인: $r (주문서 ${before ?: "?"} → ${n ?: "?"} · 화면 비슷함 ${same?.let { "%.2f".format(it) } ?: "?"})")
        return r to n
    }

    // ---------- 사망 확인 · 리스타트 (Doo 12/23) ----------
    protected val death = DeathWatch()
    /** 안전존에서 HP 0%를 다시 읽는 시간 */
    protected open val safeZeroMs = 0L
    protected open suspend fun recheckDelay(ms: Long) = delay(ms)
    /** 이번 실행에서 HP 바를 제대로 읽은 적 있음 (위치가 틀려 늘 0 으로 읽히는 경우 사망으로 오인 방지) */
    protected var hpSeen = false
    /** 이번 실행에서 죽은 횟수 */
    protected var deaths = 0
    /** 리스타트 처리 중 → 감시를 쉼 */
    protected var dying = false

    /** 리스타트 창에서 글자로 확인한 버튼 */
    protected class Menu(val restart: Hit, val cancel: Hit)

    /** 리스타트 창. 'Restart'와 그 아래 'Cancel' 글자가 둘 다 맞을 때만 (사이의 Quit 은 게임이 꺼지므로 자리만 보고 누르지 않음) */
    protected open suspend fun findMenu(): Menu? {
        val r = find("MENU_RESTART") ?: return null
        val c = find("MENU_CANCEL") ?: return null
        return if (c.y > r.y) Menu(r, c) else null
    }

    /** HP 바(빨간 띠)가 화면 어딘가에 보임 */
    protected open suspend fun hpBarShown() = withContext(Dispatchers.Default) { Vision.findHpBar(svc) != null }

    protected open fun tapHit(h: Hit) = svc.tap(h.x, h.y)

    /** 안전존에서 새 화면으로 생존·사망을 다시 확인 */
    protected suspend fun recheckSafeZero(): Boolean {
        val oldStatus = status
        val end = now() + safeZeroMs
        var previous = CaptureService.reading
        var alive = 0
        var menus = 0
        val msg = "안전존 HP 0% → 멈추지 않고 다시 읽음"
        DLog.i(msg)
        setStatus(msg)
        fun resumeWatch(): Boolean {
            death.reset()
            setStatus(oldStatus)
            return true
        }
        try {
            while (now() < end) {
                Cuts.need(Cuts.MENU, 2 * DeathWatch.LEAD_MS)
                recheckDelay(minOf(500L, (end - now()).coerceAtLeast(1L)))
                CaptureService.wantAt = realNow()
                if (CaptureService.broken) stopBlind(CaptureService.reading)
                if (!CaptureService.active || outOfGame() || ReportActivity.covering()) return resumeWatch()
                checkOtherDevice()
                val r = CaptureService.reading ?: continue
                if (r === previous) continue
                previous = r
                if (r.zone != Zone.SAFE && r.zone != Zone.UNKNOWN) return resumeWatch()
                alive = if (r.hp > 3) alive + 1 else 0
                if (alive >= 2) {
                    DLog.i("HP ${r.hp}%로 다시 읽음 → 계속")
                    return resumeWatch()
                }
                menus = if (r.hp == 0 && !hpBarShown() && findMenu() != null) menus + 1 else 0
                if (menus >= 2) {
                    DLog.shot("dead", force = true, always = true)
                    logDeathHp("사망 확인", r.at)
                    throw Died("💀 캐릭터가 죽었어요")
                }
            }
            return false
        } finally {
            Cuts.done(Cuts.MENU)
        }
    }

    /** 감시 중에 부름. 죽었으면 Died, HP 0 인데 창이 안 뜨면 Stop, 살아 있는데 창이 열려 있으면 창만 닫음 */
    protected suspend fun checkDeath(r: Reading?) {
        if (CaptureService.broken) stopBlind(r)
        if (r == null) return
        if (r.hp >= 10) hpSeen = true
        val t = now()
        if (!hpSeen) return
        if (huntGuard == null) {
            if (r.hp == 0 && zeroAt == null) {
                zeroAt = r.at
                zeroTrail = CaptureService.hpTrail.text(r.at)
            } else if (r.hp > 0) {
                zeroAt = null
                zeroTrail = null
            }
        }
        // 창을 볼 때가 다가오면 새 화면에서 그 자리만 잘라 두게 함 (예전: 3초마다 보느라 화면 전체를 계속 복사)
        if (death.left(t, r.hp) <= DeathWatch.LEAD_MS) Cuts.need(Cuts.MENU, 2 * DeathWatch.LEAD_MS)
        if (!death.due(t, r.hp)) return
        // 채팅창이 커져 HP 바 자리가 달라졌으면 0 으로 읽혀도 살아 있음 → 창이 있어도 아무것도 누르지 않음
        val moved = r.hp == 0 && hpBarShown()
        val menu = if (moved) null else findMenu()
        Cuts.done(Cuts.MENU)
        val stale = CaptureService.frameAt > 0 && realNow() - CaptureService.frameAt > 3000
        when (death.feed(t, r.hp, r.mp, menu != null, r.zone != Zone.UNKNOWN && !(stale && r.mp == 0))) {
            DeathWatch.Act.NONE -> {}
            DeathWatch.Act.DEAD -> {
                DLog.shot("dead", force = true, always = true)
                logDeathHp("사망 확인", r.at)
                throw Died("💀 캐릭터가 죽었어요")
            }
            DeathWatch.Act.CLOSE -> if (menu != null) { DLog.i("  HP ${r.hp}%인데 리스타트 창이 열려 있음 → 창만 닫음"); tapHit(menu.cancel) }
            DeathWatch.Act.NO_WINDOW -> {
                logDeathHp("리스타트 창 없음", r.at)
                DLog.shot("dead", force = true, always = true)
                if (moved) throw Stop("HP 바 위치가 달라져 HP를 못 읽어요. 게임 채팅창을 원래 크기로 줄여 주세요", fatal = true)
                if (r.zone == Zone.SAFE && safeZeroMs > 0 && recheckSafeZero()) return
                if (r.zone != Zone.SAFE) {
                    setStatus("HP 0% · 리스타트 창 없음 → 귀환 누름")
                    val pressed = try {
                        pressBlindHome(once = true)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DLog.i("  귀환을 못 누름: ${e.message}")
                        emptyList()
                    }
                    val result = if (pressed.isEmpty()) {
                        "⚠ 귀환을 못 눌렀어요. 캐릭터가 사냥터에 있을 수 있으니 바로 확인해 주세요"
                    } else {
                        "누른 버튼: ${pressed.joinToString(", ")}. 도착은 확인하지 못했으니 캐릭터 위치를 확인해 주세요"
                    }
                    throw Stop("HP가 0%인데 리스타트 창이 없어 멈췄어요.\n$result", fatal = true)
                }
                throw Stop("💀 HP가 0인데 리스타트 창이 안 보여서 멈췄어요. 게임 화면을 확인해 주세요", fatal = true)
            }
        }
    }

    /**
     * 마을에서 버프창에 경험치 복구 표시가 두 번 연속 보이면 사냥 안 가고 멈춤 (Doo 12/23).
     * 잘못 멈추지 않게 2번 확인. 아덴 성당 복구 로직은 나중에 추가.
     */
    protected suspend fun checkExpRecover(where: String) {
        if (!withContext(Dispatchers.Default) { ExpRecover.detect(svc) }) return
        delay(500)
        if (!withContext(Dispatchers.Default) { ExpRecover.detect(svc) }) return
        DLog.i("  경험치 복구 표시 2번 확인 (${ExpRecover.last}) → 정지")
        noteFail("경험치 복구 필요 · 정지 ($where)")
        throw Stop("🧪 경험치 복구가 필요해요 (버프창에 빨간 표시가 떴어요). 아덴 성당에서 복구한 뒤 다시 시작해 주세요", fatal = true)
    }

    /** 마을에서 마지막으로 읽은 경험치 */
    protected var expTown: Report.Exp? = null
    /** 이번 사냥을 시작할 때 읽은 경험치 */
    protected open val expHunt: Report.Exp? get() = null
    protected open suspend fun readExpStable(): Report.Exp? = readExpVoted()

    /** 마을에서 읽은 경험치 [now]가 줄었으면 한 번 더 읽어 확인하고 멈춤 */
    protected suspend fun checkExpLoss(now: Report.Exp, died: Boolean) {
        val last = expTown
        val start = expHunt
        if (ExpLoss.lost(last, start, now, died)) {
            val again = readExpStable()
            if (again != null && ExpLoss.lost(last, start, again, died)) {
                val from = start ?: last
                noteFail("경험치 손실 확인 · 정지 (${from?.text()} → ${again.text()})")
                throw Stop("🧪 경험치가 줄었어요 (${from?.text()} → ${again.text()}). 마을에서 멈췄어요. 아덴 성당에서 복구할 수 있는지 확인해 주세요", fatal = true)
            }
            return
        }
        expTown = now
    }

    protected open val homeWaitMs = 4000L
    /** 누를 수 있으면 누르고 true (버튼을 안 정했거나 화면이 잠겨 터치가 안 되면 false) */
    protected open suspend fun pressHome(s: Spot) = p.key(s) != Key.NONE && svc.canTapNow() && svc.hunter.press(s, 0)

    /** 화면을 못 볼 때, 정해 둔 귀환 버튼으로 못 돌아갔을 경우의 앱별 대비책. 누른 버튼 이름 또는 null */
    protected open suspend fun pressHomeBlind(): String? = null

    /** 도착을 확인할 수 없을 때 귀환을 눌러 봄 */
    private suspend fun pressBlindHome(once: Boolean): List<String> {
        val pressed = ArrayList<String>()
        val wasDying = dying
        dying = true
        try {
            for (group in App.homeKeys) for (s in group) {
                val ok = try { pressHome(s) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Danger) { true }
                    catch (e: Exception) { DLog.i("  [${s.short}] 못 누름: ${e.message}"); false }
                if (ok) {
                    pressed += s.short
                    delay(homeWaitMs)
                    if (once) return pressed
                    break
                }
            }
            if (pressed.isEmpty()) pressHomeBlind()?.let {
                pressed += it
                delay(homeWaitMs)
            }
            return pressed
        } finally {
            dying = wasDying
        }
    }

    /**
     * 화면 공유가 끊겨 더는 볼 수 없음 → 사냥터에 서 있지 않게 귀환 버튼만 눌러 보고 멈춤.
     * 터치는 접근성이라 화면을 못 봐도 됨. 다만 도착했는지는 확인할 수 없음
     */
    private suspend fun stopBlind(r: Reading?): Nothing {
        DLog.i("📡 화면 공유 끊김 → 멈춤 · 마지막 판독 ${r?.text()}")
        val pressed = if (r?.zone != Zone.SAFE) {
            setStatus("📡 화면 공유가 끊김 → 귀환 누름")
            pressBlindHome(once = false)
        } else {
            emptyList()
        }
        throw Stop("📡 화면 공유가 끊겨서 멈췄어요. ▶ 를 누르면 다시 허용할 수 있어요\n" + when {
            r?.zone == Zone.SAFE -> "마지막으로 본 곳은 안전한 곳이었어요"
            pressed.isEmpty() -> "⚠ 귀환을 못 눌렀어요. 캐릭터가 사냥터에 있을 수 있으니 바로 확인해 주세요"
            else -> "누른 버튼: ${pressed.joinToString(", ")}. 도착했는지는 못 봤으니 캐릭터 위치를 확인해 주세요"
        }, fatal = true)
    }

    /**
     * 시작할 때 화면이 굳어 있으면(공유가 끊긴 채 ▶) 2번 다시 연결해 보고, 안 되면 멈춤 (Doo 12/24).
     * 예전에는 시작 전에 굳어 있던 시간까지 세서 몇 초 만에 '30초 동안 멈춰 있어요'로 꺼졌음
     */
    protected suspend fun connectScreen() {
        val tryMax = 2
        if (!CaptureService.active) return
        setStatus("화면 확인 중…")
        val first = realNow() + 1500   // 멀쩡하면 로그창이 바뀐 것만으로도 새 화면이 들어옴
        while (CaptureService.idleMs() > 2000 && realNow() < first) delay(100)
        if (CaptureService.idleMs() <= 2000) return
        DLog.i("📡 화면이 ${CaptureService.idleMs() / 1000}초 동안 멈춰 있었음 → 다시 연결")
        CaptureService.relink()
        val t0 = realNow()
        while (CaptureService.active && realNow() - t0 < 25_000) {
            delay(200)
            if (CaptureService.frameAt > t0) { DLog.i("📡 다시 연결됨"); return }
            val n = CaptureService.relinks
            if (CaptureService.broken || n > tryMax) break
            if (n > 0) setStatus("📡 화면 다시 연결 중 ($n/$tryMax)")
        }
        throw Stop(if (CaptureService.broken || !CaptureService.active) "📡 화면 공유를 2번 다시 연결했지만 안 돼서 멈췄어요. ▶ 를 누르면 다시 허용할 수 있어요"
            else "📡 화면을 2번 다시 연결했지만 그대로 멈춰 있어요. 퍼플 연결을 확인해 주세요", fatal = true)
    }

    /** Restart 를 누르고 창이 사라졌는지 확인 (3번까지). HP가 돌아와 있으면 누르지 않음 */
    protected suspend fun pressRestart(): Boolean {
        fun alive() = (CaptureService.reading?.hp ?: 0) > 3
        var pressed = false
        repeat(3) { n ->
            val menu = findMenu()
            if (menu != null) {
                if (alive() || hpBarShown()) { DLog.i("  HP가 보여서 Restart 를 누르지 않음"); return true }
                DLog.i("  Restart 누름 ${n + 1}/3 (일치 %.2f)".format(menu.restart.score))
                tapHit(menu.restart); pressed = true
            }
            val end = now() + 5000
            // 두 번 이어서 안 보여야 사라진 것
            var gone = 0
            while (now() < end) {
                pause(500)
                gone = if (findMenu() == null) gone + 1 else 0
                if (gone >= 2 && (pressed || alive())) return true
            }
        }
        return false
    }

    /** 재개하지 않을 때 Restart로 마을에 돌아온 뒤 알리고 멈출지 (끄면 누르지 않고 바로 멈춤) */
    protected open val deathToTown = false

    /** 사망 → Restart → 안전존 확인 → 알림 후 종료 */
    private suspend fun stopInTown(msg: String) {
        noteFail("$msg → 마을에서 종료 (${deaths}번째)")
        dying = true
        try {
            setStatus("💀 사망 → 마을로 돌아가는 중")
            var town = false
            if (pressRestart()) {
                val end = now() + 30_000
                var last: Reading? = null
                var seen = 0
                while (now() < end && !town) {
                    CaptureService.wantAt = realNow()
                    pause(300)
                    val r = CaptureService.reading
                    if (r == null || r === last) continue
                    last = r
                    seen = if (r.hp > 0 && r.zone == Zone.SAFE && !r.townCombat) seen + 1 else 0
                    town = seen >= 2
                }
            }
            svc.onHuntEnded(if (town) "💀 캐릭터가 죽어서 마을로 돌아온 뒤 멈췄어요"
                else "💀 캐릭터가 죽어서 멈췄어요. 마을로 돌아왔는지 확인하지 못했으니 게임 화면을 확인해 주세요", false)
        } catch (e: Stop) {
            svc.onHuntEnded("💀 캐릭터가 죽어서 멈췄어요. ${e.msg}", false)
        } finally { dying = false; hpSeen = false; death.reset() }
    }

    /** 사망 처리: 리스타트 → N분 대기. 처음부터 다시 해도 되면 true */
    protected suspend fun afterDeath(msg: String): Boolean {
        deaths++
        DLog.i("$msg (${deaths}번째)")
        if (deathToTown && (deaths >= 3 || !p.deathResume)) {
            stopInTown(msg)
            return false
        }
        if (deaths >= 3) { noteFail("$msg (${deaths}번째)"); svc.onHuntEnded("💀 이번 실행에서 3번 죽어서 멈췄어요. 사냥터·설정을 확인해 주세요", false); return false }
        if (!p.deathResume) {
            noteFail("$msg → 정지 (사망 후 사냥 재개 꺼짐)")
            svc.onHuntEnded("💀 캐릭터가 죽어서 멈췄어요. 게임 화면을 확인해 주세요", false)
            return false
        }
        noteFail("$msg → 리스타트 후 ${p.deathWaitMin}분 대기 (${deaths}번째)")
        dying = true
        try {
            setStatus("💀 사망 → 리스타트")
            if (!pressRestart()) { svc.onHuntEnded("💀 Restart를 3번 눌러도 창이 닫히지 않아 멈췄어요. 게임 화면을 확인해 주세요", false); return false }
            val back = now() + 30_000
            while (now() < back && (CaptureService.reading?.hp ?: 0) < 10) pause(500)
            if ((CaptureService.reading?.hp ?: 0) < 10) DLog.i("  리스타트 후에도 HP가 안 보임 — ${CaptureService.reading?.text()}")
            // 리스타트 후 버프창에 경험치 복구 표시가 있으면 기다리지 않고 멈춤 (Doo 12/23)
            // 리스타트 직후에는 버프창이 늦게 뜰 수 있어 세 번 확인하고, 경험치 숫자도 죽기 전과 비교
            repeat(3) {
                checkExpRecover("리스타트 후")
                pause(1000)
            }
            if (expTown != null || expHunt != null) readExpStable()?.let { checkExpLoss(it, died = true) }
            // 기다리는 동안 다른 앱을 봐도 시간은 계속 감
            val end = realNow() + p.deathWaitMin.coerceIn(0, 120) * 60_000L
            while (realNow() < end) {
                if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요")
                val left = (end - realNow()) / 1000
                setStatus("💀 리스타트 후 대기 ${left / 60}분 ${left % 60}초 남음")
                delay(1000)
            }
            return true
        } catch (e: Stop) {
            svc.onHuntEnded(e.msg, e.done); return false
        } finally { dying = false; hpSeen = false; death.reset() }
    }

    // ---------- 상점 개수 입력 (비우스) ----------
    protected val POLL = 150L

    /**
     * 행동 → 화면 확인. [timeout] 안에 [ok]가 맞으면 바로 true (기다리지 않고 진행).
     * 안 맞으면 행동을 다시 (최대 [tries]번). 그래도 안 되면 로그·화면 저장 후 false → 부른 쪽에서 건너뛰거나 멈춤
     */
    protected suspend fun actUntil(what: String, timeout: Long, tries: Int = 3, act: suspend (Int) -> Unit, ok: suspend () -> Boolean): Boolean {
        for (n in 1..tries) {
            act(n)
            val end = now() + timeout
            while (true) { if (ok()) return true; if (now() >= end) break; pause(POLL) }
            DLog.i("  $what — ${timeout}ms 안에 화면 확인 안 됨 ($n/$tries)")
        }
        DLog.shot("noconfirm")
        return false
    }

    /**
     * 개수 칸 '0'을 가운데로 누르면 커서가 0 앞에 가서 100 → 1000 → 999 가 됨 (Doo 확인).
     * 너무 오른쪽(기준 화면 +10px)을 누르면 ▲ 버튼이 눌려서 1이 되고 키보드가 안 뜸 (v0.30.3 녹화).
     * 그래서 먼저 물건 그림을 누름 (줄이 골라지고 '0' 뒤 커서로 키보드가 뜸 → 숫자만 + 엔터면 됨, Doo 확인).
     * 키보드가 안 뜨면 '0' 글자의 오른쪽 끝(+4px)을 눌러 봄.
     * 퍼플 입력창에 넣는 방식은 아래를 차례로 시도 (칸 숫자를 읽어서 맞을 때만 Buy):
     *  0: 백스페이스 + 숫자 + 엔터   1: 숫자만 + 엔터 (0100 = 100)
     *  2: 커서가 0 앞일 때 — 끝의 0 하나 빼고 입력 (10 + 칸의 0 = 100, 개수는 10 단위로 맞춤)
     *  3: 백스페이스 + 한 글자씩 + 엔터   4: 백스페이스 + 숫자 + 보내기 버튼
     */
    protected val QTY_MODES = listOf("백스페이스 + 숫자 + 엔터", "숫자만 + 엔터", "0 앞 커서: 끝 0 빼고 + 엔터", "백스페이스 + 한 글자씩 + 엔터", "백스페이스 + 숫자 + 보내기 버튼")

    /** 개수 칸에서 누를 자리: 칸 가운데('0')에서 오른쪽으로 기준 화면 [off]px (▲ 버튼은 22px 오른쪽, +10은 ▲가 눌림) */
    protected fun qtyTapX(cx: Float, rowH: Float, tplH: Float, off: Float = 4f) = cx + off * (rowH / tplH)

    /** 마지막으로 맞게 들어간 방식부터 */
    protected fun qtyModeOrder(): List<Int> = qtyOrder(p.qtyMode, 10)

    /**
     * 개수 칸을 눌러서 퍼플 키보드(입력칸)를 엶. '0' 오른쪽 끝을 누르고, 안 열리면 조금씩 왼쪽을 다시 누름.
     * ▲가 눌려 칸이 1 이 되면 false (부른 쪽에서 취소하고 다시)
     */
    /** 앱이 입력칸을 여는 것부터 닫는 것까지. 예외·취소·중간 return 에도 표시를 끔 */
    internal suspend inline fun <T> typing(block: () -> T): T {
        svc.front.appTyping(true)
        try { return block() } finally { svc.front.appTyping(false) }
    }

    protected suspend fun openQty(cx: Float, cy: Float, rowH: Float, tplH: Float): Boolean {
        val k = rowH / tplH
        // 앞 물건의 입력칸이 아직 남아 있으면 새로 열린 것으로 잘못 봄 → 닫힌 것부터 확인
        if (svc.editField() != null) keyboardGone()
        // 1순위: 그 줄의 물건 그림을 누름 → 줄이 골라지고 커서가 '0' 뒤로 가면서 키보드가 뜸 (Doo 녹화 152921)
        //        그림 가운데 = 개수 칸에서 왼쪽 302px, 위로 21px (기준 화면)
        for (off in listOf(Float.NaN, 4f, 1f, -2f)) {
            if (off.isNaN()) svc.tap(cx - 302f * k, cy - 21f * k) else svc.tap(qtyTapX(cx, rowH, tplH, off), cy)
            val end = now() + 1800
            while (now() < end) { if (svc.editField() != null) return true; pause(80) }   // 열린 직후 쉬는 시간은 [typeWith] 에 있음 (예전엔 두 번 쉼)
            CaptureService.wantAt = realNow(); pause(400)
            val got = withContext(Dispatchers.Default) { Vision.readShopQty(svc, cx, cy) }
            DLog.i("  ${if (off.isNaN()) "물건 그림" else "개수 칸 +${off}px"} 눌렀는데 키보드 안 뜸 (칸 ${got ?: "못 읽음"})")
            if (got != null && got != 0) { DLog.shot("qty_up", force = true); return false }   // ▲ 눌림
        }
        return false
    }

    protected suspend fun typeWith(text: String, mode: Int): Boolean {
        val end = now() + 3000
        while (svc.editField() == null) { if (now() > end) { DLog.i("  입력칸이 안 열림"); return false }; pause(150) }
        pause(200)
        DLog.i("  개수 입력 방식 $mode (${QTY_MODES[mode]})")
        // 백스페이스 = 글자 '\b' (게임 칸의 '0'을 지움)
        val full = when (mode) {
            1 -> text
            2 -> text.dropLast(1)
            else -> "\b" + text
        }
        if (mode == 3) {
            for (k in 1..full.length) { if (!svc.inputText(full.take(k))) return false; pause(180) }
        } else if (!svc.inputText(full)) return false
        // 입력칸에 글자가 보이면 바로 (예전 0.3초 고정, 안 보이면 그만큼 기다림)
        val shown = now() + 300
        do pause(60) while (now() < shown && svc.editField()?.text?.toString()?.endsWith(full.takeLast(1)) != true)
        if (mode == 4) { if (!svc.submitByButton()) svc.submitText() } else svc.submitText()
        return true
    }

    /** 비우스 구매 목록에서 개수 칸 가운데가 이 높이(기준 화면)보다 아래면 목록 끝에 잘려서 안 보임 */
    protected val BIUS_QTY_MAX_Y = 590f

    /** 보낸 뒤 키보드(입력칸)가 닫힐 때까지 (예전 0.7초 고정). 2.5초 안에 안 닫히면 직접 닫고 닫혔는지 확인 */
    protected suspend fun keyboardGone() {
        val end = now() + 2500
        while (now() < end) { if (svc.editField() == null) return; pause(POLL) }
        repeat(2) {
            svc.hideKeyboard()
            val e2 = now() + 1500
            while (now() < e2) { if (svc.editField() == null) return; pause(POLL) }
        }
        DLog.i("  키보드가 안 닫힘")
    }

    // ---------- 비우스 구매 (두 앱 공통) ----------
    /**
     * 구매 목록은 스크롤바의 같은 높이를 한 번 누르면 늘 같은 화면이 나옴 → 끌어서 넘기지 않음 (끌면 관성으로 지나침, Doo 12/23).
     * [barY] = 스크롤바에서 누를 높이 (기준 화면). 녹화에서 252·271 은 둘 다 POTION, 553·555 는 SCROLL 화면이 나왔음
     */
    protected enum class BiusPage(val label: String, val barY: Float) {
        /** 편지지 · 혈맹 편지지 · 숫돌 · 펫 호루라기 · 체력 회복제 · 고급 · 강력 */
        POTION("물약·숫돌", 262f),
        /** 귀환 · 혈맹 귀환 · 변신 · 확인 · 순간이동 · 저주 풀기 · 부활 (목록 맨 끝) */
        SCROLL("주문서", 554f),
        TOP("맨 위", 75f)
    }

    /** 비우스 물건: 줄 이미지 · 개수 칸 위치 비율 · 이름 · 나오는 화면 */
    protected enum class Goods(val tpl: String, val qx: Float, val qy: Float, val label: String, val page: BiusPage, val thr: Double? = null) {
        MEAT("ROW_MEAT", 349f / 63f, 66f / 34f, "고기", BiusPage.TOP, 0.88),
        /** 뚱빨 = '체력 회복제' (Doo). 이미지에 빨간 물약 그림이 들어 있어 아래 '고급'·'강력 체력 회복제'와 구분됨 */
        RED("ROW_RED", 334f / 162f, 52f / 32f, "체력 회복제", BiusPage.POTION),
        WHET("ROW_WHET", 278f / 100f, 51f / 29f, "숫돌", BiusPage.POTION),
        TP("ROW_TP", 263f / 172f, 50f / 29f, "순간이동 주문서", BiusPage.SCROLL),
        /** 이 화면에서 0.953 (녹화) → 기준 0.95 는 아슬아슬해 0.92. '혈맹 귀환' 줄(0.91)은 [biusRow]가 자리로 거르고 '변신'은 0.87 */
        RET("ROW_RET", 278f / 141f, 51f / 29f, "귀환 주문서", BiusPage.SCROLL, 0.92),
        CRET("ROW_CRET", 278f / 197f, 51f / 29f, "혈맹 귀환 주문서", BiusPage.SCROLL)
    }

    /** 살 물건: 채울 개수([keep], null = 정해진 만큼만) · 지금 개수 · 살 개수. [tab]·[slot] = 산 뒤 개수를 다시 읽을 퀵슬롯 자리 (slot null = 확인 안 함) */
    protected class BiusItem(val keep: Int?, val goods: Goods, val have: Int?, val need: Int, val tab: Int = 1, val slot: Int? = null) {
        val modes = QtyTry()
        var actual = 0
        var box: QtyBox? = null
        var price: Int? = null
        /** Buy 를 눌렀음 → 다시 사지 않고, 퀵슬롯 개수로 확인함 */
        var pressed = false
        var confirmed = false
    }

    protected fun checkBiusArrivalFailure(items: List<BiusItem>) {
        items.firstOrNull { it.have == 0 }?.let {
            throw Stop("${it.goods.label} 0개 · 비우스 이동 실패로 마을에서 멈췄어요", fatal = true)
        }
    }

    /** 한 번 사 본 결과: OK = 삼, RETRY = 사지 않음 (창을 닫고 처음부터 다시), UNSURE = Buy 는 눌렀는데 결과를 모름 (또 사면 안 됨) */
    protected enum class Bought { OK, RETRY, UNSURE }

    /** OK = 맞게 들어감, NOROW = 목록에 그 줄이 없음, BAD = 못 넣었거나 칸이 틀림·안 읽힘 (사면 안 됨) */
    private enum class RowRes { OK, NOROW, BAD }

    /**
     * 지금 화면에서 그 줄. 이름이 목록의 이름 자리에 있는 것만 (= 거기서 잰 개수 칸이 늘 기준 화면 x 812).
     *  - 물건을 누르면 바로 아래 줄을 덮는 설명창에도 같은 이름이 나옴: 70px 왼쪽 · 77px 아래 → '줄이 움직임'으로 잘못 봄 (12/22 턴사냥 기록 652→777)
     *  - '귀환 주문서'가 '혈맹 귀환 주문서' 안에서도 잡힘: 56px 오른쪽
     */
    private suspend fun biusRow(g: Goods): Hit? = withContext(Dispatchers.Default) { Vision.findAll(svc, g.tpl, g.thr) }
        .filter { h -> kotlin.math.abs(Vision.toCanon(h.left + g.qx * h.w, h.top).first - BIUS_QTY_X) <= 15f }.maxByOrNull { h -> h.score }

    /** 구매 목록 개수 칸 가운데 x · 스크롤바 x (기준 화면) */
    private val BIUS_QTY_X = 812f
    protected val BIUS_BAR_X = 875f

    /**
     * 그 줄의 개수 칸까지 목록 안에 다 보이는지. 목록 맨 아래(기준 화면 602)에 걸친 줄은 이름만 보이고 개수 칸이 잘려서
     * 숫자를 못 읽고, 누르면 게임이 목록을 저절로 넘겨 줄이 움직임 (v0.40.0 리포트: 순간이동 주문서 칸이 606~608)
     */
    private fun qtyVisible(g: Goods, row: Hit) = Vision.toCanon(row.left, row.top + g.qy * row.h).second <= BIUS_QTY_MAX_Y

    /** 그 줄이 같은 자리에 두 번 이어서 보이면 (= 목록이 멈춤) 그 자리. [ms] 안에 안 보이면 null */
    private suspend fun stableRow(g: Goods, ms: Long): Hit? {
        val end = now() + ms
        var prev: Hit? = null
        while (true) {
            CaptureService.wantAt = realNow(); pause(200)
            val h = biusRow(g)?.takeIf { qtyVisible(g, it) }
            val before = prev
            if (h != null && before != null && kotlin.math.abs(h.top - before.top) < 4 && kotlin.math.abs(h.left - before.left) < 4) return h
            prev = h
            if (now() >= end) return null
        }
    }

    /** 물건이 나오는 화면으로: 스크롤바의 기억한 자리를 한 번 누르고 이름 확인. 안 보이면 한 번만 더 누름 */
    private suspend fun showRow(g: Goods): Hit? {
        // 이미 그 화면이면 그대로. 줄이 안 보이면 바로 누름 (같은 자리는 여러 번 눌러도 같은 화면)
        CaptureService.wantAt = realNow(); pause(100)
        if (biusRow(g) != null) stableRow(g, 300)?.let { return it }
        for (n in 1..2) {
            setStatus("${g.label} · 목록 이동")
            val (x, y) = Vision.toDev(BIUS_BAR_X, g.page.barY)
            svc.tap(x, y)
            stableRow(g, 2500)?.let { return it }
            DLog.i("  스크롤바 ${g.page.label} 자리를 눌렀는데 ${g.label} 줄이 안 보임 ($n/2) — ${Vision.last[g.tpl]}")
        }
        return null
    }

    /** 그 줄의 한 개 값. 두 번 같게 읽힌 것만 */
    protected suspend fun readPrice(x: Float, y: Float): Int? =
        readTwiceSame(4, 200, { ms -> CaptureService.wantAt = realNow(); pause(ms) }) { withContext(Dispatchers.Default) { Vision.readUnitPrice(svc, x, y) } }.value

    /**
     * 지금 들어가 있는 개수. 목록을 새로 열어 한 물건만 넣으므로 Total ÷ 한 개 값 = 개수 (칸 숫자보다 정확함).
     * Total 이나 값을 못 읽으면 칸 숫자. [expect]개로 보이면 바로 끝냄
     */
    private suspend fun readCount(x: Float, y: Float, price: Int?, expect: Int, what: String, trustCell: Boolean = false): QtyRead {
        var total: Int? = null
        if (price != null && price > 0) {
            var same = 0
            for (i in 0 until 8) {
                CaptureService.wantAt = realNow(); pause(if (i == 0) 500 else 250)   // [시간 필요] 게임이 칸과 Total 을 고치는 시간
                val t = withContext(Dispatchers.Default) { Vision.readBuyTotal(svc) } ?: continue
                same = if (t == total) same + 1 else 0
                total = t
                if (t == price * expect || same >= 3) break
            }
        }
        val cell = readTwiceSame(5, 260, { ms -> CaptureService.wantAt = realNow(); pause(ms) }) { withContext(Dispatchers.Default) { Vision.readShopQty(svc, x, y) } }
        val r0 = qtyFromTotal(total, price, if (cell.sure) cell.value else null)
        val r = if (r0.n == null && trustCell && cell.sure) QtyRead(cell.value, false) else r0
        DLog.i("  $what 개수 확인: ${r.n ?: "모름"}개 (원하는 값 $expect · Total ${total ?: "못 읽음"} ÷ ${price ?: "값 못 읽음"} · 칸 ${cell.seen.joinToString(",") { it?.toString() ?: "?" }})")
        return r
    }

    /**
     * 보낸 뒤 빠른 확인: Total 과 칸이 둘 다 [want]로 0.2초 넘게 두 번 보이면 바로 true (녹화: 보낸 뒤 0.3초면 바뀜, 예전엔 늘 3초).
     * Total 은 키보드에 가리는 자리라 보이면 키보드도 닫힌 것. [ms] 안에 안 되면 false → 예전 방식으로 확인
     */
    private suspend fun quickCount(x: Float, y: Float, price: Int?, want: Int, what: String, ms: Long = 2500): Boolean {
        if (price == null || price <= 0) return false
        val ok = QuickQty(price, want); val from = now()
        while (now() < from + ms) {
            nextFrame(CaptureService.seq, 200)
            val t = now()
            val (total, cell) = withContext(Dispatchers.Default) { Vision.readBuyTotal(svc).let { v -> v to if (v == price * want) Vision.readShopQty(svc, x, y) else null } }
            if (ok.feed(t, total, cell)) { DLog.i("  $what 개수 확인: ${want}개 (Total $total ÷ $price · 칸 $cell · 두 번 같음 · ${now() - from}ms)"); return true }
        }
        DLog.i("  $what 빠른 확인 안 됨 (${ms}ms) → 천천히 다시 읽음")
        return false
    }

    /** 창을 다시 열어도 이미 틀린 방식과 개수를 기억 */
    protected class QtyTry {
        val tried = mutableSetOf<Int>()
        var last: Int? = null
        var tenfold = false
        var actual = 0
        var acceptedMode: Int? = null

        fun reset() {
            tried.clear()
            last = null
            tenfold = false
            actual = 0
            acceptedMode = null
        }
    }

    /** 구매 목록의 개수 칸: 칸 가운데와 줄 크기. 누르면서 목록이 넘어가면 자리가 바뀜 */
    protected class QtyBox(var x: Float, var y: Float, val rowH: Float, val tplH: Float)

    /**
     * 구매 목록에서 한 줄의 개수를 [want]로 한 번 입력하고 확인. 틀리면 그 자리에서 고치지 않고 null
     * → 부른 쪽이 창을 닫고 처음부터 다시 (Doo 12/23 "그자리에서고치기힘들어").
     * [opened] = 입력칸이 열린 뒤 줄 자리 확인 (false = 그만). [trustCell] = Total 로 확인이 안 되면 칸 숫자를 믿음.
     * [partial] = 개인 상점: 파는 사람이 가진 것이 모자라면 그만큼만 (qtyAccepted)
     */
    protected suspend fun fillQty(
        label: String,
        want: Int,
        box: QtyBox,
        price: Int?,
        tries: QtyTry,
        trustCell: Boolean = false,
        partial: Boolean = false,
        max: Int = BIUS_MAX,
        opened: suspend () -> Boolean = { true }
    ): QtyRead? {
        val mode = qtyOrder(p.qtyMode, want, max, partial, tries.tenfold, tries.tried)
            .firstOrNull() ?: return null
        val target = qtyTarget(want, mode, max, partial) ?: return null
        tries.actual = 0
        tries.acceptedMode = null
        if (target != want) {
            DLog.i("  $label ${want}개 → 방식 $mode · ${target}개 입력")
        }
        buyNormalGuard.begin()
        var sent = false
        var quick = false
        typing {
            if (openQty(box.x, box.y, box.rowH, box.tplH)) {
                if (!opened()) return null
                sent = typeWith(target.toString(), mode)
            }
            // 화면으로 확인되면 키보드를 기다리거나 뒤로 가기를 누르지 않음
            quick = sent && quickCount(box.x, box.y, price, target, label)
            if (sent && !quick) keyboardGone()
            if (!quick && svc.editField() != null) { svc.hideKeyboard(); pause(400) }
        }
        if (!sent) return null
        val r = if (quick) QtyRead(target, true)
            else readCount(box.x, box.y, price, target, label, trustCell)
        if (qtyAccepted(target, r.n, tries.last, partial)) {
            tries.actual = r.n ?: return null
            tries.acceptedMode = mode
            if (r.n == target && p.qtyMode != mode) {
                p.qtyMode = mode
                noteQty(false, "개수 입력 방식 변경: ${QTY_MODES[mode]}")
            }
            return r
        }
        // 못 읽은 값은 입력 방식이 틀렸다는 근거가 아님
        if (r.n != null) {
            tries.last = r.n
            tries.tried += mode
            if (qtyTenfold(mode, target, r.n) && 2 !in tries.tried) {
                tries.tenfold = true
                p.qtyMode = 2
                noteQty(false, "개수가 10배로 들어감 → 0 앞 커서 방식으로 변경")
            } else if (mode == 2 || tries.tried.size >= BUY_TRIES) {
                val next = qtyOrder(p.qtyMode, want, max, partial, tries.tenfold, tries.tried)
                next.firstOrNull()?.let { p.qtyMode = it }
            }
        }
        DLog.shot("qty_wrong", force = true)
        return null
    }

    /** 구매 목록을 닫고 닫힌 것을 확인 (개수가 틀렸을 때 → 처음부터 다시) */
    protected suspend fun closeBuyList() {
        repeat(3) {
            closeWindows()
            CaptureService.wantAt = realNow(); pause(250)
            if (find("ARROW_BUY_OK") == null && find("BUY_BTN") == null) return
        }
        DLog.i("  구매 목록이 안 닫힘"); DLog.shot("buy_stillopen")
    }

    // ---------- 산 뒤 확인 ----------
    protected open val emptyAfterBuy: MutableSet<String> = HashSet()
    protected open val slotSettings: String get() = "[키설정]"

    private val stockPrefs by lazy { Prefs(svc) }

    /** 이번 시작에서 그림도 개수도 확인하지 못한 칸 */
    protected val unclearStocks = HashSet<String>()

    protected open suspend fun openSlots(tab: Int): Boolean = false
    protected open suspend fun closeSlots() {}

    protected class BoughtAsk(
        val label: String,
        val tab: Int,
        val slot: Int,
        val have: Int?,
        val paid: Boolean
    ) {
        val place get() = "F$tab 탭 F$slot"
        var state = SlotState.UNSURE
        var count: Int? = null
    }

    protected fun stockFound(label: String) {
        emptyAfterBuy -= label
        unclearStocks -= label
        stockPrefs.setEmptyBought(label, false)
        if (label == "귀환 주문서" || label == "혈맹 귀환 주문서") {
            val other = if (label == "귀환 주문서") "혈맹 귀환 주문서" else "귀환 주문서"
            stockPrefs.setEmptyBought(other, false)
            emptyAfterBuy -= other
            unclearStocks -= other
        }
    }

    protected fun stockRead(label: String, r: SlotNum.Range) {
        if (r.known && r.lo > 0 && Want.of(label) != null) stockFound(label)
    }

    protected fun stopIfBoughtEmpty(label: String) {
        if (label !in stockPrefs.emptyBoughtLabels()) return
        val place = stockPrefs.boughtPlace(label) ?: return
        DLog.i("  $label $place EMPTY · 지난 구매 뒤에도 빈 칸")
        throw Stop(missingBoughtText(label, place, slotSettings), fatal = true)
    }

    /** 그림이 애매하고 개수도 못 읽었으면 이번 구매를 건너뛰어요. */
    protected fun skipUnclearStock(label: String, r: SlotNum.Range): Boolean {
        if (label !in unclearStocks) return false
        if (r.known && r.lo > 0) {
            stockFound(label)
            return false
        }
        // 개수로는 빈 칸이면 이번 한 번만 건너뜀 (계속 안 사면 귀환 주문서 없이 사냥하게 됨)
        if (r.known) unclearStocks -= label
        DLog.i("  $label ${stockPrefs.boughtPlace(label)} UNSURE · 개수 $r → 이번엔 구매 안 함")
        return true
    }

    /** 탭이 맞는 장에서만 그림과 개수를 함께 읽어요. */
    protected suspend fun verifyBought(asks: List<BoughtAsk>) {
        val targets = asks.filter { Want.of(it.label) != null && it.slot in 5..12 }
        if (targets.isEmpty()) return
        val failures = ArrayList<String>()
        for ((tab, group) in targets.groupBy { it.tab }) {
            val stocks = group.associateWith { scrollStock(it.label) }
            val looks = group.associateWith { ArrayList<SlotLook>() }
            var previous: Board? = null
            var attempts = 0
            try {
                if (openSlots(tab)) {
                    for (attempt in 1..BOUGHT_LOOKS) {
                        attempts = attempt
                        if (attempt == 2) clearCursor("F$tab 탭 구매 뒤 칸")
                        CaptureService.wantAt = realNow()
                        if (attempt > 1) pause(if (attempt == 2) 300L else 700L)
                        val raw = withContext(Dispatchers.Default) { Vision.board(svc) }
                        if (raw == null || raw.tab != tab) {
                            DLog.i("  F$tab 탭 구매 뒤 $attempt/$BOUGHT_LOOKS · ${raw?.let { "다른 탭 F${it.tab}" } ?: "화면 없음"}")
                            previous = null
                            continue
                        }
                        val board = raw.after(previous)
                        previous = board
                        for (ask in group) {
                            if (ask.state == SlotState.OK) continue
                            val want = Want.of(ask.label) ?: continue
                            val num = readStockOnce(ask.slot, stocks[ask])
                            val history = looks.getValue(ask)
                            history += SlotLook(board[ask.slot], num)
                            ask.count = increasedStock(want, ask.have, history)
                            ask.state = judgeBought(want, ask.have, history, attempt)
                            DLog.i("  ${ask.label} ${ask.place} ${ask.state} · $attempt/$BOUGHT_LOOKS · ${board[ask.slot]} · ${ask.have ?: "?"} → $num")
                            if (ask.state == SlotState.OK) stockFound(ask.label)
                        }
                        if (group.all { it.state == SlotState.OK }) break
                    }
                }
            } finally {
                closeSlots()
            }

            for (ask in group) {
                val want = Want.of(ask.label) ?: continue
                val history = looks.getValue(ask)
                ask.state = judgeBought(want, ask.have, history, attempts)
                DLog.i("  ${ask.label} ${ask.place} 구매 뒤 ${ask.state} · 읽은 값 ${history.joinToString(", ") { it.num.toString() }.ifEmpty { "없음" }}")
                when (ask.state) {
                    SlotState.OK -> stockFound(ask.label)
                    SlotState.UNSURE -> Unit
                    SlotState.EMPTY, SlotState.WRONG -> {
                        if (ask.paid && ask.state == SlotState.EMPTY &&
                            stockPrefs.boughtPlace(ask.label) == ask.place) {
                            stockPrefs.setEmptyBought(ask.label, true)
                        }
                        val other = wrongIcon(want, history)?.label
                        failures += boughtSlotText(ask.label, ask.place, slotSettings, ask.paid, ask.state, other)
                    }
                }
            }
        }
        if (failures.isNotEmpty()) {
            closeWindows()
            throw Stop(failures.joinToString("\n"), fatal = true)
        }
    }

    protected suspend fun stopBoughtZero(ask: BoughtAsk): Nothing {
        closeWindows()
        throw Stop(
            boughtSlotText(ask.label, ask.place, slotSettings, ask.paid, SlotState.EMPTY, null),
            fatal = true
        )
    }

    protected open fun emptySlotText(label: String) =
        "$label 구매 뒤에도 퀵슬롯 칸이 비어 있어요 → 칸을 확인해 주세요 (추가 구매 안 함)"

    /** 숫자만으로 빈 칸을 저장하지 않아요. */
    protected open fun rememberEmptyAfterBuy(label: String, r: SlotNum.Range) {
        if (r.empty) emptyAfterBuy += label
        else emptyAfterBuy -= label
        stockRead(label, r)
    }

    /** 산 뒤 지금 개수. 못 읽거나 칸이 비어 있으면 null (→ 더 사지 않음) */
    protected suspend fun countAfterBuy(label: String, have: Int?, read: suspend () -> SlotNum.Range): Int? =
        afterBuy(label, readBoughtRange(have, read))

    protected suspend fun readBoughtRange(have: Int?, read: suspend () -> SlotNum.Range): SlotNum.Range {
        pause(slotWait(have))
        var r = read()
        if (notYet(have, r)) { pause(1500); r = read() }
        return r
    }

    /** 그림도 애매하고 개수가 는 것도 못 봄 → 더 사지 않아요. 개수가 늘었으면 그림이 흐려도 산 것으로 봐요. */
    protected fun unclearBuy(ask: BoughtAsk, count: Int?) =
        ask.state == SlotState.UNSURE && (count == null || count <= (ask.have ?: 0))

    /** 늦게 나타난 개수를 우선하고, 애매한 그림은 로그만 남겨요. */
    protected fun verifiedCount(ask: BoughtAsk, r: SlotNum.Range): Int? {
        val count = ask.count
        if (count != null) {
            stockFound(ask.label)
            return count
        }
        rememberEmptyAfterBuy(ask.label, r)
        DLog.i("  ${ask.label} ${ask.place} ${ask.state} · 산 뒤 $r")
        return r.exact
    }

    /** [시간 필요] 산 뒤 퀵슬롯 숫자가 바뀌는 시간. 산 전 개수를 알면 [notYet] 로 다시 보므로 짧게 */
    private fun slotWait(have: Int?) = if (have == null) 800L else 300L

    /** 산 뒤에도 개수가 안 늘었음 → 아직 안 바뀐 것일 수 있어 한 번 더 읽음 */
    private fun notYet(have: Int?, r: SlotNum.Range) = have != null && r.exact.let { it != null && it <= have }

    private fun afterBuy(label: String, r: SlotNum.Range): Int? {
        rememberEmptyAfterBuy(label, r)
        if (r.empty) {
            noteFail(emptySlotText(label), listOfNotNull(Vision.cropSlots()))
            return null
        }
        DLog.i("  $label 산 뒤 ${r}개")
        return r.exact
    }

    /**
     * 살 때까지 최대 3번: [buy]가 RETRY 면 처음부터 다시. 사고 나면 개수를 다시 읽어 모자란 만큼만 한 번 더.
     * 결과 = 샀는지 (못 읽어서 모르는 것도 산 것으로 봄 → 두 번 사지 않게)
     */
    protected suspend fun buyUntilKept(
        label: String,
        have: Int?,
        need: Int,
        keep: Int,
        read: (suspend () -> SlotNum.Range)?,
        place: Pair<Int, Int>? = null,
        buy: suspend (Int, QtyTry) -> Bought
    ): Boolean {
        var tries = QtyTry(); var want = need; var n = 0; var topUp = false
        while (n < BUY_TRIES) {
            n++
            val result = buyNormalGuard.during {
                val bought = buy(want, tries)
                if (bought == Bought.RETRY) {
                    noteFail("$label 구매 실패 $n/$BUY_TRIES → ${if (n < BUY_TRIES) "다시 시도" else "구매 안 함"}", cropBuyList())
                    if (svc.editField() != null) typing { svc.hideKeyboard(); pause(500) }
                    closeBuyList()
                } else if (bought == Bought.UNSURE || find("BUY_BTN") != null) {
                    closeBuyList()
                }
                bought
            }
            if (result == Bought.RETRY) continue
            if (read == null) {
                mark(Func.BUY, null, "$label · 개수 확인 못 함")
                return true
            }
            val ask = if (!topUp && place != null && Want.of(label) != null) {
                BoughtAsk(label, place.first, place.second, have, result == Bought.OK)
            } else null
            val cur = if (ask != null) {
                val r = readBoughtRange(have, read)
                verifyBought(listOf(ask))
                verifiedCount(ask, r)
            } else countAfterBuy(label, have, read)
            if (have == 0 && ((cur == null && label in emptyAfterBuy) || cur == 0)) {
                mark(Func.BUY, false, "$label · 산 뒤에도 0개")
                if (ask != null) stopBoughtZero(ask)
                if (topUp && place != null) {
                    stopBoughtZero(BoughtAsk(label, place.first, place.second, have, result == Bought.OK))
                }
                return false
            }
            if (ask != null && unclearBuy(ask, cur)) {
                mark(Func.BUY, null, "$label · 칸 확인 불명 → 추가 구매 안 함")
                return true
            }
            if (cur == null) {
                mark(Func.BUY, null, "$label · 개수 확인 못 함")
                return true
            }
            if (cur >= keep) {
                mark(Func.BUY, true, "$label ${cur}개")
                return true
            }
            if (topUp || (result == Bought.UNSURE && (have == null || cur <= have))) {
                mark(Func.BUY, false, "$label ${cur}개 / 목표 ${keep}개")
                return true
            }
            if (tries.acceptedMode == 2 && keep - cur < 10) {
                DLog.i("  $label ${cur}개 · 10개 미만 부족 → 추가 구매 안 함")
                return true
            }
            DLog.i("  $label ${cur}개 < ${keep}개 → 모자란 ${keep - cur}개만 한 번 더")
            closeBuyList()
            topUp = true; want = keep - cur; tries = QtyTry(); n = BUY_TRIES - 1
        }
        mark(Func.BUY, false, "$label 구매 실패")
        return topUp
    }

    /** 최초 입력 후에는 같은 창의 새 화면 두 장에서 값이 모두 같아야 다시 누른다. */
    protected suspend fun confirmBuy(label: String, button: String, box: QtyBox, price: Int?, count: Int): Bought {
        val market = button == "BUY_BTN"
        val originalList = withContext(Dispatchers.Default) { Vision.shopList() }
        val first = waitHit(button, if (market) 3000L else 2000L) ?: return Bought.RETRY
        var target = first
        val start = now()
        fun uncertain(reason: String): Bought {
            DLog.i("  $label Buy 결과 불명 · $reason → 재입력 중단, 재고 확인")
            return Bought.UNSURE
        }
        suspend fun closed(): Bought {
            if (!market || waitTpl("BUY_OK", (6000L - (now() - start)).coerceAtLeast(200L))) return Bought.OK
            return uncertain("시장 구매 완료 문구 없음")
        }
        for (n in 1..BUY_TRIES) {
            if (label == Goods.MEAT.label) {
                if (n > 1) return uncertain("고기 재구매 금지")
                if (count != 19 || price != 1 || Vision.readBuyTotal(svc) != 19) return Bought.RETRY
                val row = biusRow(Goods.MEAT) ?: return Bought.RETRY
                if (kotlin.math.abs(row.top + Goods.MEAT.qy * row.h - box.y) > 6 ||
                    !safeForMeat()) return Bought.RETRY
            }
            if (n > 1) {
                repeat(2) {
                    val seq = CaptureService.seq
                    nextFrame(seq)
                    if (CaptureService.seq == seq) return uncertain("새 화면 없음")
                    if (market && find("BUY_OK") != null) return Bought.OK
                    if (find(button) == null) return closed()
                    val same = withContext(Dispatchers.Default) {
                        val currentList = Vision.shopList()
                        originalList != null && currentList != null && !listMoved(originalList, currentList) &&
                            sameBuyValues(count, price, Vision.readShopQty(svc, box.x, box.y),
                                Vision.readUnitPrice(svc, box.x, box.y), Vision.readBuyTotal(svc))
                    }
                    if (!same) return uncertain("목록·수량·단가·합계 변경 또는 미판독")
                    if (it == 0) pause(200)
                }
                if (market && find("BUY_OK") != null) return Bought.OK
                target = find(button) ?: return closed()
                if (kotlin.math.abs(first.x - target.x) > 6 || kotlin.math.abs(first.y - target.y) > 6)
                    return uncertain("버튼 이동")
            }
            currentCoroutineContext().ensureActive()
            val seq = CaptureService.seq
            val sent = svc.buyTap(target.x, target.y)
            DLog.i("  $label Buy $n/$BUY_TRIES · 터치 $sent · ${count}개")
            if (sent == "차단" || sent == "응답 없음") return uncertain("터치 $sent")
            val until = now() + 1000L
            while (now() < until) {
                pause(125)
                if (CaptureService.seq == seq) continue
                if (market && find("BUY_OK") != null) return Bought.OK
                if (find(button) == null) {
                    if (sent != "완료") return uncertain("터치 $sent 후 창 변경")
                    return closed()
                }
            }
            if (CaptureService.seq == seq) return uncertain("터치 후 새 화면 없음")
            DLog.i("  $label Buy $n/$BUY_TRIES · 구매창 유지")
        }
        return uncertain("구매창이 닫히지 않음")
    }

    /** 개인 상점 구매 목록(비우스와 같은 모양)에서 [row] = 축순 줄을 [want]개 삼 */
    protected suspend fun buyMarketRow(row: Hit, want: Int, tries: QtyTry): Bought {
        // 줄 그림(SHOP_ROW 242×30)의 왼쪽 위에서 개수 칸 가운데까지 (334, 58) — 녹화에서 잼
        val k = row.h / 30f
        val box = QtyBox(row.left + 334 * k, row.top + 58 * k, row.h, 30f)
        val price = readPrice(box.x, box.y)
        val q = fillQty("축순", want, box, price, tries, trustCell = true, partial = true, max = 9999) ?: return Bought.RETRY
        setStatus("축순 구매 · ${q.n}개")
        val result = confirmBuy("축순", "BUY_BTN", box, price, tries.actual)
        if (result != Bought.OK) return result
        noteBuy("축순 ${q.n}개 구매 (트리아 중앙 시장)")
        setStatus("축순 ${q.n}개 구매 완료")
        val end = now() + 2500
        while (now() < end && find("BUY_OK") != null) pause(POLL)   // 완료 글이 사라질 때까지
        return Bought.OK
    }

    /** 개수를 못 맞췄을 때 보낼 그림: 구매 목록 (값·개수 칸·Total) */
    protected fun cropBuyList() = listOfNotNull(Vision.crop(470f, 60f, 890f, 650f))

    /** 구매 목록에서 그 줄로 가서 개수 입력 */
    private suspend fun enterBiusRow(it: BiusItem): RowRes {
        val g = it.goods
        val row = showRow(g)
        if (row == null) { DLog.i("  구매 목록에 ${g.label} 줄 없음 → 안 삼"); DLog.shot("bius_norow_${g.tpl}", force = true); return RowRes.NOROW }
        val box = QtyBox(row.left + g.qx * row.w, row.top + g.qy * row.h, row.h, if (g == Goods.MEAT) 26f else 29f)
        setStatus("${g.label} · ${it.need}개 입력 (지금 ${it.have ?: "?"}개)")
        val price = readPrice(box.x, box.y)   // 누르기 전, 이름을 확인한 줄에서
        var moved = false
        val ok = fillQty(g.label, it.need, box, price, it.modes) opened@{
            // 누르면서 목록이 저절로 넘어갔으면 새 자리에서 개수를 읽음 (고른 줄은 그대로라 입력은 그 줄에 들어감).
            // 새 자리도 이름이 같은 자리에 한 번 더 보이고 값이 같아야 인정 (다음 줄을 잡지 않게)
            CaptureService.wantAt = realNow(); pause(220)
            val chk = biusRow(g)
            if (chk != null && kotlin.math.abs(chk.top + g.qy * chk.h - box.y) > 6) {
                DLog.i("  ${g.label} 줄이 움직임 (%.0f → %.0f) → 새 자리에서 확인".format(box.y, chk.top + g.qy * chk.h))
                CaptureService.wantAt = realNow(); pause(300)
                val again = biusRow(g)
                val nx = chk.left + g.qx * chk.w; val ny = chk.top + g.qy * chk.h
                val p2 = readPrice(nx, ny)
                if (!qtyVisible(g, chk) || again == null || kotlin.math.abs(again.top - chk.top) > 6 || (price != null && p2 != price)) {
                    DLog.i("  새 자리가 ${g.label} 줄인지 확인 안 됨 (값 ${price ?: "?"} → ${p2 ?: "?"}) → 취소"); return@opened false
                }
                box.x = nx; box.y = ny; moved = true
            }
            true
        }
        // 줄이 움직였는데 Total 로 확인하지 못했으면 다른 줄에 들어갔을 수도 있음 → 사지 않음
        if (ok == null || (!ok.byTotal && moved)) return RowRes.BAD
        it.actual = ok.n ?: return RowRes.BAD
        it.box = box
        it.price = price
        return RowRes.OK
    }

    /**
     * 비우스에서 물건을 하나씩 따로 삼: 구매 목록 열기 → 기억한 자리 → 개수 입력·확인 → Buy. 같은 화면의 물건끼리 이어서.
     * (한 번에 다 넣고 Buy 하면 하나가 틀릴 때 맞게 넣은 물건까지 취소됨, v0.40.0 리포트)
     * 다 산 뒤 퀵슬롯 개수를 (같은 탭끼리 한 번에) 다시 읽어 모자란 만큼만 한 번 더 삼.
     */
    protected suspend fun buyAllAtBius(items: List<BiusItem>) {
        buyCrop = emptyList()
        val list = items.sortedBy { i -> i.goods.page }
        val failedItems = mutableListOf<BiusItem>()
        for (it in list) {
            if (!buyAtBius(it)) {
                failedItems.add(it)
                mark(Func.BUY, false, "${it.goods.label} 구매 실패")
                noteFail("${it.goods.label} 구매 실패 → 건너뜀", buyCrop)
            } else if (it.pressed && (it.keep == null || it.slot == null)) {
                mark(Func.BUY, null, "${it.goods.label} · 개수 확인 못 함")
            }
        }
        // 하나도 없는데 못 샀으면 없는 채로 사냥하지 않음 (Doo 12/29)
        failedItems.firstOrNull { i -> !i.pressed && i.have == 0 && i.keep != null && i.slot != null }?.let { stillEmpty(it.goods.label, false) }
        val check = list.filter { i -> i.pressed && i.keep != null && i.slot != null }
        if (check.isEmpty()) return
        pause(check.maxOf { i -> slotWait(i.have) })
        val got = HashMap<BiusItem, SlotNum.Range>()
        suspend fun readAll(l: List<BiusItem>) {
            for ((tab, g) in l.groupBy { i -> i.tab }) readTab(tab, g.map { i -> i.slot!! to i.goods.label }).forEachIndexed { n, r -> got[g[n]] = r }
        }
        readAll(check)
        check.filter { i -> notYet(i.have, got.getValue(i)) }.let { l -> if (l.isNotEmpty()) { pause(1500); readAll(l) } }
        val asks = check.filter { Want.of(it.goods.label) != null }.associateWith {
            BoughtAsk(it.goods.label, it.tab, it.slot!!, it.have, it.confirmed)
        }
        verifyBought(asks.values.toList())
        for (it in check) {
            val ask = asks[it]
            val r = got.getValue(it)
            val cur = if (ask == null) afterBuy(it.goods.label, r) else verifiedCount(ask, r)
            if (it.have == 0 && (cur == 0 || (cur == null && r.empty))) {
                if (ask != null) stopBoughtZero(ask)
                stillEmpty(it.goods.label, true)
            }
            val failed = failedItems.any { item -> item === it }
            if (failed && cur != null && it.have != null && cur > it.have) {
                recordBiusSuccess(it.goods.label)
            }
            if (cur == null) {
                if (!failed) mark(Func.BUY, null, "${it.goods.label} · 개수 확인 못 함")
                continue
            }
            if (it.keep == null) continue
            if (ask != null && unclearBuy(ask, cur)) {
                if (!failed) mark(Func.BUY, null, "${it.goods.label} · 칸 확인 불명 → 추가 구매 안 함")
                continue
            }
            if (failed && (it.have == null || cur <= it.have)) continue
            if (cur >= it.keep) {
                if (!failed) mark(Func.BUY, true, "${it.goods.label} ${cur}개")
                continue
            }
            DLog.i("  ${it.goods.label} ${cur}개 < ${it.keep}개 → 모자란 ${it.keep - cur}개만 한 번 더")
            if (!buyAtBius(BiusItem(it.keep, it.goods, cur, (it.keep - cur).coerceAtMost(BIUS_MAX)))) {
                noteFail("${it.goods.label} 추가 구매 실패", buyCrop)
                if (!failed) mark(Func.BUY, false, "${it.goods.label} 추가 구매 실패")
            } else {
                pause(slotWait(cur))
                readAll(listOf(it))
                if (notYet(cur, got.getValue(it))) {
                    pause(1500)
                    readAll(listOf(it))
                }
                val after = afterBuy(it.goods.label, got.getValue(it))
                mark(
                    Func.BUY,
                    after?.let { count -> count >= it.keep },
                    "${it.goods.label} ${after ?: "?"}개 / 목표 ${it.keep}개"
                )
            }
        }
    }

    /** 0개에서 사도 개수가 늘지 않음 → 알리고 멈춤 */
    protected suspend fun stillEmpty(name: String, paid: Boolean): Nothing {
        closeWindows()
        throw Stop(if (paid) "$name · 샀는데 개수가 늘지 않아 마을에서 멈췄어요. 아데나와 키설정 칸을 확인해 주세요"
            else "$name · 0개인데 사지 못해 마을에서 멈췄어요. 아데나를 확인해 주세요", fatal = true)
    }

    /** 마지막으로 개수를 못 맞췄을 때의 구매 목록 */
    private var buyCrop: List<android.graphics.Bitmap> = emptyList()

    /** 세 번째 실패에서만 멈춤. 구매 목록은 부른 쪽에서 먼저 닫음 */
    protected fun recordBiusFailure(name: String) {
        if (!stopOnBiusFailures) return
        val msg = biusFailures.failed(name) ?: return
        throw Stop(msg, fatal = true)
    }

    protected fun recordBiusSuccess(name: String) {
        if (stopOnBiusFailures) biusFailures.success(name)
    }

    protected fun safeForMeat() = CaptureService.reading?.let {
        it.zone == Zone.SAFE && it.zoneSeen && !it.townCombat && realNow() - it.at in 0..1200
    } == true

    /** 고기는 주문서 재고 실패 횟수에 포함하지 않는다. */
    protected suspend fun buyMeat(): Boolean {
        val item = BiusItem(null, Goods.MEAT, null, 19)
        val ok = tryBiusItem(item)
        DLog.i(if (ok) "고기 19개 구매" else if (item.pressed) "고기 19개 구매 결과 불명 · 가방 확인" else "고기 구매 실패")
        return item.pressed
    }

    /** 고기를 사러 비우스 앞으로 가야 하는 앱이면 여기서 간다 */
    protected open suspend fun mealTravel() {}
    protected open fun noteMeal(msg: String) = DLog.i(msg)

    internal var meals = Meals()

    private suspend fun mealFrame(): Boolean {
        val seq = CaptureService.seq
        nextFrame(seq, 900)
        return seq != CaptureService.seq && safeForMeat()
    }

    protected suspend fun feedBeforeDeparture() {
        if (!safeForMeat()) {
            noteMeal("고기 건너뜀 · 안전존 미확인")
            return
        }
        val a = if (mealFrame()) Vision.hunger(svc) else null
        val b = if (mealFrame()) Vision.hunger(svc) else null
        if (a == 100 && b == 100) return
        if (a == null || !hungry(a, b)) {
            // 아직 아무것도 누르지 않았으므로 실패 횟수에 넣지 않는다
            noteMeal("고기 건너뜀 · 배고픔 판독 불명 $a / $b")
            return
        }
        noteMeal("배고픔 $a% · 고기 19개 구매 시작")
        mealTravel()
        val bought = safeForMeat() && buyMeat()
        closeBuyList()
        val bites = Bites()
        val result = when {
            !bought -> "구매 확인 실패"
            !safeForMeat() || find("ARROW_BUY_OK") != null -> "구매 창 또는 안전존 확인 실패"
            !openBag() -> "가방 열기 실패"
            else -> eatBag(bites)
        }
        closeBag()
        if (safeForMeat()) {
            tapChat()
            pause(450)
        }
        val after = if (mealFrame()) Vision.hunger(svc) else null
        meals.finish(a, after, result == null || bites.full)
        noteMeal("고기 ${bites.taps}회 · 배고픔 ${after ?: "?"}% · ${result ?: "완료"}" +
            if (!meals.enabled(true)) " · 이번 실행은 더 시도하지 않음" else "")
    }

    private suspend fun inventoryKey() = withContext(Dispatchers.Default) {
        Vision.inventoryKey(svc, p.keyScale)
    }

    private suspend fun openBag(): Boolean {
        repeat(2) {
            if (!safeForMeat()) return false
            if (find("INV_CLOSE") != null) return true
            val tab = inventoryKey() ?: return false
            if (!safeForMeat()) return false
            svc.tap(tab.x, tab.y)
            pause(400)
            if (waitHit("INV_CLOSE", 1500) != null) return true
        }
        return false
    }

    private suspend fun closeBag() {
        repeat(3) {
            val close = find("INV_CLOSE") ?: return
            val key = if (it == 0) inventoryKey() ?: close else close
            svc.tap(key.x, key.y)
            pause(500)
        }
        if (find("INV_CLOSE") != null) closeWindows()
    }

    /** 위/아래 화살표 한 줄씩. 두 번 연속으로 목록이 멈춰야 끝으로 본다. */
    private suspend fun bagScroll(top: Boolean): Boolean? {
        val (x, y) = Vision.toDev(1862f, if (top) 53f else 590f)
        repeat(2) {
            if (!safeForMeat() || find("INV_CLOSE") == null) return null
            val before = Vision.bagGrid() ?: return null
            svc.tap(x, y)
            pause(330)
            if (!mealFrame()) return null
            val after = Vision.bagGrid() ?: return null
            if (before.indices.count { i -> kotlin.math.abs((before[i] and 255) - (after[i] and 255)) > 24 } > 45) return true
        }
        return false
    }

    private suspend fun meatIcons() = withContext(Dispatchers.Default) {
        Vision.findAll(svc, "INV_MEAT").filter {
            val (x, y) = Vision.toCanon(it.x, it.y)
            (0..3).any { col -> kotlin.math.abs(x - 1582 - 72 * col) < 13 } &&
                (0..7).any { row -> kotlin.math.abs(y - 72 - 72 * row) < 13 }
        }
    }

    private suspend fun eatBag(bites: Bites): String? {
        val (x, y) = Vision.toDev(1861f, 80f)
        if (!safeForMeat()) return "안전존 아님"
        svc.tap(x, y)
        pause(400)
        var rows = 0
        while (bagScroll(true) ?: return "목록 판독 실패") if (++rows > 180) return "맨 위 확인 실패"
        return object : MeatBag() {
            override suspend fun frame() = mealFrame() && find("INV_CLOSE") != null
            override suspend fun icons() = meatIcons()
            override suspend fun gone(hit: Hit) = waitTipGone(hit)
            override suspend fun tip(hit: Hit) = Vision.meatTip(svc, hit)
            override suspend fun scroll() = bagScroll(false)
            override suspend fun inspect(hit: Hit): MeatTip {
                svc.tap(hit.x, hit.y)
                pause(220)
                val tip = if (mealFrame()) Vision.meatTip(svc, hit) else MeatTip.None
                pause(MEAT_GAP)
                return tip
            }
            override fun safe() = safeForMeat()
            override suspend fun eat(hit: Hit, count: Int) {
                svc.doubleTap(hit.x, hit.y)
                DLog.i("고기 먹기 ${bites.taps}회 · 먹기 전 ${count}개 남음")
                pause(MEAT_GAP)
            }
        }.run(bites)
    }

    private suspend fun waitTipGone(hit: Hit): Boolean {
        val end = now() + 3500
        var clear = 0
        while (now() < end && mealFrame()) {
            if (Vision.meatTip(svc, hit) == MeatTip.None) clear++ else clear = 0
            if (clear == 2) return true
        }
        return false
    }

    /** 한 물건의 세 번 시도를 실패 한 번으로 셈 */
    private suspend fun buyAtBius(it: BiusItem): Boolean {
        val name = it.goods.label
        val ok = try {
            tryBiusItem(it)
        } catch (e: LeftNormal) {
            // 마을 안 전투존 귀환과 이미 누른 Buy는 제외
            if (!it.pressed && e !== townReturn && !e.stop) {
                recordBiusFailure(name)
            }
            throw e
        }
        if (ok) {
            recordBiusSuccess(name)
        } else if (!it.pressed) {
            recordBiusFailure(name)
        }
        return ok
    }

    /** 물건 하나 사기. 개수가 확인될 때만 Buy, 틀리면 창을 닫고 처음부터 다시 (최대 3번) */
    private suspend fun tryBiusItem(it: BiusItem): Boolean {
        val name = it.goods.label
        for (n in 1..BUY_TRIES) {
            if (it.goods == Goods.MEAT && !safeForMeat()) return false
            if (!openBiusTalk()) {
                if (n == BUY_TRIES) closeWindows()
                continue
            }
            setStatus("비우스 구매 · $name ($n/$BUY_TRIES)")
            if (it.goods == Goods.MEAT && !safeForMeat()) return false
            if (waitHit("BIUS_BUY", 3000) == null) { closeWindows(); continue }
            if (!actUntil("비우스 구매 목록", 4000, act = { tapTpl("BIUS_BUY", 1500, 0) }, ok = { find("ARROW_BUY_OK") != null })) {
                DLog.i("  비우스 구매 목록 안 열림"); DLog.shot("bius_nolist"); closeWindows(); continue
            }
            try {
                when (enterBiusRow(it)) {
                    RowRes.OK -> {}
                    RowRes.NOROW -> { closeBuyList(); return false }
                    RowRes.BAD -> {
                        DLog.i("  $name 개수가 안 맞음 → 사지 않고 창을 닫고 처음부터 ($n/$BUY_TRIES)")
                        buyCrop = cropBuyList()
                        closeBuyList()
                        continue
                    }
                }
                setStatus("비우스 구매 · $name ${it.actual}개")
                val result = confirmBuy(name, "ARROW_BUY_OK", it.box ?: return false, it.price, it.actual)
                if (result == Bought.RETRY) {
                    closeBuyList()
                    continue
                }
                it.pressed = true
                it.confirmed = result == Bought.OK
                if (result == Bought.UNSURE) {
                    DLog.shot("bius_noclose")
                    closeBuyList()
                    return false
                }
                noteBuy("$name ${it.actual}개 구매" + if (it.keep == null) "" else " (${it.have?.let { h -> "${h}개 → " } ?: ""}목표 ${it.keep}개)")
                return true
            } finally {
                buyNormalGuard.end()
            }
        }
        return false
    }

    /** 경험치를 여러 번 읽어 같은 값이 두 번 나온 것 (최대 6번). 없으면 null */
    protected suspend fun readExpVoted(): Report.Exp? {
        val v = ArrayList<Report.Exp>()
        CaptureService.wantAt = realNow(); pause(250)   // [시간 필요] 새 화면 캡처가 들어올 간격
        for (i in 0 until 6) {
            withContext(Dispatchers.Default) { Vision.readExp(svc) }?.let { v += it }
            Report.vote(v)?.let { return it }
            pause(150)
        }
        DLog.i("  경험치 못 읽음 (${v.joinToString(", ") { it.text() }.ifEmpty { "읽은 값 없음" }} · ${Vision.last["EXP"]})")
        return null
    }

    // ---------- 날빠 판매 (두 앱 공통) ----------
    /**
     * 판매 목록 맨 아래부터 [names] 줄마다 ▲ 한 번 (0 → 1).
     * 이번 화면에서 새로 누른 줄이 있거나 맨 윗줄이 팔 물건일 때만 위쪽을 더 확인함.
     * 겹친 화면은 개수 칸을 확인해 중복으로 누르지 않음. 결과 = 이름별로 누른 줄 수
     */
    protected suspend fun markSellRows(names: List<String>, title: String): Map<String, Int> {
        val count = names.associateWith { 0 }.toMutableMap()
        if (names.isEmpty()) return count

        var barY = SellScroll.BOTTOM_Y
        var attempts = 0
        CaptureService.wantAt = realNow(); pause(150)
        var before = withContext(Dispatchers.Default) { Vision.shopList() }

        while (true) {
            val bottom = attempts == 0
            if (bottom) setStatus("$title · 목록 맨 아래")
            else setStatus("$title · 위쪽 확인 $attempts/${SellScroll.MAX_TRIES}")

            val (barX, tapY) = Vision.toDev(BIUS_BAR_X, barY.toFloat())
            svc.tap(barX, tapY)
            pause(300)   // [시간 필요] 누른 것이 화면에 나타날 때까지 (옛 화면을 새 화면으로 보지 않게)
            var rows = stillRows(names)

            // ▲로 개수가 바뀌기 전에 목록 이동 여부부터 확인
            suspend fun changed() = listMoved(before, withContext(Dispatchers.Default) { Vision.shopList() })
            var moved = changed()
            if (bottom) {
                // 누른 것이 안 먹혔을 수 있음 → 한 번만 더. 그래도 그대로면 짧은 목록이라 이미 맨 아래
                if (!moved && rows.isEmpty()) {
                    svc.tap(barX, tapY); pause(300)
                    rows = stillRows(names)
                }
                moved = true
            }
            var pressed = 0

            // 이름 템플릿의 위쪽 좌표로 맨 윗줄인지 판단
            val topSellRowY = rows.firstOrNull()?.second?.let { r ->
                Vision.toCanon(r.left, r.top).second.toInt()
            }

            // 움직이지 않은 화면은 앞에서 이미 처리했으므로 다시 누르지 않음
            if (moved) {
                for ((name, r) in rows) {
                    // 이름 템플릿(162×26) 왼쪽 위에서: 개수 칸 가운데 (265, 50) · ▲ (287, 50)
                    val k = r.w / 162f
                    val x = r.left + 287 * k
                    val y = r.top + 50 * k
                    val qtyX = r.left + 265 * k

                    if (!bottom && Vision.toCanon(x, y).second > BIUS_QTY_MAX_Y) continue

                    val firstQty = withContext(Dispatchers.Default) {
                        Vision.readShopQty(svc, qtyX, y)
                    }
                    val retryQty = if (!bottom && firstQty == null) {
                        CaptureService.wantAt = realNow()
                        pause(250)
                        withContext(Dispatchers.Default) {
                            Vision.readShopQty(svc, qtyX, y)
                        }
                    } else null

                    if (!SellScroll.shouldPress(bottom, firstQty, retryQty)) continue

                    svc.tap(x, y)
                    pause(350)   // [시간 필요] 연속 터치 간격
                    count[name] = count.getValue(name) + 1
                    pressed++
                }
            }

            DLog.i("  판매 목록 y=$barY · 이동=$moved · 보이는 줄 ${rows.size}개 · 지금까지 ▲ ${count.values.sum()}줄")

            val next = SellScroll.nextY(barY, attempts, topSellRowY, moved, pressed) ?: break

            // 개수 변경이 반영된 화면을 다음 이동의 비교 기준으로 저장
            CaptureService.wantAt = realNow()
            pause(150)
            before = withContext(Dispatchers.Default) { Vision.shopList() }
            barY = next
            attempts++
        }
        return count
    }

    /** 목록이 멈췄을 때 보이는 줄 (두 번 이어서 같은 자리). 위에서 아래 순서 */
    protected suspend fun stillRows(names: List<String>): List<Pair<String, Hit>> {
        var prev: List<Pair<String, Hit>>? = null
        repeat(8) {
            CaptureService.wantAt = realNow(); pause(250)
            val cur = withContext(Dispatchers.Default) { names.flatMap { n -> Vision.findAll(svc, n).map { h -> n to h } } }.sortedBy { r -> r.second.top }
            val p0 = prev
            if (p0 != null && p0.size == cur.size && p0.zip(cur).all { (a, b) -> a.first == b.first && kotlin.math.abs(a.second.top - b.second.top) < 3 }) return cur
            prev = cur
        }
        return prev.orEmpty()
    }

    protected suspend fun waitTpl(name: String, timeout: Long): Boolean {
        val end = now() + timeout
        while (now() < end) { if (find(name) != null) return true; pause(200) }
        return false
    }

    /** 재시도 때마다 새로 열린 기억 목록의 스크롤바 위쪽을 먼저 누른다. */
    protected suspend fun bookmarkTop(ms: Long): Boolean {
        val end = now() + ms
        while (now() < end) {
            val seq = CaptureService.seq
            nextFrame(seq)
            if (seq == CaptureService.seq) continue
            val target = withContext(Dispatchers.Default) { Vision.bookmarkTop(svc) } ?: continue
            if (!svc.canTapNow()) return false
            svc.tap(target.first, target.second)
            DLog.i("  축순 기억 목록 · 스크롤바 상단 터치")
            pause(350)
            val after = CaptureService.seq
            nextFrame(after, 600)
            if (after != CaptureService.seq &&
                withContext(Dispatchers.Default) { Vision.bookmarkTop(svc) } != null) return true
        }
        DLog.i("  축순 기억 목록 스크롤바 미확인")
        return false
    }

    protected suspend fun waitHit(name: String, ms: Long): Hit? {
        val end = now() + ms
        while (true) {
            find(name)?.let { return it }
            if (now() >= end) return null
            pause(150)
        }
    }

    protected suspend fun seen(name: String) = find(name) != null

    /** 화면 확인 간격: 급할 때(CaptureService.fast)는 짧게 */
    protected val poll get() = if (CaptureService.fast()) 50L else 150L

    protected suspend fun waitImage(name: String, ms: Long): Boolean {
        val end = now() + ms
        while (now() < end) {
            val s = CaptureService.seq
            if (seen(name)) return true
            nextFrame(s)
        }
        return false
    }

    /** [seq] 다음 새 화면이 들어올 때까지 (최대 [ms]). 같은 화면을 또 뒤지지 않고, 새 화면은 들어오는 대로 봄 (예전: 0.15초 고정) */
    protected suspend fun nextFrame(seq: Long, ms: Long = 300) {
        CaptureService.wantAt = realNow()
        val end = now() + ms
        do pause(40) while (now() < end && CaptureService.seq == seq)
    }

    /** '발을 내딛는다'를 누른 직후 부름: 대화창이 닫힌 것을 보고, 안 닫혔으면 한 번 더 누름. [settle] = 누른 뒤 최소 대기 */
    protected suspend fun confirmStep(settle: Long): Boolean {
        val w = StepWatch(now())
        while (true) {
            val s = CaptureService.seq
            nextFrame(s)
            val h = find("OPT_STEP")
            when (w.feed(now(), h != null)) {
                StepWatch.Act.WAIT -> {}
                StepWatch.Act.AGAIN -> if (h != null) { DLog.i("  '발을 내딛는다' 창이 그대로 → 한 번 더 누름"); svc.tap(h.x, h.y) }
                StepWatch.Act.GONE -> { pause(w.left(now(), settle)); normalStay.reset(); return true }
                StepWatch.Act.STUCK -> { DLog.i("  '발을 내딛는다'를 두 번 눌러도 창이 안 닫힘"); normalStay.reset(); return false }
            }
        }
    }

    /** 대화창 닫기 (ESC) */
    protected suspend fun closeDialog() {
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400) }   // [시간 필요] 키 입력 간격
    }

    // ---------- 그림자 신전 고르기 (두 앱 공통) ----------
    /**
     * 층 선택 창에서 [floor]층 줄 누르기. '1층'과 '2층'은 숫자 하나만 달라서 줄 순서(위 = 1층)로 고르고,
     * 그 줄의 숫자를 '1층'·'2층' 그림 둘과 비교해 다른 층에 더 가까우면 누르지 않음. 눌렀으면 true
     */
    protected suspend fun tapFloor(floor: Int): Boolean {
        val rows = withContext(Dispatchers.Default) { Vision.findAll(svc, "ORA_FLOOR_ROW") }
        if (rows.size != 2) { DLog.i("  층 줄이 2개가 아님: ${Vision.last["ORA_FLOOR_ROW"]}"); return false }
        val row = rows[floor - 1]
        val (one, two) = withContext(Dispatchers.Default) {
            fun best(n: String) = Vision.findAll(svc, n).filter { kotlin.math.abs(it.y - row.y) < row.h / 2 && it.x > row.x }.maxOfOrNull { it.score } ?: 0.0
            best("ORA_FL1") to best("ORA_FL2")
        }
        val ok = if (floor == 1) one > two else two > one
        DLog.i("  층 고르기: ${floor}층 = ${floor}번째 줄 (%.0f,%.0f) · 숫자 1층 %.2f / 2층 %.2f → %s".format(row.x, row.y, one, two, if (ok) "누름" else "안 맞아서 다시 봄"))
        if (ok) svc.tap(row.x, row.y)
        return ok
    }

    /**
     * 그림자 신전 줄 고르기 (Doo 12/25): 대화창을 끝까지 내린 뒤 맨 아래에서부터 심연 · 2층 · 1층. [idx] = 0 1층, 1 2층, 2 심연.
     * 제목과 세 줄이 줄 간격대로 다 보이고, 제목이나 '그림자 신전:심연' 글자가 제자리에 있을 때만 누름. 아니면 다시 읽음.
     * 고를 줄이 두 번 이어서 흰색이면 고를 수 없는 것 → 다른 줄을 누르지 않고 그만둠 ([pickWhy])
     */
    protected suspend fun pickShadow(idx: Int, scroll: Boolean = true): Boolean {
        val name = HuntPlaces.PORTAL[idx + 2]
        val whiteWhy = "'$name' 줄이 흰색이라 고를 수 없어요. 오늘 이용 시간이나 레벨을 확인해 주세요"
        val end = now() + 2500
        var bars = 0; var barAt = now(); var white = 0; var lastY = Float.NaN
        // 처음에는 바로 맨 아래로, 다시 고를 때는 현재 목록부터 확인
        fun toBottom() {
            val (x, y) = Vision.toDev(ShadowMenu.BAR_X, ShadowMenu.BAR_Y)
            DLog.i("  목록 맨 아래로: 스크롤바 누름 (%.0f,%.0f)".format(x, y))
            svc.tap(x, y); bars++; barAt = now()
        }
        var seq = CaptureService.seq
        var lastSeq = seq
        if (scroll) toBottom()
        while (now() < end) {
            nextFrame(seq); seq = CaptureService.seq
            val fresh = seq != lastSeq
            var hs: List<Hit> = emptyList(); var ay: List<Float> = emptyList()
            val (ls, at) = withContext(Dispatchers.Default) {
                hs = Vision.findAll(svc, "SHADOW_HDR")
                ay = Vision.findAll(svc, "ORA_SHADOW_ABYSS", 0.75).map { it.y }
                Vision.dialogLines()
            }
            val hy = hs.map { it.y }
            val sc = Vision.scale
            // 글자 그림으로 네 줄을 찾고, 그림이 모자라면 밝은 글자 줄로 (제목·1층·2층·심연 순서와 간격이 맞을 때만)
            val t = ShadowMenu.rowsByText(hy, ay, sc)
            val g = if (t != null) null else ShadowMenu.rows(ls, sc)?.takeIf { g ->
                fun near(ys: List<Float>, l: ShadowMenu.Line) = ys.any { kotlin.math.abs(it - at.second - l.y) <= 8 * sc }
                near(hy, g[0]) || near(ay, g[3])
            }
            DLog.i("  그신 고르기: 글자 줄 ${ls.takeLast(6).joinToString(" ") { "%.0f(%.2f)".format(it.y + at.second, it.yellow) }} · " +
                "그림 ${hy.joinToString(" ") { "%.0f".format(it) }.ifEmpty { "없음" }} · ${if (t != null) "글자 그림으로 확인" else if (g != null) "글자 줄로 확인" else "묶음 못 찾음"} · 스크롤바 ${bars}번")
            if (t == null && g == null) {
                white = 0; lastY = Float.NaN
                if (bars < 3 && now() - barAt >= 500) toBottom()
                continue
            }
            // 목록이 아직 움직이는 중이면 엉뚱한 줄이 눌림 → 맨 아래 자리에 있거나, 두 번 같은 자리일 때만
            val bottom = t?.get(3) ?: (g!![3].y + at.second)
            val still = ShadowMenu.still(Vision.toCanon(0f, bottom).second, bottom, lastY, fresh, sc)
            lastY = bottom; lastSeq = CaptureService.seq
            if (!still) continue
            val x: Float; val y: Float; val on: Boolean
            if (t != null) {
                y = t[idx + 1]
                val h = hs.minByOrNull { kotlin.math.abs(it.y - y) }!!
                x = h.x; on = !Vision.rowWhite(h, y)
            } else {
                // 누를 곳: 글자 시작에서 조금 안쪽 (가운데를 누르면 글자 끝을 지나 빈 곳이 눌릴 수 있음)
                val l = g!![idx + 1]
                x = at.first + l.left + minOf((l.right - l.left) * 0.3f, 50f * sc); y = at.second + l.y; on = l.on
            }
            if (on) {
                DLog.i("  $name 줄 누름 (%.0f,%.0f · 아래에서 ${3 - idx}번째)".format(x, y))
                svc.tap(x, y)
                return true
            }
            if (++white >= 2) {
                DLog.i("  $name 줄이 흰색 → 고를 수 없음 (%.0f)".format(y)); DLog.shot("shadow_white")
                pickWhy = whiteWhy
                return false
            }
        }
        DLog.shot("shadow_fail")
        pickWhy = "목록에서 '$name' 줄을 확실히 못 찾았어요"
        return false
    }

    /** 사냥터를 못 고른 까닭 (입장 실패 기록에 씀) */
    protected var pickWhy: String? = null
}

/** [read] 를 [gapMs] 간격으로 읽어 두 번 이어서 같은 값(null 포함)이면 확정. [tries]번 안에 안 되면 sure = false */
class Settled<T>(val sure: Boolean, val value: T?, val seen: List<T?>)

suspend fun <T> readTwiceSame(tries: Int, gapMs: Long, wait: suspend (Long) -> Unit, read: suspend () -> T?): Settled<T> {
    val seen = ArrayList<T?>()
    for (i in 0 until tries) {
        if (i > 0) wait(gapMs)
        seen += read()
        if (i > 0 && seen[i] == seen[i - 1]) return Settled(true, seen[i], seen)
    }
    return Settled(false, null, seen)
}

/** 읽은 개수. byTotal = Total ÷ 한 개 값으로 확인함 (false = 칸 숫자만 봄) */
class QtyRead(val n: Int?, val byTotal: Boolean)

/** 개수를 보낸 뒤 화면을 볼 때마다 [feed]: Total 과 칸이 둘 다 맞는 것이 [GAP]ms 넘게 떨어져 두 번 이어서 보이면 true. 틀린 값이 끼면 처음부터 */
class QuickQty(private val price: Int, private val want: Int) {
    private var since = -1L
    fun feed(t: Long, total: Int?, cell: Int?): Boolean {
        if (total != price * want || cell != want) { since = -1; return false }
        if (since < 0) { since = t; return false }
        return t - since >= GAP
    }
    companion object { const val GAP = 200L }
}

/** Total · 한 개 값 · 칸 숫자로 정한 개수. 서로 맞지 않으면 모름 (n = null) → 사지 않음 */
fun qtyFromTotal(total: Int?, price: Int?, cell: Int?): QtyRead = when {
    total == null || price == null || price <= 0 -> QtyRead(cell, false)
    total % price != 0 -> QtyRead(null, false)
    // Total 은 있는데 이 줄의 칸이 0 → 다른 줄에 들어감 (귀환과 혈맹 귀환은 값이 같음)
    total > 0 && cell == 0 -> QtyRead(null, false)
    else -> QtyRead(total / price, true)
}

/** 물건 하나를 처음부터 다시 사 보는 횟수 (Doo 12/23 "3번해야지") · 비우스에서 한 번에 사는 최대 개수 */
const val BUY_TRIES = 3

internal fun sameBuyValues(count: Int, price: Int?, cell: Int?, unit: Int?, total: Int?): Boolean =
    count > 0 && price != null && price > 0 && cell == count && unit == price &&
        total != null && total.toLong() == price.toLong() * count
const val BIUS_MAX = 999

/**
 * 입력한 뒤 읽은 개수 [got]로 사도 되는지. [want]와 같을 때만.
 * [partial] (개인 상점) = 다른 방식으로 다시 넣어도 앞([last])과 똑같이 적게 들어가면 파는 사람이 가진 전부이므로 그만큼만 삼
 */
fun qtyAccepted(want: Int, got: Int?, last: Int?, partial: Boolean): Boolean =
    got == want || (partial && got != null && got in 1 until want && got == last)
