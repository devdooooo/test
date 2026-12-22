package com.devdooooo.turnhunt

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
import android.widget.Toast

/**
 * 설정 화면: 처음 설정(권한) · 사용 순서 · 턴 설정 숫자 · 위치 상태 · 업데이트
 * 위치는 게임 화면에서 플로팅 바 [위치] 로 정함.
 */
class MainActivity : Activity() {
    companion object {
        /** 설정 화면이 떠 있음 (팝업 창과 구분 — 설정 화면은 퍼플을 다 가림) */
        @Volatile var shown = false; private set
    }


    // ---- 색 (앱 아이콘과 같은 녹색 계열) ----
    private val BG = 0xFFF1F5F2.toInt()          // 바탕
    private val CARD = Color.WHITE
    private val TEXT = 0xFF13261B.toInt()        // 본문
    private val SUB = 0xFF5F6F66.toInt()         // 보조 글자
    private val LINE = 0xFFE3EBE6.toInt()        // 구분선
    private val ACCENT = 0xFF1E8A4C.toInt()      // 주 색 (녹색)
    private val ACCENT_DARK = 0xFF0E4A28.toInt()
    private val ACCENT_SOFT = 0xFFE4F3EA.toInt() // 연한 녹색
    private val FIELD = 0xFFF3F7F4.toInt()       // 입력칸
    private val OK = 0xFF1E8A4C.toInt()
    private val DANGER = 0xFFD93636.toInt()

    private lateinit var p: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var spotText: TextView
    private lateinit var logText: TextView
    private lateinit var licText: TextView
    private lateinit var updateBtn: TextView
    private var updating = false
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        DLog.init(this)
        window.statusBarColor = ACCENT_DARK
        window.navigationBarColor = Color.WHITE

