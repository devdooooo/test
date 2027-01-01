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
class MainActivity : TurnHuntPage() {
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
        purpleFold = lastFold
        keyCard.addView(sub("버튼을 눌러 바꿔요. 쓰지 않으면 '안 씀'을 골라 주세요.\n* 표시는 꼭 필요한 버튼이에요."))
        keyCard.addView(sub("F5~F12 단축키는 퀵슬롯 탭 하나에 모아 주세요."))
        title(keyCard, "퀵슬롯 탭")
        pickOne(keyCard, listOf("F1", "F2", "F3"), p.slotTab - 1) { p.slotTab = it + 1 }
        for (sp in Spot.values().filter { it.isAction && it != Spot.BLUE_POTION }) keyRow(keyCard, sp)

        // ===== 탭 3: 사냥 설정 =====
        root = pages[2]
        huntPlaceCard()
        prepareSettings { stockCard(it) }
        huntingSettings()
        returnSettings()
        troubleSettings()
        stopSettings()
        advancedSettings()
        refreshHunt()

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 디버그 기록·녹화·개선용 자동 보내기)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = fold("사냥 기록", open = true)
        rep.addView(sub("경험치와 날빠·마물 획득 수를 보여 줘요. 중단한 사냥도 일·주 합계에 들어가요."))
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
    private fun stockCard(group: Section) {
        fun tele() = if (p.tpMagic) "마법 사용" else keepText(p.tpOn, p.tpMin, p.tpKeep)
        val c = detail(group, "stock", "자동 구매",
            description = "출발 전에 개수를 확인하고 부족한 만큼 구매해요.") {
            keepShort("축순", p.autoBuy, p.scrollMin, p.buyCount) + " · " + (if (p.tpMagic) "순간이동 마법" else keepShort("순간이동", p.tpOn, p.tpMin, p.tpKeep)) + " · " + keepShort("귀환", p.retOn, p.retMin, p.retKeep)
        }.body

        toggle(c, "배고프면 고기 먹기", p.eatMeat) {
            p.eatMeat = it
            refreshHunt()
        }
        c.addView(sub("배고픔이 100%가 아니면 출발 전에 고기 19개를 사서 다 먹어요."))

        fun item(name: String, on: Boolean, setOn: (Boolean) -> Unit,
                 summary: () -> String, body: (LinearLayout) -> Unit) {
            val box = foldItem(c, name, "물건_$name", summary)
            val itemFold = lastFold
            watchHunt { itemFold.update() }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            }
            toggle(box, "자동 구매", on) {
                setOn(it)
                inner.visibility = if (it) android.view.View.VISIBLE else android.view.View.GONE
                refreshHunt()
            }
            body(inner)
            box.addView(inner)
        }

        item("축순", p.autoBuy, { p.autoBuy = it }, { keepText(p.autoBuy, p.scrollMin, p.buyCount) }) { b ->
            keepNums(b, p.scrollMin, p.buyCount, 9999) { less, keep ->
                p.scrollMin = less
                p.buyCount = keep
                refreshHunt()
            }
            b.addView(sub("트리아 시장 최저가로 구매해요."))
        }
        run {
            val b = foldItem(c, "순간이동", "물건_순간이동", { tele() })
            val itemFold = lastFold
            watchHunt { itemFold.update() }
            choice(b, listOf("주문서", "마법"), if (p.tpMagic) 1 else 0) {
                p.tpMagic = it == 1
            }
            val nums = column(b)
            showWhen(nums) { !p.tpMagic }
            toggle(nums, "자동 구매", p.tpOn) {
                p.tpOn = it
                refreshHunt()
            }
            keepNums(nums, p.tpMin, p.tpKeep, BIUS_MAX) { less, keep ->
                p.tpMin = less
                p.tpKeep = keep
                refreshHunt()
            }
        }
        item("귀환", p.retOn, { p.retOn = it }, { (if (p.retClan) "혈맹 귀환 " else "") + keepText(p.retOn, p.retMin, p.retKeep) }) { b ->
            choice(b, listOf("귀환", "혈맹 귀환"), if (p.retClan) 1 else 0) {
                p.retClan = it == 1
            }
            keepNums(b, p.retMin, p.retKeep, BIUS_MAX) { less, keep ->
                p.retMin = less
                p.retKeep = keep
                refreshHunt()
            }
        }
    }

    /** 던전마다 ATS 장소를 따로 선택 */
    private fun huntPlaceCard() {
        val c = section("place", 1, "사냥터 선택") {
            AREAS[if (p.pcRoom) 1 else 0] + " · " + if (p.pcRoom) HuntPlaces.PC[p.pcDungeon].name
                else HuntPlaces.PORTAL[p.portalDungeon]
        }.body
        val box = column(c)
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
            segment(box, AREAS, if (p.pcRoom) 1 else 0) { i ->
                p.pcRoom = i == 1
                render()
                refreshHunt()
            }
            title(box, "ATS 장소")
            if (p.pcRoom) {
                val cur = p.pcDungeon
                HuntPlaces.PC.forEachIndexed { i, d ->
                    place(d.name, i == cur) {
                        p.pcDungeon = i
                        render()
                        refreshHunt()
                    }
                }
            } else {
                val cur = p.portalDungeon
                HuntPlaces.PORTAL.forEachIndexed { i, name ->
                    val blocked = HuntPlaces.blocked(i, p.lastLevel)
                    place(if (blocked) "$name (${HuntPlaces.LAND_MAX_LEVEL}레벨부터 못 들어가요)" else name, i == cur, !blocked) {
                        p.portalDungeon = i
                        render()
                        refreshHunt()
                    }
                }
            }
        }
        render()
    }
}
