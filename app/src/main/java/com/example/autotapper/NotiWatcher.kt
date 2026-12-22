package com.example.autotapper

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.Toast
import android.content.ComponentName
import android.os.Build

/** 3. 푸시 알림 감지 -> 지정 좌표 터치 */
class NotiWatcher : NotificationListenerService() {

    private var lastFired = 0L
    private var lastMatched = 0L   // 키워드 맞는 알림이 마지막으로 온 시각

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // 우리 앱 알림은 무시 — 단, "테스트 알림"은 통과
        val isTest = sbn.packageName == packageName &&
            sbn.notification.extras.getBoolean(TestNoti.EXTRA_TEST, false)
        if (sbn.packageName == packageName && !isTest) return
        // 묶음 알림의 요약(그룹 헤더)은 내용이 없어서 건너뜀
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val p = Prefs(this)

        val ex = sbn.notification.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT
        ).joinToString(" ") { ex.getCharSequence(it)?.toString() ?: "" }

        // 판정 메시지는 더 이상 기록하지 않음 (테스트 알림 결과만 토스트로 표시)
        fun result(@Suppress("UNUSED_PARAMETER") r: String) {}

        // 테스트 알림은 실행 상태/앱 필터를 건너뛰고 키워드만 검사
        if (!isTest) {
            if (!p.notiEnabled) return result("❌ 3번 알림 감지 '사용'이 꺼져 있음")
            if (!p.running) return result("❌ 실행 중이 아님 (플로팅 바 ▶ 를 누르세요)")
            val pkg = p.notiPackage.trim()
            if (pkg.isNotEmpty() && !sbn.packageName.contains(pkg, ignoreCase = true))
                return result("❌ 앱 패키지 불일치 (설정값: $pkg)")
        }

        ALog.init(this)
        val rules = Rules.noti(this)
        if (rules.isEmpty()) {
            if (isTest) toast("테스트: 알림 규칙이 없어요 (앱 2번 [+ 키워드 추가])")
            return result("❌ 알림 규칙(N)이 없음")
        }
        // 키워드가 들어간 첫 번째 규칙 (키워드가 빈 규칙은 모든 알림에 해당)
        val idx = rules.indexOfFirst { it.kw.isBlank() || text.contains(it.kw.trim(), ignoreCase = true) }
        if (idx < 0) {
            val kws = rules.joinToString(", ") { it.kw }
            if (isTest) toast("테스트: 키워드($kws) 없음 → 터치 안 함")
            return result("❌ 키워드($kws) 없음")
        }
        val rule = rules[idx]

        val now = SystemClock.uptimeMillis()
        val prevMatch = lastMatched
        lastMatched = now

        // 처리한 알림은 알림창에서 지움 (같은 알림이 쌓이지 않게)
        if (p.notiDismiss && !isTest) runCatching { cancelNotification(sbn.key) }

        if (!isTest) {
            if (now - lastFired < p.notiCooldown) return
            // 알림이 계속 오는 중이면 무시: 마지막 알림 후 정한 시간 동안 조용해야 다시 실행
            if (lastFired != 0L && now - prevMatch < p.notiQuietSec * 1000) return
        }
        lastFired = now

        val svc = TapService.instance
        val xy = KeyMap.resolve(this, rule.key, rule.x, rule.y, "알림 N${idx + 1}")
        if (isTest) {
            toast(when {
                svc == null -> "테스트: 접근성이 꺼져 있어 터치 불가"
                xy == null -> "테스트: N${idx + 1} 누를 키 위치를 몰라요 — 키설정에서 [키 자동 찾기]"
                else -> "테스트: 감지 → N${idx + 1} ${PKey.of(rule.key)?.label ?: "위치"} ${rule.times}회 터치"
            })
        }
        if (xy == null) return result("❌ N${idx + 1} 누를 키 위치를 몰라서 건너뜀")
        svc?.triggerRepeat(xy.first, xy.second, rule.times, rule.delayMs)
        ALog.i("🔔 알림 감지 → ${PKey.of(rule.key)?.label ?: "위치"} (${xy.first.toInt()},${xy.second.toInt()}) ×${rule.times}")
    }

    /** 앱 업데이트 등으로 연결이 끊기면 다시 연결 요청 */
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (Build.VERSION.SDK_INT >= 24) requestRebind(ComponentName(this, NotiWatcher::class.java))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
