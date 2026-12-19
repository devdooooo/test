package com.devdooooo.turnhunt

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 턴을 멈춰야 하는 상황 (msg = 사용자에게 보여줄 이유) */
class Stop(val msg: String, val done: Boolean = false) : Exception(msg)

/**
 * 턴사냥 순서
 *   [정비] 마나 세트 → 메디테이션 → MP 가득 → 인트 세트 → 버프
 *   [이동] 순간이동 → 북마크 첫 줄 → 노멀존(오렌 설벽) 확인
 *   [입장] 공간의 일그러짐 → 버림받은 자들의 땅 → 발을 내딛는다 → 전투존 확인
 *   [사냥] ATS 켜기 → MP·HP·존·ATS 감시
 *   [귀환] (ATS 끄기) → 여관열쇠 → 안전존 확인
 *          열쇠 없음 → 귀환 주문서 → 말하는 두루마리 → 구매 1~5 → 여관열쇠
 */
class Hunter(private val svc: TapService) {

    private enum class Phase { REST, GO, ENTER, HUNT, BACK }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    var turn = 0; private set
    var status = "대기"; private set
    private var boughtLastTurn = false

    val running get() = job?.isActive == true
    private val p get() = Prefs(svc)
    private fun now() = SystemClock.uptimeMillis()

