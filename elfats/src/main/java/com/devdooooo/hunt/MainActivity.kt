package com.devdooooo.hunt

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * 설정 화면: 처음 설정(권한) · 사용 순서 · 사냥 설정 숫자 · 위치 상태 · 업데이트
 * 위치는 게임 화면에서 플로팅 바 [위치] 로 정함.
 */
class MainActivity : SettingsActivity() {
    /** 관리자 카드의 실시간 로그 전송 상태 */
    private lateinit var liveText: TextView
    private lateinit var learnText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val header = buildPages()
        adminShown = p.admin
        // 제목을 7번 연속 탭하면 관리자 모드 켜기/끄기 — 서버(시트)가 관리자라고 한 기기만, 아니면 반응 없음
        var taps = 0; var lastTap = 0L
        header.setOnClickListener {
            val t = android.os.SystemClock.uptimeMillis()
            taps = if (t - lastTap < 600) taps + 1 else 1
            lastTap = t
            if (taps >= 7) {
                taps = 0
                if (!License.isAdmin(this)) return@setOnClickListener
                p.admin = !p.admin
                DLog.init(this)
                Notice.show(this, if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐")
                recreate()
            }
        }
        addHomeCards()

        // ---- 사용 순서 ----
        val guide = fold("사용 순서")
        guide.addView(sub("1. '퍼플 버튼' 탭에서 버튼을 정해요.\n2. 축순 기억 목록 첫 줄에 사냥터를 저장해요.\n   이름이 '##버땅12시'가 아니면 [위치] › 📷 로 등록해요.\n3. 퍼플 게임 화면에서 ▶ 를 눌러요.\n4. 멈출 때는 ■ 또는 볼륨 다운 키를 눌러요.\n\n사냥 순서\n마을 정리 → 입장 → ATS 사냥 → 귀환 → 반복\nATS 시간이 끝나면 말하는 섬 여관에서 멈추고, 사망하면 잠시 뒤 다시 시작해요."))
        addProfileCard()
        addLicenseCard()

        // ===== 탭 2: 퍼플 버튼 =====
        root = pages[1]
        // ---- 퍼플 버튼 ----
        purpleKeyCard()
        val keyCard = card("퍼플 버튼")   // 항목마다 접고 펼침 (Doo 12/24)
        keyCard.addView(sub("항목을 눌러 펼친 뒤 골라요. 고르면 바로 저장돼요.\n쓰지 않으면 '안 씀'을 골라 주세요.\n* 표시는 꼭 필요한 버튼이에요.\n자동 구매 물건의 개수도 여기서 고른 칸을 보고 확인해요."))
        keyCard.addView(sub("게임 화면의 [키설정]에서 하나씩 쉽게 정할 수도 있어요."))
        // 탭 여는 버튼은 고정 (예전에 위치 마커로 정해 둔 것만 보임)
        for (sp in Spot.values().filter { it.isAction && (it !in Spot.TABS || p.key(it) == Key.POS) }) {
            keyItem(keyCard, sp)
            if (sp == Spot.TELE) {
                stockItem(keyCard, Stock.RET, "귀환 주문서 (베르)")
                stockItem(keyCard, Stock.ARROW, "화살")
                stockItem(keyCard, Stock.RED, "체력 회복제")
            }
        }

        // ===== 탭 3: 턴 설정 =====
        root = pages[2]
        huntPlaceCard()
        // ---- 자주 켜고 끄는 것은 접지 않고 한곳에 (Doo 12/24) ----
        val sw = card("켜기 · 끄기")
        val swFolds = ArrayList<Fold>()
        fun swShow() = swFolds.forEach { it.update() }
        toggle(sw, "소울 (MP 회복)", p.soulOn) { p.soulOn = it; swShow() }
        toggle(sw, "힐", p.healOn) { p.healOn = it; swShow() }
        toggle(sw, "어스 받기", p.partyOn) { p.partyOn = it; swShow() }
        sw.addView(sub("끄면 그 단계를 건너뛰어요. 소울과 그 뒤의 힐은 한 세트라, 힐을 꺼도 함께 나가요.\n자세한 값은 아래 각 칸에서 정해요."))
        val comboBox = fold("자동 조합") { p.comboSummary() }
        swFolds += lastFold
        var comboHints: () -> Unit = {}

        fun drawCombo() {
            comboBox.removeAllViews()
            val goalText = sub("")
            val tripleText = sub("")
            val arrowText = sub("")
            fun amount(n: Int) = String.format(java.util.Locale.KOREA, "%,d", n)

            fun hints() {
                goalText.text = when (ComboGoal.values()[p.comboGoal]) {
                    ComboGoal.RECOVER -> "MP를 95%까지 채워요."
                    ComboGoal.KEEP -> "출발할 때의 MP를 50~90% 안에서 유지해요."
                    ComboGoal.DRAIN -> "${p.huntLoopMin}분 뒤 MP 5%로 귀환해요. 만피·만엠으로 다시 출발해요."
                }
                tripleText.text = p.comboGuide()
                val arrows = p.comboArrows()
                arrowText.text = when {
                    !p.comboOn -> "자동 조합을 켜면 출발 화살을 계산해요."
                    p.comboPoly == 0 -> "변신을 고르면 출발 화살을 계산해요."
                    !p.loopOnNow && !p.comboDrain -> "시간마다 귀환이 꺼져 있어 출발 화살을 계산할 수 없어요."
                    arrows != null -> {
                        val extra = maxOf(500, p.arrowMin + 200)
                        "출발할 때 화살 ${amount(arrows)}발 (예상 소모 + ${amount(extra)}발). 촐기·와퍼를 쓸 때 기준이에요."
                    }
                    else -> "변신과 사냥 시간을 확인해 주세요."
                }
            }
            comboHints = ::hints

            fun number(label: String, value: Int, save: (Int) -> Unit) {
                num(comboBox, label, value) {
                    save(it)
                    hints()
                }
            }

            fun changed() {
                swShow()
                drawCombo()
            }

            fun missing(kind: Int): Boolean {
                val heal = if (kind % 2 == 1) Spot.GHEAL else Spot.HEAL
                val names = if (kind == p.comboKind) p.comboMissing()
                    else listOf(Spot.SOUL, heal).filter { p.key(it) == Key.NONE }.map { it.label }
                if (names.isEmpty()) return false
                Notice.show(this, "퍼플 버튼에서 ${names.joinToString("·")} 키를 정해 주세요.", long = true)
                return true
            }

            toggle(comboBox, "자동 조합", p.comboOn) { on ->
                if (on && missing(p.comboKind)) {
                    drawCombo()
                } else {
                    p.comboOn = on
                    Notice.show(this, if (on) p.comboGuide()
                        else "자동 조합을 껐어요. 게임 ATS의 트리플도 꺼 주세요.", long = true)
                    changed()
                }
            }
            comboBox.addView(sub("켜면 아래 소울·힐 설정은 쉬고 앱이 HP·MP를 보고 써요. 끄면 원래 설정대로 돌아가요."))

            title(comboBox, "조합")
            fun chooseKind(n: Int) {
                if (n == p.comboKind) return
                if (p.comboOn && missing(n)) return
                p.comboKind = n
                Notice.show(this, p.comboGuide(), long = true)
                changed()
            }
            segment(comboBox, Prefs.COMBO_KINDS.take(2), p.comboKind) { chooseKind(it) }
            segment(comboBox, Prefs.COMBO_KINDS.drop(2), p.comboKind - 2) { chooseKind(it + 2) }

            title(comboBox, "목표")
            val goals = ComboGoal.values().filter { Combo.allowed(p.comboTriple, it) }
            segment(comboBox, goals.map { it.label }, goals.indexOfFirst { it.ordinal == p.comboGoal }) { i ->
                if (p.comboGoal != goals[i].ordinal) {
                    p.comboGoal = goals[i].ordinal
                    Notice.show(this, p.comboGuide(), long = true)
                    changed()
                }
            }
            if (!p.comboTriple) comboBox.addView(sub("소진형은 트리플이 있는 조합에서만 고를 수 있어요."))
            comboBox.addView(goalText)
            comboBox.addView(tripleText)
            if (p.comboTriple) {
                number("게임에 넣은 트리플 간격 (초, 0 = 안 적음)", p.comboTripleSec) {
                    p.comboTripleSec = it
                }
            }

            title(comboBox, "변신")
            fun choosePoly(n: Int) {
                if (n == p.comboPoly) return
                p.comboPoly = n
                changed()
            }
            segment(comboBox, Prefs.COMBO_POLYS.take(3), p.comboPoly) { choosePoly(it) }
            segment(comboBox, Prefs.COMBO_POLYS.drop(3), p.comboPoly - 3) { choosePoly(it + 3) }
            if (p.comboPoly == 5) number("공속 × 1000", p.comboRate) { p.comboRate = it }
            comboBox.addView(arrowText)

            title(comboBox, "내 캐릭터 수치")
            number("최대 HP", p.comboMaxHp) { p.comboMaxHp = it }
            number("최대 MP", p.comboMaxMp) { p.comboMaxMp = it }
            number("소울로 쓰는 HP", p.comboSoulHp) { p.comboSoulHp = it }
            number("소울로 얻는 MP", p.comboSoulMp) { p.comboSoulMp = it }
            number("힐 MP", p.comboHealMp) { p.comboHealMp = it }
            number("익힐 MP", p.comboGhealMp) { p.comboGhealMp = it }
            number("트리플 MP", p.comboTripleMp) { p.comboTripleMp = it }
            hints()
        }
        drawCombo()
        keyItems += { swShow(); comboHints() }

        stockCard()
        // ---- 기능별로 접고 펼치는 칸 (Doo 12/23) ----
        val back = fold("귀환 · 사냥 시간") {
            (if (p.huntLoopOn) "${p.huntLoopMin}분마다 귀환 · " else "") +
                "HP ${p.hpReturn}% 이하" +
                (if (p.arrowMin > 0) " · 화살 ${p.arrowMin}발 이하" else "") +
                "면 귀환"
        }
        toggle(back, "시간마다 귀환해서 다시 준비", p.huntLoopOn) { p.huntLoopOn = it; comboHints() }
        num(back, "사냥 시간 (분)", p.huntLoopMin) { p.huntLoopMin = it.coerceIn(1, 600); comboHints() }
        num(back, "귀환 HP (% 이하)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 80) }
        num(back, "귀환 화살 (발 이하, 0 = 끔)", p.arrowMin) { p.arrowMin = it.coerceIn(0, 99999); comboHints() }
        num(back, "화살이 줄지 않으면 텔레포트\n(초, 0 = 끔)", p.arrowIdleSec) { p.arrowIdleSec = it.coerceIn(0, 120) }
        num(back, "이 시간이 지나면 멈춤 (분, 0 = 끔)", p.huntMaxMin) { p.huntMaxMin = it.coerceIn(0, 600) }
        val stopInfo = sub(stopTimeLabel(p.stopAt))
        toggle(back, "예약 종료", p.stopAt > 0L) {
            p.scheduleStop(it)
            stopInfo.text = stopTimeLabel(p.stopAt)
        }
        num(back, "종료까지 (분, 10분 단위)", p.stopMinutes, validate = {
            if (validStopMinutes(it)) null else "10~1440분 사이의 10분 단위로 입력하세요. 현재 ${p.stopMinutes}분 유지"
        }) {
            p.changeStopMinutes(it)
            stopInfo.text = stopTimeLabel(p.stopAt)
        }
        back.addView(stopInfo)
        back.addView(sub("다시 시작해도 예약 시각은 그대로예요. 실행 중에만 작동해요. 마을에 있으면 그대로 멈추고, ATS 중이면 말하는 두루마리로 오렌에 가서 멈춰요. 안 되면 귀환하며, 마을 확인 실패 시 3초 간격으로 총 5회까지 시도하고 알려요."))
        stockItem(back, Stock.RET, "예약 귀환 퀵슬롯 · 귀환 주문서와 공유", "scheduledReturn")
        toggle(back, "사망 후 사냥 재개", p.deathResume) { p.deathResume = it }
        num(back, "사망 후 대기 (분)", p.deathWaitMin) { p.deathWaitMin = it.coerceIn(0, 120) }
        back.addView(sub("사망 후 사냥 재개를 끄면 마을로 돌아온 뒤 알리고 멈춰요."))
        rejoinRows(back)
        resumeRows(back)

        val refill = fold("출발 전 회복") { if (!p.refillOn) "꺼짐 · HP ${DEPART_HP}% 이상이면 출발" else "HP ${p.refillHp}% · MP ${p.refillMp}% 이상이면 출발" }
        toggle(refill, "출발 전 회복", p.refillOn) { p.refillOn = it }
        refill.addView(sub("마을에 도착하면 소울과 힐을 번갈아 써서 채운 뒤 준비를 시작해요.\n소울이 꺼져 있으면 MP는 저절로 차기를 기다려요.\nHP는 꺼 두어도 ${DEPART_HP}% 이상이어야 출발해요."))
        num(refill, "HP (% 이상)", p.refillHp) { p.refillHp = it.coerceIn(DEPART_HP, 100) }
        num(refill, "MP (% 이상)", p.refillMp) { p.refillMp = it.coerceIn(0, 100) }
        num(refill, "최대 대기 (분)", p.refillMin) { p.refillMin = it.coerceIn(1, 30) }

        val soul = fold("소울 (MP 회복)") {
            if (p.comboOn) "자동 조합이 켜져 있어 쉬는 중"
            else if (!p.soulOn) "꺼짐"
            else if (!p.isOn(Spot.SOUL)) "소울 키 없음"
            else "MP 부족 ${p.soulLowSec}초 · 보통 ${p.soulSec}초 · 여유 ${p.soulHighSec}초마다"
        }
        swFolds += lastFold; keyItems += ::swShow
        title(soul, "소울 뒤에 쓸 힐")
        pickOne(soul, listOf("익힐 1번", "일반 힐 2번"), if (p.mpCombo == 1) 0 else 1) { p.mpCombo = if (it == 0) 1 else 0 }
        num(soul, "소울 → 익힐 (초 뒤)", p.soulGhealSec) { p.soulGhealSec = it.coerceIn(0, 30) }
        num(soul, "소울 → 일반 힐 (초 뒤)", p.soulHealSec) { p.soulHealSec = it.coerceIn(0, 30) }
        num(soul, "MP 부족 기준 (% 이하)", p.soulLowMp) { p.soulLowMp = it.coerceIn(0, 100) }
        num(soul, "MP 부족할 때 간격 (초)", p.soulLowSec) { p.soulLowSec = it.coerceIn(5, 600) }
        num(soul, "MP 여유 기준 (% 이상)", p.soulHighMp) { p.soulHighMp = it.coerceIn(0, 100) }
        num(soul, "MP 여유 있을 때 간격 (초)", p.soulHighSec) { p.soulHighSec = it.coerceIn(5, 600) }
        num(soul, "MP 보통일 때 간격 (초)", p.soulSec) { p.soulSec = it.coerceIn(5, 600) }
        num(soul, "사용할 HP (% 이상)", p.soulMinHp) { p.soulMinHp = it.coerceIn(0, 100) }

        dangerCard()

        val heal = fold("힐") {
            if (p.comboOn) "자동 조합이 켜져 있어 쉬는 중"
            else if (!p.healOn) "꺼짐"
            else "MP ${p.healMp}% 이상 · HP ${p.healHp}% 미만 · ${p.healSec}초 간격"
        }
        swFolds += lastFold
        heal.addView(sub("MP가 넉넉하고 HP가 낮을 때 써요. 소울 뒤에 나가는 힐과는 따로예요."))
        num(heal, "MP (% 이상)", p.healMp) { p.healMp = it.coerceIn(0, 100) }
        num(heal, "HP (% 미만)", p.healHp) { p.healHp = it.coerceIn(0, 100) }
        num(heal, "다음 힐까지 (초)", p.healSec) { p.healSec = it.coerceIn(1, 600) }

        val debuff = fold("디버프") { if (!p.debuffOn) "꺼짐" else if (p.debuffMode == 0) "귀환" else "텔레포트 후 리무브" + (if (p.isOn(Spot.DEBUFF_FIX)) "" else " · 리무브 키 없음") }
        toggle(debuff, "디버프 감지", p.debuffOn) { p.debuffOn = it }
        debuff.addView(sub("사일런스 · 커스 패럴라이즈 · 디케이 포션"))
        title(debuff, "감지하면")
        // 리무브 키가 없으면 고른 대로 못 하니 바로 알려 줌
        val noKey = TextView(this).apply {
            text = "리무브 키가 없어서 지금은 귀환해요.\n[퍼플 버튼] › 리무브에서 키를 정해 주세요."
            textSize = 15f; setTextColor(DANGER); typeface = Typeface.DEFAULT_BOLD; setPadding(0, px(8), 0, 0)
        }
        fun showNoKey() { noKey.visibility = if (p.debuffMode == 1 && !p.isOn(Spot.DEBUFF_FIX)) android.view.View.VISIBLE else android.view.View.GONE }
        pickOne(debuff, listOf("귀환", "텔레포트 후 리무브"), p.debuffMode.coerceIn(0, 1)) { p.debuffMode = it; showNoKey() }
        debuff.addView(noKey); showNoKey(); keyItems += ::showNoKey
        debuff.addView(sub("리무브로 풀리지 않으면 귀환해요."))
        num(debuff, "마을 최대 대기 (분)", p.debuffWaitMin) { p.debuffWaitMin = it.coerceIn(1, 60) }

        val dmg = fold("무기 수리") { if (p.dmgOn) "손상도 ${p.dmgMin} 이상 · ${p.dmgSec}초마다 확인" else "꺼짐" }
        toggle(dmg, "무기 자동 수리", p.dmgOn) { p.dmgOn = it }
        dmg.addView(sub("인벤토리 첫 칸의 무기를 확인하고 숫돌로 수리해요."))
        num(dmg, "확인 간격 (초, 최소 30)", p.dmgSec) { p.dmgSec = it.coerceIn(30, 600) }
        num(dmg, "수리할 손상도 (이상)", p.dmgMin) { p.dmgMin = it.coerceIn(1, 99) }

        // ---- 어스 파티 ----
        val ec = fold("어스 받기") { onOff(p.partyOn) }
        ec.addView(sub("출발 전 켄트에서 파티를 맺고 어스를 받아요. 초대가 3번 안 되면 건너뛰어요.\n어스 요정 위치는 [위치] › 여관·정비에서 정해요."))
        swFolds += lastFold
        num(ec, "최대 대기 (초)", p.partyWaitSec) { p.partyWaitSec = it.coerceIn(5, 300) }

        // ---- 요정: 마을 정리 ----
        val shop = fold("마을 정리") { onOff(p.townOn) }
        shop.addView(sub("귀환하면 판매 → 구매 → 어스 순서로 진행해요.\n판매할 물건은 [위치] › 상점에서 켜고 꺼요.\n\n말하는 두루마리 즐겨찾기에 필요한 곳\n· [오렌] 텔레포터\n· [하이네] 무기 방어구 상인\n· [트리아] 중앙 시장\n· [켄트] 잡화 상인"))
        toggle(shop, "마을 정리", p.townOn) { p.townOn = it }
        num(shop, "와퍼 구매 개수", p.buyWaferCnt) { p.buyWaferCnt = it.coerceIn(1, 9999) }

        if (adminShown) shop.addView(sub("개수 입력 방식: " + listOf("백스페이스 + 숫자 + 엔터", "숫자만 + 엔터", "0 앞 커서: 끝 0 빼고 + 엔터", "백스페이스 + 한 글자씩 + 엔터", "백스페이스 + 숫자 + 보내기 버튼").getOrElse(p.qtyMode) { "?" }))
        num(shop, "상점 터치 간격 (1000 = 1초)", p.shopGap) { p.shopGap = it.coerceIn(300, 10000) }

        val etc = fold("실행 · 알림") { "최대 ${if (p.maxTurns == 0) "무제한" else "${p.maxTurns}사이클"} · 진동 ${onOff(p.vibrate)} · 소리 ${onOff(p.sound)}" }
        num(etc, "최대 사이클 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        num(etc, "말하는 두루마리 이동 대기\n(1000 = 1초)", p.talkWait) { p.talkWait = it.coerceIn(500, 20000) }
        toggle(etc, "퍼플에서만 플로팅 바 표시\n(벗어나면 일시정지)", p.purpleOnly) { p.purpleOnly = it }
        toggle(etc, "정지 시 진동", p.vibrate) { p.vibrate = it }
        toggle(etc, "정지 시 알림음", p.sound) { p.sound = it }

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 녹화·몬스터 학습·디버그 기록)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = fold("사냥 기록", open = true)
        rep.addView(sub("경험치를 1회·시간·일·주·월 단위로 보여 줘요."))
        button(rep, "📊 사냥 기록 보기", primary = true) { startActivity(Intent(this, ReportActivity::class.java)) }
        button(rep, "📝 활동 기록 보기") { startActivity(Intent(this, EventLogActivity::class.java)) }

        addReportCard(okLabel = "보내기")

        // ---- 여기부터 관리자만 (전체 기록) ----
        learnText = sub("")
        if (adminShown) {
        // ---- 녹화 (문제 확인용) ----
        val recCard = fold("🎥 녹화 (문제 확인용)")
        val recs = Recorder.files(this)
        recCard.addView(sub("🎥 녹화: 플로팅 바 [녹화]를 켜 두면(녹화대기) ▶ 실행부터 한 사이클(귀환)까지 자동 녹화 · 한 번에 최대 20분, 최근 5개 보관. 사냥 기록 창에서도 보낼 수 있어요\n" +
            if (recs.isEmpty()) "저장된 녹화 없음" else recs.joinToString("\n") { "· ${it.name} (${it.length() / 1024 / 1024}MB)" }))
        button(recCard, "최근 녹화 + 기록 Claude에게 보내기 (공유)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요") else Recorder.share(this, f)
        }
        button(recCard, "최근 녹화 다운로드 (다운로드/ElfATS 폴더)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요")
            else Thread {
                val ok = Recorder.download(this, f)
                ui.post { Notice.show(this, if (ok) "다운로드/ElfATS 폴더에 저장했어요" else "저장하지 못했어요", long = true) }
            }.start()
        }
        // ---- 몬스터 학습 ----
        val lc = fold("몬스터 학습 (회피용)")
        lc.addView(sub("플로팅 바 [학습] → 몬스터·동작(공격/이동/정지)을 고르고 화면의 그 몬스터를 탭하면 1장씩 모여요. '아님'(배경·다른 몹)도 꼭 모아 주세요. 다 모으면 [Claude에게 보내기]로 보내 주시면 학습해서 앱에 넣어요.\n화면 녹화 영상(mp4)을 보내 주셔도 돼요."))
        lc.addView(learnText)
        button(lc, "Claude에게 보내기 (zip 공유)") {
            Thread { val ok = Learn.share(this); ui.post { if (!ok) Notice.show(this, "모은 사진이 없어요") } }.start()
        }
        button(lc, "다운로드 (다운로드/ElfATS 폴더에 zip)") {
            Thread { val ok = Learn.download(this); ui.post { Notice.show(this, if (ok) "다운로드/ElfATS 폴더에 저장했어요" else "모은 사진이 없거나 저장 실패", long = true) } }.start()
        }
        var learnArmed = false
        lateinit var learnClr: TextView
        learnClr = button(lc, "모은 사진 모두 지우기") {
            if (!learnArmed) { learnArmed = true; learnClr.text = "한 번 더 누르면 지움" }
            else { Learn.clear(this); learnArmed = false; learnClr.text = "모은 사진 모두 지우기"; refresh() }
        }

        }

