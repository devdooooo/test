package com.devdooooo.hunt

import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ScrollView

/** 턴사냥의 사냥 설정 */
abstract class TurnHuntPage : HuntPage() {
    protected lateinit var purpleFold: Fold

    override fun onRefresh() {
        refreshHunt()
    }

    override fun goToKey(spot: Spot) {
        val target = keyButtons[spot] ?: return
        selectTab(1)
        purpleFold.show(true)
        scrollToKey(target, 1)
    }

    /** 펼친 뒤 실제 위치가 정해지면 키 줄을 보여 줘요. */
    private fun scrollToKey(target: View, page: Int) {
        val scroll = pages[page].parent as? ScrollView ?: return
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val observer = scroll.viewTreeObserver
                if (observer.isAlive) observer.removeOnPreDrawListener(this)
                if (!target.isShown || scroll.height <= 0) return true
                val rect = Rect()
                target.getDrawingRect(rect)
                scroll.offsetDescendantRectToMyCoords(target, rect)
                val y = rect.centerY() - scroll.height / 2
                scroll.scrollTo(0, y.coerceAtLeast(0))
                return true
            }
        }
        scroll.viewTreeObserver.addOnPreDrawListener(listener)
        scroll.requestLayout()
        scroll.invalidate()
    }

    protected fun prepareSettings(addStock: (Section) -> Unit) {
        val group = section("prepare", 2, "사냥 준비") {
            enabledNames(
                true to "MP ${p.mpFull}% 출발",
                (p.autoBuy || (!p.tpMagic && p.tpOn) || p.retOn || p.eatMeat) to "구매",
                p.sellNalppa to "날빠 판매",
                p.potionOn to "파란물약"
            )
        }

        val rest = detail(group, "rest", "출발 전 회복",
            description = "여관에서 MP가 이만큼 찰 때까지 쉬어요. HP는 ${DEPART_HP}% 이상이어야 출발해요.") {
            "여관에서 MP ${p.mpFull}% · 최대 ${p.restMaxMin}분"
        }.body
        numberLine(rest, "MP", "출발 MP", p.mpFull,
            "% 이상이면 출발", 50..100) { p.mpFull = it }
        numberLine(rest, "회복은 최대", "MP·HP 회복 제한 시간", p.restMaxMin,
            "분까지", 1..120) { p.restMaxMin = it }

        addStock(group)

        val sell = detail(group, "sell", "자동 판매",
            power({ p.sellNalppa }) { p.sellNalppa = it },
            "사냥 후 무게가 50% 이상이면 오렌 비우스에게 판매해요.\n말하는 두루마리 즐겨찾기에 '[오렌] 텔레포터'가 필요해요.") {
            when {
                !p.sellNalppa -> "꺼짐"
                p.sellMamul -> "날빠 · 마물의 기운"
                else -> "날빠"
            }
        }.body
        switchLine(sell, "마물의 기운도 판매",
            power({ p.sellMamul }) { p.sellMamul = it })

        val gear = detail(group, "gear", "장비 세트 · 버프",
            description = "MP 회복 세트는 나머지 번호를 써요.") {
            if (p.intSetIs2) "지능 2번 · MP 회복 1번" else "지능 1번 · MP 회복 2번"
        }.body
        title(gear, "지능 세트 번호")
        choice(gear, listOf("1번", "2번"), if (p.intSetIs2) 1 else 0) {
            p.intSetIs2 = it == 1
        }

        lateinit var potion: Detail
        potion = detail(group, "potion", "파란물약",
            power({ p.potionOn }) { p.potionOn = it },
            "여관에서 MP를 채울 때 효과가 꺼져 있으면 마셔요.",
            warning = {
                if (p.potionOn && p.key(Spot.BLUE_POTION) == Key.NONE) {
                    Warning("파란물약 키 없음") {
                        potion.show(true)
                        keyButtons[Spot.BLUE_POTION]?.let { scrollToKey(it, 2) }
                    }
                } else null
            }) {
            if (p.potionOn) "F${p.potionTab} 탭 · ${keyText(Spot.BLUE_POTION)}" else "꺼짐"
        }
        title(potion.body, "퀵슬롯 탭")
        choice(potion.body, listOf("F1", "F2", "F3"), p.potionTab - 1) {
            p.potionTab = it + 1
        }
        keyRow(potion.body, Spot.BLUE_POTION)
    }

    protected fun huntingSettings() {
        val group = section("hunting", 3, "사냥 중") {
            enabledNames(
                (p.teleIdleSec > 0 || p.teleMaxSec > 0 || p.hpTele ||
                    p.teleHpDrop > 0 || p.attackTele || (p.admin && p.ettinTele)) to "텔레포트",
                p.turnUndead to "턴 언데드"
            )
        }

        dangerSettings(group)

        val tele = detail(group, "idle_tele", "MP가 안 줄면 텔레포트") {
            "${p.teleIdleSec}초 동안 그대로면 이동" +
                if (p.teleMaxSec > 0) " · 길어도 ${p.teleMaxSec}초마다" else ""
        }.body
        numberLine(tele, "MP가", "MP가 줄지 않을 때", p.teleIdleSec,
            "초 동안 안 줄면 이동", 1..60) { p.teleIdleSec = it }
        numberLine(tele, "길어도", "텔레포트 최대 간격", p.teleMaxSec,
            "초마다 이동 (0 = 끔)", 0..600) { p.teleMaxSec = it }

        val undead = detail(group, "turn_undead", "턴 언데드",
            power({ p.turnUndead }) { p.turnUndead = it },
            "내 주위를 돌아가며 턴 언데드를 써요.",
            warning = { missingKey(Spot.TURN_UNDEAD, "턴 언데드", p.turnUndead) }) {
            if (p.turnUndead) "${p.undeadRing}범위 · ${msToSec(p.undeadSpinMs)}초" else "꺼짐"
        }.body
        choice(undead, listOf("1범위", "2범위"), p.undeadRing - 1) { p.undeadRing = it + 1 }
        sentence(undead, if (p.undeadRing == 1) "바로 옆 8방향" else "바로 옆과 한 칸 바깥까지")
        sentence(undead, numberField("턴 언데드 사용 간격", p.undeadSpinMs, decimal = true) {
            p.undeadSpinMs = it.coerceIn(300, 1000)
        }, "초마다 한 자리씩")
    }

    protected fun returnSettings() {
        fun limits() = "MP ${p.mpReturn}% · HP ${p.hpReturn}% 이하"
        val group = section("return", 4, "귀환 조건") {
            (if (p.huntLoopOn) "${p.huntLoopMin}분마다 · " else "") + limits()
        }
        huntLoopSettings(group)

        val back = detail(group, "return_limits", "귀환 MP · HP") {
            limits()
        }.body
        numberLine(back, "MP", "귀환 MP", p.mpReturn,
            "% 이하면 귀환", 0..90) { p.mpReturn = it }
        numberLine(back, "HP", "귀환 HP", p.hpReturn,
            "% 이하면 귀환", 0..80) { p.hpReturn = it }
        numberLine(back, "오렌 설벽에서는 HP", "오렌 설벽 귀환 HP", p.berHp,
            "% 이하면 귀환", 10..99) { p.berHp = it }
    }

    protected fun stopSettings() {
        fun turnLimit() = if (p.maxTurns == 0) "무제한" else "${p.maxTurns}턴"
        val group = section("stop", 6, "종료 · 알림") {
            "최대 턴 ${turnLimit()} · 진동 ${onOff(p.vibrate)} · 알림음 ${onOff(p.sound)}"
        }
        val turns = detail(group, "turn_limit", "최대 턴") {
            turnLimit()
        }.body
        numberLine(turns, "", "최대 턴", p.maxTurns,
            "턴 뒤 멈춤 (0 = 무제한)", 0..999) { p.maxTurns = it }

        alertSettings(group)
    }

    protected fun advancedSettings() {
        val box = section("advanced", null, "고급") {
            "세트·버프 ${msToSec(p.buffGap)}초 · 방 대여 ${msToSec(p.buyGap)}초 · 이동 대기 ${msToSec(p.talkWait)}초"
        }.body
        sentence(box, "세트·버프 간격",
            numberField("세트·버프 간격", p.buffGap, decimal = true) {
                p.buffGap = it.coerceIn(300, 10000)
            }, "초")
        sentence(box, "방 대여 후 터치 간격",
            numberField("방 대여 후 터치 간격", p.buyGap, decimal = true) {
                p.buyGap = it.coerceIn(300, 10000)
            }, "초")
        sentence(box, "말하는 두루마리 이동 대기",
            numberField("말하는 두루마리 이동 대기", p.talkWait, decimal = true) {
                p.talkWait = it.coerceIn(1000, 20000)
            }, "초")
    }
}
