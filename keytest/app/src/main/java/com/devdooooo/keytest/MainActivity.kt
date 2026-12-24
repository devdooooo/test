package com.devdooooo.keytest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, p * 2, p, p * 2) }
        fun text(s: String, size: Float = 15f) = TextView(this).apply { text = s; textSize = size; setPadding(0, p / 2, 0, 0) }.also(box::addView)
        fun button(s: String, tap: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { tap() } }.also(box::addView)

        text("두두 키 시험", 22f)
        val state = text("")
        text("처음 한 번")
        button("1. 다른 앱 위에 표시 켜기") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        text("2번을 누르면 개발자 옵션이 열려요. [무선 디버깅]을 켜고 들어가서 [페어링 코드로 기기 페어링]을 누른 뒤, 위에서 내려온 알림을 펼쳐 [코드 입력]에 숫자 6자리를 적고 [전송]을 눌러 주세요.")
        button("2. 페어링 시작") {
            KeyService.start(this, KeyService.PAIR)
            open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }
        text("그다음부터는 (재부팅했으면 [무선 디버깅]을 다시 켠 뒤)")
        button("연결") { KeyService.start(this, KeyService.CONNECT) }
        button("시험 바 띄우기") { KeyService.start(this, KeyService.BAR) }
        button("끄기") { stopService(Intent(this, KeyService::class.java)) }
        text("바의 버튼을 누르면 게임이 그 키를 받아요. 퀵슬롯의 물건이나 마법이 실제로 쓰이니 마을에서 해 주세요.")
        setContentView(ScrollView(this).apply { addView(box) })
        scope.launch { KeyService.status.collect { state.text = "상태: $it" } }

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    // 설정을 따로 띄워야 앱 아이콘을 다시 눌렀을 때 설정이 아니라 이 화면이 나옴
    private fun open(i: Intent) = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Toast.makeText(this, "설정에서 [개발자 옵션]을 먼저 켜 주세요", Toast.LENGTH_LONG).show() }

    /** 이 화면이 앞에 있을 때 받은 키를 기록 (자동 시험용) */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        Log.i(KeyLink.TAG, "받음 ${KeyEvent.keyCodeToString(e.keyCode)} ${if (e.action == KeyEvent.ACTION_DOWN) "down" else "up"} alt=${e.isAltPressed}")
        return super.dispatchKeyEvent(e)
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
