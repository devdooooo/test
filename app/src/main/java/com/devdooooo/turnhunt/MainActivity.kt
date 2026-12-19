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
    private lateinit var updateBtn: TextView
    private var updating = false
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        window.statusBarColor = BG
        if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(20), px(16), px(40))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })

        heading("두두 턴사냥")
        statusText = sub("")
        root.addView(statusText)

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
            "1. 게임 안에서 북마크(기억) 이름을 ##버땅12시 처럼 ##로 시작하게 해서 목록 첫 줄에 오게 하기\n" +
            "2. 퍼플 게임 화면에서 플로팅 바 [위치] → 묶음마다 마커를 끌어서 맞추기\n" +
            "   · 입장·사냥: 순간이동, 북마크 첫 줄, 공간의 일그러짐, 대화 선택지 2개, ATS\n" +
            "   · 여관·정비: 여관열쇠, 메디테이션 (+ 마나·인트 세트, 버프는 탭해서 켜기)\n" +
            "   · 열쇠 구매: 귀환, 말하는 두루마리, 구매 1~5 (말섬 여관에서 누를 곳 순서대로)\n" +
            "   · 감지: 기본값이 맞는지 '지금:' 줄로 확인 (MP·HP %, 존, ATS)\n" +
            "3. 여관·사냥터·오렌 설벽 어디서든 ▶ 실행 — 지금 위치를 보고 이어서 시작\n" +
            "4. 정지: 플로팅 바 ■ 또는 볼륨 다운 키. 문제가 생기면 스스로 멈추고 알림\n\n" +
            "턴 순서: MP 가득 → 순간이동 → 일그러짐 입장 → ATS 사냥 → MP 부족·HP 위험 → 여관열쇠 → 메디 → 반복\n" +
            "여관열쇠가 없으면: 귀환 → 말하는 두루마리 → 구매 1~5 → 여관열쇠"
        ))

        // ---- 턴 설정 ----
        val cfg = card("턴 설정")
        num(cfg, "MP 귀환 기준 (% 이하)", p.mpReturn) { p.mpReturn = it.coerceIn(0, 90) }
        num(cfg, "HP 위험 귀환 (% 이하)", p.hpReturn) { p.hpReturn = it.coerceIn(0, 95) }
        num(cfg, "MP 가득 기준 (% 이상)", p.mpFull) { p.mpFull = it.coerceIn(50, 100) }
        num(cfg, "MP 회복 최대 대기 (분)", p.restMaxMin) { p.restMaxMin = it.coerceIn(1, 120) }
        num(cfg, "북마크 탭 횟수 (1 또는 2)", p.bookmarkTaps) { p.bookmarkTaps = it.coerceIn(1, 3) }
        num(cfg, "세트·버프 사이 간격 (ms)", p.buffGap) { p.buffGap = it.coerceIn(300, 10000) }
        num(cfg, "말하는 두루마리 후 대기 (ms)", p.talkWait) { p.talkWait = it.coerceIn(1000, 20000) }
        num(cfg, "구매 단계 사이 간격 (ms)", p.buyGap) { p.buyGap = it.coerceIn(300, 10000) }
        num(cfg, "최대 턴 수 (0 = 무제한)", p.maxTurns) { p.maxTurns = it.coerceIn(0, 999) }
        toggle(cfg, "여관열쇠 쓰기 전에 ATS 끄기", p.atsOffBeforeReturn) { p.atsOffBeforeReturn = it }
        toggle(cfg, "멈추면 진동", p.vibrate) { p.vibrate = it }

        // ---- 위치 상태 ----
        val sp = card("위치 상태 (편집은 게임 화면의 플로팅 바 [위치])")
        spotText = sub("")
        sp.addView(spotText)

        // ---- 업데이트 ----
        val up = card("업데이트")
        up.addView(sub("지금 버전 v0.${Updater.currentCode(this)}"))
        updateBtn = button(up, "업데이트 확인") { checkUpdate() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val a11y = isA11yOn()
        val lines = mutableListOf<String>()
        lines += if (a11y) "✓ 접근성 켜짐" else "✗ 접근성 꺼짐 — ① 부터 해 주세요"
        if (a11y) lines += if (TapService.instance?.overlayShown == true) "✓ 플로팅 바 표시 중" else "플로팅 바 숨김 — '플로팅 바 다시 띄우기'"
        val miss = p.missingSpots()
        lines += if (miss.isEmpty()) "✓ 필요한 위치 모두 설정됨" else "✗ 위치 미설정: " + miss.joinToString(", ") { it.short }
        if (p.lastStop.isNotEmpty()) lines += "마지막 정지: ${p.lastStop}"
        statusText.text = lines.joinToString("\n")
        statusText.setTextColor(if (a11y && miss.isEmpty()) OK else DANGER)

        spotText.text = Group.values().joinToString("\n\n") { g ->
            "[${g.label}]\n" + Spot.values().filter { it.group == g }.joinToString("\n") { s ->
                val st = when {
                    !p.isOn(s) -> "꺼짐"
                    !p.isSet(s) -> "✗ 미설정"
                    else -> "✓"
                }
                "  ${s.label} — $st"
            }
        }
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

    private fun checkUpdate() {
        if (updating) return
        updating = true
        updateBtn.text = "확인 중…"
        Thread {
            val latest = Updater.latestCode()
            val cur = Updater.currentCode(this)
            ui.post {
                when {
                    latest == null -> { updating = false; updateBtn.text = "업데이트 확인 (확인 실패 — 다시 시도)" }
                    latest <= cur -> { updating = false; updateBtn.text = "최신 버전이에요 (v0.$cur)" }
                    !Updater.canInstall(this) -> {
                        updating = false; updateBtn.text = "업데이트 확인"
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
                if (f == null) updateBtn.text = "업데이트 확인 (받기 실패 — 다시 시도)"
                else { updateBtn.text = "업데이트 확인"; Updater.install(this, f) }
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
