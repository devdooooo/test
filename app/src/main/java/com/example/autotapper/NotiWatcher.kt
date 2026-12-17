package com.example.autotapper

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.Toast

/** 3. 푸시 알림 감지 -> 지정 좌표 터치 */
class NotiWatcher : NotificationListenerService() {

    private var lastFired = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // 우리 앱 알림은 무시 — 단, "테스트 알림"은 통과
        val isTest = sbn.packageName == packageName &&
            sbn.notification.extras.getBoolean(TestNoti.EXTRA_TEST, false)
        if (sbn.packageName == packageName && !isTest) return
        val p = Prefs(this)

        val ex = sbn.notification.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT
        ).joinToString(" ") { ex.getCharSequence(it)?.toString() ?: "" }

        // 설정 화면에서 패키지명 확인용 (패키지 + 제목만 기록)
        p.lastNoti = "${sbn.packageName} | $title"

        // 테스트 알림은 실행 상태/앱 필터를 건너뛰고 키워드만 검사
        if (!isTest) {
            if (!p.running || !p.notiEnabled) return
            val pkg = p.notiPackage.trim()
            if (pkg.isNotEmpty() && !sbn.packageName.contains(pkg, ignoreCase = true)) return
        }

        val keywords = p.notiKeywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val hit = keywords.firstOrNull { text.contains(it, ignoreCase = true) }
        if (keywords.isNotEmpty() && hit == null) {
            if (isTest) toast("테스트: 키워드(${p.notiKeywords}) 없음 → 터치 안 함")
            return
        }

        val now = SystemClock.uptimeMillis()
        if (!isTest && now - lastFired < p.notiCooldown) return
        lastFired = now

        val taps = Util.parseTaps(p.notiTaps)
        val svc = TapService.instance
        if (isTest) toast(when {
            svc == null -> "테스트: 접근성이 꺼져 있어 터치 불가"
            taps.isEmpty() -> "테스트: '${hit ?: "알림"}' 감지! 그런데 알림 터치 위치가 없어요 (🎯 +알림터치)"
            else -> "테스트: '${hit ?: "알림"}' 감지 → ${taps.size}곳 터치"
        })
        svc?.triggerTaps(taps)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
