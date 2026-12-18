package com.example.autotapper

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var p: Prefs
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var colorLive: TextView
    private lateinit var notiLive: TextView

    // 입력칸
    private lateinit var swAuto: Switch; private lateinit var etAutoTaps: EditText; private lateinit var etAutoInt: EditText
    private lateinit var swColor: Switch; private lateinit var etColorPt: EditText; private lateinit var etColorTaps: EditText
    private lateinit var etColorInt: EditText; private lateinit var etColorCd: EditText
    private lateinit var swNoti: Switch; private lateinit var etNotiPkg: EditText; private lateinit var etNotiKw: EditText
    private lateinit var etNotiTaps: EditText; private lateinit var etNotiCd: EditText
    private lateinit var etGap: EditText

    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Prefs(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 80) }
        setContentView(ScrollView(this).apply { addView(root) })

        // 권한 상태
        header("권한")
        status = text("")
        text("처음 설정은 위에서부터 순서대로 하세요.", small = true)
        button("① 알림 접근 켜보기 (\"제한된 설정\"으로 막히면 확인 누르고 ②로)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        button("② 애플리케이션 등록 (⋮ → 제한된 설정 허용 · 메뉴 없으면 ③으로)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")))
        }
        button("③ 알림 접근 다시 켜기 (AutoTapper 허용)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        button("④ 접근성 켜기 (설치된 앱 → AutoTapper)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("⑤ 알림 표시 권한 허용") {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            } else {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        text("완료되면 맨 위 상태가 '접근성 ✅ 알림 접근 ✅ 플로팅 바 ✅' 가 됩니다. " +
             "업데이트 설치는 다시 할 필요 없고, 삭제 후 재설치하면 처음부터 다시 하세요.", small = true)
        text("좌표 확인: 설정 > 개발자 옵션 > '포인터 위치' 켜고 게임 화면을 터치하면 상단에 X/Y가 보입니다. " +
             "좌표 여러 개는 x,y;x,y 처럼 ; 로 구분 (순서대로 터치).", small = true)

        // 1
        header("1. 오토클릭 (백그라운드 반복 터치)")
        swAuto = switch("사용", p.autoEnabled)
        etAutoTaps = field("터치 좌표", p.autoTaps)
        etAutoInt = field("반복 간격 (ms)", p.autoInterval.toString(), number = true)

        // 2
        header("2. 색 감지 (빨강 → 회색 되면 터치)")
        swColor = switch("사용 (화면 녹화 권한 필요)", p.colorEnabled)
        etColorPt = field("감시할 좌표 x,y", p.colorPoint)
        text("HP바 프리셋 (리니지 클래식, 2576x1189 화면 기준) — 누르면 해당 HP% 지점이 감시 좌표로 들어갑니다", small = true)
        row(listOf(70, 50, 30, 20).map { pct -> "HP $pct%" to { etColorPt.setText(HpBar.point(pct)) } })
        etColorTaps = field("감지 시 터치할 좌표", p.colorTaps)
        etColorInt = field("검사 간격 (ms)", p.colorInterval.toString(), number = true)
        etColorCd = field("재실행 대기 (ms)", p.colorCooldown.toString(), number = true)
        colorLive = text("", small = true)

        // 3
        header("3. 푸시 알림 감지 → 터치")
        swNoti = switch("사용", p.notiEnabled)
        etNotiPkg = field("앱 패키지 (비우면 모든 앱)", p.notiPackage)
        etNotiKw = field("키워드 (쉼표 구분, 비우면 모든 알림)", p.notiKeywords)
        etNotiTaps = field("감지 시 터치할 좌표", p.notiTaps)
        etNotiCd = field("재실행 대기 (ms)", p.notiCooldown.toString(), number = true)
        notiLive = text("", small = true)
        button("🔔 테스트: 5초 뒤 \"공격받고 있습니다\" 알림 보내기") {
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
        text("테스트는 실행(▶) 안 해도 동작합니다. 키워드에 '공격'이 있고, 🎯로 파란 N 위치를 정해 두세요.", small = true)

        header("공통")
        etGap = field("연속 터치 사이 간격 (ms)", p.tapGap.toString(), number = true)

        button("▶ 시작") { start() }
        button("■ 일시정지") { Controller.pause(this); toast("일시정지"); refresh() }
        button("✕ 종료 (캡처·플로팅 바 끄기)") { Controller.exit(this); toast("종료됨"); refresh() }
        button("플로팅 바 다시 표시 (위쪽 가운데로)") {
            TapService.instance?.resetOverlay() ?: toast("먼저 접근성에서 AutoTapper를 켜 주세요")
        }
        text("화면 맨 위 플로팅 바: ⠿ 이동 · ▶ 실행 · ■ 일시정지 · ⚙ 설정 · 🎯 위치 편집 · 🗑 위치 삭제 · 👁 위치 표시/숨김 · ✕ 종료\n" +
             "🎯: 마커를 끌어서 위치 지정 (초록=오토, 노랑=감시, 빨강=색터치, 파랑=알림터치)\n" +
             "🗑: 마커를 탭하면 삭제 (감시 지점은 탭하면 ON/OFF) · 👁: 실행 중에도 위치만 표시 (터치는 통과)\n" +
             "감시 지점 ON/OFF: 🎯 패널의 '감시 ON/OFF' 버튼, 또는 감시 마커 길게 누르기\n" +
             "실행 중 볼륨 다운 = 일시정지", small = true)
    }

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
        val a11y = TapService.instance != null
        val notiOk = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(ComponentName(this, NotiWatcher::class.java).flattenToString()) == true
        val svc = TapService.instance
        val barState = when {
            svc == null -> "❌ (접근성이 꺼져 있음)"
            svc.overlayShown -> "✅"
            p.overlayError.isNotEmpty() -> "❌ 오류: ${p.overlayError}"
            else -> "❌ (✕ 종료됨 — 아래 '플로팅 바 다시 표시')"
        }
        status.text = "접근성: ${if (a11y) "✅" else "❌"}   알림 접근: ${if (notiOk) "✅" else "❌"}   " +
                "상태: ${if (p.running) "실행 중" else "정지"}\n플로팅 바: $barState"
        colorLive.text = "감시 좌표 현재 색: ${p.lastColor}"
        notiLive.text = "마지막 알림과 판정:\n${p.lastNoti}"
    }

    private fun loadFields() {
        swColor.isChecked = p.colorEnabled
        etAutoTaps.setText(p.autoTaps)
        etColorPt.setText(p.colorPoint)
        etColorTaps.setText(p.colorTaps)
        etNotiTaps.setText(p.notiTaps)
    }

    private fun save() {
        p.autoEnabled = swAuto.isChecked
        p.autoTaps = etAutoTaps.text.toString()
        p.autoInterval = etAutoInt.text.toString().toLongOrNull() ?: 1000
        p.colorEnabled = swColor.isChecked
        p.colorPoint = etColorPt.text.toString()
        p.colorTaps = etColorTaps.text.toString()
        p.colorInterval = etColorInt.text.toString().toLongOrNull() ?: 200
        p.colorCooldown = etColorCd.text.toString().toLongOrNull() ?: 1000
        p.notiEnabled = swNoti.isChecked
        p.notiPackage = etNotiPkg.text.toString()
        p.notiKeywords = etNotiKw.text.toString()
        p.notiTaps = etNotiTaps.text.toString()
        p.notiCooldown = etNotiCd.text.toString().toLongOrNull() ?: 3000
        p.tapGap = etGap.text.toString().toLongOrNull() ?: 150
    }

    private fun start() {
        save()
        if (!Controller.start(this)) return
        toast("시작됨 — 게임으로 전환하세요")
        moveTaskToBack(true)
        refresh()
    }

    // ---- 간단 UI 헬퍼 ----
    private fun header(s: String) = TextView(this).apply {
        text = s; textSize = 18f; setTypeface(null, Typeface.BOLD); setPadding(0, 40, 0, 10)
    }.also { root.addView(it) }

    private fun text(s: String, small: Boolean = false) = TextView(this).apply {
        text = s; textSize = if (small) 13f else 15f
    }.also { root.addView(it) }

    private fun switch(label: String, on: Boolean) = Switch(this).apply {
        text = label; isChecked = on
    }.also { root.addView(it) }

    private fun field(hint: String, value: String, number: Boolean = false): EditText {
        root.addView(TextView(this).apply { text = hint; textSize = 13f; setPadding(0, 16, 0, 0) })
        return EditText(this).apply {
            setText(value)
            if (number) inputType = InputType.TYPE_CLASS_NUMBER
        }.also { root.addView(it) }
    }

    private fun button(label: String, onClick: (View) -> Unit) = Button(this).apply {
        text = label; setOnClickListener(onClick)
    }.also { root.addView(it) }

    private fun row(items: List<Pair<String, () -> Unit>>) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach { (label, action) ->
            r.addView(Button(this).apply {
                text = label; setOnClickListener { action() }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        root.addView(r)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
