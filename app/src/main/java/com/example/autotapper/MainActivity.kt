package com.example.autotapper

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * 설정 화면
 *  - 사용설명서 카드 (탭하면 펼침: 처음 설정 ①~⑦ + 사용법)
 *  - 1. 오토클릭 / 2. 푸쉬알림감지 / 3. 색감지 — 제목을 탭하면 설정이 펼쳐짐 (한 번에 하나만)
 *  - 오른쪽 스위치로 각 기능 ON/OFF
 */
class MainActivity : Activity() {

    // ---- 색상 (깔끔한 라이트 테마) ----
    private val BG = 0xFFF5F6F8.toInt()
    private val CARD = Color.WHITE
    private val LINE = 0xFFE5E7EB.toInt()
    private val TEXT = 0xFF111827.toInt()
    private val SUB = 0xFF6B7280.toInt()
    private val ACCENT = 0xFF2563EB.toInt()
    private val ACCENT_SOFT = 0xFFEFF4FF.toInt()
    private val OK = 0xFF16A34A.toInt()
    private val DANGER = 0xFFDC2626.toInt()

    private lateinit var p: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout

    private lateinit var statusText: TextView
    private lateinit var colorLive: TextView

    private lateinit var swAuto: Switch; private lateinit var etGap: EditText
    private lateinit var swNoti: Switch; private lateinit var etNotiPkg: EditText; private lateinit var etNotiCd: EditText
    private lateinit var etNotiQuiet: EditText; private lateinit var swNotiDismiss: Switch
    private lateinit var swColor: Switch; private lateinit var etColorInt: EditText; private lateinit var etColorCd: EditText
    private lateinit var swVib: Switch; private lateinit var swSound: Switch
    private lateinit var profileText: TextView

    // 목록형 행 (위치마다 한 줄)
    private lateinit var autoRows: LinearLayout
    private lateinit var notiRows: LinearLayout
    private lateinit var watchRows: LinearLayout
    private lateinit var keyList: TextView
    private val hpPct = mutableListOf<EditText>()
    private val autoMs = mutableListOf<EditText>()
    private val notiKw = mutableListOf<EditText>()
    private val notiTimes = mutableListOf<EditText>()
    private val notiDelay = mutableListOf<EditText>()
    private val hpOn = mutableListOf<Switch>()

    // 7. 디버프 감지
    private lateinit var swDebuff: Switch; private lateinit var debuffRows: LinearLayout
    private lateinit var etDebInt: EditText
    private val debThr = mutableListOf<EditText>()
    private lateinit var etDebCd: EditText
    private val debOn = mutableListOf<Switch>()
    private val debTimes = mutableListOf<EditText>()
    private val debDelay = mutableListOf<EditText>()

    // 리포트
    private var expLive: TextView? = null
    private var logInfo: TextView? = null

    private lateinit var updateBtn: TextView
    private var updating = false

    private var built = false
    private var skipSave = false

