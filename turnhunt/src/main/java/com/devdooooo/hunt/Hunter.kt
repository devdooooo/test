package com.devdooooo.hunt

import android.os.SystemClock
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * 턴사냥 순서 — 버튼·글자·NPC는 화면에서 이미지로 찾아서 누름
 *   [정비] 마나 세트 → 메디테이션 → MP 가득 → 인트 세트 → 버프
 *   [이동] 축순 키(F6) → 목록에서 '##버땅12시' 찾기 → 노멀존 확인
 *   [입장] 공간의 일그러짐 → '버림받은 자들의 땅' → '발을 내딛는다' → 전투존 확인
 *   [사냥] ATS 켜기 → MP·HP·존·ATS 감시
 *   [귀환] 여관열쇠 키 → 안전존 확인
 *          안 되면: 귀환 → 말하는 두루마리 → '말하는 섬 여관' → 셀레나 → '방을 대여한다'
 *                  → (이미 빌렸으면 그대로) → 셀레나 → '방 또는 홀로 들어간다'
 */
class Hunter(svc: TapService) : HunterBase(svc) {
    override val deathToTown get() = true
    override val safeZeroMs get() = 30_000L
    override val stopOnBiusFailures = true
    override val dialogTpls = super.dialogTpls + "SHADOW_HDR"
    override fun noteQty(failed: Boolean, msg: String) = DLog.i("  $msg" + if (failed) " → 이 물건만 취소하고 다시" else "")
    override fun noteBuy(msg: String) = DLog.i("  $msg")
    override fun noteFail(msg: String, crops: List<android.graphics.Bitmap>) { svc.logRow("⚠ $msg"); LiveLog.fail(svc, msg, crops) }
    override suspend fun openBiusTalk() = openBius("비우스 구매")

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
        val name = if (want == 2) "MP 회복 세트" else "지능 세트"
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
        checkPotion()   // 메디테이션 전에
        mediOn = press(Spot.MEDITATE, 500)   // [시간 필요] 스킬 시전 시간 (MP 오름은 rest()가 확인)
        recovering = true
        setStatus("턴 ${turn + 1} · MP 회복 시작")
    }

    /** 오류가 이어진 시작 시각 (단계를 하나 끝내면 0으로) */
    private var errSince = 0L
    private val ERR_LIMIT_MS = 30_000L
    private var backFromTown = false

    override fun outOfGame() = svc.front.leftGame

    override suspend fun normalHome(n: Int): Boolean {
        val choices = listOf(Spot.BER, Spot.RETURN, Spot.INN_KEY).filter { s ->
            val k = p.key(s)
            k != Key.NONE && (k == Key.POS || keyHit(k) != null)
        }
        if (choices.isEmpty()) return false
        val choice = choices[n % choices.size]
        normalUsedInn = choice == Spot.INN_KEY
        return homeTap(choice)
    }

    /** 30초 동안 계속 오류 → 말하는 두루마리로 말하는 섬 여관 → 매크로 종료 */
    private suspend fun safeExit(msg: String) {
        DLog.i("⛔ 30초 동안 오류가 계속됨 → 말하는 두루마리 › 여관 › 종료"); DLog.shot("safe_exit", force = true)
        val moved = runCatching { goingHome {
            setStatus("30초 동안 오류 → 말하는 섬 여관으로 이동")
            val from = placeNow()
            val inn = openTalk("TALK_INN", required = false)
            if (inn == null) false
            else { svc.tap(inn.x, inn.y); arriveAt(Place.TALK, from) != null }
        } }.getOrElse {
            if (it is CancellationException) throw it
            DLog.i("  피신 중 오류: $it"); false
        }
        svc.onHuntEnded((if (moved) "30초 동안 오류가 계속돼서 말하는 섬 여관으로 이동하고 멈췄어요"
            else "30초 동안 오류가 계속돼서 멈췄어요 (여관 이동도 실패. 캐릭터 위치를 확인해 주세요)") + "\n마지막 오류: $msg", false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    /** 이번 턴에 마나회복 세트로 바꿨는지 (F9 처럼 한 키로 번갈아 바뀌는 경우 짝 맞추기) */
    private var manaSet = false
    // 리포트용: 턴 시작(직전 턴 끝) 시각, 사냥 시작·끝 시각, 사냥 시작 때 경험치 %
    private var turnStartAt = 0L
    private var huntStartAt = 0L

    /** 시간 귀환이면 원래 귀환 단계로 돌아가도록 알림 */
    private fun huntTimeReturn(pr: Prefs): Boolean {
        val loopMin = pr.loopMinNow
        if (!huntLoopDue(pr.loopOnNow, loopMin, huntStartAt, now())) return false

        val reason = "사냥 ${loopMin}분 → 귀환"
        setStatus(reason)
        DLog.i("  $reason")
        return true
    }
    private var huntEndAt = 0L
    private var expStart: Report.Exp? = null
    override val expHunt get() = expStart

    private var rate = CooldownRate()
    private var rateOff = false

    // 기록 오류만 무시하고 사냥 흐름은 그대로 둠
    private inline fun <T> rateTry(block: () -> T): T? {
        return try {
            block()
        } catch (e: Exception) {
            when (e) {
                is CancellationException, is Stop, is Urgent, is Trouble, is LeftNormal -> throw e
                else -> {
                    rateOff = true; DLog.i("  턴 언데드 기록 오류 → 이번 사냥은 기록 안 함: $e")
                    null
                }
            }
        }
    }

    private fun readTurnIcon() = Cuts.gray(Cuts.SLOTS)?.releasing { mat ->
        val gray = ByteArray(324 * 160)
        if (mat.get(0, 0, gray) == gray.size) TurnIcon.read(gray) else null
    }

    private suspend fun turnCooldown() = withContext(Dispatchers.Default) {
        Cuts.need(Cuts.SLOTS)
        if (Vision.init(svc)) readTurnIcon() else null
    }

    private suspend fun lookUndead() {
        if (rateOff) return
        val r = CaptureService.reading
        if (r == null || !r.ats || r.zone == Zone.SAFE || r.hp <= 3) {
            rate.resetEdge()
            return
        }
        rateTry {
            Cuts.need(Cuts.SLOTS)
            Cuts.need(Cuts.EXP)
            val sample = withContext(Dispatchers.Default) {
                if (!Vision.init(svc)) return@withContext null
                val seq = Cuts.frames
                val active = readTurnIcon()
                val exp = Vision.readExpNow(svc)
                if (seq == Cuts.frames) active to exp else null
            }
            if (sample != null) rate.observe(now(), sample.first, sample.second)
        }
    }

    private fun saveUndead() {
        rateTry {
            val u = rate.total(System.currentTimeMillis()) ?: return
            Report.addUndead(svc, u)
            DLog.i("  턴 언데드 ${u.tries}회 · 성공 ${u.hit} 실패 ${u.miss} · 경험치 오름 ${u.up} 그대로 ${u.same}")
        }
    }

    /** 경험치 % (같은 값이 두 번 읽힌 것) */
    override suspend fun readExpStable(): Report.Exp? = withBarHidden { readExpVoted() }

    /** 레벨을 못 읽으면 그대로 진행 */
    private suspend fun checkLevel() {
        if (p.pcRoom) return
        val lv = readExpStable()?.level
        DLog.i("  레벨 확인: ${lv ?: "못 읽음"} · 사냥터 ${p.portalDungeon}")
        if (lv == null) return
        p.lastLevel = lv
        if (HuntPlaces.blocked(p.portalDungeon, lv))
            throw Stop("지금 ${lv}레벨이라 '${HuntPlaces.PORTAL[0]}'에 못 들어가요 (${HuntPlaces.LAND_MAX_LEVEL}레벨부터 입장 불가). 사냥 설정 › 사냥터에서 다른 곳을 골라 주세요")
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
    override suspend fun pause(ms: Long) {
        // 화면 녹화가 꺼지면(알림에서 녹화 중지 등) 아무것도 못 보므로 바로 멈춤
        if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요")
        waitGame()
        checkOtherDevice()
        checkUrgent()
        checkNormal()?.let { throw it }
        watchdog()
        if (!guardOn && huntGuard == null) {
            calmDelay(ms)
            waitGame()
            checkOtherDevice()
            return
        }
        val end = now() + ms
        while (true) {
            waitGame()
            checkOtherDevice()
            checkUrgent()   // 사냥 중: 무엇을 하던 중이든 위험하면 바로 귀환·텔레포트 (watchdog 의 창 찾기보다 먼저)
            checkNormal()?.let { throw it }
            watchdog()
            val r = if (guardOn) CaptureService.reading else null
            // 오렌 대기(이동·입장 중) HP가 설정값(기본 80%) 이하로 떨어지면 → 바로 베르(정한 키) 누르고 여관으로 피신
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
            delay(minOf(left, if (huntGuard != null) 50 else 80))
        }
    }
    /** 버튼 자리: 이번에 찾은 것, 없으면 저장된 위치 */
    private fun keyHit(k: Key): Hit? = keys[k] ?: Prefs(svc).keyPos(k)?.let { (fx, fy) -> val scr = Util.screenSize(svc); Hit(fx * scr.x, fy * scr.y, 0.0) }

    /** 퀵슬롯에 넣어 쓰는 행동 (ATS·ESC 는 퀵슬롯이 아님) */
    private fun inSlot(s: Spot, k: Key) = k.slot != null || (k == Key.POS && s != Spot.ATS)

    /** 설정한 퀵슬롯 탭 버튼을 누름. 퍼플에 그 버튼이 없으면 탭은 건너뜀 (탭 없이 쓰던 사람도 그대로 동작하게) */
    private fun tapTab(): Boolean {
        val k = fKey(p.slotTab)
        val h = keyHit(k)
        if (h == null) { warnOnce("noTab", "퍼플에서 ${k.label} 버튼을 못 찾아 퀵슬롯 탭을 못 맞춰요. 퍼플 버튼 배치에 ${k.label}를 넣어 주세요"); return false }
        svc.tap(h.x, h.y)
        return true
    }
    private suspend fun openTab() { if (tapTab()) pause(TAB_GAP) }

    override val slotSettings: String get() = "[퍼플 버튼]"

    override suspend fun openSlots(tab: Int): Boolean {
        openTab()
        pause(300)
        return true
    }

    override suspend fun closeSlots() {}

    private var slotsChecked = false

    /** 안전한 곳에서 시작마다 한 번만 확인해요. 퀵슬롯 칸을 모르는 키(위치 지정, 안 씀)는 그림을 보지 않아요. */
    private suspend fun checkSlots() {
        if (slotsChecked) return
        val pr = p
        val tab = pr.slotTab
        val targets = buildList<Pair<String, Int>> {
            if (pr.tpOn && !pr.tpMagic) pr.key(Spot.TELE).slot?.let { add(Goods.TP.label to it) }
            if (pr.retOn) {
                val goods = if (pr.retClan) Goods.CRET else Goods.RET
                (pr.key(Spot.BER).slot ?: pr.key(Spot.RETURN).slot)?.let { add(goods.label to it) }
            }
            if (pr.autoBuy && !pr.pcRoom) {
                pr.key(Spot.TELEPORT).slot?.let { add("축순" to it) }
            }
        }
        if (targets.isEmpty()) {
            slotsChecked = true
            return
        }
        val looks = targets.associateWith { ArrayList<SlotLook>() }
        var previous: Board? = null
        try {
            openSlots(tab)
            for (attempt in 1..3) {
                if (attempt == 2) clearCursor("F$tab 탭 칸 그림")
                CaptureService.wantAt = realNow()
                pause(if (attempt == 1) 120L else 600L)
                val raw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    Vision.board(svc)
                }
                if (raw == null || raw.tab != tab) {
                    previous = null
                    DLog.i("  F$tab 탭 시작 전 확인 · $attempt/3 · ${raw?.let { "다른 탭 F${it.tab}" } ?: "화면 없음"}")
                    continue
                }
                val board = raw.after(previous)
                previous = board
                for (target in targets) {
                    val (label, slot) = target
                    val num = readSlotOnce(slot)
                    looks.getValue(target) += SlotLook(board[slot], num)
                    DLog.i("  $label F$tab 탭 F$slot · ${board[slot]} · 개수 $num")
                }
                if (targets.all { target ->
                        judge(Want.of(target.first)!!, looks.getValue(target)) == SlotState.OK
                    }) break
            }
        } finally {
            closeSlots()
        }

        val errors = ArrayList<String>()
        val notices = ArrayList<String>()
        for (target in targets) {
            val (label, slot) = target
            val place = "F$tab 탭 F$slot"
            val history = looks.getValue(target)
            if (history.isEmpty()) {
                DLog.i("  $label $place UNSURE · 확인한 화면 없음")
                continue
            }
            val want = Want.of(label) ?: continue
            val state = judge(want, history)
            val counted = history.any { (it.num.exact ?: 0) > 0 }
            DLog.i("  $label $place $state · 읽은 값 ${history.joinToString(", ") { it.num.toString() }}")
            if (counted) stockFound(label)
            when (state) {
                SlotState.OK -> stockFound(label)
                SlotState.EMPTY -> {
                    unclearStocks -= label
                    stopIfBoughtEmpty(label)
                }
                SlotState.WRONG -> {
                    val other = wrongIcon(want, history)?.label
                    val what = other?.let { "다른 아이템('$it')" } ?: "다른 아이템"
                    errors += "${place}에 $label 대신 ${what}이 있어요. ${slotSettings}에서 칸을 확인해 주세요"
                }
                SlotState.UNSURE -> if (!counted) {
                    unclearStocks += label
                    notices += "$place 칸이 $label 맞는지 확인해 주세요"
                }
            }
        }
        if (errors.isNotEmpty()) throw Stop(errors.joinToString("\n"), fatal = true)
        slotsChecked = true
        if (notices.isNotEmpty()) {
            val message = notices.joinToString("\n")
            noteFail(message, listOfNotNull(Vision.cropSlots()))
            Notice.show(svc, message, long = true)
        }
    }

    /** 귀환 중 다시 귀환을 부르지 않도록 pause를 쓰지 않음 */
    private suspend fun homeTap(s: Spot): Boolean {
        val k = p.key(s)
        if (k == Key.NONE) return false
        val h = if (k == Key.POS) null else keyHit(k) ?: return false
        if (inSlot(s, k) && tapTab()) delay(TAB_GAP)
        if (outOfGame() || ReportActivity.covering()) return false
        if (h == null) svc.tapSpot(s) else svc.tap(h.x, h.y)
        noteDangerTap()
        teleGate.home(realNow())
        if (s == Spot.BER) berAt = now()
        DLog.i("  ${s.short} 누름")
        return true
    }

    private suspend fun berNow(): Boolean = homeTap(Spot.BER)
    private var berAt = 0L

    // ---------- 감시: 사망 · 퍼플 연결 끊김 ----------
    private var lostSince = 0L
    private var offSince = 0L

    protected override fun afterRejoin() {
        lostSince = 0L
        lowHits = 0
        guardHp = -1
        offSince = 0L
    }

    /** 기다리는 동안 계속 확인. 사망이나 연결 끊김이면 다시 시도하지 않고 바로 멈춤(fatal) */
    private suspend fun watchdog() {
        if (dying) return
        val t = now()
        // 리포트 창이 게임을 가리고 있으면 HP·존을 못 읽음 → 사망·연결 끊김으로 보지 않음
        if (ReportActivity.covering()) { death.reset(); lostSince = 0L; return }
        val r = CaptureService.reading
        // 폰 화면이 꺼졌거나 캡처가 검게 멈춘 경우는 사망이 아님 → 따로 알림 (12/22 03:18·03:20: 화면 꺼짐을 사망으로 오인)
        val pm = svc.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        if (!pm.isInteractive) {
            if (offSince == 0L) offSince = t
            else if (t - offSince > 10_000) throw Stop("📴 폰 화면이 꺼졌어요. 화면을 켜고 ▶ 를 다시 눌러 주세요", fatal = true)
            death.reset(); return
        } else offSince = 0L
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

    /** 다른 앱이 화면에 있으면 퍼플로 돌아올 때까지 멈춤 */
    internal suspend fun waitGame() {
        if (!svc.front.leftGame) return
        val t0 = realNow(); val st = status
        var shown = false
        try {
            while (svc.front.leftGame) {
                if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요")
                if (svc.front.away && !shown) { shown = true; setStatus("⏸ 일시정지 · 퍼플로 돌아오면 이어서 해요") }
                delay(200)
            }
            // 다른 앱 화면의 판독이 남아 있지 않게 새 게임 화면이 두 장 들어올 때까지 (최대 1.5초)
            val s0 = CaptureService.seq; val end = realNow() + 1500
            CaptureService.wantAt = realNow()
            while (CaptureService.seq < s0 + 2 && realNow() < end) delay(50)
            if (shown) setStatus(st)
        } finally {
            awayMs += realNow() - t0
            resetHp()
        }
    }

    fun start() {
        if (running) return
        resetResume()
        meals = Meals()
        confirmedAt = null
        telePrepared = false
        turn = 0
        manaSet = false; recovering = false; mediOn = false
        warned.clear(); emptyAfterBuy.clear()
        slotsChecked = false
        unclearStocks.clear()
        p.restoreEmptyBought()
        death.reset(); lostSince = 0L; hpSeen = false; deaths = 0
        errSince = 0L
        normalStay.reset()
        strayNormal.start()
        entryTries.reset()
        expTown = null
        expStart = null
        backFromTown = false
        // 녹화 켜 둔 상태면 처음부터 한 사이클 끝날 때까지 녹화
        if (!p.admin) Recorder.armed = false   // 녹화는 관리자만 (켜 둔 뒤 권한이 빠진 경우)
        if (Recorder.armed && !Recorder.on) Recorder.start(svc)
        job = scope.launch {
            var connected = false
            while (true) {
                val msg: String
                try {
                    if (!connected) { connectScreen(); connected = true }
                    run()
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Died) {
                    clearTrouble()
                    // 사망: 리스타트 → N분 대기 → 처음부터 다시. 3번 죽으면 멈춤 (요정사냥과 같음, Doo 12/23)
                    guardOn = false
                    if (!afterDeath(e.msg)) return@launch
                    errSince = 0L; lostSince = 0L; recovering = false; mediOn = false
                    svc.logRow("사망 대기 끝 → 처음부터 다시")
                    continue
                } catch (e: LeftNormal) {
                    guardOn = false
                    if (e.stop) {
                        svc.onHuntEnded(e.message.orEmpty(), false)
                        return@launch
                    }
                    if (e.safe) {
                        errSince = 0L
                        DLog.i("  노멀존에서 안전존으로 귀환 → 처음부터 다시")
                        continue
                    }
                    msg = e.message.orEmpty()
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
                DLog.i("⚠ 오류 (${sec}초째): $msg"); DLog.shot("error"); LiveLog.fail(svc, msg)
                if (now() - errSince >= ERR_LIMIT_MS) {
                    safeExit(msg)
                    return@launch
                }
                setStatus("⚠ $msg → 다시 시도 (${sec}초/30초)")
                if (guardedDelay(3000)) return@launch
            }
        }.also { running ->
            running.invokeOnCompletion { svc.checkingRejoin = false; debugRoundInterrupted() }
        }
    }

    fun stop() {
        Recorder.stop()
        job?.cancel()
        job = null
        setStatus("정지")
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
            pause(if (hold == 25L) 25 else if (hold < 400) 80 else 150)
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
    private suspend fun openTalk(tpl: String, required: Boolean = true): Hit? {
        repeat(3) { n ->
            if (!press(Spot.TALK_SCROLL, 0)) { if (required) throw Stop("말하는 두루마리 버튼을 정해 주세요") else return null }
            waitHit(tpl, 5000)?.let { return it }
            DLog.i("  말하는 두루마리 목록에서 [$tpl] 안 보임 (${n + 1}/3) — 최고 ${Vision.last[tpl]}")
            if (!waitIfBlack()) closeWindows()
        }
        DLog.shot("notfound_$tpl")
        return null
    }

    private fun needKeys(): Set<Key> =
        Spot.values().filter {
            it.isAction && it != Spot.BER && it != Spot.RETURN && it != Spot.BLUE_POTION
        }.map { p.key(it) }.filter { it.tpl != null }.toSet()

    private suspend fun locateKeys(full: Boolean = false) {
        val optional = mutableSetOf(fKey(p.slotTab))
        if (p.potionOn) optional.add(fKey(p.potionTab))
        for (s in listOf(Spot.BER, Spot.RETURN, Spot.BLUE_POTION)) {
            val k = p.key(s)
            if (k.tpl != null) optional.add(k)
        }
        findKeys(needKeys(), optional, full)
    }

    private fun teleBlocked(s: Spot, prepared: Boolean): Boolean {
        if (s != Spot.TELE) return false
        if (prepared) checkUrgent()
        val r = CaptureService.reading
        if (prepared) {
            if (huntGuard?.blocksEntryTele() == true) return true
            if (r == null || !r.atsField() || r.hp <= maxOf(3, p.hpReturn) || realNow() - r.at !in 0..500) return true
        }
        if (r?.zone != Zone.NORMAL && teleGate.allow(r, realNow())) return false
        DLog.i("  안전존 또는 귀환 직후 → 순간이동 건너뜀")
        return true
    }

    /**
     * 행동 실행: 정해 둔 퍼플 버튼을 누름 (위치 마커 모드면 마커).
     * 키가 '안 씀'이면 false.
     */
    internal suspend fun press(s: Spot, after: Long = 700, prepared: Boolean = false): Boolean {
        when (val k = p.key(s)) {
            Key.NONE -> return false
            Key.POS -> {
                if (!prepared && inSlot(s, k)) openTab()
                if (teleBlocked(s, prepared)) return false
                svc.tapSpot(s)
                if (s == Spot.TELE) noteDangerTap()
                DLog.i("  [${s.short}] 위치 마커")
            }
            else -> {
                var h = if (prepared) keyHit(k) else keys[k]
                if (h == null && !searching) { locateKeys(full = true); h = keys[k] }
                if (h == null && s == Spot.RETURN) return false   // 귀환 버튼이 없으면 여관열쇠로 (부른 쪽에서)
                if (h == null) throw Stop("퍼플 '${k.label}' 버튼을 화면에서 못 찾았어요. 퍼플 버튼 배치에 ${k.label}가 있는지, 설정의 ${s.label} 버튼을 확인해 주세요")
                if (!prepared && inSlot(s, k)) openTab()
                if (teleBlocked(s, prepared)) return false
                svc.tap(h.x, h.y)
                if (s == Spot.TELE) noteDangerTap()
                DLog.i("  [${s.short}] 퍼플 ${k.label}")
            }
        }
        if (s == Spot.RETURN || s == Spot.INN_KEY || s == Spot.BER) {
            noteDangerTap()
            teleGate.home(realNow())
            if (s == Spot.BER) berAt = now()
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
            pause(poll)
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
        val st = status; setStatus("화면이 검게 나와요. 대기 중")
        val end = now() + 60_000
        while (now() < end) {
            delay(500)
            if (!CaptureService.active) throw Stop("화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요")
            if (!screenBlack()) { DLog.i("  화면 돌아옴 → 다시 찾기"); setStatus(st); delay(1500); return true }   // [시간 필요] 화면이 막 돌아오면 덜 그려진 화면이 1~2장 옴
        }
        DLog.shot("black", force = true)
        throw Stop("화면이 1분 넘게 검게 나와요. 퍼플 화면이 꺼졌거나 다른 앱이 가렸어요")
    }

    // ---------- 전체 흐름 ----------
    private suspend fun run() {
        val pr0 = p
        val scr = Util.screenSize(svc)
        DLog.i("===== 시작 v${Updater.currentName(svc)} (빌드 ${Updater.currentCode(svc)}) 화면 ${scr.x}x${scr.y} · 키 " +
            Spot.values().filter { it.isAction }.joinToString(" ") { "${it.short}=${pr0.key(it).label}" } +
            " · 탭F${pr0.slotTab} MP귀환${pr0.mpReturn} HP귀환${pr0.hpReturn} 베르HP${pr0.berHp} 가득${pr0.mpFull} 장소${if (pr0.pcRoom) HuntPlaces.PC[pr0.pcDungeon].name else HuntPlaces.PORTAL[pr0.portalDungeon]} 텔포${pr0.teleIdleSec}s/${pr0.teleMaxSec}s HP텔포${pr0.teleHpDrop}%" +
            " 시간귀환${if (pr0.loopOnNow) "${pr0.loopMinNow}분" else "끔"}" +
            " 비상재개${if (pr0.urgentResume) "켬" else "끔"} 문제재개${if (pr0.troubleResume) "켬" else "끔"} 사망재개${if (pr0.deathResume) "켬" else "끔"}" +
            (if (pr0.debugNow) " 디버그모드" else "") +
            " · 파란물약 ${if (pr0.potionOn) "탭F${pr0.potionTab}" else "끔"}" +
            " · 구매: 축순 ${if (pr0.autoBuy) "${pr0.scrollMin}미만→${pr0.buyCount}" else "끔"} 순간이동 ${if (pr0.tpMagic) "마법" else if (pr0.tpOn) "${pr0.tpMin}미만→${pr0.tpKeep}" else "끔"} ${if (pr0.retClan) "혈맹귀환" else "귀환"} ${if (pr0.retOn) "${pr0.retMin}미만→${pr0.retKeep}" else "끔"}")
        var first = read()
        DLog.i("  첫 판독: ${first.text()}")
        DLog.shot("start", force = true)
        turnStartAt = now(); expStart = null
        locateKeys()
        noteStartKeys()
        first = read()
        DLog.i("  버튼 확인 뒤 판독: ${first.text()}")
        // 시작하면 먼저 ESC로 열린 창 모두 닫기
        setStatus("ESC로 창 모두 닫기")
        closeWindows()
        val lost = needKeys().filter { it !in keys }
        if (lost.isNotEmpty()) {
            throw Stop("퍼플 버튼을 못 찾았어요: ${lost.joinToString(", ") { it.label }}. 퍼플 버튼 배치를 확인하거나 설정에서 다른 키를 골라 주세요")
        }
        openTab()   // 다른 퀵슬롯 탭이 열려 있어도 맞춰 놓고 시작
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
        if (here.zone != Zone.COMBAT && !(here.zone == Zone.UNKNOWN && here.ats)) checkLevel()
        if (here.zone == Zone.SAFE) checkSlots()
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
        if (phase == Phase.ENTER && p.pcRoom) {
            goBack(urgent = trouble?.urgent == true)
            startRecover()
            phase = Phase.REST
        }
        trouble?.let { t ->
            if (phase == Phase.HUNT || phase == Phase.ENTER) {
                goBack(urgent = t.urgent)
                startRecover()
                phase = Phase.REST
            }
        }
        if (trouble == null && phase == Phase.HUNT && fieldRestock()) phase = Phase.REST
        while (true) {
            debugRoundStart()
            if (p.debugNow) check.off(Func.SOUL)
            phase = when (phase) {
                Phase.REST -> {
                    resumeCheck {
                        if (turn == 0 && !License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                        resumeStart(needKeys()) { locateKeys() }
                        rest()
                        restHp()
                        checkExpRecover("마을")   // 버프창에 경험치 복구 표시가 있으면 사냥 안 가고 멈춤 (Doo 12/23)
                        // MP 회복 → 순간이동·귀환 주문서(오렌 비우스)·축순(트리아 시장) 확인·구매 → 버프 → 축순
                        supply()
                        if (trouble != null) checkResumeStocks()
                        healBeforeGo()
                        if (meals.enabled(p.eatMeat)) feedBeforeDeparture()
                        buffs()
                        licJob?.join(); licJob = null
                        if (!License.canRun(svc)) throw Stop("🔑 ${License.statusText(svc)}")
                        // 개선용 자동 보내기: 켜면 매 턴 녹화해서 보냄 (최대 5판, 다 보내면 저절로 꺼짐)
                        val pp = p
                        if (!pp.debugNow && pp.admin && pp.fbOn && pp.fbLeft > 0 && !Recorder.on) {
                            pp.fbLeft = pp.fbLeft - 1
                            if (pp.fbLeft == 0) pp.fbOn = false
                            fbTurn = turn + 1
                            Recorder.armed = true; Recorder.start(svc)
                            DLog.i("  🎥 개선용 녹화 시작 (${fbTurn}번째 턴)")
                        }
                        healBeforeGo()
                        resumeDone()
                    }
                    Phase.GO
                }
                Phase.GO, Phase.ENTER -> {
                    telePrepared = false
                    confirmedAt = null
                    guardOn = true; guardHp = -1; lowHits = 0
                    try {
                        enterHunt(p.pcRoom, phase == Phase.GO, { pcGo() }, { teleport() }, { enter() })
                        mark(Func.ENTER, true, "사냥터 입장")
                        entryTries.reset()
                        Phase.HUNT
                    } catch (e: EntryFail) {
                        mark(Func.ENTER, false, e.msg)
                        quickReturn("입장 실패")
                        entryFailed(e.msg)
                    } catch (e: LeftNormal) {
                        guardOn = false
                        mark(Func.ENTER, false, e.message.orEmpty())
                        if (e.stop) {
                            if (!p.troubleResume) throw e
                            noteTrouble(e.why)
                            goBack(fromTown = e.safe)
                            startRecover()
                            Phase.REST
                        } else {
                            if (!e.safe) quickReturn("노멀존")
                            entryFailed(e.message.orEmpty())
                        }
                    } catch (d: Danger) {
                        guardOn = false
                        mark(Func.ENTER, false, "피격 HP ${d.hp}%")
                        // '발을 내딛는다'를 누르고 2.5초~10초가 지났는데도 아직 오렌 설벽(노멀존)에서 맞는 중 = 들어가지 못함 → ATS 이용 시간 끝
                        // (누르자마자 맞은 건 아직 이동 전일 수 있음 — 12/21 0.3초 만에 맞고 '시간 초과'로 잘못 끝남, 채팅엔 299분 남음)
                        val since = now() - stepAt
                        if (since in 2_500 until 10_000 && read().zone == Zone.NORMAL) timeOver()
                        escape(d.hp)
                        Phase.REST
                    } finally {
                        guardOn = false
                        CaptureService.fastUntil = 0
                    }
                }
                Phase.HUNT -> {
                    huntStartAt = now()
                    debugHuntStart()
                    backFromTown = false
                    urgentBack = try { hunt(); false } catch (u: Urgent) {
                        noteTrouble(u.why, urgent = true)
                        setStatus("${u.why} → 바로 귀환"); true
                    } catch (t: Trouble) {
                        noteTrouble(t.why)
                        backFromTown = CaptureService.reading?.zone == Zone.SAFE
                        setStatus("${t.why} → 귀환")
                        false
                    } catch (e: LeftNormal) {
                        if (e.stop) {
                            if (!p.troubleResume) throw e
                            noteTrouble(e.why)
                        }
                        backFromTown = e.safe
                        setStatus("사냥터 밖 노멀존 → 귀환")
                        false
                    } finally {
                        try {
                            saveUndead()
                        } finally {
                            debugHuntEnd()
                            endGuard()
                        }
                    }
                    huntEndAt = now(); CaptureService.wantAt = realNow(); Phase.BACK
                }
                Phase.BACK -> {
                    // 무게 50% 이상이면 날빠 팔고 여관으로 (HP 위험이면 건너뛰고 바로 여관열쇠, 날빠는 다음 귀환 때)
                    val urgent = urgentBack; urgentBack = false
                    var sold = false
                    if (p.sellNalppa && !urgent) {
                        val w = withBarHidden { withContext(Dispatchers.Default) { Vision.readWeight() } }
                        DLog.i("  무게 ${w ?: "?"}% (${Vision.last["WEIGHT"]})")
                        if (w != null && w >= 50) {
                            sellNalppa(); sold = true
                        }
                    }
                    debugHome { goBack(fromTown = sold || backFromTown, urgent = urgent) }
                    backFromTown = false
                    // 여관 도착 즉시 마나 세트 + 메디 (경험치 기록·서버 확인은 그 다음)
                    startRecover()
                    turn++
                    debugRoundEnd(turn, (huntEndAt - huntStartAt).coerceAtLeast(0L))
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
                    // 기록은 덤 → 실패해도 사냥은 계속 (멈춤·취소만 그대로 전달)
                    try {
                        val e0 = expStart
                        val e1 = if (e0 != null) readExpStable() else null
                        val g = if (e0 != null && e1 != null) Report.gain(e0, e1) else null   // 줄었으면 판독 실수 → 기록 안 함
                        RoundLog.turn(svc, turn, now() - turnStartAt, (huntEndAt - huntStartAt).coerceAtLeast(0), g, e0, e1)
                        if (e1 != null) checkExpLoss(e1, died = false)
                        if (e0 != null && e1 != null && g != null) {
                            val turnMs = now() - turnStartAt; val huntMs = (huntEndAt - huntStartAt).coerceAtLeast(0)
                            Report.add(svc, Report.Turn(System.currentTimeMillis(), turnMs, huntMs, g, e0, e1))
                            DLog.i("  " + Report.logLine(e0, e1, g, "턴", turnMs, huntMs))
                        } else if (e0 != null && e1 != null) DLog.i("  리포트: 경험치가 줄어 보임 ${e0.text()} → ${e1.text()} → 기록 안 함")
                    } catch (e: CancellationException) { throw e } catch (e: Stop) { throw e } catch (e: Exception) {
                        DLog.i("  리포트 실패 → 기록 없이 계속: $e")
                    }
                    turnStartAt = now(); expStart = null
                    checkLevel()
                    if (p.maxTurns in 1..turn) throw Stop("목표 ${turn}턴 완료", done = true)
                    Phase.REST
                }
            }
            errSince = 0L   // 단계를 하나 끝냄 = 정상 → 오류 시간 초기화
        }
    }

    /** 이동·입장 중 맞음 → 여관으로 피신 (여관열쇠 → 없으면 말하는 두루마리로 말섬 여관 가서 열쇠 사서 방으로) */
    private suspend fun escape(hp: Int) = goingHome { escapeBody(hp) }

    private suspend fun escapeBody(hp: Int) {
        setStatus("턴 ${turn + 1} · HP 감소(${hp}%) → 여관으로 피신")
        DLog.i("  이동 중 HP ${hp}% → 여관으로 피신"); DLog.shot("escape", force = true)
        // 베르를 눌렀으면 마을(안전존)에 도착 → 마을에서 여관열쇠 쓰는 흐름으로
        val bered = now() - berAt < 5000 && waitFor(4000) { it.zone == Zone.SAFE }
        goBack(fromTown = bered, urgent = !bered)
        startRecover()
    }

    // ---------- 정비 ----------
    private var restRoom = false

    private fun mpSure(r: Reading) = !hpSeen || r.hp > 3

    private suspend fun rest() {
        val pr = p
        // 시작은 지능 세트로 가정. MP가 가득이면 세트 안 바꾸고 바로 출발,
        // 모자라면 마나회복 세트로 한 번 바꾸고 → 가득 차면 지능 세트로 바꾼 뒤 축순
        val first = read()
        if (mpSure(first) && first.mp >= pr.mpFull) {
            recovering = false
            if (manaSet) { DLog.i("  MP 가득 → 지능 세트로"); switchSet(1) }
            else DLog.i("  MP 가득 ${first.mp}% → 세트 그대로(지능) 바로 출발")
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
            restRoom = inRoom()
            try {
                restReady = true
                svc.live.sync()
            while (true) {
                pause(1000)   // [시간 필요] MP 회복 확인 간격 (메디테이션)
                checkPotion()
                val r = CaptureService.reading
                if (r == null || !mpSure(r)) {
                    full = 0
                    if (now() > end) throw Stop("MP가 ${pr.restMaxMin}분 안에 다 차지 않았어요")
                    continue
                }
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
                    if (++recast > 3) throw Stop("MP가 오르지 않아요. 메디테이션 버튼을 확인해 주세요")
                    press(Spot.MEDITATE, 1500)   // [시간 필요] 메디테이션 다시 시전
                    bestAt = now()
                }
                if (now() > end) throw Stop("MP가 ${pr.restMaxMin}분 안에 다 차지 않았어요")
            }
            } finally {
                restReady = false
                restRoom = false
                svc.live.sync()
            }
            // 가득 참 → 지능 세트로 되돌리고 출발
            if (manaSet) { setStatus("턴 ${turn + 1} · 지능 세트"); switchSet(1) }
        }
    }

    /** HP가 [DEPART_HP]% 이상이어야 출발. 문제로 돌아온 뒤에는 귀환 HP에 맞춰 더 높을 수 있음 */
    private suspend fun restHp() {
        val pr = p
        waitDepartHp(pr.restMaxMin, if (trouble != null) resumeHpGoal(pr.hpReturn) else DEPART_HP)
    }

    /** 구매·버프를 하는 동안 맞았을 수 있음 → 출발 직전에 HP를 다시 보고, 모자라면 여관방에서 채움 */
    private suspend fun healBeforeGo() {
        val goal = if (trouble != null) resumeHpGoal(p.hpReturn) else DEPART_HP
        if (departHpNow(goal)) return
        DLog.i("  출발 직전 HP ${CaptureService.reading?.hp ?: "?"}% → 여관에서 회복한 뒤 출발")
        if (!inRoom()) goBack(fromTown = true)
        restHp()
    }

    /** 입장에 실패하고 귀환한 뒤: 5초 뒤 다시, 3번째면 여관에서 5분 쉬고 준비부터, 또 3번이면 멈춤 */
    private suspend fun entryFailed(why: String): Phase {
        guardOn = false
        val next = entryNext(why) { quickReturn("마을 확인 안 됨") }
        if (next == EntryNext.AGAIN) {
            DLog.i("  입장 실패 ${entryTries.fails}/${EntryTries.LIMIT} → 5초 뒤 다시 ($why)")
            waitInTown(EntryTries.AGAIN_MS, "입장 실패 ${entryTries.fails}/${EntryTries.LIMIT} · 다시 입장")
            healForRetry()
            return Phase.GO
        }
        if (!inRoom()) goBack(fromTown = true)
        startRecover()
        waitInTown(EntryTries.REST_MS, "입장 3번 실패 · 다시 시작")
        return Phase.REST
    }

    /** 입장에 실패하고 다시 가기 전: HP가 모자라면 여관방에서 채움 */
    private suspend fun healForRetry() {
        CaptureService.wantAt = realNow()
        pause(300)
        val hp = read().hp
        if (hp >= DEPART_HP) return
        DLog.i("  HP $hp% → 여관에서 회복한 뒤 다시 입장")
        if (!inRoom()) goBack(fromTown = true)
        restHp()
    }

    // ---------- 여관에서 파란물약 (Doo 12/24). 사냥터에서는 게임 ATS가 스스로 먹음 ----------
    /** 이 시각 전에는 다시 보지 않음 */
    private var potionNext = 0L
    /** 화면 판독 (시험에서 바꿔 끼움) */
    internal var potionState: suspend () -> BluePotion.State = { withContext(Dispatchers.Default) { Vision.bluePotion(svc) } }
    internal var tabNow: suspend () -> Int? = { withContext(Dispatchers.Default) { Vision.slotTab(svc) } }

    /** 여관방에서 MP를 채우는 동안 5초마다: 파란물약이 꺼져 있으면 먹음. 못 먹었으면 1분 뒤 다시 */
    private suspend fun checkPotion() {
        val pr = p
        if (!pr.potionOn || pr.key(Spot.BLUE_POTION) == Key.NONE || now() < potionNext) return
        potionNext = now() + 5_000
        if (!potionOff() || !(restRoom || inRoom())) return
        if (!drinkPotion()) potionNext = now() + 60_000
    }

    /** 새 화면 두 장에서 이어서 꺼짐 (효과가 바뀌는 순간·덜 그려진 화면을 믿지 않음) */
    private suspend fun potionOff(): Boolean {
        repeat(2) { CaptureService.wantAt = realNow(); pause(350); if (potionState() != BluePotion.State.OFF) return false }
        return true
    }

    /**
     * 파란물약 탭 → 단축키 → 쓰던 탭. 켜진 것을 봤으면 true.
     * 탭이 안 바뀐 채 누르면 다른 물건(기본 F10 = 여관열쇠)이 눌리므로, 탭이 열린 것을 본 뒤에만 누름
     */
    internal suspend fun drinkPotion(): Boolean {
        val pr = p; val k = pr.key(Spot.BLUE_POTION)
        val h = if (k == Key.POS) null else keyHit(k)
        if (k != Key.POS && h == null) { warnOnce("potionKey", "파란물약을 못 먹었어요. 퍼플에서 ${k.label} 버튼을 못 찾았어요"); return false }
        setStatus("턴 ${turn + 1} · 파란물약")
        DLog.i("  파란물약 꺼짐 (${Vision.last["BLUE"]}) → F${pr.potionTab} 탭 · ${k.label}")
        val opened = showTab(pr.potionTab)
        if (opened) {
            if (h == null) svc.tapSpot(Spot.BLUE_POTION) else svc.tap(h.x, h.y)
            pause(300)   // [시간 필요] 누른 것이 게임에 들어가기 전에 탭을 바꾸지 않게
        }
        if (!showTab(pr.slotTab)) DLog.i("  F${pr.slotTab} 탭으로 돌아온 것을 확인 못 함 (단축키마다 탭을 다시 누름)")
        if (!opened) { warnOnce("potionTab", "파란물약을 못 먹었어요. 퀵슬롯 F${pr.potionTab} 탭이 안 열려요"); return false }
        val on = waitUntil(3000, 300) { potionState() == BluePotion.State.ON }
        DLog.i("  파란물약 ${if (on) "켜짐 ✓" else "켜진 것이 안 보임"} (${Vision.last["BLUE"]})")
        if (!on) warnOnce("potionOff", "파란물약을 눌렀는데 켜지지 않았어요. F${pr.potionTab} 탭 ${k.label} 칸과 남은 개수를 확인해 주세요")
        return on
    }

    /** 퀵슬롯 탭 [n]을 누르고 열린 것을 화면에서 확인 (최대 3번) */
    private suspend fun showTab(n: Int): Boolean {
        val h = keyHit(fKey(n)) ?: return false
        repeat(3) {
            svc.tap(h.x, h.y); CaptureService.wantAt = realNow(); pause(TAB_GAP)
            if (waitUntil(1000) { tabNow() == n }) return true
        }
        return false
    }

    /** 버프 (주문서 구매 뒤, 축순 이동 직전 — 버프 시간이 아깝지 않게) */
    private suspend fun buffs() {
        val pr = p
        for (b in Spot.BUFFS) if (press(b, 0)) { setStatus(b.label); pause(pr.buffGap.toLong()) }   // [시간 필요] 버프 시전·재사용 간격 (설정값)
    }

    // ---------- 날빠 판매 (요정사냥과 같은 방식) ----------
    /** 말하는 두루마리 › [오렌] 텔레포터 → 잡화상 비우스 → Sell → 목록을 3번 넘기며 '날이 빠진 무기' 줄마다 ▲ → Sell. 실패해도 사냥은 계속 */
    private suspend fun sellNalppa() {
        val t = "턴 ${turn + 1} · 날빠 판매"
        if (!openBius(t)) return
        // Sell → 판매 목록
        setStatus("$t · Sell")
        // Sell 누름 → 판매 목록(아래 'Sell' 버튼)이 보이면 바로. 안 열리면 다시 (최대 3번)
        val listed = retryUntil("Sell → 판매 목록", 5000, act = {
            waitHit("SELL_BTN", 4000)?.let { svc.tap(it.x, it.y) }
        }) { find("SELL_OK") != null }
        if (!listed) { noteFail("날빠 판매 실패 · 판매 목록이 안 열림 (Sell 버튼 ${Vision.last["SELL_BTN"]})"); DLog.shot("sell_nolist"); closeWindows(); return }
        val sold = markSellRows(if (p.sellMamul) listOf("SELL_ROW", "SELL_ROW2") else listOf("SELL_ROW"), t)
        val rows = sold["SELL_ROW"] ?: 0; val mamul = sold["SELL_ROW2"] ?: 0
        if (rows + mamul == 0) { DLog.i("  날빠·마물 없음 — 판매 안 함"); closeWindows(); return }
        setStatus("$t · 날빠 $rows · 마물의 기운 $mamul")
        val ok = find("SELL_OK")
        if (ok == null) { noteFail("날빠 판매 실패 · 목록 아래 'Sell' 못 찾음"); closeWindows(); return }
        svc.tap(ok.x, ok.y)
        // 판매 목록이 닫히면 바로 (예전: 1.2초 고정 + 3초)
        waitUntil(5000, 250) { find("SELL_OK") == null }
        if (find("SELL_OK") == null) DLog.i("  날빠 ${rows}개 · 마물의 기운 ${mamul}줄 판매 완료")
        else { noteFail("날빠 판매 확인 안 됨 (목록이 안 닫힘)"); DLog.shot("sell_noclose"); closeWindows() }
    }

    // ---------- 순간이동·귀환 주문서 자동 구매 (턴사냥 전용, Doo 12/22) ----------
    // 여관 MP 회복 → 개수 확인 → 모자란 것만 오렌 비우스에서 한 번에 구매 → 버프 → 축순 이동

    /** 이번 실행에서 이미 남긴 안내 (같은 안내 반복 안 함) */
    private val warned = HashSet<String>()
    private fun warnOnce(key: String, msg: String, crops: List<android.graphics.Bitmap> = emptyList()) { if (warned.add(key)) noteFail(msg, crops) }

    /** 주문서 구매 중이고 비우스 앞에 있음 */
    private var nearBius = false

    /** 그 칸의 개수를 읽어 살 개수를 정함 ([less]개 미만이면 [keep]개까지). 못 읽었거나 충분하면 0 */
    private fun buyNeed(name: String, slot: Int, have: SlotNum.Range, less: Int, keep: Int): Int {
        stockRead(name, have)
        if (have.empty) stopIfBoughtEmpty(name)
        if (skipUnclearStock(name, have)) return 0
        val n = buyCount(have, less - 1, keep)
        DLog.i("  $name F${p.slotTab} 탭 F$slot · 개수 $have · 구매 ${n ?: "불명"}")
        return when {
            n == null -> { noteUnread(name, have); 0 }
            n == 0 -> { DLog.i("  $name ${have}장 (${less}장 미만이면 구매) → 안 삼"); 0 }
            else -> n
        }
    }

    /** 다시 읽기: 다른 탭이 열려 있어도 맞게 탭부터 누름 */
    private suspend fun readSlotAgain(slot: Int, what: String): SlotNum.Range { openTab(); pause(300); return readSlotRange(slot, what) }

    /** 턴사냥은 정한 탭 하나([Prefs.slotTab])만 씀. [시간 필요] 0.3초: 다른 탭이었으면 칸이 바뀌는 시간 */
    override suspend fun readTab(tab: Int, slots: List<Pair<Int, String>>): List<SlotNum.Range> { openTab(); pause(300); return readSlotRanges(slots) }

    private suspend fun checkResumeStocks() {
        val pr = p
        val scrollSlot = pr.key(Spot.TELEPORT).slot.takeIf { pr.autoBuy && !pr.pcRoom }
        val tpSlot = pr.key(Spot.TELE).slot ?: 11
        val retSlot = pr.key(Spot.BER).slot ?: pr.key(Spot.RETURN).slot ?: 12
        val asks = buildList {
            if (pr.tpOn && !pr.tpMagic) add(tpSlot to "순간이동")
            if (pr.retOn) add(retSlot to "귀환")
            if (scrollSlot != null) add(scrollSlot to "축순")
        }
        if (asks.isEmpty()) return

        suspend fun short(): List<String> {
            val counts = readTab(pr.slotTab, asks)
            return asks.mapIndexedNotNull { i, (_, name) ->
                val (min, keep) = when (name) {
                    "순간이동" -> pr.tpMin to pr.tpKeep
                    "귀환" -> pr.retMin to pr.retKeep
                    else -> pr.scrollMin to pr.buyCount
                }
                val n = counts.getOrNull(i)?.let { buyCount(it, min - 1, keep) }
                if (n == null) DLog.i("  재개 점검 · $name 개수를 못 읽음")
                if ((n ?: 0) > 0) name else null
            }
        }

        if (short().isEmpty()) return
        pause(1500)
        val missing = short()
        if (missing.isNotEmpty()) throw Stop("물품이 모자라요: ${missing.joinToString(", ")}")
    }

    private var meals = Meals()

    private suspend fun mealFrame(): Boolean {
        val seq = CaptureService.seq
        nextFrame(seq, 900)
        return seq != CaptureService.seq && safeForMeat()
    }

    private suspend fun feedBeforeDeparture() {
        if (!safeForMeat()) {
            DLog.i("고기 건너뜀 · 안전존 미확인")
            return
        }
        val a = if (mealFrame()) Vision.hunger(svc) else null
        val b = if (mealFrame()) Vision.hunger(svc) else null
        if (a == 100 && b == 100) return
        if (a == null || !hungry(a, b)) {
            // 아직 아무것도 누르지 않았으므로 실패 횟수에 넣지 않는다
            DLog.i("고기 건너뜀 · 배고픔 판독 불명 $a / $b")
            return
        }
        DLog.i("배고픔 $a% · 고기 19개 구매 시작")
        val bought = safeForMeat() && buyMeat()
        closeBuyList()
        val bites = Bites()
        val result = when {
            !bought -> "구매 확인 실패"
            !safeForMeat() || find("ARROW_BUY_OK") != null -> "구매 창 또는 안전존 확인 실패"
            !openInv() -> "가방 열기 실패"
            else -> eatBag(bites)
        }
        closeInv()
        if (safeForMeat()) {
            tapChat()
            pause(450)
        }
        val after = if (mealFrame()) Vision.hunger(svc) else null
        meals.finish(a, after, result == null || bites.full)
        DLog.i("고기 ${bites.taps}회 · 배고픔 ${after ?: "?"}% · ${result ?: "완료"}" +
            if (!meals.enabled(true)) " · 이번 실행은 더 시도하지 않음" else "")
    }

    private suspend fun inventoryKey() = withContext(Dispatchers.Default) {
        Vision.inventoryKey(svc, p.keyScale)
    }

    private suspend fun openInv(): Boolean {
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

    private suspend fun closeInv() {
        repeat(3) {
            val close = find("INV_CLOSE") ?: return
            val key = if (it == 0) inventoryKey() ?: close else close
            svc.tap(key.x, key.y)
            pause(500)
        }
        if (find("INV_CLOSE") != null) closeWindows()
    }

    /** 위/아래 화살표 한 줄씩. 두 번 연속으로 목록이 멈춰야 끝으로 본다. */
    private suspend fun invScroll(top: Boolean): Boolean? {
        val (x, y) = Vision.toDev(1862f, if (top) 53f else 590f)
        repeat(2) {
            if (!safeForMeat() || find("INV_CLOSE") == null) return null
            val before = Vision.bagGrid() ?: return null
            svc.tap(x, y)
            pause(330)
            if (!mealFrame()) return null
            val after = Vision.bagGrid() ?: return null
            if (before.indices.count { i -> abs((before[i] and 255) - (after[i] and 255)) > 24 } > 45) return true
        }
        return false
    }

    private suspend fun meatIcons() = withContext(Dispatchers.Default) {
        Vision.findAll(svc, "INV_MEAT").filter {
            val (x, y) = Vision.toCanon(it.x, it.y)
            (0..3).any { col -> abs(x - 1582 - 72 * col) < 13 } &&
                (0..7).any { row -> abs(y - 72 - 72 * row) < 13 }
        }
    }

    private suspend fun eatBag(bites: Bites): String? {
        val (x, y) = Vision.toDev(1861f, 80f)
        if (!safeForMeat()) return "안전존 아님"
        svc.tap(x, y)
        pause(400)
        var rows = 0
        while (invScroll(true) ?: return "목록 판독 실패") if (++rows > 180) return "맨 위 확인 실패"
        return object : MeatBag() {
            override suspend fun frame() = mealFrame() && find("INV_CLOSE") != null
            override suspend fun icons() = meatIcons()
            override suspend fun gone(hit: Hit) = waitTipGone(hit)
            override suspend fun tip(hit: Hit) = Vision.meatTip(svc, hit)
            override suspend fun scroll() = invScroll(false)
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

    private suspend fun supply() {
        nearBius = false
        checkSlots()
        val pr = p
        // 사냥터를 PC방으로 가면 축순은 안 씀
        val scrollSlot = pr.key(Spot.TELEPORT).slot.takeIf { pr.autoBuy && !pr.pcRoom }
        val tpOn = pr.tpOn && !pr.tpMagic
        if (!tpOn && !pr.retOn && scrollSlot == null) return
        val items = ArrayList<BiusItem>()
        // 쓰는 키와 같은 칸에서 개수 확인 (퀵슬롯 칸이 아니면 예전처럼 F11·F12)
        val tpSlot = pr.key(Spot.TELE).slot ?: 11; val retSlot = pr.key(Spot.BER).slot ?: pr.key(Spot.RETURN).slot ?: 12
        // 셋 다 같은 탭이라 한 번에 읽음
        val asks = buildList { if (tpOn) add(tpSlot to "순간이동"); if (pr.retOn) add(retSlot to "귀환"); if (scrollSlot != null) add(scrollSlot to "축순") }
        val counts = asks.map { a -> a.second }.zip(readTab(pr.slotTab, asks)).toMap()
        // 순간이동 (F11): 마법이면 확인도 구매도 안 함
        if (tpOn) {
            val tp = counts.getValue("순간이동")
            stockRead(Goods.TP.label, tp)
            if (tp.empty) stopIfBoughtEmpty(Goods.TP.label)
            if (skipUnclearStock(Goods.TP.label, tp)) {
                DLog.i("  순간이동 주문서 F${pr.slotTab} 탭 F$tpSlot · 이번 구매 건너뜀")
            } else if (!tp.known) {
                // 아이콘은 있는데 숫자가 없음 → 0장이 아니라 못 읽었거나 마법 → 사지 않음 (Doo 12/23)
                warnOnce("tpNoNum", "F${tpSlot} 칸에 순간이동 주문서 숫자가 안 보여서 안 샀어요. 순간이동 마법이라면 설정에서 '순간이동 마법'으로 바꿔 주세요", listOfNotNull(Vision.cropSlots()))
            } else {
                val n = buyNeed(Goods.TP.label, tpSlot, tp, pr.tpMin.coerceAtLeast(1), pr.tpKeep)
                if (n > 0) items += BiusItem(pr.tpKeep, Goods.TP, tp.exact, n.coerceAtMost(BIUS_MAX), pr.slotTab, tpSlot)
            }
        }
        // 귀환 (F12 = 베르)
        if (pr.retOn) {
            val ret = counts.getValue("귀환"); val goods = if (pr.retClan) Goods.CRET else Goods.RET
            val n = buyNeed(goods.label, retSlot, ret, pr.retMin, pr.retKeep)
            if (n > 0) items += BiusItem(pr.retKeep, goods, ret.exact, n.coerceAtMost(BIUS_MAX), pr.slotTab, retSlot)
        }
        // 축순: 떨어지기 전에 미리 (Doo 12/23)
        val scroll = counts["축순"]
        val scrollNeed = if (scroll == null || scrollSlot == null) 0 else buyNeed("축순", scrollSlot, scroll, pr.scrollMin, pr.buyCount)
        if (items.isNotEmpty()) {
            setStatus("턴 ${turn + 1} · 주문서 구매 (${items.joinToString(" · ") { it.goods.label }})")
            if (!openBius("주문서 구매")) {
                closeWindows()
                checkBiusArrivalFailure(items)
                noteFail("주문서 구매 실패 · 비우스 이동 실패 → 이번 구매 건너뜀")
            } else {
                nearBius = true
                try {
                    buyAllAtBius(items)
                } finally {
                    nearBius = false
                }
                closeWindows()
            }
        }
        if (scrollNeed > 0) buyScrollsOrStop(scroll?.exact, scrollNeed, must = scroll?.empty == true)
    }

    /**
     * 사냥터에서 시작했는데 귀환 주문서가 0개 → 말하는 두루마리로 오렌 비우스에서 사고 여관부터 (Doo 12/29).
     * 자동 구매나 말하는 두루마리를 안 쓰거나, HP가 낮으면 false (평소처럼 사냥 관리가 처리)
     */
    private suspend fun fieldRestock(): Boolean {
        val pr = p
        val slot = pr.key(Spot.BER).slot ?: pr.key(Spot.RETURN).slot ?: return false
        if (!pr.retOn || pr.retMin <= 0 || pr.key(Spot.TALK_SCROLL) == Key.NONE) return false
        if (read().hp <= pr.hpReturn) return false
        val returnGoods = if (pr.retClan) Goods.CRET else Goods.RET
        repeat(2) {
            val count = readSlotAgain(slot, "귀환")
            stockRead(returnGoods.label, count)
            if (!count.empty) return false
        }
        DLog.i("  사냥터에서 시작 · 귀환 주문서 0개 → 오렌에서 구매")
        if (!goingHome { openBius("귀환 주문서 구매") }) {
            closeWindows()
            goBack(urgent = true)
            throw Stop("귀환 주문서가 없는데 오렌에서 사지 못해 여관으로 피하고 멈췄어요. 말하는 두루마리를 확인해 주세요", fatal = true)
        }
        nearBius = true
        try {
            val goods = if (pr.retClan) Goods.CRET else Goods.RET
            if (goods.label in pr.emptyBoughtLabels() || !slotsChecked) {
                closeWindows()
                goingHome { checkSlots() }
                val current = readSlotAgain(slot, "귀환")
                stockRead(goods.label, current)
                if (current.empty) stopIfBoughtEmpty(goods.label)
                if (current.empty && !skipUnclearStock(goods.label, current)) {
                    goingHome { buyAllAtBius(listOf(BiusItem(pr.retKeep, goods, 0, pr.retKeep.coerceAtMost(BIUS_MAX), pr.slotTab, slot))) }
                } else {
                    DLog.i("  ${goods.label} F${pr.slotTab} 탭 F$slot · 오렌 재확인 $current → 구매 건너뜀")
                }
            } else {
                goingHome { buyAllAtBius(listOf(BiusItem(pr.retKeep, goods, 0, pr.retKeep.coerceAtMost(BIUS_MAX), pr.slotTab, slot))) }
            }
        } finally { nearBius = false }
        closeWindows()
        goBack(fromTown = true)
        startRecover()
        return true
    }

    /** 말하는 두루마리 › [오렌] 텔레포터 → 잡화상 비우스 대화창이 열리면 true. [nearBius]면 이동은 건너뜀 (날빠 판매·주문서 구매 같이 씀) */
    private suspend fun openBius(t: String): Boolean {
        if (find("BIUS_TITLE") != null) return true
        // 이번 구매에서 이미 비우스와 대화했으면 아직 그 자리 → 두루마리로 다시 이동하지 않고 바로 눌러 봄
        if (nearBius && !elsewhere(Place.OREN)) {
            svc.tapSpot(Spot.BIUS)
            if (waitHit("BIUS_TITLE", 3000) != null) return true
            nearBius = false
        }
        var arrived = false
        for (n in 0 until 2) {
            setStatus("$t · 말하는 두루마리 → [오렌] 텔레포터")
            if (p.key(Spot.TALK_SCROLL) == Key.NONE) { DLog.i("  $t 건너뜀 — 말하는 두루마리 키 없음"); return false }
            val from = placeNow()
            val town = openTalk("TALK_TOWN", required = false)
            if (town == null) { DLog.i("  말하는 두루마리에서 '[오렌] 텔레포터'를 못 찾음 → $t 건너뜀"); closeWindows(); return false }
            svc.tap(town.x, town.y)
            // '오렌 마을' 이름이 새로 보이면 도착한 것 → 바로 진행. 이름으로 모르면(못 읽음·원래 오렌) 예전처럼 talkWait 만큼 기다림
            val how = arriveAt(Place.OREN, from)
            if (how != null) { settle(how); arrived = true; break }
            closeWindows()
        }
        if (!arrived) { noteFail("$t 실패 · 오렌 이동 실패"); return false }
        for (n in 0 until 3) {
            setStatus("$t · 잡화상 비우스 대화 (${n + 1}/3)")
            // 오렌 텔레포터 도착 위치가 늘 같아서 비우스는 좌표로 누름 ([위치] › '비우스'로 조정)
            svc.tapSpot(Spot.BIUS)
            if (waitHit("BIUS_TITLE", 3000) != null) return true
            closeWindows()
        }
        noteFail("$t 실패 · 비우스 대화창이 안 열림"); closeWindows()
        return false
    }

    /** 마을 도착을 확인한 뒤 화면이 자리 잡을 시간: 이름으로 확인했으면 짧게, 아니면 설정의 '말하는 두루마리 이동 대기' */
    private suspend fun settle(how: Arrival.How?) = pause(if (how == Arrival.How.NAME) minOf(700L, p.talkWait.toLong()) else p.talkWait.toLong())

    // ---------- 이동 ----------
    private suspend fun teleport() {
        var noList = 0
        var bought = false
        repeat(4) {
            setStatus("턴 ${turn + 1} · 축순 이동")
            press(Spot.TELEPORT, 0)
            val top = bookmarkTop(4500)
            val listed = top && click(Spot.BOOKMARK, 1500, 0, fallback = false, double = true)
            if (!listed) {
                noList++
                // 축순을 눌러도 기억 목록이 2번 안 뜸 → 축순이 없는 것 → 구매 (한 번만)
                if (noList >= 2 && p.autoBuy && !bought) {
                    bought = true
                    closeWindows()
                    // 축순 칸에 남아 있거나 못 읽으면 사지 않음 (칸을 모르는 키면 예전처럼 없는 것으로 봄)
                    val have = p.key(Spot.TELEPORT).slot?.let { readSlotAgain(it, "축순") }
                    if (have != null) {
                        stockRead("축순", have)
                        if (have.empty) stopIfBoughtEmpty("축순")
                        if (skipUnclearStock("축순", have)) return@repeat
                    }
                    if (have == null || have.empty) {
                        DLog.i("  축순 기억 목록이 2번 안 열림 → 축순이 없음 → 구매")
                        buyScrollsOrStop(have?.let { 0 }, p.buyCount, must = true)
                    } else noteFail("축순이 ${have}장인데 기억 목록이 안 열림 → 구매 안 함", listOfNotNull(Vision.cropSlots()))
                    return@repeat
                }
                if (top && (bought || !p.autoBuy)) svc.doubleTapSpot(Spot.BOOKMARK) else return@repeat
            }
            // 존 글자가 바뀌면 이동 끝. 노멀존은 바로 진행: 포탈 앞엔 적이 기다리고, 이전 화면이 남아 있어도 이름표가 또렷해야(흐리면 두 장에서 보여야) 누름 (예전: 0.4초 확인 + 0.4초 고정)
            // 전투존은 '이미 사냥터 안'으로 보고 입장을 건너뛰므로 잠깐 더 확인
            CaptureService.wantAt = realNow()
            if (waitFor(10_000, 150) { CaptureService.wantAt = realNow(); it.zone == Zone.NORMAL || it.zone == Zone.COMBAT }) {
                portalClock.arrived(now())
                if (CaptureService.reading?.zone == Zone.COMBAT) pause(400)
                return
            }
        }
        throw Stop("축순 이동이 안 돼요. 축순 버튼(F6)·기억 목록 첫 줄을 확인해 주세요")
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
                pause(after); return true
            }
            if (now() >= end) break
            pause(150)
        }
        DLog.i("  [$name] 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("buy_$name")
        if (waitIfBlack()) return tapTpl(name, timeout, after, double)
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

    override suspend fun closeWindows() {
        // [시간 필요] ESC 두 번 사이 0.4초: 겹친 창을 하나씩 닫는 키 입력 간격 (열린 창을 알아볼 공통 표시가 없음)
        keys[Key.ESC]?.let { svc.tap(it.x, it.y); pause(400); svc.tap(it.x, it.y); pause(400) }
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
        val tria = openTalk("TALK_TRIA") ?: return null
        svc.tap(tria.x, tria.y)
        // '트리아 마을' 이름으로 도착 확인. 다른 마을에 그대로면 상점 검색 자리를 누르지 않음 (캐릭터가 엉뚱한 데로 걸어감)
        val how = arriveAt(Place.TRIA, from)
        if (how == null && elsewhere(Place.TRIA)) { DLog.shot("tria_fail"); closeWindows(); return null }
        settle(how)
        setStatus("축순 구매 · 상점 검색 열기")
        var opened = false
        repeat(3) {
            if (opened) return@repeat
            svc.tapSpot(Spot.SHOP_NPC)
            opened = waitTpl("SHOP_SEARCH", 3000)
        }
        if (!opened) { DLog.i("  상점 검색 창이 안 열림 (위치 › 여관 가기 › '상점검색' 마커 확인)"); DLog.shot("buy_nosearch"); return null }
        setStatus("축순 구매 · '순간이동' 검색")
        if (!tapTpl("SHOP_SEARCH", 3000, 0)) return null   // 다음 typeText가 입력칸을 확인 (예전: 0.5초 고정)
        if (!typeText("순간이동")) return null
        if (!tapTpl("SUG_SCROLL", 5000, 0)) return null   // 다음 단계가 '축복전체 ▾'를 확인 (예전: 0.9초 고정)
        setStatus("축순 구매 · 축복만 보기")
        // '축복전체 ▾' 는 한 번 눌러서는 목록이 안 펼쳐질 때가 있음 → 펼쳐질 때까지 최대 3번
        var opened2 = false
        repeat(3) {
            if (opened2) return@repeat
            if (!tapTpl("FILT_BLESS", 5000, 0)) return null
            opened2 = waitTpl("FILT_OPT", 2500)
        }
        if (!opened2) { DLog.i("  '축복' 목록이 안 펼쳐짐"); DLog.shot("buy_nofilter"); return null }
        // [시간 필요] 1.2초: '축복'으로 거른 목록이 다시 그려지는 시간. 걸러지기 전 목록에도 같은 축순 줄이 보여서 화면으로 구분 못 함 (캡처 필요: 거른 뒤 목록)
        if (!tapTpl("FILT_OPT", 3000, 1200)) return null
        setStatus("축순 구매 · 가장 싼 축순 더블클릭 → 이동")
        // 맨 위(가장 싼) 축순 줄을 더블클릭 2번 → '이동하시겠습니까? (y/n)' → Yes
        var asked = false
        repeat(2) {
            if (asked) return@repeat
            val row = waitHit("RES_ROW", 3000)   // 예전: 바로 한 번 + 0.8초 뒤 한 번
            if (row == null) { DLog.i("  검색 결과에 축순 줄이 없음 · 최고 ${Vision.last["RES_ROW"]}"); return@repeat }
            svc.doubleTap(row.x, row.y)
            // 첫 더블클릭에 창이 뜨면 두 번째는 안 누름 (예전: 0.35초 뒤 무조건 한 번 더)
            if (!waitTpl("YES_NO", 1200)) svc.doubleTap(row.x, row.y)
            asked = waitTpl("YES_NO", 4000)
        }
        if (!asked) { DLog.i("  '이동하시겠습니까' 가 안 뜸"); DLog.shot("buy_noyes"); return null }
        if (!tapTpl("YES_NO", 3000, 0)) return null
        if (!waitTpl("BUY_BTN", 12_000)) { DLog.i("  상점 창이 안 열림"); DLog.shot("buy_noshop"); return null }
        // 상점 물건 줄이 그려질 때까지 (예전: 0.6초 고정) — 안 보여도 아래에서 목록을 넘기며 찾음
        if (waitHit("SHOP_ROW", 3000) == null) DLog.i("  상점 물건 줄이 3초 안에 안 보임 → 그대로 찾기")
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
        }
        return null
    }

    /** 축순 [need]개 사기. 3번 해도 안 되면: 축순이 없을 때([must])만 말하는 섬 여관으로 가서 멈추고, 남아 있으면 그대로 계속 */
    private suspend fun buyScrollsOrStop(have: Int?, need: Int, must: Boolean) {
        val slot = p.key(Spot.TELEPORT).slot
        val readCount: (suspend () -> SlotNum.Range)? = slot?.let { k ->
            suspend { readSlotAgain(k, "축순") }
        }
        val ok = buyUntilKept("축순", have, need.coerceIn(1, 9999), p.buyCount,
            readCount, slot?.let { p.slotTab to it }) { n, t -> buyScrolls(n, t) }
        if (ok || !must) { closeWindows(); return }
        setStatus("축순 구매 실패 → 말하는 섬 여관으로 이동")
        val from = placeNow()
        openTalk("TALK_INN", required = false)?.let { svc.tap(it.x, it.y); arriveAt(Place.TALK, from) }
        throw Stop("🛒 축순 구매에 실패해서 말하는 섬 여관으로 이동하고 멈췄어요. 아데나·시장 화면을 확인해 주세요", fatal = true)
    }

    // ---------- PC방: 오라클로 이동 ----------
    private suspend fun findOracle(timeout: Long = 0): Hit? {
        val end = now() + timeout
        while (true) {
            find("ORA_NPC")?.let { return it }
            val text = withContext(Dispatchers.Default) { Vision.oracleText(svc) }
            checkUrgent()
            if (text != null) {
                DLog.i("  오라클 이름과 [PC방 던전 안내인] 문자 확인 · %.2f".format(text.score))
                return text
            }
            if (now() >= end) return null
            pause(200)
        }
    }

    /** 오라클에서 고른 장소로 이동하고 ATS 남은시간으로 입장 확인 */
    private suspend fun pcGo(): Boolean {
        val place = HuntPlaces.PC[p.pcDungeon]
        val dName = place.name
        var why = ""
        repeat(3) { tries ->
            // 오라클이 안 보이면(여관 방 안 등) 말하는 두루마리로 여관 앞으로
            if (findOracle() == null) {
                setStatus("턴 ${turn + 1} · PC방 · 말하는 두루마리 → 말하는 섬 여관")
                val from = placeNow()
                val inn = openTalk("TALK_INN") ?: run { why = "말하는 섬 여관을 못 찾았어요"; closeWindows(); return@repeat }
                svc.tap(inn.x, inn.y)
                arriveAt(Place.TALK, from)
                // 도착 후 오라클이 보이면 바로 (예전: 0.8초 고정)
                if (findOracle(4000) == null) DLog.i("  여관 앞 도착 후 오라클이 4초 안에 안 보임")
            }
            // 오라클 누르기 → '오라클:' 대화창
            setStatus("턴 ${turn + 1} · PC방 · 오라클 대화")
            var opened = false
            for (i in 0 until 3) {
                val npc = findOracle(3000)
                if (npc == null) { DLog.i("  오라클 못 찾음 · 최고 ${Vision.last["ORA_NPC"]}"); DLog.shot("notfound_ORA_NPC"); break }
                svc.tap(npc.x, npc.y)
                if (waitHit("ORA_TITLE", 2500) != null) { opened = true; break }
            }
            if (!opened) { why = "오라클 대화창을 못 열었어요"; closeWindows(); return@repeat }
            // ATS가 가능한 노란 줄을 먼저 선택
            val name = place.tpl
            setStatus("턴 ${turn + 1} · PC방 · $dName")
            var opt: Hit? = null
            val oEnd = now() + 2500
            while (opt == null && now() < oEnd) {
                val hits = withContext(Dispatchers.Default) { Vision.findAll(svc, name) }
                opt = hits.firstOrNull { Vision.isYellow(it) } ?: hits.firstOrNull()
                if (opt == null) pause(200)
            }
            if (opt == null) {
                DLog.i("  오라클 목록에서 못 찾음 — 최고 ${Vision.last[name]}"); DLog.shot("notfound_$name")
                why = "오라클 목록에 '$dName'이 안 보여요"
                closeWindows(); return@repeat
            }
            val pcOnly = PcOnly(pcOnlyTops())
            svc.tap(opt.x, opt.y)
            var end = now() + 10_000
            var floorTaps = 0
            while (now() < end) {
                if (pcOnly.isNew(pcOnlyTops())) stopPcOnly(dName)
                if (find("ORA_FLOOR_ASK") != null) {
                    if (place.floor == 0) {
                        DLog.i("  '$dName' 다음에 예상하지 못한 층 선택 창"); DLog.shot("pc_floor_$name", force = true)
                        closeWindows()
                        throw Stop("PC방 '$dName'에서 층을 고르는 창이 나와서 멈췄어요. 그 창을 캡처해서 보내 주세요", fatal = true)
                    }
                    if (floorTaps >= 3) break
                    setStatus("턴 ${turn + 1} · PC방 · $dName 선택")
                    if (tapFloor(place.floor)) {
                        floorTaps++
                        end = now() + 10_000
                        pause(1200)
                    } else pause(250)
                    continue
                }
                // 오라클 앞도 'Combat zone'이라 존만으로는 이동했는지 모름 → 오라클이 안 보여야 이동한 것
                if (read().zone != Zone.SAFE && find("ORA_NPC") == null) break
                find("OPT_STEP")?.let { svc.tap(it.x, it.y); waitUntil(2000) { find("OPT_STEP") == null } }   // 창이 닫히면 바로 (예전: 1초 고정)
                pause(250)
            }
            DLog.i("  PC방 이동 후 ${read().text()} (시도 ${tries + 1})")
            val floorOpen = find("ORA_FLOOR_ASK") != null
            if (floorOpen || read().zone == Zone.SAFE || find("ORA_NPC") != null) {
                // 이미 네 줄이 모두 같은 안내면 새 줄을 구별할 수 없음
                val oracleOpen = !floorOpen && find("ORA_TITLE") != null
                if (!floorOpen && !oracleOpen && PcOnly.atBottom(pcOnlyTops())) stopPcOnly(dName)
                why = when {
                    floorOpen -> "층 선택 창에서 ${place.floor}층으로 이동하지 못했어요"
                    oracleOpen -> "'$dName'을 눌렀지만 오라클 창이 그대로예요"
                    else -> "'$dName'을 눌렀지만 이동하지 못했어요"
                }
                DLog.i("  PC방 이동 실패: $why"); DLog.shot("pc_stuck_$name")
                closeWindows(); return@repeat
            }
            pause(1200)   // [시간 필요] 던전에 내린 직후 ATS를 누르면 씹힘 (enteredByAts가 남은시간 글자로 다시 확인)
            if (enteredByAts()) return true
            if (waitFor(6000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) return true
            return false   // 노멀존 등에 내림 → 귀환 후 PC방 이동 재시도
        }
        throw Stop("PC방 오라클로 이동이 안 돼요${if (why.isEmpty()) "" else " ($why)"}. 여관 앞 오라클이 보이는지, PC방 혜택이 켜져 있는지 확인해 주세요")
    }

    // ---------- 입장 ----------
    private suspend fun enter() {
        // 한 번에 하나만 해 보고, 안 되면 귀환 → 5초 뒤 다시 (entryFailed)
        fun fail(): Nothing = throw EntryFail(pickWhy ?: "포탈 주변·이미지를 확인해 주세요")
        run {
            read().let {
                if (it.zone == Zone.COMBAT || (it.ats && it.atsTime && it.zone != Zone.NORMAL && it.zone != Zone.SAFE)) {
                    DLog.i("  이미 사냥터 안 (${it.text()}) → 입장 건너뜀"); return
                }
            }
            pickWhy = null
            if (!openPortal()) fail()
            normalStay.reset()
            val dg = p.portalDungeon
            val shadow = dg >= 2
            setStatus("턴 ${turn + 1} · ${HuntPlaces.PORTAL[dg]} 선택")
            pickWhy = null
            val picked = if (shadow) pickShadow(dg - 2) else pickOption(dg == 1)
            if (shadow && !picked) fail()
            if (picked) {
                if (!waitImage("OPT_STEP", 1000)) {
                    if (shadow && seen("SHADOW_HDR")) {
                        DLog.i("  그림자 신전 목록이 그대로 → 다시 고름")
                        pickWhy = null
                        if (!pickShadow(dg - 2, scroll = false)) fail()
                    } else if (!shadow && seen(if (dg == 1) "OPT_ABYSS" else "OPT_LAND")) {
                        DLog.i("  선택지 창이 그대로 → 다시 고름")
                        pickWhy = null
                        pickOption(dg == 1)
                    }
                }
                setStatus("턴 ${turn + 1} · 발을 내딛는다")
                click(Spot.OPT_STEP, if (shadow) 1500 else 5000, 0)
                portalClock.text(now())?.let { DLog.i("  $it") }
                stepAt = now()
                // 채팅에 이미 있던 '이용시간 초과' 줄 (예전 것) — 새로 뜬 것만 봄. 누르기 전에 읽느라 더 서 있지 않게 누른 직후 화면으로
                val baseTO = withContext(Dispatchers.Default) { Vision.timeOverLines(svc) }
                // 전투존을 직접 읽으면 ATS 아이콘으로, 존이 불명이면 남은시간도 보고 확인한다.
                // [시간 필요] 누른 뒤 0.55초: 이동 직전에 누르면 씹힘. 아래에서 2.15초 지나도 안 켜지면 한 번 더 누름 (같은 키라 연달아 누르면 꺼짐)
                confirmStep(550)
                setStatus("턴 ${turn + 1} · ATS 켜기 → 사냥터 확인")
                val atsAt = now()
                prepareEntry(read().ats)
                var atsOk = false
                run {
                    val end = now() + 5000
                    var lastTO = 0L; var pressedAgain = false
                    while (now() < end) {
                        val r = CaptureService.reading
                        val confirmed = r?.atsField() == true
                        if (confirmed || now() - lastTO > 400) {
                            lastTO = now()
                            // 채팅에 '던전 이용시간이 초과되었습니다'가 새로 뜨면 바로 귀환 → 종료
                            val hits = withContext(Dispatchers.Default) { Vision.timeOverLines(svc) }
                            if (newTimeOver(baseTO, hits)) {
                                DLog.i("  채팅: 던전 이용시간 초과"); timeOver()
                            }
                        }
                        if (confirmed) {
                            confirmedAt = r?.at
                            atsOk = true
                            break
                        }
                        // ATS를 누르고 2.15초가 지나도 안 켜졌으면(이동 중에 눌러서 씹힘) 한 번 더
                        if (!pressedAgain && now() - atsAt > 2150 && r != null && !r.ats && r.zone != Zone.NORMAL) {
                            pressedAgain = true; DLog.i("  ATS 안 켜짐 → 한 번 더"); prepareEntry(false)
                        }
                        pause(25)
                    }
                }
                if (atsOk) return
                DLog.i("  ATS 사냥터 미확인 (존 ${CaptureService.reading?.zone?.label})")
                // 5초가 지나도 그대로 오렌 설벽(노멀존)이면 '시간제한 던전 이용시간 초과' → 바로 귀환하고 종료 (12/21 녹화)
                if (read().zone == Zone.NORMAL) timeOver()
                if (waitFor(8000) { it.zone == Zone.COMBAT || (it.ats && (it.atsTime || it.zone == Zone.UNKNOWN)) }) return
            }
        }
        throw EntryFail(pickWhy ?: "공간의 일그러짐 대화가 안 열리거나, 오늘 이용 시간이 끝났을 수 있어요")
    }

    /** ATS와 사냥터를 처음 확인한 화면 시각. 장비 교체 전까지 보관한다. */
    private var confirmedAt: Long? = null
    private var telePrepared = false

    internal suspend fun prepareEntry(alreadyOn: Boolean) {
        CaptureService.fastUntil = realNow() + 6500
        if (!alreadyOn) {
            telePrepared = false
            press(Spot.ATS, 80)
        }
        if (!telePrepared && p.isOn(Spot.TELE)) {
            if (inSlot(Spot.TELE, p.key(Spot.TELE))) openTab()
            telePrepared = true
        }
    }

    /** '발을 내딛는다'를 누른 시각 */
    private var stepAt = 0L

    /** 빠른 귀환: 베르 → 귀환 주문서 → 여관열쇠 순으로, 안전존이 보이면 끝 (각 6초) */
    private suspend fun quickReturn(why: String) = goingHome { quickReturnBody(why) }

    private suspend fun quickReturnBody(why: String) {
        guardOn = false
        setStatus("턴 ${turn + 1} · $why → 빠른 귀환")
        DLog.i("  $why → 빠른 귀환"); DLog.shot("portal_fail", force = true)
        if (berNow() && waitFor(6000) { it.zone == Zone.SAFE }) {
            leaveTownCombat { berNow() }
            return
        }
        if (press(Spot.RETURN, 0) && waitFor(6000) { it.zone == Zone.SAFE }) {
            leaveTownCombat { press(Spot.RETURN, 0) }
            return
        }
        if (press(Spot.INN_KEY, 0) && waitFor(6000) { it.zone == Zone.SAFE }) return
        noteFail("빠른 귀환 실패 → 말하는 두루마리로 여관")
        goInnByScroll()
    }

    /** ATS 이용 시간을 다 씀 → 빨리 귀환(베르/귀환 주문서/여관열쇠)하고 프로그램 종료 */
    private suspend fun timeOver(): Nothing = goingHome { timeOverBody() }

    private suspend fun timeOverBody(): Nothing {
        guardOn = false
        setStatus("ATS 이용 시간 끝 → 귀환하고 종료")
        DLog.i("  발을 내딛었는데 그대로 오렌 설벽 → ATS 이용 시간 초과로 봄"); DLog.shot("time_over", force = true)
        if (read().ats) { press(Spot.ATS, 0) }   // 귀환을 서두름 — 꺼진 건 확인하지 않음
        // 1) 베르(설정돼 있으면 바로)  2) 귀환 주문서  3) 여관열쇠
        // 키설정에서 정한 키만 누름, F12로 고정하지 않음 (Doo 12/24)
        var used = when {
            berNow() -> Spot.BER
            press(Spot.RETURN, 0) -> Spot.RETURN
            else -> {
                press(Spot.INN_KEY, 0)
                Spot.INN_KEY
            }
        }
        // 안전존이 보이면 바로. 안 되면 귀환 주문서·여관열쇠로 다시 (최대 2번 더)
        var safe = waitFor(8000) { it.zone == Zone.SAFE }
        repeat(2) { n ->
            if (safe) return@repeat
            DLog.i("  귀환이 안 됨 → 귀환 주문서·여관열쇠 다시 (${n + 1}/2)")
            used = if (n == 0 && press(Spot.RETURN, 0)) {
                Spot.RETURN
            } else {
                press(Spot.INN_KEY, 0)
                Spot.INN_KEY
            }
            safe = waitFor(8000) { it.zone == Zone.SAFE }
        }
        if (safe) {
            if (used == Spot.BER) leaveTownCombat { berNow() }
            if (used == Spot.RETURN) leaveTownCombat { press(Spot.RETURN, 0) }
        }
        // 마을을 확인하지 못했으면 마지막으로 말하는 두루마리 → 말하는 섬 여관 (안전이 먼저, Doo 12/29)
        if (!townSeen()) {
            DLog.shot("time_over_noreturn", force = true)
            try {
                goInnByScroll()
            } catch (e: Stop) {
                if (!CaptureService.active) throw e
                DLog.i("  말하는 두루마리로도 여관에 못 감: ${e.msg}")
            }
            if (!townSeen()) throw Stop("오늘 ATS 이용 시간을 다 썼어요. 귀환을 시도했지만 마을을 확인하지 못했어요. 캐릭터 위치를 확인해 주세요", fatal = true)
        }
        throw Stop("오늘 ATS 이용 시간을 다 썼어요 (매일 오전 6시 초기화) · 마을로 귀환하고 멈췄어요", done = true)
    }

    /** 발을 내딛은 뒤 ATS 켜기 → 5초 안에 'ATS 남은시간' 글자가 보이면 입장 확인 */
    private suspend fun enteredByAts(): Boolean {
        prepareEntry(read().ats)
        return waitFor(5000, 25) {
            it.atsField().also { ok -> if (ok && confirmedAt == null) confirmedAt = it.at }
        }
    }

    /**
     * 공간의 일그러짐 열기 — 포탈 앞엔 적이 늘 기다리니 오래 머물지 않음 (Doo):
     *  1) 이름표로 포탈 자리를 잡고, 몬스터·캐릭터에 가린 곳(어두움·진한 색, 두 장이면 움직임도)을 뺀 뒤
     *     눌리는 네모의 비어 있는 모서리를 먼저, 다 막혔으면 가림·끝에서 가장 먼 점을 고름 (Vision.portalPick)
     *  2) 이름표가 또렷하면 한 장만 보고 바로 누름. 흐리면 두 장 이상 보고 누름 (portalTapNow)
     *  3) 0.7초 안에 대화창 제목이 안 뜨면 그 자리는 빼고 다른 자리를 누름 (최대 3번, 약 4초)
     *  4) 그래도 안 되면 false → 바로 귀환 → 축순으로 다시 (최대 3번, enter())
     */
    private suspend fun openPortal(): Boolean {
        if (seen("PORTAL_TITLE")) return true
        setStatus("턴 ${turn + 1} · 공간의 일그러짐 찾는 중")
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

    /** [clear] = 이름표 글자가 또렷함 (흐리게 비교해서 겨우 찾은 게 아님) */
    private class PFrame(val img: org.opencv.core.Mat, val lbl: Pair<Float, Float>, val clear: Boolean)
    private var portalLabelSeen = false
    private val portalClock = PortalClock()

    /** 새 화면 한 장 + 그 화면의 이름표 (기준 좌표). 이름표가 없으면 null. [useNow] = 새 화면을 기다리지 않고 지금 있는 화면부터 */
    private suspend fun portalFrame(minGap: Long, useNow: Boolean = false): PFrame? {
        val s0 = if (useNow) -1L else CaptureService.seq; val t0 = now()
        CaptureService.wantAt = t0
        while (now() - t0 < 600 && (CaptureService.seq == s0 || now() - t0 < minGap)) pause(30)
        return withContext(Dispatchers.Default) {
            val sharp = Vision.portalLabels(svc).firstOrNull()
            val l = sharp ?: Vision.portalLabels(svc, wide = true).firstOrNull() ?: return@withContext null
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
        try {
            while (now() < end && taps < 3) {
                val f = portalFrame(if (prev == null) 0 else 150, useNow = first); first = false
                // 대화창이 늦게 떴으면 또 누르지 않음
                if (taps > 0 && seen("PORTAL_TITLE")) { f?.img?.release(); portalClock.opened(now()); DLog.i("  일그러짐 대화창이 늦게 열림"); return true }
                if (f == null) {
                    prev?.img?.release(); prev = null; okBefore = false
                    // 도착 직후엔 이전 화면·이름표 없는 화면이 잠깐 올 수 있음 → 1.5초는 더 봄
                    if (++misses >= 3 && now() - t0 > 1500) { DLog.i("  이름표 못 찾음 (${Vision.last["LABEL"]})"); break }
                    continue
                }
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
                    setStatus("턴 ${turn + 1} · 일그러짐 다시 찾는 중")
                    continue
                }
                // 이름표가 또렷하면 바로. 흐리면 좁은 자리는 바로 앞 화면에서도 비어 있었어야 누름
                if (!portalTapNow(pk.free, pk.vis, Vision.PT_MIN_FREE, okBefore, f.clear)) { okBefore = true; continue }
                taps++; portalClock.tapped(now())
                DLog.i("  일그러짐 누름 ${taps}번째 (%.0f,%.0f · 여유 %.0f · 보임 %.0f%%)".format(pk.x, pk.y, pk.free, pk.vis * 100))
                svc.tap(pk.x, pk.y)
                if (waitImage("PORTAL_TITLE", PORTAL_OPEN_MS)) { portalClock.opened(now()); DLog.i("  일그러짐 대화창 열림 (${taps}번째)"); return true }
                missed += pk.cx - f.lbl.first to pk.cy - f.lbl.second
                if (taps == 1) setStatus("턴 ${turn + 1} · 다시 누르는 중")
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
            if (!bookmarkTop(4500)) return@repeat
            click(Spot.BOOKMARK, 1500, 0, double = true)
            // 노멀존(오렌 설벽) 글자가 보이면 바로 (예전: 2.5초 고정 후 한 번 읽음)
            if (waitFor(6000) { it.zone == Zone.NORMAL }) { pause(400); return }   // 400: 도착 직후 화면 지연 (teleport와 같음)
            val r = read()
            DLog.i("  축순 후 노멀존 아님(${r.zone.label}) → 다시"); DLog.shot("retele_${r.zone.name}")
        }
        throw Stop("축순으로 오렌 설벽에 못 갔어요. 기억 목록 첫 줄을 확인해 주세요")
    }

    /** 화면 3장에서 일그러짐 후보: 보라 소용돌이 덩어리 (+ 근처에 일그러짐 이미지가 맞으면 가산점). 확실한 것만 점수순 */
    private suspend fun scanPortal(): List<Hit> {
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
                    return@withContext labels.map { Hit(it.x, it.y, 2.0 + it.score) }
                }
                val blobs = Vision.portalBlobs(svc)
                val inv = Vision.invLeftX
                if (inv != null && frame == 0) DLog.i("    인벤토리 창 열림 → 그 안은 빼고 찾음")
                val tpl = (Vision.findAll(svc, "PORTAL", 0.6) + Vision.findAll(svc, "PORTAL2", 0.6)).filter { inv == null || it.x < inv }
                DLog.i("    보라=${blobs.joinToString(" ") { "%.0f@(%.0f,%.0f)".format(it.score, it.x, it.y) }} 이미지=${tpl.joinToString(" ") { "%.2f@(%.0f,%.0f)".format(it.score, it.x, it.y) }}")
                // 보라 덩어리 점수 = 넓이/1000 (+ 근처 이미지 점수), 이미지만 0.72 이상이면 그것도 후보
                blobs.map { b ->
                    val t = tpl.filter { kotlin.math.abs(it.x - b.x) < near * 2 && kotlin.math.abs(it.y - b.y) < near * 2 }.maxOfOrNull { it.score } ?: 0.0
                    Hit(b.x, b.y, b.score / 1000.0 + t)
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
        return list.filter { it.n >= 2 }.sortedByDescending { it.sum }.map { Hit(it.x, it.y, it.sum / it.n) }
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
            val s = CaptureService.seq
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
            nextFrame(s)
        }
        DLog.shot("option_fail")
        return false
    }

    // ---------- 사냥 ----------
    internal suspend fun ensureAts(): Long? {
        repeat(3) {
            val r = read()
            val at = r.at
            prepareEntry(r.ats)
            if (r.ats || waitUntil(6000, 25) { CaptureService.reading?.ats == true }) {
                if (!p.isOn(Spot.TELE)) return null
                val first = EntryTele(confirmedAt ?: if (r.ats) at else CaptureService.reading?.at ?: realNow())
                while (first.waiting(realNow())) {
                    checkUrgent()
                    first.tryFrame(CaptureService.reading, realNow(), p.hpReturn) {
                        debugPressTele {
                            checkUrgent()
                            if (CaptureService.reading?.atsField() != true || !first.waiting(realNow())) false
                            else press(Spot.TELE, 0, prepared = true)
                        }
                    }
                    if (first.sent) {
                        DLog.i(first.elapsed(realNow()))
                        return now()
                    }
                    pause(25)
                }
                DLog.i("  첫 텔 조건 미충족 · 2초 경과")
                return null
            }
        }
        throw Stop("ATS가 켜지지 않아요. ATS 버튼, 남은 ATS 시간을 확인해 주세요")
    }

    private suspend fun hunt() {
        rate = CooldownRate()
        rateOff = false
        // 첫 텔을 포함해 입장 직후부터 위험 귀환을 먼저 확인한다.
        val pr = p
        val teleOn = pr.isOn(Spot.TELE)
        val emptyTeleport = EmptyTeleport()
        var ready = false; var lastTele = 0L
        fun onField(r: Reading) = r.zone == Zone.COMBAT || (r.ats && r.atsTime) || r.zone == Zone.UNKNOWN
        fun makeGuard(danger: DangerTele) = HuntGuard(pr.hpReturn, 2, danger, minMs = 120L) {
            ready && teleOn && it.ats && onField(it) && now() - lastTele >= 1500
        }
        startGuard(makeGuard(DangerTele.start(svc, pr))) {
            makeGuard(DangerTele.of(pr))
        }
        val entryTeleAt = try {
            ensureAts()
        } finally {
            CaptureService.fastUntil = 0
            confirmedAt = null
            telePrepared = false
        }
        // ATS 켜면서 바로 지능 세트 (마나 세트로 바꿨던 턴만 — 같은 키 번갈아 바뀜 대비)
        if (manaSet) { setStatus("턴 ${turn + 1} · 지능 세트"); switchSet(1) }
        // 첫 텔 시도가 끝나면 사냥 시작 경험치를 읽는다.
        huntStartAt = now()
        expStart = readExpStable()
        DLog.i("  사냥 시작 경험치 ${expStart?.text() ?: "?"}")
        var lowMp = 0; var zeroHp = 0
        var outSince = 0L; var atsOffSince = 0L; var atsRetry = 0
        var last: Reading? = null
        // 적 찾기 텔레포트: ATS가 켜지면 바로 한 번, 그 뒤 N초 동안 MP가 안 줄면(안 싸우면) 또
        fun idleMs() = pr.teleIdleSec.coerceIn(1, 60) * 1000L
        fun maxMs() = pr.teleMaxSec.coerceIn(0, 600) * 1000L   // 0 = 끔
        var lastMp = -1
        Cuts.need(Cuts.SLOTS)
        Cuts.need(Cuts.EXP)
        val spin = UndeadSpin()
        var lastLow = -500L
        var lastSample = realNow()
        fun eligible() = pr.turnUndead && pr.key(Spot.TURN_UNDEAD) != Key.NONE &&
            UndeadSpin.field(CaptureService.reading, pr.hpReturn, pr.mpReturn) &&
            !huntLoopDue(pr.loopOnNow, pr.loopMinNow, huntStartAt, now())
        fun tab() = if (inSlot(Spot.TURN_UNDEAD, pr.key(Spot.TURN_UNDEAD))) keyHit(fKey(pr.slotTab)) else null
        fun remaining() = spin.remaining(realNow(), pr.undeadSpinMs)
        fun covered(x: Float, y: Float) = svc.live.covers(x, y) || svc.barCovers(x, y)
        fun target() = spin.next(pr.undeadRing) { cx, cy ->
            val (x, y) = Vision.toDev(cx, cy)
            if (covered(x, y)) null else Hit(x, y, 1.0, cx, cy)
        }
        // 제스처 완료를 기다리는 동안에도 HP 감시를 계속한다.
        suspend fun touch(h: Hit): Boolean = kotlinx.coroutines.coroutineScope {
            if (covered(h.x, h.y) || !svc.canTapNow()) return@coroutineScope false
            val sent = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { svc.buyTap(h.x, h.y) }
            while (!sent.isCompleted) pause(10)
            sent.await() == "완료"
        }
        suspend fun trySpin() {
            if (!eligible() || remaining() > TAB_GAP) return
            val k = pr.key(Spot.TURN_UNDEAD)
            if (k != Key.POS && keyHit(k) == null && !searching) locateKeys(full = true)
            val key = if (k == Key.POS) {
                val scr = Util.screenSize(svc)
                Hit(pr.px(Spot.TURN_UNDEAD, scr.x), pr.py(Spot.TURN_UNDEAD, scr.y), 1.0)
            } else keyHit(k) ?: return
            fun ready(): Boolean {
                checkUrgent()
                return eligible() && pr.key(Spot.TURN_UNDEAD) == k && svc.canTapNow()
            }
            if (!ready() || target() == null || turnCooldown() == true) return
            tab()?.let {
                val at = realNow()
                if (!touch(it)) return
                pause((TAB_GAP - (realNow() - at)).coerceAtLeast(0))
            }
            if (remaining() > 0) return
            if (realNow() - lastSample >= 100) {
                lookUndead()
                lastSample = realNow()
            }
            spin.cast(::realNow, { pr.undeadSpinMs }, turnCooldown(), ::ready,
                { target() != null && touch(key) }, ::pause,
                { target()?.let { touch(it) } == true })
        }
        var lastLog = 0L
        var lastDrop = now()
        var teles = 0
        var unknownSince = 0L
        if (entryTeleAt != null) {
            lastTele = entryTeleAt; lastDrop = now(); teles++
        } else if (teleOn && read().ats) {
            setStatus("턴 ${turn + 1} · 텔레포트 (적 찾기)")
            debugPressTele { press(Spot.TELE, 300) }
            lastTele = now(); lastDrop = now(); teles++
        }
        val ettin = EttinTele(svc, pr)
        AttackNoti.reset(); ready = true
        huntReady = true
        svc.live.sync()
        while (true) try {
            val sampleStart = now()
            if (!eligible()) {
                pause(230)
                lookUndead()
                pause((500L - (now() - sampleStart)).coerceAtLeast(1L))
            } else {
                // 탭 준비 시간까지 거꾸로 계산하고, 설정 변경은 기다리는 중에도 반영한다.
                while (true) {
                    val left = minOf(230L - (realNow() - lastSample),
                        remaining() - (if (tab() != null) TAB_GAP else 0L))
                    if (left <= 0) {
                        if (now() == sampleStart) pause(10)
                        break
                    }
                    pause(minOf(left, 50L))
                }
            }
            lookUndead()
            lastSample = realNow()
            val r0 = CaptureService.reading
            // 게임 화면을 계속 못 읽음 (세로 화면·다른 앱·퍼플 끊김) → 60초면 멈춤
            if (r0 == null || (r0.zone == Zone.UNKNOWN && !(r0.ats && r0.atsTime) && r0.hp == 0)) {
                if (unknownSince == 0L) unknownSince = now()
                else if (now() - unknownSince > 60_000) throw Stop("1분 동안 게임 화면을 못 읽었어요. 퍼플 연결·화면을 확인해 주세요")
            } else unknownSince = 0L
            val r = r0 ?: continue
            if (r === last) continue
            last = r
            if (p.debugNow) debugTeleSeen()
            if (now() - lastLog > 3000) { lastLog = now(); DLog.i("  사냥 판독 ${r.text()} 텔포$teles") }
            setStatus("턴 ${turn + 1} · 사냥 · MP ${r.mp}% HP ${r.hp}%${if (r.ats) "" else " · ATS 꺼짐"}${if (teleOn) " · 텔레포트 $teles" else ""}",
                liveRow(r, if (teleOn) " 텔레포트 $teles" else ""))

            // HP 0: 사망인지는 pause()의 감시가 리스타트 창과 같이 확인 → 그동안 귀환·텔레포트를 하지 않음
            if (r.hp <= 3) {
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

            // HP 위험 → 귀환, HP·공격 알림 → 텔레포트는 여기까지 오기 전에 HuntGuard 가 함 (맨 아래 catch)
            val tpSlot = pr.key(Spot.TELE).slot?.takeIf {
                inAts && teleOn && !pr.tpMagic && pr.tpOn
            }
            if (teleportGone(emptyTeleport, r, pr.slotTab, tpSlot)) {
                setStatus("순간이동 주문서 0개 → 귀환 후 구매")
                return
            }
            if (r.mp > pr.mpReturn) lowMp = 0
            else if (lowMp == 0 || now() - lastLow >= 500) {
                lastLow = now()
                if (++lowMp >= 3) { setStatus("MP 부족 → 귀환"); return }
            }

            // 에틴(상대가 데려온 방해 몬스터)이 보이면 텔레포트
            val seen = ettin.check(now(), lastTele, teleOn && r.ats && inAts, now() - lastTele >= 1500)
            if (seen != null) {
                DLog.i("  텔레포트: $seen → 바로 텔포")

                press(Spot.TELE, 300)
                lastTele = now(); lastDrop = now(); lastMp = -1; teles++
                continue
            }

            if (huntTimeReturn(pr)) return
            if (eligible()) withContext(Dispatchers.Main.immediate) { trySpin() }

            // 턴 언데드가 꺼져 있거나 시전 조건이 안 맞아도 시간 귀환 확인
            if (huntTimeReturn(pr)) return

            // ATS 켜져 있는데 N초 동안 MP 그대로 → 텔레포트로 적 찾기
            val idleLimit = idleMs()
            val maxLimit = maxMs()
            val idle = now() - lastDrop >= idleLimit && now() - lastTele >= idleLimit
            val tooLong = maxLimit > 0 && now() - lastTele >= maxLimit
            if (teleOn && r.ats && inAts && (idle || tooLong)) {
                DLog.i(if (idle) "  텔레포트: ${idleLimit / 1000}초 동안 MP 그대로 (${r.mp}%)" else "  텔레포트: 마지막 텔포 후 ${maxLimit / 1000}초 지남 (무조건)")

                debugPressTele { press(Spot.TELE, 300) }
                lastTele = now(); lastDrop = now(); lastMp = -1; teles++
            }

            // ATS 아이콘이 안 보여도 MP가 줄고 있으면(싸우는 중) ATS는 켜져 있는 것 — 같은 키라 잘못 누르면 꺼지므로 건드리지 않음
            if (!r.ats && now() - lastDrop > 6000) {
                if (atsOffSince == 0L) atsOffSince = now()
                else if (now() - atsOffSince > 6000) {
                    if (++atsRetry > 3) throw Stop("ATS가 자꾸 꺼져요. 남은 ATS 시간을 확인해 주세요")
                    press(Spot.ATS, 1500)   // [시간 필요] ATS 켜짐이 아이콘에 반영될 시간 (같은 키라 연달아 누르면 꺼짐 — 6초 뒤 다시 판단)
                    atsOffSince = 0
                }
            } else { atsOffSince = 0; atsRetry = 0 }
        } catch (u: Urgent) {
            // 하던 일을 그만두고 바로. 귀환은 run() 이 이어서
            if (u.home) throw u
            AttackNoti.take()
            lastTele = now()
            DLog.i("  텔레포트: ${u.why} → 바로 텔포")
            dangerSince = u.since
            try {

                press(Spot.TELE, 300)
            } finally {
                if (dangerSince == u.since) dangerSince = 0L
            }
            lastTele = now(); lastDrop = now(); lastMp = -1; teles++
        }
    }

    // ---------- 귀환 ----------
    /** 이번 귀환이 HP 위험 때문인지 */
    private var urgentBack = false

    /** HP 위험: 날빠 판매 없이 여관열쇠부터 → 그대로면 귀환 키 → 텔레포트로 피하고 말하는 두루마리 (Doo 12/25) */
    internal suspend fun goBackNow() = goingHome { goBackNowBody() }

    private suspend fun goBackNowBody() {
        setStatus("HP 위험 → 여관열쇠 바로 사용")
        val k = p.key(Spot.INN_KEY)
        if ((k == Key.POS || keyHit(k) != null) && press(Spot.INN_KEY, 0) && reachedSafe()) {
            DLog.i("  여관열쇠로 안전존")
            return
        }
        DLog.i("  여관열쇠 안 됨: ${CaptureService.reading?.text()}"); DLog.shot("innkey_fail")
        berHome(urgent = true)
        goInnByScroll()
    }

    private suspend fun goBack(fromTown: Boolean = false, urgent: Boolean = false) =
        goingHome { goBackBody(fromTown, urgent) }

    private suspend fun goBackBody(fromTown: Boolean, urgent: Boolean) {
        if (urgent) { goBackNow(); return }
        setStatus("여관열쇠 사용")
        var ownedBefore: org.opencv.core.Mat? = null
        var hadBefore = false
        var moved = false
        try {
            // 결과를 돌려받기 전에 취소돼도 놓을 수 있게 함
            if (fromTown) withContext(Dispatchers.Default) { ownedBefore = Vision.thumb() }
            val before = ownedBefore
            press(Spot.INN_KEY, 0)
            if (before != null) {
                // 마을(안전존)에서 쓰면 존 글자로는 모름 → 화면이 바뀌었는지로 판단
                hadBefore = true
                val end = now() + 5000
                while (now() < end) {
                    if (inRoom()) { DLog.i("  여관열쇠로 방 이동"); return }
                    var ownedT: org.opencv.core.Mat? = null
                    try {
                        withContext(Dispatchers.Default) { ownedT = Vision.thumb() }
                        val t = ownedT
                        if (t != null) {
                            val d = Vision.sceneDiff(before, t)
                            if (d > 25) { moved = true; break }
                        }
                    } finally { ownedT?.release() }
                    pause(250)
                }
            }
        } finally { ownedBefore?.release() }
        if (hadBefore) {
            if (moved && waitFor(5000) { it.zone == Zone.SAFE }) { DLog.i("  오렌에서 여관열쇠로 이동"); return }
        }
        // 열쇠가 있으면 바로 이동함 → 5초 안에 안전존이 아니면 '여관 열쇠가 없습니다'로 보고 바로 사러 감 (캡처 필요: '여관 열쇠가 없습니다' 글자)
        else if (waitFor(5000) { it.zone == Zone.SAFE }) { DLog.i("  여관열쇠로 안전존"); return }
        DLog.i("  여관열쇠 안 됨 (열쇠 없음?): ${CaptureService.reading?.text()}"); DLog.shot("innkey_fail")
        if (!fromTown) berHome()

        // 말하는 두루마리 → 말하는 섬 여관 → 열쇠 구매 → 여관열쇠로 방에 들어감
        goInnByScroll()
    }

    /** 사냥터에서 여관열쇠가 안 됨 → 베르(귀환 주문서)로 먼저 마을로 빠져나옴 (Doo 12/24). 안 되면 그 자리에서 말하는 두루마리로 이어감 */
    internal suspend fun berHome(urgent: Boolean = false) {
        suspend fun safe() = if (urgent) reachedSafe() else waitFor(6000) { it.zone == Zone.SAFE }
        setStatus("여관열쇠 안 됨 → 베르로 귀환")
        if (berNow() && safe()) {
            leaveTownCombat { berNow() }
            DLog.i("  베르로 안전존")
            return
        }
        if (press(Spot.RETURN, 0) && safe()) {
            leaveTownCombat { press(Spot.RETURN, 0) }
            DLog.i("  귀환 주문서로 안전존")
            return
        }
        DLog.i("  베르로도 안전존이 안 됨: ${CaptureService.reading?.text()}")
        if (urgent && p.isOn(Spot.TELE) && CaptureService.reading?.zone != Zone.SAFE) press(Spot.TELE, 300)   // 말하는 두루마리를 여는 동안 맞지 않게
    }

    /** 시작할 때 존을 못 찾음 → 말하는 두루마리 → 말하는 섬 여관 → 여관열쇠로 방에 (없으면 사서) */
    private suspend fun startAtInn() = goingHome { startAtInnBody() }

    private suspend fun startAtInnBody() {
        setStatus("존을 못 찾음 → 말하는 두루마리 → 말하는 섬 여관")
        // 목록이 닫힐 때까지 = 눌림 (안 눌렸으면 다시, 최대 3번)
        val gone = retryUntil("말하는 섬 여관 이동", 4000, act = {
            val inn = openTalk("TALK_INN") ?: throw Stop("말하는 두루마리 목록에서 '말하는 섬 › 여관'을 못 찾았어요")
            svc.tap(inn.x, inn.y)
        }) { find("TALK_INN") == null }
        if (!gone) throw Stop("말하는 섬 여관으로 이동하지 못했어요. 말하는 두루마리를 확인해 주세요")
        // 화면이 바뀔 때까지만 기다림: 여관 주인이나 안전존이 보이면 바로, 안 보여도 10초 뒤 진행
        val seen = waitUntil(10_000, 300) { CaptureService.reading?.zone == Zone.SAFE || find(Spot.INNKEEPER.tpl!!) != null }
        DLog.i("  말섬 여관 ${if (seen) "도착" else "도착 표시를 못 봤지만 진행"} (존 점수 ${ZoneReader.last})")
        setStatus("여관열쇠 사용 → 방으로")
        press(Spot.INN_KEY, 0)
        if (waitUntil(5000, 300) { inRoom() }) { DLog.i("  여관열쇠로 방 이동"); return }
        DLog.i("  여관열쇠 안 됨 → 열쇠 사서 들어감")
        rentAndEnter()
    }

    /** 지금 여관방(실내) 안인지 — 왼쪽 아래 이름이 '여관'이면 방, 다른 이름이면 방이 아님. 이름을 못 읽으면: 방은 바깥이 새까매서 게임 화면 절반쯤이 검음 (녹화 실측: 방 45~59%, 마을·사냥터 최대 17%) */
    private suspend fun inRoom(): Boolean {
        placeNow()?.let { return it == Place.INN }
        val b = withContext(Dispatchers.Default) { Vision.blackRatio() } ?: return false
        return b in 0.32..0.90 && (CaptureService.reading?.hp ?: 0) > 0
    }

    private suspend fun goInnByScroll() = goingHome { goInnByScrollBody() }

    private suspend fun goInnByScrollBody() {
        // 사냥터에서도 말하는 두루마리로 바로 (귀환 주문서 안 씀)
        // ATS는 두루마리로 이동하면 저절로 꺼짐 (Doo 12/29)
        setStatus("여관열쇠 없음 → 말하는 두루마리 → 말하는 섬 여관")
        val from = placeNow()
        val inn = openTalk("TALK_INN") ?: throw Stop("말하는 두루마리 목록에서 '말하는 섬 › 여관'을 못 찾았어요")
        svc.tap(inn.x, inn.y)
        arriveAt(Place.TALK, from)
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
            var ok: Hit? = null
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
            throw Stop("'방 또는 홀로 들어간다'를 못 찾았어요. 셀레나 위치를 확인해 주세요")
        click(Spot.ENTER_ROOM, 3000, 0, fallback = false)
        // 방으로 이동하면(셀레나가 안 보이면) 바로 (예전: 2.5초 고정)
        if (!inRoomCheck()) DLog.i("  '방 또는 홀로 들어간다' 뒤에도 셀레나가 보임 — 방 이동 확인 못 함")
    }

    /** 여관 방 안인지: 셀레나(여관 주인) 이름이 안 보이면 방으로 이동한 것 */
    private suspend fun inRoomCheck(): Boolean {
        val tpl = Spot.INNKEEPER.tpl ?: return true
        return waitUntil(6000, 300) { placeNow()?.let { it == Place.INN } ?: (find(tpl) == null) }   // 예전 3.5초 → 넉넉하게 6초
    }
}
