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
 * 설정 화면: 처음 설정(권한) · 사용 순서 · 턴 설정 숫자 · 위치 상태 · 업데이트
 * 위치는 게임 화면에서 플로팅 바 [위치] 로 정함.
 */
class MainActivity : SettingsActivity() {
    /** 관리자 카드의 실시간 로그 전송 상태 */
    private lateinit var liveText: TextView
    companion object {
        /** 설정 화면이 떠 있음 (팝업 창과 구분 — 설정 화면은 퍼플을 다 가림) */
        @Volatile var shown = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val header = buildPages()
        // 제목을 7번 연속 탭하면 관리자 모드 켜기/끄기. 서버 시트에서 '관리자'로 체크한 기기만 — 아니면 아무 반응 없음
        var taps = 0; var lastTap = 0L
        header.setOnClickListener {
            val t = android.os.SystemClock.uptimeMillis()
            taps = if (t - lastTap < 600) taps + 1 else 1
            lastTap = t
            if (taps >= 7) {
                taps = 0
                val was = p.admin
                // 방금 시트에서 체크·해제한 것도 바로 반영되게 서버에 한 번 물어봄 (인터넷이 안 되면 24시간 안의 마지막 결과)
                Thread {
                    License.checkOnline(this, force = true)
                    ui.post {
                        if (isFinishing) return@post
                        if (License.isAdmin(this)) {
                            p.admin = !was
                            Notice.show(this, if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐")
                        }
                        DLog.init(this)
                        if (p.admin != was) recreate()
                    }
                }.start()
            }
        }
        addHomeCards()

        // ---- 사용 순서 ----
        val guide = fold("사용 순서")
        guide.addView(sub(
            "1. 아래 '퍼플 버튼'에서 행동마다 누를 퍼플 키(F1~F12, Alt+G 등)를 고르기 — 버튼은 화면에서 글자로 찾아 눌러요\n" +
            "2. 축순 기억 목록 이름을 ##버땅12시 로 (다른 이름이면 [위치] › 📷 이미지 등록)\n" +
            "3. 대화 선택지·두루마리 목록·셀레나·공간의 일그러짐은 이미지로 자동으로 찾아요\n" +
            "4. 여관·사냥터·오렌 설벽 어디서든 ▶ 실행 — 지금 위치를 보고 이어서 시작\n" +
            "5. 정지: 플로팅 바 ■ 또는 볼륨 다운 키. 문제가 생기면 스스로 멈추고 알림\n\n" +
            "턴: MP 가득 → 축순(##버땅12시) → 일그러짐 입장 → ATS 사냥 → MP 부족·HP 위험 → 여관열쇠 → 메디 → 반복\n" +
            "여관열쇠로 안 들어가지면: 귀환 → 말하는 두루마리 › 말하는 섬 여관 → 셀레나 › 방을 대여한다 (이미 빌렸으면 건너뜀) → 셀레나 › 방 또는 홀로 들어간다"
        ))
        addLicenseCard()

        // ===== 탭 2: 퍼플 버튼 =====
        root = pages[1]
        // ---- 퍼플 버튼 ----
        val keyCard = fold("퍼플 버튼 (행동마다 누를 키)", open = true)
        keyCard.addView(sub("탭해서 바꾸기. '안 씀'이면 그 단계를 건너뛰어요 (축순·ATS·여관열쇠는 꼭 필요)"))
        keyCard.addView(sub("단축키(F5~F12)는 모두 아래에서 고른 퀵슬롯 탭 하나에 넣어 주세요. 기능을 쓸 때마다 그 탭을 먼저 눌러서, 잘못 터치해 다른 탭이 열려 있어도 제대로 동작해요."))
        title(keyCard, "단축키를 넣어 둔 퀵슬롯 탭 (기본 F1)")
        pickOne(keyCard, listOf("F1", "F2", "F3"), p.slotTab - 1) { p.slotTab = it + 1 }
        for (sp in Spot.values().filter { it.isAction }) keyRow(keyCard, sp)

        // ===== 탭 3: 턴 설정 =====
        root = pages[2]
        // ---- 사냥터 설정 (요정사냥과 같은 모양) ----
        val dungeons = listOf("버림받은 자들의 땅", "버림받은 자들의 땅:심연")
        val place = fold("사냥터 설정", open = true) { AREAS[if (p.pcRoom) 1 else 0] + " · " + dungeons[if (p.huntAbyss) 1 else 0] }
        title(place, "사냥터")
        pickOne(place, AREAS, if (p.pcRoom) 1 else 0) { p.pcRoom = it == 1 }
        choice(place, "ATS 장소", dungeons, if (p.huntAbyss) 1 else 0) { p.huntAbyss = it == 1 }
        stockCard()
        // ---- 기능별로 접고 펼치는 칸 (Doo 12/23) ----
        val back = fold("귀환 · MP 회복") { "MP ${p.mpReturn}% · HP ${p.hpReturn}% 이하면 귀환" }
        num(back, "MP 귀환 기준 (% 이하)", p.mpReturn) { p.mpReturn = it.coerceIn(0, 90) }
        num(back, "HP 위험 귀환 (% 이하)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 95) }
        num(back, "오렌 설벽에서 베르 (HP % 이하)", p.berHp) { p.berHp = it.coerceIn(10, 99) }
        num(back, "MP 가득 기준 (% 이상)", p.mpFull) { p.mpFull = it.coerceIn(50, 100) }
        num(back, "MP 회복 최대 대기 (분)", p.restMaxMin) { p.restMaxMin = it.coerceIn(1, 120) }
        toggle(back, "여관열쇠 쓰기 전에 ATS 끄기", p.atsOffBeforeReturn) { p.atsOffBeforeReturn = it }

        val tele = fold("텔레포트") { "MP ${p.teleIdleSec}초 그대로 · HP ${p.teleHpDrop}% 감소 · ${p.teleMaxSec}초마다" }
        num(tele, "텔레포트: MP가 안 줄면 몇 초 뒤 (적 찾기, 기본 5)", p.teleIdleSec) { p.teleIdleSec = it.coerceIn(1, 60) }
        num(tele, "텔레포트: 1초 안에 HP가 몇 % 깎이면 바로 (기본 10, 0 = 끔)", p.teleHpDrop) { p.teleHpDrop = it.coerceIn(0, 100) }
        num(tele, "텔레포트: 마지막 텔포 후 몇 초 지나면 무조건 (기본 15, 0 = 끔)", p.teleMaxSec) { p.teleMaxSec = it.coerceIn(0, 600) }

        val undead = fold("턴 언데드 보조") { onOff(p.turnUndead) }
        toggle(undead, "턴 언데드 보조 (ATS 중 '선택받지 못한 자' 보이면 F5 → 터치)", p.turnUndead) { p.turnUndead = it }
        num(undead, "턴 언데드 간격 (ms)", p.tuGapMs) { p.tuGapMs = it.coerceIn(500, 10000) }

        val sell = fold("날빠 · 마물 판매") { if (!p.sellNalppa) "꺼짐" else if (p.sellMamul) "날빠 · 마물 같이 판매" else "날빠만 판매" }
        toggle(sell, "날빠판매 ON (ATS 끝나고 무게 50% 이상이면 오렌 비우스에서 판매 후 여관 — 두루마리 즐겨찾기에 '[오렌] 텔레포터' 필요)", p.sellNalppa) { p.sellNalppa = it }
        toggle(sell, "날빠 팔 때 마물의 기운도 같이 판매", p.sellMamul) { p.sellMamul = it }

        val gear = fold("장비 세트 · 버프") { if (p.intSetIs2) "지능 2번 · 엠틱 1번" else "지능 1번 · 엠틱 2번" }
        toggle(gear, "장비 세트 번호 바꾸기: 지능 = 2번, 엠틱 = 1번 (끄면 지능 1번 · 엠틱 2번)", p.intSetIs2) { p.intSetIs2 = it }
        num(gear, "세트·버프 사이 간격 (ms)", p.buffGap) { p.buffGap = it.coerceIn(300, 10000) }

        val etc = fold("실행 · 알림") { "최대 ${if (p.maxTurns == 0) "무제한" else "${p.maxTurns}턴"} · 진동 ${onOff(p.vibrate)} · 소리 ${onOff(p.sound)}" }
        num(etc, "최대 턴 수 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        num(etc, "말하는 두루마리 후 대기 (ms)", p.talkWait) { p.talkWait = it.coerceIn(1000, 20000) }
        num(etc, "대여 후 추가 터치 간격 (ms)", p.buyGap) { p.buyGap = it.coerceIn(300, 10000) }
        toggle(etc, "퍼플 화면에서만 플로팅 바 보이기 (사냥 중 다른 앱으로 가면 일시정지, 돌아오면 이어서)", p.purpleOnly) { p.purpleOnly = it }
        toggle(etc, "멈추면 진동", p.vibrate) { p.vibrate = it }
        toggle(etc, "멈추면 알림 소리", p.sound) { p.sound = it }

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 디버그 기록·녹화·개선용 자동 보내기)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = fold("사냥 기록", open = true)
        rep.addView(sub("턴마다 화면 왼쪽 아래 레벨·경험치 %(예: Lv.56 45.2323%)를 읽어서 1회당 · 시간당 · 일간 · 주간으로 보여줘요. 플로팅 바 [사냥 기록]으로도 열 수 있어요."))
        button(rep, "📊 사냥 기록 보기", primary = true) { startActivity(Intent(this, ReportActivity::class.java)) }

        addReportCard(okLabel = "신고하기")

        // ---- 디버그 기록 (관리자만) ----
        logText = sub("")
        adminShown = p.admin
        if (adminShown) {
        val dbg = fold("전체 기록 (관리자)") { "기록 ${onOff(p.debugLog)}" }
        dbg.addView(sub("턴마다 단계·터치 좌표·이미지 일치율·MP/HP/존/ATS 판독을 기록하고, 이미지를 못 찾거나 멈출 때 화면을 저장해요. 문제가 생기면 [Claude에게 보내기]로 공유 → Claude 앱을 골라 보내 주세요."))
        toggle(dbg, "기록 켜기", p.debugLog) { p.debugLog = it; DLog.init(this) }
        toggle(dbg, "실시간 로그 전송", p.liveLog) { LiveLog.turned(this, it); liveText.text = LiveLog.statusText(this) }
        liveText = sub(LiveLog.statusText(this)); dbg.addView(liveText)
        dbg.addView(logText)
        button(dbg, "Claude에게 보내기 (공유)") { DLog.share(this) }
        button(dbg, "기록 다운로드 (다운로드/TurnHunt 폴더)") {
            Thread {
                val n = DLog.download(this)
                ui.post { Notice.show(this, if (n > 0) "다운로드/TurnHunt 폴더에 ${n}개 저장했어요" else "저장할 기록이 없어요", long = true) }
            }.start()
        }
        button(dbg, "기록 지우기") {
            DLog.clear()
            ui.postDelayed({ logText.text = DLog.sizeText() }, 300)
        }
        // ---- 녹화 ----
        val recs = Recorder.files(this)
        dbg.addView(sub("🎥 녹화: 플로팅 바 [녹화]를 켜 두면(녹화대기) ▶ 실행부터 한 사이클 끝날 때까지 자동 녹화 (최근 5개 보관)\n" +
            if (recs.isEmpty()) "저장된 녹화 없음" else recs.joinToString("\n") { "· ${it.name} (${it.length() / 1024 / 1024}MB)" }))
        button(dbg, "최근 녹화 Claude에게 보내기 (공유)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요") else Recorder.share(this, f)
        }
        button(dbg, "최근 녹화 다운로드 (다운로드/TurnHunt 폴더)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Notice.show(this, "저장된 녹화가 없어요")
            else Thread {
                val ok = Recorder.download(this, f)
                ui.post { Notice.show(this, if (ok) "다운로드/TurnHunt 폴더에 저장했어요" else "저장하지 못했어요", long = true) }
            }.start()
        }
        // ---- 개선용 자동 보내기 ----
        dbg.addView(sub("📤 개선용 자동 보내기: 켜면 매 판 녹화해서 녹화+기록을 GitHub 릴리즈(turnhunt-latest, fb_ 파일)에 올려요 (최대 5판, 끝나면 저절로 꺼짐) → Claude가 보고 개선. 남은 판 ${p.fbLeft} · 보낸 횟수 ${p.fbSent} · 마지막 ${Feedback.lastResult.ifEmpty { "-" }}"))
        toggle(dbg, "개선용 자동 보내기 켜기 (5판)", p.fbOn) { p.fbOn = it; p.fbLeft = if (it) 5 else 0 }
        val tok = EditText(this).apply {
            hint = "GitHub 토큰 (github_pat_…)"; setText(p.fbToken); textSize = 13f; setTextColor(Color.WHITE); setHintTextColor(0x88FFFFFF.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        dbg.addView(tok)
        button(dbg, "토큰 저장") { p.fbToken = tok.text.toString().trim(); Notice.show(this, if (p.fbToken.isEmpty()) "토큰을 지웠어요" else "토큰을 저장했어요") }
        button(dbg, "관리자 모드 끄기") { p.admin = false; DLog.init(this); recreate() }
        }

        // ===== 탭 5: 이미지 =====
        root = pages[4]
        // ---- 위치 상태 ----
        val sp = fold("이미지로 찾는 것 (등록은 플로팅 바 [위치] › 📷)", open = true)
        spotText = sub("")
        sp.addView(spotText)

        selectTab(p.lastTab.coerceIn(0, tabs.size - 1))
    }

    override val subtitle = "리니지 클래식 ATS 자동 턴사냥"
    override fun barShownText() = if (p.purpleOnly) "✓ 플로팅 바 켜짐 (퍼플 화면에서만 보여요)" else "✓ 플로팅 바 표시 중"
    override val barHiddenText = "플로팅 바 꺼짐 — '플로팅 바 다시 띄우기'"
    override fun barReopenedText() = if (p.purpleOnly) "퍼플을 열면 화면 위쪽 가운데에 나와요" else super.barReopenedText()
    override val tabs = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "턴 설정", "📊" to "기록", "🖼️" to "이미지")

    override fun onStart() { super.onStart(); shown = true }
    override fun onStop() { super.onStop(); shown = false }

    /** 물건 개수 유지 (요정사냥과 같은 모양, Doo 12/23): 몇 개 미만이면 몇 개까지 */
    private fun stockCard() {
        fun tele() = if (p.tpMagic) "마법이라 안 삼" else keepText(p.tpOn, p.tpMin, p.tpKeep)
        val c = fold("물건 개수 유지") { "축순 ${keepText(p.autoBuy, p.scrollMin, p.buyCount)} · 순간이동 ${tele()} · 귀환 ${keepText(p.retOn, p.retMin, p.retKeep)}" }
        c.addView(sub("여관에서 MP가 다 차면 퀵슬롯 숫자를 보고, 모자란 만큼만 사서 출발해요. 바꾸면 바로 저장돼요."))
        fun item(name: String, on: Boolean, setOn: (Boolean) -> Unit, summary: () -> String, body: (LinearLayout) -> Unit) {
            val box = foldItem(c, name, "물건_$name", summary)
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE }
            toggle(box, "모자라면 사기", on) { setOn(it); inner.visibility = if (it) android.view.View.VISIBLE else android.view.View.GONE }
            body(inner); box.addView(inner)
        }
        item("축순", p.autoBuy, { p.autoBuy = it }, { keepText(p.autoBuy, p.scrollMin, p.buyCount) }) { b ->
            keepNums(b, p.scrollMin, p.buyCount, 9999) { less, keep -> p.scrollMin = less; p.buyCount = keep }
            b.addView(sub("트리아 시장에서 가장 싼 축순을 사요. 1개 미만이면 다 떨어졌을 때만 사요."))
        }
        item("순간이동", p.tpOn, { p.tpOn = it }, { tele() }) { b ->
            val nums = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (p.tpMagic) android.view.View.GONE else android.view.View.VISIBLE }
            pickOne(b, listOf("주문서", "마법 (안 삼)"), if (p.tpMagic) 1 else 0) { p.tpMagic = it == 1; nums.visibility = if (it == 1) android.view.View.GONE else android.view.View.VISIBLE }
            keepNums(nums, p.tpMin, p.tpKeep, BIUS_MAX) { less, keep -> p.tpMin = less; p.tpKeep = keep }
            b.addView(nums)
        }
        item("귀환", p.retOn, { p.retOn = it }, { (if (p.retClan) "혈맹 귀환 " else "") + keepText(p.retOn, p.retMin, p.retKeep) }) { b ->
            pickOne(b, listOf("귀환", "혈맹 귀환"), if (p.retClan) 1 else 0) { p.retClan = it == 1 }
            keepNums(b, p.retMin, p.retKeep, BIUS_MAX) { less, keep -> p.retMin = less; p.retKeep = keep }
        }
    }

    /** 제목 + 하나만 켜지는 스위치들. 하나를 켜면 나머지는 꺼지고, 켜진 것을 눌러도 꺼지지 않음 */
    private fun choice(parent: LinearLayout, title: String, options: List<String>, selected: Int, save: (Int) -> Unit) {
        parent.addView(TextView(this).apply {
            text = title; textSize = 14.5f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, px(14), 0, px(2))
        })
        var cur = selected
        val sws = ArrayList<Switch>()
        options.forEachIndexed { i, label ->
            toggle(parent, label, i == cur) { on ->
                if (on && i != cur) { cur = i; save(i) }
                sws.forEachIndexed { k, sw -> if (sw.isChecked != (k == cur)) sw.isChecked = k == cur }
            }
            sws += parent.getChildAt(parent.childCount - 1) as Switch
        }
    }
}