        // ---- 디버그 기록 (관리자만) ----
        logText = sub("")
        if (adminShown) {
        val dbg = fold("전체 기록 (관리자)") { "기록 ${onOff(p.debugLog)}" }
        dbg.addView(sub("사이클마다 단계·터치 좌표·이미지 일치율·MP/HP/존/ATS 판독을 기록하고(녹화를 보낼 때 그 시간 기록이 자동으로 같이 가요), 이미지를 못 찾거나 멈출 때 화면을 저장해요. 문제가 생기면 [Claude에게 보내기]로 공유 → Claude 앱을 골라 보내 주세요."))
        toggle(dbg, "디버그 모드 (5분 사냥 반복 + 녹화)", p.debugRun) { p.debugRun = it }
        dbg.addView(sub("켜 둔 동안만 5분마다 귀환해요. 원래 사냥 시간 설정은 그대로예요. 녹화는 한 판에 약 100MB예요."))
        button(dbg, "디버그 결과 보기") {
            android.app.AlertDialog.Builder(this)
                .setTitle("디버그 결과 · 최근 50판")
                .setMessage(DebugRuns.text(this))
                .setPositiveButton("닫기", null)
                .setNeutralButton("비우기") { _, _ ->
                    android.app.AlertDialog.Builder(this)
                        .setMessage("디버그 결과를 모두 비울까요?")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("비우기") { _, _ ->
                            val ok = DebugRuns.clear(this)
                            android.widget.Toast.makeText(
                                this,
                                if (ok) "결과를 비웠어요." else "결과를 지우지 못했어요.",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }.show()
                }.show()
        }
        toggle(dbg, "기록 켜기", p.debugLog) { p.debugLog = it; DLog.init(this) }
        toggle(dbg, "실시간 로그 전송", p.liveLog) { LiveLog.turned(this, it); liveText.text = LiveLog.statusText(this) }
        liveText = sub(LiveLog.statusText(this)); dbg.addView(liveText)
        dbg.addView(logText)
        button(dbg, "Claude에게 보내기 (공유)") { DLog.share(this) }
        button(dbg, "기록 다운로드 (다운로드/ElfATS 폴더)") {
            Thread {
                val n = DLog.download(this)
                ui.post { Notice.show(this, if (n > 0) "다운로드/ElfATS 폴더에 ${n}개 저장했어요" else "저장할 기록이 없어요", long = true) }
            }.start()
        }
        button(dbg, "기록 지우기") {
            DLog.clear()
            ui.postDelayed({ logText.text = DLog.sizeText() }, 300)
        }
        button(dbg, "관리자 모드 끄기") { p.admin = false; DLog.init(this); recreate() }
        }

        // ===== 탭 5: 이미지 =====
        root = pages[4]
        // ---- 위치 상태 ----
        val sp = fold("이미지 등록 상태", open = true)
        spotText = sub("")
        sp.addView(sub("등록은 게임 화면의 [위치] › 📷 에서 해요."))
        sp.addView(spotText)

        // ===== 탭 6: 이벤트 =====
        root = pages[5]
        val eventCard = card("이벤트")
        toggle(eventCard, "새해 버프", p.newYearOn) { p.newYearOn = it }
        eventCard.addView(sub("마을 준비 때 어스 다음에 기란 마을로 가서 새해 깃발을 눌러 버프를 받아요.\n말하는 두루마리를 한 장 더 써요. 버프를 못 받아도 사냥은 계속해요."))

        selectTab(p.lastTab.coerceIn(0, tabs.size - 1))

        if (p.fieldNotice) {
            val dialog = ThemeWindow(this, R.drawable.win_place, "사냥터 설정이 바뀌었어요")
            dialog.text("'필드'가 없어지고 '일반'으로 바뀌었어요.\n\n1. 축순 기억 목록 첫 줄을 던전 입구로 바꿔 주세요.\n2. 사냥 설정에서 ATS 장소를 확인해 주세요.")
            dialog.buttons(right = "확인", dismissOnClick = false) {
                p.fieldNotice = false
                selectTab(2)
                dialog.dismiss()
            }
            showSettingsWindow(dialog)
        }
    }

