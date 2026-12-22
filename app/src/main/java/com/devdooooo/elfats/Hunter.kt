package com.devdooooo.elfats

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 사이클을 멈춰야 하는 상황 (msg = 사용자에게 보여줄 이유) */
/** fatal = 다시 시도해도 소용없음 (사망·연결 끊김) → 바로 멈추고 알림 */
class Stop(val msg: String, val done: Boolean = false, val fatal: Boolean = false) : Exception(msg)

/** 오렌 설벽에서 맞아서 피신해야 함 */
class Danger(val hp: Int) : Exception("HP $hp%")

/** 일반 모드 입장 실패 → 헤매지 않고 바로 귀환 */
class EntryFail(val msg: String) : Exception(msg)

/** 캐릭터 사망 → 리스타트 후 기다렸다가 처음부터 */
class Died(val msg: String) : Exception(msg)

/**
 * 요정 ATS 사이클 (턴사냥 아님 — 화살을 챙겨 ATS를 계속 돌림)
 *   [마을]  판매(날빠·마물) → 구매(뚱빨·화살·축순) → 어스   (장비 세트·버프 없음 — 버프는 ATS 안에서)
 *   [이동]  ATS 던전: 축순 → 기억 목록 첫 줄 → 공간의 일그러짐 → 입장 (최대한 빠르게, 실패하면 바로 귀환)
 *           필드: 축순 → 기억 목록 첫 줄 → 바로 ATS
 *           PC방: 말섬 여관 앞 오라클 → 입장
 *   [사냥]  ATS 켜기 → 화살·HP 감시, 디버프, 소울·힐
 *   [귀환]  HP 위험·화살 부족·디버프 → 말하는 두루마리 → 오렌 → [마을]
 *   [멈춤]  ATS 꺼짐·사냥 시간 → 말하는 섬 여관 → 'ATS 시간 확인' 알림
 *   [사망]  리스타트 → 15분 대기 → 처음부터
 */
class Hunter(private val svc: TapService) {

    private enum class Phase { REST, GO, ENTER, HUNT, BACK }

    /** 체험 사이클 서버 기록 (백그라운드) */
    private var licJob: Job? = null

    /** 오류가 이어진 시작 시각 (단계를 하나 끝내면 0으로) */
    private var errSince = 0L
    private val ERR_LIMIT_MS = 30_000L

