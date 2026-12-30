package com.devdooooo.hunt

import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** ATS 매니저에만 있는 사냥 설정 */
abstract class ElfHuntPage : HuntPage() {
    protected var comboHints: () -> Unit = {}
    override fun afterRefresh() = comboHints()

    protected fun prepareSettings(group: Section) {
        val refill = detail(group, "refill", "출발 전 회복",
            power({ p.refillOn }) { p.refillOn = it },
            "마을에 도착하면 소울과 힐을 번갈아 써서 채운 뒤 준비를 시작해요.\n소울이 꺼져 있으면 MP는 저절로 차기를 기다려요.\nHP는 꺼 두어도 ${DEPART_HP}% 이상이어야 출발해요.") {
            if (!p.refillOn) "꺼짐 · HP ${DEPART_HP}% 이상이면 출발"
            else "HP ${p.refillHp}% · MP ${p.refillMp}% 이상이면 출발"
        }.body
        numberLine(refill, "HP", "출발 HP", p.refillHp, "% 이상", DEPART_HP..100) { p.refillHp = it }
        numberLine(refill, "MP", "출발 MP", p.refillMp, "% 이상", 0..100) { p.refillMp = it }
        numberLine(refill, "최대", "회복 최대 대기", p.refillMin, "분 기다리기", 1..30) { p.refillMin = it }

        val town = detail(group, "town", "마을 정리",
            power({ p.townOn }) { p.townOn = it },
            "귀환하면 판매 → 구매 → 어스 순서로 진행해요.\n판매할 물건은 [위치] › 상점에서 켜고 꺼요.\n\n말하는 두루마리 즐겨찾기에 필요한 곳\n· [오렌] 텔레포터\n· [하이네] 무기 방어구 상인\n· [트리아] 중앙 시장\n· [켄트] 잡화 상인") {
            if (p.townOn) "판매 → 구매 → 어스" else "꺼짐"
        }.body
        numberLine(town, "와퍼", "와퍼 구매 개수", p.buyWaferCnt, "개 구매", 1..9999) { p.buyWaferCnt = it }
    }

    protected fun partyAndEvent(group: Section) {
        val party = detail(group, "party", "어스 받기",
            power({ p.partyOn }) { p.partyOn = it },
            "출발 전 켄트에서 파티를 맺고 어스를 받아요. 초대가 3번 안 되면 건너뛰어요.\n어스 요정 위치는 [위치] › 여관·정비에서 정해요.",
            warning = { missingKey(Spot.PARTY, "파티", p.partyOn) }) {
            if (p.partyOn) "최대 ${p.partyWaitSec}초 대기" else "꺼짐"
        }.body
        numberLine(party, "최대", "어스 최대 대기", p.partyWaitSec, "초 기다리기", 5..300) { p.partyWaitSec = it }

        val event = detail(group, "event", "이벤트") {
            "새해 버프 ${onOff(p.newYearOn)}"
        }.body
        switchLine(event, "새해 버프", power({ p.newYearOn }) { p.newYearOn = it },
            "마을 준비 때 어스 다음에 기란 마을로 가서 새해 깃발을 눌러 버프를 받아요.\n말하는 두루마리를 한 장 더 써요. 버프를 못 받아도 사냥은 계속해요.")
    }

