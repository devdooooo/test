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
        guide.addView(sub("1. '퍼플 버튼' 탭에서 버튼을 정해요.\n2. 축순 기억 목록 첫 줄에 사냥터를 저장해요.\n   이름이 '##버땅12시'가 아니면 [위치] › 📷 로 등록해요.\n3. 퍼플 게임 화면에서 ▶ 를 눌러요.\n4. 멈출 때는 ■ 또는 볼륨 다운 키를 눌러요.\n\n사냥 순서\nMP 회복 → 축순 이동 → 입장 → ATS 사냥 → 여관 귀환 → 반복"))
        addProfileCard()
        addLicenseCard()

        // ===== 탭 2: 퍼플 버튼 =====
        root = pages[1]
        // ---- 퍼플 버튼 ----
        purpleKeyCard()
        val keyCard = fold("퍼플 버튼", open = true)
        keyCard.addView(sub("버튼을 눌러 바꿔요. 쓰지 않으면 '안 씀'을 골라 주세요.\n* 표시는 꼭 필요한 버튼이에요."))
        keyCard.addView(sub("F5~F12 단축키는 퀵슬롯 탭 하나에 모아 주세요."))
        title(keyCard, "퀵슬롯 탭")
        pickOne(keyCard, listOf("F1", "F2", "F3"), p.slotTab - 1) { p.slotTab = it + 1 }
        for (sp in Spot.values().filter { it.isAction && it != Spot.BLUE_POTION }) keyRow(keyCard, sp)

        // ===== 탭 3: 턴 설정 =====
        root = pages[2]
        // ---- 사냥터 설정 (요정사냥과 같은 모양) ----
        huntPlaceCard()
        stockCard()
        // ---- 기능별로 접고 펼치는 칸 (Doo 12/23) ----
        val back = fold("귀환 · MP 회복") {
            (if (p.huntLoopOn) "${p.huntLoopMin}분마다 귀환 · " else "") +
                "MP ${p.mpReturn}% · HP ${p.hpReturn}% 이하면 귀환"
        }
        toggle(back, "시간마다 귀환해서 다시 준비", p.huntLoopOn) { p.huntLoopOn = it }
        num(back, "사냥 시간 (분)", p.huntLoopMin) { p.huntLoopMin = it.coerceIn(1, 600) }
        num(back, "귀환 MP (% 이하)", p.mpReturn) { p.mpReturn = it.coerceIn(0, 90) }
        num(back, "귀환 HP (% 이하)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 95) }
        num(back, "오렌 설벽 귀환 HP (% 이하)", p.berHp) { p.berHp = it.coerceIn(10, 99) }
        num(back, "출발 MP (% 이상)", p.mpFull) { p.mpFull = it.coerceIn(50, 100) }
        num(back, "MP·HP 회복 제한 시간 (분)", p.restMaxMin) { p.restMaxMin = it.coerceIn(1, 120) }
        toggle(back, "사망 후 사냥 재개", p.deathResume) { p.deathResume = it }
        num(back, "사망 후 대기 (분)", p.deathWaitMin) { p.deathWaitMin = it.coerceIn(0, 120) }
        toggle(back, "다른 기기가 접속하면 1분 뒤 다시 접속", p.rejoinOn) { p.rejoinOn = it }
        resumeRows(back)

        dangerCard()
        val tele = fold("텔레포트") { "MP 유지 ${p.teleIdleSec}초 · 최대 ${p.teleMaxSec}초" }
        num(tele, "MP가 줄지 않을 때 (초)", p.teleIdleSec) { p.teleIdleSec = it.coerceIn(1, 60) }
        num(tele, "최대 간격 (초, 0 = 끔)", p.teleMaxSec) { p.teleMaxSec = it.coerceIn(0, 600) }

        val undead = fold("턴 언데드") { onOff(p.turnUndead) }
        toggle(undead, "'선택받지 못한 자'에게 사용", p.turnUndead) { p.turnUndead = it }
        num(undead, "사용 간격 (1000 = 1초)", p.tuGapMs) { p.tuGapMs = it.coerceIn(500, 10000) }

        val sell = fold("자동 판매") { if (!p.sellNalppa) "꺼짐" else if (p.sellMamul) "날빠 · 마물의 기운" else "날빠" }
        toggle(sell, "날빠 판매", p.sellNalppa) { p.sellNalppa = it }
        sell.addView(sub("사냥 후 무게가 50% 이상이면 오렌 비우스에게 판매해요.\n말하는 두루마리 즐겨찾기에 '[오렌] 텔레포터'가 필요해요."))
        toggle(sell, "마물의 기운도 판매", p.sellMamul) { p.sellMamul = it }

        val gear = fold("장비 세트 · 버프") { if (p.intSetIs2) "지능 2번 · MP 회복 1번" else "지능 1번 · MP 회복 2번" }
        title(gear, "지능 세트 번호")
        pickOne(gear, listOf("1번", "2번"), if (p.intSetIs2) 1 else 0) { p.intSetIs2 = it == 1 }
        gear.addView(sub("MP 회복 세트는 나머지 번호를 써요."))
        num(gear, "세트·버프 간격 (1000 = 1초)", p.buffGap) { p.buffGap = it.coerceIn(300, 10000) }

        val potion = fold("파란물약") { if (p.potionOn) "F${p.potionTab} 탭 · ${keyText(Spot.BLUE_POTION)}" else "꺼짐" }
        toggle(potion, "여관에서 자동 사용", p.potionOn) { p.potionOn = it }
        potion.addView(sub("여관에서 MP를 채울 때 효과가 꺼져 있으면 마셔요."))
        title(potion, "퀵슬롯 탭")
        pickOne(potion, listOf("F1", "F2", "F3"), p.potionTab - 1) { p.potionTab = it + 1 }
        keyRow(potion, Spot.BLUE_POTION)

        val etc = fold("실행 · 알림") { "최대 ${if (p.maxTurns == 0) "무제한" else "${p.maxTurns}턴"} · 진동 ${onOff(p.vibrate)} · 소리 ${onOff(p.sound)}" }
        num(etc, "최대 턴 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        num(etc, "말하는 두루마리 이동 대기\n(1000 = 1초)", p.talkWait) { p.talkWait = it.coerceIn(1000, 20000) }
        num(etc, "방 대여 후 터치 간격 (1000 = 1초)", p.buyGap) { p.buyGap = it.coerceIn(300, 10000) }
        toggle(etc, "퍼플에서만 플로팅 바 표시\n(벗어나면 일시정지)", p.purpleOnly) { p.purpleOnly = it }
        toggle(etc, "정지 시 진동", p.vibrate) { p.vibrate = it }
        toggle(etc, "정지 시 알림음", p.sound) { p.sound = it }

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 디버그 기록·녹화·개선용 자동 보내기)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = fold("사냥 기록", open = true)
        rep.addView(sub("경험치를 1회·시간·일·주 단위로 보여 줘요."))
        button(rep, "📊 사냥 기록 보기", primary = true) { startActivity(Intent(this, ReportActivity::class.java)) }

        addReportCard(okLabel = "보내기")

        // ---- 디버그 기록 (관리자만) ----
        logText = sub("")
        adminShown = p.admin
        if (adminShown) {
        val dbg = fold("전체 기록 (관리자)") { "기록 ${onOff(p.debugLog)}" }
        dbg.addView(sub("턴마다 단계·터치 좌표·이미지 일치율·MP/HP/존/ATS 판독을 기록하고, 이미지를 못 찾거나 멈출 때 화면을 저장해요. 문제가 생기면 [Claude에게 보내기]로 공유 → Claude 앱을 골라 보내 주세요."))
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
        // ---- 개선용 자동 녹화 (폰에만 저장) ----
        p.clearFbToken()   // 예전에 공개 GitHub에 올리던 기능 제거 → 남아 있던 토큰 지움
        dbg.addView(sub("🎥 개선용 자동 녹화: 켜면 매 판 녹화해서 녹화와 기록을 이 폰 안에만 저장해요 (최대 5판, 끝나면 저절로 꺼짐). 밖으로 올리지 않아요. Claude가 보려면 위의 [최근 녹화 보기]·[최근 녹화 다운로드]로 건네주세요. 남은 판 ${p.fbLeft} · 저장 횟수 ${p.fbSent} · 마지막 ${Feedback.lastResult.ifEmpty { "-" }}"))
        toggle(dbg, "개선용 자동 녹화 켜기 (5판)", p.fbOn) { p.fbOn = it; p.fbLeft = if (it) 5 else 0 }
        button(dbg, "관리자 모드 끄기") { p.admin = false; DLog.init(this); recreate() }
        }

        // ===== 탭 5: 이미지 =====
        root = pages[4]
        // ---- 위치 상태 ----
        val sp = fold("이미지 등록 상태", open = true)
        spotText = sub("")
        sp.addView(sub("등록은 게임 화면의 [위치] › 📷 에서 해요."))
        sp.addView(spotText)

        selectTab(p.lastTab.coerceIn(0, tabs.size - 1))
    }

    override val subtitle = "리니지 클래식 ATS 턴사냥"
    override fun barShownText() = if (p.purpleOnly) "✓ 플로팅 바 켜짐 (퍼플에서만 표시)" else "✓ 플로팅 바 켜짐"
    override val barHiddenText = "플로팅 바 꺼짐 · 맨 위 [플로팅 바]를 눌러 주세요"
    override fun barReopenedText() = if (p.purpleOnly) "퍼플을 열면 화면 위쪽 가운데에 나와요" else super.barReopenedText()
    override val tabs = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "사냥 설정", "📊" to "기록", "🖼️" to "이미지")

    override fun onStart() { super.onStart(); shown = true }
    override fun onStop() { super.onStop(); shown = false }

    /** 물건 개수 유지 (요정사냥과 같은 모양, Doo 12/23): 몇 개 미만이면 몇 개까지 */
    private fun stockCard() {
        fun tele() = if (p.tpMagic) "마법 사용" else keepText(p.tpOn, p.tpMin, p.tpKeep)
        val c = fold("자동 구매") {
            keepShort("축순", p.autoBuy, p.scrollMin, p.buyCount) + " · " + (if (p.tpMagic) "순간이동 마법" else keepShort("순간이동", p.tpOn, p.tpMin, p.tpKeep)) + " · " + keepShort("귀환", p.retOn, p.retMin, p.retKeep)
        }
        c.addView(sub("출발 전에 개수를 확인하고 부족한 만큼 구매해요."))
        fun item(name: String, on: Boolean, setOn: (Boolean) -> Unit, summary: () -> String, body: (LinearLayout) -> Unit) {
            val box = foldItem(c, name, "물건_$name", summary)
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE }
            toggle(box, "자동 구매", on) { setOn(it); inner.visibility = if (it) android.view.View.VISIBLE else android.view.View.GONE }
            body(inner); box.addView(inner)
        }
        item("축순", p.autoBuy, { p.autoBuy = it }, { keepText(p.autoBuy, p.scrollMin, p.buyCount) }) { b ->
            keepNums(b, p.scrollMin, p.buyCount, 9999) { less, keep -> p.scrollMin = less; p.buyCount = keep }
            b.addView(sub("트리아 시장 최저가로 구매해요."))
        }
        run {
            val b = foldItem(c, "순간이동", "물건_순간이동", { tele() })
            val nums = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (p.tpMagic) android.view.View.GONE else android.view.View.VISIBLE }
            pickOne(b, listOf("주문서", "마법"), if (p.tpMagic) 1 else 0) { p.tpMagic = it == 1; nums.visibility = if (it == 1) android.view.View.GONE else android.view.View.VISIBLE }
            toggle(nums, "자동 구매", p.tpOn) { p.tpOn = it }
            keepNums(nums, p.tpMin, p.tpKeep, BIUS_MAX) { less, keep -> p.tpMin = less; p.tpKeep = keep }
            b.addView(nums)
        }
        item("귀환", p.retOn, { p.retOn = it }, { (if (p.retClan) "혈맹 귀환 " else "") + keepText(p.retOn, p.retMin, p.retKeep) }) { b ->
            pickOne(b, listOf("귀환", "혈맹 귀환"), if (p.retClan) 1 else 0) { p.retClan = it == 1 }
            keepNums(b, p.retMin, p.retKeep, BIUS_MAX) { less, keep -> p.retMin = less; p.retKeep = keep }
        }
    }

    /** 던전마다 ATS 장소를 따로 선택 */
    private fun huntPlaceCard() {
        val c = fold("사냥터", open = true) {
            AREAS[if (p.pcRoom) 1 else 0] + " · " + if (p.pcRoom) HuntPlaces.PC[p.pcDungeon].name
                else HuntPlaces.PORTAL[p.portalDungeon]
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
                val cur = p.pcDungeon
                HuntPlaces.PC.forEachIndexed { i, d ->
                    place(d.name, i == cur) { p.pcDungeon = i; render() }
                }
            } else {
                val cur = p.portalDungeon
                HuntPlaces.PORTAL.forEachIndexed { i, name ->
                    val blocked = HuntPlaces.blocked(i, p.lastLevel)
                    place(if (blocked) "$name (${HuntPlaces.LAND_MAX_LEVEL}레벨부터 못 들어가요)" else name, i == cur, !blocked) {
                        p.portalDungeon = i
                        render()
                    }
                }
            }
        }
        render()
    }
}
