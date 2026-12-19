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

    private val BG = 0xFFF5F6F8.toInt()
    private val TEXT = 0xFF111827.toInt()
    private val SUB = 0xFF6B7280.toInt()
    private val ACCENT = 0xFF2563EB.toInt()
    private val OK = 0xFF16A34A.toInt()
    private val DANGER = 0xFFDC2626.toInt()

    private lateinit var p: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var spotText: TextView
    private lateinit var logText: TextView
    private lateinit var updateBtn: TextView
    private var updating = false
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        DLog.init(this)
        window.statusBarColor = BG
        if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        // ---- 화면: 위 페이지(스크롤) + 아래 탭 바 ----
        val pages = Array(TABS.size) {
            LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(16), px(16), px(24)) }
        }
        val frame = android.widget.FrameLayout(this)
        val scrolls = pages.map { pg -> ScrollView(this).apply { addView(pg); visibility = android.view.View.GONE } }
        scrolls.forEach { frame.addView(it) }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            elevation = 8 * dp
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
            tabViews.forEachIndexed { k, v -> v.setTextColor(if (k == i) ACCENT else SUB); v.typeface = if (k == i) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
            p.lastTab = i
        }
        // 맨 위 고정 헤더 (제목 7번 탭 = 관리자 모드)
        val header = TextView(this).apply {
            text = "두두 턴사냥"; textSize = 20f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD
            setPadding(px(18), px(12), px(18), px(12))
            setBackgroundColor(Color.WHITE)
            elevation = 4 * dp
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(frame.apply { setBackgroundColor(BG) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tabBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        // 안드로이드 15 화면 끝까지 그리기: 상태바·내비게이션바만큼 띄움 (헤더·탭이 가려지지 않게)
        outer.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(outer)
        root = pages[0]

        // 제목을 7번 연속 탭하면 관리자 모드 켜기/끄기 (디버그 기록 칸이 관리자에게만 보임)
        var taps = 0; var lastTap = 0L
        header.setOnClickListener {
            val t = android.os.SystemClock.uptimeMillis()
            taps = if (t - lastTap < 600) taps + 1 else 1
            lastTap = t
            if (taps >= 7) {
                taps = 0
                p.admin = !p.admin
                DLog.init(this)
                Toast.makeText(this, if (p.admin) "관리자 모드 켜짐" else "관리자 모드 꺼짐", Toast.LENGTH_SHORT).show()
                recreate()
            }
        }
        statusText = sub("")
        root.addView(statusText)

        // ---- 자동 업데이트 (화면 열 때 새 버전 확인 → 누르면 받아서 바로 설치) ----
        updateBtn = button(root, "업데이트 확인 중…") { checkUpdate(install = true) }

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
        // ---- 턴 설정 ----
        val cfg = card("턴 설정")
        num(cfg, "MP 귀환 기준 (% 이하)", p.mpReturn) { p.mpReturn = it.coerceIn(0, 90) }
        num(cfg, "HP 위험 귀환 (% 이하)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 95) }
        num(cfg, "오렌 설벽에서 맞으면 피신 (HP % 이하)", p.escapeHp) { p.escapeHp = it.coerceIn(0, 95) }
        num(cfg, "MP 가득 기준 (% 이상)", p.mpFull) { p.mpFull = it.coerceIn(50, 100) }
        num(cfg, "MP 회복 최대 대기 (분)", p.restMaxMin) { p.restMaxMin = it.coerceIn(1, 120) }
        num(cfg, "세트·버프 사이 간격 (ms)", p.buffGap) { p.buffGap = it.coerceIn(300, 10000) }
        num(cfg, "말하는 두루마리 후 대기 (ms)", p.talkWait) { p.talkWait = it.coerceIn(1000, 20000) }
        num(cfg, "대여 후 추가 터치 간격 (ms)", p.buyGap) { p.buyGap = it.coerceIn(300, 10000) }
        num(cfg, "텔레포트: MP가 안 줄면 몇 초 뒤 (적 찾기)", p.teleIdleSec) { p.teleIdleSec = it.coerceIn(1, 60) }
        num(cfg, "텔레포트: 마지막 텔포 후 몇 초 지나면 무조건 (0 = 끔)", p.teleMaxSec) { p.teleMaxSec = it.coerceIn(0, 600) }
        num(cfg, "최대 턴 수 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        toggle(cfg, "입장: 버림받은 자들의 땅:심연 (끄면 버림받은 자들의 땅)", p.huntAbyss) { p.huntAbyss = it }
        toggle(cfg, "여관열쇠 쓰기 전에 ATS 끄기", p.atsOffBeforeReturn) { p.atsOffBeforeReturn = it }
        toggle(cfg, "멈추면 진동", p.vibrate) { p.vibrate = it }

        // ===== 탭 4: 리포트 (+ 관리자 기록) =====
        root = pages[3]
        // ---- ATS 리포트 ----
        val rep = card("ATS 리포트")
        rep.addView(sub("턴마다 화면 왼쪽 아래 경험치 %를 읽어서 1회당 · 시간당 · 일간 · 주간으로 보여줘요. 플로팅 바 [리포트]로도 열 수 있어요."))
        button(rep, "리포트 보기") { startActivity(Intent(this, ReportActivity::class.java)) }

        // ---- 디버그 기록 (관리자만) ----
        logText = sub("")
        if (p.admin) {
        val dbg = card("디버그 기록 (관리자)")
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
    private val TABS = listOf("🏠" to "홈", "🎮" to "퍼플 버튼", "⚙️" to "턴 설정", "📊" to "리포트", "🖼️" to "이미지")
    private var selectTab: (Int) -> Unit = {}

    override fun onResume() {
        super.onResume()
        refresh()
        // 화면을 열 때마다 새 버전 확인 (10분에 한 번)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastAutoCheck > 10 * 60_000L || lastAutoCheck == 0L) { lastAutoCheck = now; checkUpdate(install = false) }
    }

    private fun refresh() {
        val a11y = isA11yOn()
        val lines = mutableListOf<String>()
        lines += if (a11y) "✓ 접근성 켜짐" else "✗ 접근성 꺼짐 — ① 부터 해 주세요"
        if (a11y) lines += if (TapService.instance?.overlayShown == true) "✓ 플로팅 바 표시 중" else "플로팅 바 숨김 — '플로팅 바 다시 띄우기'"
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
    }

    private val keyButtons = LinkedHashMap<Spot, TextView>()

    private fun keyRow(parent: LinearLayout, sp: Spot) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(4), 0, px(4)) }
        row.addView(TextView(this).apply { text = sp.label + if (sp.required) " *" else ""; textSize = 14f; setTextColor(TEXT) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val tv = TextView(this).apply {
            text = p.key(sp).label; textSize = 14f; setTextColor(ACCENT); gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xFFEFF4FF.toInt()); cornerRadius = 8 * dp }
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
    private var newCode = 0L

    private fun showNew(code: Long) {
        newCode = code
        updateBtn.text = "⬆ 새 버전 v0.$code — 눌러서 업데이트"
        updateBtn.setTextColor(Color.WHITE)
        (updateBtn.background as? GradientDrawable)?.setColor(DANGER)
    }

    private fun showLatest(cur: Long) {
        updateBtn.text = "✓ 최신 버전 v0.$cur (눌러서 다시 확인)"
        updateBtn.setTextColor(ACCENT)
        (updateBtn.background as? GradientDrawable)?.setColor(0xFFEFF4FF.toInt())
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
        updateBtn.text = "v0.$code 받는 중… 0%"
        Thread {
            val f = Updater.download(this) { pct -> ui.post { updateBtn.text = "v0.$code 받는 중… $pct%" } }
            ui.post {
                updating = false
                if (f == null) updateBtn.text = "받기 실패 — 눌러서 다시 시도"
                else { showNew(code); Updater.install(this, f) }
            }
        }.start()
    }

    // ---------- 화면 조각 ----------
    private fun px(v: Int) = (v * dp).toInt()

    private fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 24f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD
    }.also { root.addView(it) }

    private fun sub(s: String) = TextView(this).apply {
        text = s; textSize = 13f; setTextColor(SUB); setLineSpacing(0f, 1.2f)
        setPadding(0, px(4), 0, px(4))
    }

    private fun card(head: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 14 * dp; setStroke(px(1), 0xFFE5E7EB.toInt()) }
            setPadding(px(14), px(12), px(14), px(12))
        }
        c.addView(TextView(this).apply { text = head; textSize = 15f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD })
        root.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(14) })
        return c
    }

    private fun button(parent: LinearLayout, label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 14f; setTextColor(ACCENT); gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(0xFFEFF4FF.toInt()); cornerRadius = 10 * dp }
        setPadding(px(10), px(11), px(10), px(11))
        setOnClickListener { onClick() }
    }.also {
        parent.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) })
    }

    private fun num(parent: LinearLayout, label: String, value: Int, save: (Int) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(this).apply { text = label; textSize = 14f; setTextColor(TEXT) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val et = EditText(this).apply {
            setText(value.toString()); textSize = 14f; inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.END; setSingleLine()
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { s?.toString()?.toIntOrNull()?.let(save) }
        })
        row.addView(et, LinearLayout.LayoutParams(px(90), LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
    }

    private fun toggle(parent: LinearLayout, label: String, value: Boolean, save: (Boolean) -> Unit) {
        val sw = Switch(this).apply {
            text = label; textSize = 14f; setTextColor(TEXT); isChecked = value
            setPadding(0, px(8), 0, px(8))
            setOnCheckedChangeListener { _, on -> save(on) }
        }
        parent.addView(sw)
    }
}
