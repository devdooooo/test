package com.devdooooo.hunt

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs


/** 두 화면의 보라색 덩어리가 화면에 붙어 있는 같은 것인지: 자리와 넓이가 거의 같음 (리포트: 2982~3076 @ (2082~2083, 1142~1143)) */
internal fun sameIcon(a: Hit, b: Hit) = kotlin.math.abs(a.x - b.x) <= 8 && kotlin.math.abs(a.y - b.y) <= 8 && b.score in a.score * 0.7..a.score * 1.4

/**
 * 요정 ATS 사이클 (턴사냥 아님 — 화살을 챙겨 ATS를 계속 돌림)
 *   [마을]  HP·MP 회복(소울·힐) → 판매(날빠·마물) → 구매(뚱빨·화살·축순) → 어스   (장비 세트·버프 없음 — 버프는 ATS 안에서)
 *   [이동]  ATS 던전: 축순 → 기억 목록 첫 줄 → 공간의 일그러짐 → 입장 (최대한 빠르게, 실패하면 바로 귀환)
 *           필드: 축순 → 기억 목록 첫 줄 → 바로 ATS
 *           PC방: 말섬 여관 앞 오라클 → 입장
 *   [사냥]  ATS 켜기 → 화살·HP 감시, 디버프, 소울·힐
 *   [귀환]  HP 위험 → 귀환 주문서 먼저 · 화살 부족·디버프 → 말하는 두루마리 → 오렌 → [마을]
 *   [멈춤]  ATS 꺼짐·사냥 시간 → 말하는 섬 여관 → 'ATS 시간 확인' 알림
 *   [사망]  HP 0 + 리스타트 창 → Restart → 15분 대기 → 처음부터
 */
/** 시간이 다 돼서 오렌으로 가는 데 쓰는 최대 시간. 넘으면 귀환 주문서 */
private const val OREN_STOP_MS = 30_000L
/** 무기 수리를 다시 해 보는 횟수 */
private const val REPAIR_TRIES = 3

/** 남은 손상도 [left]가 귀환 기준 [limit]보다 작아야 수리된 것. 못 읽었으면(null) 아님 */
internal fun repaired(left: Int?, limit: Int) = left != null && left < limit

class Hunter(svc: TapService) : HunterBase(svc) {
    override fun noteQty(failed: Boolean, msg: String) =
        EventLog.add(svc, if (failed) EventLog.Kind.FAIL else EventLog.Kind.INFO, msg + if (failed) " → 취소하고 다른 방식으로" else "")

    override fun noteBuy(msg: String) = EventLog.add(svc, EventLog.Kind.BUY, msg)
    override fun noteFail(msg: String, crops: List<android.graphics.Bitmap>) = EventLog.add(svc, EventLog.Kind.FAIL, msg, crops)
    override suspend fun openBiusTalk() = openShop()
    override fun noteMeal(msg: String) = EventLog.add(svc, EventLog.Kind.INFO, msg)
    // 비우스 좌표는 오렌 텔레포터 도착 자리 기준
    override suspend fun mealTravel() {
        if (!atOren || elsewhere(Place.OREN)) goTown()
        atOren = false
    }

    override fun emptySlotText(label: String): String {
        val place = p.boughtPlace(label) ?: return super.emptySlotText(label)
        return emptyBoughtText(label, place)
    }

    private fun restoreEmptyAfterBuy() {
        p.restoreEmptyBought()
        emptyAfterBuy.clear()
    }

    private fun blockedAfterBuy(label: String): Boolean =
        label in p.emptyBoughtLabels()

    private fun setBlockedAfterBuy(label: String, blocked: Boolean) {
        if (!blocked) stockFound(label)
        else emptyAfterBuy += label
    }

    override suspend fun openSlots(tab: Int): Boolean =
        openTabSure(tab) == TabCheck.SURE

    override suspend fun closeSlots() {
        tabReset()
    }

    private fun checkedStock(item: KeyItem): Stock? = when (item) {
        KeyItem.ARROW -> Stock.ARROW
        KeyItem.RED -> Stock.RED
        KeyItem.TP -> Stock.TP
        KeyItem.TELE -> Stock.TELE
        KeyItem.RET -> Stock.RET
        else -> null
    }

    private class WarePick(
        val ware: Ware,
        val need: Int,
        val have: SlotNum.Range,
        val tab: Int,
        val slot: Int
    ) {
        var took = 0
        var found = false
        var increased = false
        val place get() = "F$tab 탭 F$slot"
        val key get() = "${ware.label}@$place"
    }

    /** 꺼낸 뒤 개수가 그대로였던 칸. 앱을 다시 실행하면 풀림 */
    private val wareBlocked = HashMap<String, Int>()

    private fun wareAllowed(pick: WarePick): Boolean {
        val blocked = wareBlocked[pick.key] ?: return true
        if (pick.have.lo > blocked) {
            wareBlocked.remove(pick.key)
            return true
        }
        DLog.i("  ${pick.key} 개수가 늘지 않아 창고 꺼내기 건너뜀")
        return false
    }

    private fun wareNotice(msg: String) {
        noteFail(msg)
        Notice.show(svc, msg, long = true)
    }

    private fun stopWareTele(): Nothing =
        throw Stop("창고에서 축순을 못 꺼냈어요. 창고와 축순 칸을 확인해 주세요", fatal = true)

    private enum class Phase { REST, GO, ENTER, HUNT, BACK }

    override val deathToTown get() = true

    /** 체험 사이클 서버 기록 (백그라운드) */
    private var licJob: Job? = null

    /** 한 번의 start()에서 실행횟수는 한 번만 기록 */
    private var runCounted = false

    /** 시작을 누른 뒤 처음 한 번만 칸 그림을 확인해요. */
    private var slotsChecked = false

    /** 오류가 이어진 시작 시각 (단계를 하나 끝내면 0으로) */
    private var errSince = 0L
    private val ERR_LIMIT_MS = 30_000L

    override val dialogTpls = super.dialogTpls + "SHADOW_HDR"

    override val keepSavedKeys = false
    override fun outOfGame() = svc.front.check()

    override suspend fun normalHome(n: Int): Boolean {
        val tab = p.stTab(Stock.RET)
        val slot = fKey(p.stSlot(Stock.RET))
        if (searching) {
            if (slot !in keys) return false
            if (p.key(Spot.TABS[tab - 1]) != Key.POS && fKey(tab) !in keys) return false
        }
        return pressBer("노멀존 3초")
    }

    /** 30초 동안 계속 오류 → 말하는 두루마리로 말하는 섬 여관 → 매크로 종료 */
    private suspend fun safeExit(msg: String) {
        DLog.i("⛔ 30초 동안 오류가 계속됨 → 말하는 두루마리 › 여관 › 종료"); DLog.shot("safe_exit", force = true)
        EventLog.add(svc, EventLog.Kind.FAIL, "30초 동안 오류 → 말하는 섬 여관으로 피신 후 종료 ($msg)")
        val moved = runCatching { goingHome {
            setStatus("30초 동안 오류 → 말하는 섬 여관으로 이동")
            val from = placeNow()
            if (!openTalk("TALK_INN")) false
            else if (!click(Spot.TALK_INN, 1500, 300, fallback = false)) false
            else arriveTown(Place.TALK, from)
        } }.getOrElse {
            if (it is CancellationException) throw it
            DLog.i("  피신 중 오류: $it"); false
        }
        svc.onHuntEnded((if (moved) "30초 동안 오류가 계속돼서 말하는 섬 여관으로 이동하고 멈췄어요"
            else "30초 동안 오류가 계속돼서 멈췄어요 (여관 이동도 실패. 캐릭터 위치를 확인해 주세요)") + "\n마지막 오류: $msg", false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    // 리포트용: 사이클 시작(직전 사이클 끝) 시각, 사냥 시작·끝 시각, 사냥 시작 때 경험치 %
    private var turnStartAt = 0L
    private var huntStartAt = 0L
    // 시간 귀환으로 이어진 이전 사냥 시간. 마을 준비와 이동 시간은 제외
    private var huntCarryMs = 0L
    private var huntLoopBack = false
    private var huntEndAt = 0L
    private var expStart: Report.Exp? = null
    override val expHunt get() = expStart

    // ---------- 실시간 리포트 (Doo 1/1) ----------
    /** 이번 사이클에 마을에서 회복한 시간 (순위의 시간당에 넣음) */
    private var restMs = 0L
    override val turnsDone get() = turn
    /** 앱이 입장시킨 사냥터 (이름, PC방). 사냥터 안에서 시작했으면 어디인지 몰라 null */
    private var enteredPlace: Pair<String, Boolean>? = null
    private var liveReadAt = 0L
    private var liveExpAt = 0L
    private var strangeShot = false
    /** 새 사냥 → 지금 채팅에 있는 줄은 세지 않음 */
    private var chatFresh = false

    private fun chosenPlace(): Pair<String, Boolean> = p.let {
        if (it.pcRoom) Prefs.PC_DUNGEONS[it.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)].name to true
        else Prefs.PORTAL_DUNGEONS[it.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)] to false
    }

    private suspend fun recovery(block: suspend () -> Unit) {
        val from = now()
        try { block() } finally { restMs += (now() - from).coerceAtLeast(0) }
    }

    private val watches = java.util.concurrent.CopyOnWriteArrayList<SoulWatch>()
    private var soulTapAt = -1L
    private var savedHunt = 0L

    override fun reportHp(at: Long, hp: Int) {
        for (watch in watches) watch.sample(at, hp)
    }

    private fun checkpoint(final: Boolean = false) {
        val elapsed = now() - huntStartAt
        val ms = elapsed - savedHunt
        if (ms <= 0 || (!final && ms < 60000)) return
        savedHunt = elapsed
        val end = System.currentTimeMillis()
        runCatching { AttackLog.time(svc, end - ms, end) }
    }

    private val debuffs = DebuffTrack({ System.currentTimeMillis() }) { AttackLog.debuff(svc, it) }

    private fun recordAttack(u: Urgent, moving: Boolean = false) {
        runCatching {
            val why = when {
                moving -> "이동 중 피신"
                u.home -> "위험 귀환"
                u.why == "공격 알림" -> u.why
                u.why.startsWith("1초") -> "HP 급감"
                else -> "HP 기준"
            }
            val now = realNow()
            val a = Attack(System.currentTimeMillis(), why, u.before, u.hp, u.home,
                enteredPlace?.first ?: "이동 중", enteredPlace?.second == true,
                if (soulTapAt < 0) -1L else now - soulTapAt)
            AttackLog.save(svc, a)
            if (possibleSoul(a, u.pending, u.soul)) {
                val watch = SoulWatch(a.hp, now + 3000)
                watches.add(watch)
                android.os.Handler(android.os.Looper.getMainLooper()).postAtTime({
                    watches.remove(watch)
                    if (watch.safe) AttackLog.confirm(svc, a.at)
                }, watch.until)
            }
        }
    }

    private fun beginReport() {
        savedHunt = 0L
        huntLive.begin(enteredPlace?.first, enteredPlace?.second == true)
        liveReadAt = 0L; liveExpAt = 0L
        chatFresh = true
        Cuts.need(Cuts.CHAT); Cuts.need(Cuts.EXP)
    }