    fun start() {
        if (running) return
        turn = 0
        boughtLastTurn = false
        job = scope.launch {
            try {
                run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Stop) {
                svc.onHuntEnded(e.msg, e.done)
            } catch (e: Throwable) {
                svc.onHuntEnded("오류: ${e.javaClass.simpleName} ${e.message ?: ""}", false)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        setStatus("정지")
    }

    private fun setStatus(s: String) {
        status = s
        svc.onStatus()
    }

    // ---------- 도우미 ----------
    private suspend fun read(): Reading {
        val end = now() + 3000
        while (now() < end) {
            CaptureService.reading?.let { return it }
            delay(200)
        }
        throw Stop("화면을 읽지 못했어요 — 퍼플 게임 화면(가로)에서 실행하세요")
    }

    private suspend fun tap(s: Spot, after: Long = 700) {
        svc.tapSpot(s)
        delay(after)
    }

    /** cond 가 2번 연속 맞을 때까지 기다림. 시간 안에 안 되면 false */
    private suspend fun waitFor(ms: Long, cond: (Reading) -> Boolean): Boolean {
        val end = now() + ms
        var hit = 0
        var last: Reading? = null
        while (now() < end) {
            val r = CaptureService.reading
            if (r != null && r !== last) {
                last = r
                if (cond(r)) { if (++hit >= 2) return true } else hit = 0
            }
            delay(250)
        }
        return false
    }

    // ---------- 전체 흐름 ----------
    private suspend fun run() {
        val first = read()
        var phase = when (first.zone) {
            Zone.COMBAT -> Phase.HUNT
            Zone.NORMAL -> Phase.ENTER
            Zone.SAFE -> Phase.REST
            Zone.UNKNOWN -> throw Stop("존 글자(Safety zone 등)를 못 읽었어요 — 위치 › 감지 › '존'을 글자 위에 맞춰 주세요")
        }
        while (true) {
            phase = when (phase) {
                Phase.REST -> { rest(); Phase.GO }
                Phase.GO -> { teleport(); Phase.ENTER }
                Phase.ENTER -> { enter(); Phase.HUNT }
                Phase.HUNT -> { hunt(); Phase.BACK }
                Phase.BACK -> {
                    goBack()
                    turn++
                    if (p.maxTurns in 1..turn) throw Stop("목표 ${turn}턴 완료", done = true)
                    Phase.REST
                }
            }
        }
    }

    // ---------- 정비 ----------
    private suspend fun rest() {
        val pr = p
        if (read().mp < pr.mpFull) {
            setStatus("턴 ${turn + 1} · MP 회복 준비")
            if (pr.isOn(Spot.MANA_SET)) tap(Spot.MANA_SET, pr.buffGap.toLong())
            tap(Spot.MEDITATE, 1500)
            val end = now() + pr.restMaxMin * 60_000L
            var full = 0
            var best = 0
            var bestAt = now()
            var recast = 0
            while (true) {
                delay(1000)
                val r = CaptureService.reading ?: continue
                setStatus("턴 ${turn + 1} · MP 회복 ${r.mp}% / ${pr.mpFull}%")
                if (r.mp >= pr.mpFull) { if (++full >= 2) break } else full = 0
                if (r.mp > best) { best = r.mp; bestAt = now() }
                // 90초 동안 MP가 안 오르면 메디테이션 다시
                if (now() - bestAt > 90_000) {
                    if (++recast > 3) throw Stop("MP가 오르지 않아요 — 메디테이션 위치를 확인하세요")
                    tap(Spot.MEDITATE, 1500)
                    bestAt = now()
                }
                if (now() > end) throw Stop("MP가 ${pr.restMaxMin}분 안에 다 차지 않았어요")
            }
        }
        if (pr.isOn(Spot.INT_SET)) { setStatus("인트 세트"); tap(Spot.INT_SET, pr.buffGap.toLong()) }
        for (b in Spot.BUFFS) if (pr.isOn(b)) { setStatus(b.label); tap(b, pr.buffGap.toLong()) }
    }

    // ---------- 이동 ----------
    private suspend fun teleport() {
        repeat(2) {
            setStatus("턴 ${turn + 1} · 순간이동 → 북마크")
            tap(Spot.TELEPORT, 1500)
            repeat(p.bookmarkTaps.coerceIn(1, 3)) { tap(Spot.BOOKMARK, 500) }
            if (waitFor(10_000) { it.zone == Zone.NORMAL || it.zone == Zone.COMBAT }) { delay(1500); return }
        }
        throw Stop("순간이동이 안 돼요 — 순간이동·북마크 위치를 확인하세요")
    }

    // ---------- 입장 ----------
    private suspend fun enter() {
        repeat(3) {
            if (read().zone == Zone.COMBAT) return
            setStatus("턴 ${turn + 1} · 공간의 일그러짐 대화")
            tap(Spot.PORTAL, 1800)
            tap(Spot.OPT_LAND, 1500)
            tap(Spot.OPT_STEP, 300)
            if (waitFor(10_000) { it.zone == Zone.COMBAT }) { delay(1500); return }
        }
        throw Stop("입장이 안 돼요 — 일그러짐·대화 위치, 오늘 이용 시간을 확인하세요")
    }

    // ---------- 사냥 ----------
    private suspend fun ensureAts() {
        repeat(3) {
            if (read().ats) return
            setStatus("턴 ${turn + 1} · ATS 켜기")
            tap(Spot.ATS, 300)
            if (waitFor(5000) { it.ats }) return
        }
        throw Stop("ATS가 켜지지 않아요 — ATS 위치, 남은 ATS 시간을 확인하세요")
    }

    private suspend fun hunt() {
        ensureAts()
        val pr = p
        var lowMp = 0; var lowHp = 0; var dead = 0
        var outSince = 0L; var atsOffSince = 0L; var atsRetry = 0
        var last: Reading? = null
        while (true) {
            delay(500)
            val r = CaptureService.reading ?: continue
            if (r === last) continue
            last = r
            setStatus("턴 ${turn + 1} · 사냥 · MP ${r.mp}% HP ${r.hp}%${if (r.ats) "" else " · ATS 꺼짐"}")

            // 사냥터 밖 (시간 종료·사망 후 마을 등)
            if (r.zone == Zone.COMBAT || r.zone == Zone.UNKNOWN) outSince = 0
            else if (outSince == 0L) outSince = now()
            else if (now() - outSince > 5000) throw Stop("사냥터 밖으로 나왔어요 (${r.zone.label}) — 이용 시간 종료·사망 여부를 확인하세요")

            // 사망
            if (r.hp <= 3) { if (++dead >= 6) throw Stop("HP가 0이에요 — 사망한 것 같아요") } else dead = 0

            // HP 위험 → 즉시 귀환
            if (r.hp in 4..pr.hpReturn) { if (++lowHp >= 2) { setStatus("HP 위험 → 귀환"); return } } else lowHp = 0

            // MP 부족 → 귀환
            if (r.mp <= pr.mpReturn) { if (++lowMp >= 3) { setStatus("MP 부족 → 귀환"); return } } else lowMp = 0

            // ATS가 꺼져 있으면 다시 켜기
            if (!r.ats) {
                if (atsOffSince == 0L) atsOffSince = now()
                else if (now() - atsOffSince > 6000) {
                    if (++atsRetry > 3) throw Stop("ATS가 자꾸 꺼져요 — 남은 ATS 시간을 확인하세요")
                    tap(Spot.ATS, 1500)
                    atsOffSince = 0
                }
            } else { atsOffSince = 0; atsRetry = 0 }
        }
    }

    // ---------- 귀환 ----------
    private suspend fun goBack() {
        if (p.atsOffBeforeReturn && read().ats) {
            setStatus("ATS 끄기")
            tap(Spot.ATS, 300)
            waitFor(3000) { !it.ats }
        }
        setStatus("여관열쇠 사용")
        tap(Spot.INN_KEY, 300)
        if (waitFor(8000) { it.zone == Zone.SAFE }) { boughtLastTurn = false; return }

        // 여관열쇠가 없음
        if (!p.anyBuyOn()) throw Stop("여관열쇠가 없어요 — 위치 › 열쇠 구매 단계를 켜면 자동으로 사 와요")
        if (boughtLastTurn) throw Stop("열쇠를 샀는데도 여관열쇠가 안 써져요 — 구매 순서를 확인하세요")
        buyKeys()
    }

    private suspend fun buyKeys() {
        val pr = p
        setStatus("열쇠 없음 → 귀환 주문서")
        if (read().zone != Zone.SAFE) {
            tap(Spot.RETURN, 300)
            if (!waitFor(10_000) { it.zone == Zone.SAFE }) throw Stop("귀환 주문서로 마을에 가지 못했어요 — 귀환 위치를 확인하세요")
            delay(1000)
        }
        setStatus("말하는 두루마리 → 말섬 여관")
        tap(Spot.TALK_SCROLL, pr.talkWait.toLong())
        for (s in Spot.BUYS) if (pr.isOn(s)) {
            setStatus("열쇠 구매 · ${s.short}")
            tap(s, pr.buyGap.toLong())
        }
        setStatus("여관열쇠 사용")
        tap(Spot.INN_KEY, 3000)
        boughtLastTurn = true
    }
}