    protected fun soulAndHeal(group: Section) {
        val soul = detail(group, "soul", "소울 (MP 회복)",
            power({ p.soulOn }) { p.soulOn = it },
            "끄면 그 단계를 건너뛰어요. 소울과 그 뒤의 힐은 한 세트라, 힐을 꺼도 함께 나가요.",
            warning = { missingKey(Spot.SOUL, "소울", !p.comboOn && p.soulOn) }) {
            when {
                p.comboOn -> "자동 조합이 켜져 있어 쉬는 중"
                !p.soulOn -> "꺼짐"
                else -> "MP ${p.soulLowMp}% 이하 ${p.soulLowSec}초 · ${p.soulHighMp}% 이상 ${p.soulHighSec}초"
            }
        }.body
        title(soul, "MP에 따른 간격")
        sentence(soul, "MP",
            numberField("MP 부족 기준", p.soulLowMp) { p.soulLowMp = it.coerceIn(0, 100) },
            "% 이하일 때 간격",
            numberField("MP 부족할 때 간격", p.soulLowSec) { p.soulLowSec = it.coerceIn(5, 600) },
            "초")
        sentence(soul, "MP",
            numberField("MP 여유 기준", p.soulHighMp) { p.soulHighMp = it.coerceIn(0, 100) },
            "% 이상일 때 간격",
            numberField("MP 여유 있을 때 간격", p.soulHighSec) { p.soulHighSec = it.coerceIn(5, 600) },
            "초")
        numberLine(soul, "그 사이일 때 간격", "MP 보통일 때 간격", p.soulSec, "초", 5..600) { p.soulSec = it }
        title(soul, "사용 조건")
        numberLine(soul, "HP", "소울 사용 HP", p.soulMinHp, "% 이상일 때만 사용", 0..100) { p.soulMinHp = it }
        title(soul, "소울 뒤에 쓸 힐")
        choice(soul, listOf("익힐 1번", "일반 힐 2번"), if (p.mpCombo == 1) 0 else 1) {
            p.mpCombo = if (it == 0) 1 else 0
        }
        val gheal = numberLine(soul, "소울", "소울 뒤 익힐 대기", p.soulGhealSec, "초 뒤에 사용", 0..30) { p.soulGhealSec = it }
        val normal = numberLine(soul, "소울", "소울 뒤 일반 힐 대기", p.soulHealSec, "초 뒤에 사용", 0..30) { p.soulHealSec = it }
        showWhen(gheal) { p.mpCombo == 1 }
        showWhen(normal) { p.mpCombo != 1 }

        val heal = detail(group, "heal", "힐",
            power({ p.healOn }) { p.healOn = it },
            "MP가 넉넉하고 HP가 낮을 때 써요. 소울 뒤에 나가는 힐과는 따로예요.",
            warning = { missingKey(Spot.HEAL, "힐", !p.comboOn && p.healOn) }) {
            when {
                p.comboOn -> "자동 조합이 켜져 있어 쉬는 중"
                !p.healOn -> "꺼짐"
                else -> "MP ${p.healMp}% 이상 · HP ${p.healHp}% 미만 · ${p.healSec}초 간격"
            }
        }.body
        numberLine(heal, "MP", "힐 MP 기준", p.healMp, "% 이상", 0..100) { p.healMp = it }
        sentence(heal, "HP",
            numberField("힐 HP 기준", p.healHp) { p.healHp = it.coerceIn(0, 100) },
            "% 미만일 때 간격",
            numberField("힐 간격", p.healSec) { p.healSec = it.coerceIn(1, 600) },
            "초")
    }

    protected fun idleSettings(group: Section) {
        val idle = detail(group, "arrow_idle", "화살이 안 줄면 텔레포트",
            dim = { p.arrowIdleSec == 0 }) {
            if (p.arrowIdleSec == 0) "꺼짐" else "${p.arrowIdleSec}초"
        }.body
        numberLine(idle, "화살이", "화살이 안 줄 때 대기", p.arrowIdleSec,
            "초 동안 안 줄면 텔레포트 (0 = 끔)", 0..120) { p.arrowIdleSec = it }
    }

    protected fun debuffAndRepair(group: Section) {
        val debuff = detail(group, "debuff", "디버프",
            power({ p.debuffOn }) { p.debuffOn = it },
            "사일런스 · 커스 패럴라이즈 · 디케이 포션\n리무브로 풀리지 않으면 귀환해요.",
            warning = { missingKey(Spot.DEBUFF_FIX, "리무브", p.debuffOn && p.debuffMode == 1) }) {
            when {
                !p.debuffOn -> "꺼짐"
                p.debuffMode == 0 -> "감지하면 귀환"
                else -> "감지하면 텔레포트 후 리무브"
            }
        }.body
        title(debuff, "감지하면")
        choice(debuff, listOf("귀환", "텔레포트 후 리무브"), p.debuffMode.coerceIn(0, 1)) {
            p.debuffMode = it
        }
        val noKey = TextView(this).apply {
            text = "리무브 키가 없어서 지금은 귀환해요.\n[퍼플 버튼] › 리무브에서 키를 정해 주세요."
            textSize = 15f
            setTextColor(DANGER)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, px(8), 0, 0)
        }
        debuff.addView(noKey)
        showWhen(noKey) { p.debuffMode == 1 && !p.isOn(Spot.DEBUFF_FIX) }
        numberLine(debuff, "마을에서 최대", "디버프 마을 최대 대기", p.debuffWaitMin,
            "분 기다리기", 1..60) { p.debuffWaitMin = it }