    /** 30초 동안 계속 오류 → ATS 끄고 말하는 두루마리로 말하는 섬 여관 → 매크로 종료 */
    private suspend fun safeExit(msg: String) {
        DLog.i("⛔ 30초 동안 오류가 계속됨 → 말하는 두루마리 › 여관 › 종료"); DLog.shot("safe_exit", force = true)
        EventLog.add(svc, EventLog.Kind.FAIL, "30초 동안 오류 → 말하는 섬 여관으로 피신 후 종료 ($msg)")
        val moved = runCatching {
            setStatus("30초 동안 오류 → 말하는 섬 여관으로 이동")
            if (CaptureService.reading?.ats == true) { press(Spot.ATS, 300); waitFor(3000) { !it.ats } }
            if (!openTalk("TALK_INN")) false
            else if (!click(Spot.TALK_INN, 1500, 300, fallback = false)) false
            else arrive()
        }.getOrElse { DLog.i("  피신 중 오류: $it"); false }
        svc.onHuntEnded((if (moved) "30초 동안 오류가 계속돼서 말하는 섬 여관으로 이동하고 멈췄어요"
            else "30초 동안 오류가 계속돼서 멈췄어요 (여관 이동도 실패 — 캐릭터 위치를 확인하세요)") + "\n마지막 오류: $msg", false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    var turn = 0; private set
    var status = "대기"; private set
    private var keys: Map<Key, Vision.Hit> = emptyMap()
    // 리포트용: 사이클 시작(직전 사이클 끝) 시각, 사냥 시작·끝 시각, 사냥 시작 때 경험치 %
    private var turnStartAt = 0L
    private var huntStartAt = 0L
    private var huntEndAt = 0L
    private var expStart: Report.Exp? = null

    /** 경험치 % 를 3번 읽어 가장 많이 나온 값 */
    private suspend fun readExpStable(): Report.Exp? = withBarHidden { readExpStable0() }

    /**
     * 플로팅 바를 숨기고 바가 없는 새 화면이 두 장 들어온 뒤 [block] 실행 → 다시 보임 (턴사냥 v0.91.1과 같음).
     * 실행 중 바가 왼쪽 아래에 있어서 화면이 좁은 기기에선 경험치 숫자를 가릴 수 있음
     */
    private suspend fun <T> withBarHidden(block: suspend () -> T): T {
        svc.setBarHidden(true)
        try {
            val s0 = CaptureService.seq
            CaptureService.wantAt = now()
            val end = now() + 1500
            while (now() < end && CaptureService.seq < s0 + 2) pause(50)
            return block()
        } finally { svc.setBarHidden(false) }
    }

    private suspend fun readExpStable0(): Report.Exp? {
        val v = ArrayList<Report.Exp>()
        // 화면 복사를 자주 하도록 알리고 새 화면이 들어올 때까지 잠깐
        CaptureService.wantAt = now(); pause(600)
        repeat(3) {
            withContext(Dispatchers.Default) { Vision.readExp(svc) }?.let { v += it }
            pause(250)
        }
        if (v.isEmpty()) { DLog.i("  경험치 못 읽음 (${Vision.last["EXP"]} · 레벨 ${Vision.last["LEV"]})"); return null }
        return v.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
    }

    val running get() = job?.isActive == true
    /** 사냥터 밖(이동·입장 중) HP 감시 켜짐 */
    private var guardOn = false
    private var lowHits = 0
    /** 감시 시작 후 가장 높았던 HP (이보다 줄면 맞는 중) */
    private var guardHp = -1

    /** delay 대신: 기다리는 동안 오렌 설벽에서 HP가 떨어지면 Danger */
    private suspend fun pause(ms: Long) {
        // 화면 녹화가 꺼지면(알림에서 녹화 중지 등) 아무것도 못 보므로 바로 멈춤
        if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요 — ▶ 를 다시 눌러 녹화를 허용해 주세요")
        watchdog()
        if (!guardOn) { delay(ms); return }
        val end = now() + ms
        while (true) {
            watchdog()
            val r = CaptureService.reading
            // 이동·입장 중(여관 밖)에 진짜로 맞으면 → 여관으로 피신.
            // HP 바 판독은 축순·화면 전환 때 1~2% 흔들림 (v0.30.8 녹화: 실제 HP 398/518 그대로인데 78→76%로 읽혀 두 번 피신)
            //  → 기준 HP보다 6% 넘게 줄어든 판독이 3번 연속이거나, HP가 '피신 HP'(기본 50%) 이하일 때만
            if (r != null && r.zone != Zone.SAFE && r.hp > 0) {
                if (guardHp < 0 || r.hp > guardHp) guardHp = r.hp
                val hit = r.hp <= guardHp - 6 || (r.hp in 4..p.escapeHp.coerceIn(10, 95) && guardHp > p.escapeHp)
                if (hit) {
                    if (++lowHits >= 3) { lowHits = 0; val top = guardHp; guardHp = -1; DLog.i("  HP 감소 $top% → ${r.hp}%"); throw Danger(r.hp) }
                } else lowHits = 0
            } else lowHits = 0
            val left = end - now()
            if (left <= 0) return
            delay(minOf(left, 250))
        }
    }
    // ---------- 감시: 사망 · 퍼플 연결 끊김 ----------
    private var deadSince = 0L
    private var lostSince = 0L
    /** 이번 실행에서 HP 바를 제대로 읽은 적 있음 (위치가 틀려 늘 0 으로 읽히는 경우 사망으로 오인 방지) */
    private var hpSeen = false

    /** 기다리는 동안 계속 확인. 사망이나 연결 끊김이면 다시 시도하지 않고 바로 멈춤(fatal) */
    private fun watchdog() {
        val t = now()
        // 리포트 창이 게임을 가리고 있으면 HP·존을 못 읽음 → 사망·연결 끊김으로 보지 않음
        if (ReportActivity.covering()) { deadSince = 0L; lostSince = 0L; return }
        val r = CaptureService.reading
        // 사망: 게임 화면(존 글자 보임)인데 HP 바가 3초 넘게 비어 있음
        if (r != null && r.hp >= 10) hpSeen = true
        if (hpSeen && r != null && r.zone != Zone.UNKNOWN && r.hp == 0) {
            if (deadSince == 0L) deadSince = t
            else if (t - deadSince > 3000) {
                DLog.shot("dead", force = true)
                deadSince = 0L
                throw Died("💀 캐릭터가 죽은 것 같아요 (HP 0)")
            }
        } else deadSince = 0L
        // 연결 끊김: 화면이 30초 넘게 안 바뀜(게임은 계속 움직임) 또는 25초 넘게 게임 화면이 아님
        val frozen = CaptureService.frameAt > 0 && t - CaptureService.frameAt > 30_000
        // 존 글자를 못 읽어도 HP 바가 읽히거나 ATS 남은시간이 보이면 게임 화면임 (밤·눈밭에선 존 글자가 잘 안 읽힘)
        val notGame = r == null || (r.zone == Zone.UNKNOWN && !(r.ats && r.atsTime) && r.hp == 0)
        if (frozen || notGame) {
            if (lostSince == 0L) lostSince = t
            else if (frozen || t - lostSince > 25_000) {
                DLog.shot("lost", force = true)
                throw Stop(if (frozen) "📡 화면이 30초 동안 멈춰 있어요 — 퍼플 연결이 끊겼는지 확인하세요"
                    else "📡 25초 동안 게임 화면이 아니에요 — 퍼플 연결·재접속 창을 확인하세요", fatal = true)
            }
        } else lostSince = 0L
    }

    private val p get() = Prefs(svc)
    private fun now() = SystemClock.uptimeMillis()

    fun start() {
        if (running) return
        turn = 0
        deadSince = 0L; lostSince = 0L; hpSeen = false
        errSince = 0L; deaths = 0; entryFails = 0
        // 녹화 켜 둔 상태면 처음부터 한 사이클 끝날 때까지 녹화
        if (Recorder.armed && !Recorder.on) Recorder.start(svc)
        EventLog.add(svc, EventLog.Kind.START, "요정사냥 시작")
        job = scope.launch {
            while (true) {
                val msg: String
                try {
                    run()
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Died) {
                    // 사망: 리스타트 → N분 대기 → 처음(0번)부터 다시. 3번 죽으면 멈춤
                    guardOn = false
                    if (!afterDeath(e.msg)) return@launch
                    errSince = 0L
                    continue
                } catch (e: Stop) {
                    // 목표 달성·인증·화면 녹화 꺼짐은 다시 시도하지 않고 바로 멈춤
                    if (e.done || e.fatal || e.msg.startsWith("🔑") || !CaptureService.active) { svc.onHuntEnded(e.msg, e.done); return@launch }
                    msg = e.msg
                } catch (e: Throwable) {
                    msg = "오류: ${e.javaClass.simpleName} ${e.message ?: ""}"
                }
                // 오류 → 30초 동안은 지금 화면에서 다시 시도, 그래도 계속 오류면 말하는 섬 여관으로 피신 후 종료
                guardOn = false
                if (errSince == 0L) { errSince = now(); EventLog.add(svc, EventLog.Kind.FAIL, msg) }
                val sec = (now() - errSince) / 1000
                DLog.i("⚠ 오류 (${sec}초째): $msg"); DLog.shot("error")
                if (now() - errSince >= ERR_LIMIT_MS) {
                    safeExit(msg)
                    return@launch
                }
                setStatus("⚠ $msg → 다시 시도 (${sec}초/30초)")
                delay(3000)
            }
        }
    }

    /** 이번 실행에서 죽은 횟수 */
    private var deaths = 0
    /** 일반 모드 입장 연속 실패 횟수 */
    private var entryFails = 0

    /** 사망 처리: 리스타트 누르기 → N분 기다림. 계속해도 되면 true */
    private suspend fun afterDeath(msg: String): Boolean {
        deaths++
        DLog.i("💀 $msg (${deaths}번째)"); DLog.shot("dead", force = true)
        EventLog.add(svc, EventLog.Kind.FAIL, "$msg → 리스타트 후 ${p.deathWaitMin}분 대기 (${deaths}번째)")
        if (deaths >= 3) { svc.onHuntEnded("💀 이번 실행에서 3번 죽어서 멈췄어요 — 사냥터·설정을 확인해 주세요", false); return false }
        hpSeen = false; deadSince = 0L; lostSince = 0L
        setStatus("💀 사망 → 리스타트")
        runCatching {
            repeat(3) {
                click(Spot.RESTART, 3000, 800)
                if (waitFor(5000) { it.hp >= 10 }) return@runCatching
            }
            DLog.i("  리스타트 후에도 HP가 안 보임 — ${CaptureService.reading?.text()}")
        }
        val end = now() + p.deathWaitMin.coerceIn(0, 120) * 60_000L
        while (now() < end) {
            val left = (end - now()) / 1000
            setStatus("💀 리스타트 후 대기 ${left / 60}분 ${left % 60}초 남음")
            delay(1000)
        }
        hpSeen = false; deadSince = 0L; lostSince = 0L
        EventLog.add(svc, EventLog.Kind.START, "사망 대기 끝 → 처음부터 다시")
        return true
    }

    fun stop() {
        if (running) EventLog.add(svc, EventLog.Kind.STOP, "정지 (사용자)")
        Recorder.stop()
        job?.cancel()
        job = null
        setStatus("정지")
    }

    private fun setStatus(s: String) {
        if (s != status && !s.contains("사냥 · MP") && !s.contains("MP 회복 ")) { DLog.i("▶ $s"); DLog.step(s) }
        status = s
        svc.onStatus()
    }

    // ---------- 도우미 ----------
    private suspend fun read(): Reading {
        val end = now() + 3000
        while (now() < end) {
            CaptureService.reading?.let { return it }
            pause(200)
        }
        throw Stop("화면을 읽지 못했어요 — 퍼플 게임 화면(가로)에서 실행하세요")
    }

    // ---------- 화면 확인 대기 (고정 대기 대신, 원격 화면 지연 대비) ----------
    /** 화면 확인 간격 — 판독 주기라 시간 자체가 필요한 대기 */
    private val POLL = 150L

    /**
     * 행동 → 화면 확인. [timeout] 안에 [ok]가 맞으면 바로 true (기다리지 않고 진행).
     * 안 맞으면 행동을 다시 (최대 [tries]번). 그래도 안 되면 로그·화면 저장 후 false → 부른 쪽에서 건너뛰거나 멈춤
     */
    private suspend fun actUntil(what: String, timeout: Long, tries: Int = 3, act: suspend (Int) -> Unit, ok: suspend () -> Boolean): Boolean {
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
     * 말하는 두루마리 열기 → 목록에 [tpl] 줄이 보이면 true. 안 보이면 창 닫고 다시 (최대 3번, 한 번에 3.5초).
     * 예전: 누르고 1.2초 고정 대기 → 줄 찾기 4~5초
     */
    private suspend fun openTalk(tpl: String): Boolean {
        if (p.key(Spot.TALK_SCROLL) == Key.NONE) throw Stop("말하는 두루마리 버튼을 정해 주세요")
        return actUntil("말하는 두루마리 목록($tpl)", 3500,
            act = { n -> if (n > 1) closeWindows(); press(Spot.TALK_SCROLL, 0) },
            ok = { find(tpl) != null })
    }

    /**
     * 순간이동 도착 확인: [cond](기본 안전존)이 맞고, 그 뒤 새 판독 3번 연속 맞을 때까지 (화면 전환이 끝난 것).
     * 예전: 안전존 확인 후 0.7~3초 고정 대기
     */
    private suspend fun arrive(ms: Long = 10_000, cond: (Reading) -> Boolean = { it.zone == Zone.SAFE }): Boolean {
        if (!waitFor(ms) { cond(it) }) return false
        var last: Reading? = CaptureService.reading; var n = 0
        val end = now() + 3000
        while (n < 3 && now() < end) {
            pause(POLL)
            val r = CaptureService.reading
            if (r != null && r !== last) { last = r; if (cond(r)) n++ else n = 0 }
        }
        return true
    }

    /** 목록이 멈출 때까지: [tpl] 위치가 두 번 연속 같으면 멈춘 것 (끌기 뒤 고정 대기 대신, 최대 [ms]) */
    private suspend fun waitStill(tpl: String, ms: Long = 2500) {
        var prev: List<Int>? = null
        val end = now() + ms
        while (now() < end) {
            val cur = withContext(Dispatchers.Default) { Vision.findAll(svc, tpl) }.map { it.top.toInt() }
            if (prev != null && cur.size == prev.size && cur.zip(prev).all { (a, b) -> abs(a - b) <= 2 }) return
            prev = cur; pause(250)
        }
    }

    /** cond 가 2번 연속 맞을 때까지 기다림. 시간 안에 안 되면 false */
    private suspend fun waitFor(ms: Long, cond: (Reading) -> Boolean): Boolean {
        // 화면이 멈춰 있으면 새 판독이 안 오므로 '같은 판독 객체'가 아니라 '조건이 0.4초 이상 계속 맞는지'로 판단
        val end = now() + ms
        var since = 0L
        while (now() < end) {
            val r = CaptureService.reading
            if (r != null && cond(r)) {
                if (since == 0L) since = now()
                if (now() - since >= 400) return true
            } else since = 0L
            pause(150)
        }
        DLog.i("  기다림 ${ms}ms 시간 초과 — 판독 ${CaptureService.reading?.text()}")
        return false
    }

    private suspend fun find(name: String): Vision.Hit? = withContext(Dispatchers.Default) { Vision.find(svc, name) }

    /** 퍼플 버튼 위치 찾기 (시작할 때 + 못 찾았을 때 한 번 더) */
    private suspend fun locateKeys() {
        setStatus("퍼플 버튼 찾는 중…")
        val found = withContext(Dispatchers.Default) { Vision.locateKeys(svc) }
        if (found.isNotEmpty()) {
            val scr = Util.screenSize(svc)
            Prefs(svc).saveKeyPos(found.mapValues { (_, h) -> h.x / scr.x to h.y / scr.y })
            keys = found
        } else {
            // 지금 화면에서 못 찾으면 [키찾기]로 저장해 둔 위치
            val scr = Util.screenSize(svc); val pr = Prefs(svc)
            keys = Key.BUTTONS.mapNotNull { k -> pr.keyPos(k)?.let { (fx, fy) -> k to Vision.Hit(fx * scr.x, fy * scr.y, 0.0) } }.toMap()
            DLog.i("  퍼플 버튼 못 찾음 → 저장된 위치 ${keys.size}개 사용")
        }
        DLog.i("  퍼플 버튼: " + keys.entries.joinToString(" ") { (k, h) -> "%s=%.2f@(%.0f,%.0f)".format(k.label, h.score, h.x, h.y) })
    }

    /**
     * 행동 실행: 정해 둔 퍼플 버튼을 누름 (위치 마커 모드면 마커).
     * 키가 '안 씀'이면 false.
     */
    /** 말하는 두루마리를 쓰려고 퀵슬롯 탭을 바꿨는지 (목록에서 고른 뒤 F1으로 되돌림) */
    private var tabDirty = false

    /** 퀵슬롯 F2·F3 탭 열기 (확인·사용할 때만. 다 쓰면 tabReset 으로 F1) */
    private suspend fun openTab(t: Int) {
        val sp = when (t) { 2 -> Spot.TALK_TAB; 3 -> Spot.TAB3; else -> return }
        if (press(sp, 400)) tabDirty = true
    }

    /**
     * 물건 개수 읽기 (모든 물건 같은 방식): 그 물건의 퀵슬롯 탭으로 바꿔서 칸 숫자를 읽고 → F1 탭으로 돌아옴
     */
    private suspend fun readStock(st: Stock): Int? {
        val pr = p
        val tab = pr.stTab(st); val slot = pr.stSlot(st)
        // 탭 바꾼 뒤 칸 숫자가 바뀌는 최소 시간 — 지금 탭이 몇 번인지 확인할 그림이 없어서 고정 (캡처 필요: 퀵슬롯 탭 표시)
        if (tab != 1) { openTab(tab); pause(300) }
        CaptureService.wantAt = now(); pause(300)
        var n = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(slot)) }
        if (n == null) { pause(400); n = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(slot)) } }
        DLog.i("  ${st.label} 개수 (F$tab 탭 F$slot): ${n ?: "못 읽음"} (${Vision.last["SLOT"]})")
        tabReset()
        return n
    }

    /** 개수 읽기 — 못 읽으면 한 번 더 (못 읽은 채로 '0개'로 보고 괜히 사러 가지 않게) */
    private suspend fun readStockSure(st: Stock): Int? {
        readStock(st)?.let { return it }
        pause(300)
        return readStock(st)
    }

    /** '이 개수 이하'면 삼 — 화살은 사냥 중 귀환 기준(arrowMin)보다 낮지 않게 (귀환해 놓고 안 사는 일 없게) */
    private fun buyMin(st: Stock): Int = if (st == Stock.ARROW) maxOf(p.stMin(st), p.arrowMin) else p.stMin(st)

    /** 살 개수: '이 개수 이하'면 유지 개수까지 모자란 만큼 (아니면 0) */
    private fun needOf(st: Stock, have: Int?): Int {
        val pr = p
        val cur = have ?: 0
        if (cur > buyMin(st)) return 0
        return (pr.stKeep(st) - cur).coerceIn(0, 9999)
    }

    /** 퀵슬롯 탭 되돌리기 (F1) */
    private suspend fun tabReset() {
        if (!tabDirty) return
        tabDirty = false
        press(Spot.TAB_RESET, 300)
    }

    private suspend fun press(s: Spot, after: Long = 700): Boolean {
        // 말하는 두루마리(F2 탭 F9) · 축순(F2 탭 F11): 그 탭으로 바꾸고 누른 뒤, 목록에서 고르면 F1 탭으로 되돌림
        if (s == Spot.TALK_SCROLL && p.isOn(Spot.TALK_TAB) && p.key(s) != Key.NONE) { openTab(2); }
        if (s == Spot.TELEPORT && p.key(s) != Key.NONE) openTab(p.stTab(Stock.TELE))
        if (s == Spot.WHET && p.key(s) != Key.NONE) openTab(2)
        when (val k = p.key(s)) {
            Key.NONE -> return false
            Key.POS -> { DLog.i("  [${s.short}] 위치 마커"); svc.tapSpot(s) }
            else -> {
                var h = keys[k]
                if (h == null) { locateKeys(); h = keys[k] }
                if (h == null) throw Stop("퍼플 '${k.label}' 버튼을 화면에서 못 찾았어요 — 퍼플 버튼 배치에 ${k.label}가 있는지, 설정의 ${s.label} 버튼을 확인하세요")
                DLog.i("  [${s.short}] 퍼플 ${k.label}")
                svc.tap(h.x, h.y)
            }
        }
        pause(after)
        return true
    }

    /**
     * 화면에서 이미지를 찾아 누름. timeout 안에 못 찾으면 마커 위치를 누름(fallback=true) 또는 false.
     */
    private suspend fun click(s: Spot, timeout: Long, after: Long = 700, fallback: Boolean = true, double: Boolean = false): Boolean {
        val r = clickRaw(s, timeout, after, fallback, double)
        // 두루마리 목록에서 위치를 골랐으면 퀵슬롯 F1 탭으로 되돌림
        if (s.name.startsWith("TALK_") || s == Spot.BOOKMARK) tabReset()
        return r
    }

    private suspend fun clickRaw(s: Spot, timeout: Long, after: Long, fallback: Boolean, double: Boolean): Boolean {
        val name = s.tpl ?: run { if (double) svc.doubleTapSpot(s) else svc.tapSpot(s); pause(after); return true }
        val end = now() + timeout
        while (true) {
            val h = find(name)
            if (h != null) {
                DLog.i("  [${s.short}] 이미지 찾음 %.2f".format(h.score))
                if (double) svc.doubleTap(h.x, h.y) else svc.tap(h.x, h.y)
                pause(after)
                return true
            }
            if (now() >= end) break
            pause(150)
        }
        DLog.i("  [${s.short}] 이미지 못 찾음 ${timeout}ms — 최고 ${Vision.last[name]}")
        DLog.shot("notfound_$name")
        if (!fallback) return false
        setStatus("$status (이미지 못 찾음 → 마커 위치)")
        if (double) svc.doubleTapSpot(s) else svc.tapSpot(s)
        pause(after)
        return true
    }

    // ---------- 전체 흐름 ----------
    /** 존 글자가 두 번 연속 같게 읽힐 때까지 다시 읽음 (최대 3초). 못 읽으면 null + 점수 기록 */
    private suspend fun rereadZone(): Reading? {
        var prev: Reading? = CaptureService.reading; var same = 0
        val end = now() + 3000
        while (now() < end) {
            pause(POLL)
            val r = CaptureService.reading ?: continue
            if (r === prev) continue
            same = if (r.zone != Zone.UNKNOWN && r.zone == prev?.zone) same + 1 else 0
            prev = r
            if (same >= 1) { DLog.i("  다시 읽음: ${r.text()} [${ZoneReader.last}]"); return r }
        }
        DLog.i("  존 글자를 다시 읽어도 못 읽음 [${ZoneReader.last}]"); DLog.shot("zone_unknown", force = true)
        return null
    }

    /** 시작할 때 세이프티존을 못 찾음 → 말하는 두루마리 › 말하는 섬 여관. 도착하면(또는 잠깐 기다린 뒤) 바로 시작 */
    private suspend fun innThenStart() {
        setStatus("시작 · 세이프티존 못 찾음 → 말하는 섬 여관")
        EventLog.add(svc, EventLog.Kind.INFO, "시작: 세이프티존을 못 찾음 → 말하는 섬 여관으로 가서 시작")
        if (!openTalk("TALK_INN") || !click(Spot.TALK_INN, 1500, 300, fallback = false))
            throw Stop("세이프티존을 못 찾았고, 두루마리 목록에서 '말하는 섬 › 여관'도 못 찾았어요")
        waitFor(5000) { it.zone == Zone.SAFE }   // 화면이 바뀌는 동안만 — 못 읽어도 멈추지 않고 시작
    }

    private suspend fun run() {
        val pr0 = p
        val scr = Util.screenSize(svc)
        DLog.i("===== 시작 v${Updater.currentName(svc)} (빌드 ${Updater.currentCode(svc)}) 화면 ${scr.x}x${scr.y} · 키 " +
            Spot.values().filter { it.isAction }.joinToString(" ") { "${it.short}=${pr0.key(it).label}" } +
            " · HP귀환${pr0.hpReturn} 화살귀환${pr0.arrowMin} 심연${pr0.huntAbyss} 디버프${pr0.debuffMode}")
        var first = read()
        DLog.i("  첫 판독: ${first.text()} [${ZoneReader.last}]")
        DLog.shot("start", force = true)
        turnStartAt = now(); expStart = null
        locateKeys()
        val needKeys = Spot.values().filter { it.isAction && it != Spot.INVEN }.map { p.key(it) }.filter { it.tpl != null }.toSet()
        val lost = needKeys.filter { it !in keys }
        if (lost.isNotEmpty()) {
            throw Stop("퍼플 버튼을 못 찾았어요: ${lost.joinToString(", ") { it.label }} — 퍼플 버튼 배치를 확인하거나 설정에서 다른 키를 고르세요")
        }
        // 시작할 때 ATS가 이미 돌고 있고 사냥터(컴뱃존/ATS 남은시간) 안이면 → 마을 준비·입장 없이 바로 3번(사냥 관리)
        resumeHunt = false
        // 지난 실행에서 남은 '오렌 도착' 표시는 믿지 않음 (멈춘 뒤 캐릭터를 움직였을 수 있음) — v0.32.0 녹화: 오렌 마을 다른 자리에서 비우스 좌표만 누름
        atOren = false
        fun hunting(r: Reading) = r.ats && (r.zone == Zone.COMBAT || r.zone == Zone.UNKNOWN || r.atsTime || (pr0.field && r.zone == Zone.NORMAL))
        var resume = hunting(first)
        // 처음에 떠 있는 창(인벤토리·상점·대화창 등)을 ESC 3번으로 닫고 시작 — 창이 가리면 개수·NPC를 못 찾음 (v0.32.3 녹화: 인벤토리 열린 채 시작)
        if (!resume) {
            keys[Key.ESC]?.let { e ->
                setStatus("시작 · ESC로 떠 있는 창 닫기")
                repeat(3) { svc.tap(e.x, e.y); pause(350) }
            }
            // 창을 닫은 뒤 존을 다시 읽음 (첫 판독은 창에 가렸을 수 있음, v0.37.3 리포트)
            rereadZone()?.let { first = it }
            resume = hunting(first)
        }
        if (resume) {
            if (!License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
            EventLog.add(svc, EventLog.Kind.INFO, "시작: ATS가 사냥터에서 돌고 있음 → 바로 사냥 관리")
            resumeHunt = true
        }
        var fromInn = false
        var phase = if (resume) Phase.HUNT else when (first.zone) {
            Zone.COMBAT -> Phase.HUNT
            Zone.NORMAL -> if (pr0.field) Phase.HUNT else Phase.ENTER
            Zone.SAFE -> Phase.REST
            // 세이프티존을 못 찾음 → 말하는 두루마리로 말하는 섬 여관 → 바로 평소 순서대로 시작 (Doo 12/22)
            Zone.UNKNOWN -> { innThenStart(); fromInn = true; Phase.REST }
        }
        while (true) {
            phase = when (phase) {
                Phase.REST -> {
                    if (turn == 0 && !License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                    // 처음 시작(마을)일 때는 늘 F1 탭 → 말하는 두루마리로 오렌 텔레포터부터 (Doo: 빠지면 안 됨)
                    if ((turn == 0 || fromInn) && !atOren) {
                        fromInn = false
                        setStatus("시작 · F1 → 말하는 두루마리")
                        tabDirty = true; tabReset(); pause(250)
                        goTown()
                    }
                    restTown()
                    licJob?.join(); licJob = null
                    if (!License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                    Phase.GO
                }
                Phase.GO, Phase.ENTER -> {
                    guardOn = true; guardHp = -1; lowHits = 0
                    try {
                        val inside = phase == Phase.GO && p.pcRoom && pcGo()
                        if (phase == Phase.GO && !p.pcRoom) teleport()
                        if (!inside && !p.field) enter()
                        entryFails = 0
                        EventLog.add(svc, EventLog.Kind.ENTER, "사냥터 입장 (${turn + 1}번째 사이클${if (p.pcRoom) " · PC방" else ""})")
                        Phase.HUNT
                    } catch (d: Danger) {
                        guardOn = false
                        escape(d.hp)
                        Phase.REST
                    } catch (f: EntryFail) {
                        // 대기 PK가 포탈 앞을 지킬 수 있음 → 헤매지 않고 바로 귀환
                        guardOn = false
                        entryFails++
                        EventLog.add(svc, EventLog.Kind.FAIL, "입장 실패 → 바로 귀환 (${f.msg}, 연속 ${entryFails}번)")
                        // Doo: 포탈 앞엔 적이 늘 기다림 → 실패하면 바로 귀환 → 축순으로 다시 (최대 3번), 3번 다 실패면 마을에서 멈춤
                        goTown()
                        if (entryFails >= 3) throw Stop("입장이 3번 연속 안 돼서 마을에서 멈췄어요 — ${f.msg}", fatal = true)
                        setStatus("${turn + 1}사이클 · 입장 실패 ${entryFails}번 → 축순으로 다시")
                        Phase.GO
                    } finally { guardOn = false }
                }
                Phase.HUNT -> {
                    debuffBack = false
                    hunt(); huntEndAt = now()
                    EventLog.add(svc, EventLog.Kind.RETURN, "귀환 — $backReason (사냥 ${(huntEndAt - huntStartAt) / 60_000}분)")
                    Phase.BACK
                }
                Phase.BACK -> {
                    goTown()
                    if (debuffBack) waitDebuffGone()
                    turn++
                    if (Recorder.on && Recorder.armed) { Recorder.armed = false; Recorder.stop(); DLog.i("  🎥 한 사이클 완료 → 녹화 끝") }
                    licJob = scope.launch(Dispatchers.IO) { runCatching { License.addTrialTurn(svc) } }   // 기다리지 않음
                    if (!License.isLicensed(svc)) DLog.i("  체험 ${License.trialUsed(svc)}/${License.TRIAL_TURNS}사이클")
                    // 리포트: 여관 도착 후 경험치 읽어서 이번 사이클 획득량 기록
                    val e0 = expStart
                    val e1 = if (e0 != null) readExpStable() else null
                    val g = if (e0 != null && e1 != null) Report.gain(e0, e1) else null   // 줄었으면 판독 실수 → 기록 안 함
                    if (e0 != null && e1 != null && g != null) {
                        Report.add(svc, Report.Turn(System.currentTimeMillis(), now() - turnStartAt, (huntEndAt - huntStartAt).coerceAtLeast(0), g, e0, e1))
                        DLog.i("  리포트: 경험치 ${e0.text()} → ${e1.text()} (${Report.pct(g)}) 사이클 %d초 사냥 %d초".format((now() - turnStartAt) / 1000, (huntEndAt - huntStartAt) / 1000))
                    } else if (e0 != null && e1 != null) DLog.i("  리포트: 경험치가 줄어 보임 ${e0.text()} → ${e1.text()} → 기록 안 함")
                    turnStartAt = now(); expStart = null
                    if (p.maxTurns in 1..turn) throw Stop("목표 ${turn}사이클 완료", done = true)
                    Phase.REST
                }
            }
            errSince = 0L   // 단계를 하나 끝냄 = 정상 → 오류 시간 초기화
        }
    }

    /** 이동·입장 중 맞음 → 여관으로 피신 (여관열쇠 → 없으면 말하는 두루마리로 말섬 여관 가서 열쇠 사서 방으로) */
    private suspend fun escape(hp: Int) {
        setStatus("${turn + 1}사이클 · HP 감소(${hp}%) → 여관으로 피신")
        DLog.i("  이동 중 HP ${hp}% → 여관으로 피신"); DLog.shot("escape", force = true)
        EventLog.add(svc, EventLog.Kind.HIT, "이동 중 공격받음 (HP ${hp}%) → 마을로 피신")
        goTown()
    }

    // ---------- 마을: 정리(판매·구매) + 어스 → 바로 출발 (버프는 ATS 안에서 하니까 안 씀) ----------
    private suspend fun restTown() {
        // 무기 손상 → 숫돌(손상도만큼) 사서 수리부터, 손상도가 없어지면 재정비(판매·구매) 시작
        if (dmgNeed > 0) repairTrip()
        town()
        earthParty()
    }

    /** 디버프로 귀환함 → 디버프가 풀릴 때까지 마을에서 기다림 (풀리면 마을 준비부터) */
    private var debuffBack = false
    private suspend fun waitDebuffGone() {
        debuffBack = false
        val end = now() + p.debuffWaitMin.coerceIn(1, 60) * 60_000L
        var clear = 0
        while (true) {
            val d = withContext(Dispatchers.Default) { Debuff.detect(svc) }
            if (d == null) { if (++clear >= 3) { EventLog.add(svc, EventLog.Kind.DEBUFF, "디버프 풀림 → 마을 준비부터 다시"); return } } else clear = 0
            if (now() > end) throw Stop("귀환 후 ${p.debuffWaitMin}분이 지나도 디버프($d)가 안 풀려요")
            setStatus("마을 · 디버프${d?.let { "($it)" } ?: ""} 풀리기 기다림")
            pause(1000)
        }
    }

    /** ATS 꺼짐·사냥 시간: ATS 끄기 → 말하는 두루마리 › 말하는 섬 여관 → 멈추고 알림 */
    private suspend fun innAndStop(why: String): Nothing {
        val msg = "$why — ATS 시간을 확인해주세요"
        DLog.i("⛔ $msg → 말하는 섬 여관"); DLog.shot("inn_stop", force = true)
        EventLog.add(svc, EventLog.Kind.FAIL, "$msg (말하는 섬 여관으로 이동 후 멈춤)")
        var moved = false
        runCatching {
            if (read().ats) { setStatus("ATS 끄기"); press(Spot.ATS, 300); waitFor(3000) { !it.ats } }
            repeat(2) {
                if (moved) return@repeat
                setStatus("말하는 두루마리 → 말하는 섬 여관")
                if (openTalk("TALK_INN") && click(Spot.TALK_INN, 1500, 300, fallback = false)) moved = arrive()
                else closeWindows()
            }
        }.onFailure { if (it is CancellationException) throw it; DLog.i("  여관 이동 중 오류: $it") }
        throw Stop(if (moved) "⏰ $msg (말하는 섬 여관으로 이동했어요)" else "⏰ $msg (여관 이동 실패 — 캐릭터 위치를 확인하세요)", fatal = true)
    }

    /** 채팅 줄에서 글자(템플릿)를 찾은 위치(위쪽 y)들 */
    private suspend fun chatHits(name: String): List<Float> = withContext(Dispatchers.Default) { Vision.findAll(svc, name) }.map { it.top }

    /** 처음 본 줄(기존 줄보다 아래 = 새 채팅)이 있는지. 채팅은 새 줄이 아래에 생기고 위로 밀림 */
    private fun isNew(now: List<Float>, base: List<Float>): Boolean {
        if (now.isEmpty()) return false
        if (base.isEmpty()) return true
        return now.size > base.size || now.max() > base.max() + 6
    }

    /**
     * 어스 파티: 말하는 두루마리 › [켄트] 잡화 상인 → 파티 초대 키(F5)
     *  → 3초 안에 '파티에 들어왔습니다' 없으면 다시 초대 (3번까지, 안 되면 건너뜀)
     *  → 들어오면 '블레스 오브 어스' + '파티를 떠났습니다/해산했습니다'(강퇴)까지 기다림 → 출발
     */
    private suspend fun earthParty() {
        val pr = p
        if (!pr.partyOn || !pr.isOn(Spot.PARTY)) return
        setStatus("어스 · 말하는 두루마리 → 켄트")
        if (!openTalk("TALK_KENT") || !tapTpl("TALK_KENT", 1500, 300)) {
            EventLog.add(svc, EventLog.Kind.FAIL, "어스 건너뜀 — 두루마리 즐겨찾기에서 '[켄트] 잡화 상인'을 못 찾음")
            closeWindows(); return
        }
        arrive()
        // 이미 채팅에 있던 줄 (예전 파티 기록)
        val baseJoin = chatHits("PARTY_JOIN")
        val baseLeft = chatHits("PARTY_LEFT"); val baseEnd = chatHits("PARTY_END"); val baseEarth = chatHits("PARTY_EARTH")
        var joined = false
        for (n in 1..3) {
            setStatus("어스 · 파티 초대 ($n/3)")
            // F2(퀵슬롯 탭) → F5(초대) → 어스 요정 누르기(타겟) → F1(탭 되돌리기)
            press(Spot.PARTY_TAB, 400)
            press(Spot.PARTY, 500)
            click(Spot.PARTY_TARGET, 1500, 400)
            press(Spot.PARTY_BACK, 300)
            val end = now() + 3000
            while (now() < end) {
                if (isNew(chatHits("PARTY_JOIN"), baseJoin)) { joined = true; break }
                pause(250)
            }
            if (joined) break
            DLog.i("  파티 수락 안 함 ($n/3) — ${Vision.last["PARTY_JOIN"]}")
        }
        if (!joined) { EventLog.add(svc, EventLog.Kind.INFO, "어스 요정이 파티를 3번 안 받음 → 건너뜀"); return }
        EventLog.add(svc, EventLog.Kind.INFO, "어스 요정 파티 참가")
        // 어스 받고 강퇴될 때까지
        var earth = false; var kicked = false
        val end = now() + pr.partyWaitSec.coerceIn(5, 300) * 1000L
        while (now() < end && !kicked) {
            setStatus("어스 · ${if (earth) "어스 받음 → 강퇴 기다림" else "어스 기다림"}")
            if (!earth && isNew(chatHits("PARTY_EARTH"), baseEarth)) earth = true
            if (isNew(chatHits("PARTY_LEFT"), baseLeft) || isNew(chatHits("PARTY_END"), baseEnd)) kicked = true
            pause(400)
        }
        EventLog.add(svc, if (earth) EventLog.Kind.INFO else EventLog.Kind.FAIL,
            (if (earth) "어스 받음" else "어스 못 봄") + (if (kicked) " · 강퇴됨 → 출발" else " · ${pr.partyWaitSec}초 동안 강퇴 안 됨 → 그냥 출발"))
    }

    /** 방금 두루마리로 오렌 텔레포터에 도착했는지 (비우스 좌표가 맞는 자리) */
    private var atOren = false

    /** 사냥터 → 말하는 두루마리 → 화살 사는 마을 (안전존 확인) */
    private suspend fun goTown() {
        atOren = false
        if (read().ats) { setStatus("ATS 끄기"); press(Spot.ATS, 300); waitFor(3000) { !it.ats } }
        repeat(3) { n ->
            setStatus("말하는 두루마리 → 화살 사는 마을 (${n + 1}/3)")
            // 목록에 마을 줄이 보일 때까지(최대 3번) → 이미지로 누름. 이미지를 못 찾으면 마커 위치(예전과 같음)
            val listed = openTalk("TALK_TOWN")
            click(Spot.TALK_TOWN, if (listed) 1500 else 0, 300)
            if (arrive()) { DLog.i("  오렌 도착"); atOren = true; return }
            DLog.i("  마을로 못 감 (${CaptureService.reading?.text()})"); DLog.shot("town_fail")
            closeWindows()
        }
        EventLog.add(svc, EventLog.Kind.FAIL, "말하는 두루마리로 마을 이동 실패")
        throw Stop("말하는 두루마리로 마을에 못 갔어요 — [위치] › 여관 가기 › '보충마을' 마커를 두루마리 목록의 마을 줄에 맞춰 주세요")
    }

    // ---------- 이동 ----------
    private suspend fun teleport() {
        var noList = 0
        var bought = false
        repeat(4) {
            setStatus("${turn + 1}사이클 · 축순 → ##버땅12시")
            press(Spot.TELEPORT, 400)
            // 기억 목록 줄은 더블 터치해야 이동함 (목록이 뜨는 즉시 찾음)
            val listed = click(Spot.BOOKMARK, 3000, 300, fallback = false, double = true)
            if (!listed) {
                noList++
                // 축순을 눌러도 기억 목록이 2번 안 뜸 → 축순이 없는 것 → 구매 (한 번만)
                if (noList >= 2 && p.autoBuy && !bought) {
                    closeWindows()
                    val have = readStock(Stock.TELE)
                    if (have != null && have > 0) throw Stop("축순이 ${have}장 있는데 기억 목록이 안 열려요 — 퍼플 버튼 탭의 축순 키(F2 탭 F11)·기억 목록 첫 줄을 확인하세요")
                    bought = true
                    DLog.i("  축순 기억 목록이 2번 안 열림 + 개수 ${have ?: "못 읽음"} → 구매")
                    buyScrollsOrStop(p.stKeep(Stock.TELE) - (have ?: 0))
                    return@repeat
                }
                if (bought || !p.autoBuy) { svc.doubleTapSpot(Spot.BOOKMARK); pause(300) } else return@repeat
            }
            if (waitFor(10_000) { it.zone == Zone.NORMAL || it.zone == Zone.COMBAT }) { pause(150); return }
        }
        throw Stop("축순 이동이 안 돼요 — 축순 버튼·기억 목록 첫 줄(사냥터 이름, 다르면 [위치] › 📷 등록)을 확인하세요")
    }

    // ---------- 축순 구매 (트리아 중앙 시장 → 상점 검색 → 가장 싼 축순 → 개인 상점에서 구매) ----------
    /** 이미지가 나올 때까지 기다렸다가 누름 */
    private suspend fun tapTpl(name: String, timeout: Long, after: Long = 600, double: Boolean = false): Boolean {
        val end = now() + timeout
        while (true) {
            val h = find(name)
            if (h != null) {
                DLog.i("  [$name] 찾음 %.2f".format(h.score))
                if (double) svc.doubleTap(h.x, h.y) else svc.tap(h.x, h.y)
                if (name.startsWith("TALK_")) { pause(300); tabReset() }
                pause(after); return true
            }
            if (now() >= end) break
            pause(150)
        }
        DLog.i("  [$name] 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("buy_$name")
        return false
    }

    private suspend fun waitTpl(name: String, timeout: Long): Boolean {
        val end = now() + timeout
        while (now() < end) { if (find(name) != null) return true; pause(200) }
        return false
    }

    /** 보낸 뒤 키보드(입력칸)가 닫힐 때까지 (예전 0.7초 고정). 2.5초 안에 안 닫히면 직접 닫고 닫혔는지 확인 */
    private suspend fun keyboardGone() {
        val end = now() + 2500
        while (now() < end) { if (svc.editField() == null) return; pause(POLL) }
        repeat(2) {
            svc.hideKeyboard()
            val e2 = now() + 1500
            while (now() < e2) { if (svc.editField() == null) return; pause(POLL) }
        }
        DLog.i("  키보드가 안 닫힘")
    }

    /** 화면 키보드 대신 입력칸에 바로 글자를 넣고 보냄 */
    private suspend fun typeText(text: String): Boolean {
        val end = now() + 3000
        while (svc.editField() == null) { if (now() > end) { DLog.i("  입력칸이 안 열림"); return false }; pause(150) }
        pause(200)
        if (!svc.inputText(text)) return false
        pause(300)   // 글자가 입력칸에 반영되는 시간 (확인 기준 없음)
        svc.submitText()
        keyboardGone()
        return true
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
    private val QTY_MODES = listOf("백스페이스 + 숫자 + 엔터", "숫자만 + 엔터", "0 앞 커서: 끝 0 빼고 + 엔터", "백스페이스 + 한 글자씩 + 엔터", "백스페이스 + 숫자 + 보내기 버튼")

    /** 개수 칸에서 누를 자리: 칸 가운데('0')에서 오른쪽으로 기준 화면 [off]px (▲ 버튼은 22px 오른쪽, +10은 ▲가 눌림) */
    private fun qtyTapX(cx: Float, rowH: Float, tplH: Float, off: Float = 4f) = cx + off * (rowH / tplH)

    /** 이번에 시도할 순서: 마지막으로 맞게 들어간 방식부터 */
    private fun qtyModeOrder(): List<Int> = (listOf(p.qtyMode) + QTY_MODES.indices).filter { it in QTY_MODES.indices }.distinct()

    /** 방식 2(끝 0 빼고)는 10 단위만 됨 → 실제로 칸에 들어갈 개수 */
    private fun qtyFor(want: Int, mode: Int) = if (mode == 2) ((want + 5) / 10 * 10).coerceIn(10, 990) else want

    /**
     * 개수 칸을 눌러서 퍼플 키보드(입력칸)를 엶. '0' 오른쪽 끝을 누르고, 안 열리면 조금씩 왼쪽을 다시 누름.
     * ▲가 눌려 칸이 1 이 되면 false (부른 쪽에서 취소하고 다시)
     */
    private suspend fun openQty(cx: Float, cy: Float, rowH: Float, tplH: Float): Boolean {
        val k = rowH / tplH
        // 1순위: 그 줄의 물건 그림을 누름 → 줄이 골라지고 커서가 '0' 뒤로 가면서 키보드가 뜸 (Doo 녹화 152921)
        //        그림 가운데 = 개수 칸에서 왼쪽 302px, 위로 21px (기준 화면)
        for (off in listOf(Float.NaN, 4f, 1f, -2f)) {
            if (off.isNaN()) svc.tap(cx - 302f * k, cy - 21f * k) else svc.tap(qtyTapX(cx, rowH, tplH, off), cy)
            val end = now() + 1800
            while (now() < end) { if (svc.editField() != null) { pause(200); return true }; pause(150) }
            CaptureService.wantAt = now(); pause(400)
            val got = withContext(Dispatchers.Default) { Vision.readShopQty(svc, cx, cy) }
            DLog.i("  ${if (off.isNaN()) "물건 그림" else "개수 칸 +${off}px"} 눌렀는데 키보드 안 뜸 (칸 ${got ?: "못 읽음"})")
            if (got != null && got != 0) { DLog.shot("qty_up", force = true); return false }   // ▲ 눌림
        }
        return false
    }

    private suspend fun typeWith(text: String, mode: Int): Boolean {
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
        pause(300)   // 글자가 입력칸에 반영되는 시간 (확인 기준 없음)
        if (mode == 4) { if (!svc.submitByButton()) svc.submitText() } else svc.submitText()
        keyboardGone()
        return true
    }

    /**
     * 상점 개수 칸에 [want] 입력 ([mode] 방식) → Buy 누르기 전에 칸 숫자를 읽어서 확인.
     * 맞으면 그 방식을 기억하고 true. 다르거나(예: 100 → 999) 못 읽으면 false → 부른 쪽에서 취소하고 다음 방식으로
     */
    /** 마지막 개수 입력 실패 이유: true = 칸에 틀린 숫자가 들어감(입력 방식 문제), false = 입력칸이 안 열리는 등 (방식과 상관없음) */
    private var qtyWrongValue = false

    private suspend fun typeQty(x: Float, y: Float, want: Int, what: String, mode: Int): Boolean {
        qtyWrongValue = false
        if (!typeWith(want.toString(), mode)) { DLog.i("  개수 입력 실패"); if (svc.editField() != null) { svc.hideKeyboard(); pause(500) }; return false }
        // 입력 뒤 칸에 게임 커서 '|'가 깜빡이며 숫자 바로 옆에 붙음 ("16|") → 커서가 보일 때 읽으면 틀림 (v0.30.5 녹화).
        // 그래서 깜빡임 한 주기 넘게 여러 번 읽고, 한 번이라도 입력한 개수로 읽히면 맞음.
        var got: Int? = null
        val seen = ArrayList<String>()
        for (i in 0 until 6) {
            CaptureService.wantAt = now(); pause(if (i == 0) 500 else 260)
            val g = withContext(Dispatchers.Default) { Vision.readShopQty(svc, x, y) }
            seen += (g?.toString() ?: "?")
            if (g != null) got = g
            if (g == want) break
        }
        DLog.i("  $what 개수 칸 확인: 입력 $want → 칸 ${got ?: "못 읽음"} (읽은 값 ${seen.joinToString(",")} · ${Vision.last["QTY"]}) · 방식 $mode")
        if (got == want) {
            if (p.qtyMode != mode) { p.qtyMode = mode; EventLog.add(svc, EventLog.Kind.INFO, "개수 입력은 '${QTY_MODES[mode]}' 방식이 맞음 → 앞으로 이 방식") }
            return true
        }
        qtyWrongValue = true
        DLog.shot("qty_wrong", force = true)
        EventLog.add(svc, EventLog.Kind.FAIL, "$what 개수 칸이 ${got?.let { "${it}개" } ?: "안 읽힘"} (입력 ${want}개, '${QTY_MODES[mode]}') → 취소하고 다른 방식으로")
        return false
    }

    private suspend fun closeWindows() {
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400); svc.tap(it.x, it.y); pause(400) }
        tabReset()
    }

    /** 한 번 구매 시도. 성공하면 true */
    private suspend fun buyScrolls(want: Int): Boolean {
        val pr = p
        val cnt = want.coerceIn(1, 9999)
        setStatus("축순 구매 · 말하는 두루마리 → 트리아 중앙 시장")
        if (!openTalk("TALK_TRIA") || !tapTpl("TALK_TRIA", 1500, 300)) return false
        arrive()
        setStatus("축순 구매 · 상점 검색 열기")
        var opened = false
        repeat(3) {
            if (opened) return@repeat
            svc.tapSpot(Spot.SHOP_NPC)
            opened = waitTpl("SHOP_SEARCH", 3000)
        }
        if (!opened) { DLog.i("  상점 검색 창이 안 열림 (위치 › 여관 가기 › '상점검색' 마커 확인)"); DLog.shot("buy_nosearch"); return false }
        setStatus("축순 구매 · '순간이동' 검색")
        if (!tapTpl("SHOP_SEARCH", 2000, 500)) return false
        if (!typeText("순간이동")) return false
        if (!tapTpl("SUG_SCROLL", 4000, 900)) return false
        setStatus("축순 구매 · 축복만 보기")
        // '축복전체 ▾' 는 한 번 눌러서는 목록이 안 펼쳐질 때가 있음 → 펼쳐질 때까지 최대 3번
        var opened2 = false
        repeat(3) {
            if (opened2) return@repeat
            if (!tapTpl("FILT_BLESS", 3000, 300)) return false
            opened2 = waitTpl("FILT_OPT", 1500)
        }
        if (!opened2) { DLog.i("  '축복' 목록이 안 펼쳐짐"); DLog.shot("buy_nofilter"); return false }
        if (!tapTpl("FILT_OPT", 2000, 1200)) return false
        setStatus("축순 구매 · 가장 싼 축순 더블클릭 → 이동")
        // 맨 위(가장 싼) 축순 줄을 더블클릭 2번 → '이동하시겠습니까? (y/n)' → Yes
        var asked = false
        repeat(2) {
            if (asked) return@repeat
            val row = waitHit("RES_ROW", 2500)
            if (row == null) { DLog.i("  검색 결과에 축순 줄이 없음 — 최고 ${Vision.last["RES_ROW"]}"); return@repeat }
            svc.doubleTap(row.x, row.y); pause(350)
            svc.doubleTap(row.x, row.y)
            asked = waitTpl("YES_NO", 3000)
        }
        if (!asked) { DLog.i("  '이동하시겠습니까' 가 안 뜸"); DLog.shot("buy_noyes"); return false }
        if (!tapTpl("YES_NO", 2000, 500)) return false
        if (!waitTpl("BUY_BTN", 10_000)) { DLog.i("  상점 창이 안 열림"); DLog.shot("buy_noshop"); return false }
        waitTpl("SHOP_ROW", 2000)   // 목록 줄이 그려질 때까지 (예전 0.6초 고정)
        setStatus("축순 구매 · ${cnt}개 입력")
        // 판매자 상점에서 축순이 어디 있는지 모르므로 이미지로 찾음 (없으면 목록을 넘기며 찾기)
        val row = findScrollInShop() ?: run { DLog.i("  상점에서 축순 모양 물건을 못 찾음 → 안 삼"); DLog.shot("buy_norow"); return false }
        svc.tap(row.x, row.y)   // 입력칸은 typeWith가 뜰 때까지 기다림 (예전 0.5초 고정)
        if (!typeWith(cnt.toString(), p.qtyMode.coerceIn(0, QTY_MODES.size - 1))) return false
        setStatus("축순 구매 · Buy")
        if (!tapTpl("BUY_BTN", 3000, 300)) return false
        if (!waitTpl("BUY_OK", 5000)) { DLog.i("  '구매에 성공하였습니다'가 안 보임"); DLog.shot("buy_nook"); return false }
        DLog.i("  🛒 축순 ${cnt}개 구매 성공")
        EventLog.add(svc, EventLog.Kind.BUY, "축순 ${cnt}개 구매 (트리아 중앙 시장)")
        setStatus("축순 ${cnt}개 구매 완료")
        val okEnd = now() + 2500
        while (now() < okEnd && find("BUY_OK") != null) pause(POLL)   // 완료 글이 사라질 때까지 (예전 0.8초 고정)
        return true
    }

    /** 상점 창에서 축순 줄 찾기: 줄(그림+이름) 일치 + 축순 그림 한 번 더 확인. 안 보이면 목록을 위로 넘김 */
    private suspend fun findScrollInShop(): Vision.Hit? {
        repeat(8) { n ->
            val rows = withContext(Dispatchers.Default) { Vision.findAll(svc, "SHOP_ROW") }
            val icons = withContext(Dispatchers.Default) { Vision.findAll(svc, "SCROLL_ICON") }
            for (r in rows) {
                // 같은 줄(세로 위치)에 축순 그림이 있어야 인정
                val ok = icons.any { abs(it.y - (r.top + r.h / 2)) < r.h && it.x < r.left + r.w / 3 }
                DLog.i("  상점 축순 줄 후보 %.2f (그림 확인 %s)".format(r.score, if (ok) "✓" else "✗"))
                if (ok) {
                    // 누를 곳: 줄 안 (템플릿 기준 67,28 — 이름 아래 가격 줄 근처)
                    val (sx, sy) = r.left + r.w * 67f / 242f to r.top + r.h * 28f / 30f
                    return Vision.Hit(sx, sy, r.score)
                }
            }
            if (n == 7) return null
            setStatus("축순 구매 · 상점 목록 넘겨서 찾는 중 (${n + 1})")
            val (x1, y1) = Vision.toDev(640f, 520f); val (x2, y2) = Vision.toDev(640f, 160f)
            svc.swipe(x1, y1, x2, y2)
            waitStill("SHOP_ROW")   // 목록이 멈출 때까지 (예전 0.9초 고정)
        }
        return null
    }

    /** 구매 2번까지 시도, 그래도 안 되면 말하는 섬 여관으로 가서 멈춤 */
    private suspend fun buyScrollsOrStop(want: Int) {
        repeat(2) { n ->
            if (buyScrolls(want)) return
            DLog.i("  축순 구매 실패 ${n + 1}/2")
            EventLog.add(svc, EventLog.Kind.FAIL, "축순 구매 실패 ${n + 1}/2")
            if (svc.editField() != null) { svc.hideKeyboard(); pause(500) }
            closeWindows()
        }
        setStatus("축순 구매 실패 → 말하는 섬 여관으로 이동")
        if (openTalk("TALK_INN") && click(Spot.TALK_INN, 1500, 300, fallback = false)) arrive()
        throw Stop("🛒 축순 구매에 실패해서 말하는 섬 여관으로 이동하고 멈췄어요 — 아데나·시장 화면을 확인하세요", fatal = true)
    }

    // ---------- PC방: 오라클로 이동 ----------
    /** 말하는 두루마리 → 말하는 섬 여관(앞) → 오라클 → 고른 사냥터 (→ 그림자 신전은 층 선택) → ATS 남은시간으로 입장 확인. 사냥터 안이면 true */
    private suspend fun pcGo(): Boolean {
        val d = p.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)
        val place = Prefs.PC_DUNGEONS[d]
        val dName = place.name
        var why = ""   // 마지막으로 막힌 곳 (멈출 때 알림에 보임)
        repeat(3) { tries ->
            // 오라클이 안 보이면(여관 방 안 등) 말하는 두루마리로 여관 앞으로
            if (find("ORA_NPC") == null) {
                setStatus("${turn + 1}사이클 · PC방 · 말하는 두루마리 → 말하는 섬 여관")
                if (!openTalk("TALK_INN") || !click(Spot.TALK_INN, 1500, 300, fallback = false)) { closeWindows(); return@repeat }
                arrive()
            }
            // 오라클 누르기 → '오라클:' 대화창
            setStatus("${turn + 1}사이클 · PC방 · 오라클 대화")
            var opened = false
            for (i in 0 until 3) {
                val npc = waitHit("ORA_NPC", 3000)
                if (npc == null) { DLog.i("  오라클 못 찾음 — 최고 ${Vision.last["ORA_NPC"]}"); DLog.shot("notfound_ORA_NPC"); break }
                svc.tap(npc.x, npc.y)
                if (waitHit("ORA_TITLE", 2500) != null) { opened = true; break }
            }
            if (!opened) { why = "오라클 대화창이 안 열림"; closeWindows(); return@repeat }
            // ATS 가능 사냥터 (노란 글씨) 줄
            val name = place.tpl
            setStatus("${turn + 1}사이클 · PC방 · $dName")
            var opt: Vision.Hit? = null
            val oEnd = now() + 2500
            while (opt == null && now() < oEnd) {
                val hits = withContext(Dispatchers.Default) { Vision.findAll(svc, name) }
                opt = hits.firstOrNull { Vision.isYellow(it) } ?: hits.firstOrNull()
                if (opt == null) pause(200)
            }
            if (opt == null) { DLog.i("  오라클 목록에서 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("notfound_$name"); why = "오라클 목록에 '$dName' 줄이 안 보임"; closeWindows(); return@repeat }
            svc.tap(opt.x, opt.y)
            // 이동 기다림 (여관 앞을 벗어남). 층 선택 창이 나오면 고른 층을, '발을 내딛는다'가 나오면 그것을 누름
            var end = now() + 10_000
            var floorTaps = 0
            while (now() < end) {
                if (read().zone != Zone.SAFE) break
                if (floorTaps < 3 && find("ORA_FLOOR_ASK") != null) {
                    if (place.floor == 0) {
                        // 층이 있는 줄 몰랐던 사냥터 → 아무 층이나 누르지 않고 화면을 남기고 멈춤
                        DLog.i("  '$dName' 다음에 층 선택 창이 나옴 — 앱이 모르는 창"); DLog.shot("pc_floor_$name")
                        closeWindows()
                        throw Stop("PC방 '$dName'은 층을 고르는 창이 한 번 더 나와서 멈췄어요 — 그 창을 캡처해서 보내 주세요", fatal = true)
                    }
                    setStatus("${turn + 1}사이클 · PC방 · $dName 선택")
                    if (tapFloor(place.floor)) { floorTaps++; end = now() + 10_000; pause(1200) } else pause(250)
                    continue
                }
                find("OPT_STEP")?.let { svc.tap(it.x, it.y); pause(1000) }
                pause(250)
            }
            DLog.i("  PC방 이동 후 ${read().text()} (시도 ${tries + 1})")
            if (read().zone == Zone.SAFE) {
                // 어느 창에서 막혔는지 남김
                why = when {
                    find("ORA_FLOOR_ASK") != null -> "층 선택 창에서 ${place.floor}층으로 못 넘어감"
                    find("ORA_TITLE") != null -> "'$dName'을 누른 뒤 오라클 창이 그대로 있음"
                    else -> "'$dName'을 눌렀지만 이동하지 않음"
                }
                DLog.i("  PC방 이동 실패: $why"); DLog.shot("pc_stuck_$name")
                closeWindows(); return@repeat
            }
            arrive(4000) { it.zone != Zone.SAFE }   // 내린 자리 화면이 자리 잡을 때까지 (예전 1.2초 고정)
            if (enteredByAts()) return true
            if (waitFor(6000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) return true
            return false   // 노멀존 등에 내림 → 원래 입장 과정(일그러짐)으로
        }
        throw Stop("PC방 오라클로 이동이 안 돼요${if (why.isEmpty()) "" else " ($why)"} — 여관 앞 오라클이 보이는지, PC방 혜택이 켜져 있는지 확인하세요")
    }

    /**
     * 층 선택 창에서 [floor]층 줄 누르기. '1층'과 '2층'은 숫자 하나만 달라서 줄 순서(위 = 1층)로 고르고,
     * 그 줄의 숫자를 '1층'·'2층' 그림 둘과 비교해 다른 층에 더 가까우면 누르지 않음. 눌렀으면 true
     */
    private suspend fun tapFloor(floor: Int): Boolean {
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

    private suspend fun waitHit(name: String, ms: Long): Vision.Hit? {
        val end = now() + ms
        while (true) {
            find(name)?.let { return it }
            if (now() >= end) return null
            pause(150)
        }
    }

    // ---------- 입장 ----------
    private suspend fun enter() {
        // 대기 PK가 포탈 앞을 지킬 수 있어서 최대한 빠르게: 한 번 해 보고 안 되면 바로 귀환 (EntryFail)
        repeat(1) {
            // 남은시간 글자는 ATS 아이콘이 켜져 있을 때만 믿음 (축순 이동 중 화면에서 잘못 잡힌 적 있음)
            // 존 글자는 화질이 나쁘면 잘못 읽힐 수 있음 → 두 번 연속 같아야 '이미 사냥터 안'으로 봄
            read().let { a -> if (a.zone == Zone.COMBAT || (a.ats && a.atsTime)) { pause(300); read().let { b ->
                if (b.zone == Zone.COMBAT || (b.ats && b.atsTime)) { DLog.i("  이미 사냥터 안 (${b.text()}) → 입장 건너뜀"); return } } } }
            if (!openPortal()) return@repeat
            val dg = p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)
            setStatus("${turn + 1}사이클 · ${Prefs.PORTAL_DUNGEONS[dg]} 선택")
            if (if (dg <= 1) pickOption(dg == 1) else pickShadow(dg - 2)) {
                setStatus("${turn + 1}사이클 · 발을 내딛는다")
                click(Spot.OPT_STEP, 4000, 100)
                // ATS 시작 버튼을 눌러서 'ATS 남은시간' 글자가 뜨면 ATS 사냥터에 들어온 것 (대기 PK 때문에 최대한 빨리)
                pause(350)
                if (enteredByAts()) return
                if (waitFor(5000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) { pause(300); return }
            }
        }
        throw EntryFail("공간의 일그러짐 대화가 안 열리거나, 오늘 이용 시간이 끝났을 수 있어요")
    }

    /** 발을 내딛은 뒤 ATS 켜기 → 5초 안에 'ATS 남은시간' 글자가 보이면 입장 확인 */
    private suspend fun enteredByAts(): Boolean {
        read().let { if (it.ats) return it.zone == Zone.COMBAT || it.atsTime }
        setStatus("${turn + 1}사이클 · ATS 켜기 → 남은시간 확인")
        press(Spot.ATS, 200)
        val ok = waitFor(5000) { it.ats && it.atsTime }
        DLog.i(if (ok) "  ATS 남은시간 보임 → ATS 사냥터 입장 ✓" else "  ATS 남은시간 안 보임 (존 ${CaptureService.reading?.zone?.label})")
        return ok
    }

    private suspend fun seen(name: String) = find(name) != null

    private suspend fun waitImage(name: String, ms: Long): Boolean {
        val end = now() + ms
        while (now() < end) { if (seen(name)) return true; pause(150) }
        return false
    }

    /**
     * 공간의 일그러짐 열기 — 포탈 앞엔 적이 늘 기다리니 오래 머물지 않음 (Doo):
     *  1) 이름표로 타원 자리를 잡고, 화면 2장을 비교해 몬스터·캐릭터에 가린 곳(어두움·진한 색·움직임)을 뺀 뒤
     *     가장자리·가림에서 가장 먼 점을 고름 (Vision.portalPick)
     *  2) 바로 다음 화면으로 한 번 더 골라서 그때도 비어 있으면 누름 (누르기 직전 재확인)
     *  3) 1.2초 안에 대화창 제목이 안 뜨면 다시 찾아 누름 (최대 3번, 약 4초)
     *  4) 그래도 안 되면 false → 바로 귀환 → 축순으로 다시 (최대 3번, run() 의 EntryFail)
     */
    private suspend fun openPortal(): Boolean {
        if (seen("PORTAL_TITLE")) return true
        setStatus("${turn + 1}사이클 · 공간의 일그러짐 누를 자리 찾는 중")
        if (tapPortal()) return true
        if (!portalLabelSeen) {
            // 이름표를 한 번도 못 찾음 → 예전 방식(보라 덩어리·일그러짐 이미지)으로 한 번만
            val c = scanPortal(wide = true).firstOrNull()
            DLog.i("  이름표 없음 → 색으로 찾은 후보 ${c?.let { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) } ?: "없음"}")
            if (c != null) {
                svc.tap(c.x, c.y)
                if (waitImage("PORTAL_TITLE", 1200)) return true
            }
        }
        DLog.i("  일그러짐 대화창 안 열림 (제목 ${Vision.last["PORTAL_TITLE"]})"); DLog.shot("portal_miss")
        return false
    }

    private class PFrame(val img: org.opencv.core.Mat, val lbl: Pair<Float, Float>)
    private var portalLabelSeen = false

    /** 새 화면 한 장 + 그 화면의 이름표 (기준 좌표). 이름표가 없으면 null */
    private suspend fun portalFrame(minGap: Long): PFrame? {
        val s0 = CaptureService.seq; val t0 = now()
        CaptureService.wantAt = t0
        while (now() - t0 < 600 && (CaptureService.seq == s0 || now() - t0 < minGap)) pause(30)
        return withContext(Dispatchers.Default) {
            val l = Vision.portalLabels(svc).firstOrNull() ?: Vision.portalLabels(svc, wide = true).firstOrNull() ?: return@withContext null
            val lc = Vision.toCanon(l.left, l.top)
            val img = Vision.colorCanon(svc) ?: return@withContext null
            PFrame(img, lc)
        }
    }

    /** 가린 곳을 뺀 자리를 두 번 연속 확인하고 누름 → 대화창 확인. 최대 3번 누름, 약 4초 */
    private suspend fun tapPortal(): Boolean {
        portalLabelSeen = false
        val end = now() + 4000
        var taps = 0; var misses = 0; var okBefore = false
        var prev: PFrame? = null
        try {
            while (now() < end && taps < 3) {
                val f = portalFrame(if (prev == null) 0 else 150)
                if (f == null) {
                    prev?.img?.release(); prev = null; okBefore = false
                    if (++misses >= 3) { DLog.i("  이름표 못 찾음 (${Vision.last["LABEL"]})"); break }
                    continue
                }
                portalLabelSeen = true
                val p0 = prev; prev = f
                if (p0 == null) continue
                val pk = withContext(Dispatchers.Default) { Vision.portalPick(p0.img, p0.lbl, f.img, f.lbl) }
                p0.img.release()
                DLog.i("  누를 자리 ${Vision.last["PICK"]}")
                if (pk == null || pk.free < Vision.PT_MIN_FREE) {
                    okBefore = false
                    setStatus("${turn + 1}사이클 · 일그러짐이 가려짐 → 다시 봄")
                    continue
                }
                // 누르기 직전 재확인: 바로 앞 화면에서도 비어 있었어야 누름 (지나가는 몬스터 피하기)
                if (!okBefore) { okBefore = true; continue }
                taps++
                DLog.i("  일그러짐 누름 ${taps}번째 (%.0f,%.0f · 여유 %.0f · 보임 %.0f%%)".format(pk.x, pk.y, pk.free, pk.vis * 100))
                svc.tap(pk.x, pk.y)
                if (waitImage("PORTAL_TITLE", if (taps == 1) 1200 else 1000)) { DLog.i("  일그러짐 대화창 열림 (${taps}번째)"); return true }
                if (taps == 1) setStatus("${turn + 1}사이클 · 대화창 안 뜸 → 다시 찾아 누름")
                // 캐릭터가 움직였을 수 있음 → 처음부터 두 장 다시
                prev?.img?.release(); prev = null; okBefore = false
            }
        } finally { prev?.img?.release() }
        return false
    }

    /** 화면 3장에서 일그러짐 후보: 보라 소용돌이 덩어리 (+ 근처에 일그러짐 이미지가 맞으면 가산점). 확실한 것만 점수순 */
    private suspend fun scanPortal(wide: Boolean = false): List<Vision.Hit> {
        data class C(var x: Float, var y: Float, var sum: Double, var n: Int)
        val list = ArrayList<C>()
        val scr = Util.screenSize(svc)
        val near = scr.x * 0.035f
        repeat(3) { frame ->
            val hits = withContext(Dispatchers.Default) {
                // 1순위: 이름표 '공간의 일그러짐' 글자 (밤에도 보임) → 그 아래 몸통
                val labels = Vision.portalLabels(svc, wide)
                if (labels.isNotEmpty()) {
                    DLog.i("    이름표=${Vision.last["LABEL"]}")
                    return@withContext labels.map { Vision.Hit(it.x, it.y, 2.0 + it.score) }
                }
                val blobs = Vision.portalBlobs(svc, wide)
                val tpl = Vision.findAll(svc, "PORTAL", if (wide) 0.5 else 0.6) + Vision.findAll(svc, "PORTAL2", if (wide) 0.5 else 0.6)
                DLog.i("    보라=${blobs.joinToString(" ") { "%.0f@(%.0f,%.0f)".format(it.score, it.x, it.y) }} 이미지=${tpl.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }}")
                // 보라 덩어리 점수 = 넓이/1000 (+ 근처 이미지 점수), 이미지만 0.72 이상이면 그것도 후보
                blobs.map { b ->
                    val t = tpl.filter { kotlin.math.abs(it.x - b.x) < near * 2 && kotlin.math.abs(it.y - b.y) < near * 2 }.maxOfOrNull { it.score } ?: 0.0
                    Vision.Hit(b.x, b.y, b.score / 1000.0 + t)
                } + tpl.filter { it.score >= (if (wide) 0.62 else 0.72) && blobs.none { b -> kotlin.math.abs(it.x - b.x) < near * 2 && kotlin.math.abs(it.y - b.y) < near * 2 } }
            }
            // 이름표를 확실하게(0.8 이상) 찾았으면 더 볼 것 없이 바로
            hits.firstOrNull { it.score >= 2.8 }?.let { return listOf(it) }
            for (h in hits) {
                val c = list.firstOrNull { kotlin.math.abs(it.x - h.x) < near && kotlin.math.abs(it.y - h.y) < near }
                if (c == null) list += C(h.x, h.y, h.score, 1) else { c.sum += h.score; c.n++ }
            }
            if (frame < 2) pause(200)
        }
        // 3장 중 2장 이상에서 보인 것만 (순간 반짝임·지나가는 몹 제외)
        return list.filter { it.n >= 2 }.sortedByDescending { it.sum }.map { Vision.Hit(it.x, it.y, it.sum / it.n) }
    }

    /**
     * 공간의 일그러짐 선택지 고르기. 같은 글자가 여러 줄이라
     *  - 심연: '…땅:심연' 줄
     *  - 땅: '…땅' 줄 중 노란 줄(고를 수 있는 줄) — 흰 줄과 심연 줄은 제외
     * 4초 안에 못 찾으면 false
     */
    /**
     * 그림자 신전 줄 고르기: 대화창의 흰 제목 '그림자 신전' 아래 노란 줄 중 [idx]번째(0부터).
     * 줄이 다 안 보이면 대화창을 위로 밀어 내림. 노란 줄은 색으로 찾아서 빠름.
     * 제목을 못 찾으면 '버림받은 자들의 땅:심연' 줄 아래 노란 줄 → 그래도 없으면 맨 밑까지 내린 뒤 마지막 노란 줄 3개.
     */
    private suspend fun pickShadow(idx: Int): Boolean {
        val end = now() + 6000
        var scrolls = 0
        var lastSig = ""
        var still = 0
        while (now() < end) {
            CaptureService.wantAt = now(); pause(60)
            val (lines, hdr, ab) = withContext(Dispatchers.Default) {
                val ls = Vision.yellowLines()
                val hd = Vision.findAll(svc, "SHADOW_HDR").filter { !Vision.isYellow(it) }.maxByOrNull { it.y }
                val a = Vision.findAll(svc, "OPT_ABYSS").maxByOrNull { it.y }
                Triple(ls, hd, a)
            }
            val below = when {
                hdr != null -> lines.filter { it.y > hdr.y + hdr.h * 0.4f }
                ab != null -> lines.filter { it.y > ab.y + ab.h * 0.6f }
                else -> null
            }
            DLog.i("  그신 고르기: 노란 줄 ${lines.size}개 · 제목 ${hdr?.let { "%.0f".format(it.y) } ?: "없음(${Vision.last["SHADOW_HDR"]})"} · 아래 ${below?.size ?: "?"}개 · 내림 $scrolls")
            var pick = if (below != null && below.size > idx) below[idx] else null
            // 더 안 내려가면(화면 그대로) 맨 밑 → 마지막 노란 줄 3개 중에서
            val sig = lines.joinToString(",") { "%.0f".format(it.y) }
            if (sig == lastSig) still++ else still = 0
            lastSig = sig
            if (pick == null && (still >= 1 || scrolls >= 3) && lines.size >= 3) pick = lines.takeLast(3)[idx]
            if (pick != null) {
                DLog.i("  ${Prefs.PORTAL_DUNGEONS[idx + 2]} 줄 누름 (%.0f,%.0f · 노란 비율 %.2f)".format(pick.x, pick.y, pick.score))
                svc.tap(pick.x, pick.y)
                pause(200)
                return true
            }
            // 대화창 글을 위로 한 번만 밀어 아래 줄 보이기 (한 번이면 그림자 신전 줄이 다 보임) — 끌고 멈췄다 떼서 관성 없이
            if (scrolls == 0) {
                val (x1, y1) = Vision.toDev(730f, 600f); val (x2, y2) = Vision.toDev(730f, 300f)
                svc.swipeHold(x1, y1, x2, y2, 350, 200); scrolls++
                pause(350 + 200 + 300)
            } else { scrolls++; pause(250) }
        }
        DLog.shot("shadow_fail")
        return false
    }

    private suspend fun pickOption(abyss: Boolean): Boolean {
        val end = now() + 4000
        while (now() < end) {
            val pick = withContext(Dispatchers.Default) {
                val ab = Vision.findAll(svc, "OPT_ABYSS")
                if (abyss) ab.firstOrNull { Vision.isYellow(it) } ?: ab.firstOrNull()
                else Vision.findAll(svc, "OPT_LAND")
                    .filter { l -> ab.none { kotlin.math.abs(it.y - l.y) < l.h / 2 } }
                    .firstOrNull { Vision.isYellow(it) }
            }
            DLog.i("  선택지 땅=${Vision.last["OPT_LAND"]} 심연=${Vision.last["OPT_ABYSS"]} → ${pick?.let { "%.0f,%.0f".format(it.x, it.y) } ?: "못 고름"}")
            if (pick != null) {
                svc.tap(pick.x, pick.y)
                pause(200)
                return true
            }
            pause(80)
        }
        DLog.shot("option_fail")
        return false
    }

    // ---------- 사냥 ----------
    private suspend fun ensureAts() {
        repeat(3) {
            if (read().ats) return
            setStatus("${turn + 1}사이클 · ATS 켜기")
            press(Spot.ATS, 300)
            if (waitFor(5000) { it.ats }) return
        }
        throw Stop("ATS가 켜지지 않아요 — ATS 버튼, 남은 ATS 시간을 확인하세요")
    }

    /**
     * ATS가 돌아가는 게 확인되면 바로 텔레포트 2번 (반드시).
     * 순간이동 주문서 개수(F1 탭 F11)가 줄었는지로 확인 → 안 줄었으면 다시 누름 (한 번에 최대 4번).
     * 개수를 못 읽으면 누르고 1.2초 기다리는 것으로 대신함.
     */
    private suspend fun teleTwiceAfterAts() {
        if (p.key(Spot.TELE) == Key.NONE) { DLog.i("  텔레포트 키 '안 씀' → ATS 직후 텔포 2번 못 함"); EventLog.add(svc, EventLog.Kind.FAIL, "ATS 직후 텔포 2번: 텔레포트 키가 '안 씀'이에요"); return }
        waitFor(3000) { it.ats && (it.atsTime || it.zone == Zone.COMBAT) }
        var before = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(p.stSlot(Stock.TP))) }
        for (n in 1..2) {
            setStatus("${turn + 1}사이클 · ATS 확인 → 텔레포트 $n/2")
            var ok = false
            for (t in 0 until 4) {
                press(Spot.TELE, 900)
                if (before == null) { pause(300); ok = true; break }
                CaptureService.wantAt = now(); pause(300)
                val after = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(p.stSlot(Stock.TP))) }
                if (after != null && after < before!!) { before = after; ok = true; break }
                DLog.i("  텔포 $n/2 확인 안 됨 (주문서 $before → ${after ?: "못 읽음"}) → 다시 (${t + 1}/4)")
                if (after == null) { ok = true; break }   // 못 읽으면 누른 걸로 봄
            }
            DLog.i("  ATS 직후 텔포 $n/2 ${if (ok) "✓" else "실패"}")
            if (!ok) EventLog.add(svc, EventLog.Kind.FAIL, "ATS 직후 텔포 $n/2 안 됨 (순간이동 주문서 개수가 안 줄어듦)")
        }
    }

    /** 시작할 때 ATS가 이미 사냥 중이었음 → 이번 사냥은 ATS 켜기·텔포 2번 건너뜀 */
    private var resumeHunt = false

    private suspend fun hunt() {
        if (resumeHunt) { resumeHunt = false; DLog.i("  이어서 사냥 (ATS 켜짐 확인 · 텔포 2번 건너뜀)") }
        else { ensureAts(); teleTwiceAfterAts() }
        // 리포트: 사냥 시작 경험치
        huntStartAt = now()
        expStart = readExpStable()
        DLog.i("  사냥 시작 경험치 ${expStart?.text() ?: "?"}")
        val pr = p
        var dead = 0
        var outSince = 0L; var atsOffSince = 0L
        var last: Reading? = null
        val teleOn = pr.isOn(Spot.TELE)
        var lastMp = -1
        var lastLog = 0L
        var lastDrop = now()
        var lastTele = 0L
        var teles = 0
        var unknownSince = 0L
        // 요정: MP 관리 · 디버프
        val soulOn = pr.isOn(Spot.SOUL); val healOn = pr.isOn(Spot.HEAL); val fixOn = pr.isOn(Spot.DEBUFF_FIX)
        var lastSoul = now(); var lastHeal = 0L; var lastTimerHeal = now(); var souls = 0; var heals = 0
        var lastEye = 0L; var lastDebuff = 0L
        var lastArrowRead = 0L; var lowArrow = 0; var arrows = -1
        // 화살이 N초 동안 안 줄면(때릴 게 없음) 텔레포트 — 화살이 F1 탭에 있을 때만 (탭을 안 바꾸고 1초마다 읽음)
        val idleMs = pr.arrowIdleSec.coerceIn(0, 120) * 1000L
        val arrowFast = pr.stTab(Stock.ARROW) == 1 && (pr.arrowMin > 0 || idleMs > 0)
        var arrowMoveAt = now(); var idleTeles = 0
        val huntMaxMs = pr.huntMaxMin.coerceIn(0, 600) * 60_000L
        // 무기 손상도: N초마다 Tab → 인벤토리 첫 칸 → 손상도 (Tab 키가 있을 때만)
        val dmgOn = pr.dmgOn && invReady()
        if (pr.dmgOn && !dmgOn) DLog.i("  무기 손상도 확인 꺼짐 — 퍼플 'Tab' 버튼을 못 찾음 (설정의 인벤토리 키 확인)")
        var lastDmg = now()
        backReason = "?"
        while (true) {
            pause(500)
            val r0 = CaptureService.reading
            // 게임 화면을 계속 못 읽음 (세로 화면·다른 앱·퍼플 끊김) → 60초면 멈춤
            if (r0 == null || (r0.zone == Zone.UNKNOWN && !(r0.ats && r0.atsTime) && r0.hp == 0)) {
                if (unknownSince == 0L) unknownSince = now()
                else if (now() - unknownSince > 60_000) throw Stop("1분 동안 게임 화면을 못 읽었어요 — 퍼플 연결·화면을 확인하세요")
            } else unknownSince = 0L
            val r = r0 ?: continue
            if (r === last) continue
            last = r
            if (now() - lastLog > 3000) { lastLog = now(); DLog.i("  사냥 판독 ${r.text()}") }
            setStatus("${turn + 1}사이클 · 사냥 · MP ${r.mp}% HP ${r.hp}%${if (arrows >= 0) " · 화살 $arrows" else ""}${if (r.ats) "" else " · ATS 꺼짐"}")

            // MP가 줄었으면 싸우는 중
            if (lastMp >= 0 && r.mp < lastMp) lastDrop = now()
            lastMp = r.mp

            // ATS 사냥터 안 = 전투존 글자 또는 ATS 남은시간 글자 (존 글자를 못 읽으면 일단 안으로 봄)
            val inAts = r.zone == Zone.COMBAT || (r.ats && r.atsTime) || r.zone == Zone.UNKNOWN || (pr.field && r.zone == Zone.NORMAL)
            if (inAts) outSince = 0
            else if (outSince == 0L) outSince = now()
            else if (now() - outSince > 5000) throw Stop("사냥터 밖으로 나왔어요 (${r.zone.label}) — 이용 시간 종료·사망 여부를 확인하세요")

            // ---- 귀환 조건 (귀환 후 마을 준비부터 다시) ----
            if (r.hp <= 3) { if (++dead >= 6) throw Died("💀 사냥 중 HP 0 — 사망한 것 같아요") } else dead = 0
            // HP 위험: 바로 귀환 (판독 한 번 흔들림만 거름)
            if (r.hp in 4..pr.hpReturn) { backReason = "HP 위험 ${r.hp}%"; setStatus("HP 위험 → 바로 귀환"); return }
            // 화살 개수: 3초마다 읽어서 2번 연속 기준 이하면 보충하러
            if ((pr.arrowMin > 0 || arrowFast) && now() - lastArrowRead >= (if (arrowFast) 1000L else 30_000L)) {
                lastArrowRead = now()
                val n = if (pr.stTab(Stock.ARROW) == 1) withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(pr.stSlot(Stock.ARROW))) } else readStock(Stock.ARROW)
                if (n != null) {
                    if (arrows < 0 || n < arrows) arrowMoveAt = now()
                    arrows = n
                    if (pr.arrowMin > 0 && n <= pr.arrowMin) { if (++lowArrow >= 2) { backReason = "화살 ${n}개 (기준 ${pr.arrowMin})"; setStatus("화살 부족 → 보충"); return } } else lowArrow = 0
                }
            }
            // 화살이 N초 동안 그대로 = 쏠 몬스터가 없음 → 텔레포트
            if (arrowFast && idleMs > 0 && teleOn && inAts && r.ats && now() - arrowMoveAt >= idleMs && now() - lastTele >= idleMs) {
                press(Spot.TELE, 700)
                lastTele = now(); arrowMoveAt = now(); teles++; idleTeles++
                if (idleTeles == 1 || idleTeles % 20 == 0) EventLog.add(svc, EventLog.Kind.INFO, "화살이 ${idleMs / 1000}초 동안 안 줄어서 텔레포트 · 이번 사냥 ${idleTeles}번")
                continue
            }
            // 무기 손상도 → 손상되면 귀환 → 마을에서 숫돌 사서 수리
            if (dmgOn && inAts && now() - lastDmg >= pr.dmgSec.coerceIn(5, 600) * 1000L) {
                lastDmg = now()
                val d = checkDamage()
                lastDmg = now()
                if (d != null && d >= pr.dmgMin.coerceIn(1, 99)) {
                    dmgNeed = d; whetBought = false
                    EventLog.add(svc, EventLog.Kind.INFO, "무기 손상도 $d → 귀환해서 숫돌 ${d}개 사서 수리")
                    backReason = "무기 손상도 $d"; setStatus("무기 손상 → 귀환"); return
                }
                continue
            }
            // 사냥 시간 제한 → 말하는 섬 여관 + 'ATS 시간 확인' 알림
            if (huntMaxMs > 0 && now() - huntStartAt >= huntMaxMs) innAndStop("사냥 ${pr.huntMaxMin}분이 지났어요")

            // 몬스터 회피: 다음 버전 (학습 모델이 들어가야 동작, 지금은 늘 꺼짐)
            if (pr.avoidOn && teleOn && inAts && now() - lastEye >= 1000) {
                lastEye = now()
                val mon = withContext(Dispatchers.Default) { MonsterEye.detect(svc) }
                if (mon != null && now() - lastTele >= 1200) {
                    EventLog.add(svc, EventLog.Kind.AVOID, "$mon 발견 → 텔레포트")
                    press(Spot.TELE, 300)
                    lastTele = now(); lastDrop = now(); lastMp = -1; teles++
                    continue
                }
            }

            // 디버프 (2초에 한 번 확인)
            //  옵션 1: 바로 귀환 → 마을에서 풀릴 때까지 기다림 → 마을 준비부터
            //  옵션 2: 텔레포트 → 해결 키(리무브) → 다시 확인 → 안 풀렸으면 귀환
            if (pr.debuffOn && now() - lastDebuff >= 2000) {
                lastDebuff = now()
                val d = withContext(Dispatchers.Default) { Debuff.detect(svc) }
                if (d != null) {
                    if (pr.debuffMode == 1 && fixOn) {
                        EventLog.add(svc, EventLog.Kind.DEBUFF, "$d 걸림 → 텔레포트 → 해결 키")
                        if (teleOn) { press(Spot.TELE, 700); lastTele = now(); teles++ }
                        press(Spot.DEBUFF_FIX, 1200)
                        CaptureService.wantAt = now(); pause(400)
                        val still = withContext(Dispatchers.Default) { Debuff.detect(svc) }
                        if (still == null) { EventLog.add(svc, EventLog.Kind.DEBUFF, "$d 해결됨 → 사냥 계속"); lastMp = -1; continue }
                        EventLog.add(svc, EventLog.Kind.DEBUFF, "$still 안 풀림 → 귀환")
                    } else EventLog.add(svc, EventLog.Kind.DEBUFF, "$d 걸림 → 바로 귀환")
                    debuffBack = true
                    backReason = "디버프 $d"
                    setStatus("디버프($d) → 귀환")
                    return
                }
            }

            // ---- MP 관리 ----
            //  · 소울 조합: MP ≤ 50% → 30초, MP ≥ 80% → 50초, 그 사이 → 40초마다 (HP가 넉넉할 때만)
            //      소울 1번 + 힐 2번(F1 → F6 → 0.1초 → F6) 또는 소울 1번 + 익힐 1번
            //  · MP ≥ 80% → N초마다 힐 2번
            //  · HP 낮으면 힐 2번
            val comboSec = when {
                r.mp <= pr.soulLowMp -> pr.soulLowSec
                r.mp >= pr.soulHighMp -> pr.soulHighSec
                else -> pr.soulSec
            }
            if (soulOn && r.hp >= pr.soulMinHp && now() - lastSoul >= comboSec.coerceIn(5, 600) * 1000L) {
                press(Spot.SOUL, 700)
                val ghOn = pr.isOn(Spot.GHEAL)
                val how = if (pr.mpCombo == 1 && ghOn) { press(Spot.GHEAL, 700); "익힐" }
                    else if (healOn) { healTwice(); "힐 2번" } else "힐 없음"
                lastSoul = now(); lastHeal = now(); lastTimerHeal = now(); souls++
                if (souls == 1 || souls % 10 == 0) EventLog.add(svc, EventLog.Kind.MP, "소울 + $how (MP ${r.mp}% · HP ${r.hp}% · ${comboSec}초 간격) · 이번 사냥 ${souls}번")
                continue
            } else if (healOn && pr.healTimerOn && r.mp >= pr.healTimerMp && now() - lastTimerHeal >= pr.healTimerSec.coerceIn(1, 600) * 1000L) {
                healTwice(); lastTimerHeal = now(); lastHeal = now(); heals++
                if (heals == 1 || heals % 20 == 0) EventLog.add(svc, EventLog.Kind.MP, "힐 2번 (MP ${r.mp}% ≥ ${pr.healTimerMp}%) · 이번 사냥 ${heals}번")
            } else if (healOn && r.hp <= pr.healHp && r.mp >= 10 && now() - lastHeal >= 1500) {
                healTwice(); lastHeal = now(); heals++
                if (heals == 1 || heals % 20 == 0) EventLog.add(svc, EventLog.Kind.MP, "힐 2번 (HP ${r.hp}% · MP ${r.mp}%) · 이번 사냥 ${heals}번")
            }

            // ATS 꺼짐: 싸우는 중도 아닌데 6초 넘게 꺼져 있으면 → 말하는 섬 여관 + 'ATS 시간 확인' 알림
            // (ATS 아이콘이 안 보여도 MP가 줄고 있으면 싸우는 중 — 같은 키라 함부로 누르지 않음)
            if (!r.ats && now() - lastDrop > 6000) {
                if (atsOffSince == 0L) atsOffSince = now()
                else if (now() - atsOffSince > 6000) innAndStop("ATS가 꺼졌어요")
            } else atsOffSince = 0
        }
    }

    // ---------- 무기 손상도 · 숫돌 수리 (요정사냥만) ----------
    // 녹화 020707: Tab → 인벤토리(열면 맨 아래가 보임) → 오른쪽 스크롤바를 위로 끌어 맨 위 → 첫 칸(무기) 한 번 누름
    //   → 설명 '손상도: 14'. 인벤토리 자리(기준 화면): 첫 칸 (1582,72), 스크롤바 x 1862, 'Close' 왼쪽 위

    /** 수리할 손상도 (사냥 중 확인한 값, 0 = 없음) · 이번 마을에서 숫돌을 샀는지 */
    private var dmgNeed = 0
    private var whetBought = false

    private fun whetItem(n: Int = dmgNeed.coerceIn(1, 14)): BiusItem? =
        if (dmgNeed > 0 && !whetBought && n > 0) BiusItem(null, "ROW_WHET", 278f / 100f, 51f / 29f, "숫돌", null, n.coerceIn(1, 14)) else null

    /** Tab 키를 정해 두었고 퍼플 화면에서 찾았는지 */
    private fun invReady(): Boolean { val k = p.key(Spot.INVEN); return k == Key.POS || (k != Key.NONE && keys.containsKey(k)) }

    private suspend fun openInv(): Boolean {
        if (find("INV_CLOSE") != null) return true
        repeat(2) {
            press(Spot.INVEN, 400)
            val end = now() + 1500
            while (now() < end) { if (find("INV_CLOSE") != null) return true; pause(150) }
        }
        DLog.i("  인벤토리가 안 열림 — ${Vision.last["INV_CLOSE"]}"); DLog.shot("inv_noopen")
        return false
    }

    private suspend fun closeInv() {
        repeat(2) { val c = find("INV_CLOSE") ?: return; svc.tap(c.x, c.y); pause(400) }
    }

    /** 인벤토리 오른쪽 스크롤바를 끌어서 맨 위([top]) / 맨 아래로 (Doo 녹화: 스크롤바를 손가락으로 끌어 올림) */
    private suspend fun invScroll(top: Boolean) {
        if (top) {
            // 스크롤바 맨 위를 한 번 누르면 바로 맨 위로 (끌기보다 빠르고 확실 — 사용자 요청)
            val (x, y) = Vision.toDev(1862f, 50f)
            svc.tap(x, y); pause(300)
            return
        }
        for ((a, b) in listOf(40f to 580f, 300f to 580f)) {
            val (x1, y1) = Vision.toDev(1862f, a); val (x2, y2) = Vision.toDev(1862f, b)
            svc.swipe(x1, y1, x2, y2, 400); pause(350)
        }
    }

    /** 첫 칸(무기)을 한 번 눌러서 설명의 손상도 읽기. 인벤토리는 열린 상태 */
    private suspend fun readWeaponDamage(): Int? {
        repeat(3) { n ->
            invScroll(top = true)
            val (wx, wy) = Vision.toDev(1582f, 72f)
            svc.tap(wx, wy)
            // 설명 '손상도:'가 뜰 때까지 (예전 0.5+0.2(+0.4)초 고정 → 최대 2.5초, 안 뜨면 다시 누름 · 최대 3번)
            CaptureService.wantAt = now()
            var d: Int? = null
            val dEnd = now() + 2500
            while (d == null && now() < dEnd) { pause(POLL); d = withContext(Dispatchers.Default) { Vision.readDamage(svc) } }
            DLog.i("  무기 손상도 ${d ?: "못 읽음"} — ${Vision.last["DMG"]} (${n + 1}/3)")
            if (d != null) return d
        }
        DLog.shot("dmg_noread")
        return null
    }

    /** 사냥 중 확인: Tab → 맨 위 → 무기 → 손상도 → 닫기 */
    private suspend fun checkDamage(): Int? {
        if (!openInv()) return null
        val d = readWeaponDamage()
        closeInv()
        return d
    }

    /** 마을에서 아직 숫돌을 못 샀으면 오렌 비우스에서 사고 → 수리 */
    /** 숫돌은 한 번에 최대 14개까지만 삼 */
    private val WHET_MAX = 14

    /** 가지고 있는 숫돌 개수 (퀵슬롯 F2 탭 F12). 칸이 비어 있으면 0 */
    private suspend fun readWhetHave(): Int {
        if (p.key(Spot.WHET) == Key.NONE) return 0
        openTab(2); pause(300)
        CaptureService.wantAt = now(); pause(150)
        var n = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(12)) }
        if (n == null) { pause(300); n = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(12)) } }
        tabReset()
        DLog.i("  가지고 있는 숫돌 (F2 탭 F12): ${n ?: "못 읽음 → 0"}")
        return n ?: 0
    }

    private suspend fun repairTrip() {
        if (!whetBought) {
            // 필요한 숫돌 = 손상도(최대 14) − 이미 가진 숫돌 → 모자란 만큼만 삼
            val want = dmgNeed.coerceIn(1, WHET_MAX)
            val have = readWhetHave()
            val buy = (want - have).coerceAtLeast(0)
            EventLog.add(svc, EventLog.Kind.INFO, "숫돌: 손상도 $dmgNeed · 필요 $want (최대 $WHET_MAX) · 가진 것 $have → ${if (buy > 0) "${buy}개 구매" else "안 삼"}")
            if (buy > 0) {
                if (!atOren) goTown()
                buyAllAtBius(listOfNotNull(whetItem(buy)))
                atOren = false
            }
        }
        repairWeapon(dmgNeed)
        dmgNeed = 0; whetBought = false
    }

    /**
     * 숫돌로 수리: 인벤토리 열기 → 맨 위 → 무기 손상도 → [F2 → F12(숫돌) → 무기 누름 → 손상도 확인]을 손상도가 없어질 때까지.
     * 숫돌을 쓴 뒤 무기 설명에 '손상도' 글자가 없으면 = 손상 없음.
     */
    private suspend fun repairWeapon(want: Int) {
        setStatus("숫돌로 무기 수리 (손상도 $want)")
        if (p.key(Spot.WHET) == Key.NONE) { EventLog.add(svc, EventLog.Kind.FAIL, "숫돌 수리: 숫돌 키가 '안 씀'이에요 (설정 › 숫돌)"); return }
        if (!openInv()) { EventLog.add(svc, EventLog.Kind.FAIL, "숫돌 수리 실패 — 인벤토리가 안 열림"); return }
        var cur = readWeaponDamage() ?: want
        val start = cur
        var tries = 0
        var noLabel = 0
        while (cur > 0 && tries < want + 5) {
            tries++
            setStatus("숫돌로 무기 수리 · 손상도 $cur (${tries}번째)")
            // 사용자 녹화(032839): F12(숫돌) → 약 1초 뒤 맨 위 무기 한 번 → 손상도 1 줄어듦.
            // 숫돌을 누른 뒤엔 '대상 고르기' 상태라 다른 곳(스크롤바 등)을 누르면 취소됨 → 바로 무기만 누름
            press(Spot.WHET, 700)                                            // (F2 탭) → F12 (숫돌)
            val (wx, wy) = Vision.toDev(1582f, 72f)
            svc.tap(wx, wy); pause(800)                                      // 대상: 맨 위 무기
            // 수리되면 무기 설명이 바로 뜸 → 먼저 그대로 읽고, 안 보이면 맨 위로 가서 무기를 다시 눌러 읽음
            CaptureService.wantAt = now(); pause(150)
            val d = withContext(Dispatchers.Default) { Vision.readDamage(svc) } ?: readWeaponDamage()
            DLog.i("  숫돌 ${tries}번째 → 손상도 ${d ?: "글자 없음"}")
            if (d == null) { if (++noLabel >= 1) { cur = 0; break } else continue }   // '손상도' 글자가 없으면 손상 없음
            noLabel = 0
            if (d >= cur && tries >= 3) { DLog.shot("whet_nochange"); break }
            cur = d
        }
        tabReset()
        closeInv()
        if (cur < start) EventLog.add(svc, EventLog.Kind.INFO, "숫돌 수리: 손상도 $start → $cur (숫돌 ${tries}개)")
        else EventLog.add(svc, EventLog.Kind.FAIL, "숫돌 수리가 안 됨 (손상도 $start 그대로) — 숫돌 쓰는 순서를 녹화해 주세요")
    }

    /** 힐 2번: F1(퀵슬롯 탭) → F6 → 0.1초 → F6 */
    private suspend fun healTwice() {
        press(Spot.TAB_RESET, 100)
        press(Spot.HEAL, 100)
        press(Spot.HEAL, 500)
    }

    /** 이번 사냥을 끝낸 이유 (활동 기록용) */
    private var backReason = "?"

    // ---------- 마을 정리: 판매 · 구매 (기능만 — 위치·확인은 추후 고도화) ----------
    /**
     * 상점 NPC → 판매 탭 → 켠 물건(날빠·마물) → 확인 → 닫기
     * 상점 NPC → 구매 탭 → 켠 물건(화살·축순·와퍼·뚱빨) → 개수 입력 → 확인 → 닫기
     * 지금은 [위치] › 상점 마커 위치를 그대로 누름. 성공 확인(이미지)은 다음 버전.
     */
    private suspend fun town() {
        val pr = p
        if (!pr.townOn) return
        val sells = Spot.SELLS.filter { pr.isOn(it) }
        val buys = Spot.BUYS.filter { pr.isOn(it) }
        if (sells.isEmpty() && buys.isEmpty()) return
        val gap = pr.shopGap.coerceIn(300, 10_000).toLong()

        // ---- 먼저 모든 물건 개수를 한 번에 확인 → 살 게 있는 곳만 감 ----
        // (예: 화살이 이미 기준보다 많으면 하이네에 안 감, 뚱빨·순간이동·귀환이 다 넉넉하고 판매도 꺼져 있으면 오렌 비우스에 안 감)
        setStatus("마을 정리 · 물건 개수 확인")
        // 퀵슬롯이 F2·F3 탭에 가 있으면 F1 탭 개수를 엉뚱하게 읽음 (v0.32.0 녹화: F2 탭인 채로 시작 → 화살 122·뚱빨/귀환 못 읽음)
        tabDirty = true; tabReset(); pause(250)   // 앱이 탭을 안 바꿨어도(사용자가 바꿔 둠) 무조건 F1 한 번
        val have = HashMap<Stock, Int?>()
        val needs = HashMap<Stock, Int>()
        suspend fun check(on: Boolean, st: Stock) {
            if (!on) return
            val h = readStockSure(st)
            have[st] = h; needs[st] = needOf(st, h)
        }
        check(pr.isOn(Spot.BUY_RED), Stock.RED)
        check(pr.isOn(Spot.BUY_TP), Stock.TP)
        check(pr.isOn(Spot.BUY_RET), Stock.RET)
        check(pr.isOn(Spot.BUY_ARROW), Stock.ARROW)
        check(pr.isOn(Spot.BUY_TELE) && pr.autoBuy, Stock.TELE)
        val toBuy = needs.filterValues { it > 0 }
        EventLog.add(svc, EventLog.Kind.INFO, "물건 확인: " + have.keys.sortedBy { it.ordinal }.joinToString(" · ") { st ->
            "${st.label.substringBefore(" (")} ${have[st] ?: "?"}/${pr.stKeep(st)}${if ((needs[st] ?: 0) > 0) " → 삼" else " ✓"}"
        } + if (toBuy.isEmpty()) " — 살 것 없음" else "")

        // 판매: 날빠는 이미지로 찾아서 (오렌 잡화상 비우스 › Sell › 목록 맨 밑 › '날이 빠진 무기' 줄마다 ▲ › Sell)
        // 오렌 비우스 한 번에: 날빠·마물 팔기 + 뚱빨·순간이동·귀환 사기 — 팔 것(켜짐)이나 살 게 있을 때만
        // 비우스는 오렌 텔레포터 도착 자리 기준 좌표라, 먼저 두루마리 › [오렌] 텔레포터로 날아가야 함
        val sell = pr.isOn(Spot.SELL_NALPPA) || pr.isOn(Spot.SELL_MAMUL)
        val whet = whetItem()
        val biusBuy = listOf(Stock.RED, Stock.TP, Stock.RET).any { (needs[it] ?: 0) > 0 } || whet != null
        if (sell || biusBuy) {
            if (!atOren) goTown()
            if (sell) sellNalppa()
            // 뚱빨·순간이동·귀환은 비우스 구매 창 한 번에 개수를 다 넣고 Buy 한 번으로
            buyAllAtBius(listOfNotNull(
                biusItem(Stock.RED, have[Stock.RED], needs[Stock.RED] ?: 0),
                biusItem(Stock.TP, have[Stock.TP], needs[Stock.TP] ?: 0),
                biusItem(Stock.RET, have[Stock.RET], needs[Stock.RET] ?: 0),
                whet))
            if (whet != null) whetBought = true
            atOren = false
        }
        // 화살: 하이네 무기 방어구 상인(시반)에서 이미지로 — 기준 이하일 때만 유지 개수까지
        if ((needs[Stock.ARROW] ?: 0) > 0) buyArrows(have[Stock.ARROW])
        else if (pr.isOn(Spot.BUY_ARROW)) DLog.i("  화살 ${have[Stock.ARROW]}발 > 기준 ${buyMin(Stock.ARROW)}발 → 하이네 안 감")
        // 축순: F2 탭 F11 개수 보고 '이하'면 유지 개수까지 트리아 시장 최저가로
        if ((needs[Stock.TELE] ?: 0) > 0) {
            val need = needs[Stock.TELE]!!
            EventLog.add(svc, EventLog.Kind.INFO, "축순 ${have[Stock.TELE] ?: "?"}장 → ${pr.stKeep(Stock.TELE)}장 유지: ${need}장 구매하러")
            buyScrollsOrStop(need)
        }
        for (b in buys.filter { it != Spot.BUY_ARROW && it != Spot.BUY_RED && it != Spot.BUY_TELE && it != Spot.BUY_TP && it != Spot.BUY_RET }) {
            val cnt = pr.buyCnt(b)
            val name = b.label.removePrefix("구매: ")
            setStatus("마을 정리 · $name ${cnt}개 구매")
            if (!openShop()) { EventLog.add(svc, EventLog.Kind.FAIL, "$name 구매 실패 — 잡화상 대화창이 안 열림"); continue }
            svc.tapSpot(Spot.SHOP_BUY_TAB); pause(gap)
            svc.tapSpot(b); pause(gap / 2)
            // 개수 입력칸이 뜨면 바로 입력
            if (svc.editField() != null) typeText(cnt.toString())
            svc.tapSpot(Spot.SHOP_OK); pause(gap)
            EventLog.add(svc, EventLog.Kind.BUY, "$name ${cnt}개 구매 시도")
            closeWindows()
        }
    }

    /** 오렌 잡화상(비우스) 대화창 열기 — 이미지로 찾아 누르고(없으면 마커) 제목 '비우스:'로 확인 */
    private suspend fun openShop(): Boolean {
        if (find("SHOP_TITLE") != null) return true
        repeat(3) { n ->
            setStatus("잡화상 대화 (${n + 1}/3)")
            // 오렌 텔레포터 도착 자리가 늘 같아서 비우스는 좌표로 누름 (턴사냥과 같음, [위치] › 상점 › '비우스'로 조정)
            svc.tapSpot(Spot.SHOP_NPC_E)   // 대화창은 바로 아래에서 확인 (예전 0.3초 고정 뒤 확인)
            if (waitTpl("SHOP_TITLE", 3000)) return true
            DLog.i("  잡화상 대화창 안 열림 — 제목 ${Vision.last["SHOP_TITLE"]}"); DLog.shot("shop_noopen")
            closeWindows()
            // 한 번 안 열리면 텔레포터 도착 자리가 아닐 가능성이 큼 (좌표로 누르면 캐릭터가 엉뚱한 데로 걸어감)
            // → 말하는 두루마리로 오렌 텔레포터에 다시 날아가서 그 자리에서 다시 누름 (한 번만)
            if (n == 0) { DLog.i("  비우스 자리가 아닌 것 같음 → 두루마리로 오렌 텔레포터에 다시 감"); goTown() }
        }
        return false
    }

    /**
     * 화살 구매: 말하는 두루마리 › [하이네] 무기 방어구 상인 → 시반 → Buy → (은)화살 줄 개수칸 → 개수 입력 → Buy
     * 개수 1 = 화살 5발, 한 번에 최대 999개(4,995발).
     * 지금 개수를 읽고 → 유지 개수까지 모자란 만큼 사고 → 다시 읽어서 남은 만큼 또 삼 (±5%는 괜찮음)
     * 예) 0발 · 유지 10,000발 → 999개 → 999개 → 2개
     */
    private suspend fun buyArrows(known: Int? = null): Boolean {
        val pr = p
        val keep = pr.stKeep(Stock.ARROW)
        val per = pr.arrowPerUnit.coerceIn(1, 1000)
        val maxUnits = pr.arrowMaxUnits.coerceIn(1, 9999)
        val slack = keep / 20   // ±5%
        val start = known ?: readStockSure(Stock.ARROW)
        // 다른 물건과 같은 규칙: '이 개수 이하'(기준)일 때만 삼 — 기준보다 많으면(예: 거의 만발) 안 감
        if (start != null && start > buyMin(Stock.ARROW)) { DLog.i("  화살 ${start}발 > 기준 ${buyMin(Stock.ARROW)}발 → 안 삼"); return true }
        var need = keep - (start ?: 0)
        if (need <= slack) { DLog.i("  화살 ${start}발 (유지 ${keep}발의 5% 안) → 안 삼"); return true }
        val rowName = if (pr.silverArrow) "ROW_SILVER" else "ROW_ARROW"
        val label = if (pr.silverArrow) "은 화살" else "화살"
        EventLog.add(svc, EventLog.Kind.INFO, "$label ${start ?: "?"}발 → ${keep}발 유지: ${need}발 사러 (개수 1 = ${per}발)")
        var fails = 0; var buys = 0; var boughtUnits = 0
        while (need > slack && fails < 5 && buys < 10) {
            val units = ((need + per - 1) / per).coerceIn(1, maxUnits)
            if (!buyArrowOnce(rowName, label, units, fails)) { fails++; continue }
            fails = 0
            buys++; boughtUnits += units
            pause(800)
            // 산 뒤 지금 개수를 다시 읽어서 남은 만큼 계산 (못 읽으면 산 만큼 뺌)
            val cur = readStock(Stock.ARROW)
            need = if (cur != null) keep - cur else need - units * per
            DLog.i("  $label ${units}개(${units * per}발) 샀음 → 지금 ${cur ?: "못 읽음"}발, 남은 ${need.coerceAtLeast(0)}발")
        }
        closeWindows()
        if (buys > 0) EventLog.add(svc, EventLog.Kind.BUY, "$label ${boughtUnits}개(${boughtUnits * per}발) 구매 · ${buys}번 (${start ?: "?"}발 → ${keep}발 유지, 하이네 시반)")
        if (need > slack) { EventLog.add(svc, EventLog.Kind.FAIL, "$label 구매 덜 됨 — 아직 ${need}발 모자람"); return false }
        return true
    }

    /** 시반 구매 목록에서 화살 [units]개 한 번 사기. 시반 대화창이 없으면 두루마리로 하이네에 감 */
    private suspend fun buyArrowOnce(rowName: String, label: String, units: Int, tries: Int): Boolean {
        setStatus("화살 구매 · 하이네 시반 (${tries + 1}/4)")
        if (find("ARROW_TITLE") == null) {
            // 이미 하이네면 시반만 다시 누름, 아니면 말하는 두루마리로
            var opened = false
            val near = waitHit("ARROW_NPC", 800)
            if (near != null) { svc.tap(near.x, near.y); opened = waitTpl("ARROW_TITLE", 3000) }
            if (!opened) {
                closeWindows()
                if (!openTalk("TALK_ARROW") || !tapTpl("TALK_ARROW", 1500, 300)) { DLog.i("  두루마리에서 '[하이네] 무기 방어구 상인'을 못 찾음"); closeWindows(); return false }
                arrive()
                for (i in 0 until 3) {
                    val npc = waitHit("ARROW_NPC", 3000) ?: break
                    svc.tap(npc.x, npc.y)
                    if (waitTpl("ARROW_TITLE", 3000)) { opened = true; break }
                }
            }
            if (!opened) { DLog.i("  시반 대화창 안 열림 — NPC ${Vision.last["ARROW_NPC"]}"); DLog.shot("arrow_nonpc"); closeWindows(); return false }
        }
        setStatus("화살 구매 · Buy")
        // Buy → 구매 목록 확인 (안 열리면 Buy 다시, 최대 3번). 예전: 누르고 0.8초 고정 → 목록 기다림
        if (!actUntil("시반 구매 목록", 4000, act = { tapTpl("ARROW_BUY_BTN", 3000, 0) }, ok = { find("ARROW_BUY_OK") != null })) {
            DLog.i("  구매 목록 안 열림"); DLog.shot("arrow_nolist"); closeWindows(); return false }
        // 줄이 그려질 때까지 (예전 0.3초 고정 후 한 번만 찾음)
        var row: Vision.Hit? = null
        val rowEnd = now() + 2000
        while (row == null) { row = withContext(Dispatchers.Default) { Vision.findAll(svc, rowName) }.firstOrNull(); if (row != null || now() >= rowEnd) break; pause(POLL) }
        if (row == null) { DLog.i("  구매 목록에 $label 줄 없음 — ${Vision.last[rowName]}"); DLog.shot("arrow_norow"); closeWindows(); return false }
        // 개수칸 = 이름 템플릿 왼쪽 위에서 (262, 49) (기준 화면, 템플릿 높이 25)
        val k = row.h / 25f
        setStatus("화살 구매 · $label ${units}개 입력")
        val qx = row.left + 262 * k; val qy = row.top + 49 * k
        val mode = qtyModeOrder()[tries.coerceIn(0, QTY_MODES.size - 1)]
        if (!openQty(qx, qy, row.h, 25f)) { closeWindows(); return false }
        if (!typeQty(qx, qy, qtyFor(units, mode), label, mode)) { closeWindows(); return false }
        setStatus("화살 구매 · Buy")
        // Buy 뒤에는 아래에서 목록이 닫히는지 확인 (예전: 0.5초 + 1.2초 고정)
        if (!tapTpl("ARROW_BUY_OK", 2000, 0)) { closeWindows(); return false }
        val end = now() + 3000
        while (now() < end && find("ARROW_BUY_OK") != null) pause(250)
        if (find("ARROW_BUY_OK") == null) return true
        DLog.i("  구매 목록이 안 닫힘 (아데나 부족?)"); DLog.shot("arrow_noclose"); closeWindows()
        return false
    }

    /**
     * 뚱빨(체력 회복제) 유지: 퀵슬롯 F5 개수를 읽어서 유지 개수보다 모자란 만큼 비우스에서 삼.
     * 비우스 → Buy → 목록을 넘겨 '체력 회복제' 줄 → 개수칸 → 입력 → Buy
     */
    /** 비우스에서 살 물건 한 줄: 줄 이미지 · 개수 칸 위치 비율 · 이름 · 지금 개수 · 살 개수 */
    private class BiusItem(val st: Stock?, val tpl: String, val qx: Float, val qy: Float, val label: String, val have: Int?, val need: Int) {
        var modeIdx = 0
        var skips = 0
    }

    private fun biusItem(st: Stock, have: Int?, need: Int): BiusItem? {
        if (need <= 0) return null
        return when (st) {
            Stock.RED -> BiusItem(st, "ROW_RED", 334f / 162f, 52f / 32f, "뚱빨", have, need)
            Stock.TP -> BiusItem(st, "ROW_TP", 263f / 172f, 50f / 29f, "순간이동 주문서", have, need)
            Stock.RET -> if (p.retClan) BiusItem(st, "ROW_CRET", 278f / 197f, 51f / 29f, "혈맹 귀환 주문서", have, need)
                         else BiusItem(st, "ROW_RET", 278f / 141f, 51f / 29f, "귀환 주문서", have, need)
            else -> null
        }
    }

    private enum class RowRes { OK, SKIP, BAD }

    /** 구매 목록에서 그 줄을 찾아 개수 입력. OK=맞게 들어감, SKIP=칸은 그대로(줄 못 찾음·움직임), BAD=칸에 틀린 숫자가 들어갔을 수 있음 */
    private suspend fun enterBiusRow(it: BiusItem, mode: Int): RowRes {
        var row: Vision.Hit? = null
        for (i in 0 until 24) {
            pause(if (i == 0) 200 else 250)
            // 맨 왼쪽 것 ('귀환 주문서'가 '혈맹 귀환 주문서' 안에서도 비슷하게 잡히는데, 진짜 줄은 글자가 더 왼쪽에서 시작)
            val a1 = withContext(Dispatchers.Default) { Vision.findAll(svc, it.tpl) }.minByOrNull { h -> h.left }
            if (a1 != null) {
                // 목록이 멈춘 상태에서 같은 자리에 두 번 보여야 인정 (미끄러지는 중에 누르면 다른 줄이 눌림)
                CaptureService.wantAt = now(); pause(220)
                val a2 = withContext(Dispatchers.Default) { Vision.findAll(svc, it.tpl) }.minByOrNull { h -> h.left }
                if (a2 != null && kotlin.math.abs(a2.top - a1.top) < 4 && kotlin.math.abs(a2.left - a1.left) < 4) { row = a2; break }
                continue
            }
            val down = i < 8
            setStatus("${it.label} · 목록 넘기는 중 (${i + 1})")
            // 빠르게: 한 번에 조금 더 길게(줄 6개쯤) 밀고 짧게 기다림 — 매 번 바로 찾아보니 지나쳐도 다음에 반대로 찾음
            val (x1, y1) = Vision.toDev(700f, if (down) 520f else 300f); val (x2, y2) = Vision.toDev(700f, if (down) 300f else 520f)
            // 끌고 0.2초 멈췄다 뗌 → 관성으로 안 흘러서 보이는 그대로 멈춤 (찾은 줄이 지나가 버리던 문제)
            // 더 천천히(0.7초에 줄 3개쯤) 끌고 0.25초 멈췄다 뗌 — 너무 빨라 지나친다는 피드백 (v0.32.3 녹화)
            svc.swipeHold(x1, y1, x2, y2, 700, 250); pause(700 + 250 + 250)
        }
        if (row == null) { DLog.i("  구매 목록에 ${it.label} 줄 없음 — ${Vision.last[it.tpl]}"); DLog.shot("bius_norow_${it.tpl}"); return RowRes.SKIP }
        val tx = row.left + it.qx * row.w
        val ty = row.top + it.qy * row.h
        val q = qtyFor(it.need, mode)
        setStatus("${it.label} · ${q}개 입력 (지금 ${it.have ?: "?"}개)")
        if (!openQty(tx, ty, row.h, 29f)) {
            if (svc.editField() != null) { svc.hideKeyboard(); pause(400) }
            // ▲가 눌려 칸이 1 이 됐을 수 있음
            val g = withContext(Dispatchers.Default) { Vision.readShopQty(svc, tx, ty) }
            if (g == null || g == 0) return RowRes.SKIP
            // ▲가 눌려 들어간 작은 숫자면 그 줄에서 바로 맞춤
            return when (nudgeQty(tx, ty, row.h, q)) { q -> RowRes.OK; 0 -> RowRes.SKIP; else -> RowRes.BAD }
        }
        val chk = withContext(Dispatchers.Default) { Vision.findAll(svc, it.tpl) }.minByOrNull { h -> h.left }
        if (chk != null && kotlin.math.abs(chk.top - row.top) > 6) {
            DLog.i("  ${it.label} 줄이 움직임 → 이번엔 건너뜀"); if (svc.editField() != null) { svc.hideKeyboard(); pause(400) }
            return RowRes.SKIP
        }
        if (typeQty(tx, ty, q, it.label, mode)) return RowRes.OK
        // 입력 방식 탓(틀린 숫자)일 때만 다음엔 다른 방식 — 입력칸이 안 열린 건 방식 탓이 아님 (v0.32.3: 맞는 방식 1을 두고 0·2로 바뀌던 문제)
        if (qtyWrongValue) it.modeIdx++
        // 창을 닫지 말고 그 줄만 바로잡기: 0이면 그냥 두고(이 물건만 다음에), 조금 틀렸으면 ▲/▼로 맞춤
        val fixed = nudgeQty(tx, ty, row.h, q)
        return when {
            fixed == q -> { DLog.i("  ${it.label} ▲/▼로 ${q}개 맞춤"); RowRes.OK }
            fixed == 0 -> { DLog.i("  ${it.label} 칸 0 → 이 물건만 건너뛰고 나머지는 삼"); RowRes.SKIP }
            else -> RowRes.BAD
        }
    }

    /**
     * 개수 칸을 ▲/▼로 [want]에 맞춤 (차이가 25 이하일 때만). 못 맞추면 ▼로 0까지 내림. 마지막으로 읽은 값.
     * ▲ = 칸 가운데에서 오른쪽 22px, ▼ = 왼쪽 22px (기준 화면)
     */
    private suspend fun nudgeQty(tx: Float, ty: Float, rowH: Float, want: Int): Int? {
        suspend fun rd(): Int? { CaptureService.wantAt = now(); pause(350); return withContext(Dispatchers.Default) { Vision.readShopQty(svc, tx, ty) } }
        suspend fun step(up: Boolean, n: Int) { repeat(n) { svc.tap(qtyTapX(tx, rowH, 29f, if (up) 22f else -22f), ty); pause(140) } }
        if (svc.editField() != null) { svc.hideKeyboard(); pause(400) }
        var g = rd() ?: return null
        if (g == want || g == 0) return g
        for (target in listOf(want, 0)) {
            repeat(3) {
                val d = target - g
                if (d == 0) return g
                if (kotlin.math.abs(d) > 25) return@repeat
                step(d > 0, kotlin.math.abs(d))
                g = rd() ?: return null
            }
            if (g == target) return g
        }
        DLog.i("  ▲/▼로 못 맞춤 (칸 $g, 원하는 값 $want)")
        return g
    }

    /**
     * 비우스 구매 창을 한 번 열고 뚱빨·순간이동·귀환 개수를 다 넣은 뒤 Buy 한 번.
     * 어떤 줄에 틀린 숫자가 들어갔으면(BAD) 그대로 사면 안 되니 창을 닫고, 남은 것만 다음 입력 방식으로 다시.
     */
    private suspend fun buyAllAtBius(items: List<BiusItem>) {
        if (items.isEmpty()) return
        val modes = qtyModeOrder()
        val left = items.toMutableList()
        var rounds = 0
        while (left.isNotEmpty() && rounds < modes.size + 1) {
            rounds++
            if (!openShop()) continue
            setStatus("비우스 구매 · Buy (${left.joinToString(" · ") { it.label }})")
            // Buy → 구매 목록 확인 (안 열리면 Buy 다시, 최대 3번). 예전: 누르고 0.6초 고정 → 목록 기다림
            if (find("BIUS_BUY") == null && !waitTpl("BIUS_BUY", 3000)) { closeWindows(); continue }
            if (!actUntil("비우스 구매 목록", 4000, act = { tapTpl("BIUS_BUY", 1500, 0) }, ok = { find("ARROW_BUY_OK") != null })) {
                DLog.i("  비우스 구매 목록 안 열림"); DLog.shot("bius_nolist"); closeWindows(); continue }
            val entered = ArrayList<Pair<BiusItem, Int>>()
            var bad: BiusItem? = null
            for (it in left) {
                // 앞 물건에서 맞은 방식이 있으면 그걸로 (typeQty가 맞은 방식을 p.qtyMode에 기억)
                val mode = if (it.modeIdx == 0) p.qtyMode.coerceIn(QTY_MODES.indices) else modes[it.modeIdx.coerceAtMost(modes.size - 1)]
                when (enterBiusRow(it, mode)) {
                    RowRes.OK -> entered += it to qtyFor(it.need, mode)
                    RowRes.SKIP -> it.skips++
                    RowRes.BAD -> { bad = it; break }
                }
            }
            if (bad != null) {
                if (bad.modeIdx >= modes.size) { EventLog.add(svc, EventLog.Kind.FAIL, "${bad.label} 구매 실패 (개수 입력이 안 맞음)"); left.remove(bad) }
                DLog.i("  ${bad.label} 개수가 틀리게 들어감 → 창 닫고 남은 것 다시"); closeWindows(); continue
            }
            // 두 번 건너뛴 물건(줄을 못 찾음)은 포기
            left.filter { it.skips >= 2 && entered.none { e -> e.first === it } }.forEach { EventLog.add(svc, EventLog.Kind.FAIL, "${it.label} 구매 실패 (목록에서 줄을 못 찾음)"); left.remove(it) }
            if (entered.isEmpty()) { DLog.i("  넣은 물건 없음 → 창 닫음"); closeWindows(); continue }
            pause(300)
            setStatus("비우스 구매 · Buy 한 번 (${entered.joinToString(" · ") { "${it.first.label} ${it.second}" }})")
            if (!tapTpl("ARROW_BUY_OK", 2000, 0)) { closeWindows(); continue }   // 닫힘은 아래에서 확인 (예전 1초 고정)
            val end = now() + 3000
            while (now() < end && find("ARROW_BUY_OK") != null) pause(200)
            if (find("ARROW_BUY_OK") != null) { DLog.i("  비우스 구매 목록이 안 닫힘"); DLog.shot("bius_noclose"); closeWindows(); continue }
            for ((it, q) in entered) {
                EventLog.add(svc, EventLog.Kind.BUY, if (it.st == null) "${it.label} ${q}개 구매" else "${it.label} ${q}개 구매 (${it.have?.let { h -> "${h}개 → " } ?: "개수 못 읽음 → "}${p.stKeep(it.st)}개 유지)")
                left.remove(it)
            }
        }
        for (it in left) EventLog.add(svc, EventLog.Kind.FAIL, "${it.label} 구매 실패")
    }

    private suspend fun buyRed(known: Int?) = buyAtBius(Stock.RED, "ROW_RED", 334f / 162f, 52f / 32f, "뚱빨", known)
    /** 순간이동 주문서 (퀵슬롯 F1 탭 F11, 100장 유지) */
    private suspend fun buyTp(known: Int?) = buyAtBius(Stock.TP, "ROW_TP", 263f / 172f, 50f / 29f, "순간이동 주문서", known)
    /** 귀환 주문서 (퀵슬롯 F1 탭 F12, 20장 유지) — 설정에서 '귀환 주문서' / '혈맹 귀환 주문서' 중 고름 */
    private suspend fun buyRet(known: Int?) =
        if (p.retClan) buyAtBius(Stock.RET, "ROW_CRET", 278f / 197f, 51f / 29f, "혈맹 귀환 주문서", known)
        else buyAtBius(Stock.RET, "ROW_RET", 278f / 141f, 51f / 29f, "귀환 주문서", known)

    /**
     * 비우스에서 물건 하나 유지 구매 (뚱빨·순간이동·귀환 모두 같은 방식):
     * 퀵슬롯 개수 읽기 → F1 탭 → 기준 이하면 비우스 › Buy → 목록을 넘겨 그 줄 찾기 → 개수칸 → 입력·확인 → Buy
     * [qx]·[qy] = 줄 이미지 왼쪽 위에서 개수칸까지 (이미지 너비·높이 배수)
     */
    private suspend fun buyAtBius(st: Stock, tpl: String, qx: Float, qy: Float, label: String, known: Int? = null) {
        val pr = p
        val have = known ?: readStockSure(st)
        val need = needOf(st, have)
        if (need <= 0) { DLog.i("  $label ${have}개 > 기준 ${buyMin(st)}개 → 안 삼"); return }
        val modes = qtyModeOrder()
        repeat(modes.size) { n ->
            if (!openShop()) return@repeat
            setStatus("$label 구매 · Buy")
            if (find("BIUS_BUY") == null && !waitTpl("BIUS_BUY", 3000)) { closeWindows(); return@repeat }
            if (!actUntil("비우스 구매 목록", 4000, act = { tapTpl("BIUS_BUY", 1500, 0) }, ok = { find("ARROW_BUY_OK") != null })) {
                DLog.i("  비우스 구매 목록 안 열림"); DLog.shot("bius_nolist"); closeWindows(); return@repeat }
            // 그 줄이 보일 때까지 목록 넘기기 (아래로 8번 → 없으면 위로 16번)
            // 목록이 멈춘 상태에서 같은 자리에 두 번 보여야 인정 (미끄러지는 중에 누르면 다른 줄이 눌림)
            var row: Vision.Hit? = null
            for (i in 0 until 24) {
                pause(500)
                // 맨 왼쪽 것 ('귀환 주문서'가 '혈맹 귀환 주문서' 안에서도 비슷하게 잡히는데, 진짜 줄은 글자가 더 왼쪽에서 시작)
                val a1 = withContext(Dispatchers.Default) { Vision.findAll(svc, tpl) }.minByOrNull { it.left }
                if (a1 != null) {
                    pause(500)
                    val a2 = withContext(Dispatchers.Default) { Vision.findAll(svc, tpl) }.minByOrNull { it.left }
                    if (a2 != null && kotlin.math.abs(a2.top - a1.top) < 4 && kotlin.math.abs(a2.left - a1.left) < 4) { row = a2; break }
                    continue
                }
                val down = i < 8
                setStatus("$label 구매 · 목록 넘기는 중 (${i + 1})")
                // 천천히 짧게 넘김 (튕겨서 지나치지 않게)
                val (x1, y1) = Vision.toDev(700f, if (down) 480f else 330f); val (x2, y2) = Vision.toDev(700f, if (down) 330f else 480f)
                svc.swipe(x1, y1, x2, y2, 700); pause(900)
            }
            if (row == null) { DLog.i("  구매 목록에 $label 줄 없음 — ${Vision.last[tpl]}"); DLog.shot("bius_norow_$tpl"); closeWindows(); return@repeat }
            val tx = row.left + qx * row.w
            val ty = row.top + qy * row.h
            setStatus("$label 구매 · ${need}개 입력 (지금 ${have ?: "?"}개)")
            if (!openQty(tx, ty, row.h, 29f)) { closeWindows(); return@repeat }
            // 누른 뒤에도 그 줄이 그 자리에 그대로 있는지 다시 확인 (아니면 취소)
            val chk = withContext(Dispatchers.Default) { Vision.findAll(svc, tpl) }.minByOrNull { it.left }
            if (chk != null && kotlin.math.abs(chk.top - row.top) > 6) {
                DLog.i("  $label 줄이 움직임 → 취소하고 다시"); if (svc.editField() != null) { svc.hideKeyboard(); pause(500) }
                closeWindows(); return@repeat
            }
            val q = qtyFor(need, modes[n])
            if (!typeQty(tx, ty, q, label, modes[n])) { closeWindows(); return@repeat }
            pause(500)
            if (!tapTpl("ARROW_BUY_OK", 2000, 0)) { closeWindows(); return@repeat }   // 닫힘은 아래에서 확인 (예전 1.2초 고정)
            val end = now() + 3000
            while (now() < end && find("ARROW_BUY_OK") != null) pause(250)
            if (find("ARROW_BUY_OK") == null) {
                EventLog.add(svc, EventLog.Kind.BUY, "$label ${q}개 구매 (${have?.let { "${it}개 → " } ?: "개수 못 읽음 → "}${pr.stKeep(st)}개 유지)")
                return
            }
            DLog.i("  $label 구매 목록이 안 닫힘 (${n + 1}/${modes.size})"); DLog.shot("bius_noclose"); closeWindows()
        }
        EventLog.add(svc, EventLog.Kind.FAIL, "$label 구매 실패")
    }

    /** 날빠(날이 빠진 무기) 판매 */
    private suspend fun sellNalppa() {
        if (!openShop()) { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 — 잡화상 대화창이 안 열려요 ([위치] › 상점 › 상점NPC 마커 확인)"); return }
        setStatus("판매 · Sell")
        // Sell → 판매 목록 확인 (안 열리면 다시, 최대 3번). 예전: 0.8초 고정 → 목록 기다림 → 0.4초 고정
        if (find("SELL_BTN") == null && !waitTpl("SELL_BTN", 3000)) { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 — 'Sell' 버튼을 못 찾음"); closeWindows(); return }
        if (!actUntil("판매 목록", 4000, act = { tapTpl("SELL_BTN", 1500, 0) }, ok = { find("SELL_OK") != null })) {
            EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 — 판매 목록이 안 열림"); DLog.shot("sell_nolist"); closeWindows(); return }
        // 목록 맨 밑으로 (날빠는 아래쪽에 있음)
        setStatus("판매 · 목록 맨 밑으로")
        repeat(3) {   // 밑으로 내리기 3번 (사용자 요청)
            val (x1, y1) = Vision.toDev(700f, 560f); val (x2, y2) = Vision.toDev(700f, 110f)
            svc.swipe(x1, y1, x2, y2, 350); pause(450)   // 끌기 사이 간격 (연속 끌기가 한 번으로 합쳐지지 않게 — 시간 필요)
        }
        waitStill(if (p.isOn(Spot.SELL_NALPPA)) "SELL_ROW" else "SELL_ROW2")   // 목록이 멈출 때까지 (예전 0.5초 고정)
        // 맨 밑 화면에 보이는 것만 판매 (날빠·마물은 늘 아래에 쌓임)
        val pr = p
        val rows = if (pr.isOn(Spot.SELL_NALPPA)) withContext(Dispatchers.Default) { Vision.findAll(svc, "SELL_ROW") }.sortedBy { it.top } else emptyList()
        val mamul = if (pr.isOn(Spot.SELL_MAMUL))
            withContext(Dispatchers.Default) { Vision.findAll(svc, "SELL_ROW2") }.sortedBy { it.top } else emptyList()
        DLog.i("  날빠 줄 ${rows.size}개 · 마물 줄 ${mamul.size}개")
        if (rows.isEmpty() && mamul.isEmpty()) {
            EventLog.add(svc, EventLog.Kind.INFO, "팔 날빠·마물 없음 — 판매 안 함")
            closeWindows(); return
        }
        // 줄마다 개수 ▲ 한 번 (0 → 1). 날빠 ▲ = 이름 템플릿(162×26) 왼쪽 위에서 (287, 50)
        for (r in rows) {
            val k = r.w / 162f
            svc.tap(r.left + 287 * k, r.top + 50 * k)
            pause(350)
        }
        // 마물의 기운: 같은 줄 모양 → ▲ = 이름 템플릿(162×26) 왼쪽 위에서 (287, 51)
        for (r in mamul) {
            val k = r.w / 162f
            svc.tap(r.left + 287 * k, r.top + 51 * k)
            pause(350)
        }
        setStatus("판매 · 날빠 ${rows.size} · 마물 ${mamul.size} Sell")
        if (!tapTpl("SELL_OK", 2000, 0)) { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 — 목록 아래 'Sell'을 못 찾음"); closeWindows(); return }
        // 목록이 닫히면 판매 완료
        val end = now() + 3000
        while (now() < end && find("SELL_OK") != null) pause(250)
        if (find("SELL_OK") == null) EventLog.add(svc, EventLog.Kind.SELL, "날빠 ${rows.size}개" + (if (mamul.isNotEmpty()) " · 마물의 기운 ${mamul.size}줄" else "") + " 판매")
        else { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 확인 안 됨 (목록이 안 닫힘)"); DLog.shot("sell_noclose"); closeWindows() }
    }

    // ---------- 귀환 ----------
    private suspend fun goBack() {
        if (p.atsOffBeforeReturn && read().ats) {
            setStatus("ATS 끄기")
            press(Spot.ATS, 300)
            waitFor(3000) { !it.ats }
        }
        setStatus("여관열쇠 사용")
        press(Spot.INN_KEY, 300)
        // 열쇠가 있으면 바로 이동함 → 3초 안에 안전존이 아니면 '여관 열쇠가 없습니다'로 보고 바로 사러 감
        if (waitFor(3000) { it.zone == Zone.SAFE }) { DLog.i("  여관열쇠로 안전존"); return }
        DLog.i("  여관열쇠 안 됨 (열쇠 없음?): ${CaptureService.reading?.text()}"); DLog.shot("innkey_fail")

        // 말하는 두루마리 → 말하는 섬 여관 → 열쇠 구매 → 여관열쇠로 방에 들어감
        goInnByScroll()
    }

    private suspend fun goInnByScroll() {
        val pr = p
        // 사냥터에서도 말하는 두루마리로 바로 (귀환 주문서 안 씀)
        if (read().ats) { press(Spot.ATS, 300); waitFor(3000) { !it.ats } }
        setStatus("여관열쇠 없음 → 말하는 두루마리 → 말하는 섬 여관")
        if (!openTalk("TALK_INN") || !click(Spot.TALK_INN, 1500, 300, fallback = false)) throw Stop("두루마리 목록에서 '말하는 섬 › 여관'을 못 찾았어요")
        arrive()

        setStatus("셀레나 대화 → 방을 대여한다")
        click(Spot.INNKEEPER, 4000, 300)   // 대화창은 '방을 대여한다'가 뜰 때까지 기다림 (예전 1.5초 고정)
        if (click(Spot.RENT, 4000, 1500, fallback = false)) {
            if (find("ALREADY") != null) setStatus("이미 빌린 방이 있어요 → 방으로 들어가기")
            else {
                // '열쇠는 몇 개나 빌리시겠습니까?' (기본 1개) → OK
                var ok: Vision.Hit? = null
                val end = now() + 3000
                while (now() < end) { ok = find("QTY_OK"); if (ok != null) break; pause(150) }
                if (ok != null) {
                    setStatus("열쇠 1개 → OK")
                    svc.tap(ok.x, ok.y)
                    DLog.i(if (waitTpl("RENTED", 3000)) "  방 대여 완료 (4시간)" else "  OK 눌렀지만 대여 완료 글을 못 봤어요")
                } else {
                    DLog.i("  열쇠 개수 창(OK)을 못 찾음 — 최고 ${Vision.last["QTY_OK"]}"); DLog.shot("notfound_QTY_OK")
                }
                for (s in Spot.EXTRAS) if (pr.isOn(s)) { svc.tapSpot(s); pause(pr.buyGap.toLong()) }
            }
        }

        // 산 열쇠로 방에 들어감 (여관열쇠 F10) → 안 되면 셀레나 '방 또는 홀로 들어간다'
        closeDialog()
        setStatus("여관열쇠 사용 → 방으로")
        press(Spot.INN_KEY, 300)
        if (waitFor(4000) { it.zone == Zone.SAFE } && inRoomCheck()) { DLog.i("  산 여관열쇠로 방 이동"); return }
        setStatus("셀레나 대화 → 방 또는 홀로 들어간다")
        click(Spot.INNKEEPER, 4000, 300)   // 선택지가 뜰 때까지는 아래 click 이 기다림 (예전 1.5초 고정)
        if (!click(Spot.ENTER_ROOM, 4000, 300, fallback = false)) throw Stop("'방 또는 홀로 들어간다'를 못 찾았어요 — 셀레나 위치를 확인하세요")
        if (!inRoomCheck()) DLog.i("  '방 또는 홀로 들어간다' 뒤 셀레나가 그대로 보임 (예전 2.5초 고정 → 방 이동 확인)")
    }

    /** 대화창 닫기 (ESC) */
    private suspend fun closeDialog() {
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400) }
    }

    /** 여관 방 안인지: 셀레나(여관 주인) 이름이 안 보이면 방으로 이동한 것 */
    private suspend fun inRoomCheck(): Boolean {
        val tpl = Spot.INNKEEPER.tpl ?: return true
        val end = now() + 3500
        while (now() < end) { pause(400); if (find(tpl) == null) return true }
        return false
    }
}