    override val subtitle = "리니지 클래식 ATS 자동 사냥"
    override fun barShownText() = "✓ 플로팅 바 켜짐 (퍼플에서만 표시)"
    override val barHiddenText = "플로팅 바 꺼짐 · 맨 위 [플로팅 바]를 눌러 주세요"
    override fun onRefresh() { learnText.text = Learn.summary(this); keyItems.forEach { it() } }
    override val tabs = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "사냥 설정", "📊" to "기록", "🖼️" to "이미지", "🎉" to "이벤트")

    override fun onPause() { super.onPause(); Front.mainOpen = false }
    override fun onResume() { Front.mainOpen = true; super.onResume() }

    /** 사냥터 설정: 사냥터 (일반 / PC방) → ATS 장소 (고른 사냥터에서 갈 수 있는 곳만) */
    private fun huntPlaceCard() {
        val c = fold("사냥터", open = true) {
            AREAS[if (p.pcRoom) 1 else 0] + " · " + if (p.pcRoom) Prefs.PC_DUNGEONS[p.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)].name
                else Prefs.PORTAL_DUNGEONS[p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)]
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(box)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        fun place(label: String, on: Boolean, enabled: Boolean = true, pick: () -> Unit) {
            box.addView(android.widget.RadioButton(this).apply {
                text = label; textSize = 16f; isChecked = on
                setTextColor(if (on) ACCENT_DARK else TEXT); typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                buttonTintList = android.content.res.ColorStateList(states, intArrayOf(ACCENT, 0xFF9AA8A0.toInt()))
                setPadding(px(8), px(11), 0, px(11))
                isEnabled = enabled; if (!enabled) alpha = 0.45f
                setOnClickListener { pick() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            divider(box)
        }
        fun render() {
            box.removeAllViews()
            segment(box, AREAS, if (p.pcRoom) 1 else 0) { i -> p.pcRoom = i == 1; render() }
            title(box, "ATS 장소")
            if (p.pcRoom) {
                val cur = p.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)
                Prefs.PC_DUNGEONS.forEachIndexed { i, d -> place(d.name, i == cur) { p.pcDungeon = i; render() } }
            } else {
                val cur = p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)
                Prefs.PORTAL_DUNGEONS.forEachIndexed { i, name ->
                    val blocked = Prefs.placeBlocked(i, p.lastLevel)
                    place(if (blocked) "$name (${Prefs.LAND_MAX_LEVEL}레벨부터 못 들어가요)" else name, i == cur, !blocked) {
                        p.pcDungeon = p.pcDungeon   // 아직 안 고른 PC방 장소는 예전 '심연' 값을 따라가므로 먼저 고정
                        p.portalDungeon = i; p.huntAbyss = i == 1
                        render()
                    }
                }
            }
        }
        render()
    }

    /** 물건 개수 유지 (Doo 12/23): 물건 줄을 누르면 펼쳐져서 켜기·미만·채울 개수를 고침. 바꾸면 바로 저장. 칸은 [퍼플 버튼] 탭에서만 정함 (Doo 12/24) */
    private fun stockCard() {
        fun label(st: Stock) = KeyItem.values().first { it.stock == st }.label.removeSuffix(" 주문서").removePrefix("체력 ")
        val c = fold("자동 구매") { Stock.values().joinToString(" · ") { keepShort(label(it), p.buyOn(it), p.stLess(it), p.stKeep(it)) } }
        c.addView(sub("마을에서 개수를 확인하고 부족한 만큼 구매해요.\n물건을 넣어 둔 칸은 '퍼플 버튼' 탭에서 정해요."))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(list)
        var open: Stock? = Stock.values().firstOrNull { p.isOpen("물건_${it.name}", false) }
        fun summary(st: Stock) = if (st == Stock.TP && p.tpMagic) "마법 사용" else keepText(p.buyOn(st), p.stLess(st), p.stKeep(st))
        fun render() {
            list.removeAllViews()
            for (st in Stock.values()) {
                val item = KeyItem.values().first { it.stock == st }
                val isOpen = st == open
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(px(12), px(10), px(12), px(12))
                    background = GradientDrawable().apply { setColor(if (isOpen) ACCENT_SOFT else CARD); cornerRadius = 14 * dp; setStroke(px(if (isOpen) 2 else 1), if (isOpen) ACCENT else LINE) }
                }
                list.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
                // 제목 줄: 그림 · 이름 · 지금 설정
                val sum = TextView(this).apply { text = summary(st); textSize = 14f; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(if (p.buyOn(st)) SUB else DANGER) }
                box.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; contentDescription = "물건 ${st.name}"
                    itemPic(this@MainActivity, item.pic)?.let { b -> addView(android.widget.ImageView(this@MainActivity).apply { setImageBitmap(b) }, LinearLayout.LayoutParams(px(40), px(40)).apply { rightMargin = px(10) }) }
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(TextView(this@MainActivity).apply { text = item.label; textSize = 18f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD })
                        addView(sum)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(this@MainActivity).apply { text = if (isOpen) "접기 ▲" else "펼치기 ▼"; textSize = 13f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD })
                    setOnClickListener { open = if (isOpen) null else st; Stock.values().forEach { p.setOpen("물건_${it.name}", it == open) }; render() }
                })
                if (!isOpen) continue
                if (st == Stock.TP) {
                    segment(box, listOf("주문서", "마법"), if (p.tpMagic) 1 else 0) { i -> p.tpMagic = i == 1; render() }
                    if (p.tpMagic) continue
                }
                toggle(box, "자동 구매", p.buyOn(st)) { on -> p.setBuyOn(st, on); box.post { render() } }
                if (st == Stock.RET) {
                    title(box, "주문서 종류")
                    segment(box, listOf("귀환", "혈맹 귀환"), if (p.retClan) 1 else 0) { i -> p.retClan = i == 1; render() }
                }
                title(box, "개수")
                val per = if (st == Stock.ARROW) p.arrowPerUnit.coerceAtLeast(1) else 1
                if (st == Stock.ARROW) box.addView(sub("시간 귀환을 켜면 한 판 예상 소모량에 5%와 귀환용 화살을 더해 미리 삽니다. 설정한 구매 목표를 넘지 않아요."))
                keepNums(box, p.stLess(st), p.stKeep(st), if (st == Stock.ARROW) 99999 else BIUS_MAX, floor = if (st == Stock.ARROW) p.arrowMin + 1 else 0, unit = per) { less, keep ->
                    p.setStLess(st, less); p.setStKeep(st, keep); sum.text = summary(st)
                }
                if (st == Stock.TELE) {
                    box.addView(sub(if (p.teleWare) "오렌 창고에서 꺼내요." else "트리아 시장 최저가로 구매해요."))
                }
            }
        }
        render()
        wareCard { render() }
    }

    /** 창고 물건은 개수만 확인하고 사용하지 않음 */
    private fun wareCard(refreshStock: () -> Unit) {
        fun summary(): String {
            val enabled = WareSlot.values().filter { p.wareOn(it) }
            val missing = enabled.firstOrNull { p.wareSlot(it) == 0 }
            if (missing != null) return "${missing.label} 칸을 골라 주세요"
            val parts = enabled.map { s ->
                "${s.items[p.wareItem(s)].label} ${p.wareKeep(s)}"
            }.toMutableList()
            if (p.teleWare && p.buyOn(Stock.TELE)) parts += "축순 ${p.stKeep(Stock.TELE)}"
            return parts.joinToString(" · ").ifEmpty { "꺼짐" }
        }

        val c = fold("창고에서 꺼내기") { summary() }
        c.addView(sub("마을에서 개수를 보고 모자라면 오렌 창고에서 꺼내요.\n물약은 마시지 않아요."))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(list)

        fun render() {
            list.removeAllViews()
            for (s in WareSlot.values()) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    contentDescription = "창고 ${s.name}"
                }
                list.addView(box)
                title(box, s.label)
                toggle(box, "꺼내기", p.wareOn(s)) { on ->
                    p.setWareOn(s, on)
                    box.post { render() }
                }
                if (!p.wareOn(s)) continue
                pickOne(box, s.items.map { it.label }, p.wareItem(s)) { i ->
                    p.setWareItem(s, i)
                    box.post { render() }
                }
                title(box, "퀵슬롯 탭")
                segment(box, listOf("F1", "F2", "F3"), p.wareTab(s) - 1) { i ->
                    p.setWareTab(s, i + 1)
                    render()
                }
                title(box, "단축키")
                val slot = p.wareSlot(s)
                for (start in listOf(5, 9)) {
                    segment(box, (start..start + 3).map { "F$it" }, slot - start) { i ->
                        p.setWareSlot(s, start + i)
                        render()
                    }
                }
                if (slot == 0) {
                    box.addView(sub("${s.label} 칸을 골라 주세요"))
                } else {
                    val clash = KeyItem.values().firstOrNull { item ->
                        val saved = item.saved(p)
                        !saved.off && saved.tab == p.wareTab(s) && saved.slot == slot
                    }
                    if (clash != null) {
                        box.addView(sub("'${clash.label}' 칸과 겹쳐요").apply {
                            setTextColor(DANGER)
                        })
                    }
                }
                title(box, "개수")
                keepNums(box, p.wareLess(s), p.wareKeep(s), keepMax = 9999, warehouse = true) { less, keep ->
                    p.setWareLess(s, less)
                    p.setWareKeep(s, keep)
                }
            }
            title(list, "축순")
            pickOne(list, listOf("경매장", "창고"), if (p.teleWare) 1 else 0) { i ->
                p.teleWare = i == 1
                refreshStock()
            }
        }
        render()
    }

    // ---------- 퍼플 버튼 탭: 누르는 키와 개수를 세는 칸을 여기 한 곳에서만 정함 (Doo 12/24) ----------
    /** 키를 바꾼 뒤 칸들을 다시 그림 */
    private val keyItems = ArrayList<() -> Unit>()
    /** 펼친 항목 하나 (처음엔 모두 접힘, Doo 12/24) */
    private var openKey: String? = null
    private val TAB_KEYS = setOf(Key.F1, Key.F2, Key.F3)

    /** 그 칸을 이미 쓰는 다른 것 ("'축순'과"). null = 안 겹침 */
    private fun keyClash(item: KeyItem?, tab: Int?, k: Key): String? {
        val slot = k.slot
        if (tab == null || slot == null || item == null) return null
        return item.clash(p, SlotPick(tab, slot))?.let { "'$it'${withMark(it)}" }
    }

    /** 누르는 행동. 같은 물건의 개수도 이 칸에서 셈 */
    private fun keyItem(parent: LinearLayout, sp: Spot) {
        val slotted = sp in Spot.SLOT_TAB
        val def = sp.key!!
        val slots = Key.values().filter { it.slot != null }.chunked(4)
        val etc = Key.values().filter { it.tpl != null && it.slot == null && it !in TAB_KEYS }
        keyBox(parent, sp.name, sp.label + if (sp.required) " *" else "", KeyItem.values().firstOrNull { it.spot == sp },
            now = { (if (slotted) p.tab(sp) else null) to p.key(sp) }, text = { p.placeText(sp) },
            rows = { key ->
                // 탭 여는 버튼(F1~F3)은 그 버튼과 위치 마커만. 퀵슬롯에 넣지 않는 행동(ATS·인벤토리)은 Alt+G·Tab 같은 버튼도
                val main = if (def in TAB_KEYS) listOf(listOf(def)) else if (def != Key.NONE && def.slot == null) listOf(etc) + slots else slots
                // 저장해 둔 키가 목록에 없던 것이면 그것도 보임
                main + listOf((if (key in main.flatten() || key == Key.NONE || key == Key.POS) emptyList() else listOf(key)) + Key.NONE + Key.POS)
            }) { tab, k ->
                val was = p.key(sp)
                if (tab != null) p.setPlace(sp, tab, k) else p.setKey(sp, k)
                if (k == Key.POS && was != Key.POS) Notice.show(this, "게임 화면의 플로팅 바 [위치]에서 마커를 옮겨 주세요", long = true)
            }
    }

    /** 사냥 순서에서 따로 누르는 행동이 없는 물건 (귀환 주문서·화살·체력 회복제): 이 칸을 보고 개수를 셈 */
    private fun stockItem(parent: LinearLayout, st: Stock, label: String, id: String = st.name) = keyBox(parent, id, label, KeyItem.values().first { it.stock == st },
        now = { p.stTab(st) to fKey(p.stSlot(st)) }, text = { p.stPlace(st) }, rows = { Key.values().filter { it.slot != null }.chunked(4) }) { tab, k -> p.setStPlace(st, tab!!, k.slot!!) }

    /** 칸 하나: 접히면 이름과 지금 키만, 누르면 그 항목만 펼쳐져 [퀵슬롯 탭]·[단축키] 큰 버튼으로 바로 저장. 겹치면 먼저 물음 */
    private fun keyBox(parent: LinearLayout, id: String, label: String, item: KeyItem?, now: () -> Pair<Int?, Key>, text: () -> String, rows: (Key) -> List<List<Key>>, store: (Int?, Key) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; contentDescription = "키 $id"
        }
        parent.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
        /** 겹쳐서 아직 저장하지 않은 것 */
        var pending: Pair<Int?, Key>? = null
        var shown: Any? = null
        fun draw() {
            val open = openKey == id
            if (!open) pending = null
            val (tab, key) = pending ?: now()
            val state = listOf(open, pending, tab, key, text())
            if (state == shown) return
            shown = state
            box.removeAllViews()
            // 자동 구매 칸과 같은 모양
            box.setPadding(px(12), px(4), px(12), px(if (open) 12 else 4))
            box.background = GradientDrawable().apply { setColor(if (open) ACCENT_SOFT else CARD); cornerRadius = 14 * dp; setStroke(px(if (open) 2 else 1), if (open) ACCENT else LINE) }
            fun save(t: Int?, k: Key) { store(t, k); pending = null; refresh() }
            fun choose(t: Int?, k: Key) { if (keyClash(item, t, k) == null) save(t, k) else { pending = t to k; draw() } }

            box.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(48)
                contentDescription = "$label 키, " + if (open) "펼쳐짐" else "접힘"
                setOnClickListener {
                    openKey = if (open) null else id; keyItems.forEach { it() }
                    // 위쪽 항목이 접히며 화면이 밀려도 방금 펼친 항목이 다 보이게
                    if (!open) box.post { box.requestRectangleOnScreen(android.graphics.Rect(0, 0, box.width, box.height)) }
                }
                addView(TextView(this@MainActivity).apply { this.text = label; textSize = 18f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(this@MainActivity).apply { this.text = text(); textSize = 14f; setTextColor(SUB); setPadding(px(8), 0, 0, 0) })
                addView(TextView(this@MainActivity).apply { this.text = if (open) "▲" else "▼"; textSize = 13f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD; setPadding(px(10), 0, 0, 0) })
            })
            if (!open) return
            if (tab != null) {
                title(box, "퀵슬롯 탭")
                segment(box, listOf("F1", "F2", "F3"), tab - 1, top = 2) { choose(it + 1, key) }
            }
            title(box, "단축키")
            rows(key).forEachIndexed { i, r -> segment(box, r.map { it.label }, r.indexOf(key), top = if (i == 0) 2 else 6) { choose(tab, r[it]) } }
            if (pending != null) {
                box.addView(TextView(this).apply {
                    this.text = "${keyClash(item, tab, key)} 겹치는 칸이라 저장하지 않았어요. 다시 골라 주세요."
                    textSize = 15f; setTextColor(DANGER); typeface = Typeface.DEFAULT_BOLD; setPadding(0, px(8), 0, 0)
                })
                segment(box, listOf("그대로 저장"), -1) { save(tab, key) }
            }
        }
        draw(); keyItems += ::draw
    }
}