    /** 펼침/접힘 대상 (본문, 화살표) */
    private val sections = mutableListOf<Pair<View, TextView>>()

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        ALog.init(this)
        window.statusBarColor = BG
        if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); addView(root) }
        setContentView(scroll)
        // Android 15 전체 화면(edge-to-edge): 상태바·내비게이션 바 높이만큼 여백을 줘서 글이 가려지지 않게
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                top = b.top; bottom = b.bottom
            } else {
                @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
            }
            root.setPadding(dp(16), dp(20) + top, dp(16), dp(32) + bottom)
            insets
        }

        // ---- 제목 + 상태 ----
        root.addView(TextView(this).apply {
            text = if (p.admin) "두두 오토클릭커 · 관리자" else "두두 오토클릭커"
            textSize = 24f; setTextColor(TEXT); setTypeface(null, Typeface.BOLD)
            // 제목을 7번 연속 탭하면 관리자 모드 켜기/끄기 (모든 리포트가 관리자에게만 보임)
            var taps = 0; var lastTap = 0L
            setOnClickListener {
                val t = android.os.SystemClock.uptimeMillis()
                taps = if (t - lastTap < 600) taps + 1 else 1
                lastTap = t
                if (taps >= 7) {
                    taps = 0
                    p.admin = !p.admin
                    toast(if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐")
                    recreate()
                }
            }
        })
        statusText = TextView(this).apply {
            textSize = 13f; setTextColor(SUB); setPadding(0, dp(4), 0, dp(14)); setLineSpacing(dp(2).toFloat(), 1f)
        }
        root.addView(statusText)

        // ---- 업데이트 ----
        val upRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(CARD, 14, LINE)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        upRow.addView(TextView(this).apply {
            text = "현재 버전 v${Updater.currentName(this@MainActivity)}"; textSize = 14f; setTextColor(TEXT)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        updateBtn = TextView(this).apply {
            text = "업데이트 확인"; textSize = 14f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            background = rounded(ACCENT, 10); setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { checkUpdate() }
        }
        upRow.addView(updateBtn)
        root.addView(upRow)

        // ---- 사용설명서 ----
        section("📖  사용설명서", "처음 설정 · 사용 방법", null) { body -> manual(body) }

        // ---- 키설정 ----
        section("⌨  키설정", "퍼플 화면 버튼(F1~F12·Tab·ATS·Alt+G·인벤토리 등)을 자동으로 찾아 저장", null) { body ->
            hint(body, "게임 화면(가로)에서 퍼플 버튼이 다 보이게 한 뒤 [키 자동 찾기]를 누르세요. 5초 뒤 화면을 읽어서 보이는 버튼을 모두 저장해요. " +
                    "아래 기능들은 위치 대신 여기서 찾은 키를 골라서 눌러요. 퍼플 버튼 배치를 바꾸면 다시 찾아 주세요.")
            keyList = info(body)
            pill(body, "🔍  키 자동 찾기", ACCENT, Color.WHITE) { findKeys() }
            hint(body, "F4는 퍼플 화면에 버튼이 없어서 찾지 못해요. 게임종료는 찾아 두지만, 직접 고를 때만 눌러요.")
        }

        // ---- 1. 오토클릭 ----
        swAuto = section("1. 오토클릭", "키마다 각자 간격으로 반복 터치", p.autoEnabled) { body ->
            label(body, "누를 키와 간격")
            autoRows = rows(body)
            pill(body, "+  키 추가", ACCENT_SOFT, ACCENT) { addRule("auto") }
            hint(body, "키를 누르면 다른 키로 바꿀 수 있어요. 키 위치는 위 키설정에서 자동으로 찾아요.")
            etGap = field(body, "동시에 몰릴 때 터치 사이 간격 (ms)", p.tapGap.toString(), number = true)
        }!!

        // ---- 2. 푸쉬알림감지 ----
        swNoti = section("2. 푸쉬알림감지", "키워드마다 다른 키 터치", p.notiEnabled) { body ->
            label(body, "① 알림 감지 → ② 터치 × 반복 (위에서부터 먼저 맞는 규칙 하나)")
            notiRows = rows(body)
            pill(body, "+  키워드 추가", ACCENT_SOFT, ACCENT) { addRule("noti") }
            hint(body, "① 알림 감지: 키워드가 들어간 알림 (비우면 모든 알림)\n" +
                    "② 터치 × 반복: 고른 키를 정한 횟수만큼, 정한 간격으로 터치 (최대 50회, 최소 100ms)\n" +
                    "③ 재실행 대기: 실행 후 이 시간 안에는 다시 실행 안 함\n" +
                    "④ 연속 알림 무시: 공격 알림이 계속 오는 동안은 한 번만 실행")
            etNotiPkg = field(body, "앱 패키지 (비워 두기 권장)", p.notiPackage)
            etNotiCd = field(body, "③ 재실행 대기 (ms)", p.notiCooldown.toString(), number = true)
            etNotiQuiet = field(body, "④ 연속 알림 무시 — 알림이 이 시간(초) 동안 안 와야 다시 실행",
                p.notiQuietSec.toString(), number = true)
            swNotiDismiss = toggleRow(body, "처리한 알림 자동으로 지우기", p.notiDismiss)
            pill(body, "🔔  5초 뒤 테스트 알림 \"캐릭터가 공격받고 있습니다\"", ACCENT_SOFT, ACCENT) { sendTest() }
            hint(body, "테스트는 ▶ 실행 없이도 동작합니다.")
        }!!

        // ---- 3. 색감지 ----
        swColor = section("3. HP 이벤트", "HP바를 읽어서 정한 % 이하면 그 키를 터치", p.colorEnabled) { body ->
            label(body, "HP 이벤트 (HP바는 자동으로 읽어요)")
            watchRows = rows(body)
            pill(body, "+  이벤트 추가", ACCENT_SOFT, ACCENT) { addRule("hp") }
            hint(body, "HP %를 직접 입력하고 누를 키를 골라 이벤트를 여러 개 만들 수 있어요. 예) 80% 이하 → F7, 50% 이하 → F9\n" +
                    "HP가 그 % 이하로 떨어지면 키를 한 번 누르고, 그 %보다 10% 더 회복하면 다시 준비해요. 한꺼번에 여러 이벤트에 걸리면 가장 낮은 % 이벤트 하나만 눌러요.\n" +
                    "화면 녹화가 켜져 있어야 동작해요.")
            etColorInt = field(body, "검사 간격 (ms)", p.colorInterval.toString(), number = true)
            etColorCd = field(body, "재실행 대기 (ms)", p.colorCooldown.toString(), number = true)
            colorLive = info(body)
        }!!

        // ---- 4. 알림 효과 ----
        section("4. 알림 효과", "감지되어 터치할 때 진동 · 소리", null) { body ->
            swVib = toggleRow(body, "진동", p.vibrate)
            swSound = toggleRow(body, "소리 (삐 소리)", p.sound)
            hint(body, "오토클릭 반복 터치에는 울리지 않고, 알림·색 감지로 터치할 때만 울립니다.")
        }

        // ---- 5. 프로필 ----
        section("5. 프로필", "사냥터·캐릭터별 설정 저장 / 불러오기", null) { body ->
            profileText = info(body)
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
            body.addView(r)
            pill(r, "저장", ACCENT, Color.WHITE, weight = true) { saveProfileDialog() }
            gap(r)
            pill(r, "불러오기", CARD, TEXT, weight = true, stroke = true) { loadProfileDialog() }
            gap(r)
            pill(r, "삭제", CARD, DANGER, weight = true, stroke = true) { deleteProfileDialog() }
            hint(body, "위치·키워드·간격·스위치 등 모든 설정이 함께 저장됩니다.")
        }
        // ---- 6. 디버프 감지 ----
        swDebuff = section("6. 디버프 감지", "위쪽 버프 줄·오른쪽 줄에 디버프 아이콘이 하나라도 보이면 D 터치", p.debuffEnabled) { body ->
            label(body, "디버프별로 누를 키")
            debuffRows = rows(body)
            etDebInt = field(body, "검사 간격 (ms)", p.debuffInterval.toString(), number = true)
            etDebCd = field(body, "같은 디버프 재실행 대기 (ms)", p.debuffCooldown.toString(), number = true)
            pill(body, "🧪  5초 뒤 10초 동안 디버프 일치율 보기", ACCENT_SOFT, ACCENT) { debuffTest() }
            hint(body, "• 두 곳에서 아이콘을 이미지로 찾습니다: 위쪽 버프 줄(B1·B2)과 오른쪽 줄(R1·R2). " +
                    "플로팅 바 ▣ 영역 설정에서 분홍 점선 사각형의 모서리를 끌어 범위를 조절하고, 영역별로 켜고 끌 수 있어요.\n" +
                    "• 화면 녹화가 필요하고, 가로 화면에서만 동작해요.\n" +
                    "• 2번 연속으로 보이면 발동하고, 디버프가 계속 걸려 있으면 재실행 대기마다 다시 터치합니다.\n" +
                    "• 일치율 기준은 디버프마다 따로 있어요. 권장값은 디버프 없는 화면 82장에서 오감지 0이면서 가장 잘 잡히도록 계산한 값입니다.\n" +
                    "• 테스트로 확인하세요: 디버프가 없을 때 기준보다 낮고, 걸렸을 때 높게 나와야 합니다.")
        }!!

        // ---- 7. 리포트 ----
        // 권한 (세 앱 공통): 사용자 = 나의 리포트 · 버그 리포트 보내기 / 관리자 = 모든 리포트 (위 두 개 + 동작 기록 보기·공유)
        section("7. 리포트", if (p.admin) "나의 리포트 · 버그 리포트 보내기 · 모든 리포트 (관리자)" else "나의 리포트 · 버그 리포트 보내기", null) { body ->
            label(body, "나의 리포트")
            toggleRow(body, "실행 중 경험치 기록", p.expRecord).setOnCheckedChangeListener { _, on -> p.expRecord = on }
            hint(body, "▶ 실행 중 30초마다 화면 왼쪽 아래 레벨·경험치 %(예: Lv.56 45.2323%)를 읽고, 10분마다(또는 일시정지할 때) 기록해요. " +
                    "레벨이 오르면 (100 - 시작%) + 끝%로 계산해요. 예) Lv.45 90.9555% → Lv.46 10.9555% = +20.0000%\n" +
                    "화면 녹화가 필요해서, 켜 두면 ▶ 실행 때 녹화 허용 창이 떠요. 가로 화면에서만 읽어요.")
            expLive = info(body)
            pill(body, "📊  나의 리포트 보기", ACCENT, Color.WHITE) { startActivity(Intent(this, ReportActivity::class.java)) }

            label(body, "버그 리포트 보내기")
            hint(body, "이상하게 움직였다면 눌러 주세요. 최근 동작 기록(글자)만 관리자에게 가요. 화면·영상은 안 보내고, 7일 뒤 자동으로 지워져요.")
            pill(body, "📤  버그 리포트 보내기", ACCENT_SOFT, ACCENT) {
                val et = EditText(this).apply { hint = "무슨 일이 있었는지 (선택)"; setPadding(dp(16), dp(12), dp(16), dp(12)) }
                android.app.AlertDialog.Builder(this).setTitle("버그 리포트 보내기").setView(et)
                    .setPositiveButton("보내기") { _, _ ->
                        toast("보내는 중…")
                        LogUpload.send(this, et.text.toString()) { _, msg -> ui.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
                    }.setNegativeButton("취소", null).show()
            }

            if (p.admin) {
                label(body, "모든 리포트 (관리자)")
                hint(body, "시작·정지, 감지해서 누른 터치(물약·알림·디버프), 경험치 판독과 리포트 기록을 남겨요. [Claude에게 보내기]로 공유할 수 있어요.")
                logInfo = info(body)
                pill(body, "동작 기록 보기", CARD, TEXT, stroke = true) {
                    val tv = TextView(this).apply {
                        text = ALog.tail(400).ifEmpty { "기록이 없어요" }; textSize = 11f; setTextIsSelectable(true)
                        setPadding(dp(16), dp(12), dp(16), dp(12))
                    }
                    android.app.AlertDialog.Builder(this).setTitle("동작 기록 (최근 400줄)")
                        .setView(ScrollView(this).apply { addView(tv) }).setPositiveButton("닫기", null).show()
                }
                pill(body, "Claude에게 보내기 (공유)", CARD, TEXT, stroke = true) { ALog.share(this) }
                pill(body, "동작 기록 지우기", CARD, DANGER, stroke = true) { ALog.clear(); toast("기록을 지웠어요") }
                pill(body, "관리자 모드 끄기", CARD, TEXT, stroke = true) { p.admin = false; recreate() }
            }
        }
        built = true

        // ---- 실행 버튼 ----
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(actions)
        pill(actions, "▶  시작", ACCENT, Color.WHITE, weight = true) { start() }
        gap(actions)
        pill(actions, "일시정지", CARD, TEXT, weight = true, stroke = true) {
            Controller.pause(this); toast("일시정지"); refresh()
        }
        gap(actions)
        pill(actions, "종료", CARD, DANGER, weight = true, stroke = true) {
            Controller.exit(this); toast("종료됨"); refresh()
        }
        root.addView(TextView(this).apply {
            text = "플로팅 바가 안 보이면 여기를 누르세요"
            textSize = 13f; setTextColor(ACCENT); gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
            setOnClickListener {
                TapService.instance?.resetOverlay() ?: toast("먼저 접근성에서 두두 오토클릭커를 켜 주세요")
            }
        })
    }

    // =========================================================
    //  사용설명서 내용
    // =========================================================
    private fun manual(body: LinearLayout) {
        label(body, "처음 설정 (위에서부터 순서대로)")
        step(body, "1", "알림 접근 켜보기", "\"제한된 설정\"으로 막히면 확인 누르고 2번으로") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        step(body, "2", "접근성 켜보기", "설치된 앱 → 두두 오토클릭커 → 막히면 확인 누르고 3번으로") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        step(body, "3", "애플리케이션 등록", "⋮ → 제한된 설정 허용 (2번에서 막힌 뒤에 메뉴가 보여요)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")))
        }
        step(body, "4", "알림 접근 다시 켜기", "목록에서 두두 오토클릭커 허용") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        step(body, "5", "접근성 다시 켜기", "설치된 앱 → 두두 오토클릭커 → 사용 켜기 → 허용") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        step(body, "6", "알림 표시 권한 허용", "테스트 알림과 실행 알림 표시용") {
            notiPermission()
        }
        step(body, "7", "화면 녹화 켜기 (키 찾기·HP·디버프·경험치용)", "팝업에서 '전체 화면' 선택 → 시작") {
            if (CaptureService.active) toast("이미 화면 녹화가 켜져 있어요")
            else { save(); startActivity(Intent(this, ProjectionActivity::class.java)) }
        }
        step(body, "8", "키 자동 찾기", "게임 화면에서 퍼플 버튼 위치를 찾아 저장 (키설정 칸)") { findKeys() }
        hint(body, "업데이트 설치 후에는 다시 할 필요 없고, 삭제 후 재설치하면 처음부터 다시 하세요.")

        label(body, "화면 녹화 켜기 (키 찾기·HP 이벤트·디버프·경험치 기록에 필요)")
        guide(body,
            "위 7번 버튼, 또는 HP 이벤트·디버프·경험치 기록을 켜고 ▶ 시작",
            "\"녹화 또는 전송을 시작할까요?\" 팝업이 뜨면",
            "Android 14 이상: '단일 앱'이 아니라 '전체 화면'을 선택 → 시작",
            "상단 알림에 '두두 오토클릭커 실행 중'이 보이면 켜진 것",
            "■ 일시정지해도 녹화는 유지 · ✕ 종료하면 꺼짐 (다음 ▶ 때 다시 허용)",
            "녹화 중에는 상태바에 녹화 아이콘이 표시될 수 있어요")

        label(body, "키설정")
        guide(body,
            "⌨ 키설정 → [키 자동 찾기]: 5초 뒤 게임 화면에서 퍼플 버튼을 모두 찾아 저장",
            "찾는 버튼: F1~F3·F5~F12, ESC, Tab, ATS, Alt+G, 인벤토리, 마법, 줍기, 캐릭터정보, 설정, 게임종료 (F4는 퍼플 화면에 버튼이 없음)",
            "오토클릭·알림·HP 이벤트·디버프는 위치 대신 키를 골라요 (키 이름을 누르면 바꾸기)",
            "못 찾은 키는 ⚠ 로 보이고, 실행 중 그 키를 눌러야 하면 알림만 띄우고 건너뛰어요",
            "게임종료는 찾아 두기만 하고, 직접 고르면 한 번 더 확인해요",
            "퍼플 버튼 배치를 바꾸면 다시 [키 자동 찾기]")

        label(body, "플로팅 바")
        guide(body,
            "버튼 아래에 이름이 적혀 있어요: 이동 · 실행 · 정지 · 설정 · 영역 · 종료 · 접기",
            "⠿  끌어서 바 이동",
            "▶  실행   ·   ■  일시정지   ·   ⚙  이 설정 화면",
            "▣  영역 설정 — 디버프 검색 영역(위쪽줄·오른쪽줄) 크기 조절, 켜기·끄기 (B1·B2 / R1·R2 모서리를 끌기)",
            "✕  종료 (캡처·플로팅 바 끄기)",
            "세로 화면에서는 ▣ 가 숨겨져요 · 화면을 돌리면 바가 위쪽 가운데로 정렬",
            "‹ / ›  바 접기·펼치기 (접으면 ⠿ ▶ ■ 만 표시)")

        label(body, "업데이트")
        guide(body,
            "맨 위 '업데이트 확인' → 새 버전이 있으면 받아서 설치 화면을 띄워요",
            "처음 한 번은 '이 출처의 앱 설치 허용'을 켜야 해요 (버튼을 누르면 설정 화면으로 이동)",
            "설치가 막히면 Play 프로텍트 앱 검사를 잠깐 끄고 다시 시도하세요")

        label(body, "리포트")
        guide(body,
            "7. 리포트 → 나의 리포트: 실행 중 경험치(Lv.56 45.2323%)를 읽어 시간당·일간·주간으로 보여줘요",
            "이상하게 움직이면 [버그 리포트 보내기] (글자 기록만, 7일 보관)",
            "관리자는 앱 제목을 7번 연속 탭 → 모든 리포트(동작 기록 보기·공유)")

        label(body, "팁")
        guide(body,
            "실행 중 볼륨 다운 = 일시정지",
            "▶ 실행하면 바가 자동으로 접히고(이동·실행·정지·펼치기), 정지하면 펼쳐져요",
            "접힌 바가 디버프 검색 영역을 가리면 자동으로 왼쪽 끝으로 비켜요",
            "안전: 가로 화면(게임)이 아니거나, 화면이 꺼졌거나, 잠금화면이면 아무것도 누르지 않아요",
            "▣ 영역 설정 중에는 자동으로 일시정지 → 끝나면 ▶",
            "푸쉬알림이 동작 안 하면 2번의 테스트 알림으로 확인 (결과가 토스트로 표시)")
    }

    // =========================================================
    //  UI 부품
    // =========================================================
    private fun rounded(color: Int, radius: Int = 14, strokeColor: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }

    /**
     * 펼침 섹션 카드. switchOn 이 null 이면 스위치 없음.
     * 제목을 탭하면 본문이 펼쳐지고 다른 섹션은 접힘.
     */
    private fun section(
        title: String, subtitle: String, switchOn: Boolean?,
        build: (LinearLayout) -> Unit
    ): Switch? {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 16, LINE)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(12), dp(14))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title; textSize = 16f; setTextColor(TEXT); setTypeface(null, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = subtitle; textSize = 12.5f; setTextColor(SUB); setPadding(0, dp(2), 0, 0)
        })
        val arrow = TextView(this).apply {
            text = "⌄"; textSize = 18f; setTextColor(SUB); setPadding(dp(8), 0, dp(8), dp(4))
        }
        header.addView(texts)
        header.addView(arrow)

        var sw: Switch? = null
        if (switchOn != null) {
            sw = Switch(this).apply {
                isChecked = switchOn
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
                trackTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFFD1D5DB.toInt()))
                setOnCheckedChangeListener { _, _ -> save() }
            }
            header.addView(sw)
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
            visibility = View.GONE
        }
        // 구분선
        body.addView(View(this).apply {
            setBackgroundColor(LINE)
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(4) }
        })
        build(body)

        header.setOnClickListener { toggle(body, arrow) }
        sections += body to arrow
        card.addView(header)
        card.addView(body)
        root.addView(card)
        return sw
    }

    /** 하나만 펼치기 */
    private fun toggle(body: View, arrow: TextView) {
        val open = body.visibility != View.VISIBLE
        sections.forEach { (b, a) -> b.visibility = View.GONE; a.text = "⌄" }
        if (open) { body.visibility = View.VISIBLE; arrow.text = "⌃" }
    }

    private fun label(parent: LinearLayout, s: String) = parent.addView(TextView(this).apply {
        text = s; textSize = 13f; setTextColor(TEXT); setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(14), 0, dp(6))
    })

    private fun hint(parent: LinearLayout, s: String) = parent.addView(TextView(this).apply {
        text = s; textSize = 12f; setTextColor(SUB); setPadding(0, dp(8), 0, 0)
    })

    private fun guide(parent: LinearLayout, vararg lines: String) = parent.addView(TextView(this).apply {
        text = lines.joinToString("\n") { "•  $it" }
        textSize = 13f; setTextColor(0xFF374151.toInt()); setLineSpacing(dp(4).toFloat(), 1f)
        background = rounded(0xFFF9FAFB.toInt(), 10)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    })

    private fun info(parent: LinearLayout) = TextView(this).apply {
        textSize = 12.5f; setTextColor(0xFF374151.toInt()); setLineSpacing(dp(2).toFloat(), 1f)
        background = rounded(0xFFF9FAFB.toInt(), 10)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
    }.also { parent.addView(it) }

    private fun field(parent: LinearLayout, hintText: String, value: String, number: Boolean = false): EditText {
        parent.addView(TextView(this).apply {
            text = hintText; textSize = 12.5f; setTextColor(SUB); setPadding(0, dp(12), 0, dp(6))
        })
        return EditText(this).apply {
            setText(value); textSize = 15f; setTextColor(TEXT)
            background = rounded(0xFFF9FAFB.toInt(), 10, LINE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (number) inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
        }.also { parent.addView(it) }
    }

    private fun step(parent: LinearLayout, num: String, title: String, desc: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(CARD, 12, LINE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = num; textSize = 13f; setTextColor(ACCENT); setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT_SOFT) }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(12) }
        })
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        t.addView(TextView(this).apply { text = title; textSize = 14.5f; setTextColor(TEXT); setTypeface(null, Typeface.BOLD) })
        t.addView(TextView(this).apply { text = desc; textSize = 12f; setTextColor(SUB) })
        row.addView(t)
        row.addView(TextView(this).apply { text = "›"; textSize = 20f; setTextColor(SUB) })
        parent.addView(row)
    }

    private fun pill(
        parent: LinearLayout, s: String, bg: Int, fg: Int,
        weight: Boolean = false, stroke: Boolean = false, onClick: () -> Unit
    ) = parent.addView(TextView(this).apply {
        text = s; textSize = 14.5f; setTextColor(fg); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        background = rounded(bg, 12, if (stroke) LINE else null)
        setPadding(dp(12), dp(13), dp(12), dp(13))
        layoutParams = if (weight) LinearLayout.LayoutParams(0, -2, 1f)
                       else LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        setOnClickListener { onClick() }
    })

    private fun gap(parent: LinearLayout) = parent.addView(View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(8), 1)
    })

    private fun chips(parent: LinearLayout, items: List<Pair<String, () -> Unit>>) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        items.forEachIndexed { i, (label, action) ->
            r.addView(TextView(this).apply {
                text = label; textSize = 13f; setTextColor(ACCENT); gravity = Gravity.CENTER
                background = rounded(ACCENT_SOFT, 20)
                setPadding(0, dp(8), 0, dp(8))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(6) }
                setOnClickListener { action() }
            })
        }
        parent.addView(r)
    }

    // =========================================================
    //  동작
    // =========================================================
    override fun onResume() {
        super.onResume()
        loadFields()   // 키 찾기 결과 등 반영
        // 업데이트 후 알림 감지 연결이 끊겼을 수 있어 다시 연결 요청
        if (Build.VERSION.SDK_INT >= 24) runCatching {
            android.service.notification.NotificationListenerService.requestRebind(ComponentName(this, NotiWatcher::class.java))
        }
        ui.post(refresher)
    }

    override fun onPause() {
        super.onPause()
        save()
        TapService.instance?.refreshMarkers()
        ui.removeCallbacks(refresher)
    }

    private val refresher = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 1000) }
    }

    private fun refresh() {
        val svc = TapService.instance
        val notiOk = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(ComponentName(this, NotiWatcher::class.java).flattenToString()) == true
        fun mark(ok: Boolean) = if (ok) "✅" else "❌"
        val bar = when {
            svc == null -> "❌"
            svc.overlayShown -> "✅"
            p.overlayError.isNotEmpty() -> "❌ (${p.overlayError})"
            else -> "❌ (종료됨)"
        }
        statusText.text = "접근성 ${mark(svc != null)}   ·   알림 접근 ${mark(notiOk)}   ·   플로팅 바 $bar\n" +
                "화면 녹화 ${mark(CaptureService.active)}   ·   " +
                (if (p.running) "●  실행 중" else "○  정지")
        statusText.setTextColor(if (p.running) OK else SUB)
        colorLive.text = "HP 판독\n${p.lastColor}"
        keyList.text = keyListText()
        expLive?.text = "마지막으로 읽은 경험치: ${p.lastExp}"
        logInfo?.text = ALog.sizeText()
    }

    private fun loadFields() {
        swColor.isChecked = p.colorEnabled
        buildRows()
        buildDebuffRows()
        profileText.text = "현재 프로필: ${p.profileName.ifEmpty { "(없음)" }}\n" +
                "저장된 프로필: ${Profiles.names(this).joinToString(", ").ifEmpty { "없음" }}"
    }

    // ---------- 목록 행 ----------
    private fun rows(parent: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }.also { parent.addView(it) }

    private fun tag(s: String) = TextView(this).apply {
        text = s; textSize = 12.5f; setTextColor(ACCENT); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        background = rounded(ACCENT_SOFT, 8)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) }
    }

    private fun small(s: String, w: Float = 0f) = TextView(this).apply {
        text = s; textSize = 12f; setTextColor(SUB)
        layoutParams = if (w > 0) LinearLayout.LayoutParams(0, -2, w) else LinearLayout.LayoutParams(-2, -2)
    }

    private fun xBtn(onClick: () -> Unit) = TextView(this).apply {
        text = "✕"; textSize = 15f; setTextColor(SUB); setPadding(dp(10), dp(6), dp(4), dp(6))
        setOnClickListener { onClick() }
    }

    private fun rowBox() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = rounded(0xFFF9FAFB.toInt(), 10, LINE)
        setPadding(dp(10), dp(8), dp(8), dp(8))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun input(value: String, hintText: String, number: Boolean, w: Int = 0) = EditText(this).apply {
        setText(value); hint = hintText; textSize = 14f; setTextColor(TEXT); isSingleLine = true
        background = rounded(CARD, 8, LINE)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        if (number) inputType = InputType.TYPE_CLASS_NUMBER
        layoutParams = if (w > 0) LinearLayout.LayoutParams(dp(w), -2) else LinearLayout.LayoutParams(0, -2, 1f)
    }

    private fun empty(parent: LinearLayout, s: String) = parent.addView(small(s).apply { setPadding(0, dp(8), 0, 0) })

    private fun buildRows() {
        // 오토클릭
        autoRows.removeAllViews(); autoMs.clear()
        val auto = Rules.auto(this)
        if (auto.isEmpty()) empty(autoRows, "키가 없습니다.")
        auto.forEachIndexed { i, t ->
            val r = rowBox()
            r.addView(tag("A${i + 1}"))
            r.addView(keyBtn(t.key, t.x, t.y) { k -> editRule { Rules.auto(this).also { l -> if (i < l.size) { l[i].key = k; Rules.saveAuto(this, l) } } } })
            r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            val e = input(t.ms.toString(), "ms", true, w = 84)
            autoMs += e
            r.addView(e); r.addView(small(" ms"))
            r.addView(xBtn { removeRule("auto", i) })
            autoRows.addView(r)
        }
        // 알림
        notiRows.removeAllViews(); notiKw.clear(); notiTimes.clear(); notiDelay.clear()
        val noti = Rules.noti(this)
        if (noti.isEmpty()) empty(notiRows, "키워드가 없습니다.")
        noti.forEachIndexed { i, n ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(0xFFF9FAFB.toInt(), 10, LINE)
                setPadding(dp(10), dp(8), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            }
            // ① 알림 감지: 키워드
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(tag("N${i + 1}"))
            val e = input(n.kw, "키워드 (비우면 모든 알림)", false)
            notiKw += e
            top.addView(e)
            top.addView(xBtn { removeRule("noti", i) })
            box.addView(top)
            // ② 터치 × 반복
            val rep = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
            }
            rep.addView(keyBtn(n.key, n.x, n.y) { k -> editRule { Rules.noti(this).also { l -> if (i < l.size) { l[i].key = k; Rules.saveNoti(this, l) } } } })
            rep.addView(small("  ×", 1f))
            val t = input(n.times.toString(), "1", true, w = 52); notiTimes += t
            rep.addView(t); rep.addView(small(" 회   간격 "))
            val d = input(n.delayMs.toString(), "300", true, w = 70); notiDelay += d
            rep.addView(d); rep.addView(small(" ms"))
            box.addView(rep)
            notiRows.addView(box)
        }
        // HP 이벤트: HP % 직접 입력 + 누를 키 (여러 개)
        watchRows.removeAllViews(); hpPct.clear(); hpOn.clear()
        val hp = Rules.hpEvents(this)
        if (hp.isEmpty()) empty(watchRows, "이벤트가 없습니다.")
        hp.forEachIndexed { i, e ->
            val r = rowBox()
            r.addView(small("HP "))
            val pe = input(e.pct.toString(), "50", true, w = 56); hpPct += pe
            r.addView(pe); r.addView(small(" % 이하 →  "))
            r.addView(keyBtn(e.key, -1, -1) { k -> editRule { Rules.hpEvents(this).also { l -> if (i < l.size) { l[i].key = k; Rules.saveHp(this, l) } } } })
            r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            val sw = Switch(this).apply {
                isChecked = e.on
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
                trackTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFFD1D5DB.toInt()))
            }
            hpOn += sw; r.addView(sw)
            r.addView(xBtn { removeRule("hp", i) })
            watchRows.addView(r)
        }
    }

    // ---------- 키 ----------
    /** 키 고르기 버튼: 지금 키 이름 (못 찾은 키는 ⚠). 누르면 목록에서 고름 */
    private fun keyBtn(key: String, legacyX: Int, legacyY: Int, onPick: (String) -> Unit) = TextView(this).apply {
        val k = PKey.of(key)
        val found = k != null && KeyMap.all(this@MainActivity).containsKey(k)
        text = when {
            k != null -> (if (found) "" else "⚠ ") + k.label + "  ▾"
            legacyX >= 0 && legacyY >= 0 -> "예전 위치 ($legacyX, $legacyY)  ▾"
            else -> "키 고르기  ▾"
        }
        textSize = 13.5f; setTypeface(null, Typeface.BOLD)
        setTextColor(if (k != null && found) ACCENT else DANGER)
        background = rounded(CARD, 8, LINE)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setOnClickListener { pickKey(onPick) }
    }

    private fun pickKey(onPick: (String) -> Unit) {
        val map = KeyMap.all(this)
        val keys = PKey.values()
        val names = keys.map { k ->
            k.label + when {
                map.containsKey(k) -> ""
                k.tpl == null -> "  (화면에 버튼 없음)"
                else -> "  (못 찾음)"
            } + if (k.danger) "  ⚠ 누르면 게임이 꺼져요" else ""
        }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("누를 키")
            .setItems(names) { _, i ->
                val k = keys[i]
                if (k.danger) {
                    android.app.AlertDialog.Builder(this).setTitle("게임종료 키")
                        .setMessage("이 키를 누르면 게임이 종료돼요. 정말 이 키를 쓸까요?")
                        .setPositiveButton("쓰기") { _, _ -> onPick(k.name) }
                        .setNegativeButton("취소", null).show()
                } else onPick(k.name)
            }.setNegativeButton("취소", null).show()
    }

    /** 화면 값 저장 → 목록 수정 → 다시 그리기 */
    private fun editRule(f: () -> Unit) { save(); f(); buildRows(); buildDebuffRows() }

    /** 새 규칙의 기본 키: 찾은 키 중 F키 첫 번째 (없으면 F1) */
    private fun defaultKey(): String {
        val map = KeyMap.all(this)
        return (PKey.values().firstOrNull { it.name.startsWith("F") && map.containsKey(it) } ?: PKey.F1).name
    }

    private fun keyListText(): String {
        val map = KeyMap.all(this)
        if (map.isEmpty()) return "아직 찾은 키가 없어요. [키 자동 찾기]를 눌러 주세요."
        val at = KeyMap.foundAt(this)
        val df = java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.KOREA)
        val miss = PKey.values().filter { !map.containsKey(it) }
        return "찾은 키 ${map.size}개 (${df.format(java.util.Date(at))})\n" +
            PKey.values().filter { map.containsKey(it) }.joinToString("  ") { it.label } +
            (if (miss.isEmpty()) "" else "\n못 찾음: " + miss.joinToString("  ") { it.label })
    }

    private fun findKeys() {
        save()
        if (TapService.instance == null) { toast("먼저 접근성에서 두두 오토클릭커를 켜 주세요"); return }
        if (!CaptureService.active) {
            toast("화면 녹화를 먼저 허용해 주세요 — 허용한 뒤 [키 자동 찾기]를 다시 누르세요")
            startActivity(Intent(this, ProjectionActivity::class.java)); return
        }
        KeyMap.requestAt = android.os.SystemClock.uptimeMillis() + 5000
        toast("5초 뒤 화면에서 키를 찾아요 — 게임 화면(가로)으로 전환하세요")
        moveTaskToBack(true)
    }

    private fun buildDebuffRows() {
        debuffRows.removeAllViews(); debOn.clear(); debTimes.clear(); debDelay.clear(); debThr.clear()
        Debuff.list(this).forEachIndexed { i, d ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(0xFFF9FAFB.toInt(), 10, LINE)
                setPadding(dp(10), dp(8), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(android.widget.ImageView(this).apply {
                runCatching { setImageBitmap(assets.open("debuff/${d.key}.png").use { android.graphics.BitmapFactory.decodeStream(it) }) }
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(8) }
            })
            top.addView(tag("D${i + 1}"))
            top.addView(TextView(this).apply {
                text = d.name; textSize = 14.5f; setTextColor(TEXT); setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            val sw = Switch(this).apply {
                isChecked = d.on
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
                trackTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFFD1D5DB.toInt()))
            }
            debOn += sw; top.addView(sw)
            box.addView(top)
            val rep = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0)
            }
            rep.addView(keyBtn(d.pkey, d.x, d.y) { k -> editRule { Debuff.list(this).also { l -> if (i < l.size) { l[i].pkey = k; Debuff.save(this, l) } } } })
            rep.addView(small("  ×", 1f))
            val t = input(d.times.toString(), "1", true, w = 52); debTimes += t
            rep.addView(t); rep.addView(small(" 회   간격 "))
            val dl = input(d.delayMs.toString(), "300", true, w = 70); debDelay += dl
            rep.addView(dl); rep.addView(small(" ms"))
            box.addView(rep)
            // 디버프별 일치율 기준
            val th = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0)
            }
            th.addView(small("일치율 기준 (권장 ${Debuff.DEFAULT_THR[i]}%)", 1f))
            val te = input(d.thr.toString(), "${Debuff.DEFAULT_THR[i]}", true, w = 60); debThr += te
            th.addView(te); th.addView(small(" %"))
            box.addView(th)
            debuffRows.addView(box)
        }
    }

    private fun debuffTest() {
        save()
        if (TapService.instance == null) { toast("먼저 접근성에서 두두 오토클릭커를 켜 주세요"); return }
        if (!CaptureService.active) {
            toast("화면 녹화를 먼저 켜 주세요 (사용설명서 7번) — 켠 뒤 다시 누르세요")
            startActivity(Intent(this, ProjectionActivity::class.java)); return
        }
        ui.postDelayed({ Debuff.testUntil = android.os.SystemClock.uptimeMillis() + 10_000 }, 5000)
        toast("5초 뒤 10초 동안 일치율 표시 — 게임 화면으로 전환하세요")
        moveTaskToBack(true)
    }

    private fun center(n: Int): Pair<Int, Int> {
        val s = Util.screenSize(this)
        val off = dp((n % 6) * 36)
        return (s.x / 2 + off) to (s.y / 2 + off)
    }

    private fun addRule(kind: String) {
        save()
        when (kind) {
            "auto" -> Rules.auto(this).also { it += AutoT(-1, -1, 1000, defaultKey()); Rules.saveAuto(this, it) }
            "noti" -> Rules.noti(this).also { it += NotiR(if (it.isEmpty()) "캐릭터가 공격받고 있습니다" else "", -1, -1, key = defaultKey()); Rules.saveNoti(this, it) }
            "hp" -> Rules.hpEvents(this).also { it += HpEv(if (it.isEmpty()) 80 else (it.minOf { e -> e.pct } - 30).coerceAtLeast(10), defaultKey()); Rules.saveHp(this, it) }
        }
        buildRows(); TapService.instance?.refreshMarkers()
        toast("추가됨 — 키를 눌러 다른 키로 바꿀 수 있어요")
    }

    private fun removeRule(kind: String, i: Int) {
        save()
        when (kind) {
            "auto" -> Rules.auto(this).also { if (i < it.size) { it.removeAt(i); Rules.saveAuto(this, it) } }
            "noti" -> Rules.noti(this).also { if (i < it.size) { it.removeAt(i); Rules.saveNoti(this, it) } }
            "hp" -> Rules.hpEvents(this).also { if (i < it.size) { it.removeAt(i); Rules.saveHp(this, it) } }
        }
        buildRows(); TapService.instance?.refreshMarkers()
    }

    private fun toggleRow(parent: LinearLayout, label: String, on: Boolean): Switch {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        r.addView(TextView(this).apply {
            text = label; textSize = 15f; setTextColor(TEXT)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        val sw = Switch(this).apply {
            isChecked = on
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
            trackTintList = ColorStateList(states, intArrayOf(ACCENT, 0xFFD1D5DB.toInt()))
            setOnCheckedChangeListener { _, _ -> save() }
        }
        r.addView(sw)
        parent.addView(r)
        return sw
    }

    // ---------- 프로필 ----------
    private fun saveProfileDialog() {
        save()
        val e = EditText(this).apply { setText(p.profileName); hint = "예: 안타라스 HP50" }
        android.app.AlertDialog.Builder(this)
            .setTitle("프로필 저장")
            .setView(e)
            .setPositiveButton("저장") { _, _ ->
                val name = e.text.toString().trim()
                if (name.isEmpty()) { toast("이름을 입력하세요"); return@setPositiveButton }
                Profiles.save(this, name); toast("'$name' 저장됨"); loadFields()
            }
            .setNegativeButton("취소", null).show()
    }

    private fun loadProfileDialog() {
        val names = Profiles.names(this)
        if (names.isEmpty()) { toast("저장된 프로필이 없습니다"); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("프로필 불러오기")
            .setItems(names.toTypedArray()) { _, i ->
                Controller.pause(this)
                Profiles.load(this, names[i])
                TapService.instance?.refreshMarkers()
                toast("'${names[i]}' 불러옴")
                skipSave = true   // 화면의 예전 값으로 덮어쓰지 않게
                recreate()
            }
            .setNegativeButton("취소", null).show()
    }

    private fun deleteProfileDialog() {
        val names = Profiles.names(this)
        if (names.isEmpty()) { toast("저장된 프로필이 없습니다"); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("프로필 삭제")
            .setItems(names.toTypedArray()) { _, i ->
                android.app.AlertDialog.Builder(this)
                    .setMessage("'${names[i]}' 프로필을 삭제할까요?")
                    .setPositiveButton("삭제") { _, _ -> Profiles.delete(this, names[i]); loadFields() }
                    .setNegativeButton("취소", null).show()
            }
            .setNegativeButton("취소", null).show()
    }

    private fun save() {
        if (!built || skipSave) return
        p.autoEnabled = swAuto.isChecked
        p.tapGap = etGap.text.toString().toLongOrNull() ?: 150
        p.notiEnabled = swNoti.isChecked
        p.notiPackage = etNotiPkg.text.toString()
        p.notiCooldown = etNotiCd.text.toString().toLongOrNull() ?: 3000
        p.notiQuietSec = (etNotiQuiet.text.toString().toLongOrNull() ?: 60).coerceAtLeast(0)
        p.notiDismiss = swNotiDismiss.isChecked
        p.colorEnabled = swColor.isChecked
        p.colorInterval = etColorInt.text.toString().toLongOrNull() ?: 200
        p.colorCooldown = etColorCd.text.toString().toLongOrNull() ?: 1000
        p.debuffEnabled = swDebuff.isChecked
        p.debuffInterval = (etDebInt.text.toString().toLongOrNull() ?: 300).coerceAtLeast(100)
        p.debuffCooldown = (etDebCd.text.toString().toLongOrNull() ?: 3000).coerceAtLeast(300)
        Debuff.list(this).also { l ->
            l.forEachIndexed { i, d ->
                debOn.getOrNull(i)?.let { d.on = it.isChecked }
                debTimes.getOrNull(i)?.let { d.times = (it.text.toString().toIntOrNull() ?: d.times).coerceIn(1, 50) }
                debDelay.getOrNull(i)?.let { d.delayMs = (it.text.toString().toLongOrNull() ?: d.delayMs).coerceAtLeast(100) }
                debThr.getOrNull(i)?.let { d.thr = (it.text.toString().toIntOrNull() ?: d.thr).coerceIn(50, 99) }
            }
            Debuff.save(this, l)
        }
        p.vibrate = swVib.isChecked
        p.sound = swSound.isChecked

        // 목록 행의 간격 / 키워드 / ON-OFF / HP % (키는 고를 때 바로 저장됨)
        Rules.auto(this).also { l -> autoMs.forEachIndexed { i, e -> if (i < l.size) l[i].ms = e.text.toString().toLongOrNull() ?: l[i].ms }; Rules.saveAuto(this, l) }
        Rules.noti(this).also { l ->
            l.forEachIndexed { i, n ->
                notiKw.getOrNull(i)?.let { n.kw = it.text.toString().trim() }
                notiTimes.getOrNull(i)?.let { n.times = (it.text.toString().toIntOrNull() ?: n.times).coerceIn(1, 50) }
                notiDelay.getOrNull(i)?.let { n.delayMs = (it.text.toString().toLongOrNull() ?: n.delayMs).coerceAtLeast(100) }
            }
            Rules.saveNoti(this, l)
        }
        Rules.hpEvents(this).also { l ->
            l.forEachIndexed { i, e ->
                hpPct.getOrNull(i)?.let { e.pct = (it.text.toString().toIntOrNull() ?: e.pct).coerceIn(1, 99) }
                hpOn.getOrNull(i)?.let { e.on = it.isChecked }
            }
            Rules.saveHp(this, l)
        }
    }

    // ---------- 앱 안에서 업데이트 ----------
    private fun checkUpdate() {
        if (updating) return
        updating = true
        updateBtn.text = "확인 중…"
        Thread {
            val latest = Updater.latestCode()
            val cur = Updater.currentCode(this)
            runOnUiThread {
                updating = false
                updateBtn.text = "업데이트 확인"
                when {
                    latest == null -> toast("버전 확인 실패 — 인터넷 연결을 확인하세요")
                    latest <= cur -> toast("최신 버전이에요 (v${Updater.currentName(this)})")
                    else -> android.app.AlertDialog.Builder(this)
                        .setTitle("새 버전 v${Updater.latestName ?: "빌드 $latest"}")
                        .setMessage("지금 버전은 v${Updater.currentName(this)} 입니다. 업데이트할까요?\n설정은 그대로 유지돼요.")
                        .setPositiveButton("업데이트") { _, _ -> downloadUpdate() }
                        .setNegativeButton("나중에", null).show()
                }
            }
        }.start()
    }

    private fun downloadUpdate() {
        if (!Updater.canInstall(this)) {
            toast("'이 출처의 앱 설치 허용'을 켠 뒤 다시 눌러 주세요")
            Updater.openInstallPermission(this); return
        }
        updating = true
        updateBtn.text = "받는 중 0%"
        Thread {
            val f = Updater.download(this) { pct -> runOnUiThread { updateBtn.text = "받는 중 $pct%" } }
            runOnUiThread {
                updating = false
                updateBtn.text = "업데이트 확인"
                if (f == null) toast("다운로드 실패 — 다시 시도해 주세요")
                else { save(); Updater.install(this, f) }
            }
        }.start()
    }

    private fun sendTest() {
        save()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("notiAsked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            toast("알림 권한을 허용한 뒤 다시 눌러 주세요")
        } else {
            TestNoti.sendDelayed(this)
            moveTaskToBack(true)
        }
    }

    private fun start() {
        save()
        if (!Controller.start(this)) return
        toast("시작됨 — 게임으로 전환하세요")
        moveTaskToBack(true)
        refresh()
    }

    /** 알림 표시 권한: 이미 허용됐으면 알려주고, 팝업이 안 뜨는 상태(거부됨)면 앱 알림 설정으로 바로 이동 */
    private fun notiPermission() {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        if (nm.areNotificationsEnabled()) { toast("이미 알림 표시가 허용되어 있어요 ✅"); return }
        val asked = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("notiAsked", false)
        if (Build.VERSION.SDK_INT >= 33 && (!asked ||
                shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))) {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("notiAsked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        } else {
            toast("알림 설정에서 '알림 허용'을 켜 주세요")
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) toast("알림 표시 허용됨 ✅")
            else toast("거부됨 — 6번을 다시 누르면 알림 설정으로 이동해요")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
