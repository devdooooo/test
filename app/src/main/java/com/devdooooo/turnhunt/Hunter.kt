package com.devdooooo.turnhunt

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

/** 턴을 멈춰야 하는 상황 (msg = 사용자에게 보여줄 이유) */
/** fatal = 다시 시도해도 소용없음 (사망·연결 끊김) → 바로 멈추고 알림 */
class Stop(val msg: String, val done: Boolean = false, val fatal: Boolean = false) : Exception(msg)

/** 오렌 설벽에서 맞아서 피신해야 함 */
class Danger(val hp: Int) : Exception("HP $hp%")

/**
 * 턴사냥 순서 — 버튼·글자·NPC는 화면에서 이미지로 찾아서 누름
 *   [정비] 마나 세트 → 메디테이션 → MP 가득 → 인트 세트 → 버프
 *   [이동] 축순 키(F6) → 목록에서 '##버땅12시' 찾기 → 노멀존 확인
 *   [입장] 공간의 일그러짐 → '버림받은 자들의 땅' → '발을 내딛는다' → 전투존 확인
 *   [사냥] ATS 켜기 → MP·HP·존·ATS 감시
 *   [귀환] (ATS 끄기) → 여관열쇠 키 → 안전존 확인
 *          안 되면: 귀환 → 말하는 두루마리 → '말하는 섬 여관' → 셀레나 → '방을 대여한다'
 *                  → (이미 빌렸으면 그대로) → 셀레나 → '방 또는 홀로 들어간다'
 */
class Hunter(private val svc: TapService) {

    private enum class Phase { REST, GO, ENTER, HUNT, BACK }

    /**
     * 화면의 '장비 1/2' 아이콘(장비 전환 단축 칸)으로 지금 세트 읽기 — 1 = 지능, 2 = 엠틱.
     * 세트를 바꾸는 순간엔 아이콘이 깜빡여서 두 점수가 비슷하게 나옴 → 확실해질 때까지 최대 [waitMs] 동안 다시 읽음.
     * 끝까지 애매하면 null (세트를 함부로 다시 누르지 않음)
     */
    private suspend fun readSet(waitMs: Long = 2000): Int? {
        val end = now() + waitMs
        var tries = 0
        while (true) {
            CaptureService.wantAt = realNow(); pause(250)   // [시간 필요] 새 화면 캡처가 들어올 간격
            val e = withContext(Dispatchers.Default) { Vision.readEquip(svc) }
            val icon = e?.first; val sa = e?.second ?: 0.0; val sb = e?.third ?: 0.0
            // 아이콘 숫자 → 1 = 지능, 2 = 엠틱 (설정에서 지능이 2번이면 뒤집음)
            val r = if (icon != null && p.intSetIs2) 3 - icon else icon
            tries++
            if (r != null || now() >= end) {
                DLog.i("  장비 세트 읽기: 아이콘 ${icon ?: "?"} → ${when (r) { 1 -> "지능"; 2 -> "엠틱"; else -> "?" }} (${tries}번 · 숫자 1=%.2f 2=%.2f)".format(sa, sb))
                return r
            }
        }
    }

    /** 세트 바꾸기 + 아이콘으로 확인 (안 바뀌었으면 한 번 더) */
    private suspend fun switchSet(want: Int) {
        val spot = if (want == 2) Spot.MANA_SET else Spot.INT_SET
        val name = if (want == 2) "마나회복(엠틱) 세트" else "지능 세트"
        repeat(2) { n ->
            if (!press(spot, 0)) return
            val cur = readSet(3500)   // 장비 아이콘으로 바뀐 걸 확인 (예전: 0.6초 고정 대기 후 2.5초)
            if (cur == want || cur == null) { manaSet = want == 2; DLog.i("  → $name ${if (cur == null) "(아이콘 확인 못 함)" else "✓"}"); return }
            DLog.i("  $name 로 안 바뀜 (지금 $cur) → 다시 ${n + 1}")
        }
        manaSet = want == 2
    }

    /** 체험 턴 서버 기록 (백그라운드) */
    private var licJob: Job? = null
    /** 여관 도착 후 마나 세트·메디를 이미 시작했는지 */
    private var recovering = false
    private var mediOn = false

    /** 여관 도착 즉시: MP가 모자라면 마나회복 세트 → 메디테이션 (기다림 최소) */
    private suspend fun startRecover() {
        val pr = p
        val mp = read().mp
        if (mp >= pr.mpFull) return
        if (!manaSet) { DLog.i("  MP ${mp}% → 마나회복 세트로"); switchSet(2) }
        mediOn = press(Spot.MEDITATE, 500)   // [시간 필요] 스킬 시전 시간 (MP 오름은 rest()가 확인)
        recovering = true
        setStatus("턴 ${turn + 1} · MP 회복 시작")
    }

    /** 오류가 이어진 시작 시각 (단계를 하나 끝내면 0으로) */
    private var errSince = 0L
    private val ERR_LIMIT_MS = 30_000L

