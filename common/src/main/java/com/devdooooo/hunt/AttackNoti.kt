package com.devdooooo.hunt

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 퍼플의 '캐릭터가 공격받고 있습니다' 알림 감지 (오토클릭커 NotiWatcher 에서 가져옴, 두 앱 공통, Doo 12/24).
 * 퍼플 알림만 보고, 내용은 저장하거나 보내지 않음. 누르는 일은 사냥 중인 Hunter 가 [take] 로 가져가서 함.
 * ⚠ 클래스 이름을 바꾸면 사용자가 켜 둔 '알림 접근'이 꺼짐
 */
class AttackNoti : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!sbn.packageName.startsWith("com.ncsoft.")) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return   // 묶음 알림의 제목 줄
        val p = Prefs(this)
        if (!p.attackTele || !p.running) return
        val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)
            .joinToString(" ") { n.extras.getCharSequence(it)?.toString() ?: "" }
        if (isAttack(text)) got(SystemClock.uptimeMillis(), p.attackQuietSec * 1000L)
    }

    /** 앱 업데이트 등으로 연결이 끊기면 다시 연결 */
    override fun onListenerDisconnected() { runCatching { requestRebind(ComponentName(this, AttackNoti::class.java)) } }

    companion object {
        private val ATTACK = Regex("[캐케]릭터.{0,20}공격(을|를)?받")
        private const val FRESH_MS = 10_000L
        private var pending = 0L
        private var lastSeen = 0L

        /** 띄어쓰기와 '케릭터' 표기가 달라도 알아봄 */
        fun isAttack(text: String) = ATTACK.containsMatchIn(text.replace(Regex("\\s"), ""))

        /** 공격 알림이 옴. 계속 오는 동안에는 처음 한 번만 (마지막 알림 뒤 [quietMs] 동안 조용해야 다시) */
        @Synchronized fun got(t: Long, quietMs: Long) {
            val again = lastSeen != 0L && t - lastSeen < quietMs
            lastSeen = t
            if (!again) { pending = t; DLog.i("  🔔 퍼플 공격 알림") }
        }

        /** 10초 안에 온 공격 알림이 있는지 (가져가지는 않음) */
        @Synchronized fun waiting(t: Long) = pending != 0L && t - pending < FRESH_MS
        @Synchronized fun take() { pending = 0L }
        /** 사냥 시작 전에 온 알림은 잊음 */
        @Synchronized fun reset() { pending = 0L; lastSeen = 0L }

        fun allowed(ctx: Context): Boolean {
            val me = ComponentName(ctx, AttackNoti::class.java)
            return Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == me } == true
        }
        fun rebind(ctx: Context) { runCatching { requestRebind(ComponentName(ctx, AttackNoti::class.java)) } }
    }
}