    /** 잘라 둔 화면에서 채팅 획득 줄과 경험치를 읽음. 기록은 덤이라 실패해도 사냥은 계속 */
    private suspend fun readReport(hunting: Boolean = true) {
        val t = now()
        if (hunting) {
            huntLive.time(t - huntStartAt)
            checkpoint()
        }
        if (t - liveReadAt < 400 || ReportActivity.covering()) return
        liveReadAt = t
        try {
            val withExp = hunting && t - liveExpAt >= 2000
            val fresh = chatFresh; chatFresh = false
            val (reader, got, e) = withContext(Dispatchers.Default) {
                val reader = Vision.pickupReader(svc)
                if (fresh) reader?.reset()
                Triple(reader, Vision.chatNow(svc)?.let { reader?.feed(it) } ?: Picked(), if (withExp) Vision.readExpNow(svc) else null)
            }
            if (withExp) liveExpAt = t
            if (e != null) huntLive.read(e)
            if (got.any) {
                huntLive.pick(got)
                HuntStats.addPicked(svc, got)
                DLog.i("  획득: ${if (got.nalppa > 0) "날빠 ${got.nalppa}개 " else ""}${if (got.mamul > 0) "마물 ${got.mamul}개 " else ""}· 이번 사냥 날빠 ${huntLive.picked.nalppa} 마물 ${huntLive.picked.mamul}")
            }
            reader?.strange?.let { name ->
                reader.strange = null
                if (!strangeShot) { strangeShot = true; DLog.i("  채팅: $name 이름 줄에 '획득'이 없음 → 안 셈"); DLog.shot("pickup_line") }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { DLog.i("  실시간 리포트 읽기 실패: $e") }
    }

    /** 경험치 % 를 3번 읽어 가장 많이 나온 값 */
    override suspend fun readExpStable(): Report.Exp? = withBarHidden { readExpVoted() }

    /** 레벨을 읽어서, 고른 사냥터에 못 들어가는 레벨이면 출발하지 않고 멈춤. 레벨을 못 읽으면 그대로 진행 */
    private suspend fun checkLevel() {
        if (p.pcRoom) return
        val lv = readExpStable()?.level
        DLog.i("  레벨 확인: ${lv ?: "못 읽음"} · 사냥터 ${p.portalDungeon}")
        if (lv == null) return
        p.lastLevel = lv
        if (Prefs.placeBlocked(p.portalDungeon, lv))
            throw Stop("지금 ${lv}레벨이라 '${Prefs.PORTAL_DUNGEONS[0]}'에 못 들어가요 (${Prefs.LAND_MAX_LEVEL}레벨부터 입장 불가). 사냥 설정 › 사냥터에서 다른 곳을 골라 주세요")
    }

    /**
     * 플로팅 바를 숨기고 바가 없는 새 화면이 두 장 들어온 뒤 [block] 실행 → 다시 보임 (턴사냥 v0.91.1과 같음).
     * 실행 중 바가 왼쪽 아래에 있어서 화면이 좁은 기기에선 경험치 숫자를 가릴 수 있음
     */
    private suspend fun <T> withBarHidden(block: suspend () -> T): T {
        svc.setBarHidden(true)
        try {
            val s0 = CaptureService.seq
            CaptureService.wantAt = realNow()
            val end = now() + 1500
            while (now() < end && CaptureService.seq < s0 + 2) pause(50)
            return block()
        } finally { svc.setBarHidden(false) }
    }

    val running get() = job?.isActive == true
    /** 사냥터 밖(이동·입장 중) HP 감시 켜짐 */
    private var guardOn = false
    private var lowHits = 0
    /** 감시 시작 후 가장 높았던 HP (이보다 줄면 맞는 중) */
    private var guardHp = -1

    /** delay 대신: 기다리는 동안 오렌 설벽에서 HP가 떨어지면 Danger */
    override suspend fun pause(ms: Long) {
        // 화면 녹화가 꺼지면(알림에서 녹화 중지 등) 아무것도 못 보므로 바로 멈춤
        if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요")
        holdWhileAway()
        checkOtherDevice()
        checkUrgent()
        checkNormal()?.let { throw it }
        watchdog()
        if (!guardOn && huntGuard == null) {
            calmDelay(ms)
            holdWhileAway()
            checkOtherDevice()
            return
        }
        val end = now() + ms
        while (true) {
            holdWhileAway()
            checkOtherDevice()
            checkUrgent()   // 사냥 중: 무엇을 하던 중이든 위험하면 바로 귀환·텔레포트 (watchdog 의 창 찾기보다 먼저)
            checkNormal()?.let { throw it }
            watchdog()
            val r = if (guardOn) CaptureService.reading else null
            // 이동·입장 중(여관 밖)에 진짜로 맞으면 → 여관으로 피신.
            // HP 바 판독은 축순·화면 전환 때 1~2% 흔들림 (v0.30.8 녹화: 실제 HP 398/518 그대로인데 78→76%로 읽혀 두 번 피신)
            //  → 기준 HP보다 6% 넘게 줄어든 판독이 3번 연속이거나, HP가 '피신 HP'(기본 50%) 이하일 때만
            if (r != null && r.zone != Zone.SAFE && r.hp > 0) {
                if (guardHp < 0 || r.hp > guardHp) guardHp = r.hp
                val hit = r.hp <= guardHp - 6 || (r.hp in 4..p.escapeHp.coerceIn(10, 95) && guardHp > p.escapeHp)
                if (hit) {
                    if (++lowHits >= 3) { lowHits = 0; val top = guardHp; guardHp = -1; DLog.i("  HP 감소 $top% → ${r.hp}%"); throw Danger(r.hp, top) }
                } else lowHits = 0
            } else lowHits = 0
            val left = end - now()
            if (left <= 0) return
            delay(minOf(left, if (huntGuard != null) 50 else 250))
        }
    }
    // ---------- 감시: 사망 · 퍼플 연결 끊김 ----------
    private var lostSince = 0L

    protected override fun afterRejoin() {
        lostSince = 0L
        lowHits = 0
        guardHp = -1
    }

    /** 기다리는 동안 계속 확인. 사망이나 연결 끊김이면 다시 시도하지 않고 바로 멈춤(fatal) */
    private suspend fun watchdog() {
        if (dying) return
        val t = now()
        // 리포트 창이 게임을 가리고 있으면 HP·존을 못 읽음 → 사망·연결 끊김으로 보지 않음
        if (ReportActivity.covering()) { death.reset(); lostSince = 0L; return }
        val r = CaptureService.reading
        checkDeath(r)
        // 연결 끊김: 화면이 30초 넘게 안 바뀜(게임은 계속 움직임) 또는 25초 넘게 게임 화면이 아님
        val frozen = CaptureService.frameAt > 0 && realNow() - CaptureService.frameAt > 30_000
        // 존 글자를 못 읽어도 HP 바가 읽히거나 ATS 남은시간이 보이면 게임 화면임 (밤·눈밭에선 존 글자가 잘 안 읽힘)
        val notGame = r == null || (r.zone == Zone.UNKNOWN && !(r.ats && r.atsTime) && r.hp == 0)
        if (frozen || notGame) {
            if (lostSince == 0L) lostSince = t
            else if (frozen || t - lostSince > 25_000) {
                DLog.shot("lost", force = true)
                throw Stop(if (frozen) "📡 화면이 30초 동안 멈춰 있어요. 퍼플 연결이 끊겼는지 확인해 주세요"
                    else "📡 25초 동안 게임 화면이 아니에요. 퍼플 연결·재접속 창을 확인해 주세요", fatal = true)
            }
        } else lostSince = 0L
    }

    /** 다른 앱이 앞에 있으면 퍼플로 돌아올 때까지 멈춤 (터치·판독·감시 모두). 돌아오면 하던 단계를 이어서 */
    internal suspend fun holdWhileAway() {
        if (!svc.front.check()) return
        val t0 = realNow()
        val before = status
        setStatus("⏸ 퍼플을 벗어남 → 일시정지 (돌아오면 이어서)")
        var back = 0
        while (back < 2) {
            if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요")
            delay(300)
            if (svc.front.check(force = true)) back = 0 else back++
        }
        delay(1000)   // 퍼플 화면이 다시 그려지고 새로 판독될 시간
        awayMs += realNow() - t0
        resetHp()
        // 다른 앱 화면을 읽은 값으로 사망·끊김·피격을 판단하지 않게
        death.reset(); lostSince = 0L; lowHits = 0; guardHp = -1
        DLog.i("  퍼플로 돌아옴 (${(realNow() - t0) / 1000}초 만에) → 이어서")
        setStatus(before, "퍼플로 돌아옴 → 이어서")
    }

    fun start() {
        if (running) return
        resetResume()
        meals = Meals()
        enteredPlace = null; restMs = 0L; strangeShot = false
        huntCarryMs = 0L
        huntLoopBack = false
        runCounted = false
        slotsChecked = false
        unclearStocks.clear()
        turn = 0
        death.reset(); lostSince = 0L; hpSeen = false
        errSince = 0L; deaths = 0; entryTries.reset(); expTown = null; expStart = null
        normalStay.reset()
        strayNormal.start()
        // 녹화 켜 둔 상태면 처음부터 한 사이클 끝날 때까지 녹화
        if (Recorder.armed && !Recorder.on) Recorder.start(svc)
        EventLog.add(svc, EventLog.Kind.START, "${App.hunt} 시작")
        job = scope.launch {
            val prefs = p
            runWithStopTimer({ prefs.stopAt }, hunt = ::runSession, finish = ::finishScheduledStop)
        }.also { running ->
            running.invokeOnCompletion { svc.checkingRejoin = false; debugRoundInterrupted() }
        }
    }

    private suspend fun runSession() {
        var connected = false
        while (true) {
            val msg: String
            try {
                if (!connected) { connectScreen(); connected = true }
                run()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Died) {
                clearTrouble()
                // 사망: 리스타트 → N분 대기 → 처음(0번)부터 다시. 3번 죽으면 멈춤
                guardOn = false
                if (!afterDeath(e.msg)) return
                errSince = 0L; lostSince = 0L
                EventLog.add(svc, EventLog.Kind.START, "사망 대기 끝 → 처음부터 다시")
                continue
            } catch (e: LeftNormal) {
                guardOn = false
                if (e.stop) {
                    svc.onHuntEnded(e.message.orEmpty(), false)
                    return
                }
                if (e.safe) {
                    errSince = 0L
                    DLog.i("  노멀존에서 안전존으로 귀환 → 처음부터 다시")
                    continue
                }
                msg = e.message.orEmpty()
            } catch (e: Stop) {
                // 목표 달성·인증·화면 녹화 꺼짐은 다시 시도하지 않고 바로 멈춤
                if (e.done || e.fatal || e.msg.startsWith("🔑") || !CaptureService.active) { svc.onHuntEnded(e.msg, e.done); return }
                msg = e.msg
            } catch (e: Throwable) {
                msg = "오류: ${e.javaClass.simpleName} ${e.message ?: ""}"
            }
            // 오류 → 30초 동안은 지금 화면에서 다시 시도, 그래도 계속 오류면 말하는 섬 여관으로 피신 후 종료
            guardOn = false
            if (errSince == 0L) { errSince = now(); EventLog.add(svc, EventLog.Kind.FAIL, msg) }
            val sec = (now() - errSince) / 1000
            DLog.i("⚠ 오류 (${sec}초째): $msg"); DLog.shot("error"); LiveLog.fail(svc, msg)
            if (now() - errSince >= ERR_LIMIT_MS) {
                safeExit(msg)
                return
            }
            setStatus("⚠ $msg → 다시 시도 (${sec}초/30초)")
            if (guardedDelay(3000)) return
        }
    }

    private suspend fun finishScheduledStop(at: Long) {
        guardOn = false
        huntGuard = null
        svc.live.clear()
        val place = townForStop("예약 종료")
        if (p.stopAt == at) p.scheduleStop(false)
        val msg = if (place != null) "예약 종료 · $place"
            else "예약 귀환 실패 · 5회 시도 후에도 마을을 확인하지 못했어요. 캐릭터 위치와 귀환 주문서를 확인하세요."
        svc.onHuntEnded(msg, place != null)
    }

    /**
     * 시간이 다 돼서 멈추기 전 (Doo 12/29): 마을이면 그대로, ATS가 켜져 있으면 말하는 두루마리로 오렌, 실패하면 귀환 주문서.
     * 결과 = 어디서 멈추는지, 마을을 확인하지 못했으면 null
     */
    private suspend fun townForStop(why: String): String? {
        val from = realNow()
        while (CaptureService.active && realNow() - from < 2000 && (CaptureService.reading?.at ?: 0L) <= from) {
            CaptureService.wantAt = realNow()
            delay(100)
        }
        when (stopMove(CaptureService.reading, from)) {
            StopMove.STAY -> return "마을에서 멈췄어요"
            StopMove.OREN -> {
                if (withTimeoutOrNull(OREN_STOP_MS) { orenForStop(why) } == true) return "오렌으로 이동하고 멈췄어요"
                DLog.i("$why · 말하는 두루마리로 오렌에 못 감 → 귀환 주문서")
            }
            StopMove.HOME -> {}
        }
        val tab = p.stTab(Stock.RET)
        val slot = p.stSlot(Stock.RET)
        val ok = returnForStop(::realNow, { delay(it) }, { attempt ->
            setStatus("$why · 귀환 확인 ($attempt/$RETURN_TRIES)")
            DLog.i("$why · 귀환 $attempt/$RETURN_TRIES · F$tab 탭 F$slot")
            scheduledReturn(tab, slot)
        }, { sent ->
            CaptureService.active && CaptureService.reading?.confirmedTownAfter(sent) == true
        })
        return if (ok) "귀환 후 마을 도착 확인" else null
    }

    /** 말하는 두루마리 › [오렌] (ATS는 이동하면 저절로 꺼짐). 한 번만 해 보고 안 되면 false */
    private suspend fun orenForStop(why: String): Boolean = try {
        goingHome {
            setStatus("$why · 말하는 두루마리 → 오렌")
            if (invOpen) closeInv()
            val from = placeNow()
            val moved = openTalk("TALK_TOWN") && click(Spot.TALK_TOWN, 1500, 300, fallback = false) &&
                arriveTown(Place.OREN, from)
            if (!moved) closeWindows()
            moved
        }
    } catch (e: CancellationException) { throw e
    } catch (e: Exception) { DLog.i("  오렌 이동 중 오류: $e"); false }

    /** 기존 사냥 대기 함수는 부활·피신을 다시 시작할 수 있어 종료 중에는 사용하지 않는다. */
    private suspend fun scheduledReturn(tab: Int, slot: Int): Boolean {
        fun ready() = svc.canTapNow() && CaptureService.active && CaptureService.idleMs() < 2000
        if (!ready()) return false
        val marker = Spot.TABS[tab - 1]
        val pos = p.key(marker) == Key.POS
        if (keys[fKey(slot)] == null || (!pos && keys[fKey(tab)] == null)) {
            val found = withContext(Dispatchers.Default) { Vision.locateKeys(svc) }
            keys = keys + found
        }
        val home = keys[fKey(slot)] ?: return false
        if (!ready()) return false
        if (pos) svc.tapSpot(marker) else {
            val button = keys[fKey(tab)] ?: return false
            svc.tap(button.x, button.y)
        }
        CaptureService.wantAt = realNow()
        delay(500)
        if (!ready() || withContext(Dispatchers.Default) { Vision.slotTab(svc) } != tab) return false
        currentCoroutineContext().ensureActive()
        if (!ready()) return false
        svc.tap(home.x, home.y)
        CaptureService.wantAt = realNow()
        return true
    }

    /** 입장 실패 → 바로 귀환 → 5초 뒤 다시, 3번째면 5분 쉬고 준비부터, 또 3번이면 멈춤 */
    private suspend fun entryFailed(why: String): Phase {
        guardOn = false
        EventLog.add(svc, EventLog.Kind.FAIL, "입장 실패 → 바로 귀환 ($why, 연속 ${entryTries.fails + 1}번)")
        goTown()
        if (entryNext(why) { goTown(urgent = true) } == EntryNext.REST) {
            waitInTown(EntryTries.REST_MS, "입장 3번 실패 · 다시 시작")
            return Phase.REST
        }
        waitInTown(EntryTries.AGAIN_MS, "입장 실패 ${entryTries.fails}/${EntryTries.LIMIT} · 다시 입장")
        recovery { refill() }
        return Phase.GO
    }

    fun stop() {
        if (running) EventLog.add(svc, EventLog.Kind.STOP, "정지 (사용자)")
        Recorder.stop()
        job?.cancel()
        job = null
        setStatus("정지")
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

    /** 말하는 두루마리로 [target] 마을에 도착했는지 (이름으로, 못 읽으면 안전존으로). 확인된 뒤 화면이 자리 잡을 때까지 새 판독을 조금 더 봄 */
    private suspend fun arriveTown(target: Place, from: Place?, ms: Long = 10_000): Boolean {
        if (arriveAt(target, from, ms) == null) return false
        arrive(2000)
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

    /** cond 가 [hold]ms 동안 계속 맞을 때까지 기다림. 시간 안에 안 되면 false */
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

    private fun needKeys(): Set<Key> {
        val used = Spot.values().filter {
            it.isAction && it != Spot.INVEN && it !in Spot.TABS && p.uses(it)
        }
        val tabs = (used.filter { it in Spot.SLOT_TAB }.map { p.tab(it) } +
            Stock.values().map { p.stTab(it) } + 1)
            .filter { p.key(Spot.TABS[it - 1]) != Key.POS }
            .map { fKey(it) }
        return (used.map { p.key(it) }.filter { it.tpl != null } + tabs).toSet()
    }

    private suspend fun locateKeys(full: Boolean = false) {
        val tab = p.stTab(Stock.RET)
        val optional = mutableSetOf(fKey(p.stSlot(Stock.RET)))
        if (p.key(Spot.TABS[tab - 1]) != Key.POS) optional.add(fKey(tab))
        findKeys(needKeys(), optional, full)
    }

    /** F1 이 아닌 퀵슬롯 탭을 열어 둠 → 다 쓰면 tabReset 으로 F1 */
    private var tabDirty = false

    /** 퀵슬롯 탭 열기. 잘못 터치해 다른 탭이 열려 있어도 맞게, 이미 그 탭이어도 누름 (Doo 12/23) */
    private suspend fun openTab(t: Int, after: Long = if (t == 1) TAB_GAP else 400) {
        val marker = Spot.TABS[t - 1]
        tabDirty = t != 1
        if (p.key(marker) == Key.POS) svc.tapSpot(marker) else keyButton(fKey(t), "퀵슬롯 F$t 탭").let { svc.tap(it.x, it.y) }
        pause(after)
    }

    private enum class TabCheck { SURE, UNKNOWN, WRONG }

    /** 탭을 연 뒤 최대 3번 판독. 다른 탭이 보이면 한 번만 다시 누름 */
    private suspend fun openTabSure(tab: Int, settleMs: Long = 700): TabCheck {
        val check = openTabCheck(tab, settleMs)
        if (check != TabCheck.UNKNOWN) return check
        clearCursor("F$tab 탭")
        return openTabCheck(tab, settleMs)
    }

    private suspend fun openTabCheck(tab: Int, settleMs: Long): TabCheck {
        CaptureService.wantAt = realNow()
        openTab(tab, settleMs)
        var wrongTab: Int? = null
        var retried = false
        for (attempt in 1..3) {
            CaptureService.wantAt = realNow()
            pause(120)
            val seen = withContext(Dispatchers.Default) {
                Vision.slotTab(svc)
            }
            if (seen == tab) return TabCheck.SURE
            if (seen != null) {
                wrongTab = seen
                if (!retried && attempt < 3) {
                    retried = true
                    DLog.i("  F$tab 탭을 눌렀는데 F$seen 탭이 열림 → 한 번 더 누름")
                    CaptureService.wantAt = realNow()
                    openTab(tab, 700)
                }
            }
        }
        return if (wrongTab != null) {
            DLog.i("  F$tab 탭 확인 실패 (다른 탭 F$wrongTab 감지) → 개수 판독 무효")
            TabCheck.WRONG
        } else {
            DLog.i("  F$tab 탭을 확인하지 못함 → 숫자만 사용하고 빈 칸은 못 읽음 처리")
            TabCheck.UNKNOWN
        }
    }

    /** 사냥터에서는 F1 탭만 보고 알려 드려요. */
    private suspend fun checkSlots(inCombat: Boolean) {
        if (slotsChecked) return
        if (!inCombat) unclearStocks.clear()

        val results = ArrayList<SlotResult>()
        val skipped = ArrayList<String>()
        try {
            try {
                val targets = slotCheckItems.filter { item ->
                    val buyOn = when (item) {
                        KeyItem.ARROW -> p.buyOn(Stock.ARROW)
                        KeyItem.RED -> p.buyOn(Stock.RED)
                        else -> false
                    }
                    !(item == KeyItem.TP && p.tpMagic) &&
                        slotNeeded(item, p.townOn, buyOn, p.arrowMin, p.arrowIdleSec, p.pcRoom)
                }.map { it to it.saved(p) }
                    .filter { (_, pick) ->
                        !pick.off && pick.slot != null && (!inCombat || pick.tab == 1)
                    }
                for ((tab, group) in targets.groupBy { it.second.tab }.toSortedMap()) {
                    if (!inCombat && openTabSure(tab) != TabCheck.SURE) {
                        skipped += "F$tab 탭 확인 못 함"
                        continue
                    }

                    val looks = group.associate { it.first to ArrayList<SlotLook>() }
                    val counted = HashSet<KeyItem>()
                    var sawBoard = false
                    var previous: Board? = null
                    for (attempt in 1..3) {
                        // 물건 설명이 칸을 가려 다른 그림으로 보일 수 있음
                        if (attempt == 2) clearCursor("F$tab 탭 칸 그림")
                        CaptureService.wantAt = realNow()
                        pause(if (attempt == 1) 120L else 600L)
                        val board = withContext(Dispatchers.Default) { Vision.board(svc) }
                        if (board?.tab == tab) sawBoard = true
                        val tabMatches = when {
                            board != null -> board.tab == tab
                            !inCombat -> true
                            else -> withContext(Dispatchers.Default) { Vision.slotTab(svc) == tab }
                        }

                        val current = board?.takeIf { it.tab == tab }?.after(previous)
                        previous = current
                        for ((item, pick) in group) {
                            val slot = pick.slot ?: continue
                            val num = readSlotOnce(slot)
                            if (!tabMatches) continue
                            if ((num.exact ?: 0) > 0) {
                                counted += item
                                checkedStock(item)?.let { stockFound(buyName(it)) }
                            }
                            if (current != null) {
                                looks.getValue(item).add(SlotLook(current[slot], num))
                                DLog.i("  ${item.label} $pick · ${current[slot]} · 개수 $num")
                            }
                        }
                        // 그림을 한 번이라도 봤으면 개수만으로 끝내지 않아요.
                        if (group.all { (item, _) ->
                                (!sawBoard && item in counted) ||
                                    judgeSlot(item, looks.getValue(item)) == SlotState.OK
                            }) break
                    }

                    for ((item, pick) in group) {
                        results += SlotResult(item, pick, looks.getValue(item), item in counted)
                    }
                }
            } finally {
                tabReset()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Stop) {
            throw e
        } catch (e: Exception) {
            skipped += "확인 중 오류 (${e.message ?: e.javaClass.simpleName})"
        }

        val summary = results.map { it.summary() } + skipped
        DLog.i("칸 그림 확인: ${summary.joinToString(" · ").ifEmpty { "대상 없음" }}")

        for (result in results) {
            val st = checkedStock(result.item) ?: continue
            val label = buyName(st)
            val buying = p.townOn && p.buyOn(st) && !(st == Stock.TELE && p.teleWare)
            when (result.state) {
                SlotState.OK -> stockFound(label)
                SlotState.EMPTY -> {
                    unclearStocks -= label
                    if (!inCombat && buying) stopIfBoughtEmpty(label)
                }
                SlotState.UNSURE -> {
                    if (!inCombat && buying && !result.counted && result.looks.isNotEmpty()) {
                        unclearStocks += label
                    }
                }
                SlotState.WRONG -> Unit
            }
        }
        if (!inCombat) slotsChecked = true

        try {
            val issues = results.filter {
                // 빈 칸은 0개로 보고 사러 감 → 자동 구매를 안 쓰는 물건만 알림
                val st = checkedStock(it.item)
                it.notify && (inCombat || it.state != SlotState.EMPTY || st == null || !(p.townOn && p.buyOn(st)))
            }
            if (issues.isEmpty()) {
                if (results.isNotEmpty() && skipped.isEmpty() &&
                    results.all { it.state == SlotState.OK }) {
                    EventLog.add(svc, EventLog.Kind.INFO, "시작 전 칸 그림 확인 ✓")
                }
                return
            }

            val message = slotMessage(issues)
            if (!inCombat && issues.any {
                    it.state == SlotState.WRONG ||
                        (it.item == KeyItem.ARROW && it.state == SlotState.EMPTY &&
                            !(p.townOn && p.buyOn(Stock.ARROW)))
                }) {
                throw Stop(message, fatal = true)
            }
            EventLog.add(svc, EventLog.Kind.INFO, message)
            Notice.show(svc, message, long = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Stop) {
            throw e
        } catch (e: Exception) {
            DLog.i("  칸 그림 확인 알림 오류: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 탭을 확인하지 못한 빈 칸을 0개로 판단하지 않음 */
    private fun checkedSlot(check: TabCheck, r: SlotNum.Range): SlotNum.Range =
        when {
            check == TabCheck.WRONG -> SlotNum.merge(listOf(SlotNum.NONE))
            check == TabCheck.UNKNOWN && r.empty -> SlotNum.merge(listOf(SlotNum.NONE))
            else -> r
        }

    /** 물건 개수 읽기: 그 물건의 퀵슬롯 탭으로 바꿔서 칸 숫자를 읽고 → F1 탭으로 돌아옴 */
    /** 귀환·축순은 1개면 게임이 숫자를 안 그림 → 그림으로 1개 확인 (턴사냥과 같음). 이름 뒤의 ' · F2 탭'은 뺌 */
    internal override fun scrollStock(label: String) = turnScrollStock(label.substringBefore(" · "))

    private suspend fun readStock(st: Stock): SlotNum.Range =
        readStockTab(st) { k, what -> readSlotRange(k, what) }

    /** 사냥 중 화살만 쏘면서 줄어드는 개수를 인정함 */
    private suspend fun readArrow(): SlotNum.Range =
        readStockTab(Stock.ARROW) { k, what ->
            val end = now() + 5000
            while ((CaptureService.reading?.hp ?: 0) <= 0 && now() < end) pause(250)
            CaptureService.wantAt = realNow(); pause(300)
            val seen = ArrayList<String>()
            val r = settleArrow(4, 500, { ms -> CaptureService.wantAt = realNow(); pause(ms) }) { readSlotOnce(k).also { seen += it.toString() } }
            DLog.i("  $what 개수 (F$k): $r (읽은 값 ${seen.joinToString(", ")})")
            if (!r.known) clearCursor("$what 개수")   // 다음 확인 때 다시 읽음
            r
        }

    private suspend fun readStockTab(st: Stock, read: suspend (Int, String) -> SlotNum.Range): SlotNum.Range {
        val pr = p
        val tab = pr.stTab(st); val slot = pr.stSlot(st)
        val check = openTabSure(tab)
        val r = checkedSlot(check, read(slot, "${st.label} · F$tab 탭"))
        stockRead(buyName(st), r)
        // 애매하면 탭을 되돌리기 전에 못 읽은 숫자를 남겨 둠
        unreadCrop = if (r.exact == null) listOfNotNull(Vision.cropSlots()) else emptyList()
        tabReset()
        return r
    }
    /** 여러 물건을 탭마다 한 번에 읽음. 못 읽은 물건의 그림은 [crops] 에 */
    private suspend fun readStocks(sts: List<Stock>, crops: HashMap<Stock, List<android.graphics.Bitmap>>): Map<Stock, SlotNum.Range> {
        val pr = p; val out = HashMap<Stock, SlotNum.Range>()
        for ((tab, g) in sts.groupBy { pr.stTab(it) }.toSortedMap()) {
            val slots = g.map { pr.stSlot(it) to "${it.label} · F$tab 탭" }
            readTab(tab, slots, g.indexOf(Stock.RED), null).forEachIndexed { i, r ->
                out[g[i]] = r
                stockRead(buyName(g[i]), r)
                if (r.exact == null) crops[g[i]] = unreadCrop
            }
        }
        return out
    }

    override suspend fun readTab(tab: Int, slots: List<Pair<Int, String>>): List<SlotNum.Range> =
        readTab(tab, slots, slots.indexOfFirst { it.second == Goods.RED.label }, null)

    /** 탭을 되돌리기 전에 필요한 경우에만 칸 그림도 확인 */
    private suspend fun readTab(
        tab: Int,
        slots: List<Pair<Int, String>>,
        potionIndex: Int = -1,
        inspect: ((Board?) -> Unit)?
    ): List<SlotNum.Range> {
        val check = openTabSure(tab)
        try {
            val first = readSlotRanges(slots, 100).map { checkedSlot(check, it) }
            val r = retryPotion(first, potionIndex) {
                DLog.i("  체력 회복제 개수 불명 → F$tab 탭 다시 선택 후 재판독")
                val verified = openTabSure(tab, 500)
                checkedSlot(verified, readSlotRanges(listOf(slots[potionIndex]), 100).single())
            }
            r.forEachIndexed { i, range ->
                val label = slots[i].second.substringBefore(" · ")
                stockRead(label, range)
            }
            unreadCrop = if (r.any { it.exact == null }) listOfNotNull(Vision.cropSlots()) else emptyList()
            if (inspect != null) {
                val board = withContext(Dispatchers.Default) { Vision.board(svc) }
                inspect(board?.takeIf { it.tab == tab })
            }
            return r
        } finally {
            tabReset()
        }
    }

    /** 마지막으로 개수를 못 읽었을 때의 퀵슬롯 그림 */
    private var unreadCrop: List<android.graphics.Bitmap> = emptyList()

    /** 퀵슬롯 탭 되돌리기 (F1) */
    private suspend fun tabReset() { if (tabDirty) openTab(1, 300) }

    /** 누른 다음 화면에서 고를 것이 있어, 고른 뒤에 F1 탭으로 되돌리는 행동 (목록·대상 고르기) */
    private val pickAfter = setOf(Spot.TELEPORT, Spot.TALK_SCROLL, Spot.WHET, Spot.PARTY)

    /** 퍼플 버튼 자리. 없으면 한 번 더 찾아보고 멈춤 */
    private suspend fun keyButton(k: Key, what: String): Hit {
        keys[k]?.let { return it }
        if (searching) throw Stop("퍼플 '${k.label}' 버튼을 찾는 중이에요")
        locateKeys(full = true)
        return keys[k] ?: throw Stop("퍼플 '${k.label}' 버튼을 화면에서 못 찾았어요. 퍼플 버튼 배치에 ${k.label}가 있는지, 설정의 $what 버튼을 확인해 주세요")
    }

    /** 행동의 단축키만 누름 (탭은 부른 쪽에서) */
    private suspend fun tapKey(s: Spot): Boolean {
        val k = p.key(s)
        val h = if (k == Key.POS) null else keyButton(k, s.label)
        if (s == Spot.TELE && !teleGate.allow(CaptureService.reading, realNow())) {
            DLog.i("  안전존 또는 귀환 직후 → 순간이동 건너뜀")
            return false
        }
        if (h == null) {
            svc.tapSpot(s)
            if (s == Spot.TELE) noteDangerTap()
            DLog.i("  [${s.short}] 위치 마커")
        } else {
            svc.tap(h.x, h.y)
            if (s == Spot.TELE) noteDangerTap()
            DLog.i("  [${s.short}] 퍼플 ${k.label}")
        }
        return true
    }

    /** 화면이 끊겨 안 보일 때 [키설정]의 귀환 주문서 칸으로 귀환 (Doo 12/23). 요정사냥은 여관열쇠를 안 씀 (Doo 12/24) */
    override suspend fun pressHomeBlind(): String? = if (svc.canTapNow() && pressBer("화면 끊김")) "귀환 주문서" else null

    /** 베르 = 귀환 주문서(Stock.RET) 칸을 누름. 못 누르면 false */
    private suspend fun pressBer(why: String): Boolean = try {
        val tab = p.stTab(Stock.RET); val slot = p.stSlot(Stock.RET)
        openTab(tab)
        val h = keyButton(fKey(slot), "귀환 주문서")
        svc.tap(h.x, h.y)
        noteDangerTap()
        teleGate.home(realNow())
        DLog.i("  $why → 귀환 주문서 누름 (F$tab 탭 F$slot)")
        true
    } catch (e: CancellationException) { throw e
    } catch (e: LeftNormal) { throw e
    } catch (e: Danger) { throw e
    } catch (e: Urgent) { throw e
    } catch (e: Died) { throw e
    } catch (e: Stop) {
        if (e.fatal || e.done || !CaptureService.active) throw e
        if (!searching) DLog.i("  귀환 주문서 못 누름: ${e.message}")
        false
    } catch (e: Exception) { DLog.i("  귀환 주문서 못 누름: ${e.message}"); false }

    /**
     * 행동 실행: 퀵슬롯에 넣은 행동이면 [탭 → 단축키 → F1 탭], 아니면 단축키만. 키가 '안 씀'이면 false.
     * [stay] = F1 탭으로 되돌리지 않음 (부른 쪽에서 [tabReset])
     */
    internal suspend fun press(s: Spot, after: Long = 700, stay: Boolean = false, soulDelayMs: Long? = null, attack: Urgent? = null, tapped: (() -> Unit)? = null): Boolean {
        val k = p.key(s)
        if (k == Key.NONE) return false
        if (s in Spot.SLOT_TAB && (k.slot != null || k == Key.POS)) openTab(p.tab(s))
        if (s == Spot.SOUL) noteSoulTap(soulDelayMs)
        val pressed = try {
            tapKey(s)
        } catch (e: Exception) {
            if (s == Spot.SOUL) cancelSoulPass()
            throw e
        }
        if (!pressed) {
            if (s == Spot.SOUL) cancelSoulPass()
            if (!stay) tabReset()
            return false
        }
        if (s == Spot.SOUL) {
            soulTapAt = realNow()
            watches.forEach { it.soul() }
        }
        if (attack != null) recordAttack(attack)
        tapped?.invoke()
        if (tabDirty && !stay && s !in pickAfter) { pause(TAB_GAP); tabReset(); pause((after - 420).coerceAtLeast(0)) }
        else pause(after)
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
    private suspend fun innThenStart() = goingHome { innThenStartBody() }

    private suspend fun innThenStartBody() {
        setStatus("시작 · 세이프티존 못 찾음 → 말하는 섬 여관")
        EventLog.add(svc, EventLog.Kind.INFO, "시작: 세이프티존을 못 찾음 → 말하는 섬 여관으로 가서 시작")
        val from = placeNow()
        if (!openTalk("TALK_INN") || !click(Spot.TALK_INN, 1500, 300, fallback = false))
            throw Stop("세이프티존을 못 찾았고, 말하는 두루마리 목록에서 '말하는 섬 › 여관'도 못 찾았어요")
        arriveAt(Place.TALK, from, 5000)   // 화면이 바뀌는 동안만 — 못 읽어도 멈추지 않고 시작
    }

    private suspend fun run() {
        val pr0 = p
        val scr = Util.screenSize(svc)
        DLog.i("===== 시작 v${Updater.currentName(svc)} (빌드 ${Updater.currentCode(svc)}) 화면 ${scr.x}x${scr.y} · 키 " +
            Spot.values().filter { it.isAction }.joinToString(" ") { "${it.short}=${pr0.placeText(it)}" } +
            " · HP귀환${pr0.hpReturn} 화살귀환${pr0.arrowMin} 심연${pr0.huntAbyss} 디버프감지${if (pr0.debuffOn) "켬" else "끔"} 방식${pr0.debuffMode} 소울${pr0.soulOn} 힐${pr0.healOn} 어스${pr0.partyOn}" +
            " 시간귀환${if (pr0.loopOnNow || pr0.comboDrain) "${pr0.loopMinNow}분" else "끔"}" +
            " 자동 조합 ${pr0.comboSummary()}" +
            " 비상재개${if (pr0.urgentResume) "켬" else "끔"} 문제재개${if (pr0.troubleResume) "켬" else "끔"} 사망재개${if (pr0.deathResume) "켬" else "끔"}" +
            if (pr0.debugNow) " 디버그모드" else "")
        if (pr0.fieldNotice) {
            p.fieldNotice = false
            throw Stop("이제 '필드' 사냥은 없어요. 축순 기억 목록 첫 줄을 던전 입구로 바꾸고, 앱의 사냥 설정에서 ATS 장소를 확인한 뒤 다시 시작해 주세요")
        }
        var first = read()
        DLog.i("  첫 판독: ${first.text()} [${ZoneReader.last}]")
        DLog.shot("start", force = true)
        turnStartAt = now(); expStart = null
        locateKeys()
        noteStartKeys()
        first = read()
        restoreEmptyAfterBuy()
        if (pr0.comboOn) {
            if (first.ats && first.place?.town != true &&
                (first.zone == Zone.COMBAT || first.zone == Zone.UNKNOWN || first.atsTime)) {
                dropComboWithoutKeys(pr0)
            } else checkComboKeys(pr0)
        }
        val lost = needKeys().filter { it !in keys }
        if (lost.isNotEmpty()) {
            throw Stop("퍼플 버튼을 못 찾았어요: ${lost.joinToString(", ") { it.label }}. 퍼플 버튼 배치를 확인하거나 설정에서 다른 키를 골라 주세요")
        }
        // 시작할 때 ATS가 이미 돌고 있고 사냥터(컴뱃존/ATS 남은시간) 안이면 → 마을 준비·입장 없이 바로 3번(사냥 관리)
        resumeHunt = false
        // 지난 실행에서 남은 '오렌 도착' 표시는 믿지 않음 (멈춘 뒤 캐릭터를 움직였을 수 있음) — v0.32.0 녹화: 오렌 마을 다른 자리에서 비우스 좌표만 누름
        atOren = false
        // 마을 이름이 보이면 컴뱃존이거나 ATS가 켜져 있어도 사냥터가 아님 (Doo 12/24)
        fun hunting(r: Reading) = r.ats && r.place?.town != true && (r.zone == Zone.COMBAT || r.zone == Zone.UNKNOWN || r.atsTime)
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
        if (!resume) checkLevel()   // 못 들어가는 사냥터면 물건을 사거나 이동하기 전에 멈춤 (Doo 12/23)
        openTab(1)   // 지난번에 다른 탭을 연 채 멈췄거나 사용자가 바꿔 뒀어도 F1 탭에서 시작
        checkSlots(resume || first.zone == Zone.COMBAT)
        if (resume) {
            if (!License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
            EventLog.add(svc, EventLog.Kind.INFO, "시작: ATS가 사냥터에서 돌고 있음 → 바로 사냥 관리")
            resumeHunt = true
        }
        if (!runCounted) {
            runCounted = true
            scope.launch(Dispatchers.IO) { runCatching { License.addRun(svc) } }
        }
        debugRoundStart()
        var fromInn = false
        var phase = if (resume) Phase.HUNT else when (first.zone) {
            Zone.COMBAT -> Phase.HUNT
            Zone.NORMAL -> Phase.ENTER
            Zone.SAFE -> Phase.REST
            // 세이프티존을 못 찾음 → 말하는 두루마리로 말하는 섬 여관 → 바로 평소 순서대로 시작 (Doo 12/22)
            Zone.UNKNOWN -> { innThenStart(); fromInn = true; Phase.REST }
        }
        if (phase == Phase.ENTER && p.pcRoom) {
            resumeHunt = false
            goTown(urgent = trouble?.urgent == true)
            phase = Phase.REST
        }
        trouble?.let { t ->
            if (phase == Phase.HUNT || phase == Phase.ENTER) {
                resumeHunt = false
                goTown(urgent = t.urgent)
                phase = Phase.REST
            }
        }
        // 귀환 주문서 없이 사냥터에서 시작 → 오렌부터 가서 마을 준비에서 삼 (Doo 12/29)
        if (trouble == null && phase == Phase.HUNT && noReturnScroll()) {
            resumeHunt = false
            EventLog.add(svc, EventLog.Kind.INFO, "시작: 사냥터인데 귀환 주문서 0개 → 오렌에서 구매")
            goTown()
            phase = Phase.REST
        }
        while (true) {
            phase = when (phase) {
                Phase.REST -> {
                    resumeCheck {
                        if (turn == 0 && !License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                        // 처음 시작(마을)일 때는 늘 F1 탭 → 말하는 두루마리로 오렌 텔레포터부터 (Doo: 빠지면 안 됨)
                        if ((turn == 0 || fromInn) && !atOren) {
                            fromInn = false
                            setStatus("시작 · F1 → 말하는 두루마리")
                            openTab(1, 550)
                            goTown()
                        }
                        resumeStart(needKeys()) { locateKeys() }
                        recovery { refill() }
                        val pr = p
                        val checking = trouble != null
                        if (checking && pr.dmgOn && invReady() && dmgNeed == 0) {
                            val d = weaponAtTown()
                            if (d >= pr.dmgMin.coerceIn(1, 99)) {
                                dmgNeed = d
                                whetBought = false
                            }
                        }
                        val repaired = checking && dmgNeed > 0
                        restTown()
                        if (repaired) {
                            val d = weaponAtTown()
                            if (d >= pr.dmgMin.coerceIn(1, 99)) throw Stop("무기를 수리하지 못했어요 (손상도 $d)")
                        }
                        if (checking) checkResumeStocks()
                        checkExpRecover("마을")   // 버프창에 경험치 복구 표시가 있으면 사냥 안 가고 멈춤 (Doo 12/23)
                        licJob?.join(); licJob = null
                        if (!License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                        recovery { healBeforeGo() }
                        resumeDone()
                    }
                    Phase.GO
                }
                Phase.GO, Phase.ENTER -> {
                    guardOn = true; guardHp = -1; lowHits = 0
                    try {
                        val to = chosenPlace()
                        enterHunt(p.pcRoom, phase == Phase.GO, { pcGo() }, { teleport() }, { enter() })
                        enteredPlace = to
                        mark(Func.ENTER, true, "사냥터 입장")
                        entryTries.reset()
                        EventLog.add(svc, EventLog.Kind.ENTER, "사냥터 입장 (${turn + 1}번째 사이클${if (p.pcRoom) " · PC방" else ""})")
                        Phase.HUNT
                    } catch (d: Danger) {
                        guardOn = false
                        mark(Func.ENTER, false, "피격 HP ${d.hp}%")
                        escape(d.hp, d.before)
                        Phase.REST
                    } catch (f: EntryFail) {
                        mark(Func.ENTER, false, f.msg)
                        entryFailed(f.msg)
                    } catch (e: LeftNormal) {
                        mark(Func.ENTER, false, e.message.orEmpty())
                        if (e.stop) {
                            if (!p.troubleResume) throw e
                            guardOn = false
                            noteTrouble(e.why)
                            goTown()
                            Phase.REST
                        } else entryFailed(e.message.orEmpty())
                    } finally { guardOn = false }
                }
                Phase.HUNT -> {
                    debuffBack = false
                    debuffs.end()
                    huntLoopBack = false
                    huntStartAt = now()
                    resetComboRecord()
                    beginReport()
                    debugHuntStart()
                    var returned = false
                    try {
                        urgentBack = try { hunt(); false } catch (u: Urgent) {
                            recordAttack(u)
                            noteTrouble(u.why, urgent = true)
                            backReason = u.why; setStatus("${u.why} → 바로 귀환"); true
                        } catch (t: Trouble) {
                            noteTrouble(t.why)
                            backReason = t.why
                            setStatus("${t.why} → 귀환")
                            false
                        } catch (e: LeftNormal) {
                            if (e.stop) {
                                if (!p.troubleResume) throw e
                                noteTrouble(e.why)
                            }
                            backReason = if (e.why.startsWith("마을 안")) "마을 안 컴뱃존" else "사냥터 밖 노멀존"
                            setStatus("$backReason → 귀환")
                            false
                        } finally {
                            debugHuntEnd()
                            checkpoint(final = true)
                            huntLive.end()
                            endGuard()
                        }
                        huntEndAt = now(); CaptureService.wantAt = realNow()   // 다음 단계가 옛 화면을 보지 않게
                        huntCarryMs = nextHuntCarryMs(
                            huntLoopBack, huntCarryMs, huntStartAt, huntEndAt
                        )
                        EventLog.add(svc, EventLog.Kind.RETURN, "귀환 · $backReason (사냥 ${(huntEndAt - huntStartAt) / 60_000}분)")
                        returned = true
                        Phase.BACK
                    } finally {
                        if (comboRecords.isNotEmpty()) {
                            val at = if (returned) huntEndAt else now()
                            if (!returned) EventLog.add(svc, EventLog.Kind.INFO, "사냥이 중단됐어요.")
                            finishComboRecord(at)
                        }
                    }
                }
                Phase.BACK -> {
                    debugHome { goTown(urgent = urgentBack) }
                    urgentBack = false
                    if (debuffBack) { debuffs.home(); waitDebuffGone() }
                    turn++
                    debugRoundEnd(turn, (huntEndAt - huntStartAt).coerceAtLeast(0L))
                    if (Recorder.on && Recorder.armed) { Recorder.armed = false; Recorder.stop(); DLog.i("  🎥 한 사이클 완료 → 녹화 끝") }
                    licJob = scope.launch(Dispatchers.IO) { runCatching { License.addTrialTurn(svc) } }   // 기다리지 않음
                    if (!License.isLicensed(svc)) DLog.i("  체험 ${License.trialUsed(svc)}/${License.TRIAL_TURNS}사이클")
                    // 리포트: 여관 도착 후 경험치 읽어서 이번 사이클 획득량 기록
                    // 기록은 덤 → 실패해도 사냥은 계속 (멈춤·취소만 그대로 전달)
                    try {
                        val e0 = expStart
                        val e1 = if (e0 != null) readExpStable() else null
                        val g = if (e0 != null && e1 != null) Report.gain(e0, e1) else null   // 줄었으면 판독 실수 → 기록 안 함
                        RoundLog.turn(svc, turn, now() - turnStartAt, (huntEndAt - huntStartAt).coerceAtLeast(0), g, e0, e1)
                        if (e1 != null) checkExpLoss(e1, died = false)
                        if (e0 != null && e1 != null && g != null) {
                            val turnMs = now() - turnStartAt; val huntMs = (huntEndAt - huntStartAt).coerceAtLeast(0)
                            Report.add(svc, Report.Turn(System.currentTimeMillis(), turnMs, huntMs, g, e0, e1, nalppa = huntLive.picked.nalppa, mamul = huntLive.picked.mamul))
                            huntLive.place?.let { HuntStats.addHunt(svc, it, huntLive.pc, e0.level ?: e1.level ?: p.lastLevel, g, huntMs, restMs) }
                            DLog.i("  " + Report.logLine(e0, e1, g, "사이클", turnMs, huntMs))
                        } else if (e0 != null && e1 != null) DLog.i("  리포트: 경험치가 줄어 보임 ${e0.text()} → ${e1.text()} → 기록 안 함")
                    } catch (e: CancellationException) { throw e } catch (e: Stop) { throw e } catch (e: Exception) {
                        DLog.i("  리포트 실패 → 기록 없이 계속: $e")
                    }
                    turnStartAt = now(); expStart = null; restMs = 0L
                    checkLevel()   // 사냥하다 레벨이 올랐을 수 있음
                    if (p.maxTurns in 1..turn) throw Stop("목표 ${turn}사이클 완료", done = true)
                    debugRoundStart()
                    Phase.REST
                }
            }
            errSince = 0L   // 단계를 하나 끝냄 = 정상 → 오류 시간 초기화
        }
    }

    /** 이동·입장 중 맞음 → 귀환 주문서로 마을에 피신 (안 되면 말하는 두루마리) */
    private suspend fun escape(hp: Int, before: Int) {
        recordAttack(Urgent("이동 중 피신", true, before = before, hp = hp), moving = true)
        setStatus("${turn + 1}사이클 · HP 감소(${hp}%) → 마을로 피신")
        DLog.i("  이동 중 HP ${hp}% → 마을로 피신"); DLog.shot("escape", force = true)
        EventLog.add(svc, EventLog.Kind.HIT, "이동 중 공격받음 (HP ${hp}%) → 마을로 피신")
        svc.front.beforeDanger()
        goTown(urgent = true)
    }

    /** 수리·구매·어스를 하는 동안 맞았을 수 있음 → 출발 직전에 HP를 다시 보고, 모자라면 소울·힐로 채움 */
    private suspend fun healBeforeGo() {
        if (departHpNow()) return
        DLog.i("  출발 직전 HP ${CaptureService.reading?.hp ?: "?"}% → 회복한 뒤 출발")
        refill()
        waitDepartHp(10)
    }

    // ---------- 마을: 정리(판매·구매) → 어스 → 새해 버프 → 출발 ----------
    private suspend fun restTown() {
        // 무기 손상 → 숫돌(손상도만큼) 사서 수리부터, 손상도가 없어지면 재정비(판매·구매) 시작
        if (dmgNeed > 0) repairTrip()
        town()
        // 버프 시간이 줄지 않게 어스·새해 버프보다 먼저 먹는다
        if (meals.enabled(p.eatMeat)) feedBeforeDeparture()
        earthParty()
        newYearBuff()
    }

    /** 기란 새해 깃발. 한 번 누르고 확인 없이 진행한다. 기란에 못 가도 사냥은 계속한다. */
    private suspend fun newYearBuff() {
        if (!p.newYearOn) return

        suspend fun fail(reason: String) {
            EventLog.add(svc, EventLog.Kind.FAIL, "새해 버프 못 받음 · $reason")
            DLog.shot("newyear_fail")
        }

        if (p.key(Spot.TALK_SCROLL) == Key.NONE) {
            fail("말하는 두루마리 버튼 미설정")
            return
        }

        var there = false
        for (n in 1..2) {
            setStatus("새해 버프 · 말하는 두루마리 → 기란 ($n/2)")
            val from = placeNow()
            if (!openTalk("TALK_GIRAN") || !tapTpl("TALK_GIRAN", 1500, 300)) {
                fail("말하는 두루마리 목록에서 '[기란 마을] 창고지기'를 못 찾음")
                closeWindows()
                return
            }
            atOren = false
            there = arriveTown(Place.GIRAN, from)
            if (there) break
            closeWindows()
        }
        if (!there) {
            fail("기란 마을에 도착하지 못함")
            return
        }

        setStatus("새해 버프 · 깃발 누르기")
        val (x, y) = Vision.toDev(NEW_YEAR_FLAG_X, NEW_YEAR_FLAG_Y)
        svc.tap(x, y)
        pause(700)
        EventLog.add(svc, EventLog.Kind.INFO, "새해 버프 · 깃발 누름")
    }

    // 기란 창고지기로 가면 깃발이 늘 화면 가운데(캐릭터 바로 위)에 있음
    private val NEW_YEAR_FLAG_X = 1170f
    private val NEW_YEAR_FLAG_Y = 240f

    /**
     * 출발 전 회복: 세이프티존 확인 → 소울·힐을 번갈아 HP·MP를 목표까지 → 마을 준비 (Doo 12/24, 순서는 [Refill]).
     * 시간 안에 못 채우면 HP [DEPART_HP]%까지만 더 기다렸다가(모두 합쳐 최소 10분) 출발, 그래도 모자라면 멈춤.
     * 옵션을 꺼도 HP [DEPART_HP]%는 기다림 (소울·힐은 안 씀)
     */
    private suspend fun refill() {
        val pr = p
        val checking = trouble != null
        val drain = pr.comboDrain
        if (!drain && !checking && !pr.refillOn) { waitDepartHp(10); return }
        val minutes = when {
            drain -> 10
            checking -> maxOf(pr.refillMin, 10)
            else -> pr.refillMin.coerceIn(1, 30)
        }
        fun failed(reason: String = ""): Nothing {
            val r = CaptureService.reading
            if (drain) throw Stop("만피·만엠을 채우지 못해 마을에서 멈췄어요 ($reason · HP ${r?.hp ?: "?"}% · MP ${r?.mp ?: "?"}%)", fatal = true)
            throw Stop("HP·MP가 회복되지 않았어요 (HP ${r?.hp ?: "?"}% · MP ${r?.mp ?: "?"}%)")
        }
        val hpGoal = if (drain) 100 else pr.refillHp.coerceIn(DEPART_HP, 100)
        val mpGoal = if (drain) 99 else pr.refillMp.coerceIn(0, 100)
        if (!waitFor(3000) { it.zone == Zone.SAFE && it.hp > 0 }) {
            if (drain) failed("세이프티존을 확인하지 못했어요")
            EventLog.add(svc, EventLog.Kind.FAIL, "출발 전 회복 건너뜀 · 세이프티존을 확인하지 못함")
            if (checking) failed()
            waitDepartHp(10)
            return
        }
        val soulOn = pr.uses(Spot.SOUL)
        val healSpot = if (pr.isOn(Spot.HEAL)) Spot.HEAL else Spot.GHEAL
        val healOn = pr.uses(healSpot)   // 소울이 켜져 있으면 힐 옵션이 꺼져 있어도 세트로 씀
        var plan = if (drain) Refill(soulOn, healOn, hpGoal, mpGoal, finish = true)
            else Refill(soulOn, healOn, hpGoal, mpGoal)
        val t0 = now(); val end = t0 + minutes * 60_000L
        val lastEnd = if (drain) end else maxOf(end, t0 + 10 * 60_000L)
        var hpOnly = false
        val first = read()
        var last: Reading? = null; var fulls = 0; var out = 0; var souls = 0; var heals = 0; var seenAt = t0; var lastAt = 0L
        var why = "${minutes}분이 지남"
        while (now() < lastEnd) {
            if (!hpOnly && now() >= end) {
                // 정한 시간이 지남 → MP는 그만 기다리고 힐로 HP만 채움
                hpOnly = true
                fulls = 0
                plan = Refill(false, healOn, DEPART_HP, 0)
            }
            CaptureService.wantAt = realNow()
            val r = CaptureService.reading
            // 화면이 가만히 있으면 새 판독이 안 옴 → 1초 지나면 같은 판독도 씀
            if (r == null || (r === last && now() - lastAt < 1000)) { if (now() - seenAt > 10_000) { why = "HP·MP를 못 읽음"; break }; pause(100); continue }
            last = r; lastAt = now()
            if (drain && r.zone != Zone.SAFE) {
                fulls = 0
                if (++out >= 3) { why = "세이프티존을 확인하지 못했어요"; break }
                pause(POLL)
                continue
            }
            if (r.zone == Zone.COMBAT || r.zone == Zone.NORMAL) { if (++out >= 3) { why = "세이프티존을 벗어남"; break }; pause(POLL); continue }
            out = 0
            if (r.hp <= 0) { if (now() - seenAt > 10_000) { why = "HP를 못 읽음"; break }; pause(POLL); continue }   // 창에 가렸거나 화면 전환 중
            seenAt = now()
            // 한 번 흔들린 판독으로 출발하지 않게 두 번 이어서 확인
            if (plan.full(r.hp, r.mp)) {
                if (++fulls >= 2) {
                    if (hpOnly) break
                    if (souls + heals > 0) EventLog.add(svc, EventLog.Kind.MP, "출발 전 회복 끝 · HP ${first.hp}→${r.hp}% · MP ${first.mp}→${r.mp}% (${(now() - t0) / 1000}초, 소울 ${souls}번 · 힐 ${heals}번)")
                    return
                }
                pause(POLL); continue
            }
            fulls = 0
            setStatus("마을 · 출발 전 회복 · HP ${r.hp}/${if (hpOnly) DEPART_HP else hpGoal}% · MP ${r.mp}/$mpGoal%")
            val act = plan.next(r.hp, r.mp)
            plan.gaveUp?.let { EventLog.add(svc, EventLog.Kind.FAIL, "출발 전 회복: ${if (it == Refill.Act.SOUL) "소울" else "힐"}을 ${Refill.MISS}번 눌러도 그대로 → 자연 회복을 기다림 (키·MP 확인)") }
            when (act) {
                Refill.Act.SOUL -> { press(Spot.SOUL, 1250); souls++ }
                Refill.Act.HEAL -> { selfCast(healSpot, 750); heals++ }
                else -> pause(1000)
            }
        }
        val r = CaptureService.reading
        EventLog.add(svc, EventLog.Kind.INFO, "출발 전 회복을 다 못 채움 ($why) · HP ${r?.hp}% · MP ${r?.mp}% (소울 ${souls}번 · 힐 ${heals}번)")
        if (drain) failed(why)
        if (checking && (r == null || !inTown(r) || !refillEnough(r.hp, r.mp, hpGoal, mpGoal))) failed()
        if (r == null || r.hp < DEPART_HP) throw Stop("HP가 ${r?.hp ?: "?"}%라서 출발하지 않고 마을에서 멈췄어요 ($DEPART_HP% 이상이어야 출발). 힐 키와 MP를 확인해 주세요", fatal = true)
    }

    /** 디버프로 귀환함 → 디버프가 풀릴 때까지 마을에서 기다림 (풀리면 마을 준비부터) */
    private var debuffBack = false
    private suspend fun waitDebuffGone() {
        debuffBack = false
        val end = now() + p.debuffWaitMin.coerceIn(1, 60) * 60_000L
        var clear = 0
        while (true) {
            val found = withContext(Dispatchers.Default) { Debuff.detectAll(svc) }
            val d = found.firstOrNull()
            debuffs.still(found)
            if (d == null) { if (++clear >= 3) { debuffs.gone(); EventLog.add(svc, EventLog.Kind.DEBUFF, "디버프 풀림 → 마을 준비부터 다시"); return } } else clear = 0
            if (now() > end) debuffs.stuck()
            if (now() > end) throw Stop("귀환 후 ${p.debuffWaitMin}분이 지나도 디버프($d)가 안 풀려요")
            setStatus("마을 · 디버프${d?.let { "($it)" } ?: ""} 해제 대기")
            pause(1000)
        }
    }

    /** 정한 사냥 시간이 지남 → 마을로 옮기고 알림 후 종료 */
    private suspend fun timeStop(why: String): Nothing {
        huntGuard = null   // 이미 마을로 피하는 중 → 끊지 않음
        DLog.i("⏰ $why → 마을에서 종료"); DLog.shot("time_stop", force = true)
        val place = townForStop(why)
        throw Stop("⏰ $why · " + (place ?: "마을로 이동하지 못했어요. 캐릭터 위치를 확인해 주세요"), done = place != null, fatal = true)
    }

    private enum class Inn { MOVED, FAILED, ATS_ON }

    /**
     * 말하는 두루마리 → 말하는 섬 여관 (2번까지).
     * [recheck] = ATS가 꺼진 줄 알고 가는 경우: 이동 직전과 목록을 누르기 직전에 ATS를 다시 보고, 켜져 있으면 창을 닫고 ATS_ON
     */
    private suspend fun moveToInn(recheck: Boolean): Inn =
        goingHome { moveToInnBody(recheck) }

    private suspend fun moveToInnBody(recheck: Boolean): Inn {
        try {
            repeat(2) {
                if (recheck && waitFor(1200) { it.ats }) return Inn.ATS_ON
                setStatus("말하는 두루마리 → 말하는 섬 여관")
                val from = placeNow()
                if (openTalk("TALK_INN")) {
                    if (recheck && waitFor(1200) { it.ats }) { closeWindows(); return Inn.ATS_ON }
                    if (click(Spot.TALK_INN, 1500, 300, fallback = false)) { if (arriveTown(Place.TALK, from)) return Inn.MOVED }
                    else closeWindows()
                } else closeWindows()
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { DLog.i("  여관 이동 중 오류: $e") }
        return Inn.FAILED
    }

    /** ATS가 꺼진 것으로 보임 → 다시 확인하고 켜져 있으면 그냥 돌아옴(사냥 계속), 꺼져 있으면 말하는 섬 여관에서 [msg] 알림 후 멈춤 */
    private suspend fun atsOffToInn(why: String, msg: String) {
        val g = huntGuard; huntGuard = null   // 이미 여관으로 피하는 중 → 끊지 않음
        DLog.i("⛔ $why → 말하는 섬 여관"); DLog.shot("inn_stop", force = true)
        val r = moveToInn(recheck = true)
        if (r == Inn.ATS_ON) {
            EventLog.add(svc, EventLog.Kind.INFO, "ATS가 꺼진 줄 알았지만 다시 보니 켜져 있음 → 사냥 계속")
            setStatus("ATS 켜져 있음 → 사냥 계속")
            huntGuard = g
            return
        }
        EventLog.add(svc, EventLog.Kind.FAIL, "$why (말하는 섬 여관 이동 ${if (r == Inn.MOVED) "후" else "실패,"} 멈춤)")
        throw Stop("⏰ $msg " + if (r == Inn.MOVED) "(말하는 섬 여관으로 이동했어요)" else "(여관 이동 실패. 캐릭터 위치를 확인해 주세요)", fatal = true)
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
        if (!pr.uses(Spot.PARTY)) return
        var there = false
        for (n in 1..2) {
            setStatus("어스 · 말하는 두루마리 → 켄트")
            val from = placeNow()
            if (!openTalk("TALK_KENT") || !tapTpl("TALK_KENT", 1500, 300)) {
                EventLog.add(svc, EventLog.Kind.FAIL, "어스 건너뜀 · 말하는 두루마리 즐겨찾기에서 '[켄트] 잡화 상인'을 못 찾음")
                closeWindows(); return
            }
            there = arriveTown(Place.KENT, from)
            if (there) break
            closeWindows()
        }
        if (!there) { EventLog.add(svc, EventLog.Kind.FAIL, "어스 건너뜀 · 켄트 마을에 도착하지 못함"); return }
        // 이미 채팅에 있던 줄 (예전 파티 기록)
        val baseJoin = chatHits("PARTY_JOIN")
        val baseLeft = chatHits("PARTY_LEFT"); val baseEnd = chatHits("PARTY_END"); val baseEarth = chatHits("PARTY_EARTH")
        var joined = false
        for (n in 1..3) {
            setStatus("어스 · 파티 초대 ($n/3)")
            // 퀵슬롯 탭 → 초대 키 → 어스 요정 누르기(타겟) → F1(탭 되돌리기)
            press(Spot.PARTY, 500)
            click(Spot.PARTY_TARGET, 1500, 400)
            tabReset()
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
            setStatus("어스 · ${if (earth) "어스 받음 · 파티 종료 대기" else "어스 대기"}")
            if (!earth && isNew(chatHits("PARTY_EARTH"), baseEarth)) earth = true
            if (isNew(chatHits("PARTY_LEFT"), baseLeft) || isNew(chatHits("PARTY_END"), baseEnd)) kicked = true
            pause(400)
        }
        EventLog.add(svc, if (earth) EventLog.Kind.INFO else EventLog.Kind.FAIL,
            (if (earth) "어스 받음" else "어스 못 봄") + (if (kicked) " · 강퇴됨 → 출발" else " · ${pr.partyWaitSec}초 동안 강퇴 안 됨 → 그냥 출발"))
    }

    /** 귀환 주문서 자동 구매를 쓰는데 두 번 읽어도 0개. HP가 낮으면 평소 위험 귀환이 먼저라 false */
    private suspend fun noReturnScroll(): Boolean {
        val pr = p
        if (!pr.townOn || !pr.buyOn(Stock.RET) || pr.townBuyLess(Stock.RET) <= 0) return false
        if (read().hp <= pr.hpReturn) return false
        val none = readStock(Stock.RET).empty && readStock(Stock.RET).empty
        openTab(1)
        return none
    }

    /** 방금 두루마리로 오렌 텔레포터에 도착했는지 (비우스 좌표가 맞는 자리) */
    private var atOren = false

    /** 이번 귀환이 HP 위험 때문인지 (귀환 주문서부터 누름) */
    private var urgentBack = false

    /** HP 위험: ATS 끄기·말하는 두루마리보다 귀환 주문서를 제일 먼저 (Doo 12/25). 그대로면 텔레포트로 자리를 피하고 평소 순서로 */
    internal suspend fun homeFirst() {
        setStatus("HP 위험 → 귀환 주문서")
        svc.front.beforeDanger()
        val safe = pressBer("HP 위험") && reachedSafe()
        if (safe) leaveTownCombat { pressBer("마을 안 컴뱃존") }
        DLog.i(if (safe) "  귀환 주문서로 안전존" else "  귀환 주문서로 안전존이 안 됨 (${CaptureService.reading?.text()})")
        if (!safe && p.isOn(Spot.TELE) && CaptureService.reading?.zone != Zone.SAFE) press(Spot.TELE, 300)
        tabReset()
        if (invOpen) closeInv()
    }

    /** 사냥터 → 말하는 두루마리 → 화살 사는 마을 (안전존 확인). [urgent] = HP 위험 → 귀환 주문서 먼저 */
    private suspend fun goTown(urgent: Boolean = false) {
        goingHome { goTownBody(urgent) }
    }

    private suspend fun goTownBody(urgent: Boolean) {
        atOren = false
        if (urgent) homeFirst()
        // ATS는 두루마리로 이동하면 저절로 꺼짐 (Doo 12/29)
        repeat(3) { n ->
            setStatus("말하는 두루마리 → 화살 사는 마을 (${n + 1}/3)")
            // 목록에 마을 줄이 보일 때까지(최대 3번) → 이미지로 누름. 이미지를 못 찾으면 마커 위치(예전과 같음)
            val from = placeNow()
            val listed = openTalk("TALK_TOWN")
            // 이미 오렌(귀환 주문서로 막 옴 등)인데 목록이 안 떴으면 이동했는지 알 수 없음 → 텔레포터 자리로 치지 않고 다시. 마지막 번만 예전처럼 마커 자리로
            if (!listed && n < 2 && (from == Place.OREN || (from == null && CaptureService.reading?.zone == Zone.SAFE))) {
                DLog.i("  마을 안인데 두루마리 목록이 안 뜸 → 다시"); closeWindows(); return@repeat
            }
            click(Spot.TALK_TOWN, if (listed) 1500 else 0, 300)
            if (arriveTown(Place.OREN, from)) { atOren = true; return }
            DLog.i("  마을로 못 감 (${CaptureService.reading?.text()})"); DLog.shot("town_fail")
            closeWindows()
            // 사냥터에 남아 있으면 베르로 먼저 빠져나온 뒤 다시 (Doo 12/24)
            val zone = CaptureService.reading?.zone
            if ((n == 0 || zone == Zone.NORMAL) && zone != Zone.SAFE) {
                setStatus("마을로 못 감 → 베르로 귀환")
                if (pressBer("마을로 못 감")) {
                    val safe = waitFor(6000) { it.zone == Zone.SAFE }
                    if (safe) leaveTownCombat { pressBer("마을 안 컴뱃존") }
                    DLog.i(if (safe) "  베르로 안전존" else "  베르로도 안전존이 안 됨")
                }
                tabReset()
            }
        }
        EventLog.add(svc, EventLog.Kind.FAIL, "말하는 두루마리로 마을 이동 실패")
        throw Stop("말하는 두루마리로 마을에 못 갔어요. [위치] › 여관 가기 › '오렌' 마커를 말하는 두루마리 목록의 마을 줄에 맞춰 주세요")
    }

    // ---------- 이동 ----------
    private suspend fun teleport() {
        icons = emptyList()   // 지난번 이동 때 기억한 것은 쓰지 않음
        var noList = 0
        var bought = false
        repeat(4) {
            setStatus("${turn + 1}사이클 · 축순 이동")
            noteIcons()
            press(Spot.TELEPORT, 400)
            val top = bookmarkTop(3000)
            val listed = top && click(Spot.BOOKMARK, 1500, 300, fallback = false, double = true)
            if (!listed) {
                noList++
                // 축순을 눌러도 기억 목록이 2번 안 뜸 → 축순이 없는 것 → 구매 (한 번만)
                if (noList >= 2 && p.buyOn(Stock.TELE) && !bought) {
                    closeWindows()
                    val have = readStock(Stock.TELE)
                    val label = buyName(Stock.TELE)
                    stockRead(label, have)
                    if (have.lo > 0) throw Stop("축순이 ${have}장 있는데 기억 목록이 안 열려요. 플로팅 바 [키설정]의 축순 칸(${p.placeText(Spot.TELEPORT)})·기억 목록 첫 줄을 확인해 주세요")
                    if (!have.empty) throw Stop("축순 기억 목록이 안 열리고 축순 개수도 못 읽었어요. 플로팅 바 [키설정]의 축순 칸(${p.placeText(Spot.TELEPORT)})를 확인해 주세요")
                    bought = true
                    if (p.teleWare) {
                        val pick = telePick(have, p.stKeep(Stock.TELE))
                        if (!wareAllowed(pick)) stopWareTele()
                        goTown()
                        withdraw(listOf(pick))
                        atOren = false
                        if (!pick.increased) stopWareTele()
                    } else {
                        stopIfBoughtEmpty(label)
                        if (skipUnclearStock(label, have)) return@repeat
                        DLog.i("  축순 기억 목록이 2번 안 열림 + 개수 $have → 구매")
                        buyScrollsOrStop(0, p.stKeep(Stock.TELE), must = true)
                    }
                    return@repeat
                }
                if (top && (bought || !p.buyOn(Stock.TELE))) { svc.doubleTapSpot(Spot.BOOKMARK); pause(300) } else return@repeat
            }
            // 노멀존은 바로 진행: 포탈 앞엔 적이 기다리고, 이전 화면이 남아 있어도 이름표가 또렷해야(흐리면 두 장에서 보여야) 누름 (예전: 0.4초 확인 + 0.15초)
            CaptureService.fastUntil = realNow() + 20_000   // 도착부터 입장까지는 화면을 자주 읽음
            if (waitFor(10_000, 150) { CaptureService.wantAt = realNow(); it.zone == Zone.NORMAL || it.zone == Zone.COMBAT }) {
                portalClock.arrived(now())
                if (CaptureService.reading?.zone == Zone.COMBAT) pause(400)
                return
            }
        }
        throw Stop("축순 이동이 안 돼요. 축순 버튼·기억 목록 첫 줄(사냥터 이름, 다르면 [위치] › 📷 등록)을 확인해 주세요")
    }

    // ---------- 축순 구매 (트리아 중앙 시장 → 상점 검색 → 가장 싼 축순 → 개인 상점에서 구매) ----------
    /** 이미지가 나올 때까지 기다렸다가 누름 */
    override suspend fun tapTpl(name: String, timeout: Long, after: Long, double: Boolean): Boolean {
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

    /** 화면 키보드 대신 입력칸에 바로 글자를 넣고 보냄 */
    private suspend fun typeText(text: String): Boolean = typing {
        val end = now() + 3000
        while (svc.editField() == null) { if (now() > end) { DLog.i("  입력칸이 안 열림"); return@typing false }; pause(150) }
        pause(200)
        if (!svc.inputText(text)) return@typing false
        pause(300)   // 글자가 입력칸에 반영되는 시간 (확인 기준 없음)
        svc.submitText()
        keyboardGone()
        true
    }

    override suspend fun closeWindows() {
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400); svc.tap(it.x, it.y); pause(400) }
        tabReset()
    }

    /** 축순 [want]개 한 번 사 보기: 두루마리 → 트리아 시장 검색 → 가장 싼 상점 → 개수·합계가 맞을 때만 Buy */
    private suspend fun buyScrolls(want: Int, tries: QtyTry): Bought {
        val row = openScrollShop() ?: return Bought.RETRY
        setStatus("축순 구매 · ${want}개 입력")
        return buyMarketRow(row, want, tries)
    }

    /** 가장 싼 축순을 파는 개인 상점을 열고 축순 줄을 찾음. 안 되면 null */
    private suspend fun openScrollShop(): Hit? {
        setStatus("축순 구매 · 말하는 두루마리 → 트리아 중앙 시장")
        val from = placeNow()
        if (!openTalk("TALK_TRIA") || !tapTpl("TALK_TRIA", 1500, 300)) return null
        // 다른 마을에 그대로면 상점 검색 자리를 누르지 않음 (캐릭터가 엉뚱한 데로 걸어감)
        if (!arriveTown(Place.TRIA, from) && elsewhere(Place.TRIA)) { DLog.shot("tria_fail"); closeWindows(); return null }
        setStatus("축순 구매 · 상점 검색 열기")
        var opened = false
        repeat(3) {
            if (opened) return@repeat
            svc.tapSpot(Spot.SHOP_NPC)
            opened = waitTpl("SHOP_SEARCH", 3000)
        }
        if (!opened) { DLog.i("  상점 검색 창이 안 열림 (위치 › 여관 가기 › '상점검색' 마커 확인)"); DLog.shot("buy_nosearch"); return null }
        setStatus("축순 구매 · '순간이동' 검색")
        if (!tapTpl("SHOP_SEARCH", 2000, 500)) return null
        if (!typeText("순간이동")) return null
        if (!tapTpl("SUG_SCROLL", 4000, 900)) return null
        setStatus("축순 구매 · 축복만 보기")
        // '축복전체 ▾' 는 한 번 눌러서는 목록이 안 펼쳐질 때가 있음 → 펼쳐질 때까지 최대 3번
        var opened2 = false
        repeat(3) {
            if (opened2) return@repeat
            if (!tapTpl("FILT_BLESS", 3000, 300)) return null
            opened2 = waitTpl("FILT_OPT", 1500)
        }
        if (!opened2) { DLog.i("  '축복' 목록이 안 펼쳐짐"); DLog.shot("buy_nofilter"); return null }
        if (!tapTpl("FILT_OPT", 2000, 1200)) return null
        setStatus("축순 구매 · 가장 싼 축순 더블클릭 → 이동")
        // 맨 위(가장 싼) 축순 줄을 더블클릭 2번 → '이동하시겠습니까? (y/n)' → Yes
        var asked = false
        repeat(2) {
            if (asked) return@repeat
            val row = waitHit("RES_ROW", 2500)
            if (row == null) { DLog.i("  검색 결과에 축순 줄이 없음 · 최고 ${Vision.last["RES_ROW"]}"); return@repeat }
            svc.doubleTap(row.x, row.y); pause(350)
            svc.doubleTap(row.x, row.y)
            asked = waitTpl("YES_NO", 3000)
        }
        if (!asked) { DLog.i("  '이동하시겠습니까' 가 안 뜸"); DLog.shot("buy_noyes"); return null }
        if (!tapTpl("YES_NO", 2000, 500)) return null
        if (!waitTpl("BUY_BTN", 10_000)) { DLog.i("  상점 창이 안 열림"); DLog.shot("buy_noshop"); return null }
        waitTpl("SHOP_ROW", 2000)   // 목록 줄이 그려질 때까지 (예전 0.6초 고정)
        // 판매자 상점에서 축순이 어디 있는지 모르므로 이미지로 찾음 (없으면 목록을 넘기며 찾기)
        return findScrollInShop() ?: run { DLog.i("  상점에서 축순 모양 물건을 못 찾음 → 안 삼"); DLog.shot("buy_norow"); null }
    }

    /** 상점 창에서 축순 줄 찾기: 줄(그림+이름) 일치 + 축순 그림 한 번 더 확인. 안 보이면 목록을 위로 넘김 */
    private suspend fun findScrollInShop(): Hit? {
        repeat(8) { n ->
            val rows = withContext(Dispatchers.Default) { Vision.findAll(svc, "SHOP_ROW") }
            val icons = withContext(Dispatchers.Default) { Vision.findAll(svc, "SCROLL_ICON") }
            for (r in rows) {
                // 같은 줄(세로 위치)에 축순 그림이 있어야 인정
                val ok = icons.any { abs(it.y - (r.top + r.h / 2)) < r.h && it.x < r.left + r.w / 3 }
                DLog.i("  상점 축순 줄 후보 %.2f (그림 확인 %s)".format(r.score, if (ok) "✓" else "✗"))
                // 개수 칸(이름 두 줄 아래)이 목록 끝에 잘리면 더 넘김
                if (ok && Vision.toCanon(r.left, r.top + r.h * 58f / 30f).second <= BIUS_QTY_MAX_Y) return r
            }
            if (n == 7) return null
            setStatus("축순 구매 · 상점 목록 넘겨서 찾는 중 (${n + 1})")
            val (x1, y1) = Vision.toDev(640f, 520f); val (x2, y2) = Vision.toDev(640f, 160f)
            svc.swipeHold(x1, y1, x2, y2, 600, 700)   // 멈춘 뒤 손을 뗌 → 관성으로 지나치지 않음 (Doo 12/24)
            pause(1500)   // [시간 필요] 끄는 0.6초 + 멈춰 있는 0.7초 + 손 떼기
            waitStill("SHOP_ROW")
        }
        return null
    }

    /** 축순 [need]개 사기. 3번 해도 안 되면: 축순이 없을 때([must])만 말하는 섬 여관으로 가서 멈추고, 남아 있으면 그대로 계속 */
    private suspend fun buyScrollsOrStop(have: Int?, need: Int, must: Boolean) {
        val place = p.stTab(Stock.TELE) to p.stSlot(Stock.TELE)
        val ok = buyUntilKept("축순", have, need.coerceIn(1, 9999), p.stKeep(Stock.TELE),
            { readStock(Stock.TELE) }, place) { n, t -> buyScrolls(n, t) }
        if (ok || !must) { closeWindows(); return }
        setStatus("축순 구매 실패 → 말하는 섬 여관으로 이동")
        val from = placeNow()
        if (openTalk("TALK_INN") && click(Spot.TALK_INN, 1500, 300, fallback = false)) arriveTown(Place.TALK, from)
        throw Stop("🛒 축순 구매에 실패해서 말하는 섬 여관으로 이동하고 멈췄어요. 아데나·시장 화면을 확인해 주세요", fatal = true)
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
            var arrived = false
            if (find("ORA_NPC") == null) {
                setStatus("${turn + 1}사이클 · PC방 · 말하는 두루마리 → 말하는 섬 여관")
                val from = placeNow()
                if (!openTalk("TALK_INN") || !click(Spot.TALK_INN, 1500, 300, fallback = false)) { closeWindows(); return@repeat }
                arrived = arriveTown(Place.TALK, from)
            }
            // 오라클 누르기 → '오라클:' 대화창
            setStatus("${turn + 1}사이클 · PC방 · 오라클 대화")
            openOracle(arrived)?.let { why = it; closeWindows(); return@repeat }
            // ATS 가능 사냥터 (노란 글씨) 줄
            val name = place.tpl
            setStatus("${turn + 1}사이클 · PC방 · $dName")
            var opt: Hit? = null
            val oEnd = now() + 2500
            while (opt == null && now() < oEnd) {
                val hits = withContext(Dispatchers.Default) { Vision.findAll(svc, name) }
                opt = hits.firstOrNull { Vision.isYellow(it) } ?: hits.firstOrNull()
                if (opt == null) pause(200)
            }
            if (opt == null) { DLog.i("  오라클 목록에서 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("notfound_$name"); why = "오라클 목록에 '$dName' 줄이 안 보임"; closeWindows(); return@repeat }
            val pcOnly = PcOnly(pcOnlyTops())
            svc.tap(opt.x, opt.y)
            // 이동 기다림 (여관 앞을 벗어남). 층 선택 창이 나오면 고른 층을, '발을 내딛는다'가 나오면 그것을 누름
            var end = now() + 10_000
            var floorTaps = 0
            while (now() < end) {
                if (pcOnly.isNew(pcOnlyTops())) stopPcOnly(dName)
                if (read().zone != Zone.SAFE) break
                if (floorTaps < 3 && find("ORA_FLOOR_ASK") != null) {
                    if (place.floor == 0) {
                        // 층이 있는 줄 몰랐던 사냥터 → 아무 층이나 누르지 않고 화면을 남기고 멈춤
                        DLog.i("  '$dName' 다음에 층 선택 창이 나옴 — 앱이 모르는 창"); DLog.shot("pc_floor_$name")
                        closeWindows()
                        throw Stop("PC방 '$dName'은 층을 고르는 창이 한 번 더 나와서 멈췄어요. 그 창을 캡처해서 보내 주세요", fatal = true)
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
                // 이미 네 줄이 모두 같은 안내면 새 줄을 구별할 수 없음
                val floorOpen = find("ORA_FLOOR_ASK") != null
                val oracleOpen = !floorOpen && find("ORA_TITLE") != null
                if (!floorOpen && !oracleOpen && PcOnly.atBottom(pcOnlyTops())) stopPcOnly(dName)
                // 어느 창에서 막혔는지 남김
                why = when {
                    floorOpen -> "층 선택 창에서 ${place.floor}층으로 못 넘어감"
                    oracleOpen -> "'$dName'을 누른 뒤 오라클 창이 그대로 있음"
                    else -> "'$dName'을 눌렀지만 이동하지 않음"
                }
                DLog.i("  PC방 이동 실패: $why"); DLog.shot("pc_stuck_$name")
                closeWindows(); return@repeat
            }
            arrive(4000) { it.zone != Zone.SAFE }   // 내린 자리 화면이 자리 잡을 때까지 (예전 1.2초 고정)
            if (enteredByAts()) return true
            if (waitFor(6000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) return true
            return false   // 노멀존 등에 내림 → 귀환 후 PC방 이동 재시도
        }
        throw Stop("PC방 오라클로 이동이 안 돼요${if (why.isEmpty()) "" else " ($why)"}. " +
            if (why.startsWith("오라클을 못 찾")) "말하는 섬 여관에 도착한 자리에서 [위치] › 입장·사냥의 '오라클' 마커를 맞춰 주세요"
            else "여관 앞 오라클이 보이는지, PC방 혜택이 켜져 있는지 확인해 주세요")
    }

    /**
     * 오라클을 눌러 '오라클:' 대화창 열기. 열렸으면 null, 아니면 막힌 까닭.
     * 이름표를 못 찾으면 [위치] 마커 자리를 한 번 누름 — 말하는 두루마리로 막 내렸을 때([arrived])만.
     * 다른 자리에 서 있거나 이미 오라클 쪽으로 걸어갔으면 마커 자리가 오라클이 아님. [look] = 이미지 찾기 (시험에서 바꿔 넣음)
     */
    internal suspend fun openOracle(arrived: Boolean, look: suspend (String, Long) -> Hit? = { n, ms -> waitHit(n, ms) }): String? {
        var byMarker = false
        for (i in 0 until 3) {
            val npc = look("ORA_NPC", 3000)
            if (npc != null) svc.tap(npc.x, npc.y)
            else {
                DLog.i("  오라클 못 찾음 · 최고 ${Vision.last["ORA_NPC"]}"); DLog.shot("notfound_ORA_NPC")
                if (!arrived || i > 0) return if (byMarker) "오라클을 못 찾아 마커 위치를 눌렀지만 대화창이 안 열림" else "오라클을 못 찾음"
                setStatus("$status (이미지 못 찾음 → 마커 위치)")
                byMarker = true
                svc.tapSpot(Spot.ORACLE)
            }
            if (look("ORA_TITLE", 2500) != null) { if (byMarker) DLog.i("  오라클 대화창 열림 (마커 위치)"); return null }
        }
        return "오라클 대화창이 안 열림"
    }

    // ---------- 입장 ----------
    private suspend fun enter() {
        // 대기 PK가 포탈 앞을 지킬 수 있어서 최대한 빠르게: 한 번 해 보고 안 되면 바로 귀환 (EntryFail)
        repeat(1) {
            // 남은시간 글자는 ATS 아이콘이 켜져 있을 때만 믿음 (축순 이동 중 화면에서 잘못 잡힌 적 있음)
            // 존 글자는 화질이 나쁘면 잘못 읽힐 수 있음 → 두 번 연속 같아야 '이미 사냥터 안'으로 봄
            read().let { a -> if (a.zone == Zone.COMBAT || (a.ats && a.atsTime)) { pause(300); read().let { b ->
                if (b.zone == Zone.COMBAT || (b.ats && b.atsTime)) { DLog.i("  이미 사냥터 안 (${b.text()}) → 입장 건너뜀"); return } } } }
            pickWhy = null
            if (!openPortal()) return@repeat
            normalStay.reset()
            val dg = p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)
            setStatus("${turn + 1}사이클 · ${Prefs.PORTAL_DUNGEONS[dg]} 선택")
            if (if (dg <= 1) pickOption(dg == 1) else pickShadow(dg - 2)) {
                // 선택지를 누른 게 씹혔으면(다음 글이 안 나오고 목록이 그대로) 바로 한 번 더 — 예전엔 5초 기다린 뒤 마커 자리를 누름
                if (dg <= 1 && !waitImage("OPT_STEP", 1000) && seen(if (dg == 1) "OPT_ABYSS" else "OPT_LAND")) { DLog.i("  선택지 창이 그대로 → 다시 고름"); pickOption(dg == 1) }
                if (dg >= 2 && !waitImage("OPT_STEP", 1000) && seen("SHADOW_HDR")) {
                    DLog.i("  그림자 신전 목록이 그대로 → 다시 고름")
                    if (!pickShadow(dg - 2, scroll = false)) return@repeat
                }
                setStatus("${turn + 1}사이클 · 발을 내딛는다")
                click(Spot.OPT_STEP, if (dg >= 2) 1500 else 4000, 0)
                portalClock.text(now())?.let { DLog.i("  $it") }
                // ATS 시작 버튼을 눌러서 'ATS 남은시간' 글자가 뜨면 ATS 사냥터에 들어온 것 (대기 PK 때문에 최대한 빨리)
                confirmStep(450)
                if (enteredByAts()) return
                if (waitFor(5000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) { pause(300); return }
            }
        }
        throw EntryFail(pickWhy ?: "공간의 일그러짐 대화가 안 열리거나, 오늘 이용 시간이 끝났을 수 있어요")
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

    /**
     * 공간의 일그러짐 열기 — 포탈 앞엔 적이 늘 기다리니 오래 머물지 않음 (Doo):
     *  1) 이름표로 포탈 자리를 잡고, 몬스터·캐릭터에 가린 곳(어두움·진한 색, 두 장이면 움직임도)을 뺀 뒤
     *     눌리는 네모의 비어 있는 모서리를 먼저 고르고, 다 막혔으면 가림·끝에서 가장 먼 점을 고름 (Vision.portalPick)
     *  2) 이름표가 또렷하면 한 장만 보고 바로 누름. 흐리면 두 장 이상 보고 누름 (portalTapNow)
     *  3) 0.7초 안에 대화창 제목이 안 뜨면 그 자리는 빼고 다른 자리를 누름 (최대 3번, 약 4초)
     *  4) 그래도 안 되면 false → 바로 귀환 → 축순으로 다시 (최대 3번, run() 의 EntryFail)
     */
    private suspend fun openPortal(): Boolean {
        if (seen("PORTAL_TITLE")) return true
        setStatus("${turn + 1}사이클 · 공간의 일그러짐 찾는 중")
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

    /** [clear] = 이름표 글자가 또렷함 (흐리게 비교해서 겨우 찾은 게 아님) */
    private class PFrame(val img: org.opencv.core.Mat, val lbl: Pair<Float, Float>, val clear: Boolean)
    private var portalLabelSeen = false
    private val portalClock = PortalClock()

    /** 새 화면 한 장 + 그 화면의 이름표 (기준 좌표). 이름표가 없으면 null. [useNow] = 새 화면을 기다리지 않고 지금 있는 화면부터 */
    private suspend fun portalFrame(minGap: Long, useNow: Boolean = false): PFrame? {
        val s0 = if (useNow) -1L else CaptureService.seq; val t0 = now()
        CaptureService.wantAt = realNow()
        while (now() - t0 < 600 && (CaptureService.seq == s0 || now() - t0 < minGap)) pause(30)
        return withContext(Dispatchers.Default) {
            val sharp = Vision.portalLabels(svc).firstOrNull()
            val l = sharp ?: Vision.wideLabels(svc).firstOrNull() ?: return@withContext null
            val lc = Vision.toCanon(l.left, l.top)
            val img = Vision.colorCanon(svc) ?: return@withContext null
            PFrame(img, lc, sharp != null && sharp.score >= PORTAL_CLEAR_LABEL)
        }
    }

    /** 가린 곳을 뺀 자리를 골라 누름 (이름표가 또렷하면 화면 한 장, 흐리면 두세 장) → 대화창 확인. 최대 3번 누름, 약 4초 */
    private suspend fun tapPortal(): Boolean {
        portalLabelSeen = false
        val t0 = now(); val end = t0 + 4000
        val missed = ArrayList<Pair<Float, Float>>()   // 눌렀는데 안 열린 자리 (이름표 기준)
        var taps = 0; var misses = 0; var okBefore = false; var first = true
        var prev: PFrame? = null
        var lastBlob: Hit? = null; var blobTaps = 0
        var lastBlobSeq = CaptureService.seq
        try {
            while (now() < end && taps < 3) {
                val f = portalFrame(if (prev == null) 0 else 150, useNow = first); first = false
                // 대화창이 늦게 떴으면 또 누르지 않음
                if (taps > 0 && seen("PORTAL_TITLE")) { f?.img?.release(); portalClock.opened(now()); DLog.i("  일그러짐 대화창이 늦게 열림"); return true }
                if (f == null) {
                    prev?.img?.release(); prev = null; okBefore = false
                    // 도착 직후엔 이전 화면·이름표 없는 화면이 잠깐 올 수 있음 → 1.5초는 더 봄
                    // 이름표가 흐려 안 읽혀도 커다란 보라색 일그러짐이 두 화면 이어서 같은 자리면 바로 누름 (예전: 1.5초 넘게 이름표를 찾은 뒤에야 색으로 찾음)
                    val blobSeq = CaptureService.seq
                    val b = withContext(Dispatchers.Default) { Vision.portalBlobs(svc, true) }.firstOrNull { !onScreenIcon(it) && portalBlobBig(it.score, Vision.scale) }
                    val pb = lastBlob
                    val fresh = blobSeq != lastBlobSeq
                    lastBlob = b; lastBlobSeq = CaptureService.seq
                    if (fresh && b != null && pb != null && portalBlobSame(pb, b, Vision.scale)) {
                        val (ox, oy) = PORTAL_BLOB_OFF[blobTaps % PORTAL_BLOB_OFF.size]
                        val x = b.x + ox * Vision.scale; val y = b.y + oy * Vision.scale
                        blobTaps++; taps++; portalLabelSeen = true; portalClock.tapped(now())
                        DLog.i("  이름표 없이 보라색으로 누름 ${blobTaps}번째 (%.0f,%.0f · 넓이 %.0f)".format(x, y, b.score))
                        svc.tap(x, y)
                        if (waitImage("PORTAL_TITLE", PORTAL_OPEN_MS)) { portalClock.opened(now()); DLog.i("  일그러짐 대화창 열림 (보라색)"); return true }
                        lastBlob = null
                        continue
                    }
                    if (++misses >= 3 && now() - t0 > 1500) { DLog.i("  이름표 못 찾음 (${Vision.last["LABEL"]})"); break }
                    continue
                }
                lastBlob = null
                portalLabelSeen = true
                val p0 = prev; prev = f
                if (p0 == null && !f.clear) continue
                val pk = withContext(Dispatchers.Default) {
                    // 안 열린 자리를 빼고, 남는 데가 없으면 그냥 가장 나은 자리
                    val other = if (missed.isEmpty()) null else Vision.portalPick(svc, p0?.img, p0?.lbl, f.img, f.lbl, missed)?.takeIf { it.free >= Vision.PT_MIN_FREE }
                    other ?: Vision.portalPick(svc, p0?.img, p0?.lbl, f.img, f.lbl, tried = missed)
                }
                p0?.img?.release()
                DLog.i("  누를 자리 ${Vision.last["PICK"]}")
                if (pk == null || pk.free < Vision.PT_MIN_FREE) {
                    okBefore = false
                    setStatus("${turn + 1}사이클 · 일그러짐 다시 찾는 중")
                    continue
                }
                // 이름표가 또렷하면 바로. 흐리면 좁은 자리는 바로 앞 화면에서도 비어 있었어야 누름
                if (!portalTapNow(pk.free, pk.vis, Vision.PT_MIN_FREE, okBefore, f.clear)) { okBefore = true; continue }
                taps++; portalClock.tapped(now())
                DLog.i("  일그러짐 누름 ${taps}번째 (%.0f,%.0f · 여유 %.0f · 보임 %.0f%%)".format(pk.x, pk.y, pk.free, pk.vis * 100))
                svc.tap(pk.x, pk.y)
                if (waitImage("PORTAL_TITLE", PORTAL_OPEN_MS)) { portalClock.opened(now()); DLog.i("  일그러짐 대화창 열림 (${taps}번째)"); return true }
                missed += pk.cx - f.lbl.first to pk.cy - f.lbl.second
                if (taps == 1) setStatus("${turn + 1}사이클 · 다시 누르는 중")
                // 캐릭터가 움직였을 수 있음 → 처음부터 두 장 다시
                prev?.img?.release(); prev = null; okBefore = false
            }
        } finally { prev?.img?.release() }
        return false
    }

    /** 접는 폰: 출발 전 마을 화면에도 있던 보라색 (화면 위에 떠 있는 퍼플 공유 아이콘 등). 포탈이 아니므로 후보에서 뺌 */
    private var icons: List<Hit> = emptyList()
    private suspend fun noteIcons() {
        if (Vision.fold && CaptureService.reading?.zone == Zone.SAFE) icons = withContext(Dispatchers.Default) { Vision.portalBlobs(svc, wide = true) }
    }
    private fun onScreenIcon(b: Hit) = icons.any { sameIcon(it, b) }

    /** 화면 3장에서 일그러짐 후보: 보라 소용돌이 덩어리 (+ 근처에 일그러짐 이미지가 맞으면 가산점). 확실한 것만 점수순 */
    private suspend fun scanPortal(wide: Boolean = false): List<Hit> {
        data class C(var x: Float, var y: Float, var sum: Double, var n: Int)
        val list = ArrayList<C>()
        val scr = Util.screenSize(svc)
        val near = scr.x * 0.035f
        repeat(3) { frame ->
            val hits = withContext(Dispatchers.Default) {
                // 1순위: 이름표 '공간의 일그러짐' 글자 (밤에도 보임) → 그 아래 몸통
                val labels = if (wide) Vision.wideLabels(svc) else Vision.portalLabels(svc)
                if (labels.isNotEmpty()) {
                    DLog.i("    이름표=${Vision.last["LABEL"]}")
                    return@withContext labels.map { Hit(it.x, it.y, 2.0 + it.score) }
                }
                val all = Vision.portalBlobs(svc, wide)
                val blobs = all.filter { b -> !onScreenIcon(b) }
                if (blobs.size < all.size) DLog.i("    출발 전에도 같은 자리에 있던 보라색 ${all.size - blobs.size}개는 뺌")
                val tpl = Vision.findAll(svc, "PORTAL", if (wide) 0.5 else 0.6) + Vision.findAll(svc, "PORTAL2", if (wide) 0.5 else 0.6)
                DLog.i("    보라=${blobs.joinToString(" ") { "%.0f@(%.0f,%.0f)".format(it.score, it.x, it.y) }} 이미지=${tpl.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }}")
                // 보라 덩어리 점수 = 넓이/1000 (+ 근처 이미지 점수), 이미지만 0.72 이상이면 그것도 후보
                blobs.map { b ->
                    val t = tpl.filter { kotlin.math.abs(it.x - b.x) < near * 2 && kotlin.math.abs(it.y - b.y) < near * 2 }.maxOfOrNull { it.score } ?: 0.0
                    Hit(b.x, b.y, b.score / 1000.0 + t)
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
        return list.filter { it.n >= 2 }.sortedByDescending { it.sum }.map { Hit(it.x, it.y, it.sum / it.n) }
    }

    /**
     * 공간의 일그러짐 선택지 고르기. 같은 글자가 여러 줄이라
     *  - 심연: '…땅:심연' 줄
     *  - 땅: '…땅' 줄 중 노란 줄(고를 수 있는 줄) — 흰 줄과 심연 줄은 제외
     * 4초 안에 못 찾으면 false
     */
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
                return true
            }
            pause(80)
        }
        DLog.shot("option_fail")
        return false
    }

    // ---------- 사냥 ----------
    internal suspend fun ensureAts() {
        if (read().ats) return
        // 던전(컴뱃존)에 들어온 게 확인됐는데 2번 눌러도 안 켜지면 ATS 시간이 끝난 것 → 말하는 섬 여관에서 멈춤 (Doo 12/23)
        val inside = waitFor(2000) { it.zone == Zone.COMBAT }
        for (n in 1..(if (inside) 2 else 3)) {
            if (read().ats) return
            setStatus("${turn + 1}사이클 · ATS 켜기 $n")
            press(Spot.ATS, 300)
            if (waitFor(5000) { it.ats }) return
        }
        if (inside) { atsOffToInn("던전 안에서 ATS를 2번 눌러도 안 켜짐 → 시간이 끝난 것으로 봄", "ATS 시간이 끝나서 멈췄어요"); return }
        throw Stop("ATS가 켜지지 않아요. ATS 버튼, 남은 ATS 시간을 확인해 주세요")
    }

    /**
     * ATS가 돌아가는 게 확인되면 바로 텔레포트 2번 (반드시).
     * 순간이동 주문서 개수와 화면이 바뀌었는지로 확인 → 둘 다 그대로일 때만 다시 누름 (한 번에 최대 4번).
     */
    private suspend fun teleTwiceAfterAts() {
        if (p.key(Spot.TELE) == Key.NONE) { DLog.i("  텔레포트 키 '안 씀' → ATS 직후 텔포 2번 못 함"); EventLog.add(svc, EventLog.Kind.FAIL, "ATS 직후 텔레포트 2번: 텔레포트 키가 '안 씀'이에요"); return }
        waitFor(3000) { it.ats && (it.atsTime || it.zone == Zone.COMBAT) }
        // 누르는 칸과 개수를 세는 칸이 같을 때만 개수로 확인 (다르면 화면이 바뀌었는지로만)
        val slot = p.stSlot(Stock.TP); val tab = p.tab(Spot.TELE)
        val counted = !p.tpMagic && p.stTab(Stock.TP) == tab && p.key(Spot.TELE).slot == slot
        openTab(tab); if (tab != 1) pause(300)
        var before = if (counted) readSlotOnce(slot).exact else null
        for (n in 1..2) {
            setStatus("${turn + 1}사이클 · ATS 확인 → 텔레포트 $n/2")
            var res = Tele.RETRY
            for (t in 1..4) {
                val (r, cnt) = teleOnce(slot, before, counted) { press(Spot.TELE, 900, stay = true) }
                res = r; if (counted) before = cnt ?: before
                if (r != Tele.RETRY) break   // 확인이 안 되면 누른 것으로 봄 (또 누르면 주문서만 씀)
                DLog.i("  텔포 $n/2: 주문서도 화면도 그대로 → 다시 ($t/4)")
            }
            debugTeleEnd()
            DLog.i("  ATS 직후 텔포 $n/2 ${when (res) { Tele.OK -> "✓"; Tele.UNKNOWN -> "누름 (확인은 못 함)"; Tele.RETRY -> "실패" }}")
            if (res == Tele.RETRY) EventLog.add(svc, EventLog.Kind.FAIL, "ATS 직후 텔레포트 $n/2 안 됨 (순간이동 주문서 개수도 화면도 그대로)")
        }
        tabReset()
    }

    private enum class DebuffResult { NONE, CONTINUE, BACK }

    private fun checkComboKeys(pr: Prefs) {
        val missing = pr.comboMissing()
        if (missing.isNotEmpty())
            throw Stop("자동 조합에 필요한 ${missing.joinToString("·")} 키가 없어요. 퍼플 버튼에서 정해 주세요.", fatal = true)
    }

    /** 사냥터에서 키가 없어진 걸 알았을 때: 멈추면 위험하니 자동 조합만 끄고 원래 설정으로 이어서 사냥 */
    private fun dropComboWithoutKeys(pr: Prefs) {
        if (!pr.comboOn) return
        val missing = pr.comboMissing()
        if (missing.isEmpty()) return
        pr.comboOn = false
        comboNotice("${missing.joinToString("·")} 키가 없어서 자동 조합을 껐어요. 원래 소울·힐 설정대로 써요.")
    }

    private fun comboNotice(msg: String) {
        EventLog.add(svc, EventLog.Kind.MP, msg)
        Notice.show(svc, msg, long = true)
    }

    // 사냥 도중 설정이 바뀌면 각 구간을 남기고 이번 추천은 쉬어요.
    private val comboRecords = ArrayList<ComboRun>()
    private var comboChanged = false
    private var comboOriginal: ComboCfg? = null
    private var comboArrowFirst: Int? = null
    private var comboArrowLast: Int? = null
    private var comboArrowRate: Int? = null
    private var comboArrowInterval = 0
    private var comboArrowStart = 0L
    private var comboArrowEnd = 0L

    private fun resetComboRecord() {
        comboRecords.clear()
        comboChanged = false
        comboOriginal = null
        comboArrowFirst = null
        comboArrowLast = null
        comboArrowRate = null
        comboArrowInterval = 0
        comboArrowStart = 0L
        comboArrowEnd = 0L
    }

    private fun finishComboRecord(at: Long) {
        val run = comboRecords.lastOrNull() ?: return
        try {
            EventLog.add(svc, EventLog.Kind.MP, comboRecords.joinToString(" / ") { it.summary() })
            val first = comboArrowFirst
            val last = comboArrowLast
            val rate = comboArrowRate
            if (first != null && last != null && first >= last && rate != null) {
                val sec = ((comboArrowEnd - comboArrowStart).coerceAtLeast(0L) / 1000L)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val triples = if (comboArrowInterval > 0) sec / comboArrowInterval + 1 else 0
                val expected = (rate.toLong() * sec + 999L) / 1000L + triples * 2L
                EventLog.add(svc, EventLog.Kind.MP, "화살 예상 $expected · 실제 ${first - last}")
            }
            val tip = if (comboChanged || !p.comboOn || p.comboCfg() != comboOriginal)
                ComboTip.Skip("사냥 중 설정 변경") else run.tip(at)
            val text = when (tip) {
                ComboTip.Off -> {
                    p.comboNext = -1
                    "게임 ATS의 트리플을 꺼 주세요."
                }
                ComboTip.Keep -> {
                    p.comboNext = -2
                    "게임 ATS의 트리플을 그대로 두세요."
                }
                is ComboTip.Sec -> {
                    p.comboNext = tip.sec
                    "게임 ATS의 트리플을 ${tip.sec}초로 넣어 주세요."
                }
                is ComboTip.Skip -> "이번에는 추천을 쉬어요 (${tip.why})."
            }
            EventLog.add(svc, EventLog.Kind.MP, "다음 추천 · $text")
        } finally {
            resetComboRecord()
        }
    }

    /** 시작할 때 ATS가 이미 사냥 중이었음 → 이번 사냥은 ATS 켜기·텔포 2번 건너뜀 */
    private var resumeHunt = false

    private suspend fun hunt() {
        // 위험 감시는 맨 처음부터 (ATS 켜기·경험치 읽기 중에도 귀환). 텔레포트는 사냥 준비가 끝난 뒤부터
        val pr = p
        val teleOn = pr.isOn(Spot.TELE)
        val emptyTeleport = EmptyTeleport()
        var ready = false; var lastTele = 0L; var dangers = 0
        fun onField(r: Reading) = r.zone == Zone.COMBAT || (r.ats && r.atsTime) || r.zone == Zone.UNKNOWN
        fun makeGuard(danger: DangerTele) = HuntGuard(pr.hpReturn, 2, danger, minMs = 120L) {
            ready && teleOn && it.ats && onField(it) && now() - lastTele >= 1500
        }
        startGuard(makeGuard(DangerTele.start(svc, pr))) {
            makeGuard(DangerTele.of(pr))
        }
        if (resumeHunt) { resumeHunt = false; DLog.i("  이어서 사냥 (ATS 켜짐 확인 · 텔포 2번 건너뜀)") }
        else { readReport(hunting = false); ensureAts(); readReport(hunting = false); teleTwiceAfterAts() }
        readReport(hunting = false)
        // 리포트: 사냥 시작 경험치
        huntStartAt = now()
        dropComboWithoutKeys(pr)
        val initialCombo = if (pr.comboOn) pr.comboCfg() else null
        var combo: ComboRun? = null
        var appliedCombo = initialCombo
        var firstComboReading = true
        var comboPressFailed = false
        comboOriginal = initialCombo
        if (initialCombo != null) {
            comboArrowRate = pr.comboSpeed()
            comboArrowInterval = pr.comboArrowSec()
            comboArrowFirst = arrowKnown
            comboArrowStart = huntStartAt
        }
        expStart = readExpStable()
        huntLive.base(expStart)
        DLog.i("  사냥 시작 경험치 ${expStart?.text() ?: "?"}")
        var zeroHp = 0
        var outSince = 0L; var atsOffSince = 0L
        var last: Reading? = null
        var lastMp = -1
        var lastLog = 0L
        var lastDrop = now()
        var teles = 0
        var unknownSince = 0L
        // 요정: MP 관리 · 디버프
        fun soulOn() = pr.uses(Spot.SOUL)
        fun healOn() = pr.healOn && pr.isOn(Spot.HEAL)
        val fixOn = pr.isOn(Spot.DEBUFF_FIX)
        var lastSoul = now(); var lastHeal = 0L; var souls = 0; var heals = 0
        fun originalGheal() = pr.mpCombo == 1 && pr.isOn(Spot.GHEAL) && pr.isOn(Spot.SOUL) && pr.soulOn
        var useGheal = originalGheal()
        var setHeal = useGheal || pr.isOn(Spot.HEAL)
        fun originalSoulHeal() = SoulHeal(
            (if (useGheal) pr.soulGhealSec else pr.soulHealSec) * 1000L,
            (pr.soulMinHp - 15).coerceAtLeast(10), if (useGheal) 1 else 2
        )
        var soulHeal = originalSoulHeal()
        var lastSetHeal = 0L
        fun waitingHeal() = soulHeal.waiting || combo?.waiting == true

        fun syncCombo(r: Reading) {
            if (waitingHeal()) return
            dropComboWithoutKeys(pr)
            val cfg = if (pr.comboOn) pr.comboCfg() else null
            val first = firstComboReading
            firstComboReading = false
            if (cfg == appliedCombo && (cfg == null || combo != null)) return
            val old = combo
            val changed = !first || cfg != initialCombo
            if (changed) comboChanged = true
            if (cfg == null) {
                if (old != null) {
                    lastSoul = now()
                    lastHeal = old.lastHealAt
                    useGheal = originalGheal()
                    setHeal = useGheal || pr.isOn(Spot.HEAL)
                    soulHeal = originalSoulHeal()
                }
                combo = null
                appliedCombo = null
                if (changed) comboNotice("게임 ATS의 트리플은 그대로예요. 자동 조합을 껐으니 트리플도 꺼 주세요.")
                return
            }
            val start = if (changed) now() else huntStartAt
            val end = huntStartAt + cfg.huntMs
            val active = if (changed) cfg.copy(huntMs = (end - start).coerceAtLeast(1L)) else cfg
            val previousHeal = old?.lastHealAt ?: maxOf(lastHeal, lastSetHeal)
            val previousAct = old?.lastActionAt ?: if (changed) maxOf(previousHeal, lastSoul) else previousHeal
            val next = ComboRun(active, start, maxOf(start + 1L, end), r.mp, previousHeal, previousAct)
            combo = next
            appliedCombo = cfg
            comboRecords += next
            if (changed) {
                comboNotice("게임 ATS의 트리플은 그대로예요. ${pr.comboGuide()} 이번 판은 추천을 쉬어요.")
            }
        }

        var lastFullDebuff = 0L; Debuff.reset()
        var lastArrowRead = 0L; var lowArrow = 0; var arrows = -1
        val arrowPace = ArrowPace()
        val emptyArrow = EmptyArrow()
        var arrowGap = 30_000L
        // 화살이 N초 동안 안 줄면(때릴 게 없음) 텔레포트 — 화살이 F1 탭에 있을 때만 (탭을 안 바꾸고 1초마다 읽음)
        fun idleMs() = pr.arrowIdleSec.coerceIn(0, 120) * 1000L
        fun arrowFast() = pr.stTab(Stock.ARROW) == 1 &&
            (pr.arrowMin > 0 || idleMs() > 0)
        var arrowMoveAt = now(); var idleTeles = 0
        val arrowTab1 = pr.stTab(Stock.ARROW) == 1
        var lastShot = 0L   // 화살이 실제로 줄어든 마지막 시각 (= 싸우는 중)
        // 무기 손상도: 인벤토리 키 준비 여부는 한 번만 확인
        val inventoryReady = invReady()
        fun dmgOn() = pr.dmgOn && inventoryReady
        if (pr.dmgOn && !dmgOn()) DLog.i("  무기 손상도 확인 꺼짐 — 퍼플 'Tab' 버튼을 못 찾음 (설정의 인벤토리 키 확인)")
        var lastDmg = now()
        backReason = "?"
        val ettin = EttinTele(svc, pr)
        val arrowTrack = ArrowTrack(arrowKnown, now()); var arrowDoubts = 0; var arrowSeen = false
        arrowKnown = null
        AttackNoti.reset(); ready = true
        huntReady = true
        svc.live.sync()

        // 버프 자리를 반 크기로 훑고 10초마다 원래 크기로 전부 확인
        suspend fun checkDebuff(): DebuffResult {
            if (!pr.debuffOn) return DebuffResult.NONE
            val fullDebuff = now() - lastFullDebuff >= 10_000
            val maybe = if (fullDebuff) emptySet() else withContext(Dispatchers.Default) { Debuff.likely(svc, now()) }
            if (!fullDebuff && maybe.isEmpty()) return DebuffResult.NONE
            if (fullDebuff) lastFullDebuff = now()
            val found = withContext(Dispatchers.Default) { Debuff.detectAll(svc, if (fullDebuff) null else maybe) }
            val d = found.firstOrNull() ?: return DebuffResult.NONE
            debuffs.seen(found, enteredPlace?.first ?: "이동 중", enteredPlace?.second == true)
            if (pr.debuffMode == 1 && fixOn) {
                EventLog.add(svc, EventLog.Kind.DEBUFF, "$d 걸림 → 텔레포트 → 리무브")
                if (teleOn) {
                    if (press(Spot.TELE, 300, tapped = { debuffs.tele() })) combo?.teleported()
                    lastTele = now(); lastDrop = now(); arrowMoveAt = now(); teles++
                }
                val still = Debuff.remove({ selfCast(Spot.DEBUFF_FIX, tapped = { debuffs.remove() }) }) {
                    CaptureService.wantAt = realNow(); pause(350)
                    withContext(Dispatchers.Default) { Debuff.detectAll(svc) }.also { debuffs.still(it) }.firstOrNull()
                }
                if (still == null) {
                    debuffs.gone()
                    EventLog.add(svc, EventLog.Kind.DEBUFF, "$d 풀림 → 사냥 계속")
                    lastMp = -1
                    return DebuffResult.CONTINUE
                }
                debuffs.stuck()
                EventLog.add(svc, EventLog.Kind.DEBUFF, "$still 안 풀림 → 귀환")
            } else EventLog.add(svc, EventLog.Kind.DEBUFF, "$d 걸림 → 바로 귀환" + if (pr.debuffMode == 1) " (리무브 키가 없음)" else "")
            debuffBack = true
            backReason = "디버프 $d"
            setStatus("디버프($d) → 귀환")
            return DebuffResult.BACK
        }

        while (true) try {
            pause(if (combo?.waiting == true) 100L else soulHeal.wait(now(), 500))
            readReport()
            val r0 = CaptureService.reading
            // 게임 화면을 계속 못 읽음 (세로 화면·다른 앱·퍼플 끊김) → 60초면 멈춤
            if (r0 == null || (r0.zone == Zone.UNKNOWN && !(r0.ats && r0.atsTime) && r0.hp == 0)) {
                if (unknownSince == 0L) unknownSince = now()
                else if (now() - unknownSince > 60_000) throw Stop("1분 동안 게임 화면을 못 읽었어요. 퍼플 연결·화면을 확인해 주세요")
            } else unknownSince = 0L
            val r = r0 ?: continue
            if (r === last) continue
            last = r
            if (now() - lastLog > 3000) { lastLog = now(); DLog.i("  사냥 판독 ${r.text()}") }
            if (r.hp in 4..100 && r.mp in 0..100) syncCombo(r)
            val leftText = if (combo?.leftover(now()) == true) " · MP가 남아요" else ""
            setStatus("${turn + 1}사이클 · 사냥 · MP ${r.mp}% HP ${r.hp}%${if (arrows >= 0) " · 화살 $arrows" else ""}${if (r.ats) "" else " · ATS 꺼짐"}$leftText",
                liveRow(r, (if (arrows >= 0) " 화살$arrows" else "") + leftText))

            // 커스에 걸리면 HP바가 회색이 되어 0으로 읽힐 수 있음
            if (r.hp <= 3) {
                if (onField(r) && r.zone == Zone.COMBAT) {
                    when (checkDebuff()) {
                        DebuffResult.NONE -> Unit
                        DebuffResult.CONTINUE -> continue
                        DebuffResult.BACK -> return
                    }
                }
                if (++zeroHp >= 40) throw Stop("HP를 계속 읽지 못했어요. 게임 화면을 확인해 주세요")
                continue   // 1~3%가 이어지면 HuntGuard 가 귀환
            } else zeroHp = 0

            // MP가 줄었으면 싸우는 중
            if (lastMp >= 0 && r.mp < lastMp) lastDrop = now()
            lastMp = r.mp

            // ATS 사냥터 안 = 전투존 글자 또는 ATS 남은시간 글자 (존 글자를 못 읽으면 일단 안으로 봄)
            val inAts = onField(r)
            if (inAts) outSince = 0
            else if (outSince == 0L) outSince = now()
            else if (now() - outSince > 5000) {
                if (p.troubleResume) throw Trouble("사냥터 밖으로 나왔어요 (${r.zone.label})")
                throw Stop("사냥터 밖으로 나왔어요 (${r.zone.label}). 이용 시간 종료·사망 여부를 확인해 주세요")
            }

            // ---- 귀환 조건 (귀환 후 마을 준비부터 다시) ----
            // HP 위험 → 귀환, HP·공격 알림 → 텔레포트는 여기까지 오기 전에 HuntGuard 가 함 (맨 아래 catch)
            val tpSlot = pr.key(Spot.TELE).slot?.takeIf {
                canRestockTeleport(inAts, teleOn, pr.tpMagic, pr.townOn, pr.buyOn(Stock.TP)) &&
                    pr.stTab(Stock.TP) == pr.tab(Spot.TELE) && it == pr.stSlot(Stock.TP)
            }
            if (teleportGone(emptyTeleport, r, pr.tab(Spot.TELE), tpSlot)) {
                backReason = "순간이동 주문서 0개"
                setStatus("순간이동 주문서 0개 → 귀환 후 구매")
                return
            }
            // 에틴(상대가 데려온 방해 몬스터)이 보이면 텔레포트
            val seen = ettin.check(now(), lastTele, teleOn && r.ats && inAts, now() - lastTele >= 1500)
            if (seen != null) {
                DLog.i("  텔레포트: $seen → 바로 텔포")
                EventLog.add(svc, EventLog.Kind.AVOID, "$seen → 텔레포트")
                if (press(Spot.TELE, 300)) combo?.teleported()
                lastTele = now(); lastDrop = now(); lastMp = -1; arrowMoveAt = now(); teles++
                continue
            }
            // 화살 개수: 3초마다 읽어서 2번 연속 기준 이하면 보충하러. ATS가 꺼져 보이면 화살이 주는지 보려고 늘 1초마다
            val arrowNow = arrowFast() || (arrowTab1 && !r.ats)
            if ((pr.arrowMin > 0 || arrowNow) && now() - lastArrowRead >= (if (arrowNow) 1000L else arrowGap)) {
                lastArrowRead = now()
                val raw = if (arrowTab1) readSlotOnce(pr.stSlot(Stock.ARROW)) else arrowNum(readArrow())
                val at = now()
                val checked = emptyArrow.feed(raw, at)
                val n = arrowTrack.feed(checked, pr.arrowMin, at)
                if (!arrowTab1) {
                    lastArrowRead = at
                    arrowGap = when {
                        emptyArrow.pending || checked.empty -> 3000L
                        arrowTrack.doubt -> 30_000L
                        else -> arrowPace.next(n, at, pr.arrowMin)
                    }
                }
                if (emptyArrow.pending) {
                    if (emptyArrow.started) DLog.i("  화살 칸이 비어 보여요. 8초 이상 이어지는지 확인해요")
                } else if (arrowTrack.doubt) {
                    // 갑자기 크게 바뀌었거나 못 읽음 → 귀환하지 않고 3초 뒤 다시 읽음
                    arrowDoubts++
                    if (arrowTab1 && arrowDoubts < 10) openTab(1)   // 다른 탭이 열려 있어서 다른 물건을 읽었을 수 있음
                    DLog.i("  화살 개수가 이상함: $raw (직전 ${if (arrows >= 0) arrows else "?"}) → 다시 읽기 $arrowDoubts")
                    if (!arrowNow && arrowDoubts < 10) arrowGap = 3000L
                    if (arrowDoubts == 10) EventLog.add(svc, EventLog.Kind.FAIL, "화살 숫자를 계속 못 읽음 ($raw) · 사냥은 계속", listOfNotNull(Vision.cropSlots()))
                } else arrowDoubts = 0
                arrowSeen = n != null
                if (n != null) {
                    if (combo != null && !arrowTrack.doubt) {
                        if (comboArrowFirst == null) {
                            comboArrowFirst = n
                            comboArrowStart = at
                            if (comboArrowRate == null) {
                                comboArrowRate = pr.comboSpeed()
                                comboArrowInterval = pr.comboArrowSec()
                            }
                        } else {
                            comboArrowLast = n
                            comboArrowEnd = at
                        }
                    }
                    if (arrows < 0 || n < arrows) arrowMoveAt = now()
                    if (arrows - n in 1..100) lastShot = now()   // 더 크게 주는 건 잘못 읽은 것
                    arrows = n
                    if (pr.arrowMin > 0 && n <= pr.arrowMin) {
                        if (++lowArrow >= 2) { backReason = "화살 ${n}개 (기준 ${pr.arrowMin})"; setStatus("화살 부족 → 보충"); return }
                        if (!arrowTab1) arrowGap = 3000L   // 3초 뒤 한 번 더 확인
                    } else lowArrow = 0
                }
            }
            // 화살이 N초 동안 그대로 = 쏠 몬스터가 없음 → 텔레포트
            val arrowIdle = idleMs()
            if (arrowFast() && arrowSeen && arrowIdle > 0 && teleOn && inAts &&
                r.ats && now() - arrowMoveAt >= arrowIdle && now() - lastTele >= arrowIdle) {
                if (press(Spot.TELE, 700)) combo?.teleported()
                lastTele = now(); arrowMoveAt = now(); teles++; idleTeles++
                if (idleTeles == 1 || idleTeles % 20 == 0) EventLog.add(svc, EventLog.Kind.INFO, "화살이 ${arrowIdle / 1000}초 동안 안 줄어서 텔레포트 · 이번 사냥 ${idleTeles}번")
                continue
            }
            // 무기 손상도 → 손상되면 귀환 → 마을에서 숫돌 사서 수리
            if (dmgOn() && inAts && !waitingHeal() && now() - lastDmg >= pr.dmgSec * 1000L) {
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
            // 멈춤은 시간 귀환으로 이어진 이전 사냥까지 합쳐서 먼저 확인
            val huntNow = now()
            val stopMin = pr.huntMaxMin.coerceIn(0, 600)
            if (huntStopDue(stopMin, huntCarryMs, huntStartAt, huntNow)) {
                timeStop("사냥 ${stopMin}분이 지났어요")
            }

            // 소울 뒤 힐이 끝나면 원래 귀환 단계로 돌아가서 다시 준비
            val loopMin = pr.loopMinNow
            if (pr.debugNow) {
                if (!soulOn()) check.off(Func.SOUL)
                debugSoulRead(r.mp)
            }
            if (!waitingHeal() &&
                huntLoopDue(pr.loopOnNow || pr.comboDrain, loopMin, huntStartAt, huntNow)
            ) {
                backReason = "사냥 ${loopMin}분"
                setStatus("$backReason → 귀환")
                huntLoopBack = true
                return
            }

            when (checkDebuff()) {
                DebuffResult.NONE -> Unit
                DebuffResult.CONTINUE -> continue
                DebuffResult.BACK -> return
            }

            // ---- MP 관리 ----
            //  · 소울 조합: MP ≤ 50% → 30초, MP ≥ 80% → 50초, 그 사이 → 40초마다 (HP가 넉넉할 때만)
            //      세트: 소울 1번 → N초 뒤 익힐 1번 또는 일반 힐 2번(1초 간격), 힐마다 더블 터치. 기다리는 동안에도 위의 감시는 계속
            //  · MP ≥ 80% 이고 HP < 80% → 힐 1번(더블 터치), 다음 힐까지 20초 (소울 세트의 힐과 별개)
            val activeCombo = combo
            if (activeCombo != null) {
                if (r.hp in 4..100 && r.mp in 0..100) {
                    val act = activeCombo.next(now(), r.hp, r.mp)
                    activeCombo.note()?.let { comboNotice(it) }
                    if (activeCombo.stuck) {
                        backReason = "MP·HP 부족"
                        setStatus("$backReason → 귀환")
                        return
                    }
                    when (act) {
                        ComboRun.Act.SOUL -> {
                            val soulAt = realNow()
                            if (press(Spot.SOUL, 300, soulDelayMs = activeCombo.soulDelayMs)) {
                                activeCombo.did(act, now())
                                debugSoulPressed(r.mp, soulAt)
                            } else if (!comboPressFailed) {
                                comboPressFailed = true
                                comboNotice("소울 키를 누르지 못했어요. 퍼플 버튼을 확인해 주세요.")
                            }
                            continue
                        }
                        ComboRun.Act.HEAL -> {
                            val spot = if (activeCombo.cfg.gheal) Spot.GHEAL else Spot.HEAL
                            selfCast(spot, 250, soulSet = activeCombo.setHeal)
                            activeCombo.did(act, now())
                            continue
                        }
                        ComboRun.Act.NONE -> Unit
                    }
                }
            } else if (soulHeal.waiting || !pr.comboOn) {
                val comboSec = when {
                    r.mp <= pr.soulLowMp -> pr.soulLowSec
                    r.mp >= pr.soulHighMp -> pr.soulHighSec
                    else -> pr.soulSec
                }
                if (soulHeal.take(now(), r.hp)) {
                    selfCast(if (useGheal) Spot.GHEAL else Spot.HEAL, 250, soulSet = true)
                    lastSetHeal = now()
                    continue
                } else if (soulHeal.waiting) {
                    // 남은 힐을 기다리면서 ATS도 확인해요.
                } else if (!pr.comboOn && soulOn() && r.hp >= pr.soulMinHp && now() - lastSoul >= comboSec.coerceIn(5, 600) * 1000L) {
                    val soulAt = realNow()
                    press(Spot.SOUL, 300, soulDelayMs = if (setHeal) soulHeal.delayMs else null)
                    debugSoulPressed(r.mp, soulAt)
                    if (setHeal) soulHeal.souled(now() - 300)
                    val how = if (useGheal) "${pr.soulGhealSec}초 뒤 익힐" else if (setHeal) "${pr.soulHealSec}초 뒤 힐 2번" else "힐 없음"
                    lastSoul = now(); souls++
                    if (souls == 1 || souls % 10 == 0) EventLog.add(svc, EventLog.Kind.MP, "소울 + $how (MP ${r.mp}% · HP ${r.hp}% · ${comboSec}초 간격) · 이번 사냥 ${souls}번")
                    continue
                } else if (!pr.comboOn && healOn() && pr.healNow(r.hp, r.mp, now() - lastHeal)) {
                    selfCast(Spot.HEAL); lastHeal = now(); heals++
                    if (heals == 1 || heals % 20 == 0) EventLog.add(svc, EventLog.Kind.MP, "힐 (HP ${r.hp}% · MP ${r.mp}%) · 이번 사냥 ${heals}번")
                }
            }

            // ATS 꺼짐: 싸우는 중도 아닌데 6초 넘게 꺼져 있으면 → 말하는 섬 여관 + 'ATS 시간 확인' 알림
            // (ATS 아이콘이 안 보여도 MP나 화살이 줄고 있으면 싸우는 중 — 같은 키라 함부로 누르지 않음)
            if (!r.ats && now() - lastDrop > 6000 && now() - lastShot > 6000) {
                if (atsOffSince == 0L) atsOffSince = now()
                else if (now() - atsOffSince > 6000) {
                    // 화살이 F1 탭이 아니면 여기서 3초 간격으로 두 번 읽어 비교
                    val shooting = !arrowTab1 && readArrow().exact?.let { a -> pause(3000); readArrow().exact?.let { b -> a - b in 1..100 } } == true
                    if (shooting) DLog.i("  ATS 꺼져 보이지만 화살이 줄고 있음 → 사냥 계속")
                    else if (p.troubleResume) {
                        if (!waitFor(1200) { it.ats }) throw Trouble("사냥 중 ATS가 꺼졌어요")
                    } else atsOffToInn("사냥 중 ATS가 꺼짐", "ATS가 꺼졌어요. ATS 시간을 확인해주세요")
                    // 여기까지 오면 사냥 중인 것 → 처음부터 다시 셈
                    atsOffSince = 0; lastDrop = now(); lastMp = -1
                }
            } else atsOffSince = 0
        } catch (u: Urgent) {
            // 하던 일을 그만두고 바로. 귀환은 run() 이 이어서
            if (u.home) throw u
            AttackNoti.take()
            lastTele = now()
            DLog.i("  텔레포트: ${u.why} → 바로 텔포")
            dangerSince = u.since
            try {
                svc.front.beforeDanger()
                if (press(Spot.TELE, 300, attack = u)) combo?.teleported()
            } finally {
                if (dangerSince == u.since) dangerSince = 0L
            }
            lastTele = now(); lastDrop = now(); lastMp = -1; arrowMoveAt = now(); teles++
            if (++dangers == 1 || dangers % 10 == 0) EventLog.add(svc, EventLog.Kind.HIT, "${u.why} → 텔레포트 · 이번 사냥 ${dangers}번")
            if (invOpen) closeInv()   // 손상도 확인 중이었으면 인벤토리가 열려 있음
        }
    }

    // ---------- 무기 손상도 · 숫돌 수리 (요정사냥만) ----------
    // 녹화 020707: Tab → 인벤토리(열면 맨 아래가 보임) → 오른쪽 스크롤바를 위로 끌어 맨 위 → 첫 칸(무기) 한 번 누름
    //   → 설명 '손상도: 14'. 인벤토리 자리(기준 화면): 첫 칸 (1582,72), 스크롤바 x 1862, 'Close' 왼쪽 위

    /** 수리할 손상도 (사냥 중 확인한 값, 0 = 없음) · 이번 마을에서 숫돌을 샀는지 */
    private var dmgNeed = 0
    private var whetBought = false
    /** 마지막으로 본 무기에 손상도 글자는 있었지만 숫자를 못 읽음 */
    private var dmgUnread = false

    private fun whetItem(n: Int = dmgNeed.coerceIn(1, 14)): BiusItem? =
        if (dmgNeed > 0 && !whetBought && n > 0) BiusItem(null, Goods.WHET, null, n.coerceIn(1, 14)) else null

    /** Tab 키를 정해 두었고 퍼플 화면에서 찾았는지 */
    private fun invReady(): Boolean { val k = p.key(Spot.INVEN); return k == Key.POS || (k != Key.NONE && keys.containsKey(k)) }

    /** 사냥 중 손상도를 보느라 인벤토리를 연 상태 (위험해서 중간에 끊기면 닫아야 함) */
    private var invOpen = false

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

    /** 인벤토리 닫기: Tab 한 번 (Doo 12/22). 열려 있을 때만 누름, 안 닫히면 'Close'를 누름 */
    private suspend fun closeInv() {
        if (find("INV_CLOSE") == null) { invOpen = false; return }
        press(Spot.INVEN, 300)
        val end = now() + 1200
        // 닫힌 걸 본 뒤에만 invOpen 을 끔 → 여기서 위험해 끊겨도 나중에 다시 닫음
        while (now() < end) { if (find("INV_CLOSE") == null) { invOpen = false; return }; pause(150) }
        DLog.i("  Tab으로 인벤토리가 안 닫힘 → Close 누름")
        repeat(2) { val c = find("INV_CLOSE"); if (c == null) { invOpen = false; return }; svc.tap(c.x, c.y); pause(400) }
        if (find("INV_CLOSE") == null) invOpen = false
    }

    /** 인벤토리 오른쪽 스크롤바를 끌어서 맨 위([top]) / 맨 아래로 (Doo 녹화: 스크롤바를 손가락으로 끌어 올림) */
    private suspend fun invScroll(top: Boolean) {
        if (top) {
            // 스크롤바 위쪽을 한 번 누르면 바로 맨 위로 (3120x1440 에서 2481,107).
            // 그보다 위(2483,67)는 한 줄만 올라가는 화살표 (12/23 Doo)
            val (x, y) = Vision.toDev(1860.75f, 80.25f)
            svc.tap(x, y); pause(300)
            // 거의 맨 위면 그 자리가 스크롤 손잡이라 안 움직임 (태블릿 12/23: 두 줄 모자라 무기 대신 망토를 누름)
            // → 위 화살표를 목록이 더 안 움직일 때까지 누름
            val (ax, ay) = Vision.toDev(1862f, 53f)
            var before = invGrid()
            var still = 0; var n = 0
            while (still < 2 && n < 14) {
                svc.tap(ax, ay); n++
                CaptureService.wantAt = realNow(); pause(500)
                val after = invGrid()
                if (before != null && after != null && gridDiff(before, after) < GRID_MOVED) still++ else still = 0
                before = after
            }
            DLog.i("  인벤토리 맨 위로: 화살표 ${n}번${if (still < 2) " · 맨 위인지 확인 못 함" else ""}")
            return
        }
        for ((a, b) in listOf(40f to 580f, 300f to 580f)) {
            val (x1, y1) = Vision.toDev(1862f, a); val (x2, y2) = Vision.toDev(1862f, b)
            svc.swipe(x1, y1, x2, y2, 400); pause(350)
        }
    }

    /** 인벤토리 칸 전체를 작게 줄인 그림 (목록이 움직였는지 비교용) */
    private suspend fun invGrid(): IntArray? = withContext(Dispatchers.Default) {
        CaptureService.wantAt = realNow()
        val b = Vision.crop(1549f, 44f, 1824f, 597f) ?: return@withContext null
        val w = 68; val h = 136
        IntArray(w * h) { i -> b.getPixel(i % w * b.width / w, i / w * b.height / h) }
    }

    /** 무기 칸을 마지막으로 누른 시각 */
    private var weaponTapAt = 0L
    /**
     * 무기 칸을 두 번 누를 때 최소 간격. 짧은 간격으로 두 번 누르면 더블클릭이 돼서 무기가 벗겨짐 (12/22 Doo).
     * 보통 더블클릭 기준 0.5초의 3배 — 퍼플 원격이라 누른 간격이 줄어서 전달될 수 있어 넉넉하게
     */
    private val WEAPON_GAP_MS = 1500L

    /** 무기 칸을 다시 눌러도 더블클릭이 안 될 때까지 기다림 */
    private suspend fun weaponGap() {
        while (true) {
            val left = weaponTapAt + WEAPON_GAP_MS - realNow()
            if (weaponTapAt == 0L || left <= 0) return
            pause(left)
        }
    }

    /** 맨 위 첫 칸(무기)을 한 번 누름. 무기 칸은 꼭 이 함수로만 누를 것 */
    internal suspend fun tapWeapon() {
        weaponGap()
        val (wx, wy) = Vision.toDev(1582f, 72f)
        svc.tap(wx, wy)
        weaponTapAt = realNow()
    }

    /**
     * 맨 위로 → 무기를 딱 한 번 눌러서 설명의 손상도 읽기. 인벤토리는 열린 상태.
     * 손상이 없으면 '손상도' 글자가 아예 없음 → 2.5초 동안 안 보이면 null (다시 누르지 않음, Doo 12/22)
     */
    private suspend fun readWeaponDamage(): Int? {
        invScroll(top = true)
        tapWeapon()
        CaptureService.wantAt = realNow()
        var d: Int? = null
        var label = false
        val dEnd = now() + 2500
        while (d == null && now() < dEnd) {
            pause(POLL)
            d = withContext(Dispatchers.Default) { Vision.readDamage(svc) }
            if (Vision.last["DMG"]?.startsWith("글자 없음") == false) label = true
        }
        dmgUnread = d == null && label
        DLog.i("  무기 손상도 ${d ?: if (label) "숫자를 못 읽음" else "글자 없음 = 손상 없음"} — ${Vision.last["DMG"]}")
        if (d == null && label) DLog.shot("dmg_noread")
        return d
    }

    /** 사냥 중 확인: Tab → 맨 위 → 무기 한 번 → 손상도 → Tab으로 닫기 */
    private suspend fun checkDamage(): Int? {
        invOpen = true
        if (!openInv()) { invOpen = false; return null }
        val d = readWeaponDamage()
        closeInv()
        return d
    }

    private suspend fun weaponAtTown(): Int {
        invOpen = true
        if (!openInv()) {
            invOpen = false
            throw Stop("인벤토리가 안 열려 무기 손상을 확인하지 못했어요")
        }
        val d = readWeaponDamage()
        closeInv()
        return d ?: 0
    }

    /** 마을에서 아직 숫돌을 못 샀으면 오렌 비우스에서 사고 → 수리 */
    /** 숫돌은 한 번에 최대 14개까지만 삼 */
    private val WHET_MAX = 14

    /** 가지고 있는 숫돌 개수 */
    private suspend fun readWhetHave(): SlotNum.Range {
        if (p.key(Spot.WHET) == Key.NONE) return SlotNum.Range(0, 0, "숫돌 키 안 씀")
        val tab = p.tab(Spot.WHET)
        val check = openTabSure(tab)
        val r = checkedSlot(check, readSlotRange(p.key(Spot.WHET).slot ?: 12, "숫돌 · F$tab 탭"))
        if (r.exact == null) unreadCrop = listOfNotNull(Vision.cropSlots())
        tabReset()
        return r
    }

    /** 수리될 때까지 [REPAIR_TRIES]번. 그래도 안 되면 출발하지 않고 마을에서 멈춤 */
    private suspend fun repairTrip() {
        if (p.key(Spot.WHET) == Key.NONE)
            throw Stop("무기가 손상됐는데 숫돌 키가 '안 씀'이라 수리하지 못하고 마을에서 멈췄어요. 숫돌 칸을 정하거나 무기 손상 확인을 꺼 주세요", fatal = true)
        val limit = p.dmgMin.coerceIn(1, 99)
        for (n in 1..REPAIR_TRIES) {
            buyWhet()
            val left = repairWeapon(dmgNeed)
            whetBought = false
            if (repaired(left, limit)) { dmgNeed = 0; return }
            if (left != null) dmgNeed = left
            EventLog.add(svc, EventLog.Kind.FAIL, "무기 수리 확인 실패 ($n/$REPAIR_TRIES) · 손상도 ${left ?: "못 읽음"}")
        }
        throw Stop("무기를 ${REPAIR_TRIES}번 수리해도 손상이 남아 마을에서 멈췄어요 (손상도 $dmgNeed). 숫돌과 인벤토리를 확인해 주세요", fatal = true)
    }

    private suspend fun buyWhet() {
        if (!whetBought) {
            // 필요한 숫돌 = 손상도(최대 14) − 이미 가진 숫돌 → 모자란 만큼만 삼
            val want = dmgNeed.coerceIn(1, WHET_MAX)
            val have = readWhetHave()
            // 못 읽었으면 사지 않고 있는 것으로 수리해 봄
            val buy = if (have.known) (want - have.hi).coerceAtLeast(0) else 0
            if (!have.known) noteFail("숫돌 개수를 못 읽어 이번 구매 건너뜀", unreadCrop)
            EventLog.add(svc, EventLog.Kind.INFO, "숫돌: 손상도 $dmgNeed · 필요 $want (최대 $WHET_MAX) · 가진 것 $have → ${if (buy > 0) "${buy}개 구매" else "구매 안 함"}")
            if (buy > 0) {
                if (!atOren || elsewhere(Place.OREN)) goTown()
                buyAllAtBius(listOfNotNull(whetItem(buy)))
                atOren = false
            }
        }
    }

    /**
     * 숫돌로 수리: 인벤토리 열기 → 맨 위 → 무기 손상도 → [F2 → F12(숫돌) → 무기 누름 → 손상도 확인]을 손상도가 없어질 때까지.
     * 숫돌을 쓴 뒤 무기 설명에 '손상도' 글자가 없으면 = 손상 없음.
     * 결과 = 남은 손상도, 확인하지 못했으면 null
     */
    private suspend fun repairWeapon(want: Int): Int? {
        setStatus("숫돌로 무기 수리 (손상도 $want)")
        if (!openInv()) { EventLog.add(svc, EventLog.Kind.FAIL, "숫돌 수리 실패 · 인벤토리가 안 열림"); return null }
        var cur = readWeaponDamage() ?: want
        val start = cur
        var tries = 0
        var unread = 0
        while (cur > 0 && tries < want + 5) {
            tries++
            setStatus("숫돌로 무기 수리 · 손상도 $cur (${tries}번째)")
            // 사용자 녹화(032839): F12(숫돌) → 약 1초 뒤 맨 위 무기 한 번 → 손상도 1 줄어듦.
            // 숫돌을 누른 뒤엔 '대상 고르기' 상태라 다른 곳(스크롤바 등)을 누르면 취소됨 → 바로 무기만 누름
            // 간격은 숫돌을 누르기 전에 채움 (누른 뒤 오래 끌면 대상 고르기가 풀릴 수 있음)
            weaponGap()
            press(Spot.WHET, 700)                                            // (F2 탭) → F12 (숫돌)
            tapWeapon(); pause(800)                                          // 대상: 맨 위 무기
            // 수리되면 무기 설명이 바로 뜸 → 다시 누르지 않고 2초까지 그대로 읽어 보고, 그래도 안 보일 때만 무기를 다시 눌러 읽음
            CaptureService.wantAt = realNow(); pause(150)
            var d: Int? = null
            val dEnd = now() + 2000
            while (d == null && now() < dEnd) { d = withContext(Dispatchers.Default) { Vision.readDamage(svc) }; if (d == null) pause(POLL) }
            if (d == null) d = readWeaponDamage()
            DLog.i("  숫돌 ${tries}번째 → 손상도 ${d ?: "글자 없음"}")
            // '손상도' 글자가 없으면 손상 없음. 글자는 있는데 숫자를 못 읽으면 수리된 것으로 치지 않음
            if (d == null) {
                if (!dmgUnread) { cur = 0; unread = 0; break }
                if (++unread >= 2) break
                continue
            }
            unread = 0
            if (d >= cur && tries >= 3) { DLog.shot("whet_nochange"); break }
            cur = d
        }
        tabReset()
        closeInv()
        if (unread > 0) { EventLog.add(svc, EventLog.Kind.FAIL, "숫돌 수리: 남은 손상도를 못 읽음"); return null }
        if (cur < start) EventLog.add(svc, EventLog.Kind.INFO, "숫돌 수리: 손상도 $start → $cur (숫돌 ${tries}개)")
        else EventLog.add(svc, EventLog.Kind.FAIL, "숫돌 수리가 안 됨 (손상도 $start 그대로) · 숫돌 쓰는 순서를 녹화해 주세요")
        return cur
    }

    /**
     * 자기에게 마법 한 번(힐·익힐·리무브): 퀵슬롯 탭 → 더블 터치 → F1 탭. 한 번만 누르면 대상을 고르는 상태라 자기에게 안 들어감 (Doo 12/25)
     */
    internal suspend fun selfCast(s: Spot, after: Long = 500, soulSet: Boolean = false, tapped: (() -> Unit)? = null) {
        val k = p.key(s)
        if (k == Key.NONE) return
        if (s in Spot.SLOT_TAB && (k.slot != null || k == Key.POS)) openTab(p.tab(s))
        if (soulSet) noteSoulHeal()
        val ok = if (k == Key.POS) svc.doubleTapSpot(s) else keyButton(k, s.label).let { DLog.i("  [${s.short}] 퍼플 ${k.label} 더블 터치"); svc.doubleTap(it.x, it.y) }
        if (ok) tapped?.invoke()
        pause(250)   // 두 번째 터치가 끝날 때까지 (0.19초)
        if (tabDirty) tabReset()
        pause((after - 250).coerceAtLeast(0))
    }

    /** 마을에서 확인한 화살 개수 → 사냥 중 갑자기 바뀌었는지 비교 (모르면 null) */
    private var arrowKnown: Int? = null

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
        if (!slotsChecked) checkSlots(false)
        if (!pr.townOn) return
        val sells = Spot.SELLS.filter { pr.isOn(it) }
        val wareSlots = WareSlot.values().filter { pr.wareActive(it) }
        val second = WareSlot.SECOND
        val wareWafer = pr.wareOn(second) && second.items[pr.wareItem(second)] == Ware.WAFER
        val buys = Spot.BUYS.filter { pr.isOn(it) && !(it == Spot.BUY_WAFER && wareWafer) }
        if (sells.isEmpty() && buys.isEmpty() && wareSlots.isEmpty()) return
        val gap = pr.shopGap.coerceIn(300, 10_000).toLong()

        // ---- 먼저 모든 물건 개수를 한 번에 확인 → 살 게 있는 곳만 감 ----
        // (예: 화살이 이미 기준보다 많으면 하이네에 안 감, 뚱빨·순간이동·귀환이 다 넉넉하고 판매도 꺼져 있으면 오렌 비우스에 안 감)
        setStatus("마을 정리 · 개수 확인")
        // 퀵슬롯이 F2·F3 탭에 가 있으면 F1 탭 개수를 엉뚱하게 읽음 (v0.32.0 녹화: F2 탭인 채로 시작 → 화살 122·뚱빨/귀환 못 읽음)
        openTab(1, 200)   // 앱이 탭을 안 바꿨어도(사용자가 바꿔 둠) 무조건 F1 한 번
        val have = HashMap<Stock, SlotNum.Range>()
        val needs = HashMap<Stock, Int>()
        val unsure = HashSet<Stock>()
        // 같은 탭의 물건은 한 번에 읽음 (예전: 물건마다 탭을 다시 눌러 1.5초씩)
        val asks = listOf(Stock.RED, Stock.TP, Stock.RET, Stock.ARROW, Stock.TELE).filter {
            pr.buyOn(it) && !(it == Stock.TP && pr.tpMagic)
        }
        val crops = HashMap<Stock, List<android.graphics.Bitmap>>()
        val counts = readStocks(asks, crops)
        fun check(st: Stock) {
            val h = counts.getValue(st)
            val below = if (st == Stock.TP) pr.townBuyLess(st).coerceAtLeast(1) else pr.townBuyLess(st)
            if (st == Stock.ARROW) DLog.i("  화살 마을 구매 기준 ${below}발 미만 · 보유 $h · 목표 ${pr.keepNow(st)}발")
            val n = buyCount(h, below - 1, pr.keepNow(st))
            val label = buyName(st)
            have[st] = h; needs[st] = n ?: 0
            if (st == Stock.TELE && pr.teleWare) {
                if (h.known && !h.empty) setBlockedAfterBuy(label, false)
                if (n == null) {
                    unsure += st
                    noteFail("축순 개수를 못 읽어 이번 꺼내기 건너뜀 ($h)", crops[st].orEmpty())
                }
                return
            }
            stockRead(label, h)
            if (h.empty) stopIfBoughtEmpty(label)
            if (skipUnclearStock(label, h)) {
                needs[st] = 0
                unsure += st
                return
            }
            // 못 읽은 걸 0개로 보지 않음 (Doo 12/23). 진짜 0개면 칸이 비어 있어서 구분됨
            if (n == null) {
                unsure += st
                noteFail("${st.label.substringBefore(" (")} 개수를 못 읽어 이번 구매 건너뜀 ($h)", crops[st].orEmpty())
            } else if (h.empty && n > 0) {
                EventLog.add(svc, EventLog.Kind.INFO, "$label 빈 칸 → 0개 → ${n}개 구매")
            }
        }
        asks.forEach { check(it) }
        val picks = readWarePicks(wareSlots).toMutableList()
        val teleHave = have[Stock.TELE]
        val teleNeed = needs[Stock.TELE] ?: 0
        val telePick = if (pr.teleWare && teleHave != null && teleNeed > 0) {
            telePick(teleHave, teleNeed)
        } else null
        if (telePick != null && wareAllowed(telePick)) picks += telePick
        if (pr.teleWare && teleHave != null && teleNeed == 0) {
            wareAllowed(telePick(teleHave, 0))
        }
        val mustTele = telePick != null && teleHave?.empty == true
        val toBuy = needs.filter { (st, n) -> n > 0 && !(st == Stock.TELE && pr.teleWare) }
        EventLog.add(svc, EventLog.Kind.INFO, "개수 확인: " + have.keys.sortedBy { it.ordinal }.joinToString(" · ") { st ->
            val action = when {
                st in unsure -> " → 개수 확인 실패"
                st == Stock.TELE && telePick != null -> " → 창고"
                st in toBuy -> " → 구매"
                else -> " ✓"
            }
            "${st.label.substringBefore(" (")} ${have[st] ?: "?"}/${pr.keepNow(st)}$action"
        } + if (toBuy.isEmpty()) " · 살 것 없음" else "")

        val canWithdraw = picks.isNotEmpty()
        if (mustTele && telePick !in picks) stopWareTele()

        // 판매: 날빠는 이미지로 찾아서 (오렌 잡화상 비우스 › Sell › 목록 맨 밑 › '날이 빠진 무기' 줄마다 ▲ › Sell)
        // 오렌 비우스 한 번에: 날빠·마물 팔기 + 뚱빨·순간이동·귀환 사기 — 팔 것(켜짐)이나 살 게 있을 때만
        // 비우스는 오렌 텔레포터 도착 자리 기준 좌표라, 먼저 두루마리 › [오렌] 텔레포터로 날아가야 함
        val sell = pr.isOn(Spot.SELL_NALPPA) || pr.isOn(Spot.SELL_MAMUL)
        val whet = whetItem()
        val biusBuy = listOf(Stock.RED, Stock.TP, Stock.RET).any { (needs[it] ?: 0) > 0 } || whet != null
        if (sell || canWithdraw || biusBuy) {
            if (!atOren || elsewhere(Place.OREN)) goTown()
            if (sell) sellNalppa()
            if (canWithdraw) {
                withdraw(picks)
                if (mustTele && telePick?.increased != true) stopWareTele()
            }
            if (biusBuy) {
                buyAllAtBius(listOfNotNull(
                    biusItem(Stock.RED, have[Stock.RED]?.exact, needs[Stock.RED] ?: 0),
                    biusItem(Stock.TP, have[Stock.TP]?.exact, needs[Stock.TP] ?: 0),
                    biusItem(Stock.RET, have[Stock.RET]?.exact, needs[Stock.RET] ?: 0),
                    whet))
                if (whet != null) whetBought = true
            }
            atOren = false
        }
        // 화살: 하이네 무기 방어구 상인(시반)에서 이미지로 — 기준 이하일 때만 유지 개수까지
        arrowKnown = have[Stock.ARROW]?.exact
        if ((needs[Stock.ARROW] ?: 0) > 0) buyArrows(have.getValue(Stock.ARROW))
        else if (pr.buyOn(Stock.ARROW) && Stock.ARROW !in unsure) DLog.i("  화살 ${have[Stock.ARROW]}발 · 구매 기준 ${pr.townBuyLess(Stock.ARROW)}발 → 하이네 안 감")
        // 축순 구매처가 경매장일 때만 시장으로 이동
        if (!pr.teleWare && (needs[Stock.TELE] ?: 0) > 0) {
            val need = needs[Stock.TELE]!!
            EventLog.add(svc, EventLog.Kind.INFO, "축순 ${have[Stock.TELE] ?: "?"}장 → ${pr.stKeep(Stock.TELE)}장 유지: ${need}장 구매하러")
            buyScrollsOrStop(have[Stock.TELE]?.exact, need, must = have[Stock.TELE]?.empty == true)
        }
        for (b in buys.filter { it != Spot.BUY_ARROW && it != Spot.BUY_RED && it != Spot.BUY_TELE && it != Spot.BUY_TP && it != Spot.BUY_RET }) {
            val cnt = pr.buyCnt(b)
            val name = b.label.removePrefix("구매: ")
            setStatus("마을 정리 · $name ${cnt}개 구매")
            if (!openShop()) { EventLog.add(svc, EventLog.Kind.FAIL, "$name 구매 실패 · 잡화상 대화창이 안 열림"); continue }
            svc.tapSpot(Spot.SHOP_BUY_TAB); pause(gap)
            svc.tapSpot(b); pause(gap / 2)
            // 개수 입력칸이 뜨면 바로 입력
            if (svc.editField() != null) typeText(cnt.toString())
            svc.tapSpot(Spot.SHOP_OK); pause(gap)
            EventLog.add(svc, EventLog.Kind.BUY, "$name ${cnt}개 구매 시도")
            closeWindows()
        }
    }

    // ---------- 오렌 창고에서 꺼내기 ----------

    private fun telePick(have: SlotNum.Range, need: Int) =
        WarePick(Ware.TELE, need, have, p.stTab(Stock.TELE), p.stSlot(Stock.TELE))

    /** 같은 탭의 가속 물건을 한 번에 확인 */
    private suspend fun readWarePicks(slots: List<WareSlot>): List<WarePick> {
        val pr = p
        val out = ArrayList<WarePick>()
        for ((tab, group) in slots.groupBy { pr.wareTab(it) }.toSortedMap()) {
            val places = group.map { s ->
                pr.wareSlot(s) to "${s.items[pr.wareItem(s)].label} · F$tab 탭"
            }
            var board: Board? = null
            val ranges = readTab(tab, places) { board = it }
            for ((i, s) in group.withIndex()) {
                val ware = s.items[pr.wareItem(s)]
                val slot = places[i].first
                val range = ranges[i]
                val icon = board?.get(slot)?.icon
                if (icon?.label != null) {
                    wareNotice("F$tab 탭 F${slot}에 다른 물건이 있어요")
                    continue
                }
                val need = buyCount(range, pr.wareLess(s) - 1, pr.wareKeep(s))
                if (need == null) {
                    noteFail("${ware.label} 개수를 못 읽어 이번 꺼내기 건너뜀 ($range)", unreadCrop)
                    continue
                }
                val pick = WarePick(ware, need, range, tab, slot)
                if (!wareAllowed(pick)) continue
                if (need > 0) out += pick
            }
        }
        return out
    }

    /** '물건을 찾는다'는 개인 창고와 혈맹 창고에 똑같이 있음 → '개인 창고:' 두 줄 아래 것만 누름. 확실하지 않으면 누르지 않음 */
    private suspend fun tapMyWare(): Boolean {
        val end = now() + 1500
        while (true) {
            val hit = withContext(Dispatchers.Default) {
                fun at(name: String) = Vision.findAll(svc, name).map { it to Vision.toCanon(it.left, it.top) }
                val finds = at("WH_FIND")
                WareRules.myFind(at("WH_MINE").map { it.second }, at("WH_CLAN").map { it.second }, finds.map { it.second })
                    ?.let { finds[it].first }
            }
            if (hit != null) {
                DLog.i("  [개인 창고 · 물건을 찾는다] 찾음 %.2f".format(hit.score))
                svc.tap(hit.x, hit.y)
                return true
            }
            if (now() >= end) break
            pause(150)
        }
        DLog.i("  개인 창고의 '물건을 찾는다' 줄을 못 찾아 누르지 않음")
        DLog.shot("ware_menu")
        return false
    }

    /** 히림은 오렌 텔레포터 도착 자리에서 좌표로 누름 */
    private suspend fun openWare(): Boolean {
        if (find("WH_TITLE") != null) return true
        repeat(3) { n ->
            setStatus("창고지기 히림 대화 (${n + 1}/3)")
            svc.tapSpot(Spot.WARE_NPC)
            if (waitTpl("WH_TITLE", 3000)) return true
            closeWindows()
            if (n == 0) goTown()
        }
        return false
    }

    /** 취소한 목록이 남아 있으면 다음 시도를 시작하지 않음 */
    private suspend fun cancelWare(): Boolean {
        if (find("WH_OK") != null && find("WH_CANCEL") != null) {
            tapTpl("WH_CANCEL", 1000, 0)
            pause(300)
        }
        if (find("WH_OK") != null || find("WH_TITLE") != null) {
            closeWindows()
            pause(300)
        }
        return find("WH_OK") == null
    }

    private fun wareRowOk(ware: Ware, h: Hit): Boolean {
        val (left, top) = Vision.toCanon(h.left, h.top)
        if (!WareRules.nameOk(left) || top + 49f > BIUS_QTY_MAX_Y) return false
        return ware != Ware.TELE || Vision.isYellow(h)
    }

    private suspend fun wareRow(ware: Ware): Hit? =
        withContext(Dispatchers.Default) {
            Vision.findAll(svc, ware.tpl)
                .filter { wareRowOk(ware, it) }
                .maxByOrNull { it.score }
        }

    /** 물건 그림을 누른 뒤 목록이 움직일 수 있어 줄을 다시 찾음 */
    private suspend fun stableWareRow(ware: Ware): Hit? {
        var prev: Hit? = null
        repeat(8) {
            CaptureService.wantAt = realNow()
            pause(200)
            val cur = wareRow(ware)
            val old = prev
            if (cur != null && old != null &&
                abs(cur.left - old.left) < 4f && abs(cur.top - old.top) < 4f) {
                return cur
            }
            prev = cur
        }
        return null
    }

    private fun warePoint(row: Hit, dx: Float, dy: Float): Pair<Float, Float> {
        val (left, top) = Vision.toCanon(row.left, row.top)
        return Vision.toDev(left + dx, top + dy)
    }

    /** 개수 칸을 두 번 같은 값으로 읽은 경우만 사용 */
    private suspend fun wareQty(row: Hit): Int? {
        val (x, y) = warePoint(row, 262f, 49f)
        val result = readTwiceSame(5, 260, { ms ->
            CaptureService.wantAt = realNow()
            pause(ms)
        }) {
            withContext(Dispatchers.Default) { Vision.readShopQty(svc, x, y) }
        }
        return if (result.sure) result.value else null
    }

    /** 숫자 입력 뒤 ▲·▼로 최대 세 번 맞춤 */
    private suspend fun fillWare(pick: WarePick, first: Hit, arrowsOnly: Boolean): Boolean {
        val ware = pick.ware
        val stock = withContext(Dispatchers.Default) {
            Vision.readStockCount(svc, first, ware.units)
        }
        val want = WareRules.take(pick.need, stock)
        if (want !in 1..9999) return false
        setStatus("창고 · ${ware.label} ${want}개")

        if (!arrowsOnly) {
            val (x, y) = warePoint(first, 262f, 49f)
            val (_, bottom) = warePoint(first, 262f, 149f)
            val box = QtyBox(x, y, bottom - y, 100f)
            val tries = QtyTry()
            fillQty(ware.label, want, box, null, tries, trustCell = true, max = 9999)
            if (svc.editField() != null) typing { keyboardGone() }
            if (svc.editField() != null) return false
        } else {
            buyNormalGuard.begin()
        }

        var row = stableWareRow(ware) ?: return false
        var cur = wareQty(row) ?: return false
        var unchanged = 0
        for (attempt in 0..3) {
            if (cur == want) {
                pick.took = cur
                return true
            }
            if (attempt == 3) break
            val diff = WareRules.presses(cur, want) ?: return false
            if (arrowsOnly && diff < 0) return false
            if (find("WH_OK") == null) return false
            val (x, y) = warePoint(row, if (diff > 0) 287f else 237f, 50f)
            repeat(abs(diff)) {
                svc.tap(x, y)
                pause(120)
            }
            row = stableWareRow(ware) ?: return false
            val next = wareQty(row) ?: return false
            if (stock == null && diff > 0 && next == cur && next in 1 until want) {
                unchanged++
                if (unchanged >= 2) {
                    pick.took = next
                    return true
                }
            } else {
                unchanged = 0
            }
            cur = next
        }
        return false
    }

    /** 스크롤바를 한 번씩 눌러 위에서 아래로 확인 */
    private suspend fun markWare(picks: List<WarePick>, arrowsOnly: Boolean): Boolean {
        var y: Int? = null
        var moved = true
        var still = 0
        while (picks.any { !it.found }) {
            val next = WareRules.nextY(y, moved, still) ?: break
            if (find("WH_OK") == null) return false
            val before = withContext(Dispatchers.Default) { Vision.shopList() }
            val (x, tapY) = Vision.toDev(BIUS_BAR_X, next.toFloat())
            svc.tap(x, tapY)
            pause(300)
            val names = picks.filter { !it.found }.map { it.ware.tpl }.distinct()
            val rows = stillRows(names)
            val after = withContext(Dispatchers.Default) { Vision.shopList() }
            moved = y == null || before == null || after == null || listMoved(before, after)
            still = if (moved) 0 else still + 1
            y = next

            for (pick in picks) {
                if (pick.found) continue
                val ware = pick.ware
                val seen = rows.any { (name, h) ->
                    name == ware.tpl && wareRowOk(ware, h)
                }
                if (!seen) continue
                // 앞 줄 입력으로 자리가 바뀌었을 수 있음
                val row = stableWareRow(ware) ?: continue
                if (!fillWare(pick, row, arrowsOnly)) {
                    DLog.i("  ${ware.label} 창고 개수 확인 실패")
                    return false
                }
                pick.found = true
            }
        }
        return true
    }

    /** 확인 버튼은 한 번만 누르고 결과가 불분명하면 다시 꺼내지 않음 */
    private suspend fun withdraw(picks: List<WarePick>): Boolean {
        if (picks.isEmpty()) return false
        val active = picks.filter { it.need > 0 && wareAllowed(it) }
        if (active.isEmpty()) return false
        var confirmed = false
        var uncertain = false
        var missing = false

        buyNormalGuard.during {
            for (attempt in 1..2) {
                active.forEach {
                    it.found = false
                    it.took = 0
                    it.increased = false
                }
                if (!openWare()) {
                    noteFail("창고지기 히림 대화창이 안 열려요")
                    continue
                }
                val opened = actUntil("창고 목록", 4000,
                    act = { tapMyWare() },
                    ok = { find("WH_OK") != null })
                if (!opened) {
                    noteFail("창고 목록이 안 열려요")
                    if (!cancelWare()) break
                    continue
                }
                if (!markWare(active, arrowsOnly = attempt == 2)) {
                    noteFail("창고 개수를 확인하지 못해 취소했어요")
                    if (!cancelWare()) break
                    continue
                }
                if (active.none { it.found }) {
                    missing = true
                    cancelWare()
                    break
                }
                if (active.any { it.found && it.took !in 1..it.need }) {
                    if (!cancelWare()) break
                    continue
                }
                if (!tapTpl("WH_OK", 1500, 0)) {
                    noteFail("창고 O.K. 버튼을 찾지 못했어요")
                    cancelWare()
                    break
                }
                val end = now() + 3000
                while (now() < end && find("WH_OK") != null) pause(200)
                if (find("WH_OK") != null) {
                    uncertain = true
                    cancelWare()
                    wareNotice("창고 목록이 닫히지 않아 꺼내기를 확인하지 못했어요")
                } else {
                    confirmed = true
                }
                break
            }
        }
        if (confirmed || uncertain || missing) {
            for (pick in active.filter { !it.found }) {
                wareNotice("창고에서 ${pick.ware.label}${objectParticle(pick.ware.label)} 못 찾았어요")
            }
        }
        if (!confirmed && !uncertain) {
            if (!missing) wareNotice("창고에서 꺼내지 못했어요. 창고 화면을 확인해 주세요")
            return false
        }

        closeWindows()
        pause(300)
        for (pick in active.filter { it.found }) {
            checkWareAfter(pick)
        }
        return confirmed && active.any { it.increased }
    }

    /** 꺼낸 뒤 그대로인 칸은 개수가 늘 때까지 다시 시도하지 않음 */
    private suspend fun checkWareAfter(pick: WarePick) {
        val label = pick.ware.label
        val before = pick.have.exact
        suspend fun readAgain() =
            readTab(pick.tab, listOf(pick.slot to "$label · F${pick.tab} 탭")).single()

        var r = readAgain()
        if (WareRules.after(before, r) == WareRules.After.SAME) {
            pause(1500)
            r = readAgain()
        }
        when (WareRules.after(before, r)) {
            WareRules.After.OK -> {
                pick.increased = true
                wareBlocked.remove(pick.key)
                val old = before?.toString() ?: "?"
                noteBuy("$label ${pick.took}개 꺼냄 (${old}개 → ${r.exact}개)")
                if (pick.took < pick.need) {
                    wareNotice("$label · 창고에 있던 ${pick.took}개만 꺼냈어요")
                }
            }
            WareRules.After.SAME -> {
                wareBlocked[pick.key] = r.exact ?: pick.have.hi
                wareNotice("$label${objectParticle(label)} 꺼냈는데 ${pick.place} 개수가 그대로예요. 칸에 등록해 주세요")
            }
            WareRules.After.UNKNOWN -> {
                noteFail("$label 꺼낸 뒤 ${pick.place} 개수를 못 읽었어요", unreadCrop)
            }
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
            if (n == 0) { DLog.i("  비우스 자리가 아닌 것 같음 → 말하는 두루마리로 오렌 텔레포터에 다시 감"); goTown() }
        }
        return false
    }

    /**
     * 은 화살 구매: 말하는 두루마리 › [하이네] 무기 방어구 상인 → 시반 → Buy → 은 화살 줄 개수칸 → 개수 입력 → Buy
     * 개수 1 = 화살 5발, 한 번에 최대 999개(4,995발) → 모자란 만큼 나눠서 삼 (예: 0발 · 10,000발까지 → 999개 → 999개 → 2개).
     * 다 산 뒤 개수를 다시 읽어 모자란 만큼만 한 번 더. 개수가 틀리면 창을 닫고 처음부터, 3번까지
     */
    private suspend fun buyArrows(have: SlotNum.Range): Boolean {
        val pr = p
        val keep = pr.keepNow(Stock.ARROW)
        val per = pr.arrowPerUnit.coerceIn(1, 1000)
        val maxUnits = pr.arrowMaxUnits.coerceIn(1, 9999)
        // 정확히 모르면 가장 많을 때 기준으로 (채울 개수를 넘겨 사지 않게)
        var left = keep - have.hi
        if (left < per) { DLog.i("  은 화살 ${have}발 (${keep}발까지) → 안 삼"); return true }
        EventLog.add(svc, EventLog.Kind.INFO, "은 화살 ${have}발 → ${keep}발까지: ${left}발 사러 (개수 1 = ${per}발)")
        var fails = 0; var buys = 0; var boughtUnits = 0; var checked = false
        val modes = QtyTry()
        while (true) {
            var unsure = false
            while (left >= per && fails < BUY_TRIES && buys < 10) {
                val units = (left / per).coerceAtMost(maxUnits)
                val result = buyNormalGuard.during {
                    buyArrowOnce(units, fails, modes, maxUnits)
                }
                when (result) {
                    Bought.RETRY -> { fails++; continue }
                    Bought.UNSURE -> { unsure = true; break }
                    Bought.OK -> {
                        val actual = modes.actual
                        fails = 0
                        buys++
                        boughtUnits += actual
                        left -= actual * per
                        modes.reset()
                        // 0발에서 처음 샀으면 더 사기 전에 칸부터 확인 (엉뚱한 칸이면 계속 사게 됨)
                        if (have.empty && buys == 1 && left >= per) {
                            val first = BoughtAsk("화살", pr.stTab(Stock.ARROW), pr.stSlot(Stock.ARROW), 0, true)
                            verifyBought(listOf(first))
                            if (first.state != SlotState.OK) break   // 애매하면 개수를 다시 보고 정함
                        }
                    }
                }
            }
            if (checked) {
                arrowKnown = countAfterBuy("화살", arrowKnown) { readStock(Stock.ARROW) }
                arrowKnown?.let { left = keep - it }
                break
            }
            if (buys == 0 && !unsure) { if (have.empty) stillEmpty("화살", false); break }
            // 산 뒤 지금 개수를 다시 읽음. 못 읽으면 더 사지 않음 (두 번 사지 않게)
            checked = true
            val r = readBoughtRange(have.exact) { readStock(Stock.ARROW) }
            val ask = BoughtAsk("화살", pr.stTab(Stock.ARROW), pr.stSlot(Stock.ARROW),
                if (have.known) have.hi else null, buys > 0)
            verifyBought(listOf(ask))
            val cur = verifiedCount(ask, r)
            arrowKnown = cur
            if (have.empty && (cur == 0 || (cur == null && r.empty))) stopBoughtZero(ask)
            if (cur == null || unclearBuy(ask, cur)) { left = 0; break }
            left = keep - cur
            if (unsure && cur <= have.hi + boughtUnits * per) break
            if (left < per || fails >= BUY_TRIES) break
            DLog.i("  은 화살 ${cur}발 < ${keep}발 → 모자란 ${left}발만 한 번 더")
        }
        closeWindows()
        if (buys > 0) EventLog.add(svc, EventLog.Kind.BUY, "은 화살 ${boughtUnits}개(${boughtUnits * per}발) 구매 · ${buys}번 (${have}발 → ${keep}발까지, 하이네 시반)")
        if (left >= per) { EventLog.add(svc, EventLog.Kind.FAIL, "은 화살 구매 덜 됨 · 아직 ${left}발 모자람"); return false }
        return true
    }

    /** 시반 구매 목록에서 은 화살 [units]개 한 번 사기. 시반 대화창이 없으면 두루마리로 하이네에 감 */
    private suspend fun buyArrowOnce(units: Int, tries: Int, modes: QtyTry, maxUnits: Int): Bought {
        setStatus("은 화살 구매 · 하이네 시반 (${tries + 1}/$BUY_TRIES)")
        if (find("ARROW_TITLE") == null) {
            // 이미 하이네면 시반만 다시 누름, 아니면 말하는 두루마리로
            var opened = false
            // 이름으로 다른 마을인 것이 확실하면 시반을 찾느라 기다리지 않음
            val far = elsewhere(Place.HEINE)
            val near = if (far) null else waitHit("ARROW_NPC", 800)
            if (near != null) { svc.tap(near.x, near.y); opened = waitTpl("ARROW_TITLE", 3000) }
            if (!opened) {
                // 처음 가는 길이면 열린 창이 없음 (앞 구매가 창을 닫고 끝남). 남아 있으면 openTalk 이 닫고 다시 함
                if (!far || tries > 0) closeWindows()
                val from = placeNow()
                if (!openTalk("TALK_ARROW") || !tapTpl("TALK_ARROW", 1500, 300)) { DLog.i("  말하는 두루마리에서 '[하이네] 무기 방어구 상인'을 못 찾음"); closeWindows(); return Bought.RETRY }
                // 이름으로 도착이 확인되면 바로 시반을 찾음 (시반은 그림으로 찾아서 누름)
                val how = arriveAt(Place.HEINE, from)
                if (how == Arrival.How.ZONE) arrive(2000)
                if (how == null && elsewhere(Place.HEINE)) { DLog.shot("heine_fail"); closeWindows(); return Bought.RETRY }
                for (i in 0 until 3) {
                    val npc = waitHit("ARROW_NPC", 3000) ?: break
                    svc.tap(npc.x, npc.y)
                    if (waitTpl("ARROW_TITLE", 3000)) { opened = true; break }
                }
            }
            if (!opened) { DLog.i("  시반 대화창 안 열림 — 제목 ${Vision.last["ARROW_TITLE"]} · NPC ${Vision.last["ARROW_NPC"]}"); DLog.shot("arrow_nonpc"); closeWindows(); return Bought.RETRY }
        }
        setStatus("은 화살 구매")
        // Buy → 구매 목록 확인 (안 열리면 Buy 다시, 최대 3번). 예전: 누르고 0.8초 고정 → 목록 기다림
        if (!actUntil("시반 구매 목록", 4000, act = { tapTpl("ARROW_BUY_BTN", 3000, 0) }, ok = { find("ARROW_BUY_OK") != null })) {
            DLog.i("  구매 목록 안 열림"); DLog.shot("arrow_nolist"); closeWindows(); return Bought.RETRY }
        // 줄이 그려질 때까지 (예전 0.3초 고정 후 한 번만 찾음)
        var row: Hit? = null
        val rowEnd = now() + 2000
        while (row == null) { row = withContext(Dispatchers.Default) { Vision.findAll(svc, "ROW_SILVER") }.firstOrNull(); if (row != null || now() >= rowEnd) break; pause(POLL) }
        if (row == null) { DLog.i("  구매 목록에 은 화살 줄 없음 — ${Vision.last["ROW_SILVER"]}"); DLog.shot("arrow_norow"); closeWindows(); return Bought.RETRY }
        // 개수칸 = 이름 템플릿 왼쪽 위에서 (262, 49) (기준 화면, 템플릿 높이 25)
        val k = row.h / 25f
        setStatus("은 화살 구매 · ${units}개 입력")
        val qx = row.left + 262 * k; val qy = row.top + 49 * k
        // 비우스와 같은 방식: Total 로 확인하고, 틀리면 창을 닫고 처음부터 다시
        val box = QtyBox(qx, qy, row.h, 25f)
        val price = readPrice(qx, qy)
        val q = fillQty("은 화살", units, box, price, modes, trustCell = true, max = maxUnits)
        if (q == null) {
            noteFail("은 화살 ${units}개 입력이 안 맞음 → 사지 않고 다시 시도 (${tries + 1}/$BUY_TRIES)", cropBuyList()); closeBuyList(); return Bought.RETRY
        }
        setStatus("은 화살 구매 · ${q.n}개")
        val result = confirmBuy("은 화살", "ARROW_BUY_OK", box, price, modes.actual)
        if (result != Bought.OK) closeBuyList()
        return result
    }

    private suspend fun checkResumeStocks() {
        val pr = p
        if (!pr.townOn) return
        val sts = listOf(Stock.RED, Stock.TP, Stock.RET, Stock.ARROW, Stock.TELE)
            .filter { pr.buyOn(it) }
        if (sts.isEmpty()) return

        suspend fun short(): List<String> {
            val counts = readStocks(sts, HashMap())
            return sts.mapNotNull { st ->
                val r = counts[st]
                val n = r?.let { resumeNeed(buyName(st), it, pr.lessNow(st), pr.keepNow(st)) }
                if (n == null) DLog.i("  재개 점검 · ${buyName(st)} 개수를 못 읽음")
                if ((n ?: 0) > 0) buyName(st) else null
            }
        }

        if (short().isEmpty()) return
        pause(1500)
        val missing = short()
        if (missing.isNotEmpty()) throw Stop("물품이 모자라요: ${missing.joinToString(", ")}")
    }

    /** 기록에 쓰는 물건 이름 */
    private fun buyName(st: Stock) = when (st) {
        Stock.ARROW -> "화살"; Stock.TELE -> "축순"; Stock.RED -> Goods.RED.label; Stock.TP -> Goods.TP.label
        Stock.RET -> (if (p.retClan) Goods.CRET else Goods.RET).label
    }

    private fun biusItem(st: Stock, have: Int?, need: Int): BiusItem? {
        val goods = when (st) {
            Stock.RED -> Goods.RED; Stock.TP -> Goods.TP
            Stock.RET -> if (p.retClan) Goods.CRET else Goods.RET
            else -> return null
        }
        return if (need <= 0) null else BiusItem(if (need > BIUS_MAX) (have ?: 0) + BIUS_MAX else p.stKeep(st), goods, have, need.coerceAtMost(BIUS_MAX), p.stTab(st), p.stSlot(st))
    }

    /** 날빠(날이 빠진 무기) 판매 */
    private suspend fun sellNalppa() {
        if (!openShop()) { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 · 잡화상 대화창이 안 열려요 ([위치] › 상점 › 상점NPC 마커 확인)"); return }
        setStatus("판매")
        // Sell → 판매 목록 확인 (안 열리면 다시, 최대 3번). 예전: 0.8초 고정 → 목록 기다림 → 0.4초 고정
        if (find("SELL_BTN") == null && !waitTpl("SELL_BTN", 3000)) { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 · 'Sell' 버튼을 못 찾음"); closeWindows(); return }
        if (!actUntil("판매 목록", 4000, act = { tapTpl("SELL_BTN", 1500, 0) }, ok = { find("SELL_OK") != null })) {
            EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 · 판매 목록이 안 열림"); DLog.shot("sell_nolist"); closeWindows(); return }
        val pr = p
        val sold = markSellRows(listOfNotNull("SELL_ROW".takeIf { pr.isOn(Spot.SELL_NALPPA) }, "SELL_ROW2".takeIf { pr.isOn(Spot.SELL_MAMUL) }), "판매")
        val rows = sold["SELL_ROW"] ?: 0; val mamul = sold["SELL_ROW2"] ?: 0
        if (rows + mamul == 0) {
            EventLog.add(svc, EventLog.Kind.INFO, "팔 날빠·마물 없음 · 판매 안 함")
            closeWindows(); return
        }
        setStatus("판매 · 날빠 $rows · 마물의 기운 $mamul")
        if (!tapTpl("SELL_OK", 2000, 0)) { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 실패 · 목록 아래 'Sell'을 못 찾음"); closeWindows(); return }
        // 목록이 닫히면 판매 완료
        val end = now() + 3000
        while (now() < end && find("SELL_OK") != null) pause(250)
        if (find("SELL_OK") == null) EventLog.add(svc, EventLog.Kind.SELL, "날빠 ${rows}개" + (if (mamul > 0) " · 마물의 기운 ${mamul}줄" else "") + " 판매")
        else { EventLog.add(svc, EventLog.Kind.FAIL, "날빠 판매 확인 안 됨 (목록이 안 닫힘)"); DLog.shot("sell_noclose"); closeWindows() }
    }
}

/** 한 줄 움직이면 32 이상, 맨 위에서 안 움직이면 4 아래 (태블릿 12/23 실제 화면) */
internal const val GRID_MOVED = 14f

/** 두 그림의 평균 색 차이 (0~255). 크기가 다르면 움직인 것으로 봄 */
internal fun gridDiff(a: IntArray, b: IntArray): Float {
    if (a.size != b.size || a.isEmpty()) return 255f
    var t = 0L
    for (i in a.indices) for (k in intArrayOf(0, 8, 16)) t += kotlin.math.abs((a[i] shr k and 255) - (b[i] shr k and 255))
    return t / (a.size * 3f)
}
