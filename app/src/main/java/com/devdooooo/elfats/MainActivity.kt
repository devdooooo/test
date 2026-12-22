package com.devdooooo.elfats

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
 * 설정 화면: 처음 설정(권한) · 사용 순서 · 사냥 설정 숫자 · 위치 상태 · 업데이트
 * 위치는 게임 화면에서 플로팅 바 [위치] 로 정함.
 */
class MainActivity : Activity() {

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
    private lateinit var learnText: TextView
    private lateinit var licText: TextView
    private lateinit var updateBtn: TextView
    private var updating = false
    /** 지금 화면을 만들 때 관리자였는지 — 서버 확인 뒤 달라지면 화면을 다시 만듦 */
    private var builtAdmin = false
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        DLog.init(this)
        builtAdmin = p.admin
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
                addView(TextView(this@MainActivity).apply { text = "두두 요정사냥"; textSize = 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
                addView(TextView(this@MainActivity).apply { text = "리니지 클래식 요정 ATS 완전 자동 · v${Updater.currentName(this@MainActivity)}"; textSize = 12f; setTextColor(0xCCFFFFFF.toInt()) })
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
                Toast.makeText(this, if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐", Toast.LENGTH_SHORT).show()
                recreate()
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
            "① 접근성 › 설치된 앱 › 두두 요정사냥 켜기 — 막히면 ②를 한 뒤 다시\n" +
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
            else { svc.resetOverlay(); Toast.makeText(this, "화면 위쪽 가운데에 띄웠어요", Toast.LENGTH_SHORT).show() }
        }

        // ---- 사용 순서 ----
        val guide = card("사용 순서")
        guide.addView(sub(
            "1. 아래 '퍼플 버튼'에서 행동마다 누를 퍼플 키(F1~F12, Alt+G 등)를 고르기 — 버튼은 화면에서 글자로 찾아 눌러요\n" +
            "2. 축순 기억 목록 이름을 ##버땅12시 로 (다른 이름이면 [위치] › 📷 이미지 등록)\n" +
            "3. 대화 선택지·두루마리 목록·셀레나·공간의 일그러짐은 이미지로 자동으로 찾아요\n" +
            "4. 여관·사냥터·오렌 설벽 어디서든 ▶ 실행 — 지금 위치를 보고 이어서 시작\n" +
            "5. 정지: 플로팅 바 ■ 또는 볼륨 다운 키. 문제가 생기면 스스로 멈추고 알림\n\n" +
            "요정은 턴사냥 없이 화살을 챙겨 ATS 사이클을 계속 돌려요:\n① 마을 준비(비우스 판매·뚱빨 → 화살 → 축순 → 어스) → ② 사냥터 입장(실패하면 바로 귀환) → ③ ATS 사냥(소울·힐, 디버프) → HP 30% 이하·화살 부족·디버프면 귀환 → ①부터 다시\n" +
            "ATS가 꺼지거나 사냥 시간이 다 되면 말하는 섬 여관으로 가서 멈추고 'ATS 시간을 확인해주세요' 알림. 죽으면 리스타트 → 15분 대기 → 처음부터\n" +
            "플로팅 바 [사냥 기록] = 오늘·주간·월간 경험치, [활동] = 활동 기록, [학습] = 몬스터 사진 모으기\n" +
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
        huntPlaceCard()
        // ---- 턴 설정 ----
        val cfg = card("사냥 설정")
        num(cfg, "HP 위험: 이 % 이하면 바로 귀환 (기본 30)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 95) }
        num(cfg, "말하는 두루마리 후 대기 (ms)", p.talkWait) { p.talkWait = it.coerceIn(500, 20000) }
        num(cfg, "최대 사이클 수 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        toggle(cfg, "축순이 없으면 자동 구매 (트리아 중앙 시장)", p.autoBuy) { p.autoBuy = it }
        num(cfg, "사냥 중 화살이 몇 발 이하면 귀환 (0 = 개수 안 봄)", p.arrowMin) { p.arrowMin = it.coerceIn(0, 99999) }
        num(cfg, "화살이 몇 초 동안 안 줄면 텔레포트 (0 = 안 함)", p.arrowIdleSec) { p.arrowIdleSec = it.coerceIn(0, 120) }
        num(cfg, "죽으면 리스타트 후 몇 분 기다렸다가 처음부터 (기본 15)", p.deathWaitMin) { p.deathWaitMin = it.coerceIn(0, 120) }
        toggle(cfg, "여관열쇠 쓰기 전에 ATS 끄기", p.atsOffBeforeReturn) { p.atsOffBeforeReturn = it }
        toggle(cfg, "퍼플 화면에서만 플로팅 바 보이기 (사냥 중 퍼플을 벗어나면 일시정지)", p.purpleOnly) { p.purpleOnly = it }
        toggle(cfg, "멈추면 진동", p.vibrate) { p.vibrate = it }
        toggle(cfg, "멈추면 알림 소리", p.sound) { p.sound = it }

        // ---- 요정: 사냥 중 ----
        val elf = card("요정 · 사냥 중")
        elf.addView(sub("소울·힐·디버프 해결 키는 '퍼플 버튼' 탭에서 정해요 (안 씀이면 꺼짐). 힐은 F1 → F6 → 0.1초 → F6 로 2번 눌러요."))
        toggle(elf, "몬스터 회피 (다음 버전 — 이미지 분석이 들어가야 동작)", p.avoidOn) { p.avoidOn = it }
        elf.addView(sub(MonsterEye.statusText(this)))
        val combos = arrayOf("소울 1번 + 일반 힐 2번", "소울 1번 + 익힐 1번")
        lateinit var comboBtn: TextView
        comboBtn = button(elf, "소울 조합: " + combos[p.mpCombo.coerceIn(0, 1)]) {
            android.app.AlertDialog.Builder(this).setTitle("소울 엠회복 조합").setItems(combos) { _, i -> p.mpCombo = i; comboBtn.text = "소울 조합: " + combos[i] }.show()
        }
        toggle(elf, "무기 손상도 확인 (사냥 중 Tab → 인벤토리 첫 칸 무기 → 손상되면 비우스에서 숫돌 사서 수리)", p.dmgOn) { p.dmgOn = it }
        num(elf, "  몇 초에 한 번 확인 (기본 15)", p.dmgSec) { p.dmgSec = it.coerceIn(5, 600) }
        num(elf, "  손상도가 몇 이상이면 수리하러 (기본 1)", p.dmgMin) { p.dmgMin = it.coerceIn(1, 99) }
        num(elf, "소울: MP가 몇 % 이하면 (기본 50)", p.soulLowMp) { p.soulLowMp = it.coerceIn(0, 100) }
        num(elf, "  그때 몇 초에 한 번 (기본 30)", p.soulLowSec) { p.soulLowSec = it.coerceIn(5, 600) }
        num(elf, "소울: MP가 몇 % 이상이면 (기본 80)", p.soulHighMp) { p.soulHighMp = it.coerceIn(0, 100) }
        num(elf, "  그때 몇 초에 한 번 (기본 50)", p.soulHighSec) { p.soulHighSec = it.coerceIn(5, 600) }
        num(elf, "소울: 그 사이 MP일 때 몇 초에 한 번 (기본 40)", p.soulSec) { p.soulSec = it.coerceIn(5, 600) }
        num(elf, "소울: HP가 몇 % 이상일 때만", p.soulMinHp) { p.soulMinHp = it.coerceIn(0, 100) }
        toggle(elf, "MP가 넉넉하면 힐 (기본 켜짐)", p.healTimerOn) { p.healTimerOn = it }
        num(elf, "  MP가 몇 % 이상일 때 (기본 80)", p.healTimerMp) { p.healTimerMp = it.coerceIn(0, 100) }
        num(elf, "  몇 초에 한 번 (기본 10)", p.healTimerSec) { p.healTimerSec = it.coerceIn(1, 600) }
        num(elf, "힐: HP가 몇 % 이하면", p.healHp) { p.healHp = it.coerceIn(0, 100) }
        toggle(elf, "디버프 감시 (사일런스·커스 패럴라이즈·디케이 포션)", p.debuffOn) { p.debuffOn = it }
        val dModes = arrayOf("바로 귀환 → 마을에서 풀리면 다시 시작", "텔레포트 → 해결 키(리무브) → 안 풀리면 귀환")
        lateinit var dBtn: TextView
        dBtn = button(elf, "디버프 걸리면: " + dModes[p.debuffMode.coerceIn(0, 1)]) {
            android.app.AlertDialog.Builder(this).setTitle("디버프 걸리면").setItems(dModes) { _, i -> p.debuffMode = i; dBtn.text = "디버프 걸리면: " + dModes[i] }.show()
        }
        num(elf, "디버프가 안 풀리면 마을에서 몇 분까지 기다림", p.debuffWaitMin) { p.debuffWaitMin = it.coerceIn(1, 60) }
        num(elf, "사냥 몇 분 지나면 말하는 섬 여관으로 가서 멈춤 (ATS 시간 확인 알림, 0 = 끔)", p.huntMaxMin) { p.huntMaxMin = it.coerceIn(0, 600) }

        // ---- 어스 파티 ----
        val ec = card("요정 · 어스 받기 (출발 전)")
        ec.addView(sub("출발 전에 말하는 두루마리 › [켄트] 잡화 상인으로 가서 F2(퀵슬롯 탭) → F5(초대) → 어스 요정 누르기 → F1(탭 되돌리기)로 초대해요. 키는 '퍼플 버튼' 탭, 요정 위치는 [위치] › 여관·정비 › '어스요정'. 3초 안에 안 받으면 다시 초대, 3번 안 되면 건너뛰어요. 들어오면 어스 받고 강퇴될 때까지 기다렸다가 출발해요."))
        toggle(ec, "어스 받기 켜기", p.partyOn) { p.partyOn = it }
        num(ec, "어스·강퇴 최대 대기 (초)", p.partyWaitSec) { p.partyWaitSec = it.coerceIn(5, 300) }

        // ---- 요정: 마을 정리 ----
        val shop = card("요정 · 마을 정리 (판매·구매)")
        shop.addView(sub("마을에 오면: ① 오렌 잡화상(비우스)에서 날빠·마물 판매, 뚱빨·순간이동·귀환(또는 혈맹 귀환) 주문서 채우기 → ② [하이네] 시반에서 화살(5발 단위, 999개씩) → ③ 축순 10장 이하면 트리아 시장 최저가 → ④ 켄트 어스 → 사냥터로.\n말하는 두루마리 즐겨찾기에 '[오렌] 텔레포터'·'[하이네] 무기 방어구 상인'·'[트리아] 중앙 시장'·'[켄트] 잡화 상인'이 있어야 해요. 켜고 끄기는 [위치] › 상점에서 '날빠판매'·'화살구매' 마커를 탭."))
        toggle(shop, "마을 정리 켜기", p.townOn) { p.townOn = it }
        toggle(shop, "은 화살로 사기 (끄면 그냥 화살)", p.silverArrow) { p.silverArrow = it }
        num(shop, "축순 구매 개수", p.buyTeleCnt) { p.buyTeleCnt = it.coerceIn(1, 9999) }
        num(shop, "와퍼 구매 개수", p.buyWaferCnt) { p.buyWaferCnt = it.coerceIn(1, 9999) }

        // ---- 물건 개수 유지 (모두 같은 방식) ----
        val stc = card("물건 개수 유지 (화살·뚱빨·축순·순간이동·귀환)")
        stc.addView(sub("모두 같은 방식: 퀵슬롯 [탭]의 [칸] 숫자를 읽고 → F1 탭으로 돌아옴 → '이 개수 이하'면 '유지 개수'까지 모자란 만큼만 사요. 평소엔 늘 F1 탭, 확인할 때만 F2·F3 탭으로 가요. 축순은 트리아 시장 최저가."))
        for (st in Stock.values()) {
            stc.addView(sub("■ ${st.label} — 지금: F${p.stTab(st)} 탭 F${p.stSlot(st)} 칸"))
            if (st == Stock.RET) {
                val kinds = arrayOf("귀환 주문서", "혈맹 귀환 주문서")
                lateinit var kb: TextView
                kb = button(stc, "이 칸에 둔 주문서: " + kinds[if (p.retClan) 1 else 0]) {
                    android.app.AlertDialog.Builder(this).setTitle("F${p.stSlot(st)} 칸에 둔 귀환 주문서").setItems(kinds) { _, i -> p.retClan = i == 1; kb.text = "이 칸에 둔 주문서: " + kinds[i] }.show()
                }
            }
            num(stc, "${st.label}: 퀵슬롯 탭 (1~3)", p.stTab(st)) { p.setStTab(st, it) }
            num(stc, "${st.label}: 칸 (5~12 = F5~F12)", p.stSlot(st)) { p.setStSlot(st, it) }
            if (st == Stock.ARROW) stc.addView(sub("화살은 유지 개수보다 5% 넘게 모자라면 사요. 개수 1 = ${p.arrowPerUnit}발, 한 번에 최대 ${p.arrowMaxUnits}개씩 나눠서 사고, 살 때마다 개수를 다시 읽어요."))
            else num(stc, "${st.label}: 이 개수 이하면 사기", p.stMin(st)) { p.setStMin(st, it) }
            num(stc, "${st.label}: 유지 개수", p.stKeep(st)) { p.setStKeep(st, it) }
        }
        shop.addView(sub("개수 입력 방식: " + listOf("백스페이스 + 숫자 + 엔터", "숫자만 + 엔터", "0 앞 커서: 끝 0 빼고 + 엔터", "백스페이스 + 한 글자씩 + 엔터", "백스페이스 + 숫자 + 보내기 버튼").getOrElse(p.qtyMode) { "?" } + " (개수 칸이 맞게 들어간 방식을 자동으로 기억해요)"))
        num(shop, "상점 터치 간격 (ms)", p.shopGap) { p.shopGap = it.coerceIn(300, 10000) }

        // ===== 탭 4: 기록 =====
        // 권한 (세 앱 공통): 사용자 = 사냥 기록 · 문제 신고 / 관리자 = 전체 기록 (위 두 개 + 녹화·몬스터 학습·디버그 기록)
        root = pages[3]
        // ---- 사냥 기록 ----
        val rep = card("사냥 기록")
        rep.addView(sub("사이클마다 화면 왼쪽 아래 레벨·경험치 %(예: Lv.56 45.2323%)를 읽어서 1회당 · 시간당 · 일간 · 주간 · 월간으로 보여줘요. 플로팅 바 [사냥 기록]으로도 열 수 있어요."))
        button(rep, "📊 사냥 기록 보기", primary = true) { startActivity(Intent(this, ReportActivity::class.java)) }
        button(rep, "📝 활동 기록 보기") { startActivity(Intent(this, EventLogActivity::class.java)) }

        // ---- 문제 신고 (모두) — 로그 관리 서버로 글자 로그만 (이미지·영상 X, 7일 보관) ----
        run {
            val fb = card("문제 신고")
            fb.addView(sub("이상하게 움직였다면 [문제 신고]를 눌러 주세요. 최근 동작 기록(글자)만 관리자에게 가요 — 화면·영상은 안 보내고, 7일 뒤 자동으로 지워져요."))
            button(fb, "📤 문제 신고", primary = true) {
                val et = android.widget.EditText(this).apply { hint = "무슨 일이 있었는지 (선택)"; val d = resources.displayMetrics.density; setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt()) }
                android.app.AlertDialog.Builder(this).setTitle("문제 신고").setView(et)
                    .setPositiveButton("보내기") { _, _ ->
                        Toast.makeText(this, "보내는 중…", Toast.LENGTH_SHORT).show()
                        LogUpload.send(this, et.text.toString()) { _, msg -> ui.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
                    }.setNegativeButton("취소", null).show()
            }
        }

        // ---- 여기부터 관리자만 (전체 기록) ----
        learnText = sub("")
        if (builtAdmin) {
        // ---- 녹화 (문제 확인용) ----
        val recCard = card("🎥 녹화 (문제 확인용)")
        val recs = Recorder.files(this)
        recCard.addView(sub("🎥 녹화: 플로팅 바 [녹화]를 켜 두면(녹화대기) ▶ 실행부터 한 사이클(귀환)까지 자동 녹화 — 한 번에 최대 20분, 최근 5개 보관. 사냥 기록 창에서도 보낼 수 있어요\n" +
            if (recs.isEmpty()) "저장된 녹화 없음" else recs.joinToString("\n") { "· ${it.name} (${it.length() / 1024 / 1024}MB)" }))
        button(recCard, "최근 녹화 + 기록 Claude에게 보내기 (공유)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Toast.makeText(this, "저장된 녹화가 없어요", Toast.LENGTH_SHORT).show() else Recorder.share(this, f)
        }
        button(recCard, "최근 녹화 다운로드 (다운로드/ElfATS 폴더)") {
            val f = Recorder.files(this).firstOrNull()
            if (f == null) Toast.makeText(this, "저장된 녹화가 없어요", Toast.LENGTH_SHORT).show()
            else Thread {
                val ok = Recorder.download(this, f)
                ui.post { Toast.makeText(this, if (ok) "다운로드/ElfATS 폴더에 저장했어요" else "저장하지 못했어요", Toast.LENGTH_LONG).show() }
            }.start()
        }
        // ---- 몬스터 학습 ----
        val lc = card("몬스터 학습 (회피용)")
        lc.addView(sub("플로팅 바 [학습] → 몬스터·동작(공격/이동/정지)을 고르고 화면의 그 몬스터를 탭하면 1장씩 모여요. '아님'(배경·다른 몹)도 꼭 모아 주세요. 다 모으면 [Claude에게 보내기]로 보내 주시면 학습해서 앱에 넣어요.\n화면 녹화 영상(mp4)을 보내 주셔도 돼요."))
        lc.addView(learnText)
        button(lc, "Claude에게 보내기 (zip 공유)") {
            Thread { val ok = Learn.share(this); ui.post { if (!ok) Toast.makeText(this, "모은 사진이 없어요", Toast.LENGTH_SHORT).show() } }.start()
        }
        button(lc, "다운로드 (다운로드/ElfATS 폴더에 zip)") {
            Thread { val ok = Learn.download(this); ui.post { Toast.makeText(this, if (ok) "다운로드/ElfATS 폴더에 저장했어요" else "모은 사진이 없거나 저장 실패", Toast.LENGTH_LONG).show() } }.start()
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
        if (builtAdmin) {
        val dbg = card("전체 기록 (관리자)")
        dbg.addView(sub("사이클마다 단계·터치 좌표·이미지 일치율·MP/HP/존/ATS 판독을 기록하고(녹화를 보낼 때 그 시간 기록이 자동으로 같이 가요), 이미지를 못 찾거나 멈출 때 화면을 저장해요. 문제가 생기면 [Claude에게 보내기]로 공유 → Claude 앱을 골라 보내 주세요."))
        toggle(dbg, "기록 켜기", p.debugLog) { p.debugLog = it; DLog.init(this) }
        dbg.addView(logText)
        button(dbg, "Claude에게 보내기 (공유)") { DLog.share(this) }
        button(dbg, "기록 다운로드 (다운로드/ElfATS 폴더)") {
            Thread {
                val n = DLog.download(this)
                ui.post { Toast.makeText(this, if (n > 0) "다운로드/ElfATS 폴더에 ${n}개 저장했어요" else "저장할 기록이 없어요", Toast.LENGTH_LONG).show() }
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
        val sp = card("이미지로 찾는 것 (등록은 플로팅 바 [위치] › 📷)")
        spotText = sub("")
        sp.addView(spotText)

        selectTab(p.lastTab.coerceIn(0, TABS.size - 1))
    }

    /** 아래 탭: 아이콘 글자, 이름 */
    private val TABS = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "사냥 설정", "📊" to "기록", "🖼️" to "이미지")
    private var selectTab: (Int) -> Unit = {}

    override fun onPause() { super.onPause(); Front.mainOpen = false }

    override fun onResume() {
        super.onResume()
        Front.mainOpen = true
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
        if (a11y) lines += if (TapService.instance?.overlayShown == true) "✓ 플로팅 바 켜짐 (퍼플 화면에서만 보여요)" else "플로팅 바 숨김 — '플로팅 바 다시 띄우기'"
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
        learnText.text = Learn.summary(this)
        licText.text = License.statusText(this) + "\n기기코드 " + License.deviceCode(this)
        licText.setTextColor(if (License.isLicensed(this)) OK else if (License.canRun(this)) SUB else DANGER)
        Thread {
            License.checkOnline(this)
            ui.post {
                if (isFinishing || isDestroyed) return@post
                licText.text = License.statusText(this) + "\n기기코드 " + License.deviceCode(this)
                // 시트에서 관리자 체크가 바뀌었거나 24시간이 지났으면 관리자 칸을 맞춤
                if (p.admin != builtAdmin) { DLog.init(this); recreate() }
            }
        }.start()
    }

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
            "① '이 출처의 앱 설치' 허용 (두두 요정사냥)" + if (Updater.canInstall(this)) "  ✓ 허용됨" else "  ⚠ 꺼져 있음",
            "② 보안 위험 자동 차단 끄기 (삼성: 보안 및 개인정보 보호)",
            "③ 앱 정보 · 권한 (두두 요정사냥)",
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
                    3 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/devdooooo/test/releases/download/elfats-latest/ElfATS.apk")))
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

    /** 사냥터 설정: ① 사냥터 (일반 / PC방 중 하나만 켜짐) ② ATS 장소 (고른 사냥터에서 갈 수 있는 곳만) */
    private fun huntPlaceCard() {
        val c = card("사냥터 설정")
        fun title(s: String) = c.addView(TextView(this).apply {
            text = s; textSize = 14.5f; setTextColor(ACCENT_DARK); typeface = Typeface.DEFAULT_BOLD; setPadding(0, px(12), 0, px(2))
        })
        title("1. 사냥터")
        val areas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(areas)
        title("2. ATS 장소")
        val places = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(places)

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        fun place(label: String, on: Boolean, pick: () -> Unit) {
            if (places.childCount > 0) divider(places)
            places.addView(android.widget.RadioButton(this).apply {
                text = label; textSize = 14f; isChecked = on
                setTextColor(if (on) ACCENT_DARK else TEXT); typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                buttonTintList = android.content.res.ColorStateList(states, intArrayOf(ACCENT, 0xFF9AA8A0.toInt()))
                setPadding(px(8), px(11), 0, px(11))
                setOnClickListener { pick() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        fun render() {
            areas.removeAllViews(); places.removeAllViews()
            // 하나를 켜면 다른 하나가 꺼지고, 켜진 것을 끄면 다른 쪽이 켜짐
            fun setPc(pc: Boolean) {
                if (pc == p.pcRoom) return
                if (pc) { p.generalField = p.field; p.huntMode = 2 } else p.huntMode = if (p.generalField) 1 else 0
                areas.post { render() }
            }
            toggle(areas, "일반 (축순으로 이동)", !p.pcRoom) { setPc(!it) }
            toggle(areas, "PC방 (말섬 여관 앞 오라클로 입장)", p.pcRoom) { setPc(it) }
            if (p.pcRoom) {
                val cur = p.pcDungeon.coerceIn(0, Prefs.PC_DUNGEONS.size - 1)
                Prefs.PC_DUNGEONS.forEachIndexed { i, d -> place(d.name, i == cur) { p.pcDungeon = i; render() } }
            } else {
                val cur = p.portalDungeon.coerceIn(0, Prefs.PORTAL_DUNGEONS.size - 1)
                Prefs.PORTAL_DUNGEONS.forEachIndexed { i, name ->
                    place(name, !p.field && i == cur) {
                        p.pcDungeon = p.pcDungeon   // 아직 안 고른 PC방 장소는 예전 '심연' 값을 따라가므로 먼저 고정
                        p.portalDungeon = i; p.huntAbyss = i == 1; p.huntMode = 0
                        render()
                    }
                }
                place("필드 (축순 위치에서 바로 ATS)", p.field) { p.huntMode = 1; render() }
            }
        }
        render()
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
