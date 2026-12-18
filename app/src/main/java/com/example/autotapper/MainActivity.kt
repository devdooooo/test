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
 *  - 사용설명서 카드 (탭하면 펼침: 처음 설정 ①~⑤ + 사용법)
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
    private lateinit var notiLive: TextView

    private lateinit var swAuto: Switch; private lateinit var etAutoTaps: EditText; private lateinit var etAutoInt: EditText
    private lateinit var etGap: EditText
    private lateinit var swNoti: Switch; private lateinit var etNotiPkg: EditText; private lateinit var etNotiKw: EditText
    private lateinit var etNotiTaps: EditText; private lateinit var etNotiCd: EditText
    private lateinit var swColor: Switch; private lateinit var etColorPt: EditText; private lateinit var etColorTaps: EditText
    private lateinit var etColorInt: EditText; private lateinit var etColorCd: EditText

    /** 펼침/접힘 대상 (본문, 화살표) */
    private val sections = mutableListOf<Pair<View, TextView>>()

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        window.statusBarColor = BG
        if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })

        // ---- 제목 + 상태 ----
        root.addView(TextView(this).apply {
            text = "AutoTapper"; textSize = 24f; setTextColor(TEXT); setTypeface(null, Typeface.BOLD)
        })
        statusText = TextView(this).apply {
            textSize = 13f; setTextColor(SUB); setPadding(0, dp(4), 0, dp(14)); setLineSpacing(dp(2).toFloat(), 1f)
        }
        root.addView(statusText)

        // ---- 사용설명서 ----
        section("📖  사용설명서", "처음 설정 · 사용 방법", null) { body -> manual(body) }

        // ---- 1. 오토클릭 ----
        swAuto = section("1. 오토클릭", "설정한 위치를 반복 터치", p.autoEnabled) { body ->
            etAutoTaps = field(body, "터치 위치 (🎯 로 지정 권장)", p.autoTaps)
            etAutoInt = field(body, "반복 간격 (ms)", p.autoInterval.toString(), number = true)
            etGap = field(body, "여러 위치 연속 터치 간격 (ms)", p.tapGap.toString(), number = true)
        }!!

        // ---- 2. 푸쉬알림감지 ----
        swNoti = section("2. 푸쉬알림감지", "알림이 오면 N 위치 터치", p.notiEnabled) { body ->
            etNotiKw = field(body, "키워드 (쉼표로 구분, 비우면 모든 알림)", p.notiKeywords)
            etNotiPkg = field(body, "앱 패키지 (비워 두기 권장)", p.notiPackage)
            etNotiTaps = field(body, "감지 시 터치할 위치 (N)", p.notiTaps)
            etNotiCd = field(body, "재실행 대기 (ms)", p.notiCooldown.toString(), number = true)
            notiLive = info(body)
            pill(body, "🔔  5초 뒤 테스트 알림 \"공격받고 있습니다\"", ACCENT_SOFT, ACCENT) { sendTest() }
            hint(body, "테스트는 ▶ 실행 없이도 동작합니다.")
        }!!

        // ---- 3. 색감지 ----
        swColor = section("3. 색감지", "감시 지점이 빨강 → 회색이면 C 위치 터치", p.colorEnabled) { body ->
            etColorPt = field(body, "감시 지점 x,y", p.colorPoint)
            hint(body, "HP바 프리셋 (리니지 클래식, 2576×1189 기준)")
            chips(body, listOf(70, 50, 30, 20).map { pct -> "HP $pct%" to { etColorPt.setText(HpBar.point(pct)) } })
            etColorTaps = field(body, "감지 시 터치할 위치 (C)", p.colorTaps)
            etColorInt = field(body, "검사 간격 (ms)", p.colorInterval.toString(), number = true)
            etColorCd = field(body, "재실행 대기 (ms)", p.colorCooldown.toString(), number = true)
            colorLive = info(body)
        }!!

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
                TapService.instance?.resetOverlay() ?: toast("먼저 접근성에서 AutoTapper를 켜 주세요")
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
        step(body, "2", "애플리케이션 등록", "⋮ → 제한된 설정 허용 (메뉴가 없으면 3번으로)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")))
        }
        step(body, "3", "알림 접근 다시 켜기", "목록에서 AutoTapper 허용") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        step(body, "4", "접근성 켜기", "설치된 앱 → AutoTapper") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        step(body, "5", "알림 표시 권한 허용", "테스트 알림과 실행 알림 표시용") {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            } else {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        hint(body, "업데이트 설치 후에는 다시 할 필요 없고, 삭제 후 재설치하면 처음부터 다시 하세요.")

        label(body, "플로팅 바")
        guide(body,
            "⠿  끌어서 바 이동",
            "▶  실행   ·   ■  일시정지   ·   ⚙  이 설정 화면",
            "🎯  위치 편집 — 마커를 끌어서 위치 지정, +버튼으로 추가",
            "🗑  위치 삭제 — 마커를 탭하면 삭제",
            "👁  위치 표시/숨김 — 실행 중에도 표시, 자동 터치 시 반짝임",
            "✕  종료 (캡처·플로팅 바 끄기)")

        label(body, "마커 이름")
        guide(body,
            "A1, A2…  오토클릭 위치",
            "N1…  푸쉬알림 감지 시 터치",
            "감시ON / 감시OFF  색 감시 지점 (길게 누르면 ON/OFF)",
            "C1…  색 변화 감지 시 터치")

        label(body, "팁")
        guide(body,
            "실행 중 볼륨 다운 = 일시정지",
            "🎯·🗑 편집 중에는 자동으로 일시정지 → 끝나면 ▶",
            "푸쉬알림이 동작 안 하면 2번을 펼쳐 '마지막 알림과 판정' 확인")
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
        loadFields()   // 🎯 화면에서 바꾼 위치 반영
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
                (if (p.running) "●  실행 중" else "○  정지")
        statusText.setTextColor(if (p.running) OK else SUB)
        colorLive.text = "감시 지점 현재 색\n${p.lastColor}"
        notiLive.text = "마지막 알림과 판정\n${p.lastNoti}"
    }

    private fun loadFields() {
        swColor.isChecked = p.colorEnabled
        etAutoTaps.setText(p.autoTaps)
        etColorPt.setText(p.colorPoint)
        etColorTaps.setText(p.colorTaps)
        etNotiTaps.setText(p.notiTaps)
    }

    private fun save() {
        if (!::etColorCd.isInitialized) return   // 화면 만드는 중
        p.autoEnabled = swAuto.isChecked
        p.autoTaps = etAutoTaps.text.toString()
        p.autoInterval = etAutoInt.text.toString().toLongOrNull() ?: 1000
        p.tapGap = etGap.text.toString().toLongOrNull() ?: 150
        p.notiEnabled = swNoti.isChecked
        p.notiPackage = etNotiPkg.text.toString()
        p.notiKeywords = etNotiKw.text.toString()
        p.notiTaps = etNotiTaps.text.toString()
        p.notiCooldown = etNotiCd.text.toString().toLongOrNull() ?: 3000
        p.colorEnabled = swColor.isChecked
        p.colorPoint = etColorPt.text.toString()
        p.colorTaps = etColorTaps.text.toString()
        p.colorInterval = etColorInt.text.toString().toLongOrNull() ?: 200
        p.colorCooldown = etColorCd.text.toString().toLongOrNull() ?: 1000
    }

    private fun sendTest() {
        save()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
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

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
