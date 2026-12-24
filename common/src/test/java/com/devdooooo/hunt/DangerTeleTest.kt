package com.devdooooo.hunt

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.StatusBarNotification
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 위험할 때 텔레포트 (HP 기준 · 급감 · 퍼플 공격 알림) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DangerTeleTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Test fun hpLine() {
        val d = DangerTele(65, 0, false); var t = 0L
        fun f(hp: Int, can: Boolean = true) = d.feed(t.also { t += 2000 }, hp, can, false) != null
        check(!f(70) && !f(65) && f(64))              // 한 번 흔들린 판독으로는 안 누름
        check(!f(64) && !f(60) && !f(70) && !f(60))   // 회복 전에는 다시 안 누름
        check(f(54))                                  // 10% 더 떨어지면 다시
        check(!f(76) && !f(65) && f(65))              // 10% 넘게 회복하면 다시
        check(!f(80) && !f(60, false) && !f(60, false) && f(60))   // 못 누르는 동안은 쓰지 않고 남김
        val off = DangerTele(0, 0, false); check((1..5).all { off.feed(it * 500L, 20, true, true) == null })
    }

    @Test fun suddenDrop() {
        val d = DangerTele(0, 10, false)
        check(d.feed(0, 86, true, false) == null && d.feed(500, 76, true, false) != null)
        check(d.feed(1000, 76, true, false) == null && d.feed(3000, 60, true, false) == null)   // 1초가 넘은 값과는 비교 안 함
    }

    @Test fun attackText() {
        for (s in listOf("캐릭터가 공격받고 있습니다.", "케릭터가 공격 받고있습니다", "[두두] 캐릭터(두두)가 공격을 받고 있습니다")) check(AttackNoti.isAttack(s)) { s }
        for (s in listOf("", "캐릭터가 사망했습니다", "공격대 모집합니다", "혈맹 공지")) check(!AttackNoti.isAttack(s)) { s }
        val d = DangerTele(0, 0, true)
        check(d.feed(0, 90, false, true) == null && d.feed(500, 90, true, true) == "공격 알림")
    }

    @Test fun repeatedAttackOnce() {
        AttackNoti.reset(); AttackNoti.got(1_000, 60_000)
        check(AttackNoti.waiting(5_000) && !AttackNoti.waiting(11_500)); AttackNoti.take()
        AttackNoti.got(30_000, 60_000); check(!AttackNoti.waiting(30_000))   // 계속 오는 중
        AttackNoti.got(80_000, 60_000); check(!AttackNoti.waiting(80_000))
        AttackNoti.got(141_000, 60_000); check(AttackNoti.waiting(141_000))
        AttackNoti.reset()
    }

    @Test fun onlyPurpleWhileHunting() {
        val s = Robolectric.buildService(AttackNoti::class.java).create().get(); val p = Prefs(app)
        fun post(pkg: String): Boolean {
            AttackNoti.reset()
            val n = Notification.Builder(app, "x").setContentTitle("리니지 클래식").setContentText("캐릭터가 공격받고 있습니다.").build()
            @Suppress("DEPRECATION") s.onNotificationPosted(StatusBarNotification(pkg, pkg, 1, null, 1, 1, 0, n, android.os.Process.myUserHandle(), 0L))
            return AttackNoti.waiting(android.os.SystemClock.uptimeMillis())
        }
        p.attackTele = true; p.running = true
        check(post("com.ncsoft.community") && !post("com.kakao.talk"))
        p.running = false; check(!post("com.ncsoft.community"))
        p.running = true; p.attackTele = false; check(!post("com.ncsoft.community"))
        AttackNoti.reset()
    }

    @Test fun settings() {
        val p = Prefs(app); check(p.teleHpDrop == 10 && p.hpReturn == 30)
        app.getSharedPreferences("cfg", 0).edit().putInt("teleHpDrop", 25).commit(); check(p.teleHpDrop == 25)   // 직접 바꾼 값은 그대로
        p.teleHpDrop = 15; check(p.teleHpDrop == 15); p.teleHpDrop = 10
        check(p.hpTele && p.hpTelePct == 65 && p.attackTele && !AttackNoti.allowed(app))
        val pg = SettingsPage(); pg.tab(2)
        val c = pg.card("위험할 때 텔레포트")
        check(pg.texts(c).any { it == "HP 65% 이하 · 1초에 10% · 공격 알림 권한 필요" }) { pg.texts(c) }
        p.attackTele = false; check(!p.attackTele); p.attackTele = true   // 직접 끈 값은 그대로
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "a.b/.C:" + ComponentName(app, AttackNoti::class.java).flattenToString())
        check(AttackNoti.allowed(app))
    }
}
