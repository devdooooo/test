package com.example.autotapper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** 3번 알림 감지 테스트: 몇 초 뒤 "공격받고 있습니다" 푸시 알림을 직접 보냄 */
object TestNoti {
    const val EXTRA_TEST = "autotapper_test"
    private const val CH = "autotapper_test"

    fun sendDelayed(ctx: Context, delaySec: Int = 5) {
        val app = ctx.applicationContext
        Toast.makeText(app, "${delaySec}초 뒤 테스트 알림 \"캐릭터가 공격받고 있습니다\" — 게임 화면으로 전환하세요", Toast.LENGTH_LONG).show()
        Handler(Looper.getMainLooper()).postDelayed({ send(app) }, delaySec * 1000L)
    }

    private fun send(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "알림 감지 테스트", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("리니지 클래식 (테스트)")
            .setContentText("캐릭터가 공격받고 있습니다.")
            .setExtras(Bundle().apply { putBoolean(EXTRA_TEST, true) })
            .setAutoCancel(true)
            .build()
        nm.notify(9001, n)
    }
}