    /** 30초 동안 계속 오류 → ATS 끄고 말하는 두루마리로 말하는 섬 여관 → 매크로 종료 */
    private suspend fun safeExit(msg: String) {
        DLog.i("⛔ 30초 동안 오류가 계속됨 → 말하는 두루마리 › 여관 › 종료"); DLog.shot("safe_exit", force = true)
        val moved = runCatching {
            setStatus("30초 동안 오류 → 말하는 섬 여관으로 이동")
            if (CaptureService.reading?.ats == true) { press(Spot.ATS, 0); waitFor(4000) { !it.ats } }
            val inn = openTalk("TALK_INN", required = false)
            if (inn == null) false
            else { svc.tap(inn.x, inn.y); waitFor(10_000) { it.zone == Zone.SAFE } }
        }.getOrElse { DLog.i("  피신 중 오류: $it"); false }
        svc.onHuntEnded((if (moved) "30초 동안 오류가 계속돼서 말하는 섬 여관으로 이동하고 멈췄어요"
            else "30초 동안 오류가 계속돼서 멈췄어요 (여관 이동도 실패 — 캐릭터 위치를 확인하세요)") + "\n마지막 오류: $msg", false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    var turn = 0; private set
    var status = "대기"; private set
    private var keys: Map<Key, Vision.Hit> = emptyMap()
    /** 이번 턴에 마나회복 세트로 바꿨는지 (F9 처럼 한 키로 번갈아 바뀌는 경우 짝 맞추기) */
    private var manaSet = false
    // 리포트용: 턴 시작(직전 턴 끝) 시각, 사냥 시작·끝 시각, 사냥 시작 때 경험치 %
    private var turnStartAt = 0L
    private var huntStartAt = 0L
    private var huntEndAt = 0L
    private var expStart: Report.Exp? = null

    /** 경험치 % 를 3번 읽어 가장 많이 나온 값 */
    private suspend fun readExpStable(): Report.Exp? = withBarHidden { readExpStable0() }

    private suspend fun readExpStable0(): Report.Exp? {
        val v = ArrayList<Report.Exp>()
        // 화면 복사를 자주 하도록 알리고 새 화면이 들어올 때까지 잠깐
        CaptureService.wantAt = realNow(); pause(250)   // [시간 필요] 새 화면 캡처가 들어올 간격
        repeat(3) {
            withContext(Dispatchers.Default) { Vision.readExp(svc) }?.let { v += it }
            if (v.size >= 2 && v[v.size - 1] == v[v.size - 2]) return v.last()   // 두 번 같으면 바로
            pause(150)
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
    /** 개선용 녹화 중인 턴 번호 (0 = 아님) */
    private var fbTurn = 0

    /** delay 대신: 기다리는 동안 오렌 설벽에서 HP가 떨어지면 Danger */
    private suspend fun pause(ms: Long) {
        // 화면 녹화가 꺼지면(알림에서 녹화 중지 등) 아무것도 못 보므로 바로 멈춤
        if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요 — ▶ 를 다시 눌러 녹화를 허용해 주세요")
        waitGame()
        watchdog()
        if (!guardOn) { delay(ms); waitGame(); return }
        val end = now() + ms
        while (true) {
            waitGame()
            watchdog()
            val r = CaptureService.reading
            // 오렌 대기(이동·입장 중) HP가 설정값(기본 80%) 이하로 떨어지면 → 바로 베르(F12) 누르고 여관으로 피신
            //  (12/21: 조금만 줄어도 베르했더니 몹 한 대에 입장 직전 베르 → '시간 초과'로 잘못 끝남)
            // 노멀존(오렌 설벽 등)에서만. PC방은 사냥터 안에 바로 내려서 ATS 켜기 전에 맞는 게 당연함 → 피신하면 무한 반복 (fb 1/5)
            if (r != null && r.zone == Zone.NORMAL && r.hp > 0) {
                if (guardHp < 0 || r.hp > guardHp) guardHp = r.hp
                if (r.hp < guardHp && r.hp <= p.berHp) {
                    val top = guardHp; guardHp = -1
                    berNow()
                    DLog.i("  HP 감소 $top% → ${r.hp}% → 베르"); throw Danger(r.hp)
                }
            }
            val left = end - now()
            if (left <= 0) return
            delay(minOf(left, 80))
        }
    }
    /** 베르 키를 기다림 없이 바로 누름 (위치 모드면 마커, 키를 못 찾았으면 저장된 위치) */
    private fun berNow() {
        when (val k = p.key(Spot.BER)) {
            Key.NONE -> return
            Key.POS -> svc.tapSpot(Spot.BER)
            else -> {
                val h = keys[k] ?: Prefs(svc).keyPos(k)?.let { (fx, fy) -> val scr = Util.screenSize(svc); Vision.Hit(fx * scr.x, fy * scr.y, 0.0) } ?: return
                svc.tap(h.x, h.y)
            }
        }
        berAt = now()
    }
    private var berAt = 0L

    // ---------- 감시: 사망 · 퍼플 연결 끊김 ----------
    private var deadSince = 0L
    private var lostSince = 0L
    private var offSince = 0L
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
        // 폰 화면이 꺼졌거나 캡처가 검게 멈춘 경우는 사망이 아님 → 따로 알림 (12/22 03:18·03:20: 화면 꺼짐을 사망으로 오인)
        val pm = svc.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        if (!pm.isInteractive) {
            if (offSince == 0L) offSince = t
            else if (t - offSince > 10_000) throw Stop("📴 폰 화면이 꺼졌어요 — 화면을 켜고 ▶ 를 다시 눌러 주세요", fatal = true)
            deadSince = 0L; return
        } else offSince = 0L
        val stale = CaptureService.frameAt > 0 && realNow() - CaptureService.frameAt > 3000
        if (stale && r != null && r.hp == 0 && r.mp == 0) { deadSince = 0L }
        else if (hpSeen && r != null && r.zone != Zone.UNKNOWN && r.hp == 0) {
            // HP·MP가 둘 다 0이면 바가 안 읽히는 화면(던전 시간 끝나 튕김·로딩·창 가림)일 때가 많음 → 15초 더 지켜봄 (fb 4/5)
            val limit = if (r.mp > 0) 3000L else 15_000L
            if (deadSince == 0L) deadSince = t
            else if (t - deadSince > limit) {
                DLog.shot("dead", force = true)
                throw Stop("💀 캐릭터가 죽은 것 같아요 (HP 0) — 매크로를 멈췄어요", fatal = true)
            }
        } else deadSince = 0L
        // 연결 끊김: 화면이 30초 넘게 안 바뀜(게임은 계속 움직임) 또는 25초 넘게 게임 화면이 아님
        val frozen = CaptureService.frameAt > 0 && realNow() - CaptureService.frameAt > 30_000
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
    private fun realNow() = SystemClock.uptimeMillis()
    /** 퍼플을 벗어나 있던 시간은 빼고 가는 시계 → 돌아왔을 때 기다리던 단계가 시간 초과로 실패하지 않음 */
    private fun now() = realNow() - awayMs
    @Volatile private var awayMs = 0L

    /** 다른 앱이 화면에 있으면 퍼플로 돌아올 때까지 멈춤 */
    internal suspend fun waitGame() {
        if (!svc.leftGame) return
        val t0 = realNow(); val st = status
        var shown = false
        try {
            while (svc.leftGame) {
                if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요 — ▶ 를 다시 눌러 녹화를 허용해 주세요")
                if (svc.away && !shown) { shown = true; setStatus("⏸ 일시정지 — 퍼플로 돌아오면 이어서 해요") }
                delay(200)
            }
            // 다른 앱 화면의 판독이 남아 있지 않게 새 게임 화면이 두 장 들어올 때까지 (최대 1.5초)
            val s0 = CaptureService.seq; val end = realNow() + 1500
            CaptureService.wantAt = realNow()
            while (CaptureService.seq < s0 + 2 && realNow() < end) delay(50)
            if (shown) setStatus(st)
        } finally { awayMs += realNow() - t0 }
    }

    fun start() {
        if (running) return
        turn = 0
        manaSet = false; recovering = false; mediOn = false
        warned.clear(); tpUnreadBought = false
        deadSince = 0L; lostSince = 0L; hpSeen = false
        errSince = 0L
        // 녹화 켜 둔 상태면 처음부터 한 사이클 끝날 때까지 녹화
        if (!p.admin) Recorder.armed = false   // 녹화는 관리자만 (켜 둔 뒤 권한이 빠진 경우)
        if (Recorder.armed && !Recorder.on) Recorder.start(svc)
        job = scope.launch {
            while (true) {
                val msg: String
                try {
                    run()
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Stop) {
                    // 목표 달성·인증·화면 녹화 꺼짐은 다시 시도하지 않고 바로 멈춤
                    if (e.done || e.fatal || e.msg.startsWith("🔑") || !CaptureService.active) { svc.onHuntEnded(e.msg, e.done); return@launch }
                    msg = e.msg
                } catch (e: Throwable) {
                    msg = "오류: ${e.javaClass.simpleName} ${e.message ?: ""}"
                }
                // 오류 → 30초 동안은 지금 화면에서 다시 시도, 그래도 계속 오류면 말하는 섬 여관으로 피신 후 종료
                guardOn = false
                if (errSince == 0L) errSince = now()
                val sec = (now() - errSince) / 1000
                DLog.i("⚠ 오류 (${sec}초째): $msg"); DLog.shot("error")
                if (now() - errSince >= ERR_LIMIT_MS) {
                    safeExit(msg)
                    return@launch
                }
                setStatus("⚠ $msg → 다시 시도 (${sec}초/30초)")
                delay(3000)   // [시간 필요] 오류 뒤 다시 시도 간격 (30초 한도)
            }
        }
    }

    fun stop() {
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

    /** cond 가 2번 연속 맞을 때까지 기다림. 시간 안에 안 되면 false */
    private suspend fun waitFor(ms: Long, hold: Long = 400, cond: (Reading) -> Boolean): Boolean {
        // 화면이 멈춰 있으면 새 판독이 안 오므로 '같은 판독 객체'가 아니라 '조건이 [hold]ms 이상 계속 맞는지'로 판단
        val end = now() + ms
        var since = 0L
        while (now() < end) {
            val r = CaptureService.reading
            if (r != null && cond(r)) {
                if (since == 0L) since = now()
                if (now() - since >= hold) return true
            } else since = 0L
            pause(if (hold < 400) 80 else 150)
        }
        DLog.i("  기다림 ${ms}ms 시간 초과 — 판독 ${CaptureService.reading?.text()}")
        return false
    }

    /**
     * 플로팅 바를 숨기고 바가 없는 새 화면이 들어온 뒤 [block] 실행 → 다시 보임.
     * 실행 중 작은 바가 왼쪽 아래에 있어서, 화면이 좁은 기기에선 무게 게이지·경험치 숫자를 가림 (12/22 법사: 무게 50% 넘어도 날빠 안 팜)
     */
    private suspend fun <T> withBarHidden(block: suspend () -> T): T {
        svc.setBarHidden(true)
        try {
            // 숨긴 뒤 새 화면이 두 장 들어올 때까지 (바가 사라진 화면), 최대 1.5초
            val s0 = CaptureService.seq
            CaptureService.wantAt = realNow()
            waitUntil(1500, 50) { CaptureService.seq >= s0 + 2 }
            return block()
        } finally { svc.setBarHidden(false) }
    }

    private suspend fun find(name: String): Vision.Hit? = withContext(Dispatchers.Default) { Vision.find(svc, name) }

    /** [cond]가 맞을 때까지 기다림 (화면 확인 대기). [ms] 안에 안 맞으면 false */
    private suspend fun waitUntil(ms: Long, step: Long = 150, cond: suspend () -> Boolean): Boolean {
        val end = now() + ms
        while (true) {
            if (cond()) return true
            if (now() >= end) return false
            pause(step)
        }
    }

    /**
     * 화면 확인 재시도: [act] 실행 → [timeout] 안에 [ok]가 보이면 바로 다음으로.
     * 안 보이면 다시 (최대 [tries]번). 끝까지 안 보이면 로그·화면 저장 후 false (호출한 쪽에서 건너뛰거나 멈춤)
     */
    private suspend fun retryUntil(what: String, timeout: Long, tries: Int = 3, act: suspend () -> Unit, ok: suspend () -> Boolean): Boolean {
        repeat(tries) { n ->
            act()
            if (waitUntil(timeout) { ok() }) return true
            DLog.i("  $what — 화면 확인 안 됨 (${n + 1}/$tries)")
        }
        DLog.shot("retry_fail")
        return false
    }

    /**
     * 말하는 두루마리를 열고 목록에서 [tpl] 줄이 보일 때까지 (안 보이면 창 닫고 다시, 최대 3번).
     * 두루마리 키가 '안 씀'이면 [required]일 때 멈춤, 아니면 null
     */
    private suspend fun openTalk(tpl: String, required: Boolean = true): Vision.Hit? {
        repeat(3) { n ->
            if (!press(Spot.TALK_SCROLL, 0)) { if (required) throw Stop("말하는 두루마리 버튼을 정해 주세요") else return null }
            waitHit(tpl, 5000)?.let { return it }
            DLog.i("  두루마리 목록에서 [$tpl] 안 보임 (${n + 1}/3) — 최고 ${Vision.last[tpl]}")
            if (!waitIfBlack()) closeWindows()
        }
        DLog.shot("notfound_$tpl")
        return null
    }

    /** 퍼플 버튼 위치 찾기 (시작할 때 + 못 찾았을 때 한 번 더) */
    private suspend fun locateKeys() {
        setStatus("퍼플 버튼 찾는 중…")
        val found = withContext(Dispatchers.Default) { Vision.locateKeys(svc) }
        if (found.isNotEmpty()) {
            val scr = Util.screenSize(svc)
            val pr = Prefs(svc)
            pr.saveKeyPos(found.mapValues { (_, h) -> h.x / scr.x to h.y / scr.y })
            // 이번에 못 찾은 버튼은 [키찾기]로 저장해 둔 위치를 씀
            val saved = Key.BUTTONS.filter { it !in found }.mapNotNull { k -> pr.keyPos(k)?.let { (fx, fy) -> k to Vision.Hit(fx * scr.x, fy * scr.y, 0.0) } }
            keys = found + saved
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
    /** 퀵슬롯 탭 (1·2·3) — 켜진 탭의 'F?' 글자만 밝음. 못 읽으면 0 */
    private fun slotTab(): Int = synchronized(CaptureService.lock) {
        val b = CaptureService.bmp ?: return 0
        val w = CaptureService.bmpW.coerceIn(1, b.width); val lm = Layout.of(w, b.height)
        val hw = 18f * lm.s; val hh = 8.5f * lm.s
        val cnt = listOf(1601f, 1645f, 1689f).map { cx ->
            val x0 = (lm.x(cx) - hw).toInt().coerceIn(0, w - 1); val x1 = (lm.x(cx) + hw).toInt().coerceIn(0, w - 1)
            val y0 = (lm.y(853f) - hh).toInt().coerceIn(0, b.height - 1); val y1 = (lm.y(853f) + hh).toInt().coerceIn(0, b.height - 1)
            var n = 0
            var y = y0
            while (y <= y1) { var x = x0; while (x <= x1) {
                val px = b.getPixel(x, y)
                if ((android.graphics.Color.red(px) + android.graphics.Color.green(px) + android.graphics.Color.blue(px)) / 3 > 150) n++
                x += 2 }; y += 2 }
            n
        }
        val best = cnt.indices.maxByOrNull { cnt[it] } ?: return 0
        val second = cnt.filterIndexed { i, _ -> i != best }.maxOrNull() ?: 0
        if (cnt[best] >= 20 && cnt[best] >= second * 3) best + 1 else 0
    }
    private var tabWarnAt = 0L

    /** 퀵슬롯이 F2 탭이 아니면(F1·F3) 퍼플 F2를 눌러 되돌림.
     *  12/22 17:22: 사냥 중 탭이 F1로 바뀌어 F10(여관열쇠)·F8(말두)·F5(턴언데드)가 엉뚱한 칸을 써서 귀환 못 하고 사망 */
    private suspend fun ensureTab2() {
        val t = slotTab()
        if (t == 0 || t == 2) return
        val h = keys[Key.F2] ?: run { locateKeys(); keys[Key.F2] }
        if (h == null) {
            if (now() - tabWarnAt > 30_000) { tabWarnAt = now(); DLog.i("  ⚠ 퀵슬롯이 F$t 탭인데 퍼플 F2 버튼이 없어요 — 퍼플에 F2 버튼을 추가해 주세요") }
            return
        }
        DLog.i("  퀵슬롯이 F$t 탭 → 퍼플 F2로 되돌림")
        svc.tap(h.x, h.y); pause(350)
    }
    /** F2 탭 퀵슬롯에 있는 것들 */
    private val slotSpots = setOf(Spot.TELEPORT, Spot.TELE, Spot.TURN_UNDEAD, Spot.BER, Spot.INN_KEY, Spot.MANA_SET,
        Spot.MEDITATE, Spot.INT_SET, Spot.TALK_SCROLL, Spot.RETURN)

    private suspend fun press(s: Spot, after: Long = 700): Boolean {
        val k0 = p.key(s)
        if (s in slotSpots && k0 != Key.NONE && k0 != Key.POS && k0.name.startsWith("F")) ensureTab2()
        when (val k = k0) {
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
        // 화면이 통째로 검게 나와서 못 찾은 거면(12/22 02:37 — 축순이 없는 줄 알고 구매하러 감) 돌아올 때까지 기다렸다 다시
        if (waitIfBlack()) return click(s, timeout, after, fallback, double)
        if (!fallback) return false
        setStatus("$status (이미지 못 찾음 → 마커 위치)")
        if (double) svc.doubleTapSpot(s) else svc.tapSpot(s)
        pause(after)
        return true
    }

    /** 캡처 화면이 거의 다 검정 (퍼플 화면 꺼짐·다른 앱이 가림·잠깐 끊김) */
    private fun screenBlack(): Boolean = synchronized(CaptureService.lock) {
        val b = CaptureService.bmp ?: return false
        val w = CaptureService.bmpW.coerceIn(1, b.width); val h = b.height
        var bright = 0
        for (i in 1..15) for (j in 1..15) {
            val px = b.getPixel(w * i / 16, h * j / 16)
            if ((android.graphics.Color.red(px) + android.graphics.Color.green(px) + android.graphics.Color.blue(px)) / 3 > 20) bright++
        }
        bright <= 4
    }

    /** 화면이 검으면 돌아올 때까지(최대 1분) 기다리고 true. 검지 않으면 false. 1분 넘으면 멈춤 */
    private suspend fun waitIfBlack(): Boolean {
        if (!screenBlack()) return false
        DLog.i("  화면이 통째로 검게 나옴 → 돌아올 때까지 기다림 (최대 1분)")
        val st = status; setStatus("화면이 검게 나와요 — 돌아오길 기다리는 중")
        val end = now() + 60_000
        while (now() < end) {
            delay(500)
            if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요 — ▶ 를 다시 눌러 녹화를 허용해 주세요")
            if (!screenBlack()) { DLog.i("  화면 돌아옴 → 다시 찾기"); setStatus(st); delay(1500); return true }   // [시간 필요] 화면이 막 돌아오면 덜 그려진 화면이 1~2장 옴
        }
        DLog.shot("black", force = true)
        throw Stop("화면이 1분 넘게 검게 나와요 — 퍼플 화면이 꺼졌거나 다른 앱이 가렸어요")
    }

    // ---------- 전체 흐름 ----------
    private suspend fun run() {
        val pr0 = p
        val scr = Util.screenSize(svc)
        DLog.i("===== 시작 v${Updater.currentName(svc)} (빌드 ${Updater.currentCode(svc)}) 화면 ${scr.x}x${scr.y} · 키 " +
            Spot.values().filter { it.isAction }.joinToString(" ") { "${it.short}=${pr0.key(it).label}" } +
            " · MP귀환${pr0.mpReturn} HP귀환${pr0.hpReturn} 베르HP${pr0.berHp} 가득${pr0.mpFull} 심연${pr0.huntAbyss} 텔포${pr0.teleIdleSec}s/${pr0.teleMaxSec}s HP텔포${pr0.teleHpDrop}%" +
            " · 주문서구매${if (pr0.supplyOn) "켜짐" else "꺼짐"} 순간이동${if (pr0.tpMagic) "마법" else "주문서 ${pr0.tpMin}미만→${pr0.tpKeep}"} ${if (pr0.retClan) "혈맹귀환" else "귀환"} ${pr0.retMin}미만→${pr0.retKeep}")
        val first = read()
        DLog.i("  첫 판독: ${first.text()}")
        DLog.shot("start", force = true)
        turnStartAt = now(); expStart = null
        locateKeys()
        // 시작하면 먼저 ESC로 열린 창 모두 닫기
        setStatus("ESC로 창 모두 닫기")
        closeWindows()
        val needKeys = Spot.values().filter { it.isAction && it != Spot.BER }.map { p.key(it) }.filter { it.tpl != null }.toSet()
        val lost = needKeys.filter { it !in keys }
        if (lost.isNotEmpty()) {
            throw Stop("퍼플 버튼을 못 찾았어요: ${lost.joinToString(", ") { it.label }} — 퍼플 버튼 배치를 확인하거나 설정에서 다른 키를 고르세요")
        }
        // 출발점 세트: '장비 1/2' 아이콘을 찾아서 (1 = 지능, 2 = 엠틱)
        when (readSet()) {
            2 -> { manaSet = true; DLog.i("  시작 세트: 엠틱") }
            1 -> { manaSet = false; DLog.i("  시작 세트: 지능") }
            else -> DLog.i("  시작 세트 아이콘을 못 찾음 → ${if (manaSet) "엠틱" else "지능"}으로 봄")
        }
        // 창을 닫은 화면에서 존 글자 다시 읽기 (열린 창이 가렸거나 한두 장 애매했을 수 있음)
        if (!waitFor(3000) { it.zone != Zone.UNKNOWN }) { DLog.i("  시작 존 못 읽음 — 점수 ${ZoneReader.last}"); DLog.shot("zone_unknown", force = true) }
        val here = read()
        DLog.i("  시작 판독: ${here.text()}")
        var phase = when (here.zone) {
            // 말하는 섬 오라클 앞도 'Combat zone' (12/22 녹화) → 오라클이 보이고 ATS가 꺼져 있으면 사냥터가 아니라 마을
            Zone.COMBAT -> if (!here.ats && find("ORA_NPC") != null) { DLog.i("  전투존이지만 오라클 앞(마을)"); goBack(fromTown = true); Phase.REST }
                else Phase.HUNT
            Zone.NORMAL -> Phase.ENTER
            // 안전존이면 여관방에 들어간 뒤 MP 회복부터 (Doo 12/22): 이미 방이면 그대로, 열쇠 있으면 열쇠로, 없으면 사서
            Zone.SAFE -> {
                if (inRoom()) DLog.i("  이미 여관방 → 바로 시작") else goBack(fromTown = true)
                Phase.REST
            }
            // 존을 못 찾으면 멈추지 않고 (Doo 12/22): ATS 중이면 이어서 사냥, 아니면 말하는 섬 여관 방에서 시작
            Zone.UNKNOWN -> if (here.ats) Phase.HUNT else { if (!inRoom()) startAtInn(); Phase.REST }
        }
        while (true) {
            phase = when (phase) {
                Phase.REST -> {
                    if (turn == 0 && !License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                    rest()
                    // MP 회복 → 순간이동·귀환 주문서 확인·구매(오렌 비우스) → 버프 → 축순
                    supply()
                    buffs()
                    licJob?.join(); licJob = null
                    if (!License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                    // 개선용 자동 보내기: 켜면 매 턴 녹화해서 보냄 (최대 5판, 다 보내면 저절로 꺼짐)
                    val pp = p
                    if (pp.admin && pp.fbOn && pp.fbToken.isNotBlank() && pp.fbLeft > 0 && !Recorder.on) {
                        pp.fbLeft = pp.fbLeft - 1
                        if (pp.fbLeft == 0) pp.fbOn = false
                        fbTurn = turn + 1
                        Recorder.armed = true; Recorder.start(svc)
                        DLog.i("  🎥 개선용 녹화 시작 (${fbTurn}번째 턴)")
                    }
                    Phase.GO
                }
                Phase.GO, Phase.ENTER -> {
                    guardOn = true; guardHp = -1; lowHits = 0
                    try {
                        val inside = phase == Phase.GO && p.pcRoom && pcGo()
                        if (phase == Phase.GO && !p.pcRoom) teleport()
                        if (!inside) enter()
                        Phase.HUNT
                    } catch (d: Danger) {
                        guardOn = false
                        // '발을 내딛는다'를 누르고 2.5초~10초가 지났는데도 아직 오렌 설벽(노멀존)에서 맞는 중 = 들어가지 못함 → ATS 이용 시간 끝
                        // (누르자마자 맞은 건 아직 이동 전일 수 있음 — 12/21 0.3초 만에 맞고 '시간 초과'로 잘못 끝남, 채팅엔 299분 남음)
                        val since = now() - stepAt
                        if (since in 2_500 until 10_000 && read().zone == Zone.NORMAL) timeOver()
                        escape(d.hp)
                        Phase.REST
                    } finally { guardOn = false }
                }
                Phase.HUNT -> { hunt(); huntEndAt = now(); Phase.BACK }
                Phase.BACK -> {
                    // 무게 50% 이상이면 날빠 팔고 여관으로
                    var sold = false
                    if (p.sellNalppa) {
                        if (read().ats) { setStatus("ATS 끄기"); press(Spot.ATS, 0); waitFor(4000) { !it.ats } }
                        val w = withBarHidden { withContext(Dispatchers.Default) { Vision.readWeight() } }
                        DLog.i("  무게 ${w ?: "?"}% (${Vision.last["WEIGHT"]})")
                        if (w != null && w >= 50) { sellNalppa(); sold = true }
                    }
                    goBack(fromTown = sold)
                    // 여관 도착 즉시 마나 세트 + 메디 (경험치 기록·서버 확인은 그 다음)
                    startRecover()
                    turn++
                    if (Recorder.on && Recorder.armed) { Recorder.armed = false; Recorder.stop(); DLog.i("  🎥 한 사이클 완료 → 녹화 끝") }
                    if (fbTurn > 0) {
                        val t = fbTurn; fbTurn = 0
                        scope.launch(Dispatchers.IO) {
                            var w = 0
                            while (Recorder.on && w++ < 60) delay(500)
                            Feedback.upload(svc, Recorder.lastFile, t)
                        }
                    }
                    licJob = scope.launch(Dispatchers.IO) { runCatching { License.addTrialTurn(svc) } }   // 기다리지 않음
                    if (!License.isLicensed(svc)) DLog.i("  체험 ${License.trialUsed(svc)}/${License.TRIAL_TURNS}턴")
                    // 리포트: 여관 도착 후 경험치 읽어서 이번 턴 획득량 기록
                    val e0 = expStart
                    val e1 = if (e0 != null) readExpStable() else null
                    val g = if (e0 != null && e1 != null) Report.gain(e0, e1) else null   // 줄었으면 판독 실수 → null, 기록 안 함 (fb 3/5)
                    if (e0 != null && e1 != null && g != null) {
                        Report.add(svc, Report.Turn(System.currentTimeMillis(), now() - turnStartAt, (huntEndAt - huntStartAt).coerceAtLeast(0), g, e0, e1))
                        DLog.i("  리포트: 경험치 ${e0.text()} → ${e1.text()} (${Report.pct(g)}) 턴 %d초 사냥 %d초".format((now() - turnStartAt) / 1000, (huntEndAt - huntStartAt) / 1000))
                    } else if (e0 != null && e1 != null) DLog.i("  리포트: 경험치가 줄어 보임 ${e0.text()} → ${e1.text()} → 기록 안 함")
                    turnStartAt = now(); expStart = null
                    if (p.maxTurns in 1..turn) throw Stop("목표 ${turn}턴 완료", done = true)
                    Phase.REST
                }
            }
            errSince = 0L   // 단계를 하나 끝냄 = 정상 → 오류 시간 초기화
        }
    }

    /** 이동·입장 중 맞음 → 여관으로 피신 (여관열쇠 → 없으면 말하는 두루마리로 말섬 여관 가서 열쇠 사서 방으로) */
    private suspend fun escape(hp: Int) {
        setStatus("턴 ${turn + 1} · HP 감소(${hp}%) → 여관으로 피신")
        DLog.i("  이동 중 HP ${hp}% → 여관으로 피신"); DLog.shot("escape", force = true)
        // 베르를 눌렀으면 마을(안전존)에 도착 → 마을에서 여관열쇠 쓰는 흐름으로
        val bered = now() - berAt < 5000 && waitFor(4000) { it.zone == Zone.SAFE }
        goBack(fromTown = bered)
        startRecover()
    }

    // ---------- 정비 ----------
    private suspend fun rest() {
        val pr = p
        // 시작은 지능 세트로 가정. MP가 가득이면 세트 안 바꾸고 바로 출발,
        // 모자라면 마나회복 세트로 한 번 바꾸고 → 가득 차면 지능 세트로 바꾼 뒤 축순
        if (read().mp >= pr.mpFull) {
            recovering = false
            if (manaSet) { DLog.i("  MP 가득 → 지능 세트로"); switchSet(1) }
            else DLog.i("  MP 가득 ${read().mp}% → 세트 그대로(지능) 바로 출발")
        } else {
            if (!recovering) startRecover()
            recovering = false
            val medi = mediOn
            val end = now() + pr.restMaxMin * 60_000L
            var full = 0
            var best = 0
            var bestAt = now()
            var recast = 0
            var lastLog = 0L
            while (true) {
                pause(1000)   // [시간 필요] MP 회복 확인 간격 (메디테이션)
                val r = CaptureService.reading ?: continue
                setStatus("턴 ${turn + 1} · MP 회복 ${r.mp}% / ${pr.mpFull}%")
                if (now() - lastLog > 10_000) { lastLog = now(); DLog.i("  회복 판독 ${r.text()}") }
                if (r.mp >= pr.mpFull) { if (++full >= 2) break } else full = 0
                // 직전 판독보다 오르면 '회복 중'. (예전엔 최고값 기준이라, 여관 도착 직후 MP 오판독(65%)이 최고값이 돼서
                //  잘 차고 있는데도 90초 뒤 메디를 다시 눌러 메디가 끊겼음 — fb 3/5)
                if (r.mp > best) bestAt = now()
                best = r.mp
                // MP 바가 96%에서 멈춰 보일 때가 많음(바 끝 판독) → 기준 -4% 이상에서 12초 동안 안 오르면 가득으로 봄 (fb 5/5)
                if (r.mp >= pr.mpFull - 4 && now() - bestAt > 12_000) { DLog.i("  MP ${r.mp}%에서 멈춤 → 가득으로 보고 출발"); break }
                // 90초 동안 MP가 안 오르면 메디테이션 다시
                if (medi && now() - bestAt > 90_000) {
                    if (++recast > 3) throw Stop("MP가 오르지 않아요 — 메디테이션 버튼을 확인하세요")
                    press(Spot.MEDITATE, 1500)   // [시간 필요] 메디테이션 다시 시전
                    bestAt = now()
                }
                if (now() > end) throw Stop("MP가 ${pr.restMaxMin}분 안에 다 차지 않았어요")
            }
            // 가득 참 → 지능 세트로 되돌리고 출발
            if (manaSet) { setStatus("턴 ${turn + 1} · 지능 세트"); switchSet(1) }
        }
    }

    /** 버프 (주문서 구매 뒤, 축순 이동 직전 — 버프 시간이 아깝지 않게) */
    private suspend fun buffs() {
        val pr = p
        for (b in Spot.BUFFS) if (press(b, 0)) { setStatus(b.label); pause(pr.buffGap.toLong()) }   // [시간 필요] 버프 시전·재사용 간격 (설정값)
    }

    // ---------- 날빠 판매 (요정사냥과 같은 방식) ----------
    /** 말하는 두루마리 › [오렌] 텔레포터 → 잡화상 비우스 → Sell → 목록 맨 밑 '날이 빠진 무기' 줄마다 ▲ → Sell. 실패해도 사냥은 계속 */
    private suspend fun sellNalppa() {
        val t = "턴 ${turn + 1} · 날빠 판매"
        if (!openBius(t)) return
        // Sell → 판매 목록
        setStatus("$t · Sell")
        // Sell 누름 → 판매 목록(아래 'Sell' 버튼)이 보이면 바로. 안 열리면 다시 (최대 3번)
        val listed = retryUntil("Sell → 판매 목록", 5000, act = {
            waitHit("SELL_BTN", 4000)?.let { svc.tap(it.x, it.y) }
        }) { find("SELL_OK") != null }
        if (!listed) { DLog.i("  날빠 판매 실패 — 판매 목록이 안 열림 (Sell 버튼 ${Vision.last["SELL_BTN"]})"); DLog.shot("sell_nolist"); closeWindows(); return }
        // 목록 맨 밑으로 — 날빠는 늘 맨 아래에 쌓이니 맨 밑 화면에 보이는 것만 판매
        setStatus("$t · 목록 맨 밑으로")
        repeat(3) {   // 밑으로 내리기 3번 (사용자 요청)
            val (x1, y1) = Vision.toDev(700f, 560f); val (x2, y2) = Vision.toDev(700f, 110f)
            svc.swipe(x1, y1, x2, y2, 350); pause(450)   // [시간 필요] 스크롤이 멈출 시간 (끝을 알 화면 표시 없음)
        }
        pause(500)   // [시간 필요] 마지막 스크롤 관성
        val rows = withContext(Dispatchers.Default) { Vision.findAll(svc, "SELL_ROW") }.sortedBy { it.top }
        val mamul = if (p.sellMamul) withContext(Dispatchers.Default) { Vision.findAll(svc, "SELL_ROW2") }.sortedBy { it.top } else emptyList()
        DLog.i("  날빠 줄 ${rows.size}개 · 마물의 기운 줄 ${mamul.size}개")
        if (rows.isEmpty() && mamul.isEmpty()) { DLog.i("  날빠·마물 없음 — 판매 안 함"); closeWindows(); return }
        // 줄마다 개수 ▲ 한 번 (0 → 1). ▲ = 이름 템플릿(162×26) 왼쪽 위에서 (287, 50)
        for (r in rows) {
            val k = r.w / 162f
            svc.tap(r.left + 287 * k, r.top + 50 * k)
            pause(350)   // [시간 필요] 연속 터치 간격 (개수 칸 숫자 판독은 없음 — 캡처 필요: ▲ 누른 뒤 개수 1인 줄)
        }
        // 마물의 기운: 같은 줄 모양 → ▲ = 이름 템플릿(162×26) 왼쪽 위에서 (287, 51)
        for (r in mamul) {
            val k = r.w / 162f
            svc.tap(r.left + 287 * k, r.top + 51 * k)
            pause(350)   // [시간 필요] 연속 터치 간격
        }
        setStatus("$t · 날빠 ${rows.size} · 마물 ${mamul.size} Sell")
        val ok = find("SELL_OK")
        if (ok == null) { DLog.i("  날빠 판매 실패 — 목록 아래 'Sell' 못 찾음"); closeWindows(); return }
        svc.tap(ok.x, ok.y)
        // 판매 목록이 닫히면 바로 (예전: 1.2초 고정 + 3초)
        waitUntil(5000, 250) { find("SELL_OK") == null }
        if (find("SELL_OK") == null) DLog.i("  날빠 ${rows.size}개 · 마물의 기운 ${mamul.size}줄 판매 완료")
        else { DLog.i("  날빠 판매 확인 안 됨 (목록이 안 닫힘)"); DLog.shot("sell_noclose"); closeWindows() }
    }

    // ---------- 비우스 구매 (요정사냥 buyAllAtBius 가져옴) ----------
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
            CaptureService.wantAt = realNow(); pause(400)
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
    /** 비우스 구매 목록에서 개수 칸 가운데가 이 높이(기준 화면)보다 아래면 목록 끝에 잘려서 안 보임 */
    private val BIUS_QTY_MAX_Y = 590f

    private suspend fun typeQty(x: Float, y: Float, want: Int, what: String, mode: Int): Boolean {
        qtyWrongValue = false
        if (!typeWith(want.toString(), mode)) { DLog.i("  개수 입력 실패"); if (svc.editField() != null) { svc.hideKeyboard(); pause(500) }; return false }
        // 입력 뒤 칸에 게임 커서 '|'가 깜빡이며 숫자 바로 옆에 붙음 ("16|") → 커서가 보일 때 읽으면 틀림 (v0.30.5 녹화).
        // 그래서 깜빡임 한 주기 넘게 여러 번 읽고, 한 번이라도 입력한 개수로 읽히면 맞음.
        var got: Int? = null
        val seen = ArrayList<String>()
        for (i in 0 until 6) {
            CaptureService.wantAt = realNow(); pause(if (i == 0) 500 else 260)
            val g = withContext(Dispatchers.Default) { Vision.readShopQty(svc, x, y) }
            seen += (g?.toString() ?: "?")
            if (g != null) got = g
            if (g == want) break
        }
        DLog.i("  $what 개수 칸 확인: 입력 $want → 칸 ${got ?: "못 읽음"} (읽은 값 ${seen.joinToString(",")} · ${Vision.last["QTY"]}) · 방식 $mode")
        if (got == want) {
            if (p.qtyMode != mode) { p.qtyMode = mode; DLog.i("  " + "개수 입력은 '${QTY_MODES[mode]}' 방식이 맞음 → 앞으로 이 방식") }
            return true
        }
        qtyWrongValue = got != null   // 못 읽은 것은 입력 방식 탓이 아님 → 방식은 그대로 두고 다시
        DLog.shot("qty_wrong", force = true)
        DLog.i("  " + "$what 개수 칸이 ${got?.let { "${it}개" } ?: "안 읽힘"} (입력 ${want}개, '${QTY_MODES[mode]}') → 이 물건만 취소하고 다시")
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

    /**
     * 개수 칸을 ▲/▼로 [want]에 맞춤 (차이가 25 이하일 때만). 못 맞추면 ▼로 0까지 내림. 마지막으로 읽은 값.
     * ▲ = 칸 가운데에서 오른쪽 22px, ▼ = 왼쪽 22px (기준 화면)
     */
    private suspend fun nudgeQty(tx: Float, ty: Float, rowH: Float, want: Int): Int? {
        suspend fun rd(): Int? { CaptureService.wantAt = realNow(); pause(350); return withContext(Dispatchers.Default) { Vision.readShopQty(svc, tx, ty) } }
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

    /** 비우스에서 살 물건 한 줄: 줄 이미지 · 개수 칸 위치 비율 · 이름 · 지금 개수 · 살 개수 */
    private class BiusItem(val st: String?, val tpl: String, val qx: Float, val qy: Float, val label: String, val have: Int?, val need: Int) {
        var modeIdx = 0
    }


    /** OK = 맞게 들어감, NOROW = 목록에 그 줄이 없음, BAD = 못 넣었거나 칸이 틀림·안 읽힘 (사면 안 됨) */
    private enum class RowRes { OK, NOROW, BAD }

    /** 지금 화면에서 그 줄. 맨 왼쪽 것 ('귀환 주문서'가 '혈맹 귀환 주문서' 안에서도 비슷하게 잡히는데, 진짜 줄은 글자가 더 왼쪽에서 시작) */
    private suspend fun biusRow(it: BiusItem): Vision.Hit? = withContext(Dispatchers.Default) { Vision.findAll(svc, it.tpl) }.minByOrNull { h -> h.left }

    /**
     * 그 줄의 개수 칸까지 목록 안에 다 보이는지. 목록 맨 아래(기준 화면 602)에 걸친 줄은 이름만 보이고 개수 칸이 잘려서
     * 숫자를 못 읽고, 누르면 게임이 목록을 저절로 넘겨 줄이 움직임 (v0.40.0 리포트: 순간이동 주문서 칸이 606~608)
     */
    private fun qtyVisible(it: BiusItem, row: Vision.Hit) = Vision.toCanon(row.left, row.top + it.qy * row.h).second <= BIUS_QTY_MAX_Y

    /** 구매 목록에서 그 줄을 찾아 개수 입력 */
    private suspend fun enterBiusRow(it: BiusItem, mode: Int): RowRes {
        var row: Vision.Hit? = null
        for (i in 0 until 24) {
            pause(if (i == 0) 200 else 250)
            val a1 = biusRow(it)
            if (a1 != null) {
                if (!qtyVisible(it, a1)) {
                    // 줄이 맨 아래에 걸쳐 개수 칸이 안 보임 → 줄 한 개 반쯤만 더 올림
                    DLog.i("  ${it.label} 개수 칸이 목록 아래로 잘림 → 조금 더 넘김")
                    val (x1, y1) = Vision.toDev(700f, 470f); val (x2, y2) = Vision.toDev(700f, 360f)
                    svc.swipeHold(x1, y1, x2, y2, 500, 250); pause(500 + 250 + 250)
                    continue
                }
                // 목록이 멈춘 상태에서 같은 자리에 두 번 보여야 인정 (미끄러지는 중에 누르면 다른 줄이 눌림)
                CaptureService.wantAt = realNow(); pause(220)
                val a2 = biusRow(it)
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
        if (row == null) { DLog.i("  구매 목록에 ${it.label} 줄 없음 — ${Vision.last[it.tpl]}"); DLog.shot("bius_norow_${it.tpl}"); return RowRes.NOROW }
        var tx = row.left + it.qx * row.w
        var ty = row.top + it.qy * row.h
        val q = qtyFor(it.need, mode)
        var moved = false
        setStatus("${it.label} · ${q}개 입력 (지금 ${it.have ?: "?"}개)")
        if (!openQty(tx, ty, row.h, 29f)) {
            if (svc.editField() != null) { svc.hideKeyboard(); pause(400) }
            // ▲가 눌려 들어간 작은 숫자면 그 줄에서 바로 맞춤
            val g = withContext(Dispatchers.Default) { Vision.readShopQty(svc, tx, ty) }
            return if (g != null && g != 0 && nudgeQty(tx, ty, row.h, q) == q) RowRes.OK else RowRes.BAD
        }
        // 누르면서 목록이 저절로 넘어갔으면 새 자리에서 개수 칸을 읽음 (고른 줄은 그대로라 입력은 그 줄에 들어감).
        // 키보드를 닫으려고 '뒤로'를 누르지 않음 — 그 뒤 구매 목록이 사라졌음 (v0.40.0 리포트)
        CaptureService.wantAt = realNow(); pause(220)
        val chk = biusRow(it)
        if (chk != null && kotlin.math.abs(chk.top - row.top) > 6) {
            DLog.i("  ${it.label} 줄이 움직임 (%.0f → %.0f) → 새 자리에서 확인".format(row.top, chk.top))
            if (!qtyVisible(it, chk)) return RowRes.BAD
            tx = chk.left + it.qx * chk.w; ty = chk.top + it.qy * chk.h
            moved = true
        }
        if (typeQty(tx, ty, q, it.label, mode)) return RowRes.OK
        // 입력 방식 탓(틀린 숫자)일 때만 다음엔 다른 방식 — 입력칸이 안 열린 건 방식 탓이 아님 (v0.32.3: 맞는 방식 1을 두고 0·2로 바뀌던 문제)
        if (qtyWrongValue && !moved) it.modeIdx++
        // 줄이 움직였는데 숫자가 안 맞으면 다른 줄에 들어갔을 수도 있음 → ▲/▼로 맞추지 말고 취소
        if (moved) return RowRes.BAD
        // 조금 틀렸으면 창을 닫지 말고 ▲/▼로 맞춤
        val fixed = nudgeQty(tx, ty, row.h, q)
        return when {
            fixed == q -> { DLog.i("  ${it.label} ▲/▼로 ${q}개 맞춤"); RowRes.OK }
            else -> RowRes.BAD
        }
    }

    /**
     * 물건을 하나씩 따로 삼: 구매 목록 열기 → 개수 입력·확인 → Buy → 다음 물건.
     * (예전엔 다 넣고 Buy 한 번 → 한 물건이 틀리거나 안 읽히면 맞게 넣은 물건까지 취소됨, 요정사냥 12/22 리포트)
     * 개수가 확인되지 않으면 절대 Buy 하지 않고 창을 닫음. 줄이 움직였거나 '뒤로 가기'에 목록이 닫힌 경우도 목록부터 다시 엶.
     */
    private suspend fun buyAllAtBius(items: List<BiusItem>) {
        val modes = qtyModeOrder()
        for (it in items) {
            var bought = false
            var misses = 0   // 틀린 숫자(방식을 바꿔 다시) 말고 다른 이유로 실패한 횟수 — 3번이면 이 물건은 포기
            while (!bought && misses < 3 && it.modeIdx < modes.size) {
                if (!openBius("비우스 구매")) { misses++; continue }
                setStatus("비우스 구매 · Buy (${it.label})")
                // Buy → 구매 목록 확인 (안 열리면 Buy 다시, 최대 3번)
                if (find("BIUS_BUY") == null && !waitTpl("BIUS_BUY", 3000)) { misses++; closeWindows(); continue }
                if (!actUntil("비우스 구매 목록", 4000, act = { tapTpl("BIUS_BUY", 1500, 0) }, ok = { find("ARROW_BUY_OK") != null })) {
                    DLog.i("  비우스 구매 목록 안 열림"); DLog.shot("bius_nolist"); misses++; closeWindows(); continue
                }
                // 앞 물건에서 맞은 방식이 있으면 그걸로 (typeQty가 맞은 방식을 p.qtyMode에 기억)
                val before = it.modeIdx
                val mode = if (before == 0) p.qtyMode.coerceIn(QTY_MODES.indices) else modes[before]
                val res = enterBiusRow(it, mode)
                if (res != RowRes.OK) {
                    if (it.modeIdx == before) misses++
                    DLog.i("  ${it.label} 개수 확인 안 됨 ($res) → 사지 않고 창 닫음 ($misses/3)"); closeWindows(); continue
                }
                val q = qtyFor(it.need, mode)
                pause(300)
                setStatus("비우스 구매 · ${it.label} ${q}개 Buy")
                if (!tapTpl("ARROW_BUY_OK", 2000, 0)) { DLog.i("  구매 버튼이 안 보임 (목록이 닫힘?) → 다시"); misses++; closeWindows(); continue }
                bought = true   // Buy를 눌렀으면 다시 사지 않음 (두 번 사는 것 방지)
                if (waitUntil(3000, 200) { find("ARROW_BUY_OK") == null })
                    DLog.i("  " + if (it.st == null) "${it.label} ${q}개 구매" else "${it.label} ${q}개 구매 (${it.have?.let { h -> "${h}개 → " } ?: "개수 못 읽음 → "}${it.st})")
                else { DLog.i("  ${it.label} Buy를 눌렀는데 구매 목록이 안 닫힘"); DLog.shot("bius_noclose"); closeWindows() }
            }
            if (!bought) DLog.i("  ${it.label} 구매 실패 → 다음 물건으로")
        }
    }

    // ---------- 순간이동·귀환 주문서 자동 구매 (턴사냥 전용, Doo 12/22) ----------
    // 여관 MP 회복 → 개수 확인 → 모자란 것만 오렌 비우스에서 한 번에 구매 → 버프 → 축순 이동

    /** 이번 실행에서 이미 띄운 알림 (같은 알림 반복 안 함) */
    private val warned = HashSet<String>()
    private fun warnOnce(key: String, msg: String) {
        if (!warned.add(key)) return
        DLog.i("  ⚠ $msg")
        svc.alert("턴사냥 알림", msg)
    }
    /** 순간이동 주문서 칸(F11) 숫자를 못 읽었는데 이미 한 번 사 봤는지 */
    private var tpUnreadBought = false

    /** 퀵슬롯 F[k] 칸 개수 (못 읽으면 한 번 더) */
    private suspend fun readSlot(k: Int): Int? {
        CaptureService.wantAt = realNow(); pause(250)   // [시간 필요] 새 화면 캡처가 들어올 간격
        var n = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(k)) }
        if (n == null) { CaptureService.wantAt = realNow(); pause(400); n = withContext(Dispatchers.Default) { Vision.readSlotCount(svc, Vision.slotBox(k)) } }
        DLog.i("  퀵슬롯 F$k 개수: ${n ?: "숫자 없음"} (${Vision.last["SLOT"]})")
        return n
    }

    /** 주문서 구매 중이고 비우스 앞에 있음 */
    private var nearBius = false

    private suspend fun supply() {
        nearBius = false
        val pr = p
        if (!pr.supplyOn) return
        val items = ArrayList<BiusItem>()
        // 순간이동 (F11): 마법이면 확인도 구매도 안 함
        val tp = readSlot(11)
        if (pr.tpMagic) {
            if (tp != null) warnOnce("tpMagic", "설정은 '순간이동 마법'인데 F11 칸에 숫자(${tp})가 보여요 — 주문서라면 설정에서 '순간이동 주문서'로 바꿔 주세요")
        } else if (tp == null) {
            // 0장이라 칸이 비었을 수도, 마법이라 숫자가 없을 수도 있음 → 한 번만 사 보고, 그래도 숫자가 없으면 알림
            if (!tpUnreadBought) {
                tpUnreadBought = true
                DLog.i("  F11 순간이동 주문서 숫자 없음 → 0장으로 보고 한 번 구매")
                items += BiusItem("0장 → ${pr.tpKeep}장", "ROW_TP", 263f / 172f, 50f / 29f, "순간이동 주문서", 0, pr.tpKeep.coerceIn(1, 999))
            } else warnOnce("tpNoNum", "설정은 '순간이동 주문서'인데 F11 칸에 숫자가 안 보여요 — 순간이동 마법이라면 설정에서 '순간이동 마법'으로 바꿔 주세요")
        } else if (tp < pr.tpMin) {
            items += BiusItem("${tp}장 → ${pr.tpKeep}장", "ROW_TP", 263f / 172f, 50f / 29f, "순간이동 주문서", tp, (pr.tpKeep - tp).coerceIn(1, 999))
        } else DLog.i("  순간이동 주문서 ${tp}장 ≥ ${pr.tpMin}장 → 안 삼")
        // 귀환 (F12 = 베르)
        val ret = readSlot(12)
        val retName = if (pr.retClan) "혈맹 귀환 주문서" else "귀환 주문서"
        if (ret == null) {
            warnOnce("retNoNum", "F12(베르) 칸에 $retName 숫자가 안 보여요 — 다 썼으면 한 번 사 둘게요. 계속 이러면 F12 칸을 확인해 주세요")
        }
        val retHave = ret ?: 0
        if (retHave < pr.retMin) {
            val row = if (pr.retClan) Triple("ROW_CRET", 278f / 197f, 51f / 29f) else Triple("ROW_RET", 278f / 141f, 51f / 29f)
            items += BiusItem("${retHave}장 → ${pr.retKeep}장", row.first, row.second, row.third, retName, ret, (pr.retKeep - retHave).coerceIn(1, 999))
        } else DLog.i("  $retName ${retHave}장 ≥ ${pr.retMin}장 → 안 삼")
        if (items.isEmpty()) return
        setStatus("턴 ${turn + 1} · 주문서 구매 (${items.joinToString(" · ") { it.label }})")
        if (!openBius("주문서 구매")) { DLog.i("  주문서 구매 실패 — 비우스에 못 감 → 그대로 출발"); closeWindows(); return }
        nearBius = true
        buyAllAtBius(items)
        nearBius = false
        closeWindows()
    }

    /** 말하는 두루마리 › [오렌] 텔레포터 → 잡화상 비우스 대화창이 열리면 true. [nearBius]면 이동은 건너뜀 (날빠 판매·주문서 구매 같이 씀) */
    private suspend fun openBius(t: String): Boolean {
        if (find("BIUS_TITLE") != null) return true
        // 이번 구매에서 이미 비우스와 대화했으면 아직 그 자리 → 두루마리로 다시 이동하지 않고 바로 눌러 봄
        if (nearBius) {
            svc.tapSpot(Spot.BIUS)
            if (waitHit("BIUS_TITLE", 3000) != null) return true
            nearBius = false
        }
        var arrived = false
        for (n in 0 until 2) {
            setStatus("$t · 말하는 두루마리 → [오렌] 텔레포터")
            if (p.key(Spot.TALK_SCROLL) == Key.NONE) { DLog.i("  $t 건너뜀 — 말하는 두루마리 키 없음"); return false }
            val town = openTalk("TALK_TOWN", required = false)
            if (town == null) { DLog.i("  두루마리에서 '[오렌] 텔레포터'를 못 찾음 → $t 건너뜀"); closeWindows(); return false }
            svc.tap(town.x, town.y)
            // [시간 필요] 도착 후 talkWait: 비우스는 좌표로 누르고 확인할 NPC 이미지가 없어서 그대로 (캡처 필요: 오렌 텔레포터 도착 화면의 비우스)
            if (waitFor(10_000) { it.zone == Zone.SAFE }) { pause(p.talkWait.toLong()); arrived = true; break }
            closeWindows()
        }
        if (!arrived) { DLog.i("  $t 실패 — 오렌에 못 감"); return false }
        for (n in 0 until 3) {
            setStatus("$t · 잡화상 비우스 대화 (${n + 1}/3)")
            // 오렌 텔레포터 도착 위치가 늘 같아서 비우스는 좌표로 누름 ([위치] › '비우스'로 조정)
            svc.tapSpot(Spot.BIUS)
            if (waitHit("BIUS_TITLE", 3000) != null) return true
            closeWindows()
        }
        DLog.i("  $t 실패 — 비우스 대화창이 안 열림"); closeWindows()
        return false
    }

    // ---------- 이동 ----------
    private suspend fun teleport() {
        var noList = 0
        var bought = false
        repeat(4) {
            setStatus("턴 ${turn + 1} · 축순 → ##버땅12시")
            press(Spot.TELEPORT, 0)
            // 기억 목록 줄은 더블 터치해야 이동함 (목록이 뜨는 즉시 찾음 — 예전: 0.4초 고정 후 3초)
            val listed = click(Spot.BOOKMARK, 4500, 0, fallback = false, double = true)
            if (!listed) {
                noList++
                // 축순을 눌러도 기억 목록이 2번 안 뜸 → 축순이 없는 것 → 구매 (한 번만)
                if (noList >= 2 && p.autoBuy && !bought) {
                    bought = true
                    DLog.i("  축순 기억 목록이 2번 안 열림 → 축순이 없는 것 같음 → 구매")
                    buyScrollsOrStop()
                    return@repeat
                }
                if (bought || !p.autoBuy) svc.doubleTapSpot(Spot.BOOKMARK) else return@repeat
            }
            // 존 글자가 바뀌면 이동 끝 (pause 400: 도착 직후 화면이 한두 장 늦게 오는 퍼플 지연 — 바로 일그러짐을 찾으면 이전 화면을 봄)
            if (waitFor(10_000) { it.zone == Zone.NORMAL || it.zone == Zone.COMBAT }) { pause(400); return }
        }
        throw Stop("축순 이동이 안 돼요 — 축순 버튼(F6)·기억 목록 이름(##버땅12시)을 확인하세요")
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
                pause(after); return true
            }
            if (now() >= end) break
            pause(150)
        }
        DLog.i("  [$name] 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("buy_$name")
        if (waitIfBlack()) return tapTpl(name, timeout, after, double)
        return false
    }

    private suspend fun waitTpl(name: String, timeout: Long): Boolean {
        val end = now() + timeout
        while (now() < end) { if (find(name) != null) return true; pause(200) }
        return false
    }

    /** 화면 키보드 대신 입력칸에 바로 글자를 넣고 보냄 */
    private suspend fun typeText(text: String): Boolean {
        if (!waitUntil(5000) { svc.editField() != null }) { DLog.i("  입력칸이 안 열림 (5초)"); return false }
        pause(200)   // [시간 필요] 입력칸이 막 열린 직후 넣으면 글자가 씹힘 (입력 간격)
        if (!svc.inputText(text)) return false
        // 칸에 글자가 들어간 게 보이면 바로 보내기 (예전: 0.3초 고정)
        if (!waitUntil(2000, 100) { svc.editField()?.text?.toString()?.contains(text) == true }) DLog.i("  입력칸 글자 확인 안 됨 → 그래도 보냄")
        svc.submitText()
        // 입력칸이 닫히면 바로 (예전: 0.7초 고정) — 3초 지나도 남아 있으면 키보드 닫기
        if (!waitUntil(3000, 100) { svc.editField() == null }) { svc.hideKeyboard(); waitUntil(2000, 100) { svc.editField() == null } }
        return true
    }

    private suspend fun closeWindows() {
        // [시간 필요] ESC 두 번 사이 0.4초: 겹친 창을 하나씩 닫는 키 입력 간격 (열린 창을 알아볼 공통 표시가 없음)
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400); svc.tap(it.x, it.y); pause(400) }
    }

    /** 한 번 구매 시도. 성공하면 true */
    private suspend fun buyScrolls(): Boolean {
        val pr = p
        val cnt = pr.buyCount
        setStatus("축순 구매 · 말하는 두루마리 → 트리아 중앙 시장")
        val tria = openTalk("TALK_TRIA") ?: return false
        svc.tap(tria.x, tria.y)
        // [시간 필요] 트리아 도착 대기: 상점 검색 여는 곳은 좌표로 누르고, 안전존→안전존 이동이라 존 글자로도 도착을 모름 (캡처 필요: 트리아 시장 도착 화면)
        pause(pr.talkWait.toLong())
        setStatus("축순 구매 · 상점 검색 열기")
        var opened = false
        repeat(3) {
            if (opened) return@repeat
            svc.tapSpot(Spot.SHOP_NPC)
            opened = waitTpl("SHOP_SEARCH", 3000)
        }
        if (!opened) { DLog.i("  상점 검색 창이 안 열림 (위치 › 여관 가기 › '상점검색' 마커 확인)"); DLog.shot("buy_nosearch"); return false }
        setStatus("축순 구매 · '순간이동' 검색")
        if (!tapTpl("SHOP_SEARCH", 3000, 0)) return false   // 다음 typeText가 입력칸을 확인 (예전: 0.5초 고정)
        if (!typeText("순간이동")) return false
        if (!tapTpl("SUG_SCROLL", 5000, 0)) return false   // 다음 단계가 '축복전체 ▾'를 확인 (예전: 0.9초 고정)
        setStatus("축순 구매 · 축복만 보기")
        // '축복전체 ▾' 는 한 번 눌러서는 목록이 안 펼쳐질 때가 있음 → 펼쳐질 때까지 최대 3번
        var opened2 = false
        repeat(3) {
            if (opened2) return@repeat
            if (!tapTpl("FILT_BLESS", 5000, 0)) return false
            opened2 = waitTpl("FILT_OPT", 2500)
        }
        if (!opened2) { DLog.i("  '축복' 목록이 안 펼쳐짐"); DLog.shot("buy_nofilter"); return false }
        // [시간 필요] 1.2초: '축복'으로 거른 목록이 다시 그려지는 시간. 걸러지기 전 목록에도 같은 축순 줄이 보여서 화면으로 구분 못 함 (캡처 필요: 거른 뒤 목록)
        if (!tapTpl("FILT_OPT", 3000, 1200)) return false
        setStatus("축순 구매 · 가장 싼 축순 더블클릭 → 이동")
        // 맨 위(가장 싼) 축순 줄을 더블클릭 2번 → '이동하시겠습니까? (y/n)' → Yes
        var asked = false
        repeat(2) {
            if (asked) return@repeat
            val row = waitHit("RES_ROW", 3000)   // 예전: 바로 한 번 + 0.8초 뒤 한 번
            if (row == null) { DLog.i("  검색 결과에 축순 줄이 없음 — 최고 ${Vision.last["RES_ROW"]}"); return@repeat }
            svc.doubleTap(row.x, row.y)
            // 첫 더블클릭에 창이 뜨면 두 번째는 안 누름 (예전: 0.35초 뒤 무조건 한 번 더)
            if (!waitTpl("YES_NO", 1200)) svc.doubleTap(row.x, row.y)
            asked = waitTpl("YES_NO", 4000)
        }
        if (!asked) { DLog.i("  '이동하시겠습니까' 가 안 뜸"); DLog.shot("buy_noyes"); return false }
        if (!tapTpl("YES_NO", 3000, 0)) return false
        if (!waitTpl("BUY_BTN", 12_000)) { DLog.i("  상점 창이 안 열림"); DLog.shot("buy_noshop"); return false }
        // 상점 물건 줄이 그려질 때까지 (예전: 0.6초 고정) — 안 보여도 아래에서 목록을 넘기며 찾음
        if (waitHit("SHOP_ROW", 3000) == null) DLog.i("  상점 물건 줄이 3초 안에 안 보임 → 그대로 찾기")
        setStatus("축순 구매 · ${cnt}개 입력")
        // 판매자 상점에서 축순이 어디 있는지 모르므로 이미지로 찾음 (없으면 목록을 넘기며 찾기)
        val row = findScrollInShop() ?: run { DLog.i("  상점에서 축순 모양 물건을 못 찾음 → 안 삼"); DLog.shot("buy_norow"); return false }
        // 줄을 누르면 개수 입력칸이 열림 → 열리면 바로 (예전: 0.5초 고정). 안 열리면 다시 눌러 봄 (최대 3번)
        if (!retryUntil("축순 줄 → 개수 입력칸", 2500, act = { svc.tap(row.x, row.y) }) { svc.editField() != null }) {
            DLog.i("  개수 입력칸이 안 열림 → 안 삼"); return false
        }
        if (!typeText(cnt.toString())) return false
        setStatus("축순 구매 · Buy")
        if (!tapTpl("BUY_BTN", 3000, 0)) return false   // Buy는 다시 누르면 두 번 살 수 있어서 재시도 안 함
        if (!waitTpl("BUY_OK", 6000)) { DLog.i("  '구매에 성공하였습니다'가 안 보임"); DLog.shot("buy_nook"); return false }
        DLog.i("  🛒 축순 ${cnt}개 구매 성공")
        setStatus("축순 ${cnt}개 구매 완료")
        pause(800)   // [시간 필요] '구매 성공' 알림이 사라질 시간 (닫힘을 알 화면 기준 없음 — 캡처 필요: 구매 후 상점 창)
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
            pause(900)   // [시간 필요] 목록 스크롤이 멈출 시간
        }
        return null
    }

    /** 구매 2번까지 시도, 그래도 안 되면 말하는 섬 여관으로 가서 멈춤 */
    private suspend fun buyScrollsOrStop() {
        repeat(2) { n ->
            if (buyScrolls()) return
            DLog.i("  축순 구매 실패 ${n + 1}/2")
            if (svc.editField() != null) { svc.hideKeyboard(); waitUntil(2000, 100) { svc.editField() == null } }
            closeWindows()
        }
        setStatus("축순 구매 실패 → 말하는 섬 여관으로 이동")
        openTalk("TALK_INN", required = false)?.let { svc.tap(it.x, it.y); waitFor(10_000) { it.zone == Zone.SAFE } }
        throw Stop("🛒 축순 구매에 실패해서 말하는 섬 여관으로 이동하고 멈췄어요 — 아데나·시장 화면을 확인하세요", fatal = true)
    }

    // ---------- PC방: 오라클로 이동 ----------
    /** 말하는 두루마리 → 말하는 섬 여관(앞) → 오라클 → 버땅/심연 → ATS 남은시간으로 입장 확인. 사냥터 안이면 true */
    private suspend fun pcGo(): Boolean {
        val abyss = p.huntAbyss
        repeat(3) { tries ->
            // 오라클이 안 보이면(여관 방 안 등) 말하는 두루마리로 여관 앞으로
            if (find("ORA_NPC") == null) {
                setStatus("턴 ${turn + 1} · PC방 · 말하는 두루마리 → 말하는 섬 여관")
                val inn = openTalk("TALK_INN") ?: run { closeWindows(); return@repeat }
                svc.tap(inn.x, inn.y)
                waitFor(10_000) { it.zone == Zone.SAFE }
                // 도착 후 오라클이 보이면 바로 (예전: 0.8초 고정)
                if (waitHit("ORA_NPC", 4000) == null) DLog.i("  여관 앞 도착 후 오라클이 4초 안에 안 보임")
            }
            // 오라클 누르기 → '오라클:' 대화창
            setStatus("턴 ${turn + 1} · PC방 · 오라클 대화")
            var opened = false
            for (i in 0 until 3) {
                val npc = waitHit("ORA_NPC", 3000)
                if (npc == null) { DLog.i("  오라클 못 찾음 — 최고 ${Vision.last["ORA_NPC"]}"); DLog.shot("notfound_ORA_NPC"); break }
                svc.tap(npc.x, npc.y)
                if (waitHit("ORA_TITLE", 2500) != null) { opened = true; break }
            }
            if (!opened) { closeWindows(); return@repeat }
            // 버림받은 자들의 땅 / 심연
            val name = if (abyss) "ORA_ABYSS" else "ORA_LAND"
            setStatus("턴 ${turn + 1} · PC방 · ${if (abyss) "버림받은 자들의 땅:심연" else "버림받은 자들의 땅"}")
            val opt = waitHit(name, 2500)
            if (opt == null) { DLog.i("  오라클 목록에서 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("notfound_$name"); closeWindows(); return@repeat }
            svc.tap(opt.x, opt.y)
            // 이동 기다림 (여관 앞을 벗어남). '발을 내딛는다'가 나오면 누름
            val end = now() + 10_000
            while (now() < end) {
                // 오라클 앞도 'Combat zone'이라 존만으로는 이동했는지 모름 → 오라클이 안 보여야 이동한 것
                if (read().zone != Zone.SAFE && find("ORA_NPC") == null) break
                find("OPT_STEP")?.let { svc.tap(it.x, it.y); waitUntil(2000) { find("OPT_STEP") == null } }   // 창이 닫히면 바로 (예전: 1초 고정)
                pause(250)
            }
            DLog.i("  PC방 이동 후 ${read().text()} (시도 ${tries + 1})")
            if (read().zone == Zone.SAFE || find("ORA_NPC") != null) { closeWindows(); return@repeat }
            pause(1200)   // [시간 필요] 던전에 내린 직후 ATS를 누르면 씹힘 (enteredByAts가 남은시간 글자로 다시 확인)
            if (enteredByAts()) return true
            if (waitFor(6000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) return true
            return false   // 노멀존 등에 내림 → 원래 입장 과정(일그러짐)으로
        }
        throw Stop("PC방 오라클로 이동이 안 돼요 — 여관 앞 오라클이 보이는지, PC방 혜택이 켜져 있는지 확인하세요")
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
        var portalFails = 0
        repeat(3) {
            // 남은시간 글자는 ATS 아이콘이 켜져 있을 때만 믿음 (축순 이동 중 화면에서 잘못 잡힌 적 있음)
            read().let { if (it.zone == Zone.COMBAT || (it.ats && it.atsTime)) { DLog.i("  이미 사냥터 안 (${it.text()}) → 입장 건너뜀"); return } }
            if (!openPortal()) {
                // 포탈 앞엔 적이 늘 기다림 → 그 자리에서 헤매지 않고 바로 빠른 귀환 → 축순으로 다시 (Doo 12/22, 최대 3번)
                portalFails++
                quickReturn("포탈 실패 ${portalFails}/3")
                if (portalFails >= 3) throw Stop("🌀 공간의 일그러짐을 3번 못 열어서 마을로 귀환하고 멈췄어요 — 포탈 주변·이미지를 확인하세요", fatal = true)
                setStatus("턴 ${turn + 1} · 귀환 → 축순으로 다시 (${portalFails + 1}/3)")
                teleport()
                guardOn = true; guardHp = -1   // 다시 오렌 설벽 → HP 감시 켜기
                return@repeat
            }
            val abyss = p.huntAbyss
            setStatus("턴 ${turn + 1} · ${if (abyss) "버림받은 자들의 땅:심연" else "버림받은 자들의 땅"} 선택")
            if (pickOption(abyss)) {
                setStatus("턴 ${turn + 1} · 발을 내딛는다")
                // 채팅에 이미 있던 '이용시간 초과' 줄 (예전 것) — 새로 뜬 것만 봄
                val baseTO = withContext(Dispatchers.Default) { Vision.findAll(svc, "TIME_OVER") }.map { it.y }
                click(Spot.OPT_STEP, 5000, 200)   // [시간 필요] 0.2초: 누른 터치가 들어갈 시간
                stepAt = now()
                // 요정사냥 방식 (12/22): 존 글자를 기다리지 않음 — 입장 직후엔 존이 몇 초 동안 '존?'이라 예전엔 5초 넘게 허비함
                //  0.35초 뒤 바로 ATS 켜기 → 'ATS 남은시간' 글자가 보이면 ATS 사냥터 입장 확인 → 곧바로 텔레포트
                // [시간 필요] 0.35초: 이동 직전에 누르면 씹힘. 아래에서 2.5초 지나도 안 켜지면 한 번 더 누름 (같은 키라 연달아 누르면 꺼짐)
                pause(350)
                setStatus("턴 ${turn + 1} · ATS 켜기 → 남은시간 확인")
                press(Spot.ATS, 100)
                var atsOk = false
                run {
                    val end = now() + 5000
                    var lastTO = 0L; var pressedAgain = false
                    while (now() < end) {
                        val r = CaptureService.reading
                        if (r != null && r.ats && r.atsTime) { atsOk = true; break }
                        if (now() - lastTO > 400) {
                            lastTO = now()
                            // 채팅에 '던전 이용시간이 초과되었습니다'가 새로 뜨면 바로 F12 → 종료
                            val hits = withContext(Dispatchers.Default) { Vision.findAll(svc, "TIME_OVER") }
                            if (hits.size > baseTO.size || hits.any { h -> baseTO.none { kotlin.math.abs(it - h.y) < 8 } }) {
                                DLog.i("  채팅: 던전 이용시간 초과 (${Vision.last["TIME_OVER"]})"); timeOver()
                            }
                        }
                        // 2.5초가 지나도 ATS가 안 켜졌으면(이동 중에 눌러서 씹힘) 한 번 더
                        if (!pressedAgain && now() - stepAt > 2500 && r != null && !r.ats && r.zone != Zone.NORMAL) {
                            pressedAgain = true; DLog.i("  ATS 안 켜짐 → 한 번 더"); press(Spot.ATS, 100)
                        }
                        pause(100)
                    }
                }
                if (atsOk) {
                    DLog.i("  ATS 남은시간 보임 → ATS 사냥터 입장 ✓ (내딛고 %.1f초)".format((now() - stepAt) / 1000f))
                    if (p.isOn(Spot.TELE)) {
                        setStatus("턴 ${turn + 1} · 입장 확인 → 바로 텔레포트")
                        press(Spot.TELE, 150); entryTeleAt = now()
                        DLog.i("  입장 확인 → 바로 텔레포트")
                    }
                    return
                }
                DLog.i("  ATS 남은시간 안 보임 (존 ${CaptureService.reading?.zone?.label})")
                // 5초가 지나도 그대로 오렌 설벽(노멀존)이면 '시간제한 던전 이용시간 초과' → 바로 귀환하고 종료 (12/21 녹화)
                if (read().zone == Zone.NORMAL) timeOver()
                if (waitFor(8000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) return
            }
        }
        throw Stop("입장이 안 돼요 — 공간의 일그러짐 대화가 안 열리거나, 오늘 이용 시간이 끝났을 수 있어요")
    }

    /** 입장하자마자 텔레포트한 시각 (사냥 시작 때 또 하지 않게) */
    private var entryTeleAt = 0L

    /** '발을 내딛는다'를 누른 시각 */
    private var stepAt = 0L

    /** 빠른 귀환: 베르 → 귀환 주문서 → 여관열쇠 순으로, 안전존이 보이면 끝 (각 6초) */
    private suspend fun quickReturn(why: String) {
        guardOn = false
        setStatus("턴 ${turn + 1} · $why → 빠른 귀환")
        DLog.i("  $why → 빠른 귀환"); DLog.shot("portal_fail", force = true)
        if (p.key(Spot.BER) != Key.NONE) { berNow(); if (waitFor(6000) { it.zone == Zone.SAFE }) return }
        if (press(Spot.RETURN, 0) && waitFor(6000) { it.zone == Zone.SAFE }) return
        if (press(Spot.INN_KEY, 0) && waitFor(6000) { it.zone == Zone.SAFE }) return
        DLog.i("  빠른 귀환 실패 → 말하는 두루마리로 여관")
        goInnByScroll()
    }

    /** ATS 이용 시간을 다 씀 → 빨리 귀환(베르/귀환 주문서/여관열쇠)하고 프로그램 종료 */
    private suspend fun timeOver(): Nothing {
        guardOn = false
        setStatus("ATS 이용 시간 끝 → 귀환하고 종료")
        DLog.i("  발을 내딛었는데 그대로 오렌 설벽 → ATS 이용 시간 초과로 봄"); DLog.shot("time_over", force = true)
        if (read().ats) { press(Spot.ATS, 0) }   // 귀환을 서두름 — 꺼진 건 확인하지 않음
        // 1) 베르(설정돼 있으면 바로)  2) 귀환 주문서  3) 여관열쇠
        // F12(베르) 바로 — 베르 키를 '안 씀'으로 해 뒀으면 퍼플 F12 버튼을 직접 누름
        if (p.key(Spot.BER) != Key.NONE) berNow()
        else {
            val f12 = keys[Key.F12]
            if (f12 != null) svc.tap(f12.x, f12.y)
            else if (!press(Spot.RETURN, 0)) press(Spot.INN_KEY, 0)
        }
        // 안전존이 보이면 바로. 안 되면 귀환 주문서·여관열쇠로 다시 (최대 2번 더)
        var safe = waitFor(8000) { it.zone == Zone.SAFE }
        repeat(2) { n ->
            if (safe) return@repeat
            DLog.i("  귀환이 안 됨 → 귀환 주문서·여관열쇠 다시 (${n + 1}/2)")
            if (!press(Spot.RETURN, 0)) press(Spot.INN_KEY, 0)
            safe = waitFor(8000) { it.zone == Zone.SAFE }
        }
        if (!safe) DLog.shot("time_over_noreturn", force = true)
        throw Stop("오늘 ATS 이용 시간을 다 썼어요 (매일 오전 6시 초기화) — 귀환하고 멈췄어요", done = true)
    }

    /** 발을 내딛은 뒤 ATS 켜기 → 5초 안에 'ATS 남은시간' 글자가 보이면 입장 확인 */
    private suspend fun enteredByAts(): Boolean {
        read().let { if (it.ats) return it.zone == Zone.COMBAT || it.atsTime }
        setStatus("턴 ${turn + 1} · ATS 켜기 → 남은시간 확인")
        press(Spot.ATS, 100)
        val ok = waitFor(5000, 150) { it.ats && it.atsTime }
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
     *  4) 그래도 안 되면 false → 바로 귀환 → 축순으로 다시 (최대 3번, enter())
     */
    private suspend fun openPortal(): Boolean {
        if (seen("PORTAL_TITLE")) return true
        setStatus("턴 ${turn + 1} · 공간의 일그러짐 누를 자리 찾는 중")
        if (tapPortal()) return true
        if (!portalLabelSeen) {
            // 이름표를 한 번도 못 찾음 → 예전 방식(보라 덩어리·일그러짐 이미지)으로 한 번만
            val c = scanPortal().firstOrNull()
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
                    setStatus("턴 ${turn + 1} · 일그러짐이 가려짐 → 다시 봄")
                    continue
                }
                // 누르기 직전 재확인: 바로 앞 화면에서도 비어 있었어야 누름 (지나가는 몬스터 피하기)
                if (!okBefore) { okBefore = true; continue }
                taps++
                DLog.i("  일그러짐 누름 ${taps}번째 (%.0f,%.0f · 여유 %.0f · 보임 %.0f%%)".format(pk.x, pk.y, pk.free, pk.vis * 100))
                svc.tap(pk.x, pk.y)
                if (waitImage("PORTAL_TITLE", if (taps == 1) 1200 else 1000)) { DLog.i("  일그러짐 대화창 열림 (${taps}번째)"); return true }
                if (taps == 1) setStatus("턴 ${turn + 1} · 대화창 안 뜸 → 다시 찾아 누름")
                // 캐릭터가 움직였을 수 있음 → 처음부터 두 장 다시
                prev?.img?.release(); prev = null; okBefore = false
            }
        } finally { prev?.img?.release() }
        return false
    }

    /** 축순 → ##버땅12시 로 다시 이동하고 오렌 설벽(노멀존) 확인. 마을(안전존)에 떨어지면 한 번 더 */
    private suspend fun retele() {
        repeat(3) {
            press(Spot.TELEPORT, 0)
            click(Spot.BOOKMARK, 4500, 0, double = true)
            // 노멀존(오렌 설벽) 글자가 보이면 바로 (예전: 2.5초 고정 후 한 번 읽음)
            if (waitFor(6000) { it.zone == Zone.NORMAL }) { pause(400); return }   // 400: 도착 직후 화면 지연 (teleport와 같음)
            val r = read()
            DLog.i("  축순 후 노멀존 아님(${r.zone.label}) → 다시"); DLog.shot("retele_${r.zone.name}")
        }
        throw Stop("축순으로 오렌 설벽에 못 갔어요 — 기억 목록(##버땅12시)을 확인하세요")
    }

    /** 화면 3장에서 일그러짐 후보: 보라 소용돌이 덩어리 (+ 근처에 일그러짐 이미지가 맞으면 가산점). 확실한 것만 점수순 */
    private suspend fun scanPortal(): List<Vision.Hit> {
        data class C(var x: Float, var y: Float, var sum: Double, var n: Int)
        val list = ArrayList<C>()
        val scr = Util.screenSize(svc)
        val near = scr.x * 0.035f
        repeat(3) { frame ->
            val hits = withContext(Dispatchers.Default) {
                // 1순위: 이름표 '공간의 일그러짐' 글자 (밤에도 보임) → 그 아래 몸통
                val labels = Vision.portalLabels(svc)
                if (labels.isNotEmpty()) {
                    DLog.i("    이름표=${Vision.last["LABEL"]}")
                    return@withContext labels.map { Vision.Hit(it.x, it.y, 2.0 + it.score) }
                }
                val blobs = Vision.portalBlobs(svc)
                val inv = Vision.invLeftX
                if (inv != null && frame == 0) DLog.i("    인벤토리 창 열림 → 그 안은 빼고 찾음")
                val tpl = (Vision.findAll(svc, "PORTAL", 0.6) + Vision.findAll(svc, "PORTAL2", 0.6)).filter { inv == null || it.x < inv }
                DLog.i("    보라=${blobs.joinToString(" ") { "%.0f@(%.0f,%.0f)".format(it.score, it.x, it.y) }} 이미지=${tpl.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }}")
                // 보라 덩어리 점수 = 넓이/1000 (+ 근처 이미지 점수), 이미지만 0.72 이상이면 그것도 후보
                blobs.map { b ->
                    val t = tpl.filter { kotlin.math.abs(it.x - b.x) < near * 2 && kotlin.math.abs(it.y - b.y) < near * 2 }.maxOfOrNull { it.score } ?: 0.0
                    Vision.Hit(b.x, b.y, b.score / 1000.0 + t)
                } + tpl.filter { it.score >= 0.72 && blobs.none { b -> kotlin.math.abs(it.x - b.x) < near * 2 && kotlin.math.abs(it.y - b.y) < near * 2 } }
            }
            // 이름표를 확실하게(0.8 이상) 찾았으면 더 볼 것 없이 바로
            hits.firstOrNull { it.score >= 2.8 }?.let { return listOf(it) }
            for (h in hits) {
                val c = list.firstOrNull { kotlin.math.abs(it.x - h.x) < near && kotlin.math.abs(it.y - h.y) < near }
                if (c == null) list += C(h.x, h.y, h.score, 1) else { c.sum += h.score; c.n++ }
            }
            if (frame < 2) pause(200)   // [시간 필요] 화면 3장을 다른 순간에 보려는 캡처 간격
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
    private suspend fun pickOption(abyss: Boolean): Boolean {
        val end = now() + 5000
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
                // 다음 화면('발을 내딛는다')은 click(OPT_STEP)이 확인 (예전: 0.4초 고정)
                return true
            }
            pause(150)
        }
        DLog.shot("option_fail")
        return false
    }

    // ---------- 사냥 ----------
    private suspend fun ensureAts() {
        repeat(3) {
            if (read().ats) return
            setStatus("턴 ${turn + 1} · ATS 켜기")
            press(Spot.ATS, 0)
            if (waitFor(6000) { it.ats }) return
        }
        throw Stop("ATS가 켜지지 않아요 — ATS 버튼, 남은 ATS 시간을 확인하세요")
    }

    private suspend fun hunt() {
        ensureAts()
        // ATS 켜면서 바로 지능 세트 (마나 세트로 바꿨던 턴만 — 같은 키 번갈아 바뀜 대비)
        if (manaSet) { setStatus("턴 ${turn + 1} · 지능 세트"); switchSet(1) }
        // 리포트: 사냥 시작 경험치 (텔포보다 먼저, 빠르게 한 번)
        huntStartAt = now()
        expStart = readExpStable()
        DLog.i("  사냥 시작 경험치 ${expStart?.text() ?: "?"}")
        val pr = p
        var lowMp = 0; var lowHp = 0; var dead = 0
        var outSince = 0L; var atsOffSince = 0L; var atsRetry = 0
        var last: Reading? = null
        // 적 찾기 텔레포트: ATS가 켜지면 바로 한 번, 그 뒤 N초 동안 MP가 안 줄면(안 싸우면) 또
        val teleOn = pr.isOn(Spot.TELE)
        val idleMs = pr.teleIdleSec.coerceIn(1, 60) * 1000L
        val maxMs = pr.teleMaxSec.coerceIn(0, 600) * 1000L   // 0 = 끔
        var lastMp = -1
        var lastHp = -1
        var lastTu = 0L
        var tus = 0
        val tried = ArrayList<Triple<Float, Float, Long>>()   // 최근 턴 건 자리 (기준 좌표, 시각) → 다른 대상 먼저
        var lastLog = 0L
        var lastDrop = now()
        var lastTele = 0L
        var teles = 0
        var unknownSince = 0L
        if (teleOn && now() - entryTeleAt < 15_000) {
            // 입장하자마자 이미 한 번 함
            lastTele = entryTeleAt; lastDrop = now(); teles++
        } else if (teleOn && read().ats) {
            setStatus("턴 ${turn + 1} · 텔레포트 (적 찾기)")
            press(Spot.TELE, 300); lastTele = now(); lastDrop = now(); teles++
        }
        entryTeleAt = 0L
        val hpDropPct = pr.teleHpDrop.coerceIn(0, 100)
        val hpHist = ArrayDeque<Pair<Long, Int>>()   // 최근 1초 HP (시각, %)
        while (true) {
            pause(500)   // [시간 필요] 사냥 중 판독 간격 (텔레포트 판단 3초/15초는 시각으로 계산)
            val r0 = CaptureService.reading
            // 게임 화면을 계속 못 읽음 (세로 화면·다른 앱·퍼플 끊김) → 60초면 멈춤
            if (r0 == null || (r0.zone == Zone.UNKNOWN && !(r0.ats && r0.atsTime) && r0.hp == 0)) {
                if (unknownSince == 0L) unknownSince = now()
                else if (now() - unknownSince > 60_000) throw Stop("1분 동안 게임 화면을 못 읽었어요 — 퍼플 연결·화면을 확인하세요")
            } else unknownSince = 0L
            val r = r0 ?: continue
            if (r === last) continue
            last = r
            if (now() - lastLog > 3000) { lastLog = now(); DLog.i("  사냥 판독 ${r.text()} 텔포$teles") }
            setStatus("턴 ${turn + 1} · 사냥 · MP ${r.mp}% HP ${r.hp}%${if (r.ats) "" else " · ATS 꺼짐"}${if (teleOn) " · 텔포 $teles" else ""}")

            // MP가 줄었으면 싸우는 중
            if (lastMp >= 0 && r.mp < lastMp) lastDrop = now()
            lastMp = r.mp

            // ATS 사냥터 안 = 전투존 글자 또는 ATS 남은시간 글자 (존 글자를 못 읽으면 일단 안으로 봄)
            val inAts = r.zone == Zone.COMBAT || (r.ats && r.atsTime) || r.zone == Zone.UNKNOWN
            if (inAts) outSince = 0
            else if (outSince == 0L) outSince = now()
            else if (now() - outSince > 5000) throw Stop("사냥터 밖으로 나왔어요 (${r.zone.label}) — 이용 시간 종료·사망 여부를 확인하세요")

            if (r.hp <= 3) { if (++dead >= 6) throw Stop("HP가 0이에요 — 사망한 것 같아요") } else dead = 0
            if (r.hp in 4..pr.hpReturn) { if (++lowHp >= 2) { setStatus("HP 위험 → 귀환"); return } } else lowHp = 0
            if (r.mp <= pr.mpReturn) { if (++lowMp >= 3) { setStatus("MP 부족 → 귀환"); return } } else lowMp = 0

            // ATS 켜져 있는데 1초 안에 HP가 N%(기본 10%) 이상 깎이면 → 바로 텔레포트 (연달아 누르지 않게 1.5초 간격)
            val tNow = now()
            if (r.hp > 0) hpHist.addLast(tNow to r.hp)
            while (hpHist.isNotEmpty() && tNow - hpHist.first().first > 1000) hpHist.removeFirst()
            val hpTop = hpHist.maxOfOrNull { it.second } ?: r.hp
            val hpDown = hpDropPct > 0 && r.hp in 1..100 && hpTop - r.hp >= hpDropPct
            lastHp = r.hp
            if (teleOn && r.ats && inAts && hpDown && now() - lastTele >= 1500) {
                DLog.i("  텔레포트: 1초 안에 HP ${hpTop}% → ${r.hp}% (−${hpTop - r.hp}%) → 바로 텔포")
                hpHist.clear()
                press(Spot.TELE, 300)
                lastTele = now(); lastDrop = now(); lastMp = -1; lastHp = -1; teles++
                continue
            }

            // ATS 보조: '선택받지 못한 자'가 보이면 턴 언데드(F5) → 그 몬스터 터치. 실패해도 그만 (대상 아니면 MP 안 듦)
            if (pr.turnUndead && r.ats && inAts && now() - lastTu >= pr.tuGapMs) {
                // 캐릭터(화면 가운데) 가까운 것부터, 방금 건 자리는 3초 동안 빼고 → 바로 다음 대상
                tried.removeAll { now() - it.third > 3000 }
                val all = withContext(Dispatchers.Default) { Vision.findUndeads(svc) }
                val u = all.filter { h -> tried.none { abs(it.first - h.left) < 80 && abs(it.second - h.top) < 80 } }
                    .map { it to Math.hypot((it.left - 1170f).toDouble(), (it.top - 390f).toDouble()) }
                    .filter { it.second <= 520 }
                    .minByOrNull { it.second }?.first
                if (u != null && press(Spot.TURN_UNDEAD, 100)) {
                    svc.tap(u.x, u.y)
                    tried += Triple(u.left, u.top, now())
                    lastTu = now(); tus++
                    if (tus % 10 == 1) DLog.i("  턴 언데드 ${tus}회 (%.2f @%.0f,%.0f)".format(u.score, u.x, u.y))
                    pause(250)   // [시간 필요] 스킬 시전 시간
                }
            }

            // ATS 켜져 있는데 N초 동안 MP 그대로 → 텔레포트로 적 찾기
            val idle = now() - lastDrop >= idleMs && now() - lastTele >= idleMs
            val tooLong = maxMs > 0 && now() - lastTele >= maxMs
            if (teleOn && r.ats && inAts && (idle || tooLong)) {
                DLog.i(if (idle) "  텔레포트: ${idleMs / 1000}초 동안 MP 그대로 (${r.mp}%)" else "  텔레포트: 마지막 텔포 후 ${maxMs / 1000}초 지남 (무조건)")
                press(Spot.TELE, 300)
                lastTele = now(); lastDrop = now(); lastMp = -1; teles++
            }

            // ATS 아이콘이 안 보여도 MP가 줄고 있으면(싸우는 중) ATS는 켜져 있는 것 — 같은 키라 잘못 누르면 꺼지므로 건드리지 않음
            if (!r.ats && now() - lastDrop > 6000) {
                if (atsOffSince == 0L) atsOffSince = now()
                else if (now() - atsOffSince > 6000) {
                    if (++atsRetry > 3) throw Stop("ATS가 자꾸 꺼져요 — 남은 ATS 시간을 확인하세요")
                    press(Spot.ATS, 1500)   // [시간 필요] ATS 켜짐이 아이콘에 반영될 시간 (같은 키라 연달아 누르면 꺼짐 — 6초 뒤 다시 판단)
                    atsOffSince = 0
                }
            } else { atsOffSince = 0; atsRetry = 0 }
        }
    }

    // ---------- 귀환 ----------
    private suspend fun goBack(fromTown: Boolean = false) {
        if (p.atsOffBeforeReturn && read().ats) {
            setStatus("ATS 끄기")
            press(Spot.ATS, 0)
            waitFor(4000) { !it.ats }
        }
        setStatus("여관열쇠 사용")
        val before = if (fromTown) withContext(Dispatchers.Default) { Vision.thumb() } else null
        press(Spot.INN_KEY, 0)
        if (before != null) {
            // 마을(안전존)에서 쓰면 존 글자로는 모름 → 화면이 바뀌었는지로 판단
            var moved = false
            val end = now() + 5000
            while (now() < end) {
                if (inRoom()) { before.release(); DLog.i("  여관열쇠로 방 이동"); return }
                val t = withContext(Dispatchers.Default) { Vision.thumb() }
                if (t != null) { val d = Vision.sceneDiff(before, t); t.release(); if (d > 25) { moved = true; break } }
                pause(250)
            }
            before.release()
            if (moved && waitFor(5000) { it.zone == Zone.SAFE }) { DLog.i("  오렌에서 여관열쇠로 이동"); return }
        }
        // 열쇠가 있으면 바로 이동함 → 5초 안에 안전존이 아니면 '여관 열쇠가 없습니다'로 보고 바로 사러 감 (캡처 필요: '여관 열쇠가 없습니다' 글자)
        else if (waitFor(5000) { it.zone == Zone.SAFE }) { DLog.i("  여관열쇠로 안전존"); return }
        DLog.i("  여관열쇠 안 됨 (열쇠 없음?): ${CaptureService.reading?.text()}"); DLog.shot("innkey_fail")

        // 말하는 두루마리 → 말하는 섬 여관 → 열쇠 구매 → 여관열쇠로 방에 들어감
        goInnByScroll()
    }

    /** 시작할 때 존을 못 찾음 → 말하는 두루마리 → 말하는 섬 여관 → 여관열쇠로 방에 (없으면 사서) */
    private suspend fun startAtInn() {
        setStatus("존을 못 찾음 → 말하는 두루마리 → 말하는 섬 여관")
        // 목록이 닫힐 때까지 = 눌림 (안 눌렸으면 다시, 최대 3번)
        val gone = retryUntil("말하는 섬 여관 이동", 4000, act = {
            val inn = openTalk("TALK_INN") ?: throw Stop("두루마리 목록에서 '말하는 섬 › 여관'을 못 찾았어요")
            svc.tap(inn.x, inn.y)
        }) { find("TALK_INN") == null }
        if (!gone) throw Stop("말하는 섬 여관으로 이동하지 못했어요 — 말하는 두루마리를 확인하세요")
        // 화면이 바뀔 때까지만 기다림: 여관 주인이나 안전존이 보이면 바로, 안 보여도 10초 뒤 진행
        val seen = waitUntil(10_000, 300) { CaptureService.reading?.zone == Zone.SAFE || find(Spot.INNKEEPER.tpl!!) != null }
        DLog.i("  말섬 여관 ${if (seen) "도착" else "도착 표시를 못 봤지만 진행"} (존 점수 ${ZoneReader.last})")
        setStatus("여관열쇠 사용 → 방으로")
        press(Spot.INN_KEY, 0)
        if (waitUntil(5000, 300) { inRoom() }) { DLog.i("  여관열쇠로 방 이동"); return }
        DLog.i("  여관열쇠 안 됨 → 열쇠 사서 들어감")
        rentAndEnter()
    }

    /** 지금 여관방(실내) 안인지 — 방은 바깥이 새까매서 게임 화면 절반쯤이 검음 (녹화 실측: 방 45~59%, 마을·사냥터 최대 17%) */
    private suspend fun inRoom(): Boolean {
        val b = withContext(Dispatchers.Default) { Vision.blackRatio() } ?: return false
        return b in 0.32..0.90 && (CaptureService.reading?.hp ?: 0) > 0
    }

    private suspend fun goInnByScroll() {
        // 사냥터에서도 말하는 두루마리로 바로 (귀환 주문서 안 씀)
        if (read().ats) { press(Spot.ATS, 0); waitFor(4000) { !it.ats } }
        setStatus("여관열쇠 없음 → 말하는 두루마리 → 말하는 섬 여관")
        val inn = openTalk("TALK_INN") ?: throw Stop("두루마리 목록에서 '말하는 섬 › 여관'을 못 찾았어요")
        svc.tap(inn.x, inn.y)
        waitFor(10_000) { it.zone == Zone.SAFE }
        rentAndEnter()
    }

    /** 말하는 섬 여관 앞에서: 셀레나에게 열쇠 대여 → 방으로 */
    private suspend fun rentAndEnter() {
        val pr = p
        // 셀레나가 보이면 바로 (예전: talkWait 고정 대기). 안 보여도 아래 click이 마커 위치로 누름
        if (waitHit(Spot.INNKEEPER.tpl!!, pr.talkWait.toLong() + 5000) == null) DLog.i("  여관 도착 후 셀레나가 안 보임 → 마커 위치로")

        setStatus("셀레나 대화 → 방을 대여한다")
        // 셀레나 누름 → '방을 대여한다'가 보이면 바로 (예전: 1.5초 고정). 안 뜨면 다시 (최대 3번)
        val rentShown = retryUntil("셀레나 → 대화창", 4000, act = { click(Spot.INNKEEPER, 4000, 0) }) { find(Spot.RENT.tpl!!) != null }
        if (rentShown && click(Spot.RENT, 3000, 0, fallback = false)) {
            // '이미 빌린 방' 글이나 열쇠 개수 창(OK) 중 먼저 뜨는 것 (예전: 1.5초 고정 후 한 번 봄)
            var ok: Vision.Hit? = null
            var already = false
            waitUntil(5000) { already = find("ALREADY") != null; ok = if (already) null else find("QTY_OK"); already || ok != null }
            if (already) setStatus("이미 빌린 방이 있어요 → 방으로 들어가기")
            else {
                // '열쇠는 몇 개나 빌리시겠습니까?' (기본 1개) → OK
                val okHit = ok
                if (okHit != null) {
                    setStatus("열쇠 1개 → OK")
                    svc.tap(okHit.x, okHit.y)
                    // 대여 완료 글이 보이면 바로 (예전: 1.2초 고정)
                    DLog.i(if (waitHit("RENTED", 4000) != null) "  방 대여 완료 (4시간)" else "  OK 눌렀지만 대여 완료 글을 못 봤어요")
                } else {
                    DLog.i("  열쇠 개수 창(OK)을 못 찾음 — 최고 ${Vision.last["QTY_OK"]}"); DLog.shot("notfound_QTY_OK")
                }
                // [시간 필요] 사용자가 정한 추가 터치 간격 (무엇을 누르는지 앱이 모름)
                for (s in Spot.EXTRAS) if (pr.isOn(s)) { svc.tapSpot(s); pause(pr.buyGap.toLong()) }
            }
        }

        // 산 열쇠로 방에 들어감 (여관열쇠 F10) → 안 되면 셀레나 '방 또는 홀로 들어간다'
        closeDialog()
        setStatus("여관열쇠 사용 → 방으로")
        press(Spot.INN_KEY, 0)
        if (waitFor(5000) { it.zone == Zone.SAFE } && inRoomCheck()) { DLog.i("  산 여관열쇠로 방 이동"); return }
        setStatus("셀레나 대화 → 방 또는 홀로 들어간다")
        if (!retryUntil("셀레나 → 대화창", 4000, act = { click(Spot.INNKEEPER, 4000, 0) }) { find(Spot.ENTER_ROOM.tpl!!) != null })
            throw Stop("'방 또는 홀로 들어간다'를 못 찾았어요 — 셀레나 위치를 확인하세요")
        click(Spot.ENTER_ROOM, 3000, 0, fallback = false)
        // 방으로 이동하면(셀레나가 안 보이면) 바로 (예전: 2.5초 고정)
        if (!inRoomCheck()) DLog.i("  '방 또는 홀로 들어간다' 뒤에도 셀레나가 보임 — 방 이동 확인 못 함")
    }

    /** 대화창 닫기 (ESC) */
    private suspend fun closeDialog() {
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400) }   // [시간 필요] 키 입력 간격
    }

    /** 여관 방 안인지: 셀레나(여관 주인) 이름이 안 보이면 방으로 이동한 것 */
    private suspend fun inRoomCheck(): Boolean {
        val tpl = Spot.INNKEEPER.tpl ?: return true
        return waitUntil(6000, 300) { find(tpl) == null }   // 예전 3.5초 → 넉넉하게 6초
    }
}
