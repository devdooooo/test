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

        val rules = Rules.noti(this)
        if (rules.isEmpty()) {
            if (isTest) toast("테스트: 알림 규칙(N)이 없어요 (🎯 +알림)")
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
        if (!isTest && now - lastFired < p.notiCooldown) return result("⏸ 재실행 대기 시간 중")
        lastFired = now

        val svc = TapService.instance
        val what = if (rule.kw.isBlank()) "모든 알림" else "'${rule.kw}'"
        val scr = Util.screenSize(this)
        val off = rule.x !in 0 until scr.x || rule.y !in 0 until scr.y
        val msg = if (svc == null) "❌ 접근성이 꺼져 있어 터치 불가"
                  else if (off) "⚠ $what 감지했지만 N${idx + 1} (${rule.x},${rule.y})이 지금 화면(${scr.x}×${scr.y}) 밖 — 🎯 → 모으기로 옮기세요"
                  else "✅ $what 감지 → N${idx + 1} (${rule.x},${rule.y}) ${rule.times}회 터치 (간격 ${rule.delayMs}ms)"
        result(msg)
        toast((if (isTest) "테스트: " else "") + msg)
        svc?.triggerRepeat(rule.x.toFloat(), rule.y.toFloat(), rule.times, rule.delayMs)
    }

    /** 앱 업데이트 등으로 연결이 끊기면 다시 연결 요청 */
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (Build.VERSION.SDK_INT >= 24) requestRebind(ComponentName(this, NotiWatcher::class.java))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
