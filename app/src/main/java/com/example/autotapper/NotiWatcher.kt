package com.example.autotapper

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** 3. 푸시 알림 감지 -> 지정 좌표 터치 */
class NotiWatcher : NotificationListenerService() {

    private var lastFired = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val p = Prefs(this)

        val ex = sbn.notification.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT
        ).joinToString(" ") { ex.getCharSequence(it)?.toString() ?: "" }

        // 설정 화면에서 패키지명 확인용 (패키지 + 제목만 기록)
        p.lastNoti = "${sbn.packageName} | $title"

        if (!p.running || !p.notiEnabled) return

        val pkg = p.notiPackage.trim()
        if (pkg.isNotEmpty() && !sbn.packageName.contains(pkg, ignoreCase = true)) return

        val keywords = p.notiKeywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (keywords.isNotEmpty() && keywords.none { text.contains(it, ignoreCase = true) }) return

        val now = SystemClock.uptimeMillis()
        if (now - lastFired < p.notiCooldown) return
        lastFired = now

        TapService.instance?.triggerTaps(Util.parseTaps(p.notiTaps))
    }
}