        val repair = detail(group, "repair", "무기 수리",
            power({ p.dmgOn }) { p.dmgOn = it },
            "인벤토리 첫 칸의 무기를 확인하고 숫돌로 수리해요.",
            warning = { missingKey(Spot.WHET, "숫돌", p.dmgOn) }) {
            if (p.dmgOn) "손상도 ${p.dmgMin} 이상 · ${p.dmgSec}초마다 확인" else "꺼짐"
        }.body
        numberLine(repair, "", "무기 확인 간격", p.dmgSec, "초마다 확인 (최소 30)", 30..600) { p.dmgSec = it }
        numberLine(repair, "손상도", "수리할 손상도", p.dmgMin, "이상이면 수리", 1..99) { p.dmgMin = it }
    }

    protected fun returnSettings() {
        val group = section("return", 4, "귀환 조건") {
            listOfNotNull(
                if (p.huntLoopOn) "${p.huntLoopMin}분마다" else null,
                "HP ${p.hpReturn}%",
                if (p.arrowMin > 0) "화살 ${p.arrowMin}발 이하" else null
            ).joinToString(" · ")
        }
        huntLoopSettings(group)
        val hp = detail(group, "return_hp", "귀환 HP") {
            "${p.hpReturn}% 이하면 귀환"
        }.body
        numberLine(hp, "HP", "귀환 HP", p.hpReturn, "% 이하면 귀환", 0..80) { p.hpReturn = it }
        val arrows = detail(group, "return_arrow", "귀환 화살",
            dim = { p.arrowMin == 0 }) {
            if (p.arrowMin == 0) "꺼짐" else "${p.arrowMin}발 이하면 귀환"
        }.body
        numberLine(arrows, "화살", "귀환 화살", p.arrowMin, "발 이하면 귀환 (0 = 끔)", 0..99999) { p.arrowMin = it }
    }

    protected fun stopSettings(addSlot: (LinearLayout) -> Unit) {
        val group = section("stop", 6, "종료 · 알림") {
            "예약 종료 ${onOff(p.stopAt > 0L)} · 진동 ${onOff(p.vibrate)} · 알림음 ${onOff(p.sound)}"
        }
        val stop = detail(group, "scheduled", "예약 종료",
            power({ p.stopAt > 0L }) { p.scheduleStop(it) },
            "다시 시작해도 예약 시각은 그대로예요. 실행 중에만 작동해요. 마을에 있으면 그대로 멈추고, ATS 중이면 말하는 두루마리로 오렌에 가서 멈춰요. 안 되면 귀환하며, 마을 확인 실패 시 3초 간격으로 총 5회까지 시도하고 알려요.") {
            if (p.stopAt > 0L) stopTimeLabel(p.stopAt) else "꺼짐"
        }.body
        sentence(stop, numberField("종료까지", p.stopMinutes, validate = {
            if (validStopMinutes(it)) null else "10~1440분 사이의 10분 단위로 입력하세요. 현재 ${p.stopMinutes}분 유지"
        }) { p.changeStopMinutes(it) }, "분 뒤 종료 (10분 단위)")
        val stopInfo = sub(stopTimeLabel(p.stopAt))
        stop.addView(stopInfo)
        watchHunt { stopInfo.text = stopTimeLabel(p.stopAt) }
        addSlot(stop)

        val limit = detail(group, "hunt_limit", "이 시간이 지나면 멈춤",
            dim = { p.huntMaxMin == 0 }) {
            if (p.huntMaxMin == 0) "꺼짐" else "${p.huntMaxMin}분"
        }.body
        numberLine(limit, "", "사냥 최대 시간", p.huntMaxMin,
            "분 지나면 멈춤 (0 = 끔)", 0..600) { p.huntMaxMin = it }
        val cycles = detail(group, "cycles", "최대 사이클") {
            if (p.maxTurns == 0) "무제한" else "${p.maxTurns}사이클"
        }.body
        numberLine(cycles, "", "최대 사이클", p.maxTurns,
            "사이클 뒤 멈춤 (0 = 무제한)", 0..999) { p.maxTurns = it }
        alertSettings(group)
    }

    protected fun advancedSettings() {
        val box = section("advanced", null, "고급") {
            "상점 터치 ${msToSec(p.shopGap)}초 · 이동 대기 ${msToSec(p.talkWait)}초"
        }.body
        sentence(box, "상점 터치 간격", numberField("상점 터치 간격", p.shopGap, decimal = true) {
            p.shopGap = it.coerceIn(300, 10000)
        }, "초")
        sentence(box, "말하는 두루마리 이동 대기", numberField("말하는 두루마리 이동 대기", p.talkWait, decimal = true) {
            p.talkWait = it.coerceIn(500, 20000)
        }, "초")
        if (adminShown) {
            box.addView(sub("개수 입력 방식: " + listOf(
                "백스페이스 + 숫자 + 엔터",
                "숫자만 + 엔터",
                "0 앞 커서: 끝 0 빼고 + 엔터",
                "백스페이스 + 한 글자씩 + 엔터",
                "백스페이스 + 숫자 + 보내기 버튼"
            ).getOrElse(p.qtyMode) { "?" }))
        }
    }
}