        // ---- 화면: 위 페이지(스크롤) + 아래 탭 바 ----
        val pages = Array(TABS.size) {
            LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14), px(4), px(14), px(28)) }
        }
        val frame = android.widget.FrameLayout(this)
        val scrolls = pages.map { pg -> ScrollView(this).apply { addView(pg); visibility = android.view.View.GONE } }
        scrolls.forEach { frame.addView(it) }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            elevation = 12 * dp
            setPadding(px(6), px(6), px(6), px(6))
        }
        val tabViews = TABS.mapIndexed { i, (icon, label) ->
            TextView(this).apply {
                // 아이콘은 크게, 이름은 작게
                text = android.text.SpannableString("$icon\n$label").apply {
                    setSpan(android.text.style.RelativeSizeSpan(1.9f), 0, icon.length, 0)
                }
                textSize = 12f; gravity = Gravity.CENTER
                setLineSpacing(0f, 0.95f)
                setPadding(0, px(6), 0, px(8))
                setOnClickListener { selectTab(i) }
            }.also { tabBar.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        selectTab = { i ->
            scrolls.forEachIndexed { k, v -> v.visibility = if (k == i) android.view.View.VISIBLE else android.view.View.GONE }
            tabViews.forEachIndexed { k, v ->
                val on = k == i
                v.setTextColor(if (on) ACCENT else 0xFF8A9890.toInt())
                v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                v.alpha = if (on) 1f else 0.75f
                // 고른 탭은 연한 녹색 알약 배경
                v.background = if (on) GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = 16 * dp } else null
            }
            p.lastTab = i
        }
        // 맨 위 고정 헤더 (제목 7번 탭 = 관리자 모드)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ACCENT_DARK, ACCENT))
            setPadding(px(18), px(14), px(18), px(16))
            elevation = 6 * dp
            addView(android.widget.ImageView(this@MainActivity).apply { setImageResource(R.mipmap.ic_launcher) },
                LinearLayout.LayoutParams(px(40), px(40)).apply { rightMargin = px(12) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply { text = "두두 턴사냥"; textSize = 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
                addView(TextView(this@MainActivity).apply { text = "리니지 클래식 ATS 자동 턴사냥 · v${Updater.currentName(this@MainActivity)}"; textSize = 12f; setTextColor(0xCCFFFFFF.toInt()) })
            })
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(frame.apply { setBackgroundColor(BG) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tabBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        // 안드로이드 15 화면 끝까지 그리기: 상태바·내비게이션바만큼 띄움 (헤더·탭이 가려지지 않게)
        // 헤더는 상태바 밑까지 녹색으로 채우고 글자만 아래로, 탭 바는 내비게이션 바 위로
        outer.setOnApplyWindowInsetsListener { v, insets ->
            var l = 0; var t = 0; var r = 0; var b = 0
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                l = i.left; t = i.top; r = i.right; b = i.bottom
            } else {
                @Suppress("DEPRECATION")
                run { l = insets.systemWindowInsetLeft; t = insets.systemWindowInsetTop; r = insets.systemWindowInsetRight; b = insets.systemWindowInsetBottom }
            }
            v.setPadding(l, 0, r, 0)
            header.setPadding(px(18), t + px(14), px(18), px(16))
            tabBar.setPadding(px(6), px(6), px(6), b + px(6))
            insets
        }
        setContentView(outer)
        root = pages[0]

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
                            Toast.makeText(this, if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐", Toast.LENGTH_SHORT).show()
                        }
                        DLog.init(this)
                        if (p.admin != was) recreate()
                    }
                }.start()
            }
        }
        // ---- 정식 인증 ----
        val licCard = card("정식 인증")
        licText = sub("")
        licCard.addView(licText)
        button(licCard, "🔑 인증하기 · 기기코드 보기", primary = true) { startActivity(Intent(this, LicenseActivity::class.java)) }

        val stCard = card("지금 상태")
        statusText = sub("")
        stCard.addView(statusText)

        // ---- 자동 업데이트 (화면 열 때 새 버전 확인 → 누르면 받아서 바로 설치) ----
        updateBtn = button(stCard, "업데이트 확인 중…") { checkUpdate(install = true) }
        button(stCard, "🔧 업데이트 설치가 안 될 때 (권한 바로가기)") { installHelp(null) }

        // ---- 처음 설정 ----
        val setup = card("처음 설정 (한 번만)")
        setup.addView(sub(
            "① 접근성 › 설치된 앱 › 두두 턴사냥 켜기 — 막히면 ②를 한 뒤 다시\n" +
            "② 앱 정보 › 오른쪽 위 ⋮ › 제한된 설정 허용\n" +
            "③ 알림 권한 허용 (멈췄을 때 알림·진동)\n" +
            "④ 게임 화면에서 ▶ 실행 시 화면 녹화 허용 (전체 화면)"
        ))
        button(setup, "① 접근성 설정 열기") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button(setup, "② 앱 정보 열기 (제한된 설정 허용)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        button(setup, "③ 알림 권한") { askNotification() }
        button(setup, "플로팅 바 다시 띄우기") {
            val svc = TapService.instance
            if (svc == null) Toast.makeText(this, "접근성을 먼저 켜 주세요", Toast.LENGTH_SHORT).show()
            else { svc.resetOverlay(); Toast.makeText(this, if (p.purpleOnly) "퍼플을 열면 화면 위쪽 가운데에 나와요" else "화면 위쪽 가운데에 띄웠어요", Toast.LENGTH_SHORT).show() }
        }

        // ---- 사용 순서 ----
        val guide = card("사용 순서")
        guide.addView(sub(
            "1. 아래 '퍼플 버튼'에서 행동마다 누를 퍼플 키(F1~F12, Alt+G 등)를 고르기 — 버튼은 화면에서 글자로 찾아 눌러요\n" +
            "2. 축순 기억 목록 이름을 ##버땅12시 로 (다른 이름이면 [위치] › 📷 이미지 등록)\n" +
            "3. 대화 선택지·두루마리 목록·셀레나·공간의 일그러짐은 이미지로 자동으로 찾아요\n" +
            "4. 여관·사냥터·오렌 설벽 어디서든 ▶ 실행 — 지금 위치를 보고 이어서 시작\n" +
            "5. 정지: 플로팅 바 ■ 또는 볼륨 다운 키. 문제가 생기면 스스로 멈추고 알림\n\n" +
            "턴: MP 가득 → 축순(##버땅12시) → 일그러짐 입장 → ATS 사냥 → MP 부족·HP 위험 → 여관열쇠 → 메디 → 반복\n" +
            "여관열쇠로 안 들어가지면: 귀환 → 말하는 두루마리 › 말하는 섬 여관 → 셀레나 › 방을 대여한다 (이미 빌렸으면 건너뜀) → 셀레나 › 방 또는 홀로 들어간다"
        ))

        // ===== 탭 2: 퍼플 버튼 =====
        root = pages[1]
        // ---- 퍼플 버튼 ----
        val keyCard = card("퍼플 버튼 (행동마다 누를 키)")
        keyCard.addView(sub("탭해서 바꾸기. '안 씀'이면 그 단계를 건너뛰어요 (축순·ATS·여관열쇠는 꼭 필요)"))
        for (sp in Spot.values().filter { it.isAction }) keyRow(keyCard, sp)

        // ===== 탭 3: 턴 설정 =====
        root = pages[2]
        // ---- 사냥터 설정 (요정사냥과 같은 모양) ----
        val place = card("사냥터 설정")
        choice(place, "사냥터", listOf("일반 (축순 → 공간의 일그러짐)", "PC방 (말하는 섬 여관 앞 오라클)"), if (p.pcRoom) 1 else 0) { p.pcRoom = it == 1 }
        choice(place, "ATS 장소", listOf("버림받은 자들의 땅", "버림받은 자들의 땅:심연"), if (p.huntAbyss) 1 else 0) { p.huntAbyss = it == 1 }
        // ---- 턴 설정 ----
        val cfg = card("턴 설정")
        num(cfg, "MP 귀환 기준 (% 이하)", p.mpReturn) { p.mpReturn = it.coerceIn(0, 90) }
        num(cfg, "HP 위험 귀환 (% 이하)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 95) }
        num(cfg, "오렌 설벽에서 베르 (HP % 이하)", p.berHp) { p.berHp = it.coerceIn(10, 99) }
        num(cfg, "MP 가득 기준 (% 이상)", p.mpFull) { p.mpFull = it.coerceIn(50, 100) }
        num(cfg, "MP 회복 최대 대기 (분)", p.restMaxMin) { p.restMaxMin = it.coerceIn(1, 120) }
        num(cfg, "세트·버프 사이 간격 (ms)", p.buffGap) { p.buffGap = it.coerceIn(300, 10000) }
        num(cfg, "말하는 두루마리 후 대기 (ms)", p.talkWait) { p.talkWait = it.coerceIn(1000, 20000) }
        num(cfg, "대여 후 추가 터치 간격 (ms)", p.buyGap) { p.buyGap = it.coerceIn(300, 10000) }
        num(cfg, "텔레포트: MP가 안 줄면 몇 초 뒤 (적 찾기, 기본 5)", p.teleIdleSec) { p.teleIdleSec = it.coerceIn(1, 60) }
        num(cfg, "텔레포트: 1초 안에 HP가 몇 % 깎이면 바로 (기본 10, 0 = 끔)", p.teleHpDrop) { p.teleHpDrop = it.coerceIn(0, 100) }
        num(cfg, "텔레포트: 마지막 텔포 후 몇 초 지나면 무조건 (기본 15, 0 = 끔)", p.teleMaxSec) { p.teleMaxSec = it.coerceIn(0, 600) }
        num(cfg, "최대 턴 수 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        toggle(cfg, "축순이 없으면 자동 구매 (트리아 중앙 시장)", p.autoBuy) { p.autoBuy = it }
        num(cfg, "축순 구매 개수", p.buyCount) { p.buyCount = it.coerceIn(1, 9999) }
        toggle(cfg, "장비 세트 번호 바꾸기: 지능 = 2번, 엠틱 = 1번 (끄면 지능 1번 · 엠틱 2번)", p.intSetIs2) { p.intSetIs2 = it }
        // ---- 순간이동·귀환 주문서 자동 구매 ----
        val sup = card("순간이동·귀환 주문서 자동 구매")
        sup.addView(sub("여관에서 MP가 다 차면 퀵슬롯 F11(순간이동)·F12(베르=귀환) 칸 숫자를 보고, 모자라면 오렌 잡화상 비우스에서 한 번에 사요. 그다음 버프 → 축순 순서로 출발해요."))
        toggle(sup, "주문서 자동 구매 켜기", p.supplyOn) { p.supplyOn = it }
        toggle(sup, "F11 텔레포트 = 순간이동 마법 (켜면 순간이동 주문서는 확인·구매 안 함, 끄면 순간이동 주문서)", p.tpMagic) { p.tpMagic = it }
        num(sup, "순간이동 주문서: 이 개수 미만이면 구매", p.tpMin) { p.tpMin = it.coerceIn(0, 9999) }
        num(sup, "순간이동 주문서: 이 개수까지 채움", p.tpKeep) { p.tpKeep = it.coerceIn(1, 999) }
        toggle(sup, "F12 귀환 = 혈맹 귀환 주문서 (끄면 귀환 주문서)", p.retClan) { p.retClan = it }
        num(sup, "귀환 주문서: 이 개수 미만이면 구매", p.retMin) { p.retMin = it.coerceIn(0, 9999) }
        num(sup, "귀환 주문서: 이 개수까지 채움", p.retKeep) { p.retKeep = it.coerceIn(1, 999) }

        toggle(cfg, "턴 언데드 보조 (ATS 중 '선택받지 못한 자' 보이면 F5 → 터치)", p.turnUndead) { p.turnUndead = it }
        num(cfg, "턴 언데드 간격 (ms)", p.tuGapMs) { p.tuGapMs = it.coerceIn(500, 10000) }
        toggle(cfg, "날빠판매 ON (ATS 끝나고 무게 50% 이상이면 오렌 비우스에서 판매 후 여관 — 두루마리 즐겨찾기에 '[오렌] 텔레포터' 필요)", p.sellNalppa) { p.sellNalppa = it }
        toggle(cfg, "날빠 팔 때 마물의 기운도 같이 판매", p.sellMamul) { p.sellMamul = it }
        toggle(cfg, "여관열쇠 쓰기 전에 ATS 끄기", p.atsOffBeforeReturn) { p.atsOffBeforeReturn = it }
        toggle(cfg, "퍼플 화면에서만 플로팅 바 보이기 (사냥 중 다른 앱으로 가면 일시정지, 돌아오면 이어서)", p.purpleOnly) { p.purpleOnly = it }
        toggle(cfg, "멈추면 진동", p.vibrate) { p.vibrate = it }
        toggle(cfg, "멈추면 알림 소리", p.sound) { p.sound = it }

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 디버그 기록·녹화·개선용 자동 보내기)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = card("사냥 기록")
        rep.addView(sub("턴마다 화면 왼쪽 아래 레벨·경험치 %(예: Lv.56 45.2323%)를 읽어서 1회당 · 시간당 · 일간 · 주간으로 보여줘요. 플로팅 바 [사냥 기록]으로도 열 수 있어요."))
        button(rep, "📊 사냥 기록 보기", primary = true) { startActivity(Intent(this, ReportActivity::class.java)) }

        // ---- 문제 신고 (모두) — 로그 관리 서버로 글자 로그만 (이미지·영상 X, 7일 보관) ----
        run {
            val fb = card("문제 신고")
            fb.addView(sub("이상하게 움직였다면 [문제 신고]를 눌러 주세요. 최근 동작 기록(글자)만 관리자에게 가요 — 화면·영상은 안 보내고, 7일 뒤 자동으로 지워져요."))
            button(fb, "📤 문제 신고", primary = true) {
                val et = android.widget.EditText(this).apply { hint = "무슨 일이 있었는지 (선택)"; val d = resources.displayMetrics.density; setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt()) }
                android.app.AlertDialog.Builder(this).setTitle("문제 신고").setView(et)
                    .setPositiveButton("신고하기") { _, _ ->
                        Toast.makeText(this, "보내는 중…", Toast.LENGTH_SHORT).show()
                        LogUpload.send(this, et.text.toString()) { _, msg -> ui.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
                    }.setNegativeButton("취소", null).show()
            }
        }

        // ---- 디버그 기록 (관리자만) ----
        logText = sub("")
        adminShown = p.admin
        if (adminShown) {
        val dbg = card("전체 기록 (관리자)")
        dbg.addView(sub("턴마다 단계·터치 좌표·이미지 일치율·MP/HP/존/ATS 판독을 기록하고, 이미지를 못 찾거나 멈출 때 화면을 저장해요. 문제가 생기면 [Claude에게 보내기]로 공유 → Claude 앱을 골라 보내 주세요."))
        toggle(dbg, "기록 켜기", p.debugLog) { p.debugLog = it; DLog.init(this) }
        dbg.addView(logText)
        button(dbg, "Claude에게 보내기 (공유)") { DLog.share(this) }
        button(dbg, "기록 다운로드 (다운로드/TurnHunt 폴더)") {
            Thread {
                val n = DLog.download(this)
                ui.post { Toast.makeText(this, if (n > 0) "다운로드/TurnHunt 폴더에 ${n}개 저장했어요" else "저장할 기록이 없어요", Toast.LENGTH_LONG).show() }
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
            if (f == null) Toast.makeText(this, "저장된 녹화가 없어요", Toast.LENGTH_SHORT).show() else Recorder.share(this, f)
        }
        button(dbg, "최근 녹화 다운로드 (다운로드/TurnHunt 폴더)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Toast.makeText(this, "저장된 녹화가 없어요", Toast.LENGTH_SHORT).show()
            else Thread {
                val ok = Recorder.download(this, f)
                ui.post { Toast.makeText(this, if (ok) "다운로드/TurnHunt 폴더에 저장했어요" else "저장하지 못했어요", Toast.LENGTH_LONG).show() }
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
        button(dbg, "토큰 저장") { p.fbToken = tok.text.toString().trim(); Toast.makeText(this, if (p.fbToken.isEmpty()) "토큰을 지웠어요" else "토큰을 저장했어요", Toast.LENGTH_SHORT).show() }
        button(dbg, "관리자 모드 끄기") { p.admin = false; DLog.init(this); recreate() }
        }

        // ===== 탭 5: 이미지 =====
        root = pages[4]
        // ---- 위치 상태 ----
        val sp = card("이미지로 찾는 것 (등록은 플로팅 바 [위치] › 📷)")
        spotText = sub("")
        sp.addView(spotText)

        selectTab(p.lastTab.coerceIn(0, TABS.size - 1))
    }

    /** 아래 탭: 아이콘 글자, 이름 */
    private val TABS = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "턴 설정", "📊" to "기록", "🖼️" to "이미지")
    private var selectTab: (Int) -> Unit = {}

    override fun onStart() { super.onStart(); shown = true }
    override fun onStop() { super.onStop(); shown = false }

    override fun onResume() {
        super.onResume()
        refresh()
        // 설치 화면에서 돌아왔는데 버전이 그대로면 → 설치가 안 된 것 → 권한 바로가기 안내
        if (installAt > 0 && System.currentTimeMillis() - installAt > 2500) {
            val code = installCode; installAt = 0
            if (Updater.currentCode(this) < code) installHelp("v${Updater.nameOf(this, code)} 설치가 끝나지 않았어요")
        }
        // 화면을 열 때마다 새 버전 확인 (10분에 한 번)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastAutoCheck > 10 * 60_000L || lastAutoCheck == 0L) { lastAutoCheck = now; checkUpdate(install = false) }
    }

    private fun refresh() {
        val a11y = isA11yOn()
        val lines = mutableListOf<String>()
        lines += if (a11y) "✓ 접근성 켜짐" else "✗ 접근성 꺼짐 — ① 부터 해 주세요"
        if (a11y) lines += if (TapService.instance?.overlayShown == true) (if (p.purpleOnly) "✓ 플로팅 바 켜짐 (퍼플 화면에서만 보여요)" else "✓ 플로팅 바 표시 중") else "플로팅 바 꺼짐 — '플로팅 바 다시 띄우기'"
        val miss = p.missing()
        lines += if (miss.isEmpty()) "✓ 필요한 버튼 모두 설정됨" else "✗ 정해 주세요: " + miss.joinToString(", ")
        if (p.lastStop.isNotEmpty()) lines += "마지막 정지: ${p.lastStop}"
        statusText.text = lines.joinToString("\n")
        statusText.setTextColor(if (a11y && miss.isEmpty()) OK else DANGER)

        spotText.text = Spot.values().filter { it.tpl != null || it.optional }.joinToString("\n") { s ->
            val st = when {
                s.optional -> if (p.isOn(s)) "켜짐" else "꺼짐"
                Vision.hasUser(this, s.tpl!!) -> "★ 내가 등록한 이미지"
                else -> "기본 이미지"
            }
            "  ${s.label} — $st"
        }
        keyButtons.forEach { (sp, tv) -> tv.text = p.key(sp).label }
        logText.text = DLog.sizeText()
        licText.text = License.statusText(this) + "\n기기코드 " + License.deviceCode(this)
        licText.setTextColor(if (License.isLicensed(this)) OK else if (License.canRun(this)) SUB else DANGER)
        Thread {
            License.checkOnline(this)
            ui.post {
                if (isFinishing) return@post
                licText.text = License.statusText(this) + "\n기기코드 " + License.deviceCode(this)
                // 서버 확인 결과 관리자 권한이 바뀌었으면 화면을 다시 그림 (관리자 칸 숨기기·보이기)
                if (p.admin != adminShown) { DLog.init(this); recreate() }
            }
        }.start()
    }

    /** 지금 화면을 그릴 때 관리자였는지 */
    private var adminShown = false
    private val keyButtons = LinkedHashMap<Spot, TextView>()

    private fun keyRow(parent: LinearLayout, sp: Spot) {
        if (parent.childCount > 1) divider(parent)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(4), 0, px(4)) }
        row.addView(TextView(this).apply { text = sp.label + if (sp.required) " *" else ""; textSize = 14f; setTextColor(TEXT) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val tv = TextView(this).apply {
            text = p.key(sp).label; textSize = 14f; setTextColor(ACCENT); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = 20 * dp }
            setPadding(px(10), px(6), px(10), px(6))
            setOnClickListener {
                val opts = Key.values()
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle(sp.label)
                    .setItems(opts.map { it.label }.toTypedArray()) { _, i ->
                        p.setKey(sp, opts[i])
                        if (opts[i] == Key.POS) Toast.makeText(this@MainActivity, "게임 화면의 플로팅 바 [위치]에서 마커를 옮겨 주세요", Toast.LENGTH_LONG).show()
                        refresh()
                    }.show()
            }
        }
        keyButtons[sp] = tv
        row.addView(tv, LinearLayout.LayoutParams(px(110), LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
    }

    private fun isA11yOn(): Boolean {
        val want = ComponentName(this, TapService::class.java).flattenToString()
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { it.equals(want, ignoreCase = true) }
    }

    private fun askNotification() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
            // 이미 거부된 상태면 팝업이 안 뜨므로 잠시 뒤 앱 알림 설정으로
            ui.postDelayed({
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !isFinishing)
                    openNotiSettings()
            }, 1500)
        } else {
            Toast.makeText(this, "알림 권한이 이미 허용돼 있어요", Toast.LENGTH_SHORT).show()
            openNotiSettings()
        }
    }

    private fun openNotiSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private var lastAutoCheck = 0L
    private var installAt = 0L
    private var installCode = 0L

    /** 업데이트 설치가 안 될 때: 권한·차단 설정으로 바로 가는 목록 */
    private fun installHelp(reason: String?) {
        val items = arrayOf(
            "① '이 출처의 앱 설치' 허용 (두두 턴사냥)" + if (Updater.canInstall(this)) "  ✓ 허용됨" else "  ⚠ 꺼져 있음",
            "② 보안 위험 자동 차단 끄기 (삼성: 보안 및 개인정보 보호)",
            "③ 앱 정보 · 권한 (두두 턴사냥)",
            "④ 브라우저로 직접 받기 (다운로드 후 파일 눌러 설치)",
            "⑤ 다시 받아서 설치",
        )
        android.app.AlertDialog.Builder(this)
            .setTitle((reason?.let { "$it\n" } ?: "") + "설치가 안 될 때")
            .setItems(items) { _, i -> runCatching {
                when (i) {
                    0 -> Updater.openInstallPermission(this)
                    1 -> startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    2 -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    3 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/devdooooo/test/releases/download/turnhunt-latest/TurnHunt.apk")))
                    else -> { newCode = 0; checkUpdate(install = true) }
                }
            }.onFailure { Toast.makeText(this, "그 화면을 열 수 없어요 — 설정에서 직접 찾아 주세요", Toast.LENGTH_LONG).show() } }
            .setNegativeButton("닫기", null)
            .show()
    }
    private var newCode = 0L

    private fun showNew(code: Long) {
        newCode = code
        updateBtn.text = "⬆ 새 버전 v${Updater.nameOf(this, code)} — 눌러서 업데이트"
        updateBtn.setTextColor(Color.WHITE)
        updateBtn.background = GradientDrawable().apply { setColor(DANGER); cornerRadius = 14 * dp }
    }

    private fun showLatest(cur: Long) {
        updateBtn.text = "✓ 최신 버전 v${Updater.currentName(this)} (눌러서 다시 확인)"
        updateBtn.setTextColor(ACCENT)
        updateBtn.background = GradientDrawable().apply { setColor(ACCENT_SOFT); cornerRadius = 14 * dp }
    }

    /** install=false: 확인만 (새 버전이면 버튼을 빨갛게), install=true: 새 버전이면 바로 받아서 설치 화면 */
    private fun checkUpdate(install: Boolean) {
        if (updating) return
        if (install && newCode > 0) {
            if (!Updater.canInstall(this)) {
                Toast.makeText(this, "'이 출처의 앱 설치'를 허용한 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show()
                Updater.openInstallPermission(this); return
            }
            updating = true; download(newCode); return
        }
        updating = true
        updateBtn.text = "업데이트 확인 중…"
        Thread {
            val latest = Updater.latestCode()
            val cur = Updater.currentCode(this)
            ui.post {
                when {
                    latest == null -> { updating = false; updateBtn.text = "업데이트 확인 실패 — 눌러서 다시 시도" }
                    latest <= cur -> { updating = false; showLatest(cur) }
                    !install -> { updating = false; showNew(latest) }
                    !Updater.canInstall(this) -> {
                        updating = false; showNew(latest)
                        Toast.makeText(this, "'이 출처의 앱 설치'를 허용한 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show()
                        Updater.openInstallPermission(this)
                    }
                    else -> download(latest)
                }
            }
        }.start()
    }

    private fun download(code: Long) {
        updateBtn.text = "v${Updater.nameOf(this, code)} 받는 중… 0%"
        Thread {
            val f = Updater.download(this) { pct -> ui.post { updateBtn.text = "v${Updater.nameOf(this, code)} 받는 중… $pct%" } }
            ui.post {
                updating = false
                if (f == null) { updateBtn.text = "받기 실패 — 눌러서 다시 시도"; installHelp("새 버전을 받지 못했어요") }
                else {
                    showNew(code)
                    try { Updater.install(this, f); installAt = System.currentTimeMillis(); installCode = code }
                    catch (e: Exception) { installHelp("설치 화면을 열지 못했어요") }
                }
            }
        }.start()
    }

    // ---------- 화면 조각 ----------
    private fun px(v: Int) = (v * dp).toInt()

    private fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 24f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD
    }.also { root.addView(it) }

    private fun sub(s: String) = TextView(this).apply {
        text = s; textSize = 13.5f; setTextColor(SUB); setLineSpacing(0f, 1.3f)
        setPadding(0, px(6), 0, px(4))
    }

    private fun card(head: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = 18 * dp }
            elevation = 2 * dp
            setPadding(px(18), px(16), px(18), px(16))
        }
        // 제목: 왼쪽 녹색 막대 + 굵은 글자
        c.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(android.view.View(this@MainActivity).apply {
                background = GradientDrawable().apply { setColor(ACCENT); cornerRadius = 3 * dp }
            }, LinearLayout.LayoutParams(px(4), px(18)).apply { rightMargin = px(10) })
            addView(TextView(this@MainActivity).apply { text = head; textSize = 16f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD })
        })
        root.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(14); leftMargin = px(2); rightMargin = px(2)
        })
        return c
    }

    /** 버튼: primary = 녹색 채움(흰 글자), 아니면 연한 녹색 */
    private fun button(parent: LinearLayout, label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 14.5f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) Color.WHITE else ACCENT)
        background = GradientDrawable().apply { setColor(if (primary) ACCENT else ACCENT_SOFT); cornerRadius = 14 * dp }
        foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22000000), null,
            GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = 14 * dp })
        setPadding(px(12), px(13), px(12), px(13))
        setOnClickListener { onClick() }
    }.also {
        parent.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) })
    }

    /** 카드 안 줄 사이 얇은 구분선 */
    private fun divider(parent: LinearLayout) {
        parent.addView(android.view.View(this).apply { setBackgroundColor(LINE) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(1)).apply { topMargin = px(2); bottomMargin = px(2) })
    }

    private fun num(parent: LinearLayout, label: String, value: Int, save: (Int) -> Unit) {
        if (parent.childCount > 1) divider(parent)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(8), 0, px(8)) }
        row.addView(TextView(this).apply { text = label; textSize = 14f; setTextColor(TEXT); setLineSpacing(0f, 1.15f) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(10) })
        val et = EditText(this).apply {
            setText(value.toString()); textSize = 15f; inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER; setSingleLine(); setTextColor(ACCENT_DARK); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(FIELD); cornerRadius = 12 * dp; setStroke(px(1), LINE) }
            setPadding(px(8), px(8), px(8), px(8))
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { s?.toString()?.toIntOrNull()?.let(save) }
        })
        row.addView(et, LinearLayout.LayoutParams(px(84), LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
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

    private fun toggle(parent: LinearLayout, label: String, value: Boolean, save: (Boolean) -> Unit) {
        if (parent.childCount > 1) divider(parent)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = Switch(this).apply {
            text = label; textSize = 14f; setTextColor(TEXT); isChecked = value
            setPadding(0, px(10), 0, px(10))
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(ACCENT, 0xFFFFFFFF.toInt()))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf(0xFF9FD8B5.toInt(), 0xFFC9D3CD.toInt()))
            setOnCheckedChangeListener { _, on -> save(on) }
        }
        parent.addView(sw)
    }
}
